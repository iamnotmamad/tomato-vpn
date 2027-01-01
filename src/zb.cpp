#include "zb.h"

#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHostAddress>
#include <QJsonArray>
#include <QJsonDocument>
#include <QRegularExpression>
#include <QSet>
#include <QUrl>
#include <QtEndian>
#if defined(Q_OS_WIN)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
#include <iphlpapi.h>
#elif defined(Q_OS_LINUX)
#include <climits>
#include <unistd.h>
#endif

namespace zb {

namespace {

struct CountryEntry {
    const char *code;
    const char *name;
};

// Generated from the Tomato VPN extension's country table.
const CountryEntry kCountryTable[] = {
#include "countries.inc"
};

const QMap<QString, QString> &countryMap() {
    static const QMap<QString, QString> map = [] {
        QMap<QString, QString> built;
        for (const CountryEntry &entry : kCountryTable)
            built.insert(QString::fromLatin1(entry.code), QString::fromUtf8(entry.name));
        return built;
    }();
    return map;
}

qint64 jsonInt(const QJsonValue &value) {
    if (value.isDouble())
        return static_cast<qint64>(value.toDouble());
    if (value.isString())
        return value.toString().toLongLong();
    return 0;
}

QStringList jsonStringList(const QJsonValue &value) {
    QStringList list;
    for (const QJsonValue &entry : value.toArray()) {
        const QString code = entry.toString().toUpper();
        if (code.size() == 2)
            list << code;
    }
    return list;
}

// Base64url decode a JWT payload without pulling in a JWT library.
QByteArray base64UrlDecode(const QByteArray &input) {
    QByteArray text = input;
    text.replace('-', '+').replace('_', '/');
    while (text.size() % 4)
        text.append('=');
    return QByteArray::fromBase64(text);
}

bool hasLeadingZeroBits(const QByteArray &digest, int bits) {
    int fullBytes = bits / 8;
    int remaining = bits % 8;
    for (int i = 0; i < fullBytes; ++i)
        if (digest.at(i) != 0)
            return false;
    if (remaining) {
        const quint8 next = static_cast<quint8>(digest.at(fullBytes));
        const quint8 mask = static_cast<quint8>(0xFF << (8 - remaining));
        if ((next & mask) != 0)
            return false;
    }
    return true;
}

} // namespace

qint64 parseIsoMs(const QString &text) {
    if (text.isEmpty())
        return 0;
    QDateTime date = QDateTime::fromString(text, Qt::ISODateWithMs);
    if (!date.isValid())
        date = QDateTime::fromString(text, Qt::ISODate);
    if (!date.isValid())
        return 0;
    date.setTimeSpec(Qt::UTC);
    return date.toMSecsSinceEpoch();
}

qint64 jwtExpMs(const QString &jwt) {
    const QStringList parts = jwt.split('.');
    if (parts.size() < 2)
        return 0;
    const QJsonDocument document = QJsonDocument::fromJson(base64UrlDecode(parts.at(1).toLatin1()));
    if (!document.isObject())
        return 0;
    const QJsonValue exp = document.object().value("exp");
    return exp.isDouble() ? static_cast<qint64>(exp.toDouble() * 1000.0) : 0;
}

QDateTime Session::expiresAt() const {
    const qint64 ms = expiresAtMs();
    return ms > 0 ? QDateTime::fromMSecsSinceEpoch(ms, Qt::UTC) : QDateTime();
}

qint64 Session::expiresAtMs() const {
    const qint64 parsed = parseIsoMs(accessTokenExpiresAt);
    return parsed > 0 ? parsed : jwtExpMs(accessToken);
}

qint64 Session::remainingMs(qint64 nowMs) const {
    const qint64 exp = expiresAtMs();
    return exp > 0 ? exp - nowMs : 0;
}

QJsonObject Session::toJson() const {
    QJsonObject object;
    object.insert("deviceId", deviceId);
    object.insert("accessToken", accessToken);
    object.insert("accessTokenExpiresAt", accessTokenExpiresAt);
    object.insert("refreshToken", refreshToken);
    object.insert("plan", plan);
    if (accountEmail.isEmpty())
        object.insert("account", QJsonValue::Null);
    else
        object.insert("account", QJsonObject{{"email", accountEmail}});
    object.insert("label", label);
    return object;
}

Session Session::fromJson(const QJsonObject &object) {
    Session session;
    session.deviceId = object.value("deviceId").toString();
    session.accessToken = object.value("accessToken").toString();
    session.accessTokenExpiresAt = object.value("accessTokenExpiresAt").toString();
    session.refreshToken = object.value("refreshToken").toString();
    session.plan = object.value("plan").toString("free");
    if (session.plan.isEmpty())
        session.plan = "free";
    const QJsonValue account = object.value("account");
    if (account.isObject())
        session.accountEmail = account.toObject().value("email").toString();
    else if (account.isString())
        session.accountEmail = account.toString();
    session.label = object.value("label").toString();
    return session;
}

DeviceStatus DeviceStatus::fromJson(const QJsonObject &object) {
    DeviceStatus status;
    status.suspended = object.value("suspended").toBool();
    status.busyCountries = jsonStringList(object.value("busyCountries"));
    status.busyToday = jsonStringList(object.value("busyToday"));
    status.slowCountries = jsonStringList(object.value("slowCountries"));
    return status;
}

QString puzzleNonce(const QString &challenge, int bits, quint64 *tried) {
    const QByteArray prefix = challenge.toUtf8() + ':';
    QCryptographicHash hash(QCryptographicHash::Sha256);
    for (quint64 n = 0;; ++n) {
        const QByteArray nonce = QByteArray::number(n, 36);
        hash.reset();
        hash.addData(prefix);
        hash.addData(nonce);
        if (hasLeadingZeroBits(hash.result(), bits)) {
            if (tried)
                *tried = n + 1;
            return QString::fromLatin1(nonce);
        }
    }
}

QString solvePuzzleToken(const QString &challenge, int bits) {
    return QStringLiteral("puzzle:") + challenge + ':' + puzzleNonce(challenge, bits);
}

QString proxyHost(const QString &country, bool premium) {
    return country.toLower() + (premium ? ".gw.zoneblade.com" : ".free.zoneblade.com");
}

QString proxyPassword(const QString &country) {
    return QStringLiteral("country-") + country.toUpper();
}

QString basicAuth(const QString &username, const QString &password) {
    return QString::fromLatin1(QByteArray(username.toUtf8() + ':' + password.toUtf8()).toBase64());
}

QStringList freeCountries() {
    return QString::fromLatin1(FreeCountries).split(',', Qt::SkipEmptyParts);
}

QStringList featuredCountries() {
    return QString::fromLatin1(FeaturedCountries).split(',', Qt::SkipEmptyParts);
}

QStringList allCountries() {
    QStringList codes;
    codes.reserve(static_cast<int>(sizeof(kCountryTable) / sizeof(kCountryTable[0])));
    for (const CountryEntry &entry : kCountryTable)
        codes << QString::fromLatin1(entry.code);
    return codes;
}

UpstreamProxy parseUpstreamProxy(const QString &raw) {
    UpstreamProxy proxy;
    QString text = raw.trimmed();
    if (text.isEmpty())
        return proxy;
    proxy.configured = true;
    if (!text.contains("://"))
        text.prepend(QStringLiteral("socks5://"));
    const QUrl url(text, QUrl::StrictMode);
    QString scheme = url.scheme().toLower();
    if (scheme == "socks5h")
        scheme = "socks5";
    else if (scheme == "socks")
        scheme = "socks5";
    if (scheme != "socks5" && scheme != "http" && scheme != "https") {
        proxy.error = QStringLiteral("unsupported scheme");
        return proxy;
    }
    if (!url.isValid() || url.host().isEmpty()) {
        proxy.error = QStringLiteral("missing host");
        return proxy;
    }
    const int port = url.port();
    if (port <= 0 || port > 65535) {
        proxy.error = QStringLiteral("missing or invalid port");
        return proxy;
    }
    if (url.path().size() > 1) {
        proxy.error = QStringLiteral("unexpected path");
        return proxy;
    }
    if (url.hasQuery() || url.hasFragment()) {
        proxy.error = QStringLiteral("unexpected query or fragment");
        return proxy;
    }
    proxy.valid = true;
    proxy.scheme = scheme;
    proxy.host = url.host();
    proxy.port = port;
    proxy.username = url.userName();
    proxy.password = url.password();
    const QString hostPort = (proxy.host.contains(':') ? '[' + proxy.host + ']' : proxy.host)
                             + ':' + QString::number(proxy.port);
    proxy.display = scheme + "://" + hostPort;
    QString credentials;
    if (!proxy.username.isEmpty() || !proxy.password.isEmpty()) {
        const QString user = QString::fromLatin1(QUrl::toPercentEncoding(proxy.username));
        const QString pass = QString::fromLatin1(QUrl::toPercentEncoding(proxy.password));
        credentials = user + (proxy.password.isEmpty() ? QString() : ':' + pass) + '@';
    }
    proxy.normalized = scheme + "://" + credentials + hostPort;
    return proxy;
}

QStringList localListenProcessNames(const QString &host, int port) {
    QStringList names;
    if (port <= 0 || port > 65535)
        return names;
    QString normalized = host.trimmed().toLower();
    if (normalized.startsWith('[') && normalized.endsWith(']'))
        normalized = normalized.mid(1, normalized.size() - 2);
    bool local = normalized == QStringLiteral("localhost") ||
                 normalized.endsWith(QStringLiteral(".localhost"));
    if (!local) {
        QHostAddress address;
        if (address.setAddress(normalized))
            local = address.isLoopback() || normalized == QStringLiteral("0.0.0.0") ||
                    normalized == QStringLiteral("::");
    }
    if (!local)
        return names;

#if defined(Q_OS_LINUX)
    auto readLink = [](const QString &path) {
        char buffer[PATH_MAX];
        const ssize_t length =
            ::readlink(QFile::encodeName(path).constData(), buffer, sizeof(buffer) - 1);
        if (length <= 0)
            return QByteArray();
        return QByteArray(buffer, static_cast<int>(length));
    };
    QSet<QString> inodes;
    const QByteArray portHex = QByteArray::number(port, 16).toUpper().rightJustified(4, '0');
    for (const char *path : {"/proc/net/tcp", "/proc/net/tcp6"}) {
        QFile file(QString::fromLatin1(path));
        if (!file.open(QIODevice::ReadOnly))
            continue;
        const QList<QByteArray> lines = file.readAll().split('\n');
        for (int i = 1; i < lines.size(); ++i) {
            const QList<QByteArray> columns = lines.at(i).simplified().split(' ');
            if (columns.size() < 10 || columns.at(3) != "0A") // LISTEN
                continue;
            if (!columns.at(1).endsWith(':' + portHex))
                continue;
            const QByteArray inode = columns.at(9);
            if (!inode.isEmpty() && inode != "0")
                inodes.insert(QString::fromLatin1(inode));
        }
    }
    if (inodes.isEmpty())
        return names;

    const QStringList procEntries =
        QDir(QStringLiteral("/proc")).entryList(QDir::Dirs | QDir::NoDotAndDotDot);
    for (const QString &entry : procEntries) {
        bool numeric = false;
        entry.toLongLong(&numeric);
        if (!numeric)
            continue;
        const QString fdPath = QStringLiteral("/proc/") + entry + QStringLiteral("/fd");
        const QStringList fds =
            QDir(fdPath).entryList(QDir::AllEntries | QDir::NoDotAndDotDot | QDir::System);
        bool ownsSocket = false;
        for (const QString &fd : fds) {
            const QByteArray target = readLink(fdPath + '/' + fd);
            if (target.startsWith("socket:[") && target.endsWith(']') &&
                inodes.contains(QString::fromLatin1(target.mid(8, target.size() - 9)))) {
                ownsSocket = true;
                break;
            }
        }
        if (!ownsSocket)
            continue;
        QString name = QFileInfo(QString::fromLocal8Bit(
                                     readLink(QStringLiteral("/proc/") + entry + QStringLiteral("/exe"))))
                           .fileName();
        if (name.isEmpty()) {
            QFile comm(QStringLiteral("/proc/") + entry + QStringLiteral("/comm"));
            if (comm.open(QIODevice::ReadOnly))
                name = QString::fromUtf8(comm.readAll()).trimmed();
        }
        if (!name.isEmpty() && !names.contains(name))
            names << name;
    }
#elif defined(Q_OS_WIN)
    auto processName = [&](DWORD pid) {
        HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
        if (!process)
            return QString();
        wchar_t path[32768];
        DWORD length = 32768;
        QString name;
        if (QueryFullProcessImageNameW(process, 0, path, &length))
            name = QFileInfo(QString::fromWCharArray(path, static_cast<int>(length))).fileName();
        CloseHandle(process);
        return name;
    };
    auto collect = [&](ULONG family, auto tableType) {
        DWORD size = 0;
        DWORD result = GetExtendedTcpTable(nullptr, &size, FALSE, family,
                                           TCP_TABLE_OWNER_PID_LISTENER, 0);
        if (result != ERROR_INSUFFICIENT_BUFFER || size == 0)
            return;
        QByteArray buffer(static_cast<int>(size), '\0');
        auto *table = reinterpret_cast<decltype(tableType)>(buffer.data());
        if (GetExtendedTcpTable(table, &size, FALSE, family, TCP_TABLE_OWNER_PID_LISTENER, 0) !=
            NO_ERROR)
            return;
        for (DWORD i = 0; i < table->dwNumEntries; ++i) {
            const auto &row = table->table[i];
            if (ntohs(static_cast<u_short>(row.dwLocalPort)) != port)
                continue;
            const QString name = processName(row.dwOwningPid);
            if (!name.isEmpty() && !names.contains(name))
                names << name;
        }
    };
    collect(AF_INET, static_cast<MIB_TCPTABLE_OWNER_PID *>(nullptr));
    collect(AF_INET6, static_cast<MIB_TCP6TABLE_OWNER_PID *>(nullptr));
#endif
    names.sort(Qt::CaseInsensitive);
    return names;
}

BypassList parseBypassList(const QString &raw) {
    BypassList list;
    static const QRegularExpression hostname(
        QStringLiteral("^(?=.{1,253}$)([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$"));
    static const QRegularExpression numericDots(QStringLiteral("^[0-9.]+$"));
    for (QString line : raw.split(QRegularExpression(QStringLiteral("[\\r\\n]")), Qt::SkipEmptyParts)) {
        const int comment = line.indexOf('#');
        if (comment >= 0)
            line = line.left(comment);
        for (QString token : line.split(QRegularExpression(QStringLiteral("[,\\s]+")), Qt::SkipEmptyParts)) {
            token = token.trimmed();
            if (token.isEmpty())
                continue;
            if (token.contains('/')) {
                const int slash = token.indexOf('/');
                const QString addressText = token.left(slash);
                const QString prefixText = token.mid(slash + 1);
                QHostAddress address;
                bool ok = false;
                const int prefix = prefixText.toInt(&ok);
                if (!address.setAddress(addressText) || !ok) {
                    list.invalid << token;
                    continue;
                }
                const int maxPrefix = address.protocol() == QAbstractSocket::IPv6Protocol ? 128 : 32;
                if (prefix < 0 || prefix > maxPrefix || address.protocol() == QAbstractSocket::UnknownNetworkLayerProtocol) {
                    list.invalid << token;
                    continue;
                }
                const QString cidr = address.toString() + '/' + QString::number(prefix);
                if (!list.cidrs.contains(cidr))
                    list.cidrs << cidr;
                continue;
            }
            QHostAddress address;
            if (address.setAddress(token)) {
                if (address.protocol() == QAbstractSocket::UnknownNetworkLayerProtocol) {
                    list.invalid << token;
                    continue;
                }
                const QString cidr = address.toString() + (address.protocol() == QAbstractSocket::IPv6Protocol ? "/128" : "/32");
                if (!list.cidrs.contains(cidr))
                    list.cidrs << cidr;
                continue;
            }
            QString host = token;
            if (host.startsWith(QStringLiteral("*.")))
                host = host.mid(2);
            else if (host.startsWith('.'))
                host = host.mid(1);
            host = host.toLower();
            if (!hostname.match(host).hasMatch() || numericDots.match(host).hasMatch()) {
                list.invalid << token;
                continue;
            }
            if (!list.domains.contains(host))
                list.domains << host;
        }
    }
    return list;
}

DnsProvider dnsProvider(const QString &key) {
    const QString normalized = key.trimmed().toLower();
    if (normalized == "google")
        return {QStringLiteral("google"), QStringLiteral("Google"), QStringLiteral("8.8.8.8"),
                QStringLiteral("dns.google")};
    if (normalized == "quad9")
        return {QStringLiteral("quad9"), QStringLiteral("Quad9"), QStringLiteral("9.9.9.9"),
                QStringLiteral("dns.quad9.net")};
    if (normalized == "adguard")
        return {QStringLiteral("adguard"), QStringLiteral("AdGuard"), QStringLiteral("94.140.14.14"),
                QStringLiteral("dns.adguard-dns.com")};
    return {QStringLiteral("cloudflare"), QStringLiteral("Cloudflare"), QStringLiteral("1.1.1.1"),
            QStringLiteral("cloudflare-dns.com")};
}

QStringList dnsProviders() {
    return {QStringLiteral("cloudflare"), QStringLiteral("google"), QStringLiteral("quad9"),
            QStringLiteral("adguard")};
}

QString usableResolvedAddress(const QStringList &addresses, bool allowPrivate) {
    auto inSubnet = [](const QHostAddress &address, const char *cidr) {
        return address.isInSubnet(QHostAddress::parseSubnet(QString::fromLatin1(cidr)));
    };
    static const char *const blockedPublicV4[] = {
        "0.0.0.0/8",       "10.0.0.0/8",     "100.64.0.0/10",  "127.0.0.0/8",
        "169.254.0.0/16",  "172.16.0.0/12",  "192.0.0.0/24",   "192.0.2.0/24",
        "192.168.0.0/16",  "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4",
        "240.0.0.0/4",
    };
    QString ipv6;
    for (const QString &raw : addresses) {
        QHostAddress address(raw.trimmed());
        if (address.isNull() || address.isMulticast() || address.isBroadcast())
            continue;
        if (address.protocol() == QAbstractSocket::IPv4Protocol) {
            const quint32 v4 = address.toIPv4Address();
            // 198.18.0.0/15 is reserved for benchmarking and is what Clash-style
            // fake-IP resolvers (including other TUN VPNs) hand out.
            if ((v4 & 0xFFFE0000u) == 0xC6120000u)
                continue;
            if (!allowPrivate) {
                bool blocked = false;
                for (const char *cidr : blockedPublicV4) {
                    if (inSubnet(address, cidr)) {
                        blocked = true;
                        break;
                    }
                }
                if (blocked)
                    continue;
            }
            return address.toString();
        }
        if (address.protocol() == QAbstractSocket::IPv6Protocol) {
            if (!allowPrivate &&
                (address.isLoopback() || address.isLinkLocal() || address.isSiteLocal() ||
                 address.isUniqueLocalUnicast() || inSubnet(address, "2001:db8::/32"))) {
                continue;
            }
            if (ipv6.isEmpty())
                ipv6 = address.toString();
        }
    }
    return ipv6;
}

QJsonObject buildSingBoxConfig(const QString &mode, const Session &session, const QString &country,
                               int proxyPort, const QString &proxyInbound, int apiPort,
                               const QString &apiSecret, const VpnOptions &options) {
    const QString cc = country.toUpper();
    const QString host = proxyHost(cc, session.isPremium());
    const bool tun = mode == "tun";

    const UpstreamProxy upstream = parseUpstreamProxy(options.upstreamProxy);
    const bool hasUpstream = upstream.configured && upstream.valid;
    const BypassList bypass = parseBypassList(options.bypassList);
    const bool hasBypass = !bypass.domains.isEmpty() || !bypass.cidrs.isEmpty();
    const int timeoutSec = qBound(5, options.connectTimeoutSec, 60);
    const QString connectTimeout = QStringLiteral("%1s").arg(timeoutSec);

    auto pinnedAddress = [](const QString &value) {
        const QString text = value.trimmed();
        QHostAddress address;
        return !text.isEmpty() && address.setAddress(text) ? text : QString();
    };
    const QString gatewayAddress = tun ? pinnedAddress(options.gatewayAddress) : QString();
    const bool gatewayPinned = !gatewayAddress.isEmpty();
    const QString upstreamAddress = tun ? pinnedAddress(options.upstreamAddress) : QString();
    QHostAddress upstreamLiteral;
    const bool upstreamIsIp = !upstream.host.isEmpty() && upstreamLiteral.setAddress(upstream.host);
    const bool upstreamPinned = upstreamIsIp || !upstreamAddress.isEmpty();
    const QString upstreamServer = upstreamAddress.isEmpty() ? upstream.host : upstreamAddress;

    QJsonObject tls{{"enabled", true}, {"server_name", host}};
    QJsonObject outbound{{"type", "http"}, {"tag", "zb"},
                         {"server", gatewayPinned ? gatewayAddress : host}, {"server_port", 443},
                         {"username", session.accessToken}, {"password", proxyPassword(cc)}, {"tls", tls},
                         // Free gateways can take several seconds to accept a
                         // connection; sing-box's default 5s dial timeout cuts
                         // off usable upstreams before they answer.
                         {"connect_timeout", connectTimeout}};
    if (tun && !gatewayPinned) {
        // Fall back to resolving the gateway through fixed-IP DoH when the
        // host resolver did not give us a usable public address (for example
        // because another VPN's fake-IP DNS intercepted it). When an upstream
        // proxy is configured the lookup goes through that hop too.
        outbound.insert("domain_resolver", hasUpstream ? "zb-bootstrap" : "bootstrap");
    }
    if (hasUpstream)
        outbound.insert("detour", "upstream");

    // TUN mode follows the Arman VPN / V2Ray client shape: the TUN device
    // captures all system traffic and hands it to Tomato's own local proxy
    // server (the mixed inbound below), which then dials the gateway. The
    // local hop keeps the TUN stack from dialing the gateway itself, where
    // on Windows the auto-detected outbound interface can be another VPN's
    // virtual adapter and the gateway connection loops or never leaves.
    const bool tunViaLocalProxy = tun && proxyPort > 0;
    const bool needsDirectBootstrap = tun && (hasUpstream ? !upstreamPinned : !gatewayPinned);
    const bool needsUpstreamBootstrap = tun && hasUpstream && !gatewayPinned;

    QJsonArray outbounds;
    outbounds.append(outbound);
    if (hasUpstream) {
        QJsonObject hop{{"tag", "upstream"},
                        {"type", upstream.scheme == "socks5" ? "socks" : "http"},
                        {"server", upstreamServer},
                        {"server_port", upstream.port},
                        {"connect_timeout", connectTimeout}};
        if (upstream.scheme == "socks5")
            hop.insert("version", "5");
        if (upstream.scheme == "https")
            hop.insert("tls", QJsonObject{{"enabled", true}, {"server_name", upstream.host}});
        if (!upstream.username.isEmpty())
            hop.insert("username", upstream.username);
        if (!upstream.password.isEmpty())
            hop.insert("password", upstream.password);
        if (tun && !upstreamPinned)
            hop.insert("domain_resolver", "bootstrap");
        outbounds.append(hop);
    }
    if (tunViaLocalProxy) {
        outbounds.append(QJsonObject{{"type", "socks"}, {"tag", "local-proxy"},
                                     {"server", "127.0.0.1"}, {"server_port", proxyPort},
                                     {"version", "5"}});
    }
    if (tun || hasBypass)
        outbounds.append(QJsonObject{{"type", "direct"}, {"tag", "direct"}});

    QString stack = options.tunStack.trimmed().toLower();
    if (!QStringList{"mixed", "system", "gvisor"}.contains(stack))
        stack = QStringLiteral("gvisor");
#if defined(Q_OS_LINUX)
    // The system and mixed stacks hand intercepted TCP connections back to a
    // local listener on the TUN address. Firewalls with a default-deny INPUT
    // policy (UFW) drop that loopback handshake, so Linux must use gVisor.
    stack = QStringLiteral("gvisor");
#endif
    const int mtu = options.tunMtu >= 1280 && options.tunMtu <= 1500 ? options.tunMtu : 1500;

    QJsonArray inbounds;
    if (tun) {
        // Keep sing-box's own gateway/upstream/bootstrap connections out of
        // the TUN routes at the OS level, not only via auto_detect_interface:
        // on a Windows machine with several virtual adapters (another VPN,
        // Hyper-V, VMware) interface auto-detection can bind the gateway
        // dial to the wrong adapter and TUN then captures its own upstream.
        // LAN ranges stay on the physical network, matching the private-IP
        // direct rule below.
        QJsonArray routeExclude{"192.168.0.0/16", "fc00::/7"};
        auto excludeAddress = [&routeExclude](const QString &address) {
            QHostAddress parsed;
            if (address.isEmpty() || !parsed.setAddress(address))
                return;
            const QString cidr = address + (parsed.protocol() == QAbstractSocket::IPv6Protocol
                                                ? QStringLiteral("/128")
                                                : QStringLiteral("/32"));
            if (!routeExclude.contains(cidr))
                routeExclude.append(cidr);
        };
        excludeAddress(gatewayAddress);
        if (hasUpstream)
            excludeAddress(upstreamAddress);
        if (needsDirectBootstrap)
            excludeAddress(QStringLiteral("1.1.1.1"));
        inbounds.append(QJsonObject{
            {"type", "tun"}, {"tag", "tun-in"},
            // Both families: without an IPv6 TUN address, IPv6-capable
            // networks bypass the tunnel (or strict_route blackholes them)
            // and apps that prefer IPv6 never connect through the VPN.
            {"address", QJsonArray{"172.31.255.1/30", "fdfe:dcba:9876::1/126"}},
            {"auto_route", true}, {"strict_route", options.tunStrictRoute},
            {"route_exclude_address", routeExclude}, {"mtu", mtu}, {"stack", stack}});
        if (tunViaLocalProxy) {
            inbounds.append(QJsonObject{
                {"type", "mixed"}, {"tag", "mixed-in"}, {"listen", "127.0.0.1"},
                {"listen_port", proxyPort}});
        }
    } else {
        const QString inbound = proxyInbound.trimmed().toLower();
        if (inbound == "http") {
            inbounds.append(QJsonObject{
                {"type", "http"}, {"tag", "http-in"}, {"listen", "127.0.0.1"},
                {"listen_port", proxyPort}});
        } else if (inbound == "socks5") {
            inbounds.append(QJsonObject{
                {"type", "socks"}, {"tag", "socks-in"}, {"listen", "127.0.0.1"},
                {"listen_port", proxyPort}});
        } else {
            inbounds.append(QJsonObject{
                {"type", "mixed"}, {"tag", "mixed-in"}, {"listen", "127.0.0.1"},
                {"listen_port", proxyPort}});
        }
    }

    QStringList bypassProcesses;
    if (tun) {
        for (const QString &name : options.tunBypassProcessNames) {
            const QString cleaned = name.trimmed();
            if (!cleaned.isEmpty() && !bypassProcesses.contains(cleaned))
                bypassProcesses << cleaned;
        }
    }

    QJsonArray rules;
    if (tun) {
        rules.append(QJsonObject{{"action", "sniff"}});
        // A local upstream VPN (for example Arman VPN's SOCKS proxy) has its
        // own internet connections. In TUN mode those connections would be
        // captured by us and chained back into the upstream, looping forever.
        // Send the upstream process's traffic straight out the physical
        // interface instead, before DNS interception can grab it too.
        if (!bypassProcesses.isEmpty()) {
            rules.append(QJsonObject{{"process_name", QJsonArray::fromStringList(bypassProcesses)},
                                     {"outbound", "direct"}});
        }
        // Intercept DNS from the TUN device before anything else so queries
        // can never leak or loop through the system resolver.
        rules.append(QJsonObject{{"protocol", "dns"}, {"action", "hijack-dns"}});
    }
    if (options.blockQuic)
        rules.append(QJsonObject{{"protocol", "quic"}, {"action", "reject"}});
    if (options.blockIpv6)
        rules.append(QJsonObject{{"ip_cidr", QJsonArray{"::/0"}}, {"action", "reject"}});
    if (!bypass.domains.isEmpty())
        rules.append(QJsonObject{{"domain_suffix", QJsonArray::fromStringList(bypass.domains)},
                                 {"outbound", "direct"}});
    if (!bypass.cidrs.isEmpty())
        rules.append(QJsonObject{{"ip_cidr", QJsonArray::fromStringList(bypass.cidrs)},
                                 {"outbound", "direct"}});
    if (tun)
        rules.append(QJsonObject{{"ip_is_private", true}, {"outbound", "direct"}});
    if (tunViaLocalProxy) {
        // Traffic that arrived through the local proxy server goes straight
        // to the gateway; everything else from the TUN falls through to the
        // local proxy as the final outbound. Without this rule the local
        // proxy's own traffic would loop back into itself forever. Bypass
        // and private-IP rules above still apply to local proxy clients.
        rules.append(QJsonObject{{"inbound", QJsonArray{"mixed-in"}}, {"outbound", "zb"}});
    }

    const QString requestedLogLevel = options.logLevel.trimmed().toLower();
    const QString logLevel = QStringList{"error", "warn", "info", "debug"}.contains(requestedLogLevel)
                                 ? requestedLogLevel
                                 : QStringLiteral("warn");
    QJsonObject config;
    config.insert("log", QJsonObject{{"level", logLevel}, {"timestamp", true}});
    config.insert("inbounds", inbounds);
    config.insert("outbounds", outbounds);
    config.insert("experimental", QJsonObject{{"clash_api", QJsonObject{
        {"external_controller", QStringLiteral("127.0.0.1:") + QString::number(apiPort)},
        {"secret", apiSecret}}}});

    if (tun) {
        const DnsProvider provider = dnsProvider(options.dnsProvider);
        QJsonArray dnsServers;
        if (needsDirectBootstrap) {
            dnsServers.append(QJsonObject{
                {"type", "https"}, {"tag", "bootstrap"}, {"server", "1.1.1.1"},
                {"tls", QJsonObject{{"enabled", true}, {"server_name", "cloudflare-dns.com"}}}});
        }
        if (needsUpstreamBootstrap) {
            dnsServers.append(QJsonObject{
                {"type", "https"}, {"tag", "zb-bootstrap"}, {"server", "1.1.1.1"}, {"detour", "upstream"},
                {"tls", QJsonObject{{"enabled", true}, {"server_name", "cloudflare-dns.com"}}}});
        }
        dnsServers.append(QJsonObject{
            {"type", "https"}, {"tag", "doh"}, {"server", provider.server}, {"detour", "zb"},
            {"tls", QJsonObject{{"enabled", true}, {"server_name", provider.serverName}}}});
        QJsonObject dns{{"servers", dnsServers}, {"final", "doh"}};
        if (options.blockIpv6)
            dns.insert("strategy", "ipv4_only");
        config.insert("dns", dns);
        QString defaultResolver = QStringLiteral("doh");
        if (needsDirectBootstrap)
            defaultResolver = QStringLiteral("bootstrap");
        else if (needsUpstreamBootstrap)
            defaultResolver = QStringLiteral("zb-bootstrap");
        QJsonObject route{{"auto_detect_interface", true},
                          {"default_domain_resolver", defaultResolver},
                          {"rules", rules},
                          {"final", tunViaLocalProxy ? "local-proxy" : "zb"}};
        if (!bypassProcesses.isEmpty())
            route.insert("find_process", true);
        config.insert("route", route);
    } else if (!rules.isEmpty()) {
        config.insert("route", QJsonObject{{"rules", rules}, {"final", "zb"}});
    }

    return config;
}

QString countryName(const QString &code) {
    const QString upper = code.toUpper();
    return countryMap().value(upper, upper);
}

QString countryFlag(const QString &code) {
    const QString cc = code.toUpper();
    if (cc.size() != 2)
        return {};
    QList<uint> codepoints;
    codepoints << 0x1F1E6u + static_cast<uint>(cc.at(0).unicode() - 'A');
    codepoints << 0x1F1E6u + static_cast<uint>(cc.at(1).unicode() - 'A');
    return QString::fromUcs4(codepoints.constData(), codepoints.size());
}

QString formatBytes(qint64 bytes) {
    if (bytes < 0)
        bytes = 0;
    if (bytes < 1000)
        return QStringLiteral("%1 B").arg(bytes);
    static const char *units[] = {"KB", "MB", "GB", "TB"};
    double value = bytes;
    int unit = -1;
    while (value >= 1000.0 && unit < 3) {
        value /= 1000.0;
        ++unit;
    }
    return QStringLiteral("%1 %2").arg(value, 0, 'f', 1).arg(QString::fromLatin1(units[unit]));
}

QString stripAnsi(QString text) {
    static const QRegularExpression osc(QStringLiteral("\\x1b\\][^\\x07\\x1b]*(?:\\x07|\\x1b\\\\)"));
    static const QRegularExpression csi(QStringLiteral("\\x1b\\[[0-9;?]*[ -/]*[@-~]"));
    static const QRegularExpression single(QStringLiteral("\\x1b[@-Z\\\\-_]"));
    text.remove(osc);
    text.remove(csi);
    text.remove(single);
    return text;
}

bool needsRefresh(const Session &session, qint64 nowMs, qint64 skewMs) {
    const qint64 exp = session.expiresAtMs();
    return exp <= 0 || exp - nowMs <= skewMs;
}

} // namespace zb

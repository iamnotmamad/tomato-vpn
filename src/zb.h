// Tomato VPN wire protocol: session, proxy credentials, puzzle solver, config.
#pragma once

#include <QByteArray>
#include <QDateTime>
#include <QJsonObject>
#include <QList>
#include <QMap>
#include <QString>
#include <QStringList>

namespace zb {

// Public API origin of the Tomato VPN service.
inline constexpr const char *ApiBase = "https://api.zoneblade.com";
// Free exit countries offered by the free plan, in display order.
inline constexpr const char *FreeCountries = "GB,DE,US,JP,AU";
// Exit countries featured first in pickers (the rest follow alphabetically).
inline constexpr const char *FeaturedCountries = "GB,US,DE,FR,ES,IT,NL,IE,SE,PL,CH,CA,BR,IN,JP,AU";

struct Session {
    QString deviceId;
    QString accessToken;
    QString accessTokenExpiresAt;
    QString refreshToken;
    QString plan = "free";
    QString accountEmail; // empty when the device is not linked to an account
    QString label;

    bool isValid() const { return !deviceId.isEmpty() && !accessToken.isEmpty() && !refreshToken.isEmpty(); }
    bool isPremium() const { return plan == "premium"; }
    QDateTime expiresAt() const;
    qint64 expiresAtMs() const;
    qint64 remainingMs(qint64 nowMs) const;

    QJsonObject toJson() const;
    static Session fromJson(const QJsonObject &object);
};

struct DeviceStatus {
    bool suspended = false;
    QStringList busyCountries;
    QStringList busyToday;
    QStringList slowCountries;

    static DeviceStatus fromJson(const QJsonObject &object);
};

// SHA-256(challenge:nonce) must have at least `bits` leading zero bits.
// Nonces are base36 strings tried in order 0, 1, 2, ...; returns "puzzle:challenge:nonce".
QString solvePuzzleToken(const QString &challenge, int bits);
QString puzzleNonce(const QString &challenge, int bits, quint64 *tried = nullptr);

QString proxyHost(const QString &country, bool premium);
QString proxyPassword(const QString &country);
QString basicAuth(const QString &username, const QString &password);
QStringList freeCountries();
QStringList featuredCountries();
QStringList allCountries();

// Optional upstream HTTP/SOCKS proxy (a local VPN client or remote proxy)
// that Tomato VPN's outbound is chained through.
struct UpstreamProxy {
    bool configured = false;
    bool valid = false;
    QString scheme; // socks5 | http | https
    QString host;
    int port = 0;
    QString username;
    QString password;
    QString display; // scheme://host:port, never includes credentials
    QString normalized;
    QString error;
};
UpstreamProxy parseUpstreamProxy(const QString &raw);

// Split-tunneling bypass entries: domains and IP ranges that skip Tomato VPN.
struct BypassList {
    QStringList domains;
    QStringList cidrs;
    QStringList invalid;
};
BypassList parseBypassList(const QString &raw);

// Extra VPN features layered on top of the Tomato VPN outbound.
struct VpnOptions {
    QString upstreamProxy;          // socks5://, socks5h://, http:// or https:// URL
    QString dnsProvider = "cloudflare"; // cloudflare | google | quad9 | adguard
    bool blockQuic = false;         // reject UDP 443 / QUIC so apps fall back to TCP
    bool blockIpv6 = false;         // reject IPv6 and resolve A records only
    QString bypassList;             // domains / IPs that go direct (split tunneling)
    int tunMtu = 1500;              // TUN interface MTU (1280-1500)
    QString tunStack = "gvisor";    // mixed | system | gvisor
    bool tunStrictRoute = true;     // strict route in TUN mode
    int connectTimeoutSec = 20;     // outbound dial timeout (5-60 s)
    QString logLevel = "warn";      // error | warn | info | debug
    // Optional pre-resolved public addresses for TUN mode. When set, the
    // outbound dials the address directly while keeping the original hostname
    // for TLS SNI, so it does not need sing-box's bootstrap DoH resolver.
    QString gatewayAddress;
    QString upstreamAddress;
    // Local upstream VPN/proxy processes that must bypass the TUN. Their own
    // outbound connections would otherwise be captured by our tunnel and
    // routed back into the upstream proxy, creating a loop.
    QStringList tunBypassProcessNames;
};

// Process names listening on a loopback host:port (the local upstream proxy),
// used to keep the upstream's own traffic out of TUN mode.
QStringList localListenProcessNames(const QString &host, int port);

// The DoH resolver used in tunnel mode.
struct DnsProvider {
    QString key;
    QString label;
    QString server;
    QString serverName;
};
DnsProvider dnsProvider(const QString &key);
QStringList dnsProviders();

// Pick a routable address from system DNS results. Fake-IP answers in
// 198.18.0.0/15 (used by other TUN VPNs) are always ignored; public gateway
// lookups also reject private/loopback addresses. IPv4 is preferred.
QString usableResolvedAddress(const QStringList &addresses, bool allowPrivate);

// Generates the sing-box config for "proxy" (one loopback inbound: "http",
// "socks5" or "mixed") or "tun" (system-wide VPN). `apiPort` is the Clash API
// used to reload credentials.
QJsonObject buildSingBoxConfig(const QString &mode, const Session &session, const QString &country,
                               int proxyPort, const QString &proxyInbound, int apiPort,
                               const QString &apiSecret, const VpnOptions &options = VpnOptions());

QString countryName(const QString &code);
QString countryFlag(const QString &code);
QString formatBytes(qint64 bytes);
// Remove terminal colour/control escape sequences from engine output.
QString stripAnsi(QString text);

qint64 parseIsoMs(const QString &text);
qint64 jwtExpMs(const QString &jwt);
bool needsRefresh(const Session &session, qint64 nowMs, qint64 skewMs);

} // namespace zb

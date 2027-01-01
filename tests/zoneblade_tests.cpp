#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHostAddress>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocalServer>
#include <QLocalSocket>
#include <QMap>
#include <QProcess>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickItem>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QRegularExpression>
#include <QSet>
#include <QSettings>
#include <QSignalSpy>
#include <QSemaphore>
#include <QTcpServer>
#include <QTcpSocket>
#include <QTemporaryDir>
#include <QThread>
#include <QUrl>
#include <QtTest>

#include <memory>

#include "apiclient.h"
#include "backend.h"
#include "cli.h"
#include "engine.h"
#include "systemproxy.h"
#include "theme.h"
#include "translator.h"
#include "updatemanager.h"
#include "zb.h"

namespace {

bool write(const QString &path, const QByteArray &contents) {
    QDir().mkpath(QFileInfo(path).absolutePath());
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(contents) == contents.size();
}

int lines(const QString &path) {
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll().count('\n') : 0;
}

QByteArray contents(const QString &path) {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return {};
    return file.readAll();
}

bool canConnect(quint16 port) {
    QTcpSocket socket;
    socket.connectToHost(QHostAddress::LocalHost, port);
    const bool connected = socket.waitForConnected(400);
    socket.abort();
    return connected;
}

// The window's item with this objectName. What a Repeater, ListView or Loader
// makes isn't a QObject child of the window, so findChild never finds it; walk
// the items instead. Popups aren't items: find those with findChild.
QQuickItem *item(QQuickItem *from, const QString &name) {
    for (auto *child : from->childItems()) {
        if (child->objectName() == name)
            return child;
        if (auto *found = item(child, name))
            return found;
    }
    return nullptr;
}

// A hyprctl that answers with response.json beside it and counts its calls.
QString fakeHyprctl(const QString &directory) {
    const QString command = directory + "/hyprctl";
    write(command, "#!/bin/bash\necho >> '" + directory.toUtf8() + "/calls'\ncat '" + directory.toUtf8()
                       + "/response.json'\n");
    QFile::setPermissions(command, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
    return command;
}

#if defined(Q_OS_LINUX)
struct PathRestorer {
    QByteArray oldPath = qgetenv("PATH");
    ~PathRestorer() { qputenv("PATH", oldPath); }
};

bool installFakeSystemProxyTools(const QString &bin, const QString &logPath, int gsettingsExit = 0) {
    if (!QDir().mkpath(bin))
        return false;
    const QList<QPair<QString, int>> tools{{"gsettings", gsettingsExit},
                                           {"systemctl", 0},
                                           {"dbus-update-activation-environment", 0},
                                           {"hyprctl", 0}};
    for (const auto &tool : tools) {
        const QString path = bin + "/" + tool.first;
        QByteArray script = "#!/bin/sh\n";
        script += "printf '%s' '" + tool.first.toUtf8() + "' >> '" + logPath.toUtf8() + "'\n";
        script += "for arg in \"$@\"; do printf '|%s' \"$arg\" >> '" + logPath.toUtf8() + "' ; done\n";
        script += "printf '\\n' >> '" + logPath.toUtf8() + "'\n";
        if (tool.first == "hyprctl")
            script += "printf 'ok\\n'\n";
        script += "exit " + QByteArray::number(tool.second) + "\n";
        if (!write(path, script)
            || !QFile::setPermissions(path, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner))
            return false;
    }
    return true;
}
#endif

QJsonObject readCatalog(const QString &path) {
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? QJsonDocument::fromJson(file.readAll()).object() : QJsonObject();
}

// The placeholders in a text, sorted: %1 to %99, and the count (%n, %Ln).
QStringList placeholders(const QString &text) {
    static const QRegularExpression placeholder("%L?(?:[1-9][0-9]?|n)");
    QStringList found;
    for (auto it = placeholder.globalMatch(text); it.hasNext();)
        found << it.next().captured();
    found.sort();
    return found;
}

// Every text the sources hand to qsTr() or tr(), and whether a call passes it
// a count. It walks the code a token at a time, so a string never hides a
// comment or the other way round, C++'s adjacent literals join, and QML's
// single quotes count. A text that isn't a literal can't be in a catalog.
QMap<QString, bool> translatables(const QString &folder, QStringList *problems) {
    QMap<QString, bool> found;
    for (const QFileInfo &info : QDir(folder).entryInfoList({"*.qml", "*.js", "*.cpp", "*.h"}, QDir::Files)) {
        QFile file(info.filePath());
        if (!file.open(QIODevice::ReadOnly))
            continue;
        const QString code = QString::fromUtf8(file.readAll());
        qsizetype i = 0;
        auto literal = [&](QString *text) {
            const QChar quote = code[i++];
            for (; i < code.size() && code[i] != quote; ++i) {
                if (code[i] == '\\' && i + 1 < code.size()) {
                    const QChar escaped = code[++i];
                    const int digits = escaped == 'u' ? 4 : escaped == 'x' ? 2 : 0;
                    bool hex = false;
                    const ushort unit = code.mid(i + 1, digits).toUShort(&hex, 16);
                    if (digits && hex) {
                        *text += QChar(unit);
                        i += digits;
                    } else {
                        *text += escaped == 'n' ? QChar('\n') : escaped == 't' ? QChar('\t') : escaped;
                    }
                } else {
                    *text += code[i];
                }
            }
            ++i;
        };
        auto skipSpace = [&] {
            while (i < code.size() && code[i].isSpace())
                ++i;
        };
        while (i < code.size()) {
            const QChar c = code[i];
            if (code.mid(i, 2) == "//") {
                i = code.indexOf('\n', i);
                if (i < 0)
                    break;
            } else if (code.mid(i, 2) == "/*") {
                i = code.indexOf("*/", i + 2);
                if (i < 0)
                    break;
                i += 2;
            } else if (c == '"' || c == '\'') {
                QString skipped;
                literal(&skipped);
            } else if (c.isLetter() || c == '_') {
                const qsizetype start = i;
                while (i < code.size() && (code[i].isLetterOrNumber() || code[i] == '_'))
                    ++i;
                const QString word = code.mid(start, i - start);
                skipSpace();
                if ((word != "qsTr" && word != "tr") || i >= code.size() || code[i] != '(')
                    continue;
                ++i;
                skipSpace();
                if (i >= code.size() || (code[i] != '"' && code[i] != '\'')) {
                    *problems << info.fileName() + ": not a literal: " + code.mid(start, 40);
                    continue;
                }
                QString text;
                do {
                    literal(&text);
                    skipSpace();
                } while (i < code.size() && code[i] == '"');
                // The arguments after the text, to the call's closing parenthesis.
                int depth = 0, commas = 0;
                while (i < code.size()) {
                    const QChar d = code[i];
                    if (d == '"' || d == '\'') {
                        QString skipped;
                        literal(&skipped);
                        continue;
                    }
                    if (d == '(' || d == '[' || d == '{')
                        ++depth;
                    else if ((d == ')' || d == ']' || d == '}') && depth-- == 0)
                        break;
                    else if (d == ',' && depth == 0)
                        ++commas;
                    ++i;
                }
                found[text] = found.value(text) || commas >= 2;
            } else {
                ++i;
            }
        }
    }
    return found;
}

QByteArray isoFromNow(qint64 seconds) {
    return QDateTime::currentDateTimeUtc().addSecs(seconds).toString("yyyy-MM-ddTHH:mm:ss.zzzZ").toLatin1();
}

// A tiny HTTP stub of the Tomato VPN device API, so backend flows can run in
// tests without touching the real service.
class FakeApi : public QObject {
public:
    struct Request {
        QByteArray method;
        QString path;
        QMap<QByteArray, QByteArray> headers;
        QByteArray body;
    };

    QTcpServer server;
    QList<Request> requests;
    QHash<QTcpSocket *, QByteArray> buffers;
    bool puzzleRateLimited = false;
    QString accessToken = "at-1";
    QString refreshToken = "rt-1";
    int refreshCount = 0;
    int signOutCount = 0;
    QString challenge = "zb-test-challenge-0001";
    int bits = 8;
    QString plan = "free";

    FakeApi() {
        bool ok = server.listen(QHostAddress::LocalHost, 0);
        Q_UNUSED(ok)
        connect(&server, &QTcpServer::newConnection, this, [this] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                buffers.insert(socket, QByteArray());
                connect(socket, &QTcpSocket::readyRead, this, [this, socket] { onReadyRead(socket); });
                connect(socket, &QTcpSocket::disconnected, this, [this, socket] {
                    buffers.remove(socket);
                    socket->deleteLater();
                });
            }
        });
    }

    ~FakeApi() override {
        server.close();
        for (QTcpSocket *socket : server.findChildren<QTcpSocket *>())
            socket->abort();
    }

    QString baseUrl() const { return QStringLiteral("http://127.0.0.1:%1").arg(server.serverPort()); }

    int count(const QString &path) const {
        int n = 0;
        for (const Request &request : requests)
            if (request.path == path)
                ++n;
        return n;
    }

    const Request *last(const QString &path) const {
        for (int i = requests.size() - 1; i >= 0; --i)
            if (requests.at(i).path == path)
                return &requests.at(i);
        return nullptr;
    }

    QByteArray lastAuth(const QString &path) const {
        const Request *request = last(path);
        return request ? request->headers.value("authorization") : QByteArray();
    }

    QJsonObject sessionJson(const QString &deviceId, const QString &access, const QString &refresh) const {
        return QJsonObject{
            {"deviceId", deviceId},
            {"accessToken", access},
            {"accessTokenExpiresAt", QString::fromLatin1(isoFromNow(900))},
            {"refreshToken", refresh},
            {"plan", plan},
            {"account", QJsonValue::Null},
        };
    }

private:
    bool tokenAccepted(const QString &token) const {
        return token == accessToken || token.startsWith("at-");
    }

    void respond(QTcpSocket *socket, int status, const QByteArray &body, const QByteArray &reason = "OK") const {
        const QByteArray head = "HTTP/1.1 " + QByteArray::number(status) + ' ' + reason + "\r\n"
                                "Content-Type: application/json\r\n"
                                "Content-Length: " + QByteArray::number(body.size()) + "\r\n"
                                "Connection: close\r\n\r\n";
        socket->write(head + body);
        socket->flush();
        socket->disconnectFromHost();
    }

    void onReadyRead(QTcpSocket *socket) {
        QByteArray &buffer = buffers[socket];
        buffer += socket->readAll();
        const int headerEnd = buffer.indexOf("\r\n\r\n");
        if (headerEnd < 0)
            return;
        const QByteArray head = buffer.left(headerEnd);
        const QList<QByteArray> lines = head.split('\n');
        if (lines.isEmpty())
            return;
        Request request;
        const QList<QByteArray> firstLine = lines.first().trimmed().split(' ');
        if (firstLine.size() >= 2) {
            request.method = firstLine.at(0);
            const QString target = QString::fromLatin1(firstLine.at(1));
            if (target.startsWith("http://") || target.startsWith("https://"))
                request.path = QUrl(target).path();
            else
                request.path = target;
        }
        for (int i = 1; i < lines.size(); ++i) {
            const QByteArray line = lines.at(i).trimmed();
            const int colon = line.indexOf(':');
            if (colon > 0)
                request.headers.insert(line.left(colon).trimmed().toLower(), line.mid(colon + 1).trimmed());
        }
        const int contentLength = request.headers.value("content-length").toInt();
        if (buffer.size() < headerEnd + 4 + contentLength)
            return;
        request.body = buffer.mid(headerEnd + 4, contentLength);
        buffer.clear();
        requests.append(request);
        dispatch(socket, request);
    }

    bool requireAuth(QTcpSocket *socket, const Request &request) {
        const QByteArray auth = request.headers.value("authorization");
        if (!auth.startsWith("Bearer ")) {
            respond(socket, 401, R"({"detail":"signed out"})", "Unauthorized");
            return false;
        }
        const QString token = QString::fromLatin1(auth.mid(7));
        if (!tokenAccepted(token)) {
            respond(socket, 401, R"({"detail":"signed out"})", "Unauthorized");
            return false;
        }
        return true;
    }

    void dispatch(QTcpSocket *socket, const Request &request) {
        const QJsonObject body = QJsonDocument::fromJson(request.body).object();
        if (request.method == "POST" && request.path == "/api/v1/devices/puzzle") {
            if (puzzleRateLimited) {
                respond(socket, 403,
                        R"({"detail":"Too many new installs right now. Try again in a little while."})", "Forbidden");
                return;
            }
            const QJsonObject object{{"challenge", challenge}, {"bits", bits}};
            respond(socket, 200, QJsonDocument(object).toJson(QJsonDocument::Compact));
            return;
        }
        if (request.method == "POST" && request.path == "/api/v1/devices") {
            if (body.value("humanToken").toString().isEmpty() || body.value("label").toString().isEmpty()) {
                respond(socket, 400, R"({"detail":"label and humanToken are required"})", "Bad Request");
                return;
            }
            accessToken = "at-1";
            refreshToken = "rt-1";
            const QJsonObject object = sessionJson("dev-own-001", accessToken, refreshToken);
            respond(socket, 200, QJsonDocument(object).toJson(QJsonDocument::Compact));
            return;
        }
        if (request.method == "POST" && request.path == "/api/v1/devices/refresh") {
            if (body.value("refreshToken").toString() != refreshToken) {
                respond(socket, 401, R"({"detail":"signed out"})", "Unauthorized");
                return;
            }
            ++refreshCount;
            accessToken = "at-2";
            refreshToken = "rt-2";
            const QJsonObject object = sessionJson("dev-own-001", accessToken, refreshToken);
            respond(socket, 200, QJsonDocument(object).toJson(QJsonDocument::Compact));
            return;
        }
        if (request.method == "GET" && request.path == "/api/v1/devices/current") {
            if (!requireAuth(socket, request))
                return;
            const QJsonObject status{
                {"suspended", false},
                {"fairUse", "ok"},
                {"busyCountries", QJsonArray{"US"}},
                {"busyToday", QJsonArray{}},
                {"slowCountries", QJsonArray{"JP"}},
                {"usedUp", false},
            };
            const QJsonObject object{
                {"deviceId", "dev-own-001"},
                {"plan", plan},
                {"account", QJsonValue::Null},
                {"status", status},
            };
            respond(socket, 200, QJsonDocument(object).toJson(QJsonDocument::Compact));
            return;
        }
        if (request.method == "POST" && request.path == "/api/v1/devices/current/link-code") {
            if (!requireAuth(socket, request))
                return;
            const QJsonObject object{
                {"code", "ABCD-EFGH"},
                {"expiresAt", QString::fromLatin1(isoFromNow(300))},
                {"signInUrl", "https://zoneblade.com/link?code=ABCD-EFGH"},
            };
            respond(socket, 200, QJsonDocument(object).toJson(QJsonDocument::Compact));
            return;
        }
        if (request.method == "POST" && request.path == "/api/v1/devices/current/sign-out") {
            if (!requireAuth(socket, request))
                return;
            ++signOutCount;
            respond(socket, 204, QByteArray(), "No Content");
            return;
        }
        respond(socket, 404, R"({"detail":"not found"})", "Not Found");
    }
};

} // namespace

class ZoneBladeTests : public QObject {
    Q_OBJECT

private slots:
    void initTestCase() { QQuickStyle::setStyle("Material"); }

    // -----------------------------------------------------------------------
    // Protocol helpers

    void puzzleSolverFindsALeadingZeroHash() {
        const QString challenge = "zb-unit-challenge-42";
        for (int bits : {1, 5, 8}) {
            quint64 tried = 0;
            const QString nonce = zb::puzzleNonce(challenge, bits, &tried);
            QVERIFY(!nonce.isEmpty());
            QVERIFY(tried >= 1);
            const QByteArray digest = QCryptographicHash::hash((challenge + ":" + nonce).toUtf8(), QCryptographicHash::Sha256);
            const int fullBytes = bits / 8;
            for (int i = 0; i < fullBytes; ++i)
                QCOMPARE(static_cast<quint8>(digest.at(i)), quint8(0));
            const int remaining = bits % 8;
            if (remaining) {
                const quint8 mask = static_cast<quint8>(0xFF << (8 - remaining));
                QCOMPARE(static_cast<quint8>(digest.at(fullBytes)) & mask, quint8(0));
            }
            QCOMPARE(zb::solvePuzzleToken(challenge, bits), "puzzle:" + challenge + ":" + nonce);
        }
        // Base36: nonce 10 is "a", not "10".
        QVERIFY(zb::puzzleNonce(challenge, 1).contains(QRegularExpression("^[0-9a-z]+$")));
    }

    void proxyCredentialsAndHosts() {
        QCOMPARE(zb::proxyHost("gb", false), QString("gb.free.zoneblade.com"));
        QCOMPARE(zb::proxyHost("DE", true), QString("de.gw.zoneblade.com"));
        QCOMPARE(zb::proxyPassword("jp"), QString("country-JP"));
        QCOMPARE(zb::basicAuth("user", "country-GB"),
                 QString::fromLatin1(QByteArray("user:country-GB").toBase64()));
        QCOMPARE(zb::freeCountries(), QStringList({"GB", "DE", "US", "JP", "AU"}));
        QCOMPARE(zb::countryName("GB"), QString("United Kingdom"));
        QCOMPARE(zb::countryFlag("GB"), QString::fromUcs4(U"\U0001F1EC\U0001F1E7"));
        QCOMPARE(zb::formatBytes(126039933), QString("126.0 MB"));
        QCOMPARE(zb::formatBytes(1000000000), QString("1.0 GB"));
        QCOMPARE(zb::formatBytes(999), QString("999 B"));

        // The full exit list from the browser extension, with UTF-8 names.
        const QStringList all = zb::allCountries();
        QCOMPARE(all.size(), 180);
        QCOMPARE(QSet<QString>(all.begin(), all.end()).size(), 180);
        QVERIFY(all.contains("FR"));
        QVERIFY(zb::allCountries().contains("XK"));
        QCOMPARE(zb::countryName("FR"), QString("France"));
        QCOMPARE(zb::countryName("CW"), QString::fromUtf8("Curaçao"));
        QCOMPARE(zb::countryName("TR"), QString::fromUtf8("Türkiye"));
        QCOMPARE(zb::countryName("ZZ"), QString("ZZ"));
        QCOMPARE(zb::featuredCountries().first(), QString("GB"));
        QVERIFY(zb::featuredCountries().contains("AU"));
        for (const QString &code : zb::freeCountries())
            QVERIFY(zb::featuredCountries().contains(code));
    }

    void resolvedAddressSelectionRejectsFakeIps() {
        QCOMPARE(zb::usableResolvedAddress({"198.18.0.10", "63.183.77.25"}, false),
                 QString("63.183.77.25"));
        QVERIFY(zb::usableResolvedAddress({"198.18.0.9", "198.19.0.1"}, false).isEmpty());
        // Fake-IP ranges are rejected even for local upstream proxies.
        QCOMPARE(zb::usableResolvedAddress({"198.18.0.10", "127.0.0.1"}, true),
                 QString("127.0.0.1"));
        QCOMPARE(zb::usableResolvedAddress({"127.0.0.1"}, false), QString());
        QVERIFY(zb::usableResolvedAddress({"192.168.1.20", "10.0.0.5"}, false).isEmpty());
        QCOMPARE(zb::usableResolvedAddress({"192.168.1.20"}, true), QString("192.168.1.20"));
        // Prefer IPv4, but keep a usable IPv6 address as a fallback.
        QCOMPARE(zb::usableResolvedAddress({"2001:4860:4860::8888", "63.183.77.25"}, false),
                 QString("63.183.77.25"));
        QCOMPARE(zb::usableResolvedAddress({"2001:4860:4860::8888"}, false),
                 QString("2001:4860:4860::8888"));
    }

    void controlServerClientReadsReplies() {
        struct LocalServerThread : QThread {
            QString name;
            QSemaphore ready;
            bool listening = false;

            void run() override {
                QLocalServer server;
                listening = server.listen(name);
                if (listening) {
                    QObject::connect(&server, &QLocalServer::newConnection, &server, [&server] {
                        while (QLocalSocket *socket = server.nextPendingConnection()) {
                            auto buffer = std::make_shared<QByteArray>();
                            QObject::connect(socket, &QLocalSocket::readyRead, socket, [socket, buffer] {
                                buffer->append(socket->readAll());
                                if (!buffer->contains('\n'))
                                    return;
                                socket->write("Tomato VPN test\n");
                                socket->flush();
                                socket->disconnectFromServer();
                            });
                            QObject::connect(socket, &QLocalSocket::disconnected, socket,
                                             &QObject::deleteLater);
                        }
                    });
                }
                ready.release();
                if (listening)
                    exec();
            }
        };

        const QString name =
            QStringLiteral("zb-test-cli-%1").arg(QCoreApplication::applicationPid());
        QLocalServer::removeServer(name);
        const QByteArray oldName = qgetenv("TOMATO_CONTROL_SOCKET");
        qputenv("TOMATO_CONTROL_SOCKET", name.toUtf8());

        LocalServerThread server;
        server.name = name;
        server.start();
        server.ready.acquire();
        const bool listening = server.listening;
        const QString response =
            listening ? queryControlServer(QStringLiteral("status"), 2000) : QString();
        if (server.isRunning()) {
            server.quit();
            server.wait();
        }
        QLocalServer::removeServer(name);
        if (oldName.isEmpty())
            qunsetenv("TOMATO_CONTROL_SOCKET");
        else
            qputenv("TOMATO_CONTROL_SOCKET", oldName);

        QVERIFY(listening);
        QCOMPARE(response, QStringLiteral("Tomato VPN test"));
    }

    void upstreamProxyParsesSchemesAndCredentials() {
        const zb::UpstreamProxy none = zb::parseUpstreamProxy("  ");
        QVERIFY(!none.configured);
        QVERIFY(!none.valid);

        const zb::UpstreamProxy direct = zb::parseUpstreamProxy("socks5://127.0.0.1:1080");
        QVERIFY(direct.configured);
        QVERIFY(direct.valid);
        QCOMPARE(direct.scheme, QString("socks5"));
        QCOMPARE(direct.host, QString("127.0.0.1"));
        QCOMPARE(direct.port, 1080);
        QCOMPARE(direct.display, QString("socks5://127.0.0.1:1080"));
        QCOMPARE(direct.normalized, QString("socks5://127.0.0.1:1080"));
        QVERIFY(direct.error.isEmpty());

        // socks:// and socks5h:// are aliases for socks5; bare host:port works.
        QCOMPARE(zb::parseUpstreamProxy("socks://proxy.example:1081").scheme, QString("socks5"));
        QCOMPARE(zb::parseUpstreamProxy("socks5h://proxy.example:1081").scheme, QString("socks5"));
        const zb::UpstreamProxy bare = zb::parseUpstreamProxy("proxy.example:1080");
        QVERIFY(bare.valid);
        QCOMPARE(bare.scheme, QString("socks5"));
        QCOMPARE(bare.normalized, QString("socks5://proxy.example:1080"));

        // Credentials are kept for sing-box but never shown in display/summary.
        const zb::UpstreamProxy auth =
            zb::parseUpstreamProxy("socks5h://user:p%40ss@proxy.example:1080");
        QVERIFY(auth.valid);
        QCOMPARE(auth.scheme, QString("socks5"));
        QCOMPARE(auth.username, QString("user"));
        QCOMPARE(auth.password, QString("p@ss"));
        QCOMPARE(auth.display, QString("socks5://proxy.example:1080"));
        QVERIFY(!auth.display.contains("user"));
        QVERIFY(!auth.normalized.contains("p@ss"));
        QVERIFY(auth.normalized.contains("user:p%40ss@proxy.example:1080"));

        QCOMPARE(zb::parseUpstreamProxy("HTTP://proxy.example:3128").scheme, QString("http"));
        QCOMPARE(zb::parseUpstreamProxy("HTTPS://secure.example:443").scheme, QString("https"));
        const zb::UpstreamProxy userOnly = zb::parseUpstreamProxy("socks5://alice@proxy.example:1080");
        QVERIFY(userOnly.valid);
        QCOMPARE(userOnly.username, QString("alice"));
        QVERIFY(userOnly.password.isEmpty());
        QCOMPARE(userOnly.normalized, QString("socks5://alice@proxy.example:1080"));

        // IPv6 literals keep their brackets and are normalized.
        const zb::UpstreamProxy v6 = zb::parseUpstreamProxy("socks5://[::1]:1080");
        QVERIFY(v6.valid);
        QCOMPARE(v6.host, QString("::1"));
        QCOMPARE(v6.port, 1080);
        QCOMPARE(v6.display, QString("socks5://[::1]:1080"));

        for (const QString &bad : {QString("ftp://host:21"), QString("socks5://"), QString("socks5://host"),
                                   QString("socks5://host:99999"), QString("socks5://host:1080/path"),
                                   QString("socks5://host:1080?x=1"), QString("socks5://host:1080#frag")}) {
            const zb::UpstreamProxy parsed = zb::parseUpstreamProxy(bad);
            QVERIFY2(parsed.configured, qPrintable(bad));
            QVERIFY2(!parsed.valid, qPrintable(bad));
            QVERIFY2(!parsed.error.isEmpty(), qPrintable(bad));
        }
    }

    void bypassListParsesDomainsAndRanges() {
        const zb::BypassList empty = zb::parseBypassList("  \n# only a comment\n");
        QVERIFY(empty.domains.isEmpty());
        QVERIFY(empty.cidrs.isEmpty());
        QVERIFY(empty.invalid.isEmpty());

        const zb::BypassList parsed = zb::parseBypassList(
            "example.com, *.local .internal\n# bank and home lan\n"
            "192.168.0.0/16\n10.1.2.3\n2001:db8::/32\nEXAMPLE.com example.com\n");
        QCOMPARE(parsed.domains, QStringList({"example.com", "local", "internal"}));
        QCOMPARE(parsed.cidrs, QStringList({"192.168.0.0/16", "10.1.2.3/32", "2001:db8::/32"}));
        QVERIFY(parsed.invalid.isEmpty());

        const zb::BypassList bad = zb::parseBypassList(
            "good.example, bad_domain, 999.1.2.3, 10.0.0.0/33, 2001:db8::/129, host/path\n");
        QCOMPARE(bad.domains, QStringList({"good.example"}));
        QVERIFY(bad.cidrs.isEmpty());
        QCOMPARE(bad.invalid, QStringList({"bad_domain", "999.1.2.3", "10.0.0.0/33", "2001:db8::/129", "host/path"}));
    }

    void dnsProviderChoices() {
        QCOMPARE(zb::dnsProviders(), QStringList({"cloudflare", "google", "quad9", "adguard"}));
        const zb::DnsProvider cf = zb::dnsProvider("cloudflare");
        QCOMPARE(cf.label, QString("Cloudflare"));
        QCOMPARE(cf.server, QString("1.1.1.1"));
        QCOMPARE(cf.serverName, QString("cloudflare-dns.com"));
        const zb::DnsProvider google = zb::dnsProvider("Google");
        QCOMPARE(google.key, QString("google"));
        QCOMPARE(google.server, QString("8.8.8.8"));
        QCOMPARE(google.serverName, QString("dns.google"));
        const zb::DnsProvider quad9 = zb::dnsProvider("quad9");
        QCOMPARE(quad9.server, QString("9.9.9.9"));
        QCOMPARE(quad9.serverName, QString("dns.quad9.net"));
        const zb::DnsProvider adguard = zb::dnsProvider("adguard");
        QCOMPARE(adguard.server, QString("94.140.14.14"));
        QCOMPARE(adguard.serverName, QString("dns.adguard-dns.com"));
        // Unknown keys fall back to Cloudflare.
        QCOMPARE(zb::dnsProvider("nonsense").key, QString("cloudflare"));
    }

    void sessionParsesAndRoundTrips() {
        const QJsonObject object{
            {"deviceId", "dev-123"},
            {"accessToken", "header.eyJleHAiOjE4MDAwMDAwMDB9.signature"},
            {"accessTokenExpiresAt", "2026-12-28T08:30:42.713Z"},
            {"refreshToken", "rt-123"},
            {"plan", "premium"},
            {"account", QJsonObject{{"email", "someone@example.com"}}},
        };
        const zb::Session session = zb::Session::fromJson(object);
        QVERIFY(session.isValid());
        QVERIFY(session.isPremium());
        QCOMPARE(session.deviceId, QString("dev-123"));
        QCOMPARE(session.accountEmail, QString("someone@example.com"));
        QCOMPARE(session.expiresAtMs(), QDateTime::fromString("2026-12-28T08:30:42.713Z", Qt::ISODateWithMs).toMSecsSinceEpoch());
        QVERIFY(session.remainingMs(session.expiresAtMs() - 1000) == 1000);

        const zb::Session round = zb::Session::fromJson(session.toJson());
        QCOMPARE(round.deviceId, session.deviceId);
        QCOMPARE(round.accessToken, session.accessToken);
        QCOMPARE(round.refreshToken, session.refreshToken);
        QCOMPARE(round.plan, session.plan);
        QCOMPARE(round.accountEmail, session.accountEmail);

        // JWT expiry fallback when no explicit expiry is stored.
        zb::Session jwtOnly;
        jwtOnly.deviceId = "dev-jwt";
        jwtOnly.refreshToken = "rt";
        jwtOnly.accessToken = "h.eyJleHAiOjE4MDAwMDAwMDB9.s";
        QCOMPARE(jwtOnly.expiresAtMs(), qint64(1800000000000LL));

        QVERIFY(zb::needsRefresh(jwtOnly, 1800000000000LL - 60000, 60000));
        QVERIFY(!zb::needsRefresh(jwtOnly, 1800000000000LL - 60001, 60000));

        QCOMPARE(zb::parseIsoMs(""), 0);
        QCOMPARE(zb::parseIsoMs("not a date"), 0);
    }

    void deviceStatusParse() {
        const QJsonObject statusObject{
            {"suspended", false},
            {"busyCountries", QJsonArray{"US"}},
            {"slowCountries", QJsonArray{"JP", "AU"}},
        };
        const zb::DeviceStatus status = zb::DeviceStatus::fromJson(statusObject);
        QCOMPARE(status.busyCountries, QStringList({"US"}));
        QCOMPARE(status.slowCountries, QStringList({"JP", "AU"}));
        QVERIFY(!status.suspended);
        QVERIFY(status.busyToday.isEmpty());

        // Usage/fair-use fields sent by older servers are ignored: the client
        // neither displays nor enforces a monthly usage limit.
        const QJsonObject legacyStatus{
            {"suspended", false},
            {"fairUse", "stop"},
            {"usedUp", true},
        };
        const zb::DeviceStatus legacy = zb::DeviceStatus::fromJson(legacyStatus);
        QVERIFY(!legacy.suspended);
        QVERIFY(legacy.busyCountries.isEmpty());
    }

    void singBoxConfigForProxy() {
        zb::Session session;
        session.deviceId = "dev-1";
        session.accessToken = "token-abc";
        session.refreshToken = "rt";
        const QJsonObject config =
            zb::buildSingBoxConfig("proxy", session, "GB", 17890, "mixed", 19090, "api-secret");
        const QJsonArray inbounds = config.value("inbounds").toArray();
        QCOMPARE(inbounds.size(), 1);
        const QJsonObject mixedInbound = inbounds.at(0).toObject();
        QCOMPARE(mixedInbound.value("type").toString(), QString("mixed"));
        QCOMPARE(mixedInbound.value("tag").toString(), QString("mixed-in"));
        QCOMPARE(mixedInbound.value("listen").toString(), QString("127.0.0.1"));
        QCOMPARE(mixedInbound.value("listen_port").toInt(), 17890);

        const QJsonObject httpConfig =
            zb::buildSingBoxConfig("proxy", session, "GB", 17891, "http", 19090, "api-secret");
        const QJsonArray httpInbounds = httpConfig.value("inbounds").toArray();
        QCOMPARE(httpInbounds.size(), 1);
        QCOMPARE(httpInbounds.at(0).toObject().value("type").toString(), QString("http"));
        QCOMPARE(httpInbounds.at(0).toObject().value("tag").toString(), QString("http-in"));
        QCOMPARE(httpInbounds.at(0).toObject().value("listen_port").toInt(), 17891);

        const QJsonObject socksConfig =
            zb::buildSingBoxConfig("proxy", session, "GB", 17892, "socks5", 19090, "api-secret");
        const QJsonArray socksInbounds = socksConfig.value("inbounds").toArray();
        QCOMPARE(socksInbounds.size(), 1);
        QCOMPARE(socksInbounds.at(0).toObject().value("type").toString(), QString("socks"));
        QCOMPARE(socksInbounds.at(0).toObject().value("tag").toString(), QString("socks-in"));
        QCOMPARE(socksInbounds.at(0).toObject().value("listen_port").toInt(), 17892);

        const QJsonArray outbounds = config.value("outbounds").toArray();
        QCOMPARE(outbounds.size(), 1);
        const QJsonObject outbound = outbounds.at(0).toObject();
        QCOMPARE(outbound.value("type").toString(), QString("http"));
        QCOMPARE(outbound.value("server").toString(), QString("gb.free.zoneblade.com"));
        QCOMPARE(outbound.value("server_port").toInt(), 443);
        QCOMPARE(outbound.value("username").toString(), QString("token-abc"));
        QCOMPARE(outbound.value("password").toString(), QString("country-GB"));
        QCOMPARE(outbound.value("connect_timeout").toString(), QString("20s"));
        QVERIFY(outbound.value("tls").toObject().value("enabled").toBool());
        QCOMPARE(outbound.value("tls").toObject().value("server_name").toString(), QString("gb.free.zoneblade.com"));
        QVERIFY(!outbound.contains("domain_resolver"));

        const QJsonObject clash = config.value("experimental").toObject().value("clash_api").toObject();
        QCOMPARE(clash.value("external_controller").toString(), QString("127.0.0.1:19090"));
        QCOMPARE(clash.value("secret").toString(), QString("api-secret"));
        QVERIFY(!config.contains("dns"));
        QVERIFY(!config.contains("route"));

        // Premium routes through the gateway hosts.
        session.plan = "premium";
        const QJsonObject premium = zb::buildSingBoxConfig("proxy", session, "JP", 17892, "mixed", 19091, "s");
        const QJsonObject premiumOut = premium.value("outbounds").toArray().at(0).toObject();
        QCOMPARE(premiumOut.value("server").toString(), QString("jp.gw.zoneblade.com"));
        QCOMPARE(premiumOut.value("password").toString(), QString("country-JP"));
    }

    void singBoxConfigForTun() {
        zb::Session session;
        session.deviceId = "dev-1";
        session.accessToken = "token-abc";
        session.refreshToken = "rt";
        const QJsonObject config = zb::buildSingBoxConfig("tun", session, "DE", 17890, "mixed", 19092, "secret");
        const QJsonArray inbounds = config.value("inbounds").toArray();
        // TUN captures system traffic and hands it to Tomato's own local
        // proxy server, like Arman VPN and the V2Ray clients.
        QCOMPARE(inbounds.size(), 2);
        const QJsonObject localProxyInbound = inbounds.at(1).toObject();
        QCOMPARE(localProxyInbound.value("type").toString(), QString("mixed"));
        QCOMPARE(localProxyInbound.value("tag").toString(), QString("mixed-in"));
        QCOMPARE(localProxyInbound.value("listen").toString(), QString("127.0.0.1"));
        QCOMPARE(localProxyInbound.value("listen_port").toInt(), 17890);
        const QJsonObject inbound = inbounds.at(0).toObject();
        QCOMPARE(inbound.value("type").toString(), QString("tun"));
        QVERIFY(inbound.value("auto_route").toBool());
        QVERIFY(inbound.value("strict_route").toBool());
        QCOMPARE(inbound.value("stack").toString(), QString("gvisor"));
        QVERIFY(inbound.value("address").toArray().contains("172.31.255.1/30"));
        QVERIFY(inbound.value("address").toArray().contains("fdfe:dcba:9876::1/126"));
        // The bootstrap resolver and LAN stay outside the TUN routes so
        // sing-box's own upstream connections can never loop into the TUN.
        const QJsonArray routeExclude = inbound.value("route_exclude_address").toArray();
        QVERIFY(routeExclude.contains("1.1.1.1/32"));
        QVERIFY(routeExclude.contains("192.168.0.0/16"));
        // Linux firewalls with default-deny INPUT block the system/mixed
        // stack's loopback handshake, so Linux always emits gVisor.
        zb::VpnOptions mixedStack;
        mixedStack.tunStack = "mixed";
        const QJsonObject mixedConfig =
            zb::buildSingBoxConfig("tun", session, "DE", 0, "mixed", 19095, "secret", mixedStack);
        const QString effectiveStack = mixedConfig.value("inbounds").toArray().at(0).toObject()
                                           .value("stack").toString();
#if defined(Q_OS_LINUX)
        QCOMPARE(effectiveStack, QString("gvisor"));
#else
        QCOMPARE(effectiveStack, QString("mixed"));
#endif

        const QJsonArray outbounds = config.value("outbounds").toArray();
        QCOMPARE(outbounds.size(), 3);
        QCOMPARE(outbounds.at(0).toObject().value("type").toString(), QString("http"));
        // TUN resolves the gateway through the fixed-IP DoH bootstrap rather
        // than the host resolver, which may be this tunnel or another VPN's
        // fake-IP resolver.
        QCOMPARE(outbounds.at(0).toObject().value("domain_resolver").toString(), QString("bootstrap"));
        QCOMPARE(outbounds.at(1).toObject().value("tag").toString(), QString("local-proxy"));
        QCOMPARE(outbounds.at(1).toObject().value("type").toString(), QString("socks"));
        QCOMPARE(outbounds.at(1).toObject().value("server").toString(), QString("127.0.0.1"));
        QCOMPARE(outbounds.at(1).toObject().value("server_port").toInt(), 17890);
        QCOMPARE(outbounds.at(2).toObject().value("type").toString(), QString("direct"));

        const QJsonObject route = config.value("route").toObject();
        QCOMPARE(route.value("final").toString(), QString("local-proxy"));
        QCOMPARE(route.value("default_domain_resolver").toString(), QString("bootstrap"));
        QVERIFY(route.value("auto_detect_interface").toBool());
        const QJsonArray rules = route.value("rules").toArray();
        QCOMPARE(rules.size(), 4);
        QCOMPARE(rules.at(0).toObject().value("action").toString(), QString("sniff"));
        QCOMPARE(rules.at(1).toObject().value("protocol").toString(), QString("dns"));
        QCOMPARE(rules.at(1).toObject().value("action").toString(), QString("hijack-dns"));
        QVERIFY(rules.at(2).toObject().value("ip_is_private").toBool());
        QCOMPARE(rules.at(2).toObject().value("outbound").toString(), QString("direct"));
        // Local proxy traffic goes to the gateway, never back into itself.
        QCOMPARE(rules.at(3).toObject().value("inbound").toArray(), QJsonArray({"mixed-in"}));
        QCOMPARE(rules.at(3).toObject().value("outbound").toString(), QString("zb"));

        const QJsonObject dns = config.value("dns").toObject();
        QCOMPARE(dns.value("final").toString(), QString("doh"));
        const QJsonArray servers = dns.value("servers").toArray();
        QCOMPARE(servers.size(), 2);
        const QJsonObject bootstrap = servers.at(0).toObject();
        QCOMPARE(bootstrap.value("tag").toString(), QString("bootstrap"));
        QCOMPARE(bootstrap.value("type").toString(), QString("https"));
        QCOMPARE(bootstrap.value("server").toString(), QString("1.1.1.1"));
        QVERIFY(!bootstrap.contains("detour"));
        QVERIFY(bootstrap.value("tls").toObject().value("enabled").toBool());
        QCOMPARE(bootstrap.value("tls").toObject().value("server_name").toString(), QString("cloudflare-dns.com"));
        const QJsonObject doh = servers.at(1).toObject();
        QCOMPARE(doh.value("tag").toString(), QString("doh"));
        QCOMPARE(doh.value("type").toString(), QString("https"));
        QCOMPARE(doh.value("detour").toString(), QString("zb"));
        QVERIFY(doh.value("tls").toObject().value("enabled").toBool());
        QCOMPARE(doh.value("tls").toObject().value("server_name").toString(), QString("cloudflare-dns.com"));

        // When the host resolver gives a real address, TUN pins it directly and
        // keeps the hostname for TLS, dropping the fixed-IP DoH bootstrap.
        zb::VpnOptions pinnedOptions;
        pinnedOptions.gatewayAddress = "63.183.77.25";
        const QJsonObject pinned =
            zb::buildSingBoxConfig("tun", session, "DE", 0, "mixed", 19092, "secret", pinnedOptions);
        const QJsonObject pinnedOut = pinned.value("outbounds").toArray().at(0).toObject();
        QCOMPARE(pinnedOut.value("server").toString(), QString("63.183.77.25"));
        QCOMPARE(pinnedOut.value("tls").toObject().value("server_name").toString(),
                 QString("de.free.zoneblade.com"));
        QVERIFY(!pinnedOut.contains("domain_resolver"));
        const QJsonArray pinnedDnsServers = pinned.value("dns").toObject().value("servers").toArray();
        QCOMPARE(pinnedDnsServers.size(), 1);
        QCOMPARE(pinnedDnsServers.at(0).toObject().value("tag").toString(), QString("doh"));
        QCOMPARE(pinned.value("route").toObject().value("default_domain_resolver").toString(),
                 QString("doh"));
        const QJsonArray pinnedExclude = pinned.value("inbounds").toArray().at(0).toObject()
                                             .value("route_exclude_address").toArray();
        QVERIFY(pinnedExclude.contains("63.183.77.25/32"));
        QVERIFY(!pinnedExclude.contains("1.1.1.1/32"));
    }

    void localUpstreamProcessDetection() {
        QVERIFY(zb::localListenProcessNames("proxy.example", 1080).isEmpty());
        QVERIFY(zb::localListenProcessNames("127.0.0.1", 0).isEmpty());
        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QStringList names = zb::localListenProcessNames("127.0.0.1", server.serverPort());
#if defined(Q_OS_LINUX) || defined(Q_OS_WIN)
        const QString expected = QFileInfo(QCoreApplication::applicationFilePath()).fileName();
        QVERIFY2(names.contains(expected),
                 qPrintable(QStringLiteral("got [%1], expected %2").arg(names.join(", "), expected)));
        QCOMPARE(zb::localListenProcessNames("localhost", server.serverPort()), names);
#else
        QVERIFY(names.isEmpty());
#endif
    }

    void singBoxConfigChainsUpstreamAndFeatures() {
        zb::Session session;
        session.deviceId = "dev-1";
        session.accessToken = "token-abc";
        session.refreshToken = "rt";

        zb::VpnOptions options;
        options.upstreamProxy = "socks5h://alice:s3cret@upstream.example:1080";
        options.blockQuic = true;
        options.bypassList = "example.com, *.lan\n10.0.0.0/8";

        const QJsonObject proxy = zb::buildSingBoxConfig("proxy", session, "GB", 17890, "mixed", 19090, "secret", options);
        const QJsonArray outbounds = proxy.value("outbounds").toArray();
        QCOMPARE(outbounds.size(), 3);
        const QJsonObject zbOut = outbounds.at(0).toObject();
        QCOMPARE(zbOut.value("tag").toString(), QString("zb"));
        QCOMPARE(zbOut.value("detour").toString(), QString("upstream"));
        const QJsonObject hop = outbounds.at(1).toObject();
        QCOMPARE(hop.value("tag").toString(), QString("upstream"));
        QCOMPARE(hop.value("type").toString(), QString("socks"));
        QCOMPARE(hop.value("version").toString(), QString("5"));
        QCOMPARE(hop.value("server").toString(), QString("upstream.example"));
        QCOMPARE(hop.value("server_port").toInt(), 1080);
        QCOMPARE(hop.value("username").toString(), QString("alice"));
        QCOMPARE(hop.value("password").toString(), QString("s3cret"));
        QVERIFY(!hop.contains("tls"));
        QVERIFY(!hop.contains("domain_resolver"));
        QCOMPARE(outbounds.at(2).toObject().value("type").toString(), QString("direct"));
        QCOMPARE(outbounds.at(2).toObject().value("tag").toString(), QString("direct"));

        QVERIFY(!proxy.contains("dns"));
        const QJsonObject route = proxy.value("route").toObject();
        QCOMPARE(route.value("final").toString(), QString("zb"));
        const QJsonArray rules = route.value("rules").toArray();
        QCOMPARE(rules.size(), 3);
        QCOMPARE(rules.at(0).toObject().value("protocol").toString(), QString("quic"));
        QCOMPARE(rules.at(0).toObject().value("action").toString(), QString("reject"));
        QCOMPARE(rules.at(1).toObject().value("domain_suffix").toArray(),
                 QJsonArray({"example.com", "lan"}));
        QCOMPARE(rules.at(1).toObject().value("outbound").toString(), QString("direct"));
        QCOMPARE(rules.at(2).toObject().value("ip_cidr").toArray(), QJsonArray({"10.0.0.0/8"}));
        QCOMPARE(rules.at(2).toObject().value("outbound").toString(), QString("direct"));

        // TUN mode layers DNS selection, IPv6 blocking and an HTTPS upstream.
        zb::VpnOptions tunOptions;
        tunOptions.upstreamProxy = "https://user:pw@secure.example:443";
        tunOptions.blockQuic = true;
        tunOptions.blockIpv6 = true;
        tunOptions.dnsProvider = "google";
        tunOptions.bypassList = "intranet.example, 192.168.10.0/24";
        tunOptions.tunBypassProcessNames = {"arman-vpn-core", " shadow-socks ", ""};
        const QJsonObject tun = zb::buildSingBoxConfig("tun", session, "GB", 17890, "mixed", 19090, "secret", tunOptions);
        const QJsonArray tunOutbounds = tun.value("outbounds").toArray();
        QCOMPARE(tunOutbounds.size(), 4);
        QCOMPARE(tunOutbounds.at(0).toObject().value("detour").toString(), QString("upstream"));
        QCOMPARE(tunOutbounds.at(0).toObject().value("domain_resolver").toString(), QString("zb-bootstrap"));
        const QJsonObject httpsHop = tunOutbounds.at(1).toObject();
        QCOMPARE(httpsHop.value("type").toString(), QString("http"));
        QCOMPARE(httpsHop.value("tls").toObject().value("enabled").toBool(), true);
        QCOMPARE(httpsHop.value("tls").toObject().value("server_name").toString(), QString("secure.example"));
        QCOMPARE(httpsHop.value("username").toString(), QString("user"));
        QCOMPARE(httpsHop.value("password").toString(), QString("pw"));
        QCOMPARE(httpsHop.value("domain_resolver").toString(), QString("bootstrap"));
        QCOMPARE(tunOutbounds.at(2).toObject().value("tag").toString(), QString("local-proxy"));
        QCOMPARE(tunOutbounds.at(3).toObject().value("type").toString(), QString("direct"));

        const QJsonObject dns = tun.value("dns").toObject();
        QCOMPARE(dns.value("strategy").toString(), QString("ipv4_only"));
        const QJsonArray dnsServers = dns.value("servers").toArray();
        QCOMPARE(dnsServers.size(), 3);
        QCOMPARE(dnsServers.at(0).toObject().value("tag").toString(), QString("bootstrap"));
        QVERIFY(!dnsServers.at(0).toObject().contains("detour"));
        const QJsonObject zbBootstrap = dnsServers.at(1).toObject();
        QCOMPARE(zbBootstrap.value("tag").toString(), QString("zb-bootstrap"));
        QCOMPARE(zbBootstrap.value("detour").toString(), QString("upstream"));
        const QJsonObject doh = dnsServers.at(2).toObject();
        QCOMPARE(doh.value("server").toString(), QString("8.8.8.8"));
        QCOMPARE(doh.value("tls").toObject().value("server_name").toString(), QString("dns.google"));
        QCOMPARE(doh.value("detour").toString(), QString("zb"));
        QCOMPARE(tun.value("route").toObject().value("default_domain_resolver").toString(), QString("bootstrap"));

        const QJsonObject tunRoute = tun.value("route").toObject();
        QVERIFY(tunRoute.value("find_process").toBool());
        const QJsonArray tunRules = tunRoute.value("rules").toArray();
        QCOMPARE(tunRules.size(), 9);
        QCOMPARE(tunRules.at(0).toObject().value("action").toString(), QString("sniff"));
        QCOMPARE(tunRules.at(1).toObject().value("process_name").toArray(),
                 QJsonArray({"arman-vpn-core", "shadow-socks"}));
        QCOMPARE(tunRules.at(1).toObject().value("outbound").toString(), QString("direct"));
        QCOMPARE(tunRules.at(2).toObject().value("protocol").toString(), QString("dns"));
        QCOMPARE(tunRules.at(2).toObject().value("action").toString(), QString("hijack-dns"));
        QCOMPARE(tunRules.at(3).toObject().value("protocol").toString(), QString("quic"));
        QCOMPARE(tunRules.at(4).toObject().value("ip_cidr").toArray(), QJsonArray({"::/0"}));
        QCOMPARE(tunRules.at(4).toObject().value("action").toString(), QString("reject"));
        QCOMPARE(tunRules.at(5).toObject().value("domain_suffix").toArray(), QJsonArray({"intranet.example"}));
        QCOMPARE(tunRules.at(6).toObject().value("ip_cidr").toArray(), QJsonArray({"192.168.10.0/24"}));
        QCOMPARE(tunRules.at(7).toObject().value("ip_is_private").toBool(), true);
        QCOMPARE(tunRules.at(7).toObject().value("outbound").toString(), QString("direct"));
        QCOMPARE(tunRules.at(8).toObject().value("inbound").toArray(), QJsonArray({"mixed-in"}));
        QCOMPARE(tunRules.at(8).toObject().value("outbound").toString(), QString("zb"));
        QCOMPARE(tunRoute.value("final").toString(), QString("local-proxy"));

        // Pinning both gateway and upstream IPs removes all bootstrap DNS
        // dependencies while preserving hostnames for TLS SNI.
        zb::VpnOptions pinnedTunOptions = tunOptions;
        pinnedTunOptions.gatewayAddress = "63.183.77.25";
        pinnedTunOptions.upstreamAddress = "185.199.108.10";
        const QJsonObject pinnedTun =
            zb::buildSingBoxConfig("tun", session, "GB", 0, "mixed", 19090, "secret", pinnedTunOptions);
        const QJsonArray pinnedTunOut = pinnedTun.value("outbounds").toArray();
        QCOMPARE(pinnedTunOut.at(0).toObject().value("server").toString(), QString("63.183.77.25"));
        QCOMPARE(pinnedTunOut.at(0).toObject().value("tls").toObject().value("server_name").toString(),
                 QString("gb.free.zoneblade.com"));
        QVERIFY(!pinnedTunOut.at(0).toObject().contains("domain_resolver"));
        QCOMPARE(pinnedTunOut.at(1).toObject().value("server").toString(), QString("185.199.108.10"));
        QCOMPARE(pinnedTunOut.at(1).toObject().value("tls").toObject().value("server_name").toString(),
                 QString("secure.example"));
        QVERIFY(!pinnedTunOut.at(1).toObject().contains("domain_resolver"));
        const QJsonArray pinnedDns = pinnedTun.value("dns").toObject().value("servers").toArray();
        QCOMPARE(pinnedDns.size(), 1);
        QCOMPARE(pinnedDns.at(0).toObject().value("tag").toString(), QString("doh"));
        QCOMPARE(pinnedTun.value("route").toObject().value("default_domain_resolver").toString(),
                 QString("doh"));

        // If only the upstream host still needs resolution, keep just the
        // direct bootstrap; if only the gateway does, resolve it via upstream.
        zb::VpnOptions partialUpstream = tunOptions;
        partialUpstream.gatewayAddress = "63.183.77.25";
        partialUpstream.upstreamAddress.clear();
        const QJsonObject partialUpstreamConfig =
            zb::buildSingBoxConfig("tun", session, "GB", 0, "mixed", 19090, "secret", partialUpstream);
        const QJsonArray partialOut = partialUpstreamConfig.value("outbounds").toArray();
        QVERIFY(!partialOut.at(0).toObject().contains("domain_resolver"));
        QCOMPARE(partialOut.at(1).toObject().value("domain_resolver").toString(), QString("bootstrap"));
        const QJsonArray partialDns =
            partialUpstreamConfig.value("dns").toObject().value("servers").toArray();
        QCOMPARE(partialDns.size(), 2);
        QCOMPARE(partialDns.at(0).toObject().value("tag").toString(), QString("bootstrap"));
        QCOMPARE(partialDns.at(1).toObject().value("tag").toString(), QString("doh"));
        QCOMPARE(partialUpstreamConfig.value("route").toObject().value("default_domain_resolver").toString(),
                 QString("bootstrap"));

        zb::VpnOptions partialGateway = tunOptions;
        partialGateway.gatewayAddress.clear();
        partialGateway.upstreamAddress = "185.199.108.10";
        const QJsonObject partialGatewayConfig =
            zb::buildSingBoxConfig("tun", session, "GB", 0, "mixed", 19090, "secret", partialGateway);
        const QJsonArray gatewayOut = partialGatewayConfig.value("outbounds").toArray();
        QCOMPARE(gatewayOut.at(0).toObject().value("domain_resolver").toString(), QString("zb-bootstrap"));
        QVERIFY(!gatewayOut.at(1).toObject().contains("domain_resolver"));
        const QJsonArray gatewayDns =
            partialGatewayConfig.value("dns").toObject().value("servers").toArray();
        QCOMPARE(gatewayDns.size(), 2);
        QCOMPARE(gatewayDns.at(0).toObject().value("tag").toString(), QString("zb-bootstrap"));
        QCOMPARE(gatewayDns.at(1).toObject().value("tag").toString(), QString("doh"));
        QCOMPARE(partialGatewayConfig.value("route").toObject().value("default_domain_resolver").toString(),
                 QString("zb-bootstrap"));

        // An invalid upstream or garbage bypass entry never reaches the config.
        zb::VpnOptions invalid;
        invalid.upstreamProxy = "ftp://bad:21";
        invalid.bypassList = "good.example bad_domain 300.1.2.3";
        const QJsonObject fallback = zb::buildSingBoxConfig("proxy", session, "GB", 17890, "mixed", 19090, "secret", invalid);
        const QJsonArray fallbackOut = fallback.value("outbounds").toArray();
        QCOMPARE(fallbackOut.size(), 2);
        QVERIFY(!fallbackOut.at(0).toObject().contains("detour"));
        QCOMPARE(fallbackOut.at(1).toObject().value("type").toString(), QString("direct"));
        const QJsonArray fallbackRules = fallback.value("route").toObject().value("rules").toArray();
        QCOMPARE(fallbackRules.size(), 1);
        QCOMPARE(fallbackRules.at(0).toObject().value("domain_suffix").toArray(), QJsonArray({"good.example"}));
    }

    void singBoxBinaryAcceptsGeneratedConfigs() {
        const QString binary = Engine::findBinary();
        if (binary.isEmpty())
            QSKIP("sing-box is not installed in this environment");
        QTemporaryDir dir;
        zb::Session session;
        session.deviceId = "dev-1";
        session.accessToken = "token-abc";
        session.refreshToken = "rt";
        QList<QPair<QString, zb::VpnOptions>> cases;
        cases.append({"proxy-default", zb::VpnOptions()});
        cases.append({"tun-default", zb::VpnOptions()});
        zb::VpnOptions proxyFull;
        proxyFull.upstreamProxy = "socks5://user:pass@127.0.0.1:1080";
        proxyFull.blockQuic = true;
        proxyFull.bypassList = "example.com, *.local, 10.0.0.0/8, 2001:db8::1";
        cases.append({"proxy-features", proxyFull});
        zb::VpnOptions tunFull;
        tunFull.upstreamProxy = "https://user:p%40ss@proxy.example:443";
        tunFull.blockQuic = true;
        tunFull.blockIpv6 = true;
        tunFull.dnsProvider = "adguard";
        tunFull.bypassList = "bank.example, 192.168.0.0/16";
        cases.append({"tun-features", tunFull});
        zb::VpnOptions tunPinned;
        tunPinned.gatewayAddress = "63.183.77.25";
        cases.append({"tun-pinned", tunPinned});
        zb::VpnOptions tunPinnedFull = tunFull;
        tunPinnedFull.gatewayAddress = "63.183.77.25";
        tunPinnedFull.upstreamAddress = "185.199.108.10";
        cases.append({"tun-pinned-features", tunPinnedFull});
        for (const auto &entry : cases) {
            const QString mode = entry.first.startsWith("tun") ? "tun" : "proxy";
            const QString path = dir.path() + "/" + entry.first + ".json";
            QVERIFY(write(path, QJsonDocument(zb::buildSingBoxConfig(mode, session, "GB", 17890, "mixed", 19090,
                                                                     "secret", entry.second))
                                    .toJson(QJsonDocument::Indented)));
            QProcess process;
            process.start(binary, {"check", "-c", path});
            QVERIFY(process.waitForFinished(15000));
            QVERIFY2(process.exitCode() == 0,
                     qPrintable(QString::fromUtf8(process.readAllStandardOutput() + process.readAllStandardError())));
        }
    }

    void engineReloadsConfigWithSignal() {
        const QString binary = Engine::findBinary();
        if (binary.isEmpty())
            QSKIP("sing-box is not installed in this environment");
        auto freePort = [] {
            QTcpServer probe;
            if (!probe.listen(QHostAddress::LocalHost, 0))
                return 0;
            const int port = probe.serverPort();
            probe.close();
            return port;
        };
        const int portA = freePort();
        const int portB = freePort();
        const int apiPort = freePort();
        QVERIFY(portA > 0 && portB > 0 && apiPort > 0);

        auto makeConfig = [&](int mixedPort) {
            const QJsonObject config{
                {"log", QJsonObject{{"level", "error"}}},
                {"inbounds", QJsonArray{QJsonObject{
                                 {"type", "mixed"},
                                 {"tag", "in"},
                                 {"listen", "127.0.0.1"},
                                 {"listen_port", mixedPort},
                             }}},
                {"outbounds", QJsonArray{QJsonObject{{"type", "block"}, {"tag", "zb"}}}},
                {"experimental", QJsonObject{{"clash_api", QJsonObject{
                                                   {"external_controller",
                                                    QStringLiteral("127.0.0.1:%1").arg(apiPort)},
                                                   {"secret", "test-secret"},
                                               }}}},
            };
            return QJsonDocument(config).toJson(QJsonDocument::Indented);
        };

        QTemporaryDir dir;
        const QString configPath = dir.path() + "/sing-box.json";
        const QString pidPath = dir.path() + "/sing-box.pid";
        QVERIFY(write(configPath, makeConfig(portA)));

        Engine engine;
        QSignalSpy running(&engine, &Engine::running);
        QSignalSpy failed(&engine, &Engine::failed);
        QSignalSpy reloaded(&engine, &Engine::reloadFinished);
        engine.start(binary, configPath, apiPort, "test-secret", false, pidPath);
        QTRY_VERIFY_WITH_TIMEOUT(running.count() > 0 || failed.count() > 0, 12000);
        QVERIFY2(running.count() > 0, failed.count() > 0 ? qPrintable(failed.first().first().toString()) : "");
        QTRY_VERIFY_WITH_TIMEOUT(canConnect(static_cast<quint16>(portA)), 3000);
        QVERIFY(!canConnect(static_cast<quint16>(portB)));

        // The Clash API's PUT /configs is a silent no-op in sing-box, so the
        // engine reloads by rewriting the file and sending SIGHUP.
        QVERIFY(write(configPath, makeConfig(portB)));
        engine.reload(configPath);
        QTRY_VERIFY_WITH_TIMEOUT(reloaded.count() > 0, 12000);
        QVERIFY2(reloaded.first().at(0).toBool(), qPrintable(reloaded.first().at(1).toString()));
        QTRY_VERIFY_WITH_TIMEOUT(canConnect(static_cast<quint16>(portB)), 5000);
        QTRY_VERIFY_WITH_TIMEOUT(!canConnect(static_cast<quint16>(portA)), 5000);
        engine.stop();
        QTest::qWait(300);
    }

    void engineFindsConfiguredBinary() {
        QTemporaryDir dir;
        const QString script = dir.path() + "/fake-sing-box";
        QVERIFY(write(script, "#!/bin/sh\nexit 0\n"));
        QFile::setPermissions(script, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
        const QByteArray old = qgetenv("ZONEBLADE_SINGBOX");
        qputenv("ZONEBLADE_SINGBOX", script.toUtf8());
        QCOMPARE(Engine::findBinary(), QFileInfo(script).absoluteFilePath());
        if (old.isEmpty())
            qunsetenv("ZONEBLADE_SINGBOX");
        else
            qputenv("ZONEBLADE_SINGBOX", old);
    }

    // -----------------------------------------------------------------------
    // Backend flows against the local stub API

    void backendRegistersWithPuzzleAndShowsStatus() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        {
            Backend backend(data.path());
            backend.bootstrap();
            QVERIFY(!backend.signedIn());
            QCOMPARE(backend.countries().size(), 5);
            QCOMPARE(backend.quickCountries().size(), 5);
            backend.setShowPremiumCountries(true);
            QCOMPARE(backend.countries().size(), 180);
            backend.setShowPremiumCountries(false);
            QCOMPARE(backend.selectedCountry(), QString("GB"));
    
            backend.registerWithPuzzle();
            QTRY_VERIFY_WITH_TIMEOUT(backend.signedIn(), 5000);
            QCOMPARE(backend.plan(), QString("free"));
            QCOMPARE(backend.deviceId(), QString("dev-own-001"));
            QVERIFY(!backend.busy());
            QVERIFY(backend.errorMessage().isEmpty());

            QCOMPARE(api.count("/api/v1/devices/puzzle"), 1);
            QCOMPARE(api.count("/api/v1/devices"), 1);
            const FakeApi::Request *registerRequest = api.last("/api/v1/devices");
            QVERIFY(registerRequest);
            const QJsonObject body = QJsonDocument::fromJson(registerRequest->body).object();
            QVERIFY(!body.value("label").toString().isEmpty());
            QVERIFY(body.value("label").toString().size() <= 80);
            const QString humanToken = body.value("humanToken").toString();
            QVERIFY(humanToken.startsWith("puzzle:zb-test-challenge-0001:"));
            const QString nonce = humanToken.section(':', 2);
            const QByteArray digest = QCryptographicHash::hash(("zb-test-challenge-0001:" + nonce).toUtf8(),
                                                              QCryptographicHash::Sha256);
            QCOMPARE(static_cast<quint8>(digest.at(0)), quint8(0));

            // Session file is private and holds the device token.
            const QFileInfo sessionInfo(data.path() + "/session.json");
            QVERIFY(sessionInfo.exists());
            const QFileDevice::Permissions perms = QFile::permissions(sessionInfo.absoluteFilePath());
            QVERIFY(perms.testFlag(QFileDevice::ReadOwner));
            QVERIFY(perms.testFlag(QFileDevice::WriteOwner));
            QVERIFY(!perms.testFlag(QFileDevice::ReadGroup));
            QVERIFY(!perms.testFlag(QFileDevice::ReadOther));
            const QJsonObject stored = QJsonDocument::fromJson(contents(sessionInfo.absoluteFilePath())).object();
            QCOMPARE(stored.value("accessToken").toString(), QString("at-1"));
            QCOMPARE(stored.value("refreshToken").toString(), QString("rt-1"));

            QTRY_VERIFY_WITH_TIMEOUT(backend.deviceStatusSummary().contains("US"), 5000);
            QVERIFY(backend.deviceStatusSummary().contains("JP"));
            QVERIFY(!backend.deviceStatusSummary().contains("allowance"));
            QCOMPARE(api.count("/api/v1/usage"), 0);
            QVERIFY(backend.metaObject()->indexOfProperty("usageLoaded") < 0);
            QVERIFY(backend.metaObject()->indexOfProperty("usedText") < 0);
            QVERIFY(backend.metaObject()->indexOfProperty("prewarmBrowser") < 0);
            QVERIFY(backend.metaObject()->indexOfMethod("resetUsageStats()") < 0);
            QVERIFY(backend.metaObject()->indexOfMethod("restartBrowser()") < 0);
            bool gbBusy = false, usBusy = false, jpSlow = false;
            for (const QVariant &entry : backend.countries()) {
                const QVariantMap map = entry.toMap();
                if (map.value("code") == "GB")
                    gbBusy = map.value("busy").toBool();
                if (map.value("code") == "US")
                    usBusy = map.value("busy").toBool();
                if (map.value("code") == "JP")
                    jpSlow = map.value("slow").toBool();
            }
            QVERIFY(!gbBusy);
            QVERIFY(usBusy);
            QVERIFY(jpSlow);

            backend.requestLinkCode();
            QTRY_VERIFY_WITH_TIMEOUT(backend.hasLink(), 5000);
            QCOMPARE(backend.linkCode(), QString("ABCD-EFGH"));
            QCOMPARE(backend.linkUrl(), QString("https://zoneblade.com/link?code=ABCD-EFGH"));
            QVERIFY(!backend.linkBusy());
            QVERIFY(backend.linkExpiryText().contains(":"));

            backend.signOut();
            QVERIFY(!backend.signedIn());
            QVERIFY(!QFile::exists(sessionInfo.absoluteFilePath()));
            QTRY_COMPARE_WITH_TIMEOUT(api.signOutCount, 1, 5000);
            QCOMPARE(api.lastAuth("/api/v1/devices/current/sign-out"), QByteArray("Bearer at-1"));
        }
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendRotatesExpiringOwnSession() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        const QString expiresSoon = QString::fromLatin1(isoFromNow(30));
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-old";
        session.accessTokenExpiresAt = expiresSoon;
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json",
                      QJsonDocument(session.toJson()).toJson(QJsonDocument::Indented)));

        Backend backend(data.path());
        backend.bootstrap();
        QVERIFY(backend.signedIn());
        QTRY_COMPARE_WITH_TIMEOUT(api.refreshCount, 1, 5000);
        QCOMPARE(api.count("/api/v1/devices/refresh"), 1);
        QTRY_VERIFY_WITH_TIMEOUT(api.accessToken == "at-2", 5000);
        QTRY_VERIFY_WITH_TIMEOUT(api.count("/api/v1/devices/current") >= 1, 5000);
        QTRY_VERIFY_WITH_TIMEOUT(api.lastAuth("/api/v1/devices/current") == "Bearer at-2", 5000);
        QCOMPARE(api.count("/api/v1/usage"), 0);

        QFile file(data.path() + "/session.json");
        QVERIFY(file.open(QIODevice::ReadOnly));
        const QJsonObject stored = QJsonDocument::fromJson(file.readAll()).object();
        QCOMPARE(stored.value("accessToken").toString(), QString("at-2"));
        QCOMPARE(stored.value("refreshToken").toString(), QString("rt-2"));
        QCOMPARE(stored.value("deviceId").toString(), QString("dev-own-001"));
        QCOMPARE(backend.sessionLabel(), QString("Tomato VPN Desktop (test)"));
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void legacyChromeSessionIsDiscarded() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        QJsonObject legacy = api.sessionJson("dev-chrome-001", "chrome-at-1", "chrome-rt-1");
        legacy.insert("source", "chrome");
        legacy.insert("label", "Chrome · Default");
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(legacy).toJson()));
        QVERIFY(write(data.path() + "/sing-box.json", "{\"outbounds\":[]}"));

        Backend backend(data.path());
        backend.bootstrap();
        // A session mirrored from a browser profile in an older build is
        // never reused or refreshed; the local copy is simply dropped.
        QVERIFY(!backend.signedIn());
        QVERIFY(backend.deviceId().isEmpty());
        QVERIFY(!QFile::exists(data.path() + "/session.json"));
        QVERIFY(!QFile::exists(data.path() + "/sing-box.json"));
        QCOMPARE(api.requests.size(), 0);
        QVERIFY(backend.metaObject()->indexOfProperty("chromeSessions") < 0);
        QVERIFY(backend.metaObject()->indexOfProperty("hasChromeSessions") < 0);
        QVERIFY(backend.metaObject()->indexOfProperty("sessionSource") < 0);

        // Registering this app creates its own independent device.
        backend.registerWithPuzzle();
        QTRY_VERIFY_WITH_TIMEOUT(backend.signedIn(), 5000);
        QCOMPARE(backend.deviceId(), QString("dev-own-001"));
        QVERIFY(backend.sessionLabel().startsWith("Tomato VPN Desktop"));
        const QJsonObject stored =
            QJsonDocument::fromJson(contents(data.path() + "/session.json")).object();
        QVERIFY(!stored.contains("source"));
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendFallsBackToHumanCheckWhenPuzzleIsLimited() {
        FakeApi api;
        api.puzzleRateLimited = true;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        Backend backend(data.path());
        backend.bootstrap();
        QSignalSpy requested(&backend, &Backend::humanCheckRequested);
        backend.registerWithPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(requested.count(), 1, 5000);
        QVERIFY(!backend.signedIn());
        QVERIFY(!backend.busy());
        QVERIFY(backend.errorMessage().contains("Too many"));
        QCOMPARE(api.count("/api/v1/devices"), 0);

        backend.registerWithHumanToken("turnstile-token-abc");
        QTRY_VERIFY_WITH_TIMEOUT(backend.signedIn(), 5000);
        const FakeApi::Request *request = api.last("/api/v1/devices");
        QVERIFY(request);
        const QJsonObject body = QJsonDocument::fromJson(request->body).object();
        QCOMPARE(body.value("humanToken").toString(), QString("turnstile-token-abc"));
        QVERIFY(body.value("label").toString().size() <= 80);
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendRemembersSettings() {
        QTemporaryDir data;
        {
            Backend backend(data.path());
            backend.bootstrap();
            backend.setCountry("JP");
            backend.setCountry("ZZ"); // not a free country
            QCOMPARE(backend.selectedCountry(), QString("JP"));
            backend.setMode("tun");
            QCOMPARE(backend.mode(), QString("tun"));
            backend.setMode("nonsense");
            QCOMPARE(backend.mode(), QString("tun"));
            backend.setUseSystemProxy(true);
            QVERIFY(backend.useSystemProxy());
            QCOMPARE(backend.proxyInbound(), QString("mixed"));
            backend.setConfiguredProxyPort(17999);
            QCOMPARE(backend.configuredProxyPort(), 17999);
            backend.setConfiguredProxyPort(80); // out of range
            QCOMPARE(backend.configuredProxyPort(), 17999);
            backend.setProxyInbound("http");
            QCOMPARE(backend.proxyInbound(), QString("http"));
            backend.setProxyInbound("bogus");
            QCOMPARE(backend.proxyInbound(), QString("http"));
            backend.setProxyInbound("socks5");
            QCOMPARE(backend.proxyInbound(), QString("socks5"));
            backend.setSingBoxPath("/nonexistent/zoneblade-sing-box");
            QVERIFY(!backend.singBoxAvailable());
            QVERIFY(backend.singBoxStatus().contains("not an executable"));

            // VPN features and upstream chain settings.
            QVERIFY(backend.upstreamProxyValid());
            QVERIFY(!backend.upstreamProxyStatus().contains("Invalid"));
            QCOMPARE(backend.upstreamProxySummary(), QString("Off"));
            backend.setUpstreamProxy("http://user:secret@proxy.example:3128/path");
            QVERIFY(!backend.upstreamProxyValid());
            QVERIFY(backend.upstreamProxyStatus().contains("Invalid upstream URL"));
            QCOMPARE(backend.upstreamProxySummary(), QString("Needs attention"));
            backend.setUpstreamProxy("http://user:secret@proxy.example:3128/");
            QVERIFY(backend.upstreamProxyValid());
            QCOMPARE(backend.upstreamProxySummary(), QString("http://proxy.example:3128"));
            QVERIFY(!backend.upstreamProxyStatus().contains("secret"));
            QVERIFY(backend.upstreamProxyStatus().contains("http://proxy.example:3128"));
            backend.setUpstreamProxy("socks5://127.0.0.1:1080");
            QCOMPARE(backend.upstreamProxy(), QString("socks5://127.0.0.1:1080"));

            backend.setAutoConnect(true);
            QVERIFY(backend.autoConnect());
            backend.setBlockQuic(true);
            QVERIFY(backend.blockQuic());
            backend.setBlockIpv6(true);
            QVERIFY(backend.blockIpv6());
            QCOMPARE(backend.dnsProvider(), QString("cloudflare"));
            QCOMPARE(backend.dnsProviderLabel(), QString("Cloudflare"));
            backend.setDnsProvider("google");
            QCOMPARE(backend.dnsProvider(), QString("google"));
            QCOMPARE(backend.dnsProviderLabel(), QString("Google"));
            backend.setDnsProvider("not-a-provider");
            QCOMPARE(backend.dnsProvider(), QString("google"));

            QCOMPARE(backend.bypassRuleCount(), 0);
            QVERIFY(backend.bypassStatus().contains("No bypass rules"));
            backend.setBypassList("example.com\n10.0.0.0/8");
            QCOMPARE(backend.bypassRuleCount(), 2);
            QVERIFY(backend.bypassStatus().contains("2 bypass rules"));
            backend.setBypassList("example.com bad_domain");
            QCOMPARE(backend.bypassRuleCount(), 1);
            QVERIFY(backend.bypassStatus().contains("ignored: bad_domain"));
            backend.setBypassList("example.com, 10.0.0.0/8");
        }
        Backend restored(data.path());
        restored.bootstrap();
        QCOMPARE(restored.selectedCountry(), QString("JP"));
        QCOMPARE(restored.mode(), QString("tun"));
        QVERIFY(restored.useSystemProxy());
        QCOMPARE(restored.configuredProxyPort(), 17999);
        QCOMPARE(restored.proxyInbound(), QString("socks5"));
        QVERIFY(!restored.singBoxAvailable());
        QVERIFY(!restored.signedIn());
        QCOMPARE(restored.statusText(), QString("Not connected"));
        QCOMPARE(restored.upstreamProxy(), QString("socks5://127.0.0.1:1080"));
        QVERIFY(restored.upstreamProxyValid());
        QVERIFY(restored.autoConnect());
        QVERIFY(restored.blockQuic());
        QVERIFY(restored.blockIpv6());
        QCOMPARE(restored.dnsProvider(), QString("google"));
        QCOMPARE(restored.dnsProviderLabel(), QString("Google"));
        QCOMPARE(restored.bypassList(), QString("example.com, 10.0.0.0/8"));
        QCOMPARE(restored.bypassRuleCount(), 2);
    }

    void backendMigratesLegacyProxySettings() {
        QTemporaryDir data;
        {
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            settings.setValue("mode", "proxy");
            settings.setValue("useSystemProxy", false);
            settings.setValue("proxyPort", 18000);
            settings.setValue("socksPort", 18001);
            settings.setValue("perAppMode", "only");
            settings.sync();
        }
        Backend backend(data.path());
        backend.bootstrap();
        QCOMPARE(backend.connectionMethod(), QString("proxy"));
        QCOMPARE(backend.configuredProxyPort(), 18000);
        QCOMPARE(backend.proxyInbound(), QString("mixed"));
    }

    void backendConnectWithoutDeviceExplainsWhatToDo() {
        QTemporaryDir data;
        Backend backend(data.path());
        backend.bootstrap();
        backend.connectVpn();
        QVERIFY(!backend.connected());
        QVERIFY(!backend.connecting());
        QVERIFY(backend.errorMessage().contains("Verify you're human"));
    }

    void backendCountriesLockPremiumOnFreePlan() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        {
            Backend backend(data.path());
            backend.bootstrap();
            QVERIFY(backend.signedIn());
            QCOMPARE(backend.plan(), QString("free"));

            const QVariantList freeCountries = backend.countries();
            QCOMPARE(freeCountries.size(), 5);
            for (const QVariant &entry : freeCountries) {
                const QVariantMap map = entry.toMap();
                QVERIFY(map.value("free").toBool());
                QVERIFY(!map.value("locked").toBool());
            }
            // Premium locations are hidden by default; the setting reveals
            // them locked on a free plan.
            backend.setShowPremiumCountries(true);
            const QVariantList countries = backend.countries();
            QCOMPARE(countries.size(), 180);
            int locked = 0, unlocked = 0;
            for (const QVariant &entry : countries) {
                const QVariantMap map = entry.toMap();
                QVERIFY(!map.value("name").toString().isEmpty());
                QVERIFY(!map.value("flag").toString().isEmpty());
                QVERIFY(!map.value("city").toString().isEmpty());
                if (map.value("locked").toBool()) {
                    ++locked;
                    QVERIFY(!map.value("free").toBool());
                } else {
                    ++unlocked;
                    QVERIFY(map.value("free").toBool());
                }
            }
            QCOMPARE(locked, 175);
            QCOMPARE(unlocked, 5);
            // Featured order from the extension comes first.
            QCOMPARE(countries.at(0).toMap().value("code").toString(), QString("GB"));
            QCOMPARE(countries.at(1).toMap().value("code").toString(), QString("US"));
            QCOMPARE(countries.at(2).toMap().value("code").toString(), QString("DE"));
            QVariantMap france;
            for (const QVariant &entry : countries) {
                if (entry.toMap().value("code").toString() == "FR")
                    france = entry.toMap();
            }
            QCOMPARE(france.value("name").toString(), QString("France"));
            QVERIFY(france.value("locked").toBool());
            QVERIFY(!france.value("selected").toBool());

            QStringList quickCodes;
            for (const QVariant &entry : backend.quickCountries())
                quickCodes << entry.toMap().value("code").toString();
            QCOMPARE(quickCodes, QStringList({"GB", "DE", "US", "JP", "AU"}));
            QCOMPARE(backend.selectedCountryName(), QString("United Kingdom"));
            QCOMPARE(backend.selectedCountryFlag(), zb::countryFlag("GB"));

            backend.setCountry("FR");
            QCOMPARE(backend.selectedCountry(), QString("GB"));
            QVERIFY(backend.errorMessage().contains("not available"));
            QVERIFY(backend.errorMessage().contains("France"));
            QVERIFY(!backend.errorMessage().contains("plan"));
            backend.setCountry("ZZ");
            QCOMPARE(backend.selectedCountry(), QString("GB"));
            backend.setCountry("JP");
            QCOMPARE(backend.selectedCountry(), QString("JP"));
            QVERIFY(backend.errorMessage().isEmpty());
            QCOMPARE(backend.selectedCountryName(), QString("Japan"));

            // A saved Premium country falls back to GB on the free plan.
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            settings.setValue("country", "FR");
            settings.sync();
        }
        {
            Backend freeAgain(data.path());
            freeAgain.bootstrap();
            QVERIFY(freeAgain.signedIn());
            QCOMPARE(freeAgain.plan(), QString("free"));
            QCOMPARE(freeAgain.selectedCountry(), QString("GB"));
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            QCOMPARE(settings.value("country").toString(), QString("GB"));
        }
        // On Premium every Tomato VPN exit is selectable.
        session.plan = "premium";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        {
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            settings.setValue("country", "FR");
            settings.sync();
        }
        api.plan = "premium";
        {
            Backend premium(data.path());
            premium.bootstrap();
            QVERIFY(premium.signedIn());
            QCOMPARE(premium.plan(), QString("premium"));
            QCOMPARE(premium.planLabel(), QString("Premium"));
            QCOMPARE(premium.selectedCountry(), QString("FR"));
            QCOMPARE(premium.selectedCountryName(), QString("France"));
            QCOMPARE(premium.quickCountries().size(), 5);
            QCOMPARE(premium.countries().size(), 180);
            for (const QVariant &entry : premium.countries())
                QVERIFY(!entry.toMap().value("locked").toBool());
            premium.setCountry("CA");
            QCOMPARE(premium.selectedCountry(), QString("CA"));
            QCOMPARE(premium.selectedCountryName(), QString("Canada"));
            QCOMPARE(premium.selectedCountryFlag(), zb::countryFlag("CA"));
            QVERIFY(premium.errorMessage().isEmpty());
            premium.setCountry("ZZ");
            QCOMPARE(premium.selectedCountry(), QString("CA"));
        }
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendWarpSettingsAndReset() {
        FakeApi api;
        const QByteArray oldApi = qgetenv("ZONEBLADE_API_BASE");
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        {
            Backend backend(data.path());
            backend.bootstrap();
            QCOMPARE(backend.countries().size(), 5);
            QVERIFY(!backend.showPremiumCountries());
            QVERIFY(!backend.warpEnabled());
            QVERIFY(!backend.warpAuto());
            QVERIFY(!backend.warpCaptcha());

            backend.setWarpEnabled(true);
            backend.setWarpAuto(true);
            backend.setWarpCaptcha(true);
            backend.setShowPremiumCountries(true);
            const QVariantList all = backend.countries();
            QCOMPARE(all.size(), 180);
            int locked = 0;
            QString germanCity;
            for (const QVariant &entry : all) {
                const QVariantMap map = entry.toMap();
                if (map.value("locked").toBool())
                    ++locked;
                if (map.value("code").toString() == "DE")
                    germanCity = map.value("city").toString();
            }
            QCOMPARE(locked, 175);
            QCOMPARE(germanCity, QString("Frankfurt"));
        }
        {
            Backend restored(data.path());
            restored.bootstrap();
            QVERIFY(restored.showPremiumCountries());
            QVERIFY(restored.warpEnabled());
            QVERIFY(restored.warpAuto());
            QVERIFY(restored.warpCaptcha());
            QCOMPARE(restored.countries().size(), 180);

            restored.setBypassList("example.com");
            restored.setDnsProvider("quad9");
            restored.setAutoConnect(true);
            restored.resetSettings();
            QVERIFY(!restored.showPremiumCountries());
            QVERIFY(!restored.warpEnabled());
            QVERIFY(!restored.warpAuto());
            QVERIFY(!restored.warpCaptcha());
            QCOMPARE(restored.countries().size(), 5);
            QVERIFY(restored.bypassList().isEmpty());
            QCOMPARE(restored.dnsProvider(), QString("cloudflare"));
            QVERIFY(!restored.autoConnect());
        }
        if (oldApi.isEmpty())
            qunsetenv("ZONEBLADE_API_BASE");
        else
            qputenv("ZONEBLADE_API_BASE", oldApi);
    }

    void backendPingsTrafficAndLogHelpers() {
        QTemporaryDir data;
        Backend backend(data.path());

        QVERIFY(!backend.countryPingRunning());
        backend.startCountryPingTest();
        QVERIFY(backend.countryPingRunning());
        backend.stopCountryPingTest();
        QVERIFY(!backend.countryPingRunning());

        QSignalSpy trafficSpy(&backend, &Backend::trafficChanged);
        backend.resetTrafficStats();
        QCOMPARE(trafficSpy.count(), 1);
        QCOMPARE(backend.currentSpeedText(), QString("0 B/s"));
        QCOMPARE(backend.sessionTrafficText(), QString("0 B"));
        QVERIFY(backend.speedHistory().isEmpty());

        backend.clearEngineLog();
        QVERIFY(backend.engineLog().isEmpty());
    }

    void backendConnectionMethodTransitions() {
        QTemporaryDir data;
        {
            Backend backend(data.path());
            backend.bootstrap();
            // New installs default to System proxy so Connect works in apps
            // without manual proxy configuration.
            QCOMPARE(backend.connectionMethod(), QString("system-proxy"));
            QCOMPARE(backend.mode(), QString("proxy"));
            QVERIFY(backend.useSystemProxy());
            QCOMPARE(backend.proxyInbound(), QString("mixed"));
            backend.setProxyInbound("socks5");
            QCOMPARE(backend.proxyInbound(), QString("socks5"));

            backend.setConnectionMethod("proxy");
            QCOMPARE(backend.connectionMethod(), QString("proxy"));
            QCOMPARE(backend.mode(), QString("proxy"));
            QVERIFY(!backend.useSystemProxy());

            backend.setConnectionMethod("system-proxy");
            QCOMPARE(backend.connectionMethod(), QString("system-proxy"));
            QCOMPARE(backend.mode(), QString("proxy"));
            QVERIFY(backend.useSystemProxy());

            backend.setConnectionMethod("bogus");
            QCOMPARE(backend.connectionMethod(), QString("system-proxy"));

            backend.setConnectionMethod("proxy");
            QCOMPARE(backend.connectionMethod(), QString("proxy"));

            backend.setConnectionMethod("tun");
            QCOMPARE(backend.connectionMethod(), QString("tun"));
            QCOMPARE(backend.mode(), QString("tun"));
            QVERIFY(!backend.useSystemProxy());

            backend.setConnectionMethod("tun");
            QCOMPARE(backend.connectionMethod(), QString("tun"));

            backend.setConnectionMethod("system-proxy");
            QCOMPARE(backend.connectionMethod(), QString("system-proxy"));
            QCOMPARE(backend.mode(), QString("proxy"));
            QVERIFY(backend.useSystemProxy());

            // The legacy two-way helpers stay consistent with the three-way one.
            backend.setMode("tun");
            QCOMPARE(backend.connectionMethod(), QString("tun"));
            backend.setMode("proxy");
            QCOMPARE(backend.mode(), QString("proxy"));
            backend.setConnectionMethod("system-proxy");
        }
        Backend restored(data.path());
        restored.bootstrap();
        QCOMPARE(restored.connectionMethod(), QString("system-proxy"));
        QCOMPARE(restored.mode(), QString("proxy"));
        QVERIFY(restored.useSystemProxy());
        QCOMPARE(restored.proxyInbound(), QString("socks5"));
    }

    void backendAutoConnectOnLaunch() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        {
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            settings.setValue("autoConnect", true);
            settings.setValue("singBoxPath", "/nonexistent/zoneblade-sing-box");
            settings.sync();
        }
        {
            Backend backend(data.path());
            backend.bootstrap();
            QVERIFY(backend.signedIn());
            QVERIFY(backend.autoConnect());
            // Auto-connect tried right away and reported the missing engine.
            QVERIFY(backend.errorMessage().contains("sing-box was not found"));
            QCOMPARE(backend.connectionState(), QString("disconnected"));
        }
        {
            QSettings settings(data.path() + "/settings.ini", QSettings::IniFormat);
            settings.setValue("autoConnect", false);
            settings.sync();
        }
        Backend manual(data.path());
        manual.bootstrap();
        QVERIFY(manual.signedIn());
        QVERIFY(!manual.autoConnect());
        QVERIFY(manual.errorMessage().isEmpty());
        QCOMPARE(manual.connectionState(), QString("disconnected"));
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendWritesFeatureConfigAndRejectsBadUpstream() {
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data, bin;
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        const QString fakeSingBox = bin.path() + "/sing-box";
        QVERIFY(write(fakeSingBox, "#!/bin/sh\nexit 0\n"));
        QFile::setPermissions(fakeSingBox, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);

        Backend backend(data.path());
        backend.bootstrap();
        QVERIFY(backend.signedIn());
        backend.setSingBoxPath(fakeSingBox);
        QVERIFY(backend.singBoxAvailable());
        backend.setUpstreamProxy("socks5://alice:p%40ss@127.0.0.1:1080");
        backend.setBlockQuic(true);
        backend.setBlockIpv6(true);
        backend.setDnsProvider("quad9");
        backend.setBypassList("example.com, 10.0.0.0/8");
        backend.connectVpn();
        QVERIFY(backend.errorMessage().isEmpty());

        const QString configPath = data.path() + "/sing-box.json";
        QVERIFY(QFile::exists(configPath));
        const QJsonObject config = QJsonDocument::fromJson(contents(configPath)).object();
        const QJsonArray inbounds = config.value("inbounds").toArray();
        QCOMPARE(inbounds.size(), 1);
        QCOMPARE(inbounds.at(0).toObject().value("type").toString(), QString("mixed"));
        QCOMPARE(inbounds.at(0).toObject().value("tag").toString(), QString("mixed-in"));
        QCOMPARE(inbounds.at(0).toObject().value("listen_port").toInt(), backend.activeProxyPort());
        QVERIFY(backend.activeProxyPort() > 0);
        QCOMPARE(backend.localProxyAddress(), QStringLiteral("127.0.0.1:%1").arg(backend.activeProxyPort()));
        const QJsonArray outbounds = config.value("outbounds").toArray();
        QCOMPARE(outbounds.size(), 3);
        QCOMPARE(outbounds.at(0).toObject().value("detour").toString(), QString("upstream"));
        const QJsonObject hop = outbounds.at(1).toObject();
        QCOMPARE(hop.value("type").toString(), QString("socks"));
        QCOMPARE(hop.value("server").toString(), QString("127.0.0.1"));
        QCOMPARE(hop.value("server_port").toInt(), 1080);
        QCOMPARE(hop.value("username").toString(), QString("alice"));
        QCOMPARE(hop.value("password").toString(), QString("p@ss"));
        QCOMPARE(outbounds.at(2).toObject().value("type").toString(), QString("direct"));
        const QJsonArray rules = config.value("route").toObject().value("rules").toArray();
        QCOMPARE(rules.size(), 4);
        QCOMPARE(rules.at(0).toObject().value("protocol").toString(), QString("quic"));
        QCOMPARE(rules.at(1).toObject().value("ip_cidr").toArray(), QJsonArray({"::/0"}));
        QCOMPARE(rules.at(2).toObject().value("domain_suffix").toArray(), QJsonArray({"example.com"}));
        QCOMPARE(rules.at(3).toObject().value("ip_cidr").toArray(), QJsonArray({"10.0.0.0/8"}));
        QVERIFY(!config.contains("dns"));
        const QByteArray goodConfig = contents(configPath);

        // The stub engine exits, so the app falls back to disconnected.
        QTRY_VERIFY_WITH_TIMEOUT(!backend.connecting(), 8000);
        QVERIFY(!backend.connected());

        // An invalid upstream stops connectVpn before the engine starts and
        // leaves the last working config file untouched.
        backend.setUpstreamProxy("ftp://bad:21");
        QVERIFY(!backend.upstreamProxyValid());
        backend.connectVpn();
        QVERIFY(!backend.connecting());
        QVERIFY(!backend.connected());
        QVERIFY(backend.errorMessage().contains("upstream VPN setting is not valid"));
        QVERIFY(backend.errorMessage().contains("unsupported scheme"));
        QCOMPARE(contents(configPath), goodConfig);
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendReloadsFeatureConfigWhileConnected() {
        const QString binary = Engine::findBinary();
        if (binary.isEmpty())
            QSKIP("sing-box is not installed in this environment");
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        QTcpServer probe;
        QVERIFY(probe.listen(QHostAddress::LocalHost, 0));
        const int port = probe.serverPort();
        probe.close();

        Backend backend(data.path());
        backend.bootstrap();
        QVERIFY(backend.signedIn());
        // Keep the test from touching this machine's real desktop proxy env.
        backend.setUseSystemProxy(false);
        backend.setSingBoxPath(binary);
        backend.setConfiguredProxyPort(port);
        backend.setUpstreamProxy("socks5://127.0.0.1:1");
        backend.connectVpn();
        QTRY_VERIFY_WITH_TIMEOUT(canConnect(static_cast<quint16>(port)), 15000);
        QVERIFY(backend.connecting() || backend.connected());
        QVERIFY(backend.errorMessage().isEmpty());
        const QString configPath = data.path() + "/sing-box.json";
        {
            const QJsonArray inbounds = QJsonDocument::fromJson(contents(configPath)).object()
                                            .value("inbounds").toArray();
            QCOMPARE(inbounds.size(), 1);
            QCOMPARE(inbounds.at(0).toObject().value("type").toString(), QString("mixed"));
            QCOMPARE(inbounds.at(0).toObject().value("tag").toString(), QString("mixed-in"));
            QCOMPARE(inbounds.at(0).toObject().value("listen_port").toInt(), port);
        }

        // Feature changes rewrite the config and reload sing-box in place.
        backend.setBlockQuic(true);
        QJsonObject config = QJsonDocument::fromJson(contents(configPath)).object();
        QCOMPARE(config.value("outbounds").toArray().at(1).toObject().value("type").toString(), QString("socks"));
        QJsonArray rules = config.value("route").toObject().value("rules").toArray();
        QCOMPARE(rules.size(), 1);
        QCOMPARE(rules.at(0).toObject().value("protocol").toString(), QString("quic"));
        QTest::qWait(700);
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));
        QVERIFY(backend.connecting() || backend.connected());

        backend.setUpstreamProxy("http://127.0.0.1:2");
        config = QJsonDocument::fromJson(contents(configPath)).object();
        QCOMPARE(config.value("outbounds").toArray().at(1).toObject().value("type").toString(), QString("http"));
        QCOMPARE(config.value("outbounds").toArray().at(1).toObject().value("server_port").toInt(), 2);
        QTest::qWait(700);
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));

        backend.setBypassList("example.org");
        config = QJsonDocument::fromJson(contents(configPath)).object();
        rules = config.value("route").toObject().value("rules").toArray();
        QCOMPARE(rules.size(), 2);
        QCOMPARE(rules.at(1).toObject().value("domain_suffix").toArray(), QJsonArray({"example.org"}));
        QTest::qWait(700);
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));

        backend.setBlockIpv6(true);
        config = QJsonDocument::fromJson(contents(configPath)).object();
        QCOMPARE(config.value("route").toObject().value("rules").toArray().size(), 3);
        QTest::qWait(700);
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));

        // Selecting another exit updates the live config and status.
        backend.setCountry("DE");
        config = QJsonDocument::fromJson(contents(configPath)).object();
        QCOMPARE(config.value("outbounds").toArray().at(0).toObject().value("server").toString(),
                 QString("de.free.zoneblade.com"));
        QVERIFY(backend.statusText().contains("Germany"));
        QTest::qWait(700);
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));
        QVERIFY(backend.connecting() || backend.connected());

        // An invalid edit never rewrites or reloads the running engine.
        const QByteArray beforeInvalid = contents(configPath);
        backend.setUpstreamProxy("socks5://proxy.example");
        QVERIFY(!backend.upstreamProxyValid());
        QCOMPARE(contents(configPath), beforeInvalid);
        QVERIFY(backend.connecting() || backend.connected());

        // Restoring a valid chain reloads successfully and keeps the session up.
        backend.setUpstreamProxy("socks5://127.0.0.1:1080");
        config = QJsonDocument::fromJson(contents(configPath)).object();
        QCOMPARE(config.value("outbounds").toArray().at(1).toObject().value("type").toString(), QString("socks"));
        QTest::qWait(700);
        QVERIFY(backend.connecting() || backend.connected());
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));
        backend.disconnectVpn();
        QCOMPARE(backend.connectionState(), QString("disconnected"));
        qunsetenv("ZONEBLADE_API_BASE");
    }

    void backendLiveProxyListensOnSingleInbound() {
        const QString binary = Engine::findBinary();
        if (binary.isEmpty())
            QSKIP("sing-box is not installed in this environment");
        FakeApi api;
        const QByteArray oldApi = qgetenv("ZONEBLADE_API_BASE");
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data;
        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));

        QTcpServer probe;
        QVERIFY(probe.listen(QHostAddress::LocalHost, 0));
        const int port = probe.serverPort();
        probe.close();

        Backend backend(data.path());
        backend.bootstrap();
        QVERIFY(backend.signedIn());
        backend.setUseSystemProxy(false);
        backend.setSingBoxPath(binary);
        backend.setConfiguredProxyPort(port);
        backend.connectVpn();
        QTRY_VERIFY_WITH_TIMEOUT(canConnect(static_cast<quint16>(port)), 15000);
        QVERIFY(backend.connecting() || backend.connected());
        QVERIFY2(backend.errorMessage().isEmpty(), qPrintable(backend.errorMessage()));
        QCOMPARE(backend.activeProxyPort(), port);
        QCOMPARE(backend.localProxyAddress(), QStringLiteral("127.0.0.1:%1").arg(port));

        const QJsonObject config = QJsonDocument::fromJson(contents(data.path() + "/sing-box.json")).object();
        const QJsonArray inbounds = config.value("inbounds").toArray();
        QCOMPARE(inbounds.size(), 1);
        QCOMPARE(inbounds.at(0).toObject().value("type").toString(), QString("mixed"));
        QCOMPARE(inbounds.at(0).toObject().value("tag").toString(), QString("mixed-in"));
        QCOMPARE(inbounds.at(0).toObject().value("listen_port").toInt(), port);

        // The single mixed loopback listener accepts both HTTP and SOCKS5.
        // An origin-form request is rejected locally by the HTTP proxy parser,
        // so this checks the HTTP inbound without depending on the exit server.
        QTcpSocket httpSocket;
        httpSocket.connectToHost(QHostAddress::LocalHost, static_cast<quint16>(port));
        QTRY_VERIFY_WITH_TIMEOUT(httpSocket.state() == QTcpSocket::ConnectedState, 3000);
        httpSocket.write("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n");
        httpSocket.flush();
        QTRY_VERIFY_WITH_TIMEOUT(httpSocket.bytesAvailable() > 0, 3000);
        QVERIFY(httpSocket.readAll().startsWith("HTTP/1.1 400 Bad Request"));
        httpSocket.abort();

        QTcpSocket socksSocket;
        socksSocket.connectToHost(QHostAddress::LocalHost, static_cast<quint16>(port));
        QTRY_VERIFY_WITH_TIMEOUT(socksSocket.state() == QTcpSocket::ConnectedState, 3000);
        socksSocket.write(QByteArray::fromHex("050100"));
        socksSocket.flush();
        QTRY_VERIFY_WITH_TIMEOUT(socksSocket.bytesAvailable() >= 2, 3000);
        QCOMPARE(socksSocket.read(2), QByteArray::fromHex("0500"));
        socksSocket.abort();

        backend.disconnectVpn();
        QTRY_VERIFY(!backend.connected());
        QVERIFY(backend.localProxyAddress().isEmpty());
        if (oldApi.isEmpty())
            qunsetenv("ZONEBLADE_API_BASE");
        else
            qputenv("ZONEBLADE_API_BASE", oldApi);
    }

    // -----------------------------------------------------------------------
    // Starter widget tests (kept intact)

    void themeFallsBack() {
        QTemporaryDir dir;
        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QColor("#FF4B4B"));
        QCOMPARE(theme.accentForeground(), QColor("black"));
        QVERIFY(!theme.light());
        QCOMPARE(theme.radius(), 0);
    }

    void themeReadsThePalette() {
        QTemporaryDir dir;
        QVERIFY(QDir(dir.path()).mkpath("theme"));
        QVERIFY(write(dir.path() + "/theme/colors.toml", "mode = \"light\"\n"
                                                         "theme_type = \"dark\"\n"
                                                         "accent = \"#112233\"\n"
                                                         "bg = #fafafa # paper\n"
                                                         "foreground = '#202020'\n"
                                                         "color1 = \"#aa0000\"\n"));

        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QColor("#112233"));
        QCOMPARE(theme.accentForeground(), QColor("white"));
        QCOMPARE(theme.background(), QColor("#fafafa"));
        QCOMPARE(theme.foreground(), QColor("#202020"));
        QCOMPARE(theme.colors().value("red").value<QColor>(), QColor("#aa0000"));
        QVERIFY(theme.light());
    }

    void themeAsksHyprlandAgainOnlyWhenItReloads() {
        // The fake Hyprland lives outside the theme directory, whose changes
        // the Theme also follows.
        QTemporaryDir dir, hypr;
        const QString command = fakeHyprctl(hypr.path());
        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":4}"));
        QLocalServer events;
        QVERIFY(events.listen(hypr.filePath("events.sock")));

        // Once on start, and once more when the event socket connects.
        Theme theme(dir.path(), nullptr, command, events.fullServerName());
        QTRY_VERIFY(events.hasPendingConnections());
        QLocalSocket *hyprland = events.nextPendingConnection();
        QTRY_COMPARE(lines(hypr.filePath("calls")), 2);
        QTRY_COMPARE(theme.radius(), 4);

        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":10}"));
        QTest::qWait(300);
        QCOMPARE(lines(hypr.filePath("calls")), 2);
        // Events arrive in pieces; only a whole configreloaded line counts.
        hyprland->write("activewindow>>kitty,~\nconfigrel");
        hyprland->flush();
        QTest::qWait(100);
        QCOMPARE(lines(hypr.filePath("calls")), 2);
        hyprland->write("oaded>>\n");
        QTRY_COMPARE(theme.radius(), 10);
        QCOMPARE(lines(hypr.filePath("calls")), 3);
    }

    void themeReachesHyprlandOnceItListens() {
        QTemporaryDir dir, hypr;
        const QString command = fakeHyprctl(hypr.path());
        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":4}"));
        Theme theme(dir.path(), nullptr, command, hypr.filePath("events.sock"));
        QTRY_COMPARE(theme.radius(), 4);

        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":8}"));
        QLocalServer events;
        QVERIFY(events.listen(hypr.filePath("events.sock")));
        QTRY_VERIFY_WITH_TIMEOUT(events.hasPendingConnections(), 5000);
        QTRY_COMPARE(theme.radius(), 8);
    }

    void translatorFallsBackToEnglish() {
        QTemporaryDir dir;
        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.language(), QString("en"));
        QVERIFY(translator.translate("Main", "Save").isNull());
    }

    void translatorFollowsTheLanguageFile() {
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/language", "pt-BR\n"));
        QVERIFY(write(dir.path() + "/pt.json", R"({"Save": "Guardar", "Open": "Abrir"})"));
        QVERIFY(write(dir.path() + "/pt-BR.json", R"({"Save": "Salvar"})"));

        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.language(), QString("pt-BR"));
        QCOMPARE(translator.translate("Main", "Save"), QString("Salvar"));
        QCOMPARE(translator.translate("Main", "Open"), QString("Abrir"));
        QVERIFY(translator.translate("Main", "Quit").isNull());
    }

    void translatorSeesAFirstPick() {
        // Before the first pick there is no ~/.config/omarchy to watch.
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/da.json", R"({"Save": "Gem"})"));
        Translator translator(dir.path() + "/omarchy/language", dir.path());
        QVERIFY(QDir(dir.path()).mkpath("omarchy"));
        QVERIFY(write(dir.path() + "/omarchy/language", "da\n"));
        QTRY_COMPARE(translator.translate("Main", "Save"), QString("Gem"));
    }

    void translatorPicksPluralForms() {
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/language", "ru\n"));
        QVERIFY(write(dir.path() + "/en.json", R"({"%n clips": {"one": "%n clip", "other": "%n clips"},
                                                   "%n files": {"one": "%n file", "other": "%n files"}})"));
        QVERIFY(write(dir.path() + "/ru.json", R"({"%n clips": {"one": "%n клип", "few": "%n клипа", "many": "%n клипов", "other": "%n клипа"}})"));

        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 21), QString("%n клип"));
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 22), QString("%n клипа"));
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 25), QString("%n клипов"));
        // An untranslated counted string falls back to English, with English rules.
        QCOMPARE(translator.translate("Main", "%n files", nullptr, 21), QString("%n files"));
    }

    void translatorUsesInAppLanguagePreference() {
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/language", "en\n"));
        QVERIFY(write(dir.path() + "/fa.json", R"({"Save": "ذخیره"})"));
        const QString preferenceFile = dir.path() + "/data/language.txt";
        Translator translator(dir.path() + "/language", dir.path());
        translator.setPreferenceFile(preferenceFile);
        QCOMPARE(translator.preference(), QString());
        QCOMPARE(translator.language(), QString("en"));

        translator.setLanguage("fa");
        QCOMPARE(translator.preference(), QString("fa"));
        QCOMPARE(translator.language(), QString("fa"));
        QCOMPARE(translator.translate("Main", "Save"), QString("ذخیره"));
        QVERIFY(QFile::exists(preferenceFile));
        QCOMPARE(QString::fromUtf8(contents(preferenceFile)).trimmed(), QString("fa"));

        Translator restored(dir.path() + "/language", dir.path());
        restored.setPreferenceFile(preferenceFile);
        QCOMPARE(restored.preference(), QString("fa"));
        QCOMPARE(restored.translate("Main", "Save"), QString("ذخیره"));

        translator.setLanguage("system");
        QCOMPARE(translator.preference(), QString());
        QCOMPARE(translator.language(), QString("en"));
        QVERIFY(translator.translate("Main", "Save").isEmpty());
    }

    void englishCatalogListsEveryString() {
        // en.json is what translators work from: every text the sources
        // translate is in it, as itself or, when counted, as its English
        // plural forms, and nothing else is.
        const QString sources = QFileInfo(QFINDTESTDATA("../src/Main.qml")).absolutePath();
        QStringList problems;
        const QMap<QString, bool> used = translatables(sources, &problems);
        const QJsonObject english = readCatalog(sources + "/i18n/en.json");
        for (auto it = used.begin(); it != used.end(); ++it) {
            const QJsonValue value = english.value(it.key());
            if (value.isUndefined())
                problems << "missing from en.json: " + it.key();
            else if (it.value() && (value.toObject().keys() != QStringList{"one", "other"}
                                    || value.toObject().value("other").toString() != it.key()))
                problems << "counted, so needs its one and other forms: " + it.key();
            else if (!it.value() && value.toString() != it.key())
                problems << "should be itself: " + it.key();
        }
        for (const QString &key : english.keys())
            if (!used.contains(key))
                problems << "in en.json but no source translates it: " + key;
        if (!problems.isEmpty())
            problems << QString("used strings: %1").arg(used.size());
        QVERIFY2(problems.isEmpty(), qPrintable(problems.join('\n')));
    }

    void catalogsMatchTheEnglishOne() {
        // A catalog may lack a string (it shows in English meanwhile), but what
        // it has translates something in en.json, with the same placeholders,
        // and a counted string has every form its language uses.
        const QString folder = QFileInfo(QFINDTESTDATA("../src/i18n/en.json")).absolutePath();
        const QJsonObject english = readCatalog(folder + "/en.json");
        QStringList problems;
        for (const QFileInfo &file : QDir(folder).entryInfoList({"*.json"}, QDir::Files)) {
            const QString code = file.completeBaseName();
            const QJsonObject catalog = readCatalog(file.filePath());
            if (catalog.isEmpty())
                problems << code + ": not a JSON object, or empty";
            // Some languages reach a form only at a million ("many" in French).
            QSet<QString> categories{"other", Translator::pluralCategory(code, 1000000)};
            for (long long n = 0; n <= 1000; ++n)
                categories << Translator::pluralCategory(code, n);
            for (auto it = catalog.begin(); it != catalog.end(); ++it) {
                const QString where = code + ": " + it.key() + ": ";
                const QJsonValue source = english.value(it.key());
                if (source.isUndefined()) {
                    problems << where + "not in en.json";
                } else if (source.isString()) {
                    if (!it.value().isString() || it.value().toString().isEmpty())
                        problems << where + "needs a translation";
                    else if (placeholders(it.value().toString()) != placeholders(it.key()))
                        problems << where + "has other placeholders than the English";
                } else {
                    const QJsonObject forms = it.value().toObject();
                    const QStringList wanted = placeholders(source.toObject().value("other").toString());
                    for (const QString &category : categories)
                        if (forms.value(category).toString().isEmpty())
                            problems << where + "needs its " + category + " form";
                    // A form other than "other" may say its number in words.
                    for (auto form = forms.begin(); form != forms.end(); ++form) {
                        const QStringList has = placeholders(form.value().toString());
                        QStringList needed = wanted;
                        if (form.key() != "other")
                            needed.removeIf([&](const QString &p) { return p.endsWith('n') && !has.contains(p); });
                        if (has != needed)
                            problems << where + form.key() + " has other placeholders than the English";
                    }
                }
            }
        }
        QVERIFY2(problems.isEmpty(), qPrintable(problems.join('\n')));
    }

#if defined(Q_OS_LINUX)
    void linuxSystemProxyUpdatesDesktopEnvironment() {
        QTemporaryDir dir;
        PathRestorer pathRestorer;
        const QString bin = dir.path() + "/bin";
        const QString logPath = dir.path() + "/calls.log";
        QVERIFY(installFakeSystemProxyTools(bin, logPath));
        qputenv("PATH", (bin + ":" + pathRestorer.oldPath).toUtf8());
        QVERIFY(SystemProxy::isSupported());

        QString error;
        QVERIFY2(SystemProxy::enable("127.0.0.1", 17999, "mixed", &error), qPrintable(error));
        const QString log = QString::fromUtf8(contents(logPath));
        QVERIFY(log.contains("gsettings|list-keys|org.gnome.system.proxy"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy|mode|manual"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.http|host|127.0.0.1"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.http|port|17999"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.https|host|127.0.0.1"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.https|port|17999"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|host|127.0.0.1"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|port|17999"));
        QVERIFY(log.contains(
            "gsettings|set|org.gnome.system.proxy|ignore-hosts|['localhost', '127.0.0.0/8', '::1']"));
        QVERIFY(log.contains("systemctl|--user|set-environment|http_proxy=http://127.0.0.1:17999|"));
        QVERIFY(log.contains("|https_proxy=http://127.0.0.1:17999|"));
        QVERIFY(log.contains("|HTTP_PROXY=http://127.0.0.1:17999|"));
        QVERIFY(log.contains("|HTTPS_PROXY=http://127.0.0.1:17999|"));
        QVERIFY(log.contains("|socks_proxy=socks5h://127.0.0.1:17999|"));
        QVERIFY(log.contains("|all_proxy=socks5h://127.0.0.1:17999|"));
        QVERIFY(log.contains("|SOCKS_PROXY=socks5h://127.0.0.1:17999|"));
        QVERIFY(log.contains("|ALL_PROXY=socks5h://127.0.0.1:17999|"));
        QVERIFY(log.contains("|no_proxy=localhost,127.0.0.1,::1|"));
        QVERIFY(log.contains("|NO_PROXY=localhost,127.0.0.1,::1"));
        QVERIFY(log.contains("dbus-update-activation-environment|http_proxy=http://127.0.0.1:17999|"));
        QVERIFY(log.contains("hyprctl|eval|hl.env(\"http_proxy\", \"http://127.0.0.1:17999\")"));
        QVERIFY(log.contains("hl.env(\"all_proxy\", \"socks5h://127.0.0.1:17999\")"));
        QVERIFY(log.contains("hl.env(\"NO_PROXY\", \"localhost,127.0.0.1,::1\")"));

        QVERIFY(write(logPath, {}));
        QVERIFY(SystemProxy::disable(&error));
        const QString cleared = QString::fromUtf8(contents(logPath));
        QVERIFY(cleared.contains("gsettings|set|org.gnome.system.proxy|mode|none"));
        // D-Bus mirrors values into the systemd user manager, so it must run
        // before unset-environment or the variables come back empty.
        QVERIFY(cleared.indexOf("dbus-update-activation-environment|http_proxy=")
                < cleared.indexOf("systemctl|--user|unset-environment|"));
        QVERIFY(cleared.contains(
            "systemctl|--user|unset-environment|http_proxy|https_proxy|socks_proxy|all_proxy|HTTP_PROXY|HTTPS_PROXY|SOCKS_PROXY|ALL_PROXY|no_proxy|NO_PROXY"));
        QVERIFY(cleared.contains("dbus-update-activation-environment|http_proxy=|https_proxy="));
        QVERIFY(cleared.contains("dbus-update-activation-environment|http_proxy=|https_proxy=|socks_proxy=|"));
        QVERIFY(cleared.contains("hyprctl|eval|hl.env(\"http_proxy\", \"\")"));
        QVERIFY(cleared.contains("hl.env(\"all_proxy\", \"\")"));
    }

    void linuxSystemProxyFollowsSelectedInbound() {
        QTemporaryDir dir;
        PathRestorer pathRestorer;
        const QString bin = dir.path() + "/bin";
        const QString logPath = dir.path() + "/calls.log";
        QVERIFY(installFakeSystemProxyTools(bin, logPath));
        qputenv("PATH", (bin + ":" + pathRestorer.oldPath).toUtf8());
        QString error;

        QVERIFY2(SystemProxy::enable("127.0.0.1", 18001, "http", &error), qPrintable(error));
        QString log = QString::fromUtf8(contents(logPath));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.http|host|127.0.0.1"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|host|"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|port|0"));
        QVERIFY(log.contains("http_proxy=http://127.0.0.1:18001"));
        QVERIFY(log.contains("socks_proxy=|all_proxy=|SOCKS_PROXY=|ALL_PROXY=|no_proxy="));
        QVERIFY(!log.contains("socks_proxy=socks5h://"));

        QVERIFY(write(logPath, {}));
        QVERIFY2(SystemProxy::enable("127.0.0.1", 18002, "socks5", &error), qPrintable(error));
        log = QString::fromUtf8(contents(logPath));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.http|host|"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.http|port|0"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.https|host|"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|host|127.0.0.1"));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy.socks|port|18002"));
        QVERIFY(log.contains("socks_proxy=socks5h://127.0.0.1:18002"));
        QVERIFY(!log.contains("http_proxy=http://127.0.0.1:18002"));
    }

    void linuxSystemProxySucceedsWhenOneBackendWorks() {
        QTemporaryDir dir;
        PathRestorer pathRestorer;
        const QString bin = dir.path() + "/bin";
        const QString logPath = dir.path() + "/calls.log";
        // gsettings is broken (or the schema is absent); the environment tools work.
        QVERIFY(installFakeSystemProxyTools(bin, logPath, 1));
        qputenv("PATH", (bin + ":" + pathRestorer.oldPath).toUtf8());
        QString error;
        QVERIFY2(SystemProxy::enable("127.0.0.1", 17890, "mixed", &error), qPrintable(error));
        const QString log = QString::fromUtf8(contents(logPath));
        QVERIFY(log.contains("systemctl|--user|set-environment|http_proxy=http://127.0.0.1:17890|"));
        QVERIFY(log.contains("socks_proxy=socks5h://127.0.0.1:17890"));
    }

    void backendClearsStaleSystemProxyOnLaunch() {
        QTemporaryDir dir;
        PathRestorer pathRestorer;
        const QString bin = dir.path() + "/bin";
        const QString logPath = dir.path() + "/calls.log";
        QVERIFY(installFakeSystemProxyTools(bin, logPath));
        qputenv("PATH", (bin + ":" + pathRestorer.oldPath).toUtf8());
        const QString dataDir = dir.path() + "/data";
        QVERIFY(QDir().mkpath(dataDir));
        QVERIFY(write(dataDir + "/system-proxy.active", "17890"));
        {
            Backend backend(dataDir);
            backend.bootstrap();
        }
        QVERIFY(!QFile::exists(dataDir + "/system-proxy.active"));
        const QString log = QString::fromUtf8(contents(logPath));
        QVERIFY(log.contains("gsettings|set|org.gnome.system.proxy|mode|none"));
        QVERIFY(log.contains("systemctl|--user|unset-environment"));
        QVERIFY(log.contains("hyprctl|eval|hl.env(\"http_proxy\", \"\")"));
    }

    void backendSystemProxyAppliesAndClears() {
        const QString binary = Engine::findBinary();
        if (binary.isEmpty())
            QSKIP("sing-box is not installed in this environment");
        FakeApi api;
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir data, dir;
        PathRestorer pathRestorer;
        const QString bin = dir.path() + "/bin";
        const QString logPath = dir.path() + "/calls.log";
        QVERIFY(installFakeSystemProxyTools(bin, logPath));
        qputenv("PATH", (bin + ":" + pathRestorer.oldPath).toUtf8());

        zb::Session session;
        session.deviceId = "dev-own-001";
        session.accessToken = "at-own-1";
        session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
        session.refreshToken = "rt-1";
        session.plan = "free";
        session.label = "Tomato VPN Desktop (test)";
        QVERIFY(write(data.path() + "/session.json", QJsonDocument(session.toJson()).toJson()));
        QTcpServer probe;
        QVERIFY(probe.listen(QHostAddress::LocalHost, 0));
        const int port = probe.serverPort();
        probe.close();

        Backend backend(data.path());
        backend.bootstrap();
        backend.setUseSystemProxy(false);
        backend.setSingBoxPath(binary);
        backend.setConfiguredProxyPort(port);
        backend.setUpstreamProxy("socks5://127.0.0.1:1");
        backend.connectVpn();
        QTRY_VERIFY_WITH_TIMEOUT(canConnect(static_cast<quint16>(port)), 15000);
        QVERIFY(backend.connecting() || backend.connected());
        QVERIFY(backend.errorMessage().isEmpty());

        QVERIFY(write(logPath, {}));
        backend.setUseSystemProxy(true);
        QVERIFY(backend.useSystemProxy());
        QTRY_VERIFY_WITH_TIMEOUT(QFile::exists(data.path() + "/system-proxy.active"), 5000);
        QTRY_VERIFY(contents(logPath).contains("systemctl|--user|set-environment|http_proxy=http://127.0.0.1:"));

        QVERIFY(write(logPath, {}));
        backend.setUseSystemProxy(false);
        QVERIFY(!backend.useSystemProxy());
        QVERIFY(!QFile::exists(data.path() + "/system-proxy.active"));
        QTRY_VERIFY(contents(logPath).contains("gsettings|set|org.gnome.system.proxy|mode|none"));
        QVERIFY(!QString::fromUtf8(contents(logPath)).contains("omarchy-restart-browser"));
        backend.disconnectVpn();
        qunsetenv("ZONEBLADE_API_BASE");
    }
#endif

    void deviceCardLayoutFitsButtonsAndFooter() {
        FakeApi api;
        const QByteArray oldApi = qgetenv("ZONEBLADE_API_BASE");
        qputenv("ZONEBLADE_API_BASE", api.baseUrl().toUtf8());
        QTemporaryDir dir;
        {
            zb::Session session =
                zb::Session::fromJson(api.sessionJson("dev-own-001", "at-own-1", "rt-1"));
            session.accessTokenExpiresAt = QString::fromLatin1(isoFromNow(900));
            session.label = "Tomato VPN Desktop (test)";
            QVERIFY(write(dir.path() + "/data/session.json",
                          QJsonDocument(session.toJson()).toJson()));
        }
        Translator translator(dir.path() + "/language");
        QCoreApplication::installTranslator(&translator);
        Theme theme(dir.path());
        Backend backend(dir.path() + "/data");
        backend.bootstrap();
        QVERIFY(backend.signedIn());
        QTRY_VERIFY_WITH_TIMEOUT(backend.deviceStatusSummary().contains("US"), 5000);

        QQmlApplicationEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const auto &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty("translator", &translator);
        engine.rootContext()->setContextProperty("theme", &theme);
        engine.rootContext()->setContextProperty("backend", &backend);
        QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
        engine.load(QUrl("qrc:/Main.qml"));
        QVERIFY(!engine.rootObjects().isEmpty());
        auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));

        auto fits = [&]() -> bool {
            auto *heroMap = item(window->contentItem(), "heroMap");
            auto *connect = item(window->contentItem(), "connectButton");
            auto *location = item(window->contentItem(), "allLocationsButton");
            auto *traffic = item(window->contentItem(), "trafficCard");
            auto *status = item(window->contentItem(), "statusText");
            auto *nav = item(window->contentItem(), "navOverviewButton");
            if (!heroMap || !connect || !location || !traffic || !status || !nav)
                return false;
            auto inside = [&](QQuickItem *entry) {
                const QPointF origin = entry->mapToScene(QPointF(0, 0));
                const QPointF end = entry->mapToScene(QPointF(entry->width(), entry->height()));
                return origin.x() >= -1.0 && origin.y() >= -1.0
                       && end.x() <= window->width() + 1.0
                       && end.y() <= window->height() + 1.0;
            };
            auto bottom = [](QQuickItem *entry) {
                return entry->mapToScene(QPointF(0, entry->height())).y();
            };
            auto top = [](QQuickItem *entry) {
                return entry->mapToScene(QPointF(0, 0)).y();
            };
            return connect->isVisible() && location->isVisible() && traffic->isVisible()
                   && status->isVisible() && nav->isVisible() && inside(connect)
                   && inside(location) && inside(traffic) && inside(nav)
                   && inside(heroMap) && inside(status)
                   && top(traffic) >= bottom(location) - 0.5;
        };
        QTRY_VERIFY_WITH_TIMEOUT(fits(), 5000);
        window->resize(900, 680);
        QTRY_VERIFY_WITH_TIMEOUT(fits(), 5000);
        window->resize(1120, 760);
        QTRY_VERIFY_WITH_TIMEOUT(fits(), 5000);
        window->resize(1440, 900);
        QTRY_VERIFY_WITH_TIMEOUT(fits(), 5000);
        QVERIFY(!item(window->contentItem(), "usageCard"));
        QVERIFY(!item(window->contentItem(), "usedText"));
        QVERIFY(!item(window->contentItem(), "resetUsageButton"));
        QCOMPARE(api.count("/api/v1/usage"), 0);
        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join('\n')));
        QCoreApplication::removeTranslator(&translator);
        if (oldApi.isEmpty())
            qunsetenv("ZONEBLADE_API_BASE");
        else
            qputenv("ZONEBLADE_API_BASE", oldApi);
    }

    void apiUsesUpstreamAndFallsBackToDirect() {
        FakeApi proxyApi;
        ApiClient client;
        client.setBaseUrl("http://127.0.0.1:9");
        client.setUpstreamProxy(QStringLiteral("http://127.0.0.1:%1").arg(proxyApi.server.serverPort()));
        QSignalSpy puzzle(&client, &ApiClient::puzzleReceived);
        QSignalSpy failed(&client, &ApiClient::failed);
        client.fetchPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(puzzle.count(), 1, 5000);
        QCOMPARE(failed.count(), 0);
        QCOMPARE(proxyApi.count("/api/v1/devices/puzzle"), 1);

        // A dead local upstream falls back to the direct connection.
        FakeApi directApi;
        client.setBaseUrl(directApi.baseUrl());
        client.setUpstreamProxy("socks5://127.0.0.1:1");
        client.fetchPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(puzzle.count(), 2, 5000);
        QCOMPARE(failed.count(), 0);
        QCOMPARE(directApi.count("/api/v1/devices/puzzle"), 1);

        // Invalid or unsupported upstream URLs are ignored.
        client.setUpstreamProxy("not a valid url");
        client.fetchPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(puzzle.count(), 3, 5000);
        QCOMPARE(directApi.count("/api/v1/devices/puzzle"), 2);
    }

    void captchaRoutesRetryNetworkFailureButStopOnRateLimit() {
        // Unstable network: first route (dead upstream) fails, the next
        // route (direct) succeeds; the chain must not give up early.
        FakeApi directApi;
        ApiClient client;
        client.setBaseUrl(directApi.baseUrl());
        client.setUpstreamProxy("socks5://127.0.0.1:1");
        QSignalSpy puzzle(&client, &ApiClient::puzzleReceived);
        QSignalSpy failed(&client, &ApiClient::failed);
        client.fetchPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(puzzle.count(), 1, 8000);
        QCOMPARE(failed.count(), 0);
        QCOMPARE(directApi.count("/api/v1/devices/puzzle"), 1);

        // Rate limit is not a network failure: exactly one attempt, then the
        // human check opens. Retrying through more routes would hammer it.
        FakeApi limitedApi;
        limitedApi.puzzleRateLimited = true;
        ApiClient limited;
        limited.setBaseUrl(limitedApi.baseUrl());
        QSignalSpy limitedFailed(&limited, &ApiClient::failed);
        limited.fetchPuzzle();
        QTRY_COMPARE_WITH_TIMEOUT(limitedFailed.count(), 1, 8000);
        QCOMPARE(limitedApi.count("/api/v1/devices/puzzle"), 1);
    }

    void windowLoadsAndShowsTheApp() {
        QTemporaryDir dir;
        const QByteArray oldApi = qgetenv("ZONEBLADE_API_BASE");
        qputenv("ZONEBLADE_API_BASE", "http://127.0.0.1:9");
        // Seed the cached app list so the picker opens instantly even in a
        // minimal environment without desktop launcher entries.
        const QJsonArray cachedApps{
            QJsonObject{{"id", "org.example.Mail"}, {"name", "Mail"}, {"icon", "mail"}, {"iconUrl", ""}},
            QJsonObject{{"id", "org.example.Chat"}, {"name", "Chat"}, {"icon", "chat"}, {"iconUrl", ""}},
        };
        QVERIFY(write(dir.path() + "/data/apps.json", QJsonDocument(cachedApps).toJson()));
        Translator translator(dir.path() + "/language");
        QCoreApplication::installTranslator(&translator);
        Theme theme(dir.path());
        Backend backend(dir.path() + "/data");

        QQmlApplicationEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const auto &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty("translator", &translator);
        engine.rootContext()->setContextProperty("theme", &theme);
        engine.rootContext()->setContextProperty("backend", &backend);
        QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
        engine.load(QUrl("qrc:/Main.qml"));
        QVERIFY(!engine.rootObjects().isEmpty());
        auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));

        // Home: fixed non-scrolling layout with power, map, location and
        // unlimited traffic card; no legacy usage widgets.
        auto *status = item(window->contentItem(), "statusText");
        QVERIFY(status);
        QTRY_COMPARE(status->property("text").toString(), QString("Not connected"));
        auto *exitIp = item(window->contentItem(), "exitIp");
        QVERIFY(exitIp);
        QCOMPARE(exitIp->property("text").toString(), QString("—"));
        auto *heroMap = item(window->contentItem(), "heroMap");
        QVERIFY(heroMap);
        QVERIFY(heroMap->isVisible());
        auto *heroHint = item(window->contentItem(), "heroHint");
        QVERIFY(heroHint);
        QCOMPARE(heroHint->property("text").toString(), QString("Verify you're human to begin."));
        auto *heroVerify = item(window->contentItem(), "heroVerifyButton");
        QVERIFY(heroVerify);
        QVERIFY(heroVerify->isVisible());
        QVERIFY(!item(window->contentItem(), "heroRegisterButton"));
        QVERIFY(!item(window->contentItem(), "usageCard"));
        QVERIFY(!item(window->contentItem(), "usedText"));
        QVERIFY(item(window->contentItem(), "brandLogo"));
        QVERIFY(item(window->contentItem(), "navOverviewButton"));
        QVERIFY(item(window->contentItem(), "settingsButton"));
        QVERIFY(!item(window->contentItem(), "accountNavButton"));
        auto *trafficCard = item(window->contentItem(), "trafficCard");
        QVERIFY(trafficCard);
        for (QQuickItem *ancestor = trafficCard; ancestor; ancestor = ancestor->parentItem())
            QVERIFY(!ancestor->inherits("QQuickFlickable"));

        auto *button = item(window->contentItem(), "connectButton");
        QVERIFY(button);
        auto *glyph = item(window->contentItem(), "powerGlyph");
        QVERIFY(glyph);
        QCOMPARE(glyph->property("iconColor").value<QColor>(), QColor("#ffffff"));
        QCOMPARE(button->property("text").toString(), QString("Connect"));

        // Signed-out connect opens the human-verification sheet; only the
        // human check button is offered. The X button and Escape dismiss it.
        const QPoint center = button->mapToScene(QPointF(button->width() / 2, button->height() / 2)).toPoint();
        QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, center);
        auto *loginDialog = window->findChild<QObject *>("loginDialog");
        QVERIFY(loginDialog);
        QTRY_VERIFY(loginDialog->property("opened").toBool());
        auto *loginContent = loginDialog->property("contentItem").value<QQuickItem *>();
        QVERIFY(loginContent);
        QVERIFY(item(loginContent, "humanCheckButton"));
        QVERIFY(!item(loginContent, "registerButton"));
        QVERIFY(!item(loginContent, "scanChromeButton"));
        auto *closeLogin = item(loginContent, "loginCloseButton");
        QVERIFY(closeLogin);
        const QPoint closePoint =
            closeLogin->mapToScene(QPointF(closeLogin->width() / 2, closeLogin->height() / 2)).toPoint();
        QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, closePoint);
        QTRY_VERIFY(!loginDialog->property("visible").toBool());
        QMetaObject::invokeMethod(loginDialog, "open");
        QTRY_VERIFY(loginDialog->property("opened").toBool());
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!loginDialog->property("visible").toBool());

        auto *help = window->findChild<QObject *>("help");
        QVERIFY(help);
        QTest::keyClick(window, '?');
        QTRY_VERIFY(help->property("opened").toBool());
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!help->property("visible").toBool());

        // Servers page: unavailable destinations stay hidden, search, pick,
        // empty search state and shortcut-safe search typing.
        auto *locations = window->findChild<QObject *>("locationDialog");
        QVERIFY(locations);
        auto *allLocations = item(window->contentItem(), "allLocationsButton");
        QVERIFY(allLocations);
        QMetaObject::invokeMethod(allLocations, "clicked");
        QTRY_VERIFY(locations->property("opened").toBool());
        auto *locationsContent = locations->property("contentItem").value<QQuickItem *>();
        QVERIFY(locationsContent);
        QTRY_VERIFY(item(locationsContent, "pick_GB") != nullptr);
        QVERIFY(item(locationsContent, "pick_US") != nullptr);
        QVERIFY(item(locationsContent, "pick_DE") != nullptr);
        QVERIFY(item(locationsContent, "pick_AU") != nullptr);
        QVERIFY(item(locationsContent, "pick_FR") == nullptr);
        auto *countLabel = item(locationsContent, "locationCountLabel");
        QVERIFY(countLabel);
        QTRY_VERIFY_WITH_TIMEOUT(countLabel->property("text").toString().contains("5"), 5000);

        // There is no premium UI; locked countries never appear in the list.
        backend.setShowPremiumCountries(true);
        QTest::qWait(50);
        QVERIFY(item(locationsContent, "pick_FR") == nullptr);
        QCOMPARE(backend.selectedCountry(), QString("GB"));
        backend.setShowPremiumCountries(false);

        auto *search = item(locationsContent, "locationSearch");
        QVERIFY(search);
        QMetaObject::invokeMethod(search, "forceActiveFocus");
        QTRY_VERIFY(search->hasActiveFocus());
        QTest::keyClick(window, '?');
        QTest::keyClick(window, Qt::Key_Space);
        QVERIFY(!help->property("opened").toBool());
        QTRY_COMPARE(search->property("text").toString(), QString("? "));
        search->setProperty("text", "australia");
        QTRY_VERIFY(item(locationsContent, "pick_AU") != nullptr);
        QTRY_VERIFY(item(locationsContent, "pick_GB") == nullptr);
        auto *auPick = item(locationsContent, "pick_AU");
        QVERIFY(auPick);
        QMetaObject::invokeMethod(auPick, "clicked");
        QTRY_COMPARE(backend.selectedCountry(), QString("AU"));
        QTRY_VERIFY(!locations->property("opened").toBool());
        auto *selectedName = item(window->contentItem(), "selectedCountryName");
        QVERIFY(selectedName);
        QTRY_COMPARE(selectedName->property("text").toString(), QString("Australia"));

        // Empty search state.
        QMetaObject::invokeMethod(allLocations, "clicked");
        QTRY_VERIFY(locations->property("opened").toBool());
        search = item(locationsContent, "locationSearch");
        QVERIFY(search);
        search->setProperty("text", "no such place");
        QTRY_VERIFY(item(locationsContent, "locationEmptyState"));
        QTRY_VERIFY(item(locationsContent, "locationEmptyState")->isVisible());
        auto *locClose = item(locationsContent, "locationCloseButton");
        QVERIFY(locClose);
        QMetaObject::invokeMethod(locClose, "clicked");
        QTRY_VERIFY(!locations->property("opened").toBool());

        // Settings tab: grouped rows, search filtering, no-result state.
        auto *settings = window->findChild<QObject *>("settingsDialog");
        QVERIFY(settings);
        auto *settingsButton = item(window->contentItem(), "settingsButton");
        QVERIFY(settingsButton);
        QMetaObject::invokeMethod(settingsButton, "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());
        auto *settingsContent = settings->property("contentItem").value<QQuickItem *>();
        QVERIFY(settingsContent);
        QVERIFY(item(settingsContent, "settings_general"));
        QVERIFY(!item(settingsContent, "settings_accounts"));
        QVERIFY(item(settingsContent, "settings_servers"));
        QVERIFY(item(settingsContent, "settings_connection"));
        QVERIFY(item(settingsContent, "settings_routing"));
        QVERIFY(item(settingsContent, "settings_dns"));
        QVERIFY(item(settingsContent, "settings_warp"));
        QVERIFY(item(settingsContent, "settings_upstream"));
        QVERIFY(item(settingsContent, "settings_data"));
        QVERIFY(item(settingsContent, "settings_logs"));
        QVERIFY(item(settingsContent, "settings_about"));
        QVERIFY(item(settingsContent, "settings_reset"));
        QVERIFY(!item(settingsContent, "resetUsageButton"));
        QVERIFY(!item(settingsContent, "settingsRestartBrowserButton"));
        QVERIFY(!item(settingsContent, "prewarmBrowserSwitch"));
        auto *settingsSearch = item(settingsContent, "settingsSearch");
        QVERIFY(settingsSearch);
        settingsSearch->setProperty("text", "DNS");
        QTRY_VERIFY(item(settingsContent, "settings_dns") != nullptr);
        QTRY_VERIFY(item(settingsContent, "settings_general") == nullptr);
        settingsSearch->setProperty("text", "no such setting");
        QTRY_VERIFY(item(settingsContent, "settingsNoResults")->isVisible());
        settingsSearch->setProperty("text", "");
        QTRY_VERIFY(item(settingsContent, "settings_general") != nullptr);

        QVERIFY(!item(settingsContent, "showPremiumCountriesSwitch"));

        // General subpage: language switch + layout direction, startup switches.
        auto *generalRow = item(settingsContent, "settings_general");
        QMetaObject::invokeMethod(generalRow, "clicked");
        QTRY_VERIFY(item(window->contentItem(), "generalPage")->isVisible());
        auto *languageFa = item(window->contentItem(), "language_fa");
        QVERIFY(languageFa);
        QMetaObject::invokeMethod(languageFa, "clicked");
        QTRY_COMPARE(translator.language(), QString("fa"));
        QTRY_COMPARE(QGuiApplication::layoutDirection(), Qt::RightToLeft);
        QTRY_COMPARE(status->property("text").toString(), QString("متصل نیستید"));
        auto *languageEn = item(window->contentItem(), "language_en");
        QVERIFY(languageEn);
        QMetaObject::invokeMethod(languageEn, "clicked");
        QTRY_COMPARE(translator.language(), QString("en"));
        QTRY_COMPARE(QGuiApplication::layoutDirection(), Qt::LeftToRight);
        QTRY_COMPARE(status->property("text").toString(), QString("Not connected"));
        auto toggleSwitch = [](QQuickItem *toggle) {
            toggle->setProperty("checked", !toggle->property("checked").toBool());
            QMetaObject::invokeMethod(toggle, "toggled");
        };
        auto *autoConnectSwitch = item(window->contentItem(), "autoConnectSwitch");
        auto *autoStartSwitch = item(window->contentItem(), "autoStartSwitch");
        auto *autoReconnectSwitch = item(window->contentItem(), "autoReconnectSwitch");
        QVERIFY(autoConnectSwitch && autoStartSwitch && autoReconnectSwitch);
        toggleSwitch(autoConnectSwitch);
        QTRY_VERIFY(backend.autoConnect());
        toggleSwitch(autoStartSwitch);
        QTRY_VERIFY(backend.autoStart());
        toggleSwitch(autoReconnectSwitch);
        QTRY_VERIFY(backend.autoReconnect());
        auto *generalBack = item(window->contentItem(), "generalBackButton");
        QVERIFY(generalBack);
        QMetaObject::invokeMethod(generalBack, "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());
        QTRY_VERIFY(!item(window->contentItem(), "generalPage")->isVisible());

        // Connection subpage: methods, ports, tunnel and sing-box controls.
        QMetaObject::invokeMethod(item(settingsContent, "settings_connection"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "connectionPage")->isVisible());
        auto *proxyMode = item(window->contentItem(), "proxyModeButton");
        auto *systemMode = item(window->contentItem(), "systemProxyModeButton");
        auto *tunMode = item(window->contentItem(), "tunModeButton");
        QVERIFY(proxyMode && systemMode && tunMode);
        QCOMPARE(proxyMode->property("text").toString(), QString("Proxy Server"));
        QCOMPARE(systemMode->property("text").toString(), QString("System Proxy"));
        QCOMPARE(tunMode->property("text").toString(), QString("Tunnel"));
        QVERIFY(systemMode->property("highlighted").toBool());
        QMetaObject::invokeMethod(proxyMode, "clicked");
        QCOMPARE(backend.connectionMethod(), QString("proxy"));
        QTRY_VERIFY(proxyMode->property("highlighted").toBool());
        QMetaObject::invokeMethod(systemMode, "clicked");
        QCOMPARE(backend.connectionMethod(), QString("system-proxy"));
        QTRY_COMPARE(item(window->contentItem(), "homeConnectionMethod")->property("text").toString(),
                     QString("System Proxy"));
        QMetaObject::invokeMethod(proxyMode, "clicked");
        QCOMPARE(backend.connectionMethod(), QString("proxy"));
        QVERIFY(!item(window->contentItem(), "socksPortField"));
        QVERIFY(!item(window->contentItem(), "socksAddressLabel"));
        auto *inboundHttp = item(window->contentItem(), "inbound_http");
        auto *inboundSocks = item(window->contentItem(), "inbound_socks5");
        auto *inboundMixed = item(window->contentItem(), "inbound_mixed");
        QVERIFY(inboundHttp && inboundSocks && inboundMixed);
        QVERIFY(inboundMixed->property("highlighted").toBool());
        QMetaObject::invokeMethod(inboundSocks, "clicked");
        QTRY_COMPARE(backend.proxyInbound(), QString("socks5"));
        QTRY_VERIFY(inboundSocks->property("highlighted").toBool());
        QMetaObject::invokeMethod(inboundHttp, "clicked");
        QTRY_COMPARE(backend.proxyInbound(), QString("http"));
        QTRY_VERIFY(inboundHttp->property("highlighted").toBool());
        QMetaObject::invokeMethod(inboundMixed, "clicked");
        QTRY_COMPARE(backend.proxyInbound(), QString("mixed"));
        auto *portField = item(window->contentItem(), "portField");
        QVERIFY(portField);
        QCOMPARE(portField->property("text").toString(), QString("17890"));
        portField->setProperty("text", "17999");
        QMetaObject::invokeMethod(portField, "editingFinished");
        QCOMPARE(backend.configuredProxyPort(), 17999);
        QTRY_COMPARE(item(window->contentItem(), "proxyAddressLabel")->property("text").toString(),
                     QString("127.0.0.1:17999"));
        QTRY_COMPARE(item(window->contentItem(), "connectionProxyAddress")->property("text").toString(),
                     QString("127.0.0.1:17999"));
        portField->setProperty("text", "17890");
        QMetaObject::invokeMethod(portField, "editingFinished");
        auto *quicSwitch = item(window->contentItem(), "blockQuicSwitch");
        auto *ipv6Switch = item(window->contentItem(), "blockIpv6Switch");
        QVERIFY(quicSwitch && ipv6Switch);
        toggleSwitch(quicSwitch);
        QTRY_VERIFY(backend.blockQuic());
        toggleSwitch(ipv6Switch);
        QTRY_VERIFY(backend.blockIpv6());
        QVERIFY(item(window->contentItem(), "strictRouteSwitch"));
        QVERIFY(item(window->contentItem(), "tunMtuField"));
        QVERIFY(item(window->contentItem(), "connectTimeoutField"));
        QVERIFY(item(window->contentItem(), "singBoxField"));
        QVERIFY(item(window->contentItem(), "applySingBoxButton"));
        QVERIFY(item(window->contentItem(), "autoSingBoxButton"));
        QVERIFY(item(window->contentItem(), "singBoxStatus"));
        QMetaObject::invokeMethod(item(window->contentItem(), "connectionBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // Routing: bypass list only; per-app selection is gone.
        QMetaObject::invokeMethod(item(settingsContent, "settings_routing"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "routingPage")->isVisible());
        QVERIFY(!item(window->contentItem(), "routingMode_off"));
        QVERIFY(!item(window->contentItem(), "routingMode_only"));
        QVERIFY(!item(window->contentItem(), "routingMode_exclude"));
        QVERIFY(!item(window->contentItem(), "chooseAppsButton"));
        auto *bypassField = item(window->contentItem(), "bypassField");
        auto *applyBypass = item(window->contentItem(), "applyBypassButton");
        auto *clearBypass = item(window->contentItem(), "clearBypassButton");
        auto *bypassStatus = item(window->contentItem(), "bypassStatus");
        QVERIFY(bypassField && applyBypass && clearBypass && bypassStatus);
        bypassField->setProperty("text", "example.com, 10.0.0.0/8");
        QMetaObject::invokeMethod(applyBypass, "clicked");
        QCOMPARE(backend.bypassList(), QString("example.com, 10.0.0.0/8"));
        QCOMPARE(backend.bypassRuleCount(), 2);
        QTRY_VERIFY(bypassStatus->property("text").toString().contains("2 bypass rules"));
        QMetaObject::invokeMethod(clearBypass, "clicked");
        QCOMPARE(backend.bypassRuleCount(), 0);
        QMetaObject::invokeMethod(item(window->contentItem(), "routingBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // DNS subpage.
        QMetaObject::invokeMethod(item(settingsContent, "settings_dns"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "dnsPage")->isVisible());
        auto *quad9 = item(window->contentItem(), "dns_quad9");
        QVERIFY(quad9);
        QMetaObject::invokeMethod(quad9, "clicked");
        QTRY_COMPARE(backend.dnsProvider(), QString("quad9"));
        QCOMPARE(backend.dnsProviderLabel(), QString("Quad9"));
        QVERIFY(item(window->contentItem(), "dns_cloudflare"));
        QVERIFY(item(window->contentItem(), "dns_google"));
        QVERIFY(item(window->contentItem(), "dns_adguard"));
        QMetaObject::invokeMethod(item(window->contentItem(), "dnsBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // Upstream proxy subpage.
        QMetaObject::invokeMethod(item(settingsContent, "settings_upstream"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "upstreamPage")->isVisible());
        auto *upstreamField = item(window->contentItem(), "upstreamField");
        auto *applyUpstream = item(window->contentItem(), "applyUpstreamButton");
        auto *torUpstream = item(window->contentItem(), "torUpstreamButton");
        auto *clearUpstream = item(window->contentItem(), "clearUpstreamButton");
        auto *upstreamStatus = item(window->contentItem(), "upstreamStatus");
        QVERIFY(upstreamField && applyUpstream && torUpstream && clearUpstream && upstreamStatus);
        upstreamField->setProperty("text", "socks5://alice:secret@127.0.0.1:1080");
        QMetaObject::invokeMethod(applyUpstream, "clicked");
        QCOMPARE(backend.upstreamProxy(), QString("socks5://alice:secret@127.0.0.1:1080"));
        QVERIFY(backend.upstreamProxyValid());
        QTRY_VERIFY(upstreamStatus->property("text").toString().contains("socks5://127.0.0.1:1080"));
        QVERIFY(!upstreamStatus->property("text").toString().contains("secret"));
        QMetaObject::invokeMethod(torUpstream, "clicked");
        QCOMPARE(backend.upstreamProxy(), QString("socks5://127.0.0.1:9050"));
        QMetaObject::invokeMethod(clearUpstream, "clicked");
        QCOMPARE(backend.upstreamProxy(), QString());
        QTRY_VERIFY(upstreamStatus->property("text").toString().contains("No upstream VPN"));
        QMetaObject::invokeMethod(item(window->contentItem(), "upstreamBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // WARP subpage switches.
        QMetaObject::invokeMethod(item(settingsContent, "settings_warp"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "warpPage")->isVisible());
        QVERIFY(item(window->contentItem(), "warpEnabledSwitch"));
        QVERIFY(item(window->contentItem(), "warpAutoSwitch"));
        QVERIFY(item(window->contentItem(), "warpCaptchaSwitch"));
        QMetaObject::invokeMethod(item(window->contentItem(), "warpBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // Data usage subpage keeps traffic and proxy address values.
        QMetaObject::invokeMethod(item(settingsContent, "settings_data"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "dataPage")->isVisible());
        auto *speedText = item(window->contentItem(), "speedText");
        auto *trafficTotal = item(window->contentItem(), "trafficTotalText");
        QVERIFY(speedText && trafficTotal);
        QCOMPARE(speedText->property("text").toString(), QString("0 B/s"));
        QCOMPARE(trafficTotal->property("text").toString(), QString("0 B"));
        QVERIFY(item(window->contentItem(), "speedSparkline"));
        QVERIFY(item(window->contentItem(), "copyProxyButton"));
        QCOMPARE(item(window->contentItem(), "proxyAddressLabel")->property("text").toString(),
                 QString("127.0.0.1:17890"));
        QVERIFY(!item(window->contentItem(), "socksAddressLabel"));
        QVERIFY(item(window->contentItem(), "resetTrafficButton"));
        QMetaObject::invokeMethod(item(window->contentItem(), "dataBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // About and update controls.
        QMetaObject::invokeMethod(item(settingsContent, "settings_about"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "aboutPage")->isVisible());
        auto *currentVersion = item(window->contentItem(), "updateCurrentVersion");
        QVERIFY(currentVersion);
        QVERIFY(currentVersion->property("text").toString().contains("Current version:"));
        QVERIFY(item(window->contentItem(), "updateSettingsStatus"));
        QVERIFY(item(window->contentItem(), "checkUpdatesButton"));
        QVERIFY(item(window->contentItem(), "installUpdateButton"));
        auto *helpButton = item(window->contentItem(), "helpButton");
        QVERIFY(helpButton);
        QMetaObject::invokeMethod(helpButton, "clicked");
        QTRY_VERIFY(help->property("opened").toBool());
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!help->property("visible").toBool());
        QMetaObject::invokeMethod(item(window->contentItem(), "aboutBackButton"), "clicked");
        QTRY_VERIFY(settings->property("opened").toBool());

        // Logs dialog.
        QMetaObject::invokeMethod(item(settingsContent, "settings_logs"), "clicked");
        auto *logsDialog = window->findChild<QObject *>("logDialog");
        QVERIFY(logsDialog);
        QTRY_VERIFY(logsDialog->property("opened").toBool());
        auto *logContent = logsDialog->property("contentItem").value<QQuickItem *>();
        QVERIFY(logContent);
        QVERIFY(item(logContent, "logText"));
        QVERIFY(item(logContent, "logCopyButton"));
        QVERIFY(item(logContent, "logClearButton"));
        auto *logClose = item(logContent, "logCloseButton");
        QVERIFY(logClose);
        QMetaObject::invokeMethod(logClose, "clicked");
        QTRY_VERIFY(!logsDialog->property("visible").toBool());

        // Reset confirmation dialog.
        QMetaObject::invokeMethod(item(settingsContent, "settings_reset"), "clicked");
        auto *resetDialog = window->findChild<QObject *>("resetConfirmDialog");
        QVERIFY(resetDialog);
        QTRY_VERIFY(resetDialog->property("opened").toBool());
        auto *resetContent = resetDialog->property("contentItem").value<QQuickItem *>();
        QVERIFY(resetContent);
        auto *resetCancel = item(resetContent, "resetCancelButton");
        QVERIFY(resetCancel);
        QMetaObject::invokeMethod(resetCancel, "clicked");
        QTRY_VERIFY(!resetDialog->property("visible").toBool());

        auto *done = item(settingsContent, "settingsDoneButton");
        QVERIFY(done);
        QMetaObject::invokeMethod(done, "clicked");
        QTRY_VERIFY(!settings->property("opened").toBool());

        // The home segment switches between exactly the three connection modes.
        QVERIFY(!item(window->contentItem(), "segment_off"));
        QVERIFY(!item(window->contentItem(), "segment_only"));
        QVERIFY(!item(window->contentItem(), "segment_exclude"));
        QVERIFY(!item(window->contentItem(), "appPicker"));
        auto *systemSegment = item(window->contentItem(), "segment_system-proxy");
        auto *proxySegment = item(window->contentItem(), "segment_proxy");
        auto *tunSegment = item(window->contentItem(), "segment_tun");
        QVERIFY(systemSegment && proxySegment && tunSegment);
        QMetaObject::invokeMethod(proxySegment, "clicked");
        QTRY_COMPARE(backend.connectionMethod(), QString("proxy"));
        QMetaObject::invokeMethod(systemSegment, "clicked");
        QTRY_COMPARE(backend.connectionMethod(), QString("system-proxy"));
        QMetaObject::invokeMethod(proxySegment, "clicked");
        QTRY_COMPARE(backend.connectionMethod(), QString("proxy"));

        // Connection error page and truthful-state note.
        QMetaObject::invokeMethod(window, "openErrorPage");
        auto *errorPage = item(window->contentItem(), "errorPage");
        QVERIFY(errorPage);
        QTRY_VERIFY(errorPage->isVisible());
        QVERIFY(item(window->contentItem(), "errorTruthNote"));
        QVERIFY(item(window->contentItem(), "errorRetryButton"));
        auto *changeServer = item(window->contentItem(), "errorChangeServerButton");
        QVERIFY(changeServer);
        QMetaObject::invokeMethod(changeServer, "clicked");
        QTRY_VERIFY(locations->property("opened").toBool());
        QMetaObject::invokeMethod(item(locationsContent, "locationCloseButton"), "clicked");
        QTRY_VERIFY(!locations->property("opened").toBool());

        // Traffic card opens the data usage page.
        QMetaObject::invokeMethod(trafficCard, "clicked");
        QTRY_VERIFY(item(window->contentItem(), "dataPage")->isVisible());
        QMetaObject::invokeMethod(item(window->contentItem(), "dataBackButton"), "clicked");
        QTRY_VERIFY(item(window->contentItem(), "statusText") != nullptr);

        auto *humanPopup = window->findChild<QObject *>("humanPopup");
        QVERIFY(humanPopup);
        auto *humanContent = humanPopup->property("contentItem").value<QQuickItem *>();
        QVERIFY(humanContent);
        QVERIFY(item(humanContent, "humanCloseButton"));
        QVERIFY(item(humanContent, "humanRetryButton"));
        QVERIFY(item(humanContent, "webView2DownloadButton"));

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join('\n')));
        QCoreApplication::removeTranslator(&translator);
        if (oldApi.isEmpty())
            qunsetenv("ZONEBLADE_API_BASE");
        else
            qputenv("ZONEBLADE_API_BASE", oldApi);
    }

    void updateManagerComparesVersionsAndSelectsAssets() {
        QVERIFY(UpdateManager::isNewerVersion("0.2.1", "0.2.0"));
        QVERIFY(UpdateManager::isNewerVersion("0.10.0", "0.9.9"));
        QVERIFY(UpdateManager::isNewerVersion("v1.2.3", "1.2"));
        QVERIFY(!UpdateManager::isNewerVersion("0.2.0", "0.2.0"));
        QVERIFY(!UpdateManager::isNewerVersion("0.1.9", "0.2.0"));
        QVERIFY(!UpdateManager::isNewerVersion("not-a-version", "0.2.0"));

        auto asset = [](const QString &name) {
            return QJsonObject{{"name", name}, {"browser_download_url", "https://example.test/" + name}};
        };
        const QJsonArray assets{
            asset("TomatoVPN-1.2.3-linux-x64.tar.gz"),
            asset("TomatoVPN-1.2.3-linux-x64.AppImage"),
            asset("TomatoVPN-1.2.3-windows-x64.zip"),
            asset("TomatoVPN-Setup-1.2.3.exe"),
        };
        QCOMPARE(UpdateManager::selectAssetName(assets, "linux"),
                 QString("TomatoVPN-1.2.3-linux-x64.tar.gz"));
        QCOMPARE(UpdateManager::selectAssetName(assets, "linux-appimage"),
                 QString("TomatoVPN-1.2.3-linux-x64.AppImage"));
        QCOMPARE(UpdateManager::selectAssetName(assets, "windows"),
                 QString("TomatoVPN-Setup-1.2.3.exe"));
        QCOMPARE(UpdateManager::selectAssetName(QJsonArray{}, "linux"), QString());
    }

    void updateManagerChecksAndDownloadsLatestRelease() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QByteArray payload("tomato-update-package-bytes");
        const QString assetUrl = QString("http://127.0.0.1:%1/download/package").arg(server.serverPort());
        auto asset = [&](const QString &name) {
            return QJsonObject{{"name", name}, {"browser_download_url", assetUrl}};
        };
        const QJsonArray assets{
            asset("TomatoVPN-99.1.2-linux-x64.tar.gz"),
            asset("TomatoVPN-99.1.2-linux-x64.AppImage"),
            asset("TomatoVPN-Setup-99.1.2.exe"),
        };
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v99.1.2"},
            {"assets", assets},
        }).toJson(QJsonDocument::Compact);

        connect(&server, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, apiBody, payload] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n"))
                        return;
                    const QByteArray firstLine = buffer->split('\n').value(0);
                    const bool wantsAsset = firstLine.contains("/download/package");
                    const QByteArray body = wantsAsset ? payload : apiBody;
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                                                "Content-Length: " + QByteArray::number(body.size())
                                                + "\r\nConnection: close\r\n\r\n" + body;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });

        const QByteArray oldUrl = qgetenv("TOMATO_UPDATE_API_URL");
        qputenv("TOMATO_UPDATE_API_URL", QString("http://127.0.0.1:%1/releases/latest").arg(server.serverPort()).toUtf8());
        {
            UpdateManager updates;
            updates.setDownloadDirectory(data.path());
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("ready"), 5000);
            QCOMPARE(updates.latestVersion(), QString("99.1.2"));
            QVERIFY(updates.available());
            QVERIFY(updates.ready());
            QCOMPARE(updates.progress(), 100);
            QVERIFY(updates.error().isEmpty());
            const QStringList files = QDir(data.path()).entryList(QDir::Files);
            QCOMPARE(files.size(), 1);
            QFile downloaded(data.filePath(files.first()));
            QVERIFY(downloaded.open(QIODevice::ReadOnly));
            QCOMPARE(downloaded.readAll(), payload);

        }
        // A launch-time check that cannot reach the server stays quiet.
        qputenv("TOMATO_UPDATE_API_URL", "http://127.0.0.1:9/releases/latest");
        {
            UpdateManager offline;
            offline.setDownloadDirectory(data.path());
            offline.checkForUpdates(true);
            QTRY_COMPARE_WITH_TIMEOUT(offline.status(), QString("idle"), 5000);
            QVERIFY(offline.error().isEmpty());
        }
        if (oldUrl.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldUrl);
    }

    void updateManagerUsesUpstreamProxyAndFallsBackDirectly() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v0.2.0"},
            {"assets", QJsonArray{}},
        }).toJson(QJsonDocument::Compact);

        QTcpServer proxy;
        QVERIFY(proxy.listen(QHostAddress::LocalHost, 0));
        QByteArray proxyRequestLine;
        connect(&proxy, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = proxy.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, apiBody, &proxyRequestLine] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n"))
                        return;
                    proxyRequestLine = buffer->split('\n').value(0).trimmed();
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                                "Content-Length: " + QByteArray::number(apiBody.size())
                                                + "\r\nConnection: close\r\n\r\n" + apiBody;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });

        const QByteArray oldUrl = qgetenv("TOMATO_UPDATE_API_URL");
        qputenv("TOMATO_UPDATE_API_URL", "http://update.invalid/releases/latest");
        {
            UpdateManager updates;
            updates.setDownloadDirectory(data.path());
            updates.setUpstreamProxy(QString("http://127.0.0.1:%1").arg(proxy.serverPort()));
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("latest"), 5000);
            QVERIFY2(proxyRequestLine.contains("update.invalid"), proxyRequestLine.constData());
        }

        // A dead upstream proxy must fall back to a direct connection.
        QTcpServer direct;
        QVERIFY(direct.listen(QHostAddress::LocalHost, 0));
        connect(&direct, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = direct.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, apiBody] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n"))
                        return;
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                                "Content-Length: " + QByteArray::number(apiBody.size())
                                                + "\r\nConnection: close\r\n\r\n" + apiBody;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });
        QTcpServer dead;
        QVERIFY(dead.listen(QHostAddress::LocalHost, 0));
        const quint16 deadPort = dead.serverPort();
        dead.close();
        qputenv("TOMATO_UPDATE_API_URL",
                QString("http://127.0.0.1:%1/releases/latest").arg(direct.serverPort()).toUtf8());
        {
            UpdateManager updates;
            updates.setDownloadDirectory(data.path());
            updates.setUpstreamProxy(QString("http://127.0.0.1:%1").arg(deadPort));
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("latest"), 5000);
        }
        if (oldUrl.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldUrl);
    }

    void backendRoutesUpdateChecksThroughConfiguredUpstreamProxy() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        QTcpServer proxy;
        QVERIFY(proxy.listen(QHostAddress::LocalHost, 0));
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v0.2.0"},
            {"assets", QJsonArray{}},
        }).toJson(QJsonDocument::Compact);
        QByteArray requestLine;
        connect(&proxy, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = proxy.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, apiBody, &requestLine] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n"))
                        return;
                    requestLine = buffer->split('\n').value(0).trimmed();
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                                "Content-Length: " + QByteArray::number(apiBody.size())
                                                + "\r\nConnection: close\r\n\r\n" + apiBody;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });
        QVERIFY(write(data.filePath("settings.ini"),
                      QString("[General]\nupstreamProxy=http://127.0.0.1:%1\n").arg(proxy.serverPort()).toUtf8()));
        const QByteArray oldUrl = qgetenv("TOMATO_UPDATE_API_URL");
        qputenv("TOMATO_UPDATE_API_URL", "http://update.invalid/releases/latest");
        {
            Backend backend(data.path());
            backend.bootstrap();
            backend.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(backend.updateStatus(), QString("latest"), 5000);
            QVERIFY2(requestLine.contains("update.invalid"), requestLine.constData());
        }
        if (oldUrl.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldUrl);
    }

    void updateManagerResumesDownloadAndVerifiesDigest() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        QByteArray payload;
        payload.reserve(256 * 1024);
        for (int i = 0; i < 256 * 1024; ++i)
            payload.append(static_cast<char>((i * 31 + 7) & 0xff));
        const QByteArray digest = "sha256:" + QCryptographicHash::hash(payload, QCryptographicHash::Sha256).toHex();

        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QString assetUrl = QString("http://127.0.0.1:%1/download/package").arg(server.serverPort());
        const QJsonObject asset{
            {"name", "TomatoVPN-99.1.2-linux-x64.tar.gz"},
            {"browser_download_url", assetUrl},
            {"size", payload.size()},
            {"digest", QString::fromLatin1(digest)},
        };
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v99.1.2"},
            {"assets", QJsonArray{asset}},
        }).toJson(QJsonDocument::Compact);

        bool sawRange = false;
        int assetRequests = 0;
        connect(&server, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                auto handled = std::make_shared<bool>(false);
                connect(socket, &QTcpSocket::readyRead, this,
                        [socket, buffer, handled, &assetRequests, &sawRange, apiBody, payload] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n") || *handled)
                        return;
                    *handled = true;
                    const QByteArray request = *buffer;
                    const QByteArray firstLine = request.split('\n').value(0);
                    if (firstLine.contains("/download/package")) {
                        ++assetRequests;
                        if (assetRequests == 1) {
                            // Send part of the package and drop the connection.
                            const QByteArray head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                                                    "Content-Length: " + QByteArray::number(payload.size())
                                                    + "\r\nConnection: close\r\n\r\n";
                            socket->write(head + payload.left(60000));
                            socket->flush();
                            socket->disconnectFromHost();
                            return;
                        }
                        qint64 start = 0;
                        const int rangeAt = request.indexOf("Range: bytes=", 0);
                        if (rangeAt >= 0) {
                            sawRange = true;
                            const int valueAt = rangeAt + 13;
                            const int dash = request.indexOf('-', valueAt);
                            if (dash > valueAt)
                                start = request.mid(valueAt, dash - valueAt).toLongLong();
                        }
                        const QByteArray remainder = payload.mid(start);
                        QByteArray head;
                        if (start > 0) {
                            head = "HTTP/1.1 206 Partial Content\r\n"
                                   "Content-Type: application/octet-stream\r\n"
                                   "Content-Range: bytes " + QByteArray::number(start) + "-"
                                   + QByteArray::number(payload.size() - 1) + "/"
                                   + QByteArray::number(payload.size())
                                   + "\r\nContent-Length: " + QByteArray::number(remainder.size())
                                   + "\r\nConnection: close\r\n\r\n";
                        } else {
                            head = "HTTP/1.1 200 OK\r\n"
                                   "Content-Type: application/octet-stream\r\n"
                                   "Content-Length: " + QByteArray::number(remainder.size())
                                   + "\r\nConnection: close\r\n\r\n";
                        }
                        socket->write(head + remainder);
                        socket->flush();
                        socket->disconnectFromHost();
                        return;
                    }
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                                "Content-Length: " + QByteArray::number(apiBody.size())
                                                + "\r\nConnection: close\r\n\r\n" + apiBody;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });

        const QByteArray oldUrl = qgetenv("TOMATO_UPDATE_API_URL");
        qputenv("TOMATO_UPDATE_API_URL",
                QString("http://127.0.0.1:%1/releases/latest").arg(server.serverPort()).toUtf8());
        UpdateManager updates;
        updates.setDownloadDirectory(data.path());
        updates.checkForUpdates();
        QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("error"), 5000);
        const QString partPath = data.filePath("TomatoVPN-99.1.2-linux-x64.tar.gz.part");
        QVERIFY(QFileInfo::exists(partPath));
        const qint64 partial = QFileInfo(partPath).size();
        QVERIFY2(partial > 0 && partial < payload.size(), qPrintable(QString::number(partial)));

        updates.checkForUpdates();
        QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("ready"), 5000);
        QVERIFY(updates.error().isEmpty());
        QVERIFY(sawRange);
        QCOMPARE(updates.progress(), 100);
        const QString downloadedPath = data.filePath("TomatoVPN-99.1.2-linux-x64.tar.gz");
        QVERIFY(!QFileInfo::exists(partPath));
        QCOMPARE(contents(downloadedPath), payload);
        if (oldUrl.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldUrl);
    }

    void updateManagerResolvesReleasePageWithoutApi() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QByteArray payload("release-page-package-bytes");
        const QString digest = QString::fromLatin1(
            QCryptographicHash::hash(payload, QCryptographicHash::Sha256).toHex());
        const QByteArray sums = (digest + "  TomatoVPN-99.2.3-linux-x64.tar.gz\n").toUtf8();

        connect(&server, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                auto handled = std::make_shared<bool>(false);
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, handled, payload, sums] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n") || *handled)
                        return;
                    *handled = true;
                    const QByteArray firstLine = buffer->split('\n').value(0);
                    QByteArray response;
                    if (firstLine.contains("/releases/latest")) {
                        response = "HTTP/1.1 302 Found\r\n"
                                   "Location: /iamnotmamad/tomato-vpn/releases/tag/v99.2.3\r\n"
                                   "Content-Length: 0\r\nConnection: close\r\n\r\n";
                    } else if (firstLine.contains("/SHA256SUMS")) {
                        response = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                                   + QByteArray::number(sums.size()) + "\r\nConnection: close\r\n\r\n" + sums;
                    } else if (firstLine.contains("/releases/download/")) {
                        response = "HTTP/1.1 302 Found\r\n"
                                   "Location: /cdn/package\r\n"
                                   "Content-Length: 0\r\nConnection: close\r\n\r\n";
                    } else if (firstLine.contains("/cdn/package")) {
                        response = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                                   "Content-Length: " + QByteArray::number(payload.size())
                                   + "\r\nConnection: close\r\n\r\n" + payload;
                    } else {
                        response = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                    }
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });

        const QByteArray oldApi = qgetenv("TOMATO_UPDATE_API_URL");
        const QByteArray oldReleases = qgetenv("TOMATO_UPDATE_RELEASES_URL");
        qunsetenv("TOMATO_UPDATE_API_URL");
        qputenv("TOMATO_UPDATE_RELEASES_URL",
                QString("http://127.0.0.1:%1/iamnotmamad/tomato-vpn/releases/latest")
                    .arg(server.serverPort()).toUtf8());
        {
            UpdateManager updates;
            updates.setDownloadDirectory(data.path());
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("ready"), 5000);
            QCOMPARE(updates.latestVersion(), QString("99.2.3"));
            QVERIFY(updates.error().isEmpty());
            QCOMPARE(updates.progress(), 100);
            QCOMPARE(contents(data.filePath("TomatoVPN-99.2.3-linux-x64.tar.gz")), payload);
        }
        if (oldApi.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldApi);
        if (oldReleases.isEmpty())
            qunsetenv("TOMATO_UPDATE_RELEASES_URL");
        else
            qputenv("TOMATO_UPDATE_RELEASES_URL", oldReleases);
    }

    void updateManagerReplacesPartialWhenRedirectedServerIgnoresRange() {
        QTemporaryDir data;
        QVERIFY(data.isValid());
        QByteArray payload;
        payload.reserve(128 * 1024);
        for (int i = 0; i < 128 * 1024; ++i)
            payload.append(static_cast<char>((i * 37 + 11) & 0xff));
        const QByteArray digest = "sha256:" + QCryptographicHash::hash(payload, QCryptographicHash::Sha256).toHex();
        const QString assetName = "TomatoVPN-99.1.2-linux-x64.tar.gz";

        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QString assetUrl = QString("http://127.0.0.1:%1/download/package").arg(server.serverPort());
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v99.1.2"},
            {"assets", QJsonArray{QJsonObject{
                 {"name", assetName},
                 {"browser_download_url", assetUrl},
                 {"size", payload.size()},
                 {"digest", QString::fromLatin1(digest)},
             }}},
        }).toJson(QJsonDocument::Compact);

        connect(&server, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                auto handled = std::make_shared<bool>(false);
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, handled, apiBody, payload] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n") || *handled)
                        return;
                    *handled = true;
                    const QByteArray firstLine = buffer->split('\n').value(0);
                    QByteArray response;
                    if (firstLine.contains("/download/package")) {
                        response = "HTTP/1.1 302 Found\r\n"
                                   "Location: /cdn/asset\r\n"
                                   "Content-Length: 0\r\nConnection: close\r\n\r\n";
                    } else if (firstLine.contains("/cdn/asset")) {
                        // Deliberately ignore Range and return the whole file.
                        response = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                                   "Content-Length: " + QByteArray::number(payload.size())
                                   + "\r\nConnection: close\r\n\r\n" + payload;
                    } else {
                        response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                   "Content-Length: " + QByteArray::number(apiBody.size())
                                   + "\r\nConnection: close\r\n\r\n" + apiBody;
                    }
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });

        QVERIFY(write(data.filePath(assetName + ".part"), payload.left(60000)));
        const QByteArray oldUrl = qgetenv("TOMATO_UPDATE_API_URL");
        const QByteArray oldReleases = qgetenv("TOMATO_UPDATE_RELEASES_URL");
        qunsetenv("TOMATO_UPDATE_RELEASES_URL");
        qputenv("TOMATO_UPDATE_API_URL",
                QString("http://127.0.0.1:%1/releases/latest").arg(server.serverPort()).toUtf8());
        {
            UpdateManager updates;
            updates.setDownloadDirectory(data.path());
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("ready"), 5000);
            QVERIFY2(updates.error().isEmpty(), qPrintable(updates.error()));
            QCOMPARE(updates.progress(), 100);
            QCOMPARE(contents(data.filePath(assetName)), payload);
        }
        if (oldUrl.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldUrl);
        if (oldReleases.isEmpty())
            qunsetenv("TOMATO_UPDATE_RELEASES_URL");
        else
            qputenv("TOMATO_UPDATE_RELEASES_URL", oldReleases);
    }

    void updateManagerFallsBackToApiWhenReleasePageFails() {
        QTcpServer server;
        QVERIFY(server.listen(QHostAddress::LocalHost, 0));
        const QByteArray apiBody = QJsonDocument(QJsonObject{
            {"tag_name", "v0.0.1"},
            {"assets", QJsonArray{}},
        }).toJson(QJsonDocument::Compact);
        connect(&server, &QTcpServer::newConnection, this, [&] {
            while (QTcpSocket *socket = server.nextPendingConnection()) {
                auto buffer = std::make_shared<QByteArray>();
                connect(socket, &QTcpSocket::readyRead, this, [socket, buffer, apiBody] {
                    buffer->append(socket->readAll());
                    if (!buffer->contains("\r\n\r\n"))
                        return;
                    const QByteArray response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                                "Content-Length: " + QByteArray::number(apiBody.size())
                                                + "\r\nConnection: close\r\n\r\n" + apiBody;
                    socket->write(response);
                    socket->flush();
                    socket->disconnectFromHost();
                });
                connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            }
        });
        QTcpServer dead;
        QVERIFY(dead.listen(QHostAddress::LocalHost, 0));
        const quint16 deadPort = dead.serverPort();
        dead.close();

        const QByteArray oldApi = qgetenv("TOMATO_UPDATE_API_URL");
        const QByteArray oldReleases = qgetenv("TOMATO_UPDATE_RELEASES_URL");
        qputenv("TOMATO_UPDATE_RELEASES_URL",
                QString("http://127.0.0.1:%1/iamnotmamad/tomato-vpn/releases/latest").arg(deadPort).toUtf8());
        qputenv("TOMATO_UPDATE_API_URL",
                QString("http://127.0.0.1:%1/releases/latest").arg(server.serverPort()).toUtf8());
        {
            UpdateManager updates;
            updates.checkForUpdates();
            QTRY_COMPARE_WITH_TIMEOUT(updates.status(), QString("latest"), 5000);
            QCOMPARE(updates.latestVersion(), QString("0.0.1"));
            QVERIFY(updates.error().isEmpty());
        }
        if (oldApi.isEmpty())
            qunsetenv("TOMATO_UPDATE_API_URL");
        else
            qputenv("TOMATO_UPDATE_API_URL", oldApi);
        if (oldReleases.isEmpty())
            qunsetenv("TOMATO_UPDATE_RELEASES_URL");
        else
            qputenv("TOMATO_UPDATE_RELEASES_URL", oldReleases);
    }
};

QTEST_MAIN(ZoneBladeTests)
#include "zoneblade_tests.moc"

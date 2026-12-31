#include "cli.h"

#include "backend.h"
#include "zb.h"

#include <QCoreApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocalServer>
#include <QLocalSocket>
#include <QProcess>
#include <QSettings>
#include <QStandardPaths>
#include <QTextStream>
#include <QTimer>
#include <QUrl>

#include <algorithm>
#include <memory>
#if defined(Q_OS_UNIX)
#include <unistd.h>
#else
#include <QProcessEnvironment>
#endif

QString controlServerName() {
    const QString overrideName = qEnvironmentVariable("TOMATO_CONTROL_SOCKET");
    if (!overrideName.isEmpty())
        return overrideName;
#if defined(Q_OS_UNIX)
    return QStringLiteral("tomato-vpn-%1").arg(static_cast<uint>(::geteuid()));
#else
    QString user = qEnvironmentVariable("USERNAME", qEnvironmentVariable("USER"));
    if (user.isEmpty())
        user = QStringLiteral("user");
    return QStringLiteral("tomato-vpn-") + user;
#endif
}

QString queryControlServer(const QString &command, int timeoutMs) {
    QLocalSocket socket;
    socket.connectToServer(controlServerName());
    if (!socket.waitForConnected(timeoutMs))
        return {};
    QByteArray request = command.toUtf8();
    if (!request.endsWith('\n'))
        request.append('\n');
    if (socket.write(request) != request.size())
        return {};
    socket.flush();
    QElapsedTimer timer;
    timer.start();
    // flush() normally writes the whole request immediately, in which case
    // bytesToWrite() is already zero and waitForBytesWritten() would return
    // false. Only wait when bytes are still pending.
    while (socket.bytesToWrite() > 0) {
        const int remaining = timeoutMs - static_cast<int>(timer.elapsed());
        if (remaining <= 0)
            return {};
        if (!socket.waitForBytesWritten(qMin(100, remaining)))
            return {};
    }
    QByteArray response;
    while (timer.elapsed() < timeoutMs) {
        if (socket.bytesAvailable() > 0) {
            response += socket.readAll();
            continue;
        }
        if (socket.state() != QLocalSocket::ConnectedState)
            break;
        const int remaining = timeoutMs - static_cast<int>(timer.elapsed());
        if (remaining <= 0)
            break;
        socket.waitForReadyRead(qMin(100, remaining));
        response += socket.readAll();
    }
    response += socket.readAll();
    return QString::fromUtf8(response).trimmed();
}

ControlServer::ControlServer(Backend *backend, QObject *parent)
    : QObject(parent), m_backend(backend) {}

bool ControlServer::listen(bool *alreadyRunning) {
    if (alreadyRunning)
        *alreadyRunning = false;
    m_server = new QLocalServer(this);
    m_server->setSocketOptions(QLocalServer::UserAccessOption);
    const QString name = controlServerName();
    if (!m_server->listen(name)) {
        if (m_server->serverError() == QAbstractSocket::AddressInUseError) {
            if (!queryControlServer(QStringLiteral("version"), 1500).isEmpty()) {
                if (alreadyRunning)
                    *alreadyRunning = true;
                return false;
            }
            // A live instance can be temporarily busy and miss the query.
            // Only unlink the socket when connecting to it is impossible;
            // otherwise a second launch would clobber the running app.
            QLocalSocket probe;
            probe.connectToServer(name);
            if (probe.waitForConnected(300)) {
                probe.abort();
                if (alreadyRunning)
                    *alreadyRunning = true;
                return false;
            }
            QLocalServer::removeServer(name);
            if (!m_server->listen(name))
                return false;
        } else {
            return false;
        }
    }
    connect(m_server, &QLocalServer::newConnection, this, [this] {
        while (QLocalSocket *socket = m_server->nextPendingConnection()) {
            auto buffer = std::make_shared<QByteArray>();
            connect(socket, &QLocalSocket::readyRead, this, [this, socket, buffer] {
                buffer->append(socket->readAll());
                const int newline = buffer->indexOf('\n');
                if (newline < 0)
                    return;
                const QString line = QString::fromUtf8(buffer->left(newline)).trimmed();
                buffer->clear();
                QByteArray reply = handleCommand(line);
                reply.append('\n');
                socket->write(reply);
                socket->flush();
                socket->disconnectFromServer();
            });
            connect(socket, &QLocalSocket::disconnected, socket, &QObject::deleteLater);
        }
    });
    return true;
}

QByteArray ControlServer::handleCommand(const QString &line) {
    const QStringList parts = line.split(' ', Qt::SkipEmptyParts);
    if (parts.isEmpty())
        return QByteArrayLiteral("Error: empty command");
    const QString command = parts.first().toLower();
    if (command == "version")
        return QStringLiteral("Tomato VPN %1").arg(QStringLiteral(ZONEBLADE_VERSION)).toUtf8();
    if (command == "status") {
        QStringList lines;
        lines << QStringLiteral("Tomato VPN %1").arg(QStringLiteral(ZONEBLADE_VERSION));
        lines << QStringLiteral("Status: %1").arg(m_backend->statusText());
        lines << QStringLiteral("State: %1").arg(m_backend->connectionState());
        lines << QStringLiteral("Signed in: %1").arg(m_backend->signedIn() ? QStringLiteral("yes") : QStringLiteral("no"));
        if (m_backend->signedIn()) {
            QString plan = m_backend->planLabel();
            if (!m_backend->accountEmail().isEmpty())
                plan += QStringLiteral(" (%1)").arg(m_backend->accountEmail());
            lines << QStringLiteral("Plan: %1").arg(plan);
        }
        lines << QStringLiteral("Country: %1 (%2)")
                     .arg(zb::countryName(m_backend->selectedCountry()), m_backend->selectedCountry());
        lines << QStringLiteral("Auto-connect: %1")
                     .arg(m_backend->autoConnect() ? QStringLiteral("on") : QStringLiteral("off"));
        lines << QStringLiteral("Start at login: %1")
                     .arg(m_backend->autoStart() ? QStringLiteral("on") : QStringLiteral("off"));
        lines << QStringLiteral("Connection method: %1").arg(m_backend->connectionMethod());
        lines << QStringLiteral("Proxy inbound: %1").arg(m_backend->proxyInbound());
        if (m_backend->connected() && !m_backend->localProxyAddress().isEmpty())
            lines << QStringLiteral("Local proxy: %1").arg(m_backend->localProxyAddress());
        if (!m_backend->errorMessage().isEmpty())
            lines << QStringLiteral("Error: %1").arg(m_backend->errorMessage());
        return lines.join('\n').toUtf8();
    }
    if (command == "connect") {
        if (m_backend->connected())
            return QByteArrayLiteral("Already connected.");
        if (m_backend->connecting())
            return QByteArrayLiteral("Already connecting…");
        m_backend->connectVpn();
        if (!m_backend->errorMessage().isEmpty())
            return (QStringLiteral("Error: ") + m_backend->errorMessage()).toUtf8();
        return QByteArrayLiteral("Connecting…");
    }
    if (command == "disconnect") {
        m_backend->disconnectVpn();
        return QByteArrayLiteral("Disconnected.");
    }
    if (command == "toggle") {
        m_backend->toggleConnection();
        if (!m_backend->errorMessage().isEmpty())
            return (QStringLiteral("Error: ") + m_backend->errorMessage()).toUtf8();
        return m_backend->connected() ? QByteArrayLiteral("Disconnecting…")
                                      : QByteArrayLiteral("Connecting…");
    }
    if (command == "country") {
        if (parts.size() < 2) {
            return QStringLiteral("Country: %1 (%2)")
                .arg(zb::countryName(m_backend->selectedCountry()), m_backend->selectedCountry())
                .toUtf8();
        }
        const QString code = parts.at(1).toUpper();
        if (!zb::allCountries().contains(code))
            return (QStringLiteral("Error: Unknown country code: ") + code).toUtf8();
        m_backend->setCountry(code);
        if (m_backend->selectedCountry() != code) {
            const QString error = m_backend->errorMessage().isEmpty()
                                      ? QStringLiteral("Could not select country.")
                                      : m_backend->errorMessage();
            return (QStringLiteral("Error: ") + error).toUtf8();
        }
        return QStringLiteral("Country set to %1 (%2).").arg(zb::countryName(code), code).toUtf8();
    }
    if (command == "show") {
        emit showRequested();
        return QByteArrayLiteral("Showing Tomato VPN.");
    }
    if (command == "quit") {
        QTimer::singleShot(120, this, &ControlServer::quitRequested);
        return QByteArrayLiteral("Quitting Tomato VPN.");
    }
    return QByteArrayLiteral("Error: unknown command. Run `tomato help`.");
}

namespace {

QString dataDirectory() {
    QString dataDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    if (dataDir.isEmpty())
        dataDir = QDir::homePath() + "/.local/share/zoneblade";
    return dataDir;
}

QString offlineStatus() {
    const QString dataDir = dataDirectory();
    QSettings settings(dataDir + "/settings.ini", QSettings::IniFormat);
    const QString country = settings.value("country", "GB").toString().toUpper();
    const bool autoConnect = settings.value("autoConnect", false).toBool();
    const bool autoStart = settings.value("autoStart", false).toBool();
    bool signedIn = false;
    QString plan = QStringLiteral("free");
    QString email;
    QFile sessionFile(dataDir + "/session.json");
    if (sessionFile.open(QIODevice::ReadOnly)) {
        const QJsonDocument document = QJsonDocument::fromJson(sessionFile.readAll());
        if (document.isObject()) {
            const zb::Session session = zb::Session::fromJson(document.object());
            if (session.isValid()) {
                signedIn = true;
                plan = session.plan;
                email = session.accountEmail;
            }
        }
    }
    QStringList lines;
    lines << QStringLiteral("Tomato VPN %1").arg(QStringLiteral(ZONEBLADE_VERSION));
    lines << QStringLiteral("Status: not running");
    lines << QStringLiteral("State: disconnected");
    lines << QStringLiteral("Signed in: %1").arg(signedIn ? QStringLiteral("yes") : QStringLiteral("no"));
    if (signedIn) {
        QString label = plan == QStringLiteral("premium") ? QStringLiteral("premium") : QStringLiteral("free");
        if (!email.isEmpty())
            label += QStringLiteral(" (%1)").arg(email);
        lines << QStringLiteral("Plan: %1").arg(label);
    }
    lines << QStringLiteral("Country: %1 (%2)").arg(zb::countryName(country), country);
    lines << QStringLiteral("Auto-connect: %1").arg(autoConnect ? QStringLiteral("on") : QStringLiteral("off"));
    lines << QStringLiteral("Start at login: %1").arg(autoStart ? QStringLiteral("on") : QStringLiteral("off"));
    return lines.join('\n').trimmed();
}

bool launchGui(const QStringList &extraArgs) {
    QString program = qEnvironmentVariable("TOMATO_LAUNCH_GUI");
    if (program.isEmpty() && !qEnvironmentVariable("APPIMAGE").isEmpty())
        program = qEnvironmentVariable("APPIMAGE");
    if (program.isEmpty())
        program = QCoreApplication::applicationFilePath();
    return QProcess::startDetached(program, extraArgs);
}

int setOfflineCountry(const QString &rawCode) {
    const QString code = rawCode.trimmed().toUpper();
    if (!zb::allCountries().contains(code)) {
        QTextStream(stderr) << "Error: Unknown country code: " << code << '\n';
        return 1;
    }
    const QString dataDir = dataDirectory();
    bool premium = false;
    QFile sessionFile(dataDir + "/session.json");
    if (sessionFile.open(QIODevice::ReadOnly)) {
        const QJsonDocument document = QJsonDocument::fromJson(sessionFile.readAll());
        if (document.isObject()) {
            const zb::Session session = zb::Session::fromJson(document.object());
            premium = session.isValid() && session.isPremium();
        }
    }
    if (!premium && !zb::freeCountries().contains(code)) {
        QTextStream(stderr) << "Error: " << zb::countryName(code) << " (" << code
                            << ") needs Tomato VPN Premium.\n";
        return 1;
    }
    QSettings settings(dataDir + "/settings.ini", QSettings::IniFormat);
    settings.setValue("country", code);
    settings.sync();
    QTextStream(stdout) << "Country set to " << zb::countryName(code) << " (" << code << ").\n";
    return 0;
}

void printCountries(bool freeOnly) {
    const QString dataDir = dataDirectory();
    QSettings settings(dataDir + "/settings.ini", QSettings::IniFormat);
    const QString selected = settings.value("country", "GB").toString().toUpper();
    const QStringList free = zb::freeCountries();
    QStringList codes = zb::allCountries();
    std::sort(codes.begin(), codes.end(), [](const QString &a, const QString &b) {
        return zb::countryName(a).localeAwareCompare(zb::countryName(b)) < 0;
    });
    QTextStream out(stdout);
    out << "Code  Country                     Plan\n";
    out << "----  --------------------------  -------\n";
    for (const QString &code : codes) {
        const bool isFree = free.contains(code);
        if (freeOnly && !isFree)
            continue;
        QString name = zb::countryName(code);
        name = name.leftJustified(25, ' ', true);
        out << code.leftJustified(4, ' ', true) << "  " << name << "  "
            << (isFree ? "Free   " : "Premium");
        if (code == selected)
            out << "  *";
        out << '\n';
    }
}

void printHelp() {
    QTextStream out(stdout);
    out << "Tomato VPN " << ZONEBLADE_VERSION << "\n\n"
        << "Usage:\n"
        << "  tomato                     Open Tomato VPN\n"
        << "  tomato connect             Connect using the selected country\n"
        << "  tomato disconnect          Disconnect the VPN\n"
        << "  tomato toggle              Toggle the connection\n"
        << "  tomato status              Show connection, account and settings status\n"
        << "  tomato countries [--free]  List exit countries\n"
        << "  tomato country [CODE]      Show or change the selected exit country\n"
        << "  tomato show                Bring the Tomato VPN window to the front\n"
        << "  tomato quit                Quit Tomato VPN\n"
        << "  tomato update [--check]    Check for and install the latest release\n"
        << "  tomato uninstall [--purge] Uninstall Tomato VPN (--purge removes settings)\n"
        << "  tomato version             Show the version\n"
        << "  tomato help                Show this help\n";
}

} // namespace

int runCli(int argc, char **argv) {
    QCoreApplication app(argc, argv);
    app.setApplicationName(QStringLiteral("zoneblade"));
    app.setApplicationVersion(QStringLiteral(ZONEBLADE_VERSION));
    QStringList args = app.arguments();
    if (!args.isEmpty())
        args.removeFirst();
    if (!args.isEmpty() && (args.first() == "--help" || args.first() == "-h"))
        args.replace(0, QStringLiteral("help"));
    if (!args.isEmpty() && (args.first() == "--version" || args.first() == "-V"))
        args.replace(0, QStringLiteral("version"));
    if (!args.isEmpty() && args.first() == "--cli")
        args.removeFirst();
    if (args.isEmpty())
        args << QStringLiteral("help");
    const QString command = args.first().toLower();
    const QStringList rest = args.mid(1);

    if (command == "help" || command == "--help" || command == "-h") {
        printHelp();
        return 0;
    }
    if (command == "version" || command == "--version" || command == "-V") {
        QTextStream(stdout) << "Tomato VPN " << ZONEBLADE_VERSION << '\n';
        return 0;
    }
    if (command == "status") {
        QString response = queryControlServer(QStringLiteral("status"));
        if (response.isEmpty())
            response = offlineStatus();
        QTextStream(stdout) << response << '\n';
        return 0;
    }
    if (command == "connect") {
        const QString response = queryControlServer(QStringLiteral("connect"));
        if (!response.isEmpty()) {
            QTextStream(stdout) << response << '\n';
            return response.startsWith(QStringLiteral("Error:")) ? 1 : 0;
        }
        if (!launchGui({QStringLiteral("--connect")})) {
            QTextStream(stderr) << "Error: could not start Tomato VPN.\n";
            return 1;
        }
        QTextStream(stdout) << "Starting Tomato VPN and connecting…\n";
        return 0;
    }
    if (command == "disconnect") {
        const QString response = queryControlServer(QStringLiteral("disconnect"));
        if (response.isEmpty()) {
            QTextStream(stdout) << "Tomato VPN is not running.\n";
            return 0;
        }
        QTextStream(stdout) << response << '\n';
        return response.startsWith(QStringLiteral("Error:")) ? 1 : 0;
    }
    if (command == "toggle") {
        const QString response = queryControlServer(QStringLiteral("toggle"));
        if (response.isEmpty()) {
            if (!launchGui({QStringLiteral("--connect")})) {
                QTextStream(stderr) << "Error: could not start Tomato VPN.\n";
                return 1;
            }
            QTextStream(stdout) << "Starting Tomato VPN and connecting…\n";
            return 0;
        }
        QTextStream(stdout) << response << '\n';
        return response.startsWith(QStringLiteral("Error:")) ? 1 : 0;
    }
    if (command == "show" || command == "open" || command == "gui") {
        const QString response = queryControlServer(QStringLiteral("show"));
        if (!response.isEmpty()) {
            QTextStream(stdout) << response << '\n';
            return 0;
        }
        if (!launchGui({})) {
            QTextStream(stderr) << "Error: could not start Tomato VPN.\n";
            return 1;
        }
        return 0;
    }
    if (command == "quit") {
        const QString response = queryControlServer(QStringLiteral("quit"));
        if (response.isEmpty()) {
            QTextStream(stdout) << "Tomato VPN is not running.\n";
            return 0;
        }
        QTextStream(stdout) << response << '\n';
        return 0;
    }
    if (command == "countries") {
        printCountries(rest.contains(QStringLiteral("--free")) || rest.contains(QStringLiteral("free")));
        return 0;
    }
    if (command == "country") {
        if (rest.isEmpty()) {
            const QString response = queryControlServer(QStringLiteral("country"));
            if (!response.isEmpty()) {
                QTextStream(stdout) << response << '\n';
                return 0;
            }
            const QString dataDir = dataDirectory();
            QSettings settings(dataDir + "/settings.ini", QSettings::IniFormat);
            const QString code = settings.value("country", "GB").toString().toUpper();
            QTextStream(stdout) << "Country: " << zb::countryName(code) << " (" << code << ")\n";
            return 0;
        }
        const QString code = rest.first().toUpper();
        const QString response = queryControlServer(QStringLiteral("country ") + code);
        if (!response.isEmpty()) {
            QTextStream(stdout) << response << '\n';
            return response.startsWith(QStringLiteral("Error:")) ? 1 : 0;
        }
        return setOfflineCountry(code);
    }
    QTextStream(stderr) << "Error: unknown command `" << command << "`. Run `tomato help`.\n";
    return 1;
}

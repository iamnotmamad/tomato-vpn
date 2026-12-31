#include "systemproxy.h"

#include <QCoreApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QProcess>
#include <QSettings>
#include <QStandardPaths>
#include <QStringList>

#if defined(Q_OS_WIN)
#include <windows.h>
#include <wininet.h>
#endif

namespace SystemProxy {

namespace {

QString normalizedInbound(const QString &inbound) {
    const QString kind = inbound.trimmed().toLower();
    if (kind == "http" || kind == "socks5" || kind == "mixed")
        return kind;
    return QStringLiteral("mixed");
}

#if defined(Q_OS_LINUX)
bool runCommand(const QString &program, const QStringList &arguments, QString *error, int timeoutMs = 3000) {
    QProcess process;
    process.start(program, arguments);
    if (!process.waitForStarted(1500)) {
        if (error)
            *error = process.errorString().trimmed();
        return false;
    }
    if (!process.waitForFinished(timeoutMs) || process.exitStatus() != QProcess::NormalExit
        || process.exitCode() != 0) {
        if (error) {
            const QString stderrText = QString::fromLocal8Bit(process.readAllStandardError()).trimmed();
            *error = !stderrText.isEmpty() ? stderrText : process.errorString().trimmed();
        }
        if (process.state() != QProcess::NotRunning) {
            process.kill();
            process.waitForFinished(500);
        }
        return false;
    }
    return true;
}

QString proxyUrl(const QString &host, int port) {
    const QString safeHost = host.contains(':') && !host.startsWith('[') ? QStringLiteral("[%1]").arg(host) : host;
    return QStringLiteral("http://%1:%2").arg(safeHost).arg(port);
}

QString socksUrl(const QString &host, int port) {
    const QString safeHost = host.contains(':') && !host.startsWith('[') ? QStringLiteral("[%1]").arg(host) : host;
    return QStringLiteral("socks5h://%1:%2").arg(safeHost).arg(port);
}

QStringList proxyVariables() {
    return {QStringLiteral("http_proxy"),   QStringLiteral("https_proxy"), QStringLiteral("socks_proxy"),
            QStringLiteral("all_proxy"),    QStringLiteral("HTTP_PROXY"),  QStringLiteral("HTTPS_PROXY"),
            QStringLiteral("SOCKS_PROXY"),  QStringLiteral("ALL_PROXY"),   QStringLiteral("no_proxy"),
            QStringLiteral("NO_PROXY")};
}

// Desktop sessions on Linux read proxy settings from different places: GSettings
// for GNOME-family desktops, environment variables for apps and services
// (including Hyprland sessions and uwsm/systemd launchers), and D-Bus activation
// for apps started on demand. Only the schemes supported by the selected local
// inbound are pointed at it; unsupported schemes are cleared so they never point
// at a port that is not listening.
QStringList proxyAssignments(const QString &host, int port, const QString &inbound) {
    const QString kind = normalizedInbound(inbound);
    const QString httpUrl = proxyUrl(host, port);
    const QString socks = socksUrl(host, port);
    const QString noProxy = QStringLiteral("localhost,127.0.0.1,::1");
    QStringList assignments;
    for (const char *name : {"http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY"})
        assignments << QString::fromLatin1(name) + QLatin1Char('=')
                           + (kind == "socks5" ? QString() : httpUrl);
    for (const char *name : {"socks_proxy", "all_proxy", "SOCKS_PROXY", "ALL_PROXY"})
        assignments << QString::fromLatin1(name) + QLatin1Char('=')
                           + (kind == "http" ? QString() : socks);
    assignments << QStringLiteral("no_proxy=") + noProxy << QStringLiteral("NO_PROXY=") + noProxy;
    return assignments;
}

QStringList clearedAssignments() {
    QStringList assignments;
    for (const QString &name : proxyVariables())
        assignments << name + QLatin1Char('=');
    return assignments;
}

QString luaString(const QString &text) {
    QJsonArray array;
    array.append(text);
    const QByteArray json = QJsonDocument(array).toJson(QJsonDocument::Compact);
    return QString::fromUtf8(json.mid(1, json.size() - 2));
}

QString luaEnvScript(const QStringList &assignments) {
    QStringList statements;
    for (const QString &assignment : assignments) {
        const qsizetype equals = assignment.indexOf(QLatin1Char('='));
        const QString name = assignment.left(equals);
        const QString value = assignment.mid(equals + 1);
        statements << QStringLiteral("hl.env(%1, %2)").arg(luaString(name), luaString(value));
    }
    return statements.join(QStringLiteral("; "));
}

bool applyHyprlandEnv(const QStringList &assignments, QString *error) {
    if (QStandardPaths::findExecutable(QStringLiteral("hyprctl")).isEmpty())
        return false;
    QProcess process;
    process.start(QStringLiteral("hyprctl"), {QStringLiteral("eval"), luaEnvScript(assignments)});
    bool luaWorked = false;
    if (process.waitForStarted(1500) && process.waitForFinished(3000) && process.exitStatus() == QProcess::NormalExit
        && process.exitCode() == 0) {
        const QString output = QString::fromLocal8Bit(process.readAllStandardOutput()).trimmed();
        if (!output.startsWith(QStringLiteral("error"), Qt::CaseInsensitive)
            && output.compare(QStringLiteral("unknown request"), Qt::CaseInsensitive) != 0)
            luaWorked = true;
        else if (error && error->isEmpty())
            *error = output;
    } else if (error && error->isEmpty()) {
        const QString stderrText = QString::fromLocal8Bit(process.readAllStandardError()).trimmed();
        *error = !stderrText.isEmpty() ? stderrText : process.errorString().trimmed();
    }
    if (process.state() != QProcess::NotRunning) {
        process.kill();
        process.waitForFinished(500);
    }
    if (luaWorked)
        return true;

    // Older Hyprland builds expose the same through hyprctl setenv/unsetenv.
    bool ok = false;
    for (const QString &assignment : assignments) {
        const qsizetype equals = assignment.indexOf(QLatin1Char('='));
        const QString name = assignment.left(equals);
        const QString value = assignment.mid(equals + 1);
        if (value.isEmpty()) {
            QString ignored;
            if (runCommand(QStringLiteral("hyprctl"), {QStringLiteral("unsetenv"), name}, &ignored)) {
                ok = true;
                continue;
            }
        }
        QString legacyError;
        if (runCommand(QStringLiteral("hyprctl"), {QStringLiteral("setenv"), name, value}, &legacyError))
            ok = true;
        else if (error && error->isEmpty())
            *error = legacyError;
    }
    return ok;
}
#endif

#if defined(Q_OS_MACOS)
QStringList networkServices() {
    QProcess process;
    process.start("networksetup", {"-listallnetworkservices"});
    if (!process.waitForFinished(3000) || process.exitCode() != 0)
        return {};
    QStringList services;
    const QStringList lines = QString::fromUtf8(process.readAllStandardOutput()).split('\n', Qt::SkipEmptyParts);
    for (int i = 1; i < lines.size(); ++i) { // first line is an explanatory banner
        const QString service = lines.at(i).trimmed();
        if (!service.isEmpty() && !service.startsWith('*'))
            services << service;
    }
    return services;
}

bool networksetup(const QStringList &arguments, QString *error) {
    QProcess process;
    process.start("networksetup", arguments);
    if (!process.waitForFinished(5000) || process.exitStatus() != QProcess::NormalExit
        || process.exitCode() != 0) {
        if (error)
            *error = QString::fromUtf8(process.readAllStandardError()).trimmed();
        return false;
    }
    return true;
}
#endif

} // namespace

bool isSupported() {
#if defined(Q_OS_WIN)
    return true;
#elif defined(Q_OS_MACOS)
    return QStandardPaths::findExecutable("networksetup").size() > 0;
#else
    return !QStandardPaths::findExecutable("gsettings").isEmpty()
           || !QStandardPaths::findExecutable("systemctl").isEmpty()
           || !QStandardPaths::findExecutable("dbus-update-activation-environment").isEmpty()
           || !QStandardPaths::findExecutable("hyprctl").isEmpty();
#endif
}

bool enable(const QString &host, int port, const QString &inbound, QString *error) {
    const QString kind = normalizedInbound(inbound);
    const bool useHttp = kind != "socks5";
    const bool useSocks = kind != "http";
#if defined(Q_OS_WIN)
    Q_UNUSED(error)
    QSettings registry("HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings",
                       QSettings::NativeFormat);
    const QString safeHost = host.contains(':') && !host.startsWith('[') ? QStringLiteral("[%1]").arg(host) : host;
    const QString address = safeHost + ':' + QString::number(port);
    QString server;
    if (useHttp)
        server = QStringLiteral("http=%1;https=%1").arg(address);
    if (useHttp && useSocks)
        server += QLatin1Char(';');
    if (useSocks)
        server += QStringLiteral("socks=%1").arg(address);
    registry.setValue("ProxyEnable", 1);
    registry.setValue("ProxyServer", server);
    registry.setValue("ProxyOverride", "<local>");
    registry.sync();
    InternetSetOptionW(nullptr, INTERNET_OPTION_SETTINGS_CHANGED, nullptr, 0);
    InternetSetOptionW(nullptr, INTERNET_OPTION_REFRESH, nullptr, 0);
    return true;
#elif defined(Q_OS_MACOS)
    const QStringList services = networkServices();
    if (services.isEmpty()) {
        if (error)
            *error = QStringLiteral("No network services found");
        return false;
    }
    for (const QString &service : services) {
        bool ok = true;
        if (useHttp) {
            ok = networksetup({"-setwebproxy", service, host, QString::number(port)}, error) && ok;
            ok = networksetup({"-setsecurewebproxy", service, host, QString::number(port)}, error) && ok;
            networksetup({"-setwebproxystate", service, "on"}, nullptr);
            networksetup({"-setsecurewebproxystate", service, "on"}, nullptr);
        } else {
            networksetup({"-setwebproxystate", service, "off"}, nullptr);
            networksetup({"-setsecurewebproxystate", service, "off"}, nullptr);
        }
        if (useSocks) {
            ok = networksetup({"-setsocksfirewallproxy", service, host, QString::number(port)}, error) && ok;
            networksetup({"-setsocksfirewallproxystate", service, "on"}, nullptr);
        } else {
            networksetup({"-setsocksfirewallproxystate", service, "off"}, nullptr);
        }
        if (!ok)
            return false;
    }
    return true;
#else
    const bool hasGsettings = !QStandardPaths::findExecutable("gsettings").isEmpty();
    const bool hasSystemctl = !QStandardPaths::findExecutable("systemctl").isEmpty();
    const bool hasDbusUpdate = !QStandardPaths::findExecutable("dbus-update-activation-environment").isEmpty();
    const bool hasHyprctl = !QStandardPaths::findExecutable("hyprctl").isEmpty();
    if (!hasGsettings && !hasSystemctl && !hasDbusUpdate && !hasHyprctl) {
        if (error)
            *error = QCoreApplication::translate(
                "SystemProxy", "gsettings is not available on this desktop; use Tunnel mode or set the proxy manually.");
        return false;
    }

    const QString portText = QString::number(port);
    bool anyApplied = false;
    QString firstError;
    auto noteError = [&firstError](const QString &message) {
        if (firstError.isEmpty() && !message.isEmpty())
            firstError = message;
    };

    if (hasGsettings) {
        QString ignored;
        if (!runCommand("gsettings", {"list-keys", "org.gnome.system.proxy"}, &ignored)) {
            noteError(QCoreApplication::translate(
                          "SystemProxy",
                          "This desktop has no GSettings proxy schema; use Tunnel mode or point apps at %1:%2 manually.")
                          .arg(host).arg(port));
        } else {
            QString gsettingsError;
            bool ok = runCommand("gsettings", {"set", "org.gnome.system.proxy", "mode", "manual"}, &gsettingsError);
            for (const char *scheme : {"http", "https", "socks"}) {
                const QString schema = QStringLiteral("org.gnome.system.proxy.") + scheme;
                const bool enabled = qstrcmp(scheme, "socks") == 0 ? useSocks : useHttp;
                const QString schemeHost = enabled ? host : QString();
                const QString schemePort = enabled ? portText : QStringLiteral("0");
                ok = runCommand("gsettings", {"set", schema, "host", schemeHost}, &gsettingsError) && ok;
                ok = runCommand("gsettings", {"set", schema, "port", schemePort}, &gsettingsError) && ok;
            }
            ok = runCommand("gsettings",
                            {"set", "org.gnome.system.proxy", "ignore-hosts",
                             "['localhost', '127.0.0.0/8', '::1']"},
                            &gsettingsError) && ok;
            if (ok)
                anyApplied = true;
            else
                noteError(gsettingsError);
        }
    }

    const QStringList assignments = proxyAssignments(host, port, kind);
    if (hasSystemctl) {
        QString systemctlError;
        if (runCommand("systemctl", QStringList{"--user", "set-environment"} + assignments, &systemctlError))
            anyApplied = true;
        else
            noteError(systemctlError);
    }
    if (hasDbusUpdate) {
        QString dbusError;
        if (runCommand("dbus-update-activation-environment", assignments, &dbusError))
            anyApplied = true;
        else
            noteError(dbusError);
    }
    if (hasHyprctl) {
        QString hyprlandError;
        if (applyHyprlandEnv(assignments, &hyprlandError))
            anyApplied = true;
        else
            noteError(hyprlandError);
    }

    if (!anyApplied && error) {
        *error = firstError.isEmpty()
                     ? QCoreApplication::translate(
                           "SystemProxy",
                           "gsettings is not available on this desktop; use Tunnel mode or set the proxy manually.")
                     : firstError;
    }
    return anyApplied;
#endif
}

bool disable(QString *error) {
#if defined(Q_OS_WIN)
    Q_UNUSED(error)
    QSettings registry("HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings",
                       QSettings::NativeFormat);
    registry.setValue("ProxyEnable", 0);
    registry.sync();
    InternetSetOptionW(nullptr, INTERNET_OPTION_SETTINGS_CHANGED, nullptr, 0);
    InternetSetOptionW(nullptr, INTERNET_OPTION_REFRESH, nullptr, 0);
    return true;
#elif defined(Q_OS_MACOS)
    bool ok = true;
    for (const QString &service : networkServices()) {
        ok = networksetup({"-setwebproxystate", service, "off"}, error) && ok;
        ok = networksetup({"-setsecurewebproxystate", service, "off"}, error) && ok;
        ok = networksetup({"-setsocksfirewallproxystate", service, "off"}, error) && ok;
    }
    return ok;
#else
    bool available = false;
    bool anySucceeded = false;
    QString firstError;
    auto run = [&](const QString &program, const QStringList &arguments) {
        if (QStandardPaths::findExecutable(program).isEmpty())
            return;
        available = true;
        QString commandError;
        if (runCommand(program, arguments, &commandError))
            anySucceeded = true;
        else if (firstError.isEmpty())
            firstError = commandError;
    };

    run(QStringLiteral("gsettings"), {"set", "org.gnome.system.proxy", "mode", "none"});
    // Clear the D-Bus activation environment first: on systemd sessions
    // dbus-update-activation-environment also mirrors values into the user
    // manager, so the final unset-environment below removes them there.
    run(QStringLiteral("dbus-update-activation-environment"), clearedAssignments());
    run(QStringLiteral("systemctl"), QStringList{"--user", "unset-environment"} + proxyVariables());
    if (!QStandardPaths::findExecutable(QStringLiteral("hyprctl")).isEmpty()) {
        available = true;
        QString hyprlandError;
        if (applyHyprlandEnv(clearedAssignments(), &hyprlandError))
            anySucceeded = true;
        else if (firstError.isEmpty())
            firstError = hyprlandError;
    }

    if (error && !anySucceeded && available)
        *error = firstError;
    return !available || anySucceeded;
#endif
}

} // namespace SystemProxy

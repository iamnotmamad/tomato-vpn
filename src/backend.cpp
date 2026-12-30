#include "backend.h"

#include <algorithm>

#include <QClipboard>
#include <QCoreApplication>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QGuiApplication>
#include <QHostAddress>
#include <QHostInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QNetworkProxy>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QProcess>
#include <QRandomGenerator>
#include <QSaveFile>
#include <QSettings>
#include <QStandardPaths>
#include <QSysInfo>
#include <QTcpServer>
#include <QTextStream>
#include <QThread>
#include <QUrl>

#include "systemproxy.h"
#ifdef ZONEBLADE_HAVE_WEBVIEW2
#include "windows/humancheck.h"
#endif

namespace {

QString timeLabel(qint64 ms) {
    return QDateTime::fromMSecsSinceEpoch(ms).toLocalTime().toString(QStringLiteral("HH:mm"));
}

QString desktopIconUrl(const QString &iconName) {
    const QString icon = iconName.trimmed();
    if (icon.isEmpty())
        return {};
    if (icon.startsWith(QLatin1Char('/')))
        return QFileInfo::exists(icon) ? QUrl::fromLocalFile(icon).toString() : QString();
    if (icon.contains(QLatin1Char('/')) && !icon.startsWith(QLatin1Char('/'))) {
        const QStringList roots{QDir::homePath() + "/.local/share/icons",
                                QStringLiteral("/usr/share/icons"),
                                QStringLiteral("/usr/share/pixmaps"),
                                QStringLiteral("/var/lib/flatpak/exports/share/icons"),
                                QDir::homePath() + "/.local/share/flatpak/exports/share/icons",
                                QStringLiteral("/var/lib/snapd/desktop/icons")};
        for (const QString &root : roots) {
            const QString candidate = root + "/" + icon;
            if (QFileInfo::exists(candidate))
                return QUrl::fromLocalFile(QFileInfo(candidate).absoluteFilePath()).toString();
        }
        return {};
    }
    QStringList candidates;
    const QStringList relRoots{
        QStringLiteral("hicolor/scalable/apps"),
        QStringLiteral("hicolor/128x128/apps"),
        QStringLiteral("hicolor/64x64/apps"),
        QStringLiteral("hicolor/48x48/apps"),
        QStringLiteral("hicolor/32x32/apps"),
        QStringLiteral("Adwaita/scalable/apps"),
        QStringLiteral("Adwaita/48x48/apps"),
    };
    const QStringList roots{QDir::homePath() + "/.local/share/icons",
                            QStringLiteral("/usr/share/icons"),
                            QStringLiteral("/var/lib/flatpak/exports/share/icons"),
                            QDir::homePath() + "/.local/share/flatpak/exports/share/icons",
                            QStringLiteral("/var/lib/snapd/desktop/icons")};
    const QStringList extensions{QStringLiteral("svg"), QStringLiteral("png"), QStringLiteral("xpm")};
    for (const QString &root : roots) {
        for (const QString &rel : relRoots) {
            for (const QString &ext : extensions)
                candidates << root + "/" + rel + "/" + icon + "." + ext;
        }
    }
    for (const QString &root : {QStringLiteral("/usr/share/pixmaps"),
                                QDir::homePath() + "/.local/share/pixmaps"}) {
        for (const QString &ext : extensions)
            candidates << root + "/" + icon + "." + ext;
    }
    for (const QString &candidate : candidates) {
        if (QFileInfo::exists(candidate))
            return QUrl::fromLocalFile(QFileInfo(candidate).absoluteFilePath()).toString();
    }
    return {};
}

QVariantList scanInstalledApps() {
    QStringList directories;
    const QString dataHome = QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation);
    if (!dataHome.isEmpty())
        directories << dataHome + "/applications";
    const QStringList standard = QStandardPaths::standardLocations(QStandardPaths::ApplicationsLocation);
    directories << standard;
    const QString dataDirs = qEnvironmentVariable("XDG_DATA_DIRS", QStringLiteral("/usr/local/share:/usr/share"));
    for (const QString &entry : dataDirs.split(QLatin1Char(':'), Qt::SkipEmptyParts)) {
        const QString dir = entry + "/applications";
        if (!directories.contains(dir))
            directories << dir;
    }
    for (const QString &dir : {QStringLiteral("/var/lib/flatpak/exports/share/applications"),
                               QDir::homePath() + "/.local/share/flatpak/exports/share/applications",
                               QStringLiteral("/var/lib/snapd/desktop/applications")}) {
        if (!directories.contains(dir))
            directories << dir;
    }
    directories.removeDuplicates();

    QHash<QString, QVariantMap> byId;
    for (const QString &directory : directories) {
        QDir dir(directory);
        if (!dir.exists())
            continue;
        const QFileInfoList files = dir.entryInfoList({QStringLiteral("*.desktop")}, QDir::Files);
        for (const QFileInfo &info : files) {
            const QString id = info.completeBaseName();
            if (id.isEmpty() || byId.contains(id))
                continue;
            QFile file(info.absoluteFilePath());
            if (!file.open(QIODevice::ReadOnly))
                continue;
            QTextStream stream(&file);
            bool inEntry = false;
            bool typeApplication = false;
            bool hidden = false;
            bool noDisplay = false;
            QString name;
            QString icon;
            while (!stream.atEnd()) {
                const QString line = stream.readLine().trimmed();
                if (line.startsWith(QLatin1Char('['))) {
                    if (line == QLatin1String("[Desktop Entry]"))
                        inEntry = true;
                    else if (inEntry)
                        break;
                    continue;
                }
                if (!inEntry || line.isEmpty() || line.startsWith(QLatin1Char('#')))
                    continue;
                const int eq = line.indexOf(QLatin1Char('='));
                if (eq <= 0)
                    continue;
                const QString key = line.left(eq).trimmed();
                const QString value = line.mid(eq + 1).trimmed();
                if (key == QLatin1String("Type"))
                    typeApplication = value == QLatin1String("Application");
                else if (key == QLatin1String("Name") && name.isEmpty())
                    name = value;
                else if (key == QLatin1String("Icon"))
                    icon = value;
                else if (key == QLatin1String("NoDisplay"))
                    noDisplay = value.compare(QLatin1String("true"), Qt::CaseInsensitive) == 0;
                else if (key == QLatin1String("Hidden"))
                    hidden = value.compare(QLatin1String("true"), Qt::CaseInsensitive) == 0;
            }
            if (!typeApplication || hidden || noDisplay || name.trimmed().isEmpty())
                continue;
            QVariantMap app;
            app.insert("id", id);
            app.insert("package", id);
            app.insert("name", name.trimmed());
            app.insert("icon", icon);
            app.insert("iconUrl", desktopIconUrl(icon));
            byId.insert(id, app);
        }
    }
    QVariantList apps;
    apps.reserve(byId.size());
    for (const QVariantMap &app : byId)
        apps.append(app);
    std::sort(apps.begin(), apps.end(), [](const QVariant &a, const QVariant &b) {
        return a.toMap().value("name").toString().compare(b.toMap().value("name").toString(),
                                                          Qt::CaseInsensitive) < 0;
    });
    return apps;
}


QString countryCity(const QString &code) {
    static const QHash<QString, QString> cities{
    {"AD", "Andorra"}, {"AE", "Dubai"}, {"AF", "Kabul"}, {"AG", "Antigua"},
    {"AL", "Tirane"}, {"AM", "Yerevan"}, {"AO", "Luanda"}, {"AR", "Buenos Aires"},
    {"AT", "Vienna"}, {"AU", "Lord Howe"}, {"AW", "Aruba"}, {"AZ", "Baku"},
    {"BA", "Sarajevo"}, {"BB", "Barbados"}, {"BD", "Dhaka"}, {"BE", "Brussels"},
    {"BG", "Sofia"}, {"BH", "Bahrain"}, {"BM", "Bermuda"}, {"BN", "Brunei"},
    {"BO", "La Paz"}, {"BR", "Noronha"}, {"BS", "Nassau"}, {"BT", "Thimphu"},
    {"BW", "Gaborone"}, {"BY", "Minsk"}, {"BZ", "Belize"}, {"CA", "St Johns"},
    {"CD", "Kinshasa"}, {"CG", "Brazzaville"}, {"CH", "Zurich"}, {"CI", "Abidjan"},
    {"CL", "Santiago"}, {"CM", "Douala"}, {"CN", "Shanghai"}, {"CO", "Bogota"},
    {"CR", "Costa Rica"}, {"CU", "Havana"}, {"CV", "Cape Verde"}, {"CW", "Curacao"},
    {"CY", "Nicosia"}, {"CZ", "Prague"}, {"DE", "Frankfurt"}, {"DJ", "Djibouti"},
    {"DK", "Copenhagen"}, {"DM", "Dominica"}, {"DO", "Santo Domingo"}, {"DZ", "Algiers"},
    {"EC", "Guayaquil"}, {"EE", "Tallinn"}, {"EG", "Cairo"}, {"ES", "Madrid"},
    {"ET", "Addis Ababa"}, {"FI", "Helsinki"}, {"FJ", "Fiji"}, {"FR", "Paris"},
    {"GA", "Libreville"}, {"GB", "London"}, {"GD", "Grenada"}, {"GE", "Tbilisi"},
    {"GF", "Cayenne"}, {"GH", "Accra"}, {"GL", "Nuuk"}, {"GM", "Banjul"},
    {"GN", "Conakry"}, {"GP", "Guadeloupe"}, {"GQ", "Malabo"}, {"GR", "Athens"},
    {"GT", "Guatemala"}, {"GY", "Guyana"}, {"HK", "Hong Kong"}, {"HN", "Tegucigalpa"},
    {"HR", "Zagreb"}, {"HT", "Port-au-Prince"}, {"HU", "Budapest"}, {"ID", "Jakarta"},
    {"IE", "Dublin"}, {"IL", "Jerusalem"}, {"IM", "Isle of Man"}, {"IN", "Kolkata"},
    {"IQ", "Baghdad"}, {"IR", "Tehran"}, {"IS", "Reykjavik"}, {"IT", "Rome"},
    {"JE", "Jersey"}, {"JM", "Jamaica"}, {"JO", "Amman"}, {"JP", "Tokyo"},
    {"KE", "Nairobi"}, {"KG", "Bishkek"}, {"KH", "Phnom Penh"}, {"KM", "Comoro"},
    {"KN", "St Kitts"}, {"KR", "Seoul"}, {"KW", "Kuwait"}, {"KY", "Cayman"},
    {"KZ", "Almaty"}, {"LA", "Vientiane"}, {"LB", "Beirut"}, {"LC", "St Lucia"},
    {"LI", "Vaduz"}, {"LK", "Colombo"}, {"LT", "Vilnius"}, {"LU", "Luxembourg"},
    {"LV", "Riga"}, {"LY", "Tripoli"}, {"MA", "Casablanca"}, {"MC", "Monaco"},
    {"MD", "Chisinau"}, {"ME", "Podgorica"}, {"MK", "Skopje"}, {"ML", "Bamako"},
    {"MM", "Yangon"}, {"MN", "Ulaanbaatar"}, {"MO", "Macau"}, {"MQ", "Martinique"},
    {"MR", "Nouakchott"}, {"MT", "Malta"}, {"MU", "Mauritius"}, {"MV", "Maldives"},
    {"MW", "Blantyre"}, {"MX", "Mexico City"}, {"MY", "Kuala Lumpur"}, {"MZ", "Maputo"},
    {"NA", "Windhoek"}, {"NG", "Lagos"}, {"NI", "Managua"}, {"NL", "Amsterdam"},
    {"NO", "Oslo"}, {"NP", "Kathmandu"}, {"NZ", "Auckland"}, {"OM", "Muscat"},
    {"PA", "Panama"}, {"PE", "Lima"}, {"PG", "Port Moresby"}, {"PH", "Manila"},
    {"PK", "Karachi"}, {"PL", "Warsaw"}, {"PR", "Puerto Rico"}, {"PS", "Gaza"},
    {"PT", "Lisbon"}, {"PY", "Asuncion"}, {"QA", "Qatar"}, {"RO", "Bucharest"},
    {"RS", "Belgrade"}, {"RU", "Kaliningrad"}, {"SA", "Riyadh"}, {"SC", "Mahe"},
    {"SE", "Stockholm"}, {"SG", "Singapore"}, {"SI", "Ljubljana"}, {"SK", "Bratislava"},
    {"SL", "Freetown"}, {"SN", "Dakar"}, {"SR", "Paramaribo"}, {"SV", "El Salvador"},
    {"SX", "Lower Princes"}, {"SY", "Damascus"}, {"TH", "Bangkok"}, {"TJ", "Dushanbe"},
    {"TN", "Tunis"}, {"TR", "Istanbul"}, {"TT", "Port of Spain"}, {"TW", "Taipei"},
    {"TZ", "Dar es Salaam"}, {"UA", "Simferopol"}, {"UG", "Kampala"}, {"US", "New York"},
    {"UY", "Montevideo"}, {"UZ", "Samarkand"}, {"VC", "St Vincent"}, {"VE", "Caracas"},
    {"VG", "Tortola"}, {"VI", "St Thomas"}, {"VN", "Ho Chi Minh"}, {"XK", "Pristina"},
    {"YT", "Mayotte"}, {"ZA", "Johannesburg"}, {"ZM", "Lusaka"}, {"ZW", "Harare"},
    };
    return cities.value(code.toUpper());
}

} // namespace

Backend::Backend(const QString &dataDirectory, QObject *parent) : QObject(parent) {
    if (!dataDirectory.isEmpty()) {
        m_dataDir = dataDirectory;
    } else {
        m_dataDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
        if (m_dataDir.isEmpty())
            m_dataDir = QDir::homePath() + "/.local/share/zoneblade";
    }
    QDir().mkpath(m_dataDir);
    m_sessionPath = m_dataDir + "/session.json";
    m_settingsPath = m_dataDir + "/settings.ini";
    m_configPath = m_dataDir + "/sing-box.json";
    m_pidPath = m_dataDir + "/sing-box.pid";
    m_systemProxyMarkerPath = m_dataDir + "/system-proxy.active";
    m_updates.setDownloadDirectory(m_dataDir + "/updates");
    loadAppsCache();
    connect(&m_updates, &UpdateManager::changed, this, &Backend::updateChanged);

    if (qEnvironmentVariableIsSet("ZONEBLADE_API_BASE"))
        m_api.setBaseUrl(qEnvironmentVariable("ZONEBLADE_API_BASE"));

    m_exitNam = new QNetworkAccessManager(this);
    m_exitNam->setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_exitNam->setTransferTimeout(15000);

    m_trafficNam = new QNetworkAccessManager(this);
    m_trafficNam->setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_trafficNam->setTransferTimeout(1500);
    m_trafficTimer.setInterval(1000);
    connect(&m_trafficTimer, &QTimer::timeout, this, &Backend::pollTraffic);

    m_tokenTimer.setInterval(5000);
    connect(&m_tokenTimer, &QTimer::timeout, this, &Backend::onTokenTick);
    m_statusTimer.setInterval(60000);
    connect(&m_statusTimer, &QTimer::timeout, this, [this] {
        if (m_signedIn && !m_refreshing && !m_registering)
            refreshStatus();
    });

    m_reconnectTimer.setSingleShot(true);
    connect(&m_reconnectTimer, &QTimer::timeout, this, [this] {
        if (!m_autoReconnect || !m_signedIn || connected() || connecting())
            return;
        if (m_reconnectAttempts > 3)
            return;
        startEngine();
    });

    connect(&m_api, &ApiClient::puzzleReceived, this, &Backend::onApiPuzzle);
    connect(&m_api, &ApiClient::sessionReceived, this, &Backend::onApiSession);
    connect(&m_api, &ApiClient::currentReceived, this, &Backend::onApiCurrent);
    connect(&m_api, &ApiClient::linkCodeReceived, this, &Backend::onApiLinkCode);
    connect(&m_api, &ApiClient::failed, this, &Backend::onApiFailed);
    connect(&m_api, &ApiClient::refreshSignedOut, this, &Backend::onApiRefreshSignedOut);
    connect(&m_api, &ApiClient::refreshSuspended, this, &Backend::onApiRefreshSuspended);
    connect(&m_api, &ApiClient::unauthorized, this, &Backend::onApiUnauthorized);

    connect(&m_engine, &Engine::running, this, &Backend::onEngineRunning);
    connect(&m_engine, &Engine::failed, this, &Backend::onEngineFailed);
    connect(&m_engine, &Engine::logChanged, this, &Backend::logChanged);
    connect(&m_engine, &Engine::reloadFinished, this, [this](bool ok, const QString &error) {
        if (!ok) {
            setError(tr("Could not update sing-box: %1").arg(error));
            return;
        }
        // The reload moves the Clash API to a fresh port so readiness can be
        // detected reliably; follow it for traffic polling from here on.
        m_activeApiPort = m_engine.apiPort();
        if (m_connectionState == "connected")
            checkExitIp();
    });

    setStatus("disconnected", tr("Not connected"));
}

Backend::~Backend() {
#ifdef ZONEBLADE_HAVE_WEBVIEW2
    zb::cancelNativeHumanCheck();
#endif
    m_tokenTimer.stop();
    m_statusTimer.stop();
    m_reconnectTimer.stop();
    stopTrafficMonitor();
    if (m_exitCheckSeq)
        ++m_exitCheckSeq;
    disableSystemProxy();
    m_engine.stop();
}

// ---------------------------------------------------------------------------
// Bootstrap and settings

void Backend::bootstrap() {
    if (m_booted)
        return;
    m_booted = true;
    // A previous run that exited or crashed while System proxy was on leaves
    // the desktop pointing at a local port that is no longer listening. Clear
    // it before doing anything else; auto-connect will set it again if wanted.
    if (QFile::exists(m_systemProxyMarkerPath)) {
        QString ignored;
        SystemProxy::disable(&ignored);
        QFile::remove(m_systemProxyMarkerPath);
    }
    loadSettings();
    if (m_autoStart)
        applyAutoStart();
    resolveSingBox();
    loadSession();
    ensureCountryAllowed();

    m_tokenTimer.start();
    m_statusTimer.start();

    if (!m_signedIn) {
        setStatus("disconnected", tr("Not connected"));
        return;
    }

    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (needsRefresh(m_session, now, 60000)) {
        m_statusRefreshPending = true;
        if (m_autoConnect) {
            connectVpn();
            refreshStatus();
            return;
        }
        refreshSession();
        return;
    }
    if (m_autoConnect) {
        connectVpn();
        refreshStatus();
        return;
    }
    refreshStatus();
}

void Backend::loadSettings() {
    QSettings settings(m_settingsPath, QSettings::IniFormat);
    const QString country = settings.value("country", "GB").toString().toUpper();
    m_country = zb::allCountries().contains(country) ? country : "GB";
    const QString mode = settings.value("mode", "proxy").toString();
    m_mode = (mode == "tun") ? "tun" : "proxy";
    const int port = settings.value("proxyPort", 17890).toInt();
    m_configuredPort = (port >= 1024 && port <= 65535) ? port : 17890;
    // Older builds had one mixed port. Migrate by placing SOCKS5 beside it.
    const int socksPort = settings.value("socksPort", 0).toInt();
    if (socksPort >= 1024 && socksPort <= 65535 && socksPort != m_configuredPort) {
        m_configuredSocksPort = socksPort;
    } else {
        m_configuredSocksPort = m_configuredPort < 65535 ? m_configuredPort + 1 : m_configuredPort - 1;
        if (m_configuredSocksPort == m_configuredPort)
            m_configuredSocksPort = m_configuredPort == 17890 ? 17891 : 17890;
    }
    m_useSystemProxy = settings.value("useSystemProxy", true).toBool();
    m_configuredSingBox = settings.value("singBoxPath", QString()).toString();
    m_upstreamProxy = settings.value("upstreamProxy", QString()).toString().trimmed();
    m_api.setUpstreamProxy(m_upstreamProxy);
    m_updates.setUpstreamProxy(m_upstreamProxy);
    m_autoConnect = settings.value("autoConnect", false).toBool();
    m_blockQuic = settings.value("blockQuic", false).toBool();
    m_blockIpv6 = settings.value("blockIpv6", false).toBool();
    m_dnsProvider = settings.value("dnsProvider", "cloudflare").toString().trimmed().toLower();
    if (!zb::dnsProviders().contains(m_dnsProvider))
        m_dnsProvider = "cloudflare";
    m_bypassList = settings.value("bypassList", QString()).toString();
    m_accent = settings.value("accent", "red").toString().trimmed().toLower();
    if (!QStringList{"red"}.contains(m_accent))
        m_accent = "red";
    m_autoStart = settings.value("autoStart", false).toBool();
    m_autoReconnect = settings.value("autoReconnect", false).toBool();
    const int mtu = settings.value("tunMtu", 1500).toInt();
    m_tunMtu = (mtu >= 1280 && mtu <= 1500) ? mtu : 1500;
    m_tunStack = settings.value("tunStack", "gvisor").toString().trimmed().toLower();
    if (!QStringList{"mixed", "system", "gvisor"}.contains(m_tunStack))
        m_tunStack = "gvisor";
#if defined(Q_OS_LINUX)
    // Older builds defaulted to "mixed", which is blocked by a default-deny
    // host firewall (UFW). Migrate automatically to the gVisor stack.
    m_tunStack = "gvisor";
#endif
    m_tunStrictRoute = settings.value("tunStrictRoute", true).toBool();
    m_connectTimeoutSec = qBound(5, settings.value("connectTimeoutSec", 20).toInt(), 60);
    m_logLevel = settings.value("logLevel", "warn").toString().trimmed().toLower();
    if (!QStringList{"error", "warn", "info", "debug"}.contains(m_logLevel))
        m_logLevel = "warn";
    m_showPremiumCountries = settings.value("showPremiumCountries", false).toBool();
    m_warpEnabled = settings.value("warpEnabled", false).toBool();
    m_warpAuto = settings.value("warpAuto", false).toBool();
    m_warpCaptcha = settings.value("warpCaptcha", false).toBool();
    const QString perApp = settings.value("perAppMode", "off").toString().trimmed().toLower();
    m_perAppMode = (perApp == "only" || perApp == "exclude") ? perApp : QStringLiteral("off");
    m_perAppPackages.clear();
    const QStringList storedPackages = settings.value("perAppPackages", QStringList()).toStringList();
    for (const QString &raw : storedPackages) {
        const QString id = raw.trimmed();
        if (!id.isEmpty() && !m_perAppPackages.contains(id))
            m_perAppPackages << id;
    }
}

void Backend::saveSettings() {
    QSettings settings(m_settingsPath, QSettings::IniFormat);
    settings.setValue("country", m_country);
    settings.setValue("mode", m_mode);
    settings.setValue("proxyPort", m_configuredPort);
    settings.setValue("socksPort", m_configuredSocksPort);
    settings.setValue("useSystemProxy", m_useSystemProxy);
    settings.setValue("singBoxPath", m_configuredSingBox);
    settings.setValue("upstreamProxy", m_upstreamProxy);
    settings.setValue("autoConnect", m_autoConnect);
    settings.setValue("blockQuic", m_blockQuic);
    settings.setValue("blockIpv6", m_blockIpv6);
    settings.setValue("dnsProvider", m_dnsProvider);
    settings.setValue("bypassList", m_bypassList);
    settings.setValue("accent", m_accent);
    settings.setValue("autoStart", m_autoStart);
    settings.setValue("autoReconnect", m_autoReconnect);
    settings.setValue("tunMtu", m_tunMtu);
    settings.setValue("tunStack", m_tunStack);
    settings.setValue("tunStrictRoute", m_tunStrictRoute);
    settings.setValue("connectTimeoutSec", m_connectTimeoutSec);
    settings.setValue("logLevel", m_logLevel);
    settings.setValue("showPremiumCountries", m_showPremiumCountries);
    settings.setValue("warpEnabled", m_warpEnabled);
    settings.setValue("warpAuto", m_warpAuto);
    settings.setValue("warpCaptcha", m_warpCaptcha);
    settings.setValue("perAppMode", m_perAppMode);
    settings.setValue("perAppPackages", m_perAppPackages);
    settings.sync();
}

void Backend::applyAutoStart() {
    const QString appPath = QCoreApplication::applicationFilePath();
#if defined(Q_OS_WIN)
    QSettings registry("HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                       QSettings::NativeFormat);
    // Drop the pre-rebrand entry so an upgrade never starts the app twice.
    registry.remove("ZoneBlade"); // remove pre-rebrand autostart entry
    if (m_autoStart)
        registry.setValue("Tomato VPN", QLatin1Char('"') + QDir::toNativeSeparators(appPath) + QLatin1Char('"'));
    else
        registry.remove("Tomato VPN");
    registry.sync();
#elif defined(Q_OS_MACOS)
    const QString dir = QDir::homePath() + "/Library/LaunchAgents";
    const QString path = dir + "/com.zoneblade.desktop.plist";
    if (!m_autoStart) {
        QFile::remove(path);
        return;
    }
    QDir().mkpath(dir);
    const QString xml = QStringLiteral(
                            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                            "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
                            "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
                            "<plist version=\"1.0\"><dict>\n"
                            "  <key>Label</key><string>com.zoneblade.desktop</string>\n"
                            "  <key>ProgramArguments</key><array><string>%1</string></array>\n"
                            "  <key>RunAtLoad</key><true/>\n"
                            "</dict></plist>\n")
                            .arg(appPath.toHtmlEscaped());
    QSaveFile file(path);
    if (file.open(QIODevice::WriteOnly)) {
        file.write(xml.toUtf8());
        file.commit();
    }
#else
    const QString dir = QStandardPaths::writableLocation(QStandardPaths::ConfigLocation) + "/autostart";
    const QString path = dir + "/zoneblade.desktop";
    if (!m_autoStart) {
        QFile::remove(path);
        return;
    }
    QDir().mkpath(dir);
    // Installed builds launch through ~/.local/bin/tomato (which sets up the
    // bundled library path) and AppImage builds through $APPIMAGE.
    QString exec = qEnvironmentVariable("TOMATO_LAUNCHER");
    if (exec.isEmpty() && !qEnvironmentVariable("APPIMAGE").isEmpty())
        exec = qEnvironmentVariable("APPIMAGE");
    if (exec.isEmpty())
        exec = appPath;
    exec.replace('\\', "\\\\").replace('"', "\\\"");
    const QString desktop = QStringLiteral(
                                "[Desktop Entry]\n"
                                "Type=Application\n"
                                "Name=Tomato VPN\n"
                                "Comment=Tomato VPN\n"
                                "Exec=\"%1\"\n"
                                "Icon=zoneblade\n"
                                "Terminal=false\n"
                                "X-GNOME-Autostart-enabled=true\n")
                                .arg(exec);
    QSaveFile file(path);
    if (file.open(QIODevice::WriteOnly)) {
        file.write(desktop.toUtf8());
        file.commit();
    }
#endif
}

void Backend::scheduleAutoReconnect() {
    if (!m_autoReconnect || !m_signedIn || m_reconnectTimer.isActive())
        return;
    if (m_reconnectAttempts >= 3)
        return;
    ++m_reconnectAttempts;
    m_reconnectTimer.start(2000);
}

void Backend::ensureCountryAllowed() {
    if (m_session.isPremium())
        return;
    if (zb::freeCountries().contains(m_country))
        return;
    m_country = "GB";
    saveSettings();
    emit countriesChanged();
}

void Backend::applyFeatureChange(bool reloadEngine) {
    saveSettings();
    emit settingsChanged();
    if (!reloadEngine || (!connected() && !connecting()))
        return;
    if (!writeEngineConfig())
        return;
    if (m_engine.isRunning()) {
        m_engine.reload(m_configPath);
    } else {
        // The engine was started before this change and may have read the old
        // config already. Reload the freshly written file once it is ready.
        m_reloadOnEngineReady = true;
    }
}

void Backend::resolveSingBox() {
    if (!m_configuredSingBox.isEmpty()) {
        const QFileInfo info(m_configuredSingBox);
        m_singBoxPath = info.absoluteFilePath();
        m_singBoxAvailable = info.exists() && info.isFile() && info.isExecutable();
    } else {
        m_singBoxPath = Engine::findBinary();
        m_singBoxAvailable = !m_singBoxPath.isEmpty();
    }
    emit settingsChanged();
}

QString Backend::singBoxStatus() const {
    if (m_singBoxAvailable)
        return tr("sing-box at %1").arg(m_singBoxPath);
    if (!m_configuredSingBox.isEmpty())
        return tr("%1 is not an executable file.").arg(m_configuredSingBox);
    return tr("sing-box was not found. Install sing-box 1.12 or newer, or set its path in Settings.");
}

void Backend::setSingBoxPath(const QString &path) {
    const QString cleaned = path.trimmed();
    if (cleaned == m_configuredSingBox)
        return;
    m_configuredSingBox = cleaned;
    saveSettings();
    resolveSingBox();
}

bool Backend::upstreamProxyValid() const {
    const zb::UpstreamProxy parsed = zb::parseUpstreamProxy(m_upstreamProxy);
    return !parsed.configured || parsed.valid;
}

QString Backend::upstreamProxyStatus() const {
    const zb::UpstreamProxy parsed = zb::parseUpstreamProxy(m_upstreamProxy);
    if (!parsed.configured)
        return tr("No upstream VPN. Traffic goes straight to Tomato VPN.");
    if (!parsed.valid)
        return tr("Invalid upstream URL (%1). Use socks5://host:port or http://host:port.").arg(parsed.error);
    return tr("Tomato VPN traffic will be chained through %1.").arg(parsed.display);
}

QString Backend::upstreamProxySummary() const {
    const zb::UpstreamProxy parsed = zb::parseUpstreamProxy(m_upstreamProxy);
    if (!parsed.configured)
        return tr("Off");
    if (!parsed.valid)
        return tr("Needs attention");
    return parsed.display;
}

void Backend::setUpstreamProxy(const QString &url) {
    const QString cleaned = url.trimmed();
    if (cleaned == m_upstreamProxy)
        return;
    m_upstreamProxy = cleaned;
    m_api.setUpstreamProxy(m_upstreamProxy);
    m_updates.setUpstreamProxy(m_upstreamProxy);
    const zb::UpstreamProxy parsed = zb::parseUpstreamProxy(cleaned);
    // Never reload an invalid chain: if sing-box is currently running with a
    // working config, keep it until the user fixes the URL.
    applyFeatureChange(!parsed.configured || parsed.valid);
}

QString Backend::dnsProviderLabel() const {
    return zb::dnsProvider(m_dnsProvider).label;
}

QString Backend::bypassStatus() const {
    const zb::BypassList parsed = zb::parseBypassList(m_bypassList);
    const int valid = parsed.domains.size() + parsed.cidrs.size();
    if (!parsed.invalid.isEmpty()) {
        return tr("%1 valid rules; ignored: %2").arg(valid).arg(parsed.invalid.join(", "));
    }
    if (valid == 0)
        return tr("No bypass rules. All traffic goes through Tomato VPN.");
    return tr("%1 bypass rules (%2 domains, %3 IP ranges).")
        .arg(valid).arg(parsed.domains.size()).arg(parsed.cidrs.size());
}

int Backend::bypassRuleCount() const {
    const zb::BypassList parsed = zb::parseBypassList(m_bypassList);
    return parsed.domains.size() + parsed.cidrs.size();
}

void Backend::setAutoConnect(bool enabled) {
    if (enabled == m_autoConnect)
        return;
    m_autoConnect = enabled;
    saveSettings();
    emit settingsChanged();
}

void Backend::setBlockQuic(bool enabled) {
    if (enabled == m_blockQuic)
        return;
    m_blockQuic = enabled;
    applyFeatureChange(true);
}

void Backend::setBlockIpv6(bool enabled) {
    if (enabled == m_blockIpv6)
        return;
    m_blockIpv6 = enabled;
    applyFeatureChange(true);
}

void Backend::setDnsProvider(const QString &provider) {
    const QString normalized = provider.trimmed().toLower();
    if (!zb::dnsProviders().contains(normalized) || normalized == m_dnsProvider)
        return;
    m_dnsProvider = normalized;
    applyFeatureChange(true);
}

void Backend::setBypassList(const QString &rules) {
    if (rules == m_bypassList)
        return;
    m_bypassList = rules;
    applyFeatureChange(true);
}

void Backend::setAccent(const QString &accent) {
    const QString normalized = accent.trimmed().toLower();
    if (!QStringList{"red"}.contains(normalized)
        || normalized == m_accent)
        return;
    m_accent = normalized;
    saveSettings();
    emit settingsChanged();
}

void Backend::setAutoStart(bool enabled) {
    if (enabled == m_autoStart)
        return;
    m_autoStart = enabled;
    applyAutoStart();
    saveSettings();
    emit settingsChanged();
}

void Backend::setAutoReconnect(bool enabled) {
    if (enabled == m_autoReconnect)
        return;
    m_autoReconnect = enabled;
    if (!enabled) {
        m_reconnectTimer.stop();
        m_reconnectAttempts = 0;
    }
    saveSettings();
    emit settingsChanged();
}

void Backend::setTunMtu(int mtu) {
    if (mtu < 1280 || mtu > 1500 || mtu == m_tunMtu)
        return;
    m_tunMtu = mtu;
    applyFeatureChange(true);
}

void Backend::setTunStack(const QString &stack) {
    const QString normalized = stack.trimmed().toLower();
    if (!QStringList{"mixed", "system", "gvisor"}.contains(normalized) || normalized == m_tunStack)
        return;
#if defined(Q_OS_LINUX)
    // Other stacks are blocked by default-deny firewall policies on Linux.
    if (normalized != "gvisor")
        return;
#endif
    m_tunStack = normalized;
    applyFeatureChange(true);
}

void Backend::setTunStrictRoute(bool enabled) {
    if (enabled == m_tunStrictRoute)
        return;
    m_tunStrictRoute = enabled;
    applyFeatureChange(true);
}

void Backend::setConnectTimeoutSec(int seconds) {
    if (seconds < 5 || seconds > 60 || seconds == m_connectTimeoutSec)
        return;
    m_connectTimeoutSec = seconds;
    applyFeatureChange(true);
}

void Backend::setLogLevel(const QString &level) {
    const QString normalized = level.trimmed().toLower();
    if (!QStringList{"error", "warn", "info", "debug"}.contains(normalized) || normalized == m_logLevel)
        return;
    m_logLevel = normalized;
    applyFeatureChange(true);
}


void Backend::setShowPremiumCountries(bool enabled) {
    if (enabled == m_showPremiumCountries)
        return;
    m_showPremiumCountries = enabled;
    saveSettings();
    emit settingsChanged();
    emit countriesChanged();
}

void Backend::setWarpEnabled(bool enabled) {
    if (enabled == m_warpEnabled)
        return;
    m_warpEnabled = enabled;
    saveSettings();
    emit settingsChanged();
}

void Backend::setWarpAuto(bool enabled) {
    if (enabled == m_warpAuto)
        return;
    m_warpAuto = enabled;
    saveSettings();
    emit settingsChanged();
}

void Backend::setWarpCaptcha(bool enabled) {
    if (enabled == m_warpCaptcha)
        return;
    m_warpCaptcha = enabled;
    saveSettings();
    emit settingsChanged();
}

void Backend::setPerAppMode(const QString &mode) {
    const QString normalized = mode.trimmed().toLower();
    const QString next = (normalized == "only" || normalized == "exclude")
                             ? normalized
                             : QStringLiteral("off");
    if (next == m_perAppMode)
        return;
    m_perAppMode = next;
    saveSettings();
    emit settingsChanged();
}

void Backend::setPerAppPackages(const QStringList &packages) {
    QStringList cleaned;
    for (const QString &raw : packages) {
        const QString id = raw.trimmed();
        if (!id.isEmpty() && !cleaned.contains(id))
            cleaned << id;
    }
    if (cleaned == m_perAppPackages)
        return;
    m_perAppPackages = cleaned;
    saveSettings();
    emit settingsChanged();
}

void Backend::loadAppsCache() {
    QFile file(m_dataDir + "/apps.json");
    if (!file.open(QIODevice::ReadOnly))
        return;
    const QJsonDocument document = QJsonDocument::fromJson(file.readAll());
    if (!document.isArray())
        return;
    QVariantList apps;
    for (const QJsonValue &value : document.array()) {
        if (!value.isObject())
            continue;
        const QJsonObject object = value.toObject();
        const QString id = object.value("id").toString();
        const QString name = object.value("name").toString();
        if (id.isEmpty() || name.isEmpty())
            continue;
        QVariantMap app;
        app.insert("id", id);
        app.insert("package", id);
        app.insert("name", name);
        app.insert("icon", object.value("icon").toString());
        app.insert("iconUrl", object.value("iconUrl").toString());
        apps.append(app);
    }
    if (!apps.isEmpty()) {
        m_installedApps = apps;
        emit appsChanged();
    }
}

void Backend::setInstalledApps(const QVariantList &apps) {
    m_installedApps = apps;
    QJsonArray array;
    for (const QVariant &entry : apps) {
        const QVariantMap app = entry.toMap();
        array.append(QJsonObject{
            {"id", app.value("id").toString()},
            {"name", app.value("name").toString()},
            {"icon", app.value("icon").toString()},
            {"iconUrl", app.value("iconUrl").toString()},
        });
    }
    writeFile(m_dataDir + "/apps.json", QJsonDocument(array).toJson(QJsonDocument::Compact), false);
    emit appsChanged();
}

void Backend::refreshInstalledApps() {
    if (m_appsLoading)
        return;
    m_appsLoading = true;
    emit appsChanged();
    QTimer::singleShot(0, this, [this] {
        const QVariantList scanned = scanInstalledApps();
        m_appsLoading = false;
        if (!scanned.isEmpty() || m_installedApps.isEmpty())
            setInstalledApps(scanned);
        else
            emit appsChanged();
    });
}

void Backend::startCountryPingTest() {
    clearPingState();
    m_countryPings.clear();
    const QVariantList visible = countries();
    for (const QVariant &entry : visible) {
        const QString code = entry.toMap().value("code").toString();
        if (!code.isEmpty())
            m_pingQueue << code;
    }
    m_pingRunning = !m_pingQueue.isEmpty();
    emit countryPingsChanged();
    pumpPingQueue();
}

void Backend::stopCountryPingTest() {
    if (!m_pingRunning && m_pingSockets.isEmpty() && m_pingQueue.isEmpty())
        return;
    clearPingState();
    emit countryPingsChanged();
}

void Backend::clearPingState() {
    const QList<QTcpSocket *> sockets = m_pingSockets.keys();
    m_pingSockets.clear();
    for (QTcpSocket *socket : sockets) {
        socket->disconnect(this);
        socket->abort();
        socket->deleteLater();
    }
    m_pingQueue.clear();
    m_pingRunning = false;
}

void Backend::pumpPingQueue() {
    if (!m_pingRunning)
        return;
    while (m_pingSockets.size() < 12 && !m_pingQueue.isEmpty()) {
        const QString code = m_pingQueue.takeFirst();
        auto *socket = new QTcpSocket(this);
        m_pingSockets.insert(socket, code);
        const QString host = code.trimmed().toLower()
                             + (m_session.isPremium() ? QStringLiteral(".gw.zoneblade.com")
                                                      : QStringLiteral(".free.zoneblade.com"));
        const qint64 started = QDateTime::currentMSecsSinceEpoch();
        connect(socket, &QTcpSocket::connected, this, [this, socket, code, started] {
            finishPingSocket(socket, code, started, true);
        });
        connect(socket, &QTcpSocket::errorOccurred, this, [this, socket, code, started] {
            finishPingSocket(socket, code, started, false);
        });
        QTimer::singleShot(1200, socket, [this, socket, code, started] {
            finishPingSocket(socket, code, started, false);
        });
        socket->connectToHost(host, 443);
    }
    if (m_pingRunning && m_pingQueue.isEmpty() && m_pingSockets.isEmpty()) {
        m_pingRunning = false;
        emit countryPingsChanged();
    }
}

void Backend::finishPingSocket(QTcpSocket *socket, const QString &code, qint64 startedMs, bool ok) {
    if (!m_pingSockets.contains(socket))
        return;
    m_pingSockets.remove(socket);
    socket->disconnect(this);
    socket->abort();
    socket->deleteLater();
    if (ok) {
        const int elapsed = static_cast<int>(qMax<qint64>(1, QDateTime::currentMSecsSinceEpoch() - startedMs));
        m_countryPings.insert(code, elapsed);
    }
    emit countryPingsChanged();
    if (m_pingRunning && m_pingQueue.isEmpty() && m_pingSockets.isEmpty()) {
        m_pingRunning = false;
        emit countryPingsChanged();
    }
    pumpPingQueue();
}

void Backend::resetTrafficStats() {
    m_sessionTrafficBytes = 0;
    m_sessionDownloadBytes = 0;
    m_sessionUploadBytes = 0;
    m_currentSpeed = 0.0;
    m_speedHistory.clear();
    emit trafficChanged();
}

void Backend::resetSettings() {
    if (connected() || connecting())
        disconnectVpn();
    stopCountryPingTest();
    QSettings settings(m_settingsPath, QSettings::IniFormat);
    settings.clear();
    settings.sync();
    loadSettings();
    m_api.setUpstreamProxy(m_upstreamProxy);
    m_updates.setUpstreamProxy(m_upstreamProxy);
    resolveSingBox();
    ensureCountryAllowed();
    emit settingsChanged();
    emit countriesChanged();
    emit statusChanged();
}

void Backend::clearEngineLog() {
    m_engine.clearLog();
}

QString Backend::connectionMethod() const {
    if (m_mode == "tun")
        return QStringLiteral("tun");
    return m_useSystemProxy ? QStringLiteral("system-proxy") : QStringLiteral("proxy");
}

void Backend::setConnectionMethod(const QString &method) {
    if (method != "proxy" && method != "system-proxy" && method != "tun")
        return;
    const bool wantTun = method == "tun";
    const bool wantSystemProxy = method == "system-proxy";
    if (m_mode == "tun" && wantTun)
        return;
    if (m_mode == "proxy" && !wantTun) {
        // Switching between the local proxy and the system proxy does not
        // need a new sing-box process; just update the OS setting.
        if (m_useSystemProxy != wantSystemProxy)
            setUseSystemProxy(wantSystemProxy);
        setError(QString());
        return;
    }
    const bool wasConnected = connected() || connecting();
    if (wasConnected)
        disconnectVpn();
    m_mode = wantTun ? "tun" : "proxy";
    m_useSystemProxy = wantSystemProxy;
    setError(QString());
    saveSettings();
    emit settingsChanged();
    if (wasConnected)
        QTimer::singleShot(300, this, &Backend::connectVpn);
}

void Backend::setMode(const QString &newMode) {
    if (newMode != "proxy" && newMode != "tun")
        return;
    if (newMode == m_mode)
        return;
    const bool wasConnected = connected();
    if (connected() || connecting())
        disconnectVpn();
    m_mode = newMode;
    setError(QString());
    saveSettings();
    emit settingsChanged();
    if (wasConnected)
        QTimer::singleShot(300, this, &Backend::connectVpn);
}

void Backend::setCountry(const QString &code) {
    const QString cc = code.toUpper();
    if (!zb::allCountries().contains(cc) || cc == m_country)
        return;
    if (!m_session.isPremium() && !zb::freeCountries().contains(cc)) {
        setError(tr("%1 needs Tomato VPN Premium. Choose a free country or upgrade your plan.").arg(zb::countryName(cc)));
        return;
    }
    setError(QString());
    m_country = cc;
    saveSettings();
    emit countriesChanged();
    if (connected() || connecting()) {
        m_exitIp.clear();
        m_exitCountry.clear();
        m_exitError.clear();
        emit statusChanged();
        if (writeEngineConfig()) {
            if (m_engine.isRunning())
                m_engine.reload(m_configPath);
            else
                m_reloadOnEngineReady = true;
        }
        setStatus("connecting",
                  tr("Connecting to %1…").arg(zb::countryName(m_country)));
    }
}

void Backend::setUseSystemProxy(bool enabled) {
    if (enabled == m_useSystemProxy)
        return;
    m_useSystemProxy = enabled;
    saveSettings();
    emit settingsChanged();
    if (m_mode != "proxy" || (!connected() && !connecting()))
        return;
    if (!enabled) {
        disableSystemProxy();
        return;
    }
    // Apply only once sing-box is listening; while it is still starting,
    // onEngineRunning() will enable the system proxy when it becomes ready.
    if (m_engine.isRunning())
        enableSystemProxy();
}

void Backend::setConfiguredProxyPort(int port) {
    if (port < 1024 || port > 65535 || port == m_configuredPort || port == m_configuredSocksPort)
        return;
    const bool wasConnected = connected();
    if (connected() || connecting())
        disconnectVpn();
    m_configuredPort = port;
    saveSettings();
    emit settingsChanged();
    if (wasConnected)
        QTimer::singleShot(300, this, &Backend::connectVpn);
}

void Backend::setConfiguredSocksPort(int port) {
    if (port < 1024 || port > 65535 || port == m_configuredSocksPort || port == m_configuredPort)
        return;
    const bool wasConnected = connected();
    if (connected() || connecting())
        disconnectVpn();
    m_configuredSocksPort = port;
    saveSettings();
    emit settingsChanged();
    if (wasConnected)
        QTimer::singleShot(300, this, &Backend::connectVpn);
}

void Backend::setProxyPortIfDisconnected(int port) {
    if (connected() || connecting())
        return;
    setConfiguredProxyPort(port);
}

// ---------------------------------------------------------------------------
// Session storage

void Backend::loadSession() {
    QFile file(m_sessionPath);
    if (!file.open(QIODevice::ReadOnly))
        return;
    const QJsonDocument document = QJsonDocument::fromJson(file.readAll());
    if (!document.isObject())
        return;
    // Older builds could mirror a browser extension session. This app only
    // signs in with a device it registered itself, so drop such leftovers.
    if (document.object().value("source").toString() == "chrome") {
        QFile::remove(m_sessionPath);
        // The generated config can hold the mirrored token as proxy credentials.
        QFile::remove(m_configPath);
        QFile::remove(m_pidPath);
        return;
    }
    const zb::Session loaded = zb::Session::fromJson(document.object());
    if (!loaded.isValid())
        return;
    m_session = loaded;
    m_signedIn = true;
    emit sessionChanged();
}

void Backend::persistSession() {
    if (!m_session.isValid()) {
        QFile::remove(m_sessionPath);
        return;
    }
    writeFile(m_sessionPath, QJsonDocument(m_session.toJson()).toJson(QJsonDocument::Indented), true);
}

void Backend::applySession(const zb::Session &session, bool persist) {
    m_session = session;
    m_signedIn = session.isValid();
    if (persist)
        persistSession();
    emit sessionChanged();
    ensureCountryAllowed();
}

void Backend::handleSessionLost(const QString &message) {
    m_refreshing = false;
    m_registering = false;
    m_connectAfterRefresh = false;
    m_reloadOnEngineReady = false;
    m_statusRefreshPending = false;
    m_retriedLink = false;
    m_busy = false;
    m_busyText.clear();
    emit busyChanged();
    m_linkBusy = false;
    m_linkCode.clear();
    m_linkUrl.clear();
    m_linkExpiresAt.clear();
    emit linkChanged();
    if (m_connectionState != "disconnected" || m_engine.isRunning())
        disconnectVpn();
    QFile::remove(m_sessionPath);
    QFile::remove(m_configPath);
    QFile::remove(m_pidPath);
    const bool hadSession = m_signedIn || !m_session.deviceId.isEmpty();
    m_session = zb::Session();
    m_signedIn = false;
    m_status = zb::DeviceStatus();
    if (hadSession) {
        emit sessionChanged();
        emit deviceStatusChanged();
    }
    ensureCountryAllowed();
    emit countriesChanged();
    setError(message);
}

QString Backend::sessionExpiryText() const {
    if (!m_signedIn)
        return {};
    const qint64 exp = m_session.expiresAtMs();
    if (exp <= 0)
        return {};
    const qint64 remaining = exp - QDateTime::currentMSecsSinceEpoch();
    if (remaining <= 0)
        return tr("Access expired");
    return tr("Access until %1").arg(timeLabel(exp));
}

// ---------------------------------------------------------------------------
// Registration

QString Backend::registrationLabel() const {
    QString product = QSysInfo::prettyProductName();
    if (product.isEmpty())
        product = QSysInfo::kernelType();
    QString label = QStringLiteral("Tomato VPN Desktop (%1)").arg(product);
    if (label.size() > 80)
        label = label.left(80);
    return label;
}

void Backend::registerWithPuzzle() {
    if (m_signedIn || m_registering)
        return;
    m_registering = true;
    setError(QString());
    setBusy(true, tr("Getting a challenge…"));
    m_api.fetchPuzzle();
}

void Backend::registerWithHumanToken(const QString &token) {
    const QString trimmed = token.trimmed();
    if (trimmed.isEmpty() || m_signedIn || m_registering)
        return;
    m_registering = true;
    setError(QString());
    setBusy(true, tr("Registering this device…"));
    m_api.registerDevice(registrationLabel(), trimmed);
}

void Backend::startHumanCheck() {
#ifdef ZONEBLADE_HAVE_WEBVIEW2
    if (m_humanCheckRunning || m_registering)
        return;
    if (!m_humanCheckError.isEmpty()) {
        m_humanCheckError.clear();
        emit humanCheckErrorChanged();
    }
    m_humanCheckRunning = true;
    zb::startNativeHumanCheck(this, [this](const QString &token, const QString &error) {
        m_humanCheckRunning = false;
        if (!token.isEmpty()) {
            registerWithHumanToken(token);
            return;
        }
        if (error.isEmpty())
            return;
        m_humanCheckError =
            error.contains(QStringLiteral("unavailable"), Qt::CaseInsensitive)
                ? tr("The human check needs Microsoft Edge WebView2 Runtime. Install it and try again.")
                : tr("The human check could not verify this browser. Try again.");
        emit humanCheckErrorChanged();
        emit humanCheckFailed();
    });
#else
    Q_UNUSED(m_humanCheckRunning)
#endif
}

void Backend::cancelHumanCheck() {
    if (m_registering)
        return;
#ifdef ZONEBLADE_HAVE_WEBVIEW2
    if (m_humanCheckRunning) {
        m_humanCheckRunning = false;
        zb::cancelNativeHumanCheck();
    }
#endif
    if (!m_humanCheckError.isEmpty()) {
        m_humanCheckError.clear();
        emit humanCheckErrorChanged();
    }
    setBusy(false);
}

void Backend::onApiPuzzle(const QString &challenge, int bits) {
    if (!m_registering)
        return;
    if (challenge.size() < 16 || bits < 1 || bits > 32) {
        m_registering = false;
        setBusy(false);
        setError(tr("Tomato VPN sent an invalid challenge."));
        return;
    }
    setBusy(true, tr("Solving the challenge…"));
    QThread *worker = QThread::create([this, challenge, bits] {
        const QString token = zb::solvePuzzleToken(challenge, bits);
        QMetaObject::invokeMethod(
            this,
            [this, token] {
                if (!m_registering)
                    return;
                setBusy(true, tr("Registering this device…"));
                m_api.registerDevice(registrationLabel(), token);
            },
            Qt::QueuedConnection);
    });
    connect(worker, &QThread::finished, worker, &QObject::deleteLater);
    worker->start();
}

void Backend::onApiSession(const QJsonObject &object) {
    if (m_registering) {
        zb::Session fresh = zb::Session::fromJson(object);
        m_registering = false;
        if (fresh.deviceId.isEmpty() || !fresh.isValid()) {
            setBusy(false);
            setError(tr("Tomato VPN returned an incomplete session."));
            return;
        }
        fresh.label = registrationLabel();
        setBusy(false);
        setError(QString());
        applySession(fresh, true);
        m_statusRefreshPending = false;
        m_retriedLink = false;
        refreshStatus();
        return;
    }

    // A token refresh response: keep this app's own device identity, take the
    // rotated tokens and whatever account/plan the server reports.
    zb::Session merged = m_session;
    const zb::Session fresh = zb::Session::fromJson(object);
    if (!fresh.deviceId.isEmpty())
        merged.deviceId = fresh.deviceId;
    if (!fresh.accessToken.isEmpty())
        merged.accessToken = fresh.accessToken;
    if (!fresh.accessTokenExpiresAt.isEmpty())
        merged.accessTokenExpiresAt = fresh.accessTokenExpiresAt;
    if (!fresh.refreshToken.isEmpty())
        merged.refreshToken = fresh.refreshToken;
    if (object.contains("plan") && !object.value("plan").toString().isEmpty())
        merged.plan = object.value("plan").toString();
    const QJsonValue account = object.value("account");
    if (object.contains("account")) {
        if (account.isObject())
            merged.accountEmail = account.toObject().value("email").toString();
        else if (account.isString())
            merged.accountEmail = account.toString();
        else
            merged.accountEmail.clear();
    }
    m_refreshing = false;
    setBusy(false);
    applySession(merged, true);

    if (!m_connectAfterRefresh
        && (m_connectionState == "connected" || m_connectionState == "connecting")) {
        if (writeEngineConfig()) {
            if (m_engine.isRunning()) {
                m_engine.reload(m_configPath);
            } else if (m_connectionState == "connecting") {
                // sing-box may have loaded the previous token already and the
                // readiness probe has not returned yet; reload once it is up.
                m_reloadOnEngineReady = true;
            }
        }
    }
    if (m_connectAfterRefresh) {
        m_connectAfterRefresh = false;
        m_reloadOnEngineReady = false;
        // connectVpn() shows the "connecting" state while the token refreshes;
        // startEngine() expects to begin from a disconnected state.
        setStatus("disconnected", tr("Not connected"));
        startEngine();
    }
    if (m_statusRefreshPending) {
        m_statusRefreshPending = false;
        refreshStatus();
    }
    if (m_retriedLink) {
        m_retriedLink = false;
        requestLinkCode();
    }
}

void Backend::refreshSession() {
    if (m_refreshing || !m_signedIn)
        return;
    if (m_session.refreshToken.isEmpty()) {
        handleSessionLost(tr("This session cannot be refreshed. Register this device again."));
        return;
    }
    m_refreshing = true;
    m_api.refresh(m_session.refreshToken);
}

void Backend::onApiRefreshSignedOut() {
    m_refreshing = false;
    handleSessionLost(tr("The session expired. Register this device again."));
}

void Backend::onApiRefreshSuspended() {
    m_refreshing = false;
    handleSessionLost(tr("Tomato VPN suspended this device. Check the Tomato VPN website for details."));
}

void Backend::onApiUnauthorized() {
    const bool wasLink = m_linkBusy;
    if (wasLink) {
        m_linkBusy = false;
        emit linkChanged();
    }
    if (wasLink)
        m_retriedLink = true;
    else
        m_statusRefreshPending = true;
    if (!m_refreshing)
        refreshSession();
}

// ---------------------------------------------------------------------------
// API results

void Backend::onApiCurrent(const QJsonObject &object) {
    m_status = zb::DeviceStatus::fromJson(object.value("status").toObject());
    const QString plan = object.value("plan").toString();
    bool changed = false;
    if (!plan.isEmpty() && plan != m_session.plan) {
        m_session.plan = plan;
        changed = true;
    }
    if (object.contains("account")) {
        const QJsonValue account = object.value("account");
        QString email;
        if (account.isObject())
            email = account.toObject().value("email").toString();
        else if (account.isString())
            email = account.toString();
        if (email != m_session.accountEmail) {
            m_session.accountEmail = email;
            changed = true;
        }
    }
    if (changed) {
        persistSession();
        emit sessionChanged();
    }
    ensureCountryAllowed();
    emit deviceStatusChanged();
    emit countriesChanged();
}

void Backend::onApiLinkCode(const QString &code, const QString &url, const QString &expiresAt) {
    m_linkBusy = false;
    m_linkCode = code;
    m_linkUrl = url;
    m_linkExpiresAt = expiresAt;
    emit linkChanged();
}

void Backend::onApiFailed(const QString &operation, const QString &message, int status, const QString &title) {
    Q_UNUSED(title)
    QString text = message;
    if (operation == "puzzle") {
        m_registering = false;
        setBusy(false);
        setError(text.isEmpty() ? tr("Could not get a challenge.") : text);
        if (status == 403 || status == 429) {
            // The puzzle endpoint is rate-limited for new installations; the
            // human check is the other way the service hands out a device token.
            emit humanCheckRequested();
        }
        return;
    }
    if (operation == "register") {
        m_registering = false;
        setBusy(false);
        setError(text.isEmpty() ? tr("Registration failed.") : text);
        return;
    }
    if (operation == "refresh") {
        m_refreshing = false;
        setBusy(false);
        const bool wantedConnection = m_connectAfterRefresh;
        if (wantedConnection && status <= 0) {
            // Transient network failure while auto-connecting: keep the
            // connecting state and let the token timer retry the refresh.
            setError(text.isEmpty() ? tr("Could not refresh the session.") : text);
            return;
        }
        m_connectAfterRefresh = false;
        m_statusRefreshPending = false;
        if (wantedConnection)
            setStatus("disconnected", tr("Not connected"));
        setError(text.isEmpty() ? tr("Could not refresh the session.") : text);
        return;
    }
    if (operation == "link-code") {
        m_linkBusy = false;
        m_retriedLink = false;
        emit linkChanged();
        setError(text.isEmpty() ? tr("Could not start sign-in.") : text);
        return;
    }
    if (operation == "current" || operation == "sign-out")
        return;
    setBusy(false);
    setError(text);
}

void Backend::signOut() {
    if (!m_signedIn && m_session.deviceId.isEmpty())
        return;
    if (connected() || connecting())
        disconnectVpn();
    const QString token = m_session.accessToken;
    if (!token.isEmpty())
        m_api.signOut(token);
    QFile::remove(m_sessionPath);
    QFile::remove(m_configPath);
    QFile::remove(m_pidPath);
    m_session = zb::Session();
    m_signedIn = false;
    m_status = zb::DeviceStatus();
    m_registering = false;
    m_refreshing = false;
    m_statusRefreshPending = false;
    m_retriedLink = false;
    m_connectAfterRefresh = false;
    m_reloadOnEngineReady = false;
    m_linkBusy = false;
    m_linkCode.clear();
    m_linkUrl.clear();
    m_linkExpiresAt.clear();
    setBusy(false);
    setError(QString());
    emit sessionChanged();
    emit deviceStatusChanged();
    ensureCountryAllowed();
    emit countriesChanged();
    emit linkChanged();
}

// ---------------------------------------------------------------------------
// Device status, link

void Backend::refreshStatus() {
    if (!m_signedIn)
        return;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (needsRefresh(m_session, now, 60000) && !m_refreshing) {
        m_statusRefreshPending = true;
        refreshSession();
        return;
    }
    if (m_refreshing)
        return;
    m_api.fetchCurrent(m_session.accessToken);
}

void Backend::onTokenTick() {
    if (!m_signedIn || m_registering)
        return;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (!m_refreshing && needsRefresh(m_session, now, 60000))
        refreshSession();
}

void Backend::requestLinkCode() {
    if (!m_signedIn || m_linkBusy)
        return;
    m_linkBusy = true;
    setError(QString());
    emit linkChanged();
    m_api.requestLinkCode(m_session.accessToken);
}

QString Backend::linkExpiryText() const {
    if (m_linkExpiresAt.isEmpty())
        return {};
    const qint64 exp = zb::parseIsoMs(m_linkExpiresAt);
    if (exp <= 0)
        return {};
    const qint64 remaining = (exp - QDateTime::currentMSecsSinceEpoch()) / 1000;
    if (remaining <= 0)
        return tr("Code expired");
    return tr("Code valid for %1:%2")
        .arg(remaining / 60)
        .arg(remaining % 60, 2, 10, QLatin1Char('0'));
}

void Backend::refreshLinkExpiry() {
    if (hasLink())
        emit linkChanged();
}

void Backend::openLinkUrl() {
    if (!m_linkUrl.isEmpty())
        openUrl(m_linkUrl);
}

void Backend::openUrl(const QString &url) {
    const QUrl parsed(url);
    if (!parsed.isValid() || (parsed.scheme() != "https" && parsed.scheme() != "http"))
        return;
    QDesktopServices::openUrl(parsed);
}

void Backend::copyText(const QString &text) {
    if (QClipboard *clipboard = QGuiApplication::clipboard())
        clipboard->setText(text);
}

// ---------------------------------------------------------------------------
// Country list views

QVariantList Backend::countries() const {
    // Featured locations first, then the rest alphabetically. The free five
    // are the only ones selectable on Free.
    const QStringList free = zb::freeCountries();
    QStringList ordered = zb::featuredCountries();
    QStringList rest = zb::allCountries();
    for (const QString &code : ordered)
        rest.removeAll(code);
    ordered << rest;
    const bool showAll = m_session.isPremium() || m_showPremiumCountries;
    QVariantList list;
    for (const QString &code : ordered) {
        if (!showAll && !free.contains(code))
            continue;
        QVariantMap map;
        map.insert("code", code);
        map.insert("name", zb::countryName(code));
        map.insert("city", countryCity(code));
        map.insert("flag", zb::countryFlag(code));
        map.insert("flagUrl", flagUrl(code));
        map.insert("busy", m_status.busyCountries.contains(code));
        map.insert("busyToday", m_status.busyToday.contains(code));
        map.insert("slow", m_status.slowCountries.contains(code));
        map.insert("selected", code == m_country);
        map.insert("free", free.contains(code));
        map.insert("locked", !m_session.isPremium() && !free.contains(code));
        list.append(map);
    }
    return list;
}

QString Backend::flagUrl(const QString &code) const {
    const QString cc = code.trimmed().toLower();
    if (cc.size() == 2 && QFile::exists(QStringLiteral(":/flags/%1.png").arg(cc)))
        return QStringLiteral("qrc:/flags/%1.png").arg(cc);
    return QStringLiteral("qrc:/flags/unknown.png");
}

QVariantList Backend::quickCountries() const {
    QVariantList list;
    const QStringList free = zb::freeCountries();
    const QVariantList all = countries();
    for (const QString &code : free) {
        for (const QVariant &entry : all) {
            const QVariantMap map = entry.toMap();
            if (map.value("code").toString() == code) {
                list.append(map);
                break;
            }
        }
    }
    return list;
}

QString Backend::deviceStatusSummary() const {
    if (!m_signedIn)
        return {};
    if (m_status.suspended)
        return tr("This device is suspended.");
    QStringList parts;
    if (!m_status.busyCountries.isEmpty())
        parts << tr("Busy right now: %1").arg(m_status.busyCountries.join(", "));
    if (!m_status.slowCountries.isEmpty())
        parts << tr("Slow right now: %1").arg(m_status.slowCountries.join(", "));
    return parts.join(QStringLiteral(" · "));
}

// ---------------------------------------------------------------------------
// Connection engine

QString Backend::exitCountryName() const {
    if (m_exitCountry.isEmpty())
        return {};
    if (zb::allCountries().contains(m_exitCountry.toUpper()))
        return zb::countryName(m_exitCountry);
    return m_exitCountry;
}

QString Backend::localProxyAddress() const {
    return m_activeProxyPort > 0 ? QStringLiteral("127.0.0.1:%1").arg(m_activeProxyPort) : QString();
}

QString Backend::localSocksAddress() const {
    return m_activeSocksPort > 0 ? QStringLiteral("127.0.0.1:%1").arg(m_activeSocksPort) : QString();
}

QString Backend::currentSpeedText() const {
    return zb::formatBytes(qRound64(m_currentSpeed)) + QStringLiteral("/s");
}

QString Backend::sessionTrafficText() const {
    return zb::formatBytes(m_sessionTrafficBytes);
}

QString Backend::sessionDownloadText() const {
    return zb::formatBytes(m_sessionDownloadBytes);
}

QString Backend::sessionUploadText() const {
    return zb::formatBytes(m_sessionUploadBytes);
}

QVariantList Backend::speedHistory() const {
    QVariantList list;
    list.reserve(m_speedHistory.size());
    for (double sample : m_speedHistory)
        list.append(sample);
    return list;
}

void Backend::startTrafficMonitor() {
    m_trafficPrevDown = 0;
    m_trafficPrevUp = 0;
    m_trafficPrimed = false;
    m_sessionTrafficBytes = 0;
    m_sessionDownloadBytes = 0;
    m_sessionUploadBytes = 0;
    m_currentSpeed = 0.0;
    m_speedHistory.clear();
    if (m_trafficReply) {
        m_trafficReply->disconnect(this);
        m_trafficReply->abort();
        m_trafficReply->deleteLater();
        m_trafficReply = nullptr;
    }
    m_trafficTimer.start();
    QTimer::singleShot(150, this, &Backend::pollTraffic);
    emit trafficChanged();
}

void Backend::stopTrafficMonitor() {
    m_trafficTimer.stop();
    if (m_trafficReply) {
        m_trafficReply->disconnect(this);
        m_trafficReply->abort();
        m_trafficReply->deleteLater();
        m_trafficReply = nullptr;
    }
    m_trafficPrevDown = 0;
    m_trafficPrevUp = 0;
    m_sessionTrafficBytes = 0;
    m_sessionDownloadBytes = 0;
    m_sessionUploadBytes = 0;
    m_trafficPrimed = false;
    m_currentSpeed = 0.0;
    m_speedHistory.clear();
    emit trafficChanged();
}

void Backend::pollTraffic() {
    if (m_connectionState != "connected" || m_activeApiPort <= 0 || m_apiSecret.isEmpty() || m_trafficReply)
        return;
    QNetworkRequest request(QUrl(QStringLiteral("http://127.0.0.1:%1/connections").arg(m_activeApiPort)));
    request.setRawHeader("Authorization", "Bearer " + m_apiSecret.toLatin1());
    QNetworkReply *reply = m_trafficNam->get(request);
    m_trafficReply = reply;
    connect(reply, &QNetworkReply::finished, this, [this, reply] {
        if (m_trafficReply == reply)
            m_trafficReply = nullptr;
        reply->deleteLater();
        if (m_connectionState != "connected")
            return;
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError || status != 200)
            return;
        const QJsonDocument document = QJsonDocument::fromJson(reply->readAll());
        if (!document.isObject())
            return;
        const QJsonObject object = document.object();
        const qint64 down = static_cast<qint64>(object.value("downloadTotal").toDouble());
        const qint64 up = static_cast<qint64>(object.value("uploadTotal").toDouble());
        double speed = 0.0;
        if (m_trafficPrimed && down >= m_trafficPrevDown && up >= m_trafficPrevUp) {
            const qint64 downDelta = down - m_trafficPrevDown;
            const qint64 upDelta = up - m_trafficPrevUp;
            const qint64 delta = downDelta + upDelta;
            m_sessionDownloadBytes += downDelta;
            m_sessionUploadBytes += upDelta;
            m_sessionTrafficBytes += delta;
            speed = static_cast<double>(delta);
        }
        m_trafficPrevDown = down;
        m_trafficPrevUp = up;
        m_trafficPrimed = true;
        m_currentSpeed = speed;
        m_speedHistory.append(speed);
        while (m_speedHistory.size() > 32)
            m_speedHistory.removeFirst();
        emit trafficChanged();
    });
}

bool Backend::writeFile(const QString &path, const QByteArray &data, bool privateFile) {
    QDir().mkpath(QFileInfo(path).absolutePath());
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly))
        return false;
    if (privateFile)
        file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    if (file.write(data) != data.size()) {
        file.cancelWriting();
        return false;
    }
    return file.commit();
}

QString Backend::resolveTunHost(const QString &host, bool allowPrivate) {
    const QString cleaned = host.trimmed();
    if (cleaned.isEmpty())
        return {};
    QHostAddress literal;
    if (literal.setAddress(cleaned))
        return {};
    const QString key = QString(allowPrivate ? "p:" : "g:") + cleaned.toLower();
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const auto cached = m_tunHostCache.constFind(key);
    if (cached != m_tunHostCache.constEnd() && now >= cached->second &&
        now - cached->second < 5 * 60 * 1000) {
        return cached->first;
    }
    const QHostInfo info = QHostInfo::fromName(cleaned);
    QStringList addresses;
    if (info.error() == QHostInfo::NoError) {
        for (const QHostAddress &address : info.addresses())
            addresses << address.toString();
    }
    const QString resolved = zb::usableResolvedAddress(addresses, allowPrivate);
    m_tunHostCache.insert(key, {resolved, now});
    return resolved;
}

bool Backend::writeEngineConfig() {
    zb::VpnOptions options;
    options.upstreamProxy = m_upstreamProxy;
    options.dnsProvider = m_dnsProvider;
    options.blockQuic = m_blockQuic;
    options.blockIpv6 = m_blockIpv6;
    options.bypassList = m_bypassList;
    options.tunMtu = m_tunMtu;
    options.tunStack = m_tunStack;
    options.tunStrictRoute = m_tunStrictRoute;
    options.connectTimeoutSec = m_connectTimeoutSec;
    options.logLevel = m_logLevel;
    if (m_mode == "tun") {
        // Pin the gateway to a real public address when the host resolver has
        // one. On many networks fixed-IP DoH bootstrap servers are blocked,
        // while the system resolver works; pinning keeps TLS SNI as the
        // original hostname and removes sing-box's dependency on that DoH.
        options.gatewayAddress =
            resolveTunHost(zb::proxyHost(m_country, m_session.isPremium()), false);
        const zb::UpstreamProxy upstream = zb::parseUpstreamProxy(m_upstreamProxy);
        if (upstream.configured && upstream.valid) {
            options.upstreamAddress = resolveTunHost(upstream.host, true);
            options.tunBypassProcessNames =
                zb::localListenProcessNames(upstream.host, upstream.port);
        }
    }
    const QJsonObject config = zb::buildSingBoxConfig(m_mode, m_session, m_country, m_activeProxyPort,
                                                       m_activeSocksPort, m_activeApiPort, m_apiSecret, options);
    const bool ok = writeFile(m_configPath, QJsonDocument(config).toJson(QJsonDocument::Indented), true);
    if (!ok)
        setError(tr("Could not write the sing-box config at %1.").arg(m_configPath));
    return ok;
}

bool Backend::pickPorts(int &httpPort, int &socksPort, int &apiPort) {
    auto freeOn = [](int port) {
        QTcpServer probe;
        if (!probe.listen(QHostAddress::LocalHost, static_cast<quint16>(port))) {
            probe.close();
            return false;
        }
        probe.close();
        return true;
    };
    auto near = [&](int preferred, int avoidA, int avoidB) {
        auto usable = [&](int port) {
            return port >= 1024 && port <= 65535 && port != avoidA && port != avoidB && freeOn(port);
        };
        for (int port = preferred; port <= preferred + 20 && port <= 65535; ++port)
            if (usable(port))
                return port;
        for (int port = preferred - 1; port >= 1024 && port >= preferred - 20; --port)
            if (usable(port))
                return port;
        return 0;
    };
    httpPort = 0;
    socksPort = 0;
    apiPort = 0;
    if (m_mode == "proxy") {
        httpPort = near(m_configuredPort, 0, 0);
        if (httpPort == 0)
            return false;
        socksPort = near(m_configuredSocksPort, httpPort, 0);
        if (socksPort == 0) {
            httpPort = 0;
            return false;
        }
    }
    // TUN mode does not publish loopback proxy listeners, but sing-box still
    // needs the Clash API on a free port distinct from any configured port.
    for (int attempt = 0; attempt < 20; ++attempt) {
        QTcpServer probe;
        if (!probe.listen(QHostAddress::LocalHost, 0))
            return false;
        const int candidate = probe.serverPort();
        probe.close();
        if (candidate != httpPort && candidate != socksPort) {
            apiPort = candidate;
            break;
        }
    }
    return apiPort > 0 && apiPort != httpPort && apiPort != socksPort;
}

void Backend::connectVpn() {
    if (!m_signedIn) {
        setError(tr("Register this device first."));
        return;
    }
    if (connected() || connecting())
        return;
    resolveSingBox();
    if (!m_singBoxAvailable) {
        setError(tr("sing-box was not found. Install sing-box 1.12 or newer, or set its path in Settings."));
        return;
    }
    const zb::UpstreamProxy upstream = zb::parseUpstreamProxy(m_upstreamProxy);
    if (upstream.configured && !upstream.valid) {
        setError(tr("The upstream VPN setting is not valid (%1). Fix it in Settings first.").arg(upstream.error));
        return;
    }
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (needsRefresh(m_session, now, 60000)) {
        setError(QString());
        m_connectAfterRefresh = true;
        setStatus("connecting", tr("Refreshing the session…"));
        refreshSession();
        return;
    }
    startEngine();
}

void Backend::startEngine() {
    if (connected() || connecting())
        return;
    if (!m_singBoxAvailable) {
        setError(tr("sing-box was not found. Install sing-box 1.12 or newer, or set its path in Settings."));
        return;
    }
    const zb::UpstreamProxy upstream = zb::parseUpstreamProxy(m_upstreamProxy);
    if (upstream.configured && !upstream.valid) {
        setError(tr("The upstream VPN setting is not valid (%1). Fix it in Settings first.").arg(upstream.error));
        setStatus("disconnected", tr("Not connected"));
        return;
    }
    setError(QString());
    m_reloadOnEngineReady = false;
    int httpPort = 0, socksPort = 0, apiPort = 0;
    if (!pickPorts(httpPort, socksPort, apiPort)) {
        setError(tr("No free local port is available. Choose other HTTP and SOCKS5 ports in Settings."));
        setStatus("disconnected", tr("Not connected"));
        return;
    }
    m_activeProxyPort = m_mode == "proxy" ? httpPort : 0;
    m_activeSocksPort = m_mode == "proxy" ? socksPort : 0;
    m_activeApiPort = apiPort;
    m_tunHostCache.clear();
    m_apiSecret.clear();
    const QString alphabet = QStringLiteral("0123456789abcdef");
    for (int i = 0; i < 32; ++i)
        m_apiSecret += alphabet.at(QRandomGenerator::global()->bounded(alphabet.size()));

    setStatus("connecting", tr("Connecting to %1…").arg(zb::countryName(m_country)));
    if (!writeEngineConfig()) {
        m_activeProxyPort = 0;
        m_activeSocksPort = 0;
        m_activeApiPort = 0;
        setStatus("disconnected", tr("Not connected"));
        return;
    }
    m_engine.start(m_singBoxPath, m_configPath, m_activeApiPort, m_apiSecret, m_mode == "tun", m_pidPath);
}

void Backend::onEngineRunning() {
    m_reconnectTimer.stop();
    m_reconnectAttempts = 0;
    m_bindRetries = 0;
    m_bindRetryPending = false;
    setError(QString());
    setStatus("connecting", tr("Connecting to %1…").arg(zb::countryName(m_country)));
    QTimer::singleShot(10000, this, [this] {
        if (m_connectionState == "connecting" && m_exitIp.isEmpty())
            setStatus("problem", tr("Connection problem"));
    });
    startTrafficMonitor();
    if (m_mode == "proxy" && m_useSystemProxy)
        enableSystemProxy();
    if (m_reloadOnEngineReady) {
        m_reloadOnEngineReady = false;
        m_engine.reload(m_configPath);
    }
    checkExitIp();
}

void Backend::onEngineFailed(const QString &error) {
    disableSystemProxy();
    stopTrafficMonitor();
    m_exitCheckSeq++;
    m_ipChecking = false;
    m_activeProxyPort = 0;
    m_activeSocksPort = 0;
    m_activeApiPort = 0;
    m_connectAfterRefresh = false;
    m_reloadOnEngineReady = false;
    m_exitIp.clear();
    m_exitCountry.clear();
    m_exitError.clear();
    m_exitLatencyMs = -1;
    // Another instance may have grabbed the configured loopback port between
    // our free-port probe and sing-box binding it. Try again with a fresh
    // probe instead of showing a misleading bind error.
    if (error.contains(QStringLiteral("address already in use"), Qt::CaseInsensitive) && m_bindRetries < 2) {
        ++m_bindRetries;
        m_bindRetryPending = true;
        setError(QString());
        setStatus("disconnected", tr("Retrying on a free local port…"));
        QTimer::singleShot(400, this, [this] {
            if (!m_bindRetryPending)
                return;
            m_bindRetryPending = false;
            if (m_signedIn && !connected() && !connecting())
                startEngine();
        });
        return;
    }
    setError(error);
    setStatus("disconnected", tr("Connection failed"));
    if (m_autoReconnect)
        scheduleAutoReconnect();
}

void Backend::onSystemProxyFailed(const QString &error) {
    setError(tr("Connected, but the system proxy could not be set: %1 Apps can use HTTP %2 or SOCKS5 %3 instead.")
                 .arg(error.isEmpty() ? QStringLiteral("Unknown error.") : error,
                      localProxyAddress(), localSocksAddress()));
}

void Backend::enableSystemProxy() {
    if (m_activeProxyPort <= 0 || m_activeSocksPort <= 0)
        return;
    QString error;
    if (SystemProxy::enable("127.0.0.1", m_activeProxyPort, m_activeSocksPort, &error)) {
        m_systemProxyApplied = true;
        QFile marker(m_systemProxyMarkerPath);
        if (marker.open(QIODevice::WriteOnly | QIODevice::Truncate))
            marker.write(QByteArray::number(m_activeProxyPort) + ' ' + QByteArray::number(m_activeSocksPort));
        return;
    }
    m_systemProxyApplied = false;
    if (m_useSystemProxy) {
        m_useSystemProxy = false;
        saveSettings();
        emit settingsChanged();
    }
    onSystemProxyFailed(error);
}

void Backend::disableSystemProxy() {
    if (m_systemProxyApplied) {
        QString ignored;
        SystemProxy::disable(&ignored);
        m_systemProxyApplied = false;
    }
    QFile::remove(m_systemProxyMarkerPath);
}

void Backend::disconnectVpn() {
    const bool wasActive = connected() || connecting() || m_engine.isRunning();
    m_reconnectTimer.stop();
    m_reconnectAttempts = 0;
    m_bindRetries = 0;
    m_bindRetryPending = false;
    disableSystemProxy();
    stopTrafficMonitor();
    m_connectAfterRefresh = false;
    m_reloadOnEngineReady = false;
    m_exitCheckSeq++;
    m_ipChecking = false;
    if (wasActive)
        m_engine.stop();
    m_activeProxyPort = 0;
    m_activeSocksPort = 0;
    m_activeApiPort = 0;
    m_exitIp.clear();
    m_exitCountry.clear();
    m_exitError.clear();
    m_exitLatencyMs = -1;
    setError(QString());
    setStatus("disconnected", tr("Not connected"));
}

void Backend::toggleConnection() {
    if (connected() || connecting()) {
        disconnectVpn();
    } else {
        m_reconnectTimer.stop();
        m_reconnectAttempts = 0;
        m_bindRetries = 0;
        connectVpn();
    }
}

void Backend::checkExitIp() {
    if (!m_signedIn)
        return;
    const quint64 seq = ++m_exitCheckSeq;
    m_ipChecking = true;
    m_exitError.clear();
    m_exitLatencyMs = -1;
    m_exitRetryLeft = 1;
    if (m_exitReply) {
        m_exitReply->disconnect(this);
        m_exitReply->abort();
        m_exitReply->deleteLater();
        m_exitReply = nullptr;
    }
    emit statusChanged();

    if (m_connectionState != "connected" && m_connectionState != "connecting") {
        m_ipChecking = false;
        emit statusChanged();
        return;
    }
    if (m_mode == "proxy") {
        if (m_activeProxyPort <= 0) {
            m_ipChecking = false;
            emit statusChanged();
            return;
        }
        m_exitNam->setProxy(QNetworkProxy(QNetworkProxy::HttpProxy, "127.0.0.1",
                                          static_cast<quint16>(m_activeProxyPort)));
    } else {
        m_exitNam->setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    }
    requestExitCheck(seq);
}

void Backend::requestExitCheck(quint64 seq) {
    if (seq != m_exitCheckSeq || (m_connectionState != "connected" && m_connectionState != "connecting"))
        return;
    // sing-box restarts its listeners when it reloads a config, which closes
    // any pooled proxy connections, so never reuse a connection here.
    m_exitNam->clearConnectionCache();
    QNetworkRequest request(QUrl(QStringLiteral("https://api.country.is/")));
    request.setRawHeader("Accept", "application/json");
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    request.setRawHeader("Connection", "close");
    m_exitCheckStartedMs = QDateTime::currentMSecsSinceEpoch();
    QNetworkReply *reply = m_exitNam->get(request);
    m_exitReply = reply;
    connect(reply, &QNetworkReply::finished, this, [this, reply, seq] {
        if (m_exitReply == reply)
            m_exitReply = nullptr;
        reply->deleteLater();
        if (seq != m_exitCheckSeq)
            return;
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        // Error/closed replies are no longer readable; readAll() would warn.
        const QByteArray body = reply->isOpen() ? reply->readAll() : QByteArray();
        const QJsonDocument document = QJsonDocument::fromJson(body);
        if (reply->error() != QNetworkReply::NoError || status < 200 || status >= 300 || !document.isObject()) {
            const bool transient =
                reply->error() == QNetworkReply::TimeoutError
                || reply->error() == QNetworkReply::OperationCanceledError
                || reply->error() == QNetworkReply::ConnectionRefusedError
                || reply->error() == QNetworkReply::RemoteHostClosedError
                || reply->error() == QNetworkReply::TemporaryNetworkFailureError
                || reply->error() == QNetworkReply::NetworkSessionFailedError
                || status == 502 || status == 503 || status == 504;
            if (transient && m_exitRetryLeft > 0 && (m_connectionState == "connected" || m_connectionState == "connecting")) {
                --m_exitRetryLeft;
                requestExitCheck(seq);
                return;
            }
            m_ipChecking = false;
            m_exitLatencyMs = -1;
            m_exitError = status > 0 ? tr("Exit check failed (HTTP %1).").arg(status)
                                     : tr("Exit check failed: %1").arg(reply->errorString());
            m_exitIp.clear();
            m_exitCountry.clear();
            emit statusChanged();
            return;
        }
        m_ipChecking = false;
        const QJsonObject object = document.object();
        m_exitIp = object.value("ip").toString();
        m_exitCountry = object.value("country").toString().toUpper();
        m_exitLatencyMs = m_exitCheckStartedMs > 0
                              ? static_cast<int>(QDateTime::currentMSecsSinceEpoch() - m_exitCheckStartedMs)
                              : -1;
        m_exitError.clear();
        if (m_exitIp.isEmpty()) {
            m_exitError = tr("Exit check returned no address.");
        } else {
            setError(QString());
            setStatus(m_exitIp.isEmpty() ? "connecting" : "connected",
                      tr("Connected through %1").arg(zb::countryName(m_country)));
        }
        emit statusChanged();
    });
}

// ---------------------------------------------------------------------------
// Helpers

void Backend::setBusy(bool busy, const QString &text) {
    if (m_busy == busy && m_busyText == text)
        return;
    m_busy = busy;
    m_busyText = text;
    emit busyChanged();
}

void Backend::setError(const QString &message) {
    const QString cleaned = zb::stripAnsi(message);
    if (m_errorMessage == cleaned)
        return;
    m_errorMessage = cleaned;
    emit statusChanged();
}

void Backend::setStatus(const QString &state, const QString &text) {
    if (m_connectionState == state && m_statusText == text)
        return;
    m_connectionState = state;
    m_statusText = text;
    emit statusChanged();
    if (state == "disconnected") {
        m_exitIp.clear();
        m_exitCountry.clear();
    }
}

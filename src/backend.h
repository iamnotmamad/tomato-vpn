#pragma once

#include <QHash>
#include <QJsonObject>
#include <QObject>
#include <QPair>
#include <QStringList>
#include <QTcpSocket>
#include <QTimer>
#include <QVariantMap>
#include <QPointer>

#include "apiclient.h"
#include "engine.h"
#include "updatemanager.h"
#include "zb.h"

class QNetworkAccessManager;
class QNetworkReply;

class Backend : public QObject {
    Q_OBJECT

    Q_PROPERTY(bool signedIn READ signedIn NOTIFY sessionChanged)
    Q_PROPERTY(QString plan READ plan NOTIFY sessionChanged)
    Q_PROPERTY(QString planLabel READ planLabel NOTIFY sessionChanged)
    Q_PROPERTY(QString accountEmail READ accountEmail NOTIFY sessionChanged)
    Q_PROPERTY(bool sessionLinked READ sessionLinked NOTIFY sessionChanged)
    Q_PROPERTY(QString deviceId READ deviceId NOTIFY sessionChanged)
    Q_PROPERTY(QString sessionLabel READ sessionLabel NOTIFY sessionChanged)
    Q_PROPERTY(QString sessionExpiryText READ sessionExpiryText NOTIFY sessionChanged)

    Q_PROPERTY(QString connectionState READ connectionState NOTIFY statusChanged)
    Q_PROPERTY(bool connected READ connected NOTIFY statusChanged)
    Q_PROPERTY(bool connecting READ connecting NOTIFY statusChanged)
    Q_PROPERTY(QString statusText READ statusText NOTIFY statusChanged)
    Q_PROPERTY(QString errorMessage READ errorMessage NOTIFY statusChanged)
    Q_PROPERTY(QString exitIp READ exitIp NOTIFY statusChanged)
    Q_PROPERTY(QString exitCountry READ exitCountry NOTIFY statusChanged)
    Q_PROPERTY(QString exitCountryName READ exitCountryName NOTIFY statusChanged)
    Q_PROPERTY(QString exitError READ exitError NOTIFY statusChanged)
    Q_PROPERTY(int exitLatencyMs READ exitLatencyMs NOTIFY statusChanged)
    Q_PROPERTY(bool ipChecking READ ipChecking NOTIFY statusChanged)
    Q_PROPERTY(QString localProxyAddress READ localProxyAddress NOTIFY statusChanged)
    Q_PROPERTY(QString localSocksAddress READ localSocksAddress NOTIFY statusChanged)
    Q_PROPERTY(int activeProxyPort READ activeProxyPort NOTIFY statusChanged)
    Q_PROPERTY(int activeSocksPort READ activeSocksPort NOTIFY statusChanged)
    Q_PROPERTY(QString engineLog READ engineLog NOTIFY logChanged)
    Q_PROPERTY(QString currentSpeedText READ currentSpeedText NOTIFY trafficChanged)
    Q_PROPERTY(QString sessionTrafficText READ sessionTrafficText NOTIFY trafficChanged)
    Q_PROPERTY(QString sessionDownloadText READ sessionDownloadText NOTIFY trafficChanged)
    Q_PROPERTY(QString sessionUploadText READ sessionUploadText NOTIFY trafficChanged)
    Q_PROPERTY(QVariantList speedHistory READ speedHistory NOTIFY trafficChanged)

    Q_PROPERTY(bool busy READ busy NOTIFY busyChanged)
    Q_PROPERTY(QString busyText READ busyText NOTIFY busyChanged)

    Q_PROPERTY(bool linkBusy READ linkBusy NOTIFY linkChanged)
    Q_PROPERTY(QString linkCode READ linkCode NOTIFY linkChanged)
    Q_PROPERTY(QString linkUrl READ linkUrl NOTIFY linkChanged)
    Q_PROPERTY(QString linkExpiryText READ linkExpiryText NOTIFY linkChanged)
    Q_PROPERTY(bool hasLink READ hasLink NOTIFY linkChanged)

    Q_PROPERTY(QString selectedCountry READ selectedCountry NOTIFY countriesChanged)
    Q_PROPERTY(QString selectedCountryName READ selectedCountryName NOTIFY countriesChanged)
    Q_PROPERTY(QString selectedCountryFlag READ selectedCountryFlag NOTIFY countriesChanged)
    Q_PROPERTY(QVariantList countries READ countries NOTIFY countriesChanged)
    Q_PROPERTY(QVariantList quickCountries READ quickCountries NOTIFY countriesChanged)
    Q_PROPERTY(bool countryPingRunning READ countryPingRunning NOTIFY countryPingsChanged)
    Q_PROPERTY(QVariantMap countryPings READ countryPings NOTIFY countryPingsChanged)
    Q_PROPERTY(bool appsLoading READ appsLoading NOTIFY appsChanged)
    Q_PROPERTY(QVariantList installedApps READ installedApps NOTIFY appsChanged)

    Q_PROPERTY(QString mode READ mode NOTIFY settingsChanged)
    Q_PROPERTY(QString connectionMethod READ connectionMethod NOTIFY settingsChanged)
    Q_PROPERTY(bool useSystemProxy READ useSystemProxy NOTIFY settingsChanged)
    Q_PROPERTY(int configuredProxyPort READ configuredProxyPort NOTIFY settingsChanged)
    Q_PROPERTY(int configuredSocksPort READ configuredSocksPort NOTIFY settingsChanged)
    Q_PROPERTY(QString singBoxPath READ singBoxPath NOTIFY settingsChanged)
    Q_PROPERTY(bool singBoxAvailable READ singBoxAvailable NOTIFY settingsChanged)
    Q_PROPERTY(QString singBoxStatus READ singBoxStatus NOTIFY settingsChanged)
    Q_PROPERTY(QString upstreamProxy READ upstreamProxy NOTIFY settingsChanged)
    Q_PROPERTY(bool upstreamProxyValid READ upstreamProxyValid NOTIFY settingsChanged)
    Q_PROPERTY(QString upstreamProxyStatus READ upstreamProxyStatus NOTIFY settingsChanged)
    Q_PROPERTY(QString upstreamProxySummary READ upstreamProxySummary NOTIFY settingsChanged)
    Q_PROPERTY(bool autoConnect READ autoConnect NOTIFY settingsChanged)
    Q_PROPERTY(bool blockQuic READ blockQuic NOTIFY settingsChanged)
    Q_PROPERTY(bool blockIpv6 READ blockIpv6 NOTIFY settingsChanged)
    Q_PROPERTY(QString dnsProvider READ dnsProvider NOTIFY settingsChanged)
    Q_PROPERTY(QString dnsProviderLabel READ dnsProviderLabel NOTIFY settingsChanged)
    Q_PROPERTY(QString bypassList READ bypassList NOTIFY settingsChanged)
    Q_PROPERTY(QString bypassStatus READ bypassStatus NOTIFY settingsChanged)
    Q_PROPERTY(int bypassRuleCount READ bypassRuleCount NOTIFY settingsChanged)
    Q_PROPERTY(QString accent READ accent NOTIFY settingsChanged)
    Q_PROPERTY(bool autoStart READ autoStart NOTIFY settingsChanged)
    Q_PROPERTY(bool autoReconnect READ autoReconnect NOTIFY settingsChanged)
    Q_PROPERTY(int tunMtu READ tunMtu NOTIFY settingsChanged)
    Q_PROPERTY(QString tunStack READ tunStack NOTIFY settingsChanged)
    Q_PROPERTY(bool tunStrictRoute READ tunStrictRoute NOTIFY settingsChanged)
    Q_PROPERTY(int connectTimeoutSec READ connectTimeoutSec NOTIFY settingsChanged)
    Q_PROPERTY(QString logLevel READ logLevel NOTIFY settingsChanged)
    Q_PROPERTY(bool showPremiumCountries READ showPremiumCountries NOTIFY settingsChanged)
    Q_PROPERTY(bool warpEnabled READ warpEnabled NOTIFY settingsChanged)
    Q_PROPERTY(bool warpAuto READ warpAuto NOTIFY settingsChanged)
    Q_PROPERTY(bool warpCaptcha READ warpCaptcha NOTIFY settingsChanged)
    Q_PROPERTY(QString perAppMode READ perAppMode NOTIFY settingsChanged)
    Q_PROPERTY(QStringList perAppPackages READ perAppPackages NOTIFY settingsChanged)
    Q_PROPERTY(bool humanCheckAvailable READ humanCheckAvailable CONSTANT)
    Q_PROPERTY(bool nativeHumanCheck READ nativeHumanCheck CONSTANT)
    Q_PROPERTY(QString humanCheckError READ humanCheckError NOTIFY humanCheckErrorChanged)

    Q_PROPERTY(QString updateStatus READ updateStatus NOTIFY updateChanged)
    Q_PROPERTY(QString updateStatusText READ updateStatusText NOTIFY updateChanged)
    Q_PROPERTY(QString updateCurrentVersion READ updateCurrentVersion CONSTANT)
    Q_PROPERTY(QString updateLatestVersion READ updateLatestVersion NOTIFY updateChanged)
    Q_PROPERTY(bool updateAvailable READ updateAvailable NOTIFY updateChanged)
    Q_PROPERTY(bool updateReady READ updateReady NOTIFY updateChanged)
    Q_PROPERTY(int updateProgress READ updateProgress NOTIFY updateChanged)


    Q_PROPERTY(bool suspended READ suspended NOTIFY deviceStatusChanged)
    Q_PROPERTY(QStringList busyCountries READ busyCountries NOTIFY deviceStatusChanged)
    Q_PROPERTY(QStringList slowCountries READ slowCountries NOTIFY deviceStatusChanged)
    Q_PROPERTY(QString deviceStatusSummary READ deviceStatusSummary NOTIFY deviceStatusChanged)

public:
    explicit Backend(const QString &dataDirectory = {}, QObject *parent = nullptr);
    ~Backend() override;

    bool signedIn() const { return m_signedIn; }
    QString plan() const { return m_session.plan; }
    QString planLabel() const { return m_session.isPremium() ? tr("Premium") : tr("Free"); }
    QString accountEmail() const { return m_session.accountEmail; }
    bool sessionLinked() const { return !m_session.accountEmail.isEmpty(); }
    QString deviceId() const { return m_session.deviceId; }
    QString sessionLabel() const { return m_session.label; }
    QString sessionExpiryText() const;

    QString connectionState() const { return m_connectionState; }
    bool connected() const { return m_connectionState == "connected"; }
    bool connecting() const { return m_connectionState == "connecting" || m_connectionState == "problem"; }
    QString statusText() const { return m_statusText; }
    QString errorMessage() const { return m_errorMessage; }
    QString exitIp() const { return m_exitIp; }
    QString exitCountry() const { return m_exitCountry; }
    QString exitCountryName() const;
    QString exitError() const { return m_exitError; }
    int exitLatencyMs() const { return m_exitLatencyMs; }
    bool ipChecking() const { return m_ipChecking; }
    QString localProxyAddress() const;
    QString localSocksAddress() const;
    int activeProxyPort() const { return m_activeProxyPort; }
    int activeSocksPort() const { return m_activeSocksPort; }
    QString engineLog() const { return m_engine.logTail(); }
    QString currentSpeedText() const;
    QString sessionTrafficText() const;
    QString sessionDownloadText() const;
    QString sessionUploadText() const;
    QVariantList speedHistory() const;

    bool busy() const { return m_busy; }
    QString busyText() const { return m_busyText; }

    bool linkBusy() const { return m_linkBusy; }
    QString linkCode() const { return m_linkCode; }
    QString linkUrl() const { return m_linkUrl; }
    QString linkExpiryText() const;
    bool hasLink() const { return !m_linkUrl.isEmpty(); }

    QString selectedCountry() const { return m_country; }
    QString selectedCountryName() const { return zb::countryName(m_country); }
    QString selectedCountryFlag() const { return zb::countryFlag(m_country); }
    QVariantList countries() const;
    QVariantList quickCountries() const;
    bool countryPingRunning() const { return m_pingRunning; }
    QVariantMap countryPings() const { return m_countryPings; }
    bool appsLoading() const { return m_appsLoading; }
    QVariantList installedApps() const { return m_installedApps; }

    QString mode() const { return m_mode; }
    QString connectionMethod() const;
    bool useSystemProxy() const { return m_useSystemProxy; }
    int configuredProxyPort() const { return m_configuredPort; }
    int configuredSocksPort() const { return m_configuredSocksPort; }
    QString singBoxPath() const { return m_singBoxPath; }
    bool singBoxAvailable() const { return m_singBoxAvailable; }
    QString singBoxStatus() const;
    QString upstreamProxy() const { return m_upstreamProxy; }
    bool upstreamProxyValid() const;
    QString upstreamProxyStatus() const;
    QString upstreamProxySummary() const;
    bool autoConnect() const { return m_autoConnect; }
    bool blockQuic() const { return m_blockQuic; }
    bool blockIpv6() const { return m_blockIpv6; }
    QString dnsProvider() const { return m_dnsProvider; }
    QString dnsProviderLabel() const;
    QString bypassList() const { return m_bypassList; }
    QString bypassStatus() const;
    int bypassRuleCount() const;
    QString accent() const { return m_accent; }
    bool autoStart() const { return m_autoStart; }
    bool autoReconnect() const { return m_autoReconnect; }
    int tunMtu() const { return m_tunMtu; }
    QString tunStack() const { return m_tunStack; }
    bool tunStrictRoute() const { return m_tunStrictRoute; }
    int connectTimeoutSec() const { return m_connectTimeoutSec; }
    QString logLevel() const { return m_logLevel; }
    bool showPremiumCountries() const { return m_showPremiumCountries; }
    bool warpEnabled() const { return m_warpEnabled; }
    bool warpAuto() const { return m_warpAuto; }
    bool warpCaptcha() const { return m_warpCaptcha; }
    QString perAppMode() const { return m_perAppMode; }
    QStringList perAppPackages() const { return m_perAppPackages; }
    bool humanCheckAvailable() const {
#if defined(ZONEBLADE_HAVE_WEBENGINE) || defined(ZONEBLADE_HAVE_WEBVIEW2)
        return true;
#else
        return false;
#endif
    }
    // Windows uses a native WebView2 window instead of the QML Qt WebEngine
    // popup, so the human check works in builds without Qt WebEngine.
    bool nativeHumanCheck() const {
#ifdef ZONEBLADE_HAVE_WEBVIEW2
        return true;
#else
        return false;
#endif
    }
    QString humanCheckError() const { return m_humanCheckError; }

    QString updateStatus() const { return m_updates.status(); }
    QString updateStatusText() const { return m_updates.statusText(); }
    QString updateCurrentVersion() const { return m_updates.currentVersion(); }
    QString updateLatestVersion() const { return m_updates.latestVersion(); }
    bool updateAvailable() const { return m_updates.available(); }
    bool updateReady() const { return m_updates.ready(); }
    int updateProgress() const { return m_updates.progress(); }

    bool suspended() const { return m_status.suspended; }
    QStringList busyCountries() const { return m_status.busyCountries; }
    QStringList slowCountries() const { return m_status.slowCountries; }
    QString deviceStatusSummary() const;

    Q_INVOKABLE void bootstrap();
    Q_INVOKABLE void registerWithPuzzle();
    Q_INVOKABLE void registerWithHumanToken(const QString &token);
    Q_INVOKABLE void startHumanCheck();
    Q_INVOKABLE void signOut();
    Q_INVOKABLE void refreshStatus();
    Q_INVOKABLE void connectVpn();
    Q_INVOKABLE void disconnectVpn();
    Q_INVOKABLE void toggleConnection();
    Q_INVOKABLE void setCountry(const QString &code);
    Q_INVOKABLE void setConnectionMethod(const QString &method);
    Q_INVOKABLE void setMode(const QString &newMode);
    Q_INVOKABLE void setUseSystemProxy(bool enabled);
    Q_INVOKABLE void setConfiguredProxyPort(int port);
    Q_INVOKABLE void setConfiguredSocksPort(int port);
    Q_INVOKABLE void setSingBoxPath(const QString &path);
    Q_INVOKABLE void setUpstreamProxy(const QString &url);
    Q_INVOKABLE void setAutoConnect(bool enabled);
    Q_INVOKABLE void setBlockQuic(bool enabled);
    Q_INVOKABLE void setBlockIpv6(bool enabled);
    Q_INVOKABLE void setDnsProvider(const QString &provider);
    Q_INVOKABLE void setBypassList(const QString &rules);
    Q_INVOKABLE void setAccent(const QString &accent);
    Q_INVOKABLE void setAutoStart(bool enabled);
    Q_INVOKABLE void setAutoReconnect(bool enabled);
    Q_INVOKABLE void setTunMtu(int mtu);
    Q_INVOKABLE void setTunStack(const QString &stack);
    Q_INVOKABLE void setTunStrictRoute(bool enabled);
    Q_INVOKABLE void setConnectTimeoutSec(int seconds);
    Q_INVOKABLE void setLogLevel(const QString &level);
    Q_INVOKABLE void setShowPremiumCountries(bool enabled);
    Q_INVOKABLE void setWarpEnabled(bool enabled);
    Q_INVOKABLE void setWarpAuto(bool enabled);
    Q_INVOKABLE void setWarpCaptcha(bool enabled);
    Q_INVOKABLE void setPerAppMode(const QString &mode);
    Q_INVOKABLE void setPerAppPackages(const QStringList &packages);
    Q_INVOKABLE void refreshInstalledApps();
    Q_INVOKABLE void startCountryPingTest();
    Q_INVOKABLE void stopCountryPingTest();
    Q_INVOKABLE void resetTrafficStats();
    Q_INVOKABLE void resetSettings();
    Q_INVOKABLE void clearEngineLog();
    Q_INVOKABLE void requestLinkCode();
    Q_INVOKABLE void refreshLinkExpiry();
    Q_INVOKABLE void openLinkUrl();
    Q_INVOKABLE void openUrl(const QString &url);
    Q_INVOKABLE void copyText(const QString &text);
    Q_INVOKABLE void checkExitIp();
    Q_INVOKABLE QString flagUrl(const QString &code) const;
    Q_INVOKABLE void setProxyPortIfDisconnected(int port);
    Q_INVOKABLE void cancelHumanCheck();
    Q_INVOKABLE void checkForUpdates(bool silent = false) { m_updates.checkForUpdates(silent); }
    Q_INVOKABLE void downloadUpdate() { m_updates.downloadUpdate(); }
    Q_INVOKABLE bool applyUpdate() { return m_updates.applyUpdate(); }
    Q_INVOKABLE void setUpdateDownloadDirectory(const QString &directory) { m_updates.setDownloadDirectory(directory); }

signals:
    void sessionChanged();
    void statusChanged();
    void busyChanged();
    void linkChanged();
    void countriesChanged();
    void countryPingsChanged();
    void appsChanged();
    void settingsChanged();
    void deviceStatusChanged();
    void logChanged();
    void trafficChanged();
    void humanCheckRequested();
    void humanCheckFailed();
    void humanCheckErrorChanged();
    void updateChanged();

private:
    void loadSettings();
    void saveSettings();
    void applyFeatureChange(bool reloadEngine);
    void applyAutoStart();
    void scheduleAutoReconnect();
    void ensureCountryAllowed();
    void resolveSingBox();
    QString resolveTunHost(const QString &host, bool allowPrivate);
    void loadSession();
    void persistSession();
    void applySession(const zb::Session &session, bool persist);
    void handleSessionLost(const QString &message);
    void setBusy(bool busy, const QString &text = {});
    void setError(const QString &message);
    void setStatus(const QString &state, const QString &text);
    void refreshSession();
    void onTokenTick();
    void onApiPuzzle(const QString &challenge, int bits);
    void onApiSession(const QJsonObject &object);
    void onApiCurrent(const QJsonObject &object);
    void onApiLinkCode(const QString &code, const QString &url, const QString &expiresAt);
    void onApiFailed(const QString &operation, const QString &message, int status, const QString &title);
    void onApiRefreshSignedOut();
    void onApiRefreshSuspended();
    void onApiUnauthorized();
    void startEngine();
    bool writeEngineConfig();
    bool writeFile(const QString &path, const QByteArray &data, bool privateFile);
    bool pickPorts(int &httpPort, int &socksPort, int &apiPort);
    void startTrafficMonitor();
    void stopTrafficMonitor();
    void pollTraffic();
    void applyEngineConfig();
    void onEngineRunning();
    void onEngineFailed(const QString &error);
    void onSystemProxyFailed(const QString &error);
    void enableSystemProxy();
    void disableSystemProxy();
    void requestExitCheck(quint64 seq);
    QString registrationLabel() const;
    void loadAppsCache();
    void setInstalledApps(const QVariantList &apps);
    void pumpPingQueue();
    void finishPingSocket(QTcpSocket *socket, const QString &code, qint64 startedMs, bool ok);
    void clearPingState();

    QString m_dataDir;
    QString m_sessionPath;
    QString m_settingsPath;
    QString m_systemProxyMarkerPath;

    ApiClient m_api;
    Engine m_engine;
    UpdateManager m_updates;
    QNetworkAccessManager *m_exitNam = nullptr;
    QNetworkReply *m_exitReply = nullptr;
    QNetworkAccessManager *m_trafficNam = nullptr;
    QNetworkReply *m_trafficReply = nullptr;
    QTimer m_tokenTimer;
    QTimer m_statusTimer;
    QTimer m_trafficTimer;
    QTimer m_reconnectTimer;
    QHash<QTcpSocket *, QString> m_pingSockets;
    QStringList m_pingQueue;
    QVariantMap m_countryPings;
    bool m_pingRunning = false;
    bool m_appsLoading = false;
    bool m_appsScanStarted = false;
    QVariantList m_installedApps;

    zb::Session m_session;
    zb::DeviceStatus m_status;
    bool m_signedIn = false;
    bool m_registering = false;
    bool m_refreshing = false;
    bool m_connectAfterRefresh = false;
    bool m_reloadOnEngineReady = false;
    bool m_statusRefreshPending = false;
    bool m_retriedLink = false;

    QString m_country = "GB";
    QString m_mode = "proxy";
    int m_configuredPort = 17890;
    int m_configuredSocksPort = 17891;
    bool m_useSystemProxy = false;
    QString m_configuredSingBox;
    QString m_upstreamProxy;
    bool m_autoConnect = false;
    bool m_blockQuic = false;
    bool m_blockIpv6 = false;
    QString m_dnsProvider = "cloudflare";
    QString m_bypassList;
    QString m_accent = "red";
    bool m_autoStart = false;
    bool m_autoReconnect = false;
    int m_tunMtu = 1500;
    QString m_tunStack = "gvisor";
    bool m_tunStrictRoute = true;
    int m_connectTimeoutSec = 20;
    QString m_logLevel = "warn";
    bool m_showPremiumCountries = false;
    bool m_warpEnabled = false;
    bool m_warpAuto = false;
    bool m_warpCaptcha = false;
    QString m_perAppMode = "off";
    QStringList m_perAppPackages;
    QString m_singBoxPath;
    bool m_singBoxAvailable = false;
    int m_reconnectAttempts = 0;
    int m_bindRetries = 0;
    bool m_bindRetryPending = false;

    QString m_connectionState = "disconnected";
    QString m_statusText;
    QString m_errorMessage;
    QString m_busyText;
    bool m_busy = false;
    bool m_booted = false;
    bool m_systemProxyApplied = false;
    bool m_humanCheckRunning = false;
    QString m_humanCheckError;

    int m_activeProxyPort = 0;
    int m_activeSocksPort = 0;
    int m_activeApiPort = 0;
    QString m_apiSecret;
    QString m_configPath;
    QString m_pidPath;
    QHash<QString, QPair<QString, qint64>> m_tunHostCache;

    qint64 m_trafficPrevDown = 0;
    qint64 m_trafficPrevUp = 0;
    qint64 m_sessionTrafficBytes = 0;
    qint64 m_sessionDownloadBytes = 0;
    qint64 m_sessionUploadBytes = 0;
    bool m_trafficPrimed = false;
    double m_currentSpeed = 0.0;
    QList<double> m_speedHistory;

    QString m_exitIp;
    QString m_exitCountry;
    QString m_exitError;
    int m_exitLatencyMs = -1;
    qint64 m_exitCheckStartedMs = 0;
    bool m_ipChecking = false;
    int m_exitRetryLeft = 0;
    quint64 m_exitCheckSeq = 0;

    bool m_linkBusy = false;
    QString m_linkCode;
    QString m_linkUrl;
    QString m_linkExpiresAt;
};

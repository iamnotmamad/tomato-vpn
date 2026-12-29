#pragma once

#include <QJsonArray>
#include <QNetworkAccessManager>
#include <QObject>
#include <QPointer>
#include <QString>

class QFile;
class QNetworkReply;

// Checks GitHub Releases on launch, downloads the matching package for the
// newest release and applies it when the user asks to restart.
class UpdateManager : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString status READ status NOTIFY changed)
    Q_PROPERTY(QString statusText READ statusText NOTIFY changed)
    Q_PROPERTY(QString currentVersion READ currentVersion CONSTANT)
    Q_PROPERTY(QString latestVersion READ latestVersion NOTIFY changed)
    Q_PROPERTY(bool available READ available NOTIFY changed)
    Q_PROPERTY(bool ready READ ready NOTIFY changed)
    Q_PROPERTY(int progress READ progress NOTIFY changed)
    Q_PROPERTY(QString error READ error NOTIFY changed)

public:
    explicit UpdateManager(QObject *parent = nullptr);

    QString status() const { return m_status; }
    QString statusText() const;
    QString currentVersion() const;
    QString latestVersion() const { return m_latestVersion; }
    bool available() const { return m_available; }
    bool ready() const { return m_status == "ready"; }
    int progress() const { return m_progress; }
    QString error() const { return m_error; }

    void setDownloadDirectory(const QString &directory) { m_downloadDir = directory; }

    // Route update checks and downloads through the same optional upstream
    // VPN/proxy that ApiClient uses, falling back to a direct connection.
    void setUpstreamProxy(const QString &raw);

    Q_INVOKABLE void checkForUpdates(bool silent = false);
    Q_INVOKABLE void downloadUpdate();
    Q_INVOKABLE bool applyUpdate();

    // Exposed for tests and the CLI without touching the network.
    static bool isNewerVersion(const QString &candidate, const QString &current);
    static QString selectAssetName(const QJsonArray &assets, const QString &platform = {});

signals:
    void changed();

private:
    void setStatus(const QString &status, const QString &error = {});
    void fail(const QString &message);
    void startCheckRequest(bool silent, bool viaUpstream);
    void finishCheck(QNetworkReply *reply, bool silent, bool viaUpstream);
    void startReleaseLookup(bool silent, bool viaUpstream);
    void finishReleaseLookup(QNetworkReply *reply, bool silent, bool viaUpstream);
    void startChecksumsRequest(const QString &tag, bool silent, bool viaUpstream);
    void finishChecksumsRequest(QNetworkReply *reply, const QString &tag, bool silent, bool viaUpstream);
    void finishAvailableRelease();
    void startDownload(bool viaUpstream);
    void handleDownloadHeaders(QNetworkReply *reply);
    void finishDownload(QNetworkReply *reply, bool viaUpstream);
    void cancelDownload();
    void resetDownloadState();
    QString downloadDirectory() const;
    QString partPath() const;
    static QString platformKey();
    QString installedInstaller() const;

    QNetworkAccessManager m_manager;
    QNetworkAccessManager m_upstreamManager;
    bool m_useUpstream = false;
    QPointer<QNetworkReply> m_checkReply;
    QPointer<QNetworkReply> m_downloadReply;
    QFile *m_downloadFile = nullptr;
    QString m_downloadDir;
    QString m_status = "idle";
    QString m_latestVersion;
    QString m_assetName;
    QString m_assetUrl;
    QString m_assetDigest;
    QString m_downloadPath;
    QString m_error;
    qint64 m_assetSize = 0;
    qint64 m_downloaded = 0;
    qint64 m_downloadTotal = 0;
    qint64 m_progressEmitBytes = 0;
    bool m_downloadRangeRequested = false;
    bool m_downloadHeadersChecked = false;
    int m_downloadStatus = 0;
    int m_progress = 0;
    bool m_available = false;
};

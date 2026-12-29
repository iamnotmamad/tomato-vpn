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
    void finishCheck(QNetworkReply *reply, bool silent);
    void finishDownload(QNetworkReply *reply);
    void cancelDownload();
    QString downloadDirectory() const;
    static QString platformKey();
    QString installedInstaller() const;

    QNetworkAccessManager m_manager;
    QPointer<QNetworkReply> m_checkReply;
    QPointer<QNetworkReply> m_downloadReply;
    QFile *m_downloadFile = nullptr;
    QString m_downloadDir;
    QString m_status = "idle";
    QString m_latestVersion;
    QString m_assetName;
    QString m_assetUrl;
    QString m_downloadPath;
    QString m_error;
    int m_progress = 0;
    bool m_available = false;
};

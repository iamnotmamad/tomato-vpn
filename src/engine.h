#pragma once

#include <QList>
#include <QNetworkAccessManager>
#include <QObject>
#include <QProcess>
#include <QTimer>

// Runs sing-box with a generated config, uses its Clash API to check that it
// is ready, and reloads config changes (SIGHUP, or a config watcher in the
// elevated TUN helper). Elevation is used for TUN mode.
class Engine : public QObject {
    Q_OBJECT

public:
    explicit Engine(QObject *parent = nullptr);
    ~Engine() override;

    static QString findBinary();

    bool start(const QString &binary, const QString &configPath, int apiPort, const QString &apiSecret,
               bool elevated, const QString &pidFile);
    void stop();
    void reload(const QString &configPath);

    bool isRunning() const { return m_running; }
    bool isElevated() const { return m_elevated; }
    int apiPort() const { return m_apiPort; }
    QString logTail() const;
    void clearLog();
    QString lastError() const { return m_lastError; }

signals:
    void running();
    void stopped();
    void failed(const QString &error);
    void logChanged();
    void reloadFinished(bool ok, const QString &error);

private:
    void probe();
    void probeReload();
    void appendLog(const QByteArray &data);
    void onProcessFinished(int exitCode, QProcess::ExitStatus status);
    void failOnce(const QString &error);

    QProcess *m_process = nullptr;
    QList<QProcess *> m_retiring;
    QNetworkAccessManager m_probeNam;
    QTimer m_probeTimer;
    QTimer m_probeTimeout;
    QTimer m_reloadTimer;
    qint64 m_reloadDeadline = 0;
    int m_reloadSeq = 0;
    bool m_probeBusy = false;
    bool m_reloading = false;
    bool m_reloadProbeBusy = false;
    bool m_running = false;
    bool m_stopping = false;
    bool m_failed = false;
    bool m_elevated = false;
    int m_apiPort = 0;
    QString m_binary;
    QString m_apiSecret;
    QString m_configPath;
    QString m_pidFile;
    QString m_log;
    QString m_lastError;
};

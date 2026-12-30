#pragma once

#include <QObject>
#include <QString>

class Backend;
class QLocalServer;

QString controlServerName();
QString queryControlServer(const QString &command, int timeoutMs = 3000);
int runCli(int argc, char **argv);

// Small local socket (named pipe on Windows) that lets the `tomato` CLI talk
// to the running window: connect, disconnect, status, country, show, quit.
class ControlServer : public QObject {
    Q_OBJECT

public:
    explicit ControlServer(Backend *backend, QObject *parent = nullptr);
    bool listen(bool *alreadyRunning = nullptr);

signals:
    void showRequested();
    void quitRequested();

private:
    QByteArray handleCommand(const QString &line);
    Backend *m_backend;
    QLocalServer *m_server = nullptr;
};

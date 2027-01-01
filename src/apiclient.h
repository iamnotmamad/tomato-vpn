#pragma once

#include <QJsonObject>
#include <QNetworkAccessManager>
#include <QObject>

// Minimal asynchronous client for the Tomato VPN device API.
class ApiClient : public QObject {
    Q_OBJECT

public:
    explicit ApiClient(QObject *parent = nullptr);

    // Defaults to the public Tomato VPN API; tests point it at a local stub.
    void setBaseUrl(const QString &baseUrl) { m_baseUrl = baseUrl; }

    // Route API requests through the configured upstream VPN/proxy when one is
    // available, since the API itself may be unreachable directly.
    void setUpstreamProxy(const QString &raw);

    void fetchPuzzle();
    void registerDevice(const QString &label, const QString &humanToken);
    void refresh(const QString &refreshToken);
    void fetchCurrent(const QString &accessToken);
    void requestLinkCode(const QString &accessToken);
    void signOut(const QString &accessToken);

signals:
    void puzzleReceived(const QString &challenge, int bits);
    void sessionReceived(const QJsonObject &session);
    void currentReceived(const QJsonObject &current);
    void linkCodeReceived(const QString &code, const QString &url, const QString &expiresAt);
    void refreshSignedOut();
    void refreshSuspended();
    void unauthorized();
    void signedOutDone();
    void failed(const QString &operation, const QString &message, int status, const QString &title);

private:
    QNetworkReply *send(const QByteArray &verb, const QString &path, const QJsonObject &body,
                        const QString &bearer, const QString &operation);
    QNetworkReply *dispatch(const QByteArray &verb, const QString &path, const QJsonObject &body,
                            const QString &bearer, const QString &operation, bool viaUpstream,
                            int captchaRoute = 0);

    QNetworkAccessManager m_manager;
    QNetworkAccessManager m_upstreamManager;
    QString m_baseUrl;
    bool m_useUpstream = false;
};

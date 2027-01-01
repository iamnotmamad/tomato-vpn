#include "apiclient.h"

#include <QJsonDocument>
#include <QNetworkProxy>
#include <QNetworkReply>
#include <QDebug>
#include <QNetworkRequest>
#include <QTimer>
#include <QUrl>

#include "zb.h"

ApiClient::ApiClient(QObject *parent) : QObject(parent), m_baseUrl(QString::fromLatin1(zb::ApiBase)) {
    // API calls must not be captured by a system proxy the app itself turns on.
    m_manager.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_manager.setTransferTimeout(20000);
    m_upstreamManager.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_upstreamManager.setTransferTimeout(20000);
}

void ApiClient::setUpstreamProxy(const QString &raw) {
    m_useUpstream = false;
    m_upstreamManager.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    const zb::UpstreamProxy upstream = zb::parseUpstreamProxy(raw);
    if (!upstream.configured || !upstream.valid)
        return;
    QNetworkProxy::ProxyType type;
    if (upstream.scheme == "socks5")
        type = QNetworkProxy::Socks5Proxy;
    else if (upstream.scheme == "http")
        type = QNetworkProxy::HttpProxy;
    else
        return;
    m_upstreamManager.setProxy(QNetworkProxy(type, upstream.host, static_cast<quint16>(upstream.port),
                                             upstream.username, upstream.password));
    m_useUpstream = true;
}

QNetworkReply *ApiClient::send(const QByteArray &verb, const QString &path, const QJsonObject &body,
                               const QString &bearer, const QString &operation) {
    return dispatch(verb, path, body, bearer, operation, m_useUpstream);
}

namespace {
// Captcha route chain for unstable networks, evidence order. WARP/MASQUE
// failed on Taha's network and the bootstrap relay is not deployed, so
// neither is claimed as an active route here.
QString captchaRouteName(int route, bool viaUpstream, bool upstreamConfigured = false) {
    switch (route) {
    case 0: return viaUpstream ? QStringLiteral("پروکسی بالادستی کاربر") : QStringLiteral("مستقیم");
    case 1: return upstreamConfigured ? QStringLiteral("مستقیم") : QStringLiteral("مستقیم با اتصال تازه");
    case 2: return QStringLiteral("SNI حروف‌قاطی");
    default: return QStringLiteral("مستقیم با اتصال تازه");
    }
}
bool isCaptchaOperation(const QString &operation) {
    return operation == "puzzle" || operation == "register";
}
} // namespace

QNetworkReply *ApiClient::dispatch(const QByteArray &verb, const QString &path, const QJsonObject &body,
                                   const QString &bearer, const QString &operation, bool viaUpstream,
                                   int captchaRoute) {
    QString baseUrl = m_baseUrl;
    if (isCaptchaOperation(operation) && captchaRoute == 2) {
        baseUrl.replace(QStringLiteral("api.zoneblade.com"), QStringLiteral("Api.ZoneBlade.Com"));
    }
    if (isCaptchaOperation(operation)) {
        qInfo().noquote() << QStringLiteral("در حال استفاده از راه %1 برای وصل شدن به سرویس کپچا")
                                 .arg(captchaRouteName(captchaRoute, viaUpstream, m_useUpstream));
    }
    QNetworkRequest request(QUrl(baseUrl + path));
    if (isCaptchaOperation(operation) && captchaRoute >= 1)
        request.setRawHeader("Connection", "close");
    request.setRawHeader("Accept", "application/json");
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    if (!bearer.isEmpty())
        request.setRawHeader("Authorization", "Bearer " + bearer.toLatin1());
    QByteArray payload;
    if (!body.isEmpty() || verb == "POST" || verb == "PUT") {
        request.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
        payload = QJsonDocument(body).toJson(QJsonDocument::Compact);
    }

    QNetworkAccessManager *manager = viaUpstream ? &m_upstreamManager : &m_manager;
    QNetworkReply *reply = nullptr;
    if (verb == "GET")
        reply = manager->get(request);
    else if (verb == "POST")
        reply = manager->post(request, payload);
    else if (verb == "PUT")
        reply = manager->put(request, payload);
    else
        reply = manager->sendCustomRequest(request, verb, payload);
    reply->setProperty("operation", operation);
    connect(reply, &QNetworkReply::finished, this,
            [this, reply, viaUpstream, verb, path, body, bearer, operation, captchaRoute] {
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const bool replyFailed = reply->error() != QNetworkReply::NoError;
        const bool captcha = isCaptchaOperation(operation);
        if (captcha && !replyFailed && status >= 200 && status < 300) {
            qInfo().noquote() << QStringLiteral("نتیجه راه %1 برای سرویس کپچا: موفق")
                                     .arg(captchaRouteName(captchaRoute, viaUpstream, m_useUpstream));
        }
        // Walk the captcha route chain on network failure / 5xx. 403/429 is
        // a rate limit: stop so the human check opens instead of hammering.
        if (captcha && status != 403 && status != 429 && captchaRoute < 2 &&
            (status == 0 || status >= 500) && replyFailed) {
            qInfo().noquote()
                << QStringLiteral("نتیجه راه %1 برای سرویس کپچا: %2")
                       .arg(captchaRouteName(captchaRoute, viaUpstream, m_useUpstream),
                            status == 0 ? QStringLiteral("خطای شبکه/تایم‌اوت")
                                        : QStringLiteral("خطای HTTP %1").arg(status));
            (viaUpstream ? m_upstreamManager : m_manager).clearConnectionCache();
            reply->deleteLater();
            const int nextRoute = captchaRoute + 1;
            const bool nextUpstream = nextRoute == 1 && viaUpstream ? false : viaUpstream;
            QTimer::singleShot(1000 * nextRoute, this,
                               [this, verb, path, body, bearer, operation, nextUpstream, nextRoute] {
                                   dispatch(verb, path, body, bearer, operation, nextUpstream,
                                            nextRoute);
                               });
            return;
        }
        if (captcha && replyFailed) {
            qInfo().noquote()
                << QStringLiteral("نتیجه راه %1 برای سرویس کپچا: %2")
                       .arg(captchaRouteName(captchaRoute, viaUpstream, m_useUpstream),
                            status > 0 ? QStringLiteral("خطای HTTP %1").arg(status)
                                       : QStringLiteral("خطای شبکه/تایم‌اوت"));
        }
        if (!captcha && viaUpstream && replyFailed && status == 0) {
            const QNetworkReply::NetworkError error = reply->error();
            const bool retryDirect =
                error == QNetworkReply::ConnectionRefusedError ||
                error == QNetworkReply::ProxyConnectionRefusedError ||
                error == QNetworkReply::ProxyConnectionClosedError ||
                error == QNetworkReply::ProxyNotFoundError ||
                error == QNetworkReply::ProxyTimeoutError ||
                error == QNetworkReply::ProxyAuthenticationRequiredError;
            if (retryDirect) {
                m_upstreamManager.clearConnectionCache();
                reply->deleteLater();
                dispatch(verb, path, body, bearer, operation, false);
                return;
            }
        }
        reply->deleteLater();
        // Aborted/timed-out replies are no longer readable; readAll() would warn.
        const QByteArray data = reply->isOpen() ? reply->readAll() : QByteArray();
        if (replyFailed) {
            // Drop a dead pooled socket so the next retry dials a fresh
            // connection instead of reusing the one that just timed out.
            (viaUpstream ? m_upstreamManager : m_manager).clearConnectionCache();
        }
        const QJsonDocument document = QJsonDocument::fromJson(data);
        const QJsonObject object = document.isObject() ? document.object() : QJsonObject();

        auto fail = [&](const QString &fallback) {
            QString message = object.value("detail").toString();
            const QString title = object.value("title").toString();
            if (message.isEmpty())
                message = title;
            if (message.isEmpty() && status > 0)
                message = QStringLiteral("HTTP %1").arg(status);
            if (message.isEmpty())
                message = reply->errorString().isEmpty() ? fallback : reply->errorString();
            emit failed(operation, message, status, title);
        };

        if (operation == "puzzle") {
            if (status >= 200 && status < 300 && object.contains("challenge") && object.contains("bits")) {
                emit puzzleReceived(object.value("challenge").toString(), object.value("bits").toInt());
            } else {
                fail(tr("Could not get a challenge"));
            }
        } else if (operation == "register") {
            if (status >= 200 && status < 300 && !object.value("accessToken").toString().isEmpty()) {
                emit sessionReceived(object);
            } else {
                fail(tr("Registration failed"));
            }
        } else if (operation == "refresh") {
            if (status == 401)
                emit refreshSignedOut();
            else if (status == 403)
                emit refreshSuspended();
            else if (status >= 200 && status < 300 && !object.value("accessToken").toString().isEmpty())
                emit sessionReceived(object);
            else
                fail(tr("Could not refresh the session"));
        } else if (operation == "current") {
            if (status == 401)
                emit unauthorized();
            else if (status >= 200 && status < 300 && object.contains("deviceId"))
                emit currentReceived(object);
            else
                fail(tr("Could not check this device"));
        } else if (operation == "link-code") {
            if (status == 401)
                emit unauthorized();
            else if (status >= 200 && status < 300 && object.contains("signInUrl"))
                emit linkCodeReceived(object.value("code").toString(), object.value("signInUrl").toString(),
                                      object.value("expiresAt").toString());
            else
                fail(tr("Could not start sign-in"));
        } else if (operation == "sign-out") {
            emit signedOutDone();
        } else {
            fail(tr("Request failed"));
        }
    });
    return reply;
}

void ApiClient::fetchPuzzle() {
    send("POST", "/api/v1/devices/puzzle", QJsonObject{}, {}, "puzzle");
}

void ApiClient::registerDevice(const QString &label, const QString &humanToken) {
    send("POST", "/api/v1/devices", QJsonObject{{"label", label}, {"humanToken", humanToken}}, {}, "register");
}

void ApiClient::refresh(const QString &refreshToken) {
    send("POST", "/api/v1/devices/refresh", QJsonObject{{"refreshToken", refreshToken}}, {}, "refresh");
}

void ApiClient::fetchCurrent(const QString &accessToken) {
    send("GET", "/api/v1/devices/current", {}, accessToken, "current");
}

void ApiClient::requestLinkCode(const QString &accessToken) {
    send("POST", "/api/v1/devices/current/link-code", QJsonObject{}, accessToken, "link-code");
}

void ApiClient::signOut(const QString &accessToken) {
    send("POST", "/api/v1/devices/current/sign-out", QJsonObject{}, accessToken, "sign-out");
}

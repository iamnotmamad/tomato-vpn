#include "updatemanager.h"

#include <QCryptographicHash>
#include <QCoreApplication>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkProxy>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QProcess>
#include <QRegularExpression>
#include <QSaveFile>
#include <QStandardPaths>
#include <QTimer>
#include <QUrl>

#include "zb.h"

namespace {

QString cleanVersion(const QString &raw) {
    QString version = raw.trimmed();
    if (version.startsWith('v') || version.startsWith('V'))
        version.remove(0, 1);
    return version;
}

QList<int> versionParts(const QString &raw) {
    QList<int> parts;
    const QString version = cleanVersion(raw);
    for (const QString &piece : version.split('.', Qt::SkipEmptyParts)) {
        int end = 0;
        while (end < piece.size() && piece.at(end).isDigit())
            ++end;
        if (end == 0)
            break;
        parts.append(piece.left(end).toInt());
    }
    return parts;
}

QString repoSlug() {
    return qEnvironmentVariable("TOMATO_GITHUB_REPO", QStringLiteral("iamnotmamad/tomato-vpn"));
}

bool retryDirectAfterProxyError(QNetworkReply::NetworkError error) {
    switch (error) {
    case QNetworkReply::ConnectionRefusedError:
    case QNetworkReply::HostNotFoundError:
    case QNetworkReply::TimeoutError:
    case QNetworkReply::ProxyConnectionRefusedError:
    case QNetworkReply::ProxyConnectionClosedError:
    case QNetworkReply::ProxyNotFoundError:
    case QNetworkReply::ProxyTimeoutError:
    case QNetworkReply::ProxyAuthenticationRequiredError:
        return true;
    default:
        return false;
    }
}

QString humanSize(qint64 bytes) {
    if (bytes < 1024 * 1024)
        return QStringLiteral("%1 KB").arg(qMax<qint64>(0, bytes) / 1024);
    return QStringLiteral("%1 MB").arg(static_cast<double>(bytes) / (1024.0 * 1024.0), 0, 'f', 1);
}

QString sha256File(const QString &path) {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return {};
    QCryptographicHash hash(QCryptographicHash::Sha256);
    if (!hash.addData(&file))
        return {};
    return QString::fromLatin1(hash.result().toHex());
}

bool packageMatches(const QString &path, qint64 expectedSize, const QString &digest) {
    const QFileInfo info(path);
    if (!info.isFile() || info.size() <= 0)
        return false;
    if (expectedSize > 0 && info.size() != expectedSize)
        return false;
    if (!digest.isEmpty()) {
        const QString expected = digest.startsWith("sha256:") ? digest.mid(7) : digest;
        if (expected.size() == 64) {
            const QString actual = sha256File(path);
            if (actual.isEmpty() || actual.compare(expected, Qt::CaseInsensitive) != 0)
                return false;
        }
    }
    return true;
}

} // namespace

UpdateManager::UpdateManager(QObject *parent) : QObject(parent) {
    for (QNetworkAccessManager *manager : {&m_manager, &m_upstreamManager}) {
        manager->setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
        manager->setRedirectPolicy(QNetworkRequest::NoLessSafeRedirectPolicy);
    }
}

void UpdateManager::setUpstreamProxy(const QString &raw) {
    m_useUpstream = false;
    m_upstreamManager.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_upstreamManager.clearConnectionCache();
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

QString UpdateManager::currentVersion() const {
    return QStringLiteral(ZONEBLADE_VERSION);
}

QString UpdateManager::downloadDirectory() const {
    if (!m_downloadDir.isEmpty())
        return m_downloadDir;
    QString root = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    if (root.isEmpty())
        root = QDir::homePath() + "/.local/share/zoneblade";
    return root + "/updates";
}

QString UpdateManager::partPath() const {
    return QDir(downloadDirectory()).filePath(m_assetName) + ".part";
}

QString UpdateManager::platformKey() {
#if defined(Q_OS_WIN)
    return QStringLiteral("windows");
#else
    if (!qEnvironmentVariable("APPIMAGE").isEmpty())
        return QStringLiteral("linux-appimage");
    return QStringLiteral("linux");
#endif
}

QString UpdateManager::statusText() const {
    if (m_status == "checking")
        return tr("Checking for updates…");
    if (m_status == "latest")
        return tr("Tomato VPN %1 is up to date.").arg(currentVersion());
    if (m_status == "available")
        return tr("Tomato VPN %1 is available.").arg(m_latestVersion);
    if (m_status == "downloading") {
        if (m_downloadTotal > 0) {
            const QString percent = QString::number(
                100.0 * static_cast<double>(m_downloaded) / static_cast<double>(m_downloadTotal), 'f', 1);
            return tr("Downloading Tomato VPN %1… %2% (%3 of %4)")
                .arg(m_latestVersion)
                .arg(percent)
                .arg(humanSize(m_downloaded), humanSize(m_downloadTotal));
        }
        if (m_progress > 0)
            return tr("Downloading Tomato VPN %1… %2%").arg(m_latestVersion).arg(m_progress);
        return tr("Downloading Tomato VPN %1…").arg(m_latestVersion);
    }
    if (m_status == "ready")
        return tr("Tomato VPN %1 is ready to install.").arg(m_latestVersion);
    if (m_status == "error")
        return tr("Update failed: %1").arg(m_error.isEmpty() ? tr("Unknown error.") : m_error);
    return {};
}

bool UpdateManager::isNewerVersion(const QString &candidate, const QString &current) {
    const QList<int> left = versionParts(candidate);
    const QList<int> right = versionParts(current);
    if (left.isEmpty() || right.isEmpty())
        return false;
    const int count = qMax(left.size(), right.size());
    for (int i = 0; i < count; ++i) {
        const int a = i < left.size() ? left.at(i) : 0;
        const int b = i < right.size() ? right.at(i) : 0;
        if (a != b)
            return a > b;
    }
    return false;
}

QString UpdateManager::selectAssetName(const QJsonArray &assets, const QString &platform) {
    const QString wanted = platform.isEmpty() ? platformKey() : platform;
    for (const QJsonValue &value : assets) {
        const QJsonObject asset = value.toObject();
        const QString name = asset.value("name").toString();
        const QString url = asset.value("browser_download_url").toString();
        if (name.isEmpty() || url.isEmpty())
            continue;
        if (wanted == "windows") {
            if (name.endsWith(".exe", Qt::CaseInsensitive)
                && name.contains("setup", Qt::CaseInsensitive))
                return name;
        } else if (wanted == "linux-appimage") {
            if (name.endsWith(".AppImage", Qt::CaseInsensitive))
                return name;
        } else if (wanted == "linux") {
            if (name.endsWith(".tar.gz", Qt::CaseInsensitive)
                && name.contains("linux-x64", Qt::CaseInsensitive))
                return name;
        }
    }
    return {};
}

void UpdateManager::setStatus(const QString &status, const QString &error) {
    m_status = status;
    m_error = error;
    emit changed();
}

void UpdateManager::fail(const QString &message) {
    m_status = "error";
    m_error = message;
    emit changed();
}

void UpdateManager::resetDownloadState() {
    m_downloaded = 0;
    m_downloadTotal = 0;
    m_progressEmitBytes = 0;
    m_downloadRangeRequested = false;
    m_downloadHeadersChecked = false;
}

void UpdateManager::checkForUpdates(bool silent) {
    if (m_status == "checking" || m_status == "downloading" || m_status == "ready")
        return;
    if (m_checkReply) {
        m_checkReply->disconnect(this);
        m_checkReply->abort();
        m_checkReply->deleteLater();
        m_checkReply = nullptr;
    }
    cancelDownload();
    resetDownloadState();
    m_available = false;
    m_progress = 0;
    m_error.clear();
    m_assetName.clear();
    m_assetUrl.clear();
    m_assetDigest.clear();
    m_assetSize = 0;
    m_downloadPath.clear();
    m_status = "checking";
    emit changed();
    startCheckRequest(silent, m_useUpstream);
}

void UpdateManager::startCheckRequest(bool silent, bool viaUpstream) {
    QString api = qEnvironmentVariable("TOMATO_UPDATE_API_URL");
    if (api.isEmpty())
        api = QStringLiteral("https://api.github.com/repos/%1/releases/latest").arg(repoSlug());
    QNetworkRequest request{QUrl(api)};
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    request.setRawHeader("Accept", "application/vnd.github+json");
    request.setTransferTimeout(20000);
    QNetworkReply *reply = (viaUpstream ? m_upstreamManager : m_manager).get(request);
    m_checkReply = reply;
    connect(reply, &QNetworkReply::finished, this,
            [this, reply, silent, viaUpstream] { finishCheck(reply, silent, viaUpstream); });
}

void UpdateManager::finishCheck(QNetworkReply *reply, bool silent, bool viaUpstream) {
    if (m_checkReply == reply)
        m_checkReply = nullptr;
    const QByteArray body = reply->isOpen() ? reply->readAll() : QByteArray();
    const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    const QNetworkReply::NetworkError networkError = reply->error();
    const QString networkMessage = reply->errorString();

    if (viaUpstream && networkError != QNetworkReply::NoError && httpStatus == 0
        && retryDirectAfterProxyError(networkError)) {
        reply->deleteLater();
        m_upstreamManager.clearConnectionCache();
        startCheckRequest(silent, false);
        return;
    }
    reply->deleteLater();

    if (networkError != QNetworkReply::NoError || (httpStatus != 0 && (httpStatus < 200 || httpStatus >= 300))) {
        (viaUpstream ? m_upstreamManager : m_manager).clearConnectionCache();
        if (silent) {
            qWarning().noquote() << "Tomato VPN update check failed:" << networkMessage;
            m_status = "idle";
            m_error.clear();
            emit changed();
            return;
        }
        fail(networkMessage.isEmpty() ? tr("The update server could not be reached.") : networkMessage);
        return;
    }
    const QJsonDocument document = QJsonDocument::fromJson(body);
    if (!document.isObject()) {
        fail(tr("The update server returned an invalid response."));
        return;
    }
    const QJsonObject object = document.object();
    const QString tag = cleanVersion(object.value("tag_name").toString());
    if (versionParts(tag).isEmpty()) {
        fail(tr("The update server returned an invalid response."));
        return;
    }
    m_latestVersion = tag;
    if (!isNewerVersion(m_latestVersion, currentVersion())) {
        m_available = false;
        setStatus("latest");
        return;
    }
    m_available = true;
    const QJsonArray assets = object.value("assets").toArray();
    const QString assetName = selectAssetName(assets);
    if (assetName.isEmpty()) {
        fail(tr("No update package was found for this platform."));
        return;
    }
    m_assetName = QFileInfo(assetName).fileName();
    m_assetDigest.clear();
    m_assetSize = 0;
    for (const QJsonValue &value : assets) {
        const QJsonObject asset = value.toObject();
        if (asset.value("name").toString() != assetName)
            continue;
        m_assetUrl = asset.value("browser_download_url").toString();
        m_assetDigest = asset.value("digest").toString().trimmed().toLower();
        m_assetSize = qMax<qint64>(0, asset.value("size").toVariant().toLongLong());
        break;
    }
    if (m_assetUrl.isEmpty()) {
        fail(tr("No update package was found for this platform."));
        return;
    }
    const QString directory = downloadDirectory();
    const QString cached = QDir(directory).filePath(m_assetName);
    const QString part = partPath();
    if (packageMatches(cached, m_assetSize, m_assetDigest)) {
        m_downloadPath = cached;
        m_progress = 100;
        setStatus("ready");
        return;
    }
    if (QFileInfo::exists(cached))
        QFile::remove(cached);
    // A previous attempt may have finished the download but not renamed it.
    if (packageMatches(part, m_assetSize, m_assetDigest)) {
        if (QFile::rename(part, cached)) {
            m_downloadPath = cached;
            m_progress = 100;
            setStatus("ready");
            return;
        }
        QFile::remove(part);
    } else if (QFileInfo::exists(part) && m_assetSize > 0 && QFileInfo(part).size() > m_assetSize) {
        QFile::remove(part);
    }
    setStatus("available");
    downloadUpdate();
}

void UpdateManager::cancelDownload() {
    if (m_downloadFile) {
        if (m_downloadFile->isOpen())
            m_downloadFile->close();
        delete m_downloadFile;
        m_downloadFile = nullptr;
    }
    if (m_downloadReply) {
        m_downloadReply->disconnect(this);
        m_downloadReply->abort();
        m_downloadReply->deleteLater();
        m_downloadReply = nullptr;
    }
}

void UpdateManager::downloadUpdate() {
    if (m_status == "downloading" || m_status == "ready")
        return;
    if (m_assetUrl.isEmpty()) {
        checkForUpdates();
        return;
    }
    cancelDownload();
    resetDownloadState();
    const QString directory = downloadDirectory();
    if (!QDir().mkpath(directory)) {
        fail(tr("Could not save the update package."));
        return;
    }
    const QString target = QDir(directory).filePath(m_assetName);
    const QString part = target + ".part";
    qint64 offset = QFileInfo(part).isFile() ? QFileInfo(part).size() : 0;
    if (offset > 0 && m_assetSize > 0 && offset > m_assetSize) {
        QFile::remove(part);
        offset = 0;
    }
    if (offset > 0 && packageMatches(part, m_assetSize, m_assetDigest)) {
        QFile::remove(target);
        if (QFile::rename(part, target)) {
            m_downloadPath = target;
            m_progress = 100;
            setStatus("ready");
            return;
        }
        QFile::remove(part);
        offset = 0;
    }
    m_downloaded = offset;
    m_downloadTotal = m_assetSize;
    if (m_downloadTotal > 0)
        m_progress = qBound(0, static_cast<int>(m_downloaded * 100 / m_downloadTotal), 100);
    else
        m_progress = 0;
    m_error.clear();
    m_downloadPath.clear();
    m_downloadRangeRequested = offset > 0;
    startDownload(m_useUpstream);
}

void UpdateManager::startDownload(bool viaUpstream) {
    const QString part = partPath();
    if (!m_downloadFile) {
        m_downloadFile = new QFile(part, this);
        QIODevice::OpenMode mode = QIODevice::WriteOnly;
        mode |= m_downloaded > 0 ? QIODevice::Append : QIODevice::Truncate;
        if (!m_downloadFile->open(mode)) {
            delete m_downloadFile;
            m_downloadFile = nullptr;
            fail(tr("Could not save the update package."));
            return;
        }
    }
    m_downloadHeadersChecked = false;

    QNetworkRequest request{QUrl(m_assetUrl)};
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    request.setTransferTimeout(60000);
    if (m_downloadRangeRequested && m_downloaded > 0)
        request.setRawHeader("Range", "bytes=" + QByteArray::number(m_downloaded) + "-");
    QNetworkReply *reply = (viaUpstream ? m_upstreamManager : m_manager).get(request);
    m_downloadReply = reply;
    m_status = "downloading";
    emit changed();

    connect(reply, &QNetworkReply::metaDataChanged, this, [this, reply] { handleDownloadHeaders(reply); });
    connect(reply, &QNetworkReply::readyRead, this, [this, reply] {
        handleDownloadHeaders(reply);
        if (!m_downloadFile || !m_downloadFile->isOpen())
            return;
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (status >= 400)
            return;
        const QByteArray data = reply->readAll();
        if (data.isEmpty())
            return;
        const qint64 written = m_downloadFile->write(data);
        if (written <= 0)
            return;
        m_downloaded += written;
        int percent = 0;
        if (m_downloadTotal > 0)
            percent = qBound(0, static_cast<int>(m_downloaded * 100 / m_downloadTotal), 100);
        const bool percentChanged = percent != m_progress;
        const bool sizeStep = qAbs(m_downloaded - m_progressEmitBytes) >= 8192;
        if (percentChanged || sizeStep) {
            m_progress = percent;
            m_progressEmitBytes = m_downloaded;
            emit changed();
        }
    });
    connect(reply, &QNetworkReply::finished, this,
            [this, reply, viaUpstream] { finishDownload(reply, viaUpstream); });
}

void UpdateManager::handleDownloadHeaders(QNetworkReply *reply) {
    if (m_downloadHeadersChecked)
        return;
    const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    if (httpStatus == 0)
        return;
    m_downloadHeadersChecked = true;
    if (httpStatus == 200) {
        if (m_downloadRangeRequested && m_downloadFile && m_downloadFile->isOpen()) {
            // The server ignored the Range header and is sending the whole
            // package again; replace the partial file instead of appending.
            m_downloadFile->close();
            if (m_downloadFile->open(QIODevice::WriteOnly | QIODevice::Truncate)) {
                m_downloaded = 0;
                m_downloadRangeRequested = false;
                m_progressEmitBytes = 0;
                m_progress = 0;
            }
        }
        if (m_downloadTotal <= 0) {
            const qint64 length = reply->header(QNetworkRequest::ContentLengthHeader).toLongLong();
            if (length > 0)
                m_downloadTotal = length;
        }
    } else if (httpStatus == 206) {
        const QByteArray range = reply->rawHeader("Content-Range");
        const int slash = range.lastIndexOf('/');
        if (slash >= 0) {
            bool ok = false;
            const qint64 total = range.mid(slash + 1).trimmed().toLongLong(&ok);
            if (ok && total > 0)
                m_downloadTotal = total;
        }
        if (m_downloadTotal <= 0) {
            const qint64 length = reply->header(QNetworkRequest::ContentLengthHeader).toLongLong();
            if (length > 0)
                m_downloadTotal = m_downloaded + length;
        }
    }
}

void UpdateManager::finishDownload(QNetworkReply *reply, bool viaUpstream) {
    if (m_downloadReply == reply)
        m_downloadReply = nullptr;
    handleDownloadHeaders(reply);
    const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    const QNetworkReply::NetworkError networkError = reply->error();
    const QString networkMessage = reply->errorString();
    const bool canReadBody = reply->isOpen() && httpStatus < 400;
    const QByteArray remainder = canReadBody ? reply->readAll() : QByteArray();
    if (m_downloadFile) {
        if (!remainder.isEmpty() && m_downloadFile->isOpen()) {
            const qint64 written = m_downloadFile->write(remainder);
            if (written > 0)
                m_downloaded += written;
        }
        if (m_downloadFile->isOpen())
            m_downloadFile->close();
        delete m_downloadFile;
        m_downloadFile = nullptr;
    }

    if (viaUpstream && networkError != QNetworkReply::NoError && httpStatus == 0
        && retryDirectAfterProxyError(networkError)) {
        reply->deleteLater();
        m_upstreamManager.clearConnectionCache();
        m_downloadRangeRequested = m_downloaded > 0;
        startDownload(false);
        return;
    }
    reply->deleteLater();
    (viaUpstream ? m_upstreamManager : m_manager).clearConnectionCache();

    const QString part = partPath();
    const QString target = QDir(downloadDirectory()).filePath(m_assetName);
    if (httpStatus == 416) {
        if (packageMatches(part, m_assetSize, m_assetDigest)) {
            QFile::remove(target);
            if (QFile::rename(part, target)) {
                m_downloadPath = target;
                m_progress = 100;
                if (m_downloadTotal <= 0)
                    m_downloadTotal = QFileInfo(target).size();
                m_downloaded = QFileInfo(target).size();
                setStatus("ready");
                return;
            }
        }
        QFile::remove(part);
        fail(tr("The update download was incomplete."));
        return;
    }
    if (networkError != QNetworkReply::NoError
        || (httpStatus != 0 && httpStatus != 200 && httpStatus != 206)) {
        // Keep the partial file: the next attempt resumes with a Range request.
        fail(networkMessage.isEmpty() ? tr("The update download was incomplete.") : networkMessage);
        return;
    }
    const QFileInfo partInfo(part);
    if (!partInfo.isFile() || partInfo.size() <= 0) {
        QFile::remove(part);
        fail(tr("The update download was incomplete."));
        return;
    }
    if (m_assetSize > 0 && partInfo.size() != m_assetSize) {
        if (partInfo.size() > m_assetSize)
            QFile::remove(part);
        fail(tr("The update download was incomplete."));
        return;
    }
    if (!packageMatches(part, m_assetSize, m_assetDigest)) {
        QFile::remove(part);
        fail(tr("The update package failed verification."));
        return;
    }
    QFile::remove(target);
    if (!QFile::rename(part, target)) {
        QFile::remove(part);
        fail(tr("Could not save the update package."));
        return;
    }
    m_downloadPath = target;
    m_downloaded = QFileInfo(target).size();
    if (m_downloadTotal <= 0)
        m_downloadTotal = m_downloaded;
    m_progress = 100;
    setStatus("ready");
}

QString UpdateManager::installedInstaller() const {
    const QString fromEnv = qEnvironmentVariable("TOMATO_INSTALLER");
    if (!fromEnv.isEmpty() && QFileInfo(fromEnv).isFile())
        return fromEnv;
    const QString appDir = QCoreApplication::applicationDirPath();
    const QStringList candidates{
        QDir::cleanPath(appDir + "/../share/tomato/installer.sh"),
        QDir::cleanPath(appDir + "/../installer.sh"),
        QDir::cleanPath(appDir + "/../../share/tomato/installer.sh"),
        QDir::cleanPath(appDir + "/../../../installer.sh"),
        QStringLiteral("/usr/share/tomato/installer.sh"),
    };
    for (const QString &candidate : candidates) {
        if (QFileInfo(candidate).isFile())
            return candidate;
    }
    return {};
}

bool UpdateManager::applyUpdate() {
    if (m_status != "ready" || m_downloadPath.isEmpty() || !QFileInfo::exists(m_downloadPath)) {
        fail(tr("The update download was incomplete."));
        return false;
    }
#if defined(Q_OS_WIN)
    if (!QProcess::startDetached(m_downloadPath,
                                 {QStringLiteral("/VERYSILENT"), QStringLiteral("/SUPPRESSMSGBOXES"),
                                  QStringLiteral("/NORESTART")})) {
        fail(tr("The update installer could not be started."));
        return false;
    }
    QTimer::singleShot(200, qApp, &QCoreApplication::quit);
    return true;
#else
    if (m_assetName.endsWith(".AppImage", Qt::CaseInsensitive)
        && !qEnvironmentVariable("APPIMAGE").isEmpty()) {
        const QString target = qEnvironmentVariable("APPIMAGE");
        QFile source(m_downloadPath);
        QSaveFile output(target);
        if (!source.open(QIODevice::ReadOnly) || !output.open(QIODevice::WriteOnly)) {
            fail(tr("Could not save the update package."));
            return false;
        }
        while (!source.atEnd()) {
            const QByteArray chunk = source.read(1024 * 1024);
            if (chunk.isEmpty() && source.error() != QFileDevice::NoError)
                break;
            if (output.write(chunk) != chunk.size()) {
                output.cancelWriting();
                fail(tr("Could not save the update package."));
                return false;
            }
        }
        if (source.error() != QFileDevice::NoError) {
            output.cancelWriting();
            fail(tr("Could not save the update package."));
            return false;
        }
        if (!output.commit()) {
            fail(tr("Could not save the update package."));
            return false;
        }
        QFile::setPermissions(target, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner
                                          | QFileDevice::ReadGroup | QFileDevice::ExeGroup
                                          | QFileDevice::ReadOther | QFileDevice::ExeOther);
        if (!QProcess::startDetached(target, {})) {
            fail(tr("The update installer could not be started."));
            return false;
        }
        QTimer::singleShot(200, qApp, &QCoreApplication::quit);
        return true;
    }
    const QString installer = installedInstaller();
    if (installer.isEmpty()) {
        fail(tr("The update installer was not found."));
        return false;
    }
    const QString tempInstaller = QDir(QDir::tempPath()).filePath(
        QStringLiteral("tomato-update-%1.sh").arg(QCoreApplication::applicationPid()));
    QFile::remove(tempInstaller);
    QString script = installer;
    if (QFile::copy(installer, tempInstaller)) {
        QFile::setPermissions(tempInstaller, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
        script = tempInstaller;
    }
    if (!QProcess::startDetached(QStringLiteral("bash"),
                                 {script, QStringLiteral("--yes"), QStringLiteral("--from-file"), m_downloadPath,
                                  QStringLiteral("--version"), m_latestVersion})) {
        fail(tr("The update installer could not be started."));
        return false;
    }
    QTimer::singleShot(200, qApp, &QCoreApplication::quit);
    return true;
#endif
}

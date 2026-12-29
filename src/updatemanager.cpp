#include "updatemanager.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QProcess>
#include <QRegularExpression>
#include <QSaveFile>
#include <QStandardPaths>
#include <QTimer>
#include <QUrl>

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

} // namespace

UpdateManager::UpdateManager(QObject *parent) : QObject(parent) {
    m_manager.setRedirectPolicy(QNetworkRequest::NoLessSafeRedirectPolicy);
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

void UpdateManager::checkForUpdates(bool silent) {
    if (m_status == "checking" || m_status == "downloading" || m_status == "ready")
        return;
    if (m_checkReply) {
        m_checkReply->disconnect(this);
        m_checkReply->abort();
        m_checkReply->deleteLater();
        m_checkReply = nullptr;
    }
    m_available = false;
    m_progress = 0;
    m_error.clear();
    m_assetName.clear();
    m_assetUrl.clear();
    m_downloadPath.clear();
    m_status = "checking";
    emit changed();

    QString api = qEnvironmentVariable("TOMATO_UPDATE_API_URL");
    if (api.isEmpty())
        api = QStringLiteral("https://api.github.com/repos/%1/releases/latest").arg(repoSlug());
    QNetworkRequest request{QUrl(api)};
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    request.setRawHeader("Accept", "application/vnd.github+json");
    request.setTransferTimeout(20000);
    QNetworkReply *reply = m_manager.get(request);
    m_checkReply = reply;
    connect(reply, &QNetworkReply::finished, this, [this, reply, silent] { finishCheck(reply, silent); });
}

void UpdateManager::finishCheck(QNetworkReply *reply, bool silent) {
    if (m_checkReply == reply)
        m_checkReply = nullptr;
    const QByteArray body = reply->readAll();
    const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    const QNetworkReply::NetworkError networkError = reply->error();
    const QString networkMessage = reply->errorString();
    reply->deleteLater();

    if (networkError != QNetworkReply::NoError || (httpStatus != 0 && (httpStatus < 200 || httpStatus >= 300))) {
        if (silent) {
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
    for (const QJsonValue &value : assets) {
        const QJsonObject asset = value.toObject();
        if (asset.value("name").toString() == assetName) {
            m_assetUrl = asset.value("browser_download_url").toString();
            break;
        }
    }
    if (m_assetUrl.isEmpty()) {
        fail(tr("No update package was found for this platform."));
        return;
    }
    const QString cached = QDir(downloadDirectory()).filePath(m_assetName);
    if (QFileInfo(cached).isFile() && QFileInfo(cached).size() > 0) {
        m_downloadPath = cached;
        m_progress = 100;
        setStatus("ready");
        return;
    }
    setStatus("available");
    downloadUpdate();
}

void UpdateManager::cancelDownload() {
    if (m_downloadFile) {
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
    const QString directory = downloadDirectory();
    if (!QDir().mkpath(directory)) {
        fail(tr("Could not save the update package."));
        return;
    }
    const QString target = QDir(directory).filePath(m_assetName);
    const QString part = target + ".part";
    m_downloadFile = new QFile(part, this);
    if (!m_downloadFile->open(QIODevice::WriteOnly | QIODevice::Truncate)) {
        delete m_downloadFile;
        m_downloadFile = nullptr;
        fail(tr("Could not save the update package."));
        return;
    }
    m_progress = 0;
    m_error.clear();
    m_downloadPath.clear();

    QNetworkRequest request{QUrl(m_assetUrl)};
    request.setRawHeader("User-Agent", QByteArrayLiteral("TomatoVPN-Desktop/") + ZONEBLADE_VERSION);
    request.setTransferTimeout(60000);
    QNetworkReply *reply = m_manager.get(request);
    m_downloadReply = reply;
    m_status = "downloading";
    emit changed();

    connect(reply, &QNetworkReply::readyRead, this, [this, reply] {
        if (m_downloadFile && m_downloadFile->isOpen())
            m_downloadFile->write(reply->readAll());
    });
    connect(reply, &QNetworkReply::downloadProgress, this, [this](qint64 received, qint64 total) {
        if (total <= 0)
            return;
        const int percent = qBound(0, static_cast<int>(received * 100 / total), 100);
        if (percent != m_progress) {
            m_progress = percent;
            emit changed();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply] { finishDownload(reply); });
}

void UpdateManager::finishDownload(QNetworkReply *reply) {
    if (m_downloadReply == reply)
        m_downloadReply = nullptr;
    if (m_downloadFile) {
        if (m_downloadFile->isOpen())
            m_downloadFile->write(reply->readAll());
        m_downloadFile->close();
        delete m_downloadFile;
        m_downloadFile = nullptr;
    }
    const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    const QNetworkReply::NetworkError networkError = reply->error();
    const QString networkMessage = reply->errorString();
    reply->deleteLater();

    const QString part = QDir(downloadDirectory()).filePath(m_assetName) + ".part";
    const QString target = QDir(downloadDirectory()).filePath(m_assetName);
    if (networkError != QNetworkReply::NoError || (httpStatus != 0 && httpStatus != 200)) {
        QFile::remove(part);
        fail(networkMessage.isEmpty() ? tr("The update download was incomplete.") : networkMessage);
        return;
    }
    if (!QFileInfo::exists(part) || QFileInfo(part).size() <= 0) {
        QFile::remove(part);
        fail(tr("The update download was incomplete."));
        return;
    }
    QFile::remove(target);
    if (!QFile::rename(part, target)) {
        QFile::remove(part);
        fail(tr("Could not save the update package."));
        return;
    }
    m_downloadPath = target;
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

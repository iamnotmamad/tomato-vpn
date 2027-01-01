#include "engine.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHostAddress>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkProxy>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QSaveFile>
#include <QStandardPaths>
#include <QTcpServer>
#include <QUrl>

#if defined(Q_OS_WIN)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <string>
#endif

#include "zb.h"

#if !defined(Q_OS_WIN)
#include <cerrno>
#include <csignal>
#include <cstring>
#endif

namespace {

#if defined(Q_OS_WIN)
// sing-box is a console program. Launched from a GUI process it would open a
// console window, so every helper we start (sing-box itself and PowerShell)
// is created with CREATE_NO_WINDOW; elevated sing-box exes additionally get
// -WindowStyle Hidden because Start-Process -Verb RunAs ignores the parent's
// console flags.
constexpr unsigned long kCreateNoWindow = 0x08000000UL;

void hideProcessWindow(QProcess *process) {
    if (!process)
        return;
    process->setCreateProcessArgumentsModifier([](QProcess::CreateProcessArguments *arguments) {
        arguments->flags |= kCreateNoWindow;
    });
}

QString quoteWindowsArgument(const QString &argument) {
    if (!argument.isEmpty() && !argument.contains(QLatin1Char(' ')) && !argument.contains(QLatin1Char('\t'))
        && !argument.contains(QLatin1Char('"')))
        return argument;
    QString quoted;
    quoted.reserve(argument.size() + 2);
    quoted += QLatin1Char('"');
    int backslashes = 0;
    for (const QChar character : argument) {
        if (character == QLatin1Char('\\')) {
            ++backslashes;
        } else if (character == QLatin1Char('"')) {
            quoted += QString(backslashes * 2 + 1, QLatin1Char('\\'));
            quoted += character;
            backslashes = 0;
        } else {
            if (backslashes > 0) {
                quoted += QString(backslashes, QLatin1Char('\\'));
                backslashes = 0;
            }
            quoted += character;
        }
    }
    if (backslashes > 0)
        quoted += QString(backslashes * 2, QLatin1Char('\\'));
    quoted += QLatin1Char('"');
    return quoted;
}

// Fire-and-forget hidden helper that keeps running if the GUI exits right
// after requesting the stop (for example the elevated taskkill on quit).
bool startDetachedHidden(const QString &program, const QStringList &arguments) {
    QString executable = QStandardPaths::findExecutable(program);
    if (executable.isEmpty())
        executable = program;
    QStringList parts;
    parts << quoteWindowsArgument(QDir::toNativeSeparators(executable));
    for (const QString &argument : arguments)
        parts << quoteWindowsArgument(argument);
    std::wstring commandLine = parts.join(QLatin1Char(' ')).toStdWString();
    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    PROCESS_INFORMATION process{};
    const BOOL started = CreateProcessW(nullptr, commandLine.data(), nullptr, nullptr, FALSE,
                                        kCreateNoWindow, nullptr, nullptr, &startup, &process);
    if (!started)
        return false;
    CloseHandle(process.hThread);
    CloseHandle(process.hProcess);
    return true;
}
#endif

QString shellQuote(const QString &text) {
    QString quoted = text;
    quoted.replace('\'', QStringLiteral("'\\''"));
    return '\'' + quoted + '\'';
}

#if !defined(Q_OS_WIN)
// sing-box reloads its config on SIGHUP, but only a process running as root
// can signal the root-owned TUN instance. This small shell watcher sits
// between pkexec (or osascript) and sing-box, owns the pid file, forwards
// termination, and sends SIGHUP whenever the generated config is replaced.
QString elevatedWatcherScript(const QString &binary, const QString &configPath, const QString &pidFile) {
    const QString bin = shellQuote(binary);
    const QString cfg = shellQuote(configPath);
    return QStringLiteral("echo $$ > ") + shellQuote(pidFile) + QStringLiteral("\n"
        "child=''\n"
        "term() { if [ -n \"$child\" ]; then kill -TERM \"$child\" 2>/dev/null; wait \"$child\" 2>/dev/null; fi; exit 0; }\n"
        "trap term TERM INT\n")
        + bin + QStringLiteral(" run -c ") + cfg + QStringLiteral(" &\n"
        "child=$!\n"
        "last=$(stat -c '%Y %s %i' ") + cfg + QStringLiteral(" 2>/dev/null || stat -f '%m %z %i' ") + cfg + QStringLiteral(" 2>/dev/null)\n"
        "while kill -0 \"$child\" 2>/dev/null; do\n"
        "  sleep 0.25\n"
        "  now=$(stat -c '%Y %s %i' ") + cfg + QStringLiteral(" 2>/dev/null || stat -f '%m %z %i' ") + cfg + QStringLiteral(" 2>/dev/null)\n"
        "  if [ -n \"$now\" ] && [ \"$now\" != \"$last\" ]; then\n"
        "    last=\"$now\"\n"
        "    kill -HUP \"$child\" 2>/dev/null || true\n"
        "  fi\n"
        "done\n"
        "wait \"$child\"\n"
        "exit $?\n");
}
#endif

[[maybe_unused]] QString appleScriptQuote(const QString &text) {
    QString escaped = text;
    escaped.replace('\\', QStringLiteral("\\\\"));
    escaped.replace('"', QStringLiteral("\\\""));
    return '"' + escaped + '"';
}

[[maybe_unused]] QString powerShellQuote(const QString &text) {
    QString quoted = text;
    quoted.replace('\'', QStringLiteral("''"));
    return '\'' + quoted + '\'';
}

} // namespace

Engine::Engine(QObject *parent) : QObject(parent) {
    m_probeNam.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    m_probeNam.setTransferTimeout(1000);

    m_probeTimer.setInterval(250);
    connect(&m_probeTimer, &QTimer::timeout, this, &Engine::probe);
    m_reloadTimer.setInterval(100);
    connect(&m_reloadTimer, &QTimer::timeout, this, &Engine::probeReload);
    m_probeTimeout.setSingleShot(true);
    connect(&m_probeTimeout, &QTimer::timeout, this, [this] {
        m_probeTimer.stop();
        if (!m_running && !m_stopping)
            failOnce(tr("sing-box did not become ready in time."));
    });
}

Engine::~Engine() {
    m_probeTimer.stop();
    m_probeTimeout.stop();
    m_reloadTimer.stop();
    if (m_running || m_elevated) {
        // Best effort, without blocking shutdown on an authentication prompt.
        stop();
    }
    QList<QProcess *> processes = m_retiring;
    if (m_process)
        processes.prepend(m_process);
    m_retiring.clear();
    m_process = nullptr;
    for (QProcess *process : processes) {
        process->disconnect();
        if (process->state() != QProcess::NotRunning) {
            // Root-owned elevated helpers cannot be signalled from here; the
            // pkexec kill started by stop() ends them shortly. Let the QProcess
            // outlive us rather than warning about destroying it while running.
            if (!process->property("zbElevated").toBool()) {
                process->terminate();
                if (!process->waitForFinished(1000)) {
                    process->kill();
                    process->waitForFinished(500);
                }
            }
            if (process->state() != QProcess::NotRunning) {
                process->setParent(nullptr);
                connect(process, &QProcess::finished, process, &QObject::deleteLater);
                continue;
            }
        }
        delete process;
    }
}

QString Engine::findBinary() {
    const QString exe = QStringLiteral("sing-box") +
#if defined(Q_OS_WIN)
                        QStringLiteral(".exe");
#else
                        QString();
#endif
    QStringList candidates;
    if (const QString fromEnv = qEnvironmentVariable("ZONEBLADE_SINGBOX"); !fromEnv.isEmpty())
        candidates << fromEnv;
    const QString appDir = QCoreApplication::applicationDirPath();
    candidates << appDir + '/' + exe << appDir + "/../lib/zoneblade/" + exe
               << appDir + "/../lib64/zoneblade/" + exe;
    const QString onPath = QStandardPaths::findExecutable("sing-box");
    if (!onPath.isEmpty())
        candidates << onPath;
    candidates << QDir::homePath() + "/.local/bin/" + exe << "/usr/bin/" + exe << "/usr/local/bin/" + exe
               << "/opt/homebrew/bin/" + exe;
    for (const QString &candidate : candidates) {
        const QFileInfo info(candidate);
        if (info.exists() && info.isFile() && info.isExecutable())
            return info.absoluteFilePath();
    }
    return {};
}

QString Engine::logTail() const {
    // sing-box 1.13+ colours its stderr output even when it is a pipe. Keep
    // the raw stream so escape sequences split across reads stay intact, and
    // strip them whenever the log or an error message is exposed to the UI.
    return zb::stripAnsi(m_log);
}

void Engine::clearLog() {
    if (m_log.isEmpty())
        return;
    m_log.clear();
    emit logChanged();
}

void Engine::appendLog(const QByteArray &data) {
    if (data.isEmpty())
        return;
    m_log += QString::fromUtf8(data);
    if (m_log.size() > 16000)
        m_log = m_log.right(16000);
    emit logChanged();
}

void Engine::failOnce(const QString &error) {
    if (m_failed || m_stopping)
        return;
    m_failed = true;
    m_lastError = error;
    m_running = false;
    m_probeTimer.stop();
    m_probeTimeout.stop();
    emit failed(error);
}

bool Engine::start(const QString &binary, const QString &configPath, int apiPort, const QString &apiSecret,
                   bool elevated, const QString &pidFile) {
    if (m_process) {
        QProcess *old = m_process;
        m_process = nullptr;
        old->disconnect(this);
        if (old->state() != QProcess::NotRunning && !m_elevated) {
            old->terminate();
            if (!old->waitForFinished(1500)) {
                old->kill();
                old->waitForFinished(500);
            }
        }
        if (old->state() == QProcess::NotRunning) {
            old->deleteLater();
        } else {
            // An elevated pkexec helper is root-owned, so we cannot terminate
            // it directly. Engine::stop() has already launched a privileged
            // kill; keep this QProcess alive until it actually finishes.
            m_retiring.append(old);
            connect(old, &QProcess::finished, this, [this, old] {
                m_retiring.removeAll(old);
                old->deleteLater();
            });
            connect(old, &QObject::destroyed, this, [this, old] {
                m_retiring.removeAll(old);
            });
        }
    }
    m_probeTimer.stop();
    m_probeTimeout.stop();
    m_reloadTimer.stop();
    m_probeBusy = false;
    m_reloading = false;
    m_reloadProbeBusy = false;
    ++m_reloadSeq;
    m_running = false;
    m_stopping = false;
    m_failed = false;
    m_elevated = elevated;
    m_binary = binary;
    m_apiPort = apiPort;
    m_apiSecret = apiSecret;
    m_configPath = configPath;
    m_pidFile = pidFile;
    m_log.clear();
    m_lastError.clear();
    emit logChanged();

    m_process = new QProcess(this);
    m_process->setProperty("zbElevated", elevated);
    m_process->setProcessChannelMode(QProcess::MergedChannels);
#if defined(Q_OS_WIN)
    hideProcessWindow(m_process);
#endif
    connect(m_process, &QProcess::readyReadStandardOutput, this,
            [this] { appendLog(m_process->readAllStandardOutput()); });
    connect(m_process, &QProcess::errorOccurred, this, [this](QProcess::ProcessError error) {
        if (error == QProcess::FailedToStart)
            failOnce(tr("Could not start sing-box: %1").arg(m_process->errorString()));
    });
    connect(m_process, &QProcess::finished, this, &Engine::onProcessFinished);

#if defined(Q_OS_LINUX)
    // AppRun provides a library search path for sing-box that excludes the
    // bundled Qt libraries, so an external CGO-enabled sing-box resolves
    // system dependencies (such as brotli) from the host.
    if (const QString childLd = qEnvironmentVariable("ZONEBLADE_SINGBOX_LD_LIBRARY_PATH");
        !childLd.isEmpty()) {
        QProcessEnvironment env = QProcessEnvironment::systemEnvironment();
        env.insert(QStringLiteral("LD_LIBRARY_PATH"), childLd);
        m_process->setProcessEnvironment(env);
    }
#endif

    if (!elevated) {
        m_process->start(binary, {"run", "-c", configPath});
    } else {
#if defined(Q_OS_WIN)
        // Start-Process joins -ArgumentList with spaces, so quote the config
        // path explicitly; both the helper PowerShell (CREATE_NO_WINDOW) and
        // the elevated sing-box console (-WindowStyle Hidden) stay hidden.
        // The helper stays alive for the lifetime of sing-box and mirrors its
        // exit code. Without the wait it exits with code 0 as soon as UAC is
        // granted, which the engine would otherwise mistake for sing-box
        // exiting before it became ready.
        // Graceful stop: Engine::stop() writes a stop file next to the pid
        // file; this helper then sends Ctrl+C to sing-box's console so it
        // removes its TUN routes, DNS and firewall rules itself. Force
        // killing it (the old taskkill /F) left those behind and broke the
        // next TUN connection and the machine's networking after disconnect.
        QFile::remove(pidFile + QStringLiteral(".stop"));
        const QString script =
            QStringLiteral("$ErrorActionPreference = 'Stop'; "
                           "Add-Type -Namespace Tomato -Name ConsoleCtrl -MemberDefinition "
                           "'[DllImport(\"kernel32.dll\")] public static extern bool AttachConsole(uint dwProcessId); "
                           "[DllImport(\"kernel32.dll\")] public static extern bool FreeConsole(); "
                           "[DllImport(\"kernel32.dll\")] public static extern bool GenerateConsoleCtrlEvent(uint dwCtrlEvent, uint dwProcessGroupId); "
                           "[DllImport(\"kernel32.dll\")] public static extern bool SetConsoleCtrlHandler(System.IntPtr handler, bool add);'; "
                           "$arguments = 'run -c \"' + %1 + '\"'; "
                           "$process = Start-Process -FilePath %2 -ArgumentList $arguments "
                           "-WorkingDirectory (Split-Path -Parent %2) -Verb RunAs "
                           "-WindowStyle Hidden -PassThru; "
                           "$process.Id | Out-File -Encoding ascii %3; "
                           "$stopFile = %3 + '.stop'; "
                           "while (-not $process.HasExited) { "
                           "if (Test-Path $stopFile) { "
                           "Remove-Item $stopFile -Force -ErrorAction SilentlyContinue; "
                           "[void][Tomato.ConsoleCtrl]::SetConsoleCtrlHandler([System.IntPtr]::Zero, $true); "
                           "[void][Tomato.ConsoleCtrl]::FreeConsole(); "
                           "if ([Tomato.ConsoleCtrl]::AttachConsole([uint32]$process.Id)) { "
                           "[void][Tomato.ConsoleCtrl]::GenerateConsoleCtrlEvent(0, 0); "
                           "[void][Tomato.ConsoleCtrl]::FreeConsole() } }; "
                           "Start-Sleep -Milliseconds 200 }; "
                           "exit $process.ExitCode")
                .arg(powerShellQuote(configPath), powerShellQuote(binary), powerShellQuote(pidFile));
        m_process->start("powershell", {"-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script});
#elif defined(Q_OS_MACOS)
        const QString script = QStringLiteral("do shell script %1 with administrator privileges")
                                   .arg(appleScriptQuote(elevatedWatcherScript(binary, configPath, pidFile)));
        m_process->start("osascript", {"-e", script});
#else
        m_process->start("pkexec", {"sh", "-c", elevatedWatcherScript(binary, configPath, pidFile)});
#endif
    }

    // Elevation can wait for a password for a while; plain runs should be quick.
    m_probeTimeout.start(elevated ? 120000 : 12000);
    m_probeTimer.start();
    QTimer::singleShot(50, this, &Engine::probe);
    return true;
}

void Engine::probe() {
    if (m_running || m_stopping || m_probeBusy || m_apiPort <= 0)
        return;
    m_probeBusy = true;
    QNetworkRequest request(QUrl(QStringLiteral("http://127.0.0.1:%1/version").arg(m_apiPort)));
    request.setRawHeader("Authorization", "Bearer " + m_apiSecret.toLatin1());
    QNetworkReply *reply = m_probeNam.get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply] {
        reply->deleteLater();
        m_probeBusy = false;
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (status == 200 && !m_stopping) {
            m_running = true;
            m_probeTimer.stop();
            m_probeTimeout.stop();
            emit running();
        }
    });
}

void Engine::onProcessFinished(int exitCode, QProcess::ExitStatus status) {
    const bool wasReloading = m_reloading;
    m_reloadTimer.stop();
    m_reloading = false;
    ++m_reloadSeq;
    if (m_stopping) {
        m_running = false;
        return;
    }
    if (m_running) {
        m_running = false;
        m_probeTimer.stop();
        m_probeTimeout.stop();
        const QString log = logTail().trimmed();
        const QString detail = log.isEmpty() ? QString() : "\n" + log.right(600);
        if (wasReloading)
            emit reloadFinished(false, tr("sing-box stopped while reloading (exit %1).%2").arg(exitCode).arg(detail));
        emit failed(tr("sing-box stopped unexpectedly (exit %1).%2").arg(exitCode).arg(detail));
        emit stopped();
        return;
    }
    // Exited before becoming ready (bad binary, denied polkit prompt, bad config...).
    if (status == QProcess::CrashExit)
        failOnce(tr("sing-box crashed before it was ready."));
    else {
        const QString log = logTail().trimmed();
        failOnce(tr("sing-box exited with code %1 before it was ready.%2")
                     .arg(exitCode)
                     .arg(log.isEmpty() ? QString() : "\n" + log.right(600)));
    }
}

void Engine::stop() {
    m_probeTimer.stop();
    m_probeTimeout.stop();
    m_reloadTimer.stop();
    m_reloading = false;
    ++m_reloadSeq;
    if (!m_running && !m_elevated && (!m_process || m_process->state() == QProcess::NotRunning)) {
        m_stopping = true;
        return;
    }
    m_stopping = true;
    m_running = false;

    if (m_elevated) {
        const QString pid = [&] {
#if defined(Q_OS_WIN)
            QFile file(m_pidFile);
            return file.open(QIODevice::ReadOnly) ? QString::fromLatin1(file.readAll()).trimmed() : QString();
#else
            QFile file(m_pidFile);
            return file.open(QIODevice::ReadOnly) ? QString::fromLatin1(file.readAll()).trimmed() : QString();
#endif
        }();
        if (!pid.isEmpty() && pid.toLongLong() > 1) {
#if defined(Q_OS_WIN)
            // Ask the elevated helper to Ctrl+C sing-box (see start()); it
            // cleans up its own routes/DNS/firewall rules and exits. Only if
            // it is still alive after a grace period do we fall back to an
            // elevated force kill, which is the only path that prompts UAC.
            QFile stopFile(m_pidFile + QStringLiteral(".stop"));
            if (stopFile.open(QIODevice::WriteOnly | QIODevice::Truncate))
                stopFile.write("stop\n");
            stopFile.close();
            const QString script =
                QStringLiteral("Start-Sleep -Seconds 8; "
                               "if (Get-Process -Id %1 -ErrorAction SilentlyContinue) { "
                               "Start-Process taskkill -ArgumentList '/PID', %1, '/F' "
                               "-Verb RunAs -WindowStyle Hidden -Wait }")
                    .arg(pid);
            if (!startDetachedHidden(QStringLiteral("powershell"),
                                     {"-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script})) {
                QProcess::startDetached("powershell",
                                        {"-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script});
            }
#elif defined(Q_OS_MACOS)
            const QString script = QStringLiteral("do shell script %1 with administrator privileges")
                                       .arg(appleScriptQuote(QStringLiteral("kill ") + pid));
            QProcess::startDetached("osascript", {"-e", script});
#else
            QProcess::startDetached("pkexec", {"kill", pid});
#endif
        }
        QFile::remove(m_pidFile);
        // Still waiting at a password/polkit prompt: the helper process is
        // ours to end, sing-box itself never started.
        if (pid.isEmpty() && m_process && m_process->state() != QProcess::NotRunning) {
            m_process->terminate();
            QProcess *process = m_process;
            QTimer::singleShot(1500, this, [process] {
                if (process->state() != QProcess::NotRunning)
                    process->kill();
            });
        }
    } else if (m_process && m_process->state() != QProcess::NotRunning) {
        m_process->terminate();
        QProcess *process = m_process;
        QTimer::singleShot(1500, this, [process] {
            if (process->state() != QProcess::NotRunning)
                process->kill();
        });
    }
    emit stopped();
}

void Engine::reload(const QString &configPath) {
    if (!m_running || m_stopping || !m_process) {
        emit reloadFinished(false, tr("sing-box is not running."));
        return;
    }
    m_configPath = configPath;
#if defined(Q_OS_WIN)
    if (m_elevated) {
        emit reloadFinished(false, tr("Reconnect to change the exit country in Full VPN mode on Windows."));
        return;
    }
    // sing-box has no reload signal on Windows; restart the plain process.
    const QString binary = m_binary;
    const int apiPort = m_apiPort;
    const QString apiSecret = m_apiSecret;
    const QString pidFile = m_pidFile;
    m_reloadTimer.stop();
    m_reloading = false;
    ++m_reloadSeq;
    m_process->disconnect(this);
    if (m_process->state() != QProcess::NotRunning) {
        m_process->terminate();
        if (!m_process->waitForFinished(1500))
            m_process->kill();
    }
    m_process->deleteLater();
    m_process = nullptr;
    m_running = false;
    start(binary, configPath, apiPort, apiSecret, false, pidFile);
#else
    // Move the Clash API to a fresh port in the new config. A 200 from that
    // port can only come from the newly created sing-box instance, unlike the
    // old port which keeps answering while the old instance is still closing.
    QTcpServer probe;
    if (!probe.listen(QHostAddress::LocalHost, 0)) {
        emit reloadFinished(false, tr("Could not reserve a local port for reloading."));
        return;
    }
    const int reloadPort = probe.serverPort();
    probe.close();

    QFile file(configPath);
    if (!file.open(QIODevice::ReadOnly)) {
        emit reloadFinished(false, tr("Could not read the sing-box config."));
        return;
    }
    QJsonDocument document = QJsonDocument::fromJson(file.readAll());
    file.close();
    if (!document.isObject()) {
        emit reloadFinished(false, tr("The sing-box config is not valid JSON."));
        return;
    }
    QJsonObject config = document.object();
    QJsonObject experimental = config.value("experimental").toObject();
    QJsonObject clashApi = experimental.value("clash_api").toObject();
    if (clashApi.isEmpty()) {
        emit reloadFinished(false, tr("The sing-box config has no Clash API section."));
        return;
    }
    clashApi.insert("external_controller", QStringLiteral("127.0.0.1:%1").arg(reloadPort));
    experimental.insert("clash_api", clashApi);
    config.insert("experimental", experimental);
    const QByteArray data = QJsonDocument(config).toJson(QJsonDocument::Indented);
    QSaveFile out(configPath);
    out.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    if (!out.open(QIODevice::WriteOnly) || out.write(data) != data.size()) {
        out.cancelWriting();
        emit reloadFinished(false, tr("Could not write the sing-box config."));
        return;
    }
    if (!out.commit()) {
        emit reloadFinished(false, tr("Could not write the sing-box config."));
        return;
    }
    m_apiPort = reloadPort;

    if (!m_elevated) {
        // sing-box's Clash API answers PUT /configs with 204 but does not
        // actually reload anything; SIGHUP re-reads the config file instead.
        const qint64 pid = m_process->processId();
        if (pid <= 0 || ::kill(static_cast<pid_t>(pid), SIGHUP) != 0) {
            const QString error = QString::fromLocal8Bit(std::strerror(errno));
            appendLog((QStringLiteral("config reload failed: ") + error).toUtf8());
            emit reloadFinished(false, error);
            return;
        }
    }
    // Elevated processes are reloaded by the root-side config watcher, so
    // give it a moment to notice the replaced file before probing readiness.
    const int seq = ++m_reloadSeq;
    m_reloading = true;
    m_reloadProbeBusy = false;
    m_reloadTimer.stop();
    m_probeNam.clearConnectionCache();
    const int settleMs = m_elevated ? 500 : 100;
    QTimer::singleShot(settleMs, this, [this, seq] {
        if (seq != m_reloadSeq || !m_reloading)
            return;
        m_reloadDeadline = QDateTime::currentMSecsSinceEpoch() + 8000;
        m_reloadTimer.start();
        probeReload();
    });
#endif
}

void Engine::probeReload() {
    if (!m_reloading || m_reloadProbeBusy)
        return;
    if (!m_running || m_stopping) {
        m_reloadTimer.stop();
        return;
    }
    if (QDateTime::currentMSecsSinceEpoch() >= m_reloadDeadline) {
        m_reloadTimer.stop();
        m_reloading = false;
        ++m_reloadSeq;
        appendLog("config reload timed out\n");
        emit reloadFinished(false, tr("sing-box did not finish reloading in time."));
        return;
    }
    m_reloadProbeBusy = true;
    const int seq = m_reloadSeq;
    QNetworkRequest request(QUrl(QStringLiteral("http://127.0.0.1:%1/version").arg(m_apiPort)));
    request.setRawHeader("Authorization", "Bearer " + m_apiSecret.toLatin1());
    QNetworkReply *reply = m_probeNam.get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, seq] {
        reply->deleteLater();
        if (seq != m_reloadSeq || !m_reloading)
            return;
        m_reloadProbeBusy = false;
        if (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() == 200) {
            m_reloadTimer.stop();
            m_reloading = false;
            emit reloadFinished(true, QString());
        } else {
            m_probeNam.clearConnectionCache();
        }
    });
}

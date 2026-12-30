// Tomato VPN — unofficial desktop client for the Tomato VPN proxy service.

#include <QFont>
#include <QFontDatabase>
#include <QDir>
#include <QGuiApplication>
#include <QIcon>
#include <QKeySequence>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QStandardPaths>
#include <QTimer>
#include <QUrl>

#if defined(Q_OS_UNIX)
#include <csignal>
#endif

#if defined(Q_OS_WIN)
#include "windows/windowtheme.h"
#endif

#if defined(ZONEBLADE_HAVE_WEBENGINE) && QT_VERSION < QT_VERSION_CHECK(6, 12, 0)
#include <QtWebEngineQuick/QtWebEngineQuick>
#endif

#if defined(Q_OS_UNIX)
namespace {

volatile std::sig_atomic_t quitRequested = 0;

void handleQuitSignal(int) {
    quitRequested = 1;
}

// Logging out or stopping the app with a signal otherwise terminates the
// process without running destructors, which would leave System proxy pointing
// at a dead local port until the next launch. A short timer polls the
// async-signal-safe flag and exits through the normal event loop.
void installQuitSignalHandlers(QCoreApplication *app) {
    std::signal(SIGTERM, handleQuitSignal);
    std::signal(SIGINT, handleQuitSignal);
    std::signal(SIGHUP, handleQuitSignal);
    auto *timer = new QTimer(app);
    timer->setInterval(200);
    QObject::connect(timer, &QTimer::timeout, app, [] {
        if (!quitRequested)
            return;
        quitRequested = 0;
        QCoreApplication::quit();
    });
    timer->start();
}

} // namespace
#endif

#include "backend.h"
#include "cli.h"
#include "theme.h"
#include "translator.h"

#include <cstring>

int main(int argc, char *argv[]) {
    if (argc > 1
        && (std::strcmp(argv[1], "--cli") == 0 || std::strcmp(argv[1], "--version") == 0
            || std::strcmp(argv[1], "-V") == 0 || std::strcmp(argv[1], "--help") == 0
            || std::strcmp(argv[1], "-h") == 0))
        return runCli(argc, argv);
#if defined(ZONEBLADE_HAVE_WEBENGINE) && QT_VERSION < QT_VERSION_CHECK(6, 12, 0)
    QtWebEngineQuick::initialize();
#endif
    QGuiApplication app(argc, argv);
#if defined(Q_OS_UNIX)
    installQuitSignalHandlers(&app);
#endif
    app.setApplicationName("zoneblade");
    app.setApplicationVersion(QStringLiteral(ZONEBLADE_VERSION));

    // Vazirmatn is bundled for both Latin and Persian text, matching Android,
    // with all four weights registered so bold labels select a real face.
    const QStringList fontFiles{
        QStringLiteral(":/fonts/Vazirmatn-Regular.ttf"),
        QStringLiteral(":/fonts/Vazirmatn-Medium.ttf"),
        QStringLiteral(":/fonts/Vazirmatn-Bold.ttf"),
        QStringLiteral(":/fonts/Vazirmatn-ExtraBold.ttf"),
    };
    for (const QString &file : fontFiles)
        QFontDatabase::addApplicationFont(file);
    app.setFont(QFont(QStringLiteral("Vazirmatn")));

    // Matches the window to zoneblade.desktop, so the compositor (Wayland app_id)
    // and the launcher pick up the installed icon. The compiled-in copy covers
    // a run from build/, and needs qt6-svg's icon engine.
    app.setDesktopFileName("zoneblade");
    app.setWindowIcon(QIcon::fromTheme("zoneblade", QIcon(":/zoneblade.svg")));

    QQuickStyle::setStyle("Material");

    // Installed before anything is translated, and every qsTr() binding is
    // re-evaluated when the Omarchy language changes.
    Translator translator;
    QString dataDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    if (dataDir.isEmpty())
        dataDir = QDir::homePath() + "/.local/share/zoneblade";
    translator.setPreferenceFile(dataDir + "/language.txt");
    app.installTranslator(&translator);

    Theme theme;
    Backend backend;

    QQmlApplicationEngine engine;
    QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
    engine.rootContext()->setContextProperty("translator", &translator);
    engine.rootContext()->setContextProperty("theme", &theme);
    engine.rootContext()->setContextProperty("backend", &backend);
    engine.rootContext()->setContextProperty(
        "automation",
        qEnvironmentVariableIsSet("TOMATO_AUTOMATION") || qEnvironmentVariableIsSet("OMARCHY_LOOK_SCREENSHOT"));
    engine.load(QUrl("qrc:/Main.qml"));
    if (engine.rootObjects().isEmpty())
        return 1;

#if defined(Q_OS_WIN)
    if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()))
        zb::applyTomatoWindowTheme(reinterpret_cast<HWND>(window->winId()));
#endif

    auto showWindow = [&engine] {
        if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst())) {
            window->setWindowState(static_cast<Qt::WindowState>(window->windowState() & ~Qt::WindowMinimized));
            window->show();
            window->raise();
            window->requestActivate();
        }
    };

    bool alreadyRunning = false;
    ControlServer control(&backend, &app);
    if (!control.listen(&alreadyRunning)) {
        if (alreadyRunning) {
            queryControlServer(QStringLiteral("show"), 1000);
            return 0;
        }
    } else {
        QObject::connect(&control, &ControlServer::showRequested, &app, showWindow);
        QObject::connect(&control, &ControlServer::quitRequested, &app, &QCoreApplication::quit);
    }

    const QStringList startupArgs = app.arguments();
    if (startupArgs.contains(QStringLiteral("--connect")))
        backend.connectVpn();

    if (!qEnvironmentVariableIsSet("TOMATO_DISABLE_UPDATE_CHECK")
        && !qEnvironmentVariableIsSet("ZONEBLADE_DISABLE_UPDATE_CHECK")) {
        QTimer::singleShot(1500, &backend, [&backend] { backend.checkForUpdates(true); });
    }

    // `omarchy agent look app` runs the app offscreen with these set, to see
    // the window without a display: size it to OMARCHY_LOOK_SIZE when given,
    // press the keys in OMARCHY_LOOK_KEYS through the window's Shortcuts,
    // save it once it has settled, and quit.
    if (const QString shot = qEnvironmentVariable("OMARCHY_LOOK_SCREENSHOT"); !shot.isEmpty()) {
        const QStringList size = qEnvironmentVariable("OMARCHY_LOOK_SIZE").split('x');
        if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()); window && size.size() == 2)
            window->resize(size[0].toInt(), size[1].toInt());
        const QStringList keys = qEnvironmentVariable("OMARCHY_LOOK_KEYS").split(' ', Qt::SkipEmptyParts);
        for (int i = 0; i < keys.size(); ++i) {
            QTimer::singleShot(800 + i * 300, &app, [&engine, key = QKeySequence(keys[i])] {
                for (QObject *shortcut : engine.rootObjects().constFirst()->findChildren<QObject *>()) {
                    if (qstrcmp(shortcut->metaObject()->className(), "QQuickShortcut") == 0
                        && shortcut->property("enabled").toBool()
                        && QKeySequence(shortcut->property("sequence").toString()) == key) {
                        QMetaObject::invokeMethod(shortcut, "activated");
                        break;
                    }
                }
            });
        }
        const int delay = qEnvironmentVariableIsSet("OMARCHY_LOOK_DELAY_MS") ? qEnvironmentVariableIntValue("OMARCHY_LOOK_DELAY_MS") : 1500;
        QTimer::singleShot(800 + keys.size() * 300 + delay, &app, [&engine, shot] {
            if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()))
                window->grabWindow().save(shot);
            QCoreApplication::quit();
        });
    }

    return app.exec();
}

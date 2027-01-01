#include "windows/humancheck.h"
#include "windows/windowtheme.h"

#include <QJsonArray>
#include <QJsonDocument>
#include <QDebug>
#include <QMetaObject>

#include <mutex>
#include <string>
#include <thread>

// webview.h selects its Edge/WebView2 backend on Windows and carries its own
// WebView2Loader implementation, so only WebView2.h is needed at compile time.
#include "webview.h"

namespace zb {
namespace {

std::mutex gMutex;
std::thread gThread;
HWND gWindow = nullptr;
bool gCancelled = false;

// Runs inside the WebView2 page before its own scripts and installs the
// Turnstile widget on zoneblade.com's origin, the same way the Qt WebEngine
// overlay and the Android WebView do. The site's page only renders its widget
// when embedded under an allowlisted extension parent, so the widget is
// rendered here explicitly and the token is sent back through a host binding.
const char *const kHumanCheckScript = R"JS(
(function() {
    if (window.__zbInjected) return;
    window.__zbInjected = true;
    window.__zbHumanState = "checking";
    window.__zbHumanToken = "";
    window.__zbHumanError = "";

    function fail(message) {
        window.__zbHumanState = "error";
        window.__zbHumanError = String(message || "The human check failed.");
        try {
            if (typeof window.zbHumanError === "function")
                window.zbHumanError(window.__zbHumanError);
        } catch (e) {}
    }

            function start() {
                try {
                    var main = document.querySelector("main");
                    if (main) main.style.display = "none";
                    document.documentElement.style.background = "#100709";
                    if (document.body) document.body.style.background = "#100709";

                    var overlay = document.createElement("div");
                    overlay.id = "__zbOverlay";
                    overlay.style.cssText = "position:fixed;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:20px;background:#100709;z-index:2147483647;";
                    var brand = document.createElement("div");
                    brand.textContent = "Tomato VPN";
                    brand.style.cssText = "font-family:Segoe UI,system-ui,sans-serif;font-size:20px;font-weight:700;color:#fff4f2;letter-spacing:0.3px;";
                    var box = document.createElement("div");
                    box.id = "__zbTurnstile";
                    overlay.appendChild(brand);
                    overlay.appendChild(box);
                    document.body.appendChild(overlay);

                    var widgetId = null;
                    var retries = 0;
                    function isRetryable(code) {
                        var s = String(code || "");
                        return s === "110600" || s === "110620" || s === "200500" ||
                            s.indexOf("300") === 0 || s.indexOf("600") === 0;
                    }
                    function render() {
                        if (!window.turnstile || typeof window.turnstile.render !== "function") {
                            setTimeout(render, 120);
                            return;
                        }
                        try {
                            if (widgetId !== null) {
                                try { window.turnstile.remove(widgetId); } catch (e) {}
                                widgetId = null;
                            }
                            box.innerHTML = "";
                            window.__zbHumanState = "checking";
                            window.__zbHumanToken = "";
                            window.__zbHumanError = "";
                            widgetId = window.turnstile.render(box, {
                                sitekey: "0x4AAAAAAFaX3dUK3SJwjAPF",
                                action: "register",
                                appearance: "always",
                                theme: "dark",
                                retry: "never",
                                callback: function(token) {
                                    window.__zbHumanToken = token || "";
                                    if (!window.__zbHumanToken) return;
                                    window.__zbHumanState = "token";
                                    window.__zbHumanError = "";
                                    try {
                                        if (typeof window.zbHumanToken === "function")
                                            window.zbHumanToken(window.__zbHumanToken);
                                    } catch (e) {}
                                },
                                "error-callback": function(code) {
                                    if (isRetryable(code) && retries < 3) {
                                        retries += 1;
                                        window.__zbHumanState = "checking";
                                        setTimeout(function() {
                                            try {
                                                if (widgetId !== null) window.turnstile.reset(widgetId);
                                                else render();
                                            } catch (e) { render(); }
                                        }, 800 * retries);
                                        return true;
                                    }
                                    fail("Cloudflare Turnstile could not verify this browser (" + (code || "error") + ").");
                                    return true;
                                },
                                "expired-callback": function() {
                                    window.__zbHumanState = "checking";
                                    window.__zbHumanToken = "";
                                },
                                "timeout-callback": function() {
                                    window.__zbHumanState = "checking";
                                },
                                "before-interactive-callback": function() {
                                    window.__zbHumanState = "interactive";
                                },
                                "after-interactive-callback": function() {
                                    window.__zbHumanState = "checking";
                                }
                            });
                        } catch (e) {
                            fail(e && e.message ? e.message : e);
                        }
                    }

            // Captcha script route chain for unstable networks. WARP/MASQUE
            // are not claimed: both failed on the user's network.
            var scriptRoutes = [
                ["مستقیم", "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit"],
                ["SNI حروف‌قاطی", "https://Challenges.Cloudflare.Com/turnstile/v0/api.js?render=explicit"],
                ["اسکریپت کپچا با کش تازه", "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&fresh=" + Date.now()]
            ];
            var scriptRoute = 0;
            function logRoute(message) {
                try {
                    if (typeof window.zbHumanLog === "function") window.zbHumanLog(message);
                } catch (e) {}
            }
            function loadScript() {
                var route = scriptRoutes[scriptRoute];
                logRoute("در حال استفاده از راه " + route[0] + " برای وصل شدن به سرویس کپچا");
                var script = document.createElement("script");
                script.src = route[1];
                script.async = true;
                script.onload = function() {
                    logRoute("نتیجه راه " + route[0] + " برای سرویس کپچا: اسکریپت بارگذاری شد");
                    render();
                };
                script.onerror = function() {
                    logRoute("نتیجه راه " + route[0] + " برای سرویس کپچا: خطای شبکه");
                    scriptRoute += 1;
                    if (scriptRoute < scriptRoutes.length)
                        setTimeout(loadScript, 1000 * scriptRoute);
                    else
                        fail("Could not load Cloudflare Turnstile. Routes tried: مستقیم، SNI حروف‌قاطی، اسکریپت کپچا با کش تازه");
                };
                var nonceEl = document.querySelector("script[nonce]");
                if (nonceEl && nonceEl.nonce) script.nonce = nonceEl.nonce;
                document.head.appendChild(script);
            }
            loadScript();

            setTimeout(function() {
                if (!window.turnstile && window.__zbHumanState !== "error")
                    fail("The human check did not load in time.");
            }, 45000);
        } catch (e) {
            fail(e && e.message ? e.message : e);
        }
    }

    if (document.readyState === "loading")
        document.addEventListener("DOMContentLoaded", start);
    else
        start();
})();
)JS";

QString firstArgument(const std::string &request) {
    const QJsonDocument document = QJsonDocument::fromJson(QByteArray::fromStdString(request));
    if (!document.isArray())
        return {};
    const QJsonArray arguments = document.array();
    return arguments.isEmpty() ? QString() : arguments.first().toString();
}

} // namespace

void startNativeHumanCheck(QObject *context,
                           std::function<void(const QString &token, const QString &error)> done) {
    if (!context || !done)
        return;

    // A previous check has already returned when Backend allows a new one, so
    // this join only reaps the finished thread.
    std::thread previous;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (gThread.joinable())
            previous = std::move(gThread);
        gCancelled = false;
        gWindow = nullptr;
    }
    if (previous.joinable())
        previous.join();

    std::thread worker([context, done = std::move(done)]() {
        std::string token;
        std::string error;
        try {
            webview::webview window(false, nullptr);
            const auto handle = window.window();
            if (handle.ok()) {
                const HWND hwnd = static_cast<HWND>(handle.value());
                bool cancelled = false;
                {
                    std::lock_guard<std::mutex> lock(gMutex);
                    gWindow = hwnd;
                    cancelled = gCancelled;
                }
                if (cancelled)
                    PostMessageW(hwnd, WM_CLOSE, 0, 0);
            }

            const HWND windowHandle = window.window().ok()
                                          ? static_cast<HWND>(window.window().value())
                                          : nullptr;
            window.set_title("Tomato VPN");
            window.set_size(460, 560, WEBVIEW_HINT_NONE);
            if (windowHandle) {
                zb::applyTomatoWindowTheme(windowHandle);
                RECT rect{};
                MONITORINFO monitorInfo{sizeof(MONITORINFO)};
                if (GetWindowRect(windowHandle, &rect)
                    && GetMonitorInfoW(MonitorFromWindow(windowHandle, MONITOR_DEFAULTTONEAREST),
                                       &monitorInfo)) {
                    const RECT work = monitorInfo.rcWork;
                    const int width = rect.right - rect.left;
                    const int height = rect.bottom - rect.top;
                    const int centeredX = work.left + (work.right - work.left - width) / 2;
                    const int centeredY = work.top + (work.bottom - work.top - height) / 2;
                    SetWindowPos(windowHandle, nullptr, centeredX < work.left ? work.left : centeredX,
                                 centeredY < work.top ? work.top : centeredY, 0, 0,
                                 SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
                }
                SetForegroundWindow(windowHandle);
            }
            window.bind("zbHumanLog", [](std::string request) {
                qInfo().noquote() << firstArgument(request);
                return std::string();
            });
            window.bind("zbHumanToken", [&token](std::string request) {
                const QString value = firstArgument(request);
                if (!value.isEmpty() && token.empty()) {
                    token = value.toStdString();
                    HWND hwnd = nullptr;
                    {
                        std::lock_guard<std::mutex> lock(gMutex);
                        hwnd = gWindow;
                    }
                    if (hwnd && IsWindow(hwnd))
                        PostMessageW(hwnd, WM_CLOSE, 0, 0);
                    else
                        PostQuitMessage(0);
                }
                return std::string();
            });
            window.bind("zbHumanError", [&error](std::string request) {
                const QString value = firstArgument(request);
                if (!value.isEmpty() && error.empty()) {
                    error = value.toStdString();
                    HWND hwnd = nullptr;
                    {
                        std::lock_guard<std::mutex> lock(gMutex);
                        hwnd = gWindow;
                    }
                    if (hwnd && IsWindow(hwnd))
                        PostMessageW(hwnd, WM_CLOSE, 0, 0);
                    else
                        PostQuitMessage(0);
                }
                return std::string();
            });
            window.init(kHumanCheckScript);
            qInfo().noquote() << QStringLiteral("در حال استفاده از راه مستقیم برای وصل شدن به سرویس کپچا");
            window.navigate("https://zoneblade.com/human-check?theme=dark");
            window.run();
        } catch (const webview::exception &exception) {
            error = exception.what();
        } catch (const std::exception &exception) {
            error = exception.what();
        } catch (...) {
            error = "unknown error";
        }

        {
            std::lock_guard<std::mutex> lock(gMutex);
            gWindow = nullptr;
        }
        const QString resultToken = QString::fromStdString(token);
        const QString resultError = QString::fromStdString(error);
        QMetaObject::invokeMethod(
            context,
            [done = std::move(done), resultToken, resultError]() {
                done(resultToken, resultError);
            },
            Qt::QueuedConnection);
    });

    std::lock_guard<std::mutex> lock(gMutex);
    gThread = std::move(worker);
}

void cancelNativeHumanCheck() {
    HWND hwnd = nullptr;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        hwnd = gWindow;
        gCancelled = true;
    }
    if (hwnd)
        PostMessageW(hwnd, WM_CLOSE, 0, 0);

    std::thread thread;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (gThread.joinable())
            thread = std::move(gThread);
    }
    if (thread.joinable())
        thread.join();
}

} // namespace zb

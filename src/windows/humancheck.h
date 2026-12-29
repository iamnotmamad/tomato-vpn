#pragma once

#include <QObject>
#include <QString>

#include <functional>

namespace zb {

// Opens the Cloudflare human check in a native WebView2 window. This is only
// compiled on Windows, where the WebView2 runtime is part of Windows 10/11 and
// Edge, so the app does not need to ship Qt WebEngine.
//
// `done` runs once on `context`'s thread. A non-empty token means the check
// succeeded, a non-empty error explains why it failed, and both empty means
// the user closed the window.
void startNativeHumanCheck(QObject *context,
                           std::function<void(const QString &token, const QString &error)> done);

// Closes a running check, if any, and waits for its window thread to exit.
void cancelNativeHumanCheck();

} // namespace zb

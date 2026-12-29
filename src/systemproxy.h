#pragma once

#include <QString>

// Best-effort system proxy configuration for the local HTTP and SOCKS ports.
namespace SystemProxy {

bool isSupported();
bool enable(const QString &host, int httpPort, int socksPort, QString *error = nullptr);
// Compatibility helper for callers that still have a single listener.
inline bool enable(const QString &host, int port, QString *error = nullptr) {
    return enable(host, port, port, error);
}
bool disable(QString *error = nullptr);

} // namespace SystemProxy

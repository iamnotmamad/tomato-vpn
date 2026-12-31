#pragma once

#include <QString>

// Best-effort system proxy configuration for the local proxy listener.
// `inbound` is "http", "socks5" or "mixed"; only the matching system proxy
// schemes are enabled so no scheme points at a port that is not listening.
namespace SystemProxy {

bool isSupported();
bool enable(const QString &host, int port, const QString &inbound = QStringLiteral("mixed"),
            QString *error = nullptr);
bool disable(QString *error = nullptr);

} // namespace SystemProxy

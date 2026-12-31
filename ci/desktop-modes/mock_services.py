#!/usr/bin/env python3
"""Local mock API and local HTTP target for desktop mode tests.

The desktop app is pointed at the mock API with ZONEBLADE_API_BASE and is
given a fake but structurally valid signed-in session. The local HTTP server
is used to prove that Proxy Server and System Proxy modes actually forward
loopback traffic through the app's sing-box inbound via the bypass rule.
"""

from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import sys
import threading


def log(message):
    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    print(f"{stamp} {message}", flush=True)


class ApiHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        log(f"api {self.client_address[0]} {fmt % args}")

    def _send(self, status, obj):
        body = json.dumps(obj).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)

    def _handle(self):
        length = int(self.headers.get("Content-Length", "0") or 0)
        if length:
            self.rfile.read(length)
        path = self.path.split("?", 1)[0]
        log(f"api {self.command} {path}")
        if self.command == "GET" and path == "/api/v1/devices/current":
            return self._send(
                200,
                {
                    "deviceId": "dev-ci-001",
                    "plan": "free",
                    "account": None,
                    "status": {
                        "suspended": False,
                        "busyCountries": [],
                        "busyToday": [],
                        "slowCountries": [],
                    },
                },
            )
        if self.command == "POST" and path == "/api/v1/devices/refresh":
            return self._send(401, {"detail": "refresh not needed in mode test"})
        if self.command == "POST" and path == "/api/v1/devices/current/sign-out":
            return self._send(200, {"ok": True})
        return self._send(404, {"detail": "not found"})

    do_GET = _handle
    do_POST = _handle
    do_PUT = _handle
    do_DELETE = _handle


class TargetHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        log(f"target {self.client_address[0]} {fmt % args}")

    def do_GET(self):
        if self.path.split("?", 1)[0] == "/hello.txt":
            body = b"hello-through-tomato-ci\n"
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)
            return
        body = b"not found\n"
        self.send_response(404)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)


def main():
    if len(sys.argv) != 3:
        raise SystemExit(f"usage: {sys.argv[0]} <api-port> <http-port>")
    api_port = int(sys.argv[1])
    http_port = int(sys.argv[2])
    api = ThreadingHTTPServer(("127.0.0.1", api_port), ApiHandler)
    target = ThreadingHTTPServer(("127.0.0.1", http_port), TargetHandler)
    api.daemon_threads = True
    target.daemon_threads = True
    threading.Thread(target=api.serve_forever, daemon=True).start()
    log(f"mock API listening on 127.0.0.1:{api_port}")
    log(f"target HTTP listening on 127.0.0.1:{http_port}")
    try:
        target.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        api.shutdown()
        target.server_close()


if __name__ == "__main__":
    main()

#!/usr/bin/env bash
# Live Linux desktop test for System Proxy, Proxy Server and Tunnel modes.
#
# Usage: bash ci/desktop-modes/linux_modes.sh <installed tomato launcher> <installed app dir>
#
# The launcher is the wrapper created by installer.sh (for example
# <install-dir>/bin/tomato); the app dir is <install-dir>/app. The test starts
# the installed launcher itself, never an extracted source/portable build.
#
# The job runner provides passwordless sudo. For the real TUN/elevation code
# path we put a tiny pkexec wrapper on PATH that forwards pkexec's arguments to
# `sudo -n --`; the app itself still runs its normal Engine/ watcher code and
# the real bundled sing-box creates the TUN device as root.

set -u -o pipefail

LAUNCHER="${1:?usage: linux_modes.sh <installed tomato launcher> <installed app dir>}"
APP="${2:?usage: linux_modes.sh <installed tomato launcher> <installed app dir>}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SELF="$SCRIPT_DIR/$(basename "$0")"

if [ -z "${TOMATO_CI_INSIDE:-}" ]; then
  ROOT="${TOMATO_CI_ROOT:-/tmp/tomato-ci-linux-$$}"
  rm -rf "$ROOT"
  mkdir -p "$ROOT/config" "$ROOT/cache" "$ROOT/runtime" "$ROOT/data"
  chmod 700 "$ROOT/runtime"
  export TOMATO_CI_INSIDE=1
  export TOMATO_CI_ROOT="$ROOT"
  exec env \
    XDG_CONFIG_HOME="$ROOT/config" \
    XDG_CACHE_HOME="$ROOT/cache" \
    XDG_RUNTIME_DIR="$ROOT/runtime" \
    XDG_DATA_HOME="$ROOT/data" \
    dbus-run-session -- bash "$SELF" "$LAUNCHER" "$APP"
fi

ROOT="${TOMATO_CI_ROOT:?}"
DATA_DIR="${XDG_DATA_HOME:?}/zoneblade"
EVID="$ROOT/evidence"
LOGS="$ROOT/logs"
mkdir -p "$ROOT/bin" "$EVID" "$LOGS" "$DATA_DIR"
chmod 700 "$DATA_DIR" 2>/dev/null || true

API_PORT=18100
HTTP_PORT=18090
APP_PID=""
MOCK_PID=""
TOTAL_FAILURES=0
MODE_FAILURES=0
MODE="preflight"
TOTAL_MODES=0
PASSED_MODES=0

unset http_proxy https_proxy all_proxy no_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY NO_PROXY || true
export PATH="$ROOT/bin:$PATH"
export QT_QPA_PLATFORM=offscreen
export QTWEBENGINE_DISABLE_SANDBOX=1
export TOMATO_DISABLE_UPDATE_CHECK=1
export ZONEBLADE_DISABLE_UPDATE_CHECK=1
export ZONEBLADE_API_BASE="http://127.0.0.1:$API_PORT"
export TOMATO_CONTROL_SOCKET="$ROOT/control.sock"

ok() {
  echo "PASS [linux][$MODE] $*"
}

bad() {
  echo "FAIL [linux][$MODE] $*"
  MODE_FAILURES=$((MODE_FAILURES + 1))
  TOTAL_FAILURES=$((TOTAL_FAILURES + 1))
}

check_contains() {
  local label="$1" text="$2" needle="$3"
  if printf '%s' "$text" | grep -Fq -- "$needle"; then
    ok "$label"
  else
    bad "$label (missing: $needle)"
  fi
}

check_eq() {
  local label="$1" expected="$2" actual="$3"
  if [ "$expected" = "$actual" ]; then
    ok "$label"
  else
    bad "$label (expected [$expected], got [$actual])"
  fi
}

CLI() {
  "$LAUNCHER" "$@"
}

cleanup() {
  set +u
  if [ -n "${APP_PID:-}" ] && kill -0 "$APP_PID" 2>/dev/null; then
    CLI quit >/dev/null 2>&1 || true
    sleep 1
    kill -TERM "$APP_PID" 2>/dev/null || true
    sleep 1
    kill -KILL "$APP_PID" 2>/dev/null || true
  fi
  # Tear down any root-owned TUN watcher/sing-box left by an early failure.
  sudo -n pkill -f "$ROOT/data/zoneblade/sing-box.json" >/dev/null 2>&1 || true
  sudo -n pkill -f "$ROOT/data/zoneblade/sing-box.pid" >/dev/null 2>&1 || true
  if [ -n "${MOCK_PID:-}" ]; then
    kill "$MOCK_PID" 2>/dev/null || true
    wait "$MOCK_PID" 2>/dev/null || true
  fi
  if [ -n "${TOMATO_EVIDENCE_DIR:-}" ]; then
    mkdir -p "$TOMATO_EVIDENCE_DIR"
    cp -a "$EVID/." "$TOMATO_EVIDENCE_DIR/" 2>/dev/null || true
    cp -a "$LOGS/." "$TOMATO_EVIDENCE_DIR/" 2>/dev/null || true
  fi
  rm -rf "$ROOT"
}
trap cleanup EXIT

echo "== Linux desktop mode test =="
echo "LAUNCHER=$LAUNCHER"
echo "APP=$APP"
echo "ROOT=$ROOT"
echo "gsettings=$(command -v gsettings || true)"
echo "dbus-run-session session: DBUS_SESSION_BUS_ADDRESS=${DBUS_SESSION_BUS_ADDRESS:-<unset>}"
{
  echo "launcher=$LAUNCHER"
  echo "launcher_realpath=$(readlink -f "$LAUNCHER" 2>/dev/null || true)"
  echo "app=$APP"
  echo "app_realpath=$(readlink -f "$APP" 2>/dev/null || true)"
  ls -ld "$LAUNCHER" "$APP" "$APP/AppRun" "$APP/usr/bin/zoneblade" "$APP/usr/bin/sing-box" 2>&1 || true
} > "$EVID/install-layout.txt"
cat "$EVID/install-layout.txt"
"$LAUNCHER" version > "$EVID/version.txt" 2>&1 || true
cat "$EVID/version.txt"
if [ -n "${TOMATO_CI_EXPECTED_VERSION:-}" ]; then
  installed_version_file="$(tr -d '[:space:]' < "$APP/usr/share/tomato/VERSION" 2>/dev/null || true)"
  check_eq "installed VERSION file matches release" "$TOMATO_CI_EXPECTED_VERSION" "$installed_version_file"
  check_contains "installed launcher reports release version" "$(cat "$EVID/version.txt")" "Tomato VPN $TOMATO_CI_EXPECTED_VERSION"
fi
"$APP/usr/bin/sing-box" version > "$EVID/sing-box-version.txt" 2>&1 || true
cat "$EVID/sing-box-version.txt"

if [ -z "${DBUS_SESSION_BUS_ADDRESS:-}" ]; then
  echo "FATAL: no D-Bus session bus"
  exit 1
fi
if ! gsettings list-keys org.gnome.system.proxy >/dev/null 2>&1; then
  echo "FATAL: org.gnome.system.proxy GSettings schema is unavailable"
  gsettings list-schemas 2>&1 | grep -i proxy || true
  exit 1
fi
gsettings set org.gnome.system.proxy mode none || {
  echo "FATAL: could not reset GSettings proxy mode"
  exit 1
}

# pkexec shim: the test stays on the app's real elevated watcher path; only
# polkit authentication is replaced by the runner's passwordless sudo.
cat > "$ROOT/bin/pkexec" <<'PKEXEC'
#!/bin/sh
log="${TOMATO_CI_ROOT:-/tmp}/pkexec.log"
summary=""
i=0
for arg in "$@"; do
  i=$((i + 1))
  if [ "$i" -le 2 ]; then
    one_line="$(printf '%s' "$arg" | tr '\n' ' ' | cut -c1-160)"
    summary="$summary arg$i=[$one_line]"
  fi
done
printf '%s PKEXEC_START%s\n' "$(date +%s)" "$summary" >> "$log" 2>/dev/null || true
sudo -n -- "$@" >> "$log" 2>&1
rc=$?
printf '%s PKEXEC_END rc=%s%s\n' "$(date +%s)" "$rc" "$summary" >> "$log" 2>/dev/null || true
exit "$rc"
PKEXEC
chmod +x "$ROOT/bin/pkexec"
{
  echo "pkexec=$(command -v pkexec)"
  cat "$ROOT/bin/pkexec"
  sudo -n id
} > "$EVID/elevation-setup.txt" 2>&1 || true
cat "$EVID/elevation-setup.txt"
if ! sudo -n true >/dev/null 2>&1; then
  echo "FATAL: passwordless sudo is not available for the TUN test"
  exit 1
fi
ls -l /dev/net/tun > "$EVID/dev-net-tun.txt" 2>&1 || true
cat "$EVID/dev-net-tun.txt"

python3 "$SCRIPT_DIR/mock_services.py" "$API_PORT" "$HTTP_PORT" > "$LOGS/mock-services.log" 2>&1 &
MOCK_PID=$!
mock_ready=0
for _ in $(seq 1 80); do
  if curl -fsS --noproxy '*' --max-time 2 "http://127.0.0.1:$API_PORT/api/v1/devices/current" >/dev/null 2>&1 \
    && curl -fsS --noproxy '*' --max-time 2 "http://127.0.0.1:$HTTP_PORT/hello.txt" >/dev/null 2>&1; then
    mock_ready=1
    break
  fi
  sleep 0.2
done
if [ "$mock_ready" != 1 ]; then
  echo "FATAL: mock API/target did not start"
  cat "$LOGS/mock-services.log"
  exit 1
fi
echo "mock services ready on API :$API_PORT and target :$HTTP_PORT"

write_profile() {
  local mode="$1" use_sp="$2" port="$3"
  cat > "$DATA_DIR/settings.ini" <<INI
[General]
autoConnect=false
autoReconnect=false
autoStart=false
country=GB
mode=$mode
useSystemProxy=$use_sp
proxyInbound=mixed
proxyPort=$port
blockQuic=false
blockIpv6=false
bypassList="127.0.0.1/32,1.1.1.1/32"
logLevel=debug
connectTimeoutSec=5
tunMtu=1500
tunStack=gvisor
tunStrictRoute=true
singBoxPath=
upstreamProxy=
dnsProvider=cloudflare
INI
  cat > "$DATA_DIR/session.json" <<'JSON'
{"deviceId":"dev-ci-001","accessToken":"at-ci-001","accessTokenExpiresAt":"2035-01-01T00:00:00.000Z","refreshToken":"rt-ci-001-01234567890123456789","plan":"free","account":null,"label":"Tomato VPN Desktop (CI)"}
JSON
  chmod 600 "$DATA_DIR/session.json"
  rm -f "$DATA_DIR/sing-box.json" "$DATA_DIR/sing-box.pid" "$DATA_DIR/system-proxy.active"
}

find_tun_iface() {
  ip -o -4 addr show 2>/dev/null | awk '$4 ~ /^172\.31\.255\.1\// { print $2; exit }'
}

singbox_running_for_config() {
  local cfg="$1"
  ps -eo comm=,args= | awk -v cfg="$cfg" '
    $1 == "sing-box" && index($0, cfg) { found = 1 }
    END { exit found ? 0 : 1 }
  '
}

singbox_process_lines() {
  local cfg="$1"
  ps -eo pid=,ppid=,stat=,user=,comm=,args= | awk -v cfg="$cfg" '
    $5 == "sing-box" && index($0, cfg) { print }
  '
}

read_iface_stat() {
  local iface="$1" name="$2"
  cat "/sys/class/net/$iface/statistics/$name" 2>/dev/null || echo 0
}

run_mode() {
  local label="$1" config_mode="$2" method="$3" use_sp="$4" port="$5"
  MODE="$label"
  MODE_FAILURES=0
  local eid="$EVID/$MODE"
  local app_pid cfg controller secret api_line ready=0 status_before status_after
  local connect_out disconnect_out quit_out out
  local marker="$DATA_DIR/system-proxy.active"
  local cfg_path="$DATA_DIR/sing-box.json"

  echo "=== BEGIN linux mode $MODE (config_mode=$config_mode method=$method useSystemProxy=$use_sp port=$port) ==="
  gsettings set org.gnome.system.proxy mode none >/dev/null 2>&1 || true
  write_profile "$config_mode" "$use_sp" "$port"
  cp "$DATA_DIR/settings.ini" "$eid-settings.ini"
  cp "$DATA_DIR/session.json" "$eid-session.json"

  "$LAUNCHER" > "$LOGS/$MODE-app.log" 2>&1 &
  APP_PID=$!
  app_pid=$APP_PID

  # Wait until the GUI app owns the control socket and reports settings.
  status_before=""
  local controlled=0
  for _ in $(seq 1 120); do
    if ! kill -0 "$app_pid" 2>/dev/null; then break; fi
    out="$(CLI status 2>/dev/null || true)"
    if printf '%s' "$out" | grep -q '^Connection method:'; then
      status_before="$out"
      controlled=1
      break
    fi
    sleep 0.25
  done
  printf '%s\n' "$status_before" > "$eid-before-status.txt"
  if [ "$controlled" = 1 ]; then
    ok "app started and control socket reachable"
  else
    bad "app started and control socket reachable"
    echo "--- app log ---"
    tail -80 "$LOGS/$MODE-app.log" 2>/dev/null || true
  fi
  check_contains "before connect: connection method is $method" "$status_before" "Connection method: $method"
  check_contains "before connect: proxy inbound is mixed" "$status_before" "Proxy inbound: mixed"
  check_contains "before connect: signed in with fake CI session" "$status_before" "Signed in: yes"
  check_contains "before connect: selected country GB" "$status_before" "Country: United Kingdom (GB)"

  connect_out="$(CLI connect 2>&1 || true)"
  printf '%s\n' "$connect_out" > "$eid-connect.txt"
  if printf '%s' "$connect_out" | grep -q '^Connecting'; then
    ok "CLI connect accepted"
  else
    bad "CLI connect accepted (got: $connect_out)"
  fi

  # Engine readiness is observed through the real Clash API endpoint in the
  # generated config. A fake token does not authenticate to Tomato's gateway,
  # so the app's online Exit IP check is expected to stay connecting/problem.
  controller=""
  secret=""
  for _ in $(seq 1 80); do
    if ! kill -0 "$app_pid" 2>/dev/null; then break; fi
    if [ -f "$cfg_path" ]; then
      api_line="$(python3 - "$cfg_path" <<'PY' 2>/dev/null || true
import json, sys
try:
    c = json.load(open(sys.argv[1]))["experimental"]["clash_api"]
    print(c["external_controller"], c["secret"])
except Exception:
    pass
PY
)"
      if [ -n "$api_line" ]; then
        controller="${api_line%% *}"
        secret="${api_line#* }"
        if curl -fsS --noproxy '*' --connect-timeout 1 --max-time 1 \
          -H "Authorization: Bearer $secret" "http://$controller/version" \
          > "$eid-clash-version.json" 2>/dev/null; then
          ready=1
          break
        fi
      fi
    fi
    sleep 0.25
  done
  if [ "$ready" = 1 ]; then
    ok "sing-box ready via Clash API $controller ($(tr -d '\n' < "$eid-clash-version.json" | head -c 160))"
  else
    bad "sing-box ready via Clash API"
    echo "--- app log tail ---"
    tail -60 "$LOGS/$MODE-app.log" 2>/dev/null || true
  fi

  status_after="$(CLI status 2>&1 || true)"
  printf '%s\n' "$status_after" > "$eid-after-connect-status.txt"
  check_contains "connected status: connection method is $method" "$status_after" "Connection method: $method"
  check_contains "connected status: proxy inbound is mixed" "$status_after" "Proxy inbound: mixed"

  if [ "$ready" = 1 ]; then
    cfg="$cfg_path"
    cp "$cfg" "$eid-sing-box.json"
    local cfg_out cfg_rc
    cfg_out="$(python3 "$SCRIPT_DIR/verify_config.py" "$cfg" "$config_mode" mixed "$port" 2>&1)"
    cfg_rc=$?
    printf '%s\n' "$cfg_out" > "$eid-config-check.txt"
    if [ "$cfg_rc" -eq 0 ]; then
      ok "$cfg_out"
    else
      bad "generated sing-box config: $cfg_out"
    fi

    local proc_lines
    proc_lines="$(singbox_process_lines "$cfg")"
    printf '%s\n' "$proc_lines" > "$eid-singbox-process.txt"
    if [ -n "$proc_lines" ]; then
      ok "sing-box process running: $(printf '%s' "$proc_lines" | head -n1)"
    else
      bad "sing-box process running with generated config"
    fi
  fi

  case "$label" in
    system-proxy)
      if [ "$ready" = 1 ]; then
        local waited=0
        for _ in $(seq 1 80); do
          if [ -f "$marker" ]; then
            waited=1
            break
          fi
          sleep 0.25
        done
        if [ "$waited" = 1 ]; then
          local marker_text
          marker_text="$(tr -d '\r\n' < "$marker")"
          printf '%s\n' "$marker_text" > "$eid-marker.txt"
          check_eq "system proxy marker records port and inbound" "$port mixed" "$marker_text"
        else
          bad "system proxy marker was written"
        fi
        gsettings list-recursively org.gnome.system.proxy > "$eid-gsettings.txt" 2>&1 || true
        local v_mode v_http_host v_http_port v_https_host v_https_port v_socks_host v_socks_port v_ignore
        v_mode="$(gsettings get org.gnome.system.proxy mode 2>&1 || true)"
        v_http_host="$(gsettings get org.gnome.system.proxy.http host 2>&1 || true)"
        v_http_port="$(gsettings get org.gnome.system.proxy.http port 2>&1 || true)"
        v_https_host="$(gsettings get org.gnome.system.proxy.https host 2>&1 || true)"
        v_https_port="$(gsettings get org.gnome.system.proxy.https port 2>&1 || true)"
        v_socks_host="$(gsettings get org.gnome.system.proxy.socks host 2>&1 || true)"
        v_socks_port="$(gsettings get org.gnome.system.proxy.socks port 2>&1 || true)"
        v_ignore="$(gsettings get org.gnome.system.proxy ignore-hosts 2>&1 || true)"
        check_eq "GSettings proxy mode is manual" "'manual'" "$v_mode"
        check_eq "GSettings HTTP proxy host" "'127.0.0.1'" "$v_http_host"
        check_eq "GSettings HTTP proxy port" "$port" "$v_http_port"
        check_eq "GSettings HTTPS proxy host" "'127.0.0.1'" "$v_https_host"
        check_eq "GSettings HTTPS proxy port" "$port" "$v_https_port"
        check_eq "GSettings SOCKS proxy host" "'127.0.0.1'" "$v_socks_host"
        check_eq "GSettings SOCKS proxy port" "$port" "$v_socks_port"
        check_contains "GSettings ignore-hosts includes localhost" "$v_ignore" "'localhost'"
        check_contains "GSettings ignore-hosts includes 127.0.0.0/8" "$v_ignore" "'127.0.0.0/8'"
        check_contains "GSettings ignore-hosts includes ::1" "$v_ignore" "'::1'"

        local proxy_body
        proxy_body="$(curl -v -sS --max-time 15 -x "http://127.0.0.1:$port" \
          "http://127.0.0.1:$HTTP_PORT/hello.txt" 2> "$eid-proxy-curl.log" || true)"
        printf '%s\n' "$proxy_body" > "$eid-proxy-body.txt"
        check_eq "data path through System Proxy local inbound" "hello-through-tomato-ci" "$proxy_body"
      fi
      ;;
    proxy-server)
      if [ "$ready" = 1 ]; then
        if [ ! -e "$marker" ]; then
          ok "no system proxy marker written in Proxy Server mode"
        else
          bad "no system proxy marker written in Proxy Server mode"
        fi
        local g_mode
        g_mode="$(gsettings get org.gnome.system.proxy mode 2>&1 || true)"
        check_eq "GSettings proxy mode stays none in Proxy Server mode" "'none'" "$g_mode"
        gsettings list-recursively org.gnome.system.proxy > "$eid-gsettings.txt" 2>&1 || true

        local proxy_body
        proxy_body="$(curl -v -sS --max-time 15 -x "http://127.0.0.1:$port" \
          "http://127.0.0.1:$HTTP_PORT/hello.txt" 2> "$eid-proxy-curl.log" || true)"
        printf '%s\n' "$proxy_body" > "$eid-proxy-body.txt"
        check_eq "data path through Proxy Server local inbound" "hello-through-tomato-ci" "$proxy_body"
      fi
      ;;
    tunnel)
      if [ "$ready" = 1 ]; then
        local iface="" tun_waited=0
        for _ in $(seq 1 80); do
          iface="$(find_tun_iface)"
          if [ -n "$iface" ]; then
            tun_waited=1
            break
          fi
          sleep 0.25
        done
        if [ "$tun_waited" = 1 ]; then
          ok "TUN interface exists with 172.31.255.1/30: $iface"
          ip -br link show > "$eid-ip-link.txt" 2>&1 || true
          ip -4 addr show dev "$iface" > "$eid-ip-addr.txt" 2>&1 || true
          ip -4 route show table all > "$eid-ip-route-all.txt" 2>&1 || true
          ip -4 rule show > "$eid-ip-rule.txt" 2>&1 || true
          ip -4 route get 1.1.1.1 > "$eid-ip-route-get-1.1.1.1.txt" 2>&1 || true
          local route_get route_all
          route_get="$(cat "$eid-ip-route-get-1.1.1.1.txt")"
          route_all="$(cat "$eid-ip-route-all.txt")"
          check_contains "TUN interface has address 172.31.255.1/30" "$(cat "$eid-ip-addr.txt")" "172.31.255.1/30"
          if printf '%s' "$route_all" | grep -Fq -- "dev $iface"; then
            ok "policy route table contains route via $iface"
          else
            bad "policy route table contains route via $iface"
          fi
          check_contains "kernel route lookup for 1.1.1.1 points at TUN $iface" "$route_get" "dev $iface"

          local tx_before rx_before tx_after rx_after http_code curl_rc
          tx_before="$(read_iface_stat "$iface" tx_packets)"
          rx_before="$(read_iface_stat "$iface" rx_packets)"
          http_code="$(curl -sS --noproxy '*' --max-time 20 \
            -D "$eid-trace-headers.txt" -o "$eid-trace-body.txt" \
            -w '%{http_code}' http://1.1.1.1/cdn-cgi/trace 2> "$eid-trace-curl.err")"
          curl_rc=$?
          printf 'http_code=%s curl_rc=%s\n' "$http_code" "$curl_rc" > "$eid-trace-result.txt"
          if [ "$curl_rc" -eq 0 ] && printf '%s' "$http_code" | grep -Eq '^(200|301|302|307|308)$'; then
            ok "bypassed HTTP request through TUN completed (HTTP $http_code, rc=$curl_rc)"
          else
            bad "bypassed HTTP request through TUN completed (HTTP $http_code, rc=$curl_rc)"
          fi
          sleep 0.5
          tx_after="$(read_iface_stat "$iface" tx_packets)"
          rx_after="$(read_iface_stat "$iface" rx_packets)"
          printf 'tx_before=%s tx_after=%s rx_before=%s rx_after=%s\n' \
            "$tx_before" "$tx_after" "$rx_before" "$rx_after" > "$eid-tun-stats.txt"
          if [ "$tx_after" -gt "$tx_before" ] && [ "$rx_after" -gt "$rx_before" ]; then
            ok "TUN packet counters increased (tx $tx_before->$tx_after, rx $rx_before->$rx_after)"
          else
            bad "TUN packet counters increased (tx $tx_before->$tx_after, rx $rx_before->$rx_after)"
          fi
        else
          bad "TUN interface exists with 172.31.255.1/30"
          ip -br link show > "$eid-ip-link.txt" 2>&1 || true
        fi
      fi
      ;;
  esac

  # Disconnect and verify the app tears down the engine, interface and proxy.
  if [ -f "$DATA_DIR/sing-box.pid" ]; then
    {
      ls -l "$DATA_DIR/sing-box.pid"
      printf 'pidfile=%s\n' "$(cat "$DATA_DIR/sing-box.pid" 2>&1)"
    } > "$eid-pidfile-before-disconnect.txt" 2>&1 || true
  fi
  singbox_process_lines "$cfg_path" > "$eid-singbox-before-disconnect.txt" 2>&1 || true
  disconnect_out="$(CLI disconnect 2>&1 || true)"
  printf '%s\n' "$disconnect_out" > "$eid-disconnect.txt"

  local disconnected=0
  for _ in $(seq 1 100); do
    out="$(CLI status 2>/dev/null || true)"
    if printf '%s' "$out" | grep -q '^State: disconnected'; then
      disconnected=1
      break
    fi
    sleep 0.25
  done
  printf '%s\n' "$out" > "$eid-after-disconnect-status.txt"
  if [ "$disconnected" = 1 ]; then
    ok "app returned to disconnected state"
  else
    bad "app returned to disconnected state"
  fi

  local g_mode_final
  g_mode_final="$(gsettings get org.gnome.system.proxy mode 2>&1 || true)"
  check_eq "GSettings proxy mode is none after disconnect" "'none'" "$g_mode_final"
  gsettings list-recursively org.gnome.system.proxy > "$eid-gsettings-after.txt" 2>&1 || true
  if [ ! -e "$marker" ]; then
    ok "system proxy marker removed after disconnect"
  else
    bad "system proxy marker removed after disconnect"
  fi

  local procs_gone=0
  for _ in $(seq 1 100); do
    if ! singbox_running_for_config "$cfg_path"; then
      procs_gone=1
      break
    fi
    sleep 0.25
  done
  if [ "$procs_gone" = 1 ]; then
    ok "sing-box process stopped after disconnect"
  else
    bad "sing-box process stopped after disconnect"
    singbox_process_lines "$cfg_path" > "$eid-stuck-singbox.txt" 2>&1 || true
  fi

  if [ "$label" = "tunnel" ]; then
    local iface_gone=0
    for _ in $(seq 1 100); do
      if [ -z "$(find_tun_iface)" ]; then
        iface_gone=1
        break
      fi
      sleep 0.25
    done
    ip -br link show > "$eid-ip-link-after.txt" 2>&1 || true
    ip -4 route show table all > "$eid-ip-route-all-after.txt" 2>&1 || true
    ip -4 route get 1.1.1.1 > "$eid-ip-route-get-after.txt" 2>&1 || true
    if [ "$iface_gone" = 1 ]; then
      ok "TUN interface removed after disconnect"
    else
      bad "TUN interface removed after disconnect"
    fi
    if ip -4 route show default 2>/dev/null | grep -q .; then
      ok "normal default route restored after disconnect"
    else
      bad "normal default route restored after disconnect"
    fi
  fi

  quit_out="$(CLI quit 2>&1 || true)"
  printf '%s\n' "$quit_out" > "$eid-quit.txt"
  local app_gone=0
  for _ in $(seq 1 80); do
    if ! kill -0 "$app_pid" 2>/dev/null; then
      app_gone=1
      break
    fi
    sleep 0.25
  done
  if [ "$app_gone" = 1 ]; then
    ok "app exited after CLI quit"
  else
    bad "app exited after CLI quit"
    kill -TERM "$app_pid" 2>/dev/null || true
    sleep 1
    kill -KILL "$app_pid" 2>/dev/null || true
  fi
  wait "$app_pid" 2>/dev/null || true
  APP_PID=""

  cp "$LOGS/$MODE-app.log" "$eid-app.log" 2>/dev/null || true
  cp "$DATA_DIR/settings.ini" "$eid-settings-after.ini" 2>/dev/null || true
  cp "$DATA_DIR/sing-box.json" "$eid-sing-box-after.json" 2>/dev/null || true
  cp "$ROOT/pkexec.log" "$eid-pkexec.log" 2>/dev/null || true

  TOTAL_MODES=$((TOTAL_MODES + 1))
  if [ "$MODE_FAILURES" -eq 0 ]; then
    echo "RESULT linux $MODE PASS"
    PASSED_MODES=$((PASSED_MODES + 1))
  else
    echo "RESULT linux $MODE FAIL ($MODE_FAILURES checks failed)"
  fi
  echo "=== END linux mode $MODE ==="
}

run_mode system-proxy proxy system-proxy true 17990
run_mode proxy-server proxy proxy false 17991
run_mode tunnel tun tun false 17992

{
  echo "Platform: linux"
  echo "Launcher: $LAUNCHER"
  echo "App: $APP"
  echo "Version: $(cat "$EVID/version.txt" 2>/dev/null | tr -d '\n')"
  echo "Modes tested: $TOTAL_MODES"
  echo "Modes passed: $PASSED_MODES"
  echo "Total failing checks: $TOTAL_FAILURES"
} > "$EVID/summary.txt"
cat "$EVID/summary.txt"

if [ "$TOTAL_FAILURES" -ne 0 ] || [ "$PASSED_MODES" -ne "$TOTAL_MODES" ] || [ "$TOTAL_MODES" -ne 3 ]; then
  exit 1
fi
exit 0

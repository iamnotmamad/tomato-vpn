<p align="center">
  <img src="share/zoneblade.svg" alt="Tomato VPN" width="96" height="96">
</p>

<h1 align="center">Tomato VPN</h1>

<p align="center">
  <a href="README.fa.md">فارسی</a> — <strong>جغرافیا جرم نیست (:</strong>
</p>

Tomato VPN is an unofficial Tomato VPN client for desktop (Linux, macOS, Windows) and Android.

Tomato VPN is an HTTPS forward proxy, not a WireGuard/OpenVPN/WireShark-style VPN: the app
authenticates to `https://api.zoneblade.com`, gets a device session, and sends traffic through
`<country>.free.zoneblade.com:443` (or `.gw.zoneblade.com` on a premium plan) using TLS + HTTP
`CONNECT` with Basic auth (`<accessToken>:country-<CC>`). Both apps put a real data plane behind
that:

- **Desktop** drives the `sing-box` binary (1.12 or newer) in **System Proxy**, **Proxy Server** or **Tunnel** mode and can chain it through an upstream VPN/proxy.
- **Android** embeds `libbox` (sing-box 1.14.10) and runs it inside a `VpnService` TUN (**Tunnel** mode) with the same exit list and VPN features.

Neither app requires a Chrome/Chromium profile, browser storage or a linked account, neither shows
sign-up or premium UI, and neither displays or enforces a usage limit.

## Screenshots

| Desktop | Android |
| :---: | :---: |
| <img src="docs/screenshots/desktop.png" alt="Tomato VPN desktop app" width="640"> | <img src="docs/screenshots/android.png" alt="Tomato VPN Android app" width="280"> |

## Downloads

Prebuilt binaries are published on the [Releases](https://github.com/iamnotmamad/tomato-vpn/releases)
page. Every new commit pushed to `master`/`main` automatically builds and publishes a new version:

| Platform | Asset | Notes |
| --- | --- | --- |
| Linux x64 (installer) | `installer.sh` | One-line installer, updater and uninstaller. |
| Linux x64 (portable folder) | `TomatoVPN-<version>-linux-x64.tar.gz` | Bundles the Qt 6 runtime (including Qt WebEngine for the human check), `sing-box` 1.14.12 and `libcronet.so`. |
| Linux x64 (AppImage) | `TomatoVPN-<version>-linux-x64.AppImage` | Single-file portable build of the same bundle. |
| Windows x64 (installer) | `TomatoVPN-Setup-<version>.exe` | Inno Setup installer with Start Menu/desktop shortcuts and an uninstaller. |
| Windows x64 (portable zip) | `TomatoVPN-<version>-windows-x64.zip` | Bundles the Qt 6 runtime, `sing-box.exe` 1.14.12 and `libcronet.dll`. |
| Android | `TomatoVPN-<version>-android.apk` | Signed release APK for arm64-v8a + x86_64, Android 8.0+. |

Each release also includes `SHA256SUMS`. Verify downloads with `sha256sum -c SHA256SUMS` on
Linux, or compare `Get-FileHash <file> -Algorithm SHA256` on Windows with the matching line.

### Linux

Quick install (downloads the latest release, verifies its checksum, installs to
`~/.local/share/tomato`, and creates the `tomato` command and desktop launcher):

```bash
curl -fsSL https://raw.githubusercontent.com/iamnotmamad/tomato-vpn/master/installer.sh | bash
```

The terminal CLI is installed as `tomato` (in `~/.local/bin`; open a new terminal if it was
not already on `PATH`):

```bash
tomato                     # open the app
tomato connect             # connect using the selected country
tomato disconnect          # disconnect
tomato status              # connection, account and settings status
tomato countries --free    # list free exit countries
tomato country JP          # change the exit country
tomato update              # download and install the latest release
tomato update --check      # only check whether a newer release exists
tomato uninstall           # remove Tomato VPN (keeps settings)
tomato uninstall --purge   # also remove settings
tomato version
tomato help
```

**Linux `sing-box` library isolation:** the AppDir bundles the Qt/Qt WebEngine runtime in
`$APP_DIR/usr/lib` (needed by the app itself), but an external CGO-enabled `sing-box` binary
can require newer system libraries such as `libbrotlidec.so.1` with
`BrotliDecoderAttachDictionary`. `packaging/linux/AppRun` now exports
`ZONEBLADE_SINGBOX_LD_LIBRARY_PATH` (excluding `$APP_DIR/usr/lib`, keeping `$APP_DIR/usr/bin`
for `libcronet.so`), `src/engine.cpp` applies it only to the `sing-box` child process on Linux,
and `bin/package-linux` removes stale bundled brotli copies. This fixes an AppImage/portable
startup failure of `sing-box exited with code 127 before it was ready` without touching
connection, account or settings logic.

Portable alternatives:

```bash
# Portable folder
tar -xzf TomatoVPN-<version>-linux-x64.tar.gz
./TomatoVPN-<version>-linux-x64/AppRun

# AppImage
chmod +x TomatoVPN-<version>-linux-x64.AppImage
./TomatoVPN-<version>-linux-x64.AppImage
```

The bundle is built on Ubuntu 22.04, so it needs glibc 2.35 or newer. `sing-box` and
`libcronet.so` are found automatically next to the app. System Proxy and Proxy Server modes need
no elevation; Tunnel mode asks for authentication through `pkexec` (polkit). If FUSE is
unavailable, run the AppImage with `--appimage-extract-and-run`.

### Windows

Run `TomatoVPN-Setup-<version>.exe` from the release page and follow the installer; it installs
Tomato VPN per-user with a Start Menu shortcut, optional desktop shortcut and an uninstaller in
**Settings → Apps**. The installer and app executable use the Tomato icon.

Alternatively, extract `TomatoVPN-<version>-windows-x64.zip` and run `zoneblade.exe` from the
extracted folder, keeping all DLLs, `sing-box.exe` and `libcronet.dll` beside it.

The embedded human check uses the system WebView2 runtime, which ships with Windows 11 and
current Windows 10; if it is missing, install the Microsoft Edge WebView2 Runtime. Tunnel mode
triggers a UAC prompt.

### Automatic updates

Tomato VPN checks GitHub Releases when it starts, compares the latest release version with the
installed version, and downloads the matching Linux or Windows package automatically. A banner
and the Updates section in Settings show progress; **Restart and update** applies the package
(it re-runs the Linux installer or the Windows setup silently and relaunches). **Check for
updates** is also available in Settings. Start at login and auto-connect can be toggled in
Settings.

## Repository layout

```
src/, share/, tests/     Desktop app (Qt 6 / QML / C++17), CMake
bin/build, bin/test      Desktop Linux/macOS build + test helpers
bin/package-linux        Portable Linux tar.gz + AppImage packager
bin/build-windows        Windows build (native MSVC/MinGW or Linux MinGW cross)
bin/package-windows      Windows zip packager with sing-box + libcronet
installer.sh             Linux curl installer, updater and uninstaller
packaging/linux/         Linux AppRun, tomato CLI wrapper and packaging support
packaging/windows/       Windows icon, resource, Inno Setup installer, build notes
.github/workflows/       CI (Linux tests, Windows build) + automatic GitHub Release workflow
android/                 Android app (Kotlin, Gradle, VpnService + libbox)
```

## Desktop

### Requirements

- CMake 3.21+, a C++17 compiler, Qt 6 (Core, Gui, Network, Qml, Quick, QuickControls2; DBus and
  WebEngineQuick on Linux; Test when building the test suite). On Linux, WebEngineQuick plus
  WebChannel and Positioning are required for the embedded human check; release packages bundle
  the complete Qt WebEngine runtime (libraries, `QtWebEngineProcess`, resources and locales) so
  nothing extra needs to be installed.
- `sing-box` 1.12 or newer (the app looks for it on `PATH`, or set its path in Settings:
  `/usr/bin/sing-box`, `/usr/local/bin/sing-box`, `~/.local/bin/sing-box` and common macOS/Windows
  locations are checked; `ZONEBLADE_SINGBOX=/path/to/sing-box` overrides it). On Windows, put
  `sing-box.exe` beside `zoneblade.exe` or set its path in Settings. Release packages already bundle
  `sing-box` 1.14.12 with its `libcronet` runtime, and the app checks its own folder and `PATH`
  first.
- Linux/macOS: `pkexec` for Tunnel mode; Windows: UAC prompt

```bash
./bin/build
./bin/test          # builds, then runs the Qt test suite offscreen
ZONEBLADE_SINGBOX=/path/to/sing-box ./build/zoneblade

# Windows: run from Git Bash/MSYS2 on Windows, or cross-compile from Linux
bin/build-windows
```

Windows build details (MSVC/MinGW requirements, Qt kit layout, cross-compilation and CI artifact)
are in [`packaging/windows/README.md`](packaging/windows/README.md). The GitHub Actions
`Windows` workflow builds the app with Qt 6.8.3 and uploads the deployed runnable folder as the
`tomato-vpn-windows-x64` artifact. The `Release` workflow packages the full Windows zip with
`sing-box.exe` and `libcronet.dll` (see [Packaging and releases](#packaging-and-releases)).

Tests: `ZONEBLADE_SINGBOX=/path/to/sing-box ./bin/test` — without `ZONEBLADE_SINGBOX` the
engine tests that need a real binary are skipped. The suite covers upstream URL parsing, bypass
list parsing, free-country gating, feature configs (including `sing-box check`), live
config reloads, three connection methods, auto-connect, own-device registration and sign-out,
discarding of legacy browser-mirrored sessions (never reused), i18n catalogs and the QML UI
(locations, settings, switches, shortcuts, responsive layout and the device card).

### Connection methods

The main screen and Settings offer exactly three methods:

- **System Proxy** — `sing-box` exposes one loopback listener on `127.0.0.1:17890` by default
  (configurable in Settings and automatically moved to a free port if occupied). Its **Proxy
  inbound** can be **HTTP**, **SOCKS5** or **Mixed (HTTP + SOCKS5)**, and the main screen shows
  the active local address and port with a copy button. The app points the desktop at this
  local listener through the system proxy settings: HTTP/HTTPS use an HTTP or Mixed inbound,
  SOCKS/all_proxy use a SOCKS5 or Mixed inbound, and unsupported schemes are cleared. On Linux
  it updates GSettings (GNOME-family apps), the systemd user and D-Bus activation environments
  (apps and services launched from launchers/terminals) and the Hyprland session environment
  (keybindings and newly spawned apps), so it works on Hyprland/Omarchy as well as GNOME.
  Restart apps that were already open to pick up the new environment. On macOS it updates
  network services, on Windows the WinINet settings. It is cleared on disconnect and on the
  next launch after a crash. No elevation needed.
- **Proxy Server** — the same single local listener without touching OS settings, for apps you
  configure manually. Choose HTTP, SOCKS5 or Mixed (HTTP + SOCKS5) as **Proxy inbound**; the main
  screen shows the copyable local address and port. Apps using HTTP proxy or SOCKS5 with remote
  DNS (`socks5h://...`, "proxy DNS when using SOCKS5") work everywhere; SOCKS5 with local DNS
  resolves through the system resolver, which can return fake IPs when another VPN TUN is active
  at the same time — prefer HTTP, Mixed or remote DNS in that case.
- **Tunnel** — `sing-box` creates a TUN interface and routes all system traffic through Tomato
  VPN, with private IPs direct and DNS sniffed and hijacked into DoH through the proxy. Before
  starting, the app resolves the gateway (and any upstream proxy host) and pins a non-fake
  public IP in the config while keeping the hostname for TLS SNI. This works even when
  fixed-IP DoH is blocked, and avoids another VPN's fake-IP DNS. If the host resolver is
  unavailable or only returns fake IPs, it falls back to the fixed-IP HTTPS bootstrap (`1.1.1.1`,
  TLS name `cloudflare-dns.com`, or through the upstream hop when one is configured).
  Requires elevation: `pkexec` on Linux/macOS, UAC on Windows.

Per-app selected-apps mode has been removed. Switching exit country or changing VPN features
while connected rewrites the config and reloads `sing-box` (SIGHUP on Unix, a root-side config
watcher in elevated mode; Windows non-elevated restarts the process). On Windows in elevated
Tunnel mode, reconnect instead of switching country (the UI says so).

### Locations

The location picker shows the exit locations available for the session (featured locations first,
then alphabetical) with a search box by country name or code. A free session lists 5 locations
(GB, DE, US, JP, AU, shown as quick cards on the main screen); an upgraded session can use all
**180 Tomato VPN exit locations** through the `.gw.zoneblade.com` gateways. No sign-up or premium
UI is shown. If a saved location becomes unavailable, the app falls back to GB.

### VPN features

Every feature below is written into the generated `sing-box` config (validated with
`sing-box check` in the test suite) and applies live while connected:

- **Upstream VPN (VPN chaining)** — chain Tomato VPN through an existing SOCKS5/HTTP/HTTPS proxy
  or VPN client such as Tor, a corporate proxy, or another sing-box/OpenVPN/WireGuard client that
  exposes a local proxy. Accepts `socks5://`, `socks5h://`, `socks://`, `http://` and `https://`
  URLs with optional `user:password@` and a port (IPv6 literals in brackets). A bare
  `host:port` defaults to `socks5://`. A built-in **Tor (9050)** preset fills
  `socks5://127.0.0.1:9050`. In sing-box the Tomato VPN outbound gets `detour: "upstream"` and a
  real `socks`/`http` hop outbound is added (with TLS for `https` and credentials when present);
  credentials are never echoed back in the status line or summary. Invalid URLs are rejected in
  Settings and block connecting until fixed, and editing to an invalid value never reloads a
  working connection.
- **Block QUIC (UDP 443)** — a route rule rejects QUIC so browsers/apps fall back to TCP over
  the tunnel.
- **Block IPv6** — rejects `::/0` and, in TUN mode, sets `dns.strategy: "ipv4_only"`.
- **Bypass list** — comma/space/newline separated domains (`example.com`,
  `*.local`), IPs and CIDR ranges (`192.168.0.0/16`, `2001:db8::/32`). Matching traffic uses a
  `direct` outbound and skips Tomato VPN; invalid entries are listed in the status text and
  ignored.
- **VPN DNS** — choose the DoH resolver used in TUN mode: Cloudflare (`1.1.1.1`), Google
  (`8.8.8.8`), Quad9 (`9.9.9.9`) or AdGuard (`94.140.14.14`), always queried through the
  Tomato VPN outbound. Gateway and upstream hostnames are normally pinned to resolved public
  IPs with TLS SNI preserved; if resolution fails they fall back to a separate fixed-IP DoH
  query (`1.1.1.1` / `cloudflare-dns.com`), directly or through the configured upstream hop.
- **Auto-connect on launch** — connects immediately at startup when a valid session exists.

### Main window

The desktop overview is a dark navy dashboard matching the Arman VPN layout: a left sidebar with
the logo, **Home / Servers / Settings / Logs**, and a live current-speed
and total-traffic sparkline at the bottom; a large rounded-square power button with
status, **Latency** and **Public IP** pills; the **System Proxy / Proxy Server / Tunnel**
segmented switcher; **Connected to** and **Data** cards (including one copyable local proxy
address); and the device/VPN feature cards below. **Logs** shows the live `sing-box` output.
All dialogs (settings with the **Proxy inbound** selector and one port field, locations, help)
share the same palette.
The main screen also shows a feature summary tile for each VPN feature and opens Settings on
click. The layout adapts to small windows (the overview is checked to fit at 673×743).

### Account and registration

- **Automatic device setup** asks `POST /api/v1/devices/puzzle` for a proof-of-work challenge,
  solves it (`SHA256(challenge:nonce)` with the requested leading zero bits), and registers via
  `POST /api/v1/devices`. New installs may be rate-limited; when the puzzle endpoint returns
  403/429 the app opens `https://zoneblade.com/human-check` in an embedded WebView/QtWebEngine
  view with Cloudflare Turnstile (same site key/action as the extension) and registers with that
  token. No sign-up UI is needed.
- **If the human check cannot load on your network** (for example on some Iranian
  connections), first connect another VPN such as Arman VPN, let setup create the temporary
  device account, then disconnect the other VPN. After that first setup, Tomato VPN connects on
  its own without any external VPN.
- **This app's own device only** — no browser, Chrome profile or linked account is needed. The
  app never reads Chrome, Edge, Brave or Chromium profiles, extension storage or LevelDB files,
  and it does not import browser sessions. The tokens in `~/.local/share/zoneblade/session.json`
  are always issued to the device this app registered and are refreshed/rotated by this app. A
  Chrome-mirrored session left over from an older build is discarded at startup and never
  reused.
- **No sign-up or premium UI** — the app prepares the device automatically; free sessions can
  use 5 exit countries (GB, DE, US, JP, AU). Exit IP is verified through the active connection
  against `https://api.country.is/`. The app does not query `/api/v1/usage`, display a usage
  card, or enforce any usage limit; server-side free-tier rules still remain under Tomato VPN's
  control.

## Android

Download `TomatoVPN-<version>-android-arm64.apk` (most phones) or
`TomatoVPN-<version>-android-x86_64.apk` from the release page and install it from your
browser or with `adb install -r`. Release builds are signed with the repository's
Android signing key; each APK contains only its own engine, so the arm64 download is
about half the size of the old universal APK.

### Build

Requirements: JDK 17+ (a JDK 21 or newer runtime works; the Gradle wrapper uses Gradle 9.2.1),
Android SDK with platform 35 and build-tools 35/36, `ANDROID_HOME` (or `android/local.properties`
with `sdk.dir=...`).

Build and sign the release APK with `android/build-release.sh`; it creates or unlocks a
dedicated release keystore under `android/keystore/` (gitignored), builds
`:app:assembleRelease` (never a debug build), verifies the signature with `apksigner` and
writes `dist/TomatoVPN-<version>-android-arm64-v8a.apk` and
`dist/TomatoVPN-<version>-android-x86_64.apk`. The signing password is requested
interactively and is never written to disk. For scripting, export
`ZONEBLADE_KEYSTORE`, `ZONEBLADE_STORE_PASSWORD`, `ZONEBLADE_KEY_PASSWORD` and
`ZONEBLADE_KEY_ALIAS` and run:

```bash
android/build-release.sh
adb install -r dist/TomatoVPN-<version>-android-arm64-v8a.apk
```

Output: signed, non-debuggable per-ABI release APKs (arm64-v8a and x86_64). Debug builds are
for local development only and are not part of any release.

The `Release` workflow builds and signs the Android APK on every push using the
`ANDROID_KEYSTORE_BASE64`, `ANDROID_STORE_PASSWORD`, `ANDROID_KEY_PASSWORD` and
`ANDROID_KEY_ALIAS` repository secrets, then publishes it alongside the Linux and
Windows assets.

The engine is the prebuilt `libbox.so` from the official sing-box for Android 1.14.10 APK
(`lib/arm64-v8a/` and `lib/x86_64/`), with Java bindings generated from the sing-box 1.14.10
source in `android/app/src/main/java/`. No NDK is required to build the APK. `arm64-v8a` and
`x86_64` are packaged; other ABIs are not supported. `minSdk 26` (Android 8.0), `targetSdk 35`.
`go/Seq.java` is patched to call `System.loadLibrary("box")` so it loads `libbox.so`.

### Behaviour

- **Automatic device setup** registers via the same puzzle flow as the desktop app, falling back
  to Turnstile on `https://zoneblade.com/human-check` in an in-app `WebView` when the puzzle
  endpoint is rate-limited (403/429). No Chrome profile, sign-up screen or linked account is
  needed. If the human check cannot load on your network, first connect another VPN such as
  Arman VPN, let setup create the temporary device account, then disconnect it; afterwards
  Tomato VPN connects on its own. All settings live in the separate **Settings** tab at the
  bottom of the app.
- **Connect** asks for Android VPN consent (`VpnService.prepare`), starts a foreground
  `VpnService` with `FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED`, and runs libbox with a TUN inbound
  (`172.31.255.1/30`, auto/strict route, mixed stack, MTU 1500), DoH routed through the proxy
  (Cloudflare `1.1.1.1` by default; Google, Quad9 or AdGuard selectable in VPN features), private
  IPs direct, everything else through the Tomato VPN HTTP outbound. Proxy hostnames are resolved
  on the JVM side and passed to sing-box as IP addresses with TLS SNI set to the hostname;
  outbound sockets are `protect()`ed. IPv6 zone ids from Java interface addresses are stripped
  before passing prefixes to libbox.
- **Disconnect** closes the service, tun and notification. The notification has a Disconnect
  action; revoking the VPN from Android settings also stops the app cleanly.
- **Locations** — the searchable picker lists the locations available for the session: 5 free
  countries (GB, DE, US, JP, AU) or all 180 for an upgraded session, with no Premium labels or
  upsell UI. A saved location unavailable on a free session falls back to GB. Switching country
  while connected reloads libbox with the new config (`startOrReloadService`); busy/slow
  markers come from `/api/v1/devices/current`.
- **VPN features** — Android applies the same upstream chaining (SOCKS5/HTTP/HTTPS hop resolved on
  the JVM side and passed as an IP, with TLS SNI retained for HTTPS), Block QUIC, Block IPv6
  (`ipv4_only` DNS), bypass list and DoH provider (Cloudflare/Google/Quad9/AdGuard) to the
  libbox TUN config. Changing a feature reloads the running VPN. Auto-connect on launch connects
  automatically when VPN consent is already granted.
- **No per-app selected-apps mode** — Android always routes all apps through the TUN tunnel;
  per-app allowlist/denylist UI, preferences and TUN package rules were removed. The bypass list
  remains for domains and IP ranges.
- **Device session** uses `/api/v1/devices/current` silently; there is no usage-limit screen, no
  `/api/v1/usage` call and no sign-up/premium UI. Access tokens are refreshed automatically;
  sign-out/revocation clears local state.
- The app's own traffic is inside the VPN (only libbox's outbound socket is protected), so the
  exit-IP check against `https://api.country.is/` sees the real exit.
- Access tokens are refreshed proactively (on connect with a 60 s safety margin and by a service
  ticker every 5 minutes when under 15 minutes remain); the rotated token triggers a config
  reload, and 401 signs the device out while 403 marks it suspended.

### Tomato UI (Android)

The Android view layer (`MainActivity.kt`, `Localization.kt`, `Session.kt`, and the
`zb_ic_*` vector icons in `android/app/src/main/res/drawable/`) was rebuilt to match the fixed
dark Tomato reference layout in Persian RTL. Only the UI/skin was replaced; connection,
sing-box/libbox, account, registration, and settings logic are unchanged.

- **Theme and navigation:** fixed dark Tomato palette (`#151519` background, `#1C1D21` cards,
  `#32343A` thin borders, `#EDEBED` text, `#E02F1F` tomato-red accent only; no Arman blue,
  gradients, or heavy shadows). Rounded cards with thin borders, native minimal look, every
  text paired with an icon, and no onboarding/welcome screens. Bottom navigation has exactly
  two icon tabs — «خانه» and «تنظیمات» — and respects system bars/gesture insets so it is
  never clipped (`targetSdk 35`).
- **Home (single non-scrolling screen):** narrow header with only the Tomato logo and
  «Tomato VPN»; a flat circular red power button over the dotted world map; «قطع» status and
  «برای اتصال ضربه بزنید» subtitle; a static «تونل» (Tunnel) mode card and one description line;
  location card (pin, «لوکیشن», «لوکیشن پیشنهادی», chevron) opening the Servers page; and volume
  card (infinity, «حجم», «نامحدود», chevron). No per-app mode selector, country quick grid,
  separate public-IP card, or giant connect card.
- **Connection states:** first tap shows «در حال اتصال»; a second tap cancels immediately.
  «متصل» is shown only after the public exit IP is verified. If no IP arrives within 10 seconds,
  the status becomes «مشکل اتصال» with a retry hint.
- **Servers page:** the entire page, including the «سرورها» back header, scrolls together.
  «خودکار» has «پیشنهادی» and «سریع‌ترین» rows (icon, description, ping pill, radio) and
  auto-selects the lowest-ping server. «لوکیشن‌ها» shows «در حال تست… ممکن است یک دقیقه طول
  بکشد» with a «توقف» button and progress bar, then flag, country name, ping pill, and radio
  for each location. Only locations available for the session are shown; no Premium labels or
  upsell. No bottom nav.
- **Settings page:** «تنظیمات» title and search field with icon; scrolling content above the
  fixed bottom nav. Groups: «عمومی» (general, servers), «شبکه» (connection, routing, DNS), and
  «برنامه» (about). The general page has language selection, auto-connect, check update, and a
  red reset row with confirmation; there is no sign-up, account or premium row.
- **Settings subpages:** each row opens its own back-arrow screen with card-like groups and
  icon + text + switch/chevron/value rows: عمومی (language, auto-connect, updates, reset),
  سرورها (auto mode, ping on open, retest), اتصال (connection behavior, upstream proxy,
  save), مسیریابی (network options and bypass list only — no routing-mode or app picker), DNS
  (custom DNS and providers), and درباره. No bottom nav on subpages.
- **Performance:** Settings builds its lightweight rows without heavy work on open; there is no
  launchable-app enumeration or per-app picker.

### Android notes and verification

- Verified live on an x86_64 Android emulator with a signed, non-debuggable release APK: the APK
  installs, connects the VPN with consent, starts libbox on the TUN interface and reports the real
  exit IP through `https://api.country.is/` once traffic is routed through the Tomato VPN HTTPS
  proxy. Android runs a single all-apps TUN tunnel with no per-app filtering. The arm64-v8a
  runtime was not available in that environment, though its `libbox.so` comes from the same
  official 1.14.10 build.
- Registration is puzzle-first. When the server rate-limits new installs, the Cloudflare
  Turnstile human check is shown inside the app's WebView (not Chrome) and still has to be
  completed; Cloudflare availability is outside the app's control.
- Neither desktop nor Android imports Chrome or other browser-profile sessions; both register
  and manage their own device automatically and show no sign-up or premium UI.

## Packaging and releases

- `bin/package-linux` builds a Release binary, stages an AppDir with `linuxdeploy` and
  `linuxdeploy-plugin-qt` (downloaded to `build/tools/` on first use), bundles `sing-box` 1.14.12
  (`sing-box`, `libcronet.so` and its license), and writes
  `dist/TomatoVPN-<version>-linux-x64.tar.gz` and
  `dist/TomatoVPN-<version>-linux-x64.AppImage`. Set `ZONEBLADE_SKIP_BUILD=1` to reuse an
  existing Release build, `ZONEBLADE_SINGBOX_DIR` to use an already-extracted sing-box folder,
  or `ZONEBLADE_SKIP_APPIMAGE=1` to build only the tarball.
- `bin/build-windows` builds `zoneblade.exe` and runs `windeployqt` on Windows;
  `bin/package-windows` adds `sing-box.exe`, `libcronet.dll`, the sing-box license, `README.md`
  and the project license, then writes `dist/TomatoVPN-<version>-windows-x64.zip`. Point
  `ZONEBLADE_WIN_BUNDLE_DIR` at a deployed app folder and `ZONEBLADE_SINGBOX_DIR` at a folder
  with `sing-box.exe`, `libcronet.dll` and `LICENSE` if they are not in the default locations.
- `.github/workflows/release.yml` runs on every push to `master`/`main` and on manual
  dispatch. It builds the Linux, Windows and signed Android packages, generates
  `SHA256SUMS`, and publishes a GitHub Release whose version is
  `major.minor.(base_patch + commit count)` from `project(zoneblade VERSION ...)` in
  `CMakeLists.txt`. It also uploads a combined `tomato-vpn-release-assets` workflow artifact.

```bash
# Reproduce a local release (the Windows zip needs a deployed Windows build):
./bin/package-linux
./bin/package-windows
```

## Notes on the Tomato VPN service

- Tomato VPN connects through a third-party proxy service; this project is not affiliated with it.
  Use it for personal use in line with the service's terms.
- The `JP` exit has been observed to fail from some networks (DNS returns a different host or
  connections reset/time out); GB/DE/US/AU were verified live from this environment, and GB was
  also verified through the Android emulator.
- Free tier: 1 device session per install and 5 exit countries. Any monthly usage limit is
  enforced by Tomato VPN's server, not by this client; the client does not query or display it.

## Third-party components and license

- This project's own code is MIT licensed (see `LICENSE`).
- Desktop release packages bundle `sing-box` 1.14.12 and its `libcronet` runtime (GPL-3.0, see
  `LICENSE-sing-box.txt` in each package). Source for those components is available from the
  [sing-box project](https://github.com/SagerNet/sing-box).
- Android embeds prebuilt `libbox.so` for `arm64-v8a` and `x86_64` plus generated bindings from
  sing-box / sing-box for Android 1.14.10 (GPL-3.0). Source for those components is available
  from the sing-box project.

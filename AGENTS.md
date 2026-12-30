# AGENTS.md

Tomato VPN has two independent implementations of the same service: a Qt 6/C++17/QML desktop app and a Kotlin Android app. Both drive sing-box/libbox to tunnel through the Tomato VPN HTTPS proxy; neither implementation shares code with the other.

## Names and versioning

- The product is **Tomato VPN**, but internal identifiers remain `zoneblade` (CMake project/target/binary, app name, desktop file/icon, data dir `~/.local/share/zoneblade`, Android namespace/applicationId `io.zoneblade.android`). Do not rename these; doing so breaks sessions, updater, CLI and packaging.
- Desktop version source of truth is `project(zoneblade VERSION ...)` in `CMakeLists.txt`. The release workflow adds the commit count to the patch for branch pushes, validates `v*` tags against this base, and rewrites the version during builds. Android `versionName`/`versionCode` live separately in `android/app/build.gradle.kts`. Do not bump versions unless asked.

## Desktop build and tests

- `./bin/build` configures/builds Release into `build/`. `./bin/test` always rebuilds, then runs ctest with `QT_QPA_PLATFORM=offscreen`.
- Single test: `./bin/test -R <regex>` (or after building, `QT_QPA_PLATFORM=offscreen ./build/zoneblade_tests <slotName>`). `./bin/test -V` shows each Qt test function.
- Without `ZONEBLADE_SINGBOX=/path/to/sing-box`, sing-box integration tests skip; use sing-box 1.12+ (CI packages 1.14.12). Config tests run `sing-box check`.
- The suite is Linux-centric and `bin/build-windows` defaults `ZONEBLADE_BUILD_TESTS=OFF`. To reproduce CI's full run, use a non-root user in a second group, `LANG=en_US.UTF-8`, and `dbus-run-session -- ./bin/test`. Tests fake desktop tools on `PATH` and load the real `qrc:/Main.qml` offscreen.

## Desktop architecture and quirks

- CMake globs `src/*.cpp src/*.h` into `zoneblade_core` (excluding `main.cpp`) with `CONFIGURE_DEPENDS`; new C++ files need no CMake edit. New QML files, icons, fonts or catalogs must still be added to `src/resources.qrc`, which the tests also compile and load.
- `src/main.cpp` creates `Backend`, `Translator` and `Theme` as QML context properties and only runs QML; CLI/control-socket paths enter via `runCli`/`ControlServer` in `src/cli.cpp` (`tomato-vpn-<uid>`, overridable with `TOMATO_CONTROL_SOCKET`).
- Engine reloads sing-box by rewriting its config and sending SIGHUP (Unix) because the Clash API's `PUT /configs` is a no-op; elevated TUN uses a root-side config watcher, and non-elevated Windows restarts the process.
- Linux AppDir/AppImage runs external sing-box with `ZONEBLADE_SINGBOX_LD_LIBRARY_PATH` (set by `packaging/linux/AppRun`) so bundled Qt libraries are not inherited by sing-box. Keep `AppRun`, `src/engine.cpp` and `bin/package-linux` in sync if changing library paths.
- Windows uses a native WebView2 window (`src/windows/`, bundled headers in `third_party/webview2`) instead of Qt WebEngine. Linux requires Qt WebEngineQuick and `bin/package-linux` deliberately fails if the WebEngine runtime is not fully bundled.

## i18n

- Desktop catalogs are flat JSON maps in `src/i18n/` (`en.json`, `da.json`, `fa.json`) registered in `resources.qrc`. Tests enforce that `en.json` exactly matches every literal passed to `qsTr()`/`tr()` in `src/` (counted strings use `{"one": ..., "other": ...}`) and validate every catalog's keys, placeholders and plural categories. Adding UI text without updating `en.json` breaks tests.
- Android localization is separate (`Localization.kt` and Android resources); it is not generated from the desktop catalogs.

## Android

- Use `android/build-release.sh` for release builds; it builds signed, non-debuggable per-ABI APKs (`arm64-v8a`, `x86_64`) into `dist/`, validates them with `apksigner`, and prompts for the keystore password or accepts `ZONEBLADE_KEYSTORE`, `ZONEBLADE_STORE_PASSWORD`, `ZONEBLADE_KEY_PASSWORD`, `ZONEBLADE_KEY_ALIAS`. Never write the password to disk. Run `./gradlew` directly only for local development; the script uses `--offline`.
- Requirements: JDK 17+, Android SDK platform 35/build-tools 35+, `ANDROID_HOME` or `android/local.properties`. No NDK is needed: `libbox.so` is prebuilt under `jniLibs/` and Java bindings are generated/vendored.
- `android/app/src/main/java/io/zoneblade/android/` holds the app; `Countries.kt`, `VpnFeatures.kt` and `ZoneBladeVpnService.kt` duplicate protocol/config logic from desktop (e.g. free countries and 180-country list). Protocol or feature changes usually need updates in both apps.
- `android.useAndroidX=false` is intentional; the UI is built programmatically in `MainActivity.kt`.

## Packaging and CI

- Linux: `bin/package-linux` (tarball + AppImage, plus bundled sing-box/WebEngine). Windows: `bin/build-windows` then `bin/package-windows`; see `packaging/windows/README.md` for Qt/MSVC/MinGW/cross-compile setup.
- Every push to `master`/`main` triggers `.github/workflows/release.yml`, which computes a new version, builds Linux/Windows/signed Android artifacts, generates `SHA256SUMS` and publishes a GitHub Release. `Test` runs on Arch Linux as a non-root user; `Windows` builds the staged app.
- `build/`, `dist/`, Android build outputs and keystores are gitignored/untracked outputs; do not commit them.

Behavioral details, supported features and user data layout are documented in `README.md`; Windows build details in `packaging/windows/README.md`.

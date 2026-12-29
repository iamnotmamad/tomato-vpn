# Tomato VPN Windows build

Tomato VPN builds as a 64-bit Windows GUI app (`zoneblade.exe`) with Qt 6.8 or
newer. The app itself is `src/main.cpp` plus `zoneblade_core`. `bin/build-windows`
passes `ZONEBLADE_BUILD_TESTS=OFF` by default on Windows because the test suite
drives Linux desktop tools; pass `ZONEBLADE_BUILD_TESTS=ON` to build the tests
target anyway.

## Automatic builds (GitHub Actions)

`.github/workflows/windows.yml` runs on pull requests, pushes to `main`/`master`
and manual dispatches:

1. installs Qt 6.8.3 for MSVC 2022 x64 with `jurplel/install-qt-action`
   (aqtinstall underneath),
2. loads the MSVC x64 environment with `ilammy/msvc-dev-cmd`,
3. runs `bin/build-windows` with Ninja,
4. lets `windeployqt` copy the Qt DLLs, plugins and QML modules beside the exe,
5. uploads the runnable folder as the `tomato-vpn-windows-x64` artifact.

The artifacts are under the workflow run's **Artifacts** section. Unzip the
folder and run `zoneblade.exe`.

`.github/workflows/release.yml` runs on every commit pushed to `master`/`main`
(plus `v*` tags and manual dispatches). A version job assigns an increasing
`semver` version to each commit; the Windows job builds that version, stages the
app, runs `bin/package-windows` and publishes both
`TomatoVPN-<version>-windows-x64.zip` (Qt, `sing-box.exe`, `libcronet.dll`, licenses)
and the Inno Setup installer `TomatoVPN-Setup-<version>.exe` to GitHub Releases.
`bin/package-windows` can also be run locally against a deployed Windows folder;
when Inno Setup (`ISCC.exe`) is available it builds the installer too (set
`ZONEBLADE_ISCC` to point at `ISCC.exe`, or `ZONEBLADE_REQUIRE_INSTALLER=1` to
fail when it is missing).

## Native Windows build

Requirements: Qt 6 (MSVC 2022 64-bit or MinGW 64-bit), CMake 3.21+, and either
Visual Studio 2022 or Ninja + the matching compiler in the environment. Run
from Git Bash or an MSYS2 shell at the repository root:

```bash
# Qt found automatically via PATH / Qt6_DIR, or point at the kit explicitly:
QT_WIN_PREFIX=C:/Qt/6.8.3/msvc2022_64 bin/build-windows

# MinGW kit with Ninja:
QT_WIN_PREFIX=C:/Qt/6.8.3/mingw_64 bin/build-windows
```

`bin/build-windows` configures into `build/windows`, builds `Release`, copies
`zoneblade.exe` to `build/windows/dist/`, and runs `windeployqt --qmldir src`
there. For the Visual Studio generator it adds `-A x64`.

Useful variables:

| Variable | Meaning |
| --- | --- |
| `QT_WIN_PREFIX` | Qt 6 Windows kit prefix (also reads `QT_ROOT_DIR`) |
| `ZONEBLADE_WIN_BUILD` | build directory, default `build/windows` |
| `ZONEBLADE_WIN_DIST` | staging directory, default `<build>/dist` |
| `ZONEBLADE_WIN_GENERATOR` | CMake generator, e.g. `Ninja` or `Visual Studio 17 2022` |
| `ZONEBLADE_WIN_ARCH` | Visual Studio generator platform, default `x64` |
| `ZONEBLADE_DEPLOY=0` | skip the `dist/` copy and `windeployqt` |
| `ZONEBLADE_BUILD_TESTS=ON` | also build `zoneblade_tests.exe` (Linux-only tests) |
| `ZONEBLADE_SINGBOX_DIR` | folder with `sing-box.exe`, `libcronet.dll` and `LICENSE` to copy into `dist/` |
| `ZONEBLADE_SINGBOX_EXE` | path to a `sing-box.exe` to copy into `dist/` (also copies `libcronet.dll` and `LICENSE` from its folder when present) |
| `WINDEPLOYQT` | path to `windeployqt.exe` if it is not found next to Qt |

`bin/package-windows` reads the deployed folder from `ZONEBLADE_WIN_BUNDLE_DIR`
(default `build/windows/dist`, or the older `build/windows/zone blade`) and
the sing-box folder from `ZONEBLADE_SINGBOX_DIR` (default: downloaded to
`build/cache/sing-box-<version>-windows-amd64`), then writes
`dist/TomatoVPN-<version>-windows-x64.zip`. For example, after staging a build:

```bash
ZONEBLADE_WIN_BUNDLE_DIR="build/windows/zone blade" \
ZONEBLADE_SINGBOX_DIR="$PWD/build/cache/sing-box-1.14.12-windows-amd64" \
bin/package-windows
```

## Cross-compiling from Linux

Requirements:

- MinGW-w64 cross compiler (`x86_64-w64-mingw32-g++` and `windres`), for
  example Arch's `mingw-w64-gcc` or Debian's `g++-mingw-w64-x86-64`.
- A Qt 6 Windows **MinGW** kit. With aqtinstall:

  ```bash
  pip install aqtinstall
  aqt install-qt windows desktop 6.8.3 win64_mingw -O "$HOME/qt-win"
  ```

- A host Qt 6 installation (for `moc` and `rcc`), passed as `QT_HOST_PATH` or
  detected from `qmake6`. Match the target Qt version (6.8.3): a newer host
  `moc` can generate code that the target kit's Qt 6.8 headers do not compile.

Then:

```bash
QT_WIN_PREFIX="$HOME/qt-win/6.8.3/mingw_64" QT_HOST_PATH=/usr bin/build-windows
```

This uses `packaging/windows/toolchain-mingw64.cmake` and produces
`build/windows/zoneblade.exe` (also copied to `build/windows/dist/`).
`windeployqt.exe` is a Windows program and does not run on Linux, so the
staged folder only has the exe; run `windeployqt` on Windows (or with Wine)
before shipping it, or use the CI artifact which is already deployed.

## What ships beside the exe

- Qt 6 runtime DLLs, `platforms/qwindows.dll`, the QML modules and image/SVG
  plugins, all copied by `windeployqt`. `bin/build-windows` passes
  `--qmldir src` because the QML files are compiled into the resource file.
- `sing-box.exe`, `libcronet.dll` and `LICENSE-sing-box.txt` (sing-box 1.14.12,
  GPL-3.0). `bin/package-windows` downloads sing-box 1.14.12 automatically when
  not given `ZONEBLADE_SINGBOX_DIR`; `bin/build-windows` copies them when
  `ZONEBLADE_SINGBOX_DIR` or `ZONEBLADE_SINGBOX_EXE` is set. Keep
  `sing-box.exe` and `libcronet.dll` next to `zoneblade.exe` (the app finds
  `sing-box.exe` beside itself or on `PATH`, or via Settings / `ZONEBLADE_SINGBOX`).
- `README.md`, the project `LICENSE` and `LICENSE-sing-box.txt` are added by
  `bin/package-windows`.
- The human check opens a native WebView2 window using the system Microsoft
  Edge WebView2 runtime (part of Windows 10/11), so no Qt WebEngine DLLs are
  shipped for Windows.
- The window icon and version resource come from
  `packaging/windows/zoneblade.ico` and `zoneblade.rc.in`, configured by
  `CMakeLists.txt`. The `zoneblade` target is marked `WIN32_EXECUTABLE` so no
  console window opens.
- `packaging/windows/tomato.iss` builds the per-user Windows installer and
  uninstaller with the Tomato icon, Start Menu shortcut, optional desktop
  shortcut, and silent-update support (`/VERYSILENT /SUPPRESSMSGBOXES`).

#!/usr/bin/env bash
# Tomato VPN installer, updater and uninstaller entry point for Linux x64.
#
# One-line install:
#   curl -fsSL https://raw.githubusercontent.com/iamnotmamad/tomato-vpn/master/installer.sh | bash
#
# Options:
#   --yes, -y            Do not ask anything (default for piped installs).
#   --version <version>  Install a specific version instead of the latest release.
#   --from-file <file>   Install a local linux-x64 .tar.gz package.
#   --dir <path>         Install directory (default: ~/.local/share/tomato).
#   --bin-dir <path>     Launcher directory (default: ~/.local/bin).
#   --check              Only check whether a newer release exists.
#   --no-launch          Do not start Tomato VPN after installing.
#   --purge              With --uninstall, also delete saved settings.
#   --uninstall          Uninstall Tomato VPN (same as: tomato uninstall).
set -euo pipefail

REPO="${TOMATO_REPO:-iamnotmamad/tomato-vpn}"
INSTALL_DIR="${TOMATO_HOME:-$HOME/.local/share/tomato}"
BIN_DIR="${TOMATO_BIN_DIR:-$HOME/.local/bin}"
DATA_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/zoneblade"
DESKTOP_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICON_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor/scalable/apps"
AUTOSTART_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/autostart"

VERSION=""
FROM_FILE=""
CHECK_ONLY=0
NO_LAUNCH=0
ASSUME_YES=0
UNINSTALL=0
PURGE=0

die() {
  echo "error: $*" >&2
  exit 1
}

usage() {
  cat <<'EOF'
Tomato VPN installer for Linux x64

Usage:
  curl -fsSL https://raw.githubusercontent.com/iamnotmamad/tomato-vpn/master/installer.sh | bash

Options:
  --yes, -y            Do not prompt.
  --version <version>  Install a specific release version.
  --from-file <file>   Install a local TomatoVPN-<version>-linux-x64.tar.gz.
  --dir <path>         Install directory (default: ~/.local/share/tomato).
  --bin-dir <path>     Launcher directory (default: ~/.local/bin).
  --check              Check for a newer release without installing.
  --no-launch          Do not start Tomato VPN after installing.
  --uninstall          Uninstall Tomato VPN.
  --purge              With --uninstall, remove saved settings too.
  --help, -h           Show this help.
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --yes|-y) ASSUME_YES=1; shift ;;
    --version)
      [ $# -ge 2 ] || die "--version needs a value"
      VERSION="${2#v}"
      shift 2
      ;;
    --from-file)
      [ $# -ge 2 ] || die "--from-file needs a path"
      FROM_FILE="$2"
      shift 2
      ;;
    --dir)
      [ $# -ge 2 ] || die "--dir needs a path"
      INSTALL_DIR="$2"
      shift 2
      ;;
    --bin-dir)
      [ $# -ge 2 ] || die "--bin-dir needs a path"
      BIN_DIR="$2"
      shift 2
      ;;
    --check) CHECK_ONLY=1; shift ;;
    --no-launch) NO_LAUNCH=1; shift ;;
    --uninstall|--remove) UNINSTALL=1; shift ;;
    --purge) PURGE=1; shift ;;
    --help|-h) usage; exit 0 ;;
    *) die "unknown option: $1 (try --help)" ;;
  esac
done

case "$INSTALL_DIR" in
  "~"|"~/"*) INSTALL_DIR="$HOME${INSTALL_DIR#\~}" ;;
esac
case "$BIN_DIR" in
  "~"|"~/"*) BIN_DIR="$HOME${BIN_DIR#\~}" ;;
esac

latest_tag() {
  local url
  url="$(curl -fsSIL -o /dev/null -w '%{url_effective}' "https://github.com/$REPO/releases/latest" 2>/dev/null || true)"
  case "$url" in
    */tag/v*) printf '%s\n' "${url##*/}" ;;
    */tag/*) printf '%s\n' "${url##*/}" ;;
    *) return 1 ;;
  esac
}

installed_version() {
  if [ -f "$INSTALL_DIR/app/usr/share/tomato/VERSION" ]; then
    tr -d '[:space:]' < "$INSTALL_DIR/app/usr/share/tomato/VERSION"
  else
    printf '0\n'
  fi
}

remove_path_blocks() {
  for rc in "$HOME/.bashrc" "$HOME/.zshrc" "$HOME/.profile" "$HOME/.config/fish/config.fish"; do
    if [ -f "$rc" ] && grep -q '# >>> Tomato VPN >>>' "$rc" 2>/dev/null; then
      sed -i '/# >>> Tomato VPN >>>/,/# <<< Tomato VPN <<</d' "$rc" 2>/dev/null || true
    fi
  done
}

do_uninstall() {
  if [ "$ASSUME_YES" != 1 ] && [ -t 0 ]; then
    local answer=""
    printf 'Uninstall Tomato VPN? [y/N] '
    IFS= read -r answer || true
    case "$answer" in
      y|Y|yes|YES) ;;
      *) echo "Cancelled."; exit 0 ;;
    esac
  fi
  if [ -x "$INSTALL_DIR/app/AppRun" ]; then
    "$INSTALL_DIR/app/AppRun" --cli quit >/dev/null 2>&1 || true
  fi
  for _ in 1 2 3 4 5 6; do
    pgrep -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || break
    sleep 0.5
  done
  pkill -TERM -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || true
  sleep 0.3
  pkill -TERM -f "$INSTALL_DIR/app/usr/bin/sing-box" >/dev/null 2>&1 || true
  rm -f "$DESKTOP_DIR/zoneblade.desktop" "$DESKTOP_DIR/tomato-vpn.desktop"
  rm -f "$ICON_DIR/zoneblade.svg"
  rm -f "$AUTOSTART_DIR/zoneblade.desktop"
  rm -f "$BIN_DIR/tomato"
  rm -rf "$INSTALL_DIR/app"
  rmdir "$INSTALL_DIR" 2>/dev/null || true
  remove_path_blocks
  if [ "$PURGE" = 1 ]; then
    rm -rf "$DATA_DIR"
    echo "Tomato VPN was uninstalled and its settings were removed."
  else
    echo "Tomato VPN was uninstalled. Settings were kept in $DATA_DIR (use --purge to remove them)."
  fi
  command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$DESKTOP_DIR" >/dev/null 2>&1 || true
  exit 0
}

if [ "$UNINSTALL" = 1 ]; then
  do_uninstall
fi

if [ -z "$FROM_FILE" ] && ! command -v curl >/dev/null 2>&1; then
  die "curl is required. Install curl and run the installer again."
fi

if [ -n "$FROM_FILE" ]; then
  [ -f "$FROM_FILE" ] || die "package not found: $FROM_FILE"
  FROM_FILE="$(cd "$(dirname "$FROM_FILE")" && pwd)/$(basename "$FROM_FILE")"
  if [ -z "$VERSION" ]; then
    base="$(basename "$FROM_FILE")"
    VERSION="$(printf '%s' "$base" | sed -nE 's/^TomatoVPN-([0-9][^-]*)-linux-x64\.tar\.gz$/\1/p')"
    [ -n "$VERSION" ] || VERSION="unknown"
  fi
  TAG="v${VERSION}"
else
  if [ -n "$VERSION" ]; then
    TAG="v${VERSION}"
  else
    TAG="$(latest_tag)" || die "could not reach GitHub releases for $REPO"
    VERSION="${TAG#v}"
  fi
fi

CURRENT="$(installed_version)"
if [ "$CHECK_ONLY" = 1 ]; then
  if [ "$CURRENT" = "$VERSION" ]; then
    echo "Tomato VPN $CURRENT is up to date."
  else
    newer="$(printf '%s\n%s\n' "$CURRENT" "$VERSION" | sort -V | tail -n1)"
    if [ "$VERSION" = "$newer" ] && [ "$VERSION" != "$CURRENT" ]; then
      echo "Tomato VPN $VERSION is available (installed $CURRENT)."
    else
      echo "Tomato VPN $CURRENT is up to date."
    fi
  fi
  exit 0
fi

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/tomato-install.XXXXXX")"
STAGE=""
cleanup() {
  [ -n "$STAGE" ] && rm -rf "$STAGE" 2>/dev/null || true
  rm -rf "$TMP_DIR" 2>/dev/null || true
}
trap cleanup EXIT

ASSET_NAME="TomatoVPN-$VERSION-linux-x64.tar.gz"
if [ -n "$FROM_FILE" ]; then
  ARCHIVE="$FROM_FILE"
else
  ARCHIVE="$TMP_DIR/$ASSET_NAME"
  URL="https://github.com/$REPO/releases/download/$TAG/$ASSET_NAME"
  echo "Downloading Tomato VPN $VERSION..."
  curl -fL --retry 3 --connect-timeout 20 -o "$ARCHIVE" "$URL" || die "failed to download $URL"

  SUMS="$TMP_DIR/SHA256SUMS"
  if curl -fsSL --connect-timeout 20 -o "$SUMS" "https://github.com/$REPO/releases/download/$TAG/SHA256SUMS" 2>/dev/null; then
    if command -v sha256sum >/dev/null 2>&1; then
      expected="$(awk -v name="$ASSET_NAME" '{ n=$2; sub(/^\*/, "", n); sub(/^\.\//, "", n); if (n == name) { print $1; exit } }' "$SUMS")"
      if [ -n "$expected" ]; then
        actual="$(sha256sum "$ARCHIVE" | awk '{print $1}')"
        if [ "$expected" != "$actual" ]; then
          die "checksum verification failed for $ASSET_NAME"
        fi
        echo "Checksum verified."
      fi
    fi
  fi
fi

mkdir -p "$INSTALL_DIR"
STAGE="$(mktemp -d "$INSTALL_DIR/.stage.XXXXXX")"
tar -xzf "$ARCHIVE" -C "$STAGE" || die "failed to extract $ARCHIVE"
TOP=""
for candidate in "$STAGE"/*; do
  if [ -d "$candidate" ]; then
    TOP="$candidate"
    break
  fi
done
[ -n "$TOP" ] || die "package archive did not contain a top-level folder"
[ -x "$TOP/AppRun" ] || die "package archive is missing AppRun"
[ -x "$TOP/usr/bin/zoneblade" ] || die "package archive is missing usr/bin/zoneblade"

# Stop a running copy gracefully so its system proxy and engine are cleaned up.
if [ -x "$INSTALL_DIR/app/AppRun" ]; then
  "$INSTALL_DIR/app/AppRun" --cli quit >/dev/null 2>&1 || true
  for _ in 1 2 3 4 5 6; do
    pgrep -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || break
    sleep 0.25
  done
  # Older builds had a broken CLI quit; make sure nothing keeps running
  # from the app directory that is about to be replaced.
  if pgrep -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1; then
    pkill -TERM -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || true
    for _ in 1 2 3 4 5 6; do
      pgrep -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || break
      sleep 0.25
    done
    pkill -KILL -f "$INSTALL_DIR/app/usr/bin/zoneblade" >/dev/null 2>&1 || true
  fi
fi

rm -rf "$INSTALL_DIR/app.new" "$INSTALL_DIR/app.old"
mv "$TOP" "$INSTALL_DIR/app.new"
if [ -d "$INSTALL_DIR/app" ]; then
  mv "$INSTALL_DIR/app" "$INSTALL_DIR/app.old"
fi
mv "$INSTALL_DIR/app.new" "$INSTALL_DIR/app"
rm -rf "$INSTALL_DIR/app.old"
rm -rf "$STAGE"
STAGE=""

# Make sure every package carries the version file even if built locally.
mkdir -p "$INSTALL_DIR/app/usr/share/tomato"
if [ "$VERSION" != "unknown" ]; then
  printf '%s\n' "$VERSION" > "$INSTALL_DIR/app/usr/share/tomato/VERSION"
fi

TEMPLATE="$INSTALL_DIR/app/usr/share/tomato/tomato"
[ -f "$TEMPLATE" ] || die "package is missing usr/share/tomato/tomato"
mkdir -p "$BIN_DIR"
wrapper_content="$(<"$TEMPLATE")"
wrapper_content="${wrapper_content//@TOMATO_HOME@/$INSTALL_DIR}"
tmp_wrapper="$BIN_DIR/.tomato.tmp.$$"
printf '%s\n' "$wrapper_content" > "$tmp_wrapper"
chmod 755 "$tmp_wrapper"
mv -f "$tmp_wrapper" "$BIN_DIR/tomato"

mkdir -p "$DESKTOP_DIR" "$ICON_DIR"
exec_path="$BIN_DIR/tomato"
exec_escaped="${exec_path//\\/\\\\}"
exec_escaped="${exec_escaped//\"/\\\"}"
cat > "$DESKTOP_DIR/zoneblade.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Tomato VPN
Comment=Tomato VPN — private, simple VPN client
Exec="$exec_escaped"
Icon=zoneblade
Terminal=false
Categories=Network;Utility;
StartupWMClass=zoneblade
EOF
chmod 644 "$DESKTOP_DIR/zoneblade.desktop"
if [ -f "$INSTALL_DIR/app/usr/share/icons/hicolor/scalable/apps/zoneblade.svg" ]; then
  cp -f "$INSTALL_DIR/app/usr/share/icons/hicolor/scalable/apps/zoneblade.svg" "$ICON_DIR/zoneblade.svg"
  chmod 644 "$ICON_DIR/zoneblade.svg"
fi
# Remove the old desktop entry name if an earlier build created it.
rm -f "$DESKTOP_DIR/tomato-vpn.desktop"
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$DESKTOP_DIR" >/dev/null 2>&1 || true

# Make the `tomato` command available in new terminals when ~/.local/bin is
# not already on PATH.
if ! case ":$PATH:" in *":$BIN_DIR:"*) true ;; *) false ;; esac; then
  added=0
  for rc in "$HOME/.bashrc" "$HOME/.zshrc"; do
    if [ -f "$rc" ]; then
      if ! grep -q '# >>> Tomato VPN >>>' "$rc" 2>/dev/null; then
        printf '\n# >>> Tomato VPN >>>\nexport PATH="%s:$PATH"\n# <<< Tomato VPN <<<\n' "$BIN_DIR" >> "$rc"
      fi
      added=1
    fi
  done
  if [ -f "$HOME/.profile" ] && ! grep -q '# >>> Tomato VPN >>>' "$HOME/.profile" 2>/dev/null; then
    printf '\n# >>> Tomato VPN >>>\nexport PATH="%s:$PATH"\n# <<< Tomato VPN <<<\n' "$BIN_DIR" >> "$HOME/.profile"
    added=1
  fi
  if [ "$added" = 0 ]; then
    printf '\n# >>> Tomato VPN >>>\nexport PATH="%s:$PATH"\n# <<< Tomato VPN <<<\n' "$BIN_DIR" >> "$HOME/.bashrc"
  fi
  if [ -d "$HOME/.config/fish" ]; then
    fish_rc="$HOME/.config/fish/config.fish"
    if [ -f "$fish_rc" ] && ! grep -q '# >>> Tomato VPN >>>' "$fish_rc" 2>/dev/null; then
      printf '\n# >>> Tomato VPN >>>\nfish_add_path -g "%s"\n# <<< Tomato VPN <<<\n' "$BIN_DIR" >> "$fish_rc"
    fi
  fi
  echo "Added $BIN_DIR to PATH in your shell profile. Open a new terminal to use the tomato command."
fi

echo "Tomato VPN $VERSION installed in $INSTALL_DIR"
echo "Run the app: tomato"
echo "CLI help:    tomato help"
echo "Update:      tomato update"
echo "Uninstall:   tomato uninstall"

if [ "$NO_LAUNCH" != 1 ] && [ "${TOMATO_NO_LAUNCH:-0}" != 1 ]; then
  ( nohup "$BIN_DIR/tomato" >/dev/null 2>&1 & )
fi

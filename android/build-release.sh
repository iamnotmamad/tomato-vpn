#!/usr/bin/env bash
# Build and sign the Tomato VPN Android release APK.
# The signing password is entered manually in the terminal and is never
# written to disk or passed on a command line.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
LEGACY_KEYSTORE="$SCRIPT_DIR/keystore/tomato-release.jks"
KEYSTORE="${ZONEBLADE_KEYSTORE:-${TOMATO_KEYSTORE:-}}"
if [[ -z "$KEYSTORE" ]]; then
    if [[ -f "$SCRIPT_DIR/keystore/zoneblade-release.jks" ]]; then
        KEYSTORE="$SCRIPT_DIR/keystore/zoneblade-release.jks"
    elif [[ -f "$LEGACY_KEYSTORE" ]]; then
        KEYSTORE="$LEGACY_KEYSTORE"
    else
        KEYSTORE="$SCRIPT_DIR/keystore/zoneblade-release.jks"
    fi
fi
if [[ -n "${ZONEBLADE_KEY_ALIAS:-}" ]]; then
    KEY_ALIAS="$ZONEBLADE_KEY_ALIAS"
elif [[ -n "${TOMATO_KEY_ALIAS:-}" ]]; then
    KEY_ALIAS="$TOMATO_KEY_ALIAS"
elif [[ "$KEYSTORE" == "$LEGACY_KEYSTORE" ]]; then
    KEY_ALIAS="tomato"
else
    KEY_ALIAS="zoneblade"
fi
STORE_PASSWORD="${ZONEBLADE_STORE_PASSWORD:-${TOMATO_STORE_PASSWORD:-}}"
DIST_DIR="$REPO_DIR/dist"
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"

bold() { printf '\033[1m%s\033[0m\n' "$*"; }
fail() {
    printf '\n\033[31mRelease build failed:\033[0m %s\n' "$*" >&2
    exit 1
}

bold "Tomato VPN — release build & signing"
echo "Keystore: $KEYSTORE"
echo

PASS=""
if [[ ! -f "$KEYSTORE" ]]; then
    echo "No release keystore found yet. A new one will be created now."
    if [[ -n "$STORE_PASSWORD" ]]; then
        PASS="$STORE_PASSWORD"
        [[ ${#PASS} -ge 6 ]] || fail "The signing password must be at least 6 characters."
    else
        while true; do
            read -rsp "Choose a signing password (min 6 characters, hidden): " PASS
            echo
            read -rsp "Repeat the signing password: " PASS2
            echo
            if [[ "$PASS" != "$PASS2" ]]; then
                echo "Passwords do not match. Please try again."
                continue
            fi
            if [[ ${#PASS} -lt 6 ]]; then
                echo "The signing password must be at least 6 characters. Please try again."
                continue
            fi
            unset PASS2
            break
        done
    fi
    mkdir -p "$(dirname "$KEYSTORE")"
    echo "Creating a 4096-bit RSA release keystore..."
    if ! env ZONEBLADE_STORE_PASSWORD="$PASS" keytool -genkeypair \
        -keystore "$KEYSTORE" \
        -storetype PKCS12 \
        -alias "$KEY_ALIAS" \
        -keyalg RSA \
        -keysize 4096 \
        -validity 10000 \
        -dname "CN=Tomato VPN, OU=Tomato VPN, O=Tomato VPN, C=IR" \
        -storepass:env ZONEBLADE_STORE_PASSWORD \
        -keypass:env ZONEBLADE_STORE_PASSWORD >/dev/null 2>&1; then
        rm -f "$KEYSTORE"
        fail "Could not create the release keystore."
    fi
    echo "Keystore created. Keep it safe — future updates must use the same keystore."
    echo
else
    echo "Using the existing release keystore."
    if [[ -n "$STORE_PASSWORD" ]]; then
        PASS="$STORE_PASSWORD"
        env ZONEBLADE_STORE_PASSWORD="$PASS" keytool -list \
            -keystore "$KEYSTORE" \
            -storetype PKCS12 \
            -alias "$KEY_ALIAS" \
            -storepass:env ZONEBLADE_STORE_PASSWORD >/dev/null 2>&1 \
            || fail "Wrong signing password or keystore alias '$KEY_ALIAS' not found."
    else
        attempts=0
        while true; do
            attempts=$((attempts + 1))
            read -rsp "Enter the release signing password (hidden): " PASS
            echo
            if env ZONEBLADE_STORE_PASSWORD="$PASS" keytool -list \
                -keystore "$KEYSTORE" \
                -storetype PKCS12 \
                -alias "$KEY_ALIAS" \
                -storepass:env ZONEBLADE_STORE_PASSWORD >/dev/null 2>&1; then
                break
            fi
            PASS=""
            if [[ $attempts -ge 3 ]]; then
                fail "Wrong signing password or keystore alias '$KEY_ALIAS' not found."
            fi
            echo "That password did not unlock the keystore. Please try again."
        done
    fi
    echo
fi

cd "$SCRIPT_DIR"
echo "Building the signed release APK offline..."
if ! env \
    ZONEBLADE_KEYSTORE="$KEYSTORE" \
    ZONEBLADE_STORE_PASSWORD="$PASS" \
    ZONEBLADE_KEY_PASSWORD="$PASS" \
    ZONEBLADE_KEY_ALIAS="$KEY_ALIAS" \
    ./gradlew --offline --no-daemon :app:assembleRelease; then
    unset PASS
    fail "Gradle release build failed."
fi
unset PASS

RELEASE_DIR="$SCRIPT_DIR/app/build/outputs/apk/release"

VERSION="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$SCRIPT_DIR/app/build.gradle.kts" | head -n1)"
[[ -n "$VERSION" ]] || VERSION="0.2.0"

APKSIGNER=""
for candidate in "$SDK_DIR/build-tools/36.0.0/apksigner" "$SDK_DIR"/build-tools/*/apksigner; do
    if [[ -x "$candidate" ]]; then
        APKSIGNER="$candidate"
        break
    fi
done
[[ -n "$APKSIGNER" ]] || fail "apksigner was not found under $SDK_DIR/build-tools."

# The app builds one signed APK per ABI (no universal APK).
shopt -s nullglob
APKS=("$RELEASE_DIR"/app-*-release.apk)
if [[ ${#APKS[@]} -eq 0 ]]; then
    APKS=("$RELEASE_DIR/app-release.apk")
fi
[[ -f "${APKS[0]}" ]] || fail "No signed release APK was produced in $RELEASE_DIR"

mkdir -p "$DIST_DIR"
echo
bold "Done! Signed release APKs:"
for APK in "${APKS[@]}"; do
    echo "Verifying the APK signature: $(basename "$APK")..."
    SIGN_LOG="$(mktemp)"
    if ! "$APKSIGNER" verify --verbose --print-certs "$APK" >/dev/null 2>"$SIGN_LOG"; then
        cat "$SIGN_LOG" >&2
        rm -f "$SIGN_LOG"
        fail "APK signature verification failed for $APK."
    fi
    rm -f "$SIGN_LOG"

    APK_NAME="$(basename "$APK")"
    ABI="$(printf '%s\n' "$APK_NAME" | sed -nE 's/^app-([a-zA-Z0-9_-]+)-release\.apk$/\1/p')"
    if [[ -z "$ABI" ]]; then
        OUT="$DIST_DIR/TomatoVPN-${VERSION}-android.apk"
    else
        OUT="$DIST_DIR/TomatoVPN-${VERSION}-android-${ABI}.apk"
    fi
    cp -f "$APK" "$OUT"
    echo "  $OUT"
    echo "  Size:   $(du -h "$OUT" | cut -f1)"
    echo "  SHA256: $(sha256sum "$OUT" | cut -d' ' -f1)"
done
echo
echo "Signing verified with $APKSIGNER"
# foot -H keeps the window open so the result stays visible.

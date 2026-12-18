#!/bin/bash
# SPDX-License-Identifier: LGPL-2.1-or-later
# SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors

set +x
set -euo pipefail

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
worktree_root=$(pwd -P)
git_common_dir=$(git rev-parse --path-format=absolute --git-common-dir)
repo_root=$(dirname -- "$git_common_dir")

export JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
export ANDROID_HOME='/Users/agent/Library/Android/sdk'
export BUILD_ABI=arm64-v8a
export SIGN_KEY_FILE="$repo_root/build/local-release-20260907.jks"
export SIGN_KEY_ALIAS=local-release-20260907
unset SIGN_KEY_BASE64 SIGN_KEY_PWD

expected_cert='19:AE:E1:47:08:03:82:26:FB:5C:FE:25:17:46:C3:CF:42:E3:59:13:17:EE:F6:B4:FB:4D:C2:B0:95:76:4A:49'
expected_digest=$(printf '%s' "$expected_cert" | tr -d ':' | tr '[:upper:]' '[:lower:]')

[[ -f "$SIGN_KEY_FILE" ]] || fail "Release keystore missing: $SIGN_KEY_FILE"
if ! signing_password=$(security find-generic-password -w -s fcitx5-android-voice-local-release-20260907 2>/dev/null) ||
    [[ -z "$signing_password" ]]; then
    fail 'Could not read the release signing password from macOS Keychain.'
fi

if ! keystore_digest=$(
    SIGN_KEY_PWD="$signing_password" "$JAVA_HOME/bin/keytool" -exportcert \
        -keystore "$SIGN_KEY_FILE" -alias "$SIGN_KEY_ALIAS" -storepass:env SIGN_KEY_PWD 2>/dev/null |
        shasum -a 256 | awk '{print $1}'
); then
    fail 'Could not read the release certificate from the keystore.'
fi
[[ "$keystore_digest" = "$expected_digest" ]] || fail 'Release keystore certificate SHA-256 mismatch.'

SIGN_KEY_PWD="$signing_password" ./gradlew :app:assembleRelease "$@" --no-configuration-cache
unset signing_password

output_dir="$worktree_root/app/build/outputs/apk/release"
metadata="$output_dir/output-metadata.json"
abi=$(plutil -extract elements.0.filters.0.value raw -o - "$metadata") ||
    fail 'Could not read the release APK ABI from Gradle output metadata.'
[[ "$abi" = "$BUILD_ABI" ]] || fail "Expected a $BUILD_ABI release APK, found $abi."
apk_name=$(plutil -extract elements.0.outputFile raw -o - "$metadata") ||
    fail 'Could not read the release APK filename from Gradle output metadata.'
case "$apk_name" in
    *-unsigned.apk) fail "Gradle produced an unsigned APK: $apk_name" ;;
    *.apk) ;;
    *) fail "Gradle output is not an APK: $apk_name" ;;
esac
apk="$output_dir/$apk_name"
[[ -f "$apk" ]] || fail "Release APK missing: $apk"

apksigner=$(find "$ANDROID_HOME/build-tools" -type f -name apksigner | sort -V | tail -n 1)
[[ -x "$apksigner" ]] || fail 'Could not find apksigner in the Android SDK build tools.'
certs=$("$apksigner" verify --print-certs "$apk") || fail "APK signature verification failed: $apk"
apk_cert=$(printf '%s\n' "$certs" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: / {print $NF}')
[[ "$apk_cert" = "$expected_digest" ]] || fail 'Release APK signer certificate SHA-256 mismatch.'

printf 'Signed APK: %s\nCertificate SHA-256: %s\nAPK SHA-256: ' "$apk" "$expected_cert"
shasum -a 256 < "$apk" | awk '{print $1}'

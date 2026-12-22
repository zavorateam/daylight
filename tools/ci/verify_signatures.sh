#!/usr/bin/env bash
set -euo pipefail

apk_path="${1:?usage: verify_signatures.sh app-release.apk app-release.aab}"
aab_path="${2:?usage: verify_signatures.sh app-release.apk app-release.aab}"
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
keystore_path="${KEYSTORE_PATH:?KEYSTORE_PATH is required}"
store_password="${STORE_PASSWORD:?STORE_PASSWORD is required}"
key_alias="${KEY_ALIAS:-upload}"

test -n "$sdk_root"
test -s "$apk_path"
test -s "$aab_path"
test -s "$keystore_path"

apksigner="$(find "$sdk_root/build-tools" -type f -name apksigner -print | sort -V | tail -n 1)"
test -x "$apksigner"

apk_output="$("$apksigner" verify --verbose --print-certs "$apk_path")"
printf '%s\n' "$apk_output"
grep -q 'Verified using v2 scheme.*true' <<<"$apk_output"

aab_output="$(jarsigner -verify -certs "$aab_path" 2>&1)"
printf '%s\n' "$aab_output"
grep -q 'jar verified' <<<"$aab_output"

expected_fingerprint="$(keytool -list -v -keystore "$keystore_path" -storepass "$store_password" -alias "$key_alias" | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1 | tr -d ':')"
apk_fingerprint="$(sed -n \
  -e 's/^Signer #1 certificate SHA-256 digest: //p' \
  -e 's/^V2 Signer: certificate SHA-256 digest: //p' \
  <<<"$apk_output" | head -n 1 | tr -d ':')"
aab_fingerprint="$(keytool -printcert -jarfile "$aab_path" | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1 | tr -d ':')"

test -n "$expected_fingerprint"
test -n "$apk_fingerprint"
test -n "$aab_fingerprint"
printf 'Expected signer SHA-256: %s\nAPK signer SHA-256: %s\nAAB signer SHA-256: %s\n' \
  "$expected_fingerprint" "$apk_fingerprint" "$aab_fingerprint"
test "${expected_fingerprint,,}" = "${apk_fingerprint,,}"
test "${expected_fingerprint,,}" = "${aab_fingerprint,,}"

printf 'Verified APK and AAB signer SHA-256 fingerprint: %s\n' "$expected_fingerprint"

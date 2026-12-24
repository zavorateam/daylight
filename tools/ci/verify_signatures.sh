#!/usr/bin/env bash
set -euo pipefail

apk_path="${1:?usage: EXPECTED_CERT_SHA256=... KEYSTORE_PATH=... STORE_PASSWORD=... verify_signatures.sh app-release.apk app-release.aab}"
aab_path="${2:?usage: verify_signatures.sh app-release.apk app-release.aab}"
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
keystore_path="${KEYSTORE_PATH:?KEYSTORE_PATH is required}"
store_password="${STORE_PASSWORD:?STORE_PASSWORD is required}"
key_alias="${KEY_ALIAS:-upload}"
expected_pinned_fingerprint="${EXPECTED_CERT_SHA256:?EXPECTED_CERT_SHA256 is required}"

test -n "$sdk_root"
test -s "$apk_path"
test -s "$aab_path"
test -s "$keystore_path"

apksigner="$(find "$sdk_root/build-tools" -type f -name apksigner -print | sort -V | tail -n 1)"
test -x "$apksigner"
aapt="$(find "$sdk_root/build-tools" -type f -name aapt -print | sort -V | tail -n 1)"
test -x "$aapt"

apk_output="$("$apksigner" verify --verbose --print-certs "$apk_path")"
printf '%s\n' "$apk_output"
min_sdk="$("$aapt" dump badging "$apk_path" | sed -n "s/^sdkVersion:'\\([0-9][0-9]*\\)'.*/\\1/p" | head -n 1)"
[[ "$min_sdk" =~ ^[1-9][0-9]*$ ]]
python3 tools/ci/verify_apk_signature_schemes.py "$min_sdk" <<<"$apk_output"

aab_output="$(jarsigner -verify -certs "$aab_path" 2>&1)"
printf '%s\n' "$aab_output"
grep -q 'jar verified' <<<"$aab_output"

expected_fingerprint="$(keytool -list -v -keystore "$keystore_path" -storepass "$store_password" -alias "$key_alias" | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1 | tr -d ':')"
expected_pinned_fingerprint="$(tr -d ':' <<<"$expected_pinned_fingerprint" | tr '[:lower:]' '[:upper:]')"
expected_fingerprint="$(tr '[:lower:]' '[:upper:]' <<<"$expected_fingerprint")"
apk_signer_fingerprints="$(sed -nE \
  -e 's/^Signer #[0-9]+ certificate SHA-256 digest: //p' \
  -e 's/^V[23]([.]1)? Signer: certificate SHA-256 digest: //p' \
  <<<"$apk_output" | tr -d ':' | tr '[:lower:]' '[:upper:]' | sort -u)"
aab_signer_fingerprints="$(keytool -printcert -jarfile "$aab_path" | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr '[:lower:]' '[:upper:]' | sort -u)"
apk_signer_count="$(printf '%s\n' "$apk_signer_fingerprints" | sed '/^$/d' | wc -l | tr -d ' ')"
aab_signer_count="$(printf '%s\n' "$aab_signer_fingerprints" | sed '/^$/d' | wc -l | tr -d ' ')"
reported_apk_signer_count="$(sed -n 's/^Number of signers: //p' <<<"$apk_output" | head -n 1)"
aab_signature_block_count="$(jar tf "$aab_path" | awk 'tolower($0) ~ /^meta-inf\/[^/]+\.(rsa|dsa|ec)$/ { count++ } END { print count + 0 }')"
apk_fingerprint="$apk_signer_fingerprints"
aab_fingerprint="$aab_signer_fingerprints"

test -n "$expected_fingerprint"
[[ "$expected_pinned_fingerprint" =~ ^[A-F0-9]{64}$ ]]
test "$apk_signer_count" -eq 1
test "$aab_signer_count" -eq 1
test "$reported_apk_signer_count" = 1
test "$aab_signature_block_count" -eq 1
printf 'Pinned signer SHA-256: %s\nKeystore signer SHA-256: %s\nAPK signer SHA-256: %s\nAAB signer SHA-256: %s\n' \
  "$expected_pinned_fingerprint" "$expected_fingerprint" "$apk_fingerprint" "$aab_fingerprint"
test "$expected_pinned_fingerprint" = "$expected_fingerprint"
test "$expected_pinned_fingerprint" = "$apk_fingerprint"
test "$expected_pinned_fingerprint" = "$aab_fingerprint"

printf 'Verified APK and AAB signer SHA-256 fingerprint against independent pin: %s\n' "$expected_pinned_fingerprint"

#!/usr/bin/env bash
set -euo pipefail

apk_path="${1:?usage: verify_release_metadata.sh path/to/app-release.apk}"
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
test -n "$sdk_root"

apkanalyzer="$(find "$sdk_root/cmdline-tools" -type f -name apkanalyzer -print | sort -V | tail -n 1)"
test -x "$apkanalyzer"

application_id="$("$apkanalyzer" manifest application-id "$apk_path")"
version_name="$("$apkanalyzer" manifest version-name "$apk_path")"
version_code="$("$apkanalyzer" manifest version-code "$apk_path")"
min_sdk="$("$apkanalyzer" manifest min-sdk "$apk_path")"
target_sdk="$("$apkanalyzer" manifest target-sdk "$apk_path")"

printf 'applicationId=%s\nversionName=%s\nversionCode=%s\nminSdk=%s\ntargetSdk=%s\n' \
  "$application_id" "$version_name" "$version_code" "$min_sdk" "$target_sdk"

test "$application_id" = "ru.zavorateam.daylightclock.vkmpzq"
test "$version_name" = "0.912.2026"
test "$version_code" = "2"
test "$min_sdk" = "24"
test "$target_sdk" = "37"

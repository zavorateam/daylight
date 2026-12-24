#!/usr/bin/env bash
set -euo pipefail

sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
test -n "$sdk_root"

avd_name="daylight-ci-api36"
system_image="system-images;android-36;google_apis;x86_64"
package_name="ru.zavorateam.daylightclock.vkmpzq"
avdmanager="$(command -v avdmanager || find "$sdk_root/cmdline-tools" -type f -name avdmanager -print | sort -V | tail -n 1)"
emulator="$(command -v emulator || find "$sdk_root" -type f -path '*/emulator/emulator' -print | head -n 1)"
test -x "$avdmanager"
test -x "$emulator"

echo no | "$avdmanager" create avd -f -n "$avd_name" -k "$system_image" --abi google_apis/x86_64
"$avdmanager" list avd | grep -F "Name: $avd_name"

emulator_log="${RUNNER_TEMP:-/tmp}/daylight-emulator.log"
"$emulator" -avd "$avd_name" \
  -no-window \
  -gpu swiftshader_indirect \
  -no-snapshot \
  -no-snapshot-save \
  -noaudio \
  -no-boot-anim \
  -no-metrics \
  -camera-back none \
  >"$emulator_log" 2>&1 &
emulator_pid=$!

restore_platform_permissions() {
  local post_notifications
  local exact_alarm_mode
  post_notifications="$(adb shell settings get global daylight_ci_restore_post_notifications | tr -d '\r')"
  exact_alarm_mode="$(adb shell settings get global daylight_ci_restore_exact_alarm_app_op | tr -d '\r')"
  if { [ -z "$post_notifications" ] || [ "$post_notifications" = "null" ]; } && \
    { [ -z "$exact_alarm_mode" ] || [ "$exact_alarm_mode" = "null" ]; }; then
    echo "No persisted instrumentation permission state; nothing to restore"
    return 0
  fi

  if ! adb get-state >/dev/null 2>&1; then
    echo "ADB device is unavailable while restoring instrumentation permissions" >&2
    return 1
  fi
  if ! adb shell pm list packages "$package_name" | grep -Fxq "package:$package_name"; then
    # Gradle may uninstall the target APK after connectedDebugAndroidTest. Android
    # removes its runtime grants and package-scoped app-ops as part of uninstall.
    adb shell settings delete global daylight_ci_restore_post_notifications || return 1
    adb shell settings delete global daylight_ci_restore_exact_alarm_app_op || return 1
    echo "Target APK was uninstalled after instrumentation; Android reset its package-scoped permission/app-op state"
    return 0
  fi

  if [ -n "$post_notifications" ] && [ "$post_notifications" != "null" ]; then
    case "$post_notifications" in
      true)
        adb shell pm grant "$package_name" android.permission.POST_NOTIFICATIONS || return 1
        expected_permission="granted"
        expected_permission_flag="true"
        ;;
      false)
        adb shell pm revoke "$package_name" android.permission.POST_NOTIFICATIONS || return 1
        expected_permission="denied"
        expected_permission_flag="false"
        ;;
      *) echo "Invalid saved POST_NOTIFICATIONS state: $post_notifications" >&2; return 1 ;;
    esac
    package_dump="$(adb shell dumpsys package "$package_name" | tr -d '\r')"
    if ! grep -Fq "android.permission.POST_NOTIFICATIONS: granted=$expected_permission_flag" <<< "$package_dump"; then
      echo "POST_NOTIFICATIONS restore mismatch: expected=$expected_permission actual permission entry missing/wrong" >&2
      return 1
    fi
  fi

  if [ -n "$exact_alarm_mode" ] && [ "$exact_alarm_mode" != "null" ]; then
    case "$exact_alarm_mode" in
      0) expected_app_op="allow" ;;
      1) expected_app_op="ignore" ;;
      2) expected_app_op="deny" ;;
      3) expected_app_op="default" ;;
      4) expected_app_op="foreground" ;;
      *) echo "Unsupported saved SCHEDULE_EXACT_ALARM app-op mode: $exact_alarm_mode" >&2; return 1 ;;
    esac
    adb shell appops set "$package_name" SCHEDULE_EXACT_ALARM "$expected_app_op" || return 1
    actual_app_op="$(adb shell appops get "$package_name" SCHEDULE_EXACT_ALARM | tr -d '\r')"
    if [ "$expected_app_op" = "default" ]; then
      # Android may omit an op in its initial/default state (AOSP AppOps contract).
      if grep -Eiq "(SCHEDULE_EXACT_ALARM|schedule_exact_alarm):" <<< "$actual_app_op" && \
        ! grep -Eiq "(SCHEDULE_EXACT_ALARM|schedule_exact_alarm):[[:space:]]*default([[:space:]]|$)" <<< "$actual_app_op"; then
        echo "SCHEDULE_EXACT_ALARM restore mismatch: expected=default actual=$actual_app_op" >&2
        return 1
      fi
    elif ! grep -Eiq "(SCHEDULE_EXACT_ALARM|schedule_exact_alarm):[[:space:]]*$expected_app_op([[:space:]]|$)" <<< "$actual_app_op"; then
      echo "SCHEDULE_EXACT_ALARM restore mismatch: expected=$expected_app_op actual=$actual_app_op" >&2
      return 1
    fi
  fi

  adb shell settings delete global daylight_ci_restore_post_notifications || return 1
  adb shell settings delete global daylight_ci_restore_exact_alarm_app_op || return 1
  echo "Restored original POST_NOTIFICATIONS and SCHEDULE_EXACT_ALARM state"
}

cleanup() {
  local exit_code=$?
  trap - EXIT
  if ! restore_platform_permissions; then
    echo "Failed to restore instrumentation platform permissions" >&2
    if [ "$exit_code" -eq 0 ]; then exit_code=1; fi
  fi
  adb emu kill >/dev/null 2>&1 || true
  kill "$emulator_pid" >/dev/null 2>&1 || true
  exit "$exit_code"
}
trap cleanup EXIT

device_ready=false
for _ in $(seq 1 120); do
  if ! kill -0 "$emulator_pid" 2>/dev/null; then
    cat "$emulator_log"
    exit 1
  fi
  if adb devices | grep -qE '^emulator-[0-9]+[[:space:]]+device$'; then
    device_ready=true
    break
  fi
  sleep 1
done
if [ "$device_ready" != true ]; then
  tail -n 200 "$emulator_log" || true
  echo "Android emulator did not register with adb" >&2
  exit 1
fi

timeout 300 adb wait-for-device
booted=false
for _ in $(seq 1 120); do
  if [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    booted=true
    break
  fi
  sleep 5
done

if [ "$booted" != true ]; then
  tail -n 200 "$emulator_log" || true
  echo "Android emulator did not finish booting" >&2
  exit 1
fi

adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell input keyevent 82 || true

if ! ./gradlew :app:connectedSideloadDebugAndroidTest --no-daemon --max-workers=2 --stacktrace; then
  adb logcat -d -v threadtime > "${RUNNER_TEMP:-/tmp}/daylight-instrumentation-logcat.txt" || true
  tail -n 500 "${RUNNER_TEMP:-/tmp}/daylight-instrumentation-logcat.txt" || true
  tail -n 200 "$emulator_log" || true
  exit 1
fi

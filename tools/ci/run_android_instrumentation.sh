#!/usr/bin/env bash
set -euo pipefail

sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
test -n "$sdk_root"

avd_name="daylight-ci-api36"
system_image="system-images;android-36;google_apis;x86_64"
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

cleanup() {
  adb emu kill >/dev/null 2>&1 || true
  kill "$emulator_pid" >/dev/null 2>&1 || true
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

if ! ./gradlew :app:connectedDebugAndroidTest --no-daemon --max-workers=2 --stacktrace; then
  adb logcat -d -v threadtime > "${RUNNER_TEMP:-/tmp}/daylight-instrumentation-logcat.txt" || true
  tail -n 500 "${RUNNER_TEMP:-/tmp}/daylight-instrumentation-logcat.txt" || true
  tail -n 200 "$emulator_log" || true
  exit 1
fi

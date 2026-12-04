#!/usr/bin/env bash
set -euo pipefail

upstream=".android-build/nuvio-mobile-1.0.1"
work=$(mktemp -d)
finish() {
  if [[ -n "${emulator_pid:-}" ]]; then
    adb emu kill >/dev/null 2>&1 || true
    kill "$emulator_pid" 2>/dev/null || true
  fi
  if [[ -f "$work/emulator.log" ]]; then tail -n 18 "$work/emulator.log"; fi
  rm -rf -- "$work"
}
trap finish EXIT

test -c /dev/kvm
sudo chmod a+rw /dev/kvm
export ANDROID_AVD_HOME="$work/avd"
mkdir -p "$ANDROID_AVD_HOME"
image="$ANDROID_HOME/system-images/android-34/default"
if [[ ! -f "$image/x86_64/source.properties" ]]; then
  curl --fail --silent --show-error --location --retry 3 --max-time 150 \
    --header 'Accept-Encoding: identity' \
    'https://dl.google.com/android/repository/sys-img/android/x86_64-34_r04.zip' --output "$work/system.zip"
  printf '%s  %s\n' 5f6a249f9bc3b1b4c459b13ce2eb646c9680bed1 "$work/system.zip" | sha1sum --check
  mkdir -p "$image"
  unzip -q "$work/system.zip" -d "$image"
fi
printf 'no\n' | avdmanager create avd --name nuvio-base --package 'system-images;android-34;default;x86_64' --device pixel_5
"$ANDROID_HOME/emulator/emulator" -avd nuvio-base -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect >"$work/emulator.log" 2>&1 &
emulator_pid=$!
timeout 150 adb wait-for-device
for _ in $(seq 1 60); do
  if [[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; then break; fi
  kill -0 "$emulator_pid"
  sleep 3
done
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
adb install "$upstream/androidApp/build/outputs/apk/full/debug/androidApp-full-debug.apk"
adb install "$upstream/androidApp/build/outputs/apk/androidTest/full/debug/androidApp-full-debug-androidTest.apk"
adb shell am start -W -n com.nuviodebug.com/com.nuvio.app.launcher.AppIconDefault | tee "$work/launch.log"
grep -Fxq 'Status: ok' <(tr -d '\r' < "$work/launch.log")
adb shell am instrument -w \
  -e class 'com.nuvio.android.NuvioTRlnsBaseTest,com.nuvio.android.SubtitlePlaybackTest' \
  com.nuviodebug.com.test/androidx.test.runner.AndroidJUnitRunner | tee "$work/instrumentation.log"
grep -Fxq 'OK (3 tests)' <(tr -d '\r' < "$work/instrumentation.log")

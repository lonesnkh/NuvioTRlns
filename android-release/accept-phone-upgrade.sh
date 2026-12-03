#!/usr/bin/env bash
set -euo pipefail

work=$(mktemp -d)
finish() {
  if [[ -n "${emulator_pid:-}" ]]; then
    adb emu kill >/dev/null 2>&1 || true
    kill "$emulator_pid" 2>/dev/null || true
  fi
  if [[ -f "$work/emulator.log" ]]; then tail -n 28 "$work/emulator.log"; fi
  rm -rf -- "$work"
}
trap finish EXIT
test -c /dev/kvm
sudo chmod a+rw /dev/kvm
export ANDROID_AVD_HOME="$work/avd"
mkdir -p "$ANDROID_AVD_HOME"
image="$ANDROID_HOME/system-images/android-34/default"
if [[ ! -f "$image/x86_64/source.properties" ]]; then
  # Android SDK repository metadata, system-images;android-34;default;x86_64 r04.
  curl --fail --silent --show-error --location --retry 3 --max-time 140 --header 'Accept-Encoding: identity' \
    'https://dl.google.com/android/repository/sys-img/android/x86_64-34_r04.zip' --output "$work/system.zip"
  printf '%s  %s\n' 5f6a249f9bc3b1b4c459b13ce2eb646c9680bed1 "$work/system.zip" | sha1sum --check
  mkdir -p "$image"
  unzip -q "$work/system.zip" -d "$image"
fi
printf 'no\n' | avdmanager create avd --name release-check \
  --package 'system-images;android-34;default;x86_64' --device pixel_5
emulator="$ANDROID_HOME/emulator/emulator"
test -x "$emulator"
"$emulator" -avd release-check -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect >"$work/emulator.log" 2>&1 &
emulator_pid=$!
kill -0 "$emulator_pid"

gradle -p android-phone --no-daemon --max-workers=2 -PphoneVersionCode=100 :app:assembleDebug :app:assembleDebugAndroidTest
cp android-phone/app/build/outputs/apk/debug/app-debug.apk "$work/old.apk"
cp android-phone/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk "$work/test.apk"
gradle -p android-phone --no-daemon --max-workers=2 -PphoneVersionCode=101 :app:assembleDebug
cp android-phone/app/build/outputs/apk/debug/app-debug.apk "$work/new.apk"

timeout 150 adb wait-for-device
for _ in $(seq 1 60); do
  if [[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; then break; fi
  kill -0 "$emulator_pid"
  sleep 3
done
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
adb install "$work/old.apk"
adb install "$work/test.apk"
instrument() {
  adb shell am instrument -w -e phase "$1" org.nuviotrlns.phone.test/androidx.test.runner.AndroidJUnitRunner |
    tee "$work/instrumentation.log"
  grep -Fq 'OK (2 tests)' "$work/instrumentation.log"
}
instrument seed

keytool -genkeypair -keystore "$work/wrong.p12" -storepass fixturepass -keypass fixturepass \
  -alias fixture -keyalg RSA -keysize 2048 -validity 30 -dname CN=CI-Fixture
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$work/wrong.p12" --ks-pass pass:fixturepass \
  --out "$work/wrong.apk" "$work/new.apk"
if adb install -r "$work/wrong.apk" >"$work/wrong.log" 2>&1; then
  echo 'Android accepted an incompatible signer' >&2; exit 1
fi
grep -Fq 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' "$work/wrong.log"
adb install -r "$work/new.apk"
instrument verify

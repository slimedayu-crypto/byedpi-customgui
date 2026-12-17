#!/usr/bin/env bash
# For a disposable GitHub-hosted Ubuntu runner. Never target an attached phone.
set -euo pipefail
image="system-images;android-33;aosp_atd;x86_64"
tools="$ANDROID_HOME/cmdline-tools/latest/bin"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
"$tools/sdkmanager" "emulator" "platform-tools" "$image" > "$RUNNER_TEMP/sdk-install.log"
# Recent command-line tools and the emulator can use different default AVD
# directories. Set the directory and the device path explicitly for both.
export ANDROID_AVD_HOME="$RUNNER_TEMP/avds"
mkdir -p "$ANDROID_AVD_HOME"
avd_path="$ANDROID_AVD_HOME/loopback.avd"
echo no | "$tools/avdmanager" create avd --force --name loopback --package "$image" --path "$avd_path"
test -s "$avd_path/config.ini"
if [ ! -s "$ANDROID_AVD_HOME/loopback.ini" ]; then
    printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-33\n' "$avd_path" > "$ANDROID_AVD_HOME/loopback.ini"
fi
emulator -list-avds | grep -Fx loopback
emulator -avd loopback -port 5554 -no-window -no-boot-anim -no-audio -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory 2048 > "$RUNNER_TEMP/emulator.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
device=(adb -s emulator-5554)
for _ in {1..120}; do
    if ! kill -0 "$pid" 2>/dev/null; then tail -60 "$RUNNER_TEMP/emulator.log"; exit 1; fi
    if [[ "$("${device[@]}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then
        "${device[@]}" install -r device-checks/ByeByeDPI-Test.apk
        "${device[@]}" install -r device-checks/ProxyChecks.apk
        "${device[@]}" shell am instrument -w io.github.romanvht.byedpi.trial.test/androidx.test.runner.AndroidJUnitRunner \
            | tee "$RUNNER_TEMP/instrumentation.log"
        grep -F 'OK (2 tests)' "$RUNNER_TEMP/instrumentation.log"
        exit
    fi
    sleep 2
done
tail -60 "$RUNNER_TEMP/emulator.log"
exit 1

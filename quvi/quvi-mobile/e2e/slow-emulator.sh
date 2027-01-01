#!/usr/bin/env bash
# The phone's link on an emulator without virtualization, as our own runner has none: e2e/slow-emulator.sh <apk> <apk, one version later>
# Android starts in about a quarter of an hour this way and ends every web view, so only the link is walked (smoke.mjs --link).
# Needs docker, a JDK, and what .github/actions/android-sdk leaves.
set -euo pipefail
apk=$(realpath "$1"); next=$(realpath "$2"); cd "$(dirname "$0")/.."
# Without Google's services: with them this pace ends Android itself.
image='system-images;android-35;aosp_atd;x86_64'
tools="$RUNNER_TEMP/cmdline-tools"
"$tools/bin/sdkmanager" --sdk_root="$ANDROID_HOME" emulator platform-tools "$image" > /dev/null
# avdmanager finds the images from where it stands itself.
mkdir -p "$ANDROID_HOME/cmdline-tools"; cp -r "$tools" "$ANDROID_HOME/cmdline-tools/latest"
export ANDROID_AVD_HOME="$RUNNER_TEMP/avd"; mkdir -p "$ANDROID_AVD_HOME"
echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd --force -n link -k "$image" -d pixel_6 > /dev/null

# The emulator loads the X libraries even without a window, and the runner has none.
libs="$RUNNER_TEMP/xlibs"; mkdir -p "$libs/deb"; . /etc/os-release
docker run --rm -v "$libs/deb:/out" "ubuntu:$VERSION_ID" sh -c 'apt-get update -qq && apt-get install -y -qq --download-only \
  -o Dir::Cache::archives=/out libx11-6 libpulse0 libnss3 libxcomposite1 libxcursor1 libxi6 libxtst6 libasound2 libgl1 libxkbfile1 > /dev/null
  chmod -R a+rwX /out'
for deb in "$libs"/deb/*.deb; do dpkg -x "$deb" "$libs/root"; done

# The host is shared: a fixed part of its processors.
ANDROID_I_WANT_MY_TCG=yes LD_LIBRARY_PATH="$libs/root/usr/lib/x86_64-linux-gnu:$libs/root/lib/x86_64-linux-gnu" \
  taskset -c 0-11 "$ANDROID_HOME/emulator/emulator" -avd link -accel off -no-window -no-audio -no-boot-anim -no-snapshot \
  -no-metrics -gpu swiftshader_indirect -memory 3072 -cores 4 > "$RUNNER_TEMP/emulator.log" 2>&1 &
emulator=$!
trap 'kill $emulator 2> /dev/null || true; adb kill-server || true' EXIT

sh() { timeout 60 adb shell "$@" 2> /dev/null | tr -d '\r' || true; }
by() { # by <seconds since the start> <what> <command...>
  local end=$1 what=$2; shift 2
  until "$@"; do
    kill -0 $emulator 2> /dev/null && [ $SECONDS -lt "$end" ] || { echo "did not happen: $what"; tail -40 "$RUNNER_TEMP/emulator.log"; exit 1; }
    sleep 5
  done
  echo "${SECONDS}s $what"
}
# Android's own watchdogs would end so slow a start. They read this when the system starts, so it starts once more.
slow() { timeout 20 adb root > /dev/null 2>&1 || true; sh setprop ro.hw_timeout_multiplier 30; [ "$(sh getprop ro.hw_timeout_multiplier)" = 30 ]; }
started() { [ "$(sh getprop sys.boot_completed)" = 1 ]; }
settled() { sh service check settings | grep -q ': found' && sh service check mount | grep -q ': found' && sh pm path android | grep -q package:; }
by 900 "the phone is told how slow it is" slow
sh stop; sleep 5; sh start
by 3000 "the phone has started" started
by 3300 "and settled" settled
sleep 60
# The image turns its screen off after a minute until an app of its own sets it to stay on, which at this pace may come later than
# that minute. Nothing turns it on again, and Android stops an app that is opened behind a dark screen.
echo "the screen: $(sh dumpsys power | grep -E 'mWakefulness=|mScreenOffTimeoutSetting=' | xargs)"
sh settings put system screen_off_timeout 2147483647
sh input keyevent KEYCODE_WAKEUP
sh settings put global hide_error_dialogs 1
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do sh settings put global $scale 0; done
sh settings put global verifier_verify_adb_installs 0

WALK_SLOW=12 node e2e/smoke.mjs "$apk" com.daquv.quring.trial --link "$next"

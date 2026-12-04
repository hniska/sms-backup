#!/usr/bin/env bash
# Makes the README screenshots on an emulator, with fake demo data.
# Usage: scripts/readme-screenshots.sh   (one emulator must be running)
# Output: docs/images/{home,settings}-{light,dark}.png
set -euo pipefail
cd "$(dirname "$0")/.."
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
PKG=se.niska.smsbackup
OUT=docs/images

# Only on an emulator: the script deletes the app data.
if [ -z "${ANDROID_SERIAL:-}" ]; then
  ANDROID_SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-/ && $2 == "device" {print $1; exit}')"
fi
case "${ANDROID_SERIAL:-}" in
  emulator-*) export ANDROID_SERIAL ;;
  *) echo "No emulator found. Start an emulator first." >&2; exit 1 ;;
esac
adb() { "$ADB" "$@"; }

echo "Install a clean app with demo data on $ANDROID_SERIAL"
adb uninstall "$PKG" >/dev/null 2>&1 || true
mise exec -- ./gradlew -q :app:installDebug :app:installDebugAndroidTest
# No network: then no backup starts and the screen shows the demo state.
adb shell cmd connectivity airplane-mode enable
adb shell dumpsys deviceidle whitelist +"$PKG" >/dev/null
adb shell am instrument -w -e demoData true -e class "$PKG.ReadmeDemoData" \
  "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | grep -q "OK (1 test)"

# Clean status bar.
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
demo enter
demo clock -e hhmm 1200
demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e mobile show -e level 4 -e datatype none -e airplane hide
demo notifications -e visible false

mkdir -p "$OUT"
# Resize to 900 px high, then cut 44 px from the top (status bar) and the bottom (navigation handle).
shot() {
  adb exec-out screencap -p > "$OUT/$1.png"
  sips -Z 900 "$OUT/$1.png" >/dev/null
  sips -c 812 405 "$OUT/$1.png" >/dev/null
}
for mode in light dark; do
  adb shell cmd uimode night "$([ "$mode" = dark ] && echo yes || echo no)" >/dev/null
  adb shell am force-stop "$PKG"
  adb shell am start -n "$PKG/.ui.MainActivity" >/dev/null
  sleep 3
  shot "home-$mode"
  adb shell input swipe 540 1900 540 300 400
  sleep 1
  shot "settings-$mode"
done

echo "Restore the emulator"
demo exit
adb shell cmd uimode night auto >/dev/null
adb shell cmd connectivity airplane-mode disable
ls -1 "$OUT"

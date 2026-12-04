#!/usr/bin/env bash
# Puts test SMS and calls on a running emulator, then runs the instrumented tests.
# Usage: scripts/e2e-emulator.sh   (one emulator must be running)
set -euo pipefail
cd "$(dirname "$0")/.."
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"

# Run only on an emulator. Gradle uninstalls the app after the tests, which would delete the
# settings and progress on a real phone.
if [ -z "${ANDROID_SERIAL:-}" ]; then
  ANDROID_SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-/ && $2 == "device" {print $1; exit}')"
fi
case "${ANDROID_SERIAL:-}" in
  emulator-*) export ANDROID_SERIAL ;;
  *) echo "No emulator found (ANDROID_SERIAL='${ANDROID_SERIAL:-}'). Start an emulator first." >&2; exit 1 ;;
esac
echo "Using $ANDROID_SERIAL"

MARKER="e2e-$(date +%s)"
SMS_NUMBER="0701234567"
CALL_NUMBER="0709876543"

echo "Sending 2 SMS from $SMS_NUMBER with marker $MARKER"
"$ADB" emu sms send "$SMS_NUMBER" "Hello $MARKER first"
sleep 2
"$ADB" emu sms send "$SMS_NUMBER" "Hej $MARKER andra åäö"

echo "Making a call from $CALL_NUMBER"
"$ADB" emu gsm call "$CALL_NUMBER"
sleep 3
"$ADB" emu gsm accept "$CALL_NUMBER"
sleep 4
"$ADB" emu gsm cancel "$CALL_NUMBER"
sleep 5 # Wait until the Messages app and the call log have written the rows.

mise exec -- ./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.smsMarker="$MARKER" \
  -Pandroid.testInstrumentationRunnerArguments.smsNumber="$SMS_NUMBER" \
  -Pandroid.testInstrumentationRunnerArguments.callNumber="$CALL_NUMBER"

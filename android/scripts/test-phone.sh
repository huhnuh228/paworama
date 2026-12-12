#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -n "${ANDROID_HOME:-}" ]]; then
    adb_bin="$ANDROID_HOME/platform-tools/adb"
else
    adb_bin="adb"
fi
serial="${1:-${ANDROID_SERIAL:-}}"
if [[ -z "$serial" ]]; then serial="$("$adb_bin" get-serialno)"; fi
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :core:storage:assembleDebugAndroidTest :core:engine:assembleDebugAndroidTest :app:lintDebug
"$adb_bin" -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
"$adb_bin" -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb_bin" -s "$serial" install -r core/storage/build/outputs/apk/androidTest/debug/storage-debug-androidTest.apk
mkdir -p validation
"$adb_bin" -s "$serial" install -r core/engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk
for package in dev.pawllpaper.core.storage.test dev.pawllpaper.core.engine.test dev.pawllpaper.app.test; do
    result="validation/$package.txt"
    "$adb_bin" -s "$serial" shell am instrument -w -r "$package/androidx.test.runner.AndroidJUnitRunner" | tee "$result"
    if ! rg -q '^OK \([0-9]+ tests?\)' "$result"; then exit 1; fi
done

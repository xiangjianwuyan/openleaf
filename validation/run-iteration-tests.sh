#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PYTHON="${PYTHON:-python}"
WORKSPACE="$(cd "$ROOT/../../.." && pwd)"
GRADLE="${GRADLE:-$HOME/.gradle/wrapper/dists/gradle-8.13-bin/5xuhj0ry160q40clulazy9h7d/gradle-8.13/bin/gradle}"
ADB="${ADB:-$WORKSPACE/.tools/android-sdk/platform-tools/adb.exe}"
DEVICE="${DEVICE:-74e7d510}"
PKG="org.openleaf.reader.localreaderqa"
TEST_PKG="$PKG.test"
RUNNER="androidx.test.runner.AndroidJUnitRunner"
cd "$ROOT"

echo "[1/4] JVM core tests, excluding historically environment-bound cases"
"$PYTHON" validation/run-core-tests.py \
  --exclude DigestExportTest.java \
  --exclude SlotCatalogTest.java

echo "[2/4] assemble debug + androidTest"
"$GRADLE" --no-daemon -PlocalReaderQa assembleDebug assembleDebugAndroidTest >/tmp/openleaf-iteration-build.log 2>&1
tail -n 8 /tmp/openleaf-iteration-build.log

echo "[3/4] install QA APKs"
"$ADB" -s "$DEVICE" install -r app/build/outputs/apk/debug/app-debug.apk
"$ADB" -s "$DEVICE" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

run_suite() {
  local class="$1" label="$2"
  echo "--- $label ---"
  "$ADB" -s "$DEVICE" shell am instrument -w -e class "${TEST_PKG}.${class}" \
    "${TEST_PKG}/${RUNNER}" 2>&1 | tee "/tmp/openleaf-${label}.log"
  grep -q '^OK (' "/tmp/openleaf-${label}.log"
}

echo "[4/4] device reliability tests"
run_suite PendingWriteReliabilityInstrumentation PENDING_WRITE_RELIABILITY
run_suite StatsReliabilityInstrumentation STATS_RELIABILITY

echo "ALL ITERATION VALIDATIONS PASSED"

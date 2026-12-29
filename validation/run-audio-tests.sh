#!/usr/bin/env bash
# Audio-only JVM regression lane. Requires JDK 17; writes under build/audio-tests.
set -euo pipefail
cd "$(dirname "$0")/.."
out="build/audio-tests"
mkdir -p "$out/classes" "$out/tmp"
tests=(AudioSpectrumTest AudioDspTest AudioEqTest GaplessQueuePolicyTest ReplayGainPolicyTest)
core="app/src/main/java/org/openleaf/reader/core"
javac -encoding UTF-8 --release 17 -d "$out/classes" \
  "$core/AudioSpectrum.java" "$core/AudioDsp.java" "$core/AudioEq.java" "$core/ContentContracts.java" \
  "$core/GaplessQueuePolicy.java" "$core/ReplayGainPolicy.java" \
  core-tests/AudioSpectrumTest.java core-tests/AudioDspTest.java core-tests/AudioEqTest.java \
  core-tests/GaplessQueuePolicyTest.java core-tests/ReplayGainPolicyTest.java
for round in 1 2; do
  for test in "${tests[@]}"; do
    java -Djava.io.tmpdir="$out/tmp" -cp "$out/classes" "$test"
  done
  printf 'PASS audio round %s: %d suites\n' "$round" "${#tests[@]}"
done
printf 'RESULT PASS=%d FAIL=0 TOTAL=%d (two rounds)\n' "$(( ${#tests[@]} * 2 ))" "$(( ${#tests[@]} * 2 ))"

# W02b: overlapping text and audio accounting

Build the isolated packages with `./gradlew -PlocalReaderQa assembleDebug assembleDebugAndroidTest lintDebug`. Install both debug APKs only after confirming package identities `org.openleaf.reader.localreaderqa` and `org.openleaf.reader.localreaderqa.test`. Run:

```sh
adb shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.StatsReliabilityInstrumentation
```

Expect `RESULT passed=10 failed=0`, `INSTRUMENTATION_CODE: -1`, and `PASS overlapping text and audio windows stay additive by date and kind`. Synthetic windows overlap across midnight: 5 seconds text and 7 seconds audio yield 12 media-seconds (not 8 seconds of elapsed time covered by either window); per date totals are 5 and 7 seconds. Replaying the audio batch leaves exactly four fragments. This suite uses separate temporary SQLite databases and does not certify simultaneous playback and reading on the device, Android system clock edits, or UI layout at large font sizes.

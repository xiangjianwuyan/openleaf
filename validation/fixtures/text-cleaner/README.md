# Text cleaner SAF device fixture

`device-fixture.txt` is a disposable UTF-8 BOM + CRLF document for real-device
SAF acceptance. It contains two recognized ad rows, one suspicious mixed-text
body row that must be retained, and two removable invalid characters
(U+FFFD and U+0001). `expected-cleaned.txt` is the exact byte-level result
after enabling both cleaning options and confirming overwrite.

From the OpenLeaf project directory in PowerShell, copy the fixture to the
connected device:

```powershell
& $adb -s 39e2e16f push .\validation\fixtures\text-cleaner\device-fixture.txt /sdcard/Download/openleaf-text-cleaner-device-fixture.txt
```

Open the QA app, go to **我的 → 文件任务与数据 → 文本清洁**, select
`openleaf-text-cleaner-device-fixture.txt` from Downloads, and check the
preview reports 2 ad rows, 2 invalid characters, and 1 suspicious row. The
suspicious row must remain in the output. Confirm overwrite, wait for the
success status, then pull the result and compare it byte-for-byte:

```powershell
& $adb -s 39e2e16f pull /sdcard/Download/openleaf-text-cleaner-device-fixture.txt .\build\text-cleaner-device-result.txt
$actual = (Get-FileHash -Algorithm SHA256 .\build\text-cleaner-device-result.txt).Hash
$expected = (Get-FileHash -Algorithm SHA256 .\validation\fixtures\text-cleaner\expected-cleaned.txt).Hash
"ACTUAL=$actual"
"EXPECTED=$expected"
"BYTE_MATCH=$($actual -eq $expected)"
```

Acceptance requires the preview counts above, a successful overwrite status,
`BYTE_MATCH=True`, and confirmation that reopening the document shows the
cleaned content. The device file is disposable; this fixture must not be
replaced with a personal document. The real-device gate remains **NOT RUN**
until these checks are performed.

## Stale-preview protection

To verify that an edit made after preview is not overwritten, push the normal
fixture and select it in Text Cleaner. After its preview is ready, replace the
same disposable device path with the same-length edited fixture:

```powershell
& $adb -s 39e2e16f push .\validation\fixtures\text-cleaner\device-fixture.txt /sdcard/Download/openleaf-text-cleaner-stale-check.txt
# Select the file above in Text Cleaner and wait for the preview.
& $adb -s 39e2e16f push .\validation\fixtures\text-cleaner\device-fixture-stale-preview.txt /sdcard/Download/openleaf-text-cleaner-stale-check.txt
```

Tap **覆盖原文件**, then **确认覆盖** in the confirmation dialog. The app must report that the source changed after preview,
disable the stale overwrite action, and leave the external edit intact. Pull
the device file and compare it with `device-fixture-stale-preview.txt`; only
then select the file again to obtain a fresh preview. This check uses only the
disposable QA fixture.

For the normal-cleaning baseline afterward, push `device-fixture.txt` again
and reselect it before previewing and overwriting. Cleaning the externally
edited fixture must preserve that edit, so its output cannot be compared
directly with the original `expected-cleaned.txt`.

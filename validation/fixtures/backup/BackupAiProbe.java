/**
 * 文件名：BackupAiProbe.java
 * 所属模块：Android 验收 / 备份与 AI 隔离
 * 文件职责：在独立测试 APK 中验证合成清单、悬挂统计和假密钥，禁止连接外部模型。
 */
package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.util.Log;

import org.openleaf.reader.core.BackupManifest;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.zip.ZipInputStream;

/** 仅供隔离的 localreaderqa 测试 APK 使用。输入是打包在测试 assets 中的合成 ZIP。 */
public final class BackupAiProbe extends Instrumentation {
    private final StringBuilder out = new StringBuilder();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int passed = 0;
        try {
            check(BuildConfig.DEBUG && "org.openleaf.reader.localreaderqa".equals(
                    getTargetContext().getPackageName()), "QA only");
            for (int version : new int[]{-1, 0, 7, 1, 2, 3, 4, 5, 6}) {
                verify(version);
                passed++;
            }
            result.putInt("failed", 0);
        } catch (Throwable failure) {
            result.putInt("failed", 1);
            // 不输出参数、正文、请求、偏好或异常消息。
            out.append("FAIL ").append(failure.getClass().getSimpleName()).append(' ')
                    .append(failure.getStackTrace()[0]).append('\n');
        }
        result.putInt("passed", passed);
        result.putString("stream", out.toString());
        finish(result.getInt("failed") == 0 ? -1 : 0, result);
    }

    private static void check(boolean ok, String operation) {
        if (!ok) throw new AssertionError(operation);
    }

    // 使用固定的公开测试串，外部 logcat 观察者只统计命中数，不记录日志正文。
    private void verifyKey(Context isolated) throws Exception {
        String marker = "LeafProbeSynthetic_26_8C91A7";
        Log.i("LeafProbe", "audit-window-begin");
        check(!AiClient.ready(isolated), "default off");
        try {
            check(AiClient.save(isolated, true, marker, "https://127.0.0.1:1/v1")
                    && AiClient.ready(isolated), "fixture ready");
            check(marker.equals(isolated.getSharedPreferences("ai_settings", 0)
                    .getString("ai_api_key", null)), "positive control");
            var output = new ByteArrayOutputStream();
            int count = new LibraryBackup(isolated, null).export(output, EnumSet.allOf(BackupManifest.Part.class));
            int scanned = 0;
            boolean prefsFound = false;
            try (var zip = new ZipInputStream(new java.io.ByteArrayInputStream(output.toByteArray()))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    var bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    for (int n; (n = zip.read(buffer)) > 0;) bytes.write(buffer, 0, n);
                    String text = entry.getName() + "\n" + new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                    check(!text.contains(marker) && !text.contains("ai_api_key")
                            && !text.contains("ai_settings"), "ZIP exclusion");
                    if (entry.getName().equals("data/reader_prefs.json")) prefsFound = text.contains("anchor_");
                    scanned++;
                }
            }
            check(prefsFound && scanned == count + 1, "real export including reader prefs and manifest");
            // 只触发回环地址失败分支，不把夹具交给外部服务。
            check(AiClient.translate(new AiClient.Request(AiClient.snapshot(isolated)), "测试", "英文") == null,
                    "loopback failure");
            out.append("key set, ZIP entries=").append(scanned).append(", hits=0, loopback fallback\n");
        } finally {
            AiClient.clearKey(isolated);
            Log.i("LeafProbe", "audit-window-end");
        }
    }

    private void verify(int version) throws Exception {
        // 复用调试包内现成的独立库、独立文件目录和偏好前缀，不改变候选 APK 的可见性或代码。
        var ctor = Class.forName("org.openleaf.reader.BackupRoundtripInstrumentation$FixtureContext")
                .getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        Context isolated = (Context) ctor.newInstance(getTargetContext());
        SQLiteDatabase db = LibraryDatabase.get(isolated).getWritableDatabase();
        LibraryRestore restore = new LibraryRestore(isolated, null);
        try (InputStream zip = getContext().getAssets().open("v" + version + ".zip")) {
            LibraryRestore.Preflight plan = restore.preflight(zip);
            out.append("v").append(version).append(' ');
            if (version < 1 || version > 6) {
                check(!plan.ok() && plan.issues.stream().anyMatch(i -> i.fatal
                        && i.message.contains("不支持的清单版本")), "fatal version");
                check(DatabaseUtils.queryNumEntries(db, "books") == 0, "unchanged");
                out.append("rejected before commit, books=0\n");
                return;
            }
            check(plan.ok() && plan.issues.isEmpty(), "preflight");
            check(DatabaseUtils.longForQuery(db, "PRAGMA foreign_keys", null) == 1, "FK enabled");
            check(restore.commitTracked(plan) == 1, "commit");
            String mapped = plan.bookIdMap.get("book-fixture-1");
            check(mapped != null && !mapped.equals("book-fixture-1"), "remap");
            check(DatabaseUtils.queryNumEntries(db, "reading_time") == 1, "kept one");
            check(DatabaseUtils.longForQuery(db, "SELECT seconds FROM reading_time WHERE book_id=?",
                    new String[]{mapped}) == 120, "mapped time");
            check(plan.issues.size() == 2 && plan.issues.stream().allMatch(i -> !i.fatal
                    && "data/reading_time.json".equals(i.path) && i.message.contains("悬挂引用")), "issues");
            try (var cursor = db.rawQuery("PRAGMA foreign_key_check", null)) {
                check(!cursor.moveToFirst(), "foreign_key_check");
            }
            out.append("remapped, seconds=120, skipped=2, nonfatal=2, FK violations=0\n");
            if (version == 6) verifyKey(isolated);
        } finally {
            db.close();
        }
    }
}

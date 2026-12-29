package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.openleaf.reader.core.AiAssist;
import org.openleaf.reader.core.TextCleaningPolicy;
import org.openleaf.reader.core.TextEncoding;

/**
 * 文件名：TextCleanerActivity.java
 * 所属模块：Android / 本地文本工具
 * 文件职责：通过 SAF 读取 TXT/Markdown，预览保守清洁规则，并在确认后覆盖原文件。
 */
public final class TextCleanerActivity extends Activity {
    private static final int PICK_SOURCE = 71;
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private CheckBox removeAds, removeInvalid;
    private TextView status, preview;
    private android.widget.Button save, pick;
    private Spinner method;
    private LinearLayout methodOptions;
    private EditText regexPattern, regexReplacement, localEndpoint, localKey;
    private Uri source;
    private String sourceName = "文本";
    private byte[] sourceBytes;
    private TextEncoding.Detection detection;
    private TextCleaningPolicy.Result result;
    private AiClient.Request activeAiRequest;
    private boolean busy;
    // 仅缓存通过清洁字数限制的本次解码结果，避免确认后再次读取不同版本的文件。
    private String modelSource;
    private android.widget.Button modelPreview;

    private static final int METHOD_RULE = 0;
    private static final int METHOD_REGEX = 1;
    private static final int METHOD_API = 2;
    private static final int METHOD_LOCAL = 3;

    private static final class CleaningOptions {
        final int method;
        final boolean removeAds;
        final boolean removeInvalid;
        final String regex;
        final String replacement;
        final String localEndpoint;
        final String localKey;

        CleaningOptions(int method, boolean removeAds, boolean removeInvalid,
                        String regex, String replacement, String localEndpoint, String localKey) {
            this.method = method;
            this.removeAds = removeAds;
            this.removeInvalid = removeInvalid;
            this.regex = regex;
            this.replacement = replacement;
            this.localEndpoint = localEndpoint;
            this.localKey = localKey;
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = Ui.column(this);
        Ui.mount(this, root);

        LinearLayout bar = Ui.row(this);
        bar.addView(Ui.button(this, "返回", this::finish));
        bar.addView(Ui.title(this, "文本清洁", 18), Ui.weight());
        root.addView(bar);
        TextView intro = Ui.text(this,
                "选择 TXT 或 Markdown，可用固定规则、用户正则、AI API 或本地兼容模型清洁。所有结果先预览，确认后才覆盖原文件；模型结果请重点复核。",
                13, Ui.MUTED);
        Ui.pad(intro, 12);
        root.addView(intro);
        pick = Ui.button(this, "选择文本文件", this::pickSource);
        root.addView(pick);

        method = new Spinner(this);
        method.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"固定规则", "用户正则", "AI API", "本地模型（兼容 API）"}));
        method.setContentDescription("文本清洁方式");
        root.addView(method);
        methodOptions = Ui.column(this);
        root.addView(methodOptions);
        method.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                renderMethodOptions(position);
                refreshPreview();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });

        removeAds = new CheckBox(this);
        removeAds.setText("删除样本广告模板行（如“月漪免费外群”）");
        removeAds.setChecked(true);
        removeInvalid = new CheckBox(this);
        removeInvalid.setText("删除替换字符、孤立控制字符和文件头 BOM");
        removeInvalid.setChecked(true);
        root.addView(removeAds);
        root.addView(removeInvalid);
        removeAds.setOnCheckedChangeListener((button, checked) -> refreshPreview());
        removeInvalid.setOnCheckedChangeListener((button, checked) -> refreshPreview());

        status = Ui.text(this, "尚未选择文件。", 13, Ui.MUTED);
        Ui.pad(status, 10);
        root.addView(status);
        ScrollView scroller = new ScrollView(this);
        preview = Ui.text(this, "清洁预览会显示删除数量和疑似乱码行。", 14, Ui.INK);
        Ui.pad(preview, 12);
        scroller.addView(preview);
        root.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
        save = Ui.button(this, "覆盖原文件", this::confirmOverwrite);
        save.setEnabled(false);
        root.addView(save);
        renderMethodOptions(METHOD_RULE);
    }

    private void renderMethodOptions(int selected) {
        if (methodOptions == null) return;
        methodOptions.removeAllViews();
        modelPreview = null;
        localEndpoint = localKey = null;
        if (selected == METHOD_REGEX) {
            TextView hint = Ui.text(this,
                    "正则按行执行。替换文本支持 $1 分组；留空表示只删除命中内容。最多使用一条用户规则。",
                    12, Ui.MUTED);
            Ui.pad(hint, 8);
            methodOptions.addView(hint);
            regexPattern = new EditText(this);
            regexPattern.setSingleLine(true);
            regexPattern.setHint("正则表达式，例如：不知[^何时]{2,}何时已经");
            regexPattern.setText(getSharedPreferences("text_cleaner", 0).getString("regex", ""));
            methodOptions.addView(regexPattern);
            regexReplacement = new EditText(this);
            regexReplacement.setSingleLine(true);
            regexReplacement.setHint("替换文本，例如：不知何时已经");
            regexReplacement.setText(getSharedPreferences("text_cleaner", 0).getString("replacement", ""));
            methodOptions.addView(regexReplacement);
        } else if (selected == METHOD_API) {
            TextView hint = Ui.text(this,
                    "使用“扩展 → AI 与离线模型”中配置的 OpenAI 兼容 API。确认后会把所选文件全文发送到该服务；单次最多清洁 12000 字，结果必须先预览再覆盖。",
                    12, Ui.MUTED);
            Ui.pad(hint, 8);
            methodOptions.addView(hint);
        } else if (selected == METHOD_LOCAL) {
            TextView hint = Ui.text(this,
                    "连接本机或 Android 模拟器上的 OpenAI 兼容模型服务。仅允许 localhost、127.0.0.1、::1 或 10.0.2.2；单次最多 12000 字。",
                    12, Ui.MUTED);
            Ui.pad(hint, 8);
            methodOptions.addView(hint);
            localEndpoint = new EditText(this);
            localEndpoint.setSingleLine(true);
            localEndpoint.setHint("本地端点，例如 http://127.0.0.1:11434/v1/chat/completions");
            localEndpoint.setText(getSharedPreferences("text_cleaner", 0)
                    .getString("local_endpoint", "http://127.0.0.1:11434/v1/chat/completions"));
            methodOptions.addView(localEndpoint);
            localKey = new EditText(this);
            localKey.setSingleLine(true);
            localKey.setHint("本地服务密钥（可留空）");
            localKey.setText(getSharedPreferences("text_cleaner", 0).getString("local_key", ""));
            methodOptions.addView(localKey);
        } else {
            TextView hint = Ui.text(this,
                    "只执行内置广告模板和异常字符清理。疑似混杂正文仅提示，不自动改写。",
                    12, Ui.MUTED);
            Ui.pad(hint, 8);
            methodOptions.addView(hint);
        }
        if (selected == METHOD_API || selected == METHOD_LOCAL) {
            modelPreview = Ui.button(this, "预览待发送全文", this::confirmModel);
            modelPreview.setEnabled(false);
            methodOptions.addView(modelPreview);
        }
    }

    private void pickSource() {
        if (busy) return;
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/plain", "text/markdown"})
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(pick, PICK_SOURCE);
        } catch (android.content.ActivityNotFoundException unavailable) {
            status.setText("系统文件选择器不可用。");
        }
    }

    private void confirmOverwrite() {
        if (busy || source == null || result == null || result.text.equals(readDecodedText())) return;
        new AlertDialog.Builder(this)
                .setTitle("覆盖原文件？")
                .setMessage("清洁结果将直接写回“" + sourceName
                        + "”。原文件内容会被替换，建议先在文件管理器中备份。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认覆盖", (dialog, which) -> overwriteOriginal())
                .show();
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (code != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_SOURCE) {
            int readGrant = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
            int writeGrant = data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            if (readGrant != 0) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                    // 某些提供器只给临时授权；当前 Activity 仍可尝试直接写回。
                }
            }
            if (writeGrant != 0) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (SecurityException ignored) {
                    // 某些提供器只给临时授权；当前 Activity 仍可尝试直接写回。
                }
            }
            load(uri);
        }
    }

    private void load(Uri uri) {
        source = uri;
        sourceName = displayName(uri);
        sourceBytes = null;
        modelSource = null;
        detection = null;
        result = null;
        setBusy(true);
        status.setText("正在读取并检测文本编码…");
        final CleaningOptions options = captureOptions();
        worker.execute(() -> {
            File sample = null;
            try {
                byte[] bytes;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    bytes = readLimited(in);
                }
                sample = File.createTempFile("openleaf-text-clean-", ".tmp", getCacheDir());
                try (FileOutputStream out = new FileOutputStream(sample)) { out.write(bytes); }
                TextEncoding.Detection found = TextEncoding.detect(sample, null);
                String decoded = found.decode(bytes);
                TextCleaningPolicy.Result cleaned = computeCleaned(decoded, options);
                byte[] original = bytes;
                TextEncoding.Detection selected = found;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    sourceBytes = original;
                    detection = selected;
                    setBusy(false);
                    showPreview(cleaned, decoded, original, selected);
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBusy(false);
                    status.setText("读取失败：" + message(failure));
                    preview.setText("请确认文件是受支持的 TXT 或 Markdown，且不超过 32 MiB。");
                });
            } finally {
                if (sample != null && sample.exists()) sample.delete();
            }
        });
    }

    private void refreshPreview() {
        if (sourceBytes == null || detection == null || busy) return;
        final byte[] original = sourceBytes;
        final TextEncoding.Detection selected = detection;
        final CleaningOptions options = captureOptions();
        setBusy(true);
        worker.execute(() -> {
            try {
                String decoded = selected.decode(original);
                TextCleaningPolicy.Result updated = computeCleaned(decoded, options);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || sourceBytes != original) return;
                    setBusy(false);
                    showPreview(updated, decoded, original, selected);
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBusy(false);
                    status.setText("无法预览：" + message(failure));
                    save.setEnabled(false);
                });
            }
        });
    }

    private CleaningOptions captureOptions() {
        int selected = method == null ? METHOD_RULE : method.getSelectedItemPosition();
        String regex = regexPattern == null ? "" : regexPattern.getText().toString();
        String replacement = regexReplacement == null ? "" : regexReplacement.getText().toString();
        String endpoint = localEndpoint == null ? "" : localEndpoint.getText().toString();
        String key = localKey == null ? "" : localKey.getText().toString();
        return new CleaningOptions(selected,
                removeAds == null || removeAds.isChecked(),
                removeInvalid == null || removeInvalid.isChecked(),
                regex, replacement, endpoint, key);
    }

    private TextCleaningPolicy.Result computeCleaned(String decoded, CleaningOptions options) throws IOException {
        if (options == null) options = new CleaningOptions(METHOD_RULE, true, true, "", "", "", "");
        if (options.method == METHOD_REGEX) {
            getSharedPreferences("text_cleaner", 0).edit()
                    .putString("regex", options.regex).putString("replacement", options.replacement).apply();
            if (options.regex.trim().isEmpty()) {
                return TextCleaningPolicy.clean(decoded, options.removeAds, options.removeInvalid);
            }
            try {
                return TextCleaningPolicy.clean(decoded, options.removeAds, options.removeInvalid,
                        Collections.singletonList(new TextCleaningPolicy.RegexRule(options.regex, options.replacement)));
            } catch (IllegalArgumentException invalid) {
                throw new IOException(invalid.getMessage(), invalid);
            }
        }
        if (options.method != METHOD_API && options.method != METHOD_LOCAL) {
            return TextCleaningPolicy.clean(decoded, options.removeAds, options.removeInvalid);
        }
        // 选文件、切方式和勾选选项只准备正文，网络任务只由确认按钮触发。
        return null;
    }

    private void confirmModel() {
        if (busy || modelSource == null) return;
        CleaningOptions options = captureOptions();
        boolean local = options.method == METHOD_LOCAL;
        if (!local && options.method != METHOD_API) return;
        AiClient.Settings settings = local ? AiClient.localSettings(options.localEndpoint, options.localKey)
                : AiClient.snapshot(this);
        if (!settings.ready()) {
            status.setText(local ? "请检查本地模型地址" : "请先在扩展中启用并配置 AI API");
            return;
        }
        String decoded = modelSource;
        byte[] original = sourceBytes;
        AiSendConfirmation.show(this, settings, "清洁文件全文", decoded, () -> {
            CleaningOptions now = captureOptions();
            if (busy || sourceBytes != original || modelSource != decoded || now.method != options.method
                    || !now.localEndpoint.equals(options.localEndpoint) || !now.localKey.equals(options.localKey)) return;
            if (local) getSharedPreferences("text_cleaner", 0).edit()
                    .putString("local_endpoint", options.localEndpoint).putString("local_key", options.localKey).apply();
            AiClient.Request request = new AiClient.Request(settings);
            activeAiRequest = request;
            result = null;
            setBusy(true);
            status.setText("正在请求模型清洁…");
            worker.execute(() -> {
                try {
                    TextCleaningPolicy.Result cleaned = cleanModel(request, decoded, options);
                    runOnUiThread(() -> {
                        if (!finishModel(request)) return;
                        showPreview(cleaned, decoded, original, detection);
                    });
                } catch (Exception failure) {
                    runOnUiThread(() -> {
                        if (finishModel(request)) status.setText("无法预览：" + message(failure));
                    });
                }
            });
        });
    }

    private boolean finishModel(AiClient.Request request) {
        if (activeAiRequest != request || isFinishing() || isDestroyed()) return false;
        activeAiRequest = null;
        setBusy(false);
        if (!request.isCancelled()) return true;
        status.setText("已取消清洁请求。");
        return false;
    }

    private TextCleaningPolicy.Result cleanModel(AiClient.Request request, String decoded, CleaningOptions options)
            throws IOException {
        String modelText = AiClient.cleanText(request, decoded);
        if (modelText == null || modelText.trim().isEmpty()) {
            throw new IOException(options.method == METHOD_API ? "AI API 未返回可用文本" : "本地模型未返回可用文本");
        }
        if (decoded.length() > 200 && modelText.length() < decoded.length() / 4) {
            throw new IOException("模型返回内容明显过短，已停止覆盖");
        }
        return TextCleaningPolicy.clean(modelText, options.removeAds, options.removeInvalid);
    }

    private void showPreview(TextCleaningPolicy.Result updated, String decoded,
                             byte[] original, TextEncoding.Detection selected) {
        result = updated;
        if (updated == null) {
            boolean tooLong = decoded.codePointCount(0, decoded.length()) > AiAssist.MAX_CLEAN_INPUT_CHARS;
            modelSource = tooLong || decoded.trim().isEmpty() ? null : decoded;
            save.setEnabled(false);
            save.setText("覆盖原文件");
            status.setText(sourceName + " · 尚未发送");
            preview.setText(tooLong ? "模型清洁最多支持 " + AiAssist.MAX_CLEAN_INPUT_CHARS + " 个字符，请先分段。"
                    : modelSource == null ? "文件没有可清洁的正文。" : "请预览待发送全文，确认后才会请求模型。");
            modelPreview.setEnabled(modelSource != null);
            return;
        }
        try {
            boolean changed = !updated.text.equals(decoded);
            status.setText(sourceName + " · " + detection.charset.name()
                    + " · " + original.length + " 字节");
            StringBuilder text = new StringBuilder();
            text.append("预览结果\n")
                    .append("将删除广告行：").append(updated.removedAdLines).append(" 行\n")
                    .append("将删除异常字符：").append(updated.removedInvalidCharacters).append(" 个\n")
                    .append("正则替换次数：").append(updated.regexReplacements).append(" 次\n")
                    .append("疑似夹杂乱码：").append(updated.suspiciousLineCount)
                    .append(" 行（仅提示，不会自动修改）\n\n");
            if (updated.suspiciousSamples.isEmpty()) text.append("没有发现需要人工复核的混杂字符行。");
            else {
                text.append("复核样例：\n");
                for (String sample : updated.suspiciousSamples) text.append("• ").append(sample).append("\n");
                if (updated.suspiciousLineCount > updated.suspiciousSamples.size())
                    text.append("其余疑似行未展开，清洁时仍会原样保留。");
            }
            preview.setText(text.toString());
            save.setEnabled(changed && !busy);
            save.setText(changed ? "覆盖原文件" : "没有可应用的清洁规则");
        } catch (Exception invalid) {
            status.setText("无法预览：" + message(invalid));
            save.setEnabled(false);
        }
    }

    private void overwriteOriginal() {
        if (busy || result == null || detection == null || sourceBytes == null) return;
        String cleaned = result.text;
        TextEncoding.Detection selected = detection;
        byte[] original = sourceBytes;
        setBusy(true);
        status.setText("正在覆盖原文件…");
        worker.execute(() -> {
            boolean overwriteAttempted = false;
            try {
                byte[] current;
                try (InputStream in = getContentResolver().openInputStream(source)) {
                    current = readLimited(in);
                }
                if (!TextCleaningPolicy.sourceSnapshotMatches(original, current)) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        setBusy(false);
                        save.setEnabled(false);
                        status.setText("原文件在预览后已发生变化。为保护新内容，未执行覆盖；请重新选择文件并预览。");
                    });
                    return;
                }

                byte[] body = cleaned.getBytes(selected.charset);
                overwriteAttempted = true;
                try (OutputStream out = getContentResolver().openOutputStream(source, "rwt")) {
                    if (out == null) throw new IOException("无法打开保存目标");
                    if (selected.skip > 0) out.write(original, 0, selected.skip);
                    out.write(body);
                    out.flush();
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBusy(false);
                    sourceBytes = withBom(original, body, selected);
                    modelSource = null;
                    if (modelPreview != null) modelPreview.setEnabled(false);
                    save.setEnabled(false);
                    status.setText("原文件已覆盖，已删除广告行 " + result.removedAdLines + " 行。");
                });
            } catch (Exception failure) {
                // 某些 SAF 提供器可能在写入中途失败，尽力恢复原始内容。
                if (overwriteAttempted) {
                    try {
                        restoreOriginal(original);
                    } catch (Exception ignored) { }
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBusy(false);
                    status.setText("覆盖失败，已尝试恢复原文件：" + message(failure));
                });
            }
        });
    }

    private byte[] withBom(byte[] original, byte[] body, TextEncoding.Detection selected) {
        if (selected.skip <= 0) return body;
        byte[] combined = new byte[selected.skip + body.length];
        System.arraycopy(original, 0, combined, 0, selected.skip);
        System.arraycopy(body, 0, combined, selected.skip, body.length);
        return combined;
    }

    private void restoreOriginal(byte[] original) throws IOException {
        try (OutputStream out = getContentResolver().openOutputStream(source, "rwt")) {
            if (out == null) throw new IOException("无法恢复原文件");
            out.write(original);
            out.flush();
        }
    }

    private String readDecodedText() {
        if (sourceBytes == null || detection == null) return "";
        try { return detection.decode(sourceBytes); }
        catch (Exception ignored) { return ""; }
    }

    private byte[] readLimited(InputStream input) throws IOException {
        if (input == null) throw new IOException("无法打开文件");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count == 0) continue;
            if ((long) output.size() + count > MAX_BYTES) throw new IOException("文件超过 32 MiB 清洁上限");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name;
            }
        } catch (Exception ignored) { }
        return "文本";
    }

    private void setBusy(boolean value) {
        busy = value;
        if (pick != null) pick.setEnabled(!value);
        if (method != null) method.setEnabled(!value);
        if (removeAds != null) removeAds.setEnabled(!value);
        if (removeInvalid != null) removeInvalid.setEnabled(!value);
        if (methodOptions != null) {
            for (int i = 0; i < methodOptions.getChildCount(); i++) methodOptions.getChildAt(i).setEnabled(!value);
        }
        if (modelPreview != null) modelPreview.setEnabled(!value && modelSource != null);
        if (save != null && value) save.setEnabled(false);
    }

    private String message(Exception failure) {
        String text = failure.getMessage();
        return text == null || text.trim().isEmpty() ? failure.getClass().getSimpleName() : text;
    }

    @Override protected void onPause() {
        if (activeAiRequest != null) activeAiRequest.cancel();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (activeAiRequest != null) activeAiRequest.cancel();
        worker.shutdownNow();
        super.onDestroy();
    }
}

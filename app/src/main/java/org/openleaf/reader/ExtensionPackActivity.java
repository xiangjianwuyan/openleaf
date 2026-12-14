package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Activity owned by OpenLeaf, not an external extension host. */
public final class ExtensionPackActivity extends Activity {
    private static final int PICK_EXTENSION_PACK = 691;
    private static final int PICK_TEXT = 692;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ExtensionPackStore store;
    private LinearLayout installed, activityStatus;
    private Button source;
    private String awaitingRunId;
    private CancellationSignal signal;
    private Future<?> task;
    private AlertDialog resultDialog;
    // §5 #12：取消强制点显式产出 CANCELLED；取消后仍返回的结果判 PROVIDER_UNRESPONSIVE。
    private volatile ExtensionPackBoundary.FailureKind cancelKind;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new ExtensionPackStore(this);
        if (state != null) awaitingRunId = state.getString("awaiting_run_id");
        LinearLayout root = Ui.column(this);
        LinearLayout headerBand = Ui.column(this);
        headerBand.setBackgroundColor(ExtensionPackScreen.SURFACE);
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        header.addView(Ui.linkButton(this, "←", this::finish, "返回上一页"));
        TextView title = ExtensionPackScreen.heading(this, "应用扩展包", 20);
        LinearLayout.LayoutParams titleParams = Ui.weight();
        titleParams.setMarginStart(Ui.dp(this, 6));
        header.addView(title, titleParams);
        ExtensionPackScreen.center(headerBand, header, 700);
        View divider = new View(this);
        divider.setBackgroundColor(ExtensionPackScreen.EDGE);
        headerBand.addView(divider, new LinearLayout.LayoutParams(-1, Ui.dp(this, 1)));
        root.addView(headerBand);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = Ui.column(this);
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 16);
        LinearLayout intro = ExtensionPackScreen.card(this, ExtensionPackScreen.SOFT);
        intro.addView(ExtensionPackScreen.heading(this, "本地文本工具", 19));
        Ui.gap(intro, 4);
        intro.addView(ExtensionPackScreen.text(this, "扩展包仅在你主动运行并选择文档后读取文件，不会修改原件或书库。", 14, ExtensionPackScreen.INK));
        Ui.gap(intro, 12);
        LinearLayout actions = Ui.row(this);
        source = ExtensionPackScreen.button(this, "扩展包源", "选择扩展包来源，查看用途和访问范围", ExtensionPackScreen.SAGE, Color.WHITE, this::chooseSource);
        actions.addView(source, Ui.weight());
        Ui.hgap(actions, 8);
        actions.addView(ExtensionPackScreen.button(this, "清单示例", "查看本地 JSON 扩展包清单格式示例", ExtensionPackScreen.SURFACE, ExtensionPackScreen.INK, this::showManifestTemplate), Ui.weight());
        intro.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        body.addView(intro);
        activityStatus = Ui.column(this);
        activityStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(activityStatus);
        installed = Ui.column(this);
        body.addView(installed);
        ExtensionPackScreen.center(content, body, 700);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        ExtensionPackScreen.mount(this, root);
        refresh();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("awaiting_run_id", awaitingRunId);
    }

    @Override protected void onDestroy() {
        cancelRead();
        worker.shutdownNow();
        if (resultDialog != null) resultDialog.dismiss();
        super.onDestroy();
    }

    private void showManifestTemplate() {
        String sample = ExtensionPackManifest.BUILTIN;
        LinearLayout wrap = Ui.column(this);
        TextView body = ExtensionPackScreen.text(this, sample, 13, ExtensionPackScreen.INK);
        body.setTextIsSelectable(true);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        wrap.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("本地 JSON 扩展包清单示例")
                .setView(ExtensionPackScreen.dialogBody(this, wrap))
                .setNeutralButton("复制示例", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("openleaf-extension-pack-manifest", sample));
                    android.widget.Toast.makeText(this, "已复制扩展包清单示例", android.widget.Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .create();
        ExtensionPackScreen.show(dialog);
    }

    private void chooseSource() {
        LinearLayout body = Ui.column(this);
        body.addView(ExtensionPackScreen.text(this, "选择扩展包来源。查看用途和访问范围后，再确认安装。", 14, ExtensionPackScreen.MUTED));
        Ui.gap(body, 12);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("扩展包源")
                .setView(ExtensionPackScreen.dialogBody(this, body)).setNegativeButton("取消", null).create();
        addSourceCard(body, "随应用提供", "内置目录", "离线预览内置「文本体检」样例，无需准备文件。",
                "内置目录：添加官方样例", () -> {
                    dialog.dismiss();
                    try { confirmInstall(ExtensionPackManifest.parse(ExtensionPackManifest.BUILTIN), ExtensionPackStore.Source.BUILTIN); }
                    catch (IOException e) { error("无法打开内置扩展包", e); }
                });
        Ui.gap(body, 10);
        addSourceCard(body, "从设备导入", "本地 JSON", "用系统文件选择器导入声明式清单（最多 16 KiB），不执行脚本。",
                "本地 JSON：选择扩展包清单", () -> { dialog.dismiss(); pick(PICK_EXTENSION_PACK); });
        ExtensionPackScreen.show(dialog);
    }

    private void addSourceCard(LinearLayout body, String origin, String name, String purpose, String label, Runnable open) {
        LinearLayout card = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
        card.addView(ExtensionPackScreen.state(this, origin, true));
        Ui.gap(card, 6);
        card.addView(ExtensionPackScreen.heading(this, name, 17));
        card.addView(ExtensionPackScreen.text(this, purpose, 14, ExtensionPackScreen.MUTED));
        Ui.gap(card, 8);
        card.addView(ExtensionPackScreen.button(this, label, label, ExtensionPackScreen.SOFT, ExtensionPackScreen.SAGE, open),
                new LinearLayout.LayoutParams(-1, -2));
        body.addView(card);
    }

    private void pick(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // SAF providers may label JSON / Markdown as generic text or binary. Trust the bounded parser, not MIME.
        try { startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException unavailable) {
            awaitingRunId = null;
            error("没有可用的系统文件选择器", null);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_EXTENSION_PACK && request != PICK_TEXT) return;
        String runId = awaitingRunId;
        awaitingRunId = null;
        if (result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            // §5 #2：来源 scheme 强制点，显式产出 INVALID_PARAMS，不用中文 message 反推。
            error(ExtensionPackBoundary.failure(ExtensionPackBoundary.FailureKind.INVALID_PARAMS, "必须从系统选择一个文档"));
            return;
        }
        if (request == PICK_EXTENSION_PACK) {
            executeRead("正在验证 JSON 清单…", current -> {
                ExtensionPackManifest manifest = ExtensionPackManifest.parse(read(uri, ExtensionPackManifest.MAX_BYTES, current));
                if (manifest.id.startsWith("openleaf.")) throw new IOException("openleaf.* 仅用于内置扩展包");
                return () -> confirmInstall(manifest, ExtensionPackStore.Source.LOCAL);
            });
        } else if (runId != null) {
            try {
                ExtensionPackStore.Installed entry = store.get(runId);
                if (entry == null || !entry.enabled) {
                    // §5 #10：运行前 enabled 复查，显式产出 RUNTIME_ERROR。
                    error(ExtensionPackBoundary.failure(ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                            "扩展包已禁用或移除，未读取任何文件"));
                    return;
                }
                executeRead("正在分析所选文本…", current -> {
                    ExtensionPackTextReport.Report report = ExtensionPackTextReport.analyze(
                            read(uri, ExtensionPackTextReport.MAX_TEXT_BYTES, current), entry.manifest.prefixes);
                    return () -> showReport(entry, report);
                });
            } catch (IOException e) { error("无法运行扩展包", e); }
        }
    }

    private String read(Uri uri, int limit, CancellationSignal current) throws IOException {
        try (AssetFileDescriptor descriptor = getContentResolver().openAssetFileDescriptor(uri, "r", current)) {
            if (descriptor == null) throw new IOException("无法打开所选文件");
            if (descriptor.getDeclaredLength() > limit) throw ExtensionPackBoundary.inputTooLarge(limit);
            try (InputStream stream = descriptor.createInputStream()) {
                return ExtensionPackTextReport.readUtf8(stream, limit);
            }
        }
    }

    private interface ReadResult { Runnable read(CancellationSignal signal) throws IOException; }

    private void executeRead(String label, ReadResult operation) {
        if (signal != null) return;
        CancellationSignal current = new CancellationSignal();
        signal = current;
        cancelKind = null;
        source.setEnabled(false);
        installed.setVisibility(View.GONE);
        Ui.gap(activityStatus, 12);
        LinearLayout panel = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
        LinearLayout progress = Ui.row(this);
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(ExtensionPackScreen.SAGE));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams indicator = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        indicator.setMarginEnd(Ui.dp(this, 12));
        progress.addView(spinner, indicator);
        progress.addView(ExtensionPackScreen.text(this, label, 14, ExtensionPackScreen.INK), Ui.weight());
        panel.addView(progress);
        Ui.gap(panel, 8);
        panel.addView(ExtensionPackScreen.button(this, "取消", "取消当前扩展包读取操作", ExtensionPackScreen.PAPER, ExtensionPackScreen.SAGE, this::cancelRead));
        activityStatus.addView(panel);
        task = worker.submit(() -> {
            try {
                Runnable result = operation.read(current);
                runOnUiThread(() -> finishRead(current, result));
            } catch (IOException | RuntimeException e) {
                // §3.3 兜底：未知异常经 classify 显式落 RUNTIME_ERROR；BoundaryFailure 保持自身 kind。
                ExtensionPackBoundary.BoundaryFailure failure = ExtensionPackBoundary.classify(e);
                runOnUiThread(() -> {
                    // 取消后 worker 抛出的异常属正常协作取消（CANCELLED 已在 cancelRead 产出），不再弹陈旧错误框。
                    if (signal == current) finishRead(current, () -> error(failure));
                });
            }
        });
    }

    private void finishRead(CancellationSignal current, Runnable result) {
        if (signal != current || isFinishing() || isDestroyed()) {
            // §5 #12：取消后仍收到成功结果 → 远程 provider 未响应 signal.cancel()，显式产出 PROVIDER_UNRESPONSIVE。
            if (cancelKind != null && signal == null && !isFinishing() && !isDestroyed()) {
                cancelKind = null;
                error(ExtensionPackBoundary.providerUnresponsive());
            }
            return;
        }
        cancelKind = null;
        signal = null;
        task = null;
        source.setEnabled(true);
        activityStatus.removeAllViews();
        refresh();
        result.run();
    }

    private void cancelRead() {
        CancellationSignal current = signal;
        Future<?> previous = task;
        signal = null;
        task = null;
        if (previous != null) previous.cancel(true);
        if (current != null) {
            // §3.3：用户取消显式产出 CANCELLED（静默，不弹框）；陈旧结果由 finishRead 判 PROVIDER_UNRESPONSIVE。
            cancelKind = ExtensionPackBoundary.FailureKind.CANCELLED;
            // Remote providers can ignore cancellation; detach the stale UI result regardless.
            new Thread(current::cancel, "OpenLeaf-extension-pack-cancel").start();
            source.setEnabled(true);
            activityStatus.removeAllViews();
            if (!isFinishing() && !isChangingConfigurations()) refresh();
        }
    }

    private void confirmInstall(ExtensionPackManifest manifest, ExtensionPackStore.Source origin) {
        LinearLayout body = Ui.column(this);
        LinearLayout purpose = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
        purpose.addView(ExtensionPackScreen.state(this, "来源：" + origin.label, true));
        Ui.gap(purpose, 8);
        purpose.addView(ExtensionPackScreen.heading(this, "用途", 16));
        purpose.addView(ExtensionPackScreen.text(this, manifest.description, 14, ExtensionPackScreen.INK));
        Ui.gap(purpose, 6);
        purpose.addView(ExtensionPackScreen.text(this, "ID：" + manifest.id, 13, ExtensionPackScreen.MUTED));
        purpose.addView(ExtensionPackScreen.text(this, "标题前缀：" + formatPrefixes(manifest.prefixes), 13, ExtensionPackScreen.MUTED));
        body.addView(purpose);
        Ui.gap(body, 10);
        // P1-A：访问范围文案与扩展详情共用同一构建器，保持真实实现单一真源。
        body.addView(ExtensionPackScreen.accessCard(this));
        Ui.gap(body, 8);
        // L4 能力专属说明由 ExtensionPackBoundary 查表产生（无权限勾选）；本分支 capability 单一真源为 ExtensionPackManifest.CAPABILITY。
        body.addView(ExtensionPackScreen.capabilityNoteView(this, ExtensionPackManifest.CAPABILITY));
        ExtensionPackScreen.show(new AlertDialog.Builder(this).setTitle("确认安装：" + manifest.name)
                .setView(ExtensionPackScreen.dialogBody(this, body))
                .setNegativeButton("取消", null).setPositiveButton("安装（默认禁用）", (dialog, which) -> {
                    try { store.install(manifest, origin); refresh(); }
                    catch (IOException e) { error("未安装扩展包", e); }
                }));
    }

    private void refresh() {
        installed.setVisibility(View.VISIBLE);
        installed.removeAllViews();
        Ui.gap(installed, 20);
        installed.addView(ExtensionPackScreen.heading(this, "已安装扩展包", 18));
        Ui.gap(installed, 4);
        try {
            List<ExtensionPackStore.Installed> entries = store.list();
            int enabled = 0;
            for (ExtensionPackStore.Installed entry : entries) if (entry.enabled) enabled++;
            TextView count = ExtensionPackScreen.text(this, entries.size() + " 个已安装 · " + enabled + " 个已启用", 13, ExtensionPackScreen.MUTED);
            installed.addView(count);
            if (entries.isEmpty()) {
                Ui.gap(installed, 12);
                LinearLayout empty = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
                empty.addView(ExtensionPackScreen.heading(this, "还没有扩展包", 17));
                Ui.gap(empty, 4);
                empty.addView(ExtensionPackScreen.text(this, "从扩展包源添加内置样例，或导入本地 JSON 清单。", 14, ExtensionPackScreen.MUTED));
                installed.addView(empty);
            }
            for (ExtensionPackStore.Installed entry : entries) showEntry(entry);
        } catch (IOException e) {
            Ui.gap(installed, 12);
            LinearLayout failure = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
            failure.addView(ExtensionPackScreen.text(this, "扩展包设置无法读取。没有运行任何扩展包。", 14, ExtensionPackScreen.INK));
            installed.addView(failure);
        }
    }

    private void showEntry(ExtensionPackStore.Installed entry) {
        Ui.gap(installed, 10);
        LinearLayout card = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
        card.addView(ExtensionPackScreen.heading(this, entry.manifest.name, 18));
        Ui.gap(card, 4);
        card.addView(ExtensionPackScreen.state(this, entry.source.label + " · " + (entry.enabled ? "已启用" : "已禁用"), entry.enabled));
        Ui.gap(card, 8);
        card.addView(ExtensionPackScreen.text(this, entry.manifest.description, 14, ExtensionPackScreen.INK));
        Ui.gap(card, 4);
        card.addView(ExtensionPackScreen.text(this, "访问范围：仅在运行时读取所选文档；不保留授权、不写入、不上传。", 13, ExtensionPackScreen.MUTED));
        Ui.gap(card, 10);
        if (entry.enabled) {
            card.addView(ExtensionPackScreen.button(this, "运行：选择 TXT / MD", "运行扩展包 " + entry.manifest.name + "，选择 TXT 或 MD 文档", ExtensionPackScreen.SAGE, Color.WHITE, () -> {
                awaitingRunId = entry.manifest.id;
                pick(PICK_TEXT);
            }), new LinearLayout.LayoutParams(-1, -2));
            Ui.gap(card, 8);
        }
        String toggle = entry.enabled ? "禁用" : "启用";
        LinearLayout actions = Ui.row(this);
        LinearLayout.LayoutParams toggleParams = Ui.weight();
        toggleParams.setMarginEnd(Ui.dp(this, 8));
        actions.addView(ExtensionPackScreen.button(this, toggle, toggle + " " + entry.manifest.name,
                ExtensionPackScreen.SOFT, ExtensionPackScreen.SAGE, () -> {
                    try { store.setEnabled(entry.manifest.id, !entry.enabled); refresh(); }
                    catch (IOException e) { error("未更新扩展包", e); }
                }), toggleParams);
        actions.addView(ExtensionPackScreen.button(this, "移除", "移除 " + entry.manifest.name,
                ExtensionPackScreen.SURFACE, ExtensionPackScreen.REMOVE, () -> ExtensionPackScreen.show(new AlertDialog.Builder(this)
                        .setTitle("移除此扩展包？")
                        .setMessage(entry.manifest.name + "（只删除应用内的安装记录，不会删除任何源文件。）")
                        .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> {
                            try { store.remove(entry.manifest.id); refresh(); }
                            catch (IOException e) { error("未移除扩展包", e); }
                        }))), Ui.weight());
        card.addView(actions);
        installed.addView(card);
    }

    private void showReport(ExtensionPackStore.Installed entry, ExtensionPackTextReport.Report report) {
        LinearLayout body = Ui.column(this);
        LinearLayout metrics = ExtensionPackScreen.card(this, ExtensionPackScreen.SOFT);
        metrics.addView(ExtensionPackScreen.heading(this, "文本统计", 16));
        Ui.gap(metrics, 6);
        String summary = "总行数：" + report.lines() + "\n空行：" + report.blankLines()
                + "\n字符数（不含换行）：" + report.codePoints() + "\n标题候选：" + report.headings();
        metrics.addView(ExtensionPackScreen.text(this, summary, 15, ExtensionPackScreen.INK));
        body.addView(metrics);
        Ui.gap(body, 10);
        LinearLayout findings = ExtensionPackScreen.card(this, ExtensionPackScreen.SURFACE);
        findings.addView(ExtensionPackScreen.heading(this, "标题示例", 16));
        Ui.gap(findings, 4);
        findings.addView(ExtensionPackScreen.text(this, "匹配前缀：" + formatPrefixes(entry.manifest.prefixes), 13, ExtensionPackScreen.MUTED));
        Ui.gap(findings, 8);
        if (report.examples().isEmpty()) {
            findings.addView(ExtensionPackScreen.text(this, "未找到匹配的标题示例。", 14, ExtensionPackScreen.MUTED));
        } else {
            findings.addView(ExtensionPackScreen.text(this, "最多显示 20 条", 13, ExtensionPackScreen.MUTED));
            for (ExtensionPackTextReport.Finding finding : report.examples()) {
                Ui.gap(findings, 4);
                findings.addView(ExtensionPackScreen.text(this, "第 " + finding.lineNumber() + " 行 · " + finding.text(), 14, ExtensionPackScreen.INK));
            }
        }
        body.addView(findings);
        Ui.gap(body, 10);
        body.addView(ExtensionPackScreen.capabilityNoteView(this, ExtensionPackManifest.CAPABILITY));
        resultDialog = ExtensionPackScreen.show(new AlertDialog.Builder(this).setTitle(entry.manifest.name + " · 结果")
                .setView(ExtensionPackScreen.dialogBody(this, body)).setPositiveButton("完成", null));
    }

    private String formatPrefixes(List<String> prefixes) {
        StringBuilder display = new StringBuilder();
        for (String prefix : prefixes) {
            if (display.length() > 0) display.append("、");
            display.append('「').append(prefix).append('」');
        }
        return display.toString();
    }

    /** 强制点显式产出的边界失败：标题为真实分类 kind，正文为 ExtensionPackBoundary 单真源文案，不靠 message 反推。 */
    private void error(ExtensionPackBoundary.BoundaryFailure failure) {
        new AlertDialog.Builder(this).setTitle(failure.kind().name())
                .setMessage(failure.message()).setPositiveButton("确定", null).show();
    }

    private void error(String title, Exception e) {
        String message = e instanceof IOException ? e.getMessage() : null;
        new AlertDialog.Builder(this).setTitle(title).setMessage(message == null ? "请重新选择文件后重试。" : message)
                .setPositiveButton("确定", null).show();
    }
}

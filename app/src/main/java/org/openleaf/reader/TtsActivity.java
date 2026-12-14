package org.openleaf.reader;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.openleaf.reader.core.MediaSessionIdentity;
import org.openleaf.reader.core.TextIndexSpec;
import org.openleaf.reader.core.UiTokens;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 听书界面：只负责显示与下命令，朗读本身在 {@link TtsPlaybackService} 里。
 *
 * <p>这一层被刻意做薄——上一版把 {@code TextToSpeech} 直接放在 Activity，一退出页面就
 * {@code shutdown()}，于是「锁屏即停」。现在退出界面朗读照常，通知栏可以控制，
 * 回来时从这里接上服务当前状态即可。
 */
public final class TtsActivity extends Activity implements TtsPlaybackService.Listener {

    /** 从阅读页直接传入选中文本。 */
    public static final String EXTRA_SPEAK_TEXT = "openleaf.speakText";

    private TextView titleView, chapterView, sentenceView, sleepView, rateView;
    private android.widget.Button playButton;
    private SeekBar speedBar;
    /** 系统没有可用语音引擎时才显示这一块（给出明确的下一步，而不是死按钮）。 */
    private LinearLayout engineMissing;
    private TextView engineMissingText;
    /** 渲染快照时回填语速滑杆，避免触发监听又反过来下命令。 */
    private boolean bindingSpeed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        TtsPlaybackService.addListener(this);
        dispatch(getIntent());
        requestNotificationPermission();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        dispatch(intent);
    }

    /** 按入参决定：书库选书 / 选中文本 / 只是回来看看当前状态。 */
    private void dispatch(Intent intent) {
        String bookId = intent == null ? null : intent.getStringExtra(TtsPlaybackService.EXTRA_BOOK_ID);
        String text = intent == null ? null : intent.getStringExtra(EXTRA_SPEAK_TEXT);
        if (bookId != null && !bookId.isEmpty()) {
            int chapter = intent.getIntExtra(TtsPlaybackService.EXTRA_CHAPTER, 0);
            TextIndexSpec spec = TextIndexRegistry.claimedFrom(intent);
            if (spec != null) TtsPlaybackService.playBook(this, bookId, chapter, spec);
            else TtsPlaybackService.playBook(this, bookId, chapter);
        } else if (text != null && !text.trim().isEmpty()) {
            TtsPlaybackService.playText(this, text);
        }
        render(TtsPlaybackService.current());
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.setFillViewport(true);
        LinearLayout page = Ui.column(this);
        int edge = Ui.dp(this, 20);
        page.setPadding(edge, Ui.dp(this, 8), edge, Ui.dp(this, 24));
        scroller.addView(page, new android.widget.FrameLayout.LayoutParams(-1, -2));
        root.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));

        page.addView(Ui.hero(this, "听书"));
        page.addView(Ui.subtitle(this, "朗读在后台继续，锁屏也不中断。"));
        Ui.gap(page, 16);

        LinearLayout card = Ui.groupCard(this);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        card.addView(Ui.micro(this, "正在朗读"));
        titleView = Ui.text(this, "", 18, Ui.color(this, UiTokens.Role.PRIMARY));
        titleView.setMaxLines(2);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        card.addView(titleView);
        chapterView = Ui.text(this, "未选择书籍", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        chapterView.setMaxLines(1);
        card.addView(chapterView);
        Ui.gap(card, 10);
        card.addView(Ui.rule(this));
        Ui.gap(card, 10);
        sentenceView = Ui.text(this, "点击「播放」开始朗读", 15, Ui.color(this, UiTokens.Role.PRIMARY));
        sentenceView.setMinLines(3);
        sentenceView.setMaxLines(8);
        sentenceView.setLineSpacing(Ui.dp(this, 4), 1f);
        card.addView(sentenceView);
        page.addView(card);
        Ui.gap(page, 14);

        engineMissing = Ui.column(this);
        engineMissingText = Ui.micro(this, "");
        engineMissingText.setLineSpacing(Ui.dp(this, 2), 1f);
        engineMissing.addView(engineMissingText);
        Ui.gap(engineMissing, 6);
        engineMissing.addView(Ui.secondaryToken(this, "打开语音设置", () -> {
            // 系统没有公开常量；AOSP 与 MIUI 都用这个 action 打开「文字转语音」设置页
            Intent ttsSettings = new Intent("com.android.settings.TTS_SETTINGS");
            try {
                startActivity(ttsSettings);
            } catch (RuntimeException noSettings) {
                Toast.makeText(this, "没找到语音设置页，可在系统设置里搜索「文字转语音」",
                        Toast.LENGTH_LONG).show();
            }
        }, "打开系统的文字转语音设置"));
        engineMissing.setVisibility(android.view.View.GONE);
        page.addView(engineMissing);

        LinearLayout transport = Ui.row(this);
        transport.setGravity(android.view.Gravity.CENTER_VERTICAL);
        transport.addView(Ui.secondaryToken(this, "⏮ 上一句",
                () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_PREV_SENTENCE), "上一句"), Ui.weight());
        playButton = Ui.primaryToken(this, "▶ 播放",
                () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_TOGGLE), "播放或暂停");
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1.3f);
        playLp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        transport.addView(playButton, playLp);
        transport.addView(Ui.secondaryToken(this, "下一句 ⏭",
                () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_NEXT_SENTENCE), "下一句"), Ui.weight());
        page.addView(transport);
        Ui.gap(page, 10);

        LinearLayout chapters = Ui.row(this);
        chapters.addView(chip("上一章", () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_PREV_CHAPTER)));
        chapters.addView(chip("下一章", () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_NEXT_CHAPTER)));
        chapters.addView(chip(MediaSessionIdentity.TTS.stopLabel(),
                () -> TtsPlaybackService.command(this, TtsPlaybackService.ACTION_STOP)));
        page.addView(chapters);
        Ui.gap(page, 18);

        page.addView(Ui.sectionTitle(this, "语速"));
        rateView = Ui.micro(this, "当前 1.00×");
        speedBar = new SeekBar(this);
        speedBar.setMax(TtsPlaybackService.RATES.length - 1);
        speedBar.setProgress(1);
        android.content.res.ColorStateList accent =
                android.content.res.ColorStateList.valueOf(Ui.color(this, UiTokens.Role.ACCENT));
        speedBar.setProgressTintList(accent);
        speedBar.setThumbTintList(accent);
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!bindingSpeed && fromUser) TtsPlaybackService.setSpeed(TtsActivity.this, progress);
                if (rateView != null) rateView.setText("当前 " + String.format(java.util.Locale.ROOT, "%.2f",
                        TtsPlaybackService.RATES[Math.max(0,
                                Math.min(TtsPlaybackService.RATES.length - 1, progress))]) + "×");
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        page.addView(speedBar, new LinearLayout.LayoutParams(-1, -2));
        page.addView(rateView);
        Ui.gap(page, 18);

        page.addView(Ui.sectionTitle(this, "音色"));
        TextView voiceView = Ui.micro(this, voiceSummaryLabel());
        page.addView(voiceView);
        Ui.gap(page, 6);
        page.addView(Ui.secondaryToken(this, "选择朗读音色", () -> showVoicePicker(voiceView), "选择系统本地朗读音色"));
        Ui.gap(page, 18);

        page.addView(Ui.sectionTitle(this, "定时停止"));
        LinearLayout sleepRow = Ui.row(this);
        // 先本地回显，再由服务快照覆盖：没有朗读引擎/服务未起来时点按也要有反馈。
        sleepRow.addView(chip("15 分钟", () -> {
            TtsPlaybackService.setSleep(this, 15);
            if (sleepView != null) sleepView.setText("睡眠：15 分钟后停止");
        }));
        sleepRow.addView(chip("30 分钟", () -> {
            TtsPlaybackService.setSleep(this, 30);
            if (sleepView != null) sleepView.setText("睡眠：30 分钟后停止");
        }));
        sleepRow.addView(chip("本章结束", () -> {
            TtsPlaybackService.setSleepChapterEnd(this);
            if (sleepView != null) sleepView.setText("睡眠：本章结束后停止");
        }));
        page.addView(sleepRow);
        sleepView = Ui.micro(this, "睡眠：关");
        page.addView(sleepView);
        Ui.gap(page, 18);

        page.addView(Ui.notice(this, "定时只作用于听书朗读，与本地音频是不同会话，互不影响。"));
        Ui.gap(page, 16);
        page.addView(Ui.secondaryToken(this, "选择 TXT 文件", this::pickBook, "选择 TXT 文件朗读"));
        Ui.gap(page, 8);
        page.addView(Ui.secondaryToken(this, "返回", this::finish, "返回上一页"));
    }

    /** 听书页的胶囊按钮：描边底、48dp 命中、间距 8dp。 */
    private TextView chip(String label, Runnable action) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(13);
        view.setGravity(android.view.Gravity.CENTER);
        view.setMinHeight(Ui.dp(this, 40));
        view.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        view.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        view.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 20, this));
        view.setOnClickListener(v -> action.run());
        view.setContentDescription(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, Ui.dp(this, 8), 0);
        view.setLayoutParams(lp);
        return view;
    }

    private String voiceSummaryLabel() {
        String saved = TtsPlaybackService.currentVoiceName(this);
        if (saved == null || saved.isEmpty()) return "当前：系统默认";
        for (org.openleaf.reader.core.TtsVoiceFilter.VoiceOption v : TtsPlaybackService.availableVoices()) {
            if (saved.equals(v.name)) return "当前：" + org.openleaf.reader.core.TtsVoiceFilter.formatLabel(v);
        }
        return "当前：" + saved;
    }

    private void showVoicePicker(TextView voiceView) {
        java.util.List<org.openleaf.reader.core.TtsVoiceFilter.VoiceOption> voices = TtsPlaybackService.availableVoices();
        if (voices.isEmpty()) {
            Toast.makeText(this, "当前系统语音引擎未提供可选音色，请先点击播放或检查系统文字转语音设置", Toast.LENGTH_SHORT).show();
            return;
        }
        String saved = org.openleaf.reader.core.TtsVoiceFilter.resolveSaved(voices, TtsPlaybackService.currentVoiceName(this));
        String[] labels = new String[voices.size() + 1];
        labels[0] = "系统默认（跟随系统中文语音）";
        int checked = 0;
        for (int i = 0; i < voices.size(); i++) {
            org.openleaf.reader.core.TtsVoiceFilter.VoiceOption v = voices.get(i);
            labels[i + 1] = org.openleaf.reader.core.TtsVoiceFilter.formatLabel(v);
            if (saved.equals(v.name)) checked = i + 1;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("选择朗读音色")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    String chosen = which == 0 ? "" : voices.get(which - 1).name;
                    TtsPlaybackService.selectVoice(this, chosen);
                    if (voiceView != null) voiceView.setText(voiceSummaryLabel());
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickBook() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, 2001);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 2001 || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            String text = null;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in != null) {
                    byte[] buffer = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                    text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) { }
            final String content = text;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (content == null || content.trim().isEmpty()) {
                    Toast.makeText(this, "无法读取该文件", Toast.LENGTH_SHORT).show();
                    return;
                }
                TtsPlaybackService.playText(this, content);
            });
        }).start();
    }

    /** API 33 起前台服务通知需要运行时授权；被拒绝也不影响朗读，只是通知栏看不到。 */
    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3001);
    }

    @Override public void onTtsState(final TtsPlaybackService.Snapshot snapshot) {
        runOnUiThread(() -> { if (!isDestroyed()) render(snapshot); });
    }

    private void render(TtsPlaybackService.Snapshot snapshot) {
        if (snapshot == null) return;
        if (snapshot.preparing) {
            titleView.setText("正在准备…");
        } else if (!snapshot.hasSource) {
            titleView.setText("");
        } else {
            titleView.setText(snapshot.title);
        }
        chapterView.setText(snapshot.hasSource ? snapshot.chapterLabel : "未选择书籍");
        sentenceView.setText(snapshot.sentence == null || snapshot.sentence.isEmpty()
                ? "点击「朗读」开始" : snapshot.sentence);
        playButton.setText(snapshot.playing ? "⏸ 暂停" : "▶ 播放");
        // ready=false 且已经开书：说明系统语音引擎初始化失败或没有中文语音。
        // 这时播放按钮点了不会有声，必须直接告诉用户下一步，而不是让他反复点。
        boolean noEngine = snapshot.hasSource && !snapshot.ready && !snapshot.preparing;
        if (engineMissing != null) {
            engineMissing.setVisibility(noEngine ? android.view.View.VISIBLE : android.view.View.GONE);
            if (noEngine && engineMissingText != null) {
                engineMissingText.setText("这台设备没有可用的中文语音引擎，朗读无法发声。"
                        + "请在系统的「文字转语音」设置里选择或安装一个引擎，再回到这里点播放。");
            }
        }
        if (noEngine) sentenceView.setText("语音引擎不可用，暂时无法朗读。");
        sleepView.setText(snapshot.sleepLabel);
        int speed = TtsPlaybackService.preferredSpeed(this);
        if (speedBar.getProgress() != speed) {
            bindingSpeed = true;
            speedBar.setProgress(speed);
            bindingSpeed = false;
        }
    }

    @Override protected void onDestroy() {
        TtsPlaybackService.removeListener(this);
        super.onDestroy();
    }
}

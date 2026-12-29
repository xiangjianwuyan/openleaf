package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.ThemeSchemeStore;
import org.openleaf.reader.core.TypographyIntent;
import org.openleaf.reader.core.UiTokens;

import java.util.Locale;

/** Native reading settings; all controls edit the existing reader preferences. */
final class ReaderSettingsUi {
    private static final String SAMPLE = "翻开一页，慢慢读。";
    private static final String CUSTOM_BG = "custom_bg_color";
    private static final String CUSTOM_INK = "custom_ink_color";

    private ReaderSettingsUi() { }

    private static SharedPreferences prefs(Activity a) {
        return a.getSharedPreferences(ThemeResolver.SP, 0);
    }

    static void showHome(Activity host, Runnable legacyDisplaySettings) {
        showHome(host, legacyDisplaySettings, () -> { }, null, null, null);
    }

    static void showHome(Activity host, Runnable legacyDisplaySettings, Runnable onClosed) {
        showHome(host, legacyDisplaySettings, () -> { }, null, null, null, onClosed);
    }

    static void showHome(Activity a, Runnable legacy, Runnable applyTheme,
                         Runnable typography, Runnable gestures, Runnable savedSchemes) {
        showHome(a, legacy, applyTheme, typography, gestures, savedSchemes, null);
    }

    private static void showHome(Activity a, Runnable legacy, Runnable applyTheme,
                                 Runnable typography, Runnable gestures, Runnable savedSchemes, Runnable onClosed) {
        LinearLayout body = panel(a);
        body.addView(Ui.sectionTitle(a, "阅读外观"));
        body.addView(row(a, "排版", "字号、行距、正文字体", typography != null ? typography : () -> showTypography(a)));
        TextView themeValue = Ui.micro(a, themeSummary(a));
        LinearLayout themeRow = row(a, "主题", themeValue, null);
        themeRow.setOnClickListener(v -> showTheme(a, applyTheme, savedSchemes,
                () -> themeValue.setText(themeSummary(a))));
        body.addView(themeRow);
        body.addView(row(a, "亮度", ReaderBrightness.summary(a), () -> ReaderBrightness.showDialog(a)));
        body.addView(Ui.sectionTitle(a, "阅读操作"));
        body.addView(row(a, "翻页与手势", "阅读方式和点击区域", gestures != null ? gestures : () -> showGestures(a)));
        body.addView(Ui.sectionTitle(a, "听书"));
        body.addView(row(a, a.getString(R.string.reader_speech), "系统声音、语速、定时", () -> showSpeech(a)));
        if (legacy != null) body.addView(row(a, "其他阅读与显示偏好", "墨水屏、常亮等既有选项", legacy));
        dialog(a, "阅读设置", body, onClosed);
    }

    static void showTheme(Activity a, Runnable changed, Runnable savedSchemes, Runnable onClosed) {
        LinearLayout body = panel(a);
        body.addView(Ui.micro(a, "控制文字阅读器与图文 EPUB 的正文配色。应用界面和屏幕亮度不随此项变化；原书样式可能有自己的颜色。"));
        Switch follow = new Switch(a);
        follow.setText("跟随系统主题");
        follow.setMinHeight(Ui.dp(a, 48));
        follow.setTextColor(Ui.color(a, UiTokens.Role.PRIMARY));
        body.addView(follow);
        LinearLayout cards = Ui.column(a);
        body.addView(cards);
        Runnable refresh = () -> {
            follow.setOnCheckedChangeListener(null);
            follow.setChecked(isFollowing(a));
            follow.setOnCheckedChangeListener((v, checked) -> {
                if (checked == isFollowing(a)) return;
                prefs(a).edit().putBoolean(ThemeResolver.KEY_FOLLOW, checked).apply();
                changed.run();
                refreshThemeCards(a, cards, changed, () -> follow.setChecked(isFollowing(a)));
            });
            refreshThemeCards(a, cards, changed, () -> follow.setChecked(isFollowing(a)));
        };
        refresh.run();
        refreshOnWindowReturn(body, refresh);
        body.addView(Ui.sectionTitle(a, "已保存配色"));
        body.addView(row(a, "配色方案", "应用已有方案；不删除收藏", savedSchemes != null
                ? savedSchemes : () -> showSavedSchemes(a, refresh)));
        dialog(a, "主题设置", body, onClosed);
    }

    static void refreshThemeCards(Activity a, LinearLayout cards, Runnable changed, Runnable companion) {
        cards.removeAllViews();
        cards.addView(Ui.micro(a, "当前：" + themeSummary(a)));
        cards.addView(Ui.micro(a, "选择色卡后，将关闭跟随系统主题，并清除当前自定义字色与底色；已保存的方案不受影响。"));
        boolean presetActive = !hasCustom(a) && !prefs(a).getBoolean(EinkMode.KEY, false);
        int active = currentPreset(a);
        for (int i = 0; i < ThemePalette.PRESET_COUNT; i++) {
            final int preset = i;
            boolean chosen = presetActive && active == i;
            int paper = ThemePalette.presetPaper(i), ink = ThemePalette.presetInk(i);
            int border = chosen ? ink : Ui.color(a, UiTokens.Role.DIVIDER);
            TextView card = Ui.text(a, (chosen ? "✓ " : "") + ThemePalette.presetName(i) + "\n" + SAMPLE, 15, ink);
            card.setMinHeight(Ui.dp(a, 48));
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
            card.setBackground(Ui.borderedCard(a, paper, border, 10));
            card.setFocusable(true);
            card.setSelected(chosen);
            card.setContentDescription(ThemePalette.presetName(i) + (chosen ? "，当前配色" : "，应用此配色"));
            card.setOnClickListener(v -> {
                prefs(a).edit().putInt("theme", preset).putBoolean(ThemeResolver.KEY_FOLLOW, false)
                        .remove(CUSTOM_BG).remove(CUSTOM_INK).apply();
                changed.run();
                // Refresh switch without treating a programmatic change as user input.
                if (companion != null) companion.run();
                refreshThemeCards(a, cards, changed, companion);
            });
            Ui.gap(cards, 6);
            cards.addView(card);
        }
    }

    static String themeSummary(Activity a) {
        String theme = prefs(a).getBoolean(EinkMode.KEY, false) ? "墨水屏黑白"
                : hasCustom(a) ? "自定义配色" : ThemePalette.presetName(currentPreset(a));
        return theme + (isFollowing(a) ? " · 跟随系统" : " · 手动");
    }

    private static boolean hasCustom(Activity a) {
        return prefs(a).getInt(CUSTOM_BG, 0) != 0 || prefs(a).getInt(CUSTOM_INK, 0) != 0;
    }

    private static boolean isFollowing(Activity a) {
        return prefs(a).getBoolean(ThemeResolver.KEY_FOLLOW, false);
    }

    private static int currentPreset(Activity a) {
        return ThemeResolver.resolve(isFollowing(a), a.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK, prefs(a).getInt("theme", 0));
    }

    private static void showSavedSchemes(Activity a, Runnable refresh) {
        var schemes = ThemeSchemeStore.decode(prefs(a).getString(ThemeSchemeStore.KEY, ""));
        if (schemes.isEmpty()) {
            new AlertDialog.Builder(a).setTitle("配色方案").setMessage("还没有保存的配色。可在阅读器的配色方案中保存后使用。")
                    .setPositiveButton("完成", null).show();
            return;
        }
        String[] names = schemes.stream().map(s -> s.name).toArray(String[]::new);
        new AlertDialog.Builder(a).setTitle("配色方案").setItems(names, (d, i) -> {
            var scheme = schemes.get(i);
            var store = new PrefsIntStore(prefs(a), prefs(a).edit());
            var intent = TypographyIntent.load(store);
            for (int index = 0; index < ThemeSchemeStore.VALUE_COUNT; index++) intent.set(index, scheme.values[index]);
            intent.writeTo(store);
            var edit = prefs(a).edit().putInt("theme", ThemePalette.clamp(scheme.theme))
                    .putBoolean(ThemeResolver.KEY_FOLLOW, false);
            if (scheme.bg == 0) edit.remove(CUSTOM_BG); else edit.putInt(CUSTOM_BG, scheme.bg);
            if (scheme.ink == 0) edit.remove(CUSTOM_INK); else edit.putInt(CUSTOM_INK, scheme.ink);
            edit.apply();
            refresh.run();
        }).setNegativeButton("返回", null).show();
    }

    static void showTypography(Activity a) {
        showTypography(a, null);
    }

    static void showTypography(Activity a, Runnable onClosed) {
        LinearLayout body = panel(a);
        var store = new PrefsIntStore(prefs(a), prefs(a).edit());
        var intent = TypographyIntent.load(store);
        body.addView(Ui.micro(a, "全局文字排版。图文 EPUB 保留其原书样式优先规则；PDF 与漫画不使用此处字号。"));
        final TextView preview = Ui.text(a, SAMPLE, intent.fontSize(), Ui.color(a, UiTokens.Role.PRIMARY));
        body.addView(Ui.sectionTitle(a, "字号"));
        LinearLayout sizeRow = Ui.row(a);
        TextView value = Ui.text(a, "", 15, Ui.color(a, UiTokens.Role.PRIMARY));
        value.setGravity(Gravity.CENTER);
        Runnable update = () -> {
            value.setText(intent.fontSize() + " sp");
            preview.setTextSize(intent.fontSize());
            preview.setLineSpacing(0f, TypographyIntent.LINE_SPACING[intent.lineIndex()]);
        };
        sizeRow.addView(Ui.secondaryToken(a, "−", () -> {
            intent.set(TypographyIntent.FONT, intent.fontSize() - TypographyIntent.FONT_STEP);
            writeTypographyField(a, TypographyIntent.FONT, intent.fontSize()); update.run();
        }, "减小默认字号"), Ui.weight());
        sizeRow.addView(value, Ui.weight());
        sizeRow.addView(Ui.secondaryToken(a, "＋", () -> {
            intent.set(TypographyIntent.FONT, intent.fontSize() + TypographyIntent.FONT_STEP);
            writeTypographyField(a, TypographyIntent.FONT, intent.fontSize()); update.run();
        }, "增大默认字号"), Ui.weight());
        body.addView(sizeRow);
        String[] lines = new String[TypographyIntent.LINE_SPACING.length];
        for (int i = 0; i < lines.length; i++) lines[i] = TypographyIntent.LINE_SPACING[i] + "×";
        Button spacing = Ui.secondaryToken(a, "行距 · " + lines[intent.lineIndex()], () -> {}, "选择默认行距");
        spacing.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle("行距")
                .setSingleChoiceItems(lines, intent.lineIndex(), (d, i) -> {
                    intent.set(TypographyIntent.LINE, i);
                    writeTypographyField(a, TypographyIntent.LINE, i);
                    spacing.setText("行距 · " + lines[i]); update.run(); d.dismiss();
                }).setNegativeButton("返回", null).show());
        body.addView(spacing);
        addTypographyChoice(a, body, "段距", TypographyIntent.PARA,
                java.util.Arrays.stream(TypographyIntent.PARA_SPACING).mapToObj(v -> v + " sp").toArray(String[]::new));
        addTypographyChoice(a, body, "页边距", TypographyIntent.MARGIN,
                java.util.Arrays.stream(TypographyIntent.SIDE_MARGIN).mapToObj(v -> v + " dp").toArray(String[]::new));
        String[] letters = new String[TypographyIntent.LETTER_SPACING.length];
        for (int i = 0; i < letters.length; i++) letters[i] = TypographyIntent.LETTER_SPACING[i] + " em";
        addTypographyChoice(a, body, "字距", TypographyIntent.LETTER, letters);
        addTypographyChoice(a, body, "对齐", TypographyIntent.ALIGN, new String[]{"左对齐", "两端对齐", "居中", "右对齐"});
        addTypographyChoice(a, body, "首行缩进", TypographyIntent.INDENT_FIELD,
                java.util.Arrays.stream(TypographyIntent.INDENT).mapToObj(v -> v + " 字").toArray(String[]::new));
        addTypographyChoice(a, body, "简繁转换", TypographyIntent.CONVERT, new String[]{"保持原文", "简体转繁体", "繁体转简体"});
        String[] autoTurn = new String[TypographyIntent.AUTO_TURN_MS.length];
        for (int i = 0; i < autoTurn.length; i++) autoTurn[i] = i == 0 ? "关闭" : TypographyIntent.AUTO_TURN_MS[i] / 1000 + " 秒";
        addTypographyChoice(a, body, "自动翻页", TypographyIntent.AUTOTURN, autoTurn);
        addGlobalFontSetting(a, body, preview);
        body.addView(preview);
        body.addView(Ui.micro(a, "导入字体、管理收藏和恢复本书字体，请在文字阅读器的完整排版中设置。"));
        update.run();
        dialog(a, "排版", body, onClosed);
    }

    private static void writeTypographyField(Activity a, int field, int value) {
        var store = new PrefsIntStore(prefs(a), prefs(a).edit());
        var latest = TypographyIntent.load(store);
        latest.set(field, value);
        latest.writeTo(store);
    }

    private static void addTypographyChoice(Activity a, LinearLayout body, String label, int field, String[] choices) {
        TextView summary = Ui.micro(a, "");
        Runnable refresh = () -> {
            var current = TypographyIntent.load(new PrefsIntStore(prefs(a)));
            summary.setText(choices[current.get(field)]);
        };
        body.addView(row(a, label, summary, () -> {
            var current = TypographyIntent.load(new PrefsIntStore(prefs(a)));
            new AlertDialog.Builder(a).setTitle(label)
                    .setSingleChoiceItems(choices, current.get(field), (d, i) -> {
                        writeTypographyField(a, field, i);
                        refresh.run();
                        d.dismiss();
                    }).setNegativeButton("返回", null).show();
        }));
        refresh.run();
    }

    private static void addGlobalFontSetting(Activity activity, LinearLayout body, TextView preview) {
        ReaderFonts fonts = new ReaderFonts(activity);
        android.graphics.Typeface systemPreview = preview.getTypeface();
        TextView summary = Ui.micro(activity, "");
        LinearLayout fontRow = row(activity, "正文字体", summary, null);
        body.addView(fontRow);
        body.addView(Ui.micro(activity, "适用于文字阅读器（包括纯文字 EPUB），不改变图文 EPUB、PDF 或漫画。"
                + "不清除本书覆盖；跟随系统时暂不使用本书字体。"));

        int[] previewVersion = {0};
        Runnable refresh = () -> {
            int version = ++previewVersion[0];
            int mode = fonts.mode();
            preview.setTypeface(systemPreview);
            if (mode != ReaderFonts.MODE_USER) {
                summary.setText(ReaderFonts.describeMode(mode));
                if (mode == ReaderFonts.MODE_BUILTIN) preview.setTypeface(android.graphics.Typeface.DEFAULT);
                return;
            }
            var library = fonts.library();
            var effective = org.openleaf.reader.core.FontResolver.resolveEffective(mode, fonts.globalFontId(),
                    "", library, fonts.legacyAvailable());
            if (effective.kind != org.openleaf.reader.core.FontResolver.Kind.FONT) {
                summary.setText("用户字体不可用 · 内置默认");
                return;
            }
            var entry = org.openleaf.reader.core.FontLibrary.find(library, effective.fontId);
            String name = entry == null ? fonts.userDisplayName() : entry.name;
            summary.setText(name);
            // Typeface loading may involve a large optional file. Never do it on the UI thread.
            new Thread(() -> {
                var face = fonts.createTypeface(effective.fontId);
                activity.runOnUiThread(() -> {
                    if (version != previewVersion[0] || !preview.isAttachedToWindow()) return;
                    if (face != null) preview.setTypeface(face);
                    else summary.setText(name + "（无法预览） · 内置默认");
                });
            }, "reader-font-preview").start();
        };
        fontRow.setOnClickListener(v -> showGlobalFontChooser(activity, fonts, refresh));
        body.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { refresh.run(); }
            @Override public void onViewDetachedFromWindow(View view) { previewVersion[0]++; }
        });
        summary.setText(ReaderFonts.describeMode(fonts.mode()));
    }

    static AlertDialog showGlobalFontChooser(Activity activity, ReaderFonts fonts, Runnable refresh) {
            java.util.List<String> labels = new java.util.ArrayList<>();
            java.util.List<Runnable> actions = new java.util.ArrayList<>();
            labels.add("跟随系统"); actions.add(() -> fonts.saveMode(ReaderFonts.MODE_SYSTEM));
            labels.add("内置默认"); actions.add(() -> fonts.saveMode(ReaderFonts.MODE_BUILTIN));
            int checked = fonts.mode() == ReaderFonts.MODE_SYSTEM ? 0 : fonts.mode() == ReaderFonts.MODE_BUILTIN ? 1 : -1;
            var library = fonts.library();
            boolean legacyAvailable = fonts.legacyAvailable();
            var effective = org.openleaf.reader.core.FontResolver.resolveEffective(fonts.mode(), fonts.globalFontId(),
                    "", library, legacyAvailable);
            for (var entry : library) {
                java.io.File file = fonts.fileForId(entry.id);
                if (!entry.valid || file == null || !file.isFile() || file.length() == 0) continue;
                if (entry.id.equals(effective.fontId)) checked = labels.size();
                labels.add(entry.name);
                actions.add(() -> fonts.setGlobalDefault(entry.id));
            }
            // Preserve the pre-collection path; using it must not initialize or rewrite the library.
            if (library.isEmpty() && legacyAvailable && fonts.userFileValid()) {
                if (org.openleaf.reader.core.FontLibrary.LEGACY_ID.equals(effective.fontId)) checked = labels.size();
                labels.add(fonts.userDisplayName());
                actions.add(() -> fonts.saveMode(ReaderFonts.MODE_USER));
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("正文字体");
            if (checked < 0) builder.setMessage("当前字体不可用 · 使用内置默认");
            return builder
                    .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                        actions.get(which).run();
                        d.dismiss();
                        refresh.run();
                    }).setNegativeButton("返回", null).show();
    }

    private static void showGestures(Activity a) {
        LinearLayout body = panel(a);
        body.addView(Ui.micro(a, "本地 TXT / MD 的默认阅读方式。其他格式沿用阅读器内的实际能力。"));
        Switch paging = new Switch(a);
        paging.setText("左右分页（关闭时连续滚动）");
        paging.setTextColor(Ui.color(a, UiTokens.Role.PRIMARY));
        paging.setMinHeight(Ui.dp(a, 48));
        paging.setChecked(prefs(a).getBoolean("readerHorizontalPages", false));
        body.addView(paging);
        LinearLayout zones = Ui.column(a);
        Runnable update = () -> ReaderTapZones.bind(zones, paging.isChecked());
        paging.setOnCheckedChangeListener((v, checked) -> {
            prefs(a).edit().putBoolean("readerHorizontalPages", checked).apply();
            update.run();
        });
        body.addView(Ui.sectionTitle(a, "点击区域"));
        body.addView(zones);
        body.addView(Ui.micro(a, "改变阅读方式不会清空翻页动画和其他从属设置。更多手势选项在对应阅读器内设置。"));
        update.run();
        dialog(a, "翻页与手势", body, null);
    }

    private static void showSpeech(Activity a) { showSpeech(a, null); }

    static void showSpeech(Activity a, Runnable startChapter) {
        LinearLayout body = panel(a);
        body.addView(Ui.sectionTitle(a, "声音"));
        TextView voiceSummary = Ui.micro(a, "");
        Runnable refreshVoice = () -> {
            String voice = TtsPlaybackService.currentVoiceName(a);
            voiceSummary.setText(voice.isEmpty() ? "当前使用系统默认声音" : "已选声音：" + voice);
        };
        refreshVoice.run();
        refreshOnWindowReturn(body, refreshVoice);
        body.addView(voiceSummary);
        body.addView(row(a, "打开听书页", "不会自动播放，开始朗读后可选声音", () ->
                a.startActivity(new Intent(a, TtsActivity.class))));
        body.addView(row(a, "系统文字转语音设置", "在设备设置中选择或安装语音引擎", () -> {
            try {
                a.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (RuntimeException unavailable) {
                android.widget.Toast.makeText(a, "此设备未提供直达入口，可在系统设置中搜索「文字转语音」",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }));
        body.addView(Ui.sectionTitle(a, "播放设置"));
        TextView rate = Ui.text(a, "", 16, Ui.color(a, UiTokens.Role.PRIMARY));
        String[] rates = new String[TtsPlaybackService.RATES.length];
        for (int i = 0; i < rates.length; i++) rates[i] = String.format(Locale.ROOT, "%.2f×", TtsPlaybackService.RATES[i]);
        Runnable refreshRate = () -> rate.setText(a.getString(R.string.reader_speech_rate,
                rates[TtsPlaybackService.preferredSpeed(a)]));
        body.addView(row(a, rate, Ui.micro(a, "朗读中调整，从下一段生效"), () ->
                new AlertDialog.Builder(a).setTitle("语速")
                        .setSingleChoiceItems(rates, TtsPlaybackService.preferredSpeed(a), (d, i) -> {
                            TtsPlaybackService.setSpeed(a, i);
                            refreshRate.run();
                            d.dismiss();
                        }).setNegativeButton("取消", null).show()));
        TextView timer = Ui.micro(a, "");
        LinearLayout timerRow = row(a, "定时停止", timer, () -> {
            if (!TtsPlaybackService.current().hasSource) return;
            Object source = TtsPlaybackService.currentSourceToken();
            new AlertDialog.Builder(a).setTitle("定时停止")
                    .setItems(new String[]{"关闭", "15 分钟", "30 分钟", "本章结束"}, (d, i) -> {
                        if (!TtsPlaybackService.current().hasSource || source != TtsPlaybackService.currentSourceToken()) {
                            android.widget.Toast.makeText(a, "朗读内容已切换，请重新设置定时",
                                    android.widget.Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (i == 3) TtsPlaybackService.setSleepChapterEnd(a);
                        else TtsPlaybackService.setSleep(a, i == 1 ? 15 : i == 2 ? 30 : 0);
                    }).setNegativeButton("取消", null).show();
        });
        body.addView(timerRow);
        String startLabel = a.getString(R.string.reader_speech_start);
        Button playback = Ui.primaryToken(a, startLabel, () -> {}, startLabel);
        if (startChapter != null) body.addView(playback);
        var scroll = new ScrollView(a);
        scroll.addView(body);
        var dialog = new AlertDialog.Builder(a).setTitle(R.string.reader_speech).setView(scroll)
                .setPositiveButton("完成", null).create();
        final String bookId = a.getIntent() == null ? null : a.getIntent().getStringExtra("bookId");
        // 会话回调会随朗读段落频繁触发，复用同一按钮以保留焦点。点击时复核当前书籍。
        playback.setOnClickListener(v -> {
            if (TtsPlaybackService.current().ready && TtsPlaybackService.isPlayingBook(bookId)) {
                TtsPlaybackService.command(a, TtsPlaybackService.ACTION_TOGGLE);
            } else if (startChapter != null) {
                dialog.dismiss();
                startChapter.run();
            }
        });
        TtsPlaybackService.Listener refresh = ignored -> {
            if (!dialog.isShowing()) return;
            // 服务在主线程排队广播；收到旧回调时始终读取当前快照。
            TtsPlaybackService.Snapshot state = TtsPlaybackService.current();
            refreshRate.run();
            // 定时属于正在运行的会话，可能是读者在另一本书中启动的。
            String title = android.text.TextUtils.isEmpty(state.title) ? "当前朗读" : state.title;
            timer.setText(state.hasSource ? a.getString(R.string.reader_speech_timer_source, title, state.sleepLabel)
                    : a.getString(R.string.reader_speech_timer_idle));
            setRowAvailable(timerRow, state.hasSource);
            if (startChapter != null) {
                String label = state.ready && TtsPlaybackService.isPlayingBook(bookId)
                        ? (state.playing ? "暂停朗读" : "继续朗读") : startLabel;
                playback.setText(label);
                playback.setContentDescription(label);
            }
        };
        dialog.setOnDismissListener(v -> TtsPlaybackService.removeListener(refresh));
        dialog.show();
        TtsPlaybackService.addListener(refresh);
        refresh.onTtsState(TtsPlaybackService.current());
    }

    /** Refresh the surviving parent dialog after an existing child dialog or system screen. */
    static void refreshOnWindowReturn(View content, Runnable refresh) {
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private android.view.ViewTreeObserver observer;
            private boolean lostFocus;
            private final android.view.ViewTreeObserver.OnWindowFocusChangeListener listener = focused -> {
                if (!focused) {
                    lostFocus = true;
                } else if (lostFocus) {
                    lostFocus = false;
                    content.post(() -> {
                        if (content.isAttachedToWindow() && content.hasWindowFocus()) refresh.run();
                    });
                }
            };
            @Override public void onViewAttachedToWindow(View view) {
                lostFocus = false;
                observer = view.getViewTreeObserver();
                observer.addOnWindowFocusChangeListener(listener);
            }
            @Override public void onViewDetachedFromWindow(View view) {
                if (observer != null && observer.isAlive()) observer.removeOnWindowFocusChangeListener(listener);
                observer = null;
            }
        });
    }

    private static LinearLayout panel(Activity a) {
        LinearLayout body = Ui.column(a);
        Ui.pad(body, 16);
        return body;
    }

    private static LinearLayout row(Activity a, String title, String summary, Runnable click) {
        return row(a, title, Ui.micro(a, summary), click);
    }

    private static LinearLayout row(Activity a, String title, TextView summary, Runnable click) {
        return row(a, Ui.text(a, title, 16, Ui.color(a, UiTokens.Role.PRIMARY)), summary, click);
    }

    private static LinearLayout row(Activity a, TextView title, TextView summary, Runnable click) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(a, 52));
        LinearLayout labels = Ui.column(a);
        labels.addView(title);
        labels.addView(summary);
        row.addView(labels, Ui.weight());
        TextView arrow = Ui.text(a, "›", 21, Ui.color(a, UiTokens.Role.SECONDARY));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow);
        row.setFocusable(true);
        if (click != null) row.setOnClickListener(v -> click.run());
        return row;
    }

    /** 无会话时保留可读说明，移除行的操作语义和末尾引导箭头。 */
    private static void setRowAvailable(LinearLayout row, boolean enabled) {
        row.setEnabled(enabled);
        row.setClickable(enabled);
        row.setFocusable(enabled);
        row.getChildAt(1).setVisibility(enabled ? View.VISIBLE : View.GONE);
    }

    private static void dialog(Activity a, String title, LinearLayout body, Runnable onClosed) {
        ScrollView scroll = new ScrollView(a);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(title).setView(scroll)
                .setPositiveButton("返回", null).create();
        if (onClosed != null) dialog.setOnDismissListener(v -> onClosed.run());
        dialog.show();
    }
}

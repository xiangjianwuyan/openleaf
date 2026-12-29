package org.openleaf.reader;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.openleaf.reader.core.UiTokens;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Online entry points: explicitly search a chosen kind of source or browse an OPDS catalog. */
final class ExploreScreen {
    private static final String PREF = "openleaf_explore";
    private static final String KEY_HISTORY = "search_history";
    private static final String KEY_CHANNEL = "active_channel";
    private static final String KEY_DRAFT = "query_draft";

    // Keep indices so existing saved selections are still meaningful.
    private static final String[] CHANNELS = {"全部来源", "书源", "漫画", "视频", "音乐", "OPDS"};
    private static final String[] MEDIA_KINDS = {"", "", "comics", "video", "music", ""};
    private static final int OPDS = 5;

    private ExploreScreen() {}

    static void render(Activity activity, LinearLayout body) {
        SharedPreferences prefs = activity.getSharedPreferences(PREF, Activity.MODE_PRIVATE);
        final int[] active = {Math.max(0, Math.min(CHANNELS.length - 1, prefs.getInt(KEY_CHANNEL, 0)))};
        TextView heading = Ui.title(activity, "探索", 30);
        heading.setTypeface(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        body.addView(heading);
        Ui.gap(body, 4);
        body.addView(Ui.text(activity, "从你配置的来源搜索，或浏览在线书库目录。", 14,
                Ui.color(activity, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 14);

        HorizontalScrollView channelScroll = new HorizontalScrollView(activity);
        channelScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout channelRow = Ui.row(activity);
        channelScroll.addView(channelRow);
        body.addView(channelScroll);
        Ui.gap(body, 12);

        LinearLayout searchCard = Ui.groupCard(activity);
        TextView scope = Ui.title(activity, "搜索范围", 15);
        searchCard.addView(scope);
        Ui.gap(searchCard, 4);
        LinearLayout searchRow = Ui.row(activity);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText input = new EditText(activity);
        input.setHint("输入搜索关键词");
        input.setContentDescription("所选来源的搜索关键词");
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setTextColor(Ui.color(activity, UiTokens.Role.PRIMARY));
        input.setHintTextColor(Ui.color(activity, UiTokens.Role.SECONDARY));
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.color(activity, UiTokens.Role.DIVIDER)));
        input.setMinHeight(Ui.dp(activity, 48));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setText(prefs.getString(KEY_DRAFT, ""));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                prefs.edit().putString(KEY_DRAFT, s.toString()).apply();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchRow.addView(input, Ui.weight());
        Ui.hgap(searchRow, 8);
        Button search = Ui.primaryToken(activity, "搜索", () -> {}, "在所选来源搜索");
        searchRow.addView(search);
        searchCard.addView(searchRow);
        body.addView(searchCard);
        LinearLayout dynamic = Ui.column(activity);
        body.addView(dynamic);

        Button[] tabs = new Button[CHANNELS.length];
        Runnable refresh = () -> {
            for (int i = 0; i < tabs.length; i++) {
                boolean selected = i == active[0];
                tabs[i].setSelected(selected);
                tabs[i].setText((selected ? "✓ " : "") + CHANNELS[i]);
            }
            searchCard.setVisibility(active[0] == OPDS ? View.GONE : View.VISIBLE);
            scope.setText(active[0] <= 1 ? "按书源搜索" : "按" + CHANNELS[active[0]] + "接口搜索");
            renderDynamic(activity, prefs, active[0], input, dynamic);
        };
        Runnable submit = () -> {
            String query = input.getText().toString().trim();
            if (query.isEmpty()) {
                input.setError("请输入搜索关键词");
                return;
            }
            if (active[0] == OPDS) return;
            saveHistory(prefs, query);
            refresh.run();
            dispatchSearch(activity, active[0], query);
        };
        search.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || (event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_UP)) {
                submit.run();
                return true;
            }
            return false;
        });

        for (int i = 0; i < CHANNELS.length; i++) {
            final int index = i;
            if (i > 0) Ui.hgap(channelRow, 8);
            tabs[i] = Ui.secondaryToken(activity, CHANNELS[i], () -> {
                active[0] = index;
                prefs.edit().putInt(KEY_CHANNEL, index).apply();
                refresh.run();
            }, "切换到" + CHANNELS[i]);
            channelRow.addView(tabs[i]);
        }
        refresh.run();
    }

    private static void renderDynamic(Activity activity, SharedPreferences prefs, int channel,
                                      EditText input, LinearLayout container) {
        container.removeAllViews();
        if (channel != OPDS) {
            List<String> history = loadHistory(prefs);
            if (!history.isEmpty()) {
                Ui.gap(container, 10);
                LinearLayout historyCard = Ui.groupCard(activity);
                LinearLayout title = Ui.row(activity);
                title.setGravity(Gravity.CENTER_VERTICAL);
                title.addView(Ui.title(activity, "搜索历史", 15), Ui.weight());
                title.addView(Ui.secondaryToken(activity, "清空", () -> {
                    prefs.edit().remove(KEY_HISTORY).apply();
                    renderDynamic(activity, prefs, channel, input, container);
                }, "清空探索搜索历史"));
                historyCard.addView(title);
                for (String term : history) historyCard.addView(Ui.linkButton(activity, term, () -> {
                    input.setText(term);
                    input.setSelection(term.length());
                    saveHistory(prefs, term);
                    renderDynamic(activity, prefs, channel, input, container);
                    dispatchSearch(activity, channel, term);
                }, "搜索 " + term));
                container.addView(historyCard);
            }
        }

        if (channel != OPDS) {
            Ui.gap(container, 12);
            LinearLayout examples = Ui.groupCard(activity);
            examples.addView(Ui.title(activity, "关键词示例", 15));
            examples.addView(Ui.text(activity, "点选后在当前来源搜索；不是实时热榜。", 12,
                    Ui.color(activity, UiTokens.Role.SECONDARY)));
            HorizontalScrollView choices = new HorizontalScrollView(activity);
            choices.setHorizontalScrollBarEnabled(false);
            LinearLayout row = Ui.row(activity);
            for (String term : queryExamples(channel)) {
                if (row.getChildCount() > 0) Ui.hgap(row, 6);
                row.addView(Ui.secondaryToken(activity, term, () -> {
                    input.setText(term);
                    input.setSelection(term.length());
                    saveHistory(prefs, term);
                    renderDynamic(activity, prefs, channel, input, container);
                    dispatchSearch(activity, channel, term);
                }, "搜索 " + term));
            }
            choices.addView(row);
            examples.addView(choices);
            container.addView(examples);
        }
        Ui.gap(container, 12);
        LinearLayout sources = Ui.groupCard(activity);
        sources.addView(Ui.title(activity, channel == OPDS ? "在线书库目录" : "来源管理", 17));
        Ui.gap(sources, 6);
        if (channel <= 1) {
            sources.addView(Ui.groupRow(activity, "▤", "阅读书源", "导入、粘贴或管理 Legado JSON 书源",
                    () -> openLegado(activity, ""), "打开阅读书源管理"));
        }
        if (channel == 0 || (channel >= 2 && channel <= 4)) {
            String title = channel == 0 ? "在线媒体接口" : CHANNELS[channel] + "接口";
            sources.addView(Ui.groupRow(activity, "◈", title,
                    "选择单一接口搜索 · 可添加、导入、导出和移除",
                    () -> openMediaSource(activity, channel, ""), "打开" + title + "管理"));
        }
        if (channel == 0 || channel == OPDS) {
            sources.addView(Ui.groupRow(activity, "▥", "浏览 OPDS", "进入已配置的目录浏览与下载，不做全网搜索",
                    () -> activity.startActivity(new Intent(activity, CatalogActivity.class)), "浏览或管理 OPDS 目录"));
        }
        container.addView(sources);
    }

    private static List<String> queryExamples(int channel) {
        switch (channel) {
            case 2: return java.util.Arrays.asList("全彩", "短篇", "连载中", "经典");
            case 3: return java.util.Arrays.asList("电影", "电视剧", "动漫", "纪录片");
            case 4: return java.util.Arrays.asList("华语", "日韩", "欧美", "纯音乐");
            default: return java.util.Arrays.asList("科幻", "悬疑", "历史", "经典文学");
        }
    }

    private static void dispatchSearch(Activity activity, int channel, String query) {
        if (channel <= 1) openLegado(activity, query);
        else if (channel != OPDS) openMediaSource(activity, channel, query);
    }

    private static void openLegado(Activity activity, String query) {
        activity.startActivity(SourceSearchIntent.withQuery(new Intent(activity, LegadoActivity.class), query));
    }

    private static void openMediaSource(Activity activity, int channel, String query) {
        activity.startActivity(MediaSourceActivity.onlineSourcesIntent(activity, MEDIA_KINDS[channel], query));
    }

    private static List<String> loadHistory(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_HISTORY, "");
        List<String> out = new ArrayList<>();
        if (raw != null) for (String s : raw.split("\\n")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static void saveHistory(SharedPreferences prefs, String query) {
        Set<String> set = new LinkedHashSet<>();
        // Legacy history stores one entry per line: prevent pasted line breaks becoming extra entries.
        set.add(query.replace('\r', ' ').replace('\n', ' '));
        for (String old : loadHistory(prefs)) {
            if (set.size() >= 9) break;
            set.add(old);
        }
        prefs.edit().putString(KEY_HISTORY, String.join("\n", set)).apply();
    }
}

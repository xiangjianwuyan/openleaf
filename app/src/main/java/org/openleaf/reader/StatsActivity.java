package org.openleaf.reader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.openleaf.reader.core.StatsExport;
import org.openleaf.reader.core.UiTokens;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 阅读统计页：今日/累计/连续天数 + 近 7 日柱状 + 近 12 周热力图 + 书籍时长榜。 */
public final class StatsActivity extends Activity {
    private static final int EXPORT_MARKDOWN = 421;
    private static final int EXPORT_CSV = 422;
    private ReadingStatsStore stats;
    private boolean exporting;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        stats = new ReadingStatsStore(this);
        LinearLayout root = Ui.column(this);
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        LinearLayout header = Ui.row(this);
        header.addView(Ui.iconButton(this, "‹", this::finish, "返回上一页"));
        header.addView(Ui.sectionTitle(this, "阅读记录"), Ui.weight());
        header.setBackgroundColor(Ui.color(this, UiTokens.Role.SURFACE));
        root.addView(header);
        root.addView(Ui.rule(this));
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 20);
        body.addView(Ui.hero(this, "阅读概览"));
        Ui.gap(body, 16);

        long total = stats.totalSeconds();
        long today = stats.todaySeconds();
        int streak = stats.streakDays();
        int activeDays = stats.activeDays();
        int goal = getSharedPreferences("shelf", 0).getInt("daily_goal_pages", 20);
        int todayPages = org.openleaf.reader.core.ReadingHabit.secondsToPages(today);
        float todayProgress = goal > 0 ? Math.min(1f, (float) todayPages / goal) : 0f;
        long estimated = org.openleaf.reader.core.ReadingLedger.estimateRemainingSeconds(today, todayProgress);
        org.openleaf.reader.core.ReadingHabit.State habitState = new org.openleaf.reader.core.ReadingHabit.State(goal);
        java.util.Map<String, Long> recent = stats.dailyTotals(400);
        for (java.util.Map.Entry<String, Long> entry : recent.entrySet())
            habitState.addPages(java.time.LocalDate.parse(entry.getKey()),
                    org.openleaf.reader.core.ReadingHabit.secondsToPages(entry.getValue()));
        org.openleaf.reader.core.ReadingHabit.Habit habit = org.openleaf.reader.core.ReadingHabit.habitOf(habitState, java.time.LocalDate.now());

        LinearLayout overview = Ui.column(this);
        overview.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(overview, 18);
        LinearLayout todayHead = Ui.row(this);
        todayHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        todayHead.addView(Ui.subtitle(this, "今日阅读与听读"), Ui.weight());
        TextView goalBadge = Ui.text(this,
                "目标 " + todayPages + "/" + (goal > 0 ? goal + "页" : "未设") + (habit.done ? " ✓" : ""),
                12, habit.done ? Ui.color(this, UiTokens.Role.ACCENT) : Ui.color(this, UiTokens.Role.SECONDARY));
        goalBadge.setBackground(Ui.pill(this, Ui.color(this, habit.done ? UiTokens.Role.ACCENT_SOFT : UiTokens.Role.SOFT)));
        goalBadge.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        goalBadge.setOnClickListener(v -> showGoalDialog(goal));
        goalBadge.setContentDescription("设置每日阅读目标，当前 " + goal + " 页");
        todayHead.addView(goalBadge);
        overview.addView(todayHead);
        overview.addView(Ui.hero(this, duration(today)));
        Ui.gap(overview, 12);
        overview.addView(Ui.rule(this));
        Ui.gap(overview, 12);
        LinearLayout metrics = Ui.row(this);
        metrics.addView(statMetric("累计时长", duration(total)), Ui.weight());
        metrics.addView(statMetric("连续阅读", streak + " 天"), Ui.weight());
        metrics.addView(statMetric("活跃天数", activeDays + " 天"), Ui.weight());
        overview.addView(metrics);
        Ui.gap(overview, 10);
        // 汇总为各媒介之和，不是去重后的实际经过时长。
        java.util.Map<org.openleaf.reader.core.ReadingLedger.Kind, Long> byKind = stats.totalsByKind();
        StringBuilder split = new StringBuilder("各媒介分别累计；边读边听时两项均计。  ");
        for (org.openleaf.reader.core.ReadingLedger.Kind kind : org.openleaf.reader.core.ReadingLedger.Kind.values()) {
            long value = byKind.get(kind) == null ? 0L : byKind.get(kind);
            split.append(kind.label()).append(' ').append(duration(value)).append("  ");
        }
        overview.addView(Ui.micro(this, split.toString().trim()));
        overview.addView(Ui.micro(this, org.openleaf.reader.core.ReadingLedger.estimatedLabel(estimated)));
        body.addView(overview);
        Ui.gap(body, 18);

        body.addView(Ui.sectionTitle(this, "阅读热力图（近 12 周）"));
        Ui.gap(body, 8);
        LinearLayout heatCard = Ui.column(this);
        heatCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(heatCard, 16);
        heatCard.addView(Ui.micro(this, "每格一天，颜色越深读得越久，点击格点查看当日时长"));
        Ui.gap(heatCard, 6);
        addDailyHeatmap(heatCard, stats.dailyTotals(StatsExport.DAYS));
        Ui.gap(heatCard, 6);
        heatCard.addView(Ui.linkButton(this, "导出近 12 周记录（Markdown / CSV）", this::chooseExportFormat, "导出近 12 周阅读记录"));
        body.addView(heatCard);
        Ui.gap(body, 18);

        body.addView(Ui.sectionTitle(this, "最近 7 天"));
        Ui.gap(body, 8);
        LinearLayout barCard = Ui.column(this);
        barCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(barCard, 16);
        Map<String, Long> last7 = stats.dailyTotals(7);
        barCard.addView(new BarChart(this, last7));
        body.addView(barCard);
        Ui.gap(body, 18);

        body.addView(Ui.sectionTitle(this, "读得最多"));
        Ui.gap(body, 8);
        LinearLayout rankCard = Ui.column(this);
        rankCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(rankCard, 16);
        List<ReadingStatsStore.BookTime> ranking = stats.bookRanking(10);
        if (ranking.isEmpty()) {
            rankCard.addView(Ui.subtitle(this, "还没有阅读记录"));
        } else {
            for (int i = 0; i < ranking.size(); i++) {
                if (i > 0) rankCard.addView(Ui.rule(this));
                ReadingStatsStore.BookTime item = ranking.get(i);
                LinearLayout row = Ui.row(this);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
                TextView titleView = Ui.text(this, (i + 1) + ". " + item.title, 14, Ui.color(this, UiTokens.Role.PRIMARY));
                titleView.setSingleLine(true);
                titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(titleView, Ui.weight());
                TextView durView = Ui.text(this, duration(item.seconds), 13, Ui.color(this, UiTokens.Role.SECONDARY));
                durView.setPadding(Ui.dp(this, 12), 0, 0, 0);
                row.addView(durView);
                rankCard.addView(row);
            }
        }
        body.addView(rankCard);
        Ui.gap(body, 20);
        addRecommendations(body);
        Ui.gap(body, 16);
        body.addView(Ui.secondaryToken(this, "清空统计", () -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("清空阅读记录")
                    .setMessage("将删除本机所有阅读时长统计，不影响书籍与标注。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空", (d, w) -> { stats.clearAll(); recreate(); })
                    .show();
        }, "清空本机阅读统计"));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private LinearLayout statMetric(String label, String value) {
        LinearLayout col = Ui.column(this);
        col.addView(Ui.micro(this, label));
        Ui.gap(col, 2);
        TextView v = Ui.text(this, value, 16, Ui.color(this, UiTokens.Role.PRIMARY));
        v.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        col.addView(v);
        return col;
    }

    private void chooseExportFormat() {
        if (exporting) return;
        new android.app.AlertDialog.Builder(this).setTitle("导出格式")
                .setItems(new String[]{"Markdown (.md)", "CSV (.csv)"}, (dialog, which) -> {
                    StatsExport format = which == 0 ? StatsExport.MARKDOWN : StatsExport.CSV;
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType(format.mimeType)
                            .putExtra(Intent.EXTRA_TITLE, "openleaf-reading-" + LocalDate.now() + format.extension);
                    try {
                        startActivityForResult(intent, which == 0 ? EXPORT_MARKDOWN : EXPORT_CSV);
                    } catch (android.content.ActivityNotFoundException error) {
                        showExportStatus("没有可用的系统文件保存界面");
                    }
                }).setNegativeButton("取消", null).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != EXPORT_MARKDOWN && request != EXPORT_CSV) || result != RESULT_OK) return;
        android.net.Uri uri = data == null ? null : data.getData();
        if (uri == null) {
            showExportStatus("未取得保存位置");
            return;
        }
        StatsExport format = request == EXPORT_MARKDOWN ? StatsExport.MARKDOWN : StatsExport.CSV;
        exporting = true;
        new Thread(() -> {
            String status;
            try {
                byte[] bytes = format.render(stats.dailyTotals(StatsExport.DAYS)).getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException("No output stream");
                    out.write(bytes);
                }
                status = "阅读记录已导出";
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("OpenLeafStats", "Could not export reading statistics", error);
                status = "导出失败，未能保存阅读记录";
            }
            String message = status;
            runOnUiThread(() -> {
                exporting = false;
                showExportStatus(message);
            });
        }, "openleaf-stats-export").start();
    }

    private void showExportStatus(String message) {
        android.widget.Toast.makeText(getApplicationContext(), message, android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * 顶部「为你推荐」区块：拼装现有只读数据源喂给 core/Recommendation，
     * 同步计算（与设计 §12 的「正在根据本机阅读记录计算…」同帧出结果）。
     */
    private void addRecommendations(LinearLayout body) {
        body.addView(Ui.title(this, "为你推荐 · 仅根据本机记录", 16));
        TextView state = Ui.text(this, "正在根据本机阅读记录计算…", 13, Ui.MUTED);
        body.addView(state);
        java.util.List<org.openleaf.reader.core.Recommendation.Suggestion> suggestions = recommend();
        if (suggestions == null) {
            state.setText("记录还不够：读满 1 分钟并留下标签后，这里会出现本地推荐");
        } else if (suggestions.isEmpty()) {
            state.setText("书架里暂无可推荐的其他书籍");
        } else {
            state.setVisibility(View.GONE);
            for (final org.openleaf.reader.core.Recommendation.Suggestion s : suggestions) {
                TextView line = Ui.text(this, s.title + "  ·  " + s.reason, 13, Ui.INK);
                line.setMaxLines(2);
                line.setEllipsize(android.text.TextUtils.TruncateAt.END);
                line.setContentDescription("查看书籍详情 " + s.title);
                line.setOnClickListener(v -> startActivity(new Intent(this, BookDetailActivity.class)
                        .putExtra("bookId", s.bookId)));
                body.addView(line);
            }
        }
        Ui.gap(body, 18);
    }

    /**
     * 只读拼装：bookRanking(50) → 时长；allTags() → 标签；opened_&lt;id&gt; → 最近阅读；all() → 候选。
     * 返回 null 表示信号不足（§12 数据不足态），空列表表示信号有但无候选。
     */
    private java.util.List<org.openleaf.reader.core.Recommendation.Suggestion> recommend() {
        try {
            BookStore store = new BookStore(this);
            Map<String, List<String>> tags = store.allTags();
            SharedPreferences reading = getSharedPreferences("reader", 0);
            List<org.openleaf.reader.core.Recommendation.Signal> signals =
                    new java.util.ArrayList<>();
            int usable = 0;
            for (ReadingStatsStore.BookTime bookTime : stats.bookRanking(50)) {
                List<String> bookTags = tags.get(bookTime.bookId);
                long opened = reading.getLong("opened_" + bookTime.bookId, 0);
                if (bookTags == null || bookTags.isEmpty()) continue;
                if (bookTime.seconds < org.openleaf.reader.core.Recommendation.DEFAULT_MIN_SECONDS || opened <= 0) continue;
                usable++;
                signals.add(new org.openleaf.reader.core.Recommendation.Signal(
                        bookTime.bookId, bookTags, bookTime.seconds, opened));
            }
            if (usable == 0) return null;
            List<org.openleaf.reader.core.Recommendation.Candidate> candidates =
                    new java.util.ArrayList<>();
            for (BookStore.Book book : store.all()) {
                List<String> bookTags = tags.get(book.id);
                candidates.add(new org.openleaf.reader.core.Recommendation.Candidate(
                        book.id, book.title, bookTags == null ? java.util.Collections.<String>emptyList() : bookTags));
            }
            return org.openleaf.reader.core.Recommendation.rank(signals, candidates,
                    java.util.Collections.<String>emptySet(), org.openleaf.reader.core.Recommendation.DEFAULT_LIMIT);
        } catch (Exception unavailable) {
            // 无数据库/授权异常时按「数据不足」中性文案收口，不抛原始异常
            return null;
        }
    }

    private void showGoalDialog(int current) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(current));
        input.setHint("页数，0 表示关闭目标");
        new android.app.AlertDialog.Builder(this)
                .setTitle("每日阅读目标")
                .setMessage("按 90 秒 ≈ 1 页换算；0 表示关闭。")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        int value = Integer.parseInt(input.getText().toString().trim());
                        if (value < 0 || value > 500) throw new NumberFormatException();
                        getSharedPreferences("shelf", 0).edit().putInt("daily_goal_pages", value).apply();
                        recreate();
                    } catch (NumberFormatException invalid) {
                        android.widget.Toast.makeText(this, "请输入 0–500 之间的页数", android.widget.Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    static String duration(long seconds) {
        long s = Math.max(0, seconds);
        long hours = s / 3600;
        long minutes = (s % 3600) / 60;
        if (hours > 0) return hours + " 小时 " + minutes + " 分";
        return minutes + " 分钟";
    }

    /** 横向 7 日柱状图：柱高按当天秒数归一化。 */
    private static final class BarChart extends View {
        private final Map<String, Long> data;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        BarChart(Context c, Map<String, Long> data) {
            super(c);
            this.data = data;
            bar.setColor(0xFF6B8E6B);
            label.setColor(Ui.MUTED);
            label.setTextSize(Ui.dp(c, 11));
            setMinimumHeight(Ui.dp(c, 150));
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long max = 1;
            for (long v : data.values()) max = Math.max(max, v);
            int n = data.size();
            float slot = getWidth() / (float) n;
            float base = getHeight() - Ui.dp(getContext(), 24);
            int i = 0;
            for (Map.Entry<String, Long> entry : data.entrySet()) {
                float h = (float) entry.getValue() / max * (base - Ui.dp(getContext(), 12));
                float x = i * slot + slot * 0.25f;
                canvas.drawRect(x, base - h, x + slot * 0.5f, base, bar);
                String day = entry.getKey().substring(8);
                canvas.drawText(day, x + slot * 0.25f - Ui.dp(getContext(), 6), getHeight() - Ui.dp(getContext(), 6), label);
                i++;
            }
        }
    }

    private void addDailyHeatmap(LinearLayout body, Map<String, Long> data) {
        LocalDate today = LocalDate.now();
        LocalDate first = today.minusDays(StatsExport.DAYS - 1L);
        LinearLayout card = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
        Ui.pad(card, 12);
        Heatmap heatmap = new Heatmap(this, first, data);
        card.addView(heatmap, new LinearLayout.LayoutParams(-1, Ui.dp(this, 142)));
        LinearLayout row = Ui.row(this);
        TextView details = Ui.text(this, "", 14, Ui.color(this, UiTokens.Role.PRIMARY));
        details.setGravity(android.view.Gravity.CENTER);
        details.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        android.widget.Button prev = Ui.iconButton(this, "‹", () -> heatmap.select(heatmap.selected - 1), "前一天");
        android.widget.Button next = Ui.iconButton(this, "›", () -> heatmap.select(heatmap.selected + 1), "后一天");
        row.addView(prev);
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(next);
        card.addView(row);
        heatmap.onChanged = () -> {
            LocalDate day = first.plusDays(heatmap.selected);
            long seconds = heatmap.seconds[heatmap.selected];
            details.setText((today.equals(day) ? "今天 · " : "") + day + "\n" + (seconds == 0 ? "未阅读" : duration(seconds)));
            prev.setEnabled(heatmap.selected > 0);
            next.setEnabled(heatmap.selected < StatsExport.DAYS - 1);
        };
        heatmap.select(StatsExport.DAYS - 1);
        body.addView(card);
    }

    /** 84 天与导出同口径；实际周一对齐，前后空格不可选。 */
    private static final class Heatmap extends View {
        private final long[] seconds = new long[StatsExport.DAYS];
        private final int leading, weeks;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int selected;
        private Runnable onChanged;

        Heatmap(Context c, LocalDate first, Map<String, Long> data) {
            super(c);
            leading = first.getDayOfWeek().getValue() - 1;
            weeks = (leading + seconds.length + 6) / 7;
            for (int i = 0; i < seconds.length; i++) seconds[i] = data.getOrDefault(first.plusDays(i).toString(), 0L);
            // 上一日/下一日提供完整的键盘和读屏操作路径。
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void select(int day) {
            if (day < 0 || day >= seconds.length) return;
            selected = day;
            invalidate();
            if (onChanged != null) onChanged.run();
        }

        private float step() { return Math.min(getWidth() / (float) weeks, getHeight() / 7f); }
        private float insetX(float step) { return (getWidth() - step * weeks) / 2f; }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float step = step();
            if (step <= 0) return;
            float gap = Math.min(Ui.dp(getContext(), 2), step / 5);
            int accent = Ui.color(getContext(), UiTokens.Role.ACCENT);
            for (int i = 0; i < seconds.length; i++) {
                int slot = i + leading;
                float x = insetX(step) + (slot / 7) * step;
                float y = (slot % 7) * step;
                long value = seconds[i];
                paint.setColor((accent & 0x00ffffff) | ((value <= 0 ? 0x22 : value < 60 ? 0x55 : value < 600 ? 0x99 : 0xff) << 24));
                canvas.drawRoundRect(x + gap, y + gap, x + step - gap, y + step - gap, gap, gap, paint);
                if (selected == i) {
                    paint.setColor(Ui.color(getContext(), UiTokens.Role.PRIMARY));
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(gap);
                    canvas.drawRoundRect(x + gap, y + gap, x + step - gap, y + step - gap, gap, gap, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                float step = step();
                float x = event.getX() - insetX(step), y = event.getY();
                if (step > 0 && x >= 0 && x < weeks * step && y >= 0 && y < 7 * step) {
                    performClick();
                    select((int)(x / step) * 7 + (int)(y / step) - leading);
                }
            }
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }
}

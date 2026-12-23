package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;


/**
 * 文件名：ReaderPageMotionInstrumentation.java
 * 所属模块：Android / 阅读器设备验证
 * 文件职责：在隔离 QA 包中逐项触发原生分页动画，确认各动画可绘制并能正常收尾。
 *
 * <p>该检查不读取正式书库，也不判断视觉审美；它只验证动画入口、Canvas 绘制和清理路径没有
 * 因截图、裁剪或状态复位而崩溃。最终观感仍需在同一设备上人工检查。</p>
 */
public final class ReaderPageMotionInstrumentation extends Instrumentation {
    private static final String QA = "org.openleaf.reader.localreaderqa";
    private int passed;
    private int failed;
    private final StringBuilder report = new StringBuilder("\n");

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        try {
            Context target = getTargetContext();
            require(BuildConfig.DEBUG && QA.equals(target.getPackageName()),
                    "isolated QA package required");
            for (int motion : new int[]{1, ReaderPagingScroll.PAPER_TURN,
                    ReaderPagingScroll.COVER_TURN, ReaderPagingScroll.INK_WASH_TURN}) {
                checkMotion(target, motion);
            }
            for (int motion : new int[]{1, 2, 3, 4, 5}) {
                checkEpubMotion(target, motion);
            }
        } catch (Throwable error) {
            failed++;
            report.append("FAIL reader page motion: ").append(error).append('\n');
        } finally {
            report.append("RESULT passed=").append(passed)
                    .append(" failed=").append(failed).append('\n');
            Bundle result = new Bundle();
            result.putInt("passed", passed);
            result.putInt("failed", failed);
            result.putString("stream", report.toString());
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void checkEpubMotion(Context context, int motion) throws Exception {
        final EpubPageMotionFrame[] holder = new EpubPageMotionFrame[1];
        runOnMainSync(() -> {
            EpubPageMotionFrame frame = new EpubPageMotionFrame(context);
            android.webkit.WebView page = new android.webkit.WebView(context);
            page.loadDataWithBaseURL(null, "<html><body><p>EPUB QA page</p></body></html>",
                    "text/html", "UTF-8", null);
            frame.addView(page, new android.widget.FrameLayout.LayoutParams(-1, -1));
            frame.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY));
            frame.layout(0, 0, 720, 1280);
            frame.prepare(motion, 0xFFF7F5F0, 1);
            require(frame.active(), "EPUB motion did not capture mode " + motion);
            frame.enter();
            holder[0] = frame;
        });
        SystemClock.sleep(120);
        runOnMainSync(() -> {
            require(holder[0].active(), "EPUB motion ended before intermediate frame " + motion);
            holder[0].stop();
            require(!holder[0].active(), "EPUB motion did not clean up mode " + motion);
        });
        passed++;
        report.append("PASS epub motion ").append(motion).append('\n');
    }

    private void checkMotion(Context context, int motion) throws Exception {
        final ReaderPagingScroll[] holder = new ReaderPagingScroll[1];
        runOnMainSync(() -> {
            ReaderPagingScroll scroll = new ReaderPagingScroll(context,
                    direction -> true, new ReaderPagingScroll.Taps() {
                        @Override public void tap(float x, float y) { }
                        @Override public void edge(int direction) { }
                    });
            TextView body = new TextView(context);
            body.setText("第一页正文。用于验证翻页动画的旧页截图、裁切和目标页绘制。"
                    + "第二段正文用于填满可见页面。");
            body.setTextSize(20);
            scroll.setBody(body);
            scroll.addView(body, new android.widget.ScrollView.LayoutParams(-1, -1));
            scroll.setPaged(true);
            scroll.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY));
            scroll.layout(0, 0, 720, 1280);
            scroll.frame(0, 1280, true, true);
            scroll.preparePaperTurn(motion, 0xFFF7F5F0);
            scroll.enter(1, motion);
            holder[0] = scroll;
            Bitmap bitmap = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888);
            scroll.draw(new Canvas(bitmap));
            bitmap.recycle();
        });
        // 让主线程继续驱动 ValueAnimator；Instrumentation 线程在中途检查确实进入动画态。
        SystemClock.sleep(120);
        runOnMainSync(() -> {
            if (motion == 1) {
                float offset = holder[0].getChildAt(0).getTranslationX();
                require(Math.abs(offset) > 1f && Math.abs(offset) < holder[0].getWidth(),
                        "slide did not enter an intermediate frame");
            }
        });
        SystemClock.sleep(360);
        runOnMainSync(() -> {
            holder[0].stopMotion();
            Bitmap bitmap = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888);
            holder[0].draw(new Canvas(bitmap));
            bitmap.recycle();
        });
        passed++;
        report.append("PASS motion ").append(motion).append('\n');
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}

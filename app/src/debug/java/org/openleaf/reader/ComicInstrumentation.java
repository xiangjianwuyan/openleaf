package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 漫画侧墨水屏开关的真机回归：合成一份 CBZ（两页 PNG），真正打开 ComicActivity，
 * 点「墨水屏：关」后要求灰度滤镜落到三张页图上并写入共享开关，再点一次必须逐项还原。
 */
public final class ComicInstrumentation extends Instrumentation {
    private final StringBuilder report = new StringBuilder();
    private Activity activity;
    private File archive;
    private Boolean einkBefore;

    private interface Check { void run() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS: comic e-ink toggle\n" + report);
            result.putInt("passed", 1);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL comic e-ink toggle\n" + report + Log.getStackTraceString(error));
            result.putString("failure", error.toString());
            finish(1, result);
        } finally {
            cleanup();
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        if (!context.getPackageName().endsWith(".localreaderqa")) throw new AssertionError("requires isolated QA application");
        ReaderDeviceTestSupport.foreground(this);
        SharedPreferences prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        einkBefore = prefs.contains("readerEinkMode") ? prefs.getBoolean("readerEinkMode", false) : null;
        prefs.edit().putBoolean("readerEinkMode", false).apply();
        archive = cbz();
        activity = (Activity) ReaderDeviceTestSupport.start(this, new Intent(context, ComicActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(Uri.fromFile(archive)));
        try {
            await("comic page rendered", () -> visiblePage() != null && activity.hasWindowFocus());
        } catch (AssertionError error) {
            throw new AssertionError(error.getMessage() + ": status=" + ((TextView) field("comicStatus")).getText()
                    + ", pages=" + ((java.util.List<?>) field("pageFiles")).size()
                    + ", drawable=" + (visiblePage() != null) + ", focus=" + activity.hasWindowFocus(), error);
        }
        require(visiblePage().getColorFilter() == null, "墨水屏关闭时漫画页不应有滤镜");
        require(label("墨水屏：关"), "漫画工具行缺少墨水屏开关");
        require(click("墨水屏：关"), "墨水屏按钮不可点击");
        await("e-ink filter applied to comic pages", () -> image().getColorFilter() != null
                && left().getColorFilter() != null && right().getColorFilter() != null
                && prefs.getBoolean("readerEinkMode", false));
        require(label("墨水屏：开"), "开关后按钮文案未更新");
        report.append("PASS comic e-ink toggle applies grayscale to all page views and persists\n");
        exercisePageJump();
        exerciseZoom();
        require(click("墨水屏：开"), "墨水屏按钮第二次不可点击");
        await("e-ink filter removed", () -> image().getColorFilter() == null
                && left().getColorFilter() == null && right().getColorFilter() == null
                && !prefs.getBoolean("readerEinkMode", true));
        report.append("PASS turning e-ink off restores unfiltered pages\n");
        // 再打开一次：开关来自共享偏好，冷启动即可生效，不需要用户重开。
        prefs.edit().putBoolean("readerEinkMode", true).apply();
        runOnMainSync(activity::finish);
        waitForIdleSync();
        activity = (Activity) ReaderDeviceTestSupport.start(this, new Intent(context, ComicActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(Uri.fromFile(archive)));
        await("comic reopened with e-ink", () -> visiblePage() != null && visiblePage().getColorFilter() != null);
        report.append("PASS reopening the comic restores e-ink mode from preferences\n");
    }

    private ImageView visiblePage() throws Exception {
        for (ImageView view : new ImageView[]{image(), left(), right()}) {
            if (view.isShown() && view.getDrawable() != null) return view;
        }
        return null;
    }

    private void exercisePageJump() throws Exception {
        int before = (Integer) field("currentPage");
        int target = before == 0 ? 1 : 0;
        for (boolean confirm : new boolean[]{false, true}) {
            tap((View) field("pageLabel"));
            await("page jump opened", () -> field("methodDialog") instanceof android.app.AlertDialog);
            android.app.AlertDialog dialog = (android.app.AlertDialog) field("methodDialog");
            android.widget.SeekBar slider = findSlider(dialog.getWindow().getDecorView());
            require(slider != null && slider.getMax() == 1, "page slider missing or invalid");
            await("page jump focused", slider::hasWindowFocus);
            int[] location = new int[2];
            slider.getLocationOnScreen(location);
            int x=location[0]+(target==0?slider.getPaddingLeft():slider.getWidth()-slider.getPaddingRight()-1);
            int y=location[1]+slider.getHeight()/2;
            long down=android.os.SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}){
                MotionEvent event=MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,x,y,0);
                event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                try{sendPointerSync(event);}finally{event.recycle();}
            }
            await("slider selected page", () -> slider.getProgress()==target);
            require((Integer)field("currentPage")==before,"slider changed page before confirmation");
            tap(dialog.getButton(confirm?android.app.AlertDialog.BUTTON_POSITIVE:android.app.AlertDialog.BUTTON_NEGATIVE));
            await("page jump closed", () -> !dialog.isShowing() && activity.hasWindowFocus());
            require((Integer)field("currentPage")== (confirm?target:before),"cancel or confirm changed the wrong page");
        }
        report.append("PASS comic page slider preview, cancel and confirm\n");
    }

    private static android.widget.SeekBar findSlider(View view) {
        if(view instanceof android.widget.SeekBar) return (android.widget.SeekBar)view;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                android.widget.SeekBar result=findSlider(group.getChildAt(i));if(result!=null)return result;
            }
        }
        return null;
    }

    private void exerciseZoom() throws Exception {
        int page = (Integer) field("currentPage");
        tap(visiblePage());
        await("comic zoom dialog", () -> field("zoomDialog") != null);
        android.app.Dialog dialog = (android.app.Dialog) field("zoomDialog");
        ZoomImageView zoom = zoomView(dialog.getWindow().getDecorView());
        require(zoom != null, "zoom image missing");
        await("comic zoom focused", () -> zoom.hasWindowFocus() && zoom.getWidth() > 0);
        Field paint = ZoomImageView.class.getDeclaredField("paint");
        paint.setAccessible(true);
        require(((android.graphics.Paint) paint.get(zoom)).getColorFilter() != null,
                "zoom must preserve the page grayscale filter");
        Field transform = ZoomImageView.class.getDeclaredField("matrix");
        transform.setAccessible(true);
        android.graphics.Matrix matrix = (android.graphics.Matrix) transform.get(zoom);
        float[] initial = transformValues(matrix);
        int[] position = new int[2];
        runOnMainSync(() -> zoom.getLocationOnScreen(position));
        float x = position[0] + zoom.getWidth() / 2f;
        float y = position[1] + zoom.getHeight() / 2f;
        float radius = zoom.getWidth() * .07f;
        long now = SystemClock.uptimeMillis();
        motion(now, 0, x - radius, y);
        motion(now, 5 | (1 << 8), x - radius, y, x + radius, y);
        for (int i = 1; i <= 12; i++) {
            float span = radius * (1f + i * .32f);
            motion(now, 2, x - span, y, x + span, y);
        }
        float span = radius * (1f + 12 * .32f);
        motion(now, 6 | (1 << 8), x - span, y, x + span, y);
        motion(now, 1, x - span, y);
        float[] zoomed = transformValues(matrix);
        require(zoomed[0] > initial[0] * 1.3f, "pinch did not accumulate zoom");
        now = SystemClock.uptimeMillis();
        motion(now, 0, x, y);
        motion(now, 2, x + radius, y);
        motion(now, 2, x + 2 * radius, y);
        motion(now, 1, x + 2 * radius, y);
        require(Math.abs(transformValues(matrix)[2] - zoomed[2]) > 10f, "zoom did not pan");
        View decor = dialog.getWindow().getDecorView();
        View fit = findText(decor, "适屏"), close = findText(decor, "关闭");
        require(fit != null && close != null && findText(decor, (page + 1) + " / 2") != null,
                "zoom toolbar missing page indicator or actions");
        tap(fit);
        await("zoom restored to fit", () -> java.util.Arrays.equals(initial, transformValues(matrix)));
        tap(close);
        await("comic zoom closed", () -> field("zoomDialog") == null);
        require((Integer) field("currentPage") == page, "closing zoom changed page");
        await("comic page focused after close", () -> activity.hasWindowFocus());
        tap(visiblePage());
        await("comic zoom reopened", () -> field("zoomDialog") != null);
        android.app.Dialog reopened = (android.app.Dialog) field("zoomDialog");
        ZoomImageView reopenedImage = zoomView(reopened.getWindow().getDecorView());
        require(reopenedImage != null, "reopened image missing");
        await("reopened zoom focused", () -> reopenedImage.hasWindowFocus());
        tap(reopenedImage);
        await("comic zoom closed by image tap", () -> field("zoomDialog") == null);
        require((Integer) field("currentPage") == page, "closing by image tap changed page");
        report.append("PASS comic zoom page indicator, grayscale, pinch, pan, fit, and two close actions preserve page\n");
    }

    private float[] transformValues(android.graphics.Matrix matrix) {
        float[] values = new float[9];
        runOnMainSync(() -> matrix.getValues(values));
        return values;
    }

    private void tap(View view) {
        int[] position = new int[2];
        runOnMainSync(() -> view.getLocationOnScreen(position));
        float x = position[0] + view.getWidth() / 2f, y = position[1] + view.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        motion(now, 0, x, y);
        motion(now, 1, x, y);
    }

    private void motion(long down, int action, float... xy) {
        int count = xy.length / 2;
        android.view.MotionEvent.PointerProperties[] ids = new android.view.MotionEvent.PointerProperties[count];
        android.view.MotionEvent.PointerCoords[] points = new android.view.MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            ids[i] = new android.view.MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
            points[i] = new android.view.MotionEvent.PointerCoords();
            points[i].x = xy[i * 2]; points[i].y = xy[i * 2 + 1];
            points[i].pressure = 1f; points[i].size = 1f;
        }
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                action, count, ids, points, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private static ZoomImageView zoomView(View root) {
        if (root instanceof ZoomImageView) return (ZoomImageView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                ZoomImageView found = zoomView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private ImageView image() throws Exception {
        Field field = ComicActivity.class.getDeclaredField("imageView");
        field.setAccessible(true);
        return (ImageView) field.get(activity);
    }

    private ImageView left() throws Exception { return (ImageView) field("leftView"); }

    private ImageView right() throws Exception { return (ImageView) field("rightView"); }

    private Object field(String name) throws Exception {
        Field field = ComicActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }

    private boolean label(String text) {
        return findText(activity.getWindow().getDecorView(), text) != null;
    }

    private boolean click(String text) {
        final boolean[] done = new boolean[1];
        runOnMainSync(() -> {
            View target = findText(activity.getWindow().getDecorView(), text);
            done[0] = target != null && target.isEnabled() && target.performClick();
        });
        return done[0];
    }

    private static View findText(View root, String label) {
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if (label.contentEquals(String.valueOf(text.getText())) && text.isShown()) return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void await(String label, java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long until = SystemClock.uptimeMillis() + 15_000L;
        do {
            if (condition.call()) return;
            SystemClock.sleep(80L);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(label);
    }

    private File cbz() throws Exception {
        File dir = new File(getTargetContext().getCacheDir(), "qa-comic-eink-check");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("cannot create comic fixture dir");
        File file = File.createTempFile("eink-check-", ".cbz", dir);
        Bitmap bitmap = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        bitmap.setPixel(32, 48, Color.RED);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
        bitmap.recycle();
        byte[] page = png.toByteArray();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (int i = 1; i <= 2; i++) {
                out.putNextEntry(new ZipEntry("page-" + i + ".png"));
                out.write(page);
                out.closeEntry();
            }
        }
        return file;
    }

    private void cleanup() {
        if (activity != null) {
            try { runOnMainSync(activity::finish); } catch (RuntimeException ignored) { }
            activity = null;
        }
        try {
            SharedPreferences prefs = getTargetContext().getSharedPreferences("reader", 0);
            if (einkBefore != null) prefs.edit().putBoolean("readerEinkMode", einkBefore).apply();
            else prefs.edit().remove("readerEinkMode").apply();
        } catch (RuntimeException ignored) { }
        if (archive != null) {
            File dir = archive.getParentFile();
            archive.delete();
            if (dir != null) dir.delete();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

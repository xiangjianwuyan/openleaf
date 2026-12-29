/**
 * 文件名：VideoSessionInstrumentation.java
 * 所属模块：Android / 隔离视频验收
 * 文件职责：用相同的 QA 样片采集改造前后的画面、操作与跨页状态。
 */
package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.openleaf.reader.core.MediaDownloads;

/** 仅使用应用专属夹具及本轮唯一标识的系统文档，不访问设备图库。 */
@UnstableApi
public final class VideoSessionInstrumentation extends Instrumentation {
    private final StringBuilder log = new StringBuilder();
    private String suite;
    private String captionToken;
    private boolean privateFixtures;
    private int fixturePort;
    private File files;
    private MediaSourceActivity embedded;
    private VideoPlayerActivity full;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        suite = args.getString("suite", "compare");
        captionToken = args.getString("captionToken");
        privateFixtures = "private".equals(args.getString("fixtureStorage"));
        fixturePort = Integer.parseInt(args.getString("port", "0"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        boolean ok = false;
        try {
            ReaderDeviceTestSupport.foreground(this);
            // 部分系统禁止 QA 进程读取 shell 推入外部存储的文件。显式选择内部目录，
            // 让主机用 run-as 预置并核对同一组文件，不能偷偷换样片掩盖授权失败。
            File storage = privateFixtures ? getTargetContext().getFilesDir() : getTargetContext().getExternalFilesDir(null);
            files = new File(storage, "qa-fixtures/video-b");
            switch (suite) {
                case "smoke" -> smoke();
                case "compare" -> compare();
                case "frameColor" -> frameColor();
                case "recreate" -> recreateParent();
                case "continuity" -> continuity();
                case "retry" -> retryAfterReadFailure();
                case "captionRetry" -> retryWithCaption();
                case "captionControls" -> controlsDuringCaptions();
                case "captionHandoff" -> captionHandoff();
                case "slowCaption" -> slowCaption();
                case "captionRollback" -> captionRollback();
                case "captionReentry" -> captionReentry();
                case "invalidCaption" -> invalidCaption();
                case "captionPicker" -> systemCaptionPicker();
                case "videoPicker" -> systemVideoPicker();
                case "captionRevoked" -> revokedCaption();
                case "previewInterrupt" -> interruptedPreview();
                case "tapThenScrub" -> tapThenScrub();
                case "playTaps" -> playTaps();
                case "pip" -> pictureInPicture();
                case "pipClose" -> closePlayingPip();
                case "pipExpand" -> expandPlayingPip();
                case "pipSwitch" -> switchWhileInPip();
                case "detachedMore" -> detachedMore();
                case "largeClock" -> largeClock();
                case "sources" -> videoSources();
                case "handoffIntent" -> handoffIntentContract();
                case "slowHandoff" -> slowHandoff();
                case "switchHandoff" -> switchHandoff(false);
                case "timeoutHandoff" -> switchHandoff(true);
                case "captionScrub" -> captionScrub();
                case "captionBoost" -> captionBoost();
                case "compact" -> compactWindow(false);
                case "slimWindow" -> compactWindow(true);
                case "interruptions" -> interruptions();
                case "pauseClock" -> pauseClock();
                default -> throw new IllegalArgumentException("unknown suite " + suite);
            }
            ok = true;
        } catch (Throwable failure) {
            log.append(android.util.Log.getStackTraceString(failure));
        } finally {
            if (full != null) runOnMainSync(full::finish);
            if (embedded != null) runOnMainSync(embedded::finish);
            result.putString("stream", "\n" + log + (ok ? "PASS " : "FAIL ") + suite + "\n");
            finish(ok ? -1 : 1, result);
        }
    }

    /** 验证开书已到达实际内容页，返回后再次打开 EPUB。 */
    private void smoke() throws Exception {
        BookStore store = new BookStore(getTargetContext());
        for (String ext : new String[]{"txt", "mobi", "epub", "epub"}) {
            File downloads = new File(getTargetContext().getFilesDir(), "downloads");
            if (!downloads.isDirectory() && !downloads.mkdirs()) throw new AssertionError("downloads");
            File temp = File.createTempFile("video-smoke-", "." + ext, downloads);
            BookStore.Book book;
            try {
                java.nio.file.Files.copy(new File(files, "smoke." + ext).toPath(), temp.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                book = store.importDownloadedBook(temp, "smoke." + ext, null).book;
            } finally { temp.delete(); }
            boolean epub = ext.equals("epub");
            Activity page = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(),
                    epub ? EpubActivity.class : ReaderActivity.class)
                    .putExtra("bookId", book.id).putExtra("title", book.title).putExtra("format", ext));
            try {
                await(ext, () -> page.hasWindowFocus() && (epub ? (boolean) field(page, "pageReady")
                        : field(page, "scroll") instanceof View v && v.getHeight() > 0 && !(boolean) field(page, "restoring")));
                log.append("PASS ready ").append(ext).append('\n');
            } finally {
                runOnMainSync(page::finish);
                await("returned " + ext, page::isDestroyed);
            }
        }
    }

    private static Object field(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(obj);
    }

    private <T> T ui(Callable<T> task) throws Exception {
        FutureTask<T> f = new FutureTask<>(task);
        runOnMainSync(f);
        return f.get();
    }

    private void await(String name, Callable<Boolean> check) throws Exception {
        long end = SystemClock.uptimeMillis() + 12000;
        do {
            if (ui(check)) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("timeout " + name);
    }

    private void capture(String name, Activity owner) throws Exception {
        SystemClock.sleep(450);
        if (!ui(owner::hasWindowFocus)) throw new AssertionError("not focused " + name);
        Bitmap shot = getUiAutomation().takeScreenshot();
        try (FileOutputStream out = new FileOutputStream(new File(getTargetContext().getCacheDir(), "qa-b-" + name + ".png"))) {
            shot.compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally { shot.recycle(); }
        log.append(name).append('\n');
        ui(() -> { describe(owner.getWindow().getDecorView()); return null; });
    }

    private void describe(View v) {
        if (!v.isShown()) return;
        if (v.isClickable() || v instanceof android.view.SurfaceView || v instanceof androidx.media3.ui.TimeBar
                || v instanceof TextView tv && tv.getText().toString().contains(" / ")) {
            int[] xy = new int[2];
            v.getLocationOnScreen(xy);
            log.append(v.getClass().getSimpleName()).append(' ').append(v.getContentDescription())
                    .append(' ').append(v instanceof TextView tv ? tv.getText() : "")
                    .append(" @").append(xy[0]).append(',').append(xy[1])
                    .append(' ').append(v.getWidth()).append('x').append(v.getHeight()).append('\n');
        }
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) describe(group.getChildAt(i));
    }

    private static View find(View v, String label) {
        if (label.contentEquals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View match = find(group.getChildAt(i), label);
            if (match != null) return match;
        }
        return null;
    }

    private OpenLeafPlayer player(Activity page) {
        VideoPlayback session = page instanceof MediaSourceActivity ? embedded.videoSession : full.playback;
        return session == null ? null : session.player;
    }

    private void ready(Activity page) throws Exception {
        await("ready " + page.getLocalClassName(), () -> page.hasWindowFocus() && player(page) != null
                && player(page).underlying().getPlaybackState() == Player.STATE_READY);
    }

    private void pauseAt(Activity page, long pos) throws Exception {
        ui(() -> { player(page).pause(); player(page).seekTo(pos); return null; });
        ready(page);
    }

    private void state(String label, Activity page) throws Exception {
        ui(() -> {
            OpenLeafPlayer p = player(page);
            log.append(label).append(" pos=").append(p.position()).append(" play=").append(p.wantsPlayback())
                    .append(" speed=").append(p.underlying().getPlaybackParameters().speed).append('\n');
            return null;
        });
    }

    private void enter() throws Exception {
        enter(null);
    }

    /** 将待测操作和进入全屏放进同一轮主线程事件，保证异步校验还来不及回写。 */
    private void enter(Runnable beforeClick) throws Exception {
        ActivityMonitor monitor = addMonitor(VideoPlayerActivity.class.getName(), null, false);
        try {
            ui(() -> {
                if (beforeClick != null) beforeClick.run();
                return find(embedded.getWindow().getDecorView(), "进入独立全屏视频播放器").performClick();
            });
            full = (VideoPlayerActivity) waitForMonitorWithTimeout(monitor, 8000);
        } finally { removeMonitor(monitor); }
        if (full == null) throw new AssertionError("fullscreen did not open");
        ready(full);
    }

    private void leave() throws Exception {
        runOnMainSync(full::finish);
        ready(embedded);
        full = null;
    }

    /** 在任何补偿性操作之前检查播放器的真实位置与意图，避免手动暂停掩盖交接误播。 */
    private void paused(String label, Activity page, long expected) throws Exception {
        state(label, page);
        if (!ui(() -> !player(page).wantsPlayback() && Math.abs(player(page).position() - expected) <= 250))
            throw new AssertionError(label + " expected paused at " + expected);
    }

    private void openWide() throws Exception {
        embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), MediaSourceActivity.class));
        openInline(Uri.fromFile(new File(files, "wide.mp4")));
    }

    private void openInline(Uri uri) throws Exception {
        runOnMainSync(() -> embedded.onActivityResult(8303, Activity.RESULT_OK, new Intent().setData(uri)));
        ready(embedded);
    }

    /** 文件提供器停在打开操作中时，主线程仍应能处理新操作，预检结果只能交还原会话。 */
    private void slowHandoff() throws Exception {
        String id = "video-qa/" + java.util.UUID.randomUUID() + ".mp4";
        File staged = BulkFixtureProvider.fixtureFile(getTargetContext(), id);
        java.nio.file.Files.createDirectories(staged.getParentFile().toPath());
        java.nio.file.Files.copy(new File(files, "wide.mp4").toPath(), staged.toPath());
        try {
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(getTargetContext(), MediaSourceActivity.class));
            openInline(DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id));
            pauseAt(embedded, 7000);
            var session = embedded.videoSession;
            // 首先拒绝预检，正在使用的解码器和暂停点必须保留，随后允许再次点击。
            BulkFixtureProvider.beforeVideoOpen = key -> {
                if (id.equals(key)) throw new SecurityException("QA denied");
            };
            ui(session.view.rotate::performClick);
            await("read failure shown", () -> ((TextView) field(embedded, "videoStatus"))
                    .getText().toString().contains("重新选择"));
            if (embedded.videoSession != session) throw new AssertionError("lost inline player after denial");
            paused("denied", embedded, 7000);
            BulkFixtureProvider.beforeVideoOpen = null;
            runOnMainSync(session::toggle);
            await("playing before check", session.player::isPlaying);
            blockedOpen(id, () -> {
                ui(session.view.rotate::performClick);
                pauseAt(embedded, 42000);
                runOnMainSync(() -> session.speed(1.5f));
                paused("while provider blocked", embedded, 42000);
                return null;
            }, true);
            paused("latest handoff", full, 42000);
            if (ui(() -> player(full).underlying().getPlaybackParameters().speed != 1.5f))
                throw new AssertionError("stale speed");
            leave();
            paused("latest return", embedded, 42000);
            blockedOpen(id, () -> {
                openInline(Uri.fromFile(new File(files, "wide.mp4")));
                pauseAt(embedded, 10000);
                return null;
            }, false);
            paused("replaced while checking", embedded, 10000);
        } finally {
            BulkFixtureProvider.beforeVideoOpen = null;
            staged.delete();
        }
    }

    /** 提供器不响应取消时，换文档或等待超时再试都必须在释放原请求之前独立进入全屏。 */
    private void switchHandoff(boolean retry) throws Exception {
        String prefix = "video-qa/" + java.util.UUID.randomUUID();
        String first = prefix + "-a.mp4", next = prefix + "-b.mp4";
        var context = getTargetContext();
        var a = BulkFixtureProvider.fixtureFile(context, first);
        var b = BulkFixtureProvider.fixtureFile(context, next);
        var second = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, retry ? first : next);
        CountDownLatch blocked = new CountDownLatch(1), release = new CountDownLatch(1);
        var monitor = addMonitor(VideoPlayerActivity.class.getName(), null, false);
        try {
            java.nio.file.Files.createDirectories(a.getParentFile().toPath());
            java.nio.file.Files.copy(new File(files, "wide.mp4").toPath(), a.toPath());
            java.nio.file.Files.copy(a.toPath(), b.toPath());
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(context, MediaSourceActivity.class));
            openInline(DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, first));
            pauseAt(embedded, 7000);
            BulkFixtureProvider.beforeVideoOpen = key -> {
                if (!first.equals(key)) return;
                blocked.countDown();
                try { release.await(25, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            };
            ui(embedded.videoSession.view.rotate::performClick);
            if (!blocked.await(3, TimeUnit.SECONDS)) throw new AssertionError("A not blocked");
            if (retry) {
                var original = embedded.videoSession;
                await("timeout and re-enable", () -> original.view.rotate.isEnabled()
                        && ((TextView) field(embedded, "videoStatus")).getText().toString().contains("超时"));
                if (original != embedded.videoSession) throw new AssertionError("timeout replaced player");
                paused("timeout retained", embedded, 7000);
                BulkFixtureProvider.beforeVideoOpen = null;
            } else {
                openInline(second);
            }
            pauseAt(embedded, 42000);
            long start = SystemClock.uptimeMillis();
            ui(embedded.videoSession.view.rotate::performClick);
            full = (VideoPlayerActivity) monitor.waitForActivityWithTimeout(5000);
            log.append(retry ? "retry" : "B").append(" while A blocked: launches=").append(monitor.getHits())
                    .append(" waitMs=").append(SystemClock.uptimeMillis() - start).append('\n');
            if (full == null) throw new AssertionError("B still waiting behind canceled A");
            ready(full);
            if (!ui(() -> second.equals(full.playback.state.uri))) throw new AssertionError("wrong video");
            paused("B fullscreen", full, 42000);
            release.countDown();
            leave();
            paused("B return", embedded, 42000);
            if (monitor.getHits() != 1) throw new AssertionError("stale A launched");
        } finally {
            release.countDown();
            BulkFixtureProvider.beforeVideoOpen = null;
            removeMonitor(monitor);
            a.delete();
            b.delete();
        }
    }

    /** 用闭锁而非固定延迟界定检验窗口，超时只为让同步打开的故障基线也能安全退出。 */
    private void blockedOpen(String id, Callable<Void> during, boolean shouldEnter) throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        var opens = new java.util.concurrent.atomic.AtomicInteger();
        var monitor = addMonitor(VideoPlayerActivity.class.getName(), null, false);
        BulkFixtureProvider.beforeVideoOpen = key -> {
            if (!id.equals(key)) return;
            opens.incrementAndGet();
            entered.countDown();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        };
        try {
            long start = SystemClock.uptimeMillis();
            ui(embedded.videoSession.view.rotate::performClick);
            long elapsed = SystemClock.uptimeMillis() - start;
            if (!entered.await(2, TimeUnit.SECONDS)) throw new AssertionError("provider not called");
            log.append("click returned in ").append(elapsed).append(" ms, opens=").append(opens.get()).append('\n');
            if (embedded.videoSession == null || elapsed >= 2500) throw new AssertionError("main thread blocked");
            during.call();
            BulkFixtureProvider.beforeVideoOpen = null;
            release.countDown();
            full = (VideoPlayerActivity) monitor.waitForActivityWithTimeout(shouldEnter ? 8000 : 1000);
            log.append("opens=").append(opens.get()).append(" launches=").append(monitor.getHits()).append('\n');
            if ((full != null) != shouldEnter || opens.get() != 1 || monitor.getHits() != (shouldEnter ? 1 : 0))
                throw new AssertionError("stale or duplicate handoff");
            if (shouldEnter) ready(full);
        } finally {
            release.countDown();
            removeMonitor(monitor);
        }
    }

    /**
     * 直开需要把 URI grant 交给播放器；同包全屏交接只传快照和 URI 字符串，
     * 不重复向系统申请 SAF 转授，避免 UriGrantsManager 在部分 ROM 上拒绝启动。
     */
    private void handoffIntentContract() {
        Uri uri = Uri.parse("content://com.android.providers.downloads.documents/document/msf%3Aopenleaf-video");
        VideoPlaybackSnapshot snapshot = new VideoPlaybackSnapshot(
                getTargetContext(), uri, "交接合同样片", "来源 · QA", 7_000L);
        Intent intent = VideoPlayerActivity.handoff(getTargetContext(), snapshot);
        Intent direct = VideoPlayerActivity.createIntent(getTargetContext(), uri, "直开样片", "本地文件", 0);
        if (!uri.equals(direct.getData()) || direct.getClipData() == null
                || direct.getClipData().getItemCount() != 1
                || !uri.equals(direct.getClipData().getItemAt(0).getUri())
                || (direct.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
                || (direct.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
            throw new AssertionError("direct video URI grant contract changed");
        }
        if (intent.getData() != null || intent.getClipData() != null
                || (intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
                || !uri.toString().equals(intent.getStringExtra("org.openleaf.reader.extra.VIDEO_URI"))) {
            throw new AssertionError("same-UID handoff must not request a second URI grant");
        }
        Bundle encoded = intent.getBundleExtra(VideoPlaybackSnapshot.EXTRA);
        VideoPlaybackSnapshot restored = VideoPlaybackSnapshot.read(encoded);
        if (restored == null || !snapshot.matches(restored) || restored.position != 7_000L) {
            throw new AssertionError("handoff snapshot lost URI or position");
        }
        log.append("direct: read grant + data + clip; handoff: snapshot only; position=")
                .append(restored.position).append('\n');
    }

    /** 先跨过原故障的整秒边界，再检查重绑字幕和前后两次交接都没有恢复旧时间。 */
    private void pauseClock() throws Exception {
        openWide();
        pauseAt(embedded, 11_999L);
        assertPauseClock("before boundary", embedded, 11_999L, "00:11");
        checkAccessibleSeek();
        runOnMainSync(() -> embedded.videoSession.seek(12_002L));
        ready(embedded);
        assertPauseClock("inline", embedded, 12_002L, "00:12");
        runOnMainSync(() -> embedded.videoSession.attach(Uri.fromFile(new File(files, "b.vtt")), false));
        await("paused VTT", () -> hasCue(embedded, "vtt"));
        ready(embedded);
        assertPauseClock("rebound", embedded, 12_002L, "00:12");
        enter();
        assertPauseClock("fullscreen", full, 12_002L, "00:12");
        leave();
        assertPauseClock("return", embedded, 12_002L, "00:12");
        checkHideAfterPause(embedded.videoSession);
        enter();
        checkHideAfterPause(full.playback);
    }

    private void assertPauseClock(String label, Activity page, long expected, String seconds) throws Exception {
        ui(() -> {
            var controls = page == embedded ? embedded.videoSession.view : full.controls;
            long position = player(page).position();
            // 检查系统实际收到的节点。Media3 会在生成节点时改写 View 上的原始描述。
            String clock = String.valueOf(controls.bar.createAccessibilityNodeInfo().getContentDescription());
            String text = ((TextView) field(controls, "time")).getText().toString();
            log.append(label).append(" pos=").append(position).append(' ').append(clock).append(" text=").append(text).append('\n');
            if (player(page).wantsPlayback() || position != expected || !clock.startsWith("播放进度 " + seconds + " / ")
                    || !text.startsWith(seconds)) throw new AssertionError(label + " stale pause clock");
            return null;
        });
    }

    /** 在非整秒处验证读屏的一秒步进和回退。临时禁用后，旧节点发来的调节也必须被拒绝。 */
    private void checkAccessibleSeek() throws Exception {
        var bar = embedded.videoSession.view.bar;
        int forward = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
        int backward = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        if (!ui(() -> bar.performAccessibilityAction(forward, null))) throw new AssertionError("forward action");
        ready(embedded);
        assertPauseClock("accessible forward", embedded, 12_999L, "00:12");
        if (!ui(() -> bar.performAccessibilityAction(backward, null))) throw new AssertionError("backward action");
        ready(embedded);
        assertPauseClock("accessible backward", embedded, 11_999L, "00:11");
        ui(() -> {
            bar.setEnabled(false);
            try {
                var actions = bar.createAccessibilityNodeInfo().getActionList();
                if (actions.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                        || actions.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                        || bar.performAccessibilityAction(forward, null)
                        || bar.performAccessibilityAction(backward, null))
                    throw new AssertionError("disabled timeline offered a seek");
            } finally { bar.setEnabled(true); }
            return null;
        });
    }

    /** 同一个主线程事件里先暂停再手动隐藏，异步确认位置时不能反向覆盖用户的选择。 */
    private void checkHideAfterPause(VideoPlayback session) throws Exception {
        runOnMainSync(session::toggle);
        await("actual playback", session.player::isPlaying);
        runOnMainSync(() -> {
            session.toggle();
            session.view.show(false);
        });
        // 等本轮主线程通知发完，再在播放队列后放一道标记。即使设备繁忙，也不能在
        // 暂停确认尚未回到应用线程时就把“暂时隐藏”误判成通过。
        CountDownLatch drained = new CountDownLatch(1);
        runOnMainSync(() -> {
            var engine = session.player.underlying();
            engine.createMessage((type, payload) -> drained.countDown())
                    .setLooper(engine.getApplicationLooper()).send();
        });
        if (!drained.await(5, TimeUnit.SECONDS)) throw new AssertionError("pause confirmation timeout");
        ui(() -> {
            log.append(session == embedded.videoSession ? "inline" : "fullscreen")
                    .append(" after pause: visible=").append(session.view.visible())
                    .append(" play=").append(session.player.wantsPlayback()).append('\n');
            if (session.view.visible() || session.player.wantsPlayback())
                throw new AssertionError("late pause overrode hide");
            return null;
        });
        runOnMainSync(() -> session.view.show(true));
    }

    /** 模拟字幕在长按期间读完。按住时不重绑，松手和中断后都应应用字幕并恢复用户档位。 */
    private void captionBoost() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        runOnMainSync(() -> embedded.videoSession.speed(1.25f));
        enter();
        runOnMainSync(() -> full.playback.toggle());
        for (int end : new int[]{MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL}) {
            await("playing before hold", () -> player(full).isPlaying());
            long down = SystemClock.uptimeMillis();
            runOnMainSync(() -> touch(full.controls.touch, down, MotionEvent.ACTION_DOWN));
            await("long press", () -> player(full).underlying().getPlaybackParameters().speed == 2f);
            String ext = end == MotionEvent.ACTION_UP ? "vtt" : "srt";
            // 直接控制异步读取的发起时刻，避免依赖文档服务或设备的毫秒级时序。
            runOnMainSync(() -> full.playback.attach(Uri.fromFile(new File(files, "b." + ext)), false));
            await("caption read during hold", () -> field(full.playback, "captionRead") == null);
            state("held " + ext, full);
            if (!ui(() -> player(full).underlying().getPlaybackParameters().speed == 2f
                    && player(full).isPlaying() && full.playback.state.pendingSubtitle != null))
                throw new AssertionError("late caption interrupted long press");
            runOnMainSync(() -> touch(full.controls.touch, down, end));
            await("cue after hold", () -> player(full).isPlaying() && hasCue(full, ext));
            state("released " + ext, full);
            if (ui(() -> player(full).underlying().getPlaybackParameters().speed != 1.25f))
                throw new AssertionError("normal speed not restored");
        }
        leave();
        await("returned playing", () -> player(embedded).isPlaying());
        state("return after hold", embedded);
        if (ui(() -> player(embedded).underlying().getPlaybackParameters().speed != 1.25f))
            throw new AssertionError("temporary speed persisted");
    }

    /** 同一轮主线程事件先申请字幕再按下时间轴，保证读取回调落在拖动期间。 */
    private void captionScrub() throws Exception {
        openWide();
        checkCaptionScrub(embedded, embedded.videoSession, "srt", MotionEvent.ACTION_UP, false);
        enter();
        checkCaptionScrub(full, full.playback, "vtt", MotionEvent.ACTION_CANCEL, false);
        checkCaptionScrub(full, full.playback, "srt", MotionEvent.ACTION_UP, false);
        checkCaptionScrub(full, full.playback, "vtt", MotionEvent.ACTION_CANCEL, true);
        checkCaptionScrub(full, full.playback, "srt", MotionEvent.ACTION_UP, true);
        leave();
        await("returned caption", () -> hasCue(embedded, "srt"));
    }

    /** 检查真实滑块和预览提示，并用播放器事件区分用户定位和字幕装载。 */
    private void checkCaptionScrub(Activity page, VideoPlayback session, String ext, int end, boolean swipe) throws Exception {
        pauseAt(page, 7000);
        var view = session.view;
        var engine = session.player.underlying();
        var events = new Player.Listener() {
            int seeks, loads;
            @Override public void onPositionDiscontinuity(Player.PositionInfo from, Player.PositionInfo to, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks++;
            }
            @Override public void onMediaItemTransition(androidx.media3.common.MediaItem item, int reason) {
                loads++;
            }
        };
        long down = SystemClock.uptimeMillis();
        long target = ui(() -> {
            engine.addListener(events);
            session.attach(Uri.fromFile(new File(files, "b." + ext)), false);
            if (swipe) {
                touch(view.touch, down, MotionEvent.ACTION_DOWN, .4f);
                touch(view.touch, down, MotionEvent.ACTION_MOVE);
            } else touch(view.bar, down, MotionEvent.ACTION_DOWN);
            if (view.target() <= 7000) throw new AssertionError("missing scrub target");
            return view.target();
        });
        await("caption read finished", () -> field(session, "captionRead") == null);
        ui(() -> {
            var notice = (TextView) field(view, "notice");
            log.append(page.getLocalClassName()).append(swipe ? " swipe" : " bar").append(" target=").append(target)
                    .append(" held=").append(view.target()).append(" loads=").append(events.loads)
                    .append(" notice=").append(notice.getText()).append('\n');
            boolean kept = view.target() == target && notice.isShown()
                    && notice.getText().toString().contains(org.openleaf.reader.core.VideoGesturePolicy.formatTimeMs(target))
                    && events.loads == 0 && events.seeks == 0;
            touch(swipe ? view.touch : view.bar, down, end);
            if (!kept) throw new AssertionError("late caption interrupted active scrub");
            return null;
        });
        await("cue after scrub " + ext, () -> hasCue(page, ext));
        ready(page);
        paused("after " + MotionEvent.actionToString(end), page, end == MotionEvent.ACTION_UP ? target : 7000);
        ui(() -> {
            engine.removeListener(events);
            log.append("loads=").append(events.loads).append(" seeks=").append(events.seeks).append('\n');
            if (events.loads != 1 || events.seeks != (end == MotionEvent.ACTION_UP ? 1 : 0))
                throw new AssertionError("duplicate caption load or incorrect scrub submission");
            return null;
        });
    }

    /** 暂停时不会一直刷新时间轴。失焦后必须立即撤销预览，迟到的松手不能提交新位置。 */
    private void interruptedPreview() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        checkInterruptedPreview(embedded, embedded.videoSession.view, "inline");
        enter();
        checkInterruptedPreview(full, full.controls, "fullscreen");
    }

    /** 在同一轮主线程事件中模拟失焦、再获焦和迟到的抬手，不触发 Activity 暂停。 */
    private void checkInterruptedPreview(Activity page, VideoControlsView view, String label) throws Exception {
        paused(label + " before interrupt", page, 7000);
        ui(() -> {
            var bar = view.bar;
            String original = String.valueOf(bar.getContentDescription());
            var listener = new Player.Listener() {
                int seeks;
                @Override public void onPositionDiscontinuity(Player.PositionInfo oldPos, Player.PositionInfo newPos, int reason) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks++;
                }
            };
            var engine = player(page).underlying();
            engine.addListener(listener);
            long down = SystemClock.uptimeMillis();
            try {
                touch(bar, down, MotionEvent.ACTION_DOWN);
                if (view.target() <= 7000) throw new AssertionError("timeline did not preview");
                log.append("before=").append(original).append(" preview=").append(view.target());
                page.onWindowFocusChanged(false);
                boolean restored = view.target() == -1 && original.contentEquals(bar.getContentDescription());
                page.onWindowFocusChanged(true);
                touch(bar, down, MotionEvent.ACTION_UP);
                log.append(" restored=").append(restored).append(" after=").append(bar.getContentDescription())
                        .append(" player=").append(engine.getCurrentPosition()).append(" seeks=").append(listener.seeks).append('\n');
                if (!restored || listener.seeks != 0 || !original.contentEquals(bar.getContentDescription()))
                    throw new AssertionError(label + " stale timeline after interrupted scrub");
            } finally { engine.removeListener(listener); }
            return null;
        });
        paused(label + " after interrupt", page, 7000);
    }

    private void touch(View view, long down, int action) {
        touch(view, down, action, .7f);
    }

    /** 按控件实际宽度生成横滑起点，避免不同分辨率下误判成点击。 */
    private void touch(View view, long down, int action, float fraction) {
        var event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                view.getWidth() * fraction, view.getHeight() * .5f, 0);
        try { view.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    /** 在两种宿主中重放同一批带原始时间戳的触摸，检查真实播放意图变化次数。 */
    private void playTaps() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        await("inline play button", () -> embedded.videoSession.view.play.isShown());
        boolean inline = checkPlayTaps(embedded, embedded.videoSession, "inline");
        pauseAt(embedded, 7000);
        enter();
        boolean fullscreen = checkPlayTaps(full, full.playback, "fullscreen");
        if (!inline || !fullscreen) throw new AssertionError("play button timing");
    }

    private boolean checkPlayTaps(Activity page, VideoPlayback session, String label) throws Exception {
        var button = session.view.play;
        var engine = session.player.underlying();
        var changes = new java.util.ArrayList<Long>();
        var listener = new Player.Listener() {
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
                changes.add(SystemClock.uptimeMillis());
            }
        };
        long limit = org.openleaf.reader.core.VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS;
        // 所有事件均在过去。第一对的处理间隔被拉长，第二对的两个事件在同一帧内送达。
        long first = SystemClock.uptimeMillis() - 3000;
        runOnMainSync(() -> engine.addListener(listener));
        try {
            runOnMainSync(() -> buttonTap(page, button, first, MotionEvent.ACTION_UP));
            await(label + " immediate play", () -> engine.getPlayWhenReady() && changes.size() == 1);
            SystemClock.sleep(limit + 100);
            runOnMainSync(() -> buttonTap(page, button, first + limit, MotionEvent.ACTION_UP));
            waitForIdleSync();
            int rapid = ui(changes::size);
            runOnMainSync(() -> {
                buttonTap(page, button, first + 1000, MotionEvent.ACTION_UP);
                buttonTap(page, button, first + 1000 + limit + 1, MotionEvent.ACTION_UP);
            });
            waitForIdleSync();
            int independent = ui(changes::size) - rapid;
            runOnMainSync(() -> {
                buttonTap(page, button, first + 2000, MotionEvent.ACTION_CANCEL);
                buttonTap(page, button, first + 2070, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP);
            });
            waitForIdleSync();
            int canceled = ui(changes::size) - rapid - independent;
            runOnMainSync(() -> buttonTap(page, button, first + 2140, MotionEvent.ACTION_UP));
            waitForIdleSync();
            int afterCancel = ui(changes::size) - rapid - independent - canceled;
            int accessible = ui(() -> {
                int before = changes.size();
                for (int i = 0; i < 2; i++)
                    button.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null);
                return changes.size() - before;
            });
            log.append(label).append(" upGap=").append(limit).append(" rapid=").append(rapid)
                    .append(" upGap=").append(limit + 1).append(" independent=").append(independent)
                    .append(" cancelAndSlide=").append(canceled).append(" cancelThenTap=").append(afterCancel)
                    .append(" accessibility=").append(accessible)
                    .append(" changeTimes=").append(ui(changes::toString)).append('\n');
            return rapid == 1 && independent == 2 && canceled == 0 && afterCancel == 1 && accessible == 2
                    && ui(() -> !engine.getPlayWhenReady() && "播放".contentEquals(button.getContentDescription()));
        } finally { runOnMainSync(() -> engine.removeListener(listener)); }
    }

    /** 从窗口派发，不绕开内嵌页的滚动父容器、按钮热区或原生点击分发。 */
    private void buttonTap(Activity page, View button, long up, int... actions) {
        int[] xy = new int[2];
        button.getLocationInWindow(xy);
        long down = up - 20L * actions.length;
        float x = xy[0] + button.getWidth() / 2f;
        for (int i = 0; i <= actions.length; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : actions[i - 1];
            // 横向滑出按钮后在外面抬手，不应抢占紧随其后的第一次有效点击。
            if (action == MotionEvent.ACTION_MOVE) x += button.getWidth();
            var event = MotionEvent.obtain(down, down + 20L * i, action, x, xy[1] + button.getHeight() / 2f, 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { page.dispatchTouchEvent(event); } finally { event.recycle(); }
        }
    }

    /** 空白单击尚在等待双击判定时接手时间轴，原点击不得在手指下隐藏控件。 */
    private void tapThenScrub() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        enter();
        var view = full.controls;
        long down = ui(() -> {
            long start = SystemClock.uptimeMillis();
            touch(view.touch, start, MotionEvent.ACTION_DOWN);
            touch(view.touch, start, MotionEvent.ACTION_UP);
            touch(view.bar, start, MotionEvent.ACTION_DOWN);
            if (view.target() <= 7000) throw new AssertionError("timeline did not preview");
            return start;
        });
        SystemClock.sleep(org.openleaf.reader.core.VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS + 120);
        ui(() -> {
            boolean visible = view.bar.isShown();
            log.append("bar visible=").append(visible).append(" preview=").append(view.target()).append('\n');
            touch(view.bar, down, MotionEvent.ACTION_CANCEL);
            if (!visible) throw new AssertionError("pending tap hid active timeline");
            return null;
        });
        paused("cancel after tap", full, 7000);
    }

    /** 交接时不仅要保留已经显示的字幕，还要保留刚选中、仍在后台检查的最后一个文件。 */
    private void captionHandoff() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        Uri srt = Uri.fromFile(new File(files, "b.srt"));
        Uri vtt = Uri.fromFile(new File(files, "b.vtt"));
        var track = ui(() -> player(embedded).audioTracks().stream()
                .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
        runOnMainSync(() -> embedded.videoSession.select(track));
        await("selected before handoff", () -> selected(embedded, track.label));
        enter(() -> {
            embedded.videoSession.attach(vtt, false);
            embedded.videoSession.attach(srt, false);
        });
        paused("immediate enter", full, 7000);
        if (!ui(() -> srt.equals(full.playback.state.subtitle)))
            throw new AssertionError("last pending SRT lost on entry");
        await("SRT and audio in fullscreen", () -> hasCue(full, "srt") && selected(full, track.label));
        pauseAt(full, 42000);
        runOnMainSync(() -> {
            full.playback.attach(vtt, false);
            full.finish();
        });
        ready(embedded);
        full = null;
        paused("immediate return", embedded, 42000);
        await("VTT and audio after return", () -> hasCue(embedded, "vtt") && selected(embedded, track.label));
        // 无效替换不能挤掉原本可读的字幕；显式移除则必须取消所有尚未完成的选择。
        enter(() -> embedded.videoSession.attach(Uri.fromFile(new File(files, "missing.srt")), false));
        await("previous VTT after rejected replacement", () -> hasCue(full, "vtt") && selected(full, track.label));
        paused("unreadable replacement", full, 42000);
        runOnMainSync(() -> {
            full.playback.attach(srt, false);
            full.playback.attach(null, false);
            full.finish();
        });
        ready(embedded);
        full = null;
        paused("removal wins", embedded, 42000);
        if (ui(() -> embedded.videoSession.state.subtitle != null
                || !player(embedded).underlying().getCurrentCues().cues.isEmpty()))
            throw new AssertionError("removed caption came back");
    }

    /** 从两页共用的面板取消加载，覆盖实际按钮接线和对话框关闭时序。 */
    private void cancelCaption(VideoControlsView controls) throws Exception {
        ui(controls.tracks::performClick);
        ui(() -> {
            var dialog = (android.app.AlertDialog) field(controls, "dialog");
            var buttons = new java.util.ArrayList<View>();
            dialog.getWindow().getDecorView().findViewsWithText(buttons, "取消加载字幕", View.FIND_VIEWS_WITH_TEXT);
            if (buttons.size() != 1 || !buttons.get(0).performClick())
                throw new AssertionError("cancel caption unavailable");
            return null;
        });
    }

    /** 主片先于替换字幕就绪后，跨页取消、再次跨页后读取失败都应恢复上次可用的字幕。 */
    private void captionRollback() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        Uri srt = Uri.fromFile(new File(files, "b.srt"));
        runOnMainSync(() -> embedded.videoSession.attach(srt, false));
        await("original SRT", () -> hasCue(embedded, "srt"));
        ready(embedded);
        var track = ui(() -> player(embedded).audioTracks().stream()
                .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
        runOnMainSync(() -> embedded.videoSession.select(track));
        await("selected before replacement", () -> selected(embedded, track.label));
        for (boolean cancel : new boolean[]{true, false}) {
            String id = "video-qa/" + java.util.UUID.randomUUID() + ".vtt";
            Uri next = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id);
            File staged = BulkFixtureProvider.fixtureFile(getTargetContext(), id);
            java.nio.file.Files.createDirectories(staged.getParentFile().toPath());
            // 提供器会自动补齐不存在的文件。取消时让迟到的 VTT 可读，失败时明确提供空文档。
            if (cancel) java.nio.file.Files.copy(new File(files, "b.vtt").toPath(), staged.toPath());
            else java.nio.file.Files.createFile(staged.toPath());
            CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
            BulkFixtureProvider.beforeVideoOpen = key -> {
                if (!id.equals(key)) return;
                reading.countDown();
                try { release.await(30, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            };
            try {
                enter(() -> embedded.videoSession.attach(next, false));
                if (!reading.await(2, TimeUnit.SECONDS) || !ui(() -> next.equals(full.playback.state.pendingSubtitle)))
                    throw new AssertionError("replacement not pending");
                runOnMainSync(() -> {
                    full.playback.speed(1.5f);
                    full.playback.seek(42000);
                });
                ready(full);
                if (cancel) cancelCaption(full.controls);
                else leave();
                Activity page = cancel ? full : embedded;
                String label = cancel ? "cancel in fullscreen" : "failed after round trip";
                release.countDown();
                paused(label, page, 42000);
                await(label + " SRT and track", () -> hasCue(page, "srt") && selected(page, track.label));
                ready(page);
                paused(label + " restored", page, 42000);
                if (!ui(() -> player(page).underlying().getPlaybackParameters().speed == 1.5f))
                    throw new AssertionError("lost speed");
                if (cancel) leave();
                await("SRT after return", () -> embedded.videoSession.state.pendingSubtitle == null
                        && hasCue(embedded, "srt") && selected(embedded, track.label));
            } finally {
                release.countDown();
                BulkFixtureProvider.beforeVideoOpen = null;
                staged.delete();
            }
        }
    }

    /** 先跨页再替换：旧字幕正在重新授权读取时，新选择失败或取消也必须能恢复旧轨。 */
    private void captionReentry() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        String id = "video-qa/" + java.util.UUID.randomUUID();
        Uri original = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id + ".vtt");
        Uri replacement = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id + ".srt");
        File vtt = BulkFixtureProvider.fixtureFile(getTargetContext(), id + ".vtt");
        File srt = BulkFixtureProvider.fixtureFile(getTargetContext(), id + ".srt");
        java.nio.file.Files.createDirectories(vtt.getParentFile().toPath());
        try {
            java.nio.file.Files.copy(new File(files, "b.vtt").toPath(), vtt.toPath());
            java.nio.file.Files.copy(new File(files, "b.srt").toPath(), srt.toPath());
            runOnMainSync(() -> embedded.videoSession.attach(original, false));
            await("original VTT", () -> hasCue(embedded, "vtt"));
            var track = ui(() -> player(embedded).audioTracks().stream()
                    .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
            runOnMainSync(() -> embedded.videoSession.select(track));
            await("alternate audio", () -> selected(embedded, track.label));
            for (boolean entering : new boolean[]{true, false}) {
                CountDownLatch release = new CountDownLatch(1);
                BulkFixtureProvider.beforeVideoOpen = key -> {
                    if (!key.startsWith(id)) return;
                    try { release.await(25, TimeUnit.SECONDS); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                };
                String label = entering ? "failed during entry" : "canceled during return";
                try {
                    if (entering) enter(); else leave();
                    Activity page = entering ? full : embedded;
                    VideoPlayback session = entering ? full.playback : embedded.videoSession;
                    if (!ui(() -> original.equals(session.state.pendingSubtitle)))
                        throw new AssertionError("original not pending");
                    Uri next = entering ? Uri.fromFile(new File(files, "missing.srt")) : replacement;
                    runOnMainSync(() -> {
                        session.speed(1.5f);
                        session.seek(42000);
                        session.attach(next, false);
                    });
                    if (!entering) cancelCaption(session.view);
                    await(label, () -> !next.equals(session.state.pendingSubtitle));
                    paused(label, page, 42000);
                    release.countDown();
                    await(label + " original cue and audio", () -> hasCue(page, "vtt") && selected(page, track.label));
                    ready(page);
                    paused(label + " restored", page, 42000);
                    if (ui(() -> player(page).underlying().getPlaybackParameters().speed != 1.5f))
                        throw new AssertionError(label + " lost speed");
                } finally {
                    release.countDown();
                    BulkFixtureProvider.beforeVideoOpen = null;
                }
            }
        } finally {
            vtt.delete();
            srt.delete();
        }
    }

    /** 非空不代表可解码。错误的 VTT 文件头和无有效时间码的 SRT 都不能挤掉原字幕。 */
    private void invalidCaption() throws Exception {
        openWide();
        pauseAt(embedded, 42000);
        Uri original = Uri.fromFile(new File(files, "b.srt"));
        runOnMainSync(() -> embedded.videoSession.attach(original, false));
        await("original SRT", () -> hasCue(embedded, "srt"));
        ready(embedded);
        var track = ui(() -> player(embedded).audioTracks().stream()
                .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
        runOnMainSync(() -> {
            embedded.videoSession.select(track);
            embedded.videoSession.speed(1.5f);
        });
        await("alternate audio", () -> selected(embedded, track.label));
        for (String ext : new String[]{"vtt", "srt"}) {
            File broken = File.createTempFile("qa-invalid-", "." + ext, getTargetContext().getCacheDir());
            try {
                java.nio.file.Files.write(broken.toPath(), "1\ninvalid timing\nbad cue\n\n"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Uri uri = Uri.fromFile(broken);
                if ("vtt".equals(ext)) {
                    runOnMainSync(() -> embedded.videoSession.attach(uri, false));
                } else {
                    enter(() -> embedded.videoSession.attach(uri, false));
                }
                Activity page = full == null ? embedded : full;
                VideoPlayback session = full == null ? embedded.videoSession : full.playback;
                await(ext + " settled", () -> session.state.pendingSubtitle == null);
                ready(page);
                paused(ext, page, 42000);
                if (!ui(() -> original.equals(session.state.subtitle)))
                    throw new AssertionError(ext + " displaced previous subtitle");
                await(ext + " previous cue and audio", () -> hasCue(page, "srt") && selected(page, track.label));
                if (!ui(() -> player(page).underlying().getPlaybackParameters().speed == 1.5f))
                    throw new AssertionError(ext + " lost speed");
            } finally {
                broken.delete();
            }
        }
        leave();
        await("original after return", () -> hasCue(embedded, "srt") && selected(embedded, track.label));
        paused("returned", embedded, 42000);
    }

    /** 用真实文档提供器卡住字幕读取，主视频仍须能跨页、定位、换音轨和替换字幕。 */
    private void slowCaption() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        String id = "video-qa/" + java.util.UUID.randomUUID() + ".vtt";
        Uri caption = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id);
        File staged = BulkFixtureProvider.fixtureFile(getTargetContext(), id);
        java.nio.file.Files.createDirectories(staged.getParentFile().toPath());
        java.nio.file.Files.copy(new File(files, "b.vtt").toPath(), staged.toPath());
        var opens = new java.util.concurrent.atomic.AtomicInteger();
        try {
            BulkFixtureProvider.beforeVideoOpen = key -> { if (id.equals(key)) opens.incrementAndGet(); };
            runOnMainSync(() -> embedded.videoSession.attach(caption, false));
            await("initial document cue", () -> hasCue(embedded, "vtt"));
            ready(embedded);
            log.append("initial provider opens=").append(opens.get()).append('\n');
            for (boolean entering : new boolean[]{true, false}) {
                CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
                opens.set(0);
                BulkFixtureProvider.beforeVideoOpen = key -> {
                    if (!id.equals(key)) return;
                    opens.incrementAndGet();
                    reading.countDown();
                    try { release.await(20, TimeUnit.SECONDS); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                };
                long start = SystemClock.uptimeMillis();
                try {
                    if (entering) enter(); else leave();
                    if (!reading.await(1, TimeUnit.SECONDS)) throw new AssertionError("provider not called");
                    log.append("readyMs=").append(SystemClock.uptimeMillis() - start).append('\n');
                    Activity page = entering ? full : embedded;
                    paused("ready while blocked", page, entering ? 7000 : 42000);
                    VideoPlayback session = entering ? full.playback : embedded.videoSession;
                    if (!ui(() -> session.view.tracks.isEnabled() && session.canSeek()))
                        throw new AssertionError("controls unavailable during caption read");
                    if (entering) {
                        var track = ui(() -> player(full).audioTracks().stream()
                                .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
                        runOnMainSync(() -> {
                            session.select(track);
                            session.speed(1.5f);
                            session.seek(42000);
                        });
                        await("new track", () -> selected(full, track.label));
                        release.countDown();
                        await("late cue and track", () -> hasCue(full, "vtt") && selected(full, track.label));
                        ready(full);
                        paused("late cue", full, 42000);
                        if (opens.get() != 1 || ui(() -> player(full).underlying().getPlaybackParameters().speed != 1.5f))
                            throw new AssertionError("reopened document or lost speed");
                    } else {
                        runOnMainSync(() -> session.attach(Uri.fromFile(new File(files, "b.srt")), false));
                        await("replacement while blocked", () -> hasCue(embedded, "srt"));
                        release.countDown();
                        ready(embedded);
                        paused("replacement", embedded, 42000);
                    }
                } finally {
                    release.countDown();
                    log.append(entering ? "enter" : "return").append(" elapsedMs=")
                            .append(SystemClock.uptimeMillis() - start).append(" opens=").append(opens.get()).append('\n');
                }
            }
            enter();
            await("replacement survives next entry", () -> hasCue(full, "srt"));
            paused("replacement after handoff", full, 42000);
            // 已有 SRT 时从真实面板取消正在读取的 VTT，不能重新装载主片或删掉 SRT。
            CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
            BulkFixtureProvider.beforeVideoOpen = key -> {
                if (!id.equals(key)) return;
                reading.countDown();
                try { release.await(12, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            };
            try {
                runOnMainSync(() -> full.playback.attach(caption, false));
                if (!reading.await(3, TimeUnit.SECONDS)) throw new AssertionError("cancel probe did not start");
                cancelCaption(full.controls);
                if (ui(() -> full.playback.state.pendingSubtitle != null || !hasCue(full, "srt")))
                    throw new AssertionError("cancel lost previous subtitle");
                paused("cancel pending", full, 42000);
            } finally { release.countDown(); }
            leave();
            await("cancel survives return", () -> hasCue(embedded, "srt"));
            // 用稀疏测试文件验证选择器误选超大文件时仍保留原本可用的字幕及主片。
            BulkFixtureProvider.beforeVideoOpen = null;
            try (var oversized = new java.io.RandomAccessFile(staged, "rw")) {
                oversized.setLength(8L * 1024 * 1024 + 1);
            }
            runOnMainSync(() -> embedded.videoSession.attach(caption, false));
            await("oversize warning", () -> {
                var controls = embedded.videoSession.view;
                var notice = (TextView) field(controls, "notice");
                return notice.isShown() && notice.getText().toString().contains("8 MiB");
            });
            if (!ui(() -> hasCue(embedded, "srt") && embedded.videoSession.state.pendingSubtitle == null))
                throw new AssertionError("oversize replacement lost previous subtitle");
            paused("oversize rejected", embedded, 42000);
        } finally {
            BulkFixtureProvider.beforeVideoOpen = null;
            staged.delete();
        }
    }

    /** 仅允许主机为本轮生成的独立目录，不能选取或释放已有的用户文档。 */
    private Uri documentFixture(String extension) {
        if (captionToken == null || !captionToken.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("QA document token required");
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                "primary:Documents/qa-fixtures-" + captionToken
                        + (extension == null ? "" : "/qa-" + captionToken + "." + extension));
    }

    private boolean persisted(Uri uri) {
        return getTargetContext().getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(grant -> grant.isReadPermission() && uri.equals(grant.getUri()));
    }

    private void chooseCaption(VideoControlsView controls, boolean cancel) throws Exception {
        chooseDocument("vtt", cancel, () -> {
            ui(controls.tracks::performClick);
            return ui(() -> {
                var dialog = (android.app.AlertDialog) field(controls, "dialog");
                var buttons = new java.util.ArrayList<View>();
                dialog.getWindow().getDecorView().findViewsWithText(buttons, "选择字幕文件", View.FIND_VIEWS_WITH_TEXT);
                if (buttons.size() != 1 || !buttons.get(0).performClick()) throw new AssertionError("caption button");
                return null;
            });
        });
    }

    /** 只指定文件选择器的起始目录，保留真实的按钮、系统授权和 Activity 结果回调。 */
    private void chooseDocument(String extension, boolean cancel, Callable<Void> open) throws Exception {
        Uri folder = documentFixture(null);
        String name = "qa-" + captionToken + "." + extension;
        ActivityMonitor initialFolder = new ActivityMonitor() {
            @Override public ActivityResult onStartActivity(Intent intent) {
                if (Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction()))
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder);
                return null;
            }
        };
        addMonitor(initialFolder);
        try {
            open.call();
            long end = SystemClock.uptimeMillis() + 12000;
            while (SystemClock.uptimeMillis() < end) {
                var root = getUiAutomation().getRootInActiveWindow();
                String picker = root == null ? "" : String.valueOf(root.getPackageName());
                if ("com.google.android.documentsui".equals(picker) || "com.android.documentsui".equals(picker)) {
                    for (var item : root.findAccessibilityNodeInfosByText(name)) {
                        if (!name.contentEquals(String.valueOf(item.getText()))) continue;
                        if (cancel) {
                            cancelPicker(picker);
                            return;
                        }
                        for (var v = item; v != null; v = v.getParent()) {
                            if (v.isClickable() && v.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                                return;
                        }
                    }
                }
                SystemClock.sleep(100);
            }
            throw new AssertionError("owned " + extension + " missing in DocumentsUI");
        } finally { removeMonitor(initialFolder); }
    }

    /** 部分 DocumentsUI 每次返回只上移一层。只在同一个文件选择器仍在前台时继续返回。 */
    private void cancelPicker(String picker) {
        for (int step = 0; step < 4; step++) {
            var root = getUiAutomation().getRootInActiveWindow();
            if (root == null || !picker.contentEquals(String.valueOf(root.getPackageName()))) return;
            if (!getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                throw new AssertionError("DocumentsUI back unavailable");
            SystemClock.sleep(600);
        }
    }

    /** 从媒体页实际的单片入口选主片；字幕另选一次，分别验证全屏往返没有更换媒体或自行起播。 */
    private void systemVideoPicker() throws Exception {
        Uri video = documentFixture("mp4"), caption = documentFixture("vtt");
        if (persisted(video) || persisted(caption)) throw new AssertionError("fixture already granted");
        try {
            chooseDocument("mp4", false, () -> {
                embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                        MediaSourceActivity.localVideoIntent(getTargetContext()));
                return null;
            });
            ready(embedded);
            if (!ui(() -> video.equals(embedded.videoSession.state.uri)))
                throw new AssertionError("wrong SAF video");
            pauseAt(embedded, 7000);
            enter();
            paused("DocumentsUI video", full, 7000);
            if (!ui(() -> video.equals(full.playback.state.uri) && full.playback.state.subtitle == null))
                throw new AssertionError("unexpected fullscreen video or subtitle");
            pauseAt(full, 42000);
            leave();
            paused("DocumentsUI video return", embedded, 42000);
            chooseCaption(embedded.videoSession.view, false);
            await("video and VTT", () -> embedded.hasWindowFocus() && hasCue(embedded, "vtt"));
            enter();
            paused("DocumentsUI video with VTT", full, 42000);
            await("fullscreen SAF pair", () -> video.equals(full.playback.state.uri)
                    && caption.equals(full.playback.state.subtitle) && hasCue(full, "vtt"));
            pauseAt(full, 7000);
            leave();
            paused("DocumentsUI video with VTT return", embedded, 7000);
            await("returned SAF pair", () -> video.equals(embedded.videoSession.state.uri)
                    && caption.equals(embedded.videoSession.state.subtitle) && hasCue(embedded, "vtt"));
        } finally {
            for (Uri uri : new Uri[]{video, caption}) {
                if (persisted(uri)) getTargetContext().getContentResolver()
                        .releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        }
    }

    /** 内嵌页真实选文件，全屏页取消下一次选择。只释放测试文件本次新增的持久授权。 */
    private void systemCaptionPicker() throws Exception {
        Uri uri = documentFixture("vtt");
        if (persisted(uri)) throw new AssertionError("fixture already granted");
        openWide();
        pauseAt(embedded, 7000);
        try {
            chooseCaption(embedded.videoSession.view, false);
            await("actual SAF caption", () -> embedded.hasWindowFocus() && hasCue(embedded, "vtt"));
            if (!persisted(uri) || !ui(() -> uri.equals(embedded.videoSession.state.subtitle)))
                throw new AssertionError("wrong SAF grant");
            paused("DocumentsUI granted VTT", embedded, 7000);
            enter();
            await("SAF in fullscreen", () -> hasCue(full, "vtt"));
            chooseCaption(full.controls, true);
            ready(full);
            paused("DocumentsUI cancel", full, 7000);
            if (!ui(() -> hasCue(full, "vtt") && !full.isInPictureInPictureMode()))
                throw new AssertionError("cancel lost caption or entered PiP");
            leave();
            await("SAF after return", () -> hasCue(embedded, "vtt"));
            paused("SAF return", embedded, 7000);
        } finally {
            if (persisted(uri)) getTargetContext().getContentResolver()
                    .releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        if (persisted(uri)) throw new AssertionError("test read grant still persisted");
    }

    /** 另一轮插桩结束临时授权后，先证明文件已拒绝读取，再恢复含失效 URI 的会话。 */
    private void revokedCaption() throws Exception {
        Uri uri = documentFixture("vtt");
        if (persisted(uri)) throw new AssertionError("grant not released");
        try (var ignored = getTargetContext().getContentResolver().openInputStream(uri)) {
            throw new AssertionError("temporary grant still readable");
        } catch (SecurityException denied) { log.append("SAF read denied by system\n"); }
        openWide();
        pauseAt(embedded, 42000);
        enter(() -> embedded.videoSession.state.subtitle = uri);
        paused("revoked caption fallback", full, 42000);
        if (ui(() -> full.playback.state.subtitle != null || hasCue(full, "vtt")))
            throw new AssertionError("revoked caption retained");
        leave();
        paused("revoked caption return", embedded, 42000);
    }

    /** 连续换句会触发播放器事件，但不是用户操作。两页都要按时收起主控，并在暂停时重新显示。 */
    private void controlsDuringCaptions() throws Exception {
        File caption = File.createTempFile("qa-continuous-", ".vtt", getTargetContext().getCacheDir());
        try {
            StringBuilder text = new StringBuilder("WEBVTT\n\n");
            for (int i = 0; i < 30; i++) {
                text.append(String.format(java.util.Locale.ROOT,
                        "00:00:%02d.000 --> 00:00:%02d.000\nQA cue %d\n\n", i, i + 1, i));
            }
            java.nio.file.Files.write(caption.toPath(), text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            openWide();
            pauseAt(embedded, 7000);
            runOnMainSync(() -> {
                embedded.videoSession.speed(1f);
                embedded.videoSession.attach(Uri.fromFile(caption), false);
            });
            boolean inline = checkCaptionControls(embedded, embedded.videoSession, "inline");
            pauseAt(embedded, 7000);
            enter();
            boolean fullscreen = checkCaptionControls(full, full.playback, "fullscreen");
            if (!inline || !fullscreen) throw new AssertionError("caption updates kept controls visible");
        } finally {
            java.nio.file.Files.deleteIfExists(caption.toPath());
        }
    }

    private boolean checkCaptionControls(Activity page, VideoPlayback session, String label) throws Exception {
        VideoControlsView controls = session.view;
        await(label + " first caption", () -> controls.play.isShown() && player(page).underlying()
                .getCurrentCues().cues.stream().anyMatch(c -> "QA cue 7".contentEquals(c.text)));
        paused(label + " before play", page, 7000);
        ui(controls.play::performClick);
        await(label + " playing", () -> player(page).isPlaying());
        long start = SystemClock.uptimeMillis();
        // 超过隐藏延迟并跨过多次换句；同时确认画面仍在走时、字幕没有被隐藏操作清掉。
        SystemClock.sleep(5000);
        boolean hidden = ui(() -> {
            var p = player(page);
            var cues = p.underlying().getCurrentCues().cues;
            log.append(label).append(" elapsed=").append(SystemClock.uptimeMillis() - start)
                    .append(" pos=").append(p.position()).append(" cue=").append(cues.isEmpty() ? "-" : cues.get(0).text)
                    .append(" playShown=").append(controls.play.isShown()).append(" barShown=").append(controls.bar.isShown()).append('\n');
            if (!p.isPlaying() || p.position() < 11000 || cues.isEmpty()
                    || "QA cue 7".contentEquals(cues.get(0).text)) throw new AssertionError("caption did not advance");
            return !controls.play.isShown() && controls.bar.isShown() == (page == embedded);
        });
        runOnMainSync(session::toggle);
        await(label + " paused controls", () -> controls.play.isShown() && controls.bar.isShown()
                && !player(page).wantsPlayback());
        ui(() -> {
            long position = player(page).position();
            String clock = String.valueOf(controls.bar.createAccessibilityNodeInfo().getContentDescription());
            log.append(label).append(" pause pos=").append(position).append(' ').append(clock).append('\n');
            if (!clock.startsWith("播放进度 " + org.openleaf.reader.core.VideoGesturePolicy.formatTimeMs(position) + " / "))
                throw new AssertionError("stale clock after pause");
            return null;
        });
        return hidden;
    }

    /** 重放全屏交接后迟到的“更多”点击；返回后同一按钮必须能重新打开面板。 */
    private void detachedMore() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        var view = embedded.videoSession.view;
        var row = (ViewGroup) field(embedded, "videoQuickActions");
        View more = ui(() -> row.getChildAt(row.getChildCount() - 1));
        enter();
        ui(() -> {
            if (embedded.videoSession != null) throw new AssertionError("still bound");
            more.performClick();
            if (field(view, "dialog") != null) throw new AssertionError("stale panel");
            return null;
        });
        leave();
        if (!ui(() -> more.performClick() && view.closePanel()))
            throw new AssertionError("quick action unavailable after return");
        paused("detached action ignored, rebound panel opened", embedded, 7000);
    }

    /** 两种关闭方式都先让系统接管小窗，并确认内嵌页已重新取焦。 */
    private void startPlayingPip() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        runOnMainSync(() -> embedded.videoSession.speed(1f));
        enter();
        if (!ui(() -> full.controls.pip.isShown())) throw new AssertionError("PiP unavailable");
        runOnMainSync(() -> full.playback.toggle());
        await("playing before PiP", () -> player(full).isPlaying());
        ui(() -> full.controls.pip.performClick());
        await("system PiP", full::isInPictureInPictureMode);
        await("parent focus in PiP", embedded::hasWindowFocus);
        waitForIdleSync();
    }

    /** 操作系统管理的小窗，不直接调用页面的退出回调，以便覆盖真实生命周期顺序。 */
    private long pipAction(int action) throws Exception {
        var automation = getUiAutomation();
        var info = automation.getServiceInfo();
        int oldFlags = info.flags;
        try {
            info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            automation.setServiceInfo(info);
            var window = automation.getWindows().stream().filter(w -> w.isInPictureInPictureMode())
                    .findFirst().orElseThrow(() -> new AssertionError("system PiP window unavailable"));
            var root = window.getRoot();
            long before = ui(() -> player(full).position());
            log.append("PiP action=").append(action).append(" before=").append(before).append('\n');
            if (root == null || !root.performAction(action))
                throw new AssertionError("system PiP action unavailable");
            return before;
        } finally {
            info.flags = oldFlags;
            automation.setServiceInfo(info);
        }
    }

    /** 取消选片不影响小窗；确认新片后，旧片不能继续出声，旧页返回也不能覆盖新片。 */
    private void switchWhileInPip() throws Exception {
        startPlayingPip();
        var previous = ui(() -> full.playback.snapshot().bundle());
        long start = ui(() -> player(full).position());
        runOnMainSync(() -> embedded.onActivityResult(8303, Activity.RESULT_CANCELED, null));
        await("PiP after canceled picker", () -> player(full).position() >= start + 500);
        state("canceled picker", full);
        Uri next = Uri.fromFile(new File(files, "portrait.mp4"));
        openInline(next);
        await("replacement playing", () -> player(embedded).isPlaying());
        boolean overlap = ui(() -> !full.isDestroyed() && player(full).isPlaying());
        log.append("new playing=true old playing=").append(overlap).append('\n');
        if (overlap) throw new AssertionError("old PiP still playing alongside replacement");
        await("old PiP dismissed", () -> full.isFinishing() || full.isDestroyed());
        // 小窗关闭结果可能晚于新片首帧才送达。确认投递之后播放仍在前进，不能只采样一帧。
        long first = ui(() -> player(embedded).position());
        await("replacement advances after PiP", () -> player(embedded).isPlaying()
                && player(embedded).position() >= first + 500);
        state("playing after PiP", embedded);
        pauseAt(embedded, 12000);
        var replacement = ui(() -> embedded.videoSession);
        int request = (int) field(embedded, "FULL_VIDEO");
        runOnMainSync(() -> embedded.onActivityResult(request, Activity.RESULT_OK,
                new Intent().putExtra(VideoPlaybackSnapshot.EXTRA, previous)));
        if (!ui(() -> embedded.videoSession == replacement && next.equals(replacement.state.uri)))
            throw new AssertionError("late PiP result replaced new session");
        paused("replacement after old result", embedded, 12000);
        enter();
        paused("new fullscreen", full, 12000);
        leave();
        paused("new return", embedded, 12000);
    }

    /** 放大没有结束会话，必须保留全屏播放器和播放意图，稍后再正常返回。 */
    private void expandPlayingPip() throws Exception {
        startPlayingPip();
        long start = ui(() -> player(full).position());
        await("moving before expand", () -> player(full).position() >= start + 1000);
        long before = pipAction(AccessibilityNodeInfo.ACTION_EXPAND);
        ready(full);
        await("playing after expand", () -> !full.isInPictureInPictureMode() && player(full).isPlaying()
                && player(full).position() >= before + 500);
        if (ui(() -> embedded.videoSession != null)) throw new AssertionError("duplicate player on expand");
        state("expanded", full);
        pauseAt(full, 42000);
        leave();
        paused("expanded return", embedded, 42000);
    }

    /** 从系统小窗直接关闭，不经应用的 finish、暂停或定位。返回进度不得早于点击关闭时的实播位置。 */
    private void closePlayingPip() throws Exception {
        startPlayingPip();
        long start = ui(() -> player(full).position());
        await("continuous PiP playback", () -> player(full).position() >= start + 2500);
        long before = pipAction(AccessibilityNodeInfo.ACTION_DISMISS);
        // 有些系统只会把小窗任务移到后台。以原页恢复和旧播放器停止作为判据，不要求立即销毁 Activity。
        SystemClock.sleep(1500);
        ui(() -> {
            log.append("after dismiss: destroyed=").append(full.isDestroyed())
                    .append(" pip=").append(full.isInPictureInPictureMode())
                    .append(" window=").append(full.getWindow().getDecorView().getWindowVisibility())
                    .append(" oldPlaying=").append(!full.isDestroyed() && player(full).isPlaying())
                    .append(" parentPlayer=").append(embedded.videoSession != null).append('\n');
            return null;
        });
        ready(embedded);
        state("system PiP return", embedded);
        if (ui(() -> (!full.isDestroyed() && player(full).isPlaying()) || player(embedded).wantsPlayback()
                || player(embedded).position() < before - 250))
            throw new AssertionError("system dismissal lost progress or restarted playback");
    }

    /** 真正进入系统小窗。父页可见并不表示全屏已结束；停止前先记录是否出现第二个解码器。 */
    private void pictureInPicture() throws Exception {
        startPlayingPip();
        long start = ui(() -> player(full).position());
        await("video advances in PiP", () -> player(full).position() > start + 500);
        boolean duplicate = ui(() -> embedded.videoSession != null);
        boolean overlay = ui(() -> full.controls.play.isShown() || full.controls.bar.isShown()
                || full.controls.unlock.isShown() || full.controls.pip.isShown());
        log.append("system PiP: parentFocused=true parentPlayer=").append(duplicate)
                .append(" overlay=").append(overlay).append('\n');
        state("PiP playing", full);
        // 小窗没有焦点，不能用要求全屏取焦的 pauseAt()。
        runOnMainSync(() -> { full.playback.toggle(); full.playback.seek(42000); });
        await("position in PiP", () -> player(full).underlying().getPlaybackState() == Player.STATE_READY);
        paused("PiP paused", full, 42000);
        leave();
        paused("PiP return", embedded, 42000);
        if (duplicate || overlay) throw new AssertionError("PiP duplicate player or visible controls");
    }

    /** 只允许测试机本地 HTTPS 服务。走媒体源播放、真实下载、已下载列表和两次全屏交接。 */
    private void videoSources() throws Exception {
        if (fixturePort < 1 || fixturePort > 65535) throw new IllegalArgumentException("QA loopback port");
        String base = "https://127.0.0.1:" + fixturePort + "/";
        var context = getTargetContext();
        var sources = context.getSharedPreferences("media_sources", 0);
        var index = context.getSharedPreferences(MediaDownloads.PREFS, 0);
        String previous = sources.getString("pack", null);
        String title = "qa-video-" + java.util.UUID.randomUUID();
        String key = MediaDownloads.key(title, "wide");
        var source = new MediaSourceClient.Source(new org.json.JSONObject()
                .put("kind", "video").put("baseUrl", base).put("id", title).put("name", title)
                .put("search", "search?q={query}").put("stream", "stream?id={id}"));
        try {
            if (!sources.edit().putString("pack", MediaSourceClient.pack(java.util.Collections.singletonList(source))).commit())
                throw new AssertionError("fixture source");
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                    MediaSourceActivity.onlineItemIntent(context, "video", title, "wide", title));
            ui(() -> ((ViewGroup) field(embedded, "body")).getChildAt(1).performClick());
            ready(embedded);
            if (!ui(() -> (base + "wide.mp4").equals(embedded.videoSession.state.uri.toString())))
                throw new AssertionError("unexpected online media");
            sourceRoundTrip("HTTPS", "srt");
            ui(() -> ((View) field(embedded, "videoDownload")).performClick());
            await("download published", () -> index.contains(key));
            var entry = MediaDownloads.decode(index.getString(key, null));
            if (entry == null || !title.equals(entry.title)) throw new AssertionError("download index");
            File copy = new File(context.getFilesDir(), entry.relPath);
            if (!MediaDownloads.inside(context.getFilesDir(), copy) || !java.util.Arrays.equals(
                    java.nio.file.Files.readAllBytes(copy.toPath()), java.nio.file.Files.readAllBytes(new File(files, "wide.mp4").toPath())))
                throw new AssertionError("download differs from the QA fixture");
            log.append("download bytes=").append(copy.length()).append('\n');
            runOnMainSync(embedded::finish);
            await("source page closed", embedded::isDestroyed);
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this, MediaSourceActivity.downloadedVideosIntent(context));
            // 列表是独立对话框窗口，必须点击带本轮唯一标题的播放按钮，不能直接调用 startVideo。
            clickDownload(title);
            ready(embedded);
            if (!ui(() -> Uri.fromFile(copy).equals(embedded.videoSession.state.uri)))
                throw new AssertionError("downloaded item did not open the local file");
            sourceRoundTrip("downloaded", "vtt");
        } finally {
            // 恢复 QA 源配置，保留真实下载任务和对应样片供复核。
            if (!sources.edit().putString("pack", previous).commit()) throw new AssertionError("restore source pack");
        }
    }

    /** 无障碍查询需要应用主线程响应，所以在插桩线程上等待对话框出现。 */
    private void clickDownload(String title) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            var root = getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                for (var node : root.findAccessibilityNodeInfosByText(title)) {
                    if (("播放已下载视频 " + title).equals(String.valueOf(node.getContentDescription()))
                            && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) return;
                }
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("QA video missing from downloads");
    }

    private void sourceRoundTrip(String label, String ext) throws Exception {
        pauseAt(embedded, 7000);
        runOnMainSync(() -> embedded.videoSession.attach(Uri.fromFile(new File(files, "b." + ext)), false));
        await(label + " subtitle", () -> hasCue(embedded, ext));
        enter();
        await(label + " fullscreen cue", () -> hasCue(full, ext));
        paused(label + " enter " + ext, full, 7000);
        var track = ui(() -> player(full).audioTracks().stream().filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
        runOnMainSync(() -> full.playback.select(track));
        await(label + " track", () -> selected(full, track.label));
        pauseAt(full, 42000);
        leave();
        await(label + " track and cue", () -> selected(embedded, track.label) && hasCue(embedded, ext));
        paused(label + " return " + track.label, embedded, 42000);
    }

    /** 单独破坏主视频的后续读取，字幕始终可读；重试后回到字幕覆盖时段验证实际字幕。 */
    private void retryWithCaption() throws Exception {
        File copy = File.createTempFile("qa-caption-retry-", ".mp4", getTargetContext().getCacheDir());
        File offline = new File(copy.getPath() + ".offline");
        try {
            java.nio.file.Files.copy(new File(files, "long.mp4").toPath(), copy.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(getTargetContext(), MediaSourceActivity.class));
            runOnMainSync(() -> embedded.onActivityResult(8303, Activity.RESULT_OK, new Intent().setData(Uri.fromFile(copy))));
            ready(embedded);
            pauseAt(embedded, 7000);
            Uri caption = Uri.fromFile(new File(files, "b.vtt"));
            runOnMainSync(() -> embedded.videoSession.attach(caption, false));
            await("original cue", () -> hasCue(embedded, "vtt"));
            // 字幕可能早于主片第一帧出现；保留该时序，分别记录播放器与可供重试的快照。
            state("caption before seek", embedded);
            if (!copy.renameTo(offline)) throw new AssertionError("fixture offline");
            ui(() -> {
                var video = embedded.videoSession;
                log.append("before seek ready=").append(player(embedded).underlying().getPlaybackState() == Player.STATE_READY)
                        .append(" canSeek=").append(video.canSeek()).append('\n');
                video.seek(3_600_000);
                log.append("seek player=").append(video.player.position()).append(" snapshot=").append(video.state.position).append('\n');
                return null;
            });
            await("retry with caption", () -> "重试".contentEquals(embedded.videoSession.view.play.getContentDescription())
                    && embedded.videoSession.view.play.isShown());
            state("caption read failure", embedded);
            log.append("retry snapshot=").append(ui(() -> embedded.videoSession.state.position)).append('\n');
            log.append("caption retained on video error=").append(ui(() -> caption.equals(embedded.videoSession.state.subtitle))).append('\n');
            if (!offline.renameTo(copy)) throw new AssertionError("fixture restore");
            ui(() -> embedded.videoSession.view.play.performClick());
            ready(embedded);
            paused("caption retry", embedded, 3_600_000);
            if (!ui(() -> caption.equals(embedded.videoSession.state.subtitle)))
                throw new AssertionError("main video error removed a readable caption");
            runOnMainSync(() -> embedded.videoSession.seek(7000));
            await("cue after retry", () -> hasCue(embedded, "vtt"));
            paused("restored cue", embedded, 7000);
            // 同样的晚起点也可能来自正常全屏交接。不能只检查字幕 URI 或已选文本轨。
            runOnMainSync(() -> embedded.videoSession.seek(3_600_000));
            ready(embedded);
            enter();
            paused("late fullscreen", full, 3_600_000);
            runOnMainSync(() -> full.playback.seek(7000));
            await("cue after late fullscreen", () -> hasCue(full, "vtt"));
            paused("fullscreen cue", full, 7000);
            leave();
            await("cue after return", () -> hasCue(embedded, "vtt"));
            paused("returned cue", embedded, 7000);
        } finally {
            copy.delete();
            offline.delete();
        }
    }

    /** 仅放大 QA 视图时间字号，模拟窄短窗的长时间码压力，不修改设备系统设置。 */
    private void largeClock() throws Exception {
        embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), MediaSourceActivity.class));
        Uri uri = Uri.fromFile(new File(files, "long.mp4"));
        runOnMainSync(() -> embedded.onActivityResult(8303, Activity.RESULT_OK, new Intent().setData(uri)));
        ready(embedded);
        pauseAt(embedded, 3_600_000);
        enter();
        TextView clock = ui(() -> (TextView) field(full.controls, "time"));
        int width = Ui.dp(full, 320), height = Ui.dp(full, 200);
        runOnMainSync(() -> {
            var params = full.controls.getLayoutParams();
            params.width = width;
            params.height = height;
            clock.setTextSize(26);
            full.controls.setLayoutParams(params);
        });
        await("large time", () -> full.controls.getHeight() == height && full.controls.getWidth() == width);
        capture("large-clock", full);
        ui(() -> {
            int required = (int) Math.ceil(clock.getPaint().measureText(clock.getText().toString()));
            int available = clock.getWidth() - clock.getPaddingLeft() - clock.getPaddingRight();
            log.append("clock width=").append(available).append(" need=").append(required)
                    .append(" bar=").append(full.controls.bar.getWidth()).append('\n');
            if (!clock.isShown() || required > available || !clock.getText().toString().contains("1:00:00")
                    || full.controls.bar.getWidth() < Ui.dp(full, 96))
                throw new AssertionError("long clock or timeline clipped");
            return null;
        });
        paused("large time", full, 3_600_000);
    }

    /** 已选的字幕在跨页时不再可读，主片应正常恢复；锁定期间返回只唤醒解锁键。 */
    private void interruptions() throws Exception {
        openWide();
        pauseAt(embedded, 7000);
        File caption = File.createTempFile("qa-caption-", ".vtt", getTargetContext().getCacheDir());
        try {
            java.nio.file.Files.copy(new File(files, "b.vtt").toPath(), caption.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            runOnMainSync(() -> embedded.videoSession.attach(Uri.fromFile(caption), false));
            await("temporary caption", () -> hasCue(embedded, "vtt"));
        } finally { java.nio.file.Files.deleteIfExists(caption.toPath()); }
        enter();
        paused("missing caption fallback", full, 7000);
        if (ui(() -> full.playback.state.subtitle != null || hasCue(full, "vtt")))
            throw new AssertionError("missing subtitle retained");
        ui(() -> full.controls.lock.performClick());
        runOnMainSync(full::onBackPressed);
        if (!ui(() -> !full.isFinishing() && full.controls.unlock.isShown()
                && !full.controls.play.isShown() && !full.controls.bar.isShown()))
            throw new AssertionError("locked controls or back");
        ui(() -> full.controls.unlock.performClick());
        await("unlock", () -> full.controls.play.isShown() && full.controls.bar.isShown());
        paused("unlocked", full, 7000);
        leave();
        paused("fallback return", embedded, 7000);
    }

    /** 暂时移走测试专用副本，跳到缓存之外触发真实读取失败，再恢复文件点击重试。 */
    private void retryAfterReadFailure() throws Exception {
        File copy = File.createTempFile("qa-retry-", ".mp4", getTargetContext().getCacheDir());
        File offline = new File(copy.getPath() + ".offline");
        try {
            java.nio.file.Files.copy(new File(files, "long.mp4").toPath(), copy.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(getTargetContext(), MediaSourceActivity.class));
            ui(() -> {
                embedded.onActivityResult(8303, Activity.RESULT_OK, new Intent().setData(Uri.fromFile(copy)));
                var session = embedded.videoSession;
                if (session.player.underlying().getPlaybackState() != Player.STATE_BUFFERING
                        || !"暂停".contentEquals(session.view.play.getContentDescription()))
                    throw new AssertionError("buffering should allow pause");
                return session.view.play.performClick();
            });
            ready(embedded);
            paused("pause while buffering", embedded, 0);
            long requested = 3_600_000;
            if (!copy.renameTo(offline)) throw new AssertionError("fixture offline");
            runOnMainSync(() -> embedded.videoSession.seek(requested));
            await("retry offered", () -> player(embedded).underlying().getPlayerError() != null
                    && "重试".contentEquals(embedded.videoSession.view.play.getContentDescription())
                    && embedded.videoSession.view.play.isShown());
            state("read failure", embedded);
            if (!offline.renameTo(copy)) throw new AssertionError("fixture restore");
            ui(() -> embedded.videoSession.view.play.performClick());
            ready(embedded);
            state("retry", embedded);
            paused("retry after paused seek", embedded, requested);
            // 使用同一副本验证另一页：播放中的重试应继续播放，连续失败也不能丢掉位置。
            enter();
            long next = 5_400_000;
            if (!copy.renameTo(offline)) throw new AssertionError("fixture offline again");
            runOnMainSync(() -> {
                full.playback.toggle();
                full.playback.seek(next);
            });
            for (int attempt = 1; attempt <= 2; attempt++) {
                await("full retry", () -> player(full).underlying().getPlayerError() != null
                        && "重试".contentEquals(full.controls.play.getContentDescription()) && full.controls.play.isShown());
                state("full failure " + attempt, full);
                if (attempt == 2 && !offline.renameTo(copy)) throw new AssertionError("restore again");
                ui(() -> full.controls.play.performClick());
            }
            await("full playing", () -> player(full).isPlaying());
            state("full recovered", full);
            if (Math.abs(ui(() -> player(full).position()) - next) > 1000)
                throw new AssertionError("playing retry lost target");
        } finally {
            copy.delete();
            offline.delete();
        }
    }

    /** 只压缩 QA 内容区。带挖孔的 180dp 窗口可能连两行最小热区都放不下。 */
    private void compactWindow(boolean slim) throws Exception {
        openWide();
        pauseAt(embedded, 30000);
        enter();
        int height = Ui.dp(full, slim ? 180 : 200);
        runOnMainSync(() -> {
            var params = full.controls.getLayoutParams();
            if (slim) params.width = Ui.dp(full, 320);
            params.height = height;
            full.controls.setLayoutParams(params);
        });
        await("short window", () -> full.controls.getHeight() == height && full.controls.play.isShown());
        capture(slim ? "slim" : "short", full);
        ui(() -> {
            var controls = full.controls;
            var button = new android.graphics.Rect();
            var bar = new android.graphics.Rect();
            int min = Ui.dp(full, 48);
            if (!controls.play.getGlobalVisibleRect(button) || !controls.bar.getGlobalVisibleRect(bar)
                    || button.height() < min || button.width() < min || bar.height() < min || bar.width() < Ui.dp(full, 96))
                throw new AssertionError("clipped compact targets " + button + " / " + bar);
            if (android.graphics.Rect.intersects(button, bar) || (!slim && button.bottom > bar.top))
                throw new AssertionError("play overlaps timeline");
            return null;
        });
        paused("short window", full, 30000);
        if (slim) {
            // 从窗口分发真实坐标，不绕过父容器的滚动拦截或上层按钮的命中判断。
            ui(() -> {
                var controls = full.controls;
                int[] point = new int[2];
                controls.bar.getLocationInWindow(point);
                long start = SystemClock.uptimeMillis();
                for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
                    float fraction = action == MotionEvent.ACTION_DOWN ? .3f : .7f;
                    var event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                            point[0] + controls.bar.getWidth() * fraction, point[1] + controls.bar.getHeight() / 2f, 0);
                    try { full.dispatchTouchEvent(event); } finally { event.recycle(); }
                }
                return null;
            });
            ready(full);
            state("slim scrub", full);
            if (!ui(() -> !player(full).wantsPlayback() && player(full).position() > 60000))
                throw new AssertionError("timeline drag intercepted");
            // 单行时横滑到末端，检查被挪到后面的锁定键实际可见，并能回到首屏。
            ui(() -> {
                var controls = full.controls;
                if (controls.bar.getParent() == controls.play.getParent().getParent()) {
                    var strip = (android.widget.HorizontalScrollView) field(controls, "strip");
                    var rect = new android.graphics.Rect();
                    strip.scrollTo(strip.getChildAt(0).getWidth(), 0);
                    if (!controls.lock.getGlobalVisibleRect(rect) || rect.width() < Ui.dp(full, 48))
                        throw new AssertionError("lock unreachable at end of strip");
                    log.append("lock after scroll=").append(rect).append('\n');
                    strip.scrollTo(0, 0);
                }
                return null;
            });
            pauseAt(full, 30000);
        }
        runOnMainSync(() -> {
            var params = full.controls.getLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = ViewGroup.LayoutParams.MATCH_PARENT;
            full.controls.setLayoutParams(params);
        });
        await("restored controls", () -> full.controls.getHeight() > height && full.controls.play.isShown()
                && full.controls.tracks.isShown() && full.controls.rotate.isShown());
        // 防止短窗的缩小尺寸被复用到常规窗口。
        if (!ui(() -> full.controls.play.getHeight() == Ui.dp(full, 60)
                && full.controls.play.getWidth() == Ui.dp(full, 60)))
            throw new AssertionError("normal play size did not return");
        paused("restored window", full, 30000);
        ui(() -> find(full.controls, "快进 10 秒").performClick());
        ready(full);
        paused("forward once", full, 40000);
    }

    /** 全屏仍在前台时重建内嵌页。只允许全屏页持有解码器，返回时取最新结果。 */
    private void recreateParent() throws Exception {
        openWide();
        pauseAt(embedded, 30000);
        runOnMainSync(() -> embedded.videoSession.speed(1f));
        enter();
        paused("before recreation", full, 30000);
        var original = embedded;
        var monitor = addMonitor(MediaSourceActivity.class.getName(), null, false);
        try {
            runOnMainSync(original::recreate);
            var restored = (MediaSourceActivity) monitor.waitForActivityWithTimeout(8000);
            if (restored == null || restored == original) throw new AssertionError("parent did not recreate");
            embedded = restored;
        } finally { removeMonitor(monitor); }
        waitForIdleSync();
        boolean extraPlayer = ui(() -> embedded.videoSession != null);
        log.append("parent player while fullscreen=").append(extraPlayer).append('\n');
        pauseAt(full, 42000);
        runOnMainSync(() -> full.playback.speed(1.5f));
        leave();
        paused("recreated return", embedded, 42000);
        if (extraPlayer || ui(() -> player(embedded).underlying().getPlaybackParameters().speed != 1.5f))
            throw new AssertionError("recreated parent owned a player or lost speed");
    }

    /** 在旧断点存在时从片头交接；验证音轨、两种外挂字幕、播放中返回与连续重播。 */
    private void continuity() throws Exception {
        openWide();
        pauseAt(embedded, 30000);
        enter();
        paused("enter", full, 30000);
        pauseAt(full, 42000);
        leave();
        paused("return", embedded, 42000);
        pauseAt(embedded, 0);
        enter();
        paused("explicit zero", full, 0);
        pauseAt(full, 7000);
        var track = ui(() -> full.playback.player.audioTracks().stream()
                .filter(t -> t.supported && !t.selected).findFirst().orElseThrow());
        runOnMainSync(() -> full.playback.select(track));
        await("audio selected", () -> selected(full, track.label));
        log.append("selected track=").append(track.label).append('\n');
        for (String ext : new String[]{"srt", "vtt"}) {
            Uri subtitle = Uri.fromFile(new File(files, "b." + ext));
            runOnMainSync(() -> full.playback.attach(subtitle, false));
            await(ext + " cue", () -> hasCue(full, ext));
            paused(ext, full, 7000);
            await("audio after subtitle", () -> selected(full, track.label));
        }
        runOnMainSync(() -> full.playback.speed(1.25f));
        leave();
        await("returned track and cue", () -> selected(embedded, track.label) && hasCue(embedded, "vtt"));
        paused("return with track and cue", embedded, 7000);
        if (ui(() -> player(embedded).underlying().getPlaybackParameters().speed != 1.25f))
            throw new AssertionError("speed lost");
        runOnMainSync(() -> embedded.videoSession.attach(null, false));
        await("remove subtitle", () -> selected(embedded, track.label)
                && player(embedded).underlying().getPlaybackState() == Player.STATE_READY
                && player(embedded).underlying().getCurrentCues().cues.isEmpty());
        paused("removed subtitle", embedded, 7000);
        runOnMainSync(() -> embedded.videoSession.toggle());
        await("playing inline", () -> player(embedded).isPlaying());
        enter();
        await("playing fullscreen", () -> player(full).isPlaying());
        state("playing enter", full);
        leave();
        await("playing returned", () -> player(embedded).isPlaying());
        state("playing return", embedded);
        for (int i = 1; i <= 2; i++) {
            runOnMainSync(() -> embedded.videoSession.seek(player(embedded).duration() - 600));
            await("replay available", () -> embedded.videoSession.state.ended
                    && "重播".contentEquals(embedded.videoSession.view.play.getContentDescription()));
            runOnMainSync(() -> embedded.videoSession.view.play.performClick());
            await("replay from start", () -> player(embedded).isPlaying() && player(embedded).position() < 2000);
            state("replay " + i, embedded);
        }
    }

    private boolean selected(Activity page, String label) {
        return player(page).audioTracks().stream().anyMatch(t -> t.selected && t.label.equals(label));
    }

    private boolean hasCue(Activity page, String ext) {
        String expected = "OpenLeaf " + ext.toUpperCase(java.util.Locale.ROOT);
        return player(page).underlying().getCurrentCues().cues.stream()
                .anyMatch(cue -> expected.equals(String.valueOf(cue.text)));
    }

    /** 同一段前红后蓝的静音视频，先连续播放越过切点，再在全屏暂停时定位回红色段。 */
    private void frameColor() throws Exception {
        embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), MediaSourceActivity.class));
        openInline(Uri.fromFile(new File(files, "player-color.mp4")));
        pauseAt(embedded, 500);
        var controls = embedded.videoSession.view;
        await("inline warm", () -> hasFrameColor(controls, true) && controls.play.isShown());
        capture("warm-inline", embedded);
        ui(() -> { player(embedded).setPlaybackSpeed(1f); player(embedded).play(); return null; });
        await("inline cool", () -> hasFrameColor(controls, false) && player(embedded).isPlaying());
        state("scene changed", embedded);
        pauseAt(embedded, 6000);
        enter();
        await("full cool", () -> hasFrameColor(full.playback.view, false));
        capture("cool-full", full);
        pauseAt(full, 500);
        await("full warm", () -> hasFrameColor(full.playback.view, true));
        paused("after seek", full, 500);
        capture("warm-full", full);
    }

    /** 从按钮实际绘制的像素判断色相，不读取取色器内部字段。 */
    private boolean hasFrameColor(VideoControlsView controls, boolean warm) {
        View button = controls.play;
        if (button.getWidth() == 0 || button.getHeight() == 0) return false;
        Bitmap bitmap = Bitmap.createBitmap(button.getWidth(), button.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            button.draw(new android.graphics.Canvas(bitmap));
            int y = bitmap.getHeight() / 2;
            for (int x = 0; x < bitmap.getWidth(); x++) {
                int color = bitmap.getPixel(x, y);
                int delta = android.graphics.Color.red(color) - android.graphics.Color.blue(color);
                if (warm ? delta > 50 : delta < -50) return true;
            }
            return false;
        } finally {
            bitmap.recycle();
        }
    }

    /** 同一起始暂停点，八种片源分别验证进入和退出，不覆盖现场。 */
    private void compare() throws Exception {
        embedded = (MediaSourceActivity) ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), MediaSourceActivity.class));
        for (String name : new String[]{"wide","portrait","std","scope","bars","white","dark","long"}) {
            Uri media = Uri.fromFile(new File(files, name + ".mp4"));
            runOnMainSync(() -> embedded.onActivityResult(8303, Activity.RESULT_OK, new Intent().setData(media)));
            ready(embedded);
            pauseAt(embedded, 30000);
            // 冷启动续播提示与主控互斥；同机对照截图应等主控重新出现。
            await("inline controls", () -> embedded.videoSession.view.play.isShown());
            capture(name + "-inline", embedded);
            enter();
            paused(name + "-enter", full, 30000);
            capture(name + "-full", full);
            pauseAt(full, 42000);
            leave();
            paused(name + "-return", embedded, 42000);
        }
    }
}

package org.openleaf.reader;

import android.graphics.*;

/**
 * 文件名：ReaderPagePainter.java
 * 所属模块：Android / 阅读器动画
 * 文件职责：共用 TXT 与 EPUB 的纯 Canvas 翻页绘制，不处理输入、分页或阅读位置。
 */
final class ReaderPagePainter {
    /** 旧 ID 保持稳定；两个阅读器共用名称与偏好，防止档位含义漂移。 */
    static final String PREFERENCE = "readerPageMotion";
    static final String[] NAMES = {"无动画", "平移", "淡化", "仿真翻页", "覆盖翻页", "焚书坑儒"};
    private static final int COVER_TURN = 4, INK_WASH_TURN = 5;
    private Bitmap turningPage;
    private int turningPaper, paperDirection;
    private float paperProgress;
    private int width, height;
    private final Paint paperPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path paperEdge = new Path();
    private final RectF paperBounds = new RectF();
    private final LinearGradient foldShade = new LinearGradient(0f, 0f, 1f, 0f,
            new int[] {0x64000000, 0x08FFFFFF, 0x35000000}, null, Shader.TileMode.CLAMP);
    private final LinearGradient castShade = new LinearGradient(0f, 0f, 1f, 0f,
            0x66000000, 0x00000000, Shader.TileMode.CLAMP);


    /** 在调用方的视口坐标中绘制旧页；目标页由宿主先行绘制。 */
    void draw(Canvas canvas, Bitmap page, int paper, int direction, int mode,
              float progress, int width, int height) {
        if (page == null) return;
        this.turningPage = page;
        this.turningPaper = paper;
        this.paperDirection = direction;
        this.paperProgress = progress;
        this.width = width;
        this.height = height;
        resetBitmapPaint();
        if (mode == 1) drawSlideTurn(canvas);
        else if (mode == COVER_TURN) drawCoverTurn(canvas);
        else if (mode == INK_WASH_TURN) drawInkWashTurn(canvas);
        else if (mode == 2 || mode == 0) {
            paperPaint.setAlpha(mode == 0 ? 255 : Math.round(255 * (1f - progress)));
            canvas.drawBitmap(page, null, paperBoundsForViewport(), paperPaint);
            paperPaint.setAlpha(255);
        } else drawPaperTurn(canvas);
        turningPage = null;
    }
    private int getWidth() { return width; }
    private int getHeight() { return height; }
    /** TaleTin 平移：旧页和新页以相同位移相向移动，避免旧页瞬间消失。 */
    private void drawSlideTurn(Canvas canvas) {
        if (turningPage == null) return;
        int save = canvas.save();
        
        canvas.translate(-paperDirection * paperProgress * getWidth(), 0);
        resetBitmapPaint();
        canvas.drawBitmap(turningPage, null, paperBoundsForViewport(), paperPaint);
        canvas.restoreToCount(save);
    }

    /** TaleTin 覆盖：目标页固定在底部，旧页从阅读方向滑出。 */
    private void drawCoverTurn(Canvas canvas) {
        if (turningPage == null) return;
        int save = canvas.save();
        
        canvas.translate(-paperDirection * paperProgress * getWidth(), 0);
        resetBitmapPaint();
        canvas.drawBitmap(turningPage, null, paperBoundsForViewport(), paperPaint);
        canvas.restoreToCount(save);
        int shadowSave = canvas.save();
        
        drawTurnShadow(canvas, -paperDirection * paperProgress * getWidth(),
                paperDirection > 0 ? -1 : 1);
        canvas.restoreToCount(shadowSave);
    }

    /** TaleTin 焚书坑儒的轻量原生实现：目标页先显现，旧页从圆形墨迹边缘逐步烧穿。 */
    private void drawInkWashTurn(Canvas canvas) {
        if (turningPage == null) return;
        float width = getWidth(), height = getHeight();
        float cx = paperDirection > 0 ? 0f : width;
        float cy = height * .5f;
        float radius = (float) Math.hypot(width, height) * paperProgress;
        int save = canvas.save();
        
        Path outside = new Path();
        outside.addRect(0, 0, width, height, Path.Direction.CW);
        Path reveal = new Path();
        reveal.addCircle(cx, cy, radius, Path.Direction.CW);
        outside.op(reveal, Path.Op.DIFFERENCE);
        canvas.clipPath(outside);
        resetBitmapPaint();
        canvas.drawBitmap(turningPage, null, paperBoundsForViewport(), paperPaint);
        canvas.restoreToCount(save);
        if (radius > 1f && radius < Math.hypot(width, height) + 12f) {
            Paint ring = paperPaint;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Math.max(4f, width * .012f * (1f - paperProgress) + 2f));
            ring.setColor(0x663A2418);
            canvas.drawCircle(cx, cy, radius, ring);
            ring.setStyle(Paint.Style.FILL);
            ring.setColor(Color.WHITE);
        }
    }

    private RectF paperBoundsForViewport() {
        paperBounds.set(0, 0, getWidth(), getHeight());
        return paperBounds;
    }

    private void resetBitmapPaint() {
        paperPaint.setShader(null);
        paperPaint.setStyle(Paint.Style.FILL);
        paperPaint.setColor(Color.WHITE);
    }

    private void drawTurnShadow(Canvas canvas, float edge, int side) {
        if (Math.abs(edge) > getWidth()) return;
        int save = canvas.save();
        float x = side < 0 ? Math.max(0, edge) : Math.min(getWidth(), edge);
        LinearGradient shade = new LinearGradient(
                side < 0 ? x : x - getWidth() * .06f, 0,
                side < 0 ? x + getWidth() * .06f : x, 0,
                0x42000000, 0x00000000, Shader.TileMode.CLAMP);
        paperPaint.setShader(shade);
        canvas.drawRect(Math.max(0, x - getWidth() * .06f), 0,
                Math.min(getWidth(), x + getWidth() * .06f), getHeight(), paperPaint);
        paperPaint.setShader(null);
        canvas.restoreToCount(save);
    }

    private void drawPaperTurn(Canvas canvas) {
        int checkpoint = canvas.save();
        float width = getWidth(), height = getHeight();
        
        canvas.clipRect(0, 0, width, height);
        float bend = (float) Math.sin(Math.PI * paperProgress) * width * .15f;
        float edge = width * (1f - paperProgress) - bend;
        if (paperDirection < 0) {
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }
        int reveal = canvas.save();
        paperEdge.reset();
        paperEdge.moveTo(0, 0);
        paperEdge.lineTo(edge, 0);
        paperEdge.quadTo(edge + bend * .5f, height * .55f, edge - bend * .25f, height);
        paperEdge.lineTo(0, height);
        paperEdge.close();
        canvas.clipPath(paperEdge);
        if (paperDirection < 0) { // Mirror the geometry, not the text on the front of the sheet.
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }
        paperBounds.set(0, 0, width, height);
        canvas.drawBitmap(turningPage, null, paperBounds, paperPaint);
        canvas.restoreToCount(reveal);
        if (bend > .5f) {
            drawShade(canvas, edge, bend * 1.55f, height, castShade);
            paperEdge.reset();
            paperEdge.moveTo(edge, 0);
            paperEdge.quadTo(edge + bend * .5f, height * .55f, edge - bend * .25f, height);
            paperEdge.quadTo(edge + bend * 1.35f, height * .72f, edge + bend, 0);
            paperEdge.close();
            paperPaint.setColor(turningPaper);
            canvas.drawPath(paperEdge, paperPaint);
            canvas.clipPath(paperEdge);
            drawShade(canvas, edge - bend * .25f, bend * 1.6f, height, foldShade);
        }
        canvas.restoreToCount(checkpoint);
    }

    private void drawShade(Canvas canvas, float x, float width, float height, Shader shade) {
        int checkpoint = canvas.save();
        canvas.translate(x, 0);
        canvas.scale(width, 1f);
        paperPaint.setColor(0xFFFFFFFF);
        paperPaint.setShader(shade);
        canvas.drawRect(0, 0, 1, height, paperPaint);
        paperPaint.setShader(null);
        canvas.restoreToCount(checkpoint);
    }

}

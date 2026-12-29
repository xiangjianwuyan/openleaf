package org.openleaf.reader;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Low-cost woven paper jacket drawn at the current size, without allocating bitmaps. */
final class ShelfJacketDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int color;
    ShelfJacketDrawable(int color) { this.color = color; }
    @Override public void draw(Canvas canvas) {
        Rect r = getBounds();
        paint.setColor(color); canvas.drawRect(r, paint);
        paint.setStrokeWidth(1);
        paint.setColor(0x0DFFFFFF);
        for (int y=r.top+2;y<r.bottom;y+=5) canvas.drawLine(r.left,y,r.right,y,paint);
        paint.setColor(0x08000000);
        for (int x=r.left+2;x<r.right;x+=7) canvas.drawLine(x,r.top,x,r.bottom,paint);
        paint.setColor(0x22000000); canvas.drawRect(r.left,r.top,r.left+r.width()*.035f,r.bottom,paint);
        paint.setColor(0x30FFFFFF); canvas.drawRect(r.left+r.width()*.04f,r.top,r.left+r.width()*.05f,r.bottom,paint);
    }
    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}

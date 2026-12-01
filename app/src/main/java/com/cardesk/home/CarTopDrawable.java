package com.cardesk.home;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Original top-down car silhouette; the windshield points toward the front axle. */
final class CarTopDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path body = new Path();
    private int alpha = 255;

    CarTopDrawable() {
        body.moveTo(18, 4); body.cubicTo(26, 4, 29, 11, 29, 20);
        body.lineTo(29, 53); body.quadTo(29, 64, 23, 66);
        body.lineTo(13, 66); body.quadTo(7, 64, 7, 53);
        body.lineTo(7, 20); body.cubicTo(7, 11, 10, 4, 18, 4); body.close();
    }

    @Override public void draw(Canvas canvas) {
        float scale = Math.min(getBounds().width() / 36f, getBounds().height() / 70f);
        int state = canvas.save();
        canvas.translate(getBounds().exactCenterX() - 18 * scale, getBounds().exactCenterY() - 35 * scale);
        canvas.scale(scale, scale);
        color(0xff40546f);
        for (int y : new int[]{16, 46}) {
            canvas.drawRoundRect(3, y, 10, y + 12, 3, 3, paint);
            canvas.drawRoundRect(26, y, 33, y + 12, 3, 3, paint);
        }
        color(0xffc9dbf0); canvas.drawPath(body, paint);
        color(0xff708cae); canvas.drawRoundRect(10, 17, 26, 30, 4, 4, paint);
        color(0xffedf5ff); canvas.drawRoundRect(10, 28, 26, 47, 3, 3, paint);
        color(0xff94adc9); canvas.drawRoundRect(11, 48, 25, 56, 3, 3, paint);
        color(0xfff5fbff);
        canvas.drawRoundRect(10, 9, 14, 13, 2, 2, paint); canvas.drawRoundRect(22, 9, 26, 13, 2, 2, paint);
        canvas.restoreToCount(state);
    }

    private void color(int value) { paint.setColor(value); paint.setAlpha(alpha); }
    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}

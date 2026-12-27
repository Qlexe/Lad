package app.lad.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

final class HabitProgressIcon extends Drawable {
    enum Mark { PLUS, CHECK, TIMER, PAUSE, CHECKLIST }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF(-10, -10, 10, 10);
    private final Path glyph = new Path();
    private final int track;
    private final int accent;
    private Mark mark;
    private float progress;
    private int alpha = 255;

    HabitProgressIcon(int track, int accent) {
        this.track = track;
        this.accent = accent;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void show(float progress, Mark mark) {
        if (this.progress == progress && this.mark == mark) return;
        this.progress = progress;
        if (this.mark != mark) {
            this.mark = mark;
            glyph.rewind();
            switch (mark) {
                case PLUS -> {
                    line(-3, 0, 3, 0);
                    line(0, -3, 0, 3);
                }
                case CHECK -> tick(-4, 0, 5);
                case TIMER -> {
                    glyph.addCircle(0, .7f, 4.5f, Path.Direction.CW);
                    line(-1.8f, -5.5f, 1.8f, -5.5f);
                    glyph.moveTo(0, -1.8f);
                    glyph.lineTo(0, .7f);
                    glyph.lineTo(1.8f, 1.9f);
                }
                case PAUSE -> {
                    line(-1.7f, -3.5f, -1.7f, 3.5f);
                    line(1.7f, -3.5f, 1.7f, 3.5f);
                }
                case CHECKLIST -> {
                    tick(-5, -2.7f, 2.5f);
                    tick(-5, 1.9f, 2.5f);
                    line(.75f, -2.7f, 5, -2.7f);
                    line(.75f, 1.9f, 5, 1.9f);
                }
            }
        }
        invalidateSelf();
    }

    private void line(float x, float y, float endX, float endY) {
        glyph.moveTo(x, y);
        glyph.lineTo(endX, endY);
    }

    private void tick(float x, float y, float size) {
        glyph.moveTo(x, y);
        glyph.lineTo(x + size * .32f, y + size * .32f);
        glyph.lineTo(x + size, y - size * .42f);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        int saved = canvas.save();
        canvas.translate(bounds.exactCenterX(), bounds.exactCenterY());
        float scale = Math.min(bounds.width(), bounds.height()) / 24f;
        canvas.scale(scale, scale);

        paint.setColor(track);
        paint.setAlpha(alpha);
        if (mark == Mark.CHECK) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(0, 0, 7.6f, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.7f);
        if (progress < 1) canvas.drawOval(ring, paint);

        paint.setColor(accent);
        paint.setAlpha(alpha);
        if (progress >= 1) canvas.drawOval(ring, paint);
        else if (progress > 0) canvas.drawArc(ring, -90, 360 * progress, false, paint);
        paint.setStrokeWidth(mark == Mark.PAUSE ? 2f : 1.25f);
        canvas.drawPath(glyph, paint);
        canvas.restoreToCount(saved);
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}

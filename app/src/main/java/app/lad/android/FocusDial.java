package app.lad.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

final class FocusDial extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final int track;
    private final int accent;
    private final float stroke;
    private float progress;

    private final boolean glass;

    FocusDial(Context context, int track, int accent, boolean glass) {
        super(context);
        this.glass = glass;
        this.track = track;
        this.accent = accent;
        stroke = 7 * getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void show(float value) {
        value = Math.max(0f, Math.min(1f, value));
        if (progress != value) {
            progress = value;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float diameter = Math.min(getWidth(), getHeight()) - stroke * 3;
        if (diameter <= 0) return;
        float left = (getWidth() - diameter) / 2;
        float top = (getHeight() - diameter) / 2;
        bounds.set(left, top, left + diameter, top + diameter);
        if (glass) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x55234254);
            canvas.drawOval(bounds, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke / 6);
            paint.setColor(0x9de1ffff);
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), diameter / 2 + stroke, paint);
        }
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(stroke);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(track);
        float start = glass ? -90 : 142;
        float arc = glass ? 360 : 256;
        canvas.drawArc(bounds, start, arc, false, paint);
        paint.setColor(accent);
        if (progress > 0) canvas.drawArc(bounds, start, arc * progress, false, paint);
        if (glass && progress > 0) {
            double end = Math.toRadians(start + arc * progress);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffffff);
            canvas.drawCircle(bounds.centerX() + (float)Math.cos(end)*diameter/2,
                bounds.centerY() + (float)Math.sin(end)*diameter/2, stroke*.74f, paint);
        }
    }
}

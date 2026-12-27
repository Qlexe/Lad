package app.lad.android;

import android.graphics.*;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.LinearLayout;
import java.time.LocalTime;
import java.util.Random;

/** Static scenery behind translucent surfaces. No screen capture, blur passes or animation loop. */
final class Glass {
    static final String ENABLED = "ladGlass", STRENGTH = "glassStrength", MODE = "glassMode";
    final MainActivity app;
    final boolean enabled;
    final int strength, mode;

    Glass(MainActivity app) {
        this.app = app;
        enabled = app.prefs().getBoolean(ENABLED, true);
        strength = app.prefs().getInt(STRENGTH, 1);
        mode = app.prefs().getInt(MODE, 0);
    }

    boolean compact() { return enabled && mode == 2; }

    static int theme(int accent) {
        return switch (accent) {
            case 1 -> R.style.LadGlassTheme_Teal;
            case 2 -> R.style.LadGlassTheme_Blue;
            case 3 -> R.style.LadGlassTheme_Violet;
            case 4 -> R.style.LadGlassTheme_Terracotta;
            default -> R.style.LadGlassTheme;
        };
    }

    int sky() {
        long now = System.currentTimeMillis() / 1000;
        boolean wet = false;
        if (app.forecast != null && !app.forecast.stale(now)) {
            for (var h : app.forecast.hours) {
                if (h.at <= now && now < h.at + 3600) {
                    wet = h.mm > 0 || h.prob >= 50 || h.code >= 51;
                    break;
                }
            }
        }
        return GlassLayout.sky(LocalTime.now().getHour(), wet);
    }

    GradientDrawable surface(int radius) {
        int alpha = strength == 0 ? 246 : strength == 2 ? 154 : 194;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{(alpha + 9) << 24 | 0x304f60, alpha << 24 | 0x0b2638, alpha << 24 | 0x1b4151});
        d.setCornerRadius(app.dp(radius));
        d.setStroke(app.dp(1), 0x61e2faff);
        return d;
    }

    Drawable press(GradientDrawable base) {
        return new RippleDrawable(ColorStateList.valueOf(0x44d6fff8), base, null);
    }

    void panel(LinearLayout panel, int radius) {
        panel.setBackground(enabled ? surface(radius) : app.shape(app.WHITE, radius));
    }

    void animate(View view) {
        if (!enabled || strength == 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(.82f);
        view.setTranslationY(app.dp(5));
        view.animate().alpha(1).translationY(0).setDuration(160).start();
    }

    static final class Lake extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Picture scene = new Picture();
        private final int sky;

        Lake(int sky) { this.sky = sky; }

        @Override protected void onBoundsChange(Rect rect) {
            int w = rect.width(), h = rect.height();
            if (w < 1 || h < 1) return;
            Canvas c = scene.beginRecording(w, h);
            int horizon = switch (sky) {
                case 1 -> 0xff94756f;
                case 2 -> 0xff497c8a;
                case 3 -> 0xffa06c60;
                case 4 -> 0xff526878;
                default -> 0xff354565;
            };
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xff0c2434, 0xff23485c, horizon, 0xff275468, 0xff091f2c},
                new float[]{0, .21f, .37f, .69f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            Random random = new Random(27);
            if (sky == 0) {
                paint.setColor(0x71ffffff);
                for (int i = 0; i < 68; i++)
                    c.drawCircle(random.nextFloat()*w, random.nextFloat()*h*.4f, 1 + random.nextFloat(), paint);
            }
            if (sky != 4) {
                paint.setColor(0x64ffe6c2);
                c.drawCircle(.82f*w, .312f*h, Math.min(w,h)*.063f, paint);
            }
            int[] layers = {0x99546477, 0xcc37576a, 0xff254a5c, 0xff163b4a, 0xff0a2b3b};
            for (int j = 0; j < layers.length; j++) {
                Path path = new Path();
                path.moveTo(0, .69f*h);
                float noise = 0;
                for (int i = 0; i <= 360; i++) {
                    float x = i / 360f;
                    noise = .94f*noise + (random.nextFloat()-.5f)*.007f;
                    float y = .395f + .059f*j + noise + (float)Math.sin(x*5 + j*3.4)*.047f
                        - Math.abs(.5f-x)*.13f;
                    path.lineTo(x*w, y*h);
                    if (j > 2) path.lineTo(x*w, (y - random.nextFloat()*.017f)*h);
                }
                path.lineTo(w, .69f*h);
                path.close();
                paint.setColor(layers[j]);
                c.drawPath(path, paint);
            }
            paint.setColor(0x17bcfff8);
            paint.setStrokeWidth(1.5f);
            for (int i = 0; i < 530; i++) {
                float x = w*random.nextFloat(), y = h*(.69f + .31f*random.nextFloat());
                c.drawLine(x, y, x + w*random.nextFloat()*.09f, y, paint);
            }
            scene.endRecording();
        }

        @Override public void draw(Canvas canvas) { canvas.drawPicture(scene); }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}

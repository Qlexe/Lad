package app.lad.android;

import android.graphics.*;
import android.view.View;
import android.widget.LinearLayout;
import app.lad.android.weather.Forecast;
import app.lad.android.weather.WeatherPeriods;
import java.time.LocalDate;
import java.util.List;

/** Weather changes aligned with the power timeline below, independent of its availability. */
final class DayWeatherTimeline extends View {
    private final MainActivity app;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<WeatherPeriods.Period> periods;
    private final int from, until;

    DayWeatherTimeline(MainActivity app, Forecast forecast, LocalDate date, int from, int until,
                       List<WeatherPeriods.Period> periods) {
        super(app);
        this.app = app;
        this.from = from;
        this.until = until;
        this.periods = periods;
        setLayoutParams(new LinearLayout.LayoutParams(-1, app.dp(49)));
        StringBuilder description = new StringBuilder("Погода за розкладом. Температура на початку періоду.");
        for (var period : periods) description.append(" ").append(PowerSchedule.clock(period.from()))
            .append("–").append(PowerSchedule.clock(period.until())).append(" ")
            .append(period.kind().label).append(" ").append(period.temperature()).append(".");
        setContentDescription(description.toString());
        setOnClickListener(v -> {
            long start = date.atStartOfDay().plusMinutes(from).atZone(PowerSchedule.KYIV).toEpochSecond();
            long end = date.atStartOfDay().plusMinutes(until).atZone(PowerSchedule.KYIV).toEpochSecond();
            LadWeather.showHourly(app, forecast, date, start, end);
        });
    }

    private float x(int minute) { return (minute - from) * getWidth() / (float) (until - from); }

    private int color(WeatherPeriods.Kind kind) {
        boolean dark = Color.luminance(app.WHITE) < .35;
        return switch (kind) {
            case SUN, PARTLY -> dark ? 0xFFF1CD80 : 0xFF9C6500;
            case RAIN, FOG, WIND -> dark ? 0xFF9FC7DC : 0xFF397B9A;
            case SNOW -> dark ? 0xFFC6E5F7 : 0xFF397B9A;
            case STORM -> dark ? 0xFFE6A5A8 : 0xFFB63F52;
            case NIGHT, CLOUD -> dark ? 0xFFC5B8CD : 0xFF786B88;
            case UNKNOWN -> app.MUTED;
        };
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float lineY = getHeight() - app.dp(6);
        float previousRight = -app.dp(6);
        paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setStrokeWidth(app.dp(2));
        for (var period : periods) {
            float left = x(period.from()), right = x(period.until());
            int tint = color(period.kind());
            paint.setColor(tint);
            float dot = Math.max(app.dp(3), Math.min(getWidth() - app.dp(3), left));
            canvas.drawLine(dot, lineY, Math.max(dot, right - app.dp(4)), lineY, paint);
            canvas.drawCircle(dot, lineY, app.dp(3), paint);
            String icon = period.kind().icon;
            String temperature = period.temperature();
            float iconWidth = paint.measureText(icon);
            float width = iconWidth + (temperature.isEmpty() ? 0 : app.dp(5) + paint.measureText(temperature));
            float at = Math.max(0, Math.min(left, getWidth() - width));
            if (at < previousRight + app.dp(6)) continue;
            float baseline = app.dp(7) - paint.ascent();
            canvas.drawText(icon, at, baseline, paint);
            paint.setColor(app.INK);
            if (!temperature.isEmpty()) canvas.drawText(temperature, at + iconWidth + app.dp(5), baseline, paint);
            previousRight = at + width;
        }
    }
}

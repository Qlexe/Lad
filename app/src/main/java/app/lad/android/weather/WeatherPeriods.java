package app.lad.android.weather;

import java.time.*;
import java.util.*;

/** Forecast segments on the same local wall-clock scale as the day planner. */
public final class WeatherPeriods {
    private WeatherPeriods() {}

    public enum Kind {
        SUN("☀", "Ясно"), NIGHT("☾", "Ясна ніч"), PARTLY("⛅", "Мінлива хмарність"),
        CLOUD("☁", "Хмарно"), FOG("≋", "Туман"), RAIN("☂", "Дощ"),
        SNOW("❄", "Сніг"), STORM("⛈", "Гроза"), WIND("≋", "Сильний вітер"),
        UNKNOWN("—", "Немає прогнозу");
        public final String icon, label;
        Kind(String icon, String label) { this.icon = icon; this.label = label; }
    }

    public record Period(int from, int until, Kind kind, double temp) {
        public String temperature() {
            if (!Double.isFinite(temp)) return "";
            long rounded = Math.round(temp);
            return (rounded > 0 ? "+" : "") + rounded + "°";
        }
    }

    private static Kind kind(Forecast.Hour h) {
        if (h == null || h.code < 0) return Kind.UNKNOWN;
        if (h.code >= 95) return Kind.STORM;
        if (h.code >= 71 && h.code <= 77 || h.code == 85 || h.code == 86 || h.snow > 0) return Kind.SNOW;
        if (h.code >= 51 || h.rain > 0) return Kind.RAIN;
        if (h.code == 45 || h.code == 48) return Kind.FOG;
        if (h.gust >= 50 || h.wind >= 35) return Kind.WIND;
        if (h.code == 0) return h.day ? Kind.SUN : Kind.NIGHT;
        return h.code <= 2 ? Kind.PARTLY : Kind.CLOUD;
    }

    public static List<Period> of(Forecast forecast, LocalDate date, ZoneId zone, int from, int until) {
        if (forecast == null || from >= until) return List.of();
        List<Forecast.Hour> hours = new ArrayList<>(forecast.hours);
        hours.sort(Comparator.comparingLong(h -> h.at));
        List<Period> result = new ArrayList<>();
        for (int minute = from; minute < until; minute++) {
            long at = date.atStartOfDay().plusMinutes(minute).atZone(zone).toEpochSecond();
            Forecast.Hour hour = null;
            // Binary search also handles a repeated or skipped local hour at DST changes.
            int lo = 0, hi = hours.size() - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                Forecast.Hour h = hours.get(mid);
                if (at < h.at) hi = mid - 1;
                else if (at >= h.at + 3600) lo = mid + 1;
                else { hour = h; break; }
            }
            Kind type = kind(hour);
            double temp = type == Kind.UNKNOWN ? Double.NaN : hour.temp;
            Period prior = result.isEmpty() ? null : result.get(result.size() - 1);
            boolean sameTemperature = prior != null && (Double.isNaN(prior.temp) && Double.isNaN(temp)
                || Math.abs(prior.temp - temp) < 3);
            if (prior != null && prior.kind == type && sameTemperature
                    && (type == Kind.UNKNOWN || minute - prior.from < 240)) {
                result.set(result.size() - 1, new Period(prior.from, minute + 1, type, prior.temp));
            } else result.add(new Period(minute, minute + 1, type, temp));
        }
        return result.stream().anyMatch(p -> p.kind != Kind.UNKNOWN) ? result : List.of();
    }
}

package app.lad.android.weather;

import java.time.*;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WeatherPeriodsTest {
    private final LocalDate date = LocalDate.of(2026, 12, 22);
    private final ZoneId zone = ZoneId.of("Europe/Kyiv");

    private Forecast.Hour hour(int localHour, int code, boolean day, double temp) {
        return new Forecast.Hour(date.atTime(localHour, 0).atZone(zone).toEpochSecond(),
            code, day, temp, temp, 0, 0, 0, 0, 10, 15, 70, 0, 10000);
    }

    @Test public void weatherChangesAndMissingHoursUseActualTime() {
        Forecast f = new Forecast(zone, 0, List.of(hour(7, 3, true, 2), hour(8, 3, true, 3),
            hour(9, 0, true, 6), hour(11, 61, true, 4), hour(12, 0, false, 1)), List.of(), "");
        var periods = WeatherPeriods.of(f, date, zone, 450, 780);
        assertEquals(5, periods.size());
        assertEquals(450, periods.get(0).from());
        assertEquals(540, periods.get(0).until());
        assertEquals("+2°", periods.get(0).temperature());
        assertEquals(WeatherPeriods.Kind.SUN, periods.get(1).kind());
        assertEquals(WeatherPeriods.Kind.UNKNOWN, periods.get(2).kind());
        assertEquals(600, periods.get(2).from());
        assertEquals(WeatherPeriods.Kind.RAIN, periods.get(3).kind());
        assertEquals(WeatherPeriods.Kind.NIGHT, periods.get(4).kind());
        assertTrue(WeatherPeriods.of(f, date.plusDays(1), zone, 420, 1380).isEmpty());
    }
}

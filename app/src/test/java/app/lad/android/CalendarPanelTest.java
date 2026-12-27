package app.lad.android;

import java.time.LocalDate;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CalendarPanelTest {
    @Test public void rollingWeekAndMonthBoundaries() {
        for (LocalDate date = LocalDate.of(2023, 12, 26); date.isBefore(LocalDate.of(2026, 2, 1)); date = date.plusDays(1)) {
            LocalDate week = date.minusDays(1);
            assertEquals(date, CalendarPanel.first(date, week, false).plusDays(1));
            assertEquals(7, CalendarPanel.count(date, false));
            LocalDate first = CalendarPanel.first(date, week, true);
            int count = CalendarPanel.count(date, true);
            assertEquals(1, first.getDayOfWeek().getValue());
            assertEquals(0, count % 7);
            assertFalse(first.isAfter(date.withDayOfMonth(1)));
            assertFalse(first.plusDays(count - 1).isBefore(date.withDayOfMonth(date.lengthOfMonth())));
        }
    }

    @Test public void activeHoursClipOverlaps() {
        var early = new DayScheduleUi.Entry("", 420, 600, 0, false, "", null, null, null, false);
        var late = new DayScheduleUi.Entry("", 540, 780, 0, false, "", null, null, null, false);
        assertEquals(240, DayScheduleUi.occupiedMinutes(List.of(late, early), 480, 720));
    }
}

package app.lad.android;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DayScheduleUiTest {
    @Test public void occupiedTimeCountsOverlapsOnceAndClipsToTheDay() {
        assertEquals(0, DayScheduleUi.occupiedMinutes(List.of()));
        assertEquals(150, DayScheduleUi.occupiedMinutes(List.of(entry(600, 660), entry(480, 540),
            entry(510, 570), entry(525, 535))));
        assertEquals(40, DayScheduleUi.occupiedMinutes(List.of(entry(-30, 10), entry(1410, 1500))));
    }

    @Test public void activeRowFollowsExclusiveEndAndMostRecentStart() {
        var entries = List.of(entry(420, 480), entry(455, 470), entry(480, 510));
        assertEquals(-1, DayScheduleUi.activeIndex(entries, -1));
        assertEquals(-1, DayScheduleUi.activeIndex(entries, 419));
        assertEquals(0, DayScheduleUi.activeIndex(entries, 420));
        assertEquals(1, DayScheduleUi.activeIndex(entries, 455));
        assertEquals(0, DayScheduleUi.activeIndex(entries, 470));
        assertEquals(2, DayScheduleUi.activeIndex(entries, 480));
        assertEquals(-1, DayScheduleUi.activeIndex(entries, 510));
    }

    @Test public void upcomingIncludesOngoingAndFutureButDropsEventsAtTheirEnd() {
        var entries = List.of(entry(420, 480), entry(455, 510), entry(540, 600));
        LocalDate date = LocalDate.of(2026, 12, 10);
        ZonedDateTime now = date.atTime(8, 0).atZone(PowerSchedule.KYIV);
        assertEquals(entries, DayScheduleUi.upcoming(entries, date, now.minusMinutes(1)));
        assertEquals(entries.subList(1, 3), DayScheduleUi.upcoming(entries, date, now));
        assertEquals(List.of(entries.get(2)), DayScheduleUi.upcoming(entries, date, now.plusMinutes(30)));
        assertEquals(List.of(), DayScheduleUi.upcoming(entries, date, now.plusHours(2)));
        assertEquals(entries, DayScheduleUi.upcoming(entries, date.plusDays(1), now));
        assertEquals(List.of(), DayScheduleUi.upcoming(entries, date.minusDays(1), now));
    }

    private static DayScheduleUi.Entry entry(int start, int end) {
        return new DayScheduleUi.Entry("Подія", start, end, 0, false, "", null, null, null, false);
    }
}

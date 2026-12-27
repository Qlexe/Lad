package app.lad.android;

import org.junit.Test;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class PowerScheduleTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 7);

    @Test public void eventMarkersUseAllOverlappingStatesInFirstSeenOrder() {
        var day = new PowerSchedule.Day(DATE, "4.1", "01020" + "0".repeat(43), 100, "");
        var available = PowerSchedule.Status.AVAILABLE;
        var outage = PowerSchedule.Status.OUTAGE;
        var transition = PowerSchedule.Status.POSSIBLE_OUTAGE;
        assertEquals(List.of(available), PowerSchedule.statusesDuring(day, 0, 30));
        assertEquals(List.of(outage), PowerSchedule.statusesDuring(day, 30, 60));
        assertEquals(List.of(transition), PowerSchedule.statusesDuring(day, 90, 120));
        assertEquals(List.of(outage, available), PowerSchedule.statusesDuring(day, 59, 61));
        assertEquals(List.of(transition, available), PowerSchedule.statusesDuring(day, 119, 121));
        assertEquals(List.of(available, outage, transition), PowerSchedule.statusesDuring(day, 0, 1440));
        assertEquals(List.of(available), PowerSchedule.statusesDuring(day, 1439, 1440));
        assertTrue(PowerSchedule.statusesDuring(day, 60, 60).isEmpty());
        assertTrue(PowerSchedule.statusesDuring(null, 30, 60).isEmpty());
    }

    @Test public void outageLabelsShowOnlyThePartThatOverlapsTheRecord() {
        var day = new PowerSchedule.Day(DATE, "4.1", "0120" + "0".repeat(44), 100, "");
        assertEquals(List.of(
            new PowerSchedule.Range(55, 60, PowerSchedule.Status.OUTAGE),
            new PowerSchedule.Range(60, 78, PowerSchedule.Status.POSSIBLE_OUTAGE)),
            day.outagesDuring(55, 78));
        assertTrue(day.outagesDuring(0, 30).isEmpty());
        assertTrue(day.outagesDuring(90, 120).isEmpty());
    }

    @Test public void parsesBothFormatsAndAllSlots() throws IOException {
        for (boolean legacy : new boolean[]{false, true}) {
            var day = PoltavaOutageProvider.parse(table(legacy, 48), DATE, "4.1", 100);
            for (int i = 0; i < 48; i++) assertEquals(PowerSchedule.Status.values()[i / 16], day.at(i));
            assertEquals(3, day.ranges().size());
            assertEquals(480, day.minutes(PowerSchedule.Status.OUTAGE));
            assertEquals(new PowerSchedule.Range(480, 960, PowerSchedule.Status.OUTAGE), day.conflict(490, 520));
            assertNull(day.conflict(0, 480));
            assertNull(day.availableAfter(480, 30));
            assertEquals(1440, day.ranges().get(2).until());
        }
    }

    @Test public void rejectsIncompleteAndInvalidMarkup() {
        assertThrows(IOException.class, () -> PoltavaOutageProvider.parse(table(false, 47), DATE, "4.1", 100));
        assertThrows(IOException.class, () -> PoltavaOutageProvider.parse(table(false, 48).replace("gpv-s1", "unknown"), DATE, "4.1", 100));
        assertThrows(IOException.class, () -> PoltavaOutageProvider.parse("<html>Невідомий формат</html>", DATE, "4.1", 100));
        assertThrows(IOException.class, () -> PoltavaOutageProvider.parse(table(false, 48), DATE, "6.2", 100));
        assertThrows(PoltavaOutageProvider.Unpublished.class, () -> PoltavaOutageProvider.parse(" ", DATE, "4.1", 100));
    }

    @Test public void selectsDayWhenResponseContainsBothSchedules() throws IOException {
        String html = wrap("7 грудня 2026", table(false, 48))
            + wrap("8 грудня 2026", table(false, 48).replace("gpv-s1", "gpv-s2"));
        var tomorrow = PoltavaOutageProvider.parse(html, DATE.plusDays(1), "4.1", 100);
        assertEquals(960, tomorrow.minutes(PowerSchedule.Status.OUTAGE));
        assertEquals("8 грудня 2026 18:16", tomorrow.sourceUpdate());
        assertEquals(DATE.plusDays(2), tomorrow.time(1440).toLocalDate());
        assertEquals(Instant.parse("2026-12-07T22:00:00Z"), tomorrow.time(0).toInstant());
    }

    private static String wrap(String date, String table) {
        return "<div class='gpvinfodetail'><b>" + date + " року</b>" + table
            + "<div>Оновлено: " + date + " 18:16</div></div>";
    }

    private static String table(boolean legacy, int slots) {
        String clazz = legacy ? "turnoff-scheduleui-table" : "gpv-table";
        String row = legacy ? "<td class='" + clazz + "-queue'>4 черга</td><td class='" + clazz + "-subqueue'>1</td>"
            : "<td class='gpv-q'>4.1</td>";
        StringBuilder result = new StringBuilder("<table class='" + clazz + "'><tr>" + row);
        for (int i = 0; i < slots; i++) {
            result.append("<td class='").append(legacy ? "light_" : "gpv-s").append(i / 16 + 1).append("'></td>");
        }
        return result.append("</tr></table>").toString();
    }
}


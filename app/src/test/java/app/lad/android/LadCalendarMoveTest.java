package app.lad.android;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static app.lad.android.LadAssistant.object;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LadCalendarMoveTest {
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    @Test public void movePreservesDurationAcrossMidnightAndKeepsZone() throws Exception {
        var event = object("start", object("dateTime", "2026-12-10T22:30:00+02:00", "timeZone", KYIV.getId()),
            "end", object("dateTime", "2026-12-11T00:00:00+02:00"));
        var moved = LadCalendarMove.slot(event, KYIV)
            .movedTo(LocalDate.of(2026, 12, 12), LocalTime.of(23, 0)).patch();
        assertEquals("2026-12-12T23:00:00+02:00", moved.getJSONObject("start").getString("dateTime"));
        assertEquals("2026-12-13T00:30:00+02:00", moved.getJSONObject("end").getString("dateTime"));
        assertEquals(KYIV.getId(), moved.getJSONObject("end").getString("timeZone"));
    }

    @Test public void allDayMovePreservesExclusiveEndAcrossClockChange() throws Exception {
        var event = object("start", object("date", "2026-12-10"), "end", object("date", "2026-12-12"));
        var moved = LadCalendarMove.slot(event, KYIV)
            .movedTo(LocalDate.of(2027, 3, 27), LocalTime.NOON).patch();
        assertEquals("2027-03-27", moved.getJSONObject("start").getString("date"));
        assertEquals("2027-03-29", moved.getJSONObject("end").getString("date"));
    }

    @Test public void requiresWriteAccessAndExcludesRecurringOrLockedEvents() throws Exception {
        JSONObject event = object("id", "event", "organizer", object("self", true));
        assertTrue(LadCalendarMove.editable(event, "writer"));
        assertFalse(LadCalendarMove.editable(event, "reader"));
        assertFalse(LadCalendarMove.editable(event.put("recurringEventId", "series"), "owner"));
        event.remove("recurringEventId");
        assertFalse(LadCalendarMove.editable(event.put("locked", true), "owner"));
    }

    @Test public void overlapResultsExcludeTheMovedEventAndFreeOrCancelledEvents() throws Exception {
        var events = new JSONArray().put(object("id", "moving")).put(object("id", "busy"))
            .put(object("id", "free", "transparency", "transparent"))
            .put(object("id", "cancelled", "status", "cancelled"));
        assertEquals(Set.of("busy"), LadCalendarMove.conflicts(events, "moving"));
    }
}

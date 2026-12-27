package app.lad.android;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class GoogleSyncTest {
    @Test public void scheduleUsesLoadedFeedsFromSelectedCalendars() throws Exception {
        var primary = new JSONArray().put(new JSONObject().put("id", "personal-event"));
        var meetings = new JSONArray().put(new JSONObject().put("id", "saturday-event"))
            .put(new JSONObject().put("id", "sunday-event"));
        var extra = Map.of("meetings", meetings, "unselected", new JSONArray().put(new JSONObject()));

        var visible = GoogleSync.eventFeeds(Set.of("personal", "meetings", "pending"), "personal", primary, extra);

        assertEquals(Set.of("personal", "meetings"), visible.keySet());
        assertSame(primary, visible.get("personal"));
        assertSame(meetings, visible.get("meetings"));
        assertEquals(Set.of("meetings"),
            GoogleSync.eventFeeds(Set.of("meetings"), "personal", primary, extra).keySet());
    }

    @Test public void cacheRestoresAdditionalCalendarFeedsIncludingEmptyCalendars() throws Exception {
        var first = LocalDate.of(2026, 12, 26);
        var meetings = new JSONArray().put(new JSONObject().put("id", "saturday-event"))
            .put(new JSONObject().put("id", "sunday-event"));
        var snapshot = new GoogleSync.Snapshot(100, new JSONArray(), Map.of(), "",
            new JSONArray(), new JSONArray(), Map.of("meetings", meetings, "empty", new JSONArray()),
            "primary", "primary", first, first.plusDays(1));

        var restored = GoogleSync.Cache.decode(new JSONObject(GoogleSync.Cache.encode(snapshot).toString()),
            false, true);
        var visible = GoogleSync.eventFeeds(Set.of("personal", "meetings", "empty"),
            "personal", restored.events(), restored.extraEvents());

        assertEquals(first.plusDays(1), restored.to());
        assertEquals(3, visible.size());
        assertEquals("saturday-event", visible.get("meetings").getJSONObject(0).getString("id"));
        assertEquals("sunday-event", visible.get("meetings").getJSONObject(1).getString("id"));
        assertEquals(0, visible.get("empty").length());
    }

    @Test public void oldCacheStillRestoresPrimaryCalendar() throws Exception {
        var cache = new JSONObject().put("calendarEvents", new JSONArray().put(new JSONObject()));
        var restored = GoogleSync.Cache.decode(cache, false, true);

        assertEquals(1, restored.events().length());
        assertTrue(restored.extraEvents().isEmpty());
    }
}

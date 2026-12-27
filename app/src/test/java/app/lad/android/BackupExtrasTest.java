package app.lad.android;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class BackupExtrasTest {
    private static JSONObject base() throws Exception {
        return new JSONObject()
            .put("version", 1)
            .put("habits", new JSONArray())
            .put("journal", new JSONObject());
    }

    @Test public void legacyBackupWithoutExtrasIsValid() throws Exception {
        JSONObject parsed = LadData.parse(base().toString());
        assertFalse(parsed.has("goals"));
        assertFalse(parsed.has("dayPlans"));
    }

    @Test public void validExtrasPassValidation() throws Exception {
        JSONObject backup = base()
            .put("goals", new JSONArray().put(new JSONObject()
                .put("id", "g1").put("title", "Read more").put("due", "2026-12-31")))
            .put("goalItems", new JSONArray().put(new JSONObject()
                .put("id", "i1").put("goal_id", "g1").put("kind", "ACTION")
                .put("title", "Pick a book").put("due", "2026-12-26").put("done_date", "")))
            .put("dayPlans", new JSONArray().put(new JSONObject()
                .put("date", "2026-12-25").put("content", "[]")))
            .put("aiReports", new JSONArray().put(new JSONObject()
                .put("id", "r1").put("week_start", "2026-12-21").put("kind", "weekly").put("content", "{}")))
            .put("places", new JSONArray().put(new JSONObject()
                .put("id", "p1").put("habit_id", "h1").put("name", "Gym")
                .put("lat", 49.5883).put("lng", 34.5514).put("radius", 150.0)));
        JSONObject parsed = LadData.parse(backup.toString());
        assertEquals(1, parsed.getJSONArray("goals").length());
        assertEquals(1, parsed.getJSONArray("goalItems").length());
        assertEquals(1, parsed.getJSONArray("dayPlans").length());
        assertEquals(1, parsed.getJSONArray("aiReports").length());
        assertEquals(1, parsed.getJSONArray("places").length());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidGoalItemKind() throws Exception {
        JSONObject backup = base().put("goalItems", new JSONArray().put(new JSONObject()
            .put("id", "i1").put("goal_id", "g1").put("kind", "UNKNOWN").put("title", "Bad")));
        LadData.parse(backup.toString());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidGoalDueDate() throws Exception {
        JSONObject backup = base().put("goals", new JSONArray().put(new JSONObject()
            .put("id", "g1").put("title", "Bad date").put("due", "31-12-2026")));
        LadData.parse(backup.toString());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidDayPlanDate() throws Exception {
        JSONObject backup = base().put("dayPlans", new JSONArray().put(new JSONObject()
            .put("date", "not-a-date").put("content", "[]")));
        LadData.parse(backup.toString());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsOutOfRangePlaceCoordinates() throws Exception {
        JSONObject backup = base().put("places", new JSONArray().put(new JSONObject()
            .put("id", "p1").put("habit_id", "h1").put("name", "Mars")
            .put("lat", 120.0).put("lng", 34.0).put("radius", 100.0)));
        LadData.parse(backup.toString());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonPositivePlaceRadius() throws Exception {
        JSONObject backup = base().put("places", new JSONArray().put(new JSONObject()
            .put("id", "p1").put("habit_id", "h1").put("name", "Zero")
            .put("lat", 49.0).put("lng", 34.0).put("radius", 0.0)));
        LadData.parse(backup.toString());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsEmptyReportId() throws Exception {
        JSONObject backup = base().put("aiReports", new JSONArray().put(new JSONObject()
            .put("id", "").put("week_start", "2026-12-21").put("kind", "weekly").put("content", "{}")));
        LadData.parse(backup.toString());
    }

    @Test public void scheduleBlocksParsesJsonArrayDirectly() throws Exception {
        JSONArray array = new JSONArray()
            .put(new JSONObject().put("start", "10:00").put("end", "11:00").put("title", "Focus"))
            .put(new JSONObject().put("start", "08:30").put("end", "09:00").put("title", "Walk"));
        List<LadSchedule.Block> blocks = LadSchedule.blocks(array);
        assertEquals(2, blocks.size());
        assertEquals("Walk", blocks.get(0).title);
        assertEquals("Focus", blocks.get(1).title);
    }
}

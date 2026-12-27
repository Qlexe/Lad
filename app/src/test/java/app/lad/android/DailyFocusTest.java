package app.lad.android;

import app.lad.android.weather.Forecast;
import org.json.*;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class DailyFocusTest {
    private final LocalDate date = LocalDate.of(2026, 12, 23);
    private final FocusRank.Weather dry = (key, start, end) -> 0;

    @Test public void restoredIntervalsExcludeBreaksAndKeepPausedRemainder() {
        assertEquals(25_000, FocusCycle.elapsed(false, 90_000, 0, 0, 1, 91_000, 0, 25_000));
        assertEquals(35_000, FocusCycle.elapsed(false, 90_000, 0, 0, 2, 105_000, 0, 25_000));
        assertEquals(35_000, FocusCycle.elapsed(false, 900_000, 0, 0, 2, 0, 15_000, 25_000));
        assertEquals(50_000, FocusCycle.elapsed(false, 900_000, 0, 0, 2, 105_000, 0, 25_000));
    }

    @Test public void restoredStopwatchCountsOnlyRunningTime() {
        assertEquals(8_000, FocusCycle.elapsed(true, 10_000, 5_000, 3_000, 0, 0, 0, 0));
        assertEquals(8_000, FocusCycle.elapsed(true, 20_000, 0, 8_000, 0, 0, 0, 0));
    }

    private FocusRank.Item item(String key, int minutes) {
        return new FocusRank.Item(key, date, 0, minutes, false, false, false, 0, false);
    }

    private FocusRank.Context at(int minute, FocusRank.Slot... slots) {
        return new FocusRank.Context(date, minute, 500, Arrays.asList(slots), null);
    }

    @Test public void exactlyFitsAndHalfOpenCalendar() {
        var event = new FocusRank.Slot("", 600, 630);
        var items = List.of(item("fits", 15), item("long", 16));
        var result = FocusRank.rank(at(585, event), items, dry, true);
        assertEquals(1, result.size());
        assertEquals("fits", result.get(0).key());
        assertTrue(result.get(0).reason().contains("10:00"));
        assertTrue(FocusRank.rank(at(600, event), items, dry, true).isEmpty());
        assertEquals(2, FocusRank.rank(at(630, event), items, dry, true).size());
        assertTrue(FocusRank.rank(at(1430), items, dry, true).isEmpty());
    }

    @Test public void scheduledItemDoesNotBlockItselfOrStartEarly() {
        var slot = new FocusRank.Slot("a", 700, 725);
        var items = List.of(item("a", 25), item("b", 10));
        assertEquals("b", FocusRank.rank(at(680, slot), items, dry, true).get(0).key());
        var picks = FocusRank.rank(at(710, slot), items, dry, true);
        assertEquals(1, picks.size());
        assertEquals("a", picks.get(0).key());
        assertTrue(FocusRank.rank(at(710, slot, new FocusRank.Slot("", 700, 715)), items, dry, true).isEmpty());
    }

    @Test public void fullDayShortlistIsIndependentOfImmediateGap() {
        var items = List.of(item("ordinary", 15),
            new FocusRank.Item("priority", date, 2, 15, false, false, false, 0, false),
            new FocusRank.Item("overdue", date.minusDays(2), 1, 30, false, false, false, 0, false));
        var context = at(500, new FocusRank.Slot("", 495, 520));
        assertTrue(FocusRank.rank(context, items, dry, true).isEmpty());
        var ranked = FocusRank.rank(context, items, dry, false);
        assertEquals("priority", ranked.get(0).key());
        assertEquals("overdue", ranked.get(1).key());
    }

    @Test public void filterDoneBlockedSnoozedAndFuture() {
        var items = List.of(new FocusRank.Item("done", date, 2, 5, false, true, false, 0, true),
            new FocusRank.Item("later", date, 2, 5, false, false, false, 501, true),
            new FocusRank.Item("blocked", date, 2, 5, false, false, true, 0, true),
            new FocusRank.Item("future", date.plusDays(1), 2, 5, false, false, false, 0, false),
            new FocusRank.Item("ready", null, 0, 5, false, false, false, 500, false));
        var result = FocusRank.rank(at(420), items, dry, true);
        assertEquals(1, result.size());
        assertEquals("ready", result.get(0).key());
    }

    @Test public void minimumBoostOnlyAppliesToNow() {
        var items = List.of(item("a", 10), new FocusRank.Item("z", date, 0, 10, false, false, false, 0, true));
        assertEquals("z", FocusRank.rank(at(600), items, dry, true).get(0).key());
        assertEquals("a", FocusRank.rank(at(600), items, dry, false).get(0).key());
    }

    @Test public void laterOutageOverridesPossibleOneAndMissingPowerIsNeutral() {
        var power = new PowerSchedule.Day(date, "", "021" + "0".repeat(45), 0, "");
        var items = List.of(new FocusRank.Item("pc", date, 2, 55, true, false, false, 0, false));
        var day = new FocusRank.Context(date, 15, 0, List.of(), power);
        assertTrue(FocusRank.rank(day, items, dry, true).isEmpty());
        assertEquals(1, FocusRank.rank(at(15), items, dry, true).size());
        assertEquals(1, FocusRank.rank(new FocusRank.Context(date, 90, 0, List.of(), power), items, dry, true).size());
    }

    @Test public void onlyWeatherDependentTasksReactToSevereConditions() {
        var storm = new Forecast.Hour(0, 95, true, 5, 5, 90, 1, 1, 0, 20, 25, 70, 1, 9999);
        var forecast = new Forecast(ZoneOffset.UTC, 0, List.of(storm), List.of(), "");
        assertEquals(0, forecast.risk(Forecast.Mode.INDOOR, 0, 300));
        assertEquals(0, forecast.risk(Forecast.Mode.OUTDOOR, 0, 3601));
        assertEquals(10, forecast.risk(Forecast.Mode.OUTDOOR, 0, 300));
        var result = FocusRank.rank(at(600), List.of(item("outside", 10), item("home", 15)),
            (key, start, end) -> key.equals("outside") ? 10 : 0, true);
        assertEquals(1, result.size());
        assertEquals("home", result.get(0).key());
    }

    @Test public void dependencyMustBeCompleteInSameList() throws Exception {
        JSONObject task = new JSONObject().put("dependsOn", new JSONArray().put("a"));
        var source = new ScheduleLinks.Source("home", "b", task);
        assertTrue(FocusDay.blocked(source, Set.of(new ScheduleLinks.Source("work", "a", null).key())));
        assertFalse(FocusDay.blocked(source, Set.of(new ScheduleLinks.Source("home", "a", null).key())));
    }

    @Test public void planRoundTripsAndDeduplicatesByReference() {
        var a = new FocusStore.Mark("a", "Ціль", true);
        var b = new FocusStore.Mark("b", "Ціль", false);
        var plan = new FocusStore.Plan(List.of(a, b, a));
        var saved = FocusStore.Plan.parse(plan.encode());
        assertEquals(2, saved.items().size());
        assertEquals(1, saved.count());
        assertFalse(saved.complete());
        assertFalse(FocusStore.Plan.parse("bad").complete());
        assertTrue(FocusStore.Plan.parse(new FocusStore.Plan(List.of(a)).encode()).complete());
        assertEquals(3, FocusStore.Plan.parse("[[\"a\"],[\"b\"],[\"c\"],[\"d\"]]").items().size());
    }

    @Test public void habitAndGoogleCompletionAreReadFromOriginals() throws Exception {
        JSONObject habit = new JSONObject().put("checks", new JSONObject()).put("id", "1").put("name", "test");
        var work = new FocusDay.Work(new ScheduleLinks.Source(null, "1", habit), null);
        var task = new FocusDay.Work(new ScheduleLinks.Source("list", "1", new JSONObject().put("status", "completed")), null);
        assertNotEquals(task.key(), work.key());
        assertTrue(task.mark(date).done());
        assertFalse(work.mark(date).done());
        HabitPlan.setBinary(habit, date, true, "");
        assertTrue(work.mark(date).done());
        assertFalse(work.mark(date.plusDays(1)).done());
    }
}

package app.lad.android;

import java.time.LocalDate;
import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import app.lad.android.PlanRules.Span;
import app.lad.android.FocusRank.Item;
import app.lad.android.AdaptivePlan.Job;

public class AdaptivePlanTest {
    final LocalDate date = LocalDate.of(2026, 12, 23);
    final DayBalance light = new DayBalance(0, 0, 0, 0, 0, -1, true);

    AdaptivePlan engine(int end, DayBalance state, JSONArray plan) {
        return new AdaptivePlan(new FocusRank.Context(date, 480, 1000, List.of(), null),
            (key, from, until) -> 0, state, 420, end, plan);
    }

    Item item(String id, int minutes, int priority) {
        return new Item(id, date, priority, minutes, false, false, false, 0, false);
    }

    @Test public void selfReportIsOptionalAndRoundTrips() {
        assertEquals(DayBalance.NONE, DayBalance.parse("[]"));
        assertEquals(DayBalance.NONE, DayBalance.parse("[7,2,3,4,5,200,true]"));
        var value = new DayBalance(1, 2, 3, 0, 4, 390, true);
        assertEquals(value, DayBalance.parse(value.encode()));
        assertEquals(-1, DayBalance.sleepMinutes(""));
        assertEquals(450, DayBalance.sleepMinutes("7:30"));
        assertEquals(0, DayBalance.sleepMinutes("0"));
        assertEquals(1440, DayBalance.sleepMinutes("24:00"));
        for (String bad : List.of("24:01","05:60","-2","3:5","9a")) assertEquals(-2, DayBalance.sleepMinutes(bad));
    }

    @Test public void eachLowRatingAndShortSleepFavorShortActivities() {
        assertEquals(0, DayBalance.NONE.adjustment(10));
        for (int i = 0; i < 6; i++) {
            int[] v = {0, 0, 0, 0, 0, -1};
            v[i] = i == 5 ? 300 : 1;
            var state = new DayBalance(v[0],v[1],v[2],v[3],v[4],v[5],false);
            assertTrue(state.adjustment(10) > state.adjustment(50));
            assertTrue(state.rest() > DayBalance.NONE.rest());
        }
        assertEquals(15, light.rest());
    }

    @Test public void gapsMergeDuplicatesOverlapsTouchingAndCrossMidnight() {
        var busy = List.of(new Span(855, 900), new Span(480, 600), new Span(410, 490),
            new Span(480, 600), new Span(600, 630), new Span(880, 1480));
        assertEquals(List.of(new Span(630,855)), PlanRules.gaps(450, 1000, busy));
        assertTrue(PlanRules.gaps(1300,1200,busy).isEmpty());
    }

    @Test public void eachBudgetHonorsTimeAndAvoidsOversizedItems() {
        var engine = engine(600, DayBalance.NONE, new JSONArray());
        for (int size : new int[]{5,10,15,30,60}) {
            var windows = engine.windows(size, List.of(new Span(480+size,600)),
                List.of(item("too long", size + 1, 2), item("fits", size, 0)));
            assertEquals(1, windows.size());
            assertEquals("fits", windows.get(0).item().key());
            assertTrue(engine.windows(size, List.of(new Span(479+size,600)), List.of()).isEmpty());
        }
    }

    @Test public void blockedWorkAndMissingCandidatesLeaveRestWindow() {
        var blocked = new Item("waiting", date, 2, 5, false, false, true, 0, false);
        var engine = engine(550, DayBalance.NONE, new JSONArray());
        var windows = engine.windows(0, List.of(new Span(495,525)), List.of(blocked));
        assertEquals(2, windows.size());
        assertNull(windows.get(0).item());
        assertEquals(new Span(525,550), windows.get(1).free());
    }

    @Test public void movesMissedTaskPreservingOriginIdAndUnrelatedMetadata() throws Exception {
        var plan = new JSONArray().put(PlanRules.item("a",300,330,"Робота",false,false,false,true)
            .put("origin","source").put("extra", 8))
            .put(PlanRules.item("b",500,520,"Зустріч",false,true,false,false))
            .put(PlanRules.item("c",350,400,"Готово",false,false,true,false));
        var before = plan.toString();
        var job = new Job(item("source",30,2),"Робота",LadSchedule.blocks(before).get(0));
        var result = engine(650,DayBalance.NONE,plan).preview(List.of(job), List.of(new Span(495,525)));
        assertEquals(before,plan.toString());
        var next = new JSONArray(result.content());
        assertEquals("08:45",next.getJSONObject(0).getString("start"));
        assertEquals("source",next.getJSONObject(0).getString("origin"));
        assertEquals(8,next.getJSONObject(0).getInt("extra"));
        assertEquals("a",next.getJSONObject(0).getString("id"));
        assertEquals(plan.getJSONObject(1).toString(),next.getJSONObject(1).toString());
        assertEquals(plan.getJSONObject(2).toString(),next.getJSONObject(2).toString());
    }

    @Test public void prioritizesAndRestsWithoutMovingMeetings() {
        var engine = engine(600,light,new JSONArray());
        var jobs = List.of(new Job(item("low",15,0),"low",null),new Job(item("high",30,2),"high",null));
        var proposal = engine.preview(jobs,List.of(new Span(480,515)));
        assertEquals("high",proposal.moves().get(0).title());
        assertEquals(new Span(515,545),proposal.moves().get(0).after());
        assertEquals(new Span(560,575),proposal.moves().get(1).after());
        assertEquals(proposal,engine.preview(jobs,List.of(new Span(480,515))));
    }

    @Test public void unscheduledOriginalCannotBeOverwrittenByAnotherPlacement() {
        var plan = new JSONArray().put(PlanRules.item("a",500,590,"long",false,false,false,false));
        var job = new Job(item("a",90,0),"long",LadSchedule.blocks(plan.toString()).get(0));
        var proposal = engine(560,DayBalance.NONE,plan).preview(
            List.of(new Job(item("urgent",25,2),"urgent",null), job), List.of());
        assertEquals(plan.toString(),proposal.content());
        assertEquals(2,proposal.skipped().size());
        assertTrue(proposal.moves().isEmpty());
    }

    @Test public void checksWholePowerIntervalThenWaitsForDryWeather() {
        var power = new PowerSchedule.Day(date,"", "0".repeat(17)+"12"+"0".repeat(29),0,"");
        var context = new FocusRank.Context(date,480,1000,List.of(),power);
        var engine = new AdaptivePlan(context,(key,from,until) -> from < 600 ? 9 : 0,
            DayBalance.NONE,480,700,new JSONArray());
        var task = new Item("a",date,2,40,true,false,false,0,false);
        var preview = engine.preview(List.of(new Job(task,"a",null)),List.of());
        assertEquals(new Span(600,640),preview.moves().get(0).after());
        assertNull(engine.windows(60,List.of(),List.of(task)).get(0).item());
    }

    @Test public void undoRequiresExactDayAndUneditedPlan() {
        var value = new AdaptivePlan.Undo(date.toString(),null,"[1]");
        var saved = AdaptivePlan.Undo.parse(value.encode());
        assertEquals(value,saved);
        assertTrue(saved.matches(date.toString(),"[1]"));
        assertFalse(saved.matches(date.toString(),"[2]"));
        assertFalse(saved.matches(date.plusDays(1).toString(),"[1]"));
        assertNull(AdaptivePlan.Undo.parse("bad"));
    }
}

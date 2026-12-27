package app.lad.android;

import org.json.*;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class GoalTest {
    private final LocalDate today = LocalDate.of(2026, 12, 25);

    private GoalModel.Goal goal(String id, boolean archived, LocalDate due) {
        return goal(id, "Навчання", archived, due);
    }

    private GoalModel.Goal goal(String id, String category, boolean archived, LocalDate due) {
        return new GoalModel.Goal(id, "Англійська B2", "Для роботи", category, due, 2, archived, 1000L, 1000L);
    }

    private GoalModel.Item stage(String id, String goalId, boolean done) {
        return new GoalModel.Item(id, goalId, "", GoalModel.Kind.STAGE, "Етап " + id, "", null, 0, false, done, null, 1L);
    }

    private GoalModel.Item task(String id, String goalId, String parent, String ref) {
        return new GoalModel.Item(id, goalId, parent, GoalModel.Kind.TASK, "Справа " + id, ref, null, 0, false, false, null, 1L);
    }

    private GoalModel.Item habit(String id, String goalId, String parent, String ref) {
        return new GoalModel.Item(id, goalId, parent, GoalModel.Kind.HABIT, "Звичка " + id, ref, null, 0, false, false, null, 1L);
    }

    private GoalModel.Item action(String id, String goalId, String parent, boolean daily, boolean done, LocalDate doneDate, LocalDate due) {
        return new GoalModel.Item(id, goalId, parent, GoalModel.Kind.ACTION, "Дія " + id, "", due, 0, daily, done, doneDate, 1L);
    }

    @Test public void refRoundTripAndRejectsMalformed() {
        String tRef = GoalModel.taskRef("list1", "t42");
        GoalModel.Ref t = GoalModel.parseRef(tRef);
        assertNotNull(t);
        assertFalse(t.habit());
        assertEquals("list1", t.list());
        assertEquals("t42", t.id());

        String hRef = GoalModel.habitRef("h7");
        GoalModel.Ref h = GoalModel.parseRef(hRef);
        assertNotNull(h);
        assertTrue(h.habit());
        assertEquals("h7", h.id());

        assertNull(GoalModel.parseRef(""));
        assertNull(GoalModel.parseRef("not-json"));
        assertNull(GoalModel.parseRef("[\"task\",\"\",\"id\"]"));
        assertNull(GoalModel.parseRef("[\"other\",\"l\",\"id\"]"));
    }

    @Test public void dueLabelsReflectStatusAndUrgency() {
        assertEquals("", GoalModel.dueLabel(null, today, false));
        assertTrue(GoalModel.dueLabel(today.minusDays(2), today, false).startsWith("Прострочено"));
        assertEquals("Сьогодні", GoalModel.dueLabel(today, today, false));
        assertEquals("Завтра", GoalModel.dueLabel(today.plusDays(1), today, false));
        assertEquals("Через 5 дн.", GoalModel.dueLabel(today.plusDays(5), today, false));
        assertEquals("до 2027-02-01", GoalModel.dueLabel(LocalDate.of(2027, 2, 1), today, false));
        assertTrue(GoalModel.dueLabel(today.minusDays(3), today, true).startsWith("до "));
    }

    @Test public void habitStateUsesRealScheduledNonSkippedDays() throws Exception {
        JSONObject h = new JSONObject("{start:'2026-12-20',checks:{'2026-12-20':true,'2026-12-21':{skip:true,done:false},'2026-12-22':true,'2026-12-23':false,'2026-12-25':true}}");
        GoalModel.LinkState st = GoalModel.habitState(h, today, LocalDate.of(2026, 12, 20));
        assertTrue(st.found());
        assertTrue(st.done());
        // Days Dec 20..25 = 6 days, minus 1 skipped (Dec 21) = 5 planned, 3 done (20, 22, 25).
        assertEquals(0.6, st.ratio(), 1e-6);
        assertTrue(st.label().contains("3 / 5"));

        JSONObject future = new JSONObject("{start:'2026-12-28',checks:{}}");
        GoalModel.LinkState fut = GoalModel.habitState(future, today, LocalDate.of(2026, 12, 20));
        assertTrue(fut.found());
        assertTrue(fut.ratio() < 0);

        JSONObject archived = new JSONObject("{archived:true,start:'2026-12-01',checks:{}}");
        assertFalse(GoalModel.habitState(archived, today, null).found());
    }

    @Test public void goalAndStageProgressExcludeMissingLinksAndRespectDailyReset() {
        String r1 = GoalModel.taskRef("l", "1");
        String r2 = GoalModel.taskRef("l", "2");
        String rh = GoalModel.habitRef("h1");
        List<GoalModel.Item> items = List.of(
            stage("s1", "g", false),
            task("t1", "g", "s1", r1),
            task("t2", "g", "s1", r2), // missing offline
            habit("hb", "g", "s1", rh),
            action("a1", "g", "", true, false, today.minusDays(1), null), // stale daily => undone
            action("a2", "g", "", true, false, today, null) // done today
        );
        Map<String, GoalModel.LinkState> states = Map.of(
            r1, new GoalModel.LinkState(true, true, 1.0, "Виконано"),
            rh, new GoalModel.LinkState(true, false, 0.5, "1 / 2")
        );
        GoalModel.Progress sp = GoalModel.stageProgress(items.get(0), items, states, today);
        assertEquals(2, sp.total());
        assertEquals(1, sp.done());
        assertEquals(1, sp.missing());
        assertEquals(75, sp.percent());
        assertFalse(sp.complete());

        GoalModel.Progress gp = GoalModel.goalProgress(items, states, today);
        assertEquals(3, gp.total()); // stage s1 + a1 + a2
        assertEquals(1, gp.missing());
        // (0.75 + 0.0 + 1.0) / 3 = 0.5833 -> 58%
        assertEquals(58, gp.percent());
    }

    @Test public void emptyStageUsesManualFlagAndEmptyGoalIsZero() {
        GoalModel.Progress empty = GoalModel.goalProgress(List.of(), Map.of(), today);
        assertEquals(0, empty.total());
        assertEquals(0, empty.percent());
        assertFalse(empty.complete());

        List<GoalModel.Item> manual = List.of(stage("s1", "g", true));
        GoalModel.Progress p = GoalModel.goalProgress(manual, Map.of(), today);
        assertEquals(100, p.percent());
        assertTrue(p.complete());
    }

    @Test public void todayActionsFilterActiveGoalsAndSortUndoneFirst() {
        List<GoalModel.Goal> goals = List.of(
            goal("g1", false, null),
            goal("g2", true, null)
        );
        List<GoalModel.Item> items = List.of(
            action("doneDaily", "g1", "", true, false, today, null),
            action("todoDaily", "g1", "", true, false, today.minusDays(1), null),
            action("dueToday", "g1", "", false, false, null, today),
            action("future", "g1", "", false, false, null, today.plusDays(3)),
            action("doneOnce", "g1", "", false, true, null, today),
            action("archivedDaily", "g2", "", true, false, null, null)
        );
        List<GoalModel.Item> out = GoalModel.todayActions(goals, items, today);
        assertEquals(3, out.size());
        assertEquals("todoDaily", out.get(0).id());
        assertEquals("dueToday", out.get(1).id());
        assertEquals("doneDaily", out.get(2).id());
    }

    @Test public void parsePlanValidatesClampsDeduplicatesAndHandlesFences() {
        String raw = "```json\n"
            + "{\"stages\":["
            + "{\"title\":\"Етап 1\",\"due\":\"2027-05-01\",\"items\":["
            + "{\"kind\":\"task\",\"title\":\"Купити підручник\",\"date\":\"2026-12-01\"},"
            + "{\"kind\":\"habit\",\"title\":\"Слова\",\"frequency\":\"weekdays\"},"
            + "{\"kind\":\"habit\",\"title\":\"Слова\",\"frequency\":\"daily\"},"
            + "{\"kind\":\"action\",\"title\":\"10 хв аудіо\",\"daily\":true}"
            + "]}"
            + "]}\n```";
        LocalDate goalDue = LocalDate.of(2027, 1, 31);
        List<GoalModel.PlanStage> stages = GoalModel.parsePlan(raw, today, goalDue, true);
        assertEquals(1, stages.size());
        assertEquals(goalDue, stages.get(0).due());
        assertEquals(3, stages.get(0).items().size());
        assertEquals(today, stages.get(0).items().get(0).date());
        assertTrue(stages.get(0).items().get(1).weekdays());
        assertTrue(stages.get(0).items().get(2).daily());

        // Without Google Tasks, task falls back to local action.
        List<GoalModel.PlanStage> offline = GoalModel.parsePlan(raw, today, goalDue, false);
        assertEquals("action", offline.get(0).items().get(0).kind());
    }

    @Test public void parsePlanRejectsInvalidPayload() {
        for (String bad : List.of("", "[]", "{\"stages\":[]}", "{\"stages\":[{\"title\":\"S\",\"items\":[{\"kind\":\"event\",\"title\":\"X\"}]}]}")) {
            try {
                GoalModel.parsePlan(bad, today, null, true);
                fail("Expected rejection for: " + bad);
            } catch (IllegalArgumentException expected) {}
        }
    }

    @Test public void decomposePayloadIsScopedToGoalOnly() {
        JSONObject payload = GoalModel.decomposePayload(goal("g", "Навчання", false, LocalDate.of(2027, 3, 1)), today, true);
        String text = payload.toString();
        assertTrue(text.contains("Англійська B2"));
        assertTrue(text.contains("Навчання"));
        assertTrue(text.contains("2027-03-01"));
        assertFalse(text.contains("journal"));
        assertFalse(text.contains("digitalBalance"));
    }

    @Test public void filterByCategoryMatchesCaseInsensitively() {
        List<GoalModel.Goal> list = List.of(
            goal("g1", "Навчання", false, null),
            goal("g2", "Здоров’я", false, null),
            goal("g3", "", false, null)
        );
        assertEquals(3, GoalModel.filterByCategory(list, "").size());
        assertEquals(1, GoalModel.filterByCategory(list, "навчання").size());
        assertEquals("g1", GoalModel.filterByCategory(list, "навчання").get(0).id());
        assertTrue(GoalModel.filterByCategory(list, "Фінанси").isEmpty());
    }
}

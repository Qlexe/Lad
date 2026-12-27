package app.lad.android;

import org.json.JSONArray;
import org.junit.Test;
import java.time.LocalDate;
import java.util.List;
import static org.junit.Assert.*;

public class PlanRulesTest {
    private static final PowerSchedule.Day POWER = new PowerSchedule.Day(LocalDate.of(2026, 12, 14),
        "1.1", "0".repeat(18) + "11" + "0".repeat(28), 0, "");

    private JSONArray plan() {
        return new JSONArray()
            .put(PlanRules.item("a", 480, 510, "Сніданок", false, false, true, false))
            .put(PlanRules.item("b", 540, 600, "Робота", true, false, false, false))
            .put(PlanRules.item("c", 600, 630, "Зустріч", false, true, false, false))
            .put(PlanRules.item("d", 780, 840, "Обід", false, false, false, false));
    }

    @Test public void replacesOnlyFlexibleMorningAndPreservesId() {
        var rules = new PlanRules(plan(), 480, 720, List.of());
        var result = rules.merge("[{\"title\":\"Робота\",\"start\":\"10:30\",\"end\":\"11:30\"}]", POWER);
        var blocks = LadSchedule.blocks(result.toString());
        assertEquals(4, blocks.size());
        assertTrue(blocks.get(0).done);
        assertTrue(blocks.get(1).pinned);
        assertEquals("b", blocks.get(2).id);
        assertTrue(blocks.get(2).needsPower);
        assertEquals("d", blocks.get(3).id);
    }

    @Test public void invalidOrOverlappingChangesRejected() {
        var rules = new PlanRules(plan(), 480, 720, List.of(new PlanRules.Span(645, 680)));
        for (String span : List.of("07:59 08:00", "08:00 08:15", "10:00 10:15", "10:45 11:00",
                "11:30 12:01", "11:59 11:00", "25:00 25:15")) {
            String[] times = span.split(" ");
            String answer = "[{\"title\":\"Справа\",\"start\":\"" + times[0] + "\",\"end\":\"" + times[1] + "\"}]";
            try { rules.merge(answer, null); fail(span); }
            catch (IllegalArgumentException expected) { assertFalse(expected.getMessage().isEmpty()); }
        }
    }

    @Test public void currentAndPastTasksStayFixed() {
        var rules = new PlanRules(plan(), 550, 720, List.of());
        assertEquals(4, rules.fixed.length());
    }

    @Test public void adaptationAvoidsCalendarAndLeavesOriginalUntouched() {
        var original = plan();
        var next = PlanRules.adapt(original, 480, 720, List.of(new PlanRules.Span(630, 645)), POWER);
        assertNotNull(next);
        assertEquals(645, LadSchedule.blocks(next.toString()).get(2).from());
        assertEquals(540, LadSchedule.blocks(original.toString()).get(1).from());
        assertTrue(PlanAlerts.conflicts(next.toString(), POWER, 0).isEmpty());
        assertNull(PlanRules.adapt(original, 480, 620, List.of(), POWER));
    }

    @Test public void alertsSkipMissingPowerCompletedAndPast() {
        var p = plan().put(PlanRules.item("e", 540, 555, "Готово", true, false, true, true)).toString();
        assertTrue(PlanAlerts.conflicts(p, null, 0).isEmpty());
        assertEquals(1, PlanAlerts.conflicts(p, POWER, 0).size());
        assertTrue(PlanAlerts.conflicts(p, POWER, 600).isEmpty());
    }
}

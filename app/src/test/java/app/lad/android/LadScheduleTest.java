package app.lad.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class LadScheduleTest {
    @Test public void readsLegacyAndAnnotatedBlocks() {
        var blocks = LadSchedule.blocks(" ```json\n["
            + "{\"start\":\"16:30\",\"end\":\"17:00\",\"title\":\"Робоче місце\",\"needsPower\":true},"
            + "{\"start\":\"07:00\",\"end\":\"07:30\",\"title\":\"Зарядка\"},"
            + "{\"start\":\"10:00\",\"end\":\"11:00\",\"title\":\"Читання\",\"done\":true}"
            + "]\n```");
        assertEquals(3, blocks.size());
        assertEquals(1, blocks.get(0).index);
        assertFalse(blocks.get(0).needsPower);
        assertFalse(blocks.get(0).done);
        assertTrue(blocks.get(1).done);
        assertTrue(blocks.get(2).needsPower);
    }
}

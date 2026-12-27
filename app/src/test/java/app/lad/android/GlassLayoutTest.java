package app.lad.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class GlassLayoutTest {
    @Test public void defaultDockHasFourDestinationsAndOverflow() {
        assertArrayEquals(new int[]{0,1,6,3,-1}, GlassLayout.dock(GlassLayout.DEFAULTS));
    }

    @Test public void customizedOrderIsNotRewritten() {
        int[] order = {7,8,2,9,0,6,1};
        assertArrayEquals(new int[]{7,8,2,9,-1}, GlassLayout.dock(order));
        assertArrayEquals(new int[]{7,8,2,9,0,6,1}, order);
    }

    @Test public void noOverflowWhenFiveVisible() {
        int[] tabs = {0,1,2,6,7};
        assertArrayEquals(tabs, GlassLayout.dock(tabs));
    }

    @Test public void missingRatingsDoNotHideSchedule() {
        assertFalse(GlassLayout.calm(0, DayBalance.NONE));
        assertTrue(GlassLayout.calm(0, new DayBalance(0,0,2,0,0,-1,false)));
        assertTrue(GlassLayout.calm(0, new DayBalance(0,1,4,0,0,-1,false)));
        assertTrue(GlassLayout.calm(0, new DayBalance(0,4,4,0,0,-1,true)));
    }

    @Test public void manualControlsOverrideAutomaticMode() {
        assertTrue(GlassLayout.calm(1, DayBalance.NONE));
        assertFalse(GlassLayout.calm(2, new DayBalance(0,1,1,0,0,-1,true)));
    }

    @Test public void nightWinsOverRainAndDayHasDistinctPhases() {
        assertEquals(0, GlassLayout.sky(22, true));
        assertEquals(0, GlassLayout.sky(5, false));
        assertEquals(1, GlassLayout.sky(6, false));
        assertEquals(2, GlassLayout.sky(10, false));
        assertEquals(3, GlassLayout.sky(17, false));
        assertEquals(4, GlassLayout.sky(12, true));
    }
}

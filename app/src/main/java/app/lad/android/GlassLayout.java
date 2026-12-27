package app.lad.android;

import java.util.Arrays;

/** Navigation order and density choices shared by the shell and Today. */
final class GlassLayout {
    static final int MORE = -1;
    static final int[] DEFAULTS = {0, 1, 6, 3, 2, 9, 8, 5, 7};

    static int[] dock(int[] visible) {
        if (visible.length <= 5) return visible;
        int[] result = Arrays.copyOf(visible, 5);
        result[4] = MORE;
        return result;
    }

    static boolean calm(int mode, DayBalance day) {
        if (mode != 0) return mode == 1;
        return day.light() || low(day.mental()) || low(day.physical());
    }

    private static boolean low(int value) { return value > 0 && value <= 2; }

    static int sky(int hour, boolean wet) {
        if (hour < 6 || hour >= 22) return 0;
        if (wet) return 4;
        if (hour < 10) return 1;
        return hour < 17 ? 2 : 3;
    }
}

package app.lad.android;

import android.content.Context;
import android.content.SharedPreferences;

final class FocusCycle {
    static final String ROUNDS = "focusCycleRounds";
    static final String BREAK = "focusBreakMinutes";
    static final String PHASE = "focusCyclePhase";
    static final String DURATION_OVERRIDE = "focusDurationOverride";

    private FocusCycle() {}

    static long duration(SharedPreferences prefs, int phase) {
        if (phase % 2 != 0) return prefs.getInt(BREAK, 5) * 60_000L;
        return prefs.getLong(DURATION_OVERRIDE, prefs.getInt("focusMinutes", 25) * 60_000L);
    }

    static long elapsed(boolean up, long now, long start, long accumulated, int phase,
                        long deadline, long paused, long workDuration) {
        if (up) return accumulated + (start > 0 ? Math.max(0, now - start) : 0);
        long remaining = deadline > 0 ? Math.max(0, deadline - now) : paused;
        return (phase + 1L) / 2 * workDuration
            + (phase % 2 == 0 ? Math.max(0, workDuration - remaining) : 0);
    }

    static String phaseLabel(SharedPreferences prefs) {
        int phase = prefs.getInt(PHASE, 0);
        int rounds = prefs.getInt(ROUNDS, 0);
        return (phase % 2 == 0 ? "Фокус" : "Перерва") + " · " + (phase / 2 + 1) + "/" + rounds;
    }

    static void advance(Context context, SharedPreferences prefs) {
        int rounds = prefs.getInt(ROUNDS, 0);
        int phase = prefs.getInt(PHASE, 0);
        long deadline = prefs.getLong(FocusAlarm.DEADLINE, 0);
        long now = System.currentTimeMillis();
        if (rounds < 1 || deadline <= 0 || deadline > now) return;
        int initial = phase;
        while (deadline <= now && phase < rounds * 2 - 2) {
            deadline += duration(prefs, ++phase);
        }
        if (initial == phase) return;
        var edit = prefs.edit().putInt(PHASE, phase).putLong(FocusAlarm.DEADLINE, deadline);
        FocusTrace.advance(prefs, edit, initial, phase, prefs.getLong(FocusAlarm.DEADLINE, 0));
        edit.commit();
        if (deadline > now) FocusAlarm.schedule(context, deadline);
    }
}

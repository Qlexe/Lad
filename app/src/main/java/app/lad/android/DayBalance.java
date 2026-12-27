package app.lad.android;

import org.json.JSONArray;
import org.json.JSONException;

/** Optional self-report. Zero means unanswered on a 1–5 scale. Sleep uses minutes, -1 if absent. */
record DayBalance(int mood, int physical, int mental, int focus, int quality, int sleep, boolean light) {
    static final DayBalance NONE = new DayBalance(0, 0, 0, 0, 0, -1, false);

    static int sleepMinutes(String input) {
        if (input.isEmpty()) return -1;
        if (!input.matches("[0-9]{1,2}(:[0-5][0-9])?")) return -2;
        String[] fields = input.split(":");
        int minutes = Integer.parseInt(fields[0]) * 60 + (fields.length == 2 ? Integer.parseInt(fields[1]) : 0);
        return minutes <= 1440 ? minutes : -2;
    }

    static DayBalance parse(String raw) {
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < 5; i++) if (a.getInt(i) < 0 || a.getInt(i) > 5) return NONE;
            if (a.getInt(5) < -1 || a.getInt(5) > 1440) return NONE;
            return new DayBalance(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3),
                a.getInt(4), a.getInt(5), a.getBoolean(6));
        } catch (JSONException invalid) { return NONE; }
    }

    String encode() {
        return new JSONArray().put(mood).put(physical).put(mental).put(focus)
            .put(quality).put(sleep).put(light).toString();
    }

    // Planning heuristic, not a health assessment. Unknown values have no influence.
    private int load() {
        int load = 0;
        for (int value : new int[]{mood, physical, mental, focus, quality}) {
            if (value > 0 && value <= 2) load += 3 - value;
            if (value == 5) load--;
        }
        if (sleep >= 0 && sleep < 420) load += sleep < 300 ? 2 : 1;
        return Math.min(4, Math.max(-2, load));
    }

    int rest() { return light ? 15 : load() > 0 ? 10 : 5; }
    int adjustment(int minutes) {
        int bias = light ? 5 : load();
        return bias * (minutes <= 15 ? 4 : minutes <= 30 ? 0 : -5);
    }
}

package app.lad.android;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.*;

/** Work intervals stay on this device. Only digital balance retains them past timer reset. */
final class FocusTrace {
    private static final String START = "balanceWorkStart", WORK = "balanceWork";
    private FocusTrace() {}

    private static boolean tracking(SharedPreferences prefs) {
        return prefs.getBoolean(DigitalBalance.ENABLED, false) || prefs.getBoolean("focusAutoDistract", false);
    }

    static void resume(SharedPreferences prefs, SharedPreferences.Editor edit, long now, boolean fresh) {
        if (fresh) edit.remove(WORK);
        if (tracking(prefs)) edit.putLong(START, now);
    }

    static void pause(SharedPreferences prefs, SharedPreferences.Editor edit, long end) {
        close(prefs, edit, end);
        edit.remove(START);
    }

    static void advance(SharedPreferences prefs, SharedPreferences.Editor edit, int initial, int phase, long boundary) {
        if (!prefs.contains(START) || !tracking(prefs)) return;
        long start = prefs.getLong(START, 0);
        JSONArray a = array(prefs.getString(WORK, "[]"));
        long next = advance(a, start, initial, phase, boundary, FocusCycle.duration(prefs, 0), FocusCycle.duration(prefs, 1));
        edit.putLong(START, next).putString(WORK, a.toString());
    }

    static long advance(JSONArray a, long start, int initial, int phase, long boundary, long work, long rest) {
        for (int step = initial; step < phase; step++) {
            if (step % 2 == 0 && start < boundary) a.put(start).put(boundary);
            start = boundary;
            boundary += step % 2 == 0 ? rest : work;
        }
        return start;
    }

    private static void close(SharedPreferences prefs, SharedPreferences.Editor edit, long end) {
        long start = prefs.getLong(START, 0);
        if (start <= 0 || start >= end || !tracking(prefs)) return;
        if (prefs.getBoolean("focusCountUp", false) || prefs.getInt(FocusCycle.PHASE, 0) % 2 == 0)
            edit.putString(WORK, append(prefs, start, end));
    }

    private static String append(SharedPreferences prefs, long start, long end) {
        return array(prefs.getString(WORK, "[]")).put(start).put(end).toString();
    }

    static void clear(SharedPreferences.Editor edit) { edit.remove(START).remove(WORK); }

    static void change(SharedPreferences prefs, SharedPreferences.Editor edit, boolean enabled) {
        clear(edit);
        long now = System.currentTimeMillis();
        if (enabled && (prefs.getLong(FocusAlarm.UP_START, 0) > 0 || prefs.getLong(FocusAlarm.DEADLINE, 0) > now))
            edit.putLong(START, now);
    }

    private static String current(SharedPreferences prefs, long now) {
        return current(prefs.getBoolean("focusCountUp", false), prefs.getLong(START, 0),
            prefs.getLong(FocusAlarm.DEADLINE, now), prefs.getInt(FocusCycle.PHASE, 0),
            now, prefs.getString(WORK, "[]"));
    }

    static String current(boolean countUp, long start, long deadline, int phase, long now, String work) {
        long end = countUp ? now : Math.min(now, deadline);
        return start > 0 && end > start && (countUp || phase % 2 == 0)
            ? array(work).put(start).put(end).toString() : work;
    }

    static void save(Context context, SharedPreferences prefs, String id, long now) {
        if (!prefs.getBoolean(DigitalBalance.ENABLED, false)) return;
        String raw = current(prefs, now);
        if (!raw.equals("[]")) DigitalBalance.store(context).edit().putString("work/" + id, raw).apply();
    }

    // Scan once on return, in the opted-in timer session only. Never copy package names to the backup.
    static void scan(MainActivity app) {
        var prefs = app.prefs();
        String id = prefs.getString("focusSession", "");
        if (id.isEmpty() || !prefs.getBoolean("focusAutoDistract", false)) return;
        long now = System.currentTimeMillis(), from = prefs.getLong("focusUsageScan", now);
        prefs.edit().putLong("focusUsageScan", now).apply();
        if (from >= now) return;
        String raw = current(prefs, now);
        var context = app.getApplicationContext();
        AppExecutors.IO.execute(() -> {
            JSONArray work = array(raw);
            if (work.length() < 2 || work.optLong(work.length()-1) <= from) return;
            var events = DigitalBalance.events(context, from, now);
            if (events == null) return;
            var event = new android.app.usage.UsageEvents.Event();
            String last = null;
            int count = 0, i = 0;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() != android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) continue;
                long at = event.getTimeStamp();
                while (i+1 < work.length() && at >= work.optLong(i+1)) { i += 2; last = null; }
                if (i+1 >= work.length()) break;
                if (at < work.optLong(i)) continue;
                String pkg = event.getPackageName();
                if (pkg != null && !pkg.equals(context.getPackageName()) && !pkg.equals(last)) count++;
                last = pkg;
            }
            int total = count;
            if (total > 0) app.runOnUiThread(() -> {
                if (app.isDestroyed() || app.isFinishing()) return;
                if (id.equals(prefs.getString("focusSession", "")) && prefs.getBoolean("focusAutoDistract", false)) {
                    prefs.edit().putInt("focusDistractions", prefs.getInt("focusDistractions", 0) + total).apply();
                    app.updateFocusDistractions();
                }
            });
        });
    }

    static List<UsageTimeline.Span> read(SharedPreferences store, JSONArray sessions) {
        List<UsageTimeline.Span> result = new ArrayList<>();
        for (int i = 0; sessions != null && i < sessions.length(); i++) {
            var session = sessions.optJSONObject(i);
            if (session == null) continue;
            String raw = store.getString("work/" + session.optString("id"), null);
            if (raw == null) continue;
            JSONArray a = array(raw);
            for (int j = 1; j < a.length(); j += 2)
                result.add(new UsageTimeline.Span(a.optLong(j - 1), a.optLong(j)));
        }
        return result;
    }

    static JSONArray array(String raw) {
        try { return new JSONArray(raw); }
        catch (JSONException malformed) { return new JSONArray(); }
    }
}

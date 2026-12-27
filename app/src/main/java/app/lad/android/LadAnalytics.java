package app.lad.android;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.*;
import java.util.*;

final class LadAnalytics {
    static final int HISTORY = 42;
    final LocalDate today;
    final NavigableMap<LocalDate, Day> days = new TreeMap<>();
    final DigitalBalance digital;
    long tasksAt;
    boolean undatedCompletions;

    static final class Day {
        int completed, morning, pending, planned, done, checked;
        long seconds;
        DayBalance balance = DayBalance.NONE;
        UsageTimeline.Day usage;
    }

    LadAnalytics(LocalDate today, DigitalBalance digital) {
        this.today = today;
        this.digital = digital;
        for (LocalDate day = today.minusDays(HISTORY); !day.isAfter(today); day = day.plusDays(1)) {
            Day sample = new Day();
            sample.usage = digital.days.get(day);
            days.put(day, sample);
        }
    }

    static LadAnalytics read(Context context, boolean onlyUsage) {
        LadData source = new LadData(context);
        JSONObject data = source.read();
        LocalDate today = LocalDate.now();
        DigitalBalance usage;
        try { usage = DigitalBalance.read(context, today, data.optJSONArray("focusSessions"), onlyUsage); }
        catch (RuntimeException unavailable) {
            usage = new DigitalBalance();
            usage.status = "Android не надав статистики";
        }
        var result = new LadAnalytics(today, usage);
        if (onlyUsage) return result;
        FocusStore store = new FocusStore(context);
        result.days.forEach((date, day) -> day.balance = store.balance(date));
        result.collect(data);
        if (source.local.getBoolean("tasksConnected", false)) {
            try {
                byte[] bytes = Files.readAllBytes(new File(context.getFilesDir(), "sync_cache.json").toPath());
                result.tasks(new JSONObject(new String(bytes, StandardCharsets.UTF_8)), ZoneId.systemDefault());
            } catch (IOException | JSONException unavailable) { /* No confirmed snapshot. */ }
        }
        return result;
    }

    void collect(JSONObject data) {
        var habits = data.optJSONArray("habits");
        for (int i = 0; habits != null && i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null || habit.optBoolean("archived") || habit.optJSONObject("checks") == null) continue;
            try {
                for (var row : days.entrySet()) {
                    LocalDate date = row.getKey();
                    if (!HabitPlan.scheduled(habit, date) || HabitPlan.skipped(habit, date)) continue;
                    Day d = row.getValue();
                    d.planned++;
                    if (HabitPlan.hasResult(habit, date)) d.checked++;
                    if (HabitPlan.done(habit, date)) d.done++;
                }
            } catch (DateTimeException malformed) { /* Ignore an invalid legacy schedule. */ }
        }
        JSONArray sessions = data.optJSONArray("focusSessions");
        for (int i = 0; sessions != null && i < sessions.length(); i++) {
            var s = sessions.optJSONObject(i);
            if (s == null) continue;
            try {
                Day d = days.get(LocalDate.parse(s.optString("date")));
                if (d != null) d.seconds += Math.max(0, s.optLong("seconds"));
            } catch (DateTimeException invalid) { /* Undated session. */ }
        }
    }

    void tasks(JSONObject cache, ZoneId zone) {
        JSONObject lists = cache.optJSONObject("tasks");
        if (lists == null || lists.length() == 0) return;
        tasksAt = cache.optLong("savedAt");
        for (Iterator<String> keys = lists.keys(); keys.hasNext();) {
            JSONArray list = lists.optJSONArray(keys.next());
            for (int i = 0; list != null && i < list.length(); i++) {
                var item = list.optJSONObject(i);
                if (item == null || item.optBoolean("deleted")) continue;
                if ("completed".equals(item.optString("status"))) {
                    try {
                        var at = Instant.parse(item.optString("completed")).atZone(zone);
                        Day d = days.get(at.toLocalDate());
                        if (d == null) continue;
                        d.completed++;
                        if (at.getHour() < 12) d.morning++;
                    } catch (DateTimeException missing) { undatedCompletions = true; }
                } else {
                    LocalDate date = MainActivity.taskDay(item);
                    if (date != null && days.containsKey(date)) days.get(date).pending++;
                }
            }
        }
    }

    static String time(long millis) {
        long minutes = millis / 60000;
        if (minutes == 0 && millis > 0) return "<1 хв";
        if (minutes < 60) return minutes + " хв";
        return minutes / 60 + " год" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " хв");
    }

    static String overlap(UsageTimeline.Day day) {
        return day.focus > 0 ? time(day.other) + " із " + time(day.focus) : "немає часових меж";
    }
}

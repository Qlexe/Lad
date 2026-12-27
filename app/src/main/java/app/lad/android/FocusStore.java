package app.lad.android;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.time.*;
import java.util.*;

/** Private day references and notes. Never part of an AI prompt or a Google write. */
final class FocusStore {
    private static final java.time.format.DateTimeFormatter HISTORY_DATE = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm");
    static final String ACTIVE = "singleFocusKey", DATE = "singleFocusDate";
    static final String ENABLED = "showDailyFocus";
    static final String ADAPTIVE = "adaptiveDay";
    private final SharedPreferences local;

    FocusStore(Context context) {
        local = context.getSharedPreferences("dailyFocus", Context.MODE_PRIVATE);
    }

    record Mark(String key, String title, boolean done) {}
    record Plan(List<Mark> items) {
        int count() { return (int) items.stream().filter(Mark::done).count(); }
        boolean complete() { return !items.isEmpty() && count() == items.size(); }
        String progress() { return count() + " / " + items.size(); }
        String encode() {
            JSONArray array = new JSONArray();
            for (Mark mark : items) array.put(new JSONArray().put(mark.key).put(mark.title).put(mark.done));
            return array.toString();
        }
        static Plan parse(String raw) {
            Map<String,Mark> marks = new LinkedHashMap<>();
            try {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length() && marks.size() < 3; i++) {
                    JSONArray row = array.optJSONArray(i);
                    if (row == null || row.optString(0).isBlank()) continue;
                    marks.put(row.optString(0), new Mark(row.optString(0), row.optString(1), row.optBoolean(2)));
                }
            } catch (JSONException ignored) {}
            return new Plan(new ArrayList<>(marks.values()));
        }
    }

    Plan read(LocalDate day) { return Plan.parse(local.getString("day/" + day, "[]")); }

    DayBalance balance(LocalDate date) {
        String raw = local.getString("balance/" + date, null);
        return raw == null ? DayBalance.NONE : DayBalance.parse(raw);
    }

    void balance(LocalDate date, DayBalance value) {
        String key = "balance/" + date;
        if (value.equals(DayBalance.NONE)) local.edit().remove(key).apply();
        else local.edit().putString(key, value.encode()).apply();
    }

    void save(LocalDate day, Plan plan) {
        if (plan.items.isEmpty() || plan.items.size() > 3) throw new IllegalArgumentException();
        local.edit().putString("day/" + day, plan.encode()).apply();
    }

    void refresh(MainActivity app, LocalDate day) {
        Plan plan = read(day);
        boolean changed = false;
        for (int i = 0; i < plan.items.size(); i++) {
            Mark old = plan.items.get(i);
            FocusDay.Work work = FocusDay.find(app, day, old.key);
            if (work == null) continue; // A missing list or deleted task must not erase history.
            Mark mark = work.mark(day);
            if (!mark.equals(old)) {
                plan.items.set(i, mark);
                changed = true;
            }
        }
        if (changed) save(day, plan);
    }

    long later(String key) { return local.getLong("later/" + key, 0); }
    void postpone(String key, int minutes) {
        local.edit().putLong("later/" + key, System.currentTimeMillis() + minutes * 60_000L).apply();
    }

    void note(String text) {
        local.edit().putString("note/" + System.currentTimeMillis(), text).apply();
    }

    List<String> history(boolean notes) {
        String prefix = notes ? "note/" : "day/";
        List<String> rows = new ArrayList<>();
        Map<String,?> values = local.getAll();
        for (String key : new TreeSet<>(values.keySet()).descendingSet()) {
            if (!key.startsWith(prefix)) continue;
            String value = String.valueOf(values.get(key));
            if (notes) {
                LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(key.substring(5))), ZoneId.systemDefault());
                rows.add(at.format(HISTORY_DATE) + "\n" + value);
            } else {
                Plan plan = Plan.parse(value);
                StringBuilder line = new StringBuilder(key.substring(4)).append("  ·  ").append(plan.progress());
                for (Mark mark : plan.items) line.append(mark.done ? "\n✓ " : "\n○ ").append(mark.title);
                rows.add(line.toString());
            }
        }
        return rows;
    }
}

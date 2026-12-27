package app.lad.android;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.UUID;

final class LadData {
    private static final String SNAPSHOT = "snapshot";
    final Context context;
    final SharedPreferences local;

    LadData(Context context) {
        this.context = context.getApplicationContext();
        local = context.getSharedPreferences("lad", Context.MODE_PRIVATE);
    }

    JSONObject read() {
        // Знімок тепер у SQLite; старі дані одноразово переносимо з SharedPreferences.
        LadDatabase db = LadDatabase.get(context);
        String raw = db.readValue(SNAPSHOT);
        if (raw == null) {
            raw = local.getString(SNAPSHOT, null);
            if (raw != null && db.writeValue(SNAPSHOT, raw)) {
                local.edit().remove(SNAPSHOT).apply();
            }
        }
        return parse(raw);
    }

    void save(JSONObject data) {
        String raw = data.toString();
        // SQLite — єдине авторитетне сховище; уникаємо повторного синхронного запису в SharedPreferences.
        if (!LadDatabase.get(context).writeValue(SNAPSHOT, raw)) {
            throw new IllegalStateException("Не вдалося зберегти зміни.");
        }
        if (local.contains(SNAPSHOT)) {
            local.edit().remove(SNAPSHOT).apply();
        }
    }

    String deviceId() {
        synchronized (LadData.class) {
            String id = local.getString("backupDevice", "");
            if (!id.isEmpty()) return id;
            id = UUID.randomUUID().toString();
            if (!local.edit().putString("backupDevice", id).commit()) {
                throw new IllegalStateException("Не вдалося налаштувати резервні копії.");
            }
            return id;
        }
    }

    static JSONObject parse(String raw) {
        if (raw == null) {
            JSONObject empty = new JSONObject();
            put(empty, "version", 1);
            put(empty, "habits", new JSONArray());
            put(empty, "journal", new JSONObject());
            return empty;
        }
        try {
            JSONObject data = new JSONObject(raw);
            if (data.getInt("version") != 1) throw new JSONException("version");
            JSONArray habits = data.getJSONArray("habits");
            for (int i = 0; i < habits.length(); i++) {
                JSONObject habit = habits.getJSONObject(i);
                habit.getString("id");
                habit.getString("name");
                habit.getJSONObject("checks");
                LocalDate.parse(habit.getString("start"));
                if (!habit.optString("end").isEmpty()) LocalDate.parse(habit.getString("end"));
                if (habit.optInt("days") < 1 || habit.optInt("days") > 127) {
                    throw new JSONException("days");
                }
                validateHabit(habit);
            }
            data.getJSONObject("journal");
            JournalStore.decode(data);
            if (data.has("focusSessions")) {
                JSONArray sessions = data.getJSONArray("focusSessions");
                for (int i = 0; i < sessions.length(); i++) {
                    JSONObject session = sessions.getJSONObject(i);
                    session.getString("id");
                    session.getLong("seconds");
                    LocalDate.parse(session.getString("date"));
                }
            }
            validateExtras(data);
            return data;
        } catch (JSONException | java.time.DateTimeException error) {
            throw new IllegalArgumentException("Формат даних «Ладу» не підтримується.", error);
        }
    }

    static void validateExtras(JSONObject data) throws JSONException {
        if (data.has("goals")) {
            JSONArray goals = data.getJSONArray("goals");
            for (int i = 0; i < goals.length(); i++) {
                JSONObject g = goals.getJSONObject(i);
                if (g.getString("id").isEmpty()) throw new JSONException("goals.id");
                g.getString("title");
                String due = g.optString("due");
                if (!due.isEmpty()) LocalDate.parse(due);
            }
        }
        if (data.has("goalItems")) {
            JSONArray items = data.getJSONArray("goalItems");
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                if (it.getString("id").isEmpty() || it.getString("goal_id").isEmpty()) {
                    throw new JSONException("goalItems.id");
                }
                it.getString("title");
                String kind = it.getString("kind");
                if (!java.util.List.of("STAGE", "TASK", "HABIT", "ACTION").contains(kind)) {
                    throw new JSONException("goalItems.kind");
                }
                String due = it.optString("due");
                if (!due.isEmpty()) LocalDate.parse(due);
                String doneDate = it.optString("done_date");
                if (!doneDate.isEmpty()) LocalDate.parse(doneDate);
            }
        }
        if (data.has("dayPlans")) {
            JSONArray plans = data.getJSONArray("dayPlans");
            for (int i = 0; i < plans.length(); i++) {
                JSONObject p = plans.getJSONObject(i);
                LocalDate.parse(p.getString("date"));
                p.getString("content");
            }
        }
        if (data.has("aiReports")) {
            JSONArray reports = data.getJSONArray("aiReports");
            for (int i = 0; i < reports.length(); i++) {
                JSONObject r = reports.getJSONObject(i);
                if (r.getString("id").isEmpty()) throw new JSONException("aiReports.id");
                r.getString("week_start");
                r.getString("kind");
                r.getString("content");
            }
        }
        if (data.has("places")) {
            JSONArray places = data.getJSONArray("places");
            for (int i = 0; i < places.length(); i++) {
                JSONObject p = places.getJSONObject(i);
                if (p.getString("id").isEmpty() || p.getString("habit_id").isEmpty()) {
                    throw new JSONException("places.id");
                }
                p.getString("name");
                double lat = p.getDouble("lat");
                double lng = p.getDouble("lng");
                double radius = p.getDouble("radius");
                if (!Double.isFinite(lat) || Math.abs(lat) > 90
                    || !Double.isFinite(lng) || Math.abs(lng) > 180
                    || !Double.isFinite(radius) || radius <= 0) {
                    throw new JSONException("places.coords");
                }
            }
        }
    }

    static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (JSONException error) {
            throw new IllegalArgumentException(error);
        }
    }

    private static void validateHabit(JSONObject habit) throws JSONException {
        range(habit, "schedule", 0, 0, HabitPlan.SCHEDULES.length - 1);
        range(habit, "mode", 0, 0, HabitPlan.MODES.length - 1);
        range(habit, "priority", 0, 0, HabitPlan.PRIORITIES.length - 1);
        range(habit, "color", 0, 0, HabitPlan.COLORS.length - 1);
        range(habit, "icon", 0, 0, HabitPlan.ICONS.length - 1);
        range(habit, "reminder", -1, -1, 1439);
        if (habit.optJSONArray("monthDays") == null && habit.optInt("schedule") == 1) {
            throw new JSONException("monthDays");
        }
        range(habit, "ordinal", 1, 1, 6);
        range(habit, "weekday", 1, 1, 7);
        range(habit, "month", 1, 1, 12);
        range(habit, "monthDay", 1, 1, 31);
        range(habit, "active", 1, 1, 365);
        range(habit, "rest", 1, 1, 365);
        range(habit, "period", 0, 0, 2);
        range(habit, "quota", 1, 1, 366);
    }

    private static void range(JSONObject value, String field, int fallback, int low, int high) throws JSONException {
        int number = value.optInt(field, fallback);
        if (number < low || number > high) throw new JSONException(field);
    }
}

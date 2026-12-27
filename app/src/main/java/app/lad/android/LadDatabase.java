package app.lad.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * Локальна база «Ладу»: надійне сховище знімка даних (замість одного рядка
 * SharedPreferences) і структуровані таблиці для нових даних — тижневих оглядів ШІ,
 * розкладів дня та гео-місць нагадувань.
 */
final class LadDatabase extends SQLiteOpenHelper {
    private static final String NAME = "lad.db";
    private static final int VERSION = 4;
    static final String[] EXTRA_KEYS = {"goals", "goalItems", "dayPlans", "aiReports", "places"};
    private static LadDatabase instance;

    record ScheduleState(boolean todayPlan, boolean todayDraft, boolean tomorrowPlan, boolean tomorrowDraft) {}

    static synchronized LadDatabase get(Context context) {
        if (instance == null) instance = new LadDatabase(context.getApplicationContext());
        return instance;
    }

    private LadDatabase(Context context) {
        super(context, NAME, null, VERSION);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.enableWriteAheadLogging();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        JournalStore.schema(db);
        GoalStore.schema(db);
        db.execSQL("CREATE TABLE kv (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE ai_reports (id TEXT PRIMARY KEY NOT NULL, week_start TEXT NOT NULL,"
            + " kind TEXT NOT NULL, content TEXT NOT NULL, created INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE day_plans (date TEXT PRIMARY KEY NOT NULL, content TEXT NOT NULL, created INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE places (id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL,"
            + " habit_name TEXT NOT NULL, name TEXT NOT NULL, lat REAL NOT NULL, lng REAL NOT NULL,"
            + " radius REAL NOT NULL, created INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) JournalStore.schema(db);
        if (oldVersion < 3) GoalStore.schema(db);
        if (oldVersion < 4) GoalStore.migrateCategory(db);
    }

    String readValue(String key) {
        Cursor cursor = getReadableDatabase().rawQuery("SELECT value FROM kv WHERE key = ?", new String[]{key});
        try {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        } finally {
            cursor.close();
        }
    }

    /** Зберігає значення однією транзакцією; повертає false, якщо запис не вдався. */
    boolean writeValue(String key, String value) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("key", key);
            values.put("value", value);
            db.replaceOrThrow("kv", null, values);
            db.setTransactionSuccessful();
            return true;
        } catch (RuntimeException error) {
            return false;
        } finally {
            db.endTransaction();
        }
    }

    void putReport(String id, String weekStart, String kind, String content, long created) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("DELETE FROM ai_reports WHERE week_start = ? AND kind = ?", new Object[]{weekStart, kind});
            ContentValues values = new ContentValues();
            values.put("id", id);
            values.put("week_start", weekStart);
            values.put("kind", kind);
            values.put("content", content);
            values.put("created", created);
            db.insertOrThrow("ai_reports", null, values);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    java.util.ArrayList<String[]> reports(String kind) {
        java.util.ArrayList<String[]> result = new java.util.ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
            "SELECT week_start, content, created FROM ai_reports WHERE kind = ? ORDER BY created DESC LIMIT 30",
            new String[]{kind});
        try {
            while (cursor.moveToNext()) result.add(new String[]{cursor.getString(0), cursor.getString(1), String.valueOf(cursor.getLong(2))});
        } finally {
            cursor.close();
        }
        return result;
    }

    String reportFor(String weekStart, String kind) {
        Cursor cursor = getReadableDatabase().rawQuery(
            "SELECT content FROM ai_reports WHERE week_start = ? AND kind = ? LIMIT 1", new String[]{weekStart, kind});
        try {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        } finally {
            cursor.close();
        }
    }

    void putDayPlan(String date, String content, long created) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("date", date);
            values.put("content", content);
            values.put("created", created);
            db.replaceOrThrow("day_plans", null, values);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    String dayPlan(String date) {
        Cursor cursor = getReadableDatabase().rawQuery("SELECT content FROM day_plans WHERE date = ?", new String[]{date});
        try {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        } finally {
            cursor.close();
        }
    }

    ScheduleState scheduleState(String today, String tomorrow) {
        Cursor cursor = getReadableDatabase().rawQuery(
            "SELECT EXISTS(SELECT 1 FROM day_plans WHERE date = ?),"
                + " EXISTS(SELECT 1 FROM kv WHERE key = ?),"
                + " EXISTS(SELECT 1 FROM day_plans WHERE date = ?),"
                + " EXISTS(SELECT 1 FROM kv WHERE key = ?)",
            new String[]{today, "planDraft." + today, tomorrow, "planDraft." + tomorrow});
        try {
            if (!cursor.moveToFirst()) return new ScheduleState(false, false, false, false);
            return new ScheduleState(cursor.getInt(0) != 0, cursor.getInt(1) != 0,
                cursor.getInt(2) != 0, cursor.getInt(3) != 0);
        } finally {
            cursor.close();
        }
    }

    void exportExtras(org.json.JSONObject target) {
        SQLiteDatabase db = getReadableDatabase();
        LadData.put(target, "goals", exportGoals(db));
        LadData.put(target, "goalItems", exportGoalItems(db));
        LadData.put(target, "dayPlans", exportDayPlans(db));
        LadData.put(target, "aiReports", exportAiReports(db));
        LadData.put(target, "places", exportPlaces(db));
    }

    static boolean hasExtras(org.json.JSONObject snapshot) {
        for (String key : EXTRA_KEYS) {
            org.json.JSONArray array = snapshot.optJSONArray(key);
            if (array != null && array.length() > 0) return true;
        }
        return false;
    }

    static void stripExtras(org.json.JSONObject target) {
        for (String key : EXTRA_KEYS) target.remove(key);
    }

    static void importExtras(SQLiteDatabase sql, org.json.JSONObject source) {
        if (source.has("goals")) {
            org.json.JSONArray goals = source.optJSONArray("goals");
            sql.delete("goals", null, null);
            for (int i = 0; goals != null && i < goals.length(); i++) {
                org.json.JSONObject g = goals.optJSONObject(i);
                if (g == null) continue;
                ContentValues v = new ContentValues();
                v.put("id", g.optString("id"));
                v.put("title", g.optString("title"));
                v.put("details", g.optString("details"));
                v.put("category", g.optString("category"));
                v.put("due", g.optString("due"));
                v.put("priority", Math.max(0, Math.min(2, g.optInt("priority", 1))));
                v.put("archived", g.optInt("archived", 0) != 0 ? 1 : 0);
                v.put("created", g.optLong("created"));
                v.put("updated", g.optLong("updated"));
                sql.replaceOrThrow("goals", null, v);
            }
        }
        if (source.has("goalItems")) {
            org.json.JSONArray items = source.optJSONArray("goalItems");
            sql.delete("goal_items", null, null);
            for (int i = 0; items != null && i < items.length(); i++) {
                org.json.JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                ContentValues v = new ContentValues();
                v.put("id", it.optString("id"));
                v.put("goal_id", it.optString("goal_id"));
                v.put("parent_id", it.optString("parent_id"));
                v.put("kind", it.optString("kind"));
                v.put("title", it.optString("title"));
                v.put("ref", it.optString("ref"));
                v.put("due", it.optString("due"));
                v.put("position", it.optInt("position"));
                v.put("daily", it.optInt("daily", 0) != 0 ? 1 : 0);
                v.put("done", it.optInt("done", 0) != 0 ? 1 : 0);
                v.put("done_date", it.optString("done_date"));
                v.put("created", it.optLong("created"));
                sql.replaceOrThrow("goal_items", null, v);
            }
        }
        if (source.has("dayPlans")) {
            org.json.JSONArray plans = source.optJSONArray("dayPlans");
            sql.delete("day_plans", null, null);
            for (int i = 0; plans != null && i < plans.length(); i++) {
                org.json.JSONObject p = plans.optJSONObject(i);
                if (p == null) continue;
                ContentValues v = new ContentValues();
                v.put("date", p.optString("date"));
                v.put("content", p.optString("content"));
                v.put("created", p.optLong("created"));
                sql.replaceOrThrow("day_plans", null, v);
            }
        }
        if (source.has("aiReports")) {
            org.json.JSONArray reports = source.optJSONArray("aiReports");
            sql.delete("ai_reports", null, null);
            for (int i = 0; reports != null && i < reports.length(); i++) {
                org.json.JSONObject r = reports.optJSONObject(i);
                if (r == null) continue;
                ContentValues v = new ContentValues();
                v.put("id", r.optString("id"));
                v.put("week_start", r.optString("week_start"));
                v.put("kind", r.optString("kind"));
                v.put("content", r.optString("content"));
                v.put("created", r.optLong("created"));
                sql.replaceOrThrow("ai_reports", null, v);
            }
        }
        if (source.has("places")) {
            org.json.JSONArray places = source.optJSONArray("places");
            sql.delete("places", null, null);
            for (int i = 0; places != null && i < places.length(); i++) {
                org.json.JSONObject p = places.optJSONObject(i);
                if (p == null) continue;
                ContentValues v = new ContentValues();
                v.put("id", p.optString("id"));
                v.put("habit_id", p.optString("habit_id"));
                v.put("habit_name", p.optString("habit_name"));
                v.put("name", p.optString("name"));
                v.put("lat", p.optDouble("lat"));
                v.put("lng", p.optDouble("lng"));
                v.put("radius", p.optDouble("radius"));
                v.put("created", p.optLong("created"));
                sql.replaceOrThrow("places", null, v);
            }
        }
    }

    private static org.json.JSONArray exportGoals(SQLiteDatabase db) {
        org.json.JSONArray out = new org.json.JSONArray();
        try (Cursor c = db.rawQuery(
            "SELECT id, title, details, category, due, priority, archived, created, updated FROM goals ORDER BY created", null)) {
            while (c.moveToNext()) {
                org.json.JSONObject row = new org.json.JSONObject();
                LadData.put(row, "id", c.getString(0));
                LadData.put(row, "title", c.getString(1));
                LadData.put(row, "details", c.getString(2));
                LadData.put(row, "category", c.getString(3));
                LadData.put(row, "due", c.getString(4));
                LadData.put(row, "priority", c.getInt(5));
                LadData.put(row, "archived", c.getInt(6));
                LadData.put(row, "created", c.getLong(7));
                LadData.put(row, "updated", c.getLong(8));
                out.put(row);
            }
        }
        return out;
    }

    private static org.json.JSONArray exportGoalItems(SQLiteDatabase db) {
        org.json.JSONArray out = new org.json.JSONArray();
        try (Cursor c = db.rawQuery(
            "SELECT id, goal_id, parent_id, kind, title, ref, due, position, daily, done, done_date, created FROM goal_items ORDER BY goal_id, position, created", null)) {
            while (c.moveToNext()) {
                org.json.JSONObject row = new org.json.JSONObject();
                LadData.put(row, "id", c.getString(0));
                LadData.put(row, "goal_id", c.getString(1));
                LadData.put(row, "parent_id", c.getString(2));
                LadData.put(row, "kind", c.getString(3));
                LadData.put(row, "title", c.getString(4));
                LadData.put(row, "ref", c.getString(5));
                LadData.put(row, "due", c.getString(6));
                LadData.put(row, "position", c.getInt(7));
                LadData.put(row, "daily", c.getInt(8));
                LadData.put(row, "done", c.getInt(9));
                LadData.put(row, "done_date", c.getString(10));
                LadData.put(row, "created", c.getLong(11));
                out.put(row);
            }
        }
        return out;
    }

    private static org.json.JSONArray exportDayPlans(SQLiteDatabase db) {
        org.json.JSONArray out = new org.json.JSONArray();
        try (Cursor c = db.rawQuery("SELECT date, content, created FROM day_plans ORDER BY date", null)) {
            while (c.moveToNext()) {
                org.json.JSONObject row = new org.json.JSONObject();
                LadData.put(row, "date", c.getString(0));
                LadData.put(row, "content", c.getString(1));
                LadData.put(row, "created", c.getLong(2));
                out.put(row);
            }
        }
        return out;
    }

    private static org.json.JSONArray exportAiReports(SQLiteDatabase db) {
        org.json.JSONArray out = new org.json.JSONArray();
        try (Cursor c = db.rawQuery("SELECT id, week_start, kind, content, created FROM ai_reports ORDER BY created", null)) {
            while (c.moveToNext()) {
                org.json.JSONObject row = new org.json.JSONObject();
                LadData.put(row, "id", c.getString(0));
                LadData.put(row, "week_start", c.getString(1));
                LadData.put(row, "kind", c.getString(2));
                LadData.put(row, "content", c.getString(3));
                LadData.put(row, "created", c.getLong(4));
                out.put(row);
            }
        }
        return out;
    }

    private static org.json.JSONArray exportPlaces(SQLiteDatabase db) {
        org.json.JSONArray out = new org.json.JSONArray();
        try (Cursor c = db.rawQuery(
            "SELECT id, habit_id, habit_name, name, lat, lng, radius, created FROM places ORDER BY created", null)) {
            while (c.moveToNext()) {
                org.json.JSONObject row = new org.json.JSONObject();
                LadData.put(row, "id", c.getString(0));
                LadData.put(row, "habit_id", c.getString(1));
                LadData.put(row, "habit_name", c.getString(2));
                LadData.put(row, "name", c.getString(3));
                LadData.put(row, "lat", c.getDouble(4));
                LadData.put(row, "lng", c.getDouble(5));
                LadData.put(row, "radius", c.getDouble(6));
                LadData.put(row, "created", c.getLong(7));
                out.put(row);
            }
        }
        return out;
    }

    String draft(String date) { return readValue("planDraft." + date); }

    // One reversible, confirmed change. A concurrent edit or draft always wins.
    boolean swapAdaptive(String date, String expected, String next, boolean undo) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (draft(date) != null || !java.util.Objects.equals(expected, dayPlan(date))) return false;
            if (undo) {
                AdaptivePlan.Undo saved = AdaptivePlan.Undo.parse(readValue("adaptiveUndo"));
                if (saved == null || !saved.matches(date, expected) || !java.util.Objects.equals(saved.before(), next)) return false;
                db.delete("kv", "key = ?", new String[]{"adaptiveUndo"});
            } else if (!writeValue("adaptiveUndo", new AdaptivePlan.Undo(date, expected, next).encode())) return false;
            if (next == null) deleteDayPlan(date);
            else putDayPlan(date, next, System.currentTimeMillis());
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    void discardDraft(String date) {
        getWritableDatabase().delete("kv", "key = ?", new String[]{"planDraft." + date});
    }

    void approve(String date, String content) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            putDayPlan(date, content, System.currentTimeMillis());
            discardDraft(date);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void deleteDayPlan(String date) {
        getWritableDatabase().delete("day_plans", "date = ?", new String[]{date});
    }

    void deletePlaces(String habitId) {
        getWritableDatabase().delete("places", "habit_id = ?", new String[]{habitId});
    }

    void addPlace(String id, String habitId, String habitName, String name, double lat, double lng, double radius, long created) {
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("habit_id", habitId);
        values.put("habit_name", habitName);
        values.put("name", name);
        values.put("lat", lat);
        values.put("lng", lng);
        values.put("radius", radius);
        values.put("created", created);
        getWritableDatabase().insertWithOnConflict("places", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    java.util.ArrayList<String[]> places(String habitId) {
        java.util.ArrayList<String[]> result = new java.util.ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
            "SELECT id, name, lat, lng, radius FROM places WHERE habit_id = ? ORDER BY created",
            new String[]{habitId});
        try {
            while (cursor.moveToNext()) result.add(new String[]{cursor.getString(0), cursor.getString(1),
                String.valueOf(cursor.getDouble(2)), String.valueOf(cursor.getDouble(3)), String.valueOf(cursor.getDouble(4))});
        } finally {
            cursor.close();
        }
        return result;
    }

    java.util.ArrayList<String[]> allPlaces() {
        java.util.ArrayList<String[]> result = new java.util.ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
            "SELECT id, habit_id, habit_name, name, lat, lng, radius FROM places ORDER BY created", new String[]{});
        try {
            while (cursor.moveToNext()) result.add(new String[]{cursor.getString(0), cursor.getString(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getString(6)});
        } finally {
            cursor.close();
        }
        return result;
    }

    void deletePlace(String id) {
        getWritableDatabase().delete("places", "id = ?", new String[]{id});
    }
}

package app.lad.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
import java.util.*;

/** SQLite persistence for Stage 5 goals, stages, linked references, and actions. */
final class GoalStore {
    private final LadDatabase db;

    GoalStore(Context context) {
        db = LadDatabase.get(context);
    }

    static void schema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS goals ("
            + "id TEXT PRIMARY KEY NOT NULL,"
            + "title TEXT NOT NULL,"
            + "details TEXT NOT NULL DEFAULT '',"
            + "category TEXT NOT NULL DEFAULT '',"
            + "due TEXT NOT NULL DEFAULT '',"
            + "priority INTEGER NOT NULL DEFAULT 1,"
            + "archived INTEGER NOT NULL DEFAULT 0,"
            + "created INTEGER NOT NULL,"
            + "updated INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS goal_items ("
            + "id TEXT PRIMARY KEY NOT NULL,"
            + "goal_id TEXT NOT NULL,"
            + "parent_id TEXT NOT NULL DEFAULT '',"
            + "kind TEXT NOT NULL,"
            + "title TEXT NOT NULL,"
            + "ref TEXT NOT NULL DEFAULT '',"
            + "due TEXT NOT NULL DEFAULT '',"
            + "position INTEGER NOT NULL DEFAULT 0,"
            + "daily INTEGER NOT NULL DEFAULT 0,"
            + "done INTEGER NOT NULL DEFAULT 0,"
            + "done_date TEXT NOT NULL DEFAULT '',"
            + "created INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_goal_items_goal ON goal_items(goal_id)");
    }

    static void migrateCategory(SQLiteDatabase db) {
        Cursor c = db.rawQuery("PRAGMA table_info(goals)", null);
        boolean exists = false;
        try {
            while (c.moveToNext()) {
                if ("category".equals(c.getString(1))) { exists = true; break; }
            }
        } finally {
            c.close();
        }
        if (!exists) db.execSQL("ALTER TABLE goals ADD COLUMN category TEXT NOT NULL DEFAULT ''");
    }

    List<GoalModel.Goal> list(boolean archived) {
        List<GoalModel.Goal> result = new ArrayList<>();
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT id, title, details, category, due, priority, archived, created, updated FROM goals "
                + "WHERE archived = ? ORDER BY priority DESC, CASE WHEN due = '' THEN 1 ELSE 0 END, due ASC, updated DESC",
            new String[]{archived ? "1" : "0"});
        try {
            while (c.moveToNext()) result.add(readGoal(c));
        } finally {
            c.close();
        }
        return result;
    }

    GoalModel.Goal get(String id) {
        if (id == null || id.isBlank()) return null;
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT id, title, details, category, due, priority, archived, created, updated FROM goals WHERE id = ?",
            new String[]{id});
        try {
            return c.moveToFirst() ? readGoal(c) : null;
        } finally {
            c.close();
        }
    }

    void save(GoalModel.Goal goal) {
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("id", goal.id());
            v.put("title", goal.title());
            v.put("details", goal.details());
            v.put("category", goal.category() == null ? "" : goal.category().trim());
            v.put("due", goal.due() == null ? "" : goal.due().toString());
            v.put("priority", Math.max(0, Math.min(2, goal.priority())));
            v.put("archived", goal.archived() ? 1 : 0);
            v.put("created", goal.created());
            v.put("updated", goal.updated());
            sql.replaceOrThrow("goals", null, v);
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    void setArchived(String id, boolean archived) {
        ContentValues v = new ContentValues();
        v.put("archived", archived ? 1 : 0);
        v.put("updated", System.currentTimeMillis());
        db.getWritableDatabase().update("goals", v, "id = ?", new String[]{id});
    }

    void delete(String id) {
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            sql.delete("goal_items", "goal_id = ?", new String[]{id});
            sql.delete("goals", "id = ?", new String[]{id});
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    List<GoalModel.Item> items(String goalId) {
        List<GoalModel.Item> result = new ArrayList<>();
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT id, goal_id, parent_id, kind, title, ref, due, position, daily, done, done_date, created "
                + "FROM goal_items WHERE goal_id = ? ORDER BY position ASC, created ASC",
            new String[]{goalId});
        try {
            while (c.moveToNext()) result.add(readItem(c));
        } finally {
            c.close();
        }
        return result;
    }

    List<GoalModel.Item> allItems() {
        List<GoalModel.Item> result = new ArrayList<>();
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT id, goal_id, parent_id, kind, title, ref, due, position, daily, done, done_date, created "
                + "FROM goal_items ORDER BY position ASC, created ASC",
            new String[]{});
        try {
            while (c.moveToNext()) result.add(readItem(c));
        } finally {
            c.close();
        }
        return result;
    }

    int nextPosition(String goalId, String parentId) {
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT COALESCE(MAX(position), -1) + 1 FROM goal_items WHERE goal_id = ? AND parent_id = ?",
            new String[]{goalId, parentId == null ? "" : parentId});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    boolean hasRef(String goalId, String ref) {
        if (ref == null || ref.isBlank()) return false;
        Cursor c = db.getReadableDatabase().rawQuery(
            "SELECT 1 FROM goal_items WHERE goal_id = ? AND ref = ? LIMIT 1",
            new String[]{goalId, ref});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    void saveItem(GoalModel.Item item) {
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("id", item.id());
            v.put("goal_id", item.goalId());
            v.put("parent_id", item.parentId() == null ? "" : item.parentId());
            v.put("kind", item.kind().name());
            v.put("title", item.title());
            v.put("ref", item.ref() == null ? "" : item.ref());
            v.put("due", item.due() == null ? "" : item.due().toString());
            v.put("position", item.position());
            v.put("daily", item.daily() ? 1 : 0);
            v.put("done", item.done() ? 1 : 0);
            v.put("done_date", item.doneDate() == null ? "" : item.doneDate().toString());
            v.put("created", item.created());
            sql.replaceOrThrow("goal_items", null, v);
            ContentValues touch = new ContentValues();
            touch.put("updated", System.currentTimeMillis());
            sql.update("goals", touch, "id = ?", new String[]{item.goalId()});
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    void deleteItem(GoalModel.Item item) {
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            if (item.kind() == GoalModel.Kind.STAGE) {
                sql.delete("goal_items", "goal_id = ? AND parent_id = ?", new String[]{item.goalId(), item.id()});
            }
            sql.delete("goal_items", "id = ?", new String[]{item.id()});
            ContentValues touch = new ContentValues();
            touch.put("updated", System.currentTimeMillis());
            sql.update("goals", touch, "id = ?", new String[]{item.goalId()});
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    void toggleDone(GoalModel.Item item, boolean done, LocalDate today) {
        ContentValues v = new ContentValues();
        if (item.daily()) {
            v.put("done_date", done ? today.toString() : "");
            v.put("done", 0);
        } else {
            v.put("done", done ? 1 : 0);
            v.put("done_date", "");
        }
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            sql.update("goal_items", v, "id = ?", new String[]{item.id()});
            ContentValues touch = new ContentValues();
            touch.put("updated", System.currentTimeMillis());
            sql.update("goals", touch, "id = ?", new String[]{item.goalId()});
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    private static GoalModel.Goal readGoal(Cursor c) {
        return new GoalModel.Goal(
            c.getString(0), c.getString(1), c.getString(2), c.getString(3), GoalModel.parseDate(c.getString(4)),
            c.getInt(5), c.getInt(6) != 0, c.getLong(7), c.getLong(8));
    }

    private static GoalModel.Item readItem(Cursor c) {
        GoalModel.Kind kind;
        try { kind = GoalModel.Kind.valueOf(c.getString(3)); }
        catch (IllegalArgumentException fallback) { kind = GoalModel.Kind.ACTION; }
        return new GoalModel.Item(
            c.getString(0), c.getString(1), c.getString(2), kind, c.getString(4), c.getString(5),
            GoalModel.parseDate(c.getString(6)), c.getInt(7), c.getInt(8) != 0, c.getInt(9) != 0,
            GoalModel.parseDate(c.getString(10)), c.getLong(11));
    }
}

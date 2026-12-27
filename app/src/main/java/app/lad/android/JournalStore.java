package app.lad.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.time.*;
import java.util.*;
import java.io.File;

final class JournalStore {
    static final String[] MOODS = {"","Дуже погано","Погано","Нейтрально","Добре","Чудово"};
    static final String[] FACES = {"","😔","🙁","😐","🙂","😄"};
    final LadDatabase db;
    final Context context;

    JournalStore(Context app) {
        context = app.getApplicationContext();
        db = LadDatabase.get(app);
    }

    static void schema(SQLiteDatabase sql) {
        sql.execSQL("CREATE TABLE journal_items(id TEXT PRIMARY KEY, kind TEXT NOT NULL, day TEXT, stamp INTEGER, content TEXT NOT NULL)");
        sql.execSQL("CREATE INDEX journal_day ON journal_items(kind,day,stamp)");
    }

    static JSONObject copy(JSONObject item) {
        try { return new JSONObject(item.toString()); }
        catch (JSONException error) { throw new IllegalArgumentException(error); }
    }

    static JSONObject entry(LocalDate date) {
        return LadAssistant.object("id", UUID.randomUUID().toString(), "day", date.toString(),
            "time", LocalTime.now().withNano(0).withSecond(0).toString(), "text", "",
            "media", new JSONArray(), "created", System.currentTimeMillis());
    }

    static int score(JSONObject item) {
        if (item.has("score")) return Math.max(0, Math.min(5,item.optInt("score")));
        String value = item.optString("mood");
        if (value.equals("Важко")) return 2;
        if (value.equals("Спокійно")) return 3;
        return Math.max(0, Arrays.asList(MOODS).indexOf(value));
    }

    static List<JSONObject> decode(JSONObject data) {
        List<JSONObject> rows = new ArrayList<>();
        JSONObject journal = data.optJSONObject("journal");
        if (journal == null) return rows;
        boolean modern = data.optInt("journalVersion") == 2;
        Iterator<String> keys = journal.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            if (journal.optJSONObject(id)==null) throw new IllegalArgumentException("Некоректний запис");
            JSONObject row = copy(journal.optJSONObject(id));
            if (!modern) {
                LocalDate.parse(id);
                if (!row.has("text")) throw new IllegalArgumentException("Відсутній текст запису");
                LadData.put(row, "day", id);
                LadData.put(row, "time", "");
                LadData.put(row, "id", "legacy-" + id);
                LadData.put(row, "kind", "entry");
                LadData.put(row, "score", score(row));
            } else {
                if (!id.equals(row.optString("id")) || id.isEmpty() ||
                    !List.of("entry","draft","trash","report","template").contains(row.optString("kind")))
                    throw new IllegalArgumentException("Некоректний запис щоденника");
                LocalDate.parse(row.optString("day"));
                if (!row.optString("time").isEmpty()) LocalTime.parse(row.optString("time"));
            }
            rows.add(row);
        }
        return rows;
    }

    void migrate(JSONObject data) {
        if (data.optJSONObject("journal").length() == 0) return;
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            if (db.readValue("journalMigrated") == null) {
                for (JSONObject row : decode(data)) insert(sql, row);
                if (!db.writeValue("journalMigrated", "1")) throw new IllegalStateException();
            }
            String raw=db.readValue("snapshot");
            if(raw!=null) {
                JSONObject snapshot=LadData.parse(raw);
                LadData.put(snapshot,"journal",new JSONObject());
                if(!db.writeValue("snapshot",snapshot.toString())) throw new IllegalStateException();
            }
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
        LadData.put(data, "journal", new JSONObject());
        context.getSharedPreferences("lad",Context.MODE_PRIVATE).edit().remove("snapshot").apply();
    }

    private static void insert(SQLiteDatabase sql, JSONObject item) {
        ContentValues values = new ContentValues();
        values.put("id",item.optString("id"));
        values.put("kind",item.optString("kind"));
        values.put("day",item.optString("day"));
        values.put("stamp",item.optLong("updated"));
        values.put("content",item.toString());
        sql.replaceOrThrow("journal_items",null,values);
    }

    void put(JSONObject item, String kind) {
        JSONObject row = copy(item);
        LadData.put(row,"kind",kind);
        LadData.put(row,"updated",System.currentTimeMillis());
        String id = item.optString("id");
        if (kind.equals("draft")) LadData.put(row,"id","draft:"+id);
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            insert(sql,row);
            if (!kind.equals("draft")) remove("draft:"+id);
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    void remove(String id) { db.getWritableDatabase().delete("journal_items","id=?",new String[]{id}); }

    List<JSONObject> query(String where, String... args) {
        List<JSONObject> rows = new ArrayList<>();
        try (var cursor = db.getReadableDatabase().query("journal_items",new String[]{"content"},where,args,null,null,"day DESC, stamp DESC")) {
            while (cursor.moveToNext()) rows.add(new JSONObject(cursor.getString(0)));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return rows;
    }

    List<JSONObject> rows(String kind) { return query("kind=?",kind); }
    List<JSONObject> range(LocalDate from, LocalDate until) {
        var rows = query("kind='entry' AND day BETWEEN ? AND ?",from.toString(),until.toString());
        rows.sort(Comparator.comparing(JournalStore::when).reversed());
        return rows;
    }
    static String when(JSONObject row) { return row.optString("day")+" "+row.optString("time"); }

    void snapshot(JSONObject data) {
        JSONObject journal = new JSONObject();
        for (JSONObject item : query("kind!='draft'")) LadData.put(journal,item.optString("id"),item);
        LadData.put(data,"journalVersion",2);
        LadData.put(data,"journal",journal);
    }

    void restore(JSONObject data) {
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            if (!data.optBoolean("journalExcluded")) {
                var rows = decode(data);
                sql.delete("journal_items",null,null);
                for (var row : rows) insert(sql,row);
            }
            LadDatabase.importExtras(sql, data);
            LadDatabase.stripExtras(data);
            data.remove("journalExcluded");
            data.remove("journalVersion");
            data.remove("journalFiles");
            LadData.put(data,"journal",new JSONObject());
            if (!db.writeValue("snapshot",data.toString()) || !db.writeValue("journalMigrated","1"))
                throw new IllegalStateException("Не вдалося відновити дані");
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    void clean() {
        db.getWritableDatabase().delete("journal_items","kind='trash' AND stamp<?",
            new String[]{Long.toString(System.currentTimeMillis()-30L*86400000)});
        Set<String> used = new HashSet<>();
        for (JSONObject row : query(null)) used.addAll(files(row));
        File[] all = folder(context).listFiles();
        if (all != null) for (File file : all)
            if (!used.contains(file.getName()) && file.lastModified() < System.currentTimeMillis()-86400000) file.delete();
    }

    static List<String> files(JSONObject item) {
        List<String> names = new ArrayList<>();
        JSONArray files = item.optJSONArray("media");
        for (int i=0; files!=null && i<files.length(); i++) {
            String name = files.optString(i);
            if (name.matches("[a-f0-9]{64}[.](jpg|png|webp|heic|gif|mp4|webm|mov|m4a|mp3|wav|ogg|aac|3gp|mkv|flac)")) names.add(name);
        }
        return names;
    }

    static File folder(Context context) {
        File dir = new File(context.getFilesDir(),"journal");
        dir.mkdirs();
        return dir;
    }
}

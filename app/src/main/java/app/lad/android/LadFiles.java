package app.lad.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class LadFiles {
    private static final int EXPORT_BACKUP = 170;
    private static final int IMPORT_BACKUP = 171;
    private static final int EXPORT_CSV = 172;
    private static final int MAX_BACKUP_BYTES = 12 * 1024 * 1024;
    private final MainActivity app;
    private final Consumer<JSONObject> restore;
    private final AppExecutors.Serial io = new AppExecutors.Serial(AppExecutors.IO);

    LadFiles(MainActivity app, Consumer<JSONObject> restore) {
        this.app = app;
        this.restore = restore;
    }

    void exportBackup() {
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "Лад-" + LocalDate.now() + ".json"), EXPORT_BACKUP);
    }

    void importBackup() {
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT_BACKUP);
    }

    void exportCsv() {
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, "Лад-" + LocalDate.now() + ".csv"), EXPORT_CSV);
    }

    private void pick(Intent intent, int request) {
        try {
            app.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException error) {
            app.toast("На пристрої немає засобу вибору файлів.");
        }
    }

    boolean handleResult(int requestCode, int resultCode, Intent result) {
        if (requestCode != EXPORT_BACKUP && requestCode != IMPORT_BACKUP && requestCode != EXPORT_CSV) return false;
        if (resultCode != Activity.RESULT_OK || result == null || result.getData() == null) return true;
        Uri file = result.getData();
        if (requestCode != IMPORT_BACKUP && app.diary.locked()) {
            app.diary.access(() -> handleResult(requestCode,resultCode,result)); return true;
        }
        android.content.Context context = app.getApplicationContext();
        io.execute(() -> {
            try {
                if (requestCode == IMPORT_BACKUP) {
                    JSONObject restored = LadData.parse(read(file));
                    deliver(() -> restore.accept(restored));
                } else {
                    JSONObject snapshot = new LadData(context).read();
                    new JournalStore(context).snapshot(snapshot);
                    LadDatabase.get(context).exportExtras(snapshot);
                    write(file, snapshot, requestCode == EXPORT_CSV);
                    deliver(() -> app.toast(requestCode == EXPORT_CSV ? "CSV збережено." : "Резервну копію збережено."));
                }
            } catch (IllegalArgumentException invalidData) {
                deliver(() -> app.toast(invalidData.getMessage()));
            } catch (IOException | SecurityException error) {
                deliver(() -> app.toast(requestCode == IMPORT_BACKUP ? "Не вдалося прочитати файл."
                    : "Не вдалося зберегти файл."));
            }
        });
        return true;
    }

    void close() {
        io.shutdown();
    }

    private void deliver(Runnable action) {
        app.runOnUiThread(() -> {
            if (!app.isDestroyed() && !app.isFinishing()) action.run();
        });
    }

    private String read(Uri file) throws IOException {
        try (var input = app.getContentResolver().openInputStream(file)) {
            if (input == null) throw new IOException("No input stream");
            var contents = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) {
                if (contents.size() + count > MAX_BACKUP_BYTES) {
                    throw new IllegalArgumentException("Файл резервної копії завеликий. Обери файл до 12 МБ.");
                }
                contents.write(buffer, 0, count);
            }
            String json = new String(contents.toByteArray(), StandardCharsets.UTF_8);
            return json.startsWith("\uFEFF") ? json.substring(1) : json;
        }
    }

    private void write(Uri file, JSONObject snapshot, boolean csv) throws IOException {
        var output = app.getContentResolver().openOutputStream(file, "wt");
        if (output == null) throw new IOException("No output stream");
        try (var writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
            if (csv) csv(writer, snapshot);
            else writer.write(snapshot.toString());
        }
    }

    static void csv(Writer writer, JSONObject snapshot) throws IOException {
        writer.write('\uFEFF');
        row(writer, "Тип запису", "Дата", "Назва", "Категорія", "Виконано", "Значення", "Одиниця",
            "Позначені пункти", "Настрій", "Нотатка");
        JSONArray habits = snapshot.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            JSONObject checks = habit.optJSONObject("checks");
            String name = habit.optString("name");
            String category = habit.optString("category");
            String unit = habit.optInt("mode") == 2 ? "хв" : habit.optString("unit");
            List<String> days = sortedKeys(checks);
            if (days.isEmpty()) row(writer, "Звичка", "", name, category, "", "", unit, "", "", habit.optString("note"));
            for (String day : days) {
                JSONObject progress = checks.optJSONObject(day);
                boolean done = progress == null ? checks.optBoolean(day) : progress.optBoolean("done");
                String value = progress == null ? "" : progress.optString("value");
                String items = progress == null || progress.optJSONArray("items") == null
                    ? "" : progress.optJSONArray("items").toString();
                row(writer, "Звичка", day, name, category, done ? "Так" : "Ні", value, unit, items, "",
                    habit.optString("note"));
            }
        }
        JSONObject journal = snapshot.optJSONObject("journal");
        for (String day : sortedKeys(journal)) {
            JSONObject entry = journal.optJSONObject(day);
            if ("entry".equals(entry.optString("kind")))
                row(writer, "Щоденник", entry.optString("day"), entry.optString("title"), entry.optString("time"),
                    entry.optString("tags"), "", "", "", entry.optString("mood"), entry.optString("text"));
        }
        JSONArray sessions = snapshot.optJSONArray("focusSessions");
        if (sessions != null) {
            for (int i = 0; i < sessions.length(); i++) {
                JSONObject session = sessions.optJSONObject(i);
                String duration = Long.toString(session.optLong("seconds"));
                row(writer, "Фокус", session.optString("date"), session.optString("name"), "", "", duration,
                    "с", "", "", "");
            }
        }
        JSONArray goals = snapshot.optJSONArray("goals");
        if (goals != null) {
            for (int i = 0; i < goals.length(); i++) {
                JSONObject g = goals.optJSONObject(i);
                if (g == null) continue;
                row(writer, "Ціль", g.optString("due"), g.optString("title"), g.optString("category"),
                    g.optInt("archived") != 0 ? "Архів" : "Активна", "", "", "", "", g.optString("details"));
            }
        }
    }

    private static List<String> sortedKeys(JSONObject values) {
        List<String> keys = new ArrayList<>();
        values.keys().forEachRemaining(keys::add);
        keys.sort(String::compareTo);
        return keys;
    }

    private static void row(Writer output, String... cells) throws IOException {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) output.write(',');
            String value = cells[i];
            int start = 0;
            while (start < value.length() && (Character.isWhitespace(value.charAt(start))
                || Character.isSpaceChar(value.charAt(start)))) start++;
            if ((start < value.length() && "=+-@".indexOf(value.charAt(start)) >= 0)
                || (!value.isEmpty() && "\t\n\r".indexOf(value.charAt(0)) >= 0)) value = "'" + value;
            output.write('"');
            output.write(value.replace("\"", "\"\""));
            output.write('"');
        }
        output.write("\r\n");
    }
}

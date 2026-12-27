package app.lad.android;

import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Швидке додавання природною мовою: «завтра о 7 ранку зарядка 30 хв щодня»
 * перетворюється на чернетку звички або завдання з датою, часом і тривалістю.
 */
final class LadNlp {
    private static final Locale UK = Locale.forLanguageTag("uk");
    private static final String[] WEEKDAYS = {"понеділок", "вівторок", "середу", "четвер", "п’ятницю", "суботу", "неділю"};

    static final class Draft {
        int type;              // 0 — звичка, 1 — завдання
        String name = "";
        LocalDate date = LocalDate.now();
        int minute = -1;       // час нагадування, -1 — не задано
        int duration = 0;      // хвилини (для звички «Час у хвилинах»)
        int days = 127;        // маска Пн..Нд
        boolean recurring;     // чи знайдено явне повторення
        String category = "";
        int priority;          // 0..2
        List<String> notes = new ArrayList<>(); // що розпізнано — для підтвердження
    }

    private LadNlp() {}

    static Draft parse(String input, List<String> categories) {
        Draft draft = new Draft();
        String text = " " + input.toLowerCase(UK).replace('ё', 'є') + " ";

        draft.type = text.contains("звичк") || text.contains("привичк") || text.contains("рутин") ? 0 : 1;

        // Тривалість: «30 хв», «півгодини», «2 години», «1 год 30 хв».
        Matcher half = Pattern.compile("півгодини|пів години").matcher(text);
        if (half.find()) {
            draft.duration = 30;
            text = text.replace(half.group(), " ");
            draft.notes.add("тривалість 30 хв");
        }
        Matcher hours = Pattern.compile("(\\d{1,2})\\s*(год|годин|години|г)[а-я]*").matcher(text);
        if (hours.find()) {
            draft.duration += Integer.parseInt(hours.group(1)) * 60;
            text = text.replace(hours.group(), " ");
            draft.notes.add("тривалість " + hours.group(1) + " год");
        }
        Matcher minutes = Pattern.compile("(\\d{1,3})\\s*(хв|хвилин|хвилини|мин)[а-я]*").matcher(text);
        if (minutes.find()) {
            draft.duration += Integer.parseInt(minutes.group(1));
            text = text.replace(minutes.group(), " ");
            draft.notes.add("тривалість " + minutes.group(1) + " хв");
        }

        // Дата: сьогодні/завтра/післязавтра/через N днів/день тижня/дата.
        if (takeAny(text, "післязавтра", "після завтра")) {
            draft.date = draft.date.plusDays(2);
            text = removeAny(text, "післязавтра", "після завтра");
            draft.notes.add("післязавтра");
        } else if (takeAny(text, "завтра")) {
            draft.date = draft.date.plusDays(1);
            text = removeAny(text, "завтра");
            draft.notes.add("завтра");
        } else if (takeAny(text, "сьогодні", "сьогодни")) {
            text = removeAny(text, "сьогодні", "сьогодни");
            draft.notes.add("сьогодні");
        }
        Matcher inDays = Pattern.compile("через\\s*(\\d{1,3})\\s*(дн|день|дні|днів)[а-я]*").matcher(text);
        if (inDays.find()) {
            draft.date = draft.date.plusDays(Integer.parseInt(inDays.group(1)));
            text = text.replace(inDays.group(), " ");
            draft.notes.add("через " + inDays.group(1) + " дн.");
        }
        for (int i = 0; i < WEEKDAYS.length; i++) {
            for (String prefix : new String[]{"у ", "в ", "що", "по "}) {
                String needle = prefix + WEEKDAYS[i];
                if (text.contains(needle)) {
                    draft.date = nextWeekday(draft.date, i + 1);
                    text = text.replace(needle, " ");
                    draft.notes.add("у " + WEEKDAYS[i]);
                    i = WEEKDAYS.length;
                    break;
                }
            }
        }
        Matcher slash = Pattern.compile("(\\d{1,2})[.\\-/](\\d{1,2})([.\\-/](\\d{2,4}))?").matcher(text);
        if (slash.find()) {
            try {
                int day = Integer.parseInt(slash.group(1));
                int month = Integer.parseInt(slash.group(2));
                int year = slash.group(4) == null ? draft.date.getYear() : normalizeYear(Integer.parseInt(slash.group(4)));
                draft.date = LocalDate.of(year, month, day);
                text = text.replace(slash.group(), " ");
                draft.notes.add(draft.date.toString());
            } catch (java.time.DateTimeException ignored) {
            }
        }

        // Час: «о 7», «о 7:30», «о 19 ранку/вечора», «вранці/вдень/ввечері/вночі».
        Matcher clock = Pattern.compile("[оув]\\s*(\\d{1,2})(?::(\\d{2}))?").matcher(text);
        Matcher bare = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\b").matcher(text);
        if (clock.find()) {
            int hour = Integer.parseInt(clock.group(1));
            int minute = clock.group(2) == null ? 0 : Integer.parseInt(clock.group(2));
            String tail = text.substring(clock.end());
            if (hour <= 12 && (tail.contains("вечор") || tail.contains("дня") && hour != 12)) hour += 12;
            if (hour <= 23 && minute <= 59) {
                draft.minute = hour * 60 + minute;
                text = text.replace(clock.group(), " ");
                draft.notes.add("час " + String.format(UK, "%02d:%02d", hour, minute));
            }
        } else if (bare.find()) {
            int hour = Integer.parseInt(bare.group(1));
            int minute = Integer.parseInt(bare.group(2));
            if (hour <= 23 && minute <= 59) {
                draft.minute = hour * 60 + minute;
                text = text.replace(bare.group(), " ");
                draft.notes.add("час " + String.format(UK, "%02d:%02d", hour, minute));
            }
        } else if (takeAny(text, "вранці", "ранку зранку")) {
            draft.minute = 8 * 60;
            draft.notes.add("вранці (08:00)");
        } else if (takeAny(text, "вдень", "удень")) {
            draft.minute = 13 * 60;
            draft.notes.add("вдень (13:00)");
        } else if (takeAny(text, "ввечері", "увечері", "вечером", "вечора")) {
            draft.minute = 19 * 60;
            draft.notes.add("вечері (19:00)");
        }

        // Повторення.
        if (takeAny(text, "щодня", "кожен день", "кожного дня", "щоденно")) {
            draft.days = 127;
            draft.recurring = true;
            draft.type = 0;
            draft.notes.add("щодня");
        } else if (takeAny(text, "по буднях", "у будні", "в будні")) {
            draft.days = 31;
            draft.recurring = true;
            draft.type = 0;
            draft.notes.add("по буднях");
        } else if (takeAny(text, "по вихідних", "у вихідні", "на вихідних")) {
            draft.days = 96;
            draft.recurring = true;
            draft.type = 0;
            draft.notes.add("по вихідних");
        } else {
            int mask = 0;
            for (int i = 0; i < WEEKDAYS.length; i++) {
                if (text.contains("що" + WEEKDAYS[i]) || text.contains("по " + WEEKDAYS[i] + "ах")
                    || text.contains("по " + WEEKDAYS[i] + "ам")) {
                    mask |= 1 << i;
                }
            }
            if (mask != 0) {
                draft.days = mask;
                draft.recurring = true;
                draft.type = 0;
                draft.notes.add("повторюється");
            }
        }

        // Пріоритет.
        if (takeAny(text, "терміново", "важливо", "!!")) {
            draft.priority = 2;
            draft.notes.add("високий пріоритет");
        }

        // Категорія: точний збіг назви всередині тексту.
        if (categories != null) for (String category : categories) {
            if (!category.isEmpty() && text.contains(category.toLowerCase(UK))) {
                draft.category = category;
                text = text.replace(category.toLowerCase(UK), " ");
                draft.notes.add("категорія " + category);
                break;
            }
        }

        // Решта — назва.
        String name = text.replaceAll("[оув]\\s*$", " ").replaceAll("\\s+", " ").trim();
        name = name.replaceAll("^[,.;:а-я]?\\s*", "").trim();
        if (name.length() < 2) name = input.trim();
        name = name.replaceAll("^[,.;:]\\s*|[,.;:]\\s*$", "").trim();
        draft.name = capitalize(name.isEmpty() ? input.trim() : name);
        return draft;
    }

    private static boolean takeAny(String text, String... needles) {
        for (String needle : needles) if (text.contains(needle)) return true;
        return false;
    }

    private static String removeAny(String text, String... needles) {
        for (String needle : needles) text = text.replace(needle, " ");
        return text;
    }

    private static int normalizeYear(int year) {
        if (year < 100) return 2000 + year;
        return year;
    }

    private static LocalDate nextWeekday(LocalDate from, int weekday) {
        LocalDate result = from.plusDays(1);
        while (result.getDayOfWeek().getValue() != weekday) result = result.plusDays(1);
        return result;
    }

    private static String capitalize(String value) {
        if (value.isEmpty()) return value;
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    /** Діалог підтвердження розпізнаного тексту; створює звичку або завдання. */
    static void confirm(MainActivity app, String input) {
        List<String> categories = new ArrayList<>();
        JSONArray habits = app.data.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            String category = habits.optJSONObject(i).optString("category");
            if (!category.isEmpty() && !categories.contains(category)) categories.add(category);
        }
        Draft draft = parse(input, categories);
        LinearLayout body = app.dialogBody();
        EditText name = app.field(body, "Назва", draft.name, false);
        app.space(body, 4);
        final int[] type = {draft.type};
        LocalDate[] date = {draft.date};
        int[] minute = {draft.minute};
        TextView typeLine = app.label("", 14, app.INK, true);
        TextView dateLine = app.label("", 14, app.INK, false);
        TextView timeLine = app.label("", 14, app.INK, false);
        Runnable refresh = () -> {
            typeLine.setText(type[0] == 0 ? "Тип: звичка" : "Тип: завдання");
            dateLine.setText("Дата: " + date[0] + " (натисни, щоб змінити)");
            timeLine.setText("Нагадування: " + (minute[0] < 0 ? "— (натисни, щоб додати)" : clock(minute[0])));
        };
        typeLine.setOnClickListener(view -> {
            type[0] = 1 - type[0];
            refresh.run();
        });
        dateLine.setOnClickListener(view -> app.pickDate(date[0], chosen -> {
            date[0] = chosen;
            refresh.run();
        }));
        timeLine.setOnClickListener(view -> {
            LocalTime initial = minute[0] < 0 ? LocalTime.of(9, 0) : LocalTime.of(minute[0] / 60, minute[0] % 60);
            new android.app.TimePickerDialog(app, (picker, hour, min) -> {
                minute[0] = hour * 60 + min;
                refresh.run();
            }, initial.getHour(), initial.getMinute(), true).show();
        });
        app.chip(typeLine);
        app.chip(dateLine);
        app.chip(timeLine);
        body.addView(typeLine);
        app.space(body, 5);
        body.addView(dateLine);
        app.space(body, 5);
        body.addView(timeLine);
        app.space(body, 10);
        if (draft.duration > 0) body.addView(app.label("Тривалість: " + draft.duration + " хв", 13, app.INK, false));
        if (!draft.category.isEmpty()) body.addView(app.label("Категорія: " + draft.category, 13, app.INK, false));
        if (draft.recurring) body.addView(app.label("Розклад: " + daysLabel(draft.days), 13, app.INK, false));
        if (!draft.notes.isEmpty()) body.addView(app.label("Розпізнано: " + String.join(", ", draft.notes), 12, app.MUTED, false));
        refresh.run();

        com.google.android.material.dialog.MaterialAlertDialogBuilder builder =
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(app).setTitle("Швидке додавання")
                .setView(app.scrollDialog(body)).setNegativeButton("Скасувати", null);
        builder.setPositiveButton("Створити", null);
        androidx.appcompat.app.AlertDialog dialog = builder.show();
        app.styleDialog(dialog);
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty()) {
                name.setError("Введи назву");
                return;
            }
            if (type[0] == 0) createHabit(app, draft, title, date[0], minute[0]);
            else createTask(app, draft, title, date[0]);
            dialog.dismiss();
        });
    }

    private static void createHabit(MainActivity app, Draft draft, String title, LocalDate start, int minute) {
        JSONObject habit = new JSONObject();
        LadData.put(habit, "id", UUID.randomUUID().toString());
        LadData.put(habit, "name", title);
        LadData.put(habit, "note", "");
        LadData.put(habit, "category", draft.category);
        LadData.put(habit, "routine", false);
        LadData.put(habit, "priority", draft.priority);
        LadData.put(habit, "icon", 0);
        LadData.put(habit, "color", 0);
        if (draft.duration > 0) {
            LadData.put(habit, "mode", 2);
            LadData.put(habit, "target", draft.duration);
            LadData.put(habit, "unit", "хв");
            LadData.put(habit, "limit", false);
        } else {
            LadData.put(habit, "mode", 0);
        }
        boolean daily = draft.days == 127;
        LadData.put(habit, "schedule", 0);
        LadData.put(habit, "days", draft.days);
        LadData.put(habit, "flexible", false);
        LadData.put(habit, "start", start.toString());
        LadData.put(habit, "end", "");
        LadData.put(habit, "checks", new JSONObject());
        LadData.put(habit, "extraGoals", new JSONObject());
        if (minute >= 0) {
            JSONObject reminder = new JSONObject();
            LadData.put(reminder, "id", UUID.randomUUID().toString());
            LadData.put(reminder, "minute", minute);
            LadData.put(reminder, "kind", 1);
            LadData.put(reminder, "days", 127);
            LadData.put(reminder, "advance", 0);
            LadData.put(habit, "reminders", new JSONArray().put(reminder));
            LadData.put(habit, "reminder", minute);
        } else {
            LadData.put(habit, "reminders", new JSONArray());
            LadData.put(habit, "reminder", -1);
        }
        app.data.optJSONArray("habits").put(habit);
        app.commitHabitChanges();
        if (minute >= 0) app.requestHabitNotifications();
        app.toast("Звичку «" + title + "» створено.");
    }

    private static void createTask(MainActivity app, Draft draft, String title, LocalDate date) {
        if (app.lists.length() == 0) {
            app.toast("Підключи Google Tasks, щоб додавати завдання.");
            return;
        }
        JSONObject payload = new JSONObject();
        LadData.put(payload, "title", title);
        app.setTaskDue(payload, date);
        app.writeTask(app.assistantTaskListId(), null, payload, saved -> {
            app.toast(saved ? "Завдання «" + title + "» додано." : "Не вдалося зберегти завдання.");
            app.runOnUiThread(app::render);
        });
    }

    static String clock(int minute) {
        return String.format(UK, "%02d:%02d", minute / 60, minute % 60);
    }

    static String daysLabel(int mask) {
        if (mask == 127) return "щодня";
        if (mask == 31) return "по буднях";
        if (mask == 96) return "по вихідних";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < 7; i++) if ((mask & (1 << i)) != 0) {
            if (result.length() > 0) result.append(", ");
            result.append(HabitPlan.DAYS[i]);
        }
        return result.toString();
    }
}

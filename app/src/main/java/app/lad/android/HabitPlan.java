package app.lad.android;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

final class HabitPlan {
    static final String[] SCHEDULES = {"Дні тижня", "Дати місяця", "Порядковий день тижня",
        "Щороку", "Цикл активності й відпочинку", "Кілька днів за період"};
    static final String[] MODES = {"Так / ні", "Кількість", "Час у хвилинах", "Чекліст"};
    static final String[] PERIODS = {"Тиждень", "Місяць", "Рік"};
    static final String[] DAYS = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд"};
    static final String[] ORDINALS = {"Перший", "Другий", "Третій", "Четвертий", "П’ятий", "Останній"};
    static final String[] PRIORITIES = {"Звичайний", "Середній", "Високий"};
    static final String[] ICONS = {"●", "★", "✦", "◆", "☀", "♥", "♫", "☘", "◈"};
    static final int[] COLORS = {0xFFFF8EB2, 0xFF8BCDFF, 0xFF94DDB9, 0xFFF4C67D, 0xFFD4AEFF};
    static final String[] GOAL_KEYS = {"week", "month", "year", "all", "single"};
    static final String[] GOAL_LABELS = {"Тиждень", "Місяць", "Рік", "За весь час", "За один день"};

    private HabitPlan() {}

    static boolean scheduled(JSONObject habit, LocalDate date) {
        if (!withinDates(habit, date)) return false;
        if (onSchedule(habit, date)) return true;
        if (!habit.optBoolean("flexible") || habit.optInt("schedule") == 5) return false;
        LocalDate start = LocalDate.parse(habit.optString("start"));
        // Stop at the previous scheduled day or a day already used to finish it.
        for (LocalDate previous = date.minusDays(1); !previous.isBefore(start)
                && !previous.isBefore(date.minusDays(1461)); previous = previous.minusDays(1)) {
            if (done(habit, previous)) return false;
            if (onSchedule(habit, previous)) return true;
        }
        return false;
    }

    static boolean withinDates(JSONObject habit, LocalDate date) {
        LocalDate start = LocalDate.parse(habit.optString("start"));
        String until = habit.optString("end");
        return !date.isBefore(start) && (until.isEmpty() || !date.isAfter(LocalDate.parse(until)));
    }

    private static boolean onSchedule(JSONObject habit, LocalDate date) {
        return switch (habit.optInt("schedule")) {
            case 1 -> contains(habit.optJSONArray("monthDays"), date.getDayOfMonth())
                || (date.getDayOfMonth() == date.lengthOfMonth() && contains(habit.optJSONArray("monthDays"), 32));
            case 2 -> date.getDayOfWeek().getValue() == habit.optInt("weekday", 1)
                && (habit.optInt("ordinal", 1) == 6 ? date.plusWeeks(1).getMonth() != date.getMonth()
                    : (date.getDayOfMonth() - 1) / 7 + 1 == habit.optInt("ordinal", 1));
            case 3 -> {
                JSONArray dates = habit.optJSONArray("annualDays");
                yield dates != null ? contains(dates, MonthDay.from(date).toString())
                    : date.getMonthValue() == habit.optInt("month", 1) && date.getDayOfMonth() == habit.optInt("monthDay", 1);
            }
            case 4 -> {
                int active = habit.optInt("active", 1);
                int rest = habit.optInt("rest", 1);
                yield ChronoUnit.DAYS.between(LocalDate.parse(habit.optString("start")), date) % (active + rest) < active;
            }
            case 5 -> true;
            default -> (habit.optInt("days", 127) & (1 << (date.getDayOfWeek().getValue() - 1))) != 0;
        };
    }

    static LocalDate periodStart(int period, LocalDate day) {
        return switch (period) {
            case 1 -> day.withDayOfMonth(1);
            case 2 -> day.withDayOfYear(1);
            default -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        };
    }

    static LocalDate nextPeriod(int period, LocalDate first) {
        return switch (period) {
            case 1 -> first.plusMonths(1);
            case 2 -> first.plusYears(1);
            default -> first.plusWeeks(1);
        };
    }

    static int periodCount(JSONObject habit, LocalDate day) {
        int period = habit.optInt("period");
        LocalDate first = periodStart(period, day);
        LocalDate end = nextPeriod(period, first);
        int count = 0;
        for (LocalDate date = first; date.isBefore(end); date = date.plusDays(1)) {
            if (done(habit, date)) count++;
        }
        return count;
    }

    static boolean needsReminder(JSONObject habit, LocalDate day) {
        return scheduled(habit, day) && !done(habit, day)
            && (habit.optInt("schedule") != 5 || periodCount(habit, day) < habit.optInt("quota", 1));
    }

    static boolean done(JSONObject habit, LocalDate date) {
        JSONObject checks = habit.optJSONObject("checks");
        Object value = checks.opt(date.toString());
        return value instanceof JSONObject entry ? entry.optBoolean("done") : Boolean.TRUE.equals(value);
    }

    static JSONObject entry(JSONObject habit, LocalDate date) {
        return habit.optJSONObject("checks").optJSONObject(date.toString());
    }

    /** Позначає день «перенесеним»: день не рахується ні виконаним, ні пропущеним у статистиці. */
    static void setSkipped(JSONObject habit, LocalDate day) {
        JSONObject entry = new JSONObject();
        LadData.put(entry, "done", false);
        LadData.put(entry, "skip", true);
        JSONObject previous = entry(habit, day);
        if (previous != null && !previous.optString("note").isEmpty()) {
            LadData.put(entry, "note", previous.optString("note"));
        }
        LadData.put(habit.optJSONObject("checks"), day.toString(), entry);
    }

    static boolean skipped(JSONObject habit, LocalDate day) {
        JSONObject entry = entry(habit, day);
        return entry != null && entry.optBoolean("skip") && !done(habit, day);
    }

    static void setProgress(JSONObject habit, LocalDate day, double value, JSONArray items) {
        JSONObject entry = entry(habit, day);
        if (entry == null) entry = new JSONObject();
        int mode = habit.optInt("mode");
        boolean done;
        if (mode == 3) {
            JSONArray checklist = habit.optJSONArray("checklist");
            int completed = 0;
            if (checklist != null) for (int i = 0; i < checklist.length(); i++) {
                if (contains(items, checklist.optString(i))) completed++;
            }
            int minimum = habit.optInt("checklistMinimum");
            done = checklist != null && checklist.length() > 0
                && completed >= (minimum > 0 ? minimum : checklist.length());
            LadData.put(entry, "items", items);
        } else {
            double target = habit.optDouble("target", 1);
            done = habit.optBoolean("limit") ? value <= target : value >= target;
            LadData.put(entry, "value", value);
        }
        LadData.put(entry, "done", done);
        LadData.put(habit.optJSONObject("checks"), day.toString(), entry);
    }

    static void setBinary(JSONObject habit, LocalDate day, Boolean done, String note) {
        JSONObject checks = habit.optJSONObject("checks");
        if (done == null && note.isEmpty()) {
            checks.remove(day.toString());
            return;
        }
        JSONObject entry = new JSONObject();
        if (done != null) LadData.put(entry, "done", done);
        if (!note.isEmpty()) LadData.put(entry, "note", note);
        LadData.put(checks, day.toString(), entry);
    }

    static boolean hasResult(JSONObject habit, LocalDate day) {
        Object value = habit.optJSONObject("checks").opt(day.toString());
        return value instanceof Boolean || value instanceof JSONObject entry && entry.has("done");
    }

    static double recordedValue(JSONObject habit, LocalDate date) {
        if (habit.optInt("mode") == 1 || habit.optInt("mode") == 2) {
            JSONObject entry = entry(habit, date);
            return entry == null ? 0 : entry.optDouble("value", 0);
        }
        return done(habit, date) ? 1 : 0;
    }

    static double total(JSONObject habit, LocalDate from, LocalDate until) {
        double total = 0;
        var dates = habit.optJSONObject("checks").keys();
        while (dates.hasNext()) {
            String key = dates.next();
            try {
                LocalDate date = LocalDate.parse(key);
                if ((from == null || !date.isBefore(from)) && !date.isAfter(until)) total += recordedValue(habit, date);
            } catch (java.time.format.DateTimeParseException ignored) {
                // Old backups can contain an unrecognized date key.
            }
        }
        return total;
    }

    static boolean contains(JSONArray values, int value) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++) if (values.optInt(i) == value) return true;
        return false;
    }

    static boolean contains(JSONArray values, String value) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++) if (value.equals(values.optString(i))) return true;
        return false;
    }

    static String number(double value) {
        return value == Math.rint(value) ? String.format(Locale.ROOT, "%.0f", value)
            : new java.text.DecimalFormat("0.##").format(value);
    }

    static String description(JSONObject habit, LocalDate date) {
        return switch (habit.optInt("schedule")) {
            case 1 -> "Дати місяця · " + habit.optJSONArray("monthDays").toString()
                .replace("[", "").replace("]", "").replace(",", ", ").replace("32", "ост. день");
            case 2 -> ORDINALS[habit.optInt("ordinal", 1) - 1] + " · " + DAYS[habit.optInt("weekday", 1) - 1];
            case 3 -> {
                JSONArray dates = habit.optJSONArray("annualDays");
                if (dates == null) yield String.format(Locale.ROOT, "Щороку · %02d.%02d", habit.optInt("monthDay"), habit.optInt("month"));
                yield "Щороку · " + dates.length() + " дат";
            }
            case 4 -> habit.optInt("active") + " дн. активності · " + habit.optInt("rest") + " дн. перерви";
            case 5 -> periodCount(habit, date) + "/" + habit.optInt("quota") + " · "
                + PERIODS[habit.optInt("period")].toLowerCase(Locale.forLanguageTag("uk"));
            default -> {
                int mask = habit.optInt("days", 127);
                StringBuilder result = new StringBuilder();
                for (int i = 0; i < 7; i++) if ((mask & (1 << i)) != 0) {
                    if (result.length() > 0) result.append(", ");
                    result.append(DAYS[i]);
                }
                yield mask == 127 ? "Щодня" : result.toString();
            }
        };
    }
}

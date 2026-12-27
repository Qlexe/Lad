package app.lad.android;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Вкладка «Статистика»: річна теплова карта виконання, стрики з заморожуванням,
 * тренди по місяцях, вплив категорій і пріоритетів, зв'язка звичок із настроєм.
 */
final class LadStats {
    private static final String FREEZE = "🧊";
    private static final int FREEZES_PER_MONTH = 2;
    private static final int[] HEAT_COLORS = {0xFFE7EEDC, 0xFFB9D6BE, 0xFF7DB68B, 0xFF4C9463, 0xFF2D624C};
    private static final Locale UK = Locale.forLanguageTag("uk");

    private LadStats() {}

    static void render(MainActivity app, LinearLayout body) {
        if (app.diary.stats.render(body)) return;
        JSONObject data = app.data;
        JSONArray habits = active(data);
        LinearLayout heat = app.card(body, "Рік виконання");
        int weeks = 26;
        HeatmapView map = new HeatmapView(app, data, habits, weeks);
        heat.addView(map, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            app.dp(18) + 7 * app.dp(17) + app.dp(6)));
        space(app, heat, 8);
        legend(app, heat);
        LinearLayout streaks = app.card(body, "Серії днів");
        buildStreaks(app, streaks, habits);
        LinearLayout trends = app.card(body, "Останні 6 місяців");
        buildTrends(app, trends, habits);
        LinearLayout impact = app.card(body, "Що впливає на виконання");
        buildImpact(app, impact, habits);

        space(app, body, 10);
    }

    private static void legend(MainActivity app, LinearLayout panel) {
        LinearLayout legendRow = app.row();
        legendRow.addView(app.label("Менше", 12, app.MUTED, false));
        for (int color : HEAT_COLORS) {
            View cell = new View(app);
            cell.setBackground(app.shape(color, 4));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(app.dp(14), app.dp(14));
            params.setMargins(app.dp(5), 0, app.dp(5), 0);
            legendRow.addView(cell, params);
        }
        legendRow.addView(app.label("Більше", 12, app.MUTED, false));
        panel.addView(legendRow);
    }

    // ---------- Стики й заморожування ----------

    private static void buildStreaks(MainActivity app, LinearLayout panel, JSONArray habits) {
        boolean any = false;
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null) continue;
            int[] streak = streak(habit, LocalDate.now());
            if (streak[2] == 0) continue; // ще жодного виконаного дня
            any = true;
            LocalDate freezeDay = freezeCandidate(habit);
            LinearLayout line = app.row();
            LinearLayout labels = app.column();
            labels.addView(app.label(habit.optString("name"), 16, app.INK, true));
            labels.addView(app.label("Серія: " + streak[0] + " · Рекорд: " + streak[1], 13, app.MUTED, false));
            line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            if (freezeDay != null && freezesThisMonth(habit) < FREEZES_PER_MONTH) {
                line.addView(app.action("🧊 Заморозити", () -> {
                    JSONObject previous = HabitPlan.entry(habit, freezeDay);
                    String note = previous == null ? "" : previous.optString("note").replace(FREEZE, "").trim();
                    String merged = (FREEZE + (note.isEmpty() ? "" : " " + note)).trim();
                    HabitPlan.setBinary(habit, freezeDay, Boolean.TRUE, merged);
                    app.commitHabitChanges();
                    app.toast("День заморожено — серія не зламана.");
                }), new LinearLayout.LayoutParams(-2, -2));
            }
            panel.addView(line);
            space(app, panel, 8);
        }
        if (!any) panel.addView(app.label("Виконуй звички — тут з’являться серії днів.", 15, app.MUTED, false));
        space(app, panel, 4);
        panel.addView(app.label("🧊 Заморожування зберігає серію, якщо день пропущено (до "
            + FREEZES_PER_MONTH + " на місяць на звичку).", 12, app.MUTED, false));
    }

    /** повертає [0]=поточний стрик, [1]=рекорд, [2]=всього виконаних запланованих днів */
    private static int[] streak(JSONObject habit, LocalDate today) {
        LocalDate start = LocalDate.parse(habit.optString("start"));
        int current = 0;
        // Сьогодні, виконане чи ні, не ламає серію — рахуємо з учора.
        if (HabitPlan.scheduled(habit, today) && HabitPlan.done(habit, today)) current++;
        LocalDate cursor = today.minusDays(1);
        while (!cursor.isBefore(start) && cursor.isAfter(today.minusDays(1095))) {
            if (!HabitPlan.scheduled(habit, cursor)) {
                cursor = cursor.minusDays(1);
                continue;
            }
            if (HabitPlan.done(habit, cursor)) {
                current++;
            } else if (!HabitPlan.skipped(habit, cursor)) {
                break; // перенесений день не ламає серію
            }
            cursor = cursor.minusDays(1);
        }
        int best = 0;
        int run = 0;
        int total = 0;
        for (LocalDate day = start; !day.isAfter(today); day = day.plusDays(1)) {
            if (!HabitPlan.scheduled(habit, day)) continue;
            if (HabitPlan.done(habit, day)) {
                run++;
                total++;
                best = Math.max(best, run);
            } else if (!HabitPlan.skipped(habit, day)) run = 0;
        }
        return new int[]{current, Math.max(best, current), total};
    }

    private static LocalDate freezeCandidate(JSONObject habit) {
        LocalDate today = LocalDate.now();
        for (int back = 1; back <= 3; back++) {
            LocalDate day = today.minusDays(back);
            if (HabitPlan.scheduled(habit, day) && !HabitPlan.done(habit, day) && !HabitPlan.skipped(habit, day)) return day;
        }
        return null;
    }

    private static int freezesThisMonth(JSONObject habit) {
        YearMonth month = YearMonth.now();
        int count = 0;
        var keys = habit.optJSONObject("checks").keys();
        while (keys.hasNext()) {
            String key = keys.next();
            try {
                LocalDate day = LocalDate.parse(key);
                if (!YearMonth.from(day).equals(month)) continue;
                JSONObject entry = habit.optJSONObject("checks").optJSONObject(key);
                if (entry != null && entry.optString("note").contains(FREEZE)) count++;
            } catch (java.time.format.DateTimeParseException ignored) {
            }
        }
        return count;
    }

    // ---------- Тренди місяців ----------

    private static void buildTrends(MainActivity app, LinearLayout panel, JSONArray habits) {
        LinearLayout bars = app.row();
        YearMonth now = YearMonth.now();
        for (int back = 5; back >= 0; back--) {
            YearMonth month = now.minusMonths(back);
            int percent = monthRate(habits, month);
            LinearLayout bar = app.column();
            bar.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            View fill = new View(app);
            fill.setBackground(app.shape(app.GREEN, 6));
            int height = Math.max(app.dp(3), app.dp(Math.round(percent / 100f * 90)));
            bar.addView(fill, new LinearLayout.LayoutParams(app.dp(22), height));
            space(app, bar, 4);
            bar.addView(app.label(month.getMonth().getDisplayName(TextStyle.NARROW, UK), 12, app.MUTED, true),
                new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMargins(app.dp(4), 0, app.dp(4), 0);
            bars.addView(bar, params);
        }
        panel.addView(bars);
        space(app, panel, 6);
        panel.addView(app.label("Відсоток виконання запланованих звичок за місяць.", 12, app.MUTED, false));
    }

    private static int monthRate(JSONArray habits, YearMonth month) {
        int planned = 0;
        int done = 0;
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null) continue;
            for (LocalDate day = month.atDay(1); !day.isAfter(month.atEndOfMonth()); day = day.plusDays(1)) {
                if (!HabitPlan.scheduled(habit, day) || HabitPlan.skipped(habit, day)) continue;
                planned++;
                if (HabitPlan.done(habit, day)) done++;
            }
        }
        return planned == 0 ? 0 : Math.round(done * 100f / planned);
    }

    // ---------- Вплив категорій і пріоритетів ----------

    private static void buildImpact(MainActivity app, LinearLayout panel, JSONArray habits) {
        LocalDate from = LocalDate.now().minusDays(29);
        LocalDate until = LocalDate.now();
        Map<String, int[]> byCategory = new LinkedHashMap<>();
        Map<Integer, int[]> byPriority = new LinkedHashMap<>();
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null) continue;
            String category = habit.optString("category").isEmpty() ? "Без категорії" : habit.optString("category");
            for (LocalDate day = from; !day.isAfter(until); day = day.plusDays(1)) {
                if (!HabitPlan.scheduled(habit, day) || HabitPlan.skipped(habit, day)) continue;
                int[] cat = byCategory.computeIfAbsent(category, key -> new int[2]);
                cat[0]++;
                if (HabitPlan.done(habit, day)) cat[1]++;
                int[] pri = byPriority.computeIfAbsent(habit.optInt("priority"), key -> new int[2]);
                pri[0]++;
                if (HabitPlan.done(habit, day)) pri[1]++;
            }
        }
        if (byCategory.isEmpty()) {
            panel.addView(app.label("Поки немає даних за 30 днів.", 15, app.MUTED, false));
            return;
        }
        panel.addView(app.label("Категорії (30 днів)", 14, app.INK, true));
        space(app, panel, 4);
        List<Map.Entry<String, int[]>> categories = new ArrayList<>(byCategory.entrySet());
        categories.sort((a, b) -> rate(b.getValue()) - rate(a.getValue()));
        for (Map.Entry<String, int[]> entry : categories) {
            impactRow(app, panel, entry.getKey(), entry.getValue(), app.GREEN);
        }
        space(app, panel, 8);
        panel.addView(app.label("Пріоритети (30 днів)", 14, app.INK, true));
        space(app, panel, 4);
        for (int priority = HabitPlan.PRIORITIES.length - 1; priority >= 0; priority--) {
            int[] stats = byPriority.get(priority);
            if (stats == null) continue;
            impactRow(app, panel, HabitPlan.PRIORITIES[priority], stats, app.MUTED);
        }
    }

    private static int rate(int[] stats) {
        return stats[0] == 0 ? 0 : Math.round(stats[1] * 100f / stats[0]);
    }

    private static void impactRow(MainActivity app, LinearLayout panel, String title, int[] stats, int color) {
        int percent = rate(stats);
        LinearLayout line = app.row();
        TextView name = app.label(title, 15, app.INK, false);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(app.label(percent + "%", 15, color, true), new LinearLayout.LayoutParams(-2, -2));
        panel.addView(line);
        space(app, panel, 3);
        LinearLayout track = app.row();
        track.setBackground(app.shape(app.SOFT, 4));
        View fill = new View(app);
        fill.setBackground(app.shape(color, 4));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, Math.max(percent, 0.5f)));
        track.addView(new View(app), new LinearLayout.LayoutParams(0, -1, Math.max(100 - percent, 0.5f)));
        panel.addView(track, new LinearLayout.LayoutParams(-1, app.dp(6)));
        space(app, panel, 6);
    }

    // ---------- Зв'язка звичок із настроєм ----------

    private static String percent(double value) {
        return Math.round(Math.abs(value) * 100) + "%";
    }

    static JSONArray active(JSONObject data) {
        JSONArray source = data.optJSONArray("habits");
        JSONArray result = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject habit = source.optJSONObject(i);
            if (habit != null && !habit.optBoolean("archived")) result.put(habit);
        }
        return result;
    }

    private static void space(MainActivity app, LinearLayout parent, int amount) {
        parent.addView(new View(app), new ViewGroup.LayoutParams(1, app.dp(amount)));
    }

    /** Сітка тижнів: щільність виконання запланованих звичок за день. */
    private static final class HeatmapView extends View {
        private final MainActivity app;
        private final int[][] levels;
        private final String[] monthLabels;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

        HeatmapView(MainActivity app, JSONObject data, JSONArray habits, int weeks) {
            super(app);
            this.app = app;
            levels = new int[weeks][7];
            monthLabels = new String[weeks];
            LocalDate thisMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate firstMonday = thisMonday.minusWeeks(weeks - 1L);
            String lastMonth = "";
            for (int week = 0; week < weeks; week++) {
                for (int dayIndex = 0; dayIndex < 7; dayIndex++) {
                    LocalDate day = firstMonday.plusWeeks(week).plusDays(dayIndex);
                    levels[week][dayIndex] = day.isAfter(LocalDate.now()) ? -1 : dayLevel(habits, day);
                }
                String month = firstMonday.plusWeeks(week).getMonth().getDisplayName(TextStyle.SHORT, UK);
                if (!month.equals(lastMonth)) {
                    monthLabels[week] = month;
                    lastMonth = month;
                }
            }
        }

        private int dayLevel(JSONArray habits, LocalDate day) {
            int planned = 0;
            int done = 0;
            for (int i = 0; i < habits.length(); i++) {
                JSONObject habit = habits.optJSONObject(i);
                if (habit == null) continue;
                if (!HabitPlan.scheduled(habit, day) || HabitPlan.skipped(habit, day)) continue;
                planned++;
                if (HabitPlan.done(habit, day)) done++;
            }
            if (planned == 0) return 0;
            float ratio = done / (float) planned;
            return ratio <= 0 ? 0 : ratio < 0.34f ? 1 : ratio < 0.67f ? 2 : ratio < 1f ? 3 : 4;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int cell = app.dp(14);
            int gap = app.dp(3);
            text.setTextSize(app.dp(11));
            text.setColor(app.MUTED);
            for (int week = 0; week < levels.length; week++) {
                int x = week * (cell + gap);
                if (monthLabels[week] != null) canvas.drawText(monthLabels[week], x, app.dp(11), text);
                for (int dayIndex = 0; dayIndex < 7; dayIndex++) {
                    int level = levels[week][dayIndex];
                    if (level < 0) continue;
                    paint.setColor(HEAT_COLORS[level]);
                    int y = app.dp(18) + dayIndex * (cell + gap);
                    canvas.drawRoundRect(x, y, x + cell, y + cell, app.dp(4), app.dp(4), paint);
                }
            }
        }
    }
}

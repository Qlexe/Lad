package app.lad.android;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

final class CalendarUi {

    private final MainActivity app;
    private final Map<LocalDate, Integer> calendarWorkload = new LinkedHashMap<>();

    CalendarUi(MainActivity app) { this.app = app; }

    void clearWorkload() { calendarWorkload.clear(); }

    void reset() {
        calendarToday = LocalDate.now();
        weekStart = calendarToday.minusDays(1);
        monthMode = false;
    }

    boolean updateToday() {
        LocalDate today = LocalDate.now();
        if (today.equals(calendarToday)) return false;
        calendarToday = today;
        weekStart = today.minusDays(1);
        if (!monthMode) app.selectCalendarDay(today);
        return true;
    }

    private LocalDate calendarToday = LocalDate.now();
    private LocalDate weekStart = calendarToday.minusDays(1);
    private boolean monthMode;

    void render(LinearLayout body, LocalDate day) {
        app.dailyFocus.clearCard();
        calendarWorkload.clear();
        if (day.isBefore(weekStart) || day.isAfter(weekStart.plusDays(6))) weekStart = day.minusDays(1);
        Consumer<LocalDate> select = next -> {
            if (next.equals(LocalDate.now())) weekStart = next.minusDays(1);
            app.selectCalendarDay(next);
            body.removeAllViews();
            render(body, next);
        };
        java.util.function.IntConsumer move = step -> {
            if (!monthMode) weekStart = weekStart.plusWeeks(step);
            select.accept(monthMode ? day.plusMonths(step) : day.plusWeeks(step));
        };
        Runnable toggle = () -> {
            android.transition.TransitionManager.beginDelayedTransition(body,
                new android.transition.AutoTransition().setDuration(100));
            monthMode = !monthMode;
            body.removeViewAt(0);
            drawCalendar(body, day, select, move);
        };
        calendarToggle = toggle;
        drawCalendar(body, day, select, move);
        if (app.glass.enabled && day.equals(LocalDate.now())
                && app.prefs().getBoolean(FocusStore.ADAPTIVE, true)) {
            app.space(body, 12);
            app.dailyFocus.windowCard(body);
        }
        app.calendarDetails(body, day);
        app.diary.day(body, day);
    }

    private Runnable calendarToggle;

    private void drawCalendar(LinearLayout body, LocalDate day, Consumer<LocalDate> select,
                              java.util.function.IntConsumer move) {
        LocalDate first = CalendarPanel.first(day, weekStart, monthMode);
        int count = CalendarPanel.count(day, monthMode);
        LocalDate last = first.plusDays(count - 1);
        prepareCalendarWorkload(first, last);
        CalendarPanel panel = new CalendarPanel(app, move, calendarToggle);
        panel.expanded = monthMode;
        body.addView(panel, 0);
        LinearLayout heading = app.row();
        panel.addView(heading);
        View back = app.iconButton(R.drawable.lad_chevron_left,
            monthMode ? "Попередній місяць" : "Попередній тиждень", false, () -> move.accept(-1));
        View forward = app.iconButton(R.drawable.lad_chevron_right,
            monthMode ? "Наступний місяць" : "Наступний тиждень", false, () -> move.accept(1));
        heading.addView(back, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        Button title = app.action(day.format(JournalUi.MONTH), calendarToggle);
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setOnLongClickListener(v -> { app.pickDate(day, select); return true; });
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (!day.equals(LocalDate.now())) heading.addView(app.action("Сьогодні", () -> select.accept(LocalDate.now())));
        heading.addView(forward, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        ArrayList<Runnable> updates = new ArrayList<>();
        app.habitsUi.calendarGrid(panel, first, day, count, monthMode, select, calendarWorkload, updates);
        Runnable redraw = () -> updates.forEach(Runnable::run);
        app.setWeatherRedraw(redraw);
        redraw.run();
        int tasks = app.untimedTasksOnDay(day);
        boolean few = tasks % 10 >= 1 && tasks % 10 <= 4 && (tasks % 100 < 11 || tasks % 100 > 14);
        TextView summary = app.label(PowerUi.duration(calendarWorkload.get(day)) + " зайнято · " +
            tasks + (few ? " завдання без часу" : " завдань без часу"), 13, app.MUTED, false);
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(app.dp(6), app.dp(8), app.dp(6), 0);
        panel.addView(summary);
        View arrow = app.iconButton(monthMode ? R.drawable.lad_chevron_up : R.drawable.lad_chevron_down,
            monthMode ? "Згорнути календар" : "Розгорнути календар", false, calendarToggle);
        LinearLayout.LayoutParams arrowSize = new LinearLayout.LayoutParams(app.dp(48), app.dp(48));
        arrowSize.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(arrow, arrowSize);
        app.ensureCalendarRange(first, last);
    }

    private void prepareCalendarWorkload(LocalDate first, LocalDate last) {
        LocalDate firstMissing = null;
        LocalDate lastMissing = null;
        for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
            if (calendarWorkload.containsKey(date)) continue;
            if (firstMissing == null) firstMissing = date;
            lastMissing = date;
        }
        if (firstMissing == null) return;
        if (calendarWorkload.size() > 56) {
            calendarWorkload.clear();
            firstMissing = first;
            lastMissing = last;
        }
        int start = LadSettings.dayStart(app.prefs()).toSecondOfDay() / 60;
        int end = LadSettings.dayEnd(app.prefs()).toSecondOfDay() / 60;
        app.journalRange(firstMissing, lastMissing).forEach((date, entries) -> {
            int minutes = start == end ? DayScheduleUi.occupiedMinutes(entries)
                : start < end ? DayScheduleUi.occupiedMinutes(entries, start, end)
                : DayScheduleUi.occupiedMinutes(entries, start, 1440) + DayScheduleUi.occupiedMinutes(entries, 0, end);
            calendarWorkload.put(date, minutes);
        });
    }
}

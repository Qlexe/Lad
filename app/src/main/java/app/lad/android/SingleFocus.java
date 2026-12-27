package app.lad.android;

import android.content.SharedPreferences;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.util.*;

final class SingleFocus {
    private final MainActivity app;
    private final DailyFocus owner;
    private final SharedPreferences prefs;

    SingleFocus(DailyFocus owner) {
        this.owner = owner;
        app = owner.app;
        prefs = app.prefs();
    }

    void start(FocusDay.Work requested, LocalDate day) {
        start(requested, day, 0);
    }

    void start(FocusDay.Work requested, LocalDate day, int windowMinutes) {
        String key = requested.key();
        if (app.focusInProgress() || prefs.contains("focusSession")) {
            if (!key.equals(prefs.getString(FocusStore.ACTIVE, ""))) {
                app.toast("Збережи або заверши поточну сесію перед зміною справи.");
            }
            app.navigate(3);
            return;
        }
        FocusDay.Work item = FocusDay.find(app, day, key);
        if (item == null || item.mark(day).done() || (item.task() && app.taskDone(item.source().list(), item.source().data()))) {
            app.toast("Справа вже завершена або недоступна.");
            return;
        }
        var edit = prefs.edit().putString(FocusStore.ACTIVE, key).putString(FocusStore.DATE, day.toString())
            .putString(FocusAlarm.LABEL, item.title()).remove("focusHabit").remove("focusHabitDay")
            .remove(FocusCycle.DURATION_OVERRIDE).remove(FocusCycle.PHASE).remove(FocusAlarm.DEADLINE)
            .remove(FocusAlarm.UP_ELAPSED).remove(FocusAlarm.REMAINING);
        if (item.habit() && item.source().data().optInt("mode") == 2) {
            JSONObject habit = item.source().data();
            edit.putString("focusHabit", item.source().id()).putString("focusHabitDay", day.toString());
            double left = habit.optDouble("target", 0) - HabitPlan.recordedValue(habit, day);
            if (left > 0 && prefs.getInt(FocusCycle.ROUNDS, 0) == 0) {
                edit.putLong(FocusCycle.DURATION_OVERRIDE, Math.max(1000L, Math.round(left * 60_000)));
            }
        }
        if (windowMinutes > 0 && !prefs.getBoolean("focusCountUp", false) && prefs.getInt(FocusCycle.ROUNDS, 0) == 0)
            edit.putLong(FocusCycle.DURATION_OVERRIDE, windowMinutes * 60_000L);
        edit.apply();
        app.navigate(3);
        app.toggleTimer();
    }

    boolean render(LinearLayout body) {
        String key = prefs.getString(FocusStore.ACTIVE, "");
        if (key.isEmpty()) return false;
        LocalDate day = LocalDate.parse(prefs.getString(FocusStore.DATE, LocalDate.now().toString()));
        FocusDay.Work item = FocusDay.find(app, day, key);
        LinearLayout panel = app.card(body, "Одна справа");
        String title = item == null ? prefs.getString(FocusAlarm.LABEL, "") : item.title();
        panel.addView(app.label(title, 22, app.INK, true));
        if (item == null) panel.addView(app.label("Джерело недоступне. Час можна зберегти.", 14, app.MUTED, false));
        else if (!item.notes().isBlank()) {
            TextView notes = app.label(item.notes(), 15, app.MUTED, false);
            notes.setMaxLines(3);
            notes.setEllipsize(android.text.TextUtils.TruncateAt.END);
            notes.setOnClickListener(v -> notes.setMaxLines(notes.getMaxLines() == 3 ? Integer.MAX_VALUE : 3));
            panel.addView(notes);
        }
        app.timerDial(panel, 162);
        Button start = app.focusStart();
        Button note = app.action("Записати думку", R.drawable.lad_notes, this::note);
        Button finish = app.secondary("Завершити", R.drawable.lad_check, () -> finish(item, day));
        LinearLayout buttons = app.row();
        if (app.glass.enabled) buttons.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        else {
            panel.addView(start);
            buttons.addView(note, new LinearLayout.LayoutParams(0, -2, 1));
        }
        LinearLayout.LayoutParams finishSize = new LinearLayout.LayoutParams(0, -2, 1);
        if (app.glass.enabled) finishSize.setMarginStart(app.dp(8));
        buttons.addView(finish, finishSize);
        panel.addView(buttons);
        if (app.glass.enabled) panel.addView(note);
        panel.addView(app.action("Вийти без зупинки", R.drawable.lad_chevron_left, () -> app.navigate(0)));
        if (item != null) {
            if (item.task()) children(panel, item.source());
            if (item.habit()) {
                JSONObject habit = item.source().data();
                panel.addView(app.label(HabitPlan.description(habit, day), 15, app.MUTED, false));
                if (habit.optInt("mode") == 3) {
                    JSONArray list = habit.optJSONArray("checklist");
                    JSONObject entry = HabitPlan.entry(habit, day);
                    JSONArray checked = entry == null ? null : entry.optJSONArray("items");
                    for (int i = 0; list != null && i < list.length(); i++) {
                        String line = list.optString(i);
                        panel.addView(app.label((HabitPlan.contains(checked, line) ? "✓ " : "○ ") + line, 15, app.INK, false));
                    }
                    panel.addView(app.action("Відмітити пункти", () -> app.habitsUi.progress(habit, day, owner::refresh)));
                }
            }
        }
        panel.addView(app.action("Записані думки", () -> owner.history(true)));
        return true;
    }

    private void children(LinearLayout panel, ScheduleLinks.Source task) {
        JSONArray tasks = app.tasks.get(task.list());
        List<JSONObject> children = new ArrayList<>();
        int done = 0;
        for (int i = 0; tasks != null && i < tasks.length(); i++) {
            JSONObject child = tasks.optJSONObject(i);
            if (child == null || child.optBoolean("deleted") || !task.id().equals(child.optString("parent"))) continue;
            children.add(child);
            if (app.taskDone(task.list(), child)) done++;
        }
        if (children.isEmpty()) return;
        panel.addView(app.label("Підзавдання · " + done + " / " + children.size(), 16, app.GREEN, true));
        for (JSONObject child : children) {
            CheckBox check = new CheckBox(app);
            LadForm.styleCheck(app, check);
            check.setText(child.optString("title"));
            check.setTextColor(app.INK);
            check.setChecked(app.taskDone(task.list(), child));
            check.setOnClickListener(v -> {
                check.setEnabled(false);
                app.toggleTask(task.list(), child.optString("id"), check.isChecked());
            });
            panel.addView(check);
        }
    }

    private void note() {
        LinearLayout body = app.column();
        EditText field = LadForm.field(app, body, "Думка", "Повернуся до цього пізніше", "", true);
        LadForm form = new LadForm(app, "Записати думку", body);
        form.primary.setOnClickListener(v -> {
            String text = field.getText().toString().trim();
            if (text.isBlank()) { field.setError("Введи думку"); return; }
            owner.store.note(text);
            form.dismiss();
            app.toast("Думку збережено на пристрої.");
        });
        form.show();
    }

    private void finish(FocusDay.Work item, LocalDate day) {
        var dialog = app.dialog().setTitle("Завершити сесію?")
            .setNegativeButton("Назад", null)
            .setNeutralButton("Зберегти час", (d, i) -> save());
        if (item != null && !item.mark(day).done()) {
            boolean progress = item.habit() && item.source().data().optInt("mode") != 0;
            dialog.setPositiveButton(progress ? "Внести результат" : "Виконано", (d, i) -> {
                if (!save()) return;
                var live = FocusDay.find(app, day, item.key());
                if (live != null && !live.mark(day).done()) owner.complete(item.key(), day);
            });
        }
        dialog.show();
    }

    private boolean save() {
        long now = System.currentTimeMillis();
        FocusAlarm.pause(app, prefs, now);
        if (!prefs.contains("focusSession") || app.focusElapsedMillis(now) < 1000) app.resetTimer();
        else app.saveFocusSession();
        return !prefs.contains(FocusStore.ACTIVE);
    }
}

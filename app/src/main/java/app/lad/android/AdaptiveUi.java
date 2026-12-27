package app.lad.android;

import android.text.InputType;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.time.*;
import java.util.*;

final class AdaptiveUi {
    private final MainActivity app;
    private final DailyFocus owner;
    private final FocusStore store;
    private final LadDatabase db;

    AdaptiveUi(DailyFocus owner) {
        this.owner = owner;
        app = owner.app;
        store = owner.store;
        db = LadDatabase.get(app);
    }

    void open() {
        LocalDate date = LocalDate.now();
        DayBalance value = store.balance(date);
        LinearLayout body = app.dialogBody();
        var dialog = new MaterialAlertDialogBuilder(app).setTitle("Адаптувати день")
            .setView(app.scrollDialog(body)).setNegativeButton("Закрити", null).create();
        body.addView(app.label(date.format(MainActivity.DAY) + " · перерви від " + value.rest() + " хв", 14, app.MUTED, false));
        body.addView(app.action(value.equals(DayBalance.NONE) ? "Оцінити самопочуття" : "Змінити самопочуття",
            () -> { dialog.dismiss(); edit(date, value); }));
        MaterialSwitch light = light(body, value.light());
        light.setOnCheckedChangeListener((v, yes) -> {
            dialog.dismiss();
            if (!current(date)) return;
            store.balance(date, new DayBalance(value.mood(), value.physical(), value.mental(),
                value.focus(), value.quality(), value.sleep(), yes));
            open();
        });
        app.space(body, 8);
        body.addView(app.primary("День пішов не за планом", () -> {
            dialog.dismiss();
            if (current(date)) preview();
        }));
        body.addView(app.action("Знайти вільні вікна", () -> { dialog.dismiss(); windows(0); }));
        var undo = AdaptivePlan.Undo.parse(db.readValue("adaptiveUndo"));
        if (undo != null && undo.matches(date.toString(), db.dayPlan(date.toString()))) {
            body.addView(app.action("Скасувати останню перебудову", () -> {
                dialog.dismiss();
                new MaterialAlertDialogBuilder(app).setTitle("Повернути попередній розклад?")
                    .setMessage("Завдання, звички та їхні результати залишаться без змін.")
                    .setPositiveButton("Повернути", (d, i) -> swap(date, undo.after(), undo.before(), true))
                    .setNegativeButton("Закрити", null).show();
            }));
        }
        body.addView(app.label("Підбір працює на пристрої. Самопочуття не надсилається ШІ.", 13, app.MUTED, false));
        dialog.show();
        app.styleDialog(dialog);
    }

    private boolean current(LocalDate day) {
        if (day.equals(LocalDate.now())) return true;
        app.toast("День змінився. Відкрий планування ще раз.");
        return false;
    }

    private MaterialSwitch light(LinearLayout body, boolean checked) {
        MaterialSwitch control = new MaterialSwitch(app);
        control.setText("Легкий день");
        control.setTextColor(app.INK);
        control.setTextSize(16);
        control.setMinHeight(app.dp(48));
        control.setChecked(checked);
        body.addView(control, new LinearLayout.LayoutParams(-1, -2));
        body.addView(app.label("Довші перерви й перевага коротких справ. Важливі справи залишаються в плані.",
            13, app.MUTED, false));
        return control;
    }

    private void edit(LocalDate date, DayBalance value) {
        LinearLayout body = app.column();
        body.addView(app.label("Усі поля необов’язкові. 1 — низька оцінка, 5 — висока. Повторний дотик знімає оцінку.",
            14, app.MUTED, false));
        String[] labels = {"Настрій", "Фізична енергія", "Розумова енергія", "Концентрація", "Якість сну"};
        int[] ratings = {value.mood(), value.physical(), value.mental(), value.focus(), value.quality()};
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            app.space(body, 8);
            body.addView(app.label(labels[i], 15, app.INK, true));
            LinearLayout row = app.row();
            body.addView(row);
            for (int j = 1; j <= 5; j++) {
                int score = j;
                Button button = app.action(String.valueOf(score), () -> {
                    ratings[index] = ratings[index] == score ? 0 : score;
                    highlight(row, ratings[index]);
                });
                button.setContentDescription(labels[i] + " · " + score + " із 5");
                button.setPadding(0, 0, 0, 0);
                row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
            }
            highlight(row, ratings[i]);
        }
        app.space(body, 10);
        EditText sleep = LadForm.field(app, body, "Тривалість сну, год:хв", "Наприклад, 7:30",
            value.sleep() < 0 ? "" : PowerSchedule.clock(value.sleep()), false);
        sleep.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        MaterialSwitch light = light(body, value.light());
        LadForm form = new LadForm(app, "Самопочуття сьогодні", body);
        form.primary.setOnClickListener(v -> {
            int minutes = DayBalance.sleepMinutes(sleep.getText().toString().trim());
            if (minutes < -1) { sleep.setError("Вкажи час від 0:00 до 24:00"); return; }
            if (!current(date)) { form.dismiss(); return; }
            store.balance(date, new DayBalance(ratings[0], ratings[1], ratings[2], ratings[3], ratings[4], minutes, light.isChecked()));
            form.dismiss();
            open();
        });
        form.show();
    }

    private void highlight(LinearLayout row, int selected) {
        for (int i = 0; i < row.getChildCount(); i++) {
            Button button = (Button)row.getChildAt(i);
            boolean active = selected == i + 1;
            button.setSelected(active);
            button.setTextColor(active ? app.ON_PRIMARY : app.GREEN);
            button.setBackground(app.shape(active ? app.GREEN : app.WHITE, 14));
        }
    }

    private void preview() {
        LocalDate date = LocalDate.now();
        if (db.draft(date.toString()) != null) {
            new MaterialAlertDialogBuilder(app).setTitle("Є незавершена чернетка")
                .setMessage("Спершу затвердь або відкинь її в редакторі. Чинний розклад не змінено.")
                .setPositiveButton("До чернетки", (d, i) -> LadPlanner.open(app, date, false))
                .setNegativeButton("Закрити", null).show();
            return;
        }
        owner.compute(day -> new AdaptivePlan(day).preview(), this::show);
    }

    private void show(FocusDay day, AdaptivePlan.Preview proposal) {
        LadPlanner.previewAdaptive(app, proposal, day.balance.rest(), () -> {
            if (!current(day.date)) return;
            owner.compute(fresh -> new AdaptivePlan(fresh).preview(), (fresh, checked) -> {
                if (!Objects.equals(day.rawPlan, fresh.rawPlan) || !proposal.equals(checked) ||
                        !day.balance.equals(fresh.balance)) {
                    app.toast("Умови змінилися. Перевір оновлену пропозицію.");
                    show(fresh, checked);
                    return;
                }
                swap(day.date, day.rawPlan, proposal.content(), false);
            });
        });
    }

    private void swap(LocalDate date, String expected, String next, boolean undo) {
        if (!current(date)) return;
        try {
            if (!db.swapAdaptive(date.toString(), expected, next, undo)) {
                app.toast("Розклад або чернетка змінилися. Відкрий планування ще раз.");
                return;
            }
        } catch (android.database.sqlite.SQLiteException error) {
            app.toast("Не вдалося зберегти зміни.");
            return;
        }
        PlanAlerts.checkAsync(app);
        app.finishDayPlan();
        app.toast(undo ? "Попередній розклад відновлено." : "Розклад оновлено. Повернути його можна в «Адаптувати день».");
    }

    void startWindow(FocusRank.Item item, int limit) {
        owner.compute(fresh -> new AdaptivePlan(fresh).windows(limit), (fresh, updated) -> {
            if (!updated.isEmpty() && updated.get(0).free().start() == fresh.context.minute()
                    && item.equals(updated.get(0).item())) {
                owner.single.start(fresh.work.get(item.key()), fresh.date, item.minutes());
            } else {
                app.toast("Вільний час змінився.");
                windows(limit);
            }
        });
    }

    void windows(int limit) {
        owner.compute(day -> new AdaptivePlan(day).windows(limit), (day, windows) -> {
            LinearLayout body = app.column();
            LadForm form = new LadForm(app, "Вільні вікна", body);
            form.primary.setText("Оновити");
            form.primary.setOnClickListener(v -> { form.dismiss(); windows(limit); });
            form.secondary.setText("Закрити");
            body.addView(app.label("Скільки хвилин хочеш виділити?", 15, app.INK, true));
            LinearLayout row = app.row();
            body.addView(row);
            for (int minutes : AdaptivePlan.LENGTHS) {
                Button button = app.action(String.valueOf(minutes), () -> {
                    form.dismiss();
                    windows(limit == minutes ? 0 : minutes);
                });
                button.setContentDescription(minutes + " хв");
                button.setPadding(0, 0, 0, 0);
                row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
                if (minutes == limit) highlight(row, row.getChildCount());
            }
            body.addView(app.label((limit == 0 ? "Усі вікна" : "Вікна від " + limit + " хв · справи до " + limit + " хв")
                + "\nВраховано перерви (" + day.balance.rest() + " хв), підготовку (" + day.preparation +
                " хв) і дорогу за наявності адреси (" + day.travel + " хв).", 13, app.MUTED, false));
            if (windows.isEmpty()) {
                app.space(body, 14);
                body.addView(app.label("До кінця активного дня таких проміжків немає.", 15, app.INK, false));
            }
            for (var window : windows) {
                var gap = window.free();
                app.space(body, 14);
                body.addView(app.label(gap + " · " + (gap.end() - gap.start()) + " хв", 16, app.GREEN, true));
                var item = window.item();
                if (item == null) {
                    body.addView(app.label("Вільний час для відпочинку", 15, app.MUTED, false));
                    continue;
                }
                var work = day.work.get(item.key());
                body.addView(app.label(work.title() + " · " + item.minutes() + " хв", 16, app.INK, false));
                if (gap.start() == day.context.minute()) {
                    body.addView(app.action("Почати зараз", () -> {
                        form.dismiss();
                        if (!current(day.date)) return;
                        startWindow(item, limit);
                    }));
                }
            }
            form.show();
        });
    }
}

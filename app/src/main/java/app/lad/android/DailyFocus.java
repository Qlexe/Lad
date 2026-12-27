package app.lad.android;

import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Entry points on Today and Focus. Ranking and history are only loaded on request. */
final class DailyFocus {
    final MainActivity app;
    final FocusStore store;
    final SingleFocus single;
    final AdaptiveUi adaptive;
    private final AppExecutors.Serial worker = new AppExecutors.Serial(AppExecutors.IO);
    private int request;

    DailyFocus(MainActivity app) {
        this.app = app;
        store = new FocusStore(app);
        single = new SingleFocus(this);
        adaptive = new AdaptiveUi(this);
    }

    void close() { worker.shutdownNow(); }

    void refresh() {
        store.refresh(app, LocalDate.now());
        if (app.showingFocus()) app.render();
    }

    void task(String list, JSONObject task) {
        var work = new FocusDay.Work(new ScheduleLinks.Source(list, task.optString("id"), task), null);
        single.start(work, LocalDate.now());
    }

    private void load(Consumer<FocusDay> next) {
        compute(day -> day, (day, result) -> next.accept(result));
    }

    <T> void compute(java.util.function.Function<FocusDay,T> action, java.util.function.BiConsumer<FocusDay,T> next) {
        int id = ++request;
        FocusDay day = new FocusDay(app, store);
        worker.execute(() -> {
            day.rank();
            T result = action.apply(day);
            app.handler.post(() -> {
                if (id != request || !app.assistantReady()) return;
                if (today(day.date)) next.accept(day, result);
            });
        });
    }

    private boolean today(LocalDate date) {
        if (date.equals(LocalDate.now())) return true;
        app.toast("День змінився. Відкрий підбір ще раз.");
        return false;
    }

    // Background refreshes must never cancel a foreground request from a dialog.
    private Runnable refreshCard;
    private long cardMinute;

    void clearCard() { refreshCard = null; }

    void tickCard() {
        if (refreshCard != null && cardMinute != System.currentTimeMillis() / 60000) refreshCard.run();
    }

    private void preview(LinearLayout panel, boolean calendar) {
        cardMinute = System.currentTimeMillis() / 60000;
        Object token = new Object();
        panel.setTag(token);
        FocusDay day = new FocusDay(app, store);
        worker.execute(() -> {
            day.rank();
            var windows = calendar ? new AdaptivePlan(day).windows(0) : List.<AdaptivePlan.Window>of();
            app.handler.post(() -> {
                if (panel.getTag() != token || !panel.isAttachedToWindow() || !app.assistantReady()
                        || !day.date.equals(LocalDate.now())) return;
                panel.removeAllViews();
                if (calendar) showWindow(panel, day, windows);
                else suggestion(panel, day, 0);
            });
        });
    }

    Runnable dashboard(LinearLayout body, LocalDate date) {
        boolean active = app.prefs().contains(FocusStore.ACTIVE);
        boolean enabled = app.prefs().getBoolean(FocusStore.ENABLED, true);
        if (!enabled && !active) return () -> {};
        LinearLayout panel = app.card(body, null);
        if (active) {
            panel.addView(app.label(app.prefs().getString(FocusAlarm.LABEL, "Фокус"), 21, app.INK, true));
            panel.addView(app.primary("До сесії", () -> app.navigate(3)));
        } else panel.addView(app.action("Що робити зараз?", () -> load(day -> recommend(day, 0))));
        LinearLayout minimumCard = enabled ? app.card(body, null) : null;
        Runnable redraw = () -> {
            if (enabled) {
                store.refresh(app, date);
                showMinimumCard(minimumCard, store.read(date));
                if (!active) preview(panel, false);
            }
        };
        if (!active) refreshCard = () -> preview(panel, false);
        redraw.run();
        return redraw;
    }

    private void showMinimumCard(LinearLayout panel, FocusStore.Plan plan) {
        panel.removeAllViews();
        LinearLayout heading = app.row();
        heading.setMinimumHeight(app.dp(48));
        TextView title = app.label("Мінімум дня", 22, app.INK, true);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(heading);
        heading.setOnClickListener(view -> load(this::minimum));

        int total = plan.items().size();
        if (total == 0) {
            panel.addView(app.label("Вибери до трьох важливих справ на сьогодні.", 15, app.MUTED, false));
            app.space(panel, 12);
            Button choose = app.primary("Вибрати справи", R.drawable.lad_add, () -> load(this::minimum));
            panel.addView(choose, new LinearLayout.LayoutParams(-1, -2));
            return;
        }

        int completed = plan.count();
        TextView count = app.label(completed + " із " + total, 14, app.GREEN, true);
        count.setGravity(Gravity.CENTER);
        count.setPadding(app.dp(12), app.dp(6), app.dp(12), app.dp(6));
        count.setBackground(app.shape(app.SOFT, 18));
        count.setContentDescription("Виконано " + completed + " із " + total);
        heading.addView(count);
        ImageView chevron = app.icon(R.drawable.lad_chevron_right, app.GREEN);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams chevronSize = new LinearLayout.LayoutParams(app.dp(18), app.dp(18));
        chevronSize.setMarginStart(app.dp(6));
        heading.addView(chevron, chevronSize);

        app.space(panel, 8);
        LinearLayout progress = app.row();
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        panel.addView(progress);
        for (int i = 0; i < total; i++) {
            View segment = new View(app);
            segment.setBackground(app.shape(i < completed ? app.GREEN : app.SOFT, 4));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, app.dp(5), 1);
            if (i < total - 1) size.setMarginEnd(app.dp(5));
            progress.addView(segment, size);
        }

        app.space(panel, 12);
        LinearLayout checklist = app.column();
        checklist.setBackground(app.shape((app.PAPER & 0x00ffffff) | 0x90000000, 17));
        panel.addView(checklist);
        for (FocusStore.Mark mark : plan.items()) {
            if (checklist.getChildCount() > 0) {
                View divider = new View(app);
                divider.setBackgroundColor(LadForm.mix(app.PAPER, app.OUTLINE, .35f));
                LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(-1, app.dp(1));
                dividerSize.setMarginStart(app.dp(46));
                dividerSize.setMarginEnd(app.dp(12));
                checklist.addView(divider, dividerSize);
            }
            LinearLayout item = app.row();
            item.setMinimumHeight(app.dp(48));
            item.setPaddingRelative(app.dp(12), app.dp(8), app.dp(12), app.dp(8));
            item.setBackground(app.glass.press(app.shape(android.graphics.Color.TRANSPARENT, 14)));
            item.setOnClickListener(view -> load(this::minimum));
            checklist.addView(item);

            ImageView marker = app.icon(R.drawable.lad_check, app.ON_PRIMARY);
            if (!mark.done()) marker.setImageDrawable(null);
            marker.setPadding(app.dp(4), app.dp(4), app.dp(4), app.dp(4));
            marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GradientDrawable markerBackground = app.shape(mark.done() ? app.GREEN : app.PAPER, 100);
            if (!mark.done()) markerBackground.setStroke(app.dp(1), app.OUTLINE);
            marker.setBackground(markerBackground);
            item.addView(marker, new LinearLayout.LayoutParams(app.dp(22), app.dp(22)));

            TextView name = app.label(mark.title(), 16, mark.done() ? app.MUTED : app.INK, false);
            if (mark.done()) {
                name.setPaintFlags(name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                name.setContentDescription("Виконано · " + mark.title());
            }
            LinearLayout.LayoutParams nameSize = new LinearLayout.LayoutParams(0, -2, 1);
            nameSize.setMarginStart(app.dp(12));
            item.addView(name, nameSize);
        }
    }

    private void suggestion(LinearLayout panel, FocusDay day, int index) {
        panel.removeAllViews();
        LinearLayout heading = app.row();
        TextView caption = app.label("Що робити зараз?", 14, app.GREEN, true);
        heading.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(heading);
        app.space(panel, 8);
        if (day.now.isEmpty()) {
            panel.addView(app.label(day.items.isEmpty() ? "Додай першу справу або звичку."
                : "Зараз можна зробити перерву.", 19, app.INK, true));
            panel.addView(app.action("Переглянути варіанти", () -> load(data -> recommend(data, 0))));
            return;
        }
        var pick = day.now.get(index);
        var work = day.work.get(pick.key());
        panel.addView(app.label(work.title(), 22, app.INK, true));
        app.space(panel, 5);
        panel.addView(app.label(pick.reason(), 15, app.MUTED, false));
        app.space(panel, 12);
        LinearLayout actions = app.row();
        actions.addView(app.primary("Почати", R.drawable.lad_play, () -> load(fresh -> {
            if (fresh.now.stream().anyMatch(p -> p.key().equals(pick.key())))
                single.start(fresh.work.get(pick.key()), fresh.date);
            else recommend(fresh, 0);
        })), new LinearLayout.LayoutParams(0, -2, 1));
        if (day.now.size() > 1) {
            LinearLayout.LayoutParams otherSize = new LinearLayout.LayoutParams(0, -2, 1);
            otherSize.setMarginStart(app.dp(8));
            actions.addView(app.secondary("Інша справа", R.drawable.lad_swap,
                () -> suggestion(panel, day, (index + 1) % day.now.size())), otherSize);
        }
        ImageButton details = app.iconButton(R.drawable.lad_ellipsis, "Деталі, відкласти або виконати", false, () -> load(fresh -> {
            int selected = 0;
            for (int i = 0; i < fresh.now.size(); i++) if (fresh.now.get(i).key().equals(pick.key())) selected = i;
            recommend(fresh, selected);
        }));
        heading.addView(details, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        panel.addView(actions);
    }

    void windowCard(LinearLayout body) {
        LinearLayout panel = app.card(body, null);
        panel.addView(app.action("Вільні вікна", () -> adaptive.windows(0)));
        refreshCard = () -> preview(panel, true);
        refreshCard.run();
    }

    private void showWindow(LinearLayout panel, FocusDay day, List<AdaptivePlan.Window> windows) {
        if (!windows.isEmpty()) {
            var window = windows.get(0);
            var gap = window.free();
            var item = window.item();
            LinearLayout windowTitle = app.row();
            windowTitle.addView(app.iconBadge(R.drawable.lad_focus), new LinearLayout.LayoutParams(app.dp(30), app.dp(30)));
            TextView windowLabel = app.label("Вільно " + (gap.end() - gap.start()) + " хв · " + gap, 16, app.GREEN, true);
            LinearLayout.LayoutParams titleSize = new LinearLayout.LayoutParams(0, -2, 1);
            titleSize.setMarginStart(app.dp(8));
            windowTitle.addView(windowLabel, titleSize);
            panel.addView(windowTitle);
            app.space(panel, 6);
            if (item == null) panel.addView(app.label("Час для відпочинку", 18, app.INK, true));
            else {
                panel.addView(app.label(day.work.get(item.key()).title() + " · " + item.minutes() + " хв", 18, app.INK, true));
                if (gap.start() == day.context.minute()) {
                    panel.addView(app.primary("Почати фокус", R.drawable.lad_play, () -> adaptive.startWindow(item, 0)));
                }
            }
        } else panel.addView(app.label("Сьогодні вільних вікон уже немає", 16, app.INK, true));
        LinearLayout actions = app.row();
        actions.addView(app.action("Усі вікна", R.drawable.lad_clock, () -> adaptive.windows(0)), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(app.action("Адаптувати день", R.drawable.lad_swap, adaptive::open), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(actions);
    }

    Runnable controls(LinearLayout parent, LocalDate day) {
        if (!day.equals(LocalDate.now())) return () -> {};
        boolean active = app.prefs().contains(FocusStore.ACTIVE);
        boolean enabled = app.prefs().getBoolean(FocusStore.ENABLED, true);
        if (!enabled && !active) return () -> {};
        LinearLayout row = app.row();
        row.setPadding(app.dp(8), 0, app.dp(8), app.dp(4));
        Button now = app.action(active ? "До сесії" : "Що робити зараз?", () -> {
            if (app.prefs().contains(FocusStore.ACTIVE)) app.navigate(3);
            else load(data -> recommend(data, 0));
        });
        row.addView(now, new LinearLayout.LayoutParams(0, -2, 1));
        Button minimum = app.action("", () -> load(this::minimum));
        if (enabled) row.addView(minimum, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row);
        Runnable progress = () -> {
            FocusStore.Plan plan = store.read(day);
            minimum.setText(plan.items().isEmpty() ? "Мінімум дня" :
                (plan.complete() ? "✓ Мінімум " : "Мінімум ") + plan.progress());
        };
        store.refresh(app, day);
        progress.run();
        return progress;
    }

    private void recommend(FocusDay day, int index) {
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Що робити зараз?", body);
        form.secondary.setText("Закрити");
        if (day.now.isEmpty()) {
            body.addView(app.label(day.items.isEmpty() ? "Додай завдання, звичку або справу в розклад."
                : "Зараз немає справи, яка підходить за часом і умовами. Можеш переглянути мінімум дня.", 16, app.INK, false));
            form.primary.setText("Мінімум дня");
            form.primary.setOnClickListener(v -> { form.dismiss(); minimum(day); });
        } else {
            FocusRank.Pick pick = day.now.get(index);
            FocusDay.Work item = day.work.get(pick.key());
            body.addView(app.label(item.type(), 13, app.GREEN, true));
            body.addView(app.label(item.title(), 21, app.INK, true));
            app.space(body, 8);
            body.addView(app.label(pick.reason(), 15, app.MUTED, false));
            Button another = app.action("Інше завдання", () -> {
                form.dismiss();
                load(fresh -> {
                    int i = 0;
                    for (int j = 0; j < fresh.now.size(); j++) {
                        if (fresh.now.get(j).key().equals(item.key())) i = (j + 1) % fresh.now.size();
                    }
                    recommend(fresh, i);
                });
            });
            another.setEnabled(day.now.size() > 1);
            body.addView(another);
            body.addView(app.action("Відкласти", () -> {
                form.dismiss();
                int[] minutes = {15, 30, 60};
                app.dialog().setTitle("Відкласти підказку")
                    .setItems(new String[]{"На 15 хв", "На 30 хв", "На годину"}, (dialog, i) -> {
                        store.postpone(item.key(), minutes[i]);
                        load(fresh -> recommend(fresh, 0));
                    }).setNegativeButton("Скасувати", null).show();
            }));
            body.addView(app.action("Виконано", () -> {
                form.dismiss();
                if (today(day.date)) complete(item.key(), day.date);
            }));
            form.primary.setText("Почати");
            form.primary.setOnClickListener(v -> {
                form.dismiss();
                if (today(day.date)) single.start(item, day.date);
            });
        }
        form.show();
    }

    void complete(String key, LocalDate day) {
        var item = FocusDay.find(app, day, key);
        if (item == null) { app.toast("Ця справа вже недоступна."); return; }
        if (item.mark(day).done()) { app.toast("Справу вже виконано."); return; }
        if (item.task()) {
            var source = item.source();
            if (!app.taskDone(source.list(), source.data())) app.toggleTask(source.list(), source.id(), true);
        } else if (item.habit()) {
            var habit = item.source().data();
            if (habit.optInt("mode") == 0) app.habitsUi.toggleFromSchedule(habit, day);
            else app.habitsUi.progress(habit, day, this::refresh);
        } else LadSchedule.changeFlag(app, day, item.block(), "done", true);
        refresh();
    }

    private void minimum(FocusDay day) {
        store.refresh(app, day.date);
        FocusStore.Plan plan = store.read(day.date);
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Мінімально успішний день", body);
        if (plan.items().isEmpty()) {
            body.addView(app.label("Вибери від 1 до 3 ключових справ на сьогодні.", 16, app.INK, false));
        } else {
            body.addView(app.label((plan.complete() ? "Мінімум виконано · " : "Прогрес · ") + plan.progress(), 17, app.GREEN, true));
            form.setStep(plan.count(), plan.items().size());
            for (var mark : plan.items()) {
                var item = day.work.get(mark.key());
                if (item == null || mark.done()) {
                    body.addView(app.label((mark.done() ? "✓ " : "Недоступно · ") + mark.title(), 16, app.MUTED, false));
                } else body.addView(app.action("○  " + mark.title(), () -> {
                    form.dismiss();
                    if (!today(day.date)) return;
                    app.dialog().setTitle(mark.title())
                        .setItems(new String[]{"Почати", "Виконано"}, (d, i) -> {
                            if (i == 0) single.start(item, day.date);
                            else complete(mark.key(), day.date);
                        }).setNegativeButton("Закрити", null).show();
                }));
            }
        }
        body.addView(app.action("Запропонувати автоматично", () -> {
            form.dismiss();
            choose(day, plan, true);
        }));
        body.addView(app.action("Історія мінімуму", () -> { form.dismiss(); history(false); }));
        form.primary.setText(plan.items().isEmpty() ? "Вибрати" : "Змінити");
        form.primary.setOnClickListener(v -> { form.dismiss(); choose(day, plan, false); });
        form.secondary.setText("Закрити");
        form.show();
    }
    private void choose(FocusDay day, FocusStore.Plan plan, boolean automatic) {
        LinkedHashMap<String, FocusStore.Mark> choices = new LinkedHashMap<>();
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        for (var mark : plan.items()) {
            choices.put(mark.key(), mark);
            if (!automatic || mark.done()) selected.add(mark.key());
        }
        for (var pick : day.suggested) {
            var item = day.work.get(pick.key());
            choices.put(item.key(), item.mark(day.date));
            if (automatic && selected.size() < 3) selected.add(item.key());
        }
        for (var item : day.items.values()) {
            if (!item.done()) choices.putIfAbsent(item.key(), day.work.get(item.key()).mark(day.date));
        }
        if (choices.isEmpty()) { app.toast("Немає незавершених справ."); return; }
        if (automatic && selected.isEmpty()) app.toast("Підказок немає. Вибери справи вручну.");
        List<String> keys = new ArrayList<>(choices.keySet());
        boolean[] checked = new boolean[keys.size()];
        String[] names = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            var item = day.work.get(key);
            var mark = choices.get(key);
            checked[i] = selected.contains(key);
            names[i] = (mark.done() ? "✓ " : "") + mark.title() + "\n" + (item == null ? "Недоступно" : item.type());
            if (item != null && item.task()) names[i] += " · " + app.taskListName(item.source().list());
        }
        var dialog = app.dialog().setTitle(automatic ? "Пропозиція на день" : "Вибери 1–3 справи")
            .setMultiChoiceItems(names, checked, (d, which, yes) -> {
                String key = keys.get(which);
                if (!yes) selected.remove(key);
                else if (selected.size() < 3) selected.add(key);
                else {
                    ((androidx.appcompat.app.AlertDialog)d).getListView().setItemChecked(which, false);
                    app.toast("Максимум три справи.");
                }
            })
            .setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", null).show();
        dialog.getButton(-1).setOnClickListener(v -> {
            if (!today(day.date)) { dialog.dismiss(); return; }
            if (selected.isEmpty()) { app.toast("Вибери хоча б одну справу."); return; }
            List<FocusStore.Mark> marks = new ArrayList<>();
            for (String key : selected) {
                FocusDay.Work live = FocusDay.find(app, day.date, key);
                if (live == null && !choices.get(key).done()) { app.toast("Прибери недоступну справу."); return; }
                marks.add(live == null ? choices.get(key) : live.mark(day.date));
            }
            store.save(day.date, new FocusStore.Plan(marks));
            dialog.dismiss();
            app.render();
            minimum(day);
        });
    }

    void history(boolean notes) {
        int id = ++request;
        worker.execute(() -> {
            List<String> rows = store.history(notes);
            app.handler.post(() -> {
                if (id != request || !app.assistantReady()) return;
                var dialog = app.dialog().setTitle(notes ? "Записані думки" : "Історія мінімуму")
                    .setNegativeButton("Закрити", null);
                if (rows.isEmpty()) dialog.setMessage("Записів поки немає.");
                else dialog.setItems(rows.toArray(new String[0]), (d, i) ->
                    app.dialog().setMessage(rows.get(i)).setPositiveButton("Закрити", null).show());
                dialog.show();
            });
        });
    }
}

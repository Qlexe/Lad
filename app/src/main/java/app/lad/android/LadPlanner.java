package app.lad.android;

import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

import app.lad.android.LadSchedule.Block;
import app.lad.android.PlanRules.Span;

final class LadPlanner {
    private static final java.time.format.DateTimeFormatter PLAN_TIME = java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private final MainActivity app;
    private final LocalDate day;
    private final LadDatabase db;
    private final BottomSheetDialog sheet;
    private final LinearLayout body;
    private final NestedScrollView scroll;
    private final SharedPreferences prefs;
    private JSONArray plan;
    private boolean busy;
    private android.app.Dialog child;

    void dismiss() {
        if (child != null) child.dismiss();
        sheet.dismiss();
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (p, key) -> {
        if (key != null && (key.startsWith("day.") || key.startsWith("status.") ||
            key.equals(PowerScheduleManager.GROUP))) refresh();
    };

    static LadPlanner open(MainActivity app, LocalDate day, boolean generate) {
        if (app.planner != null) {
            if (day.equals(app.planner.day)) return app.planner;
            app.planner.dismiss();
        }
        LadPlanner editor = new LadPlanner(app, day);
        app.planner = editor;
        editor.show(generate);
        return editor;
    }

    private LadPlanner(MainActivity app, LocalDate day) {
        this.app = app;
        this.day = day;
        db = LadDatabase.get(app);
        prefs = PowerScheduleManager.prefs(app);
        sheet = new BottomSheetDialog(app);
        body = app.column();
        scroll = new NestedScrollView(app);
        scroll.addView(body);
        scroll.setBackground(app.shape(app.WHITE, 26));
        int padding = app.dp(16);
        body.setPadding(padding, padding, padding, padding * 2);
    }

    private void show(boolean generate) {
        String draft = db.draft(day.toString()), approved = db.dayPlan(day.toString());
        plan = LadSchedule.planArray(draft == null ? approved : draft);
        sheet.setContentView(scroll);
        sheet.setOnDismissListener(d -> {
            prefs.unregisterOnSharedPreferenceChangeListener(listener);
            if (app.planner == this) app.planner = null;
            if (!app.isFinishing() && !app.isDestroyed()) app.finishDayPlan();
        });
        prefs.registerOnSharedPreferenceChangeListener(listener);
        sheet.show();
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.getBehavior().setSkipCollapsed(true);
        refresh();
        if (!prefs.getString(PowerScheduleManager.GROUP, "").isEmpty() &&
            prefs.getBoolean("planConflicts", true) && !prefs.getBoolean("plannerPermissionAsked", false) &&
            android.os.Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("plannerPermissionAsked", true).apply();
            app.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 109);
        }
        if (generate && draft == null && approved == null) generate(-1, "", true);
    }

    private List<DayScheduleUi.Entry> fixed() {
        return app.fixedEntries(day, true);
    }

    private List<Span> reservations() {
        List<Span> result = new ArrayList<>();
        for (var e : fixed()) result.add(new Span(e.start(), e.end()));
        return result;
    }

    private int now() {
        if (day.isBefore(LocalDate.now())) return 1440;
        return day.equals(LocalDate.now()) ? LocalTime.now().toSecondOfDay() / 60 : 0;
    }

    private int earliest() {
        return Math.max(LadSchedule.dayMinute(app, true), now() == 0 ? 0 : now() + 1);
    }

    void refresh() {
        if (!sheet.isShowing()) return;
        int offset = scroll.getScrollY();
        body.removeAllViews();
        boolean draft = db.draft(day.toString()) != null;
        boolean approved = db.dayPlan(day.toString()) != null;
        LinearLayout header = app.row();
        header.addView(app.label(day.equals(LocalDate.now()) ? "План на сьогодні" : "План на завтра",
            22, app.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(app.action("Закрити", sheet::dismiss));
        body.addView(header);
        body.addView(app.label(day.format(PowerUi.DATE) + (draft ? " · Чернетка" :
            approved ? " · Затверджено" : ""), 15, app.MUTED, false));
        app.space(body, 12);
        if (busy) {
            body.addView(LadAi.waiting(app, "ШІ складає розклад…"));
            return;
        }
        if (day.equals(LocalDate.now()) && app.prefs().getBoolean(FocusStore.ADAPTIVE, true)) {
            body.addView(app.action("Адаптувати день", () -> {
                sheet.dismiss();
                app.dailyFocus.adaptive.open();
            }));
        }
        var power = app.powerUi.scheduleFor(day);
        var hits = PlanAlerts.conflicts(plan.toString(), power, now());
        String group = prefs.getString(PowerScheduleManager.GROUP, "");
        String status = prefs.getString("status." + group + "." + day, "");
        String message = power == null ? (group.isEmpty() ? "Групу відключень не вибрано" :
            status.isEmpty() ? "Графік ще недоступний" : status) + ". План без урахування відключень."
            : (status.isEmpty() ? "Графік електроенергії" : "Збережений графік") + " · " +
            Instant.ofEpochMilli(power.fetched()).atZone(PowerSchedule.KYIV)
                .format(PLAN_TIME);
        LinearLayout info = app.column();
        int pad = app.dp(12);
        info.setPadding(pad, pad, pad, pad);
        info.setBackground(app.shape(app.SOFT, 18));
        info.addView(app.label(message, 14, app.ON_SOFT, false));
        if (!hits.isEmpty()) {
            info.addView(app.label("⚡ Справ під час відключень: " + hits.size(), 15, app.ON_SOFT, true));
            info.addView(app.action("Адаптувати розклад", () -> {
                JSONArray adapted = PlanRules.adapt(plan, earliest(), LadSchedule.dayMinute(app, false),
                    reservations(), power);
                if (adapted == null) app.toast("Немає вільного часу для перенесення. Перевір закріплені справи.");
                else preview(adapted, null);
            }));
        }
        body.addView(info);
        app.space(body, 12);
        var entries = fixed();
        ScheduleLinks links = LadSchedule.linksForDay(app, day);
        int currentMinute = now();
        for (Block b : LadSchedule.blocks(plan.toString())) {
            var warning = hits.containsKey(b.id) ? power.conflict(Math.max(b.from(), currentMinute), b.until()) : null;
            ScheduleLinks.Source source = links.resolve(plan.optJSONObject(b.index));
            boolean logHabit = source != null && source.habit() && !day.isAfter(LocalDate.now());
            boolean done = logHabit ? HabitPlan.done(source.data(), day) : b.done;
            Runnable editBlock = () -> edit(b, -1);
            entries.add(new DayScheduleUi.Entry(b.title + (b.pinned ? " · Закріплено" : "") +
                (done ? " · Виконано" : ""), b.from(), b.until(),
                DayScheduleUi.activityIcon(b.title, R.drawable.lad_today), done,
                warning == null ? "" : warning.status().label,
                logHabit ? () -> app.habitsUi.progress(source.data(), day, this::refresh) : editBlock,
                null, null, LadSchedule.showAiBadge(b, source), "", "", logHabit ? editBlock : null));
        }
        LinearLayout list = app.column();
        body.addView(list);
        new DayScheduleUi(app, day, this).render(list, entries, power);
        app.space(body, 12);
        body.addView(app.action(plan.length() == 0 ? "Скласти з ШІ" : "Перегенерувати",
            () -> generate(-1, "", false)));
        if (draft) {
            body.addView(app.primary("Затвердити розклад", this::approve));
            if (approved) body.addView(app.label("До затвердження діє попередній розклад.", 14, app.MUTED, false));
        }
        if (draft || approved) body.addView(app.action(draft ? "Відкинути чернетку" : "Очистити розклад",
            () -> clear(draft)));
        scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void clear(boolean draft) {
        app.styleDialog(new MaterialAlertDialogBuilder(app)
            .setTitle(draft ? "Відкинути чернетку?" : "Очистити розклад?")
            .setMessage("Зміни стосуються лише " + day.format(PowerUi.DATE) + ".")
            .setNegativeButton("Скасувати", null).setPositiveButton(draft ? "Відкинути" : "Очистити", (d, w) -> {
                if (draft) db.discardDraft(day.toString());
                else db.deleteDayPlan(day.toString());
                PlanAlerts.checkAsync(app);
                sheet.dismiss();
            }).show());
    }

    private boolean valid(JSONArray candidate) {
        if (day.isBefore(LocalDate.now())) {
            app.toast("Цей день уже завершився.");
            return false;
        }
        List<Span> busyTimes = reservations();
        for (Block b : LadSchedule.blocks(candidate.toString())) {
            if (b.done || b.until() <= now()) continue;
            if (busyTimes.stream().anyMatch(slot -> slot.overlaps(b.from(), b.until()))) {
                app.toast("Збіг у часі: " + b.title + " · " + b.range());
                return false;
            }
            busyTimes.add(new Span(b.from(), b.until()));
        }
        return true;
    }

    private boolean save(JSONArray candidate) {
        if (!valid(candidate)) return false;
        if (!db.writeValue("planDraft." + day, candidate.toString())) {
            app.toast("Не вдалося зберегти чернетку.");
            return false;
        }
        plan = candidate;
        PlanAlerts.checkAsync(app);
        refresh();
        return true;
    }

    private void approve() {
        if (!valid(plan)) return;
        try {
            db.approve(day.toString(), plan.toString());
        } catch (android.database.sqlite.SQLiteException failure) {
            app.toast("Не вдалося затвердити. Чернетку збережено.");
            return;
        }
        PlanAlerts.checkAsync(app);
        sheet.dismiss();
        app.toast("Розклад затверджено · " + day.format(PowerUi.DATE));
    }

    void editId(String id) {
        for (Block b : LadSchedule.blocks(plan.toString())) {
            if (b.id.equals(id)) { edit(b, -1); return; }
        }
        app.toast("Цієї справи вже немає в чернетці.");
    }

    private CheckBox check(LinearLayout parent, String title, boolean value) {
        CheckBox box = new CheckBox(app);
        LadForm.styleCheck(app, box);
        box.setText(title);
        box.setTextColor(app.INK);
        box.setChecked(value);
        parent.addView(box);
        return box;
    }

    void edit(Block b, int section) {
        LinearLayout form = app.dialogBody();
        EditText title = LadForm.field(app, form, "Назва", "Що запланувати?", b == null ? "" : b.title, false);
        int[] time = {b == null ? Math.min(1409, Math.max(LadSchedule.dayMinute(app, true),
            DayScheduleUi.BOUNDARIES[section])) : b.from(), b == null ? 0 : b.until()};
        if (b == null) time[1] = time[0] + 30;
        LinearLayout timeCard = app.card(form, "Час");
        LinearLayout row = app.row();
        timeCard.addView(row);
        for (int i = 0; i < 2; i++) {
            int index = i;
            String label = i == 0 ? "Початок" : "Кінець";
            Button button = app.action(label + "\n" + PowerSchedule.clock(time[i]), () -> {});
            button.setBackground(app.shape(app.SOFT, 14));
            button.setOnClickListener(v -> new TimePickerDialog(app, (d, h, m) -> {
                time[index] = h * 60 + m;
                button.setText(android.text.TextUtils.join("\n", new String[]{label, PowerSchedule.clock(time[index])}));
            }, time[index] / 60, time[index] % 60, true).show());
            row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        LinearLayout options = app.card(form, "Параметри");
        CheckBox needs = check(options, "Потребує електроенергії", b != null && b.needsPower);
        var weatherField = LadWeather.field(app,options,b == null ? "" : LadWeather.block(day,b.id),false);
        CheckBox pin = check(options, "Закріпити час", b != null && b.pinned);
        var builder = new MaterialAlertDialogBuilder(app).setTitle(b == null ? "Нова справа" : "Редагувати справу")
            .setView(app.scrollDialog(form)).setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", null);
        if (b != null) builder.setNeutralButton("Прибрати", (d, w) -> {
            JSONArray result = LadSchedule.planArray(plan.toString());
            result.remove(b.index);
            save(result);
        });
        AlertDialog dialog = builder.show();
        child = dialog;
        app.styleDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) { title.setError("Введи назву"); return; }
            if (time[0] >= time[1]) { app.toast("Кінець має бути пізніше початку."); return; }
            JSONArray result = LadSchedule.planArray(plan.toString());
            JSONObject previous = b == null ? null : (JSONObject) result.remove(b.index);
            JSONObject edited = PlanRules.item(b == null ? UUID.randomUUID().toString() : b.id,
                time[0], time[1], name, needs.isChecked(), pin.isChecked(), b != null && b.done, b != null && b.ai);
            if (previous == null) LadData.put(edited, "origin", "new");
            else {
                var source = LadSchedule.linksForDay(app, day).resolve(previous);
                if (source != null) LadData.put(edited, "origin", source.key());
                PlanRules.copyOrigin(previous, edited);
                if (!b.title.equals(name)) LadData.put(edited, "customTitle", true);
            }
            result.put(edited);
            if (save(result)) {
                weatherField.save(LadWeather.block(day,edited.optString("id")));
                app.refreshVisible();
                dialog.dismiss();
            }
        });
    }

    void options(int section) {
        if (busy) return;
        BottomSheetDialog options = new BottomSheetDialog(app);
        LinearLayout content = app.dialogBody();
        content.setBackground(app.shape(app.WHITE, 26));
        content.addView(app.label("Перепланувати · " + DayScheduleUi.TITLES[section], 21, app.INK, true));
        app.space(content, 12);
        EditText wish = LadForm.field(app, content, "", "Побажання (необов’язково)", "", true);
        for (String preset : List.of("Зменшити навантаження", "Додати відпочинок",
            "Урахувати відключення", "Оптимізувати розклад")) {
            content.addView(app.action(preset, () -> wish.setText(preset)));
        }
        content.addView(app.primary("Запропонувати зміни", () -> {
            options.dismiss();
            generate(section, wish.getText().toString().trim(), false);
        }));
        options.setContentView(app.scrollDialog(content));
        child = options;
        options.show();
        options.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private void generate(int section, String wish, boolean first) {
        if (busy) return;
        if (!LadAi.aiConfigured(app)) {
            app.toast("Додай ключ у налаштуваннях ШІ або склади план вручну.");
            return;
        }
        int from = earliest(), end = LadSchedule.dayMinute(app, false);
        if (section >= 0) {
            from = Math.max(from, DayScheduleUi.BOUNDARIES[section]);
            end = Math.min(end, DayScheduleUi.BOUNDARIES[section + 1]);
        }
        if (from >= end) { app.toast("У цьому періоді не залишилося активного часу."); return; }
        JSONArray snapshot = LadSchedule.planArray(plan.toString());
        ScheduleLinks existingLinks = LadSchedule.linksForDay(app, day);
        for (int index = 0; index < snapshot.length(); index++) {
            JSONObject item = snapshot.optJSONObject(index);
            ScheduleLinks.Source source = existingLinks.resolve(item);
            if (source == null) continue;
            boolean done = source.habit() ? HabitPlan.done(source.data(), day)
                : app.taskDone(source.list(), source.data());
            LadData.put(item, "origin", source.key());
            LadData.put(item, "done", done);
        }
        PlanRules rules = new PlanRules(snapshot, from, end, reservations());
        ScheduleLinks links = new ScheduleLinks();
        long revision = LadAiContext.revision(app);
        StringBuilder prompt = new StringBuilder(LadSchedule.buildPrompt(app, day, links));
        prompt.append("\nЦільова дата ").append(day).append(". Поверни тільки нову версію в межах ")
            .append(new Span(from, end)).append(". Зайнятий час, не дублюй і не перенось: ")
            .append(rules.occupied).append(". Вже заплановано: ");
        for (var entry : fixed()) {
            if (entry.icon() != R.drawable.lad_calendar ||
                    LadAiContext.allowed(app, LadAiContext.Module.CALENDAR)) prompt.append(entry.title()).append(", ");
        }
        for (Block b : LadSchedule.blocks(rules.fixed.toString())) prompt.append(b.title).append(", ");
        prompt.append("\nСправи для перепланування (збережи назви та потребу в електриці): ");
        for (Block b : rules.flexible) prompt.append(b.range()).append(' ').append(b.title)
            .append(LadAiContext.allowed(app,LadAiContext.Module.WEATHER)
                ? " weather="+LadWeather.mode(app,LadWeather.block(day,b.id),b.title,"") : "")
            .append(" needsPower=").append(b.needsPower).append("; ");
        prompt.append("\nПобажання: ").append(wish).append('\n');
        busy = true;
        refresh();
        AppExecutors.NETWORK.execute(() -> {
            try {
                PowerScheduleManager.update(app.getApplicationContext(), true, 0);
                LadSchedule.appendPower(app, prompt, day);
                if (app.powerUi.scheduleFor(day) == null)
                    prompt.append("\nГрафік відключень невідомий. Не вигадуй графік, познач потребу в електриці.");
                if (revision != LadAiContext.revision(app)) throw new IllegalArgumentException("Дозволи ШІ змінилися. Повтори запит.");
                String answer = LadSchedule.request(app, prompt.toString());
                var power = app.powerUi.scheduleFor(day);
                JSONArray proposed = LadSchedule.planArray(answer);
                links.bind(proposed);
                JSONArray candidate = rules.merge(proposed.toString(), power);
                app.runOnUiThread(() -> {
                    if (!finishRequest() || revision != LadAiContext.revision(app)) return;
                    if (first) save(candidate);
                    else preview(candidate, () -> generate(section, wish, false));
                });
            } catch (Exception error) {
                app.runOnUiThread(() -> {
                    if (finishRequest()) app.toast(error instanceof IllegalArgumentException ?
                        error.getMessage() : "Не вдалося отримати розклад. Спробуй ще раз.");
                });
            }
        });
    }

    private boolean finishRequest() {
        busy = false;
        if (!sheet.isShowing() || app.isDestroyed() || app.isFinishing()) return false;
        refresh();
        return true;
    }

    private void preview(JSONArray next, Runnable retry) {
        LinearLayout content = app.dialogBody();
        summary(content, "Зараз", plan);
        summary(content, "Запропоновано", next);
        var builder = new MaterialAlertDialogBuilder(app).setTitle("Перегляд змін")
            .setView(app.scrollDialog(content)).setPositiveButton("Застосувати", (d, w) -> save(next))
            .setNegativeButton("Скасувати", null);
        if (retry != null) builder.setNeutralButton("Інший варіант", (d, w) -> retry.run());
        AlertDialog preview = builder.show();
        child = preview;
        app.styleDialog(preview);
    }

    static void previewAdaptive(MainActivity app, AdaptivePlan.Preview proposal, int rest, Runnable apply) {
        LinearLayout content = app.dialogBody();
        content.addView(app.label("Фіксовані події залишаються на місці. Між справами залишаємо "
            + rest + " хв на відпочинок.", 14, app.MUTED, false));
        if (proposal.moves().isEmpty()) content.addView(app.label("Змін для застосування немає.", 16, app.INK, true));
        for (var move : proposal.moves()) {
            app.space(content, 10);
            content.addView(app.label(move.title(), 16, app.INK, true));
            content.addView(app.label(move.before() + " → " + move.after(), 14, app.GREEN, false));
        }
        if (!proposal.skipped().isEmpty()) {
            app.space(content, 12);
            content.addView(app.label("Не вдалося розмістити · попередній час збережено, якщо він був", 14, app.MUTED, true));
            content.addView(app.label(String.join("\n", proposal.skipped()), 14, app.INK, false));
        }
        var dialog = new MaterialAlertDialogBuilder(app).setTitle("Перегляд змін")
            .setView(app.scrollDialog(content)).setNegativeButton("Закрити", null);
        if (!proposal.moves().isEmpty()) dialog.setPositiveButton("Застосувати", (d, i) -> apply.run());
        app.styleDialog(dialog.show());
    }

    private void summary(LinearLayout content, String heading, JSONArray data) {
        content.addView(app.label(heading, 16, app.GREEN, true));
        if (data.length() == 0) content.addView(app.label("Немає справ", 14, app.MUTED, false));
        for (Block b : LadSchedule.blocks(data.toString())) {
            content.addView(app.label(b.range() + "  " + b.title, 15, app.INK, false));
            app.space(content, 6);
        }
        app.space(content, 12);
    }
}

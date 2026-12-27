package app.lad.android;

import android.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.widget.*;
import org.json.*;

final class LadAssistantSettings {
    private LadAssistantSettings() {}

    static void render(MainActivity app, LinearLayout parent) {
        SharedPreferences settings = LadAi.credentials(app);
        LinearLayout panel = app.card(parent, "Асистент");
        choice(app, panel, settings, "Стиль спілкування", "assistantStyle", LadAssistant.STYLES, 0);
        choice(app, panel, settings, "Деталізація", "assistantDetail", LadAssistant.DETAIL, 1);
        choice(app, panel, settings, "Планування", "assistantPlanning", LadAssistant.PLANNING, 1);
        toggle(app, panel, settings, "Пропонувати дії в «Ладі»", "assistantActions");
        toggle(app, panel, settings, "Показувати «Думки» у вкладці ШІ", "showThoughts");
        toggle(app, panel, settings, "Використовувати персональну пам’ять", "assistantMemory");
        panel.addView(app.label("ШІ отримує лише дозволені зведення та доречні записи пам’яті. Запропоновані зміни потребують твого підтвердження.",
            13, app.MUTED, false));
        panel.addView(app.action("Переглянути пам’ять", () -> memory(app)));
        panel.addView(app.action("Ідеї, цілі й нагадування", app.ai::thoughtShelf));
        int from = settings.getInt("quietFrom", -1);
        int until = settings.getInt("quietUntil", -1);
        String quiet = from >= 0 && until >= 0 && from != until
            ? PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until) : "вимкнено";
        panel.addView(app.action("Тихі години · " + quiet, () -> quietHours(app, settings, from, until)));
        reviewToggle(app, panel, settings, "Вечірній підсумок", "assistantEveningReview");
        reviewToggle(app, panel, settings, "Тижневий підсумок у неділю", "assistantWeeklyReview");
        panel.addView(app.label("Фонові підсумки використовують локальні відмітки звичок і час фокусу.", 13, app.MUTED, false));
        panel.addView(app.action("Очистити історію чату", app::clearAssistantChat));
        panel.addView(app.action("Доступні можливості", () -> new MaterialAlertDialogBuilder(app)
            .setTitle("Можливості асистента")
            .setMessage("Читання дозволених зведень, план дня, пошук вільного часу і конфліктів у календарі. "
                + "За окремим дозволом — пропозиції щодо справ, таймера, навігації й записів пам’яті.")
            .setPositiveButton("Закрити", null).show()));
        long tokens = settings.getLong("assistantTokens", 0);
        if (tokens > 0) panel.addView(app.label("Токени у відповідях API на цьому пристрої · " + tokens, 13, app.MUTED, false));
    }

    private static void choice(MainActivity app, LinearLayout panel, SharedPreferences prefs,
                               String title, String key, String[] values, int fallback) {
        int selected = Math.max(0, Math.min(prefs.getInt(key, fallback), values.length - 1));
        panel.addView(app.action(title + " · " + values[selected], () -> new MaterialAlertDialogBuilder(app)
            .setTitle(title).setSingleChoiceItems(values, selected, (dialog, which) -> {
                prefs.edit().putInt(key, which).apply();
                dialog.dismiss();
                app.render();
            }).setNegativeButton("Скасувати", null).show()));
    }

    private static void toggle(MainActivity app, LinearLayout panel, SharedPreferences prefs, String title, String key) {
        com.google.android.material.materialswitch.MaterialSwitch button =
            new com.google.android.material.materialswitch.MaterialSwitch(app);
        button.setText(title);
        button.setTextSize(16);
        button.setTextColor(app.INK);
        button.setMinHeight(app.dp(50));
        button.setPadding(0, app.dp(4), 0, app.dp(4));
        button.setChecked(prefs.getBoolean(key, "showThoughts".equals(key)));
        button.setOnCheckedChangeListener((view, enabled) -> {
            prefs.edit().putBoolean(key, enabled).apply();
            LadAiContext.invalidate(app);
        });
        panel.addView(button);
    }

    private static void reviewToggle(MainActivity app, LinearLayout panel, SharedPreferences prefs, String title, String key) {
        com.google.android.material.materialswitch.MaterialSwitch button =
            new com.google.android.material.materialswitch.MaterialSwitch(app);
        button.setText(title);
        button.setTextSize(16);
        button.setTextColor(app.INK);
        button.setMinHeight(app.dp(50));
        button.setPadding(0, app.dp(4), 0, app.dp(4));
        button.setChecked(prefs.getBoolean(key, false));
        button.setOnCheckedChangeListener((view, enabled) -> {
            prefs.edit().putBoolean(key, enabled).apply();
            if (enabled && android.os.Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                app.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 110);
            }
            LadAssistantReviewWorker.configure(app);
        });
        panel.addView(button);
    }

    private static void quietHours(MainActivity app, SharedPreferences prefs, int from, int until) {
        new MaterialAlertDialogBuilder(app).setTitle("Тихі години асистента")
            .setItems(new String[]{"Обрати початок і кінець", "Вимкнути"}, (dialog, which) -> {
                if (which == 1) {
                    prefs.edit().remove("quietFrom").remove("quietUntil").apply();
                    app.render();
                    return;
                }
                chooseTime(app, Math.max(0, from), start ->
                    chooseTime(app, Math.max(0, until), end -> {
                        if (start == end) {
                            app.toast("Обери різні години початку й завершення.");
                            return;
                        }
                        prefs.edit().putInt("quietFrom", start).putInt("quietUntil", end).apply();
                        app.render();
                    }, "До"), "З");
            }).setNegativeButton("Скасувати", null).show();
    }

    private static void chooseTime(MainActivity app, int initial, java.util.function.IntConsumer done, String title) {
        TimePickerDialog dialog = new TimePickerDialog(app, (picker, hour, minute) -> done.accept(hour * 60 + minute),
            initial / 60, initial % 60, true);
        dialog.setTitle(title);
        dialog.show();
    }

    static void memory(MainActivity app) {
        LadAssistantStore store = new LadAssistantStore(app);
        JSONArray entries = store.editableArray("memory");
        if (entries == null) { app.toast("Не вдалося прочитати пам’ять. Записи залишено без змін."); return; }
        LinearLayout panel = app.column();
        LadForm form = new LadForm(app, "Персональна пам’ять", panel);
        toggle(app, panel, LadAi.credentials(app), "Використовувати в чаті й розкладі", "assistantMemory");
        panel.addView(app.label("До 4 доречних записів за запит. Потрібен окремий дозвіл у кожному записі. Попередні записи та пропозиції чату спочатку приватні.", 14, app.MUTED, false));
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            Button row = app.action(entry.optString("category") + (Boolean.TRUE.equals(entry.opt("shared"))
                ? " · Дозволено для ШІ" : " · Лише на пристрої") + "\n" + entry.optString("text"), () -> {
                form.dismiss();
                edit(app, store, entry);
            });
            row.setAllCaps(false);
            row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            panel.addView(row);
        }
        if (entries.length() == 0) panel.addView(app.label("Збережених записів ще немає.", 14, app.MUTED, false));
        else {
            form.tertiary.setText("Очистити пам’ять");
            form.tertiary.setVisibility(android.view.View.VISIBLE);
            form.tertiary.setOnClickListener(view -> new MaterialAlertDialogBuilder(app).setTitle("Видалити всі записи пам’яті?")
                .setNegativeButton("Скасувати", null).setPositiveButton("Видалити", (dialog, which) -> {
                    if (!store.clearMemory()) { app.toast("Не вдалося очистити пам’ять."); return; }
                    LadAiContext.invalidate(app);
                    form.dismiss();
                    memory(app);
                }).show());
        }
        form.primary.setText("Додати");
        form.secondary.setText("Закрити");
        form.onDismiss(() -> { if (app.assistantReady()) app.render(); });
        form.primary.setOnClickListener(view -> { form.dismiss(); edit(app, store, null); });
        form.showPrivate();
    }

    private static void edit(MainActivity app, LadAssistantStore store, JSONObject entry) {
        LinearLayout panel = app.column();
        String initialText = entry == null ? "" : entry.optString("text");
        String id = entry == null ? "" : entry.optString("id");
        EditText text = LadForm.field(app, panel, "Запис", "Важлива для тебе інформація", initialText, true);
        text.setMaxLines(5);
        Spinner category = new Spinner(app);
        var adapter = new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, LadAssistant.CATEGORIES);
        category.setAdapter(adapter);
        if (entry != null) category.setSelection(Math.max(0, java.util.Arrays.asList(LadAssistant.CATEGORIES)
            .indexOf(entry.optString("category"))));
        panel.addView(category);
        CheckBox share = new CheckBox(app);
        LadForm.styleCheck(app, share);
        share.setText("Дозволяю надсилати цей запис провайдеру ШІ");
        share.setTextColor(app.INK);
        share.setChecked(entry != null && Boolean.TRUE.equals(entry.opt("shared")));
        panel.addView(share);
        panel.addView(app.label("Залиш вимкненим для приватних або чутливих даних. Текст і категорія можуть бути передані в чаті й під час складання розкладу.", 13, app.MUTED, false));
        text.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { share.setChecked(false); }
            public void afterTextChanged(android.text.Editable s) {}
        });
        LadForm form = new LadForm(app, entry == null ? "Новий запис пам’яті" : "Запис пам’яті", panel);
        form.primary.setOnClickListener(view -> {
            String value = text.getText().toString().trim();
            if (value.isEmpty() || value.length() > 280) { text.setError("Від 1 до 280 символів"); return; }
            if (!store.changeMemory(id, LadAssistant.CATEGORIES[category.getSelectedItemPosition()], value, "settings", share.isChecked())) {
                text.setError("Перевір дублікати або звільни місце в пам’яті.");
                return;
            }
            LadAiContext.invalidate(app);
            form.dismiss();
            memory(app);
        });
        if (entry != null) {
            form.tertiary.setText("Видалити запис");
            form.tertiary.setVisibility(android.view.View.VISIBLE);
            form.tertiary.setOnClickListener(view -> new MaterialAlertDialogBuilder(app).setTitle("Видалити цей запис?")
                .setNegativeButton("Скасувати", null).setPositiveButton("Видалити", (dialog, which) -> {
                    if (!store.changeMemory(id, "", "", "settings")) { app.toast("Не вдалося видалити запис."); return; }
                    LadAiContext.invalidate(app);
                    form.dismiss();
                    memory(app);
                }).show());
        }
        form.showPrivate();
    }
}


package app.lad.android;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

final class LadSettings {
    private static final String EVENING_START = "eveningPlannerStartMinutes";
    private static final String DAY_START = "dayStartMinutes";
    private static final String DAY_END = "dayEndMinutes";
    private static final DateTimeFormatter EVENING_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final String THEME = "ladTheme";
    private static final String[] THEMES = {"За системою", "Світла", "Темна", "Чорна"};
    static final String[] ACCENTS = {"За системою", "Бірюзовий", "Синій", "Фіолетовий", "Теракотовий"};
    static final int[] LIGHT_ACCENTS = {0, 0xff00665f, 0xff2556a5, 0xff6743a4, 0xff993f2b};
    static final int[] DARK_ACCENTS = {0, 0xff64dbcb, 0xffacc8ff, 0xffd2bbff, 0xffffb4a2};
    private static final int[] SNOOZE_MINUTES = {5, 10, 15, 30, 60};
    private static final String[] WEEKDAYS = {"Понеділок", "Вівторок", "Середа", "Четвер",
        "П’ятниця", "Субота", "Неділя"};
    private static final Locale UK = Locale.forLanguageTag("uk-UA");
    private static final DateTimeFormatter BACKUP_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy · HH:mm", UK);
    private static final String SNOOZE = "habitSnoozeMinutes";
    private static final String COMPLETED = "habitNotifyCompleted";
    private static final String DAILY = "habitDailyProgram";
    private static final String JOURNAL = "habitJournalPrompt";

    private final MainActivity app;
    private final SharedPreferences prefs;
    private final Runnable toggleCloud;
    private final Runnable saveCloud;
    private final Runnable restoreCloud;
    private final Runnable systemNotice;
    private final Runnable systemAlarm;
    private final LadLock lock;
    private final LadFiles files;
    private Page page = Page.HOME;
    private boolean dark;

    private enum Page { HOME, APPEARANCE, LISTS, REMINDERS, BACKUPS, PRIVACY, AI, MICROPHONE, TODAY, ACTIVE, SPEECH }

    static java.time.LocalTime eveningStart(SharedPreferences prefs) {
        return java.time.LocalTime.ofSecondOfDay(prefs.getInt(EVENING_START, 21 * 60) * 60L);
    }

    /** Початок активного часу дня: межа, у яку вкладається розклад і графік світла. */
    static java.time.LocalTime dayStart(SharedPreferences prefs) {
        return java.time.LocalTime.ofSecondOfDay(prefs.getInt(DAY_START, 7 * 60) * 60L);
    }

    /** Кінець активного часу дня (за замовчуванням 23:00). */
    static java.time.LocalTime dayEnd(SharedPreferences prefs) {
        return java.time.LocalTime.ofSecondOfDay(prefs.getInt(DAY_END, 23 * 60) * 60L);
    }

    void openToday() { open(Page.TODAY); }

    void openAi() { open(Page.AI); }
    void openMicrophone() { open(Page.MICROPHONE); }
    void openSpeech() { open(Page.SPEECH); }

    LadSettings(MainActivity app, LadData store, Runnable toggleCloud, Runnable saveCloud, Runnable restoreCloud,
                Runnable systemNotice, Runnable systemAlarm, Consumer<JSONObject> importRestore) {
        this.app = app;
        this.prefs = store.local;
        this.toggleCloud = toggleCloud;
        this.saveCloud = saveCloud;
        this.restoreCloud = restoreCloud;
        this.systemNotice = systemNotice;
        this.systemAlarm = systemAlarm;
        lock = new LadLock(app, prefs);
        files = new LadFiles(app, snapshot -> {
            if (lock.locked()) app.toast("Розблокуй «Лад» і повтори відновлення.");
            else importRestore.accept(snapshot);
        });
    }

    boolean configureAppearance() {
        int mode = theme();
        dark = app.glass.enabled || mode >= 2 || mode == 0 && (app.getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (app.glass.enabled) {
            app.setTheme(Glass.theme(prefs.getInt("ladAccent", 0)));
        } else {
            app.setTheme(dark ? R.style.LadBerryTheme : R.style.LadTheme);
            com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(app);
        }
        return dark;
    }

    void restorePage(int id) {
        if (id >= 0 && id < Page.values().length) page = Page.values()[id];
    }

    int savePage() {
        return page.ordinal();
    }

    boolean back() {
        if (page == Page.HOME) return false;
        open(Page.HOME);
        return true;
    }

    void authenticateJournal(Runnable action) { lock.authenticate(action); }

    boolean locked() { return lock.locked(); }

    boolean blockIfLocked() {
        app.getWindow().setStatusBarColor(app.PAPER);
        app.getWindow().setNavigationBarColor(app.PAPER);
        return lock.blockIfLocked();
    }

    void onStart() { lock.onStart(); }

    void onStop() { lock.onStop(); }

    void close() {
        lock.close();
        files.close();
    }

    boolean handleActivityResult(int requestCode, int resultCode, Intent data) {
        return lock.handleResult(requestCode, resultCode) || files.handleResult(requestCode, resultCode, data);
    }

    void render(LinearLayout parent) {
        switch (page) {
            case HOME -> home(parent);
            case APPEARANCE -> appearance(parent);
            case LISTS -> lists(parent);
            case REMINDERS -> reminders(parent);
            case BACKUPS -> backups(parent);
            case PRIVACY -> privacy(parent);
            case AI -> LadAi.settings(app, parent);
            case MICROPHONE -> LadAi.microphoneSettings(app, parent);
            case SPEECH -> app.speech.settings(parent);
            case TODAY -> today(parent);
            case ACTIVE -> active(parent);
        }
    }

    private void home(LinearLayout parent) {
        LinearLayout panels = app.card(parent, "Персоналізація");
        iconMenu(panels, R.drawable.lad_sun, "Вигляд", (app.glass.enabled ? "Liquid Glass" : THEMES[theme()]) + " · Бар і кольори", () -> open(Page.APPEARANCE));
        iconMenu(panels, R.drawable.lad_habits, "Звички та списки", "Порядок і відображення", () -> open(Page.LISTS));
        iconMenu(panels, R.drawable.lad_today, "Сьогодні", "Розклад дня й вечірнє планування", this::openToday);
        iconMenu(panels, R.drawable.lad_clock, "Активний час", "Межі дня: розклад, календар і ШІ",
            () -> open(Page.ACTIVE));
        iconMenu(panels, R.drawable.lad_book, "Щоденник", "Приватність, медіа й нагадування", app.diary::settings);
        menu(panels, "Календарі", "", app::chooseEventCalendars);
        LinearLayout manage = app.card(parent, "Керування");
        iconMenu(manage, R.drawable.lad_focus, "Нагадування", "Сповіщення й будильники", () -> open(Page.REMINDERS));
        iconMenu(manage, R.drawable.lad_star, "ШІ", "Контекст, приватність і підключення ШІ", this::openAi);
        iconMenu(manage, R.drawable.lad_music, "Транскрибування голосу", "Локально, наживо або після запису", this::openMicrophone);
        iconMenu(manage, R.drawable.lad_music, "Синтез голосу", "Голос, швидкість і висота тону", this::openSpeech);
        iconMenu(manage, R.drawable.lad_star, "Резервні копії", "Google Диск і файли", () -> open(Page.BACKUPS));
        iconMenu(manage, R.drawable.lad_settings, "Захист", lock.enabled() ? "Увімкнено" : "Вимкнено", () -> open(Page.PRIVACY));
    }

    private void today(LinearLayout parent) {
        LinearLayout schedule = subsection(parent, "Розклад дня");
        toggle(schedule, "Адаптивне планування", prefs.getBoolean(FocusStore.ADAPTIVE, true),
            enabled -> setBoolean(FocusStore.ADAPTIVE, enabled));
        if (prefs.getBoolean(FocusStore.ADAPTIVE, true)) {
            prefChoice(schedule, "Підготовка до події", "dayPrep", 1, AdaptivePlan.BUFFERS);
            prefChoice(schedule, "Дорога до й від події з адресою", "dayTravel", 3, AdaptivePlan.BUFFERS);
        }
        menu(schedule, "Погода", "Місто, прогноз і попередження", () -> LadWeather.settings(app));
        int minuteOfDay = prefs.getInt("planTomorrowAt", 18 * 60);
        menu(schedule, "Показувати «На завтра» з", time(minuteOfDay), () ->
            new TimePickerDialog(app, (dialog, hour, minute) -> {
                prefs.edit().putInt("planTomorrowAt", hour * 60 + minute).apply();
                app.render();
            }, minuteOfDay / 60, minuteOfDay % 60, true).show());
        LinearLayout panel = subsection(parent, "Сьогодні");
        java.time.LocalTime start = eveningStart(prefs);
        menu(panel, "Початок вечірнього планування", start.format(EVENING_TIME), () ->
            new TimePickerDialog(app, (dialog, hour, minute) -> {
                prefs.edit().putInt(EVENING_START, hour * 60 + minute).apply();
                app.render();
            }, start.getHour(), start.getMinute(), true).show());
        panel.addView(app.label("Після цього часу на вкладці з’являється форма завдань на завтра.",
            14, app.MUTED, false));
    }

    /** Глобальні межі дня: розклад, графік електроенергії в календарі й запити до ШІ. */
    private void active(LinearLayout parent) {
        LinearLayout panel = subsection(parent, "Активний час");
        panel.addView(app.label("Проміжок, у який ти плануєш справи. «Розклад дня», "
            + "графік електроенергії в календарі й запити до ШІ працюють лише в його межах.",
            14, app.MUTED, false));
        dayBound(panel, "Початок дня", DAY_START, 7 * 60, DAY_END, 23 * 60, true);
        dayBound(panel, "Кінець дня", DAY_END, 23 * 60, DAY_START, 7 * 60, false);
    }

    /** Пункт вибору межі активного часу з перевіркою, що кінець пізніший за початок. */
    private void dayBound(LinearLayout panel, String title, String key, int fallback,
                          String otherKey, int otherFallback, boolean start) {
        int value = prefs.getInt(key, fallback);
        menu(panel, title, time(value), () ->
            new TimePickerDialog(app, (dialog, hour, minute) -> {
                int picked = hour * 60 + minute;
                if (start ? picked >= prefs.getInt(otherKey, otherFallback)
                          : picked <= prefs.getInt(otherKey, otherFallback)) {
                    app.toast("Кінець дня має бути пізнішим за початок");
                    return;
                }
                prefs.edit().putInt(key, picked).apply();
                app.render();
            }, value / 60, value % 60, true).show());
    }

    private void appearance(LinearLayout parent) {
        LinearLayout panel = subsection(parent, "Вигляд");
        int accent = number("ladAccent", 0, 0, ACCENTS.length - 1);
        toggle(panel, "Liquid Glass", app.glass.enabled, value -> {
            prefs.edit().putBoolean(Glass.ENABLED, value).apply();
            app.recreate();
        });
        String[] accents = ACCENTS.clone();
        if (app.glass.enabled) {
            accents[0] = "М’ятний";
            glassChoice(panel, "Скло", Glass.STRENGTH, 1,
                new String[]{"Матове без пейзажу й анімації", "Збалансоване", "Прозоре"});
            glassChoice(panel, "Режим дня", Glass.MODE, 0,
                new String[]{"За самопочуттям", "Спокій", "Продуктивність"});
            panel.addView(app.label("Спокій згортає деталі дня за низької енергії або в легкий день. Продуктивність зменшує відступи.", 14, app.MUTED, false));
        }
        menu(panel, "Акцентний колір", accents[accent], () -> select("Акцентний колір", accents, accent, choice -> {
            prefs.edit().putInt("ladAccent", choice).apply();
            if (app.glass.enabled) {
                app.recreate();
            } else {
                app.applyMaterialPalette();
                app.render();
            }
        }));
        if (!app.glass.enabled) menu(panel, "Тема", THEMES[theme()], () -> select("Тема", THEMES, theme(), choice -> {
            prefs.edit().putInt(THEME, choice).apply();
            app.recreate();
        }));
        boolean subtleIcons = prefs.getBoolean("ladSubtleIcons", false);
        menu(panel, "Іконки категорій", subtleIcons ? "М’який фон" : "Кольорова заливка",
            () -> select("Іконки категорій", new String[]{"Кольорова заливка", "М’який фон"}, subtleIcons ? 1 : 0,
                choice -> setBoolean("ladSubtleIcons", choice == 1)));
        LinearLayout barCard = app.card(parent, "Нижня панель навігації");
        menu(barCard, "Порядок вкладок", app.glass.enabled ? "Перші чотири на панелі, решта у «Ще»" : "", app::editTabOrder);
        barCard.addView(app.label("Вибери, які додаткові розділи показувати в нижньому барі:", 14, app.MUTED, false));
        app.space(barCard, 4);
        toggle(barCard, "Показувати «Категорії»", prefs.getBoolean("ladShowCategories", true),
            value -> setBoolean("ladShowCategories", value));
        toggle(barCard, "Показувати «Фокус»", prefs.getBoolean("ladShowFocus", true),
            value -> setBoolean("ladShowFocus", value));
        toggle(barCard, "Підказки й мінімум дня", prefs.getBoolean(FocusStore.ENABLED, true),
            value -> setBoolean(FocusStore.ENABLED, value));
        toggle(barCard, "Показувати «Статистика»", prefs.getBoolean("ladShowStatistics", true),
            value -> setBoolean("ladShowStatistics", value));
    }

    private void glassChoice(LinearLayout panel, String title, String key, int fallback, String[] labels) {
        int selected = number(key, fallback, 0, labels.length - 1);
        menu(panel, title, labels[selected], () -> select(title, labels, selected, value -> {
            prefs.edit().putInt(key, value).apply();
            app.recreate();
        }));
    }

    private void lists(LinearLayout parent) {
        LinearLayout panel = subsection(parent, "Звички та списки");
        prefChoice(panel, "Сортування", "ladSort", 0, new String[]{"За пріоритетом", "За назвою",
            "За додаванням", "За категорією"});
        int firstDay = number("ladWeekStart", 1, 1, 7) - 1;
        menu(panel, "Перший день тижня", WEEKDAYS[firstDay],
            () -> select("Перший день тижня", WEEKDAYS, firstDay, index -> setNumber("ladWeekStart", index + 1)));
        prefChoice(panel, "Виконані записи", "ladDoneMode", 0, new String[]{"Залишати на місці",
            "Переміщати вниз", "Приховувати"});
        prefChoice(panel, "Розмір тексту списків", "ladListText", 0, new String[]{"Стандартний", "Компактний", "Великий"});
        toggle(panel, "Поміняти місцями дотик і утримання", prefs.getBoolean("ladSwapGestures", false),
            value -> setBoolean("ladSwapGestures", value));
        toggle(panel, "Вібровідгук", prefs.getBoolean("ladHaptics", true), value -> setBoolean("ladHaptics", value));
        toggle(panel, "Компактні картки звичок", prefs.getBoolean("ladCompact", false), value -> setBoolean("ladCompact", value));
        toggle(panel, "Анімація переходів", prefs.getBoolean("ladAnimations", true), value -> setBoolean("ladAnimations", value));
        toggle(panel, "Показувати відзнаки", prefs.getBoolean("ladAwards", true), value -> setBoolean("ladAwards", value));
        toggle(panel, "Показувати пріоритети", prefs.getBoolean("ladPriorities", true), value -> setBoolean("ladPriorities", value));
    }

    private void reminders(LinearLayout parent) {
        LinearLayout panel = subsection(parent, "Нагадування");
        menu(panel, "Системні сповіщення", "Налаштування Android", systemNotice);
        if (android.os.Build.VERSION.SDK_INT >= 31) menu(panel, "Точні будильники", "Дозвіл Android", systemAlarm);
        int minutes = prefs.getInt(SNOOZE, 10);
        int match = 1;
        String[] choices = new String[SNOOZE_MINUTES.length];
        for (int index = 0; index < choices.length; index++) {
            choices[index] = SNOOZE_MINUTES[index] + " хв";
            if (SNOOZE_MINUTES[index] == minutes) match = index;
        }
        int selected = match;
        menu(panel, "Відкладати на", choices[selected],
            () -> select("Відкласти нагадування", choices, selected, which -> setNumber(SNOOZE, SNOOZE_MINUTES[which])));
        toggle(panel, "Нагадувати про виконане", prefs.getBoolean(COMPLETED, false), value -> {
            prefs.edit().putBoolean(COMPLETED, value).apply();
            reschedule();
        });
        daily(panel, "План дня", DAILY, 8 * 60);
        daily(panel, "Згадати про щоденник", JOURNAL, 20 * 60);
        panel.addView(app.action("Перепланувати нагадування", () -> {
            reschedule();
            app.toast("Нагадування переплановано.");
        }));
    }

    private void daily(LinearLayout panel, String title, String key, int fallback) {
        int minute = prefs.getInt(key, -1);
        toggle(panel, title, minute >= 0, enabled -> {
            prefs.edit().putInt(key, enabled ? prefs.getInt(key + "Last", fallback) : -1).apply();
            reschedule();
            if (enabled) app.requestHabitNotifications();
        });
        if (minute >= 0) menu(panel, "Час · " + title, time(minute), () ->
            new TimePickerDialog(app, (dialog, hour, min) -> {
                int chosen = hour * 60 + min;
                prefs.edit().putInt(key, chosen).putInt(key + "Last", chosen).apply();
                reschedule();
            }, minute / 60, minute % 60, true).show());
    }

    private void backups(LinearLayout parent) {
        LinearLayout cloud = subsection(parent, "Резервні копії");
        long last = prefs.getLong(BackupWorker.LAST, 0);
        String status = last == 0 ? "Ще немає копії з цього пристрою"
            : Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).format(BACKUP_DATE);
        cloud.addView(app.label("Google Диск", 18, app.INK, true));
        cloud.addView(app.label(status, 14, app.MUTED, false));
        app.space(cloud, 8);
        if (prefs.getBoolean(BackupWorker.NEEDS_ACCESS, false)) {
            cloud.addView(app.label("Потрібно повторно надати доступ до Google Диска.", 15, app.MUTED, false));
        }
        cloud.addView(app.primary("Створити хмарну копію", saveCloud));
        cloud.addView(app.action("Відновити з Google Диска", restoreCloud));
        boolean automatic = prefs.getBoolean(BackupWorker.ENABLED, false);
        menu(cloud, "Автоматичне копіювання", automatic ? "Увімкнено" : "Вимкнено", toggleCloud);
        toggle(cloud, "Включати щоденник у хмарну копію", prefs.getBoolean(BackupWorker.JOURNAL, true),
            value -> setBoolean(BackupWorker.JOURNAL, value));
        LinearLayout local = app.card(parent, "Файли");
        menu(local, "Створити файл копії", "JSON", files::exportBackup);
        menu(local, "Відновити з файлу «Ладу»", "JSON", files::importBackup);
        menu(local, "Експортувати записи", "CSV", files::exportCsv);
    }

    private void privacy(LinearLayout parent) {
        LinearLayout panel = subsection(parent, "Захист");
        panel.addView(app.label("«Лад» блокується після запуску або 30 секунд у фоновому режимі. Для входу скористайся PIN-кодом, паролем, графічним ключем або біометрією Android.", 15, app.MUTED, false));
        toggle(panel, "Блокувати «Лад»", lock.enabled(), value -> {
            app.render();
            lock.change(value);
        });
    }

    private LinearLayout subsection(LinearLayout parent, String title) {
        LinearLayout panel = app.card(parent, title);
        if (prefs.getBoolean("ladAnimations", true)) {
            panel.setAlpha(.65f);
            panel.animate().alpha(1f).setDuration(140).start();
        }
        return panel;
    }

    private void iconMenu(LinearLayout parent, int iconRes, String title, String detail, Runnable action) {
        LinearLayout row = app.row();
        row.setMinimumHeight(app.dp(60));
        row.setFocusable(true);
        row.setPadding(0, app.dp(8), 0, app.dp(8));
        row.setOnClickListener(view -> action.run());
        ImageView badge = new ImageView(app);
        badge.setImageResource(iconRes);
        badge.setImageTintList(ColorStateList.valueOf(app.ON_SOFT));
        badge.setBackground(app.shape(app.SOFT, 12));
        int pad = app.dp(9);
        badge.setPadding(pad, pad, pad, pad);
        badge.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(app.dp(40), app.dp(40));
        badgeParams.rightMargin = app.dp(12);
        row.addView(badge, badgeParams);
        LinearLayout text = app.column();
        text.addView(app.label(title, 17, app.INK, true));
        if (!detail.isEmpty()) text.addView(app.label(detail, 14, app.MUTED, false));
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = app.label("›", 23, app.GREEN, true);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        parent.addView(row);
        separator(parent);
    }

    private void menu(LinearLayout parent, String title, String detail, Runnable action) {
        LinearLayout row = app.row();
        row.setMinimumHeight(app.dp(55));
        row.setFocusable(true);
        row.setPadding(0, app.dp(8), 0, app.dp(8));
        row.setOnClickListener(view -> action.run());
        LinearLayout text = app.column();
        text.addView(app.label(title, 17, app.INK, true));
        if (!detail.isEmpty()) text.addView(app.label(detail, 14, app.MUTED, false));
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = app.label("›", 23, app.GREEN, true);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        parent.addView(row);
        separator(parent);
    }

    private void toggle(LinearLayout parent, String title, boolean selected, Consumer<Boolean> changed) {
        com.google.android.material.materialswitch.MaterialSwitch control =
            new com.google.android.material.materialswitch.MaterialSwitch(app);
        control.setText(title);
        control.setTextSize(16);
        control.setTextColor(app.INK);
        control.setMinHeight(app.dp(54));
        control.setPadding(0, app.dp(6), 0, app.dp(6));
        control.setSwitchPadding(app.dp(15));
        control.setChecked(selected);
        control.setOnCheckedChangeListener((button, value) -> changed.accept(value));
        parent.addView(control, new LinearLayout.LayoutParams(-1, -2));
        separator(parent);
    }

    private void separator(LinearLayout parent) {
        View line = new View(app);
        line.setBackgroundColor(blend(app.WHITE, app.MUTED, .18f));
        parent.addView(line, new LinearLayout.LayoutParams(-1, app.dp(1)));
    }

    private void prefChoice(LinearLayout panel, String title, String key, int fallback, String[] choices) {
        int selected = number(key, fallback, 0, choices.length - 1);
        menu(panel, title, choices[selected], () -> select(title, choices, selected, value -> setNumber(key, value)));
    }

    private void select(String title, String[] choices, int current, Consumer<Integer> result) {
        app.dialog().setTitle(title).setSingleChoiceItems(choices, current, (dialog, index) -> {
            dialog.dismiss();
            result.accept(index);
        }).setNegativeButton("Скасувати", null).show();
    }

    private void open(Page next) {
        page = next;
        app.render();
    }

    private void setBoolean(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
        app.render();
    }

    private void setNumber(String key, int index) {
        prefs.edit().putInt(key, index).apply();
        app.render();
    }

    private void reschedule() {
        HabitReminder.scheduleAsync(app);
        app.render();
    }

    private int theme() {
        // Форк Material: за замовчуванням світла тема Material You.
        return number(THEME, prefs.getBoolean("berryTheme", false) ? 2 : 1, 0, THEMES.length - 1);
    }

    private int number(String key, int fallback, int min, int max) {
        int value = prefs.getInt(key, fallback);
        return value >= min && value <= max ? value : fallback;
    }

    private static String time(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    private static int blend(int from, int to, float amount) {
        return Color.rgb(Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }
}

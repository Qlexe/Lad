package app.lad.android;

import android.Manifest;
import android.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.Build;
import android.text.*;
import android.view.View;
import android.widget.*;
import app.lad.android.weather.Forecast;
import app.lad.android.weather.WeatherStore;
import app.lad.android.weather.WeatherPeriods;
import app.lad.android.weather.WeatherUi;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Future;
import java.util.function.Consumer;

final class PowerUi {
    private static final DateTimeFormatter SCHEDULE_TIME = DateTimeFormatter.ofPattern("dd.MM · HH:mm");
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("uk-UA"));
    private static final DateTimeFormatter UPDATE_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter UPDATE_DATE_TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private final MainActivity app;
    private final SharedPreferences prefs;
    private final AppExecutors.Serial addresses = new AppExecutors.Serial(AppExecutors.NETWORK);
    private final AppExecutors.Serial weather = new AppExecutors.Serial(AppExecutors.CPU);
    private record WeatherRequest(Forecast forecast, LocalDate day, int from, int until, long minute) {}
    private record WeatherPreview(List<WeatherPeriods.Period> periods, boolean warnings) {}
    private WeatherRequest weatherRequest;
    private WeatherPreview weatherPreview;
    private Future<?> weatherJob;
    private final Runnable redrawSchedule = this::redraw;
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (preferences, key) -> {
        if (key != null && (key.startsWith("day.") || key.startsWith("status.")
                || key.equals(PowerScheduleManager.GROUP) || key.startsWith("timeline"))) {
            requestRedraw();
        }
    };
    private LinearLayout preview;
    private LinearLayout previewHeader;
    private record PreviewHeader(long updated, boolean powerEnabled, boolean weatherEnabled) {}
    private PreviewHeader boundHeader;
    private record WeatherBinding(Forecast forecast, LocalDate day, int from, int until, boolean enabled,
                                  boolean stale, WeatherPreview prepared) {}
    private WeatherBinding boundWeather;
    private LinearLayout previewWeather;
    private LinearLayout previewPower;
    private LinearLayout previewWeatherNotices;
    private LocalDate previewDay;
    private Runnable previewChanged;
    private Consumer<ZonedDateTime> previewTimeChanged;
    private LinearLayout details;
    private LocalDate detailDay;
    private ZonedDateTime lastMinute;
    private LinearLayout calendarPreview;
    private LocalDate calendarDay;
    private Runnable calendarChanged;

    PowerUi(MainActivity app) {
        this.app = app;
        prefs = PowerScheduleManager.prefs(app);
        prefs.registerOnSharedPreferenceChangeListener(changes);
    }

    private void requestRedraw() {
        app.handler.removeCallbacks(redrawSchedule);
        app.handler.post(redrawSchedule);
    }

    void close() {
        app.handler.removeCallbacks(redrawSchedule);
        prefs.unregisterOnSharedPreferenceChangeListener(changes);
        addresses.shutdownNow();
        clearWeatherRequest();
        weather.shutdownNow();
    }

    void refreshIfDue() { PowerScheduleManager.refresh(app, false); }

    void tick() {
        ZonedDateTime current = ZonedDateTime.now(PowerSchedule.KYIV).truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        if (current.equals(lastMinute)) return;
        boolean newDate = lastMinute != null && !current.toLocalDate().equals(lastMinute.toLocalDate());
        lastMinute = current;
        if (newDate) refreshIfDue();
        PlanAlerts.checkAsync(app);
        if (preview != null && preview.isAttachedToWindow()) {
            if (newDate) redrawPreview();
            previewTimeChanged.accept(current);
        }
        if (newDate && details != null && details.isAttachedToWindow()) redrawDetails();
    }

    private String group() { return prefs.getString(PowerScheduleManager.GROUP, ""); }

    void attach(LinearLayout parent, LocalDate date, Runnable onScheduleChanged,
                Consumer<ZonedDateTime> onTimeChanged) {
        previewDay = date;
        previewChanged = onScheduleChanged;
        previewTimeChanged = onTimeChanged;
        preview = app.column();
        preview.setPadding(app.dp(16), app.dp(16), app.dp(16), app.dp(12));
        boundHeader = null;
        boundWeather = null;
        previewHeader = app.column();
        previewWeather = app.column();
        previewPower = app.column();
        previewWeatherNotices = app.column();
        preview.addView(previewHeader);
        preview.addView(previewWeather);
        preview.addView(previewPower);
        preview.addView(previewWeatherNotices);
        parent.addView(preview);
        redrawPreview();
    }

    private void redraw() {
        app.clearScheduleEntryCache();
        if (preview != null && preview.isAttachedToWindow()) {
            redrawPreview();
            previewChanged.run();
        }
        if (details != null && details.isAttachedToWindow()) redrawDetails();
        if (calendarPreview != null && calendarPreview.isAttachedToWindow()) {
            redrawCalendar();
            calendarChanged.run();
        }
    }

    void refreshWeatherTimeline() {
        if (preview == null || !preview.isAttachedToWindow()) return;
        String group = group();
        boolean showPower = prefs.getBoolean("timelineDay", true) && PowerSchedule.group(group);
        updatePreviewWeather(showPower, showPower ? PowerScheduleManager.cached(prefs, group, previewDay) : null);
    }

    private void clearWeatherRequest() {
        if (weatherJob != null) weatherJob.cancel(false);
        weatherJob = null;
        weatherRequest = null;
        weatherPreview = null;
    }

    private void prepareWeather(WeatherRequest request) {
        if (request.equals(weatherRequest)) return;
        clearWeatherRequest();
        weatherRequest = request;
        weatherJob = weather.submit(() -> {
            var periods = WeatherPeriods.of(request.forecast(), request.day(), PowerSchedule.KYIV,
                request.from(), request.until());
            var result = new WeatherPreview(periods, WeatherStore.hasWarnings(app));
            app.runOnUiThread(() -> {
                if (weatherRequest != request || app.forecast != request.forecast()) return;
                weatherPreview = result;
                if (preview != null && preview.isAttachedToWindow() && WeatherStore.enabled(app)
                        && previewDay.equals(request.day())) {
                    bindPreviewWeather(request.forecast(), request.from(), request.until(), true);
                }
            });
        });
    }

    private void redrawPreview() {
        String group = group();
        boolean timelineEnabled = prefs.getBoolean("timelineDay", true);
        boolean showPower = timelineEnabled && PowerSchedule.group(group);
        PowerSchedule.Day day = showPower ? PowerScheduleManager.cached(prefs, group, previewDay) : null;
        updatePreviewWeather(showPower, day);

        int from = activeMinute(true);
        int until = activeMinute(false);
        if (until <= from) { from = 0; until = 1440; }
        previewPower.removeAllViews();
        Timeline timeline = new Timeline(day, previewDay, from, until, true, showPower);
        if (showPower) timeline.setOnClickListener(v -> open(previewDay));
        previewPower.addView(timeline);
        if (showPower && day == null) {
            previewPower.addView(app.label("Графік електроенергії недоступний", 13, app.MUTED, false));
        } else if (showPower && System.currentTimeMillis() - day.fetched() > 90 * 60_000L) {
            previewPower.addView(app.label("Збережений графік електроенергії", 12, app.MUTED, false));
        }
        if (timelineEnabled && group.isEmpty())
            previewPower.addView(app.action("Електроенергія · обрати підчергу", this::open));
    }

    private void updatePreviewWeather(boolean showPower, PowerSchedule.Day day) {
        Forecast forecast = app.forecast;
        boolean weatherEnabled = WeatherStore.enabled(app);
        long updated = Math.max(day == null ? 0 : day.fetched(),
            !weatherEnabled || forecast == null ? 0 : forecast.fetched * 1000);
        var header = new PreviewHeader(updated, showPower, weatherEnabled);
        if (!header.equals(boundHeader)) {
            boundHeader = header;
            previewHeader.removeAllViews();
            previewHeading(previewHeader, updated, showPower, weatherEnabled);
        }

        int from = activeMinute(true);
        int until = activeMinute(false);
        if (until <= from) { from = 0; until = 1440; }
        if (weatherEnabled && forecast != null) {
            prepareWeather(new WeatherRequest(forecast, previewDay, from, until, WeatherStore.now() / 60));
        } else {
            clearWeatherRequest();
        }
        bindPreviewWeather(forecast, from, until, weatherEnabled);
    }

    private void bindPreviewWeather(Forecast forecast, int from, int until, boolean enabled) {
        boolean stale = forecast != null && forecast.stale(WeatherStore.now());
        var binding = new WeatherBinding(forecast, previewDay, from, until, enabled, stale, weatherPreview);
        if (binding.equals(boundWeather)) return;
        boundWeather = binding;
        previewWeather.removeAllViews();
        previewWeatherNotices.removeAllViews();
        var periods = weatherPreview == null ? List.<WeatherPeriods.Period>of() : weatherPreview.periods();
        boolean warnings = weatherPreview != null && weatherPreview.warnings();
        if (periods.isEmpty()) {
            TextView weather = app.label("", 13, app.MUTED, false);
            LadWeather.header(app, weather, previewDay, warnings);
            if (enabled && (forecast == null || weatherPreview != null))
                weather.setText("Прогноз на цей час недоступний · Докладніше");
            previewWeather.addView(weather);
            return;
        }
        previewWeather.addView(new DayWeatherTimeline(app, forecast, previewDay, from, until, periods));
        if (stale)
            previewWeatherNotices.addView(app.label("Застарілий прогноз погоди", 12, app.MUTED, false));
        if (warnings) {
            TextView warning = app.label("⚠ Попередження по Україні", 12, app.MUTED, false);
            warning.setOnClickListener(v -> WeatherUi.warnings(app));
            previewWeatherNotices.addView(warning);
        }
    }

    private void previewHeading(LinearLayout panel, long updated, boolean showPower, boolean weatherEnabled) {
        LinearLayout heading = app.row();
        panel.addView(heading);
        TextView title = app.label("Розклад дня", 24, app.INK, true);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        String stamp = "—";
        if (updated > 0) {
            ZonedDateTime fetched = Instant.ofEpochMilli(updated).atZone(PowerSchedule.KYIV);
            stamp = fetched.format(fetched.toLocalDate().equals(PowerSchedule.today()) ? UPDATE_TIME : UPDATE_DATE_TIME);
        }
        TextView time = app.label(stamp, 11, app.MUTED, false);
        time.setContentDescription(updated > 0 ? "Останнє оновлення даних " + stamp : "Час оновлення невідомий");
        heading.addView(time);

        ImageButton refresh = new ImageButton(app, null, android.R.attr.borderlessButtonStyle);
        refresh.setImageResource(R.drawable.lad_refresh);
        refresh.setImageTintList(android.content.res.ColorStateList.valueOf(app.GREEN));
        refresh.setContentDescription("Оновити розклад дня");
        refresh.setEnabled(showPower || weatherEnabled);
        if (!refresh.isEnabled()) refresh.setAlpha(0.38f);
        refresh.setOnClickListener(v -> {
            if (showPower) PowerScheduleManager.refresh(app, true);
            if (weatherEnabled) WeatherUi.refresh(app);
            app.toast("Запит на оновлення розкладу");
        });
        heading.addView(refresh, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
    }

    void open() { open(PowerSchedule.today()); }

    void open(LocalDate date) {
        detailDay = date;
        details = app.column();
        details.setPadding(app.dp(16), app.dp(8), app.dp(16), app.dp(12));
        ScrollView scroll = new ScrollView(app);
        scroll.addView(details);
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(app).setTitle("Електроенергія").setView(scroll)
            .setPositiveButton("Закрити", null).create();
        dialog.setOnDismissListener(ignored -> details = null);
        redrawDetails();
        dialog.show();
        app.styleDialog(dialog);
        refresh(false);
    }

    private void redrawDetails() {
        details.removeAllViews();
        LocalDate today = PowerSchedule.today();
        String group = group();
        details.addView(app.action(group.isEmpty() ? "Обрати підчергу" : "Підчерга " + group + "  ›", this::chooseGroup));
        if (!group.isEmpty()) {
            LocalDate tomorrow = today.plusDays(1);
            PowerSchedule.Day published = PowerScheduleManager.last(prefs, group, tomorrow);
            boolean hasTomorrow = published != null && tomorrow.equals(published.date());
            if (detailDay.equals(tomorrow) && !hasTomorrow) detailDay = today;
            if (!detailDay.equals(today) && !detailDay.equals(today.plusDays(1))) {
                details.addView(app.label(detailDay.format(DATE), 14, app.INK, true));
            }
            LinearLayout days = app.row();
            for (int offset = 0; offset <= 1; offset++) {
                if (offset == 1 && !hasTomorrow) continue;
                LocalDate date = today.plusDays(offset);
                String label = offset == 0 ? "Сьогодні" : "Завтра";
                Runnable select = () -> { detailDay = date; redrawDetails(); };
                days.addView(date.equals(detailDay) ? app.primary(label, select) : app.action(label, select),
                    new LinearLayout.LayoutParams(0, -2, 1));
            }
            details.addView(days);
            app.space(details, 8);
            PowerSchedule.Day day = PowerScheduleManager.last(prefs, group, detailDay);
            LinearLayout schedule = app.card(details, "Відключення");
            boolean hasIntervals = false;
            if (day != null) for (PowerSchedule.Range range : day.ranges()) {
                if (range.status() == PowerSchedule.Status.AVAILABLE) continue;
                hasIntervals = true;
                LinearLayout entry = app.column();
                entry.setPadding(app.dp(12), app.dp(8), app.dp(12), app.dp(8));
                entry.setBackground(app.shape(app.SOFT, 14));
                entry.addView(app.label(PowerSchedule.clock(range.from()) + "–" + PowerSchedule.clock(range.until()), 17, app.INK, true));
                entry.addView(app.label(range.status().label, 13, tint(range.status()), false));
                schedule.addView(entry);
                app.space(schedule, 6);
            }
            if (!hasIntervals) schedule.addView(app.label(day == null ? "Графік ще недоступний" :
                "Відключень у графіку немає", 14, app.MUTED, false));
            if (day != null && !day.date().equals(detailDay)) schedule.addView(app.label(
                "Збережений графік · " + day.date().format(DATE), 13, app.MUTED, false));
            app.space(details, 8);
            details.addView(app.action("Оновити графік", () -> refresh(true)));
        }
        details.addView(app.action("Налаштування графіка й сповіщень", this::settings));
        details.addView(app.action("Джерело · Полтаваобленерго", () -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(PowerScheduleManager.PROVIDER.source()));
            try { app.startActivity(intent); } catch (ActivityNotFoundException error) { app.toast("Браузер недоступний"); }
        }));
    }

    private void showTimeline(LinearLayout panel, PowerSchedule.Day day, LocalDate date) {
        showTimeline(panel, day, date, prefs.getInt("timelineStartHour", 0) * 60, prefs.getInt("timelineEndHour", 24) * 60);
    }

    private void showTimeline(LinearLayout panel, PowerSchedule.Day day, LocalDate date, int from, int until) {
        panel.addView(new Timeline(day, date, from, until, false, true));
        String failure = prefs.getString("status." + group() + "." + date, "");
        if (!failure.isEmpty()) panel.addView(app.label(failure, 13, app.MUTED, false));
        if (day == null) {
            if (failure.isEmpty()) panel.addView(app.label("Інформація про електропостачання недоступна", 13, app.MUTED, false));
            return;
        }
        boolean stale = !day.date().equals(date) || System.currentTimeMillis() - day.fetched() > 90 * 60_000L;
        String fetched = Instant.ofEpochMilli(day.fetched()).atZone(PowerSchedule.KYIV)
            .format(SCHEDULE_TIME);
        panel.addView(app.label((stale ? "Збережений графік · " + day.date().format(DATE) + " · " : "")
             + "Отримано " + fetched, 13, app.MUTED, false));
        if (panel == details && !day.sourceUpdate().isEmpty()) {
            panel.addView(app.label("Оновлення джерела · " + day.sourceUpdate(), 13, app.MUTED, false));
        }
    }

    void calendar(LinearLayout parent, LocalDate day, Runnable onScheduleChanged) {
        calendarPreview = app.column();
        calendarDay = day;
        calendarChanged = onScheduleChanged;
        parent.addView(calendarPreview);
        redrawCalendar();
    }

    /** Шкала графіка відключень лише в межах активного часу — для картки «Розклад дня». */
    void dayTimeline(LinearLayout parent, LocalDate date, int from, int until) {
        if (!prefs.getBoolean("timelineDay", true)) return;
        String group = group();
        if (!PowerSchedule.group(group)) return;
        PowerSchedule.Day day = PowerScheduleManager.cached(prefs, group, date);
        if (day == null) day = PowerScheduleManager.last(prefs, group, date);
        if (day == null) return;
        parent.addView(app.label("Електроенергія · " + PowerSchedule.clock(from)
            + "–" + PowerSchedule.clock(until), 11, app.INK, false));
        app.space(parent, 3);
        parent.addView(new Timeline(day, date, from, until, false, true));
    }

    private void redrawCalendar() {
        calendarPreview.removeAllViews();
        if (!prefs.getBoolean("calendar", true)) return;
        String group = group();
        PowerSchedule.Day schedule = scheduleFor(calendarDay);
        LinearLayout panel = app.card(calendarPreview, group.isEmpty() ? "Електроенергія" : "Електроенергія · " + group);
        if (schedule == null) {
            String status = group.isEmpty() ? "Графік відключень не налаштовано."
                : "Графік відключень на цю дату недоступний.";
            panel.addView(app.label(status, 14, app.MUTED, false));
            panel.addView(app.action(group.isEmpty() ? "Обрати підчергу" : "Графік електроенергії", () -> open(calendarDay)));
            return;
        }
        // Шкала лише в межах активного часу зі спільних налаштувань.
        int from = activeMinute(true);
        int until = activeMinute(false);
        panel.addView(app.label("Активний час · " + PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until),
            13, app.MUTED, false));
        app.space(panel, 3);
        showTimeline(panel, schedule, calendarDay, from, until);
        panel.addView(app.action("Графік електроенергії", () -> open(calendarDay)));
    }

    void addCalendarRecordPower(LinearLayout parent, PowerSchedule.Day schedule, int from, int until,
                                boolean needsPower, Runnable findTime) {
        if (!prefs.getBoolean("calendar", true)) return;
        if (schedule == null) {
            if (needsPower) parent.addView(app.label("Потребує електроенергії · графік недоступний", 12, app.MUTED, false));
            return;
        }
        var outages = schedule.outagesDuring(from, until);
        for (PowerSchedule.Range outage : outages) {
            String range = PowerSchedule.clock(outage.from()) + "–" + PowerSchedule.clock(outage.until());
            parent.addView(app.label(outage.status().label + " · " + range, 12, statusTint(app, outage.status()), needsPower));
        }
        if (needsPower && !outages.isEmpty()) {
            parent.addView(app.label("Потребує електроенергії · конфлікт", 12, app.INK, true));
            parent.addView(app.action("Знайти час зі світлом", findTime));
        }
    }

    /** Межа активного часу в хвилинах доби: true — початок, false — кінець. */
    private int activeMinute(boolean start) {
        java.time.LocalTime bound = start
            ? LadSettings.dayStart(app.prefs()) : LadSettings.dayEnd(app.prefs());
        return bound.getHour() * 60 + bound.getMinute();
    }

    TaskFields taskFields(LinearLayout parent, String list, String id) {
        return new TaskFields(parent, list, id);
    }

    PowerSchedule.Range conflict(LocalDate date, int from, int until) {
        PowerSchedule.Day day = scheduleFor(date);
        return day == null ? null : day.conflict(from, until);
    }

    PowerSchedule.Day scheduleFor(LocalDate date) {
        return PowerScheduleManager.cached(prefs, group(), date);
    }

    boolean eventNeedsPower(String calendar, String eventId) {
        return !eventId.isEmpty() && prefs.getBoolean(eventPowerKey(calendar, eventId), false);
    }

    void setEventNeedsPower(String calendar, String eventId, boolean enabled) {
        if (eventId.isEmpty()) return;
        var edit = prefs.edit();
        String key = eventPowerKey(calendar, eventId);
        if (enabled) edit.putBoolean(key, true);
        else edit.remove(key);
        edit.apply();
    }

    private static String eventPowerKey(String calendar, String id) { return "eventPower." + calendar + "/" + id; }

    CheckBox eventPowerCheck(boolean checked) {
        CheckBox field = new CheckBox(app);
        LadForm.styleCheck(app, field);
        field.setText("Потребує електроенергії");
        field.setTextColor(app.INK);
        field.setChecked(checked);
        return field;
    }

    int nextPoweredStart(LocalDate date, int from, int duration) {
        PowerSchedule.Day day = PowerScheduleManager.cached(prefs, group(), date);
        if (day == null) return -1;
        ZonedDateTime now = ZonedDateTime.now(PowerSchedule.KYIV);
        int earliest = date.equals(now.toLocalDate())
            ? Math.max(from, now.getHour() * 60 + now.getMinute() + 1) : from;
        PowerSchedule.Range available = day.availableAfter(earliest, duration);
        return available == null ? -1 : Math.max(earliest, available.from());
    }

    int findPoweredStart(LocalDate date, int preferred, int duration) {
        int start = nextPoweredStart(date, preferred, duration);
        return start >= 0 || preferred == 0 ? start : nextPoweredStart(date, 0, duration);
    }

    String warning(String list, String id, LocalDate date) {
        TaskTime time = taskTime(list, id);
        if (date == null || time == null || !time.needsPower()) return "";
        int from = time.start();
        int duration = time.duration();
        PowerSchedule.Day day = PowerScheduleManager.cached(prefs, group(), date);
        if (day == null) return "";
        PowerSchedule.Range conflict = day.conflict(from, from + duration);
        if (conflict == null) return "";
        return conflict.status().label + " · " + PowerSchedule.clock(conflict.from()) + "–"
            + PowerSchedule.clock(conflict.until());
    }

    private static String taskKey(String list, String id) { return "task." + list + "/" + id; }

    record TaskTime(int start, int duration, boolean needsPower) {}

    int estimate(String list, String id) {
        return prefs.getInt(taskKey(list, id) + ".duration", 15);
    }

    boolean requiresPower(String list, String id) {
        return prefs.getBoolean(taskKey(list, id) + ".power", false);
    }

    TaskTime taskTime(String list, String id) {
        String key = taskKey(list, id);
        if (!prefs.contains(key)) return null;
        return new TaskTime(prefs.getInt(key, 0), prefs.getInt(key + ".duration", 30),
            prefs.getBoolean(key + ".power", true));
    }

    void reschedule(String list, String id, LocalDate date, Runnable editTask, Runnable updated) {
        TaskTime time = taskTime(list, id);
        int start = time == null ? -1 : nextPoweredStart(date, time.start(), time.duration());
        if (start < 0) {
            editTask.run();
            return;
        }
        showTaskMove(list, id, time, start, editTask, updated);
    }

    void findCalendarTaskTime(String list, String id, LocalDate date, Runnable editTask, Runnable updated) {
        TaskTime time = taskTime(list, id);
        if (time == null) return;
        int start = findPoweredStart(date, time.start(), time.duration());
        if (start < 0) {
            app.toast("На цю дату немає достатнього вікна зі світлом.");
            return;
        }
        showTaskMove(list, id, time, start, editTask, updated);
    }

    private void showTaskMove(String list, String id, TaskTime time, int start, Runnable editTask, Runnable updated) {
        new AlertDialog.Builder(app).setTitle("Перенести завдання?")
            .setMessage("Доступний період · " + PowerSchedule.clock(start) + "–"
                + PowerSchedule.clock(start + time.duration()))
            .setNegativeButton("Скасувати", null)
            .setNeutralButton("Інший час", (dialog, which) -> editTask.run())
            .setPositiveButton("Перенести", (dialog, which) -> {
                prefs.edit().putInt(taskKey(list, id), start).apply();
                app.clearScheduleEntryCache();
                updated.run();
            }).show();
    }

    final class TaskFields {
        private final android.widget.CompoundButton enabled;
        private final CheckBox needsPower;
        private final Button start;
        private final EditText length;
        private int minute;
        private int savedDuration;
        private boolean saveEnabled;
        private boolean savePower;

        TaskFields(LinearLayout parent, String list, String id) {
            String key = taskKey(list, id);
            minute = prefs.getInt(key, 9 * 60);
            enabled = new com.google.android.material.materialswitch.MaterialSwitch(app);
            enabled.setText("Запланувати час");
            enabled.setTextSize(16);
            enabled.setTextColor(app.INK);
            enabled.setMinHeight(app.dp(50));
            enabled.setPadding(0, app.dp(4), 0, app.dp(4));
            enabled.setChecked(id != null && prefs.contains(key));
            parent.addView(enabled);
            LinearLayout timing = app.column();
            parent.addView(timing);
            needsPower = new CheckBox(app);
            LadForm.styleCheck(app, needsPower);
            needsPower.setText("Потребує електроенергії");
            needsPower.setTextColor(app.INK);
            needsPower.setChecked(prefs.getBoolean(key + ".power", prefs.contains(key)));
            parent.addView(needsPower);
            start = app.action("Початок · " + PowerSchedule.clock(minute), this::pickStart);
            timing.addView(start);
            length = LadForm.field(app, parent, "Тривалість, хв", "", String.valueOf(prefs.getInt(key + ".duration",
                enabled.isChecked() ? 30 : 15)), false);
            length.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            timing.setVisibility(enabled.isChecked() ? View.VISIBLE : View.GONE);
            enabled.setOnCheckedChangeListener((view, checked) -> timing.setVisibility(checked ? View.VISIBLE : View.GONE));
        }

        private void pickStart() {
            new android.app.TimePickerDialog(app, (dialog, hour, min) -> {
                minute = hour * 60 + min;
                start.setText("Початок · " + PowerSchedule.clock(minute));
            }, minute / 60, minute % 60, true).show();
        }

        boolean validate(LocalDate date) {
            saveEnabled = enabled.isChecked();
            savePower = needsPower.isChecked();
            if (saveEnabled && date == null) {
                app.toast("Обери дату для запланованого завдання");
                return false;
            }
            try { savedDuration = Integer.parseInt(length.getText().toString()); }
            catch (NumberFormatException error) { savedDuration = 0; }
            if (savedDuration < 1 || savedDuration > 1440 - (saveEnabled ? minute : 0)) {
                length.setError("Вкажи тривалість до кінця доби");
                return false;
            }
            return true;
        }

        void save(String list, String id) {
            if (id.isEmpty()) return;
            String key = taskKey(list, id);
            SharedPreferences.Editor edit = prefs.edit();
            if (saveEnabled) edit.putInt(key, minute);
            else edit.remove(key);
            edit.putInt(key + ".duration", savedDuration).putBoolean(key + ".power", savePower);
            edit.apply();
            app.clearScheduleEntryCache();
        }
    }

    private void refresh(boolean manual) {
        PowerScheduleManager.refresh(app, manual);
        if (manual) app.toast("Запит на оновлення графіка");
    }

    private void chooseGroup() {
        new MaterialAlertDialogBuilder(app).setTitle("Підчерга")
            .setItems(new String[]{"Вибрати вручну", "Знайти за адресою"}, (dialog, which) -> {
                if (which == 0) {
                    List<String> groups = new ArrayList<>();
                    for (int i = 1; i <= 6; i++) { groups.add(i + ".1"); groups.add(i + ".2"); }
                    chooseFrom(groups);
                } else lookup(Collections.emptyList());
            }).setNegativeButton("Скасувати", null).show();
    }

    private void chooseFrom(List<String> groups) {
        new MaterialAlertDialogBuilder(app).setTitle(groups.size() == 1 ? "Знайдена підчерга" : "Вибери підчергу")
            .setItems(groups.toArray(new String[0]), (dialog, index) -> {
                prefs.edit().putString(PowerScheduleManager.GROUP, groups.get(index)).apply();
                PowerScheduleManager.configure(app);
                redraw();
                refresh(false);
            }).setNegativeButton("Скасувати", null).show();
    }

    private void lookup(List<PowerOutageProvider.Choice> path) {
        if (path.size() == 4) {
            addressRequest(() -> PowerScheduleManager.PROVIDER.resolve(path), groups -> {
                if (groups.isEmpty()) unavailable("Підчергу за адресою не знайдено");
                else chooseFrom(groups);
            });
            return;
        }
        String[] titles = {"Дільниця Полтаваобленерго", "Населений пункт", "Вулиця", "Номер будинку"};
        addressRequest(() -> PowerScheduleManager.PROVIDER.addresses(path), options -> {
            if (options.isEmpty()) {
                unavailable("За цією адресою немає результатів");
                return;
            }
            LinearLayout form = app.dialogBody();
            EditText filter = LadForm.field(app, form, titles[path.size()], "Пошук", "", false);
            ListView list = new ListView(app);
            form.addView(list, new LinearLayout.LayoutParams(-1, app.dp(300)));
            ArrayAdapter<PowerOutageProvider.Choice> adapter = new ArrayAdapter<>(app,
                android.R.layout.simple_list_item_1, new ArrayList<>(options));
            list.setAdapter(adapter);
            filter.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                    String query = text.toString().trim().toLowerCase(Locale.ROOT);
                    adapter.clear();
                    for (PowerOutageProvider.Choice choice : options) {
                        if (choice.name().toLowerCase(Locale.ROOT).contains(query)) adapter.add(choice);
                    }
                }
                @Override public void afterTextChanged(Editable text) {}
            });
            androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(app).setTitle(titles[path.size()]).setView(form)
                .setNegativeButton("Скасувати", null).setNeutralButton("Назад", (d, w) -> {
                    if (path.isEmpty()) chooseGroup();
                    else lookup(path.subList(0, path.size() - 1));
                }).create();
            list.setOnItemClickListener((parent, view, index, id) -> {
                List<PowerOutageProvider.Choice> next = new ArrayList<>(path);
                next.add(adapter.getItem(index));
                dialog.dismiss();
                lookup(next);
            });
            dialog.show();
        });
    }

    private void unavailable(String text) {
        new MaterialAlertDialogBuilder(app).setMessage(text).setPositiveButton("Вибрати підчергу", (d, w) -> chooseGroup())
            .setNegativeButton("Скасувати", null).show();
    }

    private <T> void addressRequest(java.util.concurrent.Callable<T> request, Consumer<T> display) {
        ProgressBar progress = new ProgressBar(app);
        androidx.appcompat.app.AlertDialog wait = new MaterialAlertDialogBuilder(app).setTitle("Пошук адреси").setView(progress)
            .setNegativeButton("Скасувати", null).show();
        Future<?> job = addresses.submit(() -> {
            try {
                T result = request.call();
                app.runOnUiThread(() -> {
                    if (!wait.isShowing() || app.isFinishing() || app.isDestroyed()) return;
                    wait.dismiss();
                    display.accept(result);
                });
            } catch (Exception failure) {
                app.runOnUiThread(() -> {
                    if (!wait.isShowing() || app.isFinishing() || app.isDestroyed()) return;
                    wait.dismiss();
                    unavailable("Не вдалося завантажити адреси Полтаваобленерго");
                });
            }
        });
        wait.setOnCancelListener(dialog -> job.cancel(true));
    }

    private void settings() {
        LinearLayout form = app.dialogBody();
        LinearLayout timeline = app.card(form, "Години на шкалі");
        Spinner from = hours(timeline, "З години", 0, 23, prefs.getInt("timelineStartHour", 7));
        Spinner until = hours(timeline, "До години", 1, 24, prefs.getInt("timelineEndHour", 23));
        LinearLayout notifications = app.card(form, "Сповіщення");
        LinearLayout display = app.card(form, "Календар і розклад");
        CheckBox showDay = new CheckBox(app);
        LadForm.styleCheck(app, showDay);
        showDay.setText("Показувати графік у розкладі дня");
        showDay.setTextColor(app.INK);
        showDay.setChecked(prefs.getBoolean("timelineDay", true));
        display.addView(showDay);
        String[] names = {"Перед відключенням", "Перед відновленням", "Зміна графіка", "Графік на завтра",
            "Показувати в календарі", "Конфлікти розкладу з відключеннями"};
        String[] keys = {"off", "on", "change", "tomorrow", "calendar", "planConflicts"};
        List<CheckBox> boxes = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            CheckBox box = new CheckBox(app);
            LadForm.styleCheck(app, box);
            box.setText(names[i]);
            box.setTextColor(app.INK);
            box.setChecked(prefs.getBoolean(keys[i], i >= 4));
            boxes.add(box);
            (i < 4 ? notifications : display).addView(box);
        }
        int[] periods = {15, 30, 60};
        int[] leads = {5, 15, 30, 60};
        Spinner period = minutes(display, "Оновлення кожні", periods, prefs.getInt("period", 30));
        Spinner lead = minutes(notifications, "Попереджати за", leads, prefs.getInt("lead", 15));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(app).setTitle("Налаштування електроенергії").setView(app.scrollDialog(form))
            .setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", null).show();
        app.styleDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                int startHour = from.getSelectedItemPosition();
                int endHour = until.getSelectedItemPosition() + 1;
                if (endHour <= startHour) {
                    app.toast("Кінцева година має бути пізнішою за початкову");
                    return;
                }
                SharedPreferences.Editor edit = prefs.edit().putInt("timelineStartHour", startHour)
                    .putInt("timelineEndHour", endHour).putBoolean("timelineDay", showDay.isChecked());
                boolean wantsAlerts = false;
                for (int i = 0; i < keys.length; i++) {
                    edit.putBoolean(keys[i], boxes.get(i).isChecked());
                    if (i != 4 && boxes.get(i).isChecked()) wantsAlerts = true;
                }
                edit.putInt("period", periods[period.getSelectedItemPosition()])
                    .putInt("lead", leads[lead.getSelectedItemPosition()]).apply();
                if (!group().isEmpty()) PowerScheduleManager.configure(app);
                PlanAlerts.checkAsync(app);
                if (wantsAlerts && Build.VERSION.SDK_INT >= 33
                    && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    app.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 109);
                }
                dialog.dismiss();
                redraw();
            });
    }

    private Spinner hours(LinearLayout form, String title, int first, int last, int selected) {
        String[] labels = new String[last - first + 1];
        for (int i = 0; i < labels.length; i++) labels[i] = PowerSchedule.clock((first + i) * 60);
        return select(form, title, labels, selected - first);
    }

    private Spinner minutes(LinearLayout form, String title, int[] values, int selected) {
        String[] labels = new String[values.length];
        int index = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] + " хв";
            if (values[i] == selected) index = i;
        }
        return select(form, title, labels, index);
    }

    private Spinner select(LinearLayout form, String title, String[] labels, int index) {
        TextView caption = app.label(title, 14, app.INK, true);
        Spinner spinner = new Spinner(app);
        spinner.setId(View.generateViewId());
        caption.setLabelFor(spinner.getId());
        form.addView(caption);
        var adapter = new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, labels);
        spinner.setAdapter(adapter);
        spinner.setSelection(index);
        form.addView(spinner);
        return spinner;
    }

    static String duration(int minutes) {
        if (minutes < 60) return minutes + " хв";
        return minutes / 60 + " год" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " хв");
    }

    /** Колір статусу електропостачання — спільний для шкали й бейджів «Розкладу дня». */
    static int statusTint(MainActivity app, PowerSchedule.Status status) {
        boolean dark = Color.luminance(app.PAPER) < .35;
        return switch (status) {
            case AVAILABLE -> dark ? 0xFF78D6AA : 0xFF008567;
            case OUTAGE -> dark ? 0xFFFF9699 : 0xFFCA2043;
            case POSSIBLE_OUTAGE -> dark ? 0xFFFFCB73 : 0xFFE49B16;
            case UNKNOWN -> app.MUTED;
        };
    }

    private int tint(PowerSchedule.Status status) {
        return statusTint(app, status);
    }

    private final class Timeline extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final Path clip = new Path();
        private final PowerSchedule.Range[] ranges;
        private final LocalDate date;
        private final int top;
        private final int bottom;
        private final float labelSize;
        private final String[] labels = new String[5];
        private final int[] labelMinutes = new int[5];
        private int labelCount;
        private int markerMinute = -1;
        private final int from;
        private final int until;

        private final boolean compact;
        private final boolean showPower;
        private final Runnable clockTick = new Runnable() {
            @Override public void run() {
                if (!isAttachedToWindow()) return;
                ZonedDateTime now = ZonedDateTime.now(PowerSchedule.KYIV);
                int minute = now.getHour() * 60 + now.getMinute();
                int next = now.toLocalDate().equals(date) && minute >= from && minute <= until ? minute : -1;
                if (next != markerMinute) {
                    markerMinute = next;
                    invalidate();
                }
                if (!date.isBefore(now.toLocalDate()))
                    postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
            }
        };

        Timeline(PowerSchedule.Day day, LocalDate date, int from, int until, boolean compact, boolean showPower) {
            super(app);
            this.ranges = day == null ? new PowerSchedule.Range[0] : day.ranges().toArray(new PowerSchedule.Range[0]);
            this.date = date;
            this.from = from;
            this.until = until;
            this.compact = compact;
            this.showPower = showPower;
            top = app.dp(9);
            bottom = app.dp(compact ? 19 : 23);
            labelSize = compact ? previewLabelSize() : 11 * getResources().getDisplayMetrics().scaledDensity;
            int height = compact ? app.dp(27) + (int) Math.ceil(labelSize * 1.25f) : app.dp(48);
            setLayoutParams(new LinearLayout.LayoutParams(-1, height));
            setContentDescription(!showPower ? "Часова шкала " + PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until)
                : day == null ? "Графік відсутній" : "Графік за " + day.date().format(DATE) + " · "
                + day.ranges().stream().filter(range -> range.from() < until && range.until() > from)
                .map(range -> PowerSchedule.clock(Math.max(from, range.from())) + "–"
                + PowerSchedule.clock(Math.min(until, range.until())) + " " + range.status().label)
                .collect(java.util.stream.Collectors.joining(", ")));
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            clockTick.run();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(clockTick);
            super.onDetachedFromWindow();
        }
        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            track.set(0, top, width, bottom);
            float radius = app.dp(compact ? 5 : 7);
            clip.rewind();
            clip.addRoundRect(track, radius, radius, Path.Direction.CW);
            paint.setTextSize(labelSize);
            int intervals = Math.max(1, Math.min(4, (until - from) / 60));
            if (compact) {
                float labelWidth = paint.measureText("00:00") + app.dp(6);
                intervals = Math.min(intervals, Math.max(1, (int) (width / labelWidth) - 1));
            }
            labelCount = intervals + 1;
            for (int i = 0; i < labelCount; i++) {
                int minute = i == intervals ? until : from + (until - from) * i / intervals;
                labels[i] = PowerSchedule.clock(minute);
                labelMinutes[i] = minute;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setColor(showPower ? tint(PowerSchedule.Status.UNKNOWN) : app.SOFT);
            canvas.save();
            canvas.clipPath(clip);
            canvas.drawRect(track, paint);
            for (PowerSchedule.Range range : ranges) {
                int start = Math.max(from, range.from());
                int end = Math.min(until, range.until());
                if (start >= end) continue;
                paint.setColor(tint(range.status()));
                canvas.drawRect(x(start), top, x(end), bottom, paint);
            }
            canvas.restore();
            if (markerMinute >= 0) {
                float edge = app.dp(2);
                float marker = Math.max(edge, Math.min(getWidth() - edge, x(markerMinute)));
                paint.setColor(app.WHITE);
                canvas.drawRect(marker - edge, top - app.dp(3), marker + edge, bottom + app.dp(3), paint);
                paint.setColor(app.INK);
                canvas.drawRect(marker - app.dp(1), top - app.dp(3), marker + app.dp(1), bottom + app.dp(3), paint);
            }
            paint.setColor(app.MUTED);
            float baseline = compact ? bottom + app.dp(5) - paint.ascent() : bottom + app.dp(14);
            for (int i = 0; i < labelCount; i++) {
                paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == labelCount - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER);
                canvas.drawText(labels[i], x(labelMinutes[i]), baseline, paint);
            }
        }

        private float x(int minute) { return (minute - from) * getWidth() / (float) Math.max(1, until - from); }

        private float previewLabelSize() {
            return android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                14, getResources().getDisplayMetrics());
        }
    }
}



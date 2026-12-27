package app.lad.android;

import android.graphics.Color;
import android.graphics.Rect;
import android.content.res.ColorStateList;

import android.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import app.lad.android.weather.Forecast;
import app.lad.android.weather.WeatherStore;
import org.json.JSONArray;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

final class HabitUi {
    private static final String[] COLOR_NAMES = {"Малиновий", "Блакитний", "М’ятний", "Бурштиновий", "Лавандовий"};
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("uk"));
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("uk"));
    private final MainActivity app;
    private final ArrayList<Runnable> visibleTimers = new ArrayList<>();
    private String category = "";
    private boolean archived;

    HabitUi(MainActivity app) {
        this.app = app;
    }

    JSONArray all() {
        return app.dataSnapshot().optJSONArray("habits");
    }

    void showCategory(String name) {
        category = name;
        archived = false;
    }

    void calendarGrid(LinearLayout panel, LocalDate first, LocalDate date, int count, boolean month,
                      Consumer<LocalDate> select, java.util.Map<LocalDate, Integer> minutes,
                      ArrayList<Runnable> updates) {
        LinearLayout row = app.row();
        if (month) {
            panel.addView(row);
            for (String name : HabitPlan.DAYS) {
                TextView label = app.label(name, 12, app.MUTED, true);
                label.setGravity(Gravity.CENTER);
                row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            }
        }
        for (int i = 0; i < count; i++) {
            if (i % 7 == 0) {
                row = app.row();
                panel.addView(row);
            }
            LocalDate choice = first.plusDays(i);
            var tile = calendarDayTile(choice, choice.equals(date), minutes.get(choice),
                () -> select.accept(choice), updates, month, choice.getMonth() != date.getMonth());
            row.addView(tile, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    private LinearLayout calendarDayTile(LocalDate date, boolean selected, int minutes, Runnable select,
                                        ArrayList<Runnable> updateWeather, boolean month, boolean adjacent) {
        LinearLayout tile = app.column();
        tile.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tile.setPadding(app.dp(1), app.dp(month ? 4 : 8), app.dp(1), app.dp(month ? 3 : 7));
        GradientDrawable surface = app.shape(selected ? app.GREEN : Color.TRANSPARENT, 14);
        boolean today = date.equals(LocalDate.now());
        if (!selected && today) surface.setStroke(app.dp(1), app.GREEN);
        if (month && adjacent && !selected && !today) tile.setAlpha(0.35f);
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf((app.GREEN & 0x00FFFFFF) | 0x29000000),
            surface, app.shape(Color.WHITE, 14)));
        tile.setSelected(selected);
        tile.setFocusable(true);
        tile.setOnClickListener(view -> select.run());
        tile.setContentDescription(date.format(MainActivity.DAY) + ", " + PowerUi.duration(minutes) + " зайнято");
        tile.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });

        int ink = selected ? app.ON_PRIMARY : adjacent ? app.MUTED : app.INK;
        TextView weekdayLabel = app.label(weekday(date), 11, selected ? ink : app.MUTED, true);
        TextView number = app.label(Integer.toString(date.getDayOfMonth()), month ? 16 : 26, ink, true);
        TextView weather = app.label("", 11, ink, true);
        for (TextView label : new TextView[]{weekdayLabel, number, weather}) {
            label.setSingleLine(true);
            label.setIncludeFontPadding(false);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        if (!month) tile.addView(weekdayLabel, new LinearLayout.LayoutParams(-1, -2));
        tile.addView(number, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout workload = app.row();
        workload.setPadding(app.dp(month ? 7 : 4), 0, app.dp(month ? 7 : 4), 0);
        int filledColor = selected ? ink : app.GREEN;
        int emptyColor = (filledColor & 0x00FFFFFF) | 0x38000000;
        // Each segment represents one planned hour. A partial hour lights the next segment.
        for (int index = 0; index < 5; index++) {
            View segment = new View(app);
            segment.setBackground(app.shape(minutes > index * 60 ? filledColor : emptyColor, 2));
            var size = new LinearLayout.LayoutParams(0, app.dp(month ? 3 : 4), 1);
            if (index > 0) size.setMarginStart(app.dp(1));
            workload.addView(segment, size);
        }
        var workloadSize = new LinearLayout.LayoutParams(-1, -2);
        workloadSize.topMargin = app.dp(month ? 3 : 6);
        tile.addView(workload, workloadSize);

        if (month) {
            tile.setMinimumHeight(app.dp(48));
            app.diary.dot(tile, date);
            return tile;
        }
        var weatherSize = new LinearLayout.LayoutParams(-1, -2);
        weatherSize.topMargin = app.dp(9);
        tile.addView(weather, weatherSize);
        app.diary.dot(tile,date);
        CharSequence dateDescription = tile.getContentDescription();
        updateWeather.add(() -> bindCalendarWeather(tile, weather, date, dateDescription));
        return tile;
    }

    private void bindCalendarWeather(LinearLayout tile, TextView weather, LocalDate date, CharSequence description) {
        Forecast forecast = app.forecast;
        Forecast.Day daily = null;
        if (forecast != null && WeatherStore.enabled(app)) {
            for (var day : forecast.days) {
                if (date.equals(day.date)) {
                    daily = day;
                    break;
                }
            }
        }
        weather.setVisibility(WeatherStore.enabled(app) ? View.VISIBLE : View.GONE);
        if (daily == null || !Double.isFinite(daily.high) || daily.code < 0) {
            weather.setText("—");
            tile.setContentDescription(description);
            return;
        }
        long high = Math.round(daily.high);
        String temperature = (high > 0 ? "+" : high < 0 ? "−" : "") + Math.abs(high) + "°";
        int code = daily.code;
        String conditions = code == 0 ? "☀ Ясно" : code <= 2 ? "🌤 Мінлива хмарність" :
            code == 3 ? "☁ Хмарно" : code <= 48 ? "🌫 Туман" : code >= 95 ? "⛈ Гроза" :
            (code >= 71 && code <= 77 || code == 85 || code == 86) ? "❄ Сніг" : "🌧 Дощ";
        weather.setText(conditions.substring(0, conditions.indexOf(' ')) + " " + temperature);
        tile.setContentDescription(description + ", " +
            (forecast.stale(WeatherStore.now()) ? "застарілий прогноз, " : "") +
            conditions + ", до " + temperature);
    }

    void daily(LinearLayout parent, LocalDate date) {
        var entries = sorted(false);
        entries.removeIf(habit -> !HabitPlan.scheduled(habit, date) && !HabitPlan.hasResult(habit, date)
            && HabitPlan.entry(habit, date) == null);
        applyCompletedSetting(entries, date);
        if (entries.isEmpty()) {
            parent.addView(app.label("На цю дату немає запланованих звичок.", 15, app.MUTED, false));
            parent.addView(app.action("Додати звичку", () -> edit(null)));
            return;
        }
        int done = 0;
        for (JSONObject habit : entries) if (HabitPlan.done(habit, date)) done++;
        parent.addView(app.label("Виконано " + done + " із " + entries.size(), 14, app.MUTED, true));
        for (JSONObject habit : entries) habitRow(parent, habit, date, false);
    }

    void overview(LinearLayout body, LocalDate date) {
        LinearLayout filters = app.row();
        Button categories = app.action(category.isEmpty() ? "Усі категорії ▾" : category + " ▾", this::pickCategory);
        filters.addView(categories, new LinearLayout.LayoutParams(0, -2, 1));
        filters.addView(app.action(archived ? "Активні" : "Архів", () -> {
            archived = !archived;
            app.render();
        }));
        body.addView(filters);
        LinearLayout panel = app.card(body, archived ? "Архів звичок" : "Мої звички й рутини");
        var entries = sorted(archived);
        entries.removeIf(habit -> !category.isEmpty() && !category.equals(habit.optString("category")));
        applyCompletedSetting(entries, date);
        if (entries.isEmpty()) panel.addView(app.label("У цій добірці поки немає звичок.", 15, app.MUTED, false));
        for (JSONObject habit : entries) {
            habitRow(panel, habit, date, true);
            if (!app.prefs().getBoolean("ladCompact", false)) {
                weekSummary(panel, habit, date);
                app.space(panel, 14);
            }
        }
    }

    private ArrayList<JSONObject> sorted(boolean archived) {
        ArrayList<JSONObject> result = new ArrayList<>();
        JSONArray habits = all();
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit.optBoolean("archived") == archived && app.matchesSearch(habit.optString("name"))) result.add(habit);
        }
        switch (app.prefs().getInt("ladSort", 0)) {
            case 1 -> result.sort(Comparator.comparing(habit -> habit.optString("name"), String.CASE_INSENSITIVE_ORDER));
            case 2 -> { }
            case 3 -> result.sort(Comparator.comparing(habit -> habit.optString("category"), String.CASE_INSENSITIVE_ORDER));
            default -> result.sort(Comparator.comparingInt((JSONObject habit) -> habit.optInt("priority")).reversed());
        }
        return result;
    }

    private void applyCompletedSetting(ArrayList<JSONObject> entries, LocalDate day) {
        int setting = app.prefs().getInt("ladDoneMode", 1);
        if (setting == 1) entries.sort(Comparator.comparing(habit -> HabitPlan.done(habit, day)));
        else if (setting == 2) entries.removeIf(habit -> HabitPlan.done(habit, day));
    }

    private LocalDate weekStart(LocalDate day) {
        int first = app.prefs().getInt("ladWeekStart", 1);
        return day.minusDays(Math.floorMod(day.getDayOfWeek().getValue() - first, 7));
    }

    private static String weekday(LocalDate date) {
        return HabitPlan.DAYS[date.getDayOfWeek().getValue() - 1];
    }

    private void pickCategory() {
        LinearLayout sheet = app.column();
        sheet.setBackground(app.shape(app.WHITE, 24));
        sheet.setPadding(app.dp(18), app.dp(18), app.dp(18), app.dp(14));

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(app).setView(sheet).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }

        LinearLayout top = app.row();
        top.setPadding(app.dp(4), 0, 0, app.dp(10));
        top.addView(app.label("Категорії", 21, app.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button close = app.action("✕", dialog::dismiss);
        close.setTextSize(18);
        close.setTextColor(app.MUTED);
        top.addView(close, new LinearLayout.LayoutParams(app.dp(44), app.dp(44)));
        sheet.addView(top);

        LinearLayout list = app.column();
        JSONObject snapshot = app.dataSnapshot();
        list.addView(categoryPickerRow(dialog, "", "Усі категорії", "Звичок: " + all().length(),
            allCategoriesBadge(), category.isEmpty()));
        for (LadCategories.Entry item : LadCategories.entries(snapshot)) {
            int count = LadCategories.count(snapshot, item.name());
            String detail = count > 0 ? "Звичок: " + count : "Немає звичок";
            list.addView(categoryPickerRow(dialog, item.name(), item.name(), detail,
                LadCategories.emblem(app, item.icon(), item.color()), item.name().equals(category)));
        }
        sheet.addView(app.scrollDialog(list), new LinearLayout.LayoutParams(-1, -2, 1));
        dialog.show();
    }

    private LinearLayout categoryPickerRow(androidx.appcompat.app.AlertDialog dialog, String value, String title, String detail,
                                           android.widget.ImageView badge, boolean selected) {
        LinearLayout line = app.row();
        line.setPadding(app.dp(10), app.dp(9), app.dp(12), app.dp(9));
        line.setBackground(app.shape(selected ? app.SOFT : android.graphics.Color.TRANSPARENT, 16));
        line.addView(badge, new LinearLayout.LayoutParams(app.dp(40), app.dp(40)));
        LinearLayout labels = app.column();
        labels.setPadding(app.dp(12), 0, app.dp(8), 0);
        labels.addView(app.label(title, 16, selected ? app.GREEN : app.INK, true));
        labels.addView(app.label(detail, 12, app.MUTED, false));
        line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) line.addView(app.label("✓", 18, app.GREEN, true));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = app.dp(4);
        line.setLayoutParams(params);
        line.setOnClickListener(view -> {
            category = value;
            dialog.dismiss();
            app.render();
        });
        return line;
    }

    private android.widget.ImageView allCategoriesBadge() {
        android.widget.ImageView view = new android.widget.ImageView(app);
        view.setImageResource(R.drawable.lad_categories);
        view.setImageTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE));
        view.setBackground(app.shape(app.GREEN, 12));
        int inset = app.dp(9);
        view.setPadding(inset, inset, inset, inset);
        view.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        return view;
    }

    private void habitRow(LinearLayout panel, JSONObject habit, LocalDate day, boolean showSchedule) {
        LinearLayout row = app.row();
        int mode = habit.optInt("mode");
        boolean canLog = !day.isAfter(LocalDate.now()) && !habit.optBoolean("archived")
            && (HabitPlan.scheduled(habit, day) || HabitPlan.hasResult(habit, day) || HabitPlan.entry(habit, day) != null);
        var emblem = LadCategories.emblem(app, habit.optInt("icon"), habit.optInt("color"));
        row.addView(emblem, new LinearLayout.LayoutParams(app.dp(40), app.dp(40)));
        LinearLayout text = app.column();
        text.setPadding(app.dp(12), app.dp(10), 0, app.dp(10));
        int textSize = switch (app.prefs().getInt("ladListText", 0)) { case 1 -> 15; case 2 -> 20; default -> 17; };
        text.addView(app.label(habit.optString("name"), textSize, app.INK, true));
        String categoryName = habit.optString("category");
        String caption = (categoryName.isEmpty() ? "" : categoryName + " · ")
            + (habit.optBoolean("routine") ? "Рутина · " : "")
            + (canLog && mode != 0 ? progressText(habit, day) : HabitPlan.description(habit, day));
        if (canLog && mode != 0) caption += " · " + HabitPlan.description(habit, day);
        if (app.prefs().getBoolean("ladPriorities", true) && habit.optInt("priority") > 0) {
            caption += " · " + HabitPlan.PRIORITIES[habit.optInt("priority")];
        }
        if (HabitPlan.skipped(habit, day)) caption += " · перенесено";
        text.addView(app.label(caption, 13, app.MUTED, false));
        Runnable primary = canLog && (!showSchedule || mode == 1)
            ? () -> progress(habit, day) : () -> details(habit, day);
        Runnable secondary = () -> details(habit, day);
        boolean swap = app.prefs().getBoolean("ladSwapGestures", false);
        text.setOnClickListener(view -> (swap ? secondary : primary).run());
        text.setOnLongClickListener(view -> {
            (swap ? primary : secondary).run();
            return true;
        });
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (!canLog) {
            row.addView(app.action("Деталі", () -> details(habit, day)));
        } else {
            View action = switch (mode) {
                case 0 -> habitCheck(habit, day);
                default -> progressButton(habit, day, mode);
            };
            row.addView(action, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        }
        panel.addView(row);
    }

    private View habitCheck(JSONObject habit, LocalDate day) {
        FrameLayout slot = new FrameLayout(app);
        int size = app.dp(48);
        CheckBox check = new CheckBox(app);
        check.setChecked(HabitPlan.done(habit, day));
        check.setContentDescription("Виконано: " + habit.optString("name"));
        check.setOnCheckedChangeListener((button, checked) -> {
            JSONObject previous = HabitPlan.entry(habit, day);
            String note = previous == null ? "" : previous.optString("note");
            HabitPlan.setBinary(habit, day, checked ? Boolean.TRUE : null, note);
            if (app.prefs().getBoolean("ladHaptics", true)) button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            app.commitHabitChanges();
        });
        slot.addView(check, new FrameLayout.LayoutParams(-2, size, Gravity.CENTER));
        slot.setTouchDelegate(new TouchDelegate(new Rect(0, 0, size, size), check));
        return slot;
    }

    private ImageButton progressButton(JSONObject habit, LocalDate day, int mode) {
        ImageButton button = new ImageButton(app, null, android.R.attr.borderlessButtonStyle);
        int padding = app.dp(5);
        button.setPadding(padding, padding, padding, padding);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        String name = habit.optString("name");
        JSONObject entry = HabitPlan.entry(habit, day);
        boolean completeQuantity = mode == 1 && HabitPlan.done(habit, day);
        boolean dark = Color.luminance(app.WHITE) < .5;
        int accent = completeQuantity ? (dark ? 0xff87d7a6 : 0xff3f815d)
            : (dark ? LadSettings.DARK_ACCENTS : LadSettings.LIGHT_ACCENTS)[2];
        int track = LadForm.mix(app.WHITE, accent, dark ? .28f : .20f);
        HabitProgressIcon icon = new HabitProgressIcon(track, accent);
        button.setImageDrawable(icon);
        if (mode == 3) {
            JSONArray items = habit.optJSONArray("checklist");
            int total = items == null ? 0 : items.length();
            icon.show(progressFraction(checkedCount(items, entry), total), HabitProgressIcon.Mark.CHECKLIST);
            button.setContentDescription("Відкрити чекліст: " + name);
            button.setOnClickListener(view -> progress(habit, day));
        } else if (mode == 2) {
            bindHabitTimer(button, icon, habit, day);
        } else {
            double value = entry == null ? 0 : entry.optDouble("value", 0);
            icon.show(completeQuantity ? 1 : progressFraction(value, habit.optDouble("target", 1)),
                completeQuantity ? HabitProgressIcon.Mark.CHECK : HabitProgressIcon.Mark.PLUS);
            button.setContentDescription("Запис кількості: " + name);
            button.setOnClickListener(view -> progress(habit, day));
        }
        return button;
    }

    private void bindHabitTimer(ImageButton button, HabitProgressIcon icon, JSONObject habit, LocalDate day) {
        String id = habit.optString("id");
        String name = habit.optString("name");
        double target = habit.optDouble("target", 1);
        button.setContentDescription("Відкрити таймер: " + name);
        Runnable update = () -> {
            if (!app.timerViewVisible(button)) return;
            MainActivity.HabitFocusProgress focus = app.habitFocusProgress(id, day);
            JSONObject entry = HabitPlan.entry(habit, day);
            double recorded = entry == null ? 0 : entry.optDouble("value", 0);
            float fraction = progressFraction(recorded + focus.millis() / 60_000.0, target);
            icon.show(fraction, focus.running() ? HabitProgressIcon.Mark.PAUSE : HabitProgressIcon.Mark.TIMER);
            String action = (focus.running() ? "Призупинити таймер: " : "Відкрити таймер: ") + name;
            if (!action.equals(button.getContentDescription())) {
                button.setContentDescription(action);
            }
        };
        button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                visibleTimers.add(update);
                update.run();
            }

            @Override public void onViewDetachedFromWindow(View view) {
                visibleTimers.remove(update);
            }
        });
        button.setOnClickListener(view -> app.toggleHabitFocus(habit, day));
    }

    boolean hasVisibleTimers() {
        return !visibleTimers.isEmpty();
    }

    void tickTimers() {
        for (Runnable update : visibleTimers) update.run();
    }

    private static float progressFraction(double value, double target) {
        return value > 0 && target > 0 ? (float) Math.min(1, value / target) : 0;
    }

    private static int checkedCount(JSONArray checklist, JSONObject entry) {
        JSONArray checked = entry == null ? null : entry.optJSONArray("items");
        int count = 0;
        if (checklist != null) for (int i = 0; i < checklist.length(); i++) {
            if (HabitPlan.contains(checked, checklist.optString(i))) count++;
        }
        return count;
    }

    private String progressText(JSONObject habit, LocalDate day) {
        JSONObject entry = HabitPlan.entry(habit, day);
        if (entry == null && HabitPlan.done(habit, day)) return "Виконано";
        if (habit.optInt("mode") == 3) {
            JSONArray checklist = habit.optJSONArray("checklist");
            int done = checkedCount(checklist, entry);
            return done + " / " + (checklist == null ? 0 : checklist.length()) + " пунктів";
        }
        String unit = habit.optInt("mode") == 2 ? "хв" : habit.optString("unit");
        String target = HabitPlan.number(habit.optDouble("target", 1));
        return (entry == null ? "—" : HabitPlan.number(entry.optDouble("value", 0))) + " / "
            + (habit.optBoolean("limit") ? "≤ " : "") + target + (unit.isEmpty() ? "" : " " + unit);
    }

    void toggleFromSchedule(JSONObject habit, LocalDate day) {
        if (habit.optInt("mode") != 0) {
            progress(habit, day);
            return;
        }
        JSONObject previous = HabitPlan.entry(habit, day);
        HabitPlan.setBinary(habit, day, HabitPlan.done(habit, day) ? null : Boolean.TRUE,
            previous == null ? "" : previous.optString("note"));
        app.commitHabitChanges();
    }

    private void progress(JSONObject habit, LocalDate day) {
        progress(habit, day, () -> {});
    }

    void progress(JSONObject habit, LocalDate day, Runnable refreshed) {
        LinearLayout body = app.column();
        body.addView(app.label(day.format(MainActivity.DAY), 14, app.MUTED, true));
        app.space(body, 10);
        JSONObject entry = HabitPlan.entry(habit, day);
        EditText note = LadForm.field(app, body, "Нотатка за день", "Необов’язково", entry == null ? "" : entry.optString("note"), true);
        EditText value;
        Spinner result;
        ArrayList<CheckBox> checks = new ArrayList<>();
        int mode = habit.optInt("mode");
        if (mode == 0) {
            value = null;
            result = formChoice(body, "Підсумок дня", new String[]{"Без відмітки", "Виконано", "Не виконано"},
                !HabitPlan.hasResult(habit, day) ? 0 : HabitPlan.done(habit, day) ? 1 : 2);
        } else if (mode == 3) {
            value = null;
            result = null;
            JSONArray items = habit.optJSONArray("checklist");
            JSONArray checked = entry == null ? null : entry.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                CheckBox check = formCheck(body, items.optString(i), HabitPlan.contains(checked, items.optString(i)));
                checks.add(check);
            }
        } else {
            result = null;
            String initial = entry == null ? "" : HabitPlan.number(entry.optDouble("value", 0));
            String unit = habit.optString("unit").trim();
            double target = habit.optDouble("target", 1);
            if (mode == 1) {
                value = quantityField(body, unit.isEmpty() ? "Фактичне значення" : "Фактичне значення · " + unit,
                    initial, target);
                Button goal = app.action("До цілі · " + HabitPlan.number(target),
                    () -> setQuantity(value, BigDecimal.valueOf(target)));
                body.addView(goal);
            } else {
                value = formNumber(body, "Хвилини", initial);
            }
        }
        LadForm dialog = new LadForm(app, habit.optString("name"), body);
        if (entry != null) {
            dialog.tertiary.setVisibility(View.VISIBLE);
            dialog.tertiary.setText("Очистити запис");
            dialog.tertiary.setOnClickListener(v -> {
                dialog.dismiss();
                habit.optJSONObject("checks").remove(day.toString());
                app.commitHabitChanges();
                refreshed.run();
            });
        }
        dialog.primary.setOnClickListener(view -> {
            try {
                String comment = note.getText().toString().trim();
                if (result != null) {
                    int selected = result.getSelectedItemPosition();
                    HabitPlan.setBinary(habit, day, selected == 0 ? null : selected == 1, comment);
                } else {
                    JSONArray items = new JSONArray();
                    for (CheckBox check : checks) if (check.isChecked()) items.put(check.getText().toString());
                    HabitPlan.setProgress(habit, day, value == null ? 0 : decimal(value, 0), items);
                    JSONObject saved = HabitPlan.entry(habit, day);
                    if (comment.isEmpty()) saved.remove("note");
                    else LadData.put(saved, "note", comment);
                }
                dialog.dismiss();
                app.commitHabitChanges();
                refreshed.run();
            } catch (IllegalArgumentException error) {
                app.toast(error.getMessage());
            }
        });
        dialog.show();
    }

    private void details(JSONObject habit, LocalDate day) {
        LinearLayout body = app.column();
        LinearLayout navigation = app.row();
        body.addView(navigation);
        LinearLayout section = app.column();
        body.addView(section);
        YearMonth[] month = {YearMonth.from(day)};
        Button calendar = app.action("Календар", () -> {});
        Button stats = app.action("Статистика", () -> {});
        navigation.addView(calendar, new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(stats, new LinearLayout.LayoutParams(0, -2, 1));
        java.util.function.Consumer<Boolean> select = showCalendar -> {
            calendar.setBackground(app.shape(showCalendar ? app.SOFT : app.PAPER, 12));
            stats.setBackground(app.shape(showCalendar ? app.PAPER : app.SOFT, 12));
            calendar.setSelected(showCalendar);
            stats.setSelected(!showCalendar);
            if (showCalendar) renderMonth(section, habit, month);
            else history(section, habit);
        };
        calendar.setOnClickListener(v -> select.accept(true));
        stats.setOnClickListener(v -> select.accept(false));
        select.accept(true);
        LadForm dialog = new LadForm(app, habit.optString("name"), body);
        dialog.secondary.setText("Закрити");
        dialog.primary.setText("Налаштувати");
        dialog.primary.setOnClickListener(v -> { dialog.dismiss(); edit(habit); });
        dialog.tertiary.setVisibility(View.VISIBLE);
        dialog.tertiary.setText(habit.optBoolean("archived") ? "Відновити" : "До архіву");
        dialog.tertiary.setOnClickListener(v -> {
                dialog.dismiss();
                LadData.put(habit, "archived", !habit.optBoolean("archived"));
                app.commitHabitChanges();
            });
        if (!habit.optBoolean("archived")) {
            body.addView(app.action("Почати фокус", () -> {
                dialog.dismiss();
                app.openHabitFocus(habit);
            }), 1);
        }
        dialog.show();
    }

    private void weekSummary(LinearLayout parent, JSONObject habit, LocalDate date) {
        LinearLayout strip = app.row();
        LocalDate first = weekStart(date);
        for (int i = 0; i < 7; i++) {
            LocalDate day = first.plusDays(i);
            strip.addView(dayCell(habit, day, weekday(day) + "\n" + day.getDayOfMonth(), true),
                new LinearLayout.LayoutParams(0, app.dp(50), 1));
        }
        parent.addView(strip);
    }

    private void renderMonth(LinearLayout body, JSONObject habit, YearMonth[] month) {
        body.removeAllViews();
        LinearLayout heading = app.row();
        heading.addView(app.action("‹", () -> {
            month[0] = month[0].minusMonths(1);
            renderMonth(body, habit, month);
        }));
        TextView monthLabel = app.label(month[0].atDay(1).format(MONTH), 19, app.INK, true);
        monthLabel.setGravity(Gravity.CENTER);
        heading.addView(monthLabel, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(app.action("›", () -> {
            month[0] = month[0].plusMonths(1);
            renderMonth(body, habit, month);
        }));
        body.addView(heading);
        LocalDate first = weekStart(month[0].atDay(1));
        LinearLayout weekdays = app.row();
        for (int i = 0; i < 7; i++) {
            TextView text = app.label(weekday(first.plusDays(i)), 13, app.MUTED, true);
            text.setGravity(Gravity.CENTER);
            weekdays.addView(text, new LinearLayout.LayoutParams(0, app.dp(34), 1));
        }
        body.addView(weekdays);
        for (int week = 0; week < 6; week++) {
            LinearLayout row = app.row();
            for (int i = 0; i < 7; i++) {
                LocalDate day = first.plusDays(week * 7L + i);
                boolean inMonth = month[0].equals(YearMonth.from(day));
                Button cell = dayCell(habit, day, Integer.toString(day.getDayOfMonth()), inMonth);
                if (cell.isEnabled()) cell.setOnClickListener(view -> progress(habit, day, () -> renderMonth(body, habit, month)));
                row.addView(cell, new LinearLayout.LayoutParams(0, app.dp(45), 1));
            }
            body.addView(row);
        }
        app.space(body, 10);
        body.addView(app.label("✓ Виконано   ·   × Не виконано   ·   ○ Заплановано", 13, app.MUTED, false));
        body.addView(app.label(HabitPlan.description(habit, month[0].atDay(1)), 15, app.MUTED, true));
        String note = habit.optString("note");
        if (!note.isEmpty()) body.addView(app.label(note, 16, app.INK, false));
    }

    private Button dayCell(JSONObject habit, LocalDate day, String label, boolean visible) {
        boolean hasEntry = HabitPlan.hasResult(habit, day);
        boolean scheduled = visible && (HabitPlan.scheduled(habit, day) || hasEntry || HabitPlan.entry(habit, day) != null);
        boolean done = scheduled && HabitPlan.done(habit, day);
        String marker = !scheduled ? "" : done ? " ✓" : hasEntry ? " ×" : " ○";
        Button cell = app.action(visible ? label + marker : "", () -> progress(habit, day));
        cell.setTextSize(12);
        cell.setMinWidth(0);
        cell.setPadding(0, 0, 0, 0);
        cell.setEnabled(scheduled && !day.isAfter(LocalDate.now()) && !habit.optBoolean("archived"));
        cell.setContentDescription(day.format(MainActivity.DAY) + (done ? ", виконано" : hasEntry ? ", не виконано"
            : scheduled ? ", заплановано" : ""));
        cell.setTextColor(done ? 0xFF85DABA : hasEntry ? 0xFFFFA58E : app.INK);
        if (scheduled) {
            GradientDrawable background = app.shape(done ? 0xFF1D4C45 : app.WHITE, 10);
            background.setStroke(app.dp(1), done ? 0xFF519C85 : app.SOFT);
            cell.setBackground(background);
        }
        return cell;
    }

    private void history(LinearLayout body, JSONObject habit) {
        body.removeAllViews();
        LocalDate today = LocalDate.now();
        LocalDate start = LocalDate.parse(habit.optString("start"));
        LocalDate first = today.minusDays(29);
        int planned = 0;
        int completed = 0;
        int best = 0;
        int streak = 0;
        int current = 0;
        boolean flexible = habit.optInt("schedule") == 5;
        LocalDate from = start.isBefore(today.minusYears(50)) ? today.minusYears(50) : start;
        if (flexible) {
            int period = habit.optInt("period");
            for (LocalDate date = HabitPlan.periodStart(period, from); !date.isAfter(today);
                    date = HabitPlan.nextPeriod(period, date)) {
                LocalDate end = HabitPlan.nextPeriod(period, date);
                if (!habit.optString("end").isEmpty() && date.isAfter(LocalDate.parse(habit.optString("end")))) break;
                boolean met = HabitPlan.periodCount(habit, date) >= habit.optInt("quota", 1);
                boolean open = end.isAfter(today);
                if (met) best = Math.max(best, ++streak);
                else if (!open) streak = 0;
                if (end.isAfter(first) && (met || !open)) {
                    planned++;
                    if (met) completed++;
                }
            }
            current = streak;
        } else {
            for (LocalDate day = from; !day.isAfter(today); day = day.plusDays(1)) {
                if (!HabitPlan.scheduled(habit, day)) continue;
                boolean done = HabitPlan.done(habit, day);
                if (done) best = Math.max(best, ++streak);
                else if (!day.equals(today)) streak = 0;
                if (!day.isBefore(first)) {
                    planned++;
                    if (done) completed++;
                }
            }
            current = streak;
        }
        body.addView(app.label("За останні 30 днів", 16, app.INK, true));
        body.addView(app.label((planned == 0 ? "—" : Math.round(100f * completed / planned) + "%")
            + " · " + completed + " із " + planned + (flexible ? " періодів" : " запланованих днів"), 15, app.MUTED, false));
        body.addView(app.label("Поточна серія · " + current + "     Найкраща · " + best, 15, app.MUTED, false));
        if (app.prefs().getBoolean("ladAwards", true)) {
            int next = 0;
            for (int milestone : new int[]{1, 7, 15, 30, 60, 100}) if (milestone > best) { next = milestone; break; }
            String steps = flexible ? " пер." : " дн.";
            body.addView(app.label("Етапи · найкраща серія " + best + steps
                + (next == 0 ? "" : " / наступний " + next + steps), 14, app.GREEN, true));
        }
        appendTotals(body, habit, today);
        trends(body, habit);
        app.space(body, 14);
        LinearLayout grid = app.row();
        for (int i = 0; i < 30; i++) {
            LocalDate date = first.plusDays(i);
            View mark = new View(app);
            mark.setContentDescription(date.format(MainActivity.DAY) + (HabitPlan.done(habit, date) ? " · виконано" : ""));
            mark.setBackground(app.shape(HabitPlan.done(habit, date) ? app.GREEN : app.SOFT, 2));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, app.dp(16), 1);
            params.setMargins(0, 0, app.dp(2), 0);
            grid.addView(mark, params);
        }
        body.addView(grid);
        for (LocalDate day = today; !day.isBefore(first); day = day.minusDays(1)) {
            if (!HabitPlan.scheduled(habit, day) && !HabitPlan.done(habit, day) && HabitPlan.entry(habit, day) == null) continue;
            String result = habit.optInt("mode") == 0
                ? HabitPlan.done(habit, day) ? "Виконано" : HabitPlan.hasResult(habit, day) ? "Не виконано" : "Без відмітки"
                : progressText(habit, day);
            JSONObject item = HabitPlan.entry(habit, day);
            String note = item == null ? "" : item.optString("note");
            body.addView(app.label(day.format(MainActivity.DAY) + " · " + result
                + (note.isEmpty() ? "" : "\n" + note), 14, app.INK, false));
        }
    }

    private void appendTotals(LinearLayout body, JSONObject habit, LocalDate today) {
        section(body, "Підсумки за періодами");
        JSONObject goals = habit.optJSONObject("extraGoals");
        for (int i = 0; i < HabitPlan.GOAL_KEYS.length; i++) {
            String key = HabitPlan.GOAL_KEYS[i];
            if (i == 4 && (goals == null || !goals.has(key))) continue;
            LocalDate from = i < 3 ? HabitPlan.periodStart(i, today) : i == 4 ? today : null;
            double total = HabitPlan.total(habit, from, today);
            String unit = habit.optInt("mode") == 2 ? " хв" : habit.optInt("mode") == 1 && !habit.optString("unit").isEmpty()
                ? " " + habit.optString("unit") : "";
            String summary = HabitPlan.GOAL_LABELS[i] + " · " + HabitPlan.number(total);
            if (goals != null && goals.has(key)) {
                double goal = goals.optDouble(key);
                summary += " / " + HabitPlan.number(goal);
                if (total >= goal) summary += unit + " ✓";
                else summary += unit;
            } else summary += unit;
            body.addView(app.label(summary, 15, app.MUTED, false));
        }
    }

    private void trends(LinearLayout body, JSONObject habit) {
        section(body, "Динаміка");
        LinearLayout display = app.column();
        body.addView(display);
        int[] period = {1};
        LocalDate[] selected = {LocalDate.now()};
        CheckBox average = new CheckBox(app);
        average.setText("Середнє за день");
        Runnable draw = () -> renderTrend(display, habit, selected, period[0], average.isChecked());
        LinearLayout modes = app.row();
        for (int i = 0; i < HabitPlan.PERIODS.length; i++) {
            int mode = i;
            modes.addView(app.action(HabitPlan.PERIODS[i], () -> {
                period[0] = mode;
                draw.run();
            }), new LinearLayout.LayoutParams(0, -2, 1));
        }
        body.addView(modes, body.indexOfChild(display));
        body.addView(average, body.indexOfChild(display));
        average.setOnCheckedChangeListener((button, enabled) -> draw.run());
        draw.run();
    }

    private void renderTrend(LinearLayout host, JSONObject habit, LocalDate[] selected, int period, boolean average) {
        host.removeAllViews();
        LocalDate first = period == 0 ? weekStart(selected[0]) : HabitPlan.periodStart(period, selected[0]);
        LocalDate end = HabitPlan.nextPeriod(period, first);
        LocalDate now = LocalDate.now();
        LinearLayout heading = app.row();
        heading.addView(app.action("‹", () -> {
            selected[0] = first.minusDays(1);
            renderTrend(host, habit, selected, period, average);
        }));
        String title = switch (period) {
            case 0 -> first.format(MONTH_DAY) + " – " + end.minusDays(1).format(MONTH_DAY);
            case 2 -> Integer.toString(first.getYear());
            default -> first.format(MONTH);
        };
        TextView label = app.label(title, 14, app.INK, true);
        label.setGravity(Gravity.CENTER);
        heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        Button next = app.action("›", () -> {
            selected[0] = end;
            renderTrend(host, habit, selected, period, average);
        });
        next.setEnabled(!end.isAfter(now));
        heading.addView(next);
        host.addView(heading);
        ArrayList<Double> buckets = new ArrayList<>();
        double max = 0;
        double total = 0;
        int success = 0, fail = 0, pending = 0;
        for (LocalDate cursor = first; cursor.isBefore(end); ) {
            LocalDate until = period == 2 ? cursor.plusMonths(1) : cursor.plusDays(1);
            int days = 0;
            double value = 0;
            for (LocalDate date = cursor; date.isBefore(until) && !date.isAfter(now); date = date.plusDays(1)) {
                if (HabitPlan.hasResult(habit, date)) {
                    if (HabitPlan.done(habit, date)) success++;
                    else fail++;
                    value += HabitPlan.recordedValue(habit, date);
                } else if (HabitPlan.scheduled(habit, date)) pending++;
                days++;
            }
            total += value;
            if (average && days > 0) value /= days;
            buckets.add(value);
            max = Math.max(max, value);
            cursor = until;
        }
        LinearLayout chart = app.row();
        chart.setGravity(Gravity.BOTTOM);
        for (int i = 0; i < buckets.size(); i++) {
            double value = buckets.get(i);
            View bar = new View(app);
            bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            String point = period == 2 ? first.plusMonths(i).format(MONTH) : first.plusDays(i).format(MainActivity.DAY);
            bar.setContentDescription(point + " · " + HabitPlan.number(value));
            bar.setBackground(app.shape(value == 0 ? app.SOFT : app.GREEN, 3));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0,
                app.dp(value == 0 ? 3 : Math.max(4, (int) Math.round(64 * value / max))), 1);
            size.setMargins(app.dp(1), 0, app.dp(1), 0);
            chart.addView(bar, size);
        }
        host.addView(chart, new LinearLayout.LayoutParams(-1, app.dp(68)));
        host.addView(app.label("Разом · " + HabitPlan.number(total), 15, app.INK, true));
        host.addView(app.label(success + " виконано  ·  " + fail + " не виконано  ·  " + pending + " без відмітки",
            14, app.MUTED, false));
    }

    void edit(JSONObject existing) {
        edit(existing, existing == null ? new JSONObject() : existing, null);
    }

    void editDraft(JSONObject values, Consumer<Boolean> completion) {
        edit(null, values, completion);
    }

    private void edit(JSONObject existing, JSONObject values, Consumer<Boolean> completion) {
        LinearLayout body = app.column();
        TextView stepTitle = app.label("", 19, app.INK, true);
        stepTitle.setAccessibilityHeading(true);
        body.addView(stepTitle);
        String[] stepLabels = {"Назва й категорія", "Оцінка прогресу", "Розклад звички", "Нагадування й оформлення"};
        LinearLayout[] steps = new LinearLayout[stepLabels.length];
        for (int i = 0; i < steps.length; i++) {
            steps[i] = app.column();
            steps[i].setPadding(0, app.dp(12), 0, 0);
            body.addView(steps[i]);
        }
        EditText name = LadForm.field(app, steps[0], "Назва", "Наприклад, ранкова зарядка", values.optString("name"), false);
        EditText note = LadForm.field(app, steps[0], "Нотатка", "Необов’язково", values.optString("note"), true);
        EditText group = LadForm.field(app, steps[0], "Категорія", "Без категорії", values.optString("category"), false);

        final int[] chosenPriority = {Math.max(0, Math.min(2, values.optInt("priority")))};
        final int[] chosenIcon = {Math.max(0, Math.min(HabitPlan.ICONS.length - 1, values.optInt("icon")))};
        final int[] chosenColor = {Math.max(0, Math.min(HabitPlan.COLORS.length - 1, values.optInt("color")))};

        steps[3].addView(app.label("Пріоритет", 14, app.MUTED, true));
        app.space(steps[3], 6);
        LinearLayout priorityRow = app.row();
        int[] priorityDots = {app.GREEN, 0xFFE6A700, 0xFFE53935};
        LinearLayout[] priorityBtns = new LinearLayout[HabitPlan.PRIORITIES.length];
        Runnable refreshPriorities = () -> {
            for (int i = 0; i < priorityBtns.length; i++) {
                boolean sel = i == chosenPriority[0];
                GradientDrawable bg = app.shape(sel ? app.SOFT : app.PAPER, 14);
                bg.setStroke(app.dp(sel ? 2 : 1), sel ? priorityDots[i]
                    : Color.argb(35, Color.red(app.MUTED), Color.green(app.MUTED), Color.blue(app.MUTED)));
                priorityBtns[i].setBackground(bg);
                priorityBtns[i].setSelected(sel);
            }
        };
        for (int i = 0; i < HabitPlan.PRIORITIES.length; i++) {
            int idx = i;
            LinearLayout btn = app.row();
            btn.setGravity(Gravity.CENTER);
            btn.setMinimumHeight(app.dp(48));
            btn.setFocusable(true);
            btn.setPadding(app.dp(8), app.dp(10), app.dp(8), app.dp(10));
            View dot = new View(app);
            dot.setBackground(app.shape(priorityDots[idx], 10));
            LinearLayout.LayoutParams dpParams = new LinearLayout.LayoutParams(app.dp(10), app.dp(10));
            dpParams.rightMargin = app.dp(6);
            btn.addView(dot, dpParams);
            TextView lbl = app.label(HabitPlan.PRIORITIES[idx], 13, app.INK, true);
            btn.addView(lbl);
            btn.setOnClickListener(v -> {
                chosenPriority[0] = idx;
                refreshPriorities.run();
            });
            priorityBtns[idx] = btn;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -2, 1);
            bp.setMargins(app.dp(3), 0, app.dp(3), 0);
            priorityRow.addView(btn, bp);
        }
        steps[3].addView(priorityRow);
        refreshPriorities.run();
        app.space(steps[3], 12);

        steps[3].addView(app.label("Іконка", 14, app.MUTED, true));
        app.space(steps[3], 6);
        LinearLayout iconGrid = app.column();
        android.widget.FrameLayout[] iconTiles = new android.widget.FrameLayout[HabitPlan.ICONS.length];
        Runnable refreshIcons = () -> {
            for (int i = 0; i < iconTiles.length; i++) {
                boolean sel = i == chosenIcon[0];
                iconTiles[i].removeAllViews();
                android.widget.ImageView emblem = LadCategories.emblem(app, i, chosenColor[0]);
                android.widget.FrameLayout.LayoutParams ep = new android.widget.FrameLayout.LayoutParams(app.dp(38), app.dp(38));
                ep.gravity = Gravity.CENTER;
                iconTiles[i].addView(emblem, ep);
                GradientDrawable bg = app.shape(sel ? app.SOFT : app.PAPER, 14);
                bg.setStroke(app.dp(sel ? 2 : 1), sel ? app.GREEN
                    : Color.argb(30, Color.red(app.MUTED), Color.green(app.MUTED), Color.blue(app.MUTED)));
                iconTiles[i].setBackground(bg);
                iconTiles[i].setSelected(sel);
            }
        };
        for (int rowOffset = 0; rowOffset < HabitPlan.ICONS.length; rowOffset += 5) {
            LinearLayout iRow = app.row();
            for (int i = rowOffset; i < Math.min(rowOffset + 5, HabitPlan.ICONS.length); i++) {
                int idx = i;
                android.widget.FrameLayout tile = new android.widget.FrameLayout(app);
                tile.setContentDescription(LadCategories.ICON_NAMES[idx]);
                tile.setFocusable(true);
                tile.setOnClickListener(v -> {
                    chosenIcon[0] = idx;
                    refreshIcons.run();
                });
                iconTiles[idx] = tile;
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, app.dp(50), 1);
                tp.setMargins(app.dp(3), app.dp(3), app.dp(3), app.dp(3));
                iRow.addView(tile, tp);
            }
            iconGrid.addView(iRow);
        }
        steps[3].addView(iconGrid);
        app.space(steps[3], 12);

        steps[3].addView(app.label("Колір", 14, app.MUTED, true));
        app.space(steps[3], 6);
        LinearLayout colorGrid = app.column();
        LinearLayout[] colorChips = new LinearLayout[COLOR_NAMES.length];
        Runnable refreshColors = () -> {
            for (int i = 0; i < colorChips.length; i++) {
                boolean sel = i == chosenColor[0];
                int c = HabitPlan.COLORS[i];
                GradientDrawable bg = app.shape(sel ? app.SOFT : app.PAPER, 14);
                bg.setStroke(app.dp(sel ? 2 : 1), sel ? c
                    : Color.argb(35, Color.red(app.MUTED), Color.green(app.MUTED), Color.blue(app.MUTED)));
                colorChips[i].setBackground(bg);
                colorChips[i].setSelected(sel);
            }
        };
        for (int rowOffset = 0; rowOffset < COLOR_NAMES.length; rowOffset += 2) {
            LinearLayout cRow = app.row();
            for (int i = rowOffset; i < Math.min(rowOffset + 2, COLOR_NAMES.length); i++) {
                int idx = i;
                int c = HabitPlan.COLORS[idx];
                LinearLayout chip = app.row();
                chip.setGravity(Gravity.CENTER_VERTICAL);
                chip.setMinimumHeight(app.dp(48));
                chip.setFocusable(true);
                chip.setPadding(app.dp(10), app.dp(9), app.dp(10), app.dp(9));
                View swatch = new View(app);
                swatch.setBackground(app.shape(c, 10));
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(app.dp(14), app.dp(14));
                sp.rightMargin = app.dp(8);
                chip.addView(swatch, sp);
                int textColor = Color.luminance(app.PAPER) < .5 ? c : LadForm.mix(c, Color.BLACK, .51f);
                TextView cname = app.label(COLOR_NAMES[idx], 14, textColor, true);
                chip.addView(cname, new LinearLayout.LayoutParams(0, -2, 1));
                chip.setOnClickListener(v -> {
                    chosenColor[0] = idx;
                    refreshColors.run();
                    refreshIcons.run();
                });
                colorChips[idx] = chip;
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
                cp.setMargins(app.dp(3), app.dp(3), app.dp(3), app.dp(3));
                cRow.addView(chip, cp);
            }
            colorGrid.addView(cRow);
        }
        steps[3].addView(colorGrid);
        refreshColors.run();
        refreshIcons.run();
        app.space(steps[3], 8);

        steps[0].addView(app.action("Вибрати категорію", () -> LadCategories.pick(app, item -> {
            group.setText(item.name());
            chosenIcon[0] = Math.max(0, Math.min(HabitPlan.ICONS.length - 1, item.icon()));
            chosenColor[0] = Math.max(0, Math.min(HabitPlan.COLORS.length - 1, item.color()));
            refreshColors.run();
            refreshIcons.run();
        })));
        CheckBox routine = formCheck(steps[0], "Позначити як рутину", values.optBoolean("routine"));
        if (existing != null) steps[3].addView(app.action("Скинути прогрес", () -> reset(existing)));

        Spinner mode = formChoice(steps[1], "Тип відмітки", HabitPlan.MODES, values.optInt("mode"));
        LinearLayout targetFields = app.column();
        double initialTarget = values.optDouble("target", 1);
        EditText target = quantityField(targetFields, "Цільове значення", HabitPlan.number(initialTarget), initialTarget);
        LinearLayout unitFields = app.column();
        EditText unit = LadForm.field(app, unitFields, "Одиниця вимірювання", "Наприклад, склянки", values.optString("unit"), false);
        targetFields.addView(unitFields);
        CheckBox limit = formCheck(targetFields, "Не більше цільового значення", values.optBoolean("limit"));
        steps[1].addView(targetFields);
        LinearLayout checklistFields = app.column();
        ArrayList<EditText> checklist = new ArrayList<>();
        JSONArray initialChecklist = values.optJSONArray("checklist");
        if (initialChecklist == null) {
            addChecklistField(checklistFields, checklist, "");
        } else for (int i = 0; i < initialChecklist.length(); i++) {
            addChecklistField(checklistFields, checklist, initialChecklist.optString(i));
        }
        Button addItem = app.action("Додати пункт", () -> addChecklistField(checklistFields, checklist, ""));
        LinearLayout checklistOptions = app.column();
        checklistOptions.addView(checklistFields);
        checklistOptions.addView(addItem);
        CheckBox customMinimum = formCheck(checklistOptions, "Зараховувати за мінімумом пунктів",
            values.optInt("checklistMinimum") > 0);
        LinearLayout minimumFields = app.column();
        EditText minimum = formNumber(minimumFields, "Мінімум пунктів", Integer.toString(values.optInt("checklistMinimum", 1)));
        minimumFields.setVisibility(customMinimum.isChecked() ? View.VISIBLE : View.GONE);
        customMinimum.setOnCheckedChangeListener((button, checked) -> minimumFields.setVisibility(checked ? View.VISIBLE : View.GONE));
        checklistOptions.addView(minimumFields);
        steps[1].addView(checklistOptions);
        JSONObject[] extra = {values.optJSONObject("extraGoals")};
        steps[1].addView(app.action("Додаткові цілі за період", () -> editGoals(extra)));
        selection(mode, selected -> {
            targetFields.setVisibility(selected == 1 || selected == 2 ? View.VISIBLE : View.GONE);
            unitFields.setVisibility(selected == 1 ? View.VISIBLE : View.GONE);
            checklistOptions.setVisibility(selected == 3 ? View.VISIBLE : View.GONE);
        });

        LocalDate[] start = {LocalDate.parse(values.optString("start", LocalDate.now().toString()))};
        String end = values.optString("end");
        LocalDate[] until = {end.isEmpty() ? null : LocalDate.parse(end)};
        dateField(steps[3], "Початок", start, false);
        dateField(steps[3], "Кінець", until, true);
        int daily = HabitPlan.SCHEDULES.length;
        String[] scheduleLabels = java.util.Arrays.copyOf(HabitPlan.SCHEDULES, daily + 1);
        scheduleLabels[daily] = "Щодня";
        int initialSchedule = values.optInt("schedule");
        if (initialSchedule == 0 && values.optInt("days", 127) == 127) initialSchedule = daily;
        Spinner schedule = formChoice(steps[2], "Як часто", scheduleLabels, initialSchedule);
        LinearLayout[] options = new LinearLayout[HabitPlan.SCHEDULES.length];
        for (int i = 0; i < options.length; i++) {
            options[i] = app.column();
            steps[2].addView(options[i]);
        }
        CheckBox[] days = new CheckBox[7];
        for (int i = 0; i < days.length; i++) {
            days[i] = formCheck(options[0], HabitPlan.DAYS[i], (values.optInt("days", 127) & (1 << i)) != 0);
        }
        TreeSet<Integer> dates = monthDayChoices(options[1], values.optJSONArray("monthDays"));
        Spinner ordinal = formChoice(options[2], "Порядок", HabitPlan.ORDINALS, values.optInt("ordinal", 1) - 1);
        Spinner weekday = formChoice(options[2], "День", HabitPlan.DAYS, values.optInt("weekday", 1) - 1);
        TreeSet<MonthDay> annual = annualChoices(options[3], values);
        LinearLayout intervalFields = app.column();
        EditText every = formNumber(intervalFields, "Інтервал у днях", Integer.toString(values.optInt("rest", 1) + 1));
        options[4].addView(intervalFields);
        CheckBox alternate = formCheck(options[4], "Чергувати активність і відпочинок", values.optInt("active", 1) != 1);
        LinearLayout cycle = app.column();
        EditText active = formNumber(cycle, "Дні активності", Integer.toString(values.optInt("active", 1)));
        EditText rest = formNumber(cycle, "Дні відпочинку", Integer.toString(values.optInt("rest", 1)));
        options[4].addView(cycle);
        Consumer<Boolean> showCycle = enabled -> {
            cycle.setVisibility(enabled ? View.VISIBLE : View.GONE);
            intervalFields.setVisibility(enabled ? View.GONE : View.VISIBLE);
        };
        showCycle.accept(alternate.isChecked());
        alternate.setOnCheckedChangeListener((button, checked) -> showCycle.accept(checked));
        Spinner period = formChoice(options[5], "Період", HabitPlan.PERIODS, values.optInt("period"));
        EditText quota = formNumber(options[5], "Скільки днів", Integer.toString(values.optInt("quota", 1)));
        CheckBox flexible = formCheck(steps[2], "Переносити невиконане до наступного дня", values.optBoolean("flexible"));
        selection(schedule, selected -> {
            for (int i = 0; i < options.length; i++) options[i].setVisibility(i == selected ? View.VISIBLE : View.GONE);
            flexible.setVisibility(selected == 5 || selected == daily ? View.GONE : View.VISIBLE);
        });

        HabitReminderEditor reminders = new HabitReminderEditor(app, values);
        LinearLayout reminderCard = app.card(steps[3], "Нагадування");
        reminders.addTo(reminderCard);
        final String habitId = existing == null ? UUID.randomUUID().toString() : existing.optString("id");
        addPlacesSection(steps[3], habitId);

        LadForm dialog = new LadForm(app, existing == null ? "Нова звичка" : "Редагувати звичку", body);
        boolean[] saved = {false};
        if (completion != null) dialog.onDismiss(() -> completion.accept(saved[0]));
        int[] stage = {0};
        Consumer<Integer> show = page -> {
            stage[0] = page;
            stepTitle.setText(stepLabels[page]);
            stepTitle.setContentDescription(stepLabels[page] + ", крок " + (page + 1) + " із " + steps.length);
            for (int i = 0; i < steps.length; i++) steps[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
            boolean last = page == steps.length - 1;
            dialog.setStep(page + 1, steps.length);
            dialog.primary.setText(last ? "Зберегти" : "Далі");
            dialog.secondary.setText(page == 0 ? "Скасувати" : "Назад");
            dialog.tertiary.setVisibility(existing != null && last ? View.VISIBLE : View.GONE);
        };
        if (existing != null) {
            dialog.tertiary.setText("Видалити");
            dialog.tertiary.setOnClickListener(view -> {
                dialog.dismiss();
                delete(existing);
            });
        }
        dialog.secondary.setOnClickListener(view -> {
            if (stage[0] == 0) dialog.dismiss();
            else show.accept(stage[0] - 1);
        });
        dialog.primary.setOnClickListener(view -> {
            try {
                String title = name.getText().toString().trim();
                if (title.isEmpty()) { show.accept(0); name.setError("Введи назву"); return; }
                if (stage[0] < steps.length - 1) {
                    show.accept(stage[0] + 1);
                    return;
                }
                if (until[0] != null && until[0].isBefore(start[0])) {
                    throw new IllegalArgumentException("Дата кінця має бути після початку або збігатися з ним.");
                }
                int kind = mode.getSelectedItemPosition();
                int repeat = schedule.getSelectedItemPosition();
                JSONObject changed = new JSONObject();
                LadData.put(changed, "mode", kind);
                LadData.put(changed, "schedule", repeat);
                if (kind == 1 || kind == 2) {
                    LadData.put(changed, "target", decimal(target, limit.isChecked() ? 0 : .01));
                    LadData.put(changed, "unit", unit.getText().toString().trim());
                    LadData.put(changed, "limit", limit.isChecked());
                }
                if (kind == 3) {
                    JSONArray items = checklistItems(checklist);
                    LadData.put(changed, "checklist", items);
                    LadData.put(changed, "checklistMinimum", customMinimum.isChecked() ? whole(minimum, 1, items.length()) : 0);
                }
                int mask = 0;
                for (int i = 0; i < days.length; i++) if (days[i].isChecked()) mask |= 1 << i;
                if (repeat == daily) {
                    repeat = 0;
                    LadData.put(changed, "schedule", 0);
                    mask = 127;
                }
                if (repeat == 0 && mask == 0) throw new IllegalArgumentException("Вибери дні тижня.");
                LadData.put(changed, "days", mask == 0 ? 127 : mask);
                LadData.put(changed, "flexible", repeat != 5 && !(repeat == 0 && mask == 127) && flexible.isChecked());
                switch (repeat) {
                    case 1 -> {
                        if (dates.isEmpty()) throw new IllegalArgumentException("Вибери хоча б одну дату місяця.");
                        LadData.put(changed, "monthDays", new JSONArray(dates));
                    }
                    case 2 -> {
                        LadData.put(changed, "ordinal", ordinal.getSelectedItemPosition() + 1);
                        LadData.put(changed, "weekday", weekday.getSelectedItemPosition() + 1);
                    }
                    case 3 -> {
                        if (annual.isEmpty()) throw new IllegalArgumentException("Вибери хоча б одну дату року.");
                        JSONArray datesOfYear = new JSONArray();
                        for (MonthDay day : annual) datesOfYear.put(day.toString());
                        LadData.put(changed, "annualDays", datesOfYear);
                        LadData.put(changed, "month", annual.first().getMonthValue());
                        LadData.put(changed, "monthDay", annual.first().getDayOfMonth());
                    }
                    case 4 -> {
                        LadData.put(changed, "active", alternate.isChecked() ? whole(active, 1, 365) : 1);
                        LadData.put(changed, "rest", alternate.isChecked() ? whole(rest, 1, 365) : whole(every, 2, 366) - 1);
                    }
                    case 5 -> {
                        int index = period.getSelectedItemPosition();
                        LadData.put(changed, "period", index);
                        LadData.put(changed, "quota", whole(quota, 1, new int[]{7, 31, 366}[index]));
                    }
                    default -> { }
                }
                LadData.put(changed, "name", title);
                LadData.put(changed, "note", note.getText().toString().trim());
                LadData.put(changed, "category", group.getText().toString().trim());
                LadData.put(changed, "routine", routine.isChecked());
                LadData.put(changed, "priority", chosenPriority[0]);
                LadData.put(changed, "icon", chosenIcon[0]);
                LadData.put(changed, "color", chosenColor[0]);
                LadData.put(changed, "start", start[0].toString());
                LadData.put(changed, "end", until[0] == null ? "" : until[0].toString());
                LadData.put(changed, "extraGoals", extra[0] == null ? new JSONObject() : extra[0]);
                reminders.writeTo(changed);
                if (existing == null) {
                    appendHabit(changed, habitId);
                } else changed.keys().forEachRemaining(key -> LadData.put(existing, key, changed.opt(key)));
                saved[0] = true;
                dialog.dismiss();
                app.commitHabitChanges();
                if (reminders.hasActive()) app.requestHabitNotifications();
            } catch (IllegalArgumentException error) {
                app.toast(error.getMessage());
            }
        });
        show.accept(0);
        dialog.show();
    }

    boolean addDraft(JSONObject values) {
        return addDraftId(values) != null;
    }

    String addDraftId(JSONObject values) {
        String id = UUID.randomUUID().toString();
        appendHabit(values, id);
        return app.commitHabitChanges() ? id : null;
    }

    static JSONObject dailyDraft(String name, String note, LocalDate start, boolean weekdays, boolean routine) {
        return LadAssistant.object("name", name, "note", note, "start", start.toString(),
            "days", weekdays ? 31 : 127, "schedule", 0, "mode", 0, "routine", routine);
    }

    private void appendHabit(JSONObject values, String id) {
        LadData.put(values, "id", id);
        LadData.put(values, "checks", new JSONObject());
        all().put(values);
    }

    private void reset(JSONObject habit) {
        new MaterialAlertDialogBuilder(app).setTitle("Скинути історію звички?")
            .setMessage("Відмітки й нотатки за минулі дні буде видалено. Налаштування звички збережуться.")
            .setNegativeButton("Скасувати", null)
            .setPositiveButton("Скинути", (d, w) -> {
                LadData.put(habit, "checks", new JSONObject());
                app.commitHabitChanges();
            }).show();
    }

    // ---------- Місця нагадувань (гео-зони) ----------

    /** Секція «Місце нагадування»: гео-зони радіусом 150 м, прив'язані до звички. */
    private void addPlacesSection(LinearLayout step, String habitId) {
        step.addView(app.label("Місце нагадування", 14, app.MUTED, true));
        app.space(step, 6);
        LinearLayout placesList = app.column();
        step.addView(placesList);
        Runnable[] refresh = {null};
        refresh[0] = () -> {
            placesList.removeAllViews();
            java.util.ArrayList<String[]> places = LadDatabase.get(app).places(habitId);
            if (places.isEmpty()) {
                placesList.addView(app.label("Коли ти прибудеш у місце, «Лад» нагадає про звичку — якщо вона запланована на сьогодні.",
                    13, app.MUTED, false));
            }
            for (String[] place : places) {
                LinearLayout line = app.row();
                line.addView(app.label(place[1] + " · 150 м", 14, app.INK, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
                Button remove = app.action("×", () -> {
                    LadDatabase.get(app).deletePlace(place[0]);
                    LadGeofence.sync(app);
                    refresh[0].run();
                });
                remove.setContentDescription("Видалити місце " + place[1]);
                line.addView(remove);
                placesList.addView(line);
            }
        };
        refresh[0].run();
        step.addView(app.action("Додати поточне місце", () -> {
            if (placesList.getChildCount() > 5) {
                app.toast("Хватить п’яти місць на одну звичку.");
                return;
            }
            app.requestGeoPermission(() -> pickPlaceName(habitId, refresh[0]));
        }));
        app.space(step, 12);
    }

    private void pickPlaceName(String habitId, Runnable refresh) {
        LinearLayout body = app.dialogBody();
        EditText name = LadForm.field(app, body, "Назва місця", "Наприклад, офіс або спортзал", "", false);
        new MaterialAlertDialogBuilder(app).setTitle("Місце нагадування").setView(body)
            .setNegativeButton("Скасувати", null)
            .setPositiveButton("Додати", (dialog, which) -> {
                String title = name.getText().toString().trim();
                if (title.isEmpty()) {
                    app.toast("Введи назву місця.");
                    return;
                }
                locateAndSave(habitId, title, refresh);
            }).show();
    }

    private void locateAndSave(String habitId, String title, Runnable refresh) {
        com.google.android.gms.location.FusedLocationProviderClient client =
            com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(app);
        com.google.android.gms.tasks.CancellationTokenSource token = new com.google.android.gms.tasks.CancellationTokenSource();
        app.toast("Визначаю локацію…");
        if (app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            app.toast("Для визначення місця потрібен доступ до геолокації.");
            return;
        }
        client.getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_BALANCED_POWER_ACCURACY, token.getToken())
            .addOnSuccessListener(app, location -> {
                if (location != null) {
                    savePlace(habitId, title, location.getLatitude(), location.getLongitude(), refresh);
                } else if (app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    app.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    app.toast("Доступ до геолокації відкликано.");
                } else client.getLastLocation().addOnSuccessListener(app, last -> {
                    if (last != null) savePlace(habitId, title, last.getLatitude(), last.getLongitude(), refresh);
                    else app.toast("Не вдалося визначити локацію. Увімкни геолокацію і спробуй ще раз.");
                });
            })
            .addOnFailureListener(app, error -> app.toast("Не вдалося визначити локацію."));
    }

    private void savePlace(String habitId, String title, double lat, double lng, Runnable refresh) {
        LadDatabase.get(app).addPlace(UUID.randomUUID().toString(), habitId, "", title,
            lat, lng, 150, System.currentTimeMillis());
        LadGeofence.sync(app);
        app.toast("Місце додано.");
        refresh.run();
    }

    private void addChecklistField(LinearLayout parent, ArrayList<EditText> fields, String value) {
        LinearLayout row = app.row();
        LinearLayout container = app.column();
        EditText field = LadForm.field(app, container, "Пункт чекліста", "", value, false);
        fields.add(field);
        row.addView(container, new LinearLayout.LayoutParams(0, -2, 1));
        Button remove = app.action("×", () -> {
            fields.remove(field);
            parent.removeView(row);
        });
        remove.setContentDescription("Видалити пункт чекліста");
        LinearLayout.LayoutParams removeSize = new LinearLayout.LayoutParams(app.dp(48), app.dp(48));
        removeSize.gravity = Gravity.BOTTOM;
        row.addView(remove, removeSize);
        parent.addView(row);
    }

    private void editGoals(JSONObject[] goals) {
        LinearLayout body = app.dialogBody();
        EditText[] values = new EditText[HabitPlan.GOAL_KEYS.length];
        for (int i = 0; i < values.length; i++) {
            String key = HabitPlan.GOAL_KEYS[i];
            String initial = goals[0] != null && goals[0].has(key) ? HabitPlan.number(goals[0].optDouble(key)) : "";
            values[i] = numeric(body, HabitPlan.GOAL_LABELS[i], initial);
        }
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(app).setTitle("Мінімальні цілі")
            .setMessage("Облік залежить від типу звички. Порожнє поле означає відсутність цілі.")
            .setView(app.scrollDialog(body)).setNegativeButton("Скасувати", null).setPositiveButton("Застосувати", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                JSONObject changed = new JSONObject();
                for (int i = 0; i < values.length; i++) {
                    if (!values[i].getText().toString().trim().isEmpty()) {
                        LadData.put(changed, HabitPlan.GOAL_KEYS[i], decimal(values[i], .01));
                    }
                }
                goals[0] = changed;
                dialog.dismiss();
            } catch (IllegalArgumentException error) {
                app.toast(error.getMessage());
            }
        });
    }

    private TreeSet<Integer> monthDayChoices(LinearLayout body, JSONArray existing) {
        TreeSet<Integer> selected = new TreeSet<>();
        if (existing != null) for (int i = 0; i < existing.length(); i++) selected.add(existing.optInt(i));
        for (int week = 0; week < 5; week++) {
            LinearLayout row = app.row();
            for (int i = 0; i < 7; i++) {
                int day = week * 7 + i + 1;
                if (day > 32) {
                    row.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                Button chip = app.action(day == 32 ? "Ост." : Integer.toString(day), () -> {});
                chip.setContentDescription(day == 32 ? "Останній день місяця" : "День " + day);
                chip.setPadding(0, 0, 0, 0);
                chip.setMinWidth(0);
                chip.setTextSize(12);
                Runnable update = () -> {
                    chip.setSelected(selected.contains(day));
                    chip.setBackground(app.shape(chip.isSelected() ? app.SOFT : app.PAPER, 8));
                };
                chip.setOnClickListener(view -> {
                    if (!selected.add(day)) selected.remove(day);
                    update.run();
                });
                update.run();
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, app.dp(44), 1);
                size.setMargins(app.dp(2), app.dp(2), app.dp(2), app.dp(2));
                row.addView(chip, size);
            }
            body.addView(row);
        }
        return selected;
    }

    private TreeSet<MonthDay> annualChoices(LinearLayout body, JSONObject values) {
        TreeSet<MonthDay> dates = new TreeSet<>();
        JSONArray existing = values.optJSONArray("annualDays");
        if (existing != null) for (int i = 0; i < existing.length(); i++) {
            try { dates.add(MonthDay.parse(existing.optString(i))); }
            catch (java.time.DateTimeException ignored) { }
        } else if (values.optInt("schedule") == 3) {
            try { dates.add(MonthDay.of(values.optInt("month", 1), values.optInt("monthDay", 1))); }
            catch (java.time.DateTimeException ignored) { }
        }
        LinearLayout choices = app.column();
        body.addView(choices);
        Runnable rebuild = new Runnable() {
            @Override public void run() {
                choices.removeAllViews();
                for (MonthDay day : dates) {
                    choices.addView(app.action(day.atYear(2028).format(MONTH_DAY) + "  ×", () -> {
                        dates.remove(day);
                        run();
                    }));
                }
            }
        };
        rebuild.run();
        body.addView(app.action("Додати дату року", () -> {
            MonthDay initial = dates.isEmpty() ? MonthDay.now() : dates.first();
            app.pickDate(initial.atYear(2028), date -> {
                dates.add(MonthDay.from(date));
                rebuild.run();
            });
        }));
        return dates;
    }

    private void delete(JSONObject habit) {
        new MaterialAlertDialogBuilder(app).setTitle("Видалити звичку й усі її відмітки?")
            .setMessage(habit.optString("name")).setNegativeButton("Скасувати", null)
            .setPositiveButton("Видалити", (d, w) -> {
                JSONArray habits = all();
                for (int i = 0; i < habits.length(); i++) if (habits.optJSONObject(i) == habit) {
                    habits.remove(i);
                    app.commitHabitChanges();
                    break;
                }
                LadGeofence.removeForHabit(app, habit.optString("id"));
            }).show();
    }

    private void section(LinearLayout parent, String title) {
        app.space(parent, 16);
        parent.addView(app.label(title, 18, app.GREEN, true));
    }

    private Spinner choice(LinearLayout parent, String title, String[] values, int selected) {
        parent.addView(app.label(title, 14, app.MUTED, false));
        Spinner spinner = new Spinner(app);
        spinner.setMinimumHeight(app.dp(48));
        spinner.setContentDescription(title);
        spinner.setAdapter(new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, values));
        spinner.setSelection(selected);
        parent.addView(spinner);
        return spinner;
    }

    private Spinner formChoice(LinearLayout parent, String title, String[] values, int selected) {
        Spinner spinner = new Spinner(app, Spinner.MODE_DROPDOWN);
        spinner.setId(View.generateViewId());
        spinner.setMinimumHeight(app.dp(50));
        spinner.setPaddingRelative(app.dp(13), 0, app.dp(32), 0);
        spinner.setBackground(null);
        spinner.setPopupBackgroundDrawable(app.shape(app.WHITE, 13));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(app, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView item = (TextView) super.getView(position, convertView, parent);
                item.setTextColor(app.INK);
                item.setTextSize(16);
                return item;
            }

            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView item = (TextView) super.getDropDownView(position, convertView, parent);
                item.setTextColor(app.INK);
                return item;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);

        TextView label = app.label(title, 14, app.INK, true);
        label.setLabelFor(spinner.getId());
        parent.addView(label);
        FrameLayout field = new FrameLayout(app);
        field.setBackground(app.shape(app.PAPER, 13));
        field.addView(spinner, new FrameLayout.LayoutParams(-1, -2));
        TextView indicator = app.label("▾", 16, app.MUTED, false);
        indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams arrow = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        arrow.setMarginEnd(app.dp(13));
        field.addView(indicator, arrow);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(0, app.dp(5), 0, app.dp(12));
        parent.addView(field, size);
        return spinner;
    }

    private static void selection(Spinner spinner, Consumer<Integer> picked) {
        picked.accept(spinner.getSelectedItemPosition());
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                picked.accept(position);
            }

            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
    }

    private CheckBox checkbox(LinearLayout parent, String title, boolean checked) {
        CheckBox box = new CheckBox(app);
        box.setText(title);
        box.setChecked(checked);
        parent.addView(box);
        return box;
    }

    private CheckBox formCheck(LinearLayout parent, String title, boolean checked) {
        CheckBox box = checkbox(parent, title, checked);
        LadForm.styleCheck(app, box);
        box.setTextSize(15);
        box.setMinHeight(app.dp(48));
        return box;
    }

    private EditText formNumber(LinearLayout parent, String title, String value) {
        EditText field = LadForm.field(app, parent, title, "", value, false);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return field;
    }

    private EditText quantityField(LinearLayout parent, String title, String value, double target) {
        EditText field = formNumber(parent, title, value);
        LinearLayout.LayoutParams fieldParams = (LinearLayout.LayoutParams) field.getLayoutParams();
        parent.removeView(field);
        LinearLayout controls = app.row();
        double step = target >= 1 && target == Math.rint(target) ? 1
            : target >= .5 ? .5 : target >= .1 ? .1 : .01;
        controls.addView(quantityButton(field, step, false));
        LinearLayout.LayoutParams center = new LinearLayout.LayoutParams(0, -2, 1);
        center.setMarginStart(app.dp(6));
        center.setMarginEnd(app.dp(6));
        controls.addView(field, center);
        controls.addView(quantityButton(field, step, true));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = fieldParams.bottomMargin;
        parent.addView(controls, rowParams);
        return field;
    }

    private Button quantityButton(EditText field, double step, boolean increase) {
        String amount = HabitPlan.number(step);
        Button button = app.action((increase ? "+" : "−") + amount, () -> {
            String entered = field.getText().toString().trim().replace(',', '.');
            try {
                BigDecimal current = entered.isEmpty() ? BigDecimal.ZERO : new BigDecimal(entered);
                BigDecimal delta = BigDecimal.valueOf(increase ? step : -step);
                setQuantity(field, current.add(delta).max(BigDecimal.ZERO).min(BigDecimal.valueOf(1_000_000)));
            } catch (NumberFormatException error) {
                field.setError("Введи коректне числове значення.");
            }
        });
        button.setContentDescription((increase ? "Збільшити на " : "Зменшити на ") + amount);
        button.setMinWidth(app.dp(48));
        button.setPadding(app.dp(8), 0, app.dp(8), 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(app.PAPER), app.shape(app.SOFT, 13), null));
        return button;
    }

    private void setQuantity(EditText field, BigDecimal value) {
        char separator = DecimalFormatSymbols.getInstance().getDecimalSeparator();
        field.setText(value.stripTrailingZeros().toPlainString().replace('.', separator));
        field.setSelection(field.length());
        field.setError(null);
    }

    private EditText numeric(LinearLayout parent, String title, String value) {
        EditText field = app.field(parent, title, value, false);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        parent.addView(app.label(title, 13, app.MUTED, false), parent.indexOfChild(field));
        return field;
    }

    private void dateField(LinearLayout body, String label, LocalDate[] date, boolean optional) {
        Button button = app.action(dateText(label, date[0]), () -> {});
        button.setOnClickListener(view -> app.pickDate(date[0] == null ? LocalDate.now() : date[0], choice -> {
            date[0] = choice;
            button.setText(dateText(label, date[0]));
        }));
        body.addView(button);
        if (optional) body.addView(app.action("Прибрати дату кінця", () -> {
            date[0] = null;
            button.setText(dateText(label, null));
        }));
    }

    private static String dateText(String label, LocalDate date) {
        return label + " · " + (date == null ? "без дати" : date.format(MainActivity.DAY));
    }

    private static JSONArray checklistItems(ArrayList<EditText> fields) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (EditText field : fields) {
            String line = field.getText().toString().trim();
            if (!line.isEmpty() && !unique.add(line)) throw new IllegalArgumentException("Назви пунктів мають відрізнятися.");
        }
        if (unique.isEmpty()) throw new IllegalArgumentException("Додай хоча б один пункт чекліста.");
        return new JSONArray(unique);
    }

    private static double decimal(EditText field, double minimum) {
        try {
            double value = Double.parseDouble(field.getText().toString().trim().replace(',', '.'));
            if (Double.isFinite(value) && value >= minimum && value <= 1_000_000) return value;
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException("Введи коректне числове значення.");
    }

    private static int whole(EditText field, int min, int max) {
        return whole(field.getText().toString().trim(), min, max);
    }

    private static int whole(String text, int min, int max) {
        try {
            int value = Integer.parseInt(text);
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException("Введи ціле число від " + min + " до " + max + ".");
    }
}



package app.lad.android;

import android.widget.Button;
import android.widget.LinearLayout;
import java.time.LocalDate;

final class FocusUi {

    private final MainActivity app;

    FocusUi(MainActivity app) { this.app = app; }

    void render(LinearLayout body, DailyFocus dailyFocus) {
        if (dailyFocus.single.render(body)) return;
        dailyFocus.controls(body, LocalDate.now());
        String name = app.prefs().getString(FocusAlarm.LABEL, "");
        boolean intervals = app.prefs().getInt(FocusCycle.ROUNDS, 0) > 0;
        int selected = app.countUp() ? 0 : intervals ? 2 : 1;
        LinearLayout modes = app.row();
        if (app.glass.enabled) {
            app.glass.panel(modes, 20);
            modes.setPadding(app.dp(4), app.dp(4), app.dp(4), app.dp(4));
        }
        String[] names = {"Секундомір", "Відлік", "Інтервали"};
        Runnable[] choices = {() -> app.configureTimer(app.minutes(), true), () -> app.configureTimer(app.minutes(), false), app::configureIntervals};
        int[] icons = {R.drawable.lad_focus, R.drawable.lad_play, R.drawable.lad_swap};
        for (int i = 0; i < names.length; i++) {
            Button mode = app.action(names[i], choices[i]);
            mode.setSelected(i == selected);
            mode.setPadding(app.dp(2), 0, app.dp(2), 0);
            mode.setTextSize(13);
            mode.setTextColor(i == selected ? app.GREEN : app.MUTED);
            app.setButtonIcon(mode, icons[i]);
            int modeBackground = i == selected ? app.SOFT : app.glass.enabled ? android.graphics.Color.TRANSPARENT : app.WHITE;
            var modeShape = app.shape(modeBackground, 16);
            if (app.glass.enabled && i == selected) modeShape.setStroke(app.dp(1), app.OUTLINE);
            mode.setBackground(app.glass.enabled ? app.glass.press(modeShape) : modeShape);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMargins(app.dp(2), 0, app.dp(2), 0);
            modes.addView(mode, params);
        }
        body.addView(modes);
        app.space(body, 14);
        LinearLayout panel = app.card(body, "Поточна сесія");
        app.timerDial(panel, 207);
        panel.addView(app.action(name.isEmpty() ? "Пов’язати зі звичкою" : "Звичка · " + name,
            R.drawable.lad_link, app::selectFocusHabit));
        panel.addView(app.focusStart());
        LinearLayout controls = app.row();
        controls.addView(app.action("Скинути", R.drawable.lad_refresh, app::resetTimer), new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(app.action("Зберегти", R.drawable.lad_check, app::maybeSaveFocusSession), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(controls);
        app.attachFocusDistraction(panel);
        panel.addView(app.action("На весь екран", R.drawable.lad_chat_expand, app::fullTimer));
        app.deepHours(body);
        LinearLayout options = app.card(body, "Параметри фокусу");
        if (intervals) {
            addOption(options, "Тривалість і кількість інтервалів", R.drawable.lad_swap, app::configureIntervals);
        } else if (!app.countUp()) {
            addOption(options, "Налаштувати зворотний відлік", R.drawable.lad_clock, app::customTimer);
            LinearLayout presets = app.row();
            for (int preset : new int[]{5, 15, 25}) presets.addView(app.action(preset + " хв", () -> app.configureTimer(preset, false)),
                new LinearLayout.LayoutParams(0, -2, 1));
            options.addView(presets);
        }
        addOption(options, "Звук і вібрація", R.drawable.lad_speaker, app::focusAlertSettings);
        addOption(options, "Автопідрахунок відволікань · " + (app.prefs().getBoolean("focusAutoDistract", false) ? "увімк" : "вимк"),
            R.drawable.lad_bell, app::toggleAutoDistract);
        addOption(options, "Історія сесій", R.drawable.lad_history, app::focusHistory);
        addOption(options, "Записані думки", R.drawable.lad_notes, () -> dailyFocus.history(true));
        app.updateClock();
    }

    private void addOption(LinearLayout panel, String title, int icon, Runnable action) {
        Button item = app.action(title, icon, action);
        if (app.glass.enabled) {
            item.setTextColor(app.INK);
            item.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(app.GREEN));
            item.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            item.setCompoundDrawablePadding(app.dp(12));
            var arrow = app.getDrawable(R.drawable.lad_chevron_right).mutate();
            arrow.setBounds(0, 0, app.dp(16), app.dp(16));
            item.setCompoundDrawablesRelative(item.getCompoundDrawablesRelative()[0], null, arrow, null);
        }
        panel.addView(item);
    }
}

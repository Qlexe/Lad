package app.lad.android;

import android.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.app.TimePickerDialog;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Locale;

final class HabitReminderEditor {
    private static final String[] KINDS = {"Вимкнено", "Сповіщення", "Будильник"};
    private static final String[] SCHEDULES = {"У дні звички", "У вибрані дні тижня", "За кілька днів до звички"};
    private final MainActivity app;
    private final ArrayList<HabitReminder.Rule> rules;
    private LinearLayout contents;

    HabitReminderEditor(MainActivity app, JSONObject habit) {
        this.app = app;
        rules = new ArrayList<>(HabitReminder.rules(habit));
    }

    void addTo(LinearLayout parent) {
        contents = app.column();
        parent.addView(contents);
        render();
    }

    void writeTo(JSONObject habit) {
        JSONArray items = new JSONArray();
        for (HabitReminder.Rule rule : rules) items.put(rule.json());
        LadData.put(habit, "reminders", items);
        LadData.put(habit, "reminder", -1);
    }

    boolean hasActive() {
        for (HabitReminder.Rule rule : rules) if (rule.kind() != 0) return true;
        return false;
    }

    private void render() {
        contents.removeAllViews();
        if (rules.isEmpty()) {
            contents.addView(app.label("Нагадувань ще немає.", 14, app.MUTED, false));
        }
        for (int i = 0; i < rules.size(); i++) {
            int index = i;
            HabitReminder.Rule rule = rules.get(i);
            LinearLayout row = app.row();
            LinearLayout summary = app.column();
            summary.setPadding(app.dp(12), app.dp(8), 0, app.dp(8));
            summary.addView(app.label(clock(rule.minute()) + " · " + KINDS[rule.kind()], 16, app.INK, true));
            summary.addView(app.label(scheduleText(rule), 13, app.MUTED, false));
            summary.setOnClickListener(view -> edit(index));
            row.addView(summary, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(app.action("Змінити", () -> edit(index)));
            row.setBackground(app.shape(app.PAPER, 12));
            contents.addView(row);
            app.space(contents, 6);
        }
        if (rules.size() < HabitReminder.LIMIT) contents.addView(app.action("Додати нагадування", () -> edit(-1)));
    }

    private void edit(int index) {
        HabitReminder.Rule old = index < 0 ? new HabitReminder.Rule("", 540, 1, 127, 0).withId() : rules.get(index);
        LinearLayout body = app.dialogBody();
        int[] minutes = {old.minute()};
        Button time = app.action("Час · " + clock(minutes[0]), () -> {});
        time.setOnClickListener(view -> new TimePickerDialog(app, (picker, hour, minute) -> {
            minutes[0] = hour * 60 + minute;
            time.setText("Час · " + clock(minutes[0]));
        }, minutes[0] / 60, minutes[0] % 60, true).show());
        body.addView(time);
        Spinner kind = choice(body, "Тип сигналу", KINDS, old.kind());
        Spinner schedule = choice(body, "Коли нагадувати", SCHEDULES, old.advance() > 0 ? 2 : old.days() != 127 ? 1 : 0);

        LinearLayout weekdays = app.column();
        CheckBox[] selected = new CheckBox[7];
        LinearLayout line = null;
        for (int i = 0; i < selected.length; i++) {
            if (i % 4 == 0) {
                line = app.row();
                weekdays.addView(line);
            }
            CheckBox day = new CheckBox(app);
            day.setText(HabitPlan.DAYS[i]);
            day.setChecked((old.days() & (1 << i)) != 0);
            day.setPadding(0, 0, 0, 0);
            line.addView(day, new LinearLayout.LayoutParams(0, -2, 1));
            selected[i] = day;
        }
        body.addView(weekdays);
        EditText lead = app.field(body, "Днів заздалегідь (1–30)", Integer.toString(Math.max(1, old.advance())), false);
        lead.setInputType(InputType.TYPE_CLASS_NUMBER);
        body.addView(app.label("Обмеження за днями застосовується до розкладу звички.", 13, app.MUTED, false));
        applySchedule(schedule.getSelectedItemPosition(), weekdays, lead);
        schedule.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                applySchedule(position, weekdays, lead);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        com.google.android.material.dialog.MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(app).setTitle(index < 0 ? "Нове нагадування" : "Нагадування")
            .setView(app.scrollDialog(body)).setNegativeButton("Скасувати", null).setPositiveButton("Застосувати", null);
        if (index >= 0) builder.setNeutralButton("Прибрати", (dialog, which) -> {
            rules.remove(index);
            render();
        });
        androidx.appcompat.app.AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int days = 127;
            int advance = 0;
            int selection = schedule.getSelectedItemPosition();
            if (selection == 1) {
                days = 0;
                for (int i = 0; i < selected.length; i++) if (selected[i].isChecked()) days |= 1 << i;
                if (days == 0) {
                    app.toast("Вибери хоча б один день.");
                    return;
                }
            } else if (selection == 2) {
                try {
                    advance = Integer.parseInt(lead.getText().toString().trim());
                } catch (NumberFormatException ignored) {
                    // Validated below.
                }
                if (advance < 1 || advance > 30) {
                    lead.setError("Введи число від 1 до 30");
                    return;
                }
            }
            HabitReminder.Rule rule = new HabitReminder.Rule(old.id(), minutes[0], kind.getSelectedItemPosition(), days, advance);
            if (index < 0) rules.add(rule);
            else rules.set(index, rule);
            dialog.dismiss();
            render();
        });
    }

    private Spinner choice(LinearLayout body, String title, String[] values, int index) {
        body.addView(app.label(title, 14, app.MUTED, false));
        Spinner spinner = new Spinner(app);
        spinner.setMinimumHeight(app.dp(48));
        spinner.setContentDescription(title);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(app, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(index);
        body.addView(spinner);
        return spinner;
    }

    private static void applySchedule(int selected, View weekdays, View lead) {
        weekdays.setVisibility(selected == 1 ? View.VISIBLE : View.GONE);
        lead.setVisibility(selected == 2 ? View.VISIBLE : View.GONE);
    }

    private static String scheduleText(HabitReminder.Rule rule) {
        if (rule.advance() > 0) return "За " + rule.advance() + " дн. до запланованої дати";
        if (rule.days() == 127) return SCHEDULES[0];
        ArrayList<String> days = new ArrayList<>();
        for (int i = 0; i < 7; i++) if ((rule.days() & (1 << i)) != 0) days.add(HabitPlan.DAYS[i]);
        return String.join(", ", days);
    }

    private static String clock(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }
}

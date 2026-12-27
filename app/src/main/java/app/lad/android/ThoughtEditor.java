package app.lad.android;

import android.app.TimePickerDialog;
import android.view.View;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;

final class ThoughtEditor {
    static void show(MainActivity app, Thought initial, Consumer<Thought> save, Runnable back, Runnable delete) {
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Змінити запис", body);
        Thought.Kind[] kind = {initial.kind()};
        LocalDate[] date = {initial.date()};
        LocalTime[] times = {initial.start(), initial.end()};
        Button type = app.action("", () -> {});
        body.addView(type);
        EditText title = LadForm.field(app, body, "Назва", "Коротко", initial.title(), true);
        title.setMinLines(1);
        title.setMaxLines(3);
        EditText notes = LadForm.field(app, body, "Зміст", "Деталі", initial.details(), true);
        notes.setMaxLines(8);
        Button day = app.action("", () -> {});
        Button start = app.action("", () -> {});
        Button end = app.action("", () -> {});
        body.addView(day);
        body.addView(start);
        body.addView(end);
        CheckBox weekdays = new CheckBox(app);
        LadForm.styleCheck(app, weekdays);
        weekdays.setText("Лише в будні");
        weekdays.setTextColor(app.INK);
        weekdays.setChecked(initial.weekdays());
        body.addView(weekdays);
        Runnable update = () -> {
            type.setText(kind[0].label + " · " + kind[0].destination + "  ▾");
            day.setVisibility(kind[0] == Thought.Kind.IDEA || kind[0] == Thought.Kind.GOAL ? View.GONE : View.VISIBLE);
            day.setText("Дата · " + date[0].format(MainActivity.DAY));
            start.setVisibility(kind[0].timed() ? View.VISIBLE : View.GONE);
            start.setText("Час · " + (times[0] == null ? "Вибрати" : times[0]));
            end.setVisibility(kind[0] == Thought.Kind.EVENT ? View.VISIBLE : View.GONE);
            end.setText("Кінець · " + (times[1] == null ? "Вибрати" : times[1]));
            weekdays.setVisibility(kind[0] == Thought.Kind.HABIT ? View.VISIBLE : View.GONE);
        };
        type.setOnClickListener(v -> {
            List<Thought.Kind> kinds = new ArrayList<>();
            for (var option : Thought.Kind.values()) if (delete == null || option.privateList()) kinds.add(option);
            String[] labels = new String[kinds.size()];
            for (int i = 0; i < kinds.size(); i++) labels[i] = kinds.get(i).label;
            new MaterialAlertDialogBuilder(app).setTitle("Тип запису").setItems(labels, (d, i) -> {
                kind[0] = kinds.get(i);
                update.run();
            }).show();
        });
        day.setOnClickListener(v -> app.pickDate(date[0], next -> { date[0] = next; update.run(); }));
        for (int i = 0; i < 2; i++) {
            int at = i;
            (i == 0 ? start : end).setOnClickListener(v -> {
                LocalTime base = times[at] == null ? LocalTime.now().plusHours(at + 1) : times[at];
                new TimePickerDialog(app, (picker, hour, min) -> {
                    times[at] = LocalTime.of(hour, min);
                    update.run();
                }, base.getHour(), base.getMinute(), true).show();
            });
        }
        update.run();
        boolean[] submitted = {false};
        form.onDismiss(() -> { if (!submitted[0] && app.assistantReady()) back.run(); });
        form.primary.setText(delete == null ? "Готово" : "Зберегти");
        form.primary.setOnClickListener(v -> {
            var next = new Thought(kind[0], title.getText().toString().trim(), notes.getText().toString().trim(),
                date[0], kind[0].timed() ? times[0] : null, kind[0] == Thought.Kind.EVENT ? times[1] : null,
                kind[0] == Thought.Kind.HABIT && weekdays.isChecked());
            String issue = next.validation(LocalDateTime.now());
            if (!issue.isEmpty()) { app.toast(issue); return; }
            if (delete != null && next.kind() == Thought.Kind.REMINDER && !ThoughtInbox.notifications(app)) return;
            submitted[0] = true;
            form.dismiss();
            save.accept(next);
        });
        if (delete != null) {
            form.tertiary.setVisibility(View.VISIBLE);
            form.tertiary.setText("Видалити");
            form.tertiary.setOnClickListener(v -> new MaterialAlertDialogBuilder(app)
                .setTitle("Видалити запис?").setNegativeButton("Назад", null)
                .setPositiveButton("Видалити", (d, i) -> { submitted[0] = true; form.dismiss(); delete.run(); }).show());
        }
        form.showPrivate();
    }
}

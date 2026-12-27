package app.lad.android;

import android.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.res.ColorStateList;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

final class LadCategories {
    record Entry(String name, int icon, int color, boolean builtIn) {}

    private static final int[] ICONS = {R.drawable.lad_categories, R.drawable.lad_star, R.drawable.lad_study,
        R.drawable.lad_work, R.drawable.lad_sun, R.drawable.lad_heart, R.drawable.lad_music,
        R.drawable.lad_health, R.drawable.lad_home};
    static final String[] ICON_NAMES = {"Загальне", "Зірка", "Навчання", "Робота",
        "Сонце", "Серце", "Музика", "Здоров’я", "Дім"};
    private static final String[] COLOR_NAMES = {"Малиновий", "Блакитний", "М’ятний", "Бурштиновий", "Лавандовий"};
    private static final List<Entry> DEFAULTS = java.util.Arrays.asList(
        new Entry("Здоров’я", 7, 2, true), new Entry("Рух", 4, 1, true),
        new Entry("Навчання", 2, 4, true), new Entry("Робота", 3, 1, true),
        new Entry("Дім", 8, 3, true), new Entry("Харчування", 4, 3, true),
        new Entry("Відпочинок", 6, 4, true), new Entry("Стосунки", 5, 0, true),
        new Entry("Фінанси", 1, 2, true), new Entry("Творчість", 6, 0, true),
        new Entry("Уважність", 4, 4, true), new Entry("Інше", 0, 1, true));

    private LadCategories() {}

    static List<Entry> entries(JSONObject snapshot) {
        var result = new LinkedHashMap<String, Entry>();
        JSONArray habits = snapshot.optJSONArray("habits");
        JSONObject custom = snapshot.optJSONObject("categories");
        if (custom != null) custom.keys().forEachRemaining(name -> {
            JSONObject style = custom.optJSONObject(name);
            if (style != null) result.put(name, new Entry(name, style.optInt("icon"), style.optInt("color"), false));
        });
        for (Entry item : DEFAULTS) result.putIfAbsent(item.name(), item);
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            String name = habit.optString("category");
            if (!name.isEmpty()) result.putIfAbsent(name, new Entry(name, habit.optInt("icon"), habit.optInt("color"), false));
        }
        return new ArrayList<>(result.values());
    }

    static void render(MainActivity app, LinearLayout body, Consumer<String> showHabits) {
        body.addView(app.primary("Створити категорію", () -> edit(app, null, null)));
        app.space(body, 16);
        LinearLayout custom = app.card(body, "Мої категорії");
        LinearLayout defaults = app.card(body, "Готові категорії");
        List<Entry> entries = entries(app.dataSnapshot());
        if (entries.stream().allMatch(Entry::builtIn)) {
            custom.addView(app.label("Створи категорію для своїх звичок і рутин.", 15, app.MUTED, false));
        }
        for (Entry entry : entries) {
            if (!app.matchesSearch(entry.name())) continue;
            LinearLayout line = row(app, entry, "Записів: " + count(app.dataSnapshot(), entry.name()));
            line.setOnClickListener(view -> {
                if (entry.builtIn()) showHabits.accept(entry.name());
                else new MaterialAlertDialogBuilder(app).setTitle(entry.name())
                    .setItems(new String[]{"Переглянути звички", "Редагувати категорію"},
                        (dialog, index) -> {
                            if (index == 0) showHabits.accept(entry.name());
                            else edit(app, entry, null);
                        }).show();
            });
            (entry.builtIn() ? defaults : custom).addView(line);
        }
    }

    static void pick(MainActivity app, Consumer<Entry> picked) {
        LinearLayout list = app.column();
        LadForm dialog = new LadForm(app, "Категорія звички", list);
        dialog.primary.setVisibility(android.view.View.GONE);
        dialog.secondary.setText("Закрити");
        list.addView(pickActionRow(app, R.drawable.lad_add, app.GREEN, android.graphics.Color.WHITE,
            "Створити категорію", "Додати власну категорію", () -> {
                dialog.dismiss();
                edit(app, null, picked);
            }));
        list.addView(pickActionRow(app, R.drawable.lad_categories, app.SOFT, app.GREEN,
            "Без категорії", "Не прив’язувати категорію", () -> {
                dialog.dismiss();
                picked.accept(new Entry("", 0, 0, false));
            }));

        JSONObject snapshot = app.dataSnapshot();
        for (Entry item : entries(snapshot)) {
            int n = count(snapshot, item.name());
            LinearLayout line = row(app, item, n > 0 ? "Звичок: " + n : "Немає звичок");
            line.setPadding(app.dp(8), app.dp(4), app.dp(8), app.dp(4));
            line.addView(app.label("›", 20, app.MUTED, true));
            line.setOnClickListener(view -> {
                dialog.dismiss();
                picked.accept(item);
            });
            list.addView(line);
        }
        dialog.show();
    }

    private static LinearLayout pickActionRow(MainActivity app, int iconRes, int bg, int fg,
                                              String title, String detail, Runnable clicked) {
        LinearLayout line = app.row();
        line.setPadding(app.dp(8), app.dp(8), app.dp(10), app.dp(8));
        line.setBackground(app.shape(app.SOFT, 16));
        ImageView badge = new ImageView(app);
        badge.setImageResource(iconRes);
        badge.setImageTintList(ColorStateList.valueOf(fg));
        badge.setBackground(app.shape(bg, 12));
        int pad = app.dp(9);
        badge.setPadding(pad, pad, pad, pad);
        badge.setScaleType(ImageView.ScaleType.FIT_CENTER);
        line.addView(badge, new LinearLayout.LayoutParams(app.dp(40), app.dp(40)));
        LinearLayout labels = app.column();
        labels.setPadding(app.dp(12), 0, app.dp(8), 0);
        labels.addView(app.label(title, 16, app.INK, true));
        labels.addView(app.label(detail, 12, app.MUTED, false));
        line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(app.label("›", 20, app.GREEN, true));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = app.dp(6);
        line.setLayoutParams(params);
        line.setOnClickListener(v -> clicked.run());
        return line;
    }

    private static LinearLayout row(MainActivity app, Entry entry, String detail) {
        LinearLayout line = app.row();
        line.setMinimumHeight(app.dp(58));
        line.addView(emblem(app, entry.icon(), entry.color()), new LinearLayout.LayoutParams(app.dp(40), app.dp(40)));
        LinearLayout labels = app.column();
        labels.setPadding(app.dp(12), app.dp(8), app.dp(8), app.dp(8));
        labels.addView(app.label(entry.name(), 16, app.INK, true));
        if (!detail.isEmpty()) labels.addView(app.label(detail, 13, app.MUTED, false));
        line.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        return line;
    }

    static ImageView emblem(MainActivity app, int icon, int color) {
        int tint = HabitPlan.COLORS[Math.max(0, Math.min(HabitPlan.COLORS.length - 1, color))];
        boolean subtle = app.prefs().getBoolean("ladSubtleIcons", false);
        ImageView view = new ImageView(app);
        view.setImageResource(ICONS[Math.max(0, Math.min(ICONS.length - 1, icon))]);
        view.setImageTintList(ColorStateList.valueOf(subtle ? tint : 0xFF181622));
        view.setBackground(app.shape(subtle ? app.SOFT : tint, 12));
        int inset = app.dp(9);
        view.setPadding(inset, inset, inset, inset);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return view;
    }

    static void edit(MainActivity app, Entry previous, Consumer<Entry> picked) {
        LinearLayout body = app.dialogBody();
        EditText name = app.field(body, "Назва категорії", previous == null ? "" : previous.name(), false);
        Spinner icon = spinner(app, body, "Іконка", ICON_NAMES, previous == null ? 0 : previous.icon());
        Spinner color = spinner(app, body, "Колір", COLOR_NAMES, previous == null ? 0 : previous.color());
        var builder = new MaterialAlertDialogBuilder(app).setTitle(previous == null ? "Нова категорія" : previous.name())
            .setView(body).setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", null);
        if (previous != null) builder.setNeutralButton("Видалити", (dialog, which) ->
            new MaterialAlertDialogBuilder(app).setTitle("Видалити категорію?")
                .setMessage("Звички цієї категорії залишаться у списку звичок.")
                .setNegativeButton("Скасувати", null).setPositiveButton("Видалити", (confirm, button) -> {
                    rename(app.dataSnapshot(), previous.name(), "");
                    app.commitHabitChanges();
                }).show());
        androidx.appcompat.app.AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty()) { name.setError("Введи назву"); return; }
            if ((previous == null || !previous.name().equals(title))
                && entries(app.dataSnapshot()).stream().anyMatch(item -> item.name().equalsIgnoreCase(title))) {
                name.setError("Така категорія вже існує");
                return;
            }
            Entry selected = new Entry(title, icon.getSelectedItemPosition(), color.getSelectedItemPosition(), false);
            JSONObject snapshot = app.dataSnapshot();
            if (previous != null && !previous.name().equals(title)) rename(snapshot, previous.name(), title);
            JSONObject styles = snapshot.optJSONObject("categories");
            if (styles == null) {
                styles = new JSONObject();
                LadData.put(snapshot, "categories", styles);
            }
            JSONObject style = new JSONObject();
            LadData.put(style, "icon", selected.icon());
            LadData.put(style, "color", selected.color());
            LadData.put(styles, title, style);
            dialog.dismiss();
            app.commitHabitChanges();
            if (picked != null) picked.accept(selected);
        });
    }

    private static void rename(JSONObject snapshot, String previous, String title) {
        JSONObject styles = snapshot.optJSONObject("categories");
        if (styles != null) styles.remove(previous);
        JSONArray habits = snapshot.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (previous.equals(habit.optString("category"))) LadData.put(habit, "category", title);
        }
    }

    static int count(JSONObject snapshot, String category) {
        int count = 0;
        JSONArray habits = snapshot.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) if (category.equals(habits.optJSONObject(i).optString("category"))) count++;
        return count;
    }

    private static Spinner spinner(MainActivity app, LinearLayout body, String title, String[] options, int index) {
        body.addView(app.label(title, 15, app.MUTED, true));
        Spinner spinner = new Spinner(app);
        spinner.setAdapter(new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, options));
        spinner.setSelection(Math.max(0, Math.min(options.length - 1, index)));
        body.addView(spinner);
        return spinner;
    }
}

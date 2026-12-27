package app.lad.android;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Map;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

final class TasksUi {

    private static final DateTimeFormatter TASK_SECTION_DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("uk-UA"));
    private final MainActivity app;
    private boolean completedExpanded;

    TasksUi(MainActivity app) { this.app = app; }

    void collapseCompleted() { completedExpanded = false; }

    void render(LinearLayout body, boolean tasksConnected, JSONArray lists, String selectedList, JSONArray entries) {
        if (!tasksConnected) {
            body.addView(app.primary("Підключити Google", app::connectGoogle));
            return;
        }
        if (lists.length() == 0) return;
        LinearLayout card = app.column();
        body.addView(card);
        app.space(body, 12);
        String title = "";
        for (int i = 0; i < lists.length(); i++) {
            JSONObject list = lists.optJSONObject(i);
            if (selectedList.equals(list.optString("id"))) title = list.optString("title");
        }
        LinearLayout controls = app.row();
        controls.setPadding(app.dp(8), app.dp(4), app.dp(4), app.dp(4));
        app.glass.panel(controls, 18);
        Button listButton = app.action((title.isEmpty() ? "Списки" : title) + " ▾", () -> app.taskListsDialog(false));
        listButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        controls.addView(listButton, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(app.action("Сортувати", () -> app.pickOption("Сортування завдань",
            new String[]{"Порядок списку", "За назвою", "За датою виконання"}, index -> {
                app.prefs().edit().putInt("taskSort", index).apply(); app.render();
            })));
        card.addView(controls);
        app.space(card, 10);
        if (entries == null || entries.length() == 0) {
            card.addView(app.label("У цьому списку поки немає завдань.", 15, app.MUTED, false));
            return;
        }
        var visible = new ArrayList<JSONObject>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject task = entries.optJSONObject(i);
            if (task != null && !task.optBoolean("deleted") && app.taskMatches(selectedList, task)) visible.add(task);
        }
        int sort = app.prefs().getInt("taskSort", app.prefs().getInt("ladSort", 0) == 1 ? 1 : 0);
        if (sort == 1) visible.sort(java.util.Comparator.comparing(
            task -> task.optString("title"), String.CASE_INSENSITIVE_ORDER));
        if (sort == 2) visible.sort(java.util.Comparator.comparing(
            task -> task.optString("due").isEmpty() ? "9999" : task.optString("due")));
        if (visible.isEmpty()) card.addView(app.label("У цій добірці немає завдань.", 15, app.MUTED, false));
        LocalDate today = LocalDate.now();
        Map<TaskSection, ArrayList<JSONObject>> sections = new java.util.EnumMap<>(TaskSection.class);
        for (JSONObject task : visible) {
            LocalDate date = MainActivity.taskDay(task);
            TaskSection section = app.taskDone(selectedList, task) ? TaskSection.DONE : date == null ? TaskSection.UNDATED
                : date.isBefore(today) ? TaskSection.OVERDUE : date.equals(today) ? TaskSection.TODAY : TaskSection.UPCOMING;
            sections.computeIfAbsent(section, unused -> new ArrayList<>()).add(task);
        }
        for (TaskSection section : TaskSection.values()) {
            ArrayList<JSONObject> group = sections.get(section);
            if (group == null) continue;
            if (section == TaskSection.DONE) {
                String indicator = completedExpanded ? "  ▴" : "  ▾";
                card.addView(app.action("Виконано · " + group.size() + indicator, () -> {
                    completedExpanded = !completedExpanded;
                    app.render();
                }));
                if (!completedExpanded) continue;
            }
            LocalDate shared = sectionDate(section, group.get(0));
            if (shared != null) {
                for (JSONObject task : group) {
                    if (!shared.equals(sectionDate(section, task))) { shared = null; break; }
                }
            }
            LinearLayout panel = app.column();
            panel.setPadding(app.dp(6), app.dp(4), app.dp(6), app.dp(4));
            app.glass.panel(panel, 18);
            if (section != TaskSection.DONE) taskSectionHeading(panel, section, shared, group.size());
            for (int i = 0; i < group.size(); i++) {
                if (i > 0) {
                    View divider = new View(app);
                    divider.setBackgroundColor(LadForm.mix(app.WHITE, app.MUTED, .18f));
                    LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, app.dp(1));
                    dividerParams.setMarginStart(app.dp(46));
                    dividerParams.setMarginEnd(app.dp(10));
                    panel.addView(divider, dividerParams);
                }
                app.taskRow(panel, selectedList, group.get(i), true, shared != null || section == TaskSection.UNDATED);
            }
            card.addView(panel);
            app.space(card, 12);
        }
    }

    private enum TaskSection {
        OVERDUE("Прострочено"), TODAY("Сьогодні"), UPCOMING("Заплановано"), UNDATED("Без дати"), DONE("Виконано");

        final String title;
        TaskSection(String title) { this.title = title; }
    }

    private static LocalDate sectionDate(TaskSection section, JSONObject task) {
        return section == TaskSection.DONE ? completedDate(task) : MainActivity.taskDay(task);
    }

    static LocalDate completedDate(JSONObject task) {
        try {
            return java.time.Instant.parse(task.optString("completed")).atZone(ZoneId.systemDefault()).toLocalDate();
        } catch (java.time.DateTimeException invalid) {
            return MainActivity.taskDay(task);
        }
    }

    private void taskSectionHeading(LinearLayout panel, TaskSection section, LocalDate date, int count) {
        LinearLayout heading = app.row();
        heading.setPadding(app.dp(10), app.dp(8), app.dp(10), app.dp(8));
        int warning = app.darkTheme() ? 0xFFFFAB9D : 0xFF982E23;
        int color = section == TaskSection.OVERDUE ? warning : app.GREEN;
        int fill = section == TaskSection.OVERDUE ? LadForm.mix(app.WHITE, warning, .14f)
            : section == TaskSection.TODAY ? app.SOFT : app.PAPER;
        heading.setBackground(app.shape(fill, 13));
        TextView title = app.label(section.title, 14, color, true);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        String subtitle = date == null ? Integer.toString(count) : date.format(TASK_SECTION_DATE);
        TextView metadata = app.label(subtitle, 12, color, false);
        if (date == null) metadata.setContentDescription("Кількість завдань: " + count);
        heading.addView(metadata);
        panel.addView(heading);
    }
}

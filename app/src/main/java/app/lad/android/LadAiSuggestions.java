package app.lad.android;

import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class LadAiSuggestions {
    private static final DateTimeFormatter SUGGESTION_DATE = DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale.forLanguageTag("uk"));
    enum Kind {
        TASK("Завдання", R.drawable.lad_tasks),
        EVENT("Подія", R.drawable.lad_calendar),
        HABIT("Звичка", R.drawable.lad_habits),
        ROUTINE("Рутина", R.drawable.lad_habits);

        final String label;
        final int icon;

        Kind(String label, int icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    record Suggestion(Kind kind, String title, String details, LocalDate date,
                      LocalTime start, LocalTime end, boolean weekdays) {
        JSONObject habitDraft() {
            return HabitUi.dailyDraft(title, details, date, weekdays, kind == Kind.ROUTINE);
        }
    }

    private record Scope(LocalDate date, long revision, String provider, String tasks, String calendar) {}

    static final String INSTRUCTIONS_KEY = "suggestionInstructions";
    private static final String RESPONSE_FORMAT = """
        Поверни тільки JSON-масив об’єктів. Кожен об’єкт має kind (task, event, habit або routine), title
        (до 80 символів), details (короткий опис, який можна зберегти як нотатку, до 180 символів),
        date (YYYY-MM-DD від сьогодні до 7 днів уперед). Для event також потрібні start і end (HH:mm),
        тривалість від 15 хвилин, у межах активного часу. Для habit і routine додай frequency (daily або weekdays).
        Використовуй лише доступні типи.
        """;
    static final String INSTRUCTIONS = """
        Запропонуй від 0 до 5 різних, конкретних і коротких дій українською для користувача «Ладу».
        Якщо доречних дій немає, поверни порожній масив [].
        Використовуй доступні зведення для персоналізації. Якщо даних мало, пропонуй загальні корисні дії
        без припущень про життя користувача. Не пропонуй повторно створювати те, що вже є у зведеннях.
        """ + RESPONSE_FORMAT;

    private final MainActivity app;
    private final List<Suggestion> items = new ArrayList<>();
    private Scope scope;
    private LinearLayout panel;
    private LadAssistant.Provider request;
    private java.util.concurrent.Future<?> pendingRequest;
    private boolean failed;
    private boolean saving;

    LadAiSuggestions(MainActivity app) { this.app = app; }

    void render(LinearLayout parent) {
        LinearLayout surface = app.column();
        surface.setPadding(app.dp(14), app.dp(14), app.dp(14), app.dp(14));
        surface.setBackground(outline(app.WHITE, 26));
        parent.addView(surface);
        LinearLayout header = app.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconTile(R.drawable.lad_chat_spark, 40));
        var title = app.label("Пропозиції ШІ", 21, app.INK, true);
        title.setPaddingRelative(app.dp(12), 0, 0, 0);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        surface.addView(header);
        app.space(surface, 12);
        panel = app.column();
        surface.addView(panel);
        update();
    }

    void prefetch() {
        if (!app.assistantReady()) return;
        if (!LadAi.aiConfigured(app)) {
            cancel();
            scope = null;
            items.clear();
            return;
        }
        Scope current = currentScope();
        if (!current.equals(scope)) {
            cancel();
            scope = current;
            items.clear();
            failed = false;
            load(current);
            update();
        }
    }

    private void update() {
        if (panel == null || scope == null || !app.assistantVisible()) return;
        Scope current = scope;
        panel.removeAllViews();
        if (request != null) {
            panel.addView(LadAi.waiting(app, "ШІ готує пропозиції…"));
        } else if (items.isEmpty()) {
            panel.addView(app.label(failed ? "Не вдалося отримати пропозиції." : "Наразі пропозицій немає.",
                14, app.MUTED, false));
            panel.addView(app.action(failed ? "Спробувати ще раз" : "Показати нові пропозиції", () -> {
                load(current);
                update();
            }));
        } else {
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) app.space(panel, 8);
                panel.addView(suggestionRow(current, items.get(i)));
            }
        }
    }

    private LinearLayout suggestionRow(Scope target, Suggestion item) {
        LinearLayout row = app.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(app.dp(68));
        row.setPadding(app.dp(10), app.dp(8), app.dp(12), app.dp(8));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(app.SOFT),
            outline(app.PAPER, 18), null));
        row.addView(iconTile(item.kind().icon, 40));
        LinearLayout text = app.column();
        text.setPaddingRelative(app.dp(10), 0, app.dp(10), 0);
        text.addView(app.label(item.kind().label, 12, app.ON_SOFT, true));
        app.space(text, 2);
        text.addView(app.label(item.title(), 16, app.INK, true));
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(app.label("›", 25, app.MUTED, false));
        row.setContentDescription(item.kind().label + ". " + item.title());
        row.setFocusable(true);
        row.setOnClickListener(view -> preview(target, item));
        row.setEnabled(!saving);
        return row;
    }

    private ImageView iconTile(int resource, int size) {
        ImageView icon = new ImageView(app);
        icon.setImageResource(resource);
        icon.setImageTintList(ColorStateList.valueOf(app.ON_SOFT));
        icon.setBackground(app.shape(app.SOFT, 13));
        icon.setPadding(app.dp(9), app.dp(9), app.dp(9), app.dp(9));
        icon.setLayoutParams(new LinearLayout.LayoutParams(app.dp(size), app.dp(size)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private android.graphics.drawable.GradientDrawable outline(int fill, int radius) {
        var background = app.shape(fill, radius);
        background.setStroke(app.dp(1), LadForm.mix(fill, app.MUTED, .18f));
        return background;
    }

    void hide() { panel = null; }

    void cancel() {
        if (request != null) request.cancel();
        if (pendingRequest != null) pendingRequest.cancel(true);
        request = null;
        pendingRequest = null;
    }

    private Scope currentScope() {
        return new Scope(LocalDate.now(), LadAiContext.revision(app), LadAi.providerName(app),
            app.suggestionTaskList(), app.suggestionCalendar());
    }

    private void load(Scope target) {
        if (request != null) return;
        failed = false;
        var modules = LadAssistant.allModules();
        modules.remove("journal");
        JSONObject context = app.geminiContext(modules);
        ZonedDateTime now = ZonedDateTime.now();
        String user = "Місцеві дата й час: " + now.toOffsetDateTime() + ". Активний час: "
            + LadSettings.dayStart(app.prefs()) + "–" + LadSettings.dayEnd(app.prefs())
            + ". Доступні типи: habit, routine" + (target.tasks().isEmpty() ? "" : ", task")
            + (target.calendar().isEmpty() ? "" : ", event") + ". Зведення «Ладу» (JSON): " + context;
        String instructions = LadAi.credentials(app).getString(INSTRUCTIONS_KEY, INSTRUCTIONS);
        if (!instructions.contains(RESPONSE_FORMAT.trim())) {
            instructions += "\nПоверни від 0 до 5 пропозицій. Якщо доречних дій немає, поверни [].\n" + RESPONSE_FORMAT;
        }
        JSONObject payload = LadAssistant.object("contents", new JSONArray().put(
            LadAssistant.object("role", "user", "parts", parts(user))),
            "systemInstruction", LadAssistant.object("parts", parts(instructions + "\n" + LadAiContext.SAFETY)),
            "generationConfig", LadAssistant.object("maxOutputTokens", 1400));
        LadAssistant.Provider provider = LadAi.newProvider(app, LadAssistantStore.secret(app, "key"));
        request = provider;
        pendingRequest = AppExecutors.NETWORK.submit(() -> {
            List<Suggestion> loaded;
            try {
                String answer = LadReview.text(provider.generate(payload, true));
                loaded = parse(answer, now, !target.tasks().isEmpty(), !target.calendar().isEmpty());
            } catch (Exception error) {
                loaded = null;
            }
            List<Suggestion> result = loaded;
            app.runOnUiThread(() -> {
                if (request != provider || app.isDestroyed() || app.isFinishing()) return;
                request = null;
                pendingRequest = null;
                if (target.equals(currentScope())) {
                    failed = result == null;
                    if (result != null) items.addAll(result);
                }
                update();
            });
        });
    }

    private static JSONArray parts(String text) {
        return new JSONArray().put(LadAssistant.object("text", text));
    }

    static List<Suggestion> parse(String answer, ZonedDateTime now, boolean tasks, boolean calendar) {
        int first = answer.indexOf('[');
        int last = answer.lastIndexOf(']');
        if (first < 0 || last < first) return null;
        try {
            JSONArray entries = new JSONArray(answer.substring(first, last + 1));
            List<Suggestion> result = new ArrayList<>();
            HashSet<String> titles = new HashSet<>();
            for (int i = 0; i < entries.length() && result.size() < 5; i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                Suggestion item = parseItem(entry, now, tasks, calendar);
                if (item != null && titles.add(item.title().toLowerCase(Locale.ROOT))) result.add(item);
            }
            return result;
        } catch (JSONException invalid) {
            return null;
        }
    }

    private static Suggestion parseItem(JSONObject entry, ZonedDateTime now, boolean tasks, boolean calendar) {
        Kind kind = switch (field(entry, "kind")) {
            case "task" -> tasks ? Kind.TASK : null;
            case "event" -> calendar ? Kind.EVENT : null;
            case "habit" -> Kind.HABIT;
            case "routine" -> Kind.ROUTINE;
            default -> null;
        };
        String title = field(entry, "title");
        String details = field(entry, "details");
        if (kind == null || title.isEmpty() || title.length() > 80 || details.isEmpty() || details.length() > 180) return null;
        try {
            LocalDate date = LocalDate.parse(field(entry, "date"));
            if (date.isBefore(now.toLocalDate()) || date.isAfter(now.toLocalDate().plusDays(7))) return null;
            LocalTime start = null;
            LocalTime end = null;
            boolean weekdays = false;
            if (kind == Kind.EVENT) {
                start = LocalTime.parse(field(entry, "start"));
                end = LocalTime.parse(field(entry, "end"));
                if (start.getSecond() != 0 || start.getNano() != 0 || end.getSecond() != 0 || end.getNano() != 0
                    || end.toSecondOfDay() - start.toSecondOfDay() < 15 * 60
                    || !date.atTime(start).atZone(now.getZone()).isAfter(now)) return null;
            } else if (kind == Kind.HABIT || kind == Kind.ROUTINE) {
                String frequency = field(entry, "frequency");
                weekdays = "weekdays".equals(frequency);
                if (!weekdays && !"daily".equals(frequency)) return null;
            }
            return new Suggestion(kind, title, details, date, start, end, weekdays);
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    private static String field(JSONObject entry, String name) {
        return entry.opt(name) instanceof String value ? value.trim() : "";
    }

    private void preview(Scope target, Suggestion item) {
        if (!available(target, item)) return;
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, null, body);
        LinearLayout header = app.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconTile(item.kind().icon, 40));
        var kind = app.label(item.kind().label, 14, app.ON_SOFT, true);
        kind.setPaddingRelative(app.dp(10), 0, 0, 0);
        header.addView(kind, new LinearLayout.LayoutParams(0, -2, 1));
        var close = app.action("×", form::dismiss);
        close.setContentDescription("Закрити пропозицію");
        close.setTextSize(24);
        header.addView(close, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        body.addView(header);
        app.space(body, 8);
        var title = app.label(item.title(), 24, app.INK, true);
        title.setAccessibilityHeading(true);
        body.addView(title);
        app.space(body, 12);
        String timing = item.date().format(SUGGESTION_DATE);
        if (item.kind() == Kind.EVENT) timing += " · " + item.start() + "–" + item.end();
        if (item.kind() == Kind.HABIT || item.kind() == Kind.ROUTINE) timing += item.weekdays() ? " · У будні" : " · Щодня";
        if (item.kind() == Kind.TASK && !app.assistantTaskList().isEmpty()) timing += " · " + app.assistantTaskList();
        var schedule = app.label(timing, 14, app.ON_SOFT, true);
        schedule.setPadding(app.dp(12), app.dp(9), app.dp(12), app.dp(9));
        schedule.setBackground(app.shape(app.SOFT, 12));
        body.addView(schedule, new LinearLayout.LayoutParams(-2, -2));
        app.space(body, 12);
        body.addView(app.label(item.details(), 16, app.INK, false));
        form.primary.setText("Затвердити");
        form.primary.setOnClickListener(view -> {
            form.dismiss();
            if (!available(target, item)) return;
            saving = true;
            update();
            app.createAiSuggestion(item, () -> items.remove(item), message -> {
                saving = false;
                app.toast(message);
                update();
            });
        });
        form.secondary.setText("Редагувати");
        form.secondary.setOnClickListener(view -> {
            form.dismiss();
            if (!available(target, item)) return;
            saving = true;
            update();
            app.editAiSuggestion(item, saved -> {
                saving = false;
                if (saved) items.remove(item);
                update();
            });
        });
        form.show();
    }

    private boolean available(Scope target, Suggestion item) {
        if (saving || panel == null || !app.assistantVisible() || !items.contains(item)) return false;
        if (target.equals(currentScope())) return true;
        app.toast("Дані змінилися. Оновлюю пропозиції.");
        prefetch();
        update();
        return false;
    }
}

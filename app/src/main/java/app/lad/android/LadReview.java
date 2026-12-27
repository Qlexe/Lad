package app.lad.android;

import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

final class LadReview {
    private static final String KIND = "week";
    private static final Locale UK = Locale.forLanguageTag("uk");
    private LadReview() {}

    static LocalDate weekStart(LocalDate day) { return day.with(DayOfWeek.MONDAY); }

    static void section(MainActivity app, LinearLayout body) {
        LinearLayout panel = app.card(body, "Тижневий звіт");
        panel.addView(app.label("Локальні підсумки та за бажанням інтерпретація ШІ.", 14, app.MUTED, false));
        panel.addView(app.primary("Переглянути звіт", () -> generate(app, null)));
        panel.addView(app.action("Історія оглядів ›", () -> history(app)));
    }

    static void sundayCard(MainActivity app, LinearLayout body) {
        LocalDate today = LocalDate.now();
        if (today.getDayOfWeek() != DayOfWeek.SUNDAY) return;
        if (java.time.LocalTime.now().isBefore(LadSettings.eveningStart(app.prefs()))) return;
        if (LadDatabase.get(app).reportFor(weekStart(today).toString(), KIND) != null) return;
        LinearLayout panel = app.card(body, "Неділя — час підбити тиждень");
        panel.addView(app.primary("Тижневий звіт", () -> generate(app, app::render)));
    }

    static void generate(MainActivity app, Runnable after) {
        new AnalyticsUi(app).load(false, data -> preview(app, data, false, after));
    }

    private static void preview(MainActivity app, LadAnalytics data, boolean previous, Runnable after) {
        var report = new WeeklyReport(data, previous);
        var body = app.column();
        var form = new LadForm(app, "Тижневий звіт", body);
        var tabs = app.diary.strip(body);
        for (boolean past : new boolean[]{false, true}) {
            app.diary.chip(tabs, past ? "Минулий" : "Цей тиждень", previous == past, () -> {
                form.dismiss();
                preview(app, data, past, after);
            });
        }
        body.addView(app.label("Локально на пристрої", 14, app.MUTED, true));
        for (String part : report.local.split("\n\n")) {
            int split = part.indexOf('\n');
            var title = app.label(split < 0 ? part : part.substring(0, split), 16, app.INK, true);
            title.setPadding(0, app.dp(10), 0, app.dp(3));
            body.addView(title);
            if (split >= 0) body.addView(app.label(part.substring(split + 1), 15, app.INK, false));
        }
        form.secondary.setText("Закрити");
        form.tertiary.setVisibility(View.VISIBLE);
        form.tertiary.setText("Історія оглядів");
        form.tertiary.setOnClickListener(v -> history(app));
        form.primary.setText("Огляд ШІ");
        form.primary.setOnClickListener(v -> {
            if (!LadAi.aiConfigured(app)) { app.toast("Налаштуй провайдера в розділі «ШІ»."); return; }
            boolean any = false;
            for (String fact : report.facts) if (fact != null) { any = true; break; }
            if (!any) { app.toast("Немає даних для надсилання за цей тиждень."); return; }
            choose(app, report, () -> { form.dismiss(); if (after != null) after.run(); });
        });
        form.showPrivate();
    }

    private static void choose(MainActivity app, WeeklyReport report, Runnable after) {
        var body = app.column();
        var form = new LadForm(app, "Дані для ШІ", body);
        String provider = LadAi.providerName(app);
        body.addView(app.label("Обери підсумки для одного запиту до " + provider
            + ". Щоденник, назви й тексти записів не надсилаються. Новий огляд замінить попередній за цей тиждень на пристрої.",
            14, app.MUTED, false));
        boolean[] include = new boolean[report.facts.length];
        var preview = app.label("", 14, app.INK, false);
        Runnable update = () -> {
            String text = report.selection(include);
            form.primary.setEnabled(!text.isEmpty());
            preview.setText(text.isEmpty() ? "Нічого не вибрано" : text);
        };
        var modules = new LadAiContext.Module[]{LadAiContext.Module.TASKS, LadAiContext.Module.HABITS, LadAiContext.Module.FOCUS};
        for (int i = 0; i < report.facts.length; i++) {
            if (report.facts[i] == null) continue;
            int n = i;
            var box = new CheckBox(app);
            LadForm.styleCheck(app, box);
            box.setText(WeeklyReport.HEADINGS[i]);
            box.setTextColor(app.INK);
            include[i] = i < modules.length && LadAiContext.allowed(app, modules[i]);
            box.setChecked(include[i]);
            box.setOnCheckedChangeListener((v, on) -> { include[n] = on; update.run(); });
            body.addView(box);
        }
        body.addView(app.label("Що отримає " + provider, 15, app.INK, true));
        body.addView(preview);
        update.run();
        form.primary.setText("Надіслати");
        form.primary.setOnClickListener(v -> {
            String selected = report.selection(include);
            if (selected.isEmpty() || !app.assistantReady() || !LadAi.aiConfigured(app)
                || !provider.equals(LadAi.providerName(app))) return;
            if (include[3] && (!DigitalBalance.allowed(app) || !app.prefs().getBoolean(DigitalBalance.ENABLED, false))) {
                app.toast("Доступ до статистики змінився. Зніми позначку цифрового балансу.");
                return;
            }
            form.dismiss();
            interpret(app, report.start, selected, after);
        });
        form.showPrivate();
    }

    private static void interpret(MainActivity app, LocalDate start, String selected, Runnable after) {
        var provider = LadAi.newProvider(app, LadAssistantStore.secret(app, "key"));
        var wait = new LadForm(app, "Готую огляд ШІ…", app.column());
        wait.primary.setVisibility(View.GONE);
        var cancelled = new AtomicBoolean();
        wait.onDismiss(() -> { cancelled.set(true); provider.cancel(); });
        wait.showPrivate();
        AppExecutors.NETWORK.execute(() -> {
            try {
                if (cancelled.get()) return;
                String raw = text(provider.generate(WeeklyReport.payload(selected), true));
                String result = selected + "\n\nІнтерпретація ШІ" + WeeklyReport.interpretation(raw);
                if (cancelled.get()) return;
                LadDatabase.get(app).putReport(UUID.randomUUID().toString(), start.toString(), KIND,
                    result, System.currentTimeMillis());
                app.runOnUiThread(() -> {
                    if (cancelled.get()) return;
                    wait.dismiss();
                    if (app.assistantReady()) { after.run(); showReport(app, result); }
                });
            } catch (Exception unavailable) {
                app.runOnUiThread(() -> {
                    if (cancelled.get()) return;
                    wait.dismiss();
                    if (app.assistantReady()) app.toast("Не вдалося зберегти огляд ШІ. Локальний звіт доступний.");
                });
            }
        });
    }

    private static void showReport(MainActivity app, String content) {
        LinearLayout body = app.column();
        TextView text = app.label(content.trim(), 15, app.INK, false);
        text.setTextIsSelectable(true);
        body.addView(text);
        close(app, "Огляд тижня", body);
    }

    private static void history(MainActivity app) {
        var rows = LadDatabase.get(app).reports(KIND);
        LinearLayout body = app.column();
        if (rows.isEmpty()) body.addView(app.label("Оглядів ще не було.", 15, app.MUTED, false));
        for (String[] row : rows) {
            String heading;
            try {
                heading = "Тиждень від " + LocalDate.parse(row[0]).format(java.time.format.DateTimeFormatter
                    .ofPattern("d MMMM yyyy", UK));
            } catch (java.time.DateTimeException invalid) {
                heading = "Тиждень · " + row[0];
            }
            body.addView(app.label(heading, 15, app.INK, true));
            TextView preview = app.label(row[1], 13, app.MUTED, false);
            preview.setMaxLines(3);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.addView(preview);
            body.addView(app.action("Читати повністю ›", () -> showReport(app, row[1])));
        }
        close(app, "Історія оглядів", body);
    }

    private static void close(MainActivity app, String title, LinearLayout body) {
        var form = new LadForm(app, title, body);
        form.secondary.setText("Закрити");
        form.primary.setVisibility(View.GONE);
        form.showPrivate();
    }

    static String text(JSONObject response) {
        try {
            JSONArray parts = response.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts");
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) result.append(parts.getJSONObject(i).optString("text", ""));
            return result.toString();
        } catch (Exception error) {
            return "";
        }
    }

}

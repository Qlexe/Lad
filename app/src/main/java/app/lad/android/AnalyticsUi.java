package app.lad.android;

import android.view.View;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

final class AnalyticsUi {
    private static final Locale UK = Locale.forLanguageTag("uk");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM", UK);
    private final MainActivity app;

    AnalyticsUi(MainActivity app) { this.app = app; }

    void section(LinearLayout parent) {
        var panel = app.card(parent, "Аналітика");
        panel.addView(app.action("Тижневий звіт", () -> LadReview.generate(app, null)));
        panel.addView(app.action("Цифровий баланс", this::balance));
        panel.addView(app.action("Закономірності", () -> load(false, a -> patterns(new Patterns(a)))));
    }

    void load(boolean onlyUsage, Consumer<LadAnalytics> show) {
        LadForm wait = new LadForm(app, "Збираю підсумки…", app.column());
        wait.primary.setVisibility(View.GONE);
        boolean[] closed = {false};
        wait.onDismiss(() -> closed[0] = true);
        wait.showPrivate();
        var context = app.getApplicationContext();
        AppExecutors.IO.execute(() -> {
            try {
                LadAnalytics data = LadAnalytics.read(context, onlyUsage);
                app.runOnUiThread(() -> {
                    if (closed[0]) return;
                    wait.dismiss();
                    if (app.assistantReady()) show.accept(data);
                });
            } catch (RuntimeException invalid) {
                app.runOnUiThread(() -> {
                    if (closed[0]) return;
                    wait.dismiss();
                    if (app.assistantReady()) app.toast("Не вдалося прочитати статистику.");
                });
            }
        });
    }

    private void patterns(Patterns result) {
        var body = app.column();
        body.addView(app.label("За 42 завершені дні · лише локально", 14, app.MUTED, false));
        if (result.matches.isEmpty()) {
            heading(body, result.maxPairs < Patterns.MIN ? "Поки замало даних" : "Стійких зв’язків поки не видно");
            note(body, "Найбільше спільних днів для двох показників · " + result.maxPairs
                + ". Потрібно щонайменше 14 днів зі змінами обох показників.");
            if (result.maxPairs < Patterns.MIN && (!app.prefs().getBoolean(DigitalBalance.ENABLED, false)
                    || !app.prefs().getBoolean("tasksConnected", false))) {
                note(body, "Увімкни «Цифровий баланс» або підключи Google Tasks, щоб враховувати більше показників.");
            }
        }
        for (var match : result.matches.subList(0, Math.min(result.matches.size(), 4))) {
            heading(body, match.left() + " · " + match.right().toLowerCase(UK));
            note(body, (match.rho() > 0 ? "Змінювалися в одному напрямку" : "Змінювалися в різних напрямках")
                + String.format(UK, "\nρ = %.2f   ·   %d дн.", match.rho(), match.count()));
        }
        heading(body, "Як читати");
        note(body, "Кореляція не доводить причинного зв’язку. Це спостереження, можливі випадкові збіги.");
        note(body, "Порівнюємо сон, настрій, енергію, кількість завершених завдань і частку до 12:00, "
            + "збережений час фокусу, виконання звичок та доступний час екрана. Дні без даних виключаємо.");
        note(body, "Для завдань і фокусу беремо дні з результатом, для звичок — із заповненими відмітками. "
            + "Показуємо до чотирьох сильних зв’язків за Спірменом (|ρ| ≥ 0,70) зі сталим напрямком в обох половинах вибірки.");
        closeForm("Закономірності", body).showPrivate();
    }

    private void balance() {
        boolean enabled = app.prefs().getBoolean(DigitalBalance.ENABLED, false);
        boolean allowed = DigitalBalance.allowed(app);
        if (enabled && allowed) {
            load(true, a -> detail(a, 0, null));
            return;
        }
        var body = app.column();
        var form = closeForm("Цифровий баланс", body);
        heading(body, !enabled ? "Облік вимкнено" : "Немає доступу Android");
        note(body, "За бажанням дозволь «Ладу» читати статистику використання Android. Без цього доступу решта функцій працює.");
        note(body, "Після ввімкнення під час перегляду аналітики «Лад» рахує час екрана, застосунків і перемикання. "
            + "Зберігає на пристрої підсумки за 42 дні та межі роботи таймера для зіставлення з активністю.");
        note(body, "Вимкнення очищає ці дані. Збережені звіти та окреме налаштування відволікань не змінюються.");
        form.primary.setVisibility(View.VISIBLE);
        form.primary.setText(allowed ? "Увімкнути" : "Дати доступ");
        if (!allowed) note(body, "У системних налаштуваннях вибери «Лад», надай доступ і знову відкрий цей розділ.");
        form.primary.setOnClickListener(v -> {
            form.dismiss();
            if (!DigitalBalance.allowed(app)) { DigitalBalance.settings(app); return; }
            DigitalBalance.enable(app, true);
            balance();
        });
        if (enabled) disable(form);
        form.showPrivate();
    }

    private void disable(LadForm form) {
        form.tertiary.setVisibility(View.VISIBLE);
        form.tertiary.setText("Вимкнути облік");
        form.tertiary.setOnClickListener(v -> {
            var body = app.column();
            note(body, "Лад видалить локальний кеш використання й часові межі фокусу. Сесії та готові звіти залишаться. "
                + "Системний доступ і автопідрахунок відволікань регулюються окремо.");
            var confirm = new LadForm(app, "Вимкнути облік?", body);
            confirm.primary.setText("Вимкнути");
            confirm.primary.setOnClickListener(ok -> {
                DigitalBalance.enable(app, false);
                confirm.dismiss();
                form.dismiss();
                app.toast("Цифровий баланс вимкнено.");
            });
            confirm.showPrivate();
        });
    }

    private void detail(LadAnalytics a, int offset, LocalDate selected) {
        var body = app.column();
        var form = closeForm("Цифровий баланс", body);
        disable(form);
        var digital = a.digital;
        LocalDate start = a.today.with(DayOfWeek.MONDAY).minusWeeks(offset);
        LocalDate end = offset == 0 ? a.today : start.plusDays(6);
        var weeks = app.diary.strip(body);
        for (int i = 0; i <= 5; i++) {
            int n = i;
            LocalDate monday = a.today.with(DayOfWeek.MONDAY).minusWeeks(n);
            app.diary.chip(weeks, n == 0 ? "Цей тиждень" : "Від " + DATE.format(monday), n == offset, () -> {
                form.dismiss();
                detail(a, n, null);
            });
        }
        var totals = new UsageTimeline.Day();
        int count = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            var sample = digital.days.get(d);
            if (sample != null) { count++; totals.add(sample); }
        }
        heading(body, DATE.format(start) + " — " + DATE.format(end) + "   ·   " + count + " із " + end.getDayOfWeek().getValue() + " дн.");
        if (count > 0) {
            note(body, "Екран за тиждень · " + LadAnalytics.time(totals.screen)
                + "\nУ середньому за день · " + LadAnalytics.time(totals.screen / count));
            var days = app.diary.strip(body);
            app.diary.chip(days, "Усі дні", selected == null, () -> { form.dismiss(); detail(a, offset, null); });
            for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                LocalDate day = d;
                if (digital.days.containsKey(day)) app.diary.chip(days, DATE.format(day), day.equals(selected),
                    () -> { form.dismiss(); detail(a, offset, day); });
            }
            var sample = selected == null ? totals : digital.days.get(selected);
            heading(body, selected == null ? "Увесь період" : DATE.format(selected));
            note(body, "Екран · " + LadAnalytics.time(sample.screen) + "\nРозваги · " + LadAnalytics.time(sample.entertainment)
                + "\nПеремикань · " + sample.switches + sample.frequency()
                + "\nІнші застосунки під час фокусу · " + LadAnalytics.overlap(sample));
            heading(body, "Застосунки");
            var apps = new ArrayList<>(sample.apps.entrySet());
            apps.sort(Map.Entry.<String,Long>comparingByValue().reversed());
            var list = app.column();
            body.addView(list);
            if (apps.isEmpty()) note(list, "Немає даних про застосунки.");
            else page(list, digital, apps, 0);
        } else note(body, digital.status.isEmpty() ? "Немає даних за цей тиждень." : digital.status);
        heading(body, "Екран за днями");
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            var sample = digital.days.get(d);
            note(body, DATE.format(d) + "   ·   " + (sample == null ? "—" : LadAnalytics.time(sample.screen)));
        }
        heading(body, "Екран за тижнями");
        for (int i = 0; i <= 5; i++) {
            LocalDate from = a.today.with(DayOfWeek.MONDAY).minusWeeks(i);
            long screen = 0;
            int available = 0;
            for (int j = 0; j < 7; j++) {
                var sample = digital.days.get(from.plusDays(j));
                if (sample != null) { screen += sample.screen; available++; }
            }
            note(body, "Від " + DATE.format(from) + "   ·   " + (available == 0 ? "—"
                : LadAnalytics.time(screen) + "   ·   " + available + " дн."));
        }
        note(body, "Оцінка за подіями Android без заблокованого екрана. Перемикання — зміна активного застосунку. "
            + "Розваги — ігри, відео й аудіо за категоріями Android. Для фокусу враховано відомі робочі проміжки збережених сесій.");
        note(body, "Сьогоднішній день неповний. Android надає обмежену історію, тому можливі пропуски. "
            + "Кеш поповнюється під час перегляду аналітики.");
        form.showPrivate();
    }

    private void page(LinearLayout list, DigitalBalance data, List<Map.Entry<String,Long>> apps, int from) {
        int end = Math.min(from + 8, apps.size());
        for (var item : apps.subList(from, end)) {
            String pkg = item.getKey();
            note(list, data.names.getOrDefault(pkg, pkg) + " · " + LadAnalytics.time(item.getValue())
                + (data.entertainment.contains(pkg) ? " · розваги" : ""));
        }
        if (end < apps.size()) {
            var more = app.action("Показати ще", () -> {});
            more.setOnClickListener(v -> { list.removeView(v); page(list, data, apps, end); });
            list.addView(more);
        }
    }

    private LadForm closeForm(String title, LinearLayout body) {
        var form = new LadForm(app, title, body);
        form.secondary.setText("Закрити");
        form.primary.setVisibility(View.GONE);
        return form;
    }

    private void heading(LinearLayout body, String text) {
        var label = app.label(text, 16, app.INK, true);
        label.setPadding(0, app.dp(10), 0, app.dp(4));
        body.addView(label);
    }

    private void note(LinearLayout body, String text) {
        var label = app.label(text, 14, app.MUTED, false);
        label.setPadding(0, 0, 0, app.dp(6));
        body.addView(label);
    }
}

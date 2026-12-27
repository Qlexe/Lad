package app.lad.android;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

final class WeeklyReport {
    private static final DateTimeFormatter REPORT_TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    static final String[] HEADINGS = {"Завдання", "Звички", "Концентрація", "Цифровий баланс", "Самопочуття"};
    private static final Locale UK = Locale.forLanguageTag("uk");
    final String[] facts = new String[HEADINGS.length];
    final LocalDate start, end;
    final String local;

    WeeklyReport(LadAnalytics analytics, boolean previous) {
        start = analytics.today.with(DayOfWeek.MONDAY).minusWeeks(previous ? 1 : 0);
        end = previous ? start.plusDays(6) : analytics.today;
        int done = 0, pending = 0, habits = 0, planned = 0, days = 0;
        long seconds = 0;
        var usage = new UsageTimeline.Day();
        var ratings = new LinkedHashMap<String,IntSummaryStatistics>();
        for (var day : analytics.days.subMap(start, true, end, true).values()) {
            done += day.completed;
            pending += day.pending;
            habits += day.done;
            planned += day.planned;
            seconds += day.seconds;
            if (day.usage != null) { usage.add(day.usage); days++; }
            DayBalance b = day.balance;
            record(ratings, "Настрій", b.mood(), 1);
            record(ratings, "Фізична енергія", b.physical(), 1);
            record(ratings, "Розумова енергія", b.mental(), 1);
            record(ratings, "Концентрація", b.focus(), 1);
            record(ratings, "Якість сну", b.quality(), 1);
            record(ratings, "Сон", b.sleep(), 0);
        }
        if (analytics.tasksAt > 0) {
            String cached = Instant.ofEpochMilli(analytics.tasksAt).atZone(ZoneId.systemDefault())
                .format(REPORT_TIME);
            facts[0] = "Виконано за тиждень · " + done + "\nНе виконано з терміном у цей період · " + pending
                + "\nКеш Google Tasks від " + cached
                + (analytics.undatedCompletions ? "\nБез дати завершення не враховано." : "");
        }
        if (planned > 0) facts[1] = "Виконано " + habits + " із " + planned + " запланованих · "
            + Math.round(100.0 * habits / planned) + " %";
        if (seconds > 0) facts[2] = "Збережено " + LadAnalytics.time(seconds * 1000);
        if (days > 0) facts[3] = "Днів із даними · " + days + " із " + (end.getDayOfWeek().getValue())
            + "\nЕкран · " + LadAnalytics.time(usage.screen) + "   Розваги · " + LadAnalytics.time(usage.entertainment)
            + "\nПеремикань · " + usage.switches + usage.frequency()
            + "\nІнші застосунки під час фокусу · " + LadAnalytics.overlap(usage);
        List<String> values = new ArrayList<>();
        ratings.forEach((key, stat) -> values.add(key + " · " + (key.equals("Сон")
            ? LadAnalytics.time(Math.round(stat.getAverage()) * 60000)
            : String.format(UK, "%.1f / 5", stat.getAverage())) + " (" + stat.getCount() + " дн.)"));
        if (!values.isEmpty()) facts[4] = String.join("\n", values);
        String[] empty = {"Немає знімка Google Tasks", "Немає запланованих звичок", "Немає збережених сесій",
            analytics.digital.status.isEmpty() ? "Немає даних за тиждень" : analytics.digital.status, "Немає оцінок за тиждень"};
        StringBuilder report = new StringBuilder(period());
        for (int i = 0; i < facts.length; i++) report.append("\n\n").append(HEADINGS[i]).append("\n")
            .append(facts[i] == null ? empty[i] : facts[i]);
        List<String> wins = new ArrayList<>(), challenges = new ArrayList<>(), tips = new ArrayList<>();
        if (done > 0) wins.add("Завершено завдань · " + done);
        if (habits > 0) wins.add("Відміток виконаних звичок · " + habits);
        if (seconds > 0) wins.add("Виділено час на концентрацію");
        if (pending > 0) {
            challenges.add("Ще відкритих завдань · " + pending);
            tips.add("У понеділок переглянь відкриті завдання й вибери одне для першого блоку.");
        }
        if (planned > habits) {
            challenges.add("Звичок без відмітки виконання · " + (planned - habits));
            tips.add("Для однієї звички обери сталий час і постав нагадування на наступний тиждень.");
        }
        if (usage.other >= 60000) {
            challenges.add("Інші застосунки під час фокусу · " + LadAnalytics.time(usage.other));
            tips.add("Спробуй одну коротку сесію без перемикань і порівняй відчуття.");
        }
        if (tips.size() < 2) tips.add("Зарезервуй 15 хвилин для однієї пріоритетної справи.");
        if (tips.size() < 2) tips.add("Наприкінці дня відмічай настрій та енергію, щоб порівняти дні.");
        local = report + "\n\nДосягнення\n" + lines(wins) + "\n\nТруднощі\n" + lines(challenges)
            + "\n\nНа наступний тиждень\n" + lines(tips);
    }

    private static void record(Map<String,IntSummaryStatistics> ratings, String key, int value, int min) {
        if (value >= min) ratings.computeIfAbsent(key, ignored -> new IntSummaryStatistics()).accept(value);
    }

    String period() { return start + " — " + end; }
    private static String lines(List<String> items) {
        return items.isEmpty() ? "За записами визначити не вдалося." : "• " + String.join("\n• ", items);
    }

    String selection(boolean[] include) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < facts.length; i++) if (include[i] && facts[i] != null)
            text.append("\n\n").append(HEADINGS[i]).append("\n").append(facts[i]);
        return text.length() == 0 ? "" : period() + text;
    }

    static JSONObject payload(String selection) {
        if (selection.isEmpty()) throw new IllegalArgumentException();
        String prompt = "Інтерпретуй лише наведені підсумки тижня українською, без перерахунків, діагнозів, "
            + "причинних тверджень та припущень про пропуски. За браку даних так і скажи. "
            + "Поверни лише JSON з двома короткими рядками wins (досягнення), challenges (труднощі) "
            + "та масивом tips із 2–3 конкретних порад на наступний тиждень. Без Markdown.\n" + selection;
        return LadAssistant.object("contents", new JSONArray().put(LadAssistant.object("role", "user",
            "parts", new JSONArray().put(LadAssistant.object("text", prompt)))),
            "generationConfig", LadAssistant.object("maxOutputTokens", 1200));
    }

    static String interpretation(String raw) throws JSONException {
        String text = raw.trim();
        if (text.startsWith("```") && text.endsWith("```") && text.indexOf('\n') > 0)
            text = text.substring(text.indexOf('\n') + 1, text.length() - 3);
        JSONObject json = new JSONObject(text);
        JSONArray tips = json.getJSONArray("tips");
        if (tips.length() < 2 || tips.length() > 3) throw new JSONException("tips");
        List<String> items = new ArrayList<>();
        for (int i = 0; i < tips.length(); i++) {
            String tip = checked(tips.get(i));
            if (items.contains(tip)) throw new JSONException("duplicate");
            items.add(tip);
        }
        return "\n\nДосягнення\n" + checked(json.get("wins")) + "\n\nТруднощі\n" + checked(json.get("challenges"))
            + "\n\nНа наступний тиждень\n" + lines(items);
    }

    private static String checked(Object value) throws JSONException {
        if (!(value instanceof String text) || text.trim().isEmpty() || text.length() > 700)
            throw new JSONException("text");
        return text.trim().replaceAll("\\s+", " ");
    }
}

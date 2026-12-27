package app.lad.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;

final class PoltavaOutageProvider implements PowerOutageProvider {
    private static final String HOST = "https://www.poe.pl.ua";
    private static final String CUSTOMS = HOST + "/customs/";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT);
    private static final DateTimeFormatter TITLE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("uk-UA"));
    private static final String LEGACY = "turnoff-scheduleui-table";
    static final class Unpublished extends IOException {}

    @Override public String name() { return "Полтаваобленерго"; }
    @Override public String region() { return "Полтавська область"; }
    @Override public String source() { return HOST + "/disconnection/power-outages/"; }

    @Override public PowerSchedule.Day fetch(LocalDate day, String group) throws IOException {
        String payload = "{\"date_in\":\"" + day.format(DATE) + "\"}";
        return parse(request(CUSTOMS + "newgpv-info.php", "seldate", payload), day, group, System.currentTimeMillis());
    }

    static PowerSchedule.Day parse(String html, LocalDate day, String group, long fetched) throws IOException {
        if (html.trim().isEmpty()) throw new Unpublished();
        Document document = Jsoup.parse(html);
        var candidates = document.select("table.gpv-table, table." + LEGACY);
        if (candidates.isEmpty()) throw new IOException("Таблиця графіка відсутня");
        for (Element table : candidates) {
            Element wrapper = table.closest(".gpvinfodetail");
            if (wrapper != null) {
                Element heading = wrapper.selectFirst("b");
                if (heading != null && !heading.text().startsWith(day.format(TITLE) + " року")) continue;
            } else if (candidates.size() > 1) {
                continue;
            }
            String update = "";
            if (wrapper != null) {
                Element stamp = wrapper.selectFirst("div:matchesOwn(^Оновлено:)");
                if (stamp != null) update = stamp.ownText().substring("Оновлено:".length()).trim();
            }
            boolean legacy = table.hasClass(LEGACY);
            String queue = "";
            for (Element row : table.select("tr")) {
                var cells = row.children().select("td");
                if (cells.isEmpty()) continue;
                int index = 0;
                Element first = cells.get(0);
                String rowGroup;
                if (legacy) {
                    if (first.hasClass(LEGACY + "-queue")) {
                        queue = first.text().split("\\s+")[0];
                        if (++index == cells.size()) continue;
                        first = cells.get(index);
                    }
                    if (!first.hasClass(LEGACY + "-subqueue")) continue;
                    rowGroup = queue + "." + first.text();
                } else {
                    if (!first.hasClass("gpv-q")) continue;
                    rowGroup = first.text();
                }
                if (!group.equals(rowGroup)) continue;
                if (cells.size() - ++index != PowerSchedule.SLOTS) throw new IOException("Неповний графік");
                StringBuilder slots = new StringBuilder(PowerSchedule.SLOTS);
                String prefix = legacy ? "light_" : "gpv-s";
                for (; index < cells.size(); index++) {
                    Element cell = cells.get(index);
                    int matches = 0;
                    for (int state = 0; state < 3; state++) {
                        if (cell.hasClass(prefix + (state + 1))) {
                            slots.append(state);
                            matches++;
                        }
                    }
                    if (matches != 1) throw new IOException("Невідомий стан у графіку");
                }
                return new PowerSchedule.Day(day, group, slots.toString(), fetched, update);
            }
            throw new IOException("Підчерга відсутня у графіку");
        }
        throw new Unpublished();
    }

    @Override public List<Choice> addresses(List<Choice> path) throws Exception {
        List<Choice> choices = new ArrayList<>();
        if (path.isEmpty()) {
            Document document = Jsoup.parse(request(source(), null, null));
            Element select = document.selectFirst("select#input-filial-main");
            if (select == null) throw new IOException("Список дільниць недоступний");
            for (Element option : select.select("option[value]")) {
                String id = option.val();
                if (id.matches("[1-9][0-9]*")) choices.add(new Choice(id, option.text()));
            }
            return choices;
        }
        String operation = switch (path.size()) {
            case 1 -> "city";
            case 2 -> "street";
            case 3 -> "building";
            default -> throw new IllegalArgumentException("Неповна адреса");
        };
        JSONObject payload = new JSONObject().put("operation_type", operation)
            .put("filial_id", path.get(0).id())
            .put("city_id", path.size() > 1 ? path.get(1).id() : "")
            .put("street_id", path.size() > 2 ? path.get(2).id() : "");
        JSONArray items = new JSONArray(request(CUSTOMS + "search-disconnection-cabinet.php", "disconn", payload.toString()));
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("instance_name").trim();
            String id = path.size() == 3 ? name : item.optString("instance_id");
            if (!name.isEmpty() && !id.isEmpty()) choices.add(new Choice(id, name));
        }
        return choices;
    }

    @Override public List<String> resolve(List<Choice> path) throws Exception {
        JSONObject payload = new JSONObject().put("cityid", path.get(1).id())
            .put("streerid", path.get(2).id()).put("house", path.get(3).name());
        JSONArray items = new JSONArray(request(CUSTOMS + "disconnectinforesult-cabinet.php", "disconn", payload.toString()));
        Set<String> groups = new LinkedHashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String group = item.optString("gp_qnum_1").trim() + "." + item.optString("gp_qnum_2").trim();
            if (PowerSchedule.group(group)) groups.add(group);
        }
        return new ArrayList<>(groups);
    }

    private static String request(String url, String parameter, String payload) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(12_000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (parameter != null) {
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                connection.setDoOutput(true);
                byte[] body = (parameter + "=" + URLEncoder.encode(payload, "UTF-8")).getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream stream = connection.getOutputStream()) { stream.write(body); }
            }
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Полтаваобленерго · HTTP " + status);
            try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream result = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = stream.read(buffer)) != -1) {
                    if (result.size() + length > 2_000_000) throw new IOException("Завелика відповідь");
                    result.write(buffer, 0, length);
                }
                return result.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }
}


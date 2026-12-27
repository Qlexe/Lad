package app.lad.android;

import java.util.*;
import org.json.*;

final class ScheduleLinks {
    record Source(String list, String id, JSONObject data) {
        boolean habit() { return list == null; }
        String title() { return data.optString(habit() ? "name" : "title"); }
        String key() { return new JSONArray().put(list == null ? "habit" : "task").put(list).put(id).toString(); }
    }

    private final Map<String, Source> refs = new HashMap<>();
    private final Map<String, Source> sources = new LinkedHashMap<>();
    Collection<Source> sources() { return sources.values(); }
    private Map<String, Optional<Source>> sourcesByTitle;

    String add(String list, JSONObject data) {
        Source source = new Source(list, data.optString("id"), data);
        if (source.id().isBlank()) return "";
        String ref = (source.habit() ? "H" : "T") + (refs.size() + 1);
        refs.put(ref, source);
        sources.put(source.key(), source);
        sourcesByTitle = null;
        return ref;
    }

    private static String normalized(String title) {
        String text = title.toLowerCase(Locale.ROOT).strip();
        // Older plans often move the quantity to parentheses after the activity.
        var quantity = java.util.regex.Pattern.compile("\\b(\\d+(?:[.,]\\d+)?)\\s*(?:л|літр(?:и|ів|а)?)\\b").matcher(text);
        if (quantity.find()) {
            String liters = quantity.group(1).replace(',', '.');
            text = quantity.replaceFirst(" ").replaceAll("\\bщодня\\b", " ")
                .replaceAll("\\bводу\\b", "води") + " " + liters + " л";
        }
        return text
            .replaceAll("\\s+о\\s+\\d{1,2}(:\\d{2}|\\s+годині)?$", "")
            .replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private Source match(String title) {
        String name = normalized(title);
        if (name.isEmpty()) return null;
        if (sourcesByTitle == null) {
            sourcesByTitle = new HashMap<>();
            for (Source source : sources.values()) {
                sourcesByTitle.merge(normalized(source.title()), Optional.of(source),
                    (first, second) -> Optional.empty());
            }
        }
        return sourcesByTitle.getOrDefault(name, Optional.empty()).orElse(null);
    }

    Source resolve(JSONObject item) {
        return item.has("origin") ? sources.get(item.optString("origin")) : match(item.optString("title"));
    }

    void bind(JSONArray plan) {
        for (int i = 0; i < plan.length(); i++) {
            JSONObject item = plan.optJSONObject(i);
            if (item == null) continue;
            Source source = refs.get(item.optString("ref"));
            if (source == null) source = match(item.optString("title"));
            item.remove("ref");
            item.remove("done");
            LadData.put(item, "origin", source == null ? "new" : source.key());
        }
    }
}


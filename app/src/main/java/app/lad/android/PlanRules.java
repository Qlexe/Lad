package app.lad.android;

import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import app.lad.android.LadSchedule.Block;

/** Only the requested interval may be replaced. Protected items come from storage, never the model. */
final class PlanRules {
    record Span(int start, int end) {
        boolean overlaps(int from, int until) { return from < end && start < until; }
        @Override public String toString() { return PowerSchedule.clock(start) + "–" + PowerSchedule.clock(end); }
    }

    final int from, until;
    final List<Span> occupied = new ArrayList<>();
    final JSONArray fixed = new JSONArray();
    final List<Block> flexible = new ArrayList<>();

    /** Half-open gaps. The input may overlap, arrive unsorted or cross a day boundary. */
    static List<Span> gaps(int from, int until, Collection<Span> occupied) {
        List<Span> busy = new ArrayList<>(occupied);
        busy.sort(Comparator.comparingInt(Span::start));
        List<Span> free = new ArrayList<>();
        int cursor = from;
        for (Span span : busy) {
            if (span.start >= until || cursor >= until) break;
            if (span.end <= cursor || span.start >= span.end) continue;
            if (span.start > cursor) free.add(new Span(cursor, span.start));
            cursor = Math.max(cursor, span.end);
        }
        if (cursor < until) free.add(new Span(cursor, until));
        return free;
    }

    PlanRules(JSONArray plan, int from, int until, List<Span> reservations) {
        this.from = from;
        this.until = until;
        occupied.addAll(reservations);
        for (Block b : LadSchedule.blocks(plan.toString())) {
            if (b.pinned || b.done || b.from() < from || b.until() > until) {
                fixed.put(plan.optJSONObject(b.index));
                occupied.add(new Span(b.from(), b.until()));
            } else flexible.add(b);
        }
    }

    static JSONObject item(String id, int start, int end, String title, boolean power,
                           boolean pinned, boolean done, boolean ai) {
        JSONObject obj = new JSONObject();
        LadData.put(obj, "id", id);
        LadData.put(obj, "start", PowerSchedule.clock(start));
        LadData.put(obj, "end", PowerSchedule.clock(end));
        LadData.put(obj, "title", title);
        LadData.put(obj, "needsPower", power);
        LadData.put(obj, "pinned", pinned);
        LadData.put(obj, "done", done);
        LadData.put(obj, "ai", ai);
        return obj;
    }

    static void copyOrigin(JSONObject original, JSONObject replacement) {
        if (original.has("origin")) LadData.put(replacement, "origin", original.optString("origin"));
        if (original.optBoolean("customTitle")) LadData.put(replacement, "customTitle", true);
    }

    JSONArray merge(String answer, PowerSchedule.Day power) {
        JSONArray proposedItems = LadSchedule.planArray(answer);
        List<Block> proposed = LadSchedule.blocks(answer);
        if (proposed.isEmpty() || proposed.size() != proposedItems.length())
            throw new IllegalArgumentException("ШІ не повернув коректний розклад.");
        JSONArray result = new JSONArray();
        for (int i = 0; i < fixed.length(); i++) result.put(fixed.optJSONObject(i));
        List<Block> unused = new ArrayList<>(flexible);
        int previous = from;
        for (Block b : proposed) {
            if (b.from() < previous || b.until() > until ||
                occupied.stream().anyMatch(s -> s.overlaps(b.from(), b.until())))
                throw new IllegalArgumentException("ШІ запропонував зайнятий час або вийшов за межі періоду.");
            previous = b.until();
            JSONObject proposal = proposedItems.optJSONObject(b.index);
            String origin = proposal.optString("origin", "new");
            Block match = unused.stream().filter(old -> old.title.equalsIgnoreCase(b.title)
                || (!"new".equals(origin) && origin.equals(old.origin))).findFirst().orElse(null);
            boolean needs = b.needsPower || (match != null && match.needsPower);
            if (power != null && needs && power.conflict(b.from(), b.until()) != null)
                throw new IllegalArgumentException("ШІ запропонував час із відключенням. Спробуй інший варіант.");
            unused.remove(match);
            JSONObject replacement = item(match == null ? UUID.randomUUID().toString() : match.id,
                b.from(), b.until(), b.title, needs, false, false, match == null || match.ai);
            copyOrigin(proposal, replacement);
            if (match != null) {
                if (!"new".equals(match.origin)) LadData.put(replacement, "origin", match.origin);
                if (match.customTitle) {
                    LadData.put(replacement, "customTitle", true);
                    LadData.put(replacement, "title", match.title);
                }
            }
            result.put(replacement);
        }
        return result;
    }

    /** Move only conflicting tasks, without changing their duration or removing any tasks. */
    static JSONArray adapt(JSONArray plan, int from, int until, List<Span> reservations, PowerSchedule.Day power) {
        List<Block> blocks = LadSchedule.blocks(plan.toString());
        JSONArray result = new JSONArray();
        List<Span> busy = new ArrayList<>(reservations);
        for (Block b : blocks) busy.add(new Span(b.from(), b.until()));
        boolean moved = false;
        for (Block b : blocks) {
            int length = b.until() - b.from();
            int best = -1;
            if (power != null && b.needsPower && !b.done && !b.pinned && b.from() >= from
                    && power.conflict(b.from(), b.until()) != null) {
                busy.remove(new Span(b.from(), b.until()));
                for (int t = from; t + length <= until; t++) {
                    if (best >= 0 && Math.abs(t - b.from()) >= Math.abs(best - b.from())) continue;
                    int start = t;
                    if (busy.stream().anyMatch(s -> s.overlaps(start, start + length))) continue;
                    if (power.conflict(t, t + length) == null) best = t;
                }
                busy.add(best < 0 ? new Span(b.from(), b.until()) : new Span(best, best + length));
            }
            if (best < 0) result.put(plan.optJSONObject(b.index));
            else {
                moved = true;
                JSONObject replacement = item(b.id, best, best + length, b.title, true, false, false, b.ai);
                copyOrigin(plan.optJSONObject(b.index), replacement);
                result.put(replacement);
            }
        }
        return moved ? result : null;
    }
}

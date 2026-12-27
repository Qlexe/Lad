package app.lad.android;

import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import app.lad.android.PlanRules.Span;
import app.lad.android.FocusRank.Item;
import app.lad.android.LadSchedule.Block;

/** A local proposal. All inputs are snapshots, and no writes happen here. */
final class AdaptivePlan {
    static final String[] BUFFERS = {"Без запасу", "5 хв", "10 хв", "15 хв", "30 хв"};
    static final int[] LENGTHS = {5, 10, 15, 30, 60};
    static int buffer(int index) { return index > 0 && index < BUFFERS.length ? LENGTHS[index - 1] : 0; }

    record Undo(String date, String before, String after) {
        String encode() {
            return new JSONArray().put(date).put(before == null ? JSONObject.NULL : before).put(after).toString();
        }
        static Undo parse(String raw) {
            if (raw == null) return null;
            try {
                JSONArray array = new JSONArray(raw);
                return new Undo(array.getString(0), array.isNull(1) ? null : array.getString(1), array.getString(2));
            } catch (JSONException invalid) { return null; }
        }
        boolean matches(String day, String current) { return date.equals(day) && after.equals(current); }
    }

    record Job(Item item, String title, Block original) {}
    record Move(String title, String before, Span after) {}
    record Preview(String content, List<Move> moves, List<String> skipped, int fixed) {}
    record Window(Span free, Item item) {}

    private final FocusRank.Context context;
    private final FocusRank.Weather weather;
    private final DayBalance balance;
    private final int from, until;
    private final List<Span> fixed = new ArrayList<>();
    private final List<Job> jobs = new ArrayList<>();
    private final JSONArray plan;
    private final Map<String,Item> available = new LinkedHashMap<>();
    private final List<Span> occupied = new ArrayList<>();
    private final int rest;

    AdaptivePlan(FocusDay day) {
        this(day.context, day.weather, day.balance, day.start, day.end, LadSchedule.planArray(day.rawPlan));
        for (var meeting : day.meetings) {
            // Preparation and travel already belong to the meeting. Add recovery time after it.
            fixed.add(new Span(meeting.start(), meeting.end() + rest));
        }
        for (var slot : day.slots) {
            if (day.timed.contains(slot.key())) fixed.add(reserve(slot.start(), slot.end()));
        }
        occupied.addAll(fixed);
        Set<String> linked = new HashSet<>(day.timed);
        for (Block block : LadSchedule.blocks(day.rawPlan)) {
            String key = day.blockKeys.get(block.index);
            Item item = key == null ? null : day.items.get(key);
            if (key != null) linked.add(key);
            Span time = reserve(block.from(), block.until());
            occupied.add(time);
            if (item == null || block.done || block.pinned || day.timed.contains(key) || key.equals(day.active)
                    || item.blocked() || item.later() > context.now()
                    || (block.from() <= context.minute() && context.minute() < block.until())) {
                fixed.add(time);
                continue;
            }
            String title = block.customTitle ? block.title : day.work.get(key).title();
            jobs.add(new Job(new Item(key, item.due(), item.priority(), block.until() - block.from(),
                block.needsPower || item.needsPower(), false, false, 0, item.keyTask()), title, block));
        }

        Set<String> upcoming = new HashSet<>();
        for (var s : day.slots) if (s.end() > context.minute()) upcoming.add(s.key());
        for (Item item : day.items.values()) {
            if (item.done() || item.blocked() || item.key().equals(day.active) || item.later() > context.now()) continue;
            if (!item.keyTask() && item.due() != null && item.due().isAfter(context.date())) continue;
            if (!upcoming.contains(item.key()) && !day.timed.contains(item.key())) available.put(item.key(), item);
            if (linked.contains(item.key()) || (item.due() == null && !item.keyTask())) continue;
            if (balance.light() && !item.keyTask() && item.priority() < 2 && item.minutes() > 30) continue;
            jobs.add(new Job(item, day.work.get(item.key()).title(), null));
        }
    }

    AdaptivePlan(FocusRank.Context context, FocusRank.Weather weather, DayBalance balance,
                 int start, int end, JSONArray plan) {
        this.context = context;
        this.weather = weather;
        this.balance = balance;
        this.plan = plan;
        from = Math.max(start, context.minute());
        until = Math.min(1439, end);
        rest = balance.rest();
    }

    private Span reserve(int a, int b) { return new Span(a - rest, b + rest); }

    private int score(Item item) {
        return FocusRank.priority(item, context.date(), balance, true);
    }

    private int risk(Item item, int start) {
        int end = start + item.minutes();
        var power = context.power();
        if (item.needsPower() && power != null && power.date().equals(context.date())) {
            for (int i = start / 30; i * 30 < end; i++) {
                if (power.at(i) == PowerSchedule.Status.OUTAGE || power.at(i) == PowerSchedule.Status.POSSIBLE_OUTAGE)
                    return 10;
            }
        }
        return weather.risk(item.key(), start, end);
    }

    List<Window> windows(int limit) {
        return windows(limit, occupied, available.values());
    }

    List<Window> windows(int limit, List<Span> busy, Collection<Item> candidates) {
        List<Window> result = new ArrayList<>();
        for (Span gap : PlanRules.gaps(from, until, busy)) {
            int budget = limit == 0 ? gap.end() - gap.start() : limit;
            if (budget < 5 || gap.end() - gap.start() < budget) continue;
            Item best = null;
            int high = Integer.MIN_VALUE;
            for (Item item : candidates) {
                if (item.minutes() < 1 || item.minutes() > budget || item.done() || item.blocked()
                        || item.later() > context.now()) continue;
                int risk = risk(item, gap.start());
                if (risk >= 7) continue;
                int weight = score(item) + 10 * item.minutes() / budget - (risk >= 5 ? 20 : 0);
                if (weight > high) {
                    best = item;
                    high = weight;
                }
            }
            result.add(new Window(gap, best));
        }
        return result;
    }

    private Span place(Item item, List<Span> busy) {
        if (item.minutes() < 1 || item.minutes() > until - from) return null;
        Span fallback = null;
        for (Span gap : PlanRules.gaps(from + 1, until, busy)) {
            for (int minute = gap.start(); minute + item.minutes() <= gap.end();) {
                int risk = risk(item, minute);
                if (risk < 5) return new Span(minute, minute + item.minutes());
                if (risk < 7 && fallback == null) fallback = new Span(minute, minute + item.minutes());
                // Cached weather is hourly, and the power schedule changes on the half hour.
                minute += 30 - minute % 30;
            }
        }
        return fallback;
    }

    Preview preview() { return preview(jobs, fixed); }

    Preview preview(List<Job> input, List<Span> reservations) {
        List<Job> sorted = new ArrayList<>(input);
        sorted.sort(Comparator.comparingInt((Job job) -> score(job.item()) + (job.original() == null ? 0 : 12)).reversed());
        Map<Job, Span> placed = new LinkedHashMap<>();
        Set<Job> frozen = new HashSet<>();
        List<String> skipped = new ArrayList<>();

        // Keep unplaceable originals in place. If that would collide with a move, reserve
        // their old slots and retry. Bound retries on unusually crowded days.
        for (int pass = 0; ; pass++) {
            placed.clear();
            skipped.clear();
            List<Span> busy = new ArrayList<>(reservations);
            for (Job job : sorted) {
                Block b = job.original();
                if (b != null && pass >= 5) frozen.add(job);
                if (frozen.contains(job)) busy.add(reserve(b.from(), b.until()));
            }
            boolean retry = false;
            for (Job job : sorted) {
                Block b = job.original();
                if (frozen.contains(job)) { skipped.add(job.title()); continue; }
                Span slot = place(job.item(), busy);
                if (slot == null) {
                    skipped.add(job.title());
                    if (b != null && b.until() + rest > from) {
                        frozen.add(job);
                        retry = true;
                    }
                    continue;
                }
                placed.put(job, slot);
                busy.add(reserve(slot.start(), slot.end()));
            }
            if (!retry) break;
        }
        JSONArray candidate = LadSchedule.planArray(plan.toString());
        List<Move> changes = new ArrayList<>();
        for (var pair : placed.entrySet()) {
            Job job = pair.getKey();
            Block b = job.original();
            Span slot = pair.getValue();
            if (b != null && slot.start() == b.from() && slot.end() == b.until()) continue;
            if (b == null) {
                String seed = context.date() + "/" + job.item().key();
                String id = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
                JSONObject added = PlanRules.item(id, slot.start(), slot.end(), job.title(),
                    job.item().needsPower(), false, false, false);
                LadData.put(added, "origin", job.item().key());
                candidate.put(added);
            } else {
                JSONObject copy = candidate.optJSONObject(b.index);
                LadData.put(copy, "id", b.id);
                LadData.put(copy, "start", PowerSchedule.clock(slot.start()));
                LadData.put(copy, "end", PowerSchedule.clock(slot.end()));
            }
            changes.add(new Move(job.title(), b == null ? "Без часу" : b.range(), slot));
        }
        changes.sort(Comparator.comparingInt(move -> move.after.start()));
        return new Preview(candidate.toString(), changes, skipped, reservations.size());
    }
}

package app.lad.android;

import app.lad.android.weather.Forecast;
import org.json.*;
import java.time.*;
import java.util.*;

/** Adapter from existing task, habit, plan and calendar data to the local ranker. */
final class FocusDay {
    record Work(ScheduleLinks.Source source, LadSchedule.Block block) {
        boolean habit() { return source != null && source.habit(); }
        boolean task() { return source != null && !source.habit(); }
        String key() { return source != null ? source.key() : blockKey(block.id); }
        String title() { return source != null ? source.title() : block.title; }
        String notes() { return source == null ? block.range() : source.data().optString(habit() ? "note" : "notes"); }
        String type() { return source == null ? "Розклад" : habit() ? "Звичка" : "Завдання"; }
        FocusStore.Mark mark(LocalDate date) {
            boolean done = source == null ? block.done : habit() ? HabitPlan.done(source.data(), date)
                : "completed".equals(source.data().optString("status"));
            return new FocusStore.Mark(key(), title(), done);
        }
    }

    static String blockKey(String id) { return new JSONArray().put("block").put(id).toString(); }

    static Work find(MainActivity app, LocalDate day, String key) {
        try {
            JSONArray ref = new JSONArray(key);
            if ("block".equals(ref.optString(0))) {
                for (var block : LadSchedule.blocks(LadDatabase.get(app).dayPlan(day.toString()))) {
                    if (block.id.equals(ref.optString(1)) && "new".equals(block.origin)) return new Work(null, block);
                }
                return null;
            }
            String list = "habit".equals(ref.optString(0)) ? null : ref.optString(1);
            JSONArray items = list == null ? app.habitsUi.all() : app.tasks.get(list);
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null && ref.optString(2).equals(item.optString("id")) && !item.optBoolean("deleted")
                        && !item.optBoolean("archived")) return new Work(new ScheduleLinks.Source(list, ref.optString(2), item), null);
            }
        } catch (JSONException ignored) {}
        return null;
    }

    final LocalDate date = LocalDate.now();
    final Map<String,Work> work = new LinkedHashMap<>();
    final Set<String> done = new HashSet<>(), unavailable = new HashSet<>(), minimum = new HashSet<>();
    final List<FocusRank.Slot> slots = new ArrayList<>();
    final Map<String,FocusRank.Item> items = new LinkedHashMap<>();
    final Map<String, String> weatherKeys = new HashMap<>();
    final Map<String, Integer> lengths = new HashMap<>();
    final Set<String> powered = new HashSet<>();
    final Set<String> timed = new HashSet<>();
    final Map<Integer, String> blockKeys = new HashMap<>();
    final List<PlanRules.Span> meetings = new ArrayList<>();
    final DayBalance balance;
    final int preparation, travel, start, end;
    final String active;
    String rawPlan;
    FocusRank.Context context;
    FocusRank.Weather weather;
    private final ScheduleLinks links;
    private final Forecast forecast;
    private final List<JSONObject> events;
    private final FocusStore store;
    private final MainActivity app;
    List<FocusRank.Pick> now, suggested;

    // Collect mutable state on the main thread. No network requests or changes to originals.
    FocusDay(MainActivity app, FocusStore store) {
        this.app = app;
        this.store = store;
        boolean enabled = app.prefs().getBoolean(FocusStore.ADAPTIVE, true);
        balance = enabled ? store.balance(date) : DayBalance.NONE;
        preparation = enabled ? AdaptivePlan.buffer(app.prefs().getInt("dayPrep", 1)) : 0;
        travel = enabled ? AdaptivePlan.buffer(app.prefs().getInt("dayTravel", 3)) : 0;
        start = LadSchedule.dayMinute(app, true);
        end = LadSchedule.dayMinute(app, false);
        active = app.prefs().getString(FocusStore.ACTIVE, "");
        links = LadSchedule.linksForDay(app, date);
        forecast = app.forecast;
        events = app.focusEvents();
        for (var mark : store.read(date).items()) minimum.add(mark.key());
        for (var source : links.sources()) {
            Work entry = new Work(source, null);
            String key = source.key();
            JSONObject data = source.data();
            work.put(key, entry);
            if (entry.mark(date).done()) done.add(key);
            if (source.habit()) {
                if (HabitPlan.skipped(data, date) || !HabitPlan.scheduled(data, date)) unavailable.add(key);
                int minutes = data.optInt("mode") == 2 ? Math.max(1, (int)Math.ceil(
                    data.optDouble("target", 15) - HabitPlan.recordedValue(data, date))) : 10;
                lengths.put(key, minutes);
            } else if (app.taskDone(source.list(), data) != done.contains(key)) unavailable.add(key);
        }
    }

    private void calendar() {
        ZoneId zone = ZoneId.systemDefault();
        for (JSONObject event : events) {
            if (event == null || "cancelled".equals(event.optString("status"))
                    || "transparent".equals(event.optString("transparency"))) continue;
            var span = LadCalendarMove.slot(event, zone);
            if (span == null || span.allDay()) continue;
            var start = span.start().withZoneSameInstant(zone);
            var end = span.end().withZoneSameInstant(zone);
            if (start.toLocalDate().isAfter(date) || end.toLocalDate().isBefore(date)) continue;
            int from = start.toLocalDate().isBefore(date) ? 0 : start.toLocalTime().toSecondOfDay() / 60;
            int until = end.toLocalDate().isAfter(date) ? 1440 : (end.toLocalTime().toSecondOfDay() + 59) / 60;
            if (until <= from) continue;
            String location = event.optString("location").trim();
            int route = location.isEmpty() || location.startsWith("http") ? 0 : travel;
            PlanRules.Span busy = new PlanRules.Span(Math.max(0, from - preparation - route), Math.min(1440, until + route));
            meetings.add(busy);
            slots.add(new FocusRank.Slot("", busy.start(), busy.end()));
        }
    }

    private void schedule() {
        for (Work entry : work.values()) {
            if (!entry.task() || done.contains(entry.key()) || unavailable.contains(entry.key())) continue;
            var task = entry.source;
            PowerUi.TaskTime time = app.powerUi.taskTime(task.list(), task.id());
            if (time == null) {
                lengths.put(task.key(), app.powerUi.estimate(task.list(), task.id()));
                if (app.powerUi.requiresPower(task.list(), task.id())) powered.add(task.key());
                continue;
            }
            String key = task.key();
            lengths.put(key, time.duration());
            if (time.needsPower()) powered.add(key);
            if (date.equals(MainActivity.taskDay(task.data()))) {
                slots.add(new FocusRank.Slot(key, time.start(), time.start() + time.duration()));
                timed.add(key);
            }
        }
        String raw = rawPlan = LadDatabase.get(app).dayPlan(date.toString());
        JSONArray plan = LadSchedule.planArray(raw);
        for (var block : LadSchedule.blocks(raw)) {
            ScheduleLinks.Source source = links.resolve(plan.optJSONObject(block.index));
            if (source == null && !"new".equals(block.origin)) continue;
            Work entry = new Work(source, block);
            String key = entry.key();
            blockKeys.put(block.index, key);
            if (source == null) {
                work.put(key, entry);
                if (block.done) done.add(key);
            }
            if (done.contains(key) || timed.contains(key) || unavailable.contains(key)) continue;
            lengths.put(key, block.until() - block.from());
            if (block.needsPower) powered.add(key);
            weatherKeys.put(key, LadWeather.linkedKey(app, date, block.id, source));
            slots.add(new FocusRank.Slot(key, block.from(), block.until()));
        }
    }

    static boolean blocked(ScheduleLinks.Source source, Set<String> completed) {
        JSONArray dependencies = source.data().optJSONArray("dependsOn");
        for (int i = 0; dependencies != null && i < dependencies.length(); i++) {
            String id = dependencies.optString(i);
            if (!id.isBlank() && !completed.contains(new ScheduleLinks.Source(source.list(), id, null).key())) return true;
        }
        return false;
    }

    // Worker thread only. Resolve older title-based links, calendar spans and weather on demand.
    void rank() {
        calendar();
        schedule();
        for (Work entry : work.values()) {
            String key = entry.key();
            if (done.contains(key) || unavailable.contains(key) || entry.title().isBlank()) continue;
            var source = entry.source;
            LocalDate due = entry.task() ? MainActivity.taskDay(source.data()) : date;
            int priority = entry.task() ? app.taskPriority(source.list(), source.id())
                : entry.habit() ? source.data().optInt("priority") : 0;
            if (entry.task()) weatherKeys.putIfAbsent(key, LadWeather.task(source.list(), source.id()));
            items.put(key, new FocusRank.Item(key, due, priority, lengths.getOrDefault(key, 15), powered.contains(key),
                false, entry.task() && blocked(source, done), store.later(key), minimum.contains(key)));
        }
        long time = System.currentTimeMillis();
        context = new FocusRank.Context(date, LocalTime.now().toSecondOfDay() / 60, time, slots, app.powerUi.scheduleFor(date));
        Map<String, Forecast.Mode> modes = new HashMap<>();
        weather = (key, start, end) -> {
            if (forecast == null || forecast.stale(time / 1000)) return 0;
            Work entry = work.get(key);
            var mode = modes.computeIfAbsent(key, k -> LadWeather.mode(app, weatherKeys.getOrDefault(k, k), entry.title(), entry.notes()));
            return forecast.risk(mode, LadWeather.instant(date, start), LadWeather.instant(date, end));
        };
        now = FocusRank.rank(context, items.values(), weather, true, balance);
        suggested = FocusRank.rank(context, items.values(), weather, false, balance);
    }
}

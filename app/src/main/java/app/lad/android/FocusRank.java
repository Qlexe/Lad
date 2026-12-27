package app.lad.android;

import java.time.LocalDate;
import java.util.*;

/** Local scoring shared by the immediate suggestion and the day's shortlist. */
final class FocusRank {
    record Item(String key, LocalDate due, int priority, int minutes, boolean needsPower,
                boolean done, boolean blocked, long later, boolean keyTask) {}
    record Slot(String key, int start, int end) {} // Empty key reserves calendar time.
    record Context(LocalDate date, int minute, long now, List<Slot> slots, PowerSchedule.Day power) {}
    record Pick(String key, int score, String reason) {}
    interface Weather { int risk(String key, int start, int end); }

    static List<Pick> rank(Context day, Collection<Item> items, Weather weather, boolean immediate) {
        return rank(day, items, weather, immediate, DayBalance.NONE);
    }

    static int priority(Item item, LocalDate date, DayBalance balance, boolean includeMinimum) {
        int score = item.priority * 25 + balance.adjustment(item.minutes);
        if (includeMinimum && item.keyTask) score += 45;
        if (item.due != null && !item.due.isAfter(date)) score += item.due.isBefore(date) ? 50 : 30;
        return score;
    }

    static List<Pick> rank(Context day, Collection<Item> items, Weather weather, boolean immediate, DayBalance balance) {
        List<Pick> result = new ArrayList<>();
        Map<String, Slot> schedule = new HashMap<>();
        Set<String> active = new HashSet<>();
        int next = 1440;
        for (Slot slot : day.slots) {
            if (slot.end <= day.minute) continue;
            if (slot.start <= day.minute) active.add(slot.key);
            else next = Math.min(slot.start, next);
            schedule.merge(slot.key, slot, (a,b) -> a.start <= b.start ? a : b);
        }
        for (Item item : items) {
            if (item.done || item.blocked || item.later > day.now) continue;
            Slot slot = schedule.get(item.key);
            if (item.due != null && item.due.isAfter(day.date) && slot == null && !item.keyTask) continue;
            boolean current = active.contains(item.key);
            if (immediate && ((!active.isEmpty() && !current) || active.contains("")
                    || (slot != null && !current))) continue;
            int from = slot == null ? day.minute : Math.max(slot.start, day.minute);
            int until = slot == null ? from + item.minutes : slot.end;
            if (until <= from || (immediate && until > next)) continue;
            List<String> why = new ArrayList<>();
            int score = priority(item, day.date, balance, immediate);
            if (current) { score += 100; why.add("зараз за розкладом"); }
            if (immediate && item.keyTask) why.add("мінімум дня");
            if (balance.adjustment(item.minutes) > 0) why.add(balance.light() ? "легкий день" : "за самопочуттям");
            if (item.due != null && !item.due.isAfter(day.date)) {
                boolean late = item.due.isBefore(day.date);
                why.add(late ? "термін минув" : "на сьогодні");
            }
            if (item.priority == 2) why.add("високий пріоритет");
            if (item.needsPower && day.power != null && day.power.date().equals(day.date)) {
                boolean outage = false, possible = false;
                for (int i = from / 30; i * 30 < Math.min(until, 1440); i++) {
                    outage |= day.power.at(i) == PowerSchedule.Status.OUTAGE;
                    possible |= day.power.at(i) == PowerSchedule.Status.POSSIBLE_OUTAGE;
                }
                if (outage && immediate) continue;
                if (outage || possible) { score -= 50; why.add(outage ? "відключення" : "можливе відключення"); }
                else why.add("світло за графіком");
            }
            int risk = weather.risk(item.key, from, until);
            if (risk >= 9 && immediate) continue;
            if (risk >= 5) { score -= risk * 10; why.add("несприятлива погода"); }
            if (immediate) {
                int spare = next - until;
                score += spare < 10 ? 8 : 0;
                why.add((until - from) + " хв" + (next < 1440 ? " · наступна подія о " + PowerSchedule.clock(next) : " у вільний час"));
            }
            result.add(new Pick(item.key, score, String.join(" · ", why)));
        }
        result.sort(Comparator.comparingInt(Pick::score).reversed().thenComparing(Pick::key));
        return result;
    }
}

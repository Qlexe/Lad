package app.lad.android;

import java.time.*;
import java.util.*;

/** Half-open intervals in wall-clock milliseconds. Count at most one foreground app. */
final class UsageTimeline {
    enum Kind { ON, OFF, LOCK, UNLOCK, ENTER, EXIT, RESET }
    record Span(long start, long end) {}

    static final class Day {
        long screen, other, focus, entertainment;
        int switches;
        final Map<String,Long> apps = new HashMap<>();

        String frequency() {
            return screen < 60000 ? "" : String.format(Locale.forLanguageTag("uk"),
                " · %.1f за годину екрана", switches * 3600000.0 / screen);
        }

        void add(Day d) {
            screen += d.screen;
            switches += d.switches;
            other += d.other;
            focus += d.focus;
            entertainment += d.entertainment;
            d.apps.forEach((pkg,time) -> apps.merge(pkg, time, Long::sum));
        }
    }

    final Map<LocalDate,Day> days = new TreeMap<>();
    private final ZoneId zone;
    private final String self;
    private final List<Span> spans = new ArrayList<>();
    private int index;
    private long cursor;
    private boolean on, locked, known;
    private String active, previous;
    private LocalDate first;

    UsageTimeline(ZoneId zone, String self, List<Span> work) {
        this.zone = zone;
        this.self = self;
        work.stream().filter(s -> s.start < s.end).sorted(Comparator.comparingLong(Span::start)).forEach(s -> {
            int last = spans.size() - 1;
            if (last < 0 || spans.get(last).end < s.start) spans.add(s);
            else spans.set(last, new Span(spans.get(last).start, Math.max(spans.get(last).end, s.end)));
        });
    }

    void accept(long at, Kind kind, String pkg) {
        if (at < cursor) return;
        advance(at);
        switch (kind) {
            case ON, UNLOCK -> {
                if (!known) first = day(at);
                known = on = true;
                if (kind == Kind.UNLOCK) locked = false;
            }
            case OFF, LOCK, RESET -> {
                if (!known) first = day(at);
                known = true;
                on = false;
                if (kind != Kind.OFF) locked = kind == Kind.LOCK;
                active = previous = null;
            }
            case ENTER -> {
                if (pkg == null || pkg.isEmpty()) return;
                active = pkg;
                if (!on || locked) return;
                if (previous != null && !previous.equals(pkg)) get(day(at)).switches++;
                previous = pkg;
            }
            case EXIT -> { if (active != null && active.equals(pkg)) active = null; }
        }
    }

    private LocalDate day(long at) { return Instant.ofEpochMilli(at).atZone(zone).toLocalDate(); }
    private Day get(LocalDate date) { return days.computeIfAbsent(date, ignored -> new Day()); }

    // A query may begin midway through a day. Do not report the truncated day as complete.
    void finish(long end) {
        advance(end);
        if (first != null && first.isBefore(day(end))) days.remove(first);
    }

    private void advance(long at) {
        while (known && cursor < at) {
            LocalDate date = day(cursor);
            long until = Math.min(at, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
            Day d = get(date);
            if (on && !locked) {
                long length = until - cursor;
                d.screen += length;
                if (active != null) d.apps.merge(active, length, Long::sum);
            }
            while (index < spans.size() && spans.get(index).end <= cursor) index++;
            for (int i = index; i < spans.size() && spans.get(i).start < until; i++) {
                Span work = spans.get(i);
                long overlap = Math.min(work.end, until) - Math.max(work.start, cursor);
                d.focus += overlap;
                if (on && !locked && active != null && !self.equals(active)) d.other += overlap;
            }
            cursor = until;
        }
        cursor = at;
    }
}

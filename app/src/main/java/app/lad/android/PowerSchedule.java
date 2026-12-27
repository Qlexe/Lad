package app.lad.android;

import java.time.*;
import java.util.*;

final class PowerSchedule {
    static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");
    static final int SLOTS = 48;
    enum Status {
        AVAILABLE("За графіком зі світлом"), OUTAGE("Планове відключення"),
        POSSIBLE_OUTAGE("Можливе відключення"), UNKNOWN("Інформація недоступна");

        final String label;
        Status(String label) { this.label = label; }
    }
    record Range(int from, int until, Status status) {}
    record Day(LocalDate date, String group, String slots, long fetched, String sourceUpdate) {
        Day {
            if (slots.length() != SLOTS || !slots.matches("[012]{48}")) {
                throw new IllegalArgumentException("Неповний графік");
            }
        }
        Status at(int slot) {
            return slot < 0 || slot >= SLOTS ? Status.UNKNOWN : Status.values()[slots.charAt(slot) - '0'];
        }
        List<Range> ranges() {
            List<Range> result = new ArrayList<>();
            int from = 0;
            for (int until = 1; until <= SLOTS; until++) {
                if (at(from) != at(until)) {
                    result.add(new Range(from * 30, until * 30, at(from)));
                    from = until;
                }
            }
            return result;
        }
        int minutes(Status status) {
            return ranges().stream().filter(range -> range.status == status)
                .mapToInt(range -> range.until - range.from).sum();
        }
        Range conflict(int from, int until) {
            return ranges().stream().filter(range -> range.from < until && from < range.until
                && range.status != Status.AVAILABLE).findFirst().orElse(null);
        }
        List<Range> outagesDuring(int from, int until) {
            List<Range> result = new ArrayList<>();
            for (Range range : ranges()) {
                int start = Math.max(from, range.from());
                int end = Math.min(until, range.until());
                if (start < end && range.status() != Status.AVAILABLE) result.add(new Range(start, end, range.status()));
            }
            return result;
        }
        Range availableAfter(int minute, int duration) {
            return ranges().stream().filter(range -> range.status == Status.AVAILABLE
                && range.until - Math.max(minute, range.from) >= duration).findFirst().orElse(null);
        }
        ZonedDateTime time(int minute) {
            return date.atStartOfDay().plusMinutes(minute).atZone(KYIV);
        }
    }
    static List<Status> statusesDuring(Day day, int from, int until) {
        if (day == null || from < 0 || until > 1440 || from >= until) return List.of();
        Set<Status> statuses = new LinkedHashSet<>();
        for (int slot = from / 30; slot <= (until - 1) / 30; slot++) {
            statuses.add(day.at(slot));
        }
        return List.copyOf(statuses);
    }

    static LocalDate today() { return LocalDate.now(KYIV); }
    static String clock(int minute) { return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60); }
    static boolean group(String group) { return group.matches("[1-6]\\.[12]"); }
    private PowerSchedule() {}
}


package app.lad.android;

import android.app.TimePickerDialog;
import android.view.View;
import android.widget.LinearLayout;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

final class LadCalendarMove {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter API_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX",
        java.util.Locale.ROOT);
    private final MainActivity app;
    private final String calendar;
    private final JSONObject event;
    private final Slot original;

    LadCalendarMove(MainActivity app, String calendar, JSONObject event, Slot original) {
        this.app = app;
        this.calendar = calendar;
        this.event = event;
        this.original = original;
    }

    record Slot(ZonedDateTime start, ZonedDateTime end, boolean allDay) {
        Slot movedTo(LocalDate date, LocalTime time) {
            ZoneId zone = start.getZone();
            if (allDay) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate());
                return new Slot(date.atStartOfDay(zone), date.plusDays(days).atStartOfDay(zone), true);
            }
            ZonedDateTime moved = date.atTime(time).atZone(zone);
            return new Slot(moved, moved.plus(Duration.between(start, end)), false);
        }

        JSONObject patch() {
            if (allDay) return LadAssistant.object("start", LadAssistant.object("date", start.toLocalDate().toString()),
                "end", LadAssistant.object("date", end.toLocalDate().toString()));
            return LadAssistant.object("start", timePayload(start), "end", timePayload(end));
        }

        private static JSONObject timePayload(ZonedDateTime time) {
            return LadAssistant.object("dateTime", time.format(API_TIME), "timeZone", time.getZone().getId());
        }

        String display() {
            LocalDate last = allDay ? end.toLocalDate().minusDays(1) : end.toLocalDate();
            String first = start.toLocalDate().format(MainActivity.DAY);
            if (allDay) return first + (start.toLocalDate().equals(last) ? "" : " – " + last.format(MainActivity.DAY)) + " · Весь день";
            return first + " · " + start.format(CLOCK) + "–"
                + (start.toLocalDate().equals(last) ? "" : last.format(MainActivity.DAY) + " · ") + end.format(CLOCK);
        }
    }

    static Slot slot(JSONObject event, ZoneId calendarZone) {
        JSONObject start = event.optJSONObject("start");
        JSONObject end = event.optJSONObject("end");
        if (start == null || end == null) return null;
        boolean allDay = start.has("date") && end.has("date");
        try {
            ZoneId zone = allDay ? calendarZone : ZoneId.of(start.optString("timeZone", calendarZone.getId()));
            ZonedDateTime from = allDay ? LocalDate.parse(start.optString("date")).atStartOfDay(zone)
                : ZonedDateTime.parse(start.optString("dateTime")).withZoneSameInstant(zone);
            ZonedDateTime until = allDay ? LocalDate.parse(end.optString("date")).atStartOfDay(zone)
                : ZonedDateTime.parse(end.optString("dateTime")).withZoneSameInstant(zone);
            return until.isAfter(from) ? new Slot(from, until, allDay) : null;
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    static boolean editable(JSONObject event, String accessRole) {
        JSONObject organizer = event.optJSONObject("organizer");
        var recurrence = event.optJSONArray("recurrence");
        return ("owner".equals(accessRole) || "writer".equals(accessRole))
            && !event.optString("id").isEmpty() && !event.optBoolean("locked")
            && !"cancelled".equals(event.optString("status"))
            && "default".equals(event.optString("eventType", "default"))
            && event.optString("recurringEventId").isEmpty() && !event.has("originalStartTime")
            && (recurrence == null || recurrence.length() == 0)
            && ((organizer != null && organizer.optBoolean("self")) || event.optBoolean("guestsCanModify"));
    }

    void show() {
        LinearLayout choices = app.column();
        LadForm form = new LadForm(app, "Перенести подію", choices);
        form.primary.setVisibility(View.GONE);
        choices.addView(app.action("На завтра", () -> {
            form.dismiss();
            LocalDate tomorrow = LocalDate.now(original.start().getZone()).plusDays(1);
            preview(original.movedTo(tomorrow, original.start().toLocalTime()));
        }));
        choices.addView(app.action(original.allDay() ? "Обрати дату" : "Обрати дату й час", () -> {
            form.dismiss();
            chooseSlot();
        }));
        form.show();
    }

    void previewAt(ZonedDateTime start) {
        ZonedDateTime target = start.withZoneSameInstant(original.start().getZone());
        preview(new Slot(target, target.plus(Duration.between(original.start(), original.end())), false));
    }

    private void chooseSlot() {
        LinearLayout body = app.column();
        LocalDate[] date = {original.start().toLocalDate()};
        LocalTime[] time = {original.start().toLocalTime()};
        var day = app.action(date[0].format(MainActivity.DAY), () -> {});
        day.setOnClickListener(view -> app.pickDate(date[0], selected -> {
            date[0] = selected;
            day.setText(selected.format(MainActivity.DAY));
        }));
        body.addView(day);
        if (!original.allDay()) {
            var start = app.action("Початок · " + time[0].format(CLOCK), () -> {});
            start.setOnClickListener(view -> new TimePickerDialog(app, (picker, hours, minutes) -> {
                time[0] = LocalTime.of(hours, minutes);
                start.setText("Початок · " + time[0].format(CLOCK));
            }, time[0].getHour(), time[0].getMinute(), true).show());
            body.addView(start);
        }
        LadForm form = new LadForm(app, "Новий час події", body);
        form.primary.setText("Переглянути");
        form.primary.setOnClickListener(view -> {
            form.dismiss();
            preview(original.movedTo(date[0], time[0]));
        });
        form.show();
    }

    private void preview(Slot target) {
        LinearLayout body = app.column();
        body.addView(app.label(event.optString("summary", "Подія"), 16, app.INK, true));
        app.space(body, 8);
        body.addView(app.label(target.display(), 16, app.ON_SOFT, true));
        if (!target.start().getZone().equals(ZoneId.systemDefault())) {
            body.addView(app.label(target.start().getZone().getId(), 13, app.MUTED, false));
        }
        app.space(body, 12);
        var status = app.label("", 14, app.MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        LadForm form = new LadForm(app, "Підтвердити перенесення", body);
        form.primary.setText("Перенести");
        form.primary.setEnabled(false);
        boolean[] open = {true};
        form.onDismiss(() -> open[0] = false);
        form.show();
        if (original.equals(target)) {
            status.setText("Подія вже запланована на цей час.");
            return;
        }
        status.setText("Перевіряємо накладки…");
        app.runCalendarMove(api -> {
            JSONObject current = api.calendarEvent(calendar, event.optString("id"));
            String version = current.optString("etag");
            if (version.isEmpty() || !version.equals(event.optString("etag"))) {
                throw new IllegalStateException("Подію змінено. Онови календар і відкрий її знову.");
            }
            return new Check(version, checkConflicts(api, target), hasGuests(current));
        }, check -> {
            if (open[0]) enableConfirmation(form, status, open, target, check);
        }, failure -> {
            if (open[0]) status.setText(failure);
        });
    }

    private void enableConfirmation(LadForm form, android.widget.TextView status, boolean[] open,
                                    Slot target, Check check) {
        int count = check.conflicts().size();
        status.setText((count == 0 ? "У цьому календарі накладок не знайдено."
            : "Попередження: накладки з іншими подіями (" + count + ").")
            + (check.hasGuests() ? "\nЗапрошені гості отримають оновлення." : ""));
        status.setTextColor(count == 0 ? app.MUTED : app.INK);
        form.primary.setEnabled(true);
        form.primary.setOnClickListener(view -> {
            form.primary.setEnabled(false);
            form.secondary.setEnabled(false);
            status.setText("Зберігаємо перенесення…");
            app.runCalendarMove(api -> {
                Set<String> conflicts = checkConflicts(api, target);
                if (!check.conflicts().containsAll(conflicts)) {
                    return new SaveResult(null, new Check(check.etag(), conflicts, check.hasGuests()));
                }
                JSONObject moved = api.rescheduleCalendarEvent(calendar, event.optString("id"), target.patch(), check.etag());
                return new SaveResult(moved, null);
            }, result -> {
                if (result.event() != null) {
                    if (open[0]) form.dismiss();
                    app.calendarMoveSaved(calendar, result.event());
                } else if (open[0]) {
                    form.secondary.setEnabled(true);
                    enableConfirmation(form, status, open, target, result.check());
                }
            }, failure -> {
                if (open[0]) {
                    status.setText(failure);
                    form.secondary.setEnabled(true);
                } else app.toast(failure);
            });
        });
    }

    private Set<String> checkConflicts(GoogleApi api, Slot target) throws Exception {
        return conflicts(api.calendarEvents(calendar, target.start().format(API_TIME),
            target.end().format(API_TIME)), event.optString("id"));
    }

    static Set<String> conflicts(JSONArray events, String ownId) {
        Set<String> found = new HashSet<>();
        for (int i = 0; i < events.length(); i++) {
            JSONObject candidate = events.optJSONObject(i);
            if (candidate == null || "cancelled".equals(candidate.optString("status"))
                || "transparent".equals(candidate.optString("transparency"))) continue;
            String id = candidate.optString("id");
            if (!id.isEmpty() && !id.equals(ownId)) found.add(id);
        }
        return found;
    }

    private static boolean hasGuests(JSONObject event) {
        JSONArray attendees = event.optJSONArray("attendees");
        for (int i = 0; attendees != null && i < attendees.length(); i++) {
            JSONObject attendee = attendees.optJSONObject(i);
            if (attendee != null && !attendee.optBoolean("self") && !attendee.optBoolean("organizer")) return true;
        }
        return false;
    }

    private record Check(String etag, Set<String> conflicts, boolean hasGuests) {}
    private record SaveResult(JSONObject event, Check check) {}
}

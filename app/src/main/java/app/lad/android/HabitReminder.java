package app.lad.android;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class HabitReminder extends BroadcastReceiver {
    private static final AppExecutors.Serial SCHEDULER = new AppExecutors.Serial(AppExecutors.IO);
    private static final AtomicInteger SCHEDULE_GEN = new AtomicInteger();
    static final int LIMIT = 20;
    static final String SNOOZE_MINUTES = "habitSnoozeMinutes";
    static final String INCLUDE_COMPLETED = "habitNotifyCompleted";
    static final String DAILY_PROGRAM = "habitDailyProgram";
    static final String JOURNAL_PROMPT = "habitJournalPrompt";

    private static final String FIRE = "app.lad.android.HABIT_REMINDER";
    private static final String SNOOZE = "app.lad.android.HABIT_SNOOZE";
    private static final String REPEAT = "app.lad.android.HABIT_REPEAT_NOTICE";
    private static final String CHANNEL = "lad-habits";
    private static final String ALARM_CHANNEL = "lad-habits-alarm";
    private static final String DAILY_CHANNEL = "lad-daily";

    record Rule(String id, int minute, int kind, int days, int advance) {
        Rule withId() {
            return new Rule(UUID.randomUUID().toString(), minute, kind, days, advance);
        }

        JSONObject json() {
            JSONObject item = new JSONObject();
            LadData.put(item, "id", id);
            LadData.put(item, "minute", minute);
            LadData.put(item, "kind", kind);
            LadData.put(item, "days", days);
            LadData.put(item, "advance", advance);
            return item;
        }
    }

    static List<Rule> rules(JSONObject habit) {
        ArrayList<Rule> result = new ArrayList<>();
        JSONArray items = habit.optJSONArray("reminders");
        if (items == null) {
            int minute = habit.optInt("reminder", -1);
            if (minute >= 0 && minute < 1440) result.add(new Rule("legacy", minute, 1, 127, 0));
            return result;
        }
        for (int i = 0; i < items.length() && result.size() < LIMIT; i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            int minute = item.optInt("minute", -1);
            int kind = item.optInt("kind", 1);
            int days = item.optInt("days", 127);
            int advance = item.optInt("advance");
            String id = item.optString("id");
            if (id.isEmpty() || minute < 0 || minute >= 1440 || kind < 0 || kind > 2
                || days < 1 || days > 127 || advance < 0 || advance > 30) continue;
            result.add(new Rule(id, minute, kind, days, advance));
        }
        return result;
    }

    static void scheduleAsync(Context context) {
        Context app = context.getApplicationContext();
        int ticket = SCHEDULE_GEN.incrementAndGet();
        SCHEDULER.execute(() -> {
            if (ticket != SCHEDULE_GEN.get()) return;
            try {
                schedule(app, new LadData(app).read());
            } catch (RuntimeException error) {
                android.util.Log.w("LadReminder", "scheduleAsync failed: " + error);
            }
        });
    }

    static void schedule(Context context, JSONObject data) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        Intent intent = new Intent(context, HabitReminder.class).setAction(FIRE);
        PendingIntent previous = PendingIntent.getBroadcast(context, 81, intent,
            PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (previous != null) alarms.cancel(previous);
        ZonedDateTime now = ZonedDateTime.now();
        SharedPreferences prefs = new LadData(context).local;
        boolean includeCompleted = prefs.getBoolean(INCLUDE_COMPLETED, false);
        long next = Math.min(nextDaily(prefs, DAILY_PROGRAM, now), nextDaily(prefs, JOURNAL_PROMPT, now));
        JSONArray habits = data.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit.optBoolean("archived")) continue;
            for (Rule rule : rules(habit)) if (rule.kind > 0) {
                next = Math.min(next, nextHabit(habit, rule, now, includeCompleted));
            }
        }
        if (next == Long.MAX_VALUE) return;
        PendingIntent signal = PendingIntent.getBroadcast(context, 81, intent.putExtra("when", next),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(alarms, next, signal);
    }

    private static long nextHabit(JSONObject habit, Rule rule, ZonedDateTime now, boolean includeCompleted) {
        LocalDate start = LocalDate.parse(habit.optString("start")).minusDays(rule.advance);
        LocalDate day = now.toLocalDate().isBefore(start) ? start : now.toLocalDate();
        String until = habit.optString("end");
        LocalDate stop = until.isEmpty() ? day.plusYears(8) : LocalDate.parse(until).minusDays(rule.advance);
        if (stop.isAfter(day.plusYears(8))) stop = day.plusYears(8);
        while (!day.isAfter(stop)) {
            ZonedDateTime at = timeOn(day, rule.minute, now.getZone());
            if (at.isAfter(now) && matches(habit, rule, day, includeCompleted)) {
                return at.toInstant().toEpochMilli();
            }
            day = day.plusDays(1);
        }
        return Long.MAX_VALUE;
    }

    private static long nextDaily(SharedPreferences prefs, String key, ZonedDateTime now) {
        int minute = prefs.getInt(key, -1);
        if (minute < 0 || minute >= 1440) return Long.MAX_VALUE;
        ZonedDateTime at = timeOn(now.toLocalDate(), minute, now.getZone());
        if (!at.isAfter(now)) at = timeOn(now.toLocalDate().plusDays(1), minute, now.getZone());
        return at.toInstant().toEpochMilli();
    }

    private static boolean matches(JSONObject habit, Rule rule, LocalDate reminderDay, boolean includeCompleted) {
        int weekdayBit = 1 << (reminderDay.getDayOfWeek().getValue() - 1);
        LocalDate target = reminderDay.plusDays(rule.advance);
        return (rule.days & weekdayBit) != 0 && eligible(habit, target, includeCompleted);
    }

    private static boolean eligible(JSONObject habit, LocalDate day, boolean includeCompleted) {
        return !habit.optBoolean("archived") && (includeCompleted
            ? HabitPlan.scheduled(habit, day) : HabitPlan.needsReminder(habit, day));
    }

    private static ZonedDateTime timeOn(LocalDate day, int minutes, ZoneId zone) {
        return day.atTime(LocalTime.of(minutes / 60, minutes % 60)).atZone(zone);
    }

    private static void setAlarm(AlarmManager alarms, long when, PendingIntent pending) {
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
                return;
            } catch (SecurityException ignored) {
                // Exact alarm access may be revoked between the check and scheduling.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pending);
    }

    @Override public void onReceive(Context context, Intent intent) {
        LadData store = new LadData(context);
        JSONObject data = store.read();
        String action = intent.getAction();
        if (SNOOZE.equals(action) || REPEAT.equals(action)) {
            handleSnooze(context, store.local, data, intent, SNOOZE.equals(action));
            return;
        }
        long when = intent.getLongExtra("when", 0);
        if (FIRE.equals(action) && when > 0 && canNotify(context)) {
            ZonedDateTime now = ZonedDateTime.now();
            ZonedDateTime planned = Instant.ofEpochMilli(when).atZone(now.getZone());
            if (planned.toLocalDate().equals(now.toLocalDate()) && !planned.isAfter(now)) {
                notifyDue(context, store.local, data, planned, now.toInstant());
            }
        }
        schedule(context, data);
    }

    private static void notifyDue(Context context, SharedPreferences prefs, JSONObject data,
        ZonedDateTime first, Instant now) {
        LocalDate day = first.toLocalDate();
        boolean includeCompleted = prefs.getBoolean(INCLUDE_COMPLETED, false);
        int count = 0;
        JSONArray habits = data.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (eligible(habit, day, includeCompleted)) count++;
            if (habit.optBoolean("archived")) continue;
            for (Rule rule : rules(habit)) if (rule.kind > 0 && matches(habit, rule, day, includeCompleted)
                && due(rule.minute, first, now)) {
                notifyHabit(context, prefs, habit, rule, day.plusDays(rule.advance));
            }
        }
        if (due(prefs.getInt(DAILY_PROGRAM, -1), first, now)) {
            notifyDaily(context, 85, "План на день", "Заплановані звички сьогодні · " + count);
        }
        if (due(prefs.getInt(JOURNAL_PROMPT, -1), first, now)) {
            notifyDaily(context, 86, "Час для «Ладу»", "Переглянь свій прогрес або зроби запис у щоденнику.");
        }
    }

    private static boolean due(int minutes, ZonedDateTime first, Instant now) {
        if (minutes < 0 || minutes >= 1440) return false;
        Instant at = timeOn(first.toLocalDate(), minutes, first.getZone()).toInstant();
        return !at.isBefore(first.toInstant()) && !at.isAfter(now);
    }

    private static void handleSnooze(Context context, SharedPreferences prefs, JSONObject data,
        Intent intent, boolean scheduleSnooze) {
        String habitId = intent.getStringExtra("habit");
        String ruleId = intent.getStringExtra("rule");
        String date = intent.getStringExtra("date");
        if (habitId == null || ruleId == null || date == null) return;
        LocalDate target = LocalDate.parse(date);
        JSONArray habits = data.optJSONArray("habits");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (!habitId.equals(habit.optString("id"))) continue;
            for (Rule rule : rules(habit)) {
                if (rule.kind == 0 || !ruleId.equals(rule.id)) continue;
                if (!eligible(habit, target, prefs.getBoolean(INCLUDE_COMPLETED, false))) return;
                if (!scheduleSnooze) {
                    if (canNotify(context)) notifyHabit(context, prefs, habit, rule, target);
                    return;
                }
                Intent repeat = reminderIntent(context, REPEAT, habitId, ruleId, target);
                PendingIntent pending = PendingIntent.getBroadcast(context, 84, repeat,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                long when = System.currentTimeMillis() + snoozeMinutes(prefs) * 60_000L;
                setAlarm(context.getSystemService(AlarmManager.class), when, pending);
                context.getSystemService(NotificationManager.class).cancel(tag(habitId, ruleId, target), 83);
                return;
            }
            return;
        }
    }

    private static void notifyHabit(Context context, SharedPreferences prefs, JSONObject habit, Rule rule, LocalDate date) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        String channelId = rule.kind == 2 ? ALARM_CHANNEL : CHANNEL;
        NotificationChannel channel = new NotificationChannel(channelId, rule.kind == 2 ? "Будильники звичок" : "Нагадування про звички",
            NotificationManager.IMPORTANCE_HIGH);
        if (rule.kind == 2) {
            channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            channel.enableVibration(true);
        }
        manager.createNotificationChannel(channel);
        String habitId = habit.optString("id");
        Intent snooze = reminderIntent(context, SNOOZE, habitId, rule.id, date);
        PendingIntent later = PendingIntent.getBroadcast(context, 83, snooze,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.lad_icon).setContentTitle(habit.optString("name"))
            .setContentText(rule.advance == 0 ? "Час запланованої звички" : "Заплановано на " + date.format(MainActivity.DAY))
            .setCategory(rule.kind == 2 ? Notification.CATEGORY_ALARM : Notification.CATEGORY_REMINDER)
            .setContentIntent(openApp(context)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(new Notification.Action.Builder(null, "Відкласти · " + snoozeMinutes(prefs) + " хв", later).build())
            .build();
        manager.notify(tag(habitId, rule.id, date), 83, notice);
    }

    private static int snoozeMinutes(SharedPreferences prefs) {
        return Math.max(1, Math.min(120, prefs.getInt(SNOOZE_MINUTES, 10)));
    }

    private static Intent reminderIntent(Context context, String action, String habit, String rule, LocalDate date) {
        return new Intent(context, HabitReminder.class).setAction(action)
            .setData(new Uri.Builder().scheme("lad").authority("reminder").appendPath(habit)
                .appendPath(rule).appendPath(date.toString()).build())
            .putExtra("habit", habit).putExtra("rule", rule).putExtra("date", date.toString());
    }

    private static String tag(String habit, String rule, LocalDate date) {
        return habit + "/" + rule + "/" + date;
    }

    private static void notifyDaily(Context context, int id, String title, String message) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(DAILY_CHANNEL, "План на день та щоденник",
            NotificationManager.IMPORTANCE_DEFAULT));
        manager.notify(id, new Notification.Builder(context, DAILY_CHANNEL).setSmallIcon(R.drawable.lad_icon)
            .setContentTitle(title).setContentText(message).setContentIntent(openApp(context))
            .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build());
    }

    private static PendingIntent openApp(Context context) {
        return PendingIntent.getActivity(context, 82,
            new Intent(context, MainActivity.class).putExtra("habitsToday", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static boolean canNotify(Context context) {
        return Build.VERSION.SDK_INT < 33
            || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }
}

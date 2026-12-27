package app.lad.android;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.work.*;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class PowerScheduleManager extends Worker {
    static final String GROUP = "group";
    static final String CHANNEL = "lad_power_schedule";
    static final PowerOutageProvider PROVIDER = new PoltavaOutageProvider();
    private static final Object UPDATE_LOCK = new Object();
    static final String[] ALERTS = {"off", "on", "change", "tomorrow"};
    private static final String WORK = "lad-power-refresh";
    private static final long MIN_INTERVAL = TimeUnit.MINUTES.toMillis(5);

    public PowerScheduleManager(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("power_schedule", Context.MODE_PRIVATE);
    }

    static PowerSchedule.Day cached(SharedPreferences prefs, String group, LocalDate day) {
        String key = "day." + group + "." + day;
        String slots = prefs.getString(key, "");
        if (slots.isEmpty()) return null;
        try {
            return new PowerSchedule.Day(day, group, slots, prefs.getLong(key + ".time", 0),
                prefs.getString(key + ".stamp", ""));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static PowerSchedule.Day last(SharedPreferences prefs, String group, LocalDate day) {
        PowerSchedule.Day same = cached(prefs, group, day);
        if (same != null) return same;
        for (int i = 1; i <= 7; i++) {
            PowerSchedule.Day previous = cached(prefs, group, day.minusDays(i));
            if (previous != null) return previous;
        }
        return null;
    }

    static void refresh(Context context, boolean manual) {
        var prefs = prefs(context);
        String group = prefs.getString(GROUP, "");
        if (!PowerSchedule.group(group)) return;
        if (!manual) {
            LocalDate today = PowerSchedule.today();
            long age = System.currentTimeMillis() - prefs.getLong("attempt." + group, 0);
            boolean sameDate = today.toString().equals(prefs.getString("attemptDate." + group, ""));
            if (sameDate && age >= 0 && (age < MIN_INTERVAL
                    || (age < TimeUnit.MINUTES.toMillis(prefs.getInt("period", 30))
                        && !prefs.getString("day." + group + "." + today, "").isEmpty()))) return;
        }
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(PowerScheduleManager.class)
            .setInputData(new Data.Builder().putBoolean("manual", manual).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build();
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request);
    }

    static void configure(Context context) {
        SharedPreferences prefs = prefs(context);
        int minutes = prefs.getInt("period", 30);
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK + "-periodic",
            ExistingPeriodicWorkPolicy.UPDATE, new PeriodicWorkRequest.Builder(PowerScheduleManager.class, minutes, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build());
        scheduleAlerts(context, prefs);
    }

    @NonNull @Override public Result doWork() {
        return update(getApplicationContext(), getInputData().getBoolean("manual", false), getRunAttemptCount());
    }

    static Result update(Context context, boolean manual, int attempt) {
        synchronized (UPDATE_LOCK) {
            SharedPreferences prefs = prefs(context);
            String group = prefs.getString(GROUP, "");
            if (!PowerSchedule.group(group)) return Result.success();
            LocalDate today = PowerSchedule.today();
            long now = System.currentTimeMillis();
            long age = now - prefs.getLong("attempt." + group, 0);
            boolean sameDate = today.toString().equals(prefs.getString("attemptDate." + group, ""));
            if (sameDate && age >= 0 && age < MIN_INTERVAL) {
                return Result.success();
            }
            PowerSchedule.Day previous = cached(prefs, group, today);

            if (sameDate && !manual && previous != null && attempt == 0 && age >= 0
                    && age < TimeUnit.MINUTES.toMillis(prefs.getInt("period", 30))) {
                return Result.success();
            }
            prefs.edit().putLong("attempt." + group, now).putString("attemptDate." + group, today.toString()).apply();
            boolean failed = false;
            for (int offset = 0; offset <= 1; offset++) {
                LocalDate date = today.plusDays(offset);
                String status = "status." + group + "." + date;
                try {
                    PowerSchedule.Day latest = PROVIDER.fetch(date, group);
                    if (!group.equals(prefs.getString(GROUP, ""))) return Result.success();
                    PowerSchedule.Day old = cached(prefs, group, date);
                    String key = "day." + group + "." + date;
                    prefs.edit().putString(key, latest.slots()).putLong(key + ".time", latest.fetched())
                        .putString(key + ".stamp", latest.sourceUpdate()).remove(status).apply();
                    if (old != null && !old.slots().equals(latest.slots()) && prefs.getBoolean("change", false)) {
                        notifyUser(context, date.hashCode(), "Графік змінено · " + latest.group(),
                            "Полтаваобленерго оновило графік на " + date.format(PowerUi.DATE));
                    } else if (old == null && offset == 1 && prefs.getBoolean("tomorrow", false)) {
                        notifyUser(context, date.hashCode(), "Опубліковано графік на завтра",
                            "Перевір графік для підчерги " + latest.group());
                    }
                } catch (PoltavaOutageProvider.Unpublished missing) {
                    prefs.edit().putString(status, offset == 1 ? "Графік на завтра ще не опубліковано"
                        : "Інформація про електропостачання недоступна").apply();
                } catch (IOException failure) {
                    failed = true;
                    prefs.edit().putString(status, "Не вдалося оновити графік").apply();
                }
            }
            prune(prefs, today);
            scheduleAlerts(context, prefs);
            PlanAlerts.check(context);
            if (failed && attempt < 3) return Result.retry();
            return Result.success();
        }
    }

    private static void prune(SharedPreferences prefs, LocalDate today) {
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("power-alert-") && key.substring("power-alert-".length()).compareTo(today.toString()) < 0) {
                edit.remove(key);
                continue;
            }
            if (!key.startsWith("day.") && !key.startsWith("status.") && !key.startsWith("sent.")) continue;
            String[] parts = key.split("\\.");
            if (parts.length >= 4 && parts[3].compareTo(today.minusDays(7).toString()) < 0) edit.remove(key);
        }
        edit.apply();
    }

    static void scheduleAlerts(Context context, SharedPreferences prefs) {
        WorkManager work = WorkManager.getInstance(context);
        String group = prefs.getString(GROUP, "");
        if (!PowerSchedule.group(group)) return;
        for (int offset = 0; offset <= 1; offset++) {
            LocalDate date = PowerSchedule.today().plusDays(offset);
            String tag = "power-alert-" + date;
            List<Alert> alerts = alerts(prefs, group, date);
            String signature = group + alerts;
            if (signature.equals(prefs.getString(tag, ""))) continue;
            prefs.edit().putString(tag, signature).apply();
            List<OneTimeWorkRequest> requests = new ArrayList<>();
            for (Alert alert : alerts) {
                long delay = alert.trigger - System.currentTimeMillis();
                if (delay <= 0) continue;
                Data data = new Data.Builder().putString("group", group).putString("day", date.toString())
                    .putInt("minute", alert.minute).putLong("trigger", alert.trigger).putString("kind", alert.kind).build();
                requests.add(new OneTimeWorkRequest.Builder(AlertWorker.class).setInputData(data)
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS).build());
            }
            if (requests.isEmpty()) work.cancelUniqueWork(tag);
            else work.enqueueUniqueWork(tag, ExistingWorkPolicy.REPLACE, requests);
        }
    }

    record Alert(int minute, long trigger, String kind) {}

    private static List<Alert> alerts(SharedPreferences prefs, String group, LocalDate date) {
        List<Alert> alerts = new ArrayList<>();
        PowerSchedule.Day day = cached(prefs, group, date);
        if (day == null) return alerts;
        PowerSchedule.Day previous = cached(prefs, group, date.minusDays(1));
        PowerSchedule.Status before = previous == null ? PowerSchedule.Status.UNKNOWN : previous.at(47);
        for (PowerSchedule.Range range : day.ranges()) {
            String kind = switch (range.status()) {
                case AVAILABLE -> "on";
                case OUTAGE -> "off";
                default -> "";
            };
            if (before != range.status() && before != PowerSchedule.Status.UNKNOWN
                && !kind.isEmpty() && prefs.getBoolean(kind, false)) {
                long trigger = day.time(range.from()).minusMinutes(prefs.getInt("lead", 15)).toInstant().toEpochMilli();
                alerts.add(new Alert(range.from(), trigger, kind));
            }
            before = range.status();
        }
        return alerts;
    }

    public static final class AlertWorker extends Worker {
        public AlertWorker(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }
        @NonNull @Override public Result doWork() {
            Context context = getApplicationContext();
            SharedPreferences prefs = prefs(context);
            Data data = getInputData();
            String group = data.getString("group");
            LocalDate day = LocalDate.parse(data.getString("day"));
            int minute = data.getInt("minute", -1);
            long trigger = data.getLong("trigger", 0);
            String kind = data.getString("kind");
            String sent = "sent." + group + "." + day + "." + minute + "." + kind;
            synchronized (UPDATE_LOCK) {
                if (!group.equals(prefs.getString(GROUP, "")) || prefs.contains(sent)
                    || !alerts(prefs, group, day).contains(new Alert(minute, trigger, kind))
                    || Instant.now().isAfter(day.atStartOfDay().plusMinutes(minute).atZone(PowerSchedule.KYIV).toInstant())) {
                    return Result.success();
                }
                notifyUser(context, sent.hashCode(), kind.equals("off") ? "Очікується відключення" : "Очікується відновлення",
                    PowerSchedule.clock(minute) + " за графіком · підчерга " + group);
                prefs.edit().putBoolean(sent, true).apply();
            }
            return Result.success();
        }
    }

    private static void notifyUser(Context context, int id, String title, String message) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Графік електроенергії", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, 10123,
            new Intent(context, MainActivity.class).putExtra("power", true),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(id, new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.lad_sun)
            .setContentTitle(title).setContentText(message).setContentIntent(open).setAutoCancel(true).build());
    }
}


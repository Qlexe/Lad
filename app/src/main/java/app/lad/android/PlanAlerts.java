package app.lad.android;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.time.*;
import java.util.*;

final class PlanAlerts {
    private static final String PREFIX = "planConflict.";

    static Map<String, String> conflicts(String content, PowerSchedule.Day power, int minute) {
        Map<String, String> result = new TreeMap<>();
        if (power == null) return result;
        for (var b : LadSchedule.blocks(content)) {
            if (b.done || !b.needsPower || b.until() <= minute) continue;
            var range = power.conflict(Math.max(minute, b.from()), b.until());
            if (range != null) result.put(b.id, b.from() + "-" + b.until() + ":" + range);
        }
        return result;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean QUEUED =
        new java.util.concurrent.atomic.AtomicBoolean();

    static void checkAsync(Context context) {
        if (!QUEUED.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        AppExecutors.IO.execute(() -> {
            QUEUED.set(false);
            check(app);
        });
    }

    static synchronized void check(Context context) {
        var prefs = PowerScheduleManager.prefs(context);
        var manager = context.getSystemService(NotificationManager.class);
        var now = ZonedDateTime.now(PowerSchedule.KYIV);
        LocalDate today = now.toLocalDate();
        String group = prefs.getString(PowerScheduleManager.GROUP, "");
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(PREFIX) && key.substring(PREFIX.length()).compareTo(today.toString()) < 0) {
                manager.cancel(key, 1);
                prefs.edit().remove(key).apply();
            }
        }
        for (LocalDate day : List.of(today, today.plusDays(1))) {
            String date = day.toString(), key = PREFIX + date;
            int minute = day.equals(today) ? now.toLocalTime().toSecondOfDay() / 60 : 0;
            var power = prefs.getBoolean("planConflicts", true) && PowerSchedule.group(group)
                ? PowerScheduleManager.cached(prefs, group, day) : null;
            Map<String, String> hits = Map.of();
            if (power != null) {
                var db = LadDatabase.get(context);
                hits = conflicts(db.dayPlan(date), power, minute);
                hits.putAll(conflicts(db.draft(date), power, minute));
            }
            if (hits.isEmpty()) {
                if (prefs.contains(key)) {
                    manager.cancel(key, 1);
                    prefs.edit().remove(key).apply();
                }
                continue;
            }
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) continue;
            if (!manager.areNotificationsEnabled()) continue;
            String signature = hits.toString();
            if (signature.equals(prefs.getString(key, ""))) continue;
            String channel = PowerScheduleManager.CHANNEL;
            manager.createNotificationChannel(new NotificationChannel(channel, "Графік електроенергії",
                NotificationManager.IMPORTANCE_DEFAULT));
            Intent intent = new Intent(context, MainActivity.class).putExtra("planDate", date)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            var open = PendingIntent.getActivity(context, date.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            manager.notify(key, 1, new Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.lad_sun).setContentTitle("Конфлікт у розкладі")
                .setContentText(day.format(PowerUi.DATE) + " · Справ під час можливих відключень: " + hits.size())
                .setContentIntent(open).setAutoCancel(true)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null,
                    "Переглянути розклад", open).build()).build());
            prefs.edit().putString(key, signature).apply();
        }
    }
}

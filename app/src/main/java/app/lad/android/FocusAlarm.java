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
import android.os.Build;
import android.media.AudioAttributes;
import android.media.RingtoneManager;

public final class FocusAlarm extends BroadcastReceiver {
    static final String DEADLINE = "focusDeadline";
    static final String REMAINING = "focusRemaining";
    static final String LABEL = "focusLabel";
    static final String UP_START = "focusUpStart";
    static final String UP_ELAPSED = "focusUpElapsed";
    static final String SIGNALED = "focusSignaled";
    static final String CHANNEL = "lad-focus";
    static final String ONGOING_CHANNEL = "lad-focus-ongoing";
    static final String ACTION_PAUSE = "lad.focus.pause";
    static final String SOUND = "focusSound";
    static final String VIBRATION = "focusVibration";

    static void schedule(Context context, long deadline) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent signal = pending(context);
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, signal);
                return;
            } catch (SecurityException ignored) {
                // Android can revoke exact alarm permission between the check and the call.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, signal);
    }

    static void cancel(Context context) {
        context.getSystemService(AlarmManager.class).cancel(pending(context));
    }

    private static PendingIntent pending(Context context) {
        return PendingIntent.getBroadcast(context, 1, new Intent(context, FocusAlarm.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_PAUSE.equals(intent.getAction())) {
            if (!pause(context, new LadData(context).local, System.currentTimeMillis())) clear(context);
            return;
        }
        signalDue(context);
    }

    /** Ставить сесію на паузу з нотифікації (аналог паузи в застосунку). */
    static boolean pause(Context context, SharedPreferences prefs, long now) {
        if (prefs.getBoolean("focusCountUp", false)) {
            long start = prefs.getLong(UP_START, 0);
            if (start <= 0) return false;
            long elapsed = prefs.getLong(UP_ELAPSED, 0) + Math.max(0, now - start);
            var edit = prefs.edit().remove(UP_START).putLong(UP_ELAPSED, elapsed);
            FocusTrace.pause(prefs, edit, now);
            edit.commit();
        } else {
            long deadline = prefs.getLong(DEADLINE, 0);
            if (deadline <= now) return false;
            var edit = prefs.edit().remove(DEADLINE).putLong(REMAINING, deadline - now);
            FocusTrace.pause(prefs, edit, now);
            edit.commit();
            cancel(context);
        }
        clear(context);
        return true;
    }

    static void restore(Context context, SharedPreferences prefs) {
        long deadline = prefs.getLong(DEADLINE, 0);
        if (deadline > System.currentTimeMillis()) schedule(context, deadline);
        else if (deadline > 0) signalDue(context);
        ongoing(context);
    }

    /** Передає відображення часу в нотифікації системному хронометру. */
    static void ongoing(Context context) {
        var prefs = new LadData(context).local;
        long deadline = prefs.getLong(DEADLINE, 0);
        long start = prefs.getLong(UP_START, 0);
        boolean left = deadline > System.currentTimeMillis();
        if (!left && start <= 0) {
            clear(context);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager.getNotificationChannel(ONGOING_CHANNEL) == null) {
            NotificationChannel channel = new NotificationChannel(ONGOING_CHANNEL, "Фокус іде",
                NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null);
            channel.enableVibration(false);
            manager.createNotificationChannel(channel);
        }
        String label = prefs.getString(LABEL, "");
        PendingIntent open = PendingIntent.getActivity(context, 3, new Intent(context, MainActivity.class)
            .putExtra("focus", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getBroadcast(context, 4,
            new Intent(context, FocusAlarm.class).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, ONGOING_CHANNEL)
            .setSmallIcon(R.drawable.lad_icon)
            .setContentTitle(left ? "Фокус іде" : "Фокус: секундомір")
            .setContentText(label.isEmpty() ? null : label)
            .setWhen(left ? deadline : start - prefs.getLong(UP_ELAPSED, 0))
            .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(left)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null, "Пауза", pause).build())
            .build();
        manager.notify(2, notification);
    }

    /** Прибирає постійну нотифікацію фокусу. */
    static void clear(Context context) {
        context.getSystemService(NotificationManager.class).cancel(2);
    }

    static void signalDue(Context context) {
        var prefs = new LadData(context).local;
        long deadline = prefs.getLong(DEADLINE, 0);
        if (deadline <= 0 || deadline > System.currentTimeMillis() || prefs.getLong(SIGNALED, 0) == deadline) return;
        prefs.edit().putLong(SIGNALED, deadline).apply();
        FocusCycle.advance(context, prefs);
        ongoing(context);
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        PendingIntent open = PendingIntent.getActivity(context, 2, new Intent(context, MainActivity.class)
            .putExtra("focus", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String label = prefs.getString(LABEL, "");
        String title = prefs.getLong(DEADLINE, 0) > System.currentTimeMillis()
            ? FocusCycle.phaseLabel(prefs) : "Час фокусування завершився";
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        boolean sound = prefs.getBoolean(SOUND, true);
        boolean vibration = prefs.getBoolean(VIBRATION, true);
        String channelId = CHANNEL + (sound ? "-s" : "-q") + (vibration ? "-v" : "-n");
        if (manager.getNotificationChannel(channelId) == null) {
            NotificationChannel channel = new NotificationChannel(channelId, "Фокус",
                NotificationManager.IMPORTANCE_HIGH);
            channel.enableVibration(vibration);
            channel.setSound(sound ? RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) : null,
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.lad_icon).setContentTitle(title)
            .setContentText(label.isEmpty() ? "Відкрий «Лад», щоб почати нову сесію." : label)
            .setContentIntent(open).setAutoCancel(true).build();
        manager.notify(1, notification);
    }
}

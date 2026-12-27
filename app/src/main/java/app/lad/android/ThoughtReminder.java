package app.lad.android;

import android.app.*;
import android.content.*;
import android.os.Build;
import androidx.work.*;
import java.time.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** The WorkManager payload holds only an opaque id and due time. */
public final class ThoughtReminder extends Worker {
    private static final String KEY = "thoughtShelf";
    private static final String CHANNEL = "thought-reminders";

    public ThoughtReminder(Context context, WorkerParameters params) { super(context, params); }

    static boolean enabled(Context app) {
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE)
            && (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    static JSONArray read(LadAssistantStore store) { return store.editableArray(KEY); }

    static boolean change(Context app, LadAssistantStore store, String id, Thought item, boolean creating) {
        JSONArray entries = read(store);
        if (entries == null) return false;
        int match = -1;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject row = entries.optJSONObject(i);
            if (row != null && id.equals(row.optString("id"))) match = i;
        }
        if (creating != (match < 0) || (creating && entries.length() >= 200)) return false;
        boolean reminder = item != null && item.kind() == Thought.Kind.REMINDER;
        if (reminder && (!enabled(app) || !item.validation(LocalDateTime.now()).isEmpty())) return false;
        String before = entries.toString();
        if (!creating) entries.remove(match);
        long at = reminder ? item.date().atTime(item.start()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() : 0;
        if (item != null) {
            JSONObject row = item.localRow(id);
            if (reminder) LadData.put(row, "at", at);
            entries.put(row);
        }
        if (!store.write(KEY, entries.toString())) return false;
        try {
            String work = "thought." + id;
            if (reminder) {
                WorkManager.getInstance(app).enqueueUniqueWork(work, ExistingWorkPolicy.REPLACE,
                    new OneTimeWorkRequest.Builder(ThoughtReminder.class)
                        .setInputData(new Data.Builder().putString("id", id).putLong("at", at).build())
                        .setInitialDelay(Math.max(0, at - System.currentTimeMillis()), TimeUnit.MILLISECONDS).build());
            } else if (!creating) WorkManager.getInstance(app).cancelUniqueWork(work);
            if (!creating) app.getSystemService(NotificationManager.class).cancel(id, 1);
            return true;
        } catch (RuntimeException error) {
            store.write(KEY, before);
            return false;
        }
    }

    @Override public Result doWork() {
        Context app = getApplicationContext();
        String id = getInputData().getString("id");
        long at = getInputData().getLong("at", 0);
        if (id == null || at <= 0 || !enabled(app)) return Result.success();
        JSONArray entries = read(new LadAssistantStore(app));
        if (entries == null) return getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null || !id.equals(row.optString("id")) || at != row.optLong("at") || isStopped()) continue;
            var manager = app.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Нагадування", NotificationManager.IMPORTANCE_DEFAULT));
            Intent intent = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("thoughtShelf", true);
            var open = PendingIntent.getActivity(app, 7900, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            var alert = new Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.lad_clock)
                .setContentTitle("Лад · Нагадування").setContentText(row.optString("title"))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build();
            try { manager.notify(id, 1, alert); } catch (SecurityException denied) { return Result.failure(); }
            break;
        }
        return Result.success();
    }
}

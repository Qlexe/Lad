package app.lad.android;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.work.*;
import java.time.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

public final class LadAssistantReviewWorker extends Worker {
    private static final String WORK = "lad-assistant-local-review";
    private static final String CHANNEL = "lad_assistant_review";

    public LadAssistantReviewWorker(Context context, WorkerParameters parameters) { super(context, parameters); }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("gemini_credentials", Context.MODE_PRIVATE);
    }

    static void configure(Context context) {
        WorkManager manager = WorkManager.getInstance(context);
        SharedPreferences prefs = prefs(context);
        if (!prefs.getBoolean("assistantEveningReview", false) && !prefs.getBoolean("assistantWeeklyReview", false)) {
            manager.cancelUniqueWork(WORK);
            return;
        }
        ZonedDateTime now = ZonedDateTime.now();
        ZonedDateTime next = now.toLocalDate().atTime(20, 0).atZone(now.getZone());
        if (!next.isAfter(now)) next = next.plusDays(1);
        long delay = Math.max(0L, Duration.between(now, next).toMinutes());
        manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
            new PeriodicWorkRequest.Builder(LadAssistantReviewWorker.class, 24, TimeUnit.HOURS)
                .setInitialDelay(delay, TimeUnit.MINUTES).build());
    }

    @Override public Result doWork() {
        Context context = getApplicationContext();
        SharedPreferences preferences = prefs(context);
        ZonedDateTime now = ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        boolean weekly = preferences.getBoolean("assistantWeeklyReview", false) && today.getDayOfWeek() == DayOfWeek.SUNDAY;
        if ((!weekly && !preferences.getBoolean("assistantEveningReview", false)) || now.getHour() < 18
            || LadAi.quietHours(preferences, now.toLocalTime())
            || today.toString().equals(preferences.getString("assistantReviewDelivered", ""))) return Result.success();
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return Result.success();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return Result.success();
        String summary;
        try { summary = summary(new LadData(context).read(), today, weekly ? 7 : 1); }
        catch (IllegalArgumentException invalid) { return Result.failure(); }
        if (summary.isEmpty()) return Result.success();

        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Підсумки «Ладу»", NotificationManager.IMPORTANCE_DEFAULT));
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return Result.success();
        if (!preferences.edit().putString("assistantReviewDelivered", today.toString()).commit()) return Result.failure();
        PendingIntent open = PendingIntent.getActivity(context, 11342, new Intent(context, MainActivity.class)
            .putExtra("habitsToday", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(11342, new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.lad_star)
            .setContentTitle(weekly ? "Підсумок тижня" : "Вечірній підсумок").setContentText(summary)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build());
        return Result.success();
    }

    static String summary(JSONObject data, LocalDate today, int days) {
        int planned = 0;
        int checked = 0;
        long seconds = 0;
        LocalDate first = today.minusDays(days - 1L);
        JSONArray habits = data.optJSONArray("habits");
        for (int i = 0; habits != null && i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null || habit.optBoolean("archived") || habit.optJSONObject("checks") == null) continue;
            for (LocalDate date = first; !date.isAfter(today); date = date.plusDays(1)) {
                try {
                    if (habit.optInt("schedule") != 5 && HabitPlan.scheduled(habit, date)) planned++;
                    if (HabitPlan.done(habit, date)) checked++;
                } catch (DateTimeException | ArithmeticException invalid) { break; }
            }
        }
        JSONArray focus = data.optJSONArray("focusSessions");
        for (int i = 0; focus != null && i < focus.length(); i++) {
            JSONObject session = focus.optJSONObject(i);
            if (session == null) continue;
            String date = session.optString("date");
            if (date.compareTo(first.toString()) >= 0 && date.compareTo(today.toString()) <= 0)
                seconds += Math.max(0, session.optLong("seconds"));
        }
        if (planned == 0 && checked == 0 && seconds == 0) return "";
        return "Відміток звичок і рутин: " + checked + " · фокус: " + (seconds / 60) + " хв";
    }
}


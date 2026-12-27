package app.lad.android;

import android.Manifest;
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

import com.google.android.gms.location.Geofence;
import com.google.android.gms.location.GeofencingClient;
import com.google.android.gms.location.GeofencingEvent;
import com.google.android.gms.location.GeofencingRequest;
import com.google.android.gms.location.LocationServices;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Гео-нагадування для звичок: коли користувач прибуває в місце,
 * прив'язане до звички (радіус 150 м), показує нотифікацію —
 * але тільки якщо звичка запланована на сьогодні й ще не виконана.
 * Місця зберігаються в базі (places), зони реєструються через GeofencingClient.
 */
public final class LadGeofence extends BroadcastReceiver {
    static final int PERMISSION = 106;
    private static final String CHANNEL = "lad-geo";
    private static final long SPAM_DELAY = TimeUnit.HOURS.toMillis(2);

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            sync(context);
            return;
        }
        GeofencingEvent event = GeofencingEvent.fromIntent(intent);
        if (event == null || event.hasError()) return;
        if (event.getGeofenceTransition() != Geofence.GEOFENCE_TRANSITION_ENTER) return;
        JSONObject data = new LadData(context).read();
        LocalDate today = LocalDate.now();
        SharedPreferences anti = context.getSharedPreferences("geo", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        List<String[]> places = LadDatabase.get(context).allPlaces();
        List<String> names = new ArrayList<>();
        for (Geofence fence : event.getTriggeringGeofences()) {
            String placeId = fence.getRequestId();
            String[] place = null;
            for (String[] candidate : places) {
                if (placeId.equals(candidate[0])) {
                    place = candidate;
                    break;
                }
            }
            if (place == null) continue;
            if (now - anti.getLong("last." + placeId, 0) < SPAM_DELAY) continue;
            JSONObject habit = null;
            var habits = data.optJSONArray("habits");
            for (int i = 0; i < habits.length(); i++) {
                JSONObject candidate = habits.optJSONObject(i);
                if (candidate != null && place[1].equals(candidate.optString("id"))) {
                    habit = candidate;
                    break;
                }
            }
            if (habit == null || habit.optBoolean("archived")) continue;
            if (!HabitPlan.scheduled(habit, today) || HabitPlan.done(habit, today)) continue;
            anti.edit().putLong("last." + placeId, now).apply();
            names.add(habit.optString("name"));
        }
        if (!names.isEmpty()) notify(context, names);
    }

    private static void notify(Context context, List<String> names) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Місця звичок",
                NotificationManager.IMPORTANCE_HIGH);
            manager.createNotificationChannel(channel);
        }
        PendingIntent open = PendingIntent.getActivity(context, 8, new Intent(context, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = names.size() == 1 ? "Не забудь: " + names.get(0) : "Ти поруч із " + names.size() + " звичками";
        String text = String.join(", ", names);
        Notification notification = new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.lad_icon).setContentTitle(title)
            .setContentText(text).setContentIntent(open).setAutoCancel(true).build();
        manager.notify(11500, notification);
    }

    /** Перестроює всі гео-зони з бази. Повертає false, якщо немає дозволу локації. */
    static boolean sync(Context context) {
        return sync(context, LadDatabase.get(context).allPlaces());
    }

    /** Рядки allPlaces: id, habit_id, habit_name, name, lat, lng, radius. */
    static boolean sync(Context context, List<String[]> places) {
        GeofencingClient client = LocationServices.getGeofencingClient(context);
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        PendingIntent pending = PendingIntent.getBroadcast(context, 7, new Intent(context, LadGeofence.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        List<Geofence> fences = new ArrayList<>();
        for (String[] place : places) {
            double lat;
            double lng;
            double radius;
            try {
                lat = Double.parseDouble(place[4]);
                lng = Double.parseDouble(place[5]);
                radius = Double.parseDouble(place[6]);
            } catch (NumberFormatException broken) {
                continue;
            }
            fences.add(new Geofence.Builder()
                .setRequestId(place[0])
                .setCircularRegion(lat, lng, (float) radius)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                .build());
        }
        try {
            if (fences.isEmpty()) {
                client.removeGeofences(pending);
            } else {
                client.addGeofences(new GeofencingRequest.Builder()
                    .addGeofences(fences)
                    .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).build(), pending);
            }
            return true;
        } catch (SecurityException noPermission) {
            return false;
        }
    }

    /** Видаляє місця й гео-зони звички (під час її видалення). */
    static void removeForHabit(Context context, String habitId) {
        LadDatabase.get(context).deletePlaces(habitId);
        sync(context);
    }
}

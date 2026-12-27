package app.lad.android;

import android.app.AppOpsManager;
import android.app.usage.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.provider.Settings;
import org.json.*;
import java.time.*;
import java.util.*;

final class DigitalBalance {
    private record AppDescription(String label, boolean entertainment) {}
    private static final Map<String, AppDescription> APP_DESCRIPTIONS =
        new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, AppDescription> entry) {
                return size() > 256;
            }
        };
    private static long descriptionsExpireAt;
    private static Locale descriptionLocale;

    static final String ENABLED = "digitalBalanceEnabled";
    final Map<LocalDate, UsageTimeline.Day> days = new TreeMap<>();
    final Map<String,String> names = new HashMap<>();
    final Set<String> entertainment = new HashSet<>();
    String status = "Цифровий баланс вимкнено";

    static SharedPreferences store(Context context) {
        return context.getSharedPreferences("digitalBalance", Context.MODE_PRIVATE);
    }

    static boolean allowed(Context context) {
        try {
            var ops = context.getSystemService(AppOpsManager.class);
            return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (SecurityException denied) { return false; }
    }

    static void settings(MainActivity app) {
        try { app.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        catch (RuntimeException unavailable) { app.toast("Відкрий у налаштуваннях Android доступ до статистики використання."); }
    }

    static UsageEvents events(Context context, long from, long until) {
        if (!allowed(context)) return null;
        var manager = context.getSystemService(UsageStatsManager.class);
        try { return manager == null ? null : manager.queryEvents(from, until); }
        catch (RuntimeException unavailable) { return null; }
    }

    static synchronized void enable(Context context, boolean on) {
        var prefs = new LadData(context).local;
        boolean auto = prefs.getBoolean("focusAutoDistract", false);
        boolean was = prefs.getBoolean(ENABLED, false) || auto;
        boolean now = on || auto;
        var edit = prefs.edit().putBoolean(ENABLED, on);
        if (was != now) FocusTrace.change(prefs, edit, now);
        if (!on) {
            APP_DESCRIPTIONS.clear();
            store(context).edit().clear().apply();
        }
        edit.apply();
    }

    static DigitalBalance read(Context context, LocalDate today, JSONArray sessions, boolean details) {
        var result = new DigitalBalance();
        var prefs = new LadData(context).local;
        if (!prefs.getBoolean(ENABLED, false)) return result;
        result.status = "Немає доступу Android";
        if (!allowed(context)) return result;
        result.status = "Немає подій Android";
        var zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        long from = today.minusDays(8).atStartOfDay(zone).toInstant().toEpochMilli();
        var local = store(context);
        UsageTimeline timeline = new UsageTimeline(zone, context.getPackageName(), FocusTrace.read(local, sessions));
        UsageEvents events = events(context, from, now);
        if (events != null) {
            UsageEvents.Event e = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                UsageTimeline.Kind kind = switch (e.getEventType()) {
                    case UsageEvents.Event.MOVE_TO_FOREGROUND -> UsageTimeline.Kind.ENTER;
                    case UsageEvents.Event.MOVE_TO_BACKGROUND -> UsageTimeline.Kind.EXIT;
                    case UsageEvents.Event.SCREEN_INTERACTIVE -> UsageTimeline.Kind.ON;
                    case UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageTimeline.Kind.OFF;
                    case UsageEvents.Event.KEYGUARD_SHOWN -> UsageTimeline.Kind.LOCK;
                    case UsageEvents.Event.KEYGUARD_HIDDEN -> UsageTimeline.Kind.UNLOCK;
                    case UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> UsageTimeline.Kind.RESET;
                    default -> null;
                };
                if (kind != null) timeline.accept(e.getTimeStamp(), kind, e.getPackageName());
            }
            timeline.finish(now);
        }
        // Android retains raw events for only a short time. Persist completed days, never events.
        var edit = local.edit();
        LocalDate oldest = today.minusDays(LadAnalytics.HISTORY);
        String prefix = "day/" + zone.getId() + "/";
        for (var entry : local.getAll().entrySet()) {
            String key = entry.getKey();
            if (!(entry.getValue() instanceof String raw)) { edit.remove(key); continue; }
            if (key.startsWith("work/")) {
                JSONArray a = FocusTrace.array(raw);
                if (a.length() == 0 || a.optLong(a.length() - 1) < from) edit.remove(key);
                continue;
            }
            if (!key.startsWith("day/")) continue;
            if (!key.startsWith(prefix) || key.compareTo(prefix + oldest) < 0) { edit.remove(key); continue; }
            try {
                LocalDate date = LocalDate.parse(key.substring(prefix.length()));
                if (date.isBefore(today)) result.days.put(date, decode(raw));
            } catch (JSONException | DateTimeException bad) { edit.remove(key); }
        }
        result.days.putAll(timeline.days);
        Map<String,Boolean> known = new HashMap<>();
        for (var entry : result.days.entrySet()) {
            UsageTimeline.Day d = entry.getValue();
            if (details || timeline.days.containsKey(entry.getKey())) {
                for (String pkg : d.apps.keySet()) {
                    boolean fun = known.computeIfAbsent(pkg, p -> result.describe(context, prefs, p));
                    if (fun && timeline.days.containsKey(entry.getKey())) d.entertainment += d.apps.get(pkg);
                }
            }
            if (entry.getKey().isBefore(today) && timeline.days.containsKey(entry.getKey()))
                edit.putString(prefix + entry.getKey(), encode(d));
        }
        synchronized (DigitalBalance.class) {
            if (!new LadData(context).local.getBoolean(ENABLED, false) || !allowed(context)) return new DigitalBalance();
            edit.apply();
        }
        if (!result.days.isEmpty()) result.status = "";
        return result;
    }

    private boolean describe(Context context, SharedPreferences prefs, String pkg) {
        AppDescription description = applicationDescription(context, prefs, pkg);
        names.put(pkg, description.label());
        if (description.entertainment()) entertainment.add(pkg);
        return description.entertainment();
    }

    private static synchronized AppDescription applicationDescription(Context context, SharedPreferences prefs, String pkg) {
        if (!prefs.getBoolean(ENABLED, false)) return new AppDescription(pkg, false);
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        long now = android.os.SystemClock.elapsedRealtime();
        if (now >= descriptionsExpireAt || !Objects.equals(locale, descriptionLocale)) {
            APP_DESCRIPTIONS.clear();
            descriptionLocale = locale;
            descriptionsExpireAt = now + java.util.concurrent.TimeUnit.MINUTES.toMillis(30);
        }
        AppDescription cached = APP_DESCRIPTIONS.get(pkg);
        if (cached != null) return cached;
        try {
            var pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            boolean entertainment = info.category == ApplicationInfo.CATEGORY_GAME
                || info.category == ApplicationInfo.CATEGORY_VIDEO || info.category == ApplicationInfo.CATEGORY_AUDIO;
            var description = new AppDescription(pm.getApplicationLabel(info).toString(), entertainment);
            APP_DESCRIPTIONS.put(pkg, description);
            return description;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException hidden) {
            return new AppDescription(pkg, false);
        }
    }

    static String encode(UsageTimeline.Day d) {
        return new JSONArray().put(d.screen).put(d.switches).put(d.entertainment).put(d.focus)
            .put(d.other).put(new JSONObject(d.apps)).toString();
    }

    static UsageTimeline.Day decode(String raw) throws JSONException {
        var a = new JSONArray(raw);
        var d = new UsageTimeline.Day();
        d.screen = a.getLong(0);
        d.switches = a.getInt(1);
        d.entertainment = a.getLong(2);
        d.focus = a.getLong(3);
        d.other = a.getLong(4);
        JSONObject apps = a.getJSONObject(5);
        for (Iterator<String> it = apps.keys(); it.hasNext();) {
            String pkg = it.next();
            d.apps.put(pkg, apps.getLong(pkg));
        }
        return d;
    }
}

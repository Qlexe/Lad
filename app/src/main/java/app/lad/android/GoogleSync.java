package app.lad.android;

import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.json.JSONArray;
import org.json.JSONObject;

final class GoogleSync {
    private static final DateTimeFormatter EVENT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT);
    private GoogleSync() {}

    record Tasks(JSONArray lists, Map<String, JSONArray> tasks) {}
    record Calendar(JSONArray calendars, JSONArray events, Map<String, JSONArray> extraEvents) {}
    record Snapshot(long savedAt, JSONArray lists, Map<String, JSONArray> tasks, String selectedList,
                    JSONArray calendars, JSONArray events, Map<String, JSONArray> extraEvents,
                    String selectedCalendar, String loadedCalendar, LocalDate from, LocalDate to) {}

    static Map<String, JSONArray> eventFeeds(Set<String> visible, String loadedId, JSONArray events,
                                             Map<String, JSONArray> extraEvents) {
        Map<String, JSONArray> feeds = new LinkedHashMap<>();
        for (String id : visible) {
            JSONArray feed = id.equals(loadedId) ? events : extraEvents.get(id);
            if (feed != null) feeds.put(id, feed);
        }
        return feeds;
    }

    static Tasks readTasks(GoogleApi api) throws Exception {
        JSONArray loaded = api.taskLists();
        Map<String, JSONArray> result = new LinkedHashMap<>();
        for (int i = 0; i < loaded.length(); i++) {
            String id = loaded.getJSONObject(i).getString("id");
            result.put(id, api.tasks(id));
        }
        return new Tasks(loaded, result);
    }

    static Calendar readCalendar(GoogleApi api, LocalDate base, String calendarId, String defaultId,
                                 Set<String> visible) throws Exception {
        JSONArray cals = api.calendars();
        ZoneId zone = ZoneId.systemDefault();
        String timeMin = GoogleSync.eventTime(base.minusDays(37).atStartOfDay(zone));
        String timeMax = GoogleSync.eventTime(base.plusDays(38).atStartOfDay(zone));
        JSONArray events = api.calendarEvents(calendarId, timeMin, timeMax);
        Map<String, JSONArray> extraEvents = new LinkedHashMap<>();
        for (String id : visible) {
            boolean isDefault = id.equals(defaultId);
            if ("primary".equals(calendarId)) {
                for (int i = 0; i < cals.length(); i++) {
                    JSONObject calendar = cals.optJSONObject(i);
                    if (calendar != null && calendar.optBoolean("primary") && id.equals(calendar.optString("id"))) {
                        isDefault = true;
                        break;
                    }
                }
            }
            if (!isDefault) extraEvents.put(id, api.calendarEvents(id, timeMin, timeMax));
        }
        return new Calendar(cals, events, extraEvents);
    }

    static String eventTime(ZonedDateTime dt) {
        return dt.format(EVENT_TIME);
    }

    static final class Cache {
        private static final AppExecutors.Serial IO = new AppExecutors.Serial(AppExecutors.IO);
        private final Supplier<File> directory;

        Cache(Supplier<File> directory) { this.directory = directory; }

        void save(Snapshot snapshot) {
            try {
                byte[] payload = encode(snapshot).toString().getBytes(StandardCharsets.UTF_8);
                AtomicFile file = file();
                IO.execute(() -> {
                    FileOutputStream stream = null;
                    try {
                        stream = file.startWrite();
                        stream.write(payload);
                        file.finishWrite(stream);
                    } catch (Exception error) {
                        if (stream != null) file.failWrite(stream);
                        Log.w("LadCache", "saveSyncCache", error);
                    }
                });
            } catch (Exception error) {
                Log.w("LadCache", "serializeSyncCache", error);
            }
        }

        void read(boolean tasksWas, boolean calendarWas, Consumer<Snapshot> ready) {
            AtomicFile file = file();
            IO.execute(() -> {
                try {
                    JSONObject cache = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
                    ready.accept(decode(cache, tasksWas, calendarWas));
                } catch (java.io.FileNotFoundException missing) {
                    // A first sync has not written a cache yet.
                } catch (Exception error) {
                    Log.w("LadCache", "restoreSyncCache", error);
                }
            });
        }

        private AtomicFile file() {
            return new AtomicFile(new File(directory.get(), "sync_cache.json"));
        }

        static JSONObject encode(Snapshot snapshot) throws org.json.JSONException {
            JSONObject cache = new JSONObject();
            cache.put("savedAt", snapshot.savedAt());
            cache.put("lists", snapshot.lists());
            cache.put("tasks", new JSONObject(snapshot.tasks()));
            cache.put("selectedList", snapshot.selectedList());
            cache.put("calendars", snapshot.calendars());
            cache.put("calendarEvents", snapshot.events());
            cache.put("extraCalendarEvents", new JSONObject(snapshot.extraEvents()));
            cache.put("selectedCalendar", snapshot.selectedCalendar());
            cache.put("loadedCalendar", snapshot.loadedCalendar());
            cache.put("loadedCalendarFrom", snapshot.from() == null ? "" : snapshot.from().toString());
            cache.put("loadedCalendarTo", snapshot.to() == null ? "" : snapshot.to().toString());
            return cache;
        }

        static Snapshot decode(JSONObject cache, boolean tasksWas, boolean calendarWas) {
            long savedAt = cache.optLong("savedAt");
            JSONArray cachedLists = tasksWas ? cache.optJSONArray("lists") : null;
            Map<String, JSONArray> cachedTasks = readFeeds(tasksWas ? cache.optJSONObject("tasks") : null);
            String savedList = cache.optString("selectedList", "");
            JSONArray cachedCalendars = calendarWas ? cache.optJSONArray("calendars") : null;
            JSONArray cachedEvents = calendarWas ? cache.optJSONArray("calendarEvents") : null;
            Map<String, JSONArray> cachedExtraEvents = readFeeds(calendarWas ? cache.optJSONObject("extraCalendarEvents") : null);
            String savedCalendar = cache.optString("selectedCalendar", "");
            String loaded = cache.optString("loadedCalendar", "");
            String from = cache.optString("loadedCalendarFrom", "");
            String to = cache.optString("loadedCalendarTo", "");
            LocalDate fromDate = !loaded.isEmpty() && !from.isEmpty() && !to.isEmpty() ? LocalDate.parse(from) : null;
            LocalDate toDate = fromDate != null ? LocalDate.parse(to) : null;
            return new Snapshot(savedAt, cachedLists, cachedTasks, savedList, cachedCalendars, cachedEvents,
                cachedExtraEvents == null ? Map.of() : cachedExtraEvents,
                savedCalendar, loaded, fromDate, toDate);
        }

        private static Map<String, JSONArray> readFeeds(JSONObject object) {
            if (object == null) return null;
            Map<String, JSONArray> feeds = new LinkedHashMap<>();
            var keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONArray feed = object.optJSONArray(key);
                if (feed != null) feeds.put(key, feed);
            }
            return feeds;
        }
    }
}

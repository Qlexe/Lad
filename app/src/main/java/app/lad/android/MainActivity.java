package app.lad.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.app.AlarmManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    // Палітра заповнюється з ролей Material 3 у applyMaterialPalette(); значення нижчі — запасні.
    int INK = 0xFF20332B;
    int GREEN = 0xFF2D624C;
    int MUTED = 0xFF516559;
    int PAPER = 0xFFF7F5EB;
    int WHITE = 0xFFFFFEF8;
    int SOFT = 0xFFE7EEDC;
    int ON_PRIMARY = 0xFFFFFFFF;
    int ON_SOFT = 0xFF20332B;
    int OUTLINE = 0xFF798679;
    private static final int OAUTH = 104;
    private static final Locale UK = Locale.forLanguageTag("uk-UA");
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", UK);
    private static final java.time.format.DateTimeFormatter DISTRACTION_TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] TABS = {"Сьогодні", "Звички", "Завдання", "Фокус", "Налаштування", "Категорії", "Календар", "ШІ", "Статистика", "Щоденник"};
    private static final int[] NAV_ICONS = {R.drawable.lad_today, R.drawable.lad_habits, R.drawable.lad_tasks,
        R.drawable.lad_focus, R.drawable.lad_settings, R.drawable.lad_categories, R.drawable.lad_calendar, R.drawable.lad_star,
        R.drawable.lad_stats, R.drawable.lad_book};
    final LadAi ai = new LadAi(this);
    final LadSpeech speech = new LadSpeech(this);
    final Handler handler = new Handler(Looper.getMainLooper());
    private final AppExecutors.Serial network = new AppExecutors.Serial(AppExecutors.NETWORK);
    private final GoogleSync.Cache syncCache = new GoogleSync.Cache(() -> getFilesDir());
    final Map<String, JSONArray> tasks = new LinkedHashMap<>();
    JournalMic journalMic;
    final java.util.Set<android.app.Dialog> privateDialogs = new java.util.HashSet<>();
    JournalUi diary;
    void journalAuth(Runnable action) { settingsUi.authenticateJournal(action); }
    void journalDate(LocalDate day) {
        openingJournalDate = true;
        selectedDay = LocalDate.now().equals(day) ? null : day;
        scrollMemory.remove(6);
        navigate(6);
    }
    Map<LocalDate,ArrayList<DayScheduleUi.Entry>> journalRange(LocalDate from,LocalDate until) {
        return buildScheduleEntries(from,until,true);
    }
    ArrayList<DayScheduleUi.Entry> journalContext(LocalDate day) {
        return buildScheduleEntries(day,day,true).get(day);
    }
    private record ScheduleKey(LocalDate day, String search) {}
    private final Map<ScheduleKey, ArrayList<DayScheduleUi.Entry>> scheduleEntryCache = new LinkedHashMap<>();
    private final CalendarUi calendarUi = new CalendarUi(this);
    View tomorrowAction;
    LadPlanner planner;

    private void openPlan(Intent intent) {
        String date = intent.getStringExtra("planDate");
        if (date == null || settingsUi.locked()) return;
        LocalDate now = LocalDate.now();
        for (LocalDate day : java.util.List.of(now, now.plusDays(1))) {
            if (day.toString().equals(date)) {
                intent.removeExtra("planDate");
                LadPlanner.open(this, day, false);
                return;
            }
        }
    }

    void finishDayPlan() {
        clearScheduleEntryCache();
        if (screen == 0 && !isDestroyed() && !isFinishing()) render();
    }
    private record TaskKey(String list, String id) {}
    private final Map<TaskKey, Boolean> pendingTaskStatus = new LinkedHashMap<>();
    private final TasksUi tasksUi = new TasksUi(this);
    JSONArray lists = new JSONArray();
    private String selectedList = "";
    private String tasksMessage = "Підключи Google Tasks, щоб бачити свої списки.";
    private JSONArray calendars = new JSONArray();
    private JSONArray calendarEvents = new JSONArray();
    private Map<String, JSONArray> extraCalendarEvents = Collections.emptyMap();

    private java.util.Set<String> visibleEventCalendars() {
        return prefs().getStringSet("visibleEventCalendars",
            Collections.singleton(calendarPreferenceId(selectedCalendar)));
    }

    private boolean calendarFilterLoaded() {
        var visible = visibleEventCalendars();
        return eventFeeds(visible).size() == visible.size();
    }

    private Map<String, JSONArray> eventFeeds(java.util.Set<String> visible) {
        return GoogleSync.eventFeeds(visible, calendarPreferenceId(loadedCalendar), calendarEvents, extraCalendarEvents);
    }
    private String loadedCalendar = "";
    private LocalDate loadedCalendarFrom;
    private LocalDate loadedCalendarTo;
    private long tasksLoadedAt;
    private long calendarLoadedAt;
    private String selectedCalendar = "primary";
    private String calendarMessage = "Підключи Google Календар, щоб бачити й додавати події.";
    private LadData store;
    JSONObject data;
    void clearJournalSearch() { if (screen==9) search=""; }
    int journalScreen() {return screen;}
    private int screen;
    boolean showingFocus() { return screen == 3 && !fullscreen; }
    boolean showingAiChat() { return screen == 7 && hasWindowFocus(); }
    private boolean fullscreen;
    private boolean busy;
    private boolean tasksConnected;
    private boolean calendarBusy;
    private boolean calendarConnected;
    // Пам'ять прокрутки: не скидати позицію списку при перебудові екрана.
    private ScrollView activeScroll;
    private TabSwipeLayout shellContainer;
    private LinearLayout shellRoot;
    private LinearLayout shellHeaderSlot;
    private ScrollView shellScroll;
    private LinearLayout shellBody;
    private LinearLayout shellDockSlot;
    private FrameLayout shellNavSlot;
    private LinearLayout shellNavRow;
    private ImageButton shellFab;
    private boolean shellAttached;
    private boolean lastInsetsAi;
    private int lastShellPalette;
    private String lastHeaderKey = "";
    private int[] lastNavTabs;
    private int lastNavWidth;
    private int lastNavPalette;
    private View[] navItemViews = new View[0];
    private FrameLayout[] navPillViews = new FrameLayout[0];
    private ImageView[] navIconViews = new ImageView[0];
    private TextView[] navCaptionViews = new TextView[0];
    private int lastFabPalette;
    private boolean lastFabBound;
    private android.widget.HorizontalScrollView tabBar;
    private int tabBarScrollX;
    private final Map<Integer, Integer> scrollMemory = new java.util.HashMap<>();
    // Повторний Google-синк при відкритті вкладки — не частіше ніж раз на 5 хвилин.
    private static final long SYNC_TTL = 5 * 60_000L;
    private static final int QUICK_MIC_PERMISSION = 745;
    private boolean current;
    private boolean resumeAfterStop;
    private boolean firstResume = true;
    private boolean openingJournalDate;
    private boolean resumeUiDirty;
    private LocalDate suggestionsDay;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener resumeChanges =
        (preferences, key) -> { if (!current) resumeUiDirty = true; };
    private TextView clock;
    private Button startPause;
    private Button distractionButton;
    private TextView focusStatus;
    private Consumer<String> pendingAuthorization;
    private Consumer<String> failedAuthorization;
    private String requestedScope;
    private LocalDate displayDay;
    private LocalDate selectedDay;
    Glass glass;
    private int currentSky = -1;
    private boolean expandedDay;
    private boolean berry;
    boolean darkTheme() { return berry; }
    final QuickVoiceController quickVoice = new QuickVoiceController(this);
    private EditText quickVoiceTarget;
    private ImageButton quickMicButton;
    private final java.util.ArrayList<ImageButton> voiceMicButtons = new ArrayList<>();
    HabitUi habitsUi;
    DailyFocus dailyFocus;
    private LadSettings settingsUi;
    // Пакетний доступ: картка «Розклад дня» (LadSchedule) малює графік світла через PowerUi.
    PowerUi powerUi;
    app.lad.android.weather.Forecast forecast;
    private app.lad.android.weather.WeatherStore.Watch weatherWatch;
    private Runnable redrawWeather;
    private boolean weatherExpired;
    private String search = "";
    private FocusDial focusDial;
    private LinearLayout eveningPlanner;
    private EditText eveningTaskInput;
    private Button eveningAdd;
    private String eveningDraft = "";
    private boolean eveningSaving;
    private long displayedFocusSecond = -1;
    private final Rect timerVisibleBounds = new Rect();
    private Runnable geoGranted;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (shellAttached) {
                updateSky();
                dailyFocus.tickCard();
            }
            if (screen == 6 && calendarUi.updateToday()) render();
            if (screen == 0 && !fullscreen) {
                ZonedDateTime now = ZonedDateTime.now();
                if (selectedDay == null && !now.toLocalDate().equals(displayDay)) render();
                if (!weatherExpired && forecast != null && forecast.stale(now.toEpochSecond())) {
                    weatherExpired = true;
                    if (redrawWeather != null) redrawWeather.run();
                }
                updateEveningPlanner(now.toLocalTime());
            }
            powerUi.tick();
            checkFocusDeadline();
            updateClock();
            habitsUi.tickTimers();
            scheduleTicker();
        }
    };

    private void scheduleTicker() {
        handler.removeCallbacks(ticker);
        if (!current) return;
        boolean timerVisible = fullscreen || screen == 3 || habitsUi.hasVisibleTimers()
            || ((screen == 0 || screen == 1) && !store.local.getString("focusHabit", "").isEmpty());
        long delay;
        if (focusRunning() && timerVisible) {
            delay = 250L;
        } else {
            long now = System.currentTimeMillis();
            long deadline = store.local.getLong(FocusAlarm.DEADLINE, 0);
            long toMinute = 60_000L - (now % 60_000L) + 50L;
            if (deadline > now && deadline - now < toMinute) delay = deadline - now + 50L;
            else delay = Math.max(1000L, toMinute);
        }
        handler.postDelayed(ticker, delay);
    }

    @Override public void onCreate(Bundle state) {
        store = new LadData(this);
        glass = new Glass(this);
        settingsUi = new LadSettings(this, store, this::toggleCloudBackup, this::manualBackup, this::restoreBackup,
            this::notificationSettings, this::alarmSettings, this::confirmRestore);
        berry = settingsUi.configureAppearance();
        super.onCreate(state);
        applyMaterialPalette();
        habitsUi = new HabitUi(this);
        powerUi = new PowerUi(this);
        data = store.read();
        dailyFocus = new DailyFocus(this);
        diary = new JournalUi(this);
        diary.store.migrate(data);
        if (state != null) {
            screen = state.getInt("screen", 0);
            if (screen == 10) screen = 9;
            settingsUi.restorePage(state.getInt("settingsPage", 0));
        }
        if (getIntent().getBooleanExtra("focus", false)) screen = 3;
        HabitReminder.scheduleAsync(this);
        restoreSyncCacheAsync();
        render();
        store.local.registerOnSharedPreferenceChangeListener(resumeChanges);
        if (getIntent().getBooleanExtra("power", false)) powerUi.open();
        if (store.local.getBoolean("tasksConnected", false) || store.local.getBoolean("calendarConnected", false)) {
            refreshGoogle(false);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        settingsUi.onStart();
        weatherWatch = new app.lad.android.weather.WeatherStore.Watch(this, value -> {
            forecast = value;
            if (shellAttached) updateSky();
            weatherExpired = value != null && value.stale(System.currentTimeMillis()/1000);
            if (redrawWeather != null) redrawWeather.run();
        });
    }

    @Override protected void onStop() {
        speech.stop();
        ai.cancelRecording();
        quickVoice.stopQuickVoice();
        if (journalMic != null) journalMic.stopSession();
        resumeAfterStop = true;
        diary.stop();
        if (weatherWatch != null) weatherWatch.close();
        settingsUi.onStop();
        super.onStop();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == app.lad.android.weather.WeatherUi.LOCATION_REQUEST) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                app.lad.android.weather.WeatherUi.automatic(this);
            else toast("Місто можна обрати вручну в налаштуваннях погоди.");
            return;
        }
        if (requestCode == 109) PlanAlerts.checkAsync(this);
        if (requestCode == QuickVoiceController.QUICK_MIC_PERMISSION) {
            quickVoice.onRequestPermissionResult(requestCode, results, quickVoiceTarget);
            return;
        }
        if (requestCode == 871) { diary.media.permission(results.length > 0 && results[0] == 0); return; }
        if (requestCode == JournalMic.PERMISSION && journalMic != null) {
            journalMic.permission(results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
        }
        if (requestCode == LadAi.VOICE_PERMISSION && screen == 7) {
            ai.onVoicePermission(results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
        }
        if (requestCode == LadGeofence.PERMISSION) {
            Runnable granted = geoGranted;
            geoGranted = null;
            if (granted != null) {
                if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) granted.run();
                else toast("Без дозволу на локацію гео-нагадування не працюють.");
            }
        }
    }

    /** Просить дозвіл точної локації й викликає callback, коли він є. */
    void requestGeoPermission(Runnable granted) {
        geoGranted = granted;
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Runnable ready = geoGranted;
            geoGranted = null;
            ready.run();
            return;
        }
        requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION}, LadGeofence.PERMISSION);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("screen", screen);
        state.putInt("settingsPage", settingsUi.savePage());
        super.onSaveInstanceState(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openPlan(intent);
        if (intent.getBooleanExtra("power", false)) powerUi.open();
        if (screen == 7 && (intent.getBooleanExtra("habitsToday", false) || intent.getBooleanExtra("focus", false))) {
            ai.cancelRecording();
        }
        if (intent.getBooleanExtra("habitsToday", false)) {
            screen = 0;
            selectedDay = null;
            render();
        }
        if (intent.getBooleanExtra("focus", false)) {
            screen = 3;
            render();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        boolean diaryIntent = getIntent().hasExtra("diaryTab");
        if (diaryIntent) {
            screen = getIntent().getBooleanExtra("diaryTab",false) ? 8 : 9;
            if (screen == 8) diary.stats.tab = 3;
            getIntent().removeExtra("diaryTab");
            int action = getIntent().getIntExtra("diaryAction",-1);
            getIntent().removeExtra("diaryAction");
            if (action==0 || action==2) handler.post(() -> {
                if (!settingsUi.locked()) editJournal(LocalDate.now());
            });
        }
        current = true;
        if (getIntent().getBooleanExtra("thoughtShelf", false)) {
            getIntent().removeExtra("thoughtShelf");
            handler.post(() -> { if (assistantReady()) ai.thoughtShelf(); });
        }
        if (store.local.getLong(FocusAlarm.DEADLINE, 0) > 0
                || store.local.getLong(FocusAlarm.UP_START, 0) > 0) {
            FocusAlarm.restore(this, store.local);
        }
        if (firstResume || resumeAfterStop) FocusTrace.scan(this);
        if (firstResume || resumeAfterStop) powerUi.refreshIfDue();
        LocalDate today = LocalDate.now();
        if (assistantReady() && (resumeUiDirty || !today.equals(suggestionsDay))) {
            suggestionsDay = today;
            handler.post(this::warmAssistantSuggestions);
        }
        boolean journalNeedsRefresh = (screen == 0 || screen == 6 || screen == 8 || screen == 9)
            && prefs().getBoolean("journalLock", false);
        if (diaryIntent || resumeUiDirty || (resumeAfterStop && (journalNeedsRefresh || screen == 8))) {
            clearScheduleEntryCache();
            render();
        }
        openPlan(getIntent());
        resumeUiDirty = false;
        resumeAfterStop = false;
        firstResume = false;
        handler.removeCallbacks(ticker);
        ticker.run();
    }

    @Override protected void onPause() {
        current = false;
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    @Override protected void onDestroy() {
        store.local.unregisterOnSharedPreferenceChangeListener(resumeChanges);
        quickVoice.stopVoiceAnims();
        speech.close();
        ai.close();
        if (planner != null) planner.dismiss();
        settingsUi.close();
        powerUi.close();
        dailyFocus.close();
        network.shutdownNow();
        super.onDestroy();
    }

    private Runnable refreshTodayContent;

    void render() {
        if (tabBar != null) tabBarScrollX = tabBar.getScrollX();
        dailyFocus.clearCard();
        redrawWeather = null;
        refreshTodayContent = null;
        refreshTodayLists = null;
        fullscreen = false;
        if (activeScroll != null) scrollMemory.put(screen, activeScroll.getScrollY());
        activeScroll = null;
        tomorrowAction = null;
        eveningPlanner = null;
        eveningTaskInput = null;
        eveningAdd = null;
        clock = null;
        displayedFocusSecond = -1;
        focusDial = null;
        startPause = null;
        distractionButton = null;
        focusStatus = null;
        if (settingsUi.blockIfLocked()) {
            shellAttached = false;
            for (var dialog : new ArrayList<>(privateDialogs)) dialog.dismiss();
            if (planner != null) planner.dismiss();
            return;
        }
        if (getIntent().hasExtra("planDate")) handler.post(() -> openPlan(getIntent()));
        if (prefs().getBoolean("journalLock",false) && (screen==9 || screen==0 || screen==6 || screen==8))
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        displayDay = selectedDay == null ? LocalDate.now() : selectedDay;

        int palette = java.util.Objects.hash(PAPER, WHITE, SOFT, ON_SOFT, MUTED, GREEN, ON_PRIMARY, INK, OUTLINE);
        ensureShell(palette);
        updateSky();

        String headerKey = screen + "|" + palette + "|" + search.isEmpty() + "|"
            + (glass.enabled && screen == 6 && calendarConnected) + "|"
            + (screen == 9 && diary.locked()) + "|"
            + (screen == 7 && LadAi.credentials(this).getBoolean("showThoughts", true));
        if (!headerKey.equals(lastHeaderKey)) {
            shellHeaderSlot.removeAllViews();
            if (screen == 7) ai.header(shellHeaderSlot);
            else header(shellHeaderSlot);
            lastHeaderKey = headerKey;
        }

        int bottomPad = dp(screen == 7 ? 12 : 88);
        if (shellBody.getPaddingBottom() != bottomPad) {
            shellBody.setPadding(dp(16), dp(10), dp(16), bottomPad);
        }
        shellBody.removeAllViews();
        shellBody.setGravity(Gravity.NO_GRAVITY);
        shellDockSlot.removeAllViews();
        shellDockSlot.setVisibility(screen == 7 ? View.VISIBLE : View.GONE);

        if (!search.isEmpty()) {
            Button filter = action("Пошук · " + search + "  ×", () -> { search = ""; render(); });
            filter.setContentDescription("Очистити пошук: " + search);
            shellBody.addView(filter);
        }
        switch (screen) {
            case 0 -> today(shellBody);
            case 1 -> habitsUi.overview(shellBody, displayDay);
            case 2 -> tasksUi.render(shellBody, tasksConnected, lists, selectedList, tasks.get(selectedList));
            case 3 -> focusUi.render(shellBody, dailyFocus);
            case 4 -> settingsUi.render(shellBody);
            case 5 -> LadCategories.render(this, shellBody, category -> {
                habitsUi.showCategory(category);
                navigate(1);
            });
            case 6 -> calendarUi.render(shellBody, displayDay);
            case 7 -> {
                shellBody.addView(action("Рефлексія за записами щоденника", () -> diary.access(() -> diary.reflection.choose(null,null,null))));
                ai.render(shellBody, shellDockSlot);
            }
            case 8 -> LadStats.render(this, shellBody);
            case 9 -> diary.render(shellBody);
            default -> throw new IllegalStateException("Unknown screen");
        }

        activeScroll = shellScroll;
        int initialScroll = screen == 7 ? Integer.MAX_VALUE : scrollMemory.getOrDefault(screen, 0);
        shellScroll.scrollTo(0, 0);
        if (initialScroll > 0) {
            // Restore the position after layout and before the first visible frame.
            androidx.core.view.OneShotPreDrawListener.add(shellScroll, () ->
                shellScroll.scrollTo(0, Math.min(initialScroll, shellBody.getHeight())));
        }

        if (screen == 4) {
            shellNavSlot.setVisibility(View.GONE);
            shellFab.setVisibility(View.GONE);
        } else {
            shellNavSlot.setVisibility(View.VISIBLE);
            updateNavigation(palette);
            boolean showFab = screen != 3 && screen != 7 && screen != 8 && (!glass.enabled || screen != 6);
            shellFab.setVisibility(showFab ? View.VISIBLE : View.GONE);
            if (showFab) {
                shellFab.setContentDescription(screen == 9 ? "Новий запис у щоденнику" : "Додати");
                if (!lastFabBound || lastFabPalette != palette) {
                    shellFab.setImageTintList(ColorStateList.valueOf(ON_PRIMARY));
                    shellFab.setBackground(glass.enabled ? glass.press(shape(GREEN, 100)) : shape(GREEN, 16));
                    lastFabPalette = palette;
                    lastFabBound = true;
                }
            }
        }
        showShell();
    }

    private void ensureShell(int palette) {
        if (shellContainer == null) {
            shellRoot = column();
            shellContainer = new TabSwipeLayout(this, step -> adjacentTab(step) >= 0, this::swipeTab);
            shellContainer.addView(shellRoot, new FrameLayout.LayoutParams(-1, -1));
            shellHeaderSlot = column();
            shellRoot.addView(shellHeaderSlot, new LinearLayout.LayoutParams(-1, -2));

            shellScroll = new ScrollView(this);
            shellContainer.setPage(shellScroll);
            shellScroll.setFillViewport(true);
            shellBody = column();
            shellBody.setPadding(dp(16), dp(10), dp(16), dp(88));
            shellScroll.addView(shellBody);
            shellRoot.addView(shellScroll, new LinearLayout.LayoutParams(-1, 0, 1));

            shellDockSlot = column();
            shellRoot.addView(shellDockSlot, new LinearLayout.LayoutParams(-1, -2));

            shellNavSlot = new FrameLayout(this);
            shellRoot.addView(shellNavSlot, new LinearLayout.LayoutParams(-1, -2));

            shellFab = plusButton("Додати", this::onAddFabClicked);
            shellFab.setElevation(dp(6));
            FrameLayout.LayoutParams fabParams = new FrameLayout.LayoutParams(dp(56), dp(56));
            fabParams.gravity = Gravity.BOTTOM | Gravity.END;
            fabParams.setMargins(0, 0, dp(18), dp(glass.enabled ? 96 : 80));
            shellContainer.addView(shellFab, fabParams);

            ViewCompat.setOnApplyWindowInsetsListener(shellContainer, (view, insets) -> {
                boolean aiMode = screen == 7;
                int imeType = WindowInsetsCompat.Type.ime();
                if (aiMode) {
                    shellNavSlot.setVisibility(insets.isVisible(imeType) ? View.GONE : View.VISIBLE);
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                    int bottom = aiMode ? Math.max(bars.bottom, insets.getInsets(imeType).bottom) : bars.bottom;
                    applyContentInsets(view, bars.left, bars.top, bars.right, bottom);
                }
                return insets;
            });
            shellScroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (screen == 7 && shellNavSlot.getVisibility() == View.GONE
                    && bottom - top < oldBottom - oldTop && shellBody.getHeight() > 0) {
                    shellScroll.scrollTo(0, shellBody.getHeight());
                }
            });
            lastShellPalette = -1;
        }
        if (lastShellPalette != palette) {
            shellContainer.setBackgroundColor(PAPER);
            currentSky = -1;
            lastShellPalette = palette;
            lastHeaderKey = "";
            lastNavPalette = -1;
            lastFabBound = false;
        }
    }

    private void updateSky() {
        if (!glass.enabled || glass.strength == 0) return;
        int sky = glass.sky();
        if (sky != currentSky) {
            shellContainer.setBackground(new Glass.Lake(sky));
            currentSky = sky;
        }
    }

    private void moreTabs() {
        int[] tabs = navigationItems();
        String[] names = new String[tabs.length - 4];
        for (int i = 0; i < names.length; i++) names[i] = TABS[tabs[i+4]];
        dialog()
            .setTitle("Ще").setItems(names, (dialog, index) -> navigate(tabs[index+4]))
            .setNegativeButton("Закрити", null).show();
    }

    private void updateNavigation(int palette) {
        int[] visibleTabs = glass.enabled ? GlassLayout.dock(navigationItems()) : navigationItems();
        int width = getResources().getDisplayMetrics().widthPixels;
        boolean rebuild = shellNavRow == null || !java.util.Arrays.equals(visibleTabs, lastNavTabs)
            || width != lastNavWidth || palette != lastNavPalette;
        if (rebuild) {
            shellNavSlot.removeAllViews();
            tabBar = null;
            shellNavRow = row();
            shellNavRow.setPadding(dp(4), dp(6), dp(4), dp(6));
            if (glass.enabled) {
                shellNavSlot.setPadding(dp(10), dp(5), dp(10), dp(7));
                shellNavRow.setBackground(glass.surface(40));
            } else shellNavRow.setBackgroundColor(WHITE);
            int captionSize = visibleTabs.length >= 6 ? 10 : 11;
            boolean scrollable = !glass.enabled && visibleTabs.length * dp(68) > width;
            navItemViews = new View[visibleTabs.length];
            navPillViews = new FrameLayout[visibleTabs.length];
            navIconViews = new ImageView[visibleTabs.length];
            navCaptionViews = new TextView[visibleTabs.length];
            for (int i = 0; i < visibleTabs.length; i++) {
                int index = visibleTabs[i];
                LinearLayout item = column();
                item.setGravity(Gravity.CENTER);
                item.setMinimumHeight(dp(64));
                boolean more = index == GlassLayout.MORE;
                String captionText = more ? "Ще" : TABS[index];
                item.setContentDescription(captionText);
                item.setOnClickListener(view -> {
                    if (more) moreTabs();
                    else if (screen != index) navigate(index);
                });

                FrameLayout pill = new FrameLayout(this);
                ImageView navIcon = icon(more ? R.drawable.lad_more : NAV_ICONS[index], MUTED);
                FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(dp(24), dp(24));
                iconParams.gravity = Gravity.CENTER;
                pill.addView(navIcon, iconParams);
                item.addView(pill, new LinearLayout.LayoutParams(visibleTabs.length >= 7 ? -1 : dp(64), dp(32)));

                space(item, 4);
                TextView caption = label(captionText, glass.enabled ? 11 : 12, MUTED, false);
                if (glass.enabled) caption.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                caption.setGravity(Gravity.CENTER_HORIZONTAL);
                caption.setSingleLine(true);
                caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.addView(caption, new LinearLayout.LayoutParams(-1, -2));

                shellNavRow.addView(item, scrollable
                    ? new LinearLayout.LayoutParams(dp(84), -2)
                    : new LinearLayout.LayoutParams(0, dp(60), 1));
                navItemViews[i] = item;
                navPillViews[i] = pill;
                navIconViews[i] = navIcon;
                navCaptionViews[i] = caption;
            }
            if (scrollable) {
                android.widget.HorizontalScrollView bar = new android.widget.HorizontalScrollView(this);
                bar.setHorizontalScrollBarEnabled(false);
                bar.addView(shellNavRow);
                shellNavSlot.addView(bar, new FrameLayout.LayoutParams(-1, -2));
                tabBar = bar;
            } else {
                shellNavSlot.addView(shellNavRow, new FrameLayout.LayoutParams(-1, -2));
            }
            lastNavTabs = visibleTabs;
            lastNavWidth = width;
            lastNavPalette = palette;
        }
        View selectedItem = null;
        for (int i = 0; i < visibleTabs.length; i++) {
            boolean selected = screen == visibleTabs[i] || (visibleTabs[i] == GlassLayout.MORE
                && java.util.Arrays.stream(visibleTabs).noneMatch(tab -> tab == screen));
            int tint = selected ? ON_SOFT : MUTED;
            if (navItemViews[i].isSelected() != selected || rebuild) {
                navItemViews[i].setSelected(selected);
                if (glass.enabled) {
                    GradientDrawable pill = shape(selected ? SOFT : Color.TRANSPARENT, 100);
                    if (selected) pill.setStroke(dp(1), 0x62c9fff4);
                    navItemViews[i].setBackground(glass.press(pill));
                } else navPillViews[i].setBackground(shape(selected ? SOFT : Color.TRANSPARENT, 100));
                navIconViews[i].setImageTintList(ColorStateList.valueOf(tint));
                navCaptionViews[i].setTextColor(tint);
                navCaptionViews[i].setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            }
            if (selected) selectedItem = navItemViews[i];
        }
        if (tabBar != null) {
            android.widget.HorizontalScrollView bar = tabBar;
            View selectedTab = selectedItem;
            int previousX = tabBarScrollX;
            androidx.core.view.OneShotPreDrawListener.add(bar, () -> {
                int x = previousX;
                if (selectedTab != null) {
                    if (selectedTab.getLeft() < x) x = selectedTab.getLeft();
                    else if (selectedTab.getRight() > x + bar.getWidth())
                        x = selectedTab.getRight() - bar.getWidth();
                }
                bar.scrollTo(x, 0);
            });
        }
    }

    private void showShell() {
        boolean modeChanged = lastInsetsAi != (screen == 7);
        lastInsetsAi = screen == 7;
        if (!shellAttached) {
            setContentView(shellContainer);
            shellAttached = true;
            systemBars(false);
            ViewCompat.requestApplyInsets(shellContainer);
        } else if (modeChanged) {
            ViewCompat.requestApplyInsets(shellContainer);
        }
        scheduleTicker();
    }

    private static void applyContentInsets(View view, int left, int top, int right, int bottom) {
        if (left != view.getPaddingLeft() || top != view.getPaddingTop()
                || right != view.getPaddingRight() || bottom != view.getPaddingBottom()) {
            view.setPadding(left, top, right, bottom);
        }
    }

    ImageButton plusButton(String name, Runnable action) {
        ImageButton button = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        button.setImageResource(R.drawable.lad_add);
        // FAB Material 3: контейнер colorPrimary, іконка colorOnPrimary.
        button.setImageTintList(ColorStateList.valueOf(ON_PRIMARY));
        button.setBackground(shape(GREEN, 16));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(13);
        button.setPadding(pad, pad, pad, pad);
        button.setContentDescription(name);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int[] navigationItems() {
        ArrayList<Integer> list = tabOrder();
        if (!prefs().getBoolean("journalTab",true)) list.remove(Integer.valueOf(9));
        if (!prefs().getBoolean("ladShowCategories", true)) list.remove(Integer.valueOf(5));
        if (!prefs().getBoolean("ladShowFocus", true)) list.remove(Integer.valueOf(3));
        if (!prefs().getBoolean("ladShowStatistics", true)) list.remove(Integer.valueOf(8));
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    private int adjacentTab(int step) {
        int[] tabs = navigationItems();
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == screen) return i + step >= 0 && i + step < tabs.length ? tabs[i + step] : -1;
        }
        return -1;
    }

    private void swipeTab(int step) {
        int target = adjacentTab(step);
        if (target < 0) return;
        navigate(target);
    }

    private ArrayList<Integer> tabOrder() {
        ArrayList<Integer> list = new ArrayList<>();
        var defaults = glass.enabled ? java.util.Arrays.stream(GlassLayout.DEFAULTS).boxed().collect(java.util.stream.Collectors.toList())
            : java.util.List.of(0, 1, 2, 6, 9, 8, 5, 3, 7);
        for (String part : prefs().getString("tabOrder", "").split(",")) {
            if (part.matches("[0-9]")) {
                int tab = Integer.parseInt(part);
                if (defaults.contains(tab) && !list.contains(tab)) list.add(tab);
            }
        }
        for (int tab : defaults) if (!list.contains(tab)) list.add(tab);
        return list;
    }

    void editTabOrder() {
        ArrayList<Integer> order = tabOrder();
        LinearLayout body = column();
        LadForm form = new LadForm(this, "Порядок вкладок", body);
        Runnable redraw = new Runnable() {
            public void run() {
                body.removeAllViews();
                for (int i = 0; i < order.size(); i++) {
                    int index = i;
                    LinearLayout line = row();
                    String name = TABS[order.get(index)];
                    line.addView(label(name, 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
                    Button up = action("↑", () -> { Collections.swap(order, index, index - 1); run(); });
                    Button down = action("↓", () -> { Collections.swap(order, index, index + 1); run(); });
                    up.setContentDescription("Перемістити вгору: " + name);
                    down.setContentDescription("Перемістити вниз: " + name);
                    up.setEnabled(index > 0);
                    down.setEnabled(index + 1 < order.size());
                    line.addView(up, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    line.addView(down, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    body.addView(line);
                }
            }
        };
        redraw.run();
        form.primary.setOnClickListener(view -> {
            prefs().edit().putString("tabOrder", android.text.TextUtils.join(",", order)).apply();
            form.dismiss();
            render();
        });
        form.show();
    }

    void pickOption(String title, String[] options, java.util.function.IntConsumer selected) {
        LinearLayout body = column();
        LadForm form = new LadForm(this, title, body);
        form.primary.setVisibility(View.GONE);
        form.secondary.setText("Закрити");
        for (int i = 0; i < options.length; i++) {
            int index = i;
            Button option = action(options[i], () -> { form.dismiss(); selected.accept(index); });
            option.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            option.setPadding(dp(14), 0, dp(14), 0);
            option.setBackground(shape(PAPER, 13));
            body.addView(option);
            space(body, 6);
        }
        form.show();
    }

    private void onAddFabClicked() {
        switch (screen) {
            case 0 -> {
                String[] options = {"Нова звичка", "Нове завдання", "Запис у щоденник", "Подія в календарі", "Система цілей"};
                pickOption("Додати", options, which -> {
                        switch (which) {
                            case 0 -> habitsUi.edit(null);
                            case 1 -> {
                                if (lists.length() > 0) taskEditor(selectedList, null);
                                else {
                                    screen = 2;
                                    render();
                                    connectGoogle();
                                }
                            }
                            case 2 -> editJournal(displayDay);
                            case 3 -> {
                                if (calendarConnected) createCalendarEventDialog();
                                else {
                                    screen = 6;
                                    render();
                                    connectGoogle();
                                }
                            }
                            case 4 -> GoalUi.open(this);
                        }
                    });
            }
            case 1 -> habitsUi.edit(null);
            case 2 -> {
                if (lists.length() > 0) taskEditor(selectedList, null);
                else connectGoogle();
            }
            case 5 -> LadCategories.edit(this, null, null);
            case 6 -> {
                if (calendarConnected) createCalendarEventDialog();
                else connectGoogle();
            }
            case 9 -> editJournal(LocalDate.now());
        }
    }

    private void header(LinearLayout root) {
        LinearLayout top = row();
        top.setPadding(dp(16), dp(9), dp(16), dp(8));
        if (screen == 4) toolbarButton(top, R.drawable.lad_chevron_left, "Назад", this::onBackPressed);
        else if (!glass.enabled) {
            ImageView badge = icon(NAV_ICONS[screen], GREEN);
            badge.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            badge.setPadding(dp(11), dp(11), dp(11), dp(11));
            badge.setBackground(shape(SOFT, 16));
            top.addView(badge, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        LinearLayout labels = column();
        labels.setPadding(dp(12), 0, 0, 0);
        TextView title = label(TABS[screen], glass.enabled ? 29 : 25, INK, true);
        if (glass.enabled) title.setAutoSizeTextTypeUniformWithConfiguration(15, 29, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setMaxLines(1);
        labels.addView(title);
        top.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (glass.enabled && screen == 6) {
            if (calendarConnected) toolbarButton(top, R.drawable.lad_filter, "Фільтри календаря", this::chooseEventCalendars);
            top.addView(iconButton(R.drawable.lad_add, "Додати подію", true, this::onAddFabClicked),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
            toolbarButton(top, R.drawable.lad_ellipsis, "Інші дії календаря", this::calendarActions);
            root.addView(top);
            return;
        }
        if (screen != 3 && screen != 4 && screen != 7 && screen != 8 && (screen!=9 || !diary.locked())) toolbarButton(top, R.drawable.lad_search,
            search.isEmpty() ? "Пошук" : "Пошук активний", this::searchDialog);
        if (screen == 2) toolbarButton(top, R.drawable.lad_google_g, "Відкрити Google Завдання", () -> openGoogleApp("com.google.android.apps.tasks"));
        if (screen == 6) toolbarButton(top, R.drawable.lad_google_g, "Відкрити Google Календар", () -> openGoogleApp("com.google.android.calendar"));
        if (screen == 9) toolbarButton(top, R.drawable.lad_google_g, "Відкрити Google Keep", () -> openGoogleApp("com.google.android.keep"));
        if (screen != 4) toolbarButton(top, R.drawable.lad_gear, "Налаштування", () -> navigate(4));
        if (glass.enabled && screen == 3) toolbarButton(top, R.drawable.lad_ellipsis, "Інші дії фокусу", this::focusActions);
        root.addView(top);
    }

    private void focusActions() {
        pickOption("Фокус", new String[]{"Звук і вібрація", "Історія сесій", "Записані думки"}, index -> {
            switch (index) {
                case 0 -> focusAlertSettings();
                case 1 -> focusHistory();
                case 2 -> dailyFocus.history(true);
            }
        });
    }

    private void calendarActions() {
        pickOption("Календар", new String[]{search.isEmpty() ? "Пошук" : "Пошук активний",
            "Відкрити Google Календар", "Налаштування"}, index -> {
                switch (index) {
                    case 0 -> searchDialog();
                    case 1 -> openGoogleApp("com.google.android.calendar");
                    case 2 -> navigate(4);
                }
            });
    }

    void openGoogleApp(String packageName) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        try {
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(intent);
                return;
            }
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // The app may have been disabled or removed after the lookup.
        }
        String fallback = switch (packageName) {
            case "com.google.android.keep" -> "https://keep.google.com/";
            case "com.google.android.calendar" -> "https://calendar.google.com/";
            default -> "https://play.google.com/store/apps/details?id=" + packageName;
        };
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(fallback)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            toast("Не вдалося відкрити сервіс Google.");
        }
    }

    void navigate(int index) {
        if (index == 6) {
            if (!openingJournalDate) selectedDay = null;
            openingJournalDate = false;
            calendarUi.reset();
            scrollMemory.remove(6);
        }
        if (index != 6) diary.returnToFeed=false;
        if (screen == 7 && index != 7) ai.cancelRecording();
        if (screen != index) {
            if (activeScroll != null) scrollMemory.put(screen, activeScroll.getScrollY());
            activeScroll = null;
            search = "";
        }
        boolean change = screen != index;
        screen = index;
        render();
        if (change && shellAttached) glass.animate(shellBody);
        // Мережеве оновлення — лише якщо дані несвіжі або їх ще немає (інакше повторний render «стрибає»).
        long now = System.currentTimeMillis();
        if ((screen == 0 || screen == 2) && tasksConnected && !busy
            && (tasks.isEmpty() || now - tasksLoadedAt >= SYNC_TTL)) refreshTasks(false);
        if ((screen == 0 || screen == 6) && calendarConnected && !calendarBusy
            && (calendarLoadedAt == 0 || now - calendarLoadedAt >= SYNC_TTL || !calendarFilterLoaded())) refreshCalendar(false);
    }

    private void searchDialog() {
        LinearLayout body = column();
        EditText value = LadForm.field(this, body, "Пошук у розділі", "Введи запит", search, false);
        LadForm form = new LadForm(this, "Пошук", body);
        form.primary.setText("Знайти");
        form.primary.setOnClickListener(view -> { search = value.getText().toString().trim(); form.dismiss(); render(); });
        if (!search.isEmpty()) {
            form.tertiary.setText("Очистити");
            form.tertiary.setVisibility(View.VISIBLE);
            form.tertiary.setOnClickListener(view -> { search = ""; form.dismiss(); render(); });
        }
        form.show();
    }

    boolean matchesSearch(String value) {
        return search.isEmpty() || value.toLowerCase(UK).contains(search.toLowerCase(UK));
    }

    void syncVoiceMics() { quickVoice.syncVoiceMics(); }
    void stopVoiceAnims() { quickVoice.stopVoiceAnims(); }
    void quickBeep(int tone) { quickVoice.quickBeep(tone); }
    static android.animation.ObjectAnimator startMicPulse(android.view.View mic) { return QuickVoiceController.startMicPulse(mic); }

    SharedPreferences prefs() { return store.local; }

    ImageView icon(int resource, int tint) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(resource);
        icon.setImageTintList(ColorStateList.valueOf(tint));
        return icon;
    }

    ImageButton iconButton(int resource, String name, boolean filled, Runnable action) {
        ImageButton button = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        button.setImageResource(resource);
        button.setImageTintList(ColorStateList.valueOf(filled ? ON_PRIMARY : GREEN));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setMinimumWidth(dp(48));
        button.setMinimumHeight(dp(48));
        button.setContentDescription(name);
        button.setTooltipText(name);
        button.setOnClickListener(view -> action.run());
        if (glass.enabled) {
            GradientDrawable surface = filled ? shape(GREEN, 100) : glass.surface(100);
            button.setBackground(new android.graphics.drawable.InsetDrawable(glass.press(surface), dp(2)));
            button.setPadding(dp(12), dp(12), dp(12), dp(12));
        }
        return button;
    }

    private void toolbarButton(LinearLayout toolbar, int resource, String name, Runnable action) {
        toolbar.addView(iconButton(resource, name, false, action), new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    private void buildEveningPlanner() {
        LinearLayout panel = card(eveningPlanner, "Вечірнє планування");
        buildReschedule(panel);
        if (selectedList.isEmpty()) {
            panel.addView(label("Підключи список завдань, щоб планувати завтра.", 14, MUTED, false));
            panel.addView(action(tasksConnected || busy ? "Оновити списки" : "Підключити Google",
                () -> { if (tasksConnected || busy) refreshTasks(true); else connectGoogle(); }));
            return;
        }

        eveningTaskInput = LadForm.field(this, panel, "Завдання на завтра", "Що потрібно зробити?", eveningDraft, false);
        eveningTaskInput.setSingleLine(true);
        eveningTaskInput.setEnabled(!eveningSaving);
        eveningTaskInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        eveningTaskInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            addEveningTask();
            return true;
        });
        eveningAdd = primary(eveningSaving ? "Збереження…" : "Додати на завтра", this::addEveningTask);
        eveningAdd.setEnabled(!eveningSaving);
        space(panel, 8);
        // Кнопка дії + мікрофон голосового вводу праворуч — як у швидкому додаванні.
        LinearLayout eveningRow = row();
        eveningRow.addView(eveningAdd, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton eveningMic = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        eveningMic.setImageResource(R.drawable.lad_chat_mic);
        eveningMic.setBackground(shape(SOFT, 100));
        eveningMic.setContentDescription("Голосовий ввід завдання на завтра");
        eveningMic.setOnClickListener(view -> quickVoice.toggleQuickVoice(eveningTaskInput));
        LinearLayout.LayoutParams eveningMicParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        eveningMicParams.setMarginStart(dp(8));
        eveningRow.addView(eveningMic, eveningMicParams);
        voiceMicButtons.add(eveningMic);
        panel.addView(eveningRow);
        eveningTaskInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                eveningDraft = text.toString();
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
    }

    private void updateEveningPlanner(LocalTime now) {
        if (tomorrowAction != null) tomorrowAction.setVisibility(now.toSecondOfDay() / 60 >=
            prefs().getInt("planTomorrowAt", 1080) ? View.VISIBLE : View.GONE);
        if (eveningPlanner == null) return;
        int visibility = now.isBefore(LadSettings.eveningStart(prefs())) ? View.GONE : View.VISIBLE;
        if (eveningPlanner.getVisibility() != visibility) eveningPlanner.setVisibility(visibility);
    }

    /** Секція «Не встиг сьогодні?»: переносить незроблені звички на завтра без шкоди для статистики. */
    private void buildReschedule(LinearLayout panel) {
        LocalDate today = LocalDate.now();
        ArrayList<JSONObject> pending = new ArrayList<>();
        JSONArray habits = data.optJSONArray("habits");
        for (int i = 0; habits != null && i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null || habit.optBoolean("archived")) continue;
            if (HabitPlan.scheduled(habit, today) && !HabitPlan.done(habit, today)) pending.add(habit);
        }
        if (pending.isEmpty()) return;
        space(panel, 12);
        panel.addView(label("Не встиг сьогодні?", 15, INK, true));
        panel.addView(label("Познач звички, які не встиг зробити, — перенесемо їх на завтра, і це не зіпсує серії.", 13, MUTED, false));
        ArrayList<JSONObject> picked = new ArrayList<>();
        for (JSONObject habit : pending) {
            CheckBox box = new CheckBox(this);
            box.setText(habit.optString("name"));
            box.setTextSize(15);
            box.setOnCheckedChangeListener((button, checked) -> {
                if (checked) picked.add(habit);
                else picked.remove(habit);
            });
            panel.addView(box);
        }
        panel.addView(action("Перенести на завтра", () -> {
            if (picked.isEmpty()) {
                toast("Познач хоча б одну звичку");
                return;
            }
            int carried = 0;
            for (int i = 0; i < picked.size(); i++) {
                JSONObject habit = picked.get(i);
                HabitPlan.setSkipped(habit, today);
                // Гнучкі звички самі підтягнуться на завтра; для решти створюємо завдання-нагадування.
                if (!HabitPlan.scheduled(habit, today.plusDays(1)) && !selectedList.isEmpty()) {
                    JSONObject payload = new JSONObject();
                    LadData.put(payload, "title", habit.optString("name") + " (зі звички)");
                    setTaskDue(payload, today.plusDays(1));
                    writeTask(selectedList, null, payload, saved -> { });
                }
                carried++;
            }
            commitHabitChanges();
            render();
            toast("Перенесено на завтра: " + carried);
        }));
    }

    private void addEveningTask() {
        ZonedDateTime now = ZonedDateTime.now();
        if (eveningSaving || selectedList.isEmpty() || now.toLocalTime().isBefore(LadSettings.eveningStart(prefs()))) return;
        String title = eveningDraft.trim();
        if (title.isEmpty()) {
            eveningTaskInput.requestFocus();
            eveningTaskInput.setError("Введи назву завдання");
            return;
        }
        JSONObject payload = new JSONObject();
        LadData.put(payload, "title", title);
        setTaskDue(payload, now.toLocalDate().plusDays(1));
        eveningSaving = true;
        eveningTaskInput.setEnabled(false);
        eveningAdd.setEnabled(false);
        eveningAdd.setText("Збереження…");
        writeTask(selectedList, null, payload, saved -> {
            eveningSaving = false;
            if (saved) eveningDraft = "";
        });
    }

    private void today(LinearLayout body) {
        quickVoice.stopVoiceAnims();
        voiceMicButtons.clear();
        LinearLayout schedule = column();
        LocalDate day = displayDay;
        DayScheduleUi scheduleUi = new DayScheduleUi(this, day);
        Runnable refreshSchedule = () -> scheduleUi.render(schedule, scheduleEntries(day), powerUi.scheduleFor(day));
        LinearLayout dayPanel = column();
        glass.panel(dayPanel, 28);
        dayPanel.setClipToOutline(true);
        boolean dashboard = glass.enabled && day.equals(LocalDate.now()) && search.isEmpty();
        Runnable summary = dashboard ? dailyFocus.dashboard(body, day) : null;
        if (dashboard) {
            buildQuick(body, true);
            DayBalance balance = prefs().getBoolean(FocusStore.ADAPTIVE, true)
                ? dailyFocus.store.balance(day) : DayBalance.NONE;
            if (GlassLayout.calm(glass.mode, balance)) {
                Button details = action(expandedDay ? "Згорнути розклад і списки" : "Показати розклад і списки", () -> {
                    expandedDay = !expandedDay;
                    render();
                });
                details.setBackground(glass.press(glass.surface(24)));
                body.addView(details);
                space(body, 12);
                if (!expandedDay) {
                    refreshTodayContent = summary;
                    redrawWeather = summary;
                    return;
                }
            }
        }
        body.addView(dayPanel);
        powerUi.attach(dayPanel, day, refreshSchedule, scheduleUi::updateTime);
        redrawWeather = () -> {
            powerUi.refreshWeatherTimeline();
            refreshSchedule.run();
            if (summary != null) summary.run();
        };
        LinearLayout.LayoutParams scheduleParams = new LinearLayout.LayoutParams(-1, -2);
        scheduleParams.setMarginStart(dp(16));
        scheduleParams.setMarginEnd(dp(16));
        scheduleParams.bottomMargin = dp(12);
        dayPanel.addView(schedule, scheduleParams);
        LadSchedule.controls(this, dayPanel, day);
        Runnable progress = summary != null ? summary : dailyFocus.controls(dayPanel, day);
        LinearLayout remaining = column();
        body.addView(remaining);
        refreshSchedule.run();
        buildTodayDetails(remaining, day, dashboard);
        refreshTodayContent = () -> {
            progress.run();
            refreshSchedule.run();
            if (refreshTodayLists != null) refreshTodayLists.run();
            if (eveningPlanner != null) {
                eveningPlanner.removeAllViews();
                eveningTaskInput = null;
                eveningAdd = null;
                buildEveningPlanner();
            }
        };
    }

    private Runnable refreshTodayLists;

    private void buildTodayDetails(LinearLayout body, LocalDate day, boolean dashboard) {
        space(body, 12);
        eveningPlanner = column();
        body.addView(eveningPlanner);
        buildEveningPlanner();
        updateEveningPlanner(LocalTime.now());
        LadReview.sundayCard(this, body);
        if (!dashboard) buildQuick(body, false);
        buildTodaySections(body, day);
    }

    private void buildQuick(LinearLayout body, boolean compact) {
        LinearLayout quick = compact ? row() : card(body, "Швидке додавання");
        if (compact) {
            glass.panel(quick, 32);
            quick.setPadding(dp(10), dp(6), dp(6), dp(6));
            body.addView(quick);
            space(body, 14);
        } else {
            quick.addView(label("Напиши природною мовою: «завтра о 7 ранку зарядка 30 хв щодня».", 14, MUTED, false));
            space(quick, 6);
        }
        EditText quickInput = field(quick, compact ? "Додати справу…" : "Наприклад: у понеділок прибрати 40 хв", "", false);
        if (compact) {
            quickInput.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            quickInput.setBackground(null);
            quickInput.setPadding(dp(8), dp(6), 0, dp(6));
            quickInput.setMinHeight(dp(48));
        }
        quickInput.setSingleLine(true);
        quickInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        quickInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            String text = quickInput.getText().toString().trim();
            if (!text.isEmpty()) {
                quickInput.setText("");
                LadNlp.confirm(this, text);
            }
            return true;
        });
        if (!compact) space(quick, 6);
        LinearLayout quickRow = compact ? quick : row();
        Runnable add = () -> {
            String text = quickInput.getText().toString().trim();
            if (text.isEmpty()) {
                quickInput.requestFocus();
                quickInput.setError("Опиши звичку або завдання");
                return;
            }
            quickInput.setText("");
            LadNlp.confirm(this, text);
        };
        if (compact) {
            quickRow.addView(iconButton(R.drawable.lad_add, "Додати справу", false, add),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else quickRow.addView(primary("Додати", add), new LinearLayout.LayoutParams(0, -2, 1));
        quickMicButton = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        quickMicButton.setImageResource(R.drawable.lad_chat_mic);
        quickMicButton.setBackground(shape(SOFT, 100));
        quickMicButton.setContentDescription("Голосовий ввід");
        quickMicButton.setOnClickListener(view -> quickVoice.toggleQuickVoice(quickInput));
        LinearLayout.LayoutParams micParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        micParams.setMarginStart(dp(8));
        quickRow.addView(quickMicButton, micParams);
        voiceMicButtons.add(quickMicButton);
        quickVoice.syncVoiceMics();
        if (!compact) quick.addView(quickRow);
    }

    private void buildTodaySections(LinearLayout body, LocalDate day) {
        LinearLayout listsPanel = column();
        body.addView(listsPanel);
        refreshTodayLists = () -> {
            listsPanel.removeAllViews();
            buildTodayLists(listsPanel, day);
        };
        refreshTodayLists.run();
        GoalUi.todaySection(this, body, day);
        diary.today(body, displayDay);
    }

    private void buildTodayLists(LinearLayout body, LocalDate day) {
        LinearLayout habits = card(body, "Звички на день");
        habitsUi.daily(habits, day);
        LinearLayout todo = card(body, "Завдання без часу");
        boolean due = false;
        for (var list : tasks.entrySet()) {
            JSONArray entries = list.getValue();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject task = entries.optJSONObject(i);
                if (untimedTaskOnDay(list.getKey(), task, day) && taskMatches(list.getKey(), task)) {
                    taskRow(todo, list.getKey(), task, false, false);
                    due = true;
                }
            }
        }
        if (!due) todo.addView(label(tasksConnected ? "На цю дату немає завдань без часу."
            : tasksMessage, 15, MUTED, false));
        Button openTasks = action(tasksConnected ? "Відкрити завдання ›" : "Підключити Google", () -> {
            screen = 2;
            render();
            if (!tasksConnected) connectGoogle();
        });
        openTasks.setBackground(shape(SOFT, 14));
        space(todo, 9);
        todo.addView(openTasks);

    }

    private boolean untimedTaskOnDay(String list, JSONObject task, LocalDate day) {
        return task != null && !task.optBoolean("deleted") && !taskDone(list, task)
            && day.equals(taskDay(task)) && powerUi.taskTime(list, task.optString("id")) == null;
    }

    int untimedTasksOnDay(LocalDate day) {
        int count = 0;
        for (var list : tasks.entrySet()) {
            for (int i = 0; i < list.getValue().length(); i++) {
                if (untimedTaskOnDay(list.getKey(), list.getValue().optJSONObject(i), day)) count++;
            }
        }
        return count;
    }

    void clearScheduleEntryCache() {
        scheduleEntryCache.clear();
        calendarUi.clearWorkload();
    }

    private ArrayList<DayScheduleUi.Entry> scheduleEntries(LocalDate day) {
        ScheduleKey key = new ScheduleKey(day, search);
        ArrayList<DayScheduleUi.Entry> cached = scheduleEntryCache.get(key);
        if (cached != null) return cached;
        ArrayList<DayScheduleUi.Entry> entries = buildScheduleEntries(day, day, false).get(day);
        scheduleEntryCache.clear();
        scheduleEntryCache.put(key, entries);
        return entries;
    }

    ArrayList<JSONObject> focusEvents() {
        ArrayList<JSONObject> events = new ArrayList<>();
        for (JSONArray feed : eventFeeds(visibleEventCalendars()).values()) {
            for (int i = 0; i < feed.length(); i++) events.add(feed.optJSONObject(i));
        }
        return events;
    }

    ArrayList<DayScheduleUi.Entry> fixedEntries(LocalDate day, boolean forWorkload) {
        return buildScheduleEntries(day, day, forWorkload, false).get(day);
    }

    private Map<LocalDate, ArrayList<DayScheduleUi.Entry>> buildScheduleEntries(
            LocalDate first, LocalDate last, boolean forWorkload) {
        return buildScheduleEntries(first, last, forWorkload, true);
    }

    private Map<LocalDate, ArrayList<DayScheduleUi.Entry>> buildScheduleEntries(
            LocalDate first, LocalDate last, boolean forWorkload, boolean includePlan) {
        Map<LocalDate, ArrayList<DayScheduleUi.Entry>> days = new LinkedHashMap<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            days.put(day, new ArrayList<>());
        }
        for (var list : tasks.entrySet()) {
            String listId = list.getKey();
            JSONArray taskList = list.getValue();
            for (int i = 0; i < taskList.length(); i++) {
                JSONObject task = taskList.optJSONObject(i);
                if (task == null || task.optBoolean("deleted")) continue;
                LocalDate day = taskDay(task);
                var entries = days.get(day);
                if (entries == null || (!forWorkload && !taskMatches(listId, task))) continue;
                String id = task.optString("id");
                PowerUi.TaskTime time = powerUi.taskTime(listId, id);
                if (time == null) continue;
                boolean done = taskDone(listId, task);
                String warning = done || forWorkload ? "" : powerUi.warning(listId, id, day);
                Runnable open = () -> taskEditor(listId, task);
                entries.add(new DayScheduleUi.Entry(task.optString("title"), time.start(), time.start() + time.duration(),
                    DayScheduleUi.activityIcon(task.optString("title"), R.drawable.lad_tasks), done, warning,
                    open, () -> toggleTask(listId, id, !done),
                    () -> powerUi.reschedule(listId, id, day, open, this::render),
                    false, LadWeather.task(listId,id), task.optString("notes")));
            }
        }
        for (var feed : eventFeeds(visibleEventCalendars()).entrySet()) {
            addCalendarScheduleEntries(days, first, last, forWorkload, feed.getKey(), feed.getValue());
        }
        if (includePlan) days.forEach((day, entries) -> LadSchedule.addEntries(this, day, entries, forWorkload));
        return days;
    }

    private void addCalendarScheduleEntries(Map<LocalDate, ArrayList<DayScheduleUi.Entry>> days,
            LocalDate first, LocalDate last, boolean forWorkload, String calendar, JSONArray eventsForSchedule) {
        ZoneId zone = ZoneId.systemDefault();
        for (int i = 0; i < eventsForSchedule.length(); i++) {
            JSONObject event = eventsForSchedule.optJSONObject(i);
            if (event == null || "cancelled".equals(event.optString("status"))
                    || (forWorkload ? "transparent".equals(event.optString("transparency"))
                        : !(matchesSearch(event.optString("summary")) || matchesSearch(event.optString("description"))))) continue;
            JSONObject startField = event.optJSONObject("start");
            JSONObject endField = event.optJSONObject("end");
            if (startField == null || endField == null || !startField.has("dateTime") || !endField.has("dateTime")) continue;
            try {
                ZonedDateTime start = ZonedDateTime.parse(startField.getString("dateTime")).withZoneSameInstant(zone);
                ZonedDateTime end = ZonedDateTime.parse(endField.getString("dateTime")).withZoneSameInstant(zone);
                if (!end.isAfter(start)) continue;
                LocalDate startDate = start.toLocalDate();
                LocalDate endDate = end.toLocalDate();
                LocalDate firstDay = startDate.isAfter(first) ? startDate : first;
                LocalDate lastDay = endDate.isBefore(last) ? endDate : last;
                for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
                    if (!end.isAfter(day.atStartOfDay(zone))) continue;
                    int from = startDate.isBefore(day) ? 0 : start.getHour() * 60 + start.getMinute();
                    int endMinute = endDate.isAfter(day) ? 1440 : (end.toLocalTime().toSecondOfDay() + 59) / 60;
                    int until = Math.max(endMinute, from + 1);
                    days.get(day).add(new DayScheduleUi.Entry(event.optString("summary", "Без назви"), from, until,
                        R.drawable.lad_calendar, false, "", () -> openCalendarEvent(event,
                        PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until), calendar), null, null, false,
                        LadWeather.event(calendar, event.optString("id")), event.optString("description")));
                }
            } catch (org.json.JSONException | java.time.DateTimeException invalid) {
                // Ignore calendar events without valid timestamps.
            }
        }
    }

    private void editJournal(LocalDate day) { diary.edit(day,null,0,false); }

    void taskListsDialog(boolean editing) {
        LinearLayout body = column();
        LadForm form = new LadForm(this, "Списки", body);
        LinearLayout rows = column();
        body.addView(rows);
        Map<String, EditText> existing = new LinkedHashMap<>();
        ArrayList<EditText> added = new ArrayList<>();
        for (int i = 0; i < lists.length(); i++) {
            JSONObject list = lists.optJSONObject(i);
            String id = list.optString("id");
            String title = list.optString("title");
            if (!editing) {
                Button item = action(title, () -> { selectedList = id; form.dismiss(); render(); });
                item.setBackground(shape(id.equals(selectedList) ? SOFT : PAPER, 13));
                rows.addView(item);
                space(rows, 6);
                continue;
            }
            LinearLayout line = row();
            LinearLayout input = column();
            line.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
            existing.put(id, LadForm.field(this, input, "", "Назва списку", title, false));
            ImageButton remove = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
            remove.setImageResource(android.R.drawable.ic_menu_delete);
            remove.setImageTintList(ColorStateList.valueOf(GREEN));
            remove.setContentDescription("Видалити список " + title);
            remove.setOnClickListener(view -> dialog().setTitle("Видалити список?")
                .setMessage(title).setNegativeButton("Скасувати", null)
                .setPositiveButton("Видалити", (dialog, which) -> {
                    form.dismiss();
                    taskOperation(true, api -> api.deleteTaskList(id));
                }).show());
            line.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(48)));
            rows.addView(line);
        }
        form.primary.setText(editing ? "Зберегти" : "Редагувати");
        if (editing) body.addView(plusButton("Додати список", () -> {
            EditText addedName = LadForm.field(this, rows, "Новий список", "Назва списку", "", false);
            added.add(addedName);
            addedName.requestFocus();
        }), new LinearLayout.LayoutParams(dp(48), dp(48)));
        form.primary.setOnClickListener(view -> {
            if (!editing) { form.dismiss(); taskListsDialog(true); return; }
            Map<String, String> renamed = new LinkedHashMap<>();
            for (int i = 0; i < lists.length(); i++) {
                JSONObject list = lists.optJSONObject(i);
                String id = list.optString("id");
                EditText field = existing.get(id);
                if (field == null) continue;
                String name = field.getText().toString().trim();
                if (name.isEmpty()) { field.setError("Введи назву"); return; }
                if (!name.equals(list.optString("title"))) renamed.put(id, name);
            }
            ArrayList<String> names = new ArrayList<>();
            for (EditText field : added) {
                String name = field.getText().toString().trim();
                if (!name.isEmpty()) names.add(name);
            }
            form.dismiss();
            if (!renamed.isEmpty() || !names.isEmpty()) taskOperation(true, api -> {
                for (var entry : renamed.entrySet()) api.saveTaskList(entry.getKey(), entry.getValue());
                for (String name : names) api.saveTaskList("", name);
            });
        });
        form.show();
    }

    boolean taskMatches(String list, JSONObject task) {
        return (prefs().getInt("ladDoneMode", 0) != 2 || !taskDone(list, task))
            && (matchesSearch(task.optString("title")) || matchesSearch(task.optString("notes")));
    }

    private static boolean taskDone(JSONObject task) {
        return "completed".equals(task.optString("status"));
    }

    boolean taskDone(String list, JSONObject task) {
        return pendingTaskStatus.getOrDefault(new TaskKey(list, task.optString("id")), taskDone(task));
    }

    void taskRow(LinearLayout panel, String list, JSONObject task, boolean grouped, boolean hideDate) {
        LinearLayout item = row();
        item.setGravity(Gravity.TOP);
        CheckBox done = new CheckBox(this);
        String id = task.optString("id");
        boolean wasDone = taskDone(list, task);
        if (grouped) item.setPadding(0, dp(2), 0, dp(2));
        LadForm.styleCheck(this, done);
        done.setChecked(wasDone);
        done.setEnabled(!pendingTaskStatus.containsKey(new TaskKey(list, id)));
        done.setContentDescription("Виконано: " + task.optString("title"));
        done.setOnClickListener(view -> toggleTask(list, id, done.isChecked()));
        item.addView(done, new LinearLayout.LayoutParams(dp(44), dp(48)));
        LinearLayout details = column();
        details.setPadding(dp(4), dp(9), dp(4), dp(9));
        String name = task.optString("title");
        int size = switch (prefs().getInt("ladListText", 0)) { case 1 -> 14; case 2 -> 19; default -> 16; };
        TextView title = label(name, size, wasDone ? MUTED : INK, !wasDone || !grouped);
        if (grouped) {
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        details.addView(title);
        LocalDate due = taskDay(task);
        LocalDate displayedDate = grouped && wasDone ? TasksUi.completedDate(task) : due;
        int priority = taskPriority(list, task.optString("id"));
        if (priority > 0) details.addView(label(priority == 2 ? "Високий пріоритет" : "Середній пріоритет", 12, GREEN, true));
        if (displayedDate != null && !hideDate) {
            LinearLayout date = row();
            date.addView(icon(R.drawable.lad_calendar, MUTED), new LinearLayout.LayoutParams(dp(14), dp(14)));
            TextView caption = label(displayedDate.format(DAY), 13, MUTED, false);
            caption.setPaddingRelative(dp(5), 0, 0, 0);
            date.addView(caption);
            details.addView(date);
        }
        String notes = task.optString("notes", "").trim();
        if (!notes.isEmpty()) {
            TextView preview = label(notes, 13, MUTED, false);
            preview.setMaxLines(2);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details.addView(preview);
        }
        String powerWarning = wasDone ? "" : powerUi.warning(list, task.optString("id"), due);
        if (!powerWarning.isEmpty()) details.addView(label(powerWarning, 13, GREEN, true));
        if (grouped && !wasDone) {
            View.OnClickListener complete = view -> toggleTask(list, id, true);
            View.OnLongClickListener edit = view -> {
                taskEditor(list, task);
                return true;
            };
            item.setOnClickListener(complete);
            item.setOnLongClickListener(edit);
            details.setOnClickListener(complete);
            details.setOnLongClickListener(edit);
        } else {
            details.setOnClickListener(view -> taskEditor(list, task));
        }
        item.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        item.addView(focusButton(name, grouped ? 13 : 10, () -> {
            if (prefs().getBoolean(FocusStore.ENABLED, true)) dailyFocus.task(list, task);
            else openFocus(name);
        }),
            new LinearLayout.LayoutParams(dp(48), dp(48)));
        panel.addView(item);
        if (!grouped) {
            View line = new View(this);
            line.setBackgroundColor(LadForm.mix(PAPER, MUTED, .18f));
            panel.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        }
    }

    void toggleTask(String list, String id, boolean done) {
        clearScheduleEntryCache();
        TaskKey key = new TaskKey(list, id);
        if (pendingTaskStatus.putIfAbsent(key, done) != null) return;
        if (done && screen == 2) tasksUi.collapseCompleted();
        JSONObject patch = new JSONObject();
        LadData.put(patch, "status", done ? "completed" : "needsAction");
        if (!done) LadData.put(patch, "completed", JSONObject.NULL);
        if (screen == 0) refreshTodayAfterCompletion();
        else if (busy || screen != 2) refreshVisible();
        writeTask(list, id, patch, saved -> {
            pendingTaskStatus.remove(key);
            if (!saved) return;
            JSONArray entries = tasks.get(list);
            for (int i = 0; entries != null && i < entries.length(); i++) {
                JSONObject task = entries.optJSONObject(i);
                if (task == null || !id.equals(task.optString("id")) || taskDone(task) == done) continue;
                // Google accepted the write, but refreshing the lists may have failed.
                LadData.put(task, "status", patch.optString("status"));
                LadData.put(task, "completed", done ? java.time.Instant.now().toString() : JSONObject.NULL);
                saveSyncCache();
                break;
            }
        });
    }

    static LocalDate taskDay(JSONObject task) {
        String due = task.optString("due", "");
        try { return due.length() >= 10 ? LocalDate.parse(due.substring(0, 10)) : null; }
        catch (java.time.DateTimeException invalid) { return null; }
    }

    private void taskEditor(String list, JSONObject task) {
        taskEditor(list, task, null, null);
    }

    private void taskEditor(String list, JSONObject task, LadAiSuggestions.Suggestion draft, Consumer<Boolean> completion) {
        if (list.isEmpty()) return;
        LinearLayout body = column();
        String initialTitle = draft != null ? draft.title() : task == null ? "" : task.optString("title");
        String initialNotes = draft != null ? draft.details() : task == null ? "" : task.optString("notes");
        EditText title = LadForm.field(this, body, "Назва", "Введи назву", initialTitle, true);
        title.setMinLines(1);
        title.setMaxLines(6);
        EditText notes = LadForm.field(this, body, "Деталі", "Необов’язково", initialNotes, true);
        if (task != null && task.has("assignmentInfo") && task.isNull("notes")) notes.setEnabled(false);
        LocalDate[] due = {draft != null ? draft.date() : task == null ? null : taskDay(task)};
        body.addView(label("Дата виконання", 14, INK, true));
        Button date = action("", () -> {});
        date.setBackground(shape(SOFT, 13));
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(-1, -2);
        dateParams.topMargin = dp(5);
        body.addView(date, dateParams);
        Button clearDate = action("Прибрати дату", () -> {});
        body.addView(clearDate);
        Runnable updateDate = () -> {
            date.setText(due[0] == null ? "Додати дату" : due[0].format(DAY));
            clearDate.setVisibility(due[0] == null ? View.GONE : View.VISIBLE);
        };
        date.setOnClickListener(view -> pickDate(due[0] == null ? LocalDate.now() : due[0], day -> {
            due[0] = day;
            updateDate.run();
        }));
        clearDate.setOnClickListener(view -> {
            due[0] = null;
            updateDate.run();
        });
        updateDate.run();
        String taskId = task == null ? null : task.optString("id");
        PowerUi.TaskFields power = powerUi.taskFields(body, list, taskId);
        var taskWeather = LadWeather.field(this, body, taskId == null ? "" : LadWeather.task(list,taskId),false);
        LadForm form = new LadForm(this, task == null ? "Нове завдання в Google" : "Завдання Google", body);
        boolean[] submitted = {false};
        if (completion != null) form.onDismiss(() -> { if (!submitted[0]) completion.accept(false); });
        form.primary.setOnClickListener(view -> {
            String text = title.getText().toString().trim();
            if (text.isEmpty()) {
                title.requestFocus();
                title.setError("Введи назву");
                return;
            }
            JSONObject payload = new JSONObject();
            LadData.put(payload, "title", text);
            if (notes.isEnabled()) LadData.put(payload, "notes", notes.getText().toString());
            if (due[0] != null) setTaskDue(payload, due[0]);
            else if (task != null && taskDay(task) != null) LadData.put(payload, "due", JSONObject.NULL);
            if (!power.validate(due[0])) return;
            submitted[0] = true;
            form.dismiss();
            taskOperation(true, new TaskWrite() {
                @Override public void run(GoogleApi api) throws Exception {
                    String id = taskId;
                    if (id == null) id = api.createTask(list, payload).optString("id");
                    else api.updateTask(list, id, payload);
                    if (draft != null) markAiTask(list, id);
                    power.save(list, id);
                    taskWeather.save(LadWeather.task(list,id));
                }

                @Override public void finish(boolean saved) {
                    if (completion != null) completion.accept(saved);
                }
            });
        });
        form.show();
    }

    private void refreshTasks(boolean interactive) {
        taskOperation(interactive, null);
    }

    static void setTaskDue(JSONObject body, LocalDate date) {
        LadData.put(body, "due", date + "T00:00:00.000Z");
    }

    void writeTask(String list, String id, JSONObject body, Consumer<Boolean> completion) {
        taskOperation(true, new TaskWrite() {
            @Override public void run(GoogleApi api) throws Exception {
                if (id == null) api.createTask(list, body);
                else api.updateTask(list, id, body);
            }

            @Override public void finish(boolean saved) {
                if (completion != null) completion.accept(saved);
            }
        });
    }

    private interface TaskWrite {
        void run(GoogleApi api) throws Exception;
        default void finish(boolean saved) {}
    }
    private final java.util.ArrayDeque<TaskWrite> queuedTaskWrites = new java.util.ArrayDeque<>();

    private void finishTasks() {
        clearScheduleEntryCache();
        busy = false;
        dailyFocus.refresh();
        refreshTodayAfterCompletion();
        ai.updateSuggestions();
        if (!queuedTaskWrites.isEmpty()) taskOperation(true, queuedTaskWrites.removeFirst());
    }

    private void taskOperation(boolean interactive, TaskWrite update) {
        taskOperation(interactive, update, null);
    }

    private void taskOperation(boolean interactive, TaskWrite update, String tokenFromConnection) {
        if (busy) {
            if (update != null) queuedTaskWrites.addLast(update);
            return;
        }
        busy = true;
        if (screen == 2 && update != null) render();
        withGoogleToken(tokenFromConnection, GoogleApi.TASKS, interactive, token -> network.execute(() -> {
            boolean saved = false;
            try {
                GoogleApi api = new GoogleApi(token);
                if (update != null) {
                    update.run(api);
                    saved = true;
                }
                var snapshot = GoogleSync.readTasks(api);
                onScreen(() -> {
                    tasks.clear();
                    tasks.putAll(snapshot.tasks());
                    lists = snapshot.lists();
                    tasksLoadedAt = System.currentTimeMillis();
                    if (!tasks.containsKey(selectedList)) selectedList = snapshot.tasks().keySet().stream().findFirst().orElse("");
                    tasksConnected = true;
                    store.local.edit().putBoolean("tasksConnected", true).apply();
                    tasksMessage = "Оновлено з Google Tasks.";
                    if (update != null) {
                        update.finish(true);
                        toast("Збережено в Google Tasks.");
                    }
                    saveSyncCache();
                    finishTasks();
                });
            } catch (Exception error) {
                boolean committed = saved;
                onScreen(() -> {
                    if (error instanceof GoogleApi.HttpError http) {
                        android.util.Log.w("LadGoogle", "Tasks HTTP status=" + http.code);
                    }
                    tasksMessage = committed ? "Зміну збережено. Онови список, щоб її побачити."
                        : taskError(error);
                    if (update != null) update.finish(committed);
                    if (interactive) toast(tasksMessage);
                    finishTasks();
                });
            }
        }), message -> {
            tasksMessage = message;
            if (update != null) update.finish(false);
            if (interactive) toast(message);
            finishTasks();
        });
    }

    private String taskError(Exception error) {
        if (error instanceof GoogleApi.HttpError http && http.code == 403) {
            return "Google Tasks відхилив доступ (HTTP 403). Перевір, чи ввімкнено Google Tasks API в Google Cloud і чи акаунту надано доступ.";
        }
        return readableError(error);
    }

    void selectCalendarDay(LocalDate day) {
        selectedDay = day.equals(LocalDate.now()) ? null : day;
        displayDay = day;
    }

    void setWeatherRedraw(Runnable redraw) { redrawWeather = redraw; }

    private LocalDate requestedCalendarStart;

    void ensureCalendarRange(LocalDate first, LocalDate last) {
        if (calendarConnected && !calendarBusy && (loadedCalendarFrom == null || loadedCalendarTo == null
                || first.isBefore(loadedCalendarFrom) || last.isAfter(loadedCalendarTo))
                && !first.equals(requestedCalendarStart)) {
            requestedCalendarStart = first;
            refreshCalendar(false);
        }
    }

    void calendarDetails(LinearLayout body, LocalDate day) {
        LinearLayout records = column();
        Runnable redrawRecords = () -> calendarRecords(records, day);
        powerUi.calendar(body, day, redrawRecords);
        if (!calendarConnected) {
            LinearLayout card = card(body, "Google Календар");
            card.addView(label(calendarMessage, 15, MUTED, false));
            space(card, 10);
            card.addView(primary("Підключити Google", this::connectGoogle));
            body.addView(records);
            redrawRecords.run();
            return;
        }
        body.addView(records);
        redrawRecords.run();
        LinearLayout habitsCard = card(body, "Звички на цей день");
        habitsUi.daily(habitsCard, day);
    }

    void chooseEventCalendars() {
        if (calendars.length() == 0) {
            refreshCalendar(true);
            return;
        }
        var ids = new ArrayList<String>();
        var names = new ArrayList<String>();
        for (int i = 0; i < calendars.length(); i++) {
            JSONObject calendar = calendars.optJSONObject(i);
            if (calendar == null || calendar.optString("id").isEmpty()) continue;
            ids.add(calendar.optString("id"));
            names.add(calendar.optString("summary", "Календар"));
        }
        var previous = visibleEventCalendars();
        boolean[] checked = new boolean[ids.size()];
        for (int i = 0; i < ids.size(); i++) checked[i] = previous.contains(ids.get(i));
        dialog().setTitle("Показувати події з календарів")
            .setMultiChoiceItems(names.toArray(new String[0]), checked, (dialog, which, selected) -> checked[which] = selected)
            .setNegativeButton("Скасувати", null)
            .setPositiveButton("Застосувати", (dialog, which) -> {
                var chosen = new java.util.LinkedHashSet<String>();
                for (int i = 0; i < ids.size(); i++) if (checked[i]) chosen.add(ids.get(i));
                if (previous.equals(chosen)) return;
                prefs().edit().putStringSet("visibleEventCalendars", chosen).apply();
                clearScheduleEntryCache();
                refreshVisible();
                if (!calendarFilterLoaded()) refreshCalendar(true);
            }).show();
    }

    private void calendarRecords(LinearLayout parent, LocalDate day) {
        parent.removeAllViews();
        PowerSchedule.Day schedule = powerUi.scheduleFor(day);
        if (calendarConnected) {
            LinearLayout events = card(parent, "Події · " + day.format(DAY));
            var visible = visibleEventCalendars();
            var feeds = eventFeeds(visible);
            boolean hasEvents = false;
            for (int i = 0; i < calendars.length(); i++) {
                JSONObject source = calendars.optJSONObject(i);
                if (source == null) continue;
                String id = source.optString("id");
                JSONArray feed = feeds.get(id);
                if (feed == null) continue;
                String sourceName = visible.size() > 1 ? source.optString("summary", "Календар") : "";
                for (int j = 0; j < feed.length(); j++) {
                    JSONObject event = feed.optJSONObject(j);
                    if (event == null || "cancelled".equals(event.optString("status"))
                        || !(matchesSearch(event.optString("summary")) || matchesSearch(event.optString("description")))) continue;
                    if (calendarEventRow(events, event, id, sourceName, day, schedule)) hasEvents = true;
                }
            }
            if (visible.isEmpty()) {
                events.addView(label("Вибери календарі, щоб побачити події.", 15, MUTED, false));
            } else if (feeds.size() != visible.size()) {
                events.addView(label("Події з деяких календарів ще не завантажено.", 15, MUTED, false));
            } else if (!hasEvents) {
                events.addView(label("На цю дату немає подій у вибраних календарях.", 15, MUTED, false));
            }
        }
        calendarTaskRows(parent, day, schedule);
    }

    private boolean calendarEventRow(LinearLayout parent, JSONObject event, String calendar, String sourceName,
                                     LocalDate day, PowerSchedule.Day schedule) {
        ZoneId zone = ZoneId.systemDefault();
        var slot = LadCalendarMove.slot(event, zone);
        if (slot == null) return false;
        ZonedDateTime start = slot.start().withZoneSameInstant(zone);
        ZonedDateTime end = slot.end().withZoneSameInstant(zone);
        if (!start.isBefore(day.plusDays(1).atStartOfDay(zone)) || !end.isAfter(day.atStartOfDay(zone))) return false;
        int from = start.toLocalDate().isBefore(day) ? 0 : start.toLocalTime().toSecondOfDay() / 60;
        int until = end.toLocalDate().isAfter(day) ? 1440 : (end.toLocalTime().toSecondOfDay() + 59) / 60;
        until = Math.max(from + 1, until);
        String time = slot.allDay() ? "Весь день" : PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until);
        boolean video = !event.optString("hangoutLink").isBlank() || event.optJSONObject("conferenceData") != null;
        LinearLayout info = calendarRecordRow(parent, event.optString("summary", "Без назви"),
            time, video ? R.drawable.lad_video : R.drawable.lad_calendar, () -> openCalendarEvent(event, time, calendar));
        if (!sourceName.isEmpty()) info.addView(label(sourceName, 13, MUTED, false));
        String location = event.optString("location");
        if (!location.isEmpty()) info.addView(label(location, 13, MUTED, false));
        if (!slot.allDay()) {
            boolean needsPower = powerUi.eventNeedsPower(calendarPreferenceId(calendar), event.optString("id"));
            powerUi.addCalendarRecordPower(info, schedule, from, until, needsPower,
                () -> findPoweredEventTime(event, calendar, day, from, start, end));
        }
        return true;
    }

    private record CalendarTask(String list, JSONObject task, PowerUi.TaskTime time) {}

    private void calendarTaskRows(LinearLayout parent, LocalDate day, PowerSchedule.Day schedule) {
        var timed = new ArrayList<CalendarTask>();
        for (var list : tasks.entrySet()) {
            for (int i = 0; i < list.getValue().length(); i++) {
                JSONObject task = list.getValue().optJSONObject(i);
                if (task == null || task.optBoolean("deleted") || !day.equals(taskDay(task))
                    || !taskMatches(list.getKey(), task)) continue;
                PowerUi.TaskTime time = powerUi.taskTime(list.getKey(), task.optString("id"));
                if (time != null) timed.add(new CalendarTask(list.getKey(), task, time));
            }
        }
        if (timed.isEmpty()) return;
        timed.sort(java.util.Comparator.comparingInt(task -> task.time().start()));
        LinearLayout panel = card(parent, "Завдання з часом");
        for (CalendarTask entry : timed) {
            JSONObject task = entry.task();
            String list = entry.list();
            String id = task.optString("id");
            PowerUi.TaskTime time = entry.time();
            int end = time.start() + time.duration();
            Runnable open = () -> taskEditor(list, task);
            LinearLayout info = calendarRecordRow(panel, task.optString("title"),
                PowerSchedule.clock(time.start()) + "–" + PowerSchedule.clock(end), R.drawable.lad_tasks, open);
            powerUi.addCalendarRecordPower(info, schedule, time.start(), end, time.needsPower() && !taskDone(list, task),
                () -> powerUi.findCalendarTaskTime(list, id, day, open, this::render));
        }
    }

    private LinearLayout calendarRecordRow(LinearLayout parent, String title, String time, int resource, Runnable open) {
        if (glass.enabled) {
            LinearLayout item = row();
            item.setMinimumHeight(dp(52));
            item.setPaddingRelative(dp(6), dp(7), dp(4), dp(7));
            item.addView(iconBadge(resource), new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout info = column();
            info.addView(label(title, 16, INK, true));
            info.addView(label(time, 13, MUTED, false));
            LinearLayout.LayoutParams infoSize = new LinearLayout.LayoutParams(0, -2, 1);
            infoSize.setMarginStart(dp(10));
            infoSize.setMarginEnd(dp(6));
            item.addView(info, infoSize);
            ImageView arrow = icon(R.drawable.lad_chevron_right, MUTED);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(arrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
            item.setOnClickListener(view -> open.run());
            parent.addView(item);
            return info;
        }
        LinearLayout item = row();
        item.setPadding(0, dp(8), 0, dp(8));
        item.setGravity(Gravity.TOP);
        TextView badge = label(time, 12, GREEN, true);
        badge.setBackground(shape(SOFT, 10));
        badge.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
        badgeParams.rightMargin = dp(12);
        item.addView(badge, badgeParams);

        LinearLayout info = column();
        info.addView(label(title, 16, INK, true));
        item.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        item.setOnClickListener(view -> open.run());
        parent.addView(item);
        return info;
    }

    private void openCalendarEvent(JSONObject event, String time, String sourceCalendar) {
        String location = event.optString("location");
        String description = event.optString("description");
        LinearLayout body = dialogBody();
        LinearLayout details = card(body, "Подія");
        if (!time.isBlank()) details.addView(label(time, 17, GREEN, true));
        if (!location.isBlank()) details.addView(label(location, 15, INK, false));
        if (!description.isBlank()) details.addView(label(description, 15, INK, false));
        var dialog = dialog().setTitle(event.optString("summary", "Подія"))
            .setView(scrollDialog(body))
            .setNegativeButton("Закрити", null)
            .setNeutralButton("Видалити", (window, which) -> deleteCalendarEvent(sourceCalendar, event.optString("id")));
        JSONObject start = event.optJSONObject("start");
        String id = event.optString("id");
        if (screen == 6 && start != null && start.has("dateTime") && !id.isEmpty() && !sourceCalendar.isEmpty()) {
            String calendar = calendarPreferenceId(sourceCalendar);
            CheckBox needsPower = powerUi.eventPowerCheck(powerUi.eventNeedsPower(calendar, id));
            needsPower.setOnCheckedChangeListener((field, checked) -> {
                powerUi.setEventNeedsPower(calendar, id, checked);
                refreshVisible();
            });
            body.addView(needsPower);
        }
        if (start != null && start.has("dateTime") && !id.isEmpty() && !sourceCalendar.isEmpty())
            LadWeather.field(this,body,LadWeather.event(calendarPreferenceId(sourceCalendar),id),true);
        LadCalendarMove move = editableCalendarMove(event, sourceCalendar);
        if (move != null) dialog.setPositiveButton("Перенести", (window, which) -> move.show());
        styleDialog(dialog.show());
    }

    private JSONObject calendarRecord(String id) {
        for (int i = 0; i < calendars.length(); i++) {
            JSONObject calendar = calendars.optJSONObject(i);
            if (calendar != null && (id.equals(calendar.optString("id"))
                || "primary".equals(id) && calendar.optBoolean("primary"))) return calendar;
        }
        return null;
    }

    private String calendarPreferenceId(String id) {
        JSONObject calendar = calendarRecord(id);
        return calendar == null ? id : calendar.optString("id", id);
    }

    private LadCalendarMove editableCalendarMove(JSONObject event, String sourceCalendar) {
        if (!calendarConnected) return null;
        JSONObject calendar = calendarRecord(sourceCalendar);
        if (calendar == null || !LadCalendarMove.editable(event, calendar.optString("accessRole"))) return null;
        ZoneId zone = ZoneId.systemDefault();
        try { zone = ZoneId.of(calendar.optString("timeZone", zone.getId())); }
        catch (java.time.DateTimeException invalid) { /* Use the device zone. */ }
        var slot = LadCalendarMove.slot(event, zone);
        return slot == null ? null : new LadCalendarMove(this, sourceCalendar, event, slot);
    }

    private void findPoweredEventTime(JSONObject event, String sourceCalendar, LocalDate day, int from,
                                      ZonedDateTime originalStart, ZonedDateTime originalEnd) {
        long seconds = java.time.Duration.between(originalStart, originalEnd).getSeconds();
        int duration = (int) Math.min(1441, Math.max(1, (seconds + 59) / 60));
        int available = powerUi.findPoweredStart(day, from, duration);
        if (available < 0) {
            toast("На цю дату немає достатнього вікна зі світлом.");
            return;
        }
        LadCalendarMove move = editableCalendarMove(event, sourceCalendar);
        if (move != null) {
            move.previewAt(day.atStartOfDay().plusMinutes(available).atZone(PowerSchedule.KYIV));
        } else {
            dialog().setTitle("Час зі світлом")
                .setMessage(PowerSchedule.clock(available) + "–" + PowerSchedule.clock(available + duration)
                    + "\nЦю подію не можна перенести в «Ладі».")
                .setPositiveButton("Закрити", null).show();
        }
    }

    @FunctionalInterface
    interface CalendarMoveRequest<T> {
        T run(GoogleApi api) throws Exception;
    }

    <T> void runCalendarMove(CalendarMoveRequest<T> request, Consumer<T> ready, Consumer<String> failed) {
        if (calendarBusy || pendingAuthorization != null) {
            failed.accept("Календар синхронізується. Відкрий перенесення ще раз за мить.");
            return;
        }
        calendarBusy = true;
        authorize(GoogleApi.CALENDAR, true, token -> network.execute(() -> {
            try {
                T result = request.run(new GoogleApi(token));
                onScreen(() -> {
                    calendarBusy = false;
                    ready.accept(result);
                });
            } catch (Exception error) {
                String message = error instanceof GoogleApi.HttpError http ? switch (http.code) {
                    case 403 -> "Google Календар не дозволяє редагувати цю подію.";
                    case 404, 410, 412 -> "Подію змінено або видалено. Онови календар.";
                    default -> readableError(error);
                } : error instanceof IllegalStateException ? error.getMessage() : readableError(error);
                onScreen(() -> {
                    calendarBusy = false;
                    failed.accept(message);
                });
            }
        }), message -> {
            calendarBusy = false;
            failed.accept(message);
        });
    }

    void calendarMoveSaved(String calendar, JSONObject moved) {
        String id = calendarPreferenceId(calendar);
        JSONArray feed = eventFeeds(Collections.singleton(id)).get(id);
        for (int i = 0; feed != null && i < feed.length(); i++) {
            JSONObject before = feed.optJSONObject(i);
            if (before == null || !before.optString("id").equals(moved.optString("id"))) continue;
            try {
                feed.put(i, moved);
                saveSyncCache();
            } catch (org.json.JSONException invalid) {
                // The refresh below will reload the saved event.
            }
            break;
        }
        clearScheduleEntryCache();
        if (planner != null) planner.refresh();
        refreshVisible();
        toast("Подію перенесено.");
        refreshCalendar(false);
    }

    private void refreshCalendar(boolean interactive) {
        refreshCalendar(interactive, null);
    }

    private void refreshCalendar(boolean interactive, String tokenFromConnection) {
        if (calendarBusy) return;
        calendarBusy = true;
        String calendarId = selectedCalendar;
        String defaultId = calendarPreferenceId(calendarId);
        var visible = new java.util.LinkedHashSet<>(visibleEventCalendars());
        LocalDate base = displayDay == null ? LocalDate.now() : displayDay;
        withGoogleToken(tokenFromConnection, GoogleApi.CALENDAR, interactive, token -> network.execute(() -> {
            try {
                GoogleApi api = new GoogleApi(token);
                var snapshot = GoogleSync.readCalendar(api, base, calendarId, defaultId, visible);
                onScreen(() -> {
                    clearScheduleEntryCache();
                    calendars = snapshot.calendars();
                    calendarEvents = snapshot.events();
                    extraCalendarEvents = snapshot.extraEvents();
                    loadedCalendar = calendarId;
                    loadedCalendarFrom = base.minusDays(37);
                    loadedCalendarTo = base.plusDays(37);
                    requestedCalendarStart = null;
                    calendarLoadedAt = System.currentTimeMillis();
                    calendarConnected = true;
                    store.local.edit().putBoolean("calendarConnected", true).apply();
                    calendarMessage = "Календар оновлено.";
                    calendarBusy = false;
                    saveSyncCache();
                    if (planner != null) planner.refresh();
                    refreshVisible();
                    ai.updateSuggestions();
                    if (!visible.equals(visibleEventCalendars()) && !calendarFilterLoaded()) refreshCalendar(false);
                });
            } catch (Exception error) {
                onScreen(() -> {
                    calendarBusy = false;
                    if (error instanceof GoogleApi.HttpError http && http.code == 403) {
                        calendarMessage = "Google Calendar відхилив доступ (HTTP 403). Увімкни Google Calendar API в Google Cloud.";
                    } else {
                        calendarMessage = readableError(error);
                    }
                    if (interactive) toast(calendarMessage);
                    refreshVisible();
                });
            }
        }), message -> {
            calendarBusy = false;
            calendarMessage = message;
            if (interactive) toast(message);
            refreshVisible();
        });
    }

    private void createCalendarEventDialog() {
        createCalendarEventDialog(null, null);
    }

    private void createCalendarEventDialog(LadAiSuggestions.Suggestion draft, Consumer<Boolean> completion) {
        LinearLayout body = column();
        EditText title = LadForm.field(this, body, "Назва події", "Наприклад, Тренування", draft == null ? "" : draft.title(), false);
        EditText desc = LadForm.field(this, body, "Опис (необов’язково)", "", draft == null ? "" : draft.details(), true);
        final LocalDate[] pickedDate = {draft != null ? draft.date() : displayDay == null ? LocalDate.now() : displayDay};
        final int[] startMin = {draft == null ? 9 * 60 : draft.start().toSecondOfDay() / 60};
        final int[] endMin = {draft == null ? 10 * 60 : draft.end().toSecondOfDay() / 60};
        final boolean[] allDay = {false};

        Button dateBtn = action("Дата: " + pickedDate[0].format(DAY), null);
        dateBtn.setOnClickListener(v -> pickDate(pickedDate[0], d -> {
            pickedDate[0] = d;
            dateBtn.setText("Дата: " + d.format(DAY));
        }));
        body.addView(dateBtn);

        Button startBtn = action("Початок: " + PowerSchedule.clock(startMin[0]), null);
        Button endBtn = action("Кінець: " + PowerSchedule.clock(endMin[0]), null);
        startBtn.setOnClickListener(v -> new TimePickerDialog(this, (tp, h, m) -> {
            startMin[0] = h * 60 + m;
            startBtn.setText(String.format(Locale.ROOT, "Початок: %02d:%02d", h, m));
            if (endMin[0] <= startMin[0]) {
                endMin[0] = Math.min(23 * 60 + 59, startMin[0] + 60);
                endBtn.setText(String.format(Locale.ROOT, "Кінець: %02d:%02d", endMin[0] / 60, endMin[0] % 60));
            }
        }, startMin[0] / 60, startMin[0] % 60, true).show());
        endBtn.setOnClickListener(v -> new TimePickerDialog(this, (tp, h, m) -> {
            endMin[0] = h * 60 + m;
            endBtn.setText(String.format(Locale.ROOT, "Кінець: %02d:%02d", h, m));
        }, endMin[0] / 60, endMin[0] % 60, true).show());

        LinearLayout times = row();
        times.addView(startBtn, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(endBtn, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(times);

        CheckBox wholeDay = new CheckBox(this);
        wholeDay.setText("Весь день");
        LadForm.styleCheck(this, wholeDay);
        CheckBox needsPower = powerUi.eventPowerCheck(false);
        var eventWeather = LadWeather.field(this,body,"",false);
        boolean showPowerOption = screen == 6;
        needsPower.setVisibility(showPowerOption ? View.VISIBLE : View.GONE);
        wholeDay.setOnCheckedChangeListener((b, checked) -> {
            allDay[0] = checked;
            times.setVisibility(checked ? View.GONE : View.VISIBLE);
            eventWeather.button.setVisibility(checked ? View.GONE : View.VISIBLE);
            needsPower.setVisibility(!checked && showPowerOption ? View.VISIBLE : View.GONE);
        });
        body.addView(wholeDay);
        body.addView(needsPower);

        LadForm form = new LadForm(this, "Нова подія", body);
        boolean[] submitted = {false};
        if (completion != null) form.onDismiss(() -> { if (!submitted[0]) completion.accept(false); });
        form.primary.setText("Додати в Календар");
        form.primary.setOnClickListener(v -> {
            String summary = title.getText().toString().trim();
            if (summary.isEmpty()) {
                title.setError("Введи назву події");
                return;
            }
            JSONObject event = new JSONObject();
            LadData.put(event, "summary", summary);
            String notes = desc.getText().toString().trim();
            if (!notes.isEmpty()) LadData.put(event, "description", notes);
            if (allDay[0]) {
                JSONObject startObj = new JSONObject();
                LadData.put(startObj, "date", pickedDate[0].toString());
                JSONObject endObj = new JSONObject();
                LadData.put(endObj, "date", pickedDate[0].plusDays(1).toString());
                LadData.put(event, "start", startObj);
                LadData.put(event, "end", endObj);
            } else {
                ZoneId zone = ZoneId.systemDefault();
                ZonedDateTime sDt = pickedDate[0].atTime(LocalTime.of(startMin[0] / 60, startMin[0] % 60)).atZone(zone);
                int endTotal = Math.max(startMin[0] + 15, endMin[0]);
                ZonedDateTime eDt = pickedDate[0].atTime(LocalTime.of(Math.min(23, endTotal / 60), endTotal % 60)).atZone(zone);
                JSONObject startObj = new JSONObject();
                LadData.put(startObj, "dateTime", GoogleSync.eventTime(sDt));
                LadData.put(startObj, "timeZone", zone.getId());
                JSONObject endObj = new JSONObject();
                LadData.put(endObj, "dateTime", GoogleSync.eventTime(eDt));
                LadData.put(endObj, "timeZone", zone.getId());
                LadData.put(event, "start", startObj);
                LadData.put(event, "end", endObj);
            }
            if (completion != null && (calendarBusy || pendingAuthorization != null)) {
                toast("Календар синхронізується. Спробуй ще раз за мить.");
                return;
            }
            String calendar = selectedCalendar;
            String powerCalendar = calendarPreferenceId(calendar);
            boolean timedWeather = !allDay[0];
            boolean markPower = !allDay[0] && needsPower.isChecked();
            submitted[0] = true;
            form.dismiss();
            calendarBusy = true;
            authorize(GoogleApi.CALENDAR, true, token -> network.execute(() -> {
                try {
                    JSONObject created = new GoogleApi(token).createCalendarEvent(calendar, event);
                    onScreen(() -> {
                        if (timedWeather) eventWeather.save(LadWeather.event(powerCalendar,created.optString("id")));
                        if (markPower) powerUi.setEventNeedsPower(powerCalendar, created.optString("id"), true);
                        calendarBusy = false;
                        toast("Подію додано в Google Календар.");
                        if (completion != null) completion.accept(true);
                        refreshCalendar(true);
                    });
                } catch (Exception error) {
                    onScreen(() -> {
                        calendarBusy = false;
                        toast(readableError(error));
                        if (completion != null) completion.accept(false);
                    });
                }
            }), message -> {
                calendarBusy = false;
                toast(message);
                if (completion != null) completion.accept(false);
            });
        });
        form.show();
    }

    private void deleteCalendarEvent(String sourceCalendar, String eventId) {
        if (eventId.isEmpty()) return;
        calendarBusy = true;
        authorize(GoogleApi.CALENDAR, true, token -> network.execute(() -> {
            try {
                new GoogleApi(token).deleteCalendarEvent(sourceCalendar, eventId);
                onScreen(() -> {
                    calendarBusy = false;
                    toast("Подію видалено.");
                    refreshCalendar(true);
                });
            } catch (Exception error) {
                onScreen(() -> {
                    calendarBusy = false;
                    toast(readableError(error));
                });
            }
        }), message -> {
            calendarBusy = false;
            toast(message);
        });
    }

    void openAiSettings() {
        navigate(4);
        settingsUi.openAi();
    }

    void openSpeechSettings() {
        navigate(4);
        settingsUi.openSpeech();
    }

    void openMicrophoneSettings() {
        navigate(4);
        settingsUi.openMicrophone();
    }

    void clearAssistantChat() { ai.clearConversation(); }

    void newAssistantChat() { ai.newConversation(); }

    String assistantTaskListId() { return selectedList; }

    String suggestionTaskList() { return tasksConnected && tasks.containsKey(selectedList) ? selectedList : ""; }

    String suggestionCalendar() { return calendarConnected ? selectedCalendar : ""; }

    void editAiSuggestion(LadAiSuggestions.Suggestion item, Consumer<Boolean> completion) {
        switch (item.kind()) {
            case TASK -> taskEditor(suggestionTaskList(), null, item, completion);
            case EVENT -> createCalendarEventDialog(item, completion);
            case HABIT, ROUTINE -> habitsUi.editDraft(item.habitDraft(), completion);
        }
    }

    void createAiSuggestion(LadAiSuggestions.Suggestion item, Runnable saved, Consumer<String> result) {
        createAiSuggestion(item, saved, result, true);
    }

    void createAiSuggestion(LadAiSuggestions.Suggestion item, Runnable saved, Consumer<String> result, boolean refresh) {
        JSONObject args = LadAssistant.object("title", item.title(), "date", item.date().toString());
        switch (item.kind()) {
            case TASK -> {
                LadData.put(args, "notes", item.details());
                assistantTask(new LadAssistant.Proposal("create_task", args), result, saved);
            }
            case EVENT -> {
                LadData.put(args, "start", item.start().toString());
                LadData.put(args, "end", item.end().toString());
                LadData.put(args, "description", item.details());
                assistantCalendar(args, result, saved, refresh);
            }
            case HABIT, ROUTINE -> {
                if (!habitsUi.addDraft(item.habitDraft())) {
                    result.accept("Не вдалося підтвердити збереження звички.");
                    return;
                }
                saved.run();
                result.accept(item.kind() == LadAiSuggestions.Kind.ROUTINE ? "Рутину додано." : "Звичку додано.");
            }
        }
    }

    boolean assistantVisible() {
        return screen == 7 && assistantReady();
    }

    boolean assistantReady() {
        return current && !settingsUi.locked() && !isFinishing() && !isDestroyed();
    }

    void warmAssistantSuggestions() { ai.updateSuggestions(); }

    String assistantTaskList() {
        return taskListName(selectedList);
    }

    String taskListName(String listId) {
        for (int i = 0; i < lists.length(); i++) {
            JSONObject list = lists.optJSONObject(i);
            if (list != null && listId.equals(list.optString("id"))) return list.optString("title");
        }
        return "";
    }

    void assistantExecute(LadAssistant.Proposal proposal, Consumer<String> result) {
        JSONObject args = proposal.args();
        switch (proposal.name()) {
            case "open_screen" -> {
                switch (args.optString("screen")) {
                    case "today" -> navigate(0);
                    case "habits" -> navigate(1);
                    case "tasks" -> navigate(2);
                    case "focus" -> navigate(3);
                    case "settings" -> navigate(4);
                    case "calendar" -> navigate(6);
                    case "journal" -> editJournal(LocalDate.now());
                }
                result.accept("Екран відкрито.");
            }
            case "start_focus_session" -> {
                if (focusInProgress() || prefs().contains("focusSession")) {
                    result.accept("Уже є активна або незбережена сесія фокусу.");
                    return;
                }
                openFocus("");
                configureTimer(args.optInt("minutes"), false);
                toggleTimer();
                result.accept(focusRunning() ? "Фокус запущено." : "Таймер не запустився.");
            }
            case "create_event" -> assistantCalendar(proposal.args(), result, null);
            case "create_habit" -> {
                LocalDate start = args.has("date") ? LocalDate.parse(args.optString("date")) : LocalDate.now();
                boolean weekdays = "weekdays".equals(args.optString("frequency"));
                habitsUi.addDraft(HabitUi.dailyDraft(args.optString("title"), args.optString("notes"), start, weekdays, false));
                result.accept("Звичку додано.");
            }
            case "create_journal_entry" -> {
                if (diary.locked()) { result.accept("Щоденник заблоковано"); return; }
                JSONObject note = JournalStore.entry(LocalDate.parse(args.optString("date")));
                LadData.put(note,"text",args.optString("text"));
                diary.store.put(note,"entry");
                result.accept("Запис збережено в щоденнику на пристрої.");
            }
            case "complete_habit", "archive_habit" -> assistantHabit(proposal, result);
            default -> assistantTask(proposal, result, null);
        }
    }

    private void assistantHabit(LadAssistant.Proposal proposal, Consumer<String> result) {
        JSONArray habits = habitsUi.all();
        JSONObject found = null;
        String title = proposal.args().optString("title");
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (habit == null || habit.optBoolean("archived") || !title.equalsIgnoreCase(habit.optString("name"))) continue;
            LadAiContext.Module module = habit.optBoolean("routine") ? LadAiContext.Module.ROUTINES : LadAiContext.Module.HABITS;
            if (!LadAiContext.allowed(this, module)) continue;
            if (found != null) { result.accept("Знайдено кілька звичок з такою назвою."); return; }
            found = habit;
        }
        if (found == null) { result.accept("Активну звичку не знайдено."); return; }
        if ("archive_habit".equals(proposal.name())) LadData.put(found, "archived", true);
        else {
            LocalDate day = LocalDate.now();
            if (found.optInt("mode") != 0 || !HabitPlan.scheduled(found, day)) {
                result.accept("Цю звичку сьогодні потрібно відмітити вручну.");
                return;
            }
            HabitPlan.setBinary(found, day, true, null);
        }
        saveLocal();
        HabitReminder.scheduleAsync(this);
        result.accept("Зміну звички збережено на пристрої.");
    }

    private void assistantCalendar(JSONObject args, Consumer<String> result, Runnable onSaved) {
        assistantCalendar(args, result, onSaved, true);
    }

    void refreshThoughtCalendar() { refreshCalendar(false); }

    private void assistantCalendar(JSONObject args, Consumer<String> result, Runnable onSaved, boolean refresh) {
        if (!calendarConnected || calendarBusy || pendingAuthorization != null) {
            result.accept("Підключи або онови Google Календар перед додаванням події.");
            return;
        }
        LocalDate day = LocalDate.parse(args.optString("date"));
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime start = day.atTime(LocalTime.parse(args.optString("start"))).atZone(zone);
        ZonedDateTime end = day.atTime(LocalTime.parse(args.optString("end"))).atZone(zone);
        if (!end.isAfter(start)) { result.accept("Час події некоректний."); return; }
        String calendar = selectedCalendar;
        long revision = LadAiContext.revision(this);
        calendarBusy = true;
        authorize(GoogleApi.CALENDAR, true, token -> network.execute(() -> {
            String outcome;
            boolean saved = false;
            try {
                GoogleApi api = new GoogleApi(token);
                JSONArray overlapping = api.calendarEvents(calendar, GoogleSync.eventTime(start), GoogleSync.eventTime(end));
                boolean conflict = false;
                for (int i = 0; i < overlapping.length(); i++) {
                    JSONObject item = overlapping.optJSONObject(i);
                    if (item != null && !"cancelled".equals(item.optString("status"))
                        && !"transparent".equals(item.optString("transparency"))) { conflict = true; break; }
                }
                if (revision != LadAiContext.revision(this)) outcome = "Дозволи змінилися. Подію не додано.";
                else if (conflict) outcome = "У вибраному календарі цей час зайнятий. Подію не додано.";
                else {
                    JSONObject event = LadAssistant.object("summary", args.optString("title"),
                        "start", LadAssistant.object("dateTime", GoogleSync.eventTime(start), "timeZone", zone.getId()),
                        "end", LadAssistant.object("dateTime", GoogleSync.eventTime(end), "timeZone", zone.getId()));
                    if (args.has("description")) LadData.put(event, "description", args.optString("description"));
                    api.createCalendarEvent(calendar, event);
                    saved = true;
                    outcome = "Google Календар підтвердив створення події.";
                }
            } catch (Exception error) {
                outcome = "Google Календар не підтвердив створення. Перед повтором перевір розклад.";
            }
            String delivered = outcome;
            boolean created = saved;
            onScreen(() -> {
                calendarBusy = false;
                if (created && onSaved != null) onSaved.run();
                result.accept(delivered);
                if (created && refresh) refreshCalendar(false);
            });
        }), failure -> { calendarBusy = false; result.accept(failure); });
    }

    private String taskPriorityKey(String list, String id) {
        return "taskPriority/" + list + "/" + id;
    }

    private String aiTaskKey(String list, String id) { return "aiTask/" + list + "/" + id; }

    private void markAiTask(String list, String id) {
        if (!id.isEmpty()) prefs().edit().putBoolean(aiTaskKey(list, id), true).apply();
    }

    int taskPriority(String list, String id) {
        return prefs().getInt(taskPriorityKey(list, id), 0);
    }

    void createGoalTask(String title, String notes, LocalDate due,
                        Consumer<String> onCreatedId, Consumer<String> result) {
        JSONObject args = LadAssistant.object("title", title);
        if (notes != null && !notes.isEmpty()) LadData.put(args, "notes", notes);
        if (due != null) LadData.put(args, "date", due.toString());
        assistantTask(new LadAssistant.Proposal("create_task", args), result, null, onCreatedId);
    }

    private void assistantTask(LadAssistant.Proposal proposal, Consumer<String> result, Runnable onSaved) {
        assistantTask(proposal, result, onSaved, null);
    }

    private void assistantTask(LadAssistant.Proposal proposal, Consumer<String> result,
                               Runnable onSaved, Consumer<String> onCreatedId) {
        String list = selectedList;
        JSONArray entries = tasks.get(list);
        if (entries == null || busy || pendingAuthorization != null) {
            result.accept("Список завдань недоступний або синхронізується. Спробуй після оновлення.");
            return;
        }
        JSONObject args = proposal.args();
        String title = args.optString("title");
        JSONObject found = null;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject task = entries.optJSONObject(i);
            if (task == null || task.optBoolean("deleted") || !title.equalsIgnoreCase(task.optString("title"))) continue;
            if (found != null) {
                result.accept("У списку кілька справ з такою назвою. Вибери потрібну у вкладці «Завдання».");
                return;
            }
            found = task;
        }
        String name = proposal.name();
        if ("delete_task".equals(name) && found != null && found.has("assignmentInfo")) {
            result.accept("Призначену справу можна видалити лише у джерелі призначення.");
            return;
        }
        boolean create = name.equals("create_task");
        if (create == (found != null)) {
            result.accept(create ? "Справа з такою назвою вже є в списку." : "Справу з такою назвою не знайдено.");
            return;
        }
        JSONObject patch = new JSONObject();
        if (create) LadData.put(patch, "title", title);
        if (create && args.has("notes")) LadData.put(patch, "notes", args.optString("notes"));
        if (args.has("date")) setTaskDue(patch, LocalDate.parse(args.optString("date")));
        if (name.equals("complete_task")) LadData.put(patch, "status", "completed");
        if (name.equals("reopen_task")) {
            LadData.put(patch, "status", "needsAction");
            LadData.put(patch, "completed", JSONObject.NULL);
        }
        String id = found == null ? "" : found.optString("id");
        if (!create && id.isEmpty()) {
            result.accept("Не вдалося визначити справу для зміни.");
            return;
        }
        if (name.equals("set_task_priority")) {
            int priority = args.optString("priority").equals("high") ? 2 : args.optString("priority").equals("medium") ? 1 : 0;
            var edit = prefs().edit();
            if (priority == 0) edit.remove(taskPriorityKey(list, id));
            else edit.putInt(taskPriorityKey(list, id), priority);
            result.accept(edit.commit() ? "Пріоритет збережено в «Ладі» на цьому пристрої."
                : "Не вдалося зберегти пріоритет.");
            return;
        }
        long revision = LadAiContext.revision(this);
        String[] createdId = {""};
        taskOperation(false, new TaskWrite() {
            @Override public void run(GoogleApi api) throws Exception {
                if (revision != LadAiContext.revision(MainActivity.this)) throw new IllegalStateException("Дозволи змінилися");
                JSONArray cloud = api.tasks(list);
                boolean targetValid = false;
                for (int i = 0; i < cloud.length(); i++) {
                    JSONObject task = cloud.optJSONObject(i);
                    if (task == null || task.optBoolean("deleted")) continue;
                    if (create && title.equalsIgnoreCase(task.optString("title"))) throw new IllegalStateException("Дублікат");
                    if (!create && id.equals(task.optString("id")) && title.equalsIgnoreCase(task.optString("title"))
                        && (!name.equals("delete_task") || !task.has("assignmentInfo"))) targetValid = true;
                }
                if (!create && !targetValid || revision != LadAiContext.revision(MainActivity.this)) {
                    throw new IllegalStateException("Справу або дозволи змінено");
                }
                if (create) {
                    createdId[0] = api.createTask(list, patch).optString("id");
                    markAiTask(list, createdId[0]);
                } else if (name.equals("delete_task")) api.deleteTask(list, id);
                else api.updateTask(list, id, patch);
            }
            @Override public void finish(boolean saved) {
                if (saved && onCreatedId != null) onCreatedId.accept(createdId[0]);
                if (saved && onSaved != null) onSaved.run();
                result.accept(saved ? "Google Tasks підтвердив операцію."
                    : "Google Tasks не підтвердив операцію. Перед повтором перевір список.");
            }
        });
    }

    void refreshAi() {
        if (screen == 7) render();
    }

    void connectGoogle() {
        refreshGoogle(true);
    }

    private void refreshGoogle(boolean interactive) {
        if (busy || calendarBusy || pendingAuthorization != null) return;
        authorize(GoogleApi.TASKS, interactive, token -> {
            taskOperation(interactive, null, token);
            refreshCalendar(interactive, token);
        }, message -> { if (interactive) toast(message); });
    }

    private void withGoogleToken(String token, String scope, boolean prompt, Consumer<String> ready, Consumer<String> failed) {
        if (token == null) authorize(scope, prompt, ready, failed);
        else ready.accept(token);
    }

    private void authorize(String scope, boolean prompt, Consumer<String> ready, Consumer<String> failed) {
        if (pendingAuthorization != null) {
            failed.accept("Інше підключення Google ще триває.");
            return;
        }
        pendingAuthorization = ready;
        failedAuthorization = failed;
        requestedScope = scope;
        var authorization = Identity.getAuthorizationClient(this);
        authorization.authorize(GoogleApi.request(scope)).addOnSuccessListener(result -> onScreen(() -> {
            if (result.hasResolution() && prompt && result.getPendingIntent() != null) {
                try {
                    startIntentSenderForResult(result.getPendingIntent().getIntentSender(), OAUTH, null, 0, 0, 0);
                } catch (IntentSender.SendIntentException error) {
                    finishAuthorization(null, "Не вдалося відкрити вікно дозволу Google. Спробуй ще раз.");
                }
            } else if (result.hasResolution()) {
                finishAuthorization(null, "Google просить повторно надати доступ.");
            } else {
                acceptAuthorization(result);
            }
        })).addOnFailureListener(error -> onScreen(() -> finishAuthorization(null, authorizationError(error))));
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (diary.media.result(requestCode,resultCode,result)) return;
        if (settingsUi.handleActivityResult(requestCode, resultCode, result)) return;
        if (requestCode == LadAi.EXPORT_CONVERSATION && resultCode == Activity.RESULT_OK && result != null) {
            ai.handleExportResult(result.getData());
            return;
        }
        if (requestCode != OAUTH || pendingAuthorization == null) return;
        android.util.Log.i("LadGoogle", "Consent returned code=" + resultCode + ", hasData=" + (result != null));
        if (result == null) {
            finishAuthorization(null, resultCode == RESULT_CANCELED
                ? "Підключення Google не завершено. Вибери акаунт і підтвердь дозвіл. Якщо вікно закривається, перевір реєстрацію Android OAuth-клієнта для «Ладу»."
                : "Google не повернув результат підключення. Спробуй ще раз.");
            return;
        }
        try {
            var client = Identity.getAuthorizationClient(this);
            acceptAuthorization(client.getAuthorizationResultFromIntent(result));
        } catch (ApiException error) {
            finishAuthorization(null, authorizationError(error));
        }
    }

    private void acceptAuthorization(AuthorizationResult result) {
        String token = result.getAccessToken();
        if (token == null || token.isEmpty() || !result.getGrantedScopes().contains(requestedScope)) {
            finishAuthorization(null, "Google не надав потрібного дозволу. Під час підключення підтвердь доступ.");
            return;
        }
        finishAuthorization(token, null);
    }

    private String authorizationError(Exception error) {
        if (!(error instanceof ApiException api)) return "Не вдалося підключити Google. Спробуй ще раз.";
        int code = api.getStatusCode();
        android.util.Log.w("LadGoogle", "Authorization failed status=" + code);
        return switch (code) {
            case CommonStatusCodes.DEVELOPER_ERROR ->
                "Google відхилив OAuth-клієнт (код 10). Перевір пакет app.lad.android, SHA-1 підпису та доступ тестового акаунта в Google Cloud.";
            case CommonStatusCodes.NETWORK_ERROR ->
                "Google не відповів через помилку мережі. Перевір інтернет і спробуй ще раз.";
            case CommonStatusCodes.CANCELED ->
                "Підключення Google скасовано. Повтори підключення й підтвердь доступ.";
            default -> "Google не надав доступ (код " + code + "). Перевір налаштування OAuth та доступ акаунта.";
        };
    }

    private void finishAuthorization(String token, String message) {
        Consumer<String> ready = pendingAuthorization;
        Consumer<String> failed = failedAuthorization;
        pendingAuthorization = null;
        failedAuthorization = null;
        requestedScope = null;
        if (ready == null) return;
        if (token == null) failed.accept(message);
        else ready.accept(token);
    }

    private void toggleCloudBackup() {
        if (store.local.getBoolean(BackupWorker.ENABLED, false)) {
            store.local.edit().putBoolean(BackupWorker.ENABLED, false).apply();
            BackupWorker.schedule(this, false);
            render();
            return;
        }
        authorize(GoogleApi.DRIVE, true, token -> {
            store.local.edit().putBoolean(BackupWorker.ENABLED, true)
                .putBoolean(BackupWorker.NEEDS_ACCESS, false).apply();
            BackupWorker.schedule(this, true);
            render();
        }, this::toast);
    }

    private void manualBackup() {
        authorize(GoogleApi.DRIVE, true, token -> network.execute(() -> {
            try {
                BackupWorker.save(store, new GoogleApi(token), true);
                onScreen(() -> {
                    toast("Копію збережено на Google Диску.");
                    refreshVisible();
                });
            } catch (Exception error) {
                onScreen(() -> toast(readableError(error)));
            }
        }), this::toast);
    }

    private void restoreBackup() {
        authorize(GoogleApi.DRIVE, true, token -> network.execute(() -> {
            try {
                String snapshot = new GoogleApi(token).latestBackup();
                JSONObject restored = snapshot == null ? null : LadData.parse(snapshot);
                if (restored != null) JournalMedia.download(this,new GoogleApi(token),restored);
                onScreen(() -> {
                    if (restored == null) {
                        toast("На Google Диску ще немає резервної копії «Ладу».");
                        return;
                    }
                    confirmRestore(restored);
                });
            } catch (Exception error) {
                onScreen(() -> toast(readableError(error)));
            }
        }), this::toast);
    }

    private void confirmRestore(JSONObject restored) {
        boolean excludesJournal = restored.optBoolean("journalExcluded");
        boolean hasExtras = LadDatabase.hasExtras(restored) || restored.has("goals") || restored.has("dayPlans") || restored.has("places");
        boolean hasPlaces = restored.has("places");
        if (!excludesJournal && diary.locked()) {
            diary.access(() -> confirmRestore(restored)); return;
        }
        String message = excludesJournal
            ? (hasExtras ? "Поточні звички, цілі, плани дня й відмітки будуть замінені. Записи щоденника залишаться на телефоні."
                : "Поточні звички й відмітки будуть замінені. Записи щоденника залишаться на телефоні.")
            : (hasExtras ? "Поточні звички, цілі, плани дня, відмітки й щоденник будуть замінені даними з цієї копії."
                : "Поточні звички, відмітки й щоденник будуть замінені даними з цієї копії.");
        dialog().setTitle("Відновити резервну копію?")
            .setMessage(message)
            .setNegativeButton("Скасувати", null).setPositiveButton("Відновити", (dialog, which) -> {
                if (!excludesJournal && diary.locked()) { toast("Спершу розблокуй щоденник."); return; }
                diary.store.restore(restored);
                data = restored;
                saveLocal();
                HabitReminder.scheduleAsync(this);
                if (hasPlaces) network.execute(() -> LadGeofence.sync(this));
                toast("Дані відновлено.");
                refreshVisible();
            }).show();
    }

    private void openFocus(String name) {
        openFocus(name, "", null, null);
    }

    private void openFocus(String name, String habitId, LocalDate day, Double target) {
        var prefs = store.local;
        String habitDay = day == null ? null : day.toString();
        if (!focusInProgress() && !prefs.contains("focusSession")) {
            var edit = prefs.edit().putString(FocusAlarm.LABEL, name).putString("focusHabit", habitId)
                .putString("focusHabitDay", habitDay);
            if (target != null) {
                edit.putBoolean("focusCountUp", target <= 0)
                    .remove(FocusCycle.ROUNDS).remove(FocusCycle.PHASE).remove(FocusAlarm.DEADLINE);
                if (target > 0) {
                    edit.putLong(FocusCycle.DURATION_OVERRIDE, Math.max(1, Math.round(target * 60)) * 1000);
                } else edit.remove(FocusCycle.DURATION_OVERRIDE);
            } else edit.remove(FocusCycle.DURATION_OVERRIDE);
            edit.apply();
        } else if (target != null && (day == null ? !habitId.equals(prefs.getString("focusHabit", ""))
            : !focusBelongsToHabit(habitId, day))) {
            toast("Збережи або скинь поточну сесію, щоб відкрити таймер цієї звички.");
        }
        screen = 3;
        render();
    }

    private final FocusUi focusUi = new FocusUi(this);

    Button focusStart() {
        boolean running = focusRunning();
        startPause = primary(running ? "Пауза" : "Почати", running ? R.drawable.lad_pause : R.drawable.lad_play,
            this::toggleTimer);
        return startPause;
    }

    void attachFocusDistraction(LinearLayout panel) {
        distractionButton = action(distractionLabel(), R.drawable.lad_bell, this::pickDistraction);
        panel.addView(distractionButton);
    }

    void timerDial(LinearLayout panel, int height) {
        FrameLayout dial = new FrameLayout(this);
        focusDial = new FocusDial(this, SOFT, GREEN, glass.enabled);
        dial.addView(focusDial, new FrameLayout.LayoutParams(-1, -1));
        clock = label("", 45, INK, true);
        clock.setGravity(Gravity.CENTER);
        clock.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        if (glass.enabled) {
            height = glass.compact() ? 202 : 246;
            clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            clock.setSingleLine();
            clock.setAutoSizeTextTypeUniformWithConfiguration(18, 54, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            clock.setPadding(dp(25), 0, dp(25), 0);
        }
        dial.addView(clock, new FrameLayout.LayoutParams(-1, -1));
        panel.addView(dial, new LinearLayout.LayoutParams(-1, dp(height)));
        focusStatus = label("", 15, MUTED, false);
        focusStatus.setGravity(Gravity.CENTER);
        panel.addView(focusStatus);
    }

    void selectFocusHabit() {
        if (focusInProgress() || prefs().contains("focusSession")) {
            toast("Збережи або скинь сесію, щоб вибрати іншу звичку.");
            return;
        }
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<JSONObject> options = new ArrayList<>();
        labels.add("Без звички");
        JSONArray habits = habitsUi.all();
        for (int i = 0; i < habits.length(); i++) {
            JSONObject habit = habits.optJSONObject(i);
            if (!habit.optBoolean("archived")) {
                options.add(habit);
                labels.add(habit.optString("name"));
            }
        }
        dialog().setTitle("Звичка для фокусування")
            .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                if (index == 0) openFocus("");
                else openHabitFocus(options.get(index - 1));
            }).show();
    }

    void focusAlertSettings() {
        String[] keys = {FocusAlarm.SOUND, FocusAlarm.VIBRATION, "focusConfirmSave"};
        boolean[] current = {prefs().getBoolean(keys[0], true), prefs().getBoolean(keys[1], true),
            prefs().getBoolean(keys[2], false)};
        dialog().setTitle("Налаштування таймера")
            .setMultiChoiceItems(new String[]{"Звук", "Вібрація", "Підтвердження збереження без звички"},
                current, (dialog, index, checked) -> current[index] = checked)
            .setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", (dialog, which) -> {
                var edit = prefs().edit();
                for (int i = 0; i < keys.length; i++) edit.putBoolean(keys[i], current[i]);
                edit.apply();
            }).show();
    }

    void maybeSaveFocusSession() {
        if (!focusRunning() && prefs().contains("focusSession") && prefs().getBoolean("focusConfirmSave", false)
            && prefs().getString("focusHabit", "").isEmpty()) {
            dialog().setTitle("Зберегти сесію без звички?")
                .setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", (dialog, which) -> saveFocusSession()).show();
        } else saveFocusSession();
    }

    // ---------- Відволікання і глибокі години ----------

    private String distractionLabel() {
        int count = store.local.getInt("focusDistractions", 0);
        return count == 0 ? "Відволікання" : "Відволікання · " + count;
    }

    /** Діалог вибору причини відволікання під час сесії. */
    private void pickDistraction() {
        if (!focusInProgress()) {
            toast("Спочатку почни сесію.");
            return;
        }
        String[] presets = {"Телефон або месенджери", "Розмова", "Соцмережі", "Їжа або кава", "Інше…"};
        dialog().setTitle("Що відволікло?")
            .setItems(presets, (dialog, index) -> {
                if (index == presets.length - 1) {
                    LinearLayout body = dialogBody();
                    EditText note = field(body, "Що це було?", "", false);
                    dialog().setTitle("Відволікання").setView(body)
                        .setNegativeButton("Скасувати", null)
                        .setPositiveButton("Додати", (d, w) -> addDistraction(note.getText().toString().trim(), true)).show();
                } else addDistraction(presets[index], true);
            }).show();
    }

    private void addDistraction(String note, boolean refresh) {
        if (note.isEmpty()) return;
        var prefs = store.local;
        JSONArray log;
        try {
            log = new JSONArray(prefs.getString("focusDistractionsLog", "[]"));
        } catch (Exception bad) {
            log = new JSONArray();
        }
        JSONObject item = new JSONObject();
        LadData.put(item, "at", LocalTime.now().format(DISTRACTION_TIME));
        LadData.put(item, "note", note);
        log.put(item);
        prefs.edit().putInt("focusDistractions", prefs.getInt("focusDistractions", 0) + 1)
            .putString("focusDistractionsLog", log.toString()).apply();
        if (refresh) render();
    }

    /** Автопідрахунок: перемикає доступ до статистики використання застосунків. */
    void toggleAutoDistract() {
        if (!prefs().getBoolean("focusAutoDistract", false) && !DigitalBalance.allowed(this)) {
            DigitalBalance.settings(this);
            toast("Дозволь доступ до використання застосунків, потім увімкни ще раз.");
            return;
        }
        boolean on = !prefs().getBoolean("focusAutoDistract", false);
        var edit = prefs().edit().putBoolean("focusAutoDistract", on).putLong("focusUsageScan", System.currentTimeMillis());
        if (!prefs().getBoolean(DigitalBalance.ENABLED, false)) FocusTrace.change(prefs(), edit, on);
        edit.apply();
        render();
        toast(on ? "Автопідрахунок увімкнено: перемикання застосунків рахуватимуться." : "Автопідрахунок вимкнено.");
    }

    /** Тижнева діаграма «глибоких годин»: хвилини фокусу за останні 7 днів. */
    void deepHours(LinearLayout body) {
        LocalDate today = LocalDate.now();
        long[] minutes = new long[7];
        JSONArray records = data.optJSONArray("focusSessions");
        for (int i = 0; records != null && i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record == null || record.optLong("seconds") <= 0) continue;
            try {
                long between = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(record.optString("date")), today);
                if (between >= 0 && between < 7) minutes[6 - (int) between] += record.optLong("seconds") / 60;
            } catch (Exception ignored) {
            }
        }
        LinearLayout card = card(body, "Глибокі години");
        long total = 0;
        long max = 0;
        for (long value : minutes) {
            total += value;
            max = Math.max(max, value);
        }
        card.addView(label(total == 0 ? "За останні 7 днів фокус-сесій ще не було." :
            "Всього за тиждень: " + focusSpan(total), 14, MUTED, false));
        if (max == 0) return;
        space(card, 8);
        String[] names = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд"};
        for (int i = 0; i < 7; i++) {
            LocalDate day = today.minusDays(6 - i);
            LinearLayout line = row();
            line.addView(label(names[day.getDayOfWeek().getValue() - 1] + " " + day.getDayOfMonth(), 13, MUTED, false),
                new LinearLayout.LayoutParams(dp(52), -2));
            View bar = new View(this);
            bar.setBackground(shape(i == 6 ? GREEN : SOFT, 8));
            long value = minutes[i];
            line.addView(bar, new LinearLayout.LayoutParams(0, dp(14),
                value == 0 ? 0.015f : Math.max(0.06f, value / (float) max)));
            line.addView(label(value == 0 ? "—" : focusSpan(value), 12, MUTED, false),
                new LinearLayout.LayoutParams(dp(92), -2));
            card.addView(line);
            space(card, 6);
        }
    }

    private String focusSpan(long minutes) {
        return minutes >= 60 ? minutes / 60 + " год " + minutes % 60 + " хв" : minutes + " хв";
    }

    void customTimer() {
        LinearLayout body = dialogBody();
        EditText minutes = field(body, "Хвилини", Integer.toString(minutes()), false);
        minutes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        androidx.appcompat.app.AlertDialog dialog = dialog().setTitle("Тривалість фокусу")
            .setView(body).setNegativeButton("Скасувати", null).setPositiveButton("Зберегти", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int value = Integer.parseInt(minutes.getText().toString());
                if (value < 1 || value > 180) {
                    minutes.setError("Від 1 до 180 хвилин");
                    return;
                }
                configureTimer(value, false);
                dialog.dismiss();
            } catch (NumberFormatException error) {
                minutes.setError("Від 1 до 180 хвилин");
            }
        });
    }

    int minutes() {
        return store.local.getInt("focusMinutes", 25);
    }

    boolean countUp() {
        return store.local.getBoolean("focusCountUp", false);
    }

    void configureIntervals() {
        if (focusInProgress()) {
            toast("Спочатку збережи або скинь поточну сесію.");
            return;
        }
        LinearLayout body = column();
        EditText work = intervalField(body, "Тривалість фокусу, хв", minutes());
        EditText rest = intervalField(body, "Тривалість перерви, хв", store.local.getInt(FocusCycle.BREAK, 5));
        EditText rounds = intervalField(body, "Кількість циклів", store.local.getInt(FocusCycle.ROUNDS, 4));
        LadForm form = new LadForm(this, "Інтервальний таймер", body);
        form.primary.setText("Застосувати");
        form.primary.setOnClickListener(view -> {
            int workMinutes = intervalValue(work, 1, 180);
            if (workMinutes == 0) return;
            int restMinutes = intervalValue(rest, 1, 60);
            if (restMinutes == 0) return;
            int cycles = intervalValue(rounds, 2, 20);
            if (cycles == 0) return;
            store.local.edit().putInt("focusMinutes", workMinutes).putBoolean("focusCountUp", false)
                .putInt(FocusCycle.BREAK, restMinutes).putInt(FocusCycle.ROUNDS, cycles).remove(FocusCycle.PHASE)
                .remove(FocusCycle.DURATION_OVERRIDE)
                .remove(FocusAlarm.DEADLINE).remove("focusSession").apply();
            form.dismiss();
            render();
        });
        form.show();
    }

    private EditText intervalField(LinearLayout body, String label, int value) {
        EditText field = LadForm.field(this, body, label, "", Integer.toString(value), false);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        return field;
    }

    private static int intervalValue(EditText field, int min, int max) {
        try {
            int value = Integer.parseInt(field.getText().toString());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
        }
        field.requestFocus();
        field.setError("Введи ціле число від " + min + " до " + max);
        return 0;
    }

    boolean focusInProgress() {
        return focusRunning() || store.local.getLong(FocusAlarm.REMAINING, 0) > 0
            || store.local.getLong(FocusAlarm.UP_ELAPSED, 0) > 0;
    }

    void configureTimer(int minutes, boolean up) {
        if (focusInProgress()) {
            toast("Спочатку скинь поточну сесію.");
            return;
        }
        store.local.edit().putInt("focusMinutes", minutes).putBoolean("focusCountUp", up)
            .remove(FocusAlarm.DEADLINE).remove(FocusCycle.ROUNDS).remove(FocusCycle.PHASE)
            .remove(FocusCycle.DURATION_OVERRIDE)
            .remove("focusSession").apply();
        render();
    }

    private boolean focusRunning() {
        return focusRunning(System.currentTimeMillis());
    }

    private boolean focusRunning(long now) {
        return countUp() ? store.local.getLong(FocusAlarm.UP_START, 0) > 0
            : store.local.getLong(FocusAlarm.DEADLINE, 0) > now;
    }

    void toggleTimer() {
        var prefs = store.local;
        long now = System.currentTimeMillis();
        if (prefs.contains(FocusStore.ACTIVE) && prefs.contains(FocusAlarm.DEADLINE)
                && prefs.getLong(FocusAlarm.DEADLINE, 0) <= now) {
            checkFocusDeadline();
            toast("Збережи завершену сесію.");
            return;
        }
        if (FocusAlarm.pause(this, prefs, now)) {
            updateClock();
            return;
        }
        if (countUp()) {
            var edit = prefs.edit().putLong(FocusAlarm.UP_START, now).putLong("focusUsageScan", now);
            FocusTrace.resume(prefs, edit, now, !prefs.contains("focusSession"));
            if (!prefs.contains("focusSession")) edit.putString("focusSession", UUID.randomUUID().toString());
            edit.apply();
            FocusAlarm.ongoing(this);
            if (!prefs.contains(FocusStore.ACTIVE)) enableFocusMode();
        } else {
            long remaining = prefs.getLong(FocusAlarm.REMAINING, FocusCycle.duration(prefs, 0));
            long end = now + remaining;
            var edit = prefs.edit().putLong(FocusAlarm.DEADLINE, end).remove(FocusAlarm.REMAINING);
            FocusTrace.resume(prefs, edit, now, !prefs.contains(FocusAlarm.REMAINING));
            if (!prefs.contains(FocusAlarm.REMAINING)) {
                edit.remove(FocusCycle.PHASE).putString("focusSession", UUID.randomUUID().toString());
            }
            edit.putLong("focusUsageScan", now).apply();
            FocusAlarm.schedule(this, end);
            FocusAlarm.ongoing(this);
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 105);
            }
            if (!prefs.contains(FocusStore.ACTIVE)) enableFocusMode();
        }
        updateClock();
        scheduleTicker();
    }

    void resetTimer() {
        boolean single = prefs().contains(FocusStore.ACTIVE);
        var reset = store.local.edit();
        FocusTrace.clear(reset);
        reset.remove(FocusAlarm.DEADLINE).remove(FocusAlarm.REMAINING)
            .remove(FocusStore.ACTIVE).remove(FocusStore.DATE)
            .remove(FocusAlarm.UP_START).remove(FocusAlarm.UP_ELAPSED).remove(FocusAlarm.LABEL)
            .remove(FocusCycle.PHASE).remove(FocusCycle.DURATION_OVERRIDE)
            .remove("focusHabit").remove("focusHabitDay").remove("focusSession")
            .remove("focusDistractions").remove("focusDistractionsLog").remove("focusUsageScan").apply();
        FocusAlarm.cancel(this);
        FocusAlarm.clear(this);
        if (!single) disableFocusMode();
        render();
    }

    void enableFocusMode() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && !nm.isNotificationPolicyAccessGranted()) {
                startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            } else if (nm != null) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
            }
        }
        if (screen == 3) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null) am.setRingerMode(AudioManager.RINGER_MODE_SILENT);
            } catch (Exception ignored) {}
        }
    }

    void disableFocusMode() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
        }
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
        } catch (Exception ignored) {}
    }

    private void checkFocusDeadline() {
        long pendingDeadline = store.local.getLong(FocusAlarm.DEADLINE, 0);
        if (pendingDeadline > 0 && pendingDeadline <= System.currentTimeMillis()
            && store.local.getLong(FocusAlarm.SIGNALED, 0) != pendingDeadline) {
            FocusAlarm.signalDue(this);
        }
    }

    boolean timerViewVisible(View view) {
        return current && view != null && view.getWindowVisibility() == View.VISIBLE
            && view.isShown() && view.getGlobalVisibleRect(timerVisibleBounds);
    }

    private static void setTimerText(TextView view, String text) {
        if (!TextUtils.equals(view.getText(), text)) view.setText(text);
    }

    void updateClock() {
        boolean showClock = timerViewVisible(clock);
        boolean showDial = timerViewVisible(focusDial);
        boolean showControls = timerViewVisible(startPause);
        boolean showStatus = timerViewVisible(focusStatus);
        if (!showClock && !showDial && !showControls && !showStatus) return;
        long now = System.currentTimeMillis();
        long deadline = store.local.getLong(FocusAlarm.DEADLINE, 0);
        boolean up = countUp();
        long start = store.local.getLong(FocusAlarm.UP_START, 0);
        long paused = store.local.getLong(up ? FocusAlarm.UP_ELAPSED : FocusAlarm.REMAINING, 0);
        if (showClock || showDial) {
            long seconds;
            if (up) seconds = (paused + (start > 0 ? Math.max(0, now - start) : 0)) / 1000;
            else if (deadline > 0) seconds = (Math.max(0, deadline - now) + 999) / 1000;
            else seconds = paused > 0 ? (paused + 999) / 1000 : FocusCycle.duration(store.local, 0) / 1000;
            if (showClock && seconds != displayedFocusSecond) {
                displayedFocusSecond = seconds;
                long hours = seconds / 3600;
                setTimerText(clock, hours > 0
                    ? String.format(Locale.ROOT, "%02d:%02d:%02d", hours, (seconds / 60) % 60, seconds % 60)
                    : String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60));
            }
            if (showDial) {
                long duration = FocusCycle.duration(store.local, store.local.getInt(FocusCycle.PHASE, 0));
                focusDial.show(up ? (seconds % 60) / 60f : seconds * 1000f / duration);
            }
        }
        boolean running = up ? start > 0 : deadline > now;
        if (showControls) {
            boolean finished = !up && deadline > 0 && !running && prefs().contains(FocusStore.ACTIVE);
            startPause.setEnabled(!finished);
            String nextLabel = finished ? "Час вийшов" : running ? "Пауза" : paused > 0 ? "Продовжити" : "Почати";
            if (!nextLabel.contentEquals(startPause.getText())) {
                startPause.setText(nextLabel);
                setButtonIcon(startPause, finished ? R.drawable.lad_check : running ? R.drawable.lad_pause : R.drawable.lad_play);
            }
        }
        if (showStatus) {
            String status = !up && deadline > 0 && !running ? "Сесію завершено" : store.local.getInt(FocusCycle.ROUNDS, 0) > 0
                ? FocusCycle.phaseLabel(store.local) : "";
            int distractions = store.local.getInt("focusDistractions", 0);
            if ((running || paused > 0) && distractions > 0) {
                status = (status.isEmpty() ? "" : status + " · ") + "Відволікань: " + distractions;
            }
            setTimerText(focusStatus, status);
        }
    }

    void updateFocusDistractions() {
        if (timerViewVisible(distractionButton)) setTimerText(distractionButton, distractionLabel());
        updateClock();
    }

    void saveFocusSession() {
        if (focusRunning()) {
            toast("Призупини таймер або дочекайся завершення.");
            return;
        }
        var prefs = store.local;
        String session = prefs.getString("focusSession", "");
        if (session.isEmpty()) {
            toast("Спочатку почни сесію.");
            return;
        }
        long millis = focusElapsedMillis(System.currentTimeMillis());
        if (millis < 1000) {
            toast("Немає часу фокусування для збереження.");
            return;
        }
        JSONArray records = data.optJSONArray("focusSessions");
        if (records == null) {
            records = new JSONArray();
            LadData.put(data, "focusSessions", records);
        }
        for (int i = 0; i < records.length(); i++) if (session.equals(records.optJSONObject(i).optString("id"))) {
            resetTimer();
            return;
        }
        LocalDate day = LocalDate.now();
        JSONObject record = new JSONObject();
        LadData.put(record, "id", session);
        LadData.put(record, "date", day.toString());
        LadData.put(record, "name", prefs.getString(FocusAlarm.LABEL, ""));
        if (prefs.contains(FocusStore.ACTIVE)) LadData.put(record, "source", prefs.getString(FocusStore.ACTIVE, ""));
        LadData.put(record, "seconds", millis / 1000);
        int distractions = prefs.getInt("focusDistractions", 0);
        if (distractions > 0) {
            LadData.put(record, "distractions", distractions);
            LadData.put(record, "distractionLog", prefs.getString("focusDistractionsLog", "[]"));
        }
        records.put(record);
        String habitId = prefs.getString("focusHabit", "");
        if (!habitId.isEmpty()) {
            String habitDay = prefs.getString("focusHabitDay", null);
            LocalDate progressDay = habitDay == null ? day : LocalDate.parse(habitDay);
            JSONArray habits = habitsUi.all();
            for (int i = 0; i < habits.length(); i++) {
                JSONObject habit = habits.optJSONObject(i);
                if (!habitId.equals(habit.optString("id")) || habit.optInt("mode") != 2) continue;
                JSONObject entry = HabitPlan.entry(habit, progressDay);
                if (habit.optBoolean("archived") || (!HabitPlan.scheduled(habit, progressDay)
                    && (habitDay == null || (entry == null && !HabitPlan.hasResult(habit, progressDay))))) break;
                double previous = entry == null ? 0 : entry.optDouble("value", 0);
                HabitPlan.setProgress(habit, progressDay, previous + millis / 60_000.0, null);
                break;
            }
        }
        if (!saveLocal()) return;
        FocusTrace.save(this, prefs, session, System.currentTimeMillis());
        HabitReminder.scheduleAsync(this);
        resetTimer();
        toast("Сесію збережено.");
    }

    void focusHistory() {
        JSONArray records = data.optJSONArray("focusSessions");
        LinearLayout body = dialogBody();
        if (records == null || records.length() == 0) {
            body.addView(label("Збережених сесій ще немає.", 15, MUTED, false));
        } else for (int i = records.length() - 1; i >= 0; i--) {
            JSONObject record = records.optJSONObject(i);
            long seconds = record.optLong("seconds");
            String name = record.optString("name");
            int distractions = record.optInt("distractions", 0);
            body.addView(label(record.optString("date") + " · " + (seconds / 60) + " хв " + (seconds % 60) + " с"
                + (name.isEmpty() ? "" : " · " + name)
                + (distractions > 0 ? " · відволікань: " + distractions : ""), 16, INK, false));
            space(body, 8);
        }
        dialog().setTitle("Історія фокусування").setView(scrollDialog(body))
            .setPositiveButton("Закрити", null).show();
    }

    void fullTimer() {
        if (!focusRunning()) toggleTimer();
        fullscreen = true;
        focusDial = null;
        startPause = null;
        distractionButton = null;
        focusStatus = null;
        LinearLayout frame = column();
        if (glass.enabled && glass.strength != 0) frame.setBackground(new Glass.Lake(glass.sky()));
        else frame.setBackgroundColor(0xFF111B17);
        frame.setGravity(Gravity.CENTER);
        frame.setPadding(dp(16), 0, dp(16), 0);
        clock = label("", 70, 0xFFFFFEF8, true);
        displayedFocusSecond = -1;
        clock.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        clock.setGravity(Gravity.CENTER);
        clock.setContentDescription("Відлік таймера. Торкнися, щоб вийти з повноекранного режиму.");
        clock.setOnClickListener(view -> render());
        frame.setOnClickListener(view -> render());
        frame.addView(clock);
        shellAttached = false;
        setContentView(frame);
        systemBars(true);
        updateClock();
        scheduleTicker();
    }

    @SuppressWarnings("deprecation")
    private void systemBars(boolean hide) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (hide) {
                    controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(WindowInsets.Type.systemBars());
                } else controller.show(WindowInsets.Type.systemBars());
            }
        } else {
            int mask = berry ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if (hide) mask |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(mask);
        }
    }

    @Override public void onBackPressed() {
        if (screen == 6 && diary.returnToFeed) { diary.returnToFeed=false; navigate(9); return; }
        if (fullscreen) render();
        else if (screen == 4 && settingsUi.back()) return;
        else if (screen != 0) {
            navigate(0);
        } else super.onBackPressed();
    }

    private void notificationSettings() {
        startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }

    private void alarmSettings() {
        if (Build.VERSION.SDK_INT < 31) return;
        AlarmManager alarms = getSystemService(AlarmManager.class);
        if (alarms.canScheduleExactAlarms()) {
            toast("Точні будильники вже дозволено.");
            return;
        }
        startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
    }

    void pickDate(LocalDate initial, Consumer<LocalDate> chosen) {
        new DatePickerDialog(this, (view, year, month, day) -> chosen.accept(LocalDate.of(year, month + 1, day)),
            initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
    }

    JSONObject dataSnapshot() { return data; }

    JSONObject geminiContext(java.util.Set<String> modules) {
        long now = System.currentTimeMillis();
        long maxAge = java.util.concurrent.TimeUnit.HOURS.toMillis(2);
        boolean freshTasks = tasksLoadedAt > 0 && now - tasksLoadedAt >= 0 && now - tasksLoadedAt <= maxAge;
        boolean freshCalendar = calendarLoadedAt > 0 && now - calendarLoadedAt >= 0
            && now - calendarLoadedAt <= maxAge && selectedCalendar.equals(loadedCalendar);
        return LadAiContext.snapshot(this, LocalDate.now(), data, tasks, freshTasks,
            freshCalendar ? calendarEvents : null, loadedCalendarFrom, loadedCalendarTo, modules, this::taskPriority);
    }

    boolean commitHabitChanges() {
        clearScheduleEntryCache();
        if (!saveLocal()) return false;
        HabitReminder.scheduleAsync(this);
        if (screen == 0) refreshTodayAfterCompletion();
        else render();
        return true;
    }

    void requestHabitNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 108);
        }
    }

    void openHabitFocus(JSONObject habit) {
        openHabitFocus(habit, null);
    }

    void openHabitFocus(JSONObject habit, LocalDate day) {
        Double target = habit.optInt("mode") == 2 ? habit.optDouble("target", 1) : null;
        openFocus(habit.optString("name"), habit.optString("id"), day, target);
    }

    record HabitFocusProgress(long millis, boolean running) {
        private static final HabitFocusProgress NONE = new HabitFocusProgress(0, false);
    }

    HabitFocusProgress habitFocusProgress(String id, LocalDate day) {
        if (!focusBelongsToHabit(id, day) || !store.local.contains("focusSession")) return HabitFocusProgress.NONE;
        long now = System.currentTimeMillis();
        return new HabitFocusProgress(focusElapsedMillis(now), focusRunning(now));
    }

    void toggleHabitFocus(JSONObject habit, LocalDate day) {
        if (focusBelongsToHabit(habit.optString("id"), day)
            && FocusAlarm.pause(this, store.local, System.currentTimeMillis())) {
            habitsUi.tickTimers();
            scheduleTicker();
        } else {
            openHabitFocus(habit, day);
        }
    }

    private boolean focusBelongsToHabit(String id, LocalDate day) {
        if (id.isEmpty() || !id.equals(store.local.getString("focusHabit", ""))) return false;
        String focusDay = store.local.getString("focusHabitDay", null);
        return focusDay == null ? day.equals(LocalDate.now()) : focusDay.equals(day.toString());
    }

    long focusElapsedMillis(long now) {
        var prefs = store.local;
        return FocusCycle.elapsed(countUp(), now, prefs.getLong(FocusAlarm.UP_START, 0),
            prefs.getLong(FocusAlarm.UP_ELAPSED, 0), prefs.getInt(FocusCycle.PHASE, 0),
            prefs.getLong(FocusAlarm.DEADLINE, 0), prefs.getLong(FocusAlarm.REMAINING, 0), FocusCycle.duration(prefs, 0));
    }

    private boolean saveLocal() {
        clearScheduleEntryCache();
        try {
            store.save(data);
            dailyFocus.store.refresh(this, LocalDate.now());
            return true;
        } catch (IllegalStateException error) {
            data = store.read();
            toast(error.getMessage());
            render();
            return false;
        }
    }

    private void saveSyncCache() {
        syncCache.save(new GoogleSync.Snapshot(System.currentTimeMillis(), lists, tasks, selectedList,
            calendars, calendarEvents, extraCalendarEvents, selectedCalendar, loadedCalendar, loadedCalendarFrom, loadedCalendarTo));
    }

    /** Під час запуску читає кеш у фоновому потоці й не блокує перший кадр. */
    private void restoreSyncCacheAsync() {
        boolean tasksWas = store.local.getBoolean("tasksConnected", false);
        boolean calendarWas = store.local.getBoolean("calendarConnected", false);
        if (!tasksWas && !calendarWas) return;
        syncCache.read(tasksWas, calendarWas, cache -> onScreen(() -> {
            boolean changed = false;
            if (tasksWas && tasksLoadedAt == 0 && tasks.isEmpty()) {
                if (cache.tasks() != null) {
                    tasks.putAll(cache.tasks());
                    changed = true;
                }
                if (cache.lists() != null) {
                    lists = cache.lists();
                    if (!tasks.containsKey(selectedList)) {
                        selectedList = tasks.containsKey(cache.selectedList()) ? cache.selectedList()
                            : tasks.isEmpty() ? "" : tasks.keySet().iterator().next();
                    }
                    tasksConnected = true;
                    tasksLoadedAt = cache.savedAt();
                    changed = true;
                }
            }
            if (calendarWas && calendarLoadedAt == 0 && calendarEvents.length() == 0) {
                if (cache.calendars() != null) {
                    calendars = cache.calendars();
                    changed = true;
                }
                if (cache.events() != null) {
                    calendarEvents = cache.events();
                    extraCalendarEvents = cache.extraEvents();
                    if (!cache.selectedCalendar().isEmpty()) selectedCalendar = cache.selectedCalendar();
                    if (cache.from() != null) {
                        loadedCalendar = cache.loadedCalendar();
                        loadedCalendarFrom = cache.from();
                        loadedCalendarTo = cache.to();
                    }
                    calendarConnected = true;
                    calendarLoadedAt = cache.savedAt();
                    changed = true;
                }
            }
            if (changed) {
                clearScheduleEntryCache();
                if (planner != null) planner.refresh();
                if (screen == 0) refreshTodayAfterCompletion();
                else if (screen == 2 || screen == 6) refreshVisible();
            }
        }));
    }

    private void onScreen(Runnable action) {
        runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) action.run(); });
    }

    void refreshTodayAfterCompletion() {
        if (screen == 0 && !fullscreen && refreshTodayContent != null) refreshTodayContent.run();
        else refreshVisible();
    }

    void refreshVisible() {
        if (!fullscreen && screen != 3 && screen != 7) render();
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private String readableError(Exception error) {
        return error instanceof GoogleApi.HttpError || error instanceof IllegalArgumentException
            ? error.getMessage() : "Не вдалося завершити операцію. Перевір інтернет і спробуй ще раз.";
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Ролі кольорів Material 3 замість фіксованої палітри; теми й динамічний колір керують рештою. */
    void applyMaterialPalette() {
        GREEN = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, GREEN);
        INK = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, INK);
        MUTED = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, MUTED);
        PAPER = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, PAPER);
        WHITE = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow, WHITE);
        SOFT = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, SOFT);
        ON_PRIMARY = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, ON_PRIMARY);
        ON_SOFT = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, ON_SOFT);
        OUTLINE = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline, OUTLINE);
        int accent = store.local.getInt("ladAccent", 0);
        if (glass.enabled) {
            SOFT = LadForm.mix(PAPER, GREEN, .21f);
            ON_SOFT = GREEN;
            return;
        }
        if (accent > 0 && accent < LadSettings.ACCENTS.length) {
            boolean dark = Color.luminance(PAPER) < .5;
            GREEN = (dark ? LadSettings.DARK_ACCENTS : LadSettings.LIGHT_ACCENTS)[accent];
            ON_PRIMARY = dark ? Color.BLACK : Color.WHITE;
            SOFT = LadForm.mix(PAPER, GREEN, dark ? .24f : .14f);
            ON_SOFT = INK;
        }
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    LinearLayout column() {
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        return stack;
    }

    LinearLayout row() {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        return line;
    }

    TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    Button action(String text, Runnable clicked) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(text);
        button.setTextColor(GREEN);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    Button action(String text, int resource, Runnable clicked) {
        Button button = action(text, clicked);
        if (glass.enabled) button.setPaddingRelative(dp(8), dp(6), dp(8), dp(6));
        setButtonIcon(button, resource);
        return button;
    }

    Button primary(String text, int resource, Runnable clicked) {
        Button button = primary(text, clicked);
        setButtonIcon(button, resource);
        return button;
    }

    Button secondary(String text, int resource, Runnable clicked) {
        Button button = action(text, resource, clicked);
        if (glass.enabled) {
            button.setBackground(glass.press(glass.surface(100)));
            button.setTextColor(INK);
            button.setCompoundDrawableTintList(ColorStateList.valueOf(INK));
            button.setPaddingRelative(dp(8), dp(6), dp(8), dp(6));
        }
        return button;
    }

    void setButtonIcon(Button button, int resource) {
        if (!glass.enabled) return;
        if (button instanceof com.google.android.material.button.MaterialButton material) {
            material.setIconResource(resource);
            material.setIconSize(dp(18));
            material.setIconPadding(dp(6));
            material.setIconTint(button.getTextColors());
        } else {
            var drawable = getDrawable(resource).mutate();
            drawable.setBounds(0, 0, dp(18), dp(18));
            button.setCompoundDrawablesRelative(drawable, null, null, null);
            button.setCompoundDrawableTintList(button.getTextColors());
            button.setCompoundDrawablePadding(dp(6));
        }
    }

    ImageView iconBadge(int resource) {
        ImageView badge = icon(resource, ON_SOFT);
        badge.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        badge.setPadding(dp(7), dp(7), dp(7), dp(7));
        badge.setBackground(shape(SOFT, 11));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return badge;
    }

    ImageButton focusButton(String name, int horizontalPadding, Runnable clicked) {
        ImageButton button = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        button.setImageResource(R.drawable.lad_focus);
        button.setImageTintList(ColorStateList.valueOf(MUTED));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPadding(dp(horizontalPadding), dp(12), dp(horizontalPadding), dp(12));
        button.setContentDescription("Почати фокус: " + name);
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    Button primary(String text, Runnable clicked) {
        var button = new com.google.android.material.button.MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonStyle);
        button.setText(text);
        button.setTextColor(ON_PRIMARY);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setCornerRadius(dp(100));
        button.setBackgroundTintList(ColorStateList.valueOf(GREEN));
        button.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
        int pad = glass.enabled ? 14 : 24;
        button.setPadding(dp(pad), dp(6), dp(pad), dp(6));
        if (glass.enabled) {
            button.setStrokeWidth(dp(1));
            button.setStrokeColor(ColorStateList.valueOf(0x99ffffff));
        }
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    void space(LinearLayout parent, int amount) {
        parent.addView(new View(this), new ViewGroup.LayoutParams(1, dp(amount)));
    }

    LinearLayout card(LinearLayout parent, String title) {
        var cardView = new com.google.android.material.card.MaterialCardView(this);
        cardView.setCardBackgroundColor(glass.enabled ? Color.TRANSPARENT : WHITE);
        cardView.setRadius(dp(28));
        cardView.setStrokeWidth(0);
        cardView.setCardElevation(0);
        cardView.setPreventCornerOverlap(false);
        cardView.setUseCompatPadding(false);
        LinearLayout panel = column();
        if (glass.enabled) panel.setBackground(glass.surface(28));
        if (glass.compact()) panel.setPadding(dp(15), dp(10), dp(15), dp(10));
        else panel.setPadding(dp(20), dp(18), dp(20), dp(16));
        cardView.addView(panel);
        parent.addView(cardView);
        space(parent, glass.compact() ? 8 : 14);
        if (title != null) {
            panel.addView(label(title, 22, INK, true));
            space(panel, 8);
        }
        return panel;
    }

    LinearLayout dialogBody() {
        LinearLayout panel = column();
        panel.setPadding(dp(24), dp(12), dp(24), dp(12));
        return panel;
    }

    ScrollView scrollDialog(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return scroll;
    }

    MaterialAlertDialogBuilder dialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        if (glass.enabled) builder.setBackground(getDrawable(R.drawable.lad_glass_dialog));
        return builder;
    }

    /** Стилізує кнопки та заголовок вікна події. */
    void styleDialog(androidx.appcompat.app.AlertDialog dialog) {
        android.view.Window window = dialog.getWindow();
        if (window != null && !glass.enabled) window.setBackgroundDrawable(shape(WHITE, 24));
        android.widget.TextView title = dialog.findViewById(androidx.appcompat.R.id.alertTitle);
        if (title != null) {
            title.setTextColor(INK);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        android.widget.TextView negative = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setTextColor(GREEN);
            negative.setAllCaps(false);
            negative.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        android.widget.TextView positive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            // MaterialButton перекриває фон своєю tint — задаємо і фон, і tint зеленим.
            positive.setBackground(shape(GREEN, 100));
            positive.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GREEN));
            positive.setTextColor(ON_PRIMARY);
            positive.setAllCaps(false);
            positive.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            positive.setPadding(dp(22), dp(10), dp(22), dp(10));
            android.view.ViewGroup.LayoutParams params = positive.getLayoutParams();
            if (params instanceof android.view.ViewGroup.MarginLayoutParams) {
                ((android.view.ViewGroup.MarginLayoutParams) params).setMargins(dp(6), dp(2), dp(6), dp(2));
                positive.setLayoutParams(params);
            }
        }
    }

    /** М'яка пілюля для клікабельних рядків усередині діалогів. */
    void chip(TextView line) {
        line.setBackground(shape(SOFT, 14));
        line.setPadding(dp(14), dp(10), dp(14), dp(10));
    }

    EditText field(LinearLayout body, String hint, String value, boolean multiline) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(!multiline);
        field.setText(value);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        // Outlined text field за специфікацією Material 3: контейнер, 1dp контур, 2dp у фокусі.
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(WHITE);
        normal.setCornerRadius(dp(8));
        normal.setStroke(dp(1), OUTLINE);
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(WHITE);
        focused.setCornerRadius(dp(8));
        focused.setStroke(dp(2), GREEN);
        android.graphics.drawable.StateListDrawable backgrounds = new android.graphics.drawable.StateListDrawable();
        backgrounds.addState(new int[]{android.R.attr.state_focused}, focused);
        backgrounds.addState(new int[]{}, normal);
        field.setBackgroundTintList(null);
        field.setBackground(backgrounds);
        field.setPadding(dp(16), dp(13), dp(16), dp(13));
        body.addView(field);
        return field;
    }
}













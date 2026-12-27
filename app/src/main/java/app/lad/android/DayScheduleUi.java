package app.lad.android;

import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.Paint;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class DayScheduleUi {
    record Entry(String title, int start, int end, int icon, boolean done, String warning,
                 Runnable open, Runnable toggle, Runnable reschedule, boolean aiGenerated, String weatherKey, String weatherNote,
                 Runnable editBlock) {
        Entry(String title, int start, int end, int icon, boolean done, String warning,
              Runnable open, Runnable toggle, Runnable reschedule, boolean aiGenerated, String weatherKey, String weatherNote) {
            this(title, start, end, icon, done, warning, open, toggle, reschedule, aiGenerated, weatherKey, weatherNote, null);
        }
        Entry(String title,int start,int end,int icon,boolean done,String warning,Runnable open,
              Runnable toggle,Runnable reschedule,boolean aiGenerated) {
            this(title,start,end,icon,done,warning,open,toggle,reschedule,aiGenerated,"","");
        }
    }

    static int occupiedMinutes(List<Entry> entries) {
        return occupiedMinutes(entries, 0, 1440);
    }

    static int occupiedMinutes(List<Entry> entries, int from, int until) {
        List<Entry> ordered = new ArrayList<>(entries);
        ordered.sort(Comparator.comparingInt(Entry::start));
        int total = 0;
        int occupiedUntil = from;
        for (Entry entry : ordered) {
            int start = Math.max(occupiedUntil, entry.start());
            int end = Math.min(until, entry.end());
            if (end <= start) continue;
            total += end - start;
            occupiedUntil = end;
        }
        return total;
    }

    static final int[] BOUNDARIES = {0, 12 * 60, 18 * 60, 24 * 60};
    static final String[] TITLES = {"Ранок", "Обід", "Вечір"};
    private static final int[] ICONS = {R.drawable.lad_sunrise, R.drawable.lad_sun, R.drawable.lad_moon};
    private final MainActivity app;

    private final LocalDate date;
    private final LadPlanner editor;
    private LinearLayout parent;
    private PowerSchedule.Day power;
    private List<Entry> allEntries = List.of();
    private List<Entry> renderedEntries = List.of();
    private final List<LinearLayout> renderedRows = new ArrayList<>();
    private int active = -1;

    DayScheduleUi(MainActivity app, LocalDate date) {
        this(app, date, null);
    }

    DayScheduleUi(MainActivity app, LocalDate date, LadPlanner editor) {
        this.editor = editor;
        this.app = app;
        this.date = date;
    }

    void render(LinearLayout parent, List<Entry> entries, PowerSchedule.Day power) {
        this.parent = parent;
        this.power = power;
        allEntries = entries.stream().sorted(Comparator.comparingInt(Entry::start).thenComparingInt(Entry::end))
            .collect(java.util.stream.Collectors.toList());
        ZonedDateTime now = ZonedDateTime.now(PowerSchedule.KYIV);
        renderRows(editor == null ? upcoming(allEntries, date, now) : allEntries);
        updateActive(now);
    }

    private void renderRows(List<Entry> entries) {
        parent.removeAllViews();
        renderedEntries = entries;
        renderedRows.clear();
        active = -1;
        if (entries.isEmpty() && editor == null) {
            TextView empty = app.label("Більше немає запланованих подій", 14, app.MUTED, false);
            empty.setPaddingRelative(app.dp(12), app.dp(8), app.dp(12), app.dp(12));
            parent.addView(empty);
            return;
        }
        for (int section = 0; section < TITLES.length; section++) {
            int start = BOUNDARIES[section];
            int end = BOUNDARIES[section + 1];
            List<Entry> group = entries.stream().filter(entry -> entry.start() >= start && entry.start() < end)
                .collect(java.util.stream.Collectors.toList());
            if (!group.isEmpty() || editor != null) {
                if (parent.getChildCount() > 0) app.space(parent, 12);
                addSection(parent, section, group, power);
            }
        }
    }

    void updateTime(ZonedDateTime now) {
        if (parent == null) return;
        List<Entry> visible = upcoming(allEntries, date, now);
        if (!visible.equals(renderedEntries)) renderRows(visible);
        updateActive(now);
    }

    static List<Entry> upcoming(List<Entry> entries, LocalDate date, ZonedDateTime now) {
        LocalDate today = now.toLocalDate();
        if (date.isBefore(today)) return List.of();
        if (date.isAfter(today)) return entries;
        int minute = now.getHour() * 60 + now.getMinute();
        return entries.stream().filter(entry -> entry.end() > minute).collect(java.util.stream.Collectors.toList());
    }

    private void updateActive(ZonedDateTime time) {
        int minute = date.equals(time.toLocalDate()) ? time.getHour() * 60 + time.getMinute() : -1;
        int next = activeIndex(renderedEntries, minute);
        if (next == active) return;
        if (active >= 0) styleRow(active, false);
        active = next;
        if (active >= 0) styleRow(active, true);
    }

    static int activeIndex(List<Entry> entries, int minute) {
        int index = -1;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.start() <= minute && minute < entry.end()
                    && (index < 0 || entry.start() > entries.get(index).start())) index = i;
        }
        return index;
    }

    private void styleRow(int index, boolean current) {
        LinearLayout row = renderedRows.get(index);
        row.setActivated(current);
        row.setBackground(current ? app.shape(app.SOFT, 20) : null);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            row.setStateDescription(current ? "Активна подія" : null);
        }
    }

    private void addSection(LinearLayout parent, int section, List<Entry> entries, PowerSchedule.Day power) {
        LinearLayout panel = app.column();
        panel.setBackground(app.shape(app.PAPER, 26));
        panel.setPadding(app.dp(4), app.dp(12), app.dp(4), app.dp(4));
        parent.addView(panel);

        LinearLayout heading = app.row();
        heading.setPaddingRelative(app.dp(12), 0, app.dp(12), app.dp(8));
        heading.addView(icon(ICONS[section], app.GREEN), new LinearLayout.LayoutParams(app.dp(24), app.dp(24)));
        LinearLayout headingText = app.column();
        headingText.setPaddingRelative(app.dp(12), 0, 0, 0);
        TextView title = medium(TITLES[section], 22, app.INK);
        title.setAccessibilityHeading(true);
        headingText.addView(title);

        int start = BOUNDARIES[section];
        int end = BOUNDARIES[section + 1];
        if (section == 0) {
            int activeStart = LadSettings.dayStart(app.prefs()).toSecondOfDay() / 60;
            if (activeStart < end) start = entries.isEmpty() ? activeStart : Math.min(activeStart, entries.get(0).start());
        }
        if (section == 2) {
            int activeEnd = LadSettings.dayEnd(app.prefs()).toSecondOfDay() / 60;
            if (activeEnd > start) end = activeEnd;
            for (Entry entry : entries) end = Math.max(end, entry.end());
        }
        int minutes = entries.stream().mapToInt(entry -> entry.end() - entry.start()).sum();
        String span = PowerSchedule.clock(start) + "–" + PowerSchedule.clock(end);
        if (minutes > 0) span += " · " + PowerUi.duration(minutes);
        headingText.addView(app.label(span, 14, app.MUTED, false));
        heading.addView(headingText, new LinearLayout.LayoutParams(0, -2, 1));
        if (!date.isBefore(LocalDate.now()) && !date.isAfter(LocalDate.now().plusDays(1))) {
            ImageView ai = icon(R.drawable.lad_chat_spark, app.GREEN);
            ai.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            ai.setContentDescription("Перепланувати з ШІ · " + TITLES[section]);
            ai.setBackground(app.shape(app.SOFT, 24));
            int inset = app.dp(12);
            ai.setPadding(inset, inset, inset, inset);
            ai.setOnClickListener(v -> {
                LadPlanner target = editor == null ? LadPlanner.open(app, date, false) : editor;
                target.options(section);
            });
            heading.addView(ai, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        }
        panel.addView(heading);

        for (Entry entry : entries) addEntry(panel, entry, power);
        if (editor != null) panel.addView(app.action("＋ Додати справу", () -> editor.edit(null, section)));
    }

    private void addEntry(LinearLayout panel, Entry entry, PowerSchedule.Day power) {
        boolean conflict = !entry.done() && !entry.warning().isEmpty();
        List<PowerSchedule.Status> statuses = PowerSchedule.statusesDuring(power, entry.start(), entry.end());
        LinearLayout row = app.row();
        row.setMinimumHeight(app.dp(68));
        row.setPaddingRelative(app.dp(12), app.dp(8), app.dp(4), app.dp(8));

        View marker = new PowerMarker(statuses);
        row.addView(marker, new LinearLayout.LayoutParams(app.dp(14), app.dp(16)));
        ImageView badge = icon(entry.icon(), app.ON_SOFT);
        badge.setPadding(app.dp(8), app.dp(8), app.dp(8), app.dp(8));
        badge.setBackground(app.shape(app.SOFT, 12));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(app.dp(40), app.dp(40));
        badgeParams.setMarginStart(app.dp(8));
        badgeParams.setMarginEnd(app.dp(12));
        if (entry.aiGenerated()) {
            var container = new android.widget.FrameLayout(app);
            container.setClipChildren(false);
            row.setClipChildren(false);
            container.addView(badge, new android.widget.FrameLayout.LayoutParams(-1, -1));
            ImageView origin = icon(R.drawable.lad_schedule_sparkle, app.GREEN);
            origin.setScaleType(ImageView.ScaleType.CENTER);
            origin.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            origin.setContentDescription("Запропоновано штучним інтелектом");
            origin.setBackground(app.shape(LadForm.mix(app.WHITE, app.SOFT, .35f), 8));
            var corner = new android.widget.FrameLayout.LayoutParams(app.dp(16), app.dp(16),
                android.view.Gravity.TOP | android.view.Gravity.END);
            corner.topMargin = -app.dp(2);
            container.addView(origin, corner);
            row.addView(container, badgeParams);
        } else row.addView(badge, badgeParams);

        LinearLayout details = app.column();
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = medium(entry.title(), 16, app.INK);
        details.addView(title);
        String range = PowerSchedule.clock(entry.start()) + "–" + PowerSchedule.clock(entry.end());
        android.text.SpannableString time = new android.text.SpannableString(
            range + " · " + PowerUi.duration(entry.end() - entry.start()));
        time.setSpan(new android.text.style.RelativeSizeSpan(12f / 14f), range.length(), time.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView timing = app.label("", 14, app.MUTED, false);
        timing.setText(time);
        details.addView(timing);
        if (editor == null && !entry.done()) LadWeather.badge(app,row,date,entry);
        String powerDescription = statuses.isEmpty() ? "Графік електроенергії недоступний" : statuses.stream()
            .map(status -> status.label).collect(java.util.stream.Collectors.joining(", "));
        row.setTooltipText(powerDescription);
        if (android.os.Build.VERSION.SDK_INT >= 30) title.setStateDescription(powerDescription);
        if (entry.open() != null) details.setOnClickListener(view -> entry.open().run());
        if (entry.editBlock() != null) {
            badge.setContentDescription("Записати прогрес: " + entry.title());
            badge.setOnClickListener(view -> entry.open().run());
            details.setTooltipText("Утримуй, щоб змінити час і параметри");
            details.setOnLongClickListener(view -> {
                entry.editBlock().run();
                return true;
            });
        }
        if (conflict) {
            details.addView(app.label("⚡ " + entry.warning(), 14, app.INK, true));
            if (entry.reschedule() != null) details.addView(app.action("Перенести", entry.reschedule()));
        }

        if (entry.toggle() != null) {
            View toggle = new Completion(entry.done());
            toggle.setContentDescription((entry.done() ? "Позначити невиконаним: " : "Позначити виконаним: ")
                + entry.title());
            toggle.setOnClickListener(view -> entry.toggle().run());
            row.addView(toggle, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        } else {
            row.setPaddingRelative(app.dp(12), app.dp(8), app.dp(16), app.dp(8));
        }
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        renderedRows.add(row);
    }

    private TextView medium(String value, int size, int color) {
        TextView view = app.label(value, size, color, false);
        view.setTypeface(Typeface.create(view.getTypeface(), 500, false));
        return view;
    }

    private ImageView icon(int resource, int color) {
        ImageView image = new ImageView(app);
        image.setImageResource(resource);
        image.setColorFilter(color);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    static int activityIcon(String title, int fallback) {
        String name = title.toLowerCase(Locale.ROOT);
        if (name.startsWith("фокус")) return R.drawable.lad_focus;
        if (name.startsWith("зарядк") || name.contains("тренуван") || name.contains("вправ")) return R.drawable.lad_exercise;
        if (name.contains("читан") || name.contains("книг") || name.contains("нотат")) return R.drawable.lad_book;
        if (name.contains("посуд") || name.contains("готуван")) return R.drawable.lad_pot;
        if (name.contains("мебл")) return R.drawable.lad_sofa;
        if (name.contains("прибиран") || name.contains("прибрат")) return R.drawable.lad_broom;
        if (name.contains("відпоч") || name.contains("перерва")) return R.drawable.lad_cup;
        if (name.contains("робочого місця") || name.contains("комп’ютер")) return R.drawable.lad_laptop;
        if (name.contains("сну") || name.contains("спати")) return R.drawable.lad_bed;
        if (name.contains("плануван")) return R.drawable.lad_calendar;
        return fallback;
    }

    private final class PowerMarker extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<PowerSchedule.Status> statuses;

        PowerMarker(List<PowerSchedule.Status> statuses) {
            super(app);
            this.statuses = statuses;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            float radius = app.dp(6);
            paint.setColor(app.OUTLINE);
            canvas.drawCircle(x, y, radius, paint);
            float fillRadius = radius - app.dp(1);
            if (statuses.isEmpty()) {
                paint.setColor(app.WHITE);
                canvas.drawCircle(x, y, fillRadius, paint);
                return;
            }
            float left = x - fillRadius;
            float stripeWidth = 2 * fillRadius / statuses.size();
            for (int i = 0; i < statuses.size(); i++) {
                canvas.save();
                canvas.clipRect(left + stripeWidth * i, y - fillRadius,
                    left + stripeWidth * (i + 1), y + fillRadius);
                paint.setColor(PowerUi.statusTint(app, statuses.get(i)));
                canvas.drawCircle(x, y, fillRadius, paint);
                canvas.restore();
            }
        }
    }

    private final class Completion extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean done;

        Completion(boolean done) {
            super(app);
            this.done = done;
            setMinimumHeight(app.dp(20));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float x = getWidth() / 2f, y = getHeight() / 2f;
            if (!done) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(app.dp(1));
                paint.setColor(app.MUTED);
                canvas.drawCircle(x, y, app.dp(6), paint);
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(app.SOFT);
            canvas.drawCircle(x, y, app.dp(9), paint);
            paint.setColor(app.ON_SOFT);
            paint.setStrokeWidth(app.dp(1));
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(x - app.dp(4), y, x - app.dp(1), y + app.dp(3), paint);
            canvas.drawLine(x - app.dp(1), y + app.dp(3), x + app.dp(4), y - app.dp(3), paint);
        }
    }
}

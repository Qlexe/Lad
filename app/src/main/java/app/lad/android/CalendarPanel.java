package app.lad.android;

import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import java.time.LocalDate;
import java.util.function.IntConsumer;

final class CalendarPanel extends LinearLayout {
    private final int threshold;
    private final int slop;
    private final IntConsumer move;
    private final Runnable toggle;
    private float x, y;
    private boolean dragging;
    boolean expanded;

    CalendarPanel(MainActivity app, IntConsumer move, Runnable toggle) {
        super(app);
        this.move = move;
        this.toggle = toggle;
        threshold = app.dp(36);
        slop = ViewConfiguration.get(app).getScaledTouchSlop();
        setOrientation(VERTICAL);
        app.glass.panel(this, 18);
        setPadding(app.dp(3), 0, app.dp(3), 0);
        setClickable(true);
    }

    static LocalDate first(LocalDate day, LocalDate week, boolean month) {
        if (!month) return week;
        LocalDate start = day.withDayOfMonth(1);
        return start.minusDays(start.getDayOfWeek().getValue() - 1);
    }

    static int count(LocalDate day, boolean month) {
        if (!month) return 7;
        int offset = day.withDayOfMonth(1).getDayOfWeek().getValue() - 1;
        return (offset + day.lengthOfMonth() + 6) / 7 * 7;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            x = event.getX();
            y = event.getY();
            dragging = false;
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        float dx = event.getX() - x;
        float dy = event.getY() - y;
        boolean horizontal = Math.abs(dx) > Math.abs(dy);
        if (action == MotionEvent.ACTION_MOVE && !dragging && Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
            if (!horizontal && (dy > 0) == expanded) {
                getParent().requestDisallowInterceptTouchEvent(false);
            } else {
                dragging = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
        }
        if (!dragging) return super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP) {
            if (horizontal && Math.abs(dx) >= threshold) move.accept(dx < 0 ? 1 : -1);
            if (!horizontal && Math.abs(dy) >= threshold && (dy > 0) != expanded) toggle.run();
        }
        return true;
    }
}

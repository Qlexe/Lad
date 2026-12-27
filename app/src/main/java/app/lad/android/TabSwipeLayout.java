package app.lad.android;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.SeekBar;
import java.util.function.IntPredicate;
import java.util.function.IntConsumer;

/** Recognizes horizontal tab gestures while leaving taps and vertical drags with the page. */
final class TabSwipeLayout extends FrameLayout {
    private final int slop;
    private final float distance;
    private final IntPredicate canSwitch;
    private final IntConsumer switchTab;
    private View page;
    private float startX;
    private float startY;
    private boolean eligible;
    private int direction;

    TabSwipeLayout(Context context, IntPredicate canSwitch, IntConsumer switchTab) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        distance = 56 * context.getResources().getDisplayMetrics().density;
        this.canSwitch = canSwitch;
        this.switchTab = switchTab;
    }

    void setPage(View page) { this.page = page; }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                direction = 0;
                startX = event.getX();
                startY = event.getY();
                eligible = page != null && contains(page, event.getRawX(), event.getRawY())
                    && !ownsHorizontalGesture(page, event.getRawX(), event.getRawY());
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!eligible) return false;
                float dx = event.getX() - startX;
                float dy = event.getY() - startY;
                if (Math.abs(dy) > slop && Math.abs(dx) <= 1.4f * Math.abs(dy)) eligible = false;
                if (eligible && Math.abs(dx) > 2 * slop && Math.abs(dx) > 1.4f * Math.abs(dy)) {
                    int step = dx < 0 ? 1 : -1;
                    if (canSwitch.test(step)) {
                        direction = step;
                        return true;
                    }
                    eligible = false;
                }
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> eligible = false;
            default -> {}
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (direction == 0) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            int step = direction;
            direction = 0;
            if ((startX - event.getX()) * step >= distance) switchTab.accept(step);
        } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL
                || event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            direction = 0;
        }
        return true;
    }

    private static boolean ownsHorizontalGesture(View view, float x, float y) {
        if (view instanceof HorizontalScrollView || view instanceof SeekBar || view instanceof EditText
            || view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)) return true;
        if (view instanceof ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (contains(child, x, y) && ownsHorizontalGesture(child, x, y)) return true;
            }
        }
        return false;
    }

    private static final android.graphics.Rect TMP_BOUNDS = new android.graphics.Rect();
    private static final int[] TMP_SCREEN = new int[2];
    private static final int[] TMP_WINDOW = new int[2];

    private static boolean contains(View view, float x, float y) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (!view.getGlobalVisibleRect(TMP_BOUNDS)) return false;
        // Convert window-relative coordinates to the same screen space as MotionEvent.getRawX/Y.
        view.getLocationOnScreen(TMP_SCREEN);
        view.getLocationInWindow(TMP_WINDOW);
        TMP_BOUNDS.offset(TMP_SCREEN[0] - TMP_WINDOW[0], TMP_SCREEN[1] - TMP_WINDOW[1]);
        return TMP_BOUNDS.contains((int) x, (int) y);
    }
}

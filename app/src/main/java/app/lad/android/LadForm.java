package app.lad.android;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class LadForm {
    final Button primary;
    final Button secondary;
    final Button tertiary;
    private final MainActivity app;
    private final Dialog dialog;
    private final ScrollView scroll;
    private final LinearLayout steps;

    LadForm(MainActivity app, String title, LinearLayout content) {
        this.app = app;
        dialog = new Dialog(app);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout frame = app.column();
        frame.setBackground(app.glass.enabled ? app.getDrawable(R.drawable.lad_glass_dialog) : app.shape(app.WHITE, 22));
        frame.setClipToOutline(true);
        frame.setFocusableInTouchMode(true);

        LinearLayout heading = app.column();
        heading.setPadding(app.dp(20), app.dp(20), app.dp(20), app.dp(6));
        TextView titleText = app.label(title, 23, app.INK, true);
        titleText.setAccessibilityHeading(true);
        heading.addView(titleText);
        steps = app.row();
        steps.setVisibility(View.GONE);
        heading.addView(steps);
        if (title == null) heading.setVisibility(View.GONE);
        frame.addView(heading);

        content.setPadding(app.dp(20), app.dp(10), app.dp(20), app.dp(10));
        scroll = new ScrollView(app);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1f));

        LinearLayout footer = app.column();
        footer.setPadding(app.dp(16), app.dp(8), app.dp(16), app.dp(14));
        tertiary = app.action("", () -> {});
        tertiary.setVisibility(View.GONE);
        footer.addView(tertiary);
        LinearLayout actions = app.row();
        secondary = app.action("Скасувати", this::dismiss);
        secondary.setBackground(app.shape(app.SOFT, 15));
        primary = app.primary("Зберегти", () -> {});
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
        left.setMarginEnd(app.dp(8));
        actions.addView(secondary, left);
        actions.addView(primary, new LinearLayout.LayoutParams(0, -2, 1.2f));
        footer.addView(actions);
        frame.addView(footer);
        dialog.setContentView(frame);
        frame.requestFocus();
    }

    void show() {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;
        int screenWidth = app.dp(app.getResources().getConfiguration().screenWidthDp);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(Math.min(app.dp(500), Math.max(app.dp(230), screenWidth - app.dp(32))), -2);
        window.setGravity(Gravity.CENTER);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.42f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }

    void dismiss() {
        dialog.dismiss();
    }

    static void protect(MainActivity app, Dialog dialog) {
        if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        app.privateDialogs.add(dialog);
        dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) { app.privateDialogs.remove(dialog); }
        });
    }

    void showPrivate() {
        protect(app, dialog);
        show();
    }

    void onDismiss(Runnable action) {
        dialog.setOnDismissListener(ignored -> action.run());
    }

    void setStep(int current, int total) {
        steps.setVisibility(View.VISIBLE);
        steps.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        steps.removeAllViews();
        steps.setPadding(0, app.dp(10), 0, app.dp(4));
        for (int index = 1; index <= total; index++) {
            View segment = new View(app);
            segment.setBackground(app.shape(index <= current ? app.GREEN : app.SOFT, 3));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, app.dp(4), 1);
            if (index < total) params.setMarginEnd(app.dp(4));
            steps.addView(segment, params);
        }
        scrollToTop();
    }

    void scrollToTop() {
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    static EditText field(MainActivity app, LinearLayout parent, String label, String placeholder, String value, boolean multiline) {
        EditText field = new EditText(app);
        field.setId(View.generateViewId());
        if (!label.isEmpty()) {
            TextView caption = app.label(label, 14, app.INK, true);
            caption.setLabelFor(field.getId());
            LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-1, -2);
            captionParams.bottomMargin = app.dp(5);
            parent.addView(caption, captionParams);
        }
        field.setSingleLine(!multiline);
        field.setTextSize(16);
        field.setText(value);
        field.setTextColor(app.INK);
        field.setHint(placeholder);
        field.setHintTextColor(app.MUTED);
        field.setGravity(multiline ? Gravity.TOP | Gravity.START : Gravity.CENTER_VERTICAL | Gravity.START);
        field.setMinimumHeight(app.dp(multiline ? 88 : 50));
        field.setPadding(app.dp(13), app.dp(11), app.dp(13), app.dp(11));
        GradientDrawable normal = app.shape(app.PAPER, 13);
        normal.setStroke(app.dp(1), mix(app.PAPER, app.MUTED, .28f));
        GradientDrawable focused = app.shape(app.PAPER, 13);
        focused.setStroke(app.dp(2), app.GREEN);
        StateListDrawable backgrounds = new StateListDrawable();
        backgrounds.addState(new int[]{android.R.attr.state_focused}, focused);
        backgrounds.addState(new int[]{}, normal);
        field.setBackgroundTintList(null);
        field.setBackground(backgrounds);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = app.dp(12);
        parent.addView(field, params);
        return field;
    }

    static void styleCheck(MainActivity app, CompoundButton button) {
        button.setTextColor(app.INK);
        button.setButtonTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
            new int[]{app.GREEN, app.MUTED}));
    }

    static int mix(int base, int tint, float amount) {
        return Color.rgb(Math.round(Color.red(base) * (1 - amount) + Color.red(tint) * amount),
            Math.round(Color.green(base) * (1 - amount) + Color.green(tint) * amount),
            Math.round(Color.blue(base) * (1 - amount) + Color.blue(tint) * amount));
    }
}

package app.lad.android;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;

final class LadLock {
    private static final String ENABLED = "ladDeviceLock";
    private static final int REQUEST = 173;
    private static final long GRACE_MILLIS = 30_000;
    private final MainActivity app;
    private final SharedPreferences prefs;
    private boolean unlocked;
    private long stoppedAt = -1;
    private Runnable authenticated;
    private CancellationSignal authentication;

    LadLock(MainActivity app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
    }

    boolean enabled() {
        return prefs.getBoolean(ENABLED, false);
    }

    boolean locked() {
        return enabled() && !unlocked;
    }

    void change(boolean enabled) {
        authenticate(() -> {
            prefs.edit().putBoolean(ENABLED, enabled).apply();
            unlocked = enabled;
            app.render();
        });
    }

    void onStart() {
        if (enabled() && stoppedAt >= 0 && authenticated == null
            && SystemClock.elapsedRealtime() - stoppedAt >= GRACE_MILLIS) {
            unlocked = false;
            app.render();
        }
        stoppedAt = -1;
    }

    void onStop() {
        stoppedAt = SystemClock.elapsedRealtime();
    }

    boolean blockIfLocked() {
        if (!enabled()) {
            app.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            return false;
        }
        app.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (unlocked) return false;

        LinearLayout panel = app.column();
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(app.dp(30), app.dp(18), app.dp(30), app.dp(18));
        panel.setBackgroundColor(app.PAPER);
        panel.addView(app.label("Лад заблоковано", 30, app.INK, true));
        app.space(panel, 12);
        panel.addView(app.label("Підтвердь особу, щоб відкрити звички, завдання й щоденник.", 16, app.MUTED, false));
        app.space(panel, 20);
        panel.addView(app.primary("Розблокувати", () -> authenticate(() -> {
            unlocked = true;
            app.warmAssistantSuggestions();
            app.render();
        })));
        if (!app.getSystemService(KeyguardManager.class).isDeviceSecure()) {
            panel.addView(app.action("Налаштувати блокування Android", () ->
                app.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS))));
        }
        app.setContentView(panel);
        return true;
    }

    @SuppressWarnings("deprecation")
    void authenticate(Runnable success) {
        if (authenticated != null) return;
        KeyguardManager manager = app.getSystemService(KeyguardManager.class);
        if (!manager.isDeviceSecure()) {
            app.toast("Спочатку налаштуй PIN-код, пароль або графічний ключ у налаштуваннях Android.");
            return;
        }
        authenticated = success;
        if (Build.VERSION.SDK_INT >= 30) {
            showBiometricPrompt();
        } else {
            Intent intent = manager.createConfirmDeviceCredentialIntent("Захист «Ладу»", "Підтвердь блокування Android");
            if (intent == null) {
                finish(false);
                app.toast("Android не зміг відкрити підтвердження.");
                return;
            }
            app.startActivityForResult(intent, REQUEST);
        }
    }

    @android.annotation.TargetApi(30)
    private void showBiometricPrompt() {
        authentication = new CancellationSignal();
        new BiometricPrompt.Builder(app).setTitle("Захист «Ладу»")
            .setSubtitle("Підтвердь особу засобами Android")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG
                | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build().authenticate(authentication, app.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    finish(true);
                }

                @Override public void onAuthenticationError(int code, CharSequence message) {
                    finish(false);
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        && code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                        && !app.isDestroyed()) app.toast(message.toString());
                }
            });
    }

    boolean handleResult(int request, int result) {
        if (request != REQUEST) return false;
        finish(result == Activity.RESULT_OK);
        return true;
    }

    void close() {
        authenticated = null;
        if (authentication != null) authentication.cancel();
    }

    private void finish(boolean success) {
        Runnable callback = authenticated;
        authenticated = null;
        authentication = null;
        if (success && callback != null && !app.isDestroyed()) callback.run();
    }
}

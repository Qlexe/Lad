package app.lad.android;

import android.content.Context;
import android.media.ToneGenerator;
import android.widget.EditText;
import android.widget.ImageButton;
import java.util.ArrayList;

/**
 * Голосовий ввід «Швидкого додавання» та вечірнього планування.
 * Винесено з MainActivity, щоб скоротити активність.
 */
final class QuickVoiceController {
    static final int QUICK_MIC_PERMISSION = 745;
    private final MainActivity app;
    private LadDictation quickDictation;
    private final LadVoice quickWhisper = new LadVoice();
    private final LadVoice.SessionLimit quickVoiceLimit = new LadVoice.SessionLimit();
    private LadStreamingVoice quickStream;
    private int quickStreamSession;
    private boolean quickWaiting;
    private String quickOriginal = "";
    private EditText quickVoiceTarget;
    private final ArrayList<ImageButton> voiceMicButtons = new ArrayList<>();
    private final ArrayList<android.animation.ObjectAnimator> voiceAnims = new ArrayList<>();

    QuickVoiceController(MainActivity app) {
        this.app = app;
    }

    boolean quickVoiceActive() {
        return quickWaiting || quickDictation != null || quickStream != null || quickWhisper.recording();
    }

    void toggleQuickVoice(EditText target) {
        if (quickWaiting) return;
        if (quickVoiceActive()) quickVoiceLimit.clear();
        if (quickStream != null) {
            quickWaiting = true;
            syncVoiceMics();
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
            quickStream.stop();
        } else if (quickDictation != null) {
            LadDictation dictation = quickDictation;
            quickDictation = null;
            EditText owner = quickVoiceTarget != null ? quickVoiceTarget : target;
            quickVoiceTarget = null;
            syncVoiceMics();
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
            dictation.stop(text -> {
                quickBeep(text == null || text.isBlank()
                    ? android.media.ToneGenerator.TONE_PROP_NACK
                    : android.media.ToneGenerator.TONE_PROP_ACK);
                applyQuickVoice(owner, text);
                syncVoiceMics();
            });
        } else if (quickWhisper.recording()) {
            EditText owner = quickVoiceTarget != null ? quickVoiceTarget : target;
            quickVoiceTarget = null;
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
            finishQuickWhisper(owner);
        } else if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            quickVoiceTarget = target;
            app.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, QUICK_MIC_PERMISSION);
        } else {
            quickVoiceTarget = target;
            startQuickVoice(target);
        }
    }

    private void startQuickVoice(EditText target) {
        LadAi.VoiceMode mode = LadAi.voiceMode(app);
        if (mode != LadAi.VoiceMode.LOCAL) {
            if (!LadAi.whisperConfigured(app)) {
                app.toast("Whisper не налаштований: додай акаунт і токен у Налаштуваннях → Транскрибування голосу.");
                return;
            }
            if (mode == LadAi.VoiceMode.CLOUD_LIVE) startQuickCloud(target);
            else startQuickWhisper(target);
            return;
        }
        quickOriginal = target.getText().toString();
        try {
            quickDictation = new LadDictation(app, LadAi.speechLanguage(app),
                text -> applyQuickVoice(target, text),
                message -> {
                    quickVoiceLimit.clear();
                    quickDictation = null;
                    app.syncVoiceMics();
                    app.toast(message);
                });
            quickDictation.listen();
            if (quickDictation != null) quickVoiceLimit.start(app, () -> toggleQuickVoice(target));
            syncVoiceMics();
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
            app.toast("Слухаю… скажи звичку або завдання");
        } catch (RuntimeException error) {
            quickDictation = null;
            syncVoiceMics();
            quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            app.toast("Локальне розпізнавання недоступне. Перевір локальну модель у налаштуваннях транскрибування.");
        }
    }

    private void startQuickWhisper(EditText target) {
        quickOriginal = target.getText().toString();
        try {
            quickWhisper.start(app);
            quickVoiceLimit.start(app, () -> toggleQuickVoice(target));
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
        } catch (Exception error) {
            app.toast("Не вдалося ввімкнути мікрофон.");
        }
        syncVoiceMics();
    }

    private void finishQuickWhisper(EditText target) {
        var audio = quickWhisper.stop();
        quickWaiting = true;
        syncVoiceMics();
        AppExecutors.NETWORK.execute(() -> {
            String result;
            try {
                result = LadAi.transcribeNote(app, audio.get());
            } catch (Exception error) {
                result = "";
            }
            String text = result;
            app.runOnUiThread(() -> {
                quickWaiting = false;
                if (!text.isEmpty()) {
                    app.quickBeep(android.media.ToneGenerator.TONE_PROP_ACK);
                    applyQuickVoice(target, text);
                } else {
                    app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
                    app.toast("Whisper не зміг розшифрувати запис.");
                }
                app.syncVoiceMics();
            });
        });
    }

    private void startQuickCloud(EditText target) {
        int session = ++quickStreamSession;
        quickStream = LadAi.streamingVoice(app, fragment -> {
            if (session != quickStreamSession) return;
            quickOriginal = target.getText().toString();
            applyQuickVoice(target, fragment);
        }, message -> {
            if (session != quickStreamSession) return;
            quickVoiceLimit.clear();
            quickStream = null;
            quickWaiting = false;
            quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            syncVoiceMics();
            app.toast(message);
        }, () -> {
            if (session != quickStreamSession) return;
            quickVoiceLimit.clear();
            quickStream = null;
            quickWaiting = false;
            quickBeep(android.media.ToneGenerator.TONE_PROP_ACK);
            syncVoiceMics();
        });
        try {
            quickStream.start();
            quickVoiceLimit.start(app, () -> toggleQuickVoice(target));
            quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
        } catch (RuntimeException error) {
            quickStream.cancel();
            quickStream = null;
            app.toast("Не вдалося ввімкнути мікрофон.");
        }
        syncVoiceMics();
    }

    private void applyQuickVoice(EditText target, String text) {
        if (text == null || text.isBlank()) return;
        target.setText(quickOriginal.isBlank() ? text : quickOriginal.stripTrailing() + " " + text);
        target.setSelection(target.length());
    }

    void syncVoiceMics() {
        stopVoiceAnims();
        for (ImageButton mic : voiceMicButtons) {
            if (quickWaiting) {
                mic.setImageResource(R.drawable.lad_chat_mic);
                mic.setImageTintList(android.content.res.ColorStateList.valueOf(app.MUTED));
                mic.setBackgroundTintList(android.content.res.ColorStateList.valueOf(app.SOFT));
                mic.setContentDescription("Обробка запису…");
                mic.setEnabled(false);
                android.animation.ObjectAnimator breath = android.animation.ObjectAnimator.ofFloat(mic, android.view.View.ALPHA, 1f, 0.3f);
                breath.setDuration(550);
                breath.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                breath.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                breath.start();
                voiceAnims.add(breath);
                continue;
            }
            mic.setEnabled(true);
            if (quickVoiceActive()) {
                mic.setImageResource(R.drawable.lad_chat_stop);
                mic.setImageTintList(android.content.res.ColorStateList.valueOf(app.ON_PRIMARY));
                mic.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    LadForm.mix(app.WHITE, 0xFFB3261E, .14f)));
                mic.setContentDescription("Завершити запис");
                voiceAnims.add(startMicPulse(mic));
                continue;
            }
            mic.setImageResource(R.drawable.lad_chat_mic);
            mic.setImageTintList(android.content.res.ColorStateList.valueOf(app.glass.enabled ? app.ON_PRIMARY : app.GREEN));
            mic.setBackgroundTintList(android.content.res.ColorStateList.valueOf(app.glass.enabled ? app.GREEN : app.SOFT));
            mic.setContentDescription("Голосовий ввід");
        }
    }

    void stopVoiceAnims() {
        for (android.animation.ObjectAnimator anim : voiceAnims) anim.cancel();
        voiceAnims.clear();
        for (ImageButton mic : voiceMicButtons) {
            mic.setScaleX(1f);
            mic.setScaleY(1f);
            mic.setAlpha(1f);
        }
    }

    static android.animation.ObjectAnimator startMicPulse(android.view.View mic) {
        var scaleX = android.animation.PropertyValuesHolder.ofFloat(android.view.View.SCALE_X, 1f, 1.18f);
        var scaleY = android.animation.PropertyValuesHolder.ofFloat(android.view.View.SCALE_Y, 1f, 1.18f);
        var pulse = android.animation.ObjectAnimator.ofPropertyValuesHolder(mic, scaleX, scaleY);
        pulse.setDuration(460);
        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        pulse.start();
        return pulse;
    }

    void quickBeep(int tone) {
        try {
            android.media.ToneGenerator generator = new android.media.ToneGenerator(
                android.media.AudioManager.STREAM_NOTIFICATION, 80);
            generator.startTone(tone, tone == android.media.ToneGenerator.TONE_PROP_BEEP2 ? 350 : 180);
            app.handler.postDelayed(generator::release, 600);
        } catch (RuntimeException ignored) {
        }
    }

    void stopQuickVoice() {
        quickVoiceLimit.clear();
        if (quickStream != null) {
            quickStreamSession++;
            quickStream.cancel();
            quickStream = null;
            quickWaiting = false;
        }
        if (quickDictation != null) {
            quickDictation.cancel();
            quickDictation = null;
            quickWaiting = false;
        }
        quickWhisper.cancel();
        syncVoiceMics();
    }

    void onRequestPermissionResult(int requestCode, int[] results, EditText target) {
        if (requestCode == QUICK_MIC_PERMISSION) {
            EditText t = quickVoiceTarget;
            quickVoiceTarget = null;
            if (t != null) {
                if (results.length > 0 && results[0] == 0) {
                    startQuickVoice(t);
                } else {
                    app.toast("Надай доступ до мікрофона.");
                }
            }
        }
    }
}

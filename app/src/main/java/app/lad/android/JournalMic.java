package app.lad.android;

import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

final class JournalMic {
    static final int PERMISSION = 744;
    private final MainActivity app;
    private final EditText note;
    private final boolean thoughts;
    private final ImageButton button;
    private final TextView correctionStatus;
    private final android.widget.Button retryCorrection;
    private Runnable retry;
    private final LadVoice whisper = new LadVoice();
    private final LadVoice.SessionLimit voiceLimit = new LadVoice.SessionLimit();
    private LadDictation dictation;
    private LadStreamingVoice stream;
    private int streamSession;
    private boolean waiting;
    private boolean closed;
    private boolean interacted;
    private String original;
    private LadNvidiaProvider correction;
    private android.animation.ObjectAnimator pulse;
    private android.animation.ObjectAnimator breath;

    JournalMic(MainActivity app, LadAi ai, LinearLayout body, EditText note) {
        this(app, ai, body, note, false);
    }

    JournalMic(MainActivity app, LadAi ai, LinearLayout body, EditText note, boolean thoughts) {
        this.app = app;
        this.thoughts = thoughts;
        this.note = note;
        int index = body.indexOfChild(note);
        var layout = note.getLayoutParams();
        body.removeView(note);
        FrameLayout field = new FrameLayout(app);
        body.addView(field, index, layout);
        note.setPaddingRelative(note.getPaddingStart(), note.getPaddingTop(), app.dp(57), note.getPaddingBottom());
        field.addView(note, new FrameLayout.LayoutParams(-1, -2));
        button = ai.iconButton(R.drawable.lad_chat_mic, "Диктувати нотатку", this::click);
        var position = new FrameLayout.LayoutParams(app.dp(48), app.dp(48), Gravity.BOTTOM | Gravity.END);
        position.setMarginEnd(app.dp(5));
        position.bottomMargin = app.dp(5);
        field.addView(button, position);
        button.setVisibility(View.INVISIBLE);
        correctionStatus = app.label("", 12, app.MUTED, false);
        correctionStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        correctionStatus.setVisibility(View.GONE);
        body.addView(correctionStatus, index + 1);
        retryCorrection = app.action("Повторити вичитку", () -> {
            if (retry != null && !active() && !correcting()) retry.run();
        });
        retryCorrection.setVisibility(View.GONE);
        body.addView(retryCorrection, index + 2);
        note.setOnFocusChangeListener((view, focused) -> {
            if (focused) interacted = true;
            sync();
        });
        note.setOnClickListener(view -> { interacted = true; sync(); });
        if (thoughts) { interacted = true; sync(); }
    }

    boolean active() { return waiting || dictation != null || stream != null || whisper.recording(); }

    boolean correcting() { return correction != null; }

    void click() {
        if (waiting) return;
        if (active()) voiceLimit.clear();
        if (stream != null) {
            waiting = true;
            sync();
            stream.stop();
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
        } else if (dictation != null) {
            waiting = true;
            sync();
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
            dictation.stop(text -> {
                app.quickBeep(text == null || text.isBlank()
                    ? android.media.ToneGenerator.TONE_PROP_NACK
                    : android.media.ToneGenerator.TONE_PROP_ACK);
                dictation = null;
                waiting = false;
                finishDictation(text);
                sync();
            });
        } else if (whisper.recording()) {
            finishWhisper();
        } else if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            app.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, PERMISSION);
        } else permission(true);
    }

    void permission(boolean granted) {
        if (closed || active()) return;
        if (!granted) {
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            app.toast("Надай доступ до мікрофона.");
            return;
        }
        if (app.diary.media.recording()) {
            app.toast("Спочатку заверши аудіозапис.");
            return;
        }
        LadAi.VoiceMode mode = thoughts ? LadAi.voiceMode(app) : app.diary.dictationMode();
        if (mode!=LadAi.VoiceMode.LOCAL && !LadAi.whisperConfigured(app)) {
            app.toast("Для диктування через Whisper налаштуй Cloudflare. Зараз використовується Android.");
            mode=LadAi.VoiceMode.LOCAL;
        }
        if (thoughts && mode != LadAi.VoiceMode.LOCAL) {
            boolean streaming = mode == LadAi.VoiceMode.CLOUD_LIVE;
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(app)
                .setTitle("Диктувати через Whisper?")
                .setMessage(mode.description + " Для приватних думок можна обрати локальне диктування.")
                .setNeutralButton("Локально", (d, i) -> { if (!closed) startLocalDictation(); })
                .setNegativeButton("Назад", null)
                .setPositiveButton("Дозволити", (d, i) -> { if (streaming) startCloudDictation(); else startWhisper(); }).show();
            return;
        }
        switch (mode) {
            case CLOUD_RECORD -> startWhisper();
            case CLOUD_LIVE -> startCloudDictation();
            case LOCAL -> startLocalDictation();
        }
    }

    private void startLocalDictation() {
        if (closed || active()) return;
        beginDictation();
        try {
            dictation = new LadDictation(app, LadAi.speechLanguage(app), this::apply, message -> {
                voiceLimit.clear();
                dictation = null;
                sync();
                offerDictationOptions(message,false);
            });
            dictation.listen();
            if (dictation != null) voiceLimit.start(app, this::click);
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
        } catch (RuntimeException error) {
            dictation = null;
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            offerDictationOptions("Локальне диктування недоступне.",false);
        }
        sync();
    }

    private void offerDictationOptions(String message,boolean fromLive) {
        if (closed) return;
        boolean cloud = LadAi.whisperConfigured(app);
        boolean download = LadDictation.canDownload(app);
        if (!cloud && !download) { app.toast(message); return; }
        LinearLayout body = app.column();
        body.addView(app.label(message, 15, app.INK, false));
        LadForm form = new LadForm(app, "Диктування нотатки", body);
        if (fromLive) body.addView(app.action("Диктувати локально", () -> {
            form.dismiss();
            startLocalDictation();
        }));
        if (download) body.addView(app.action("Завантажити модель Android", () -> {
            form.dismiss();
            LadDictation.downloadModel(app, LadAi.speechLanguage(app), app::toast);
        }));
        if (cloud) {
            body.addView(app.label("Whisper надсилає аудіо до Cloudflare після запису або під час диктування наживо.",
                14, app.MUTED, false));
            body.addView(app.action("Записати для Whisper", () -> { form.dismiss(); startWhisper(); }));
        }
        form.primary.setVisibility(cloud ? View.VISIBLE : View.GONE);
        form.primary.setText("Диктувати наживо");
        form.primary.setOnClickListener(view -> {
            form.dismiss();
            startCloudDictation();
        });
        form.show();
    }

    private void startWhisper() {
        if (closed || active()) return;
        beginDictation();
        try {
            whisper.start(app);
            voiceLimit.start(app, this::click);
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
        } catch (Exception error) {
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            app.toast("Не вдалося ввімкнути мікрофон.");
        }
        sync();
    }

    private void startCloudDictation() {
        if (closed || active()) return;
        beginDictation();
        int session = ++streamSession;
        StringBuilder dictated = new StringBuilder();
        stream = LadAi.streamingVoice(app, true, fragment -> {
            if (session != streamSession) return;
            if (dictated.length() > 0) dictated.append(' ');
            dictated.append(fragment);
            apply(dictated.toString());
        }, message -> {
            if (session != streamSession) return;
            voiceLimit.clear();
            stream = null;
            waiting = false;
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            if (dictated.length() > 0) finishDictation(dictated.toString());
            sync();
            if (dictated.length() > 0) app.toast(message);
            else offerDictationOptions(message,true);
        }, () -> {
            if (session != streamSession) return;
            voiceLimit.clear();
            stream = null;
            waiting = false;
            if (dictated.length() == 0) {
                app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
                app.toast("Мовлення не розпізнано.");
            } else {
                app.quickBeep(android.media.ToneGenerator.TONE_PROP_ACK);
                finishDictation(dictated.toString());
            }
            sync();
        });
        try {
            stream.start();
            voiceLimit.start(app, this::click);
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP);
        } catch (RuntimeException error) {
            app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
            stream.cancel();
            stream = null;
            app.toast("Не вдалося ввімкнути мікрофон.");
        }
        sync();
    }

    private void finishWhisper() {
        var audio = whisper.stop();
        app.quickBeep(android.media.ToneGenerator.TONE_PROP_BEEP2);
        waiting = true;
        sync();
        AppExecutors.NETWORK.execute(() -> {
            String result;
            try { result = LadAi.transcribeNote(app, audio.get()); }
            catch (Exception error) { result = ""; }
            String text = result;
            app.runOnUiThread(() -> {
                if (closed) return;
                waiting = false;
                if (!text.isEmpty()) {
                    app.quickBeep(android.media.ToneGenerator.TONE_PROP_ACK);
                    finishDictation(text);
                } else {
                    app.quickBeep(android.media.ToneGenerator.TONE_PROP_NACK);
                    app.toast("Whisper не зміг розшифрувати запис.");
                }
                sync();
            });
        });
    }

    private void apply(String text) {
        if (closed || text.isBlank()) return;
        note.setText(original.isBlank() ? text : original.stripTrailing() + " " + text);
        note.setSelection(note.length());
    }

    private void beginDictation() {
        app.diary.media.stopPlayback();
        cancelCorrection();
        original = note.getText().toString();
    }

    private void finishDictation(String dictated) {
        if (closed || dictated == null || dictated.isBlank()) return;
        apply(dictated);
        if (!thoughts && !app.diary.locked() && app.diary.editor!=null && !app.diary.editor.item.optBoolean("exclude")
                && !LadAssistantStore.secret(app,"nvidiaKey").isBlank()) {
            String draft=note.getText().toString();
            retry=()->app.diary.show(new com.google.android.material.dialog.MaterialAlertDialogBuilder(app)
                .setTitle("Передати NVIDIA для вичитки?").setMessage(dictated)
                .setNegativeButton("Назад",null).setPositiveButton("Надіслати",(d,w)->{
                    if (app.diary.editor!=null && !app.diary.editor.item.optBoolean("exclude"))
                        correctDictation(dictated,draft,null);
                }));
            retryCorrection.setText("Вичитати диктування");
            retryCorrection.setVisibility(View.VISIBLE);
        }
    }

    private void correctDictation(String dictated, String draft, String instructions) {
        clearRetry();
        if (closed || !draft.contentEquals(note.getText())) {
            setCorrectionStatus("Текст змінився. Вичитку не застосовано.");
            return;
        }
        int from = draft.length() - dictated.length();
        var provider = new LadNvidiaProvider(LadAssistantStore.secret(app, "nvidiaKey"));
        correction = provider;
        setCorrectionStatus("NVIDIA вичитує диктування…");
        AppExecutors.NETWORK.execute(() -> {
            String corrected;
            try { corrected = provider.correctJournalDictation(dictated, instructions); }
            catch (Exception error) {
                String code = error instanceof LadNvidiaProvider.NvidiaError response
                    ? " HTTP " + response.code : "";
                android.util.Log.w("LadJournal", "Dictation correction failed:" + code + " " + error.getClass().getSimpleName());
                corrected = "";
            }
            String result = corrected;
            app.runOnUiThread(() -> {
                if (closed || correction != provider) return;
                correction = null;
                if (!draft.contentEquals(note.getText())) {
                    setCorrectionStatus("Текст змінився. Вичитку не застосовано.");
                } else if (result.isBlank()) {
                    setCorrectionStatus("NVIDIA не повернула придатної вичитки. У полі залишилася розшифровка.");
                    retry = () -> correctDictation(dictated, draft, instructions);
                    retryCorrection.setVisibility(View.VISIBLE);
                } else if (result.equals(dictated)) {
                    setCorrectionStatus("NVIDIA повернула текст без змін.");
                } else {
                    note.getText().replace(from, draft.length(), result);
                    setCorrectionStatus("Вичитку застосовано.");
                }
            });
        });
    }

    private void setCorrectionStatus(String status) {
        correctionStatus.setText(status);
        correctionStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void clearRetry() {
        retry = null;
        retryCorrection.setVisibility(View.GONE);
    }

    private void cancelCorrection() {
        clearRetry();
        if (correction != null) correction.cancel();
        correction = null;
        setCorrectionStatus("");
    }

    private void sync() {
        button.setVisibility(interacted || active() ? View.VISIBLE : View.INVISIBLE);
        stopAnims();
        if (waiting) {
            // Обробка на сервері: дихання альфою, сірий мікрофон.
            button.setImageResource(R.drawable.lad_chat_mic);
            button.setImageTintList(android.content.res.ColorStateList.valueOf(app.MUTED));
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(app.SOFT));
            button.setEnabled(false);
            button.setContentDescription("Розпізнавання нотатки");
            breath = android.animation.ObjectAnimator.ofFloat(button, View.ALPHA, 1f, 0.3f);
            breath.setDuration(550);
            breath.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            breath.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            breath.start();
        } else if (active()) {
            // Запис: пульсація масштабу + теплий фон.
            button.setImageResource(R.drawable.lad_chat_stop);
            button.setImageTintList(android.content.res.ColorStateList.valueOf(app.ON_PRIMARY));
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                LadForm.mix(app.WHITE, 0xFFB3261E, .14f)));
            button.setEnabled(true);
            button.setContentDescription(whisper.recording()
                ? "Розшифрувати аудіо через Whisper" : "Завершити диктування");
            android.animation.PropertyValuesHolder scaleX = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f);
            android.animation.PropertyValuesHolder scaleY = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f);
            pulse = android.animation.ObjectAnimator.ofPropertyValuesHolder(button, scaleX, scaleY);
            pulse.setDuration(460);
            pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            pulse.start();
        } else {
            button.setImageResource(R.drawable.lad_chat_mic);
            button.setImageTintList(android.content.res.ColorStateList.valueOf(app.GREEN));
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(app.SOFT));
            button.setEnabled(true);
            button.setContentDescription("Диктувати нотатку");
        }
        note.setEnabled(!active());
    }

    private void stopAnims() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        if (breath != null) {
            breath.cancel();
            breath = null;
        }
        button.setScaleX(1f);
        button.setScaleY(1f);
        button.setAlpha(1f);
    }

    void stopSession() {
        cancelCorrection();
        voiceLimit.clear();
        stopAnims();
        if (stream != null) {
            streamSession++;
            stream.cancel();
            stream = null;
            waiting = false;
        }
        if (dictation != null) { dictation.cancel(); dictation = null; waiting = false; }
        whisper.cancel();
        if (!closed) sync();
    }

    void close() { closed = true; stopSession(); }
}

package app.lad.android;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.widget.Button;
import android.widget.LinearLayout;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Activity-scoped Android text-to-speech, separate from microphone recognition. */
final class LadSpeech {
    private static final Locale UKRAINIAN = Locale.forLanguageTag("uk-UA");
    private static final String VOICE = "voice";
    private static final String RATE = "rate";
    private static final String PITCH = "pitch";
    private static final int DEFAULT = 100;
    private static final int[] RATES = {70, 85, 100, 115, 130, 150};
    private static final int[] PITCHES = {70, 85, 100, 115, 130, 150};

    private final MainActivity app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech engine;
    private Runnable pending;
    private String active = "";
    private boolean ready;
    private boolean closed;

    LadSpeech(MainActivity app) { this.app = app; }

    private SharedPreferences prefs() {
        return app.getSharedPreferences("lad_speech", MainActivity.MODE_PRIVATE);
    }

    void settings(LinearLayout parent) {
        LinearLayout card = app.card(parent, "Синтез голосу");
        android.widget.CheckBox automatic = new android.widget.CheckBox(app);
        LadForm.styleCheck(app, automatic);
        automatic.setText("Озвучувати нові відповіді ШІ автоматично");
        automatic.setChecked(autoReplies());
        automatic.setOnCheckedChangeListener((button, enabled) -> prefs().edit().putBoolean("autoReplies", enabled).apply());
        card.addView(automatic);
        Button voice = app.action("Голос · " + prefs().getString("voiceLabel", "Автоматично"), () -> {});
        voice.setOnClickListener(view -> whenReady(() -> {
            if (voice.isAttachedToWindow()) pickVoice(voice);
        }));
        card.addView(voice);
        addControl(card, "Швидкість", RATE, RATES);
        addControl(card, "Висота тону", PITCH, PITCHES);
        card.addView(app.action("Прослухати зразок",
            () -> speak("Вітаю! Це приклад озвучення в застосунку Лад.", true)));
        card.addView(app.action("Зупинити озвучення", this::stop));
        card.addView(app.action("Завантажити голоси Android", () -> {
            try {
                app.startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA));
            } catch (android.content.ActivityNotFoundException unavailable) {
                app.toast("Відкрий системні налаштування синтезу мовлення Android.");
            }
        }));
    }

    boolean autoReplies() { return prefs().getBoolean("autoReplies", false); }

    private void addControl(LinearLayout parent, String label, String key, int[] values) {
        Button button = app.action(label + " · " + prefs().getInt(key, DEFAULT) + "%", () -> {});
        button.setOnClickListener(view -> {
            String[] options = new String[values.length];
            int current = -1;
            for (int i = 0; i < values.length; i++) {
                options[i] = values[i] + "%";
                if (values[i] == prefs().getInt(key, DEFAULT)) current = i;
            }
            new MaterialAlertDialogBuilder(app).setTitle(label)
                .setSingleChoiceItems(options, current, (dialog, index) -> {
                    stop();
                    prefs().edit().putInt(key, values[index]).apply();
                    button.setText(label + " · " + options[index]);
                    dialog.dismiss();
                }).setNegativeButton("Скасувати", null).show();
        });
        parent.addView(button);
    }

    private void pickVoice(Button button) {
        List<Voice> voices = voices();
        if (voices.isEmpty()) {
            app.toast("Синтезатор Android не надав доступних голосів.");
            return;
        }
        String[] labels = new String[voices.size() + 1];
        labels[0] = "Автоматично";
        int current = 0;
        String saved = prefs().getString(VOICE, "");
        for (int i = 0; i < voices.size(); i++) {
            Voice voice = voices.get(i);
            labels[i + 1] = voice.getLocale().getDisplayName(UKRAINIAN) + " · " + voice.getName()
                + (voice.isNetworkConnectionRequired() ? " (онлайн)" : "");
            if (voice.getName().equals(saved)) current = i + 1;
        }
        new MaterialAlertDialogBuilder(app).setTitle("Голос озвучення")
            .setSingleChoiceItems(labels, current, (dialog, which) -> {
                stop();
                var edit = prefs().edit();
                if (which == 0) edit.remove(VOICE).remove("voiceLabel");
                else {
                    Voice voice = voices.get(which - 1);
                    edit.putString(VOICE, voice.getName()).putString("voiceLabel", labels[which]);
                }
                edit.apply();
                button.setText("Голос · " + labels[which]);
                dialog.dismiss();
            }).setNegativeButton("Скасувати", null).show();
    }

    private List<Voice> voices() {
        Set<Voice> available = engine.getVoices();
        List<Voice> voices = new ArrayList<>();
        if (available == null) return voices;
        for (Voice voice : available) {
            Set<String> features = voice.getFeatures();
            if (features == null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) voices.add(voice);
        }
        String deviceLanguage = Locale.getDefault().getLanguage();
        voices.sort(Comparator.comparingInt((Voice voice) -> {
            String language = voice.getLocale().getLanguage();
            return language.equals("uk") ? 0 : language.equals(deviceLanguage) ? 1 : 2;
        }).thenComparing(Voice::isNetworkConnectionRequired)
            .thenComparing(Comparator.comparingInt(Voice::getQuality).reversed())
            .thenComparing(Voice::getName));
        return voices;
    }

    boolean isSpeaking() { return !active.isEmpty() || pending != null; }

    void speak(CharSequence text) { speak(text, false); }

    private void speak(CharSequence text, boolean preview) {
        String message = text.toString().trim();
        if (message.isEmpty()) return;
        whenReady(() -> {
            List<Voice> available = voices();
            String selected = prefs().getString(VOICE, "");
            Voice chosen = null;
            for (Voice voice : available) {
                if (voice.getName().equals(selected)) { chosen = voice; break; }
                if (selected.isEmpty() && chosen == null && !voice.isNetworkConnectionRequired()) chosen = voice;
            }
            if (chosen == null || engine.setVoice(chosen) != TextToSpeech.SUCCESS) {
                app.toast(selected.isEmpty() ? "Завантаж локальний голос або вибери доступний голос у налаштуваннях."
                    : "Вибраний голос недоступний. Обери інший у налаштуваннях.");
                return;
            }
            if (preview && !"uk".equals(chosen.getLocale().getLanguage())) {
                String sample = chosen.getLocale().getLanguage().equals("en")
                    ? "Hello! This is a voice preview from Lad."
                    : "1, 2, 3. Lad.";
                queue(sample);
            } else queue(message);
        });
    }

    private void queue(String text) {
        engine.setSpeechRate(prefs().getInt(RATE, DEFAULT) / 100f);
        engine.setPitch(prefs().getInt(PITCH, DEFAULT) / 100f);
        active = UUID.randomUUID().toString() + "/";
        List<String> chunks = chunks(text, TextToSpeech.getMaxSpeechInputLength());
        for (int i = 0; i < chunks.size(); i++) {
            String id = active + i + (i == chunks.size() - 1 ? "/last" : "");
            if (engine.speak(chunks.get(i), i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, id)
                    != TextToSpeech.SUCCESS) {
                stop();
                app.toast("Не вдалося озвучити текст.");
                return;
            }
        }
    }

    static List<String> chunks(String text, int limit) {
        List<String> result = new ArrayList<>();
        for (int from = 0; from < text.length();) {
            int until = from + Math.min(limit, text.length() - from);
            if (until < text.length()) {
                int split = until;
                while (split > from + limit / 2 && !Character.isWhitespace(text.charAt(split - 1))) split--;
                if (split > from + limit / 2) until = split;
                if (Character.isHighSurrogate(text.charAt(until - 1)) && until > from + 1) until--;
            }
            result.add(text.substring(from, until));
            from = until;
        }
        return result;
    }

    private void whenReady(Runnable action) {
        if (closed) return;
        if (ready) { action.run(); return; }
        pending = action;
        if (engine == null) {
            engine = new TextToSpeech(app.getApplicationContext(), status -> main.post(() -> onInit(status)));
        }
    }

    private void onInit(int status) {
        if (closed || engine == null) return;
        Runnable action = pending;
        pending = null;
        if (status != TextToSpeech.SUCCESS) {
            engine.shutdown();
            engine = null;
            if (action != null) app.toast("Синтезатор Android недоступний.");
            return;
        }
        ready = true;
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) {
                if (id.endsWith("/last")) main.post(() -> { if (isActive(id)) active = ""; });
            }
            @Override public void onError(String id) {
                main.post(() -> {
                    if (!isActive(id)) return;
                    stop();
                    app.toast("Не вдалося озвучити текст. Перевір вибраний голос.");
                });
            }
        });
        if (action != null) action.run();
    }

    private boolean isActive(String id) { return !active.isEmpty() && id.startsWith(active); }

    void stop() {
        pending = null;
        active = "";
        if (ready) engine.stop();
    }

    void close() {
        stop();
        closed = true;
        ready = false;
        if (engine != null) engine.shutdown();
        engine = null;
    }
}


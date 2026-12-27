package app.lad.android;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.function.Consumer;

final class LadDictation implements RecognitionListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SpeechRecognizer recognizer;
    private final Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    private final Consumer<String> update;
    private final Consumer<String> failure;
    private final Runnable restart = this::listen;
    private final Runnable timeout = () -> finish();
    private Consumer<String> completed;
    private String confirmed = "";
    private String partial = "";
    private boolean closed;

    LadDictation(Context context, String language, Consumer<String> update, Consumer<String> failure) {
        if (android.os.Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            throw new IllegalStateException("Локальна служба диктування Android недоступна.");
        }
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
        this.update = update;
        this.failure = failure;
        configure(intent, language);
        recognizer.setRecognitionListener(this);
    }

    private static void configure(Intent intent, String language) {
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String locale = switch (language) {
            case "uk" -> "uk-UA";
            case "ru" -> "ru-RU";
            case "en" -> "en-US";
            default -> language;
        };
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
    }

    static boolean canDownload(Context context) {
        return android.os.Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
    }

    static void downloadModel(Context context, String language, Consumer<String> result) {
        if (android.os.Build.VERSION.SDK_INT < 33 || !canDownload(context)) {
            result.accept("Android не надає завантаження моделі на цьому телефоні.");
            return;
        }
        SpeechRecognizer service = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
        Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        configure(request, language);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                service.triggerModelDownload(request, context.getMainExecutor(), new android.speech.ModelDownloadListener() {
                    @Override public void onProgress(int percent) {}
                    @Override public void onSuccess() {
                        service.destroy();
                        result.accept("Мовну модель встановлено. Можна почати диктування.");
                    }
                    @Override public void onScheduled() {
                        service.destroy();
                        result.accept("Android поставив завантаження моделі в чергу.");
                    }
                    @Override public void onError(int error) {
                        service.destroy();
                        result.accept("Android не зміг завантажити модель для вибраної мови.");
                    }
                });
            } else {
                service.triggerModelDownload(request);
                new Handler(Looper.getMainLooper()).postDelayed(service::destroy, 4000);
                result.accept("Запит на завантаження моделі передано Android.");
            }
        } catch (RuntimeException problem) {
            service.destroy();
            result.accept("Не вдалося відкрити завантаження мовної моделі.");
        }
    }

    void listen() {
        if (closed || completed != null) return;
        try { recognizer.startListening(intent); }
        catch (RuntimeException error) { reject("Служба диктування Android недоступна."); }
    }

    void stop(Consumer<String> result) {
        if (closed || completed != null) return;
        completed = result;
        handler.removeCallbacks(restart);
        handler.postDelayed(timeout, 1400);
        try { recognizer.stopListening(); }
        catch (RuntimeException error) { finish(); }
    }

    void cancel() {
        if (closed) return;
        closed = true;
        handler.removeCallbacksAndMessages(null);
        recognizer.destroy();
    }

    private String text() {
        return confirmed.isEmpty() ? partial : partial.isEmpty() ? confirmed : confirmed + " " + partial;
    }

    private void finish() {
        if (closed) return;
        String transcript = text();
        var result = completed;
        cancel();
        if (result != null) result.accept(transcript);
    }

    private void reject(String message) {
        cancel();
        failure.accept(message);
    }

    @Override public void onPartialResults(Bundle data) {
        if (closed) return;
        String candidate = first(data);
        if (!candidate.isEmpty()) partial = candidate;
        update.accept(text());
    }

    @Override public void onResults(Bundle data) {
        if (closed) return;
        String candidate = first(data);
        if (!candidate.isEmpty()) partial = candidate;
        confirmed = text();
        partial = "";
        update.accept(confirmed);
        if (completed != null) finish();
        else handler.postDelayed(restart, 180);
    }

    @Override public void onError(int error) {
        if (closed) return;
        if (completed != null) { finish(); return; }
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            confirmed = text();
            partial = "";
            handler.postDelayed(restart, 300);
        } else {
            android.util.Log.w("LadDictation", "Recognition error " + error);
            reject(switch (error) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Надай «Ладу» доступ до мікрофона.";
                case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    "Локальна модель для вибраної мови недоступна.";
                default -> "Локальна служба диктування Android завершила запис.";
            });
        }
    }

    private static String first(Bundle data) {
        var items = data.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return items == null || items.isEmpty() ? "" : items.get(0).trim();
    }

    @Override public void onReadyForSpeech(Bundle params) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float rms) {}
    @Override public void onBufferReceived(byte[] buffer) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onEvent(int type, Bundle params) {}
}

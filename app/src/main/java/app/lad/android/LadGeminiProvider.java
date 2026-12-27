package app.lad.android;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

final class LadGeminiProvider implements LadAssistant.Provider {
    private final String key;
    private String model = "gemini-3.1-flash-lite";
    private boolean textOnly;
    private volatile boolean cancelled;
    private volatile HttpURLConnection active;

    LadGeminiProvider(String key) { this.key = key; }

    @Override public void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) connection.disconnect();
    }

    @Override public JSONObject generate(JSONObject payload, boolean initial) throws Exception {
        if (textOnly) payload.remove("tools");
        try {
            return request(payload);
        } catch (GeminiError error) {
            if (!initial) throw error;
            if (error.code == 404 || error.code == 503 || error.code == 502 || error.code == 504) {
                model = "gemini-3.5-flash-lite";
                try { return request(payload); }
                catch (GeminiError fallback) { error = fallback; }
            }
            if (error.code == 400 && payload.has("tools")) {
                textOnly = true;
                payload.remove("tools");
                return request(payload);
            }
            throw error;
        }
    }

    private JSONObject request(JSONObject payload) throws Exception {
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (body.length > 100_000) throw new GeminiError(0, "Запит завеликий. Скороти текст або почни нову розмову.");
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        var url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        active = connection;
        try {
            if (cancelled) throw new InterruptedException();
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(45000);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("x-goog-api-key", key);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (var out = connection.getOutputStream()) { out.write(body); }
            int status = connection.getResponseCode();
            if (status != 200) throw new GeminiError(status, switch (status) {
                case 400 -> "Gemini відхилив формат запиту.";
                case 401, 403 -> "Перевір API-ключ і доступ проєкту до Gemini.";
                case 404 -> "Модель Gemini недоступна для цього ключа.";
                case 429 -> "Ліміт Gemini вичерпано. Спробуй пізніше.";
                case 502, 503, 504 -> "Gemini тимчасово недоступний. Спробуй пізніше.";
                default -> "Gemini повернув HTTP " + status + ".";
            });
            try (var in = connection.getInputStream(); var response = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (cancelled) throw new InterruptedException();
                    if (response.size() + count > 512_000) throw new IOException("Oversize Gemini response");
                    response.write(buffer, 0, count);
                }
                return new JSONObject(response.toString("UTF-8"));
            }
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    static final class GeminiError extends Exception {
        final int code;
        GeminiError(int code, String message) { super(message); this.code = code; }
    }
}


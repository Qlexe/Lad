package app.lad.android;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

final class LadVoice {
    static final String LIMIT_MINUTES = "voiceLimitMinutes";
    static final int DEFAULT_MINUTES = 15;
    static final int MAX_MINUTES = 60;
    private static final long TRANSCRIPTION_CHUNK_US = 60_000_000L;
    private static final java.util.Set<File> inUse = new java.util.HashSet<>();
    private JournalRecorder recorder;
    private CompletableFuture<File> completed;

    boolean recording() { return recorder != null; }

    static int limitMinutes(MainActivity app) {
        int minutes = LadAi.credentials(app).getInt(LIMIT_MINUTES, DEFAULT_MINUTES);
        return Math.max(1, Math.min(MAX_MINUTES, minutes));
    }

    // Finish through the same code as a tap, so the recorded audio is finalized and retained.
    static final class SessionLimit {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private Runnable deadline;

        void start(MainActivity app, Runnable finish) {
            clear();
            deadline = finish;
            handler.postDelayed(finish, limitMinutes(app) * 60_000L);
        }

        void clear() {
            if (deadline != null) handler.removeCallbacks(deadline);
            deadline = null;
        }
    }

    void start(MainActivity app) throws Exception {
        File output = newRecordingFile(app.getCacheDir());
        JournalRecorder session = new JournalRecorder(true);
        CompletableFuture<File> result = new CompletableFuture<>();
        recorder = session;
        completed = result;
        AppExecutors.CAPTURE.execute(() -> {
            boolean[] started = {false};
            try {
                session.record(output, ignored -> started[0] = true);
                if (!started[0] || output.length() == 0) throw new java.io.IOException("No audio recorded");
                result.complete(output);
            } catch (Exception failure) {
                deleteRecording(output);
                result.completeExceptionally(failure);
            }
        });
    }

    CompletableFuture<File> stop() {
        CompletableFuture<File> result = completed;
        recorder.stop();
        recorder = null;
        completed = null;
        return result;
    }

    void cancel() {
        if (recorder == null) return;
        stop().thenAccept(LadVoice::deleteRecording);
    }

    private static void deleteRecording(File recording) {
        synchronized (inUse) {
            recording.delete();
            inUse.remove(recording);
        }
    }

    private static File newRecordingFile(File directory) throws java.io.IOException {
        synchronized (inUse) {
            File recording = File.createTempFile("voice-", ".m4a", directory);
            inUse.add(recording);
            return recording;
        }
    }

    static int clearAudioCache(File cache) {
        synchronized (inUse) {
            File[] files = cache.listFiles((dir, name) -> name.matches("voice-[0-9]+\\.m4a"));
            if (files == null) return 0;
            int deleted = 0;
            for (File recording : files) {
                if (!inUse.contains(recording) && recording.isFile() && recording.delete()) deleted++;
            }
            return deleted;
        }
    }

    static String transcribe(File file, String account, String token, String language) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            MediaFormat format = extractor.getTrackFormat(0); // The recorder produces a single AAC track.
            if (!format.containsKey(MediaFormat.KEY_DURATION)
                    || format.getLong(MediaFormat.KEY_DURATION) <= TRANSCRIPTION_CHUNK_US) {
                return transcribeChunk(file, account, token, language);
            }
            extractor.selectTrack(0);
            ByteBuffer buffer = ByteBuffer.allocateDirect(64 * 1024);
            MediaCodec.BufferInfo sample = new MediaCodec.BufferInfo();
            StringBuilder transcript = new StringBuilder();
            while (extractor.getSampleTime() >= 0) {
                File chunk = newRecordingFile(file.getParentFile());
                try {
                    writeChunk(extractor, format, buffer, sample, chunk);
                    String text = transcribeChunk(chunk, account, token, language);
                    if (!text.isBlank()) {
                        if (transcript.length() > 0) transcript.append(' ');
                        transcript.append(text);
                    }
                } finally {
                    deleteRecording(chunk);
                }
            }
            return transcript.toString();
        } finally {
            extractor.release();
            deleteRecording(file);
        }
    }

    private static void writeChunk(MediaExtractor extractor, MediaFormat format, ByteBuffer buffer,
                                   MediaCodec.BufferInfo sample, File chunk) throws java.io.IOException {
        MediaMuxer muxer = new MediaMuxer(chunk.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = muxer.addTrack(format);
            muxer.start();
            long origin = extractor.getSampleTime();
            do {
                buffer.clear();
                int size = extractor.readSampleData(buffer, 0);
                if (size < 0) throw new java.io.IOException("Аудіофайл обірвано.");
                sample.set(0, size, extractor.getSampleTime() - origin, 0);
                muxer.writeSampleData(track, buffer, sample);
                if (!extractor.advance()) break;
            } while (extractor.getSampleTime() >= 0 && extractor.getSampleTime() - origin < TRANSCRIPTION_CHUNK_US);
            muxer.stop();
        } finally {
            muxer.release();
        }
    }

    private static String transcribeChunk(File chunk, String account, String token, String language) throws Exception {
        return transcribe(Files.readAllBytes(chunk.toPath()), account, token, language, 60_000, false);
    }

    static JSONObject transcriptionRequest(String encodedAudio, String language, boolean filterSilence) throws JSONException {
        JSONObject input = new JSONObject()
            .put("audio", encodedAudio)
            .put("task", "transcribe")
            .put("language", language);
        if (filterSilence) {
            input.put("vad_filter", true);
            input.put("condition_on_previous_text", false);
        }
        return input;
    }

    static String transcribe(byte[] audio, String account, String token, String language, int readTimeout,
                             boolean filterSilence) throws Exception {
        JSONObject input = transcriptionRequest(Base64.encodeToString(audio, Base64.NO_WRAP), language, filterSilence);
        byte[] data = input.toString().getBytes(StandardCharsets.UTF_8);
        URL url = new URL("https://api.cloudflare.com/client/v4/accounts/" + account
            + "/ai/run/@cf/openai/whisper-large-v3-turbo");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
        connection.setReadTimeout(readTimeout);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(data.length);
            connection.setDoOutput(true);
            try (var output = connection.getOutputStream()) { output.write(data); }
            int code = connection.getResponseCode();
            if (code != 200) throw new java.io.IOException("Cloudflare Whisper · HTTP " + code);
            try (InputStream in = connection.getInputStream(); var output = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) output.write(buffer, 0, count);
                return new JSONObject(output.toString("UTF-8"))
                    .getJSONObject("result").optString("text").trim();
            }
        } finally { connection.disconnect(); }
    }
}

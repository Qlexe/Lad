package app.lad.android;

import android.media.AudioFormat;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/** Records one continuous PCM stream and transcribes non-overlapping WAV segments. */
final class LadStreamingVoice {
    private static final int SAMPLE_RATE = 16000;
    private static final int BLOCK_BYTES = 3200;
    private static final int SEGMENT_BYTES = SAMPLE_RATE * 2 * 4;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AppExecutors.Serial requests = new AppExecutors.Serial(AppExecutors.NETWORK);
    private final Context context;
    private final String account;
    private final String token;
    private final String language;
    private final boolean filterSilence;
    private final Consumer<String> update;
    private final Consumer<String> failure;
    private final Runnable drained;
    private final Object audioLock = new Object();
    private AudioRecord recorder;
    private NoiseSuppressor noiseSuppressor;
    private volatile boolean stopping;
    private volatile boolean cancelled;

    LadStreamingVoice(Context context, String account, String token, String language, boolean filterSilence,
                      Consumer<String> update, Consumer<String> failure, Runnable drained) {
        this.context = context.getApplicationContext();
        this.account = account;
        this.token = token;
        this.language = language;
        this.filterSilence = filterSilence;
        this.update = update;
        this.failure = failure;
        this.drained = drained;
    }

    void start() {
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Microphone permission not granted");
        }
        int minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("Audio buffer unavailable");
        synchronized (audioLock) {
            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum, BLOCK_BYTES * 2));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                releaseAudio();
                throw new IllegalStateException("Audio recorder unavailable");
            }
            try {
                noiseSuppressor = JournalRecorder.enableNoiseSuppressor(recorder);
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("Audio recording did not start");
                }
                if (noiseSuppressor != null && noiseSuppressor.getEnabled()) {
                    android.util.Log.i("LadJournalAudio", "System NoiseSuppressor active for streaming Whisper");
                }
            } catch (RuntimeException error) {
                releaseAudio();
                throw error;
            }
        }
        AppExecutors.CAPTURE.execute(this::capture);
    }

    void stop() {
        stopping = true;
        synchronized (audioLock) {
            if (recorder != null && recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                try { recorder.stop(); } catch (IllegalStateException ignored) {}
            }
        }
    }

    void cancel() {
        cancelled = true;
        stop();
        requests.shutdownNow();
    }

    private void capture() {
        ByteArrayOutputStream segment = new ByteArrayOutputStream(SEGMENT_BYTES);
        byte[] block = new byte[BLOCK_BYTES];
        try {
            while (!stopping) {
                int length = recorder.read(block, 0, block.length);
                if (length < 0) {
                    if (!stopping) fail("Мікрофон перервав запис.");
                    break;
                }
                segment.write(block, 0, length);
                if (segment.size() >= SEGMENT_BYTES) flush(segment);
            }
            if (!cancelled) {
                flush(segment);
                requests.execute(() -> main.post(() -> { if (!cancelled) drained.run(); }));
            }
        } catch (RejectedExecutionException ignored) {
            // A cancellation discards work that has not yet been sent.
        } catch (RuntimeException error) {
            if (!stopping) fail("Не вдалося прочитати звук із мікрофона.");
        } finally {
            synchronized (audioLock) { releaseAudio(); }
            requests.shutdown();
        }
    }

    private void releaseAudio() {
        if (noiseSuppressor != null) {
            noiseSuppressor.release();
            noiseSuppressor = null;
        }
        if (recorder != null) {
            recorder.release();
            recorder = null;
        }
    }

    private void flush(ByteArrayOutputStream segment) {
        if (segment.size() >= SAMPLE_RATE / 2) {
            byte[] pcm = segment.toByteArray();
            if (hasSound(pcm)) requests.execute(() -> transcribe(pcm));
        }
        segment.reset();
    }

    private void transcribe(byte[] pcm) {
        if (cancelled) return;
        try {
            String text = LadVoice.transcribe(wav(pcm), account, token, language, 18000, filterSilence);
            if (!text.isBlank()) main.post(() -> { if (!cancelled) update.accept(text); });
        } catch (Exception problem) {
            if (!cancelled) fail("Whisper не зміг розпізнати фрагмент. Готовий текст залишився в полі.");
        }
    }

    private void fail(String message) {
        cancel();
        main.post(() -> failure.accept(message));
    }

    private static boolean hasSound(byte[] pcm) {
        ByteBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int audible = 0;
        while (samples.remaining() >= 2) if (Math.abs((int) samples.getShort()) > 100) audible++;
        return audible > 100;
    }

    static byte[] wav(byte[] pcm) {
        ByteBuffer wave = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        wave.putInt(0x46464952).putInt(36 + pcm.length).putInt(0x45564157);
        wave.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1);
        wave.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort((short) 2).putShort((short) 16);
        wave.putInt(0x61746164).putInt(pcm.length).put(pcm);
        return wave.array();
    }
}

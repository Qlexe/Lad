package app.lad.android;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.audiofx.NoiseSuppressor;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/** Owns the microphone, effect and output on the recording worker. */
final class JournalRecorder {
    private static final int RATE = 48000;
    private static final int FRAME_BYTES = 2;
    private static final int READ_BYTES = RATE * FRAME_BYTES / 50;
    private static final String TAG = "LadJournalAudio";
    private final CountDownLatch stop = new CountDownLatch(1);
    private final boolean dictation;

    JournalRecorder() { this(false); }

    JournalRecorder(boolean dictation) { this.dictation = dictation; }

    void stop() { stop.countDown(); }

    private boolean stopping() { return stop.getCount() == 0; }

    // Returns true if capture was interrupted and a playable partial recording was saved.
    boolean record(File file, Consumer<Boolean> started) throws Exception {
        if (stopping()) return false;
        try {
            return recordWithEffect(file, started);
        } catch (StartFailure unavailable) {
            Log.i(TAG, "System noise suppression unavailable, using MediaRecorder", unavailable);
            if (stopping()) return false;
            return recordStandard(file, started);
        }
    }

    private boolean recordWithEffect(File file, Consumer<Boolean> started) throws Exception {
        if (!NoiseSuppressor.isAvailable()) throw new StartFailure(null);
        int minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new StartFailure(null);
        AudioRecord input = null;
        NoiseSuppressor effect = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        try {
            try {
                input = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum * 2, READ_BYTES * 4));
                if (input.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("AudioRecord unavailable");
                effect = enableNoiseSuppressor(input);
                if (effect == null) {
                    throw new IllegalStateException("Cannot enable NoiseSuppressor");
                }
                MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1);
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                format.setInteger(MediaFormat.KEY_BIT_RATE, 96000);
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                encoder.start();
                muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                input.startRecording();
                if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING || !effect.getEnabled()) {
                    throw new IllegalStateException("Noise-suppressed capture did not start");
                }
            } catch (IOException | RuntimeException failure) {
                throw new StartFailure(failure);
            }
            Log.i(TAG, "System NoiseSuppressor active for recorded audio");
            started.accept(true);
            return encode(input, encoder, muxer);
        } finally {
            try {
                if (input != null) input.release();
            } finally {
                try {
                    if (effect != null) effect.release();
                } finally {
                    try {
                        if (encoder != null) encoder.release();
                    } finally {
                        if (muxer != null) muxer.release();
                    }
                }
            }
        }
    }

    static NoiseSuppressor enableNoiseSuppressor(AudioRecord input) {
        if (!NoiseSuppressor.isAvailable()) return null;
        NoiseSuppressor effect = null;
        try {
            effect = NoiseSuppressor.create(input.getAudioSessionId());
            if (effect != null && effect.setEnabled(true) == 0 && effect.getEnabled()) return effect;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Cannot enable system NoiseSuppressor", failure);
        }
        if (effect != null) effect.release();
        return null;
    }

    private boolean encode(AudioRecord input, MediaCodec encoder, MediaMuxer muxer) throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int track = -1, pending = -1, packets = 0;
        long frames = 0;
        long deadline = SystemClock.elapsedRealtime() + 5000;
        boolean inputEnded = false, interrupted = false;
        try {
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!inputEnded) {
                    if (pending < 0) pending = encoder.dequeueInputBuffer(5000);
                    if (pending >= 0) {
                        ByteBuffer buffer = encoder.getInputBuffer(pending);
                        buffer.clear();
                        int bytes = stopping() ? 0 : input.read(buffer,
                            Math.min(READ_BYTES, buffer.capacity()) & ~1, AudioRecord.READ_NON_BLOCKING);
                        interrupted |= bytes < 0;
                        inputEnded = stopping() && bytes <= 0 || interrupted;
                        if (inputEnded) input.stop();
                        if (bytes > 0 || inputEnded) {
                            int size = Math.max(0, bytes);
                            encoder.queueInputBuffer(pending, 0, size, frames * 1_000_000 / RATE,
                                inputEnded ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                            frames += size / FRAME_BYTES;
                            pending = -1;
                            deadline = SystemClock.elapsedRealtime() + 5000;
                        }
                    }
                }
                int index = encoder.dequeueOutputBuffer(info, 5000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    int outputTrack = muxer.addTrack(encoder.getOutputFormat());
                    muxer.start();
                    track = outputTrack;
                }
                if (index < 0) continue;
                try {
                    if (frames > 0 && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        muxer.writeSampleData(track, encoder.getOutputBuffer(index), info);
                        packets++;
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    deadline = SystemClock.elapsedRealtime() + 5000;
                } finally {
                    encoder.releaseOutputBuffer(index, false);
                }
            }
            interrupted |= SystemClock.elapsedRealtime() >= deadline;
        } catch (RuntimeException failure) {
            if (packets == 0) throw failure;
            interrupted = true;
            Log.w(TAG, "Journal recording interrupted after encoded audio", failure);
        } finally {
            if (track >= 0) muxer.stop();
        }
        if (packets == 0) throw new IOException("No audio recorded");
        return interrupted;
    }

    @SuppressWarnings("deprecation")
    private boolean recordStandard(File file, Consumer<Boolean> started) throws Exception {
        MediaRecorder recorder = new MediaRecorder();
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            if (dictation) {
                recorder.setAudioChannels(1);
                recorder.setAudioSamplingRate(16000);
                recorder.setAudioEncodingBitRate(32000);
            }
            recorder.setOutputFile(file.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            started.accept(false);
            stop.await();
            recorder.stop();
            return false;
        } finally {
            recorder.release();
        }
    }

    private static final class StartFailure extends Exception {
        StartFailure(Throwable cause) { super(cause); }
    }
}

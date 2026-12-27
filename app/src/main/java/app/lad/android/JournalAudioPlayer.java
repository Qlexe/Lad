package app.lad.android;

import android.content.res.ColorStateList;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.function.BooleanSupplier;

final class JournalAudioPlayer {
    private static final AudioAttributes ATTRIBUTES = new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build();

    private final MainActivity app;
    private final BooleanSupplier recording;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioManager audioManager;
    private final Runnable progress = this::updateProgress;
    private MediaPlayer player;
    private Row active;
    private AudioFocusRequest focus;
    private int focusGeneration;
    private boolean prepared;
    private boolean playing;

    JournalAudioPlayer(MainActivity app, BooleanSupplier recording) {
        this.app = app;
        this.recording = recording;
        audioManager = app.getSystemService(AudioManager.class);
    }

    void addRow(LinearLayout parent, File file, Runnable options) {
        Row row = new Row(file);
        LinearLayout controls = app.row();
        row.play = app.ai.iconButton(android.R.drawable.ic_media_play, "Відтворити аудіо", () -> toggle(row));
        row.play.setImageTintList(ColorStateList.valueOf(app.GREEN));
        controls.addView(row.play, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));

        LinearLayout timeline = app.column();
        row.seek = new SeekBar(app);
        row.seek.setContentDescription("Позиція відтворення аудіо");
        row.seek.setProgressTintList(ColorStateList.valueOf(app.GREEN));
        row.seek.setProgressBackgroundTintList(ColorStateList.valueOf(app.SOFT));
        row.seek.setThumbTintList(ColorStateList.valueOf(app.GREEN));
        row.seek.setEnabled(false);
        timeline.addView(row.seek, new LinearLayout.LayoutParams(-1, app.dp(48)));
        row.time = app.label("", 12, app.MUTED, false);
        row.time.setPaddingRelative(app.dp(8), 0, app.dp(8), 0);
        timeline.addView(row.time);
        controls.addView(timeline, new LinearLayout.LayoutParams(0, -2, 1));
        row.update(0);

        if (options != null) {
            ImageButton more = app.ai.iconButton(R.drawable.lad_overflow, "Дії з аудіовкладенням", options);
            controls.addView(more, new LinearLayout.LayoutParams(app.dp(48), app.dp(48)));
        }
        row.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { row.dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                row.dragging = false;
                seek(row, bar.getProgress());
            }
            @Override public void onProgressChanged(SeekBar bar, int position, boolean fromUser) {
                if (!fromUser) return;
                if (row.dragging) row.showTime(position);
                else seek(row, position);
            }
        });
        controls.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { readDuration(row); }
            @Override public void onViewDetachedFromWindow(View view) {
                if (active == row) stop();
            }
        });
        row.view = controls;
        parent.addView(controls, new LinearLayout.LayoutParams(-1, -2));
    }

    private void readDuration(Row row) {
        if (row.duration > 0) return;
        AppExecutors.IO.execute(() -> {
            int duration;
            MediaMetadataRetriever metadata = new MediaMetadataRetriever();
            try (FileInputStream input = new FileInputStream(row.file)) {
                metadata.setDataSource(input.getFD());
                duration = Integer.parseInt(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            } catch (IOException | RuntimeException ignored) {
                return;
            } finally {
                try { metadata.release(); } catch (IOException | RuntimeException ignored) {}
            }
            main.post(() -> {
                if (!row.view.isAttachedToWindow() || row == active || duration <= 0) return;
                row.duration = duration;
                row.update(0);
            });
        });
    }

    private void toggle(Row row) {
        if (recording.getAsBoolean()) {
            app.toast("Спочатку заверши запис або диктування.");
            return;
        }
        if (row != active) open(row);
        else if (playing) pause();
        else if (prepared) resume();
    }

    private void open(Row row) {
        stop();
        if (!row.file.isFile()) {
            app.toast("Аудіофайл відсутній на телефоні.");
            return;
        }
        MediaPlayer candidate = new MediaPlayer();
        player = candidate;
        active = row;
        row.play.setEnabled(false);
        row.play.setContentDescription("Підготовка аудіо");
        try (FileInputStream input = new FileInputStream(row.file)) {
            candidate.setAudioAttributes(ATTRIBUTES);
            candidate.setDataSource(input.getFD());
            candidate.setOnPreparedListener(ready -> {
                if (player != ready) return;
                prepared = true;
                row.duration = Math.max(0, ready.getDuration());
                row.seek.setEnabled(row.duration > 0);
                row.update(0);
                row.play.setEnabled(true);
                row.setPlaying(false);
                resume();
            });
            candidate.setOnCompletionListener(done -> {
                if (player == done) stop();
            });
            candidate.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) playbackError();
                return true;
            });
            candidate.prepareAsync();
        } catch (IOException | RuntimeException error) {
            playbackError();
        }
    }

    private void resume() {
        if (recording.getAsBoolean()) {
            stop();
            return;
        }
        int generation = ++focusGeneration;
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(ATTRIBUTES)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(change -> {
                if (generation == focusGeneration && change < 0) pause();
            }, main)
            .build();
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            app.toast("Зараз звук недоступний.");
            return;
        }
        focus = request;
        try {
            player.start();
            playing = true;
            active.setPlaying(true);
            updateProgress();
        } catch (IllegalStateException error) {
            playbackError();
        }
    }

    private void pause() {
        if (!playing) return;
        try {
            player.pause();
            playing = false;
            main.removeCallbacks(progress);
            abandonFocus();
            active.setPlaying(false);
            if (!active.dragging) active.update(player.getCurrentPosition());
        } catch (IllegalStateException error) {
            playbackError();
        }
    }

    private void seek(Row row, int position) {
        if (row != active || !prepared) return;
        try {
            player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
            row.showTime(position);
        } catch (IllegalStateException error) {
            playbackError();
        }
    }

    private void updateProgress() {
        if (!playing) return;
        try {
            if (!active.dragging) active.update(player.getCurrentPosition());
            main.postDelayed(progress, 250);
        } catch (IllegalStateException error) {
            playbackError();
        }
    }

    private void abandonFocus() {
        focusGeneration++;
        if (focus != null) {
            audioManager.abandonAudioFocusRequest(focus);
            focus = null;
        }
    }

    void stop() {
        main.removeCallbacks(progress);
        MediaPlayer previous = player;
        Row row = active;
        player = null;
        active = null;
        prepared = false;
        playing = false;
        if (previous != null) previous.release();
        abandonFocus();
        if (row != null) {
            row.dragging = false;
            row.seek.setEnabled(false);
            row.play.setEnabled(true);
            row.setPlaying(false);
            row.update(0);
        }
    }

    private void playbackError() {
        stop();
        app.toast("Не вдалося відтворити аудіофайл.");
    }

    private static String time(int milliseconds) {
        int seconds = milliseconds / 1000;
        return seconds >= 3600
            ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static final class Row {
        final File file;
        View view;
        ImageButton play;
        SeekBar seek;
        TextView time;
        int duration;
        boolean dragging;

        Row(File file) { this.file = file; }

        void setPlaying(boolean playing) {
            play.setImageResource(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
            play.setContentDescription(playing ? "Призупинити аудіо" : "Відтворити аудіо");
        }

        void showTime(int position) {
            time.setText(JournalAudioPlayer.time(position) + " / " +
                (duration > 0 ? JournalAudioPlayer.time(duration) : "—"));
        }

        void update(int position) {
            seek.setMax(Math.max(1, duration));
            seek.setProgress(position);
            showTime(position);
        }
    }
}

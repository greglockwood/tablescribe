package au.com.tablescribe.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** Plays a session's original audio, whether it was recorded in the app or picked as a file. */
final class AudioPlayer {
    private final MediaPlayer player = new MediaPlayer();
    private boolean ready;
    /** Where to start once the player is ready. */
    private int from = -1;
    /** Where to stop, or 0 to go on to the end. */
    private int stopAt;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** @param failed what to do if the audio cannot be played */
    AudioPlayer(Context context, SessionStore store, JSONObject job, Runnable failed) throws IOException, JSONException {
        if (RecorderService.active != null) throw new IOException("Playing would be heard in the recording");
        try {
            if (job.has("recording")) {
                player.setDataSource(new Wav(Recording.audio(store.recordingDir(job.getString("recording")))));
            } else {
                player.setDataSource(context, Uri.parse(job.getString("uri")));
            }
        } catch (IOException | RuntimeException e) {
            player.release();
            throw new IOException("Cannot open the audio. It may have been moved or deleted.", e);
        }
        player.setOnPreparedListener(p -> {
            ready = true;
            if (from >= 0) start();
        });
        player.setOnErrorListener((p, what, extra) -> {
            ready = false;
            failed.run();
            return true;
        });
        player.prepareAsync();
    }

    void play(double seconds) {
        play(seconds, 0);
    }

    /** Plays one passage and stops, or goes on to the end if {@code until} is 0. */
    void play(double seconds, double until) {
        from = (int) (Math.max(0, seconds) * 1000);
        stopAt = (int) (until * 1000);
        if (ready) start();
    }

    private void start() {
        handler.removeCallbacksAndMessages(null);
        player.seekTo(from, MediaPlayer.SEEK_CLOSEST);
        player.start();
        if (stopAt > 0) handler.postDelayed(() -> {
            if (playing()) player.pause();
        }, stopAt - from);
    }

    void toggle() {
        if (!ready) return;
        handler.removeCallbacksAndMessages(null);
        if (player.isPlaying()) player.pause();
        else player.start();
    }

    boolean playing() {
        return ready && player.isPlaying();
    }

    double seconds() {
        return ready ? player.getCurrentPosition() / 1000.0 : 0;
    }

    void release() {
        ready = false;
        handler.removeCallbacksAndMessages(null);
        player.release();
    }
}

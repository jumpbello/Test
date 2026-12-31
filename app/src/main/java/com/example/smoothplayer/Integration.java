package com.example.smoothplayer;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.util.Rational;

import java.util.ArrayList;
import java.util.List;

/** Audio focus, headset dicabut, tombol headset (MediaSession), dan Picture-in-Picture. */
final class Integration {

    interface Controller {
        void play();
        void pause();
        boolean playing();
        void seekBy(double seconds);
        void seekTo(double seconds);
    }

    private static final String ACTION_PIP = "com.example.smoothplayer.PIP";

    private final Activity activity;
    private final Controller controller;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final MediaSession session;
    private final BroadcastReceiver receiver;
    private boolean resumeOnGain;

    Integration(Activity activity, Controller controller) {
        this.activity = activity;
        this.controller = controller;
        audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build())
                .setOnAudioFocusChangeListener(this::onFocus)
                .build();

        session = new MediaSession(activity, "SmoothPlayer");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { controller.play(); }
            @Override public void onPause() { controller.pause(); }
            @Override public void onSeekTo(long ms) { controller.seekTo(ms / 1000.0); }
            @Override public void onFastForward() { controller.seekBy(10); }
            @Override public void onRewind() { controller.seekBy(-10); }
        });
        session.setActive(true);

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                    resumeOnGain = false;
                    controller.pause();
                    return;
                }
                int command = intent.getIntExtra("cmd", 0);
                if (command == 1) controller.seekBy(-10);
                else if (command == 3) controller.seekBy(10);
                else if (controller.playing()) controller.pause();
                else controller.play();
            }
        };
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        filter.addAction(ACTION_PIP);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(receiver, filter);
        }
    }

    private void onFocus(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnGain = false;
            controller.pause();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            resumeOnGain = controller.playing();
            controller.pause();
        } else if (change == AudioManager.AUDIOFOCUS_GAIN && resumeOnGain) {
            resumeOnGain = false;
            controller.play();
        }
    }

    boolean requestFocus() {
        return audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    void update(boolean playing, double position, double duration, String title, float speed) {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, (long) (duration * 1000))
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        (long) (position * 1000), speed)
                .build());
    }

    PictureInPictureParams pipParams(int width, int height, boolean playing) {
        // Android membatasi rasio jendela PiP antara 1:2.39 dan 2.39:1
        double ratio = Math.max(0.42, Math.min(2.38, height > 0 ? (double) width / height : 16.0 / 9));
        List<RemoteAction> actions = new ArrayList<>();
        actions.add(action(1, android.R.drawable.ic_media_rew, "Mundur 10 detik"));
        actions.add(action(2, playing ? android.R.drawable.ic_media_pause
                : android.R.drawable.ic_media_play, playing ? "Jeda" : "Putar"));
        actions.add(action(3, android.R.drawable.ic_media_ff, "Maju 10 detik"));
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational((int) (ratio * 1000), 1000))
                .setActions(actions);
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(playing);
        return builder.build();
    }

    private RemoteAction action(int command, int icon, String label) {
        Intent intent = new Intent(ACTION_PIP).setPackage(activity.getPackageName())
                .putExtra("cmd", command);
        PendingIntent pending = PendingIntent.getBroadcast(activity, command, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new RemoteAction(Icon.createWithResource(activity, icon), label, label, pending);
    }

    void release() {
        audio.abandonAudioFocusRequest(focus);
        activity.unregisterReceiver(receiver);
        session.release();
    }
}

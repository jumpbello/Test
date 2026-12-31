package com.example.smoothplayer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity implements PlayerView.Listener {
    private static final int PICK_VIDEO = 1;
    private static final String[] MODE_NAMES = {"Halus: MATI", "Halus: HIDUP", "Bandingkan"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PlayerView view;
    private MediaPlayer player;
    private Surface surface;
    private Uri uri;
    private boolean prepared;
    private boolean playWhenReady = true;
    private int position;
    private int mode = 1;
    private int targetFps = 60;
    private int maxSide = 1280;

    private LinearLayout controls;
    private TextView stats;
    private SeekBar seek;

    private final Runnable updateSeek = new Runnable() {
        @Override
        public void run() {
            if (prepared) seek.setProgress(player.getCurrentPosition());
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        view = new PlayerView(this, this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(view);

        stats = new TextView(this);
        stats.setTextColor(Color.WHITE);
        stats.setShadowLayer(4, 0, 0, Color.BLACK);
        stats.setPadding(24, 16, 24, 16);
        root.addView(stats, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundColor(0x99000000);
        seek = new SeekBar(this);
        controls.addView(seek, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(this);
        button(row, "Buka video", b -> pickVideo());
        button(row, "Play / Jeda", b -> togglePlay());
        button(row, MODE_NAMES[mode], b -> {
            mode = (mode + 1) % 3;
            view.setMode(mode);
            b.setText(MODE_NAMES[mode]);
        });
        button(row, "60 fps", b -> {
            targetFps = targetFps == 60 ? 90 : targetFps == 90 ? 120 : 60;
            applyTargetFps();
            b.setText(targetFps + " fps");
        });
        button(row, "720p", b -> {
            maxSide = maxSide == 1280 ? 1920 : 1280;
            view.setMaxSide(maxSide);
            b.setText(maxSide == 1280 ? "720p" : "1080p");
        });
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(row);
        controls.addView(scroll);
        root.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        view.setOnClickListener(v -> controls.setVisibility(
                controls.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && prepared) player.seekTo(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });

        setContentView(root);
        applyTargetFps();
        // bisa dipilih sebagai "buka dengan" dari file manager
        if (getIntent().getData() != null) uri = getIntent().getData();
    }

    private void button(LinearLayout row, String text, java.util.function.Consumer<Button> action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.accept(b));
        row.addView(b);
    }

    /** Minta mode layar dengan refresh rate tertinggi yang tidak melebihi target. */
    private void applyTargetFps() {
        Display display = getWindowManager().getDefaultDisplay();
        Display.Mode current = display.getMode();
        Display.Mode best = current;
        float bestRate = 0;
        for (Display.Mode m : display.getSupportedModes()) {
            if (m.getPhysicalWidth() == current.getPhysicalWidth()
                    && m.getPhysicalHeight() == current.getPhysicalHeight()
                    && m.getRefreshRate() <= targetFps + 1
                    && m.getRefreshRate() > bestRate) {
                best = m;
                bestRate = m.getRefreshRate();
            }
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(params);
        view.setTargetFps(targetFps);
    }

    private void pickVideo() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("video/*");
        startActivityForResult(intent, PICK_VIDEO);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK_VIDEO && result == RESULT_OK && data != null) {
            uri = data.getData();
            position = 0;
            playWhenReady = true;
            open();
        }
    }

    @Override
    public void onVideoSurface(Surface s) {
        if (surface != null) surface.release();
        surface = s;
        if (player != null) player.setSurface(s);
        else open();
    }

    private void open() {
        if (uri == null || surface == null) return;
        release();
        player = new MediaPlayer();
        try {
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            player.setDataSource(this, uri);
            player.setSurface(surface);
            player.setOnVideoSizeChangedListener((p, w, h) -> view.setVideoSize(w, h));
            player.setOnPreparedListener(p -> {
                prepared = true;
                seek.setMax(p.getDuration());
                p.seekTo(position);
                if (playWhenReady) p.start();
            });
            player.setOnErrorListener((p, what, extra) -> {
                toast("Video tidak bisa diputar (" + what + "/" + extra + ")");
                release();
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            toast("Gagal membuka video: " + e.getMessage());
            release();
        }
    }

    private void togglePlay() {
        if (!prepared) return;
        if (player.isPlaying()) player.pause();
        else player.start();
    }

    private void release() {
        prepared = false;
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onEngineError() {
        toast("GPU HP ini tidak mendukung engine (butuh OpenGL ES 3.1). Cek logcat: SmoothCore");
    }

    @Override
    public void onStats(int sourceFps, int displayFps) {
        stats.setText("Sumber " + sourceFps + " fps  |  Tampil " + displayFps + " fps");
    }

    @Override
    protected void onResume() {
        super.onResume();
        view.start();
        handler.post(updateSeek);
        if (player == null) open();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(updateSeek);
        if (prepared) {
            playWhenReady = player.isPlaying();
            position = player.getCurrentPosition();
            player.pause();
        }
        view.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        release();
        if (surface != null) surface.release();
        super.onDestroy();
    }
}

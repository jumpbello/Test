package com.example.smoothplayer;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity
        implements PlayerView.Listener, Mpv.Listener, Gestures.Actions, Integration.Controller {

    static final String[] MODE_NAMES = {"Halus: MATI", "Halus: HIDUP", "Bandingkan"};
    private static final String TAG = "SmoothPlayer";
    private static final int PICK_VIDEO = 1, PICK_SUBTITLE = 2, PICK_FONT = 3;

    // dipakai juga oleh Menus
    Mpv mpv;
    PlayerView view;
    Controls controls;
    SharedPreferences settings;
    int mode = 1, targetFps = 60, maxSide = 1280;
    boolean exactSeek = true;
    String encoding = Subtitles.ENCODINGS[0];

    private Menus menus;
    private Integration integration;
    private SharedPreferences resume;
    private Uri uri;
    private String name = "SmoothPlayer";
    private boolean loaded, paused = true, locked, showStats, dragging;
    private boolean oriented;
    private String savedVideoTrack;
    private double position, duration;
    private int videoW = 16, videoH = 9;
    private int sourceFps, displayFps, processW, processH;
    private float volume = 1, brightness = 0.5f;
    private boolean brightnessTouched;
    private int lastSaved;
    private float speedBeforeHold = 1;
    private long lastDoubleTap;
    private int doubleTapZone, doubleTapTotal;
    private double seekTarget;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = getSharedPreferences("settings", MODE_PRIVATE);
        resume = getSharedPreferences("resume", MODE_PRIVATE);
        mode = settings.getInt("mode", 1);
        targetFps = settings.getInt("fps", 60);
        maxSide = settings.getInt("maxSide", 1280);
        exactSeek = settings.getBoolean("exact", true);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        applyCutout();

        view = new PlayerView(this, this);
        view.setMode(mode);
        view.setMaxSide(maxSide);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(view);

        mpv = new Mpv(this, this);
        mpv.set("audio-delay", String.format(Locale.US, "%.3f", settings.getFloat("audioDelay", 0)));
        menus = new Menus(this);
        controls = new Controls(this, root);
        integration = new Integration(this, this);
        view.setOnTouchListener(new Gestures(this, this));
        controls.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || !loaded) return;
                controls.position.setText(Controls.time(value));
                mpv.command("seek", String.valueOf(value), "absolute+keyframes");
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (loaded) seekTo(bar.getProgress());
                controls.keepVisible();
            }
        });
        controls.smooth.setText(MODE_NAMES[mode]);

        setContentView(root);
        setTargetFps(targetFps);
        handle(getIntent());
    }

    Menus menus() { return menus; }

    // ---- membuka file ----

    private void handle(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            open(intent.getData(), "", "", "");
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text == null) return;
            for (String word : text.toString().split("\\s+")) {
                if (word.startsWith("http://") || word.startsWith("https://")) {
                    open(Uri.parse(word), "", "", "");
                    break;
                }
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
    }

    void open(Uri target, String agent, String referer, String headers) {
        savePosition();
        uri = target;
        name = Subtitles.displayName(this, target);
        loaded = false;
        oriented = false;
        position = duration = 0;
        lastSaved = 0;
        controls.title.setText(name);
        mpv.set("user-agent", agent.isEmpty() ? "SmoothPlayer" : agent);
        mpv.set("referrer", referer);
        mpv.command("change-list", "http-header-fields", "clr", "");
        for (String line : headers.split("\n")) {
            if (line.contains(":")) mpv.command("change-list", "http-header-fields", "append", line.trim());
        }
        mpv.set("vid", "auto");
        mpv.set("aid", "auto");
        mpv.set("sid", "auto");
        mpv.set("secondary-sid", "no");
        mpv.set("sub-delay", "0");
        mpv.set("speed", "1");
        mpv.set("ab-loop-a", "no");
        mpv.set("ab-loop-b", "no");
        integration.requestFocus();
        mpv.setPaused(false);
        mpv.load(this, target);
    }

    void pickVideo() { pick(PICK_VIDEO, "video/*", false); }
    void pickSubtitle() { pick(PICK_SUBTITLE, "*/*", true); }
    void pickFont() { pick(PICK_FONT, "*/*", false); }

    private void pick(int request, String type, boolean multiple) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        startActivityForResult(intent, request);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        try {
            if (request == PICK_VIDEO) {
                open(uris.get(0), "", "", "");
            } else if (request == PICK_SUBTITLE) {
                for (String path : Subtitles.prepare(this, uris, encoding)) {
                    mpv.command("sub-add", path, "select");
                }
                controls.message("Subtitle dimuat");
            } else if (request == PICK_FONT) {
                useFont(uris.get(0));
            }
        } catch (Exception e) {
            Log.w(TAG, "gagal memproses file", e);
            toast("Gagal: " + e.getMessage());
        }
    }

    private void useFont(Uri source) throws Exception {
        File file = new File(mpv.fontsDir(), "user-" + Subtitles.displayName(this, source).replace('/', '_'));
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(Subtitles.read(this, source, 40 * 1024 * 1024));
        }
        String family = Subtitles.fontFamily(file);
        if (family == null) {
            file.delete();
            toast("Bukan file font TTF/OTF yang dikenali");
            return;
        }
        mpv.set("sub-font", family);
        mpv.command("sub-reload");
        controls.message("Font: " + family);
    }

    // ---- kontrol pemutaran ----

    @Override public void play() {
        if (!loaded) return;
        integration.requestFocus();
        if ("yes".equals(mpv.get("eof-reached"))) mpv.command("seek", "0", "absolute");
        mpv.setPaused(false);
    }

    @Override public void pause() { mpv.setPaused(true); }

    @Override public boolean playing() { return loaded && !paused; }

    void togglePlay() {
        if (playing()) pause();
        else play();
    }

    @Override public void seekBy(double seconds) {
        if (loaded) mpv.command("seek", String.valueOf(seconds), exactSeek ? "relative+exact" : "relative+keyframes");
    }

    @Override public void seekTo(double seconds) {
        if (loaded) mpv.command("seek", String.valueOf(seconds), exactSeek ? "absolute+exact" : "absolute+keyframes");
    }

    void setMode(int value) {
        mode = value;
        view.setMode(value);
        settings.edit().putInt("mode", value).apply();
        controls.smooth.setText(MODE_NAMES[value]);
    }

    void cycleMode() { setMode((mode + 1) % MODE_NAMES.length); }

    /** Minta mode layar dengan refresh rate tertinggi yang tidak melebihi target. */
    void setTargetFps(int fps) {
        targetFps = fps;
        settings.edit().putInt("fps", fps).apply();
        Display display = getWindowManager().getDefaultDisplay();
        Display.Mode current = display.getMode();
        Display.Mode best = current;
        float bestRate = 0;
        for (Display.Mode m : display.getSupportedModes()) {
            if (m.getPhysicalWidth() == current.getPhysicalWidth()
                    && m.getPhysicalHeight() == current.getPhysicalHeight()
                    && m.getRefreshRate() <= fps + 1
                    && m.getRefreshRate() > bestRate) {
                best = m;
                bestRate = m.getRefreshRate();
            }
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(params);
        view.setTargetFps(fps);
    }

    void setMaxSide(int side) {
        maxSide = side;
        settings.edit().putInt("maxSide", side).apply();
        view.setMaxSide(side);
    }

    void setDownmix(boolean on) {
        mpv.set("audio-swresample-o", on ? "center_mix_level=1.4" : "");
        mpv.set("audio-normalize-downmix", on ? "yes" : "no");
        mpv.set("audio-channels", on ? "stereo" : "auto-safe");
    }

    float volumeLevel() { return volume; }

    /** 0..1 = volume media Android, di atas 1 = penguatan di mpv (maksimum 3 = 300%). */
    void setVolumeLevel(float level) {
        volume = Math.max(0, Math.min(3, level));
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(Math.min(1, volume) * max), 0);
        // skala volume mpv bersifat kubik
        mpv.set("volume", String.format(Locale.US, "%.1f", 100 * Math.cbrt(Math.max(1, volume))));
        controls.message("Volume " + Math.round(volume * 100) + "%");
    }

    // ---- layar ----

    boolean fillCutout() { return settings.getBoolean("cutout", true); }

    private void applyCutout() {
        if (Build.VERSION.SDK_INT < 28) return;
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.layoutInDisplayCutoutMode = fillCutout()
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        getWindow().setAttributes(params);
    }

    void toggleCutout() {
        settings.edit().putBoolean("cutout", !fillCutout()).apply();
        applyCutout();
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    void toggleOrientation() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    void setLocked(boolean value) {
        locked = value;
        controls.hideAll();
        if (value) controls.showUnlock();
        else controls.show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (locked) controls.showUnlock();
        else super.onBackPressed();
    }

    void screenshot() {
        view.takeScreenshot(this::saveImage);
    }

    private void saveImage(Bitmap image) {
        String file = "SmoothPlayer_" + System.currentTimeMillis() + ".png";
        try {
            OutputStream out;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, file);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SmoothPlayer");
                Uri target = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                out = getContentResolver().openOutputStream(target);
            } else {
                out = new FileOutputStream(new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), file));
            }
            try (OutputStream stream = out) {
                image.compress(Bitmap.CompressFormat.PNG, 100, stream);
            }
            controls.message("Screenshot tersimpan");
        } catch (Exception e) {
            toast("Screenshot gagal: " + e.getMessage());
        }
    }

    void enterPip() {
        try {
            enterPictureInPictureMode(integration.pipParams(videoW, videoH, playing()));
        } catch (Exception e) {
            toast("PiP tidak tersedia di HP ini");
        }
    }

    private void updatePip() {
        try {
            setPictureInPictureParams(integration.pipParams(videoW, videoH, playing()));
        } catch (Exception e) {
            Log.w(TAG, "PiP tidak didukung", e);
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < 31 && playing()) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean pip, Configuration config) {
        super.onPictureInPictureModeChanged(pip, config);
        if (pip) {
            controls.hideAll();
            controls.stats.setVisibility(View.GONE);
        } else {
            controls.stats.setVisibility(showStats ? View.VISIBLE : View.GONE);
        }
    }

    // ---- statistik ----

    void toggleStats() {
        showStats = !showStats;
        controls.stats.setText(statsText());
        controls.stats.setVisibility(showStats ? View.VISIBLE : View.GONE);
    }

    String statsText() {
        String hw = mpv.get("hwdec-current");
        return "Layar: sumber " + sourceFps + " fps | tampil " + displayFps + " fps"
                + "\nDecoder: " + (hw.isEmpty() || hw.equals("no") ? "software" : hw)
                + "\nVideo: " + mpv.get("video-format") + " " + videoW + "x" + videoH
                + " -> proses " + processW + "x" + processH
                + "\nFPS file: " + mpv.get("container-fps")
                + "\nFrame dibuang: tampil " + mpv.get("frame-drop-count")
                + ", decoder " + mpv.get("decoder-frame-drop-count")
                + "\nBitrate video: " + Math.round(mpv.number("video-bitrate") / 1000) + " kbps"
                + "\nAudio: " + mpv.get("audio-codec-name") + " " + mpv.get("audio-params/channel-count")
                + " kanal " + mpv.get("audio-params/samplerate") + " Hz"
                + "\nBuffer: " + String.format(Locale.US, "%.1f", mpv.number("demuxer-cache-duration")) + " s";
    }

    // ---- PlayerView.Listener ----

    @Override public void onVideoSurface(Surface surface) { mpv.attach(surface); }

    @Override public void onProcessingSize(int width, int height) {
        processW = width;
        processH = height;
        mpv.setSurfaceSize(width, height);
    }

    @Override public void onEngineError() {
        toast("GPU HP ini tidak mendukung engine (butuh OpenGL ES 3.1)");
    }

    @Override public void onStats(int source, int display) {
        sourceFps = source;
        displayFps = display;
        if (playing()) Log.i(TAG, "stats source=" + source + " display=" + display);
        if (showStats) controls.stats.setText(statsText());
    }

    // ---- Mpv.Listener ----

    @Override public void onFileLoaded() {
        loaded = true;
        float saved = uri == null ? 0 : resume.getFloat(uri.toString(), 0);
        if (saved > 5) {
            mpv.command("seek", String.valueOf(saved), "absolute");
            controls.message("Lanjut dari " + Controls.time(saved));
        }
        Log.i(TAG, "loaded hwdec=" + mpv.get("hwdec-current") + " video=" + mpv.get("video-format"));
        controls.show();
        refreshSession();
    }

    @Override public void onPlaybackError() {
        loaded = false;
        Log.e(TAG, "playback error\n" + mpv.logText());
        toast("Video tidak bisa diputar. Lihat Info > Bagikan log");
        controls.show();
    }

    @Override public void onPauseChanged(boolean value) {
        paused = value;
        controls.play.setText(value ? "Putar" : "Jeda");
        if (value) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            savePosition();
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        controls.keepVisible();
        refreshSession();
        updatePip();
    }

    @Override public void onPosition(double seconds) {
        position = seconds;
        if (!dragging) {
            controls.seek.setProgress((int) seconds);
            controls.position.setText(Controls.time(seconds));
        }
        if (Math.abs((int) seconds - lastSaved) >= 5) savePosition();
    }

    @Override public void onDuration(double seconds) {
        duration = seconds;
        controls.seek.setMax((int) seconds);
        controls.duration.setText(Controls.time(seconds));
        refreshSession();
    }

    @Override public void onVideoSize(int width, int height) {
        videoW = width;
        videoH = height;
        view.setVideoSize(width, height);
        updatePip();
        if (!oriented) {
            oriented = true;
            setRequestedOrientation(width >= height ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        }
    }

    @Override public void onEnded() {
        if (uri != null) resume.edit().remove(uri.toString()).apply();
        controls.show();
    }

    private void refreshSession() {
        integration.update(playing(), position, duration, name, (float) mpv.number("speed"));
    }

    private void savePosition() {
        if (uri == null || !loaded || position <= 0) return;
        lastSaved = (int) position;
        SharedPreferences.Editor edit = resume.edit();
        if (duration > 0 && position > duration * 0.95) edit.remove(uri.toString());
        else edit.putFloat(uri.toString(), (float) position);
        edit.apply();
    }

    // ---- Gestures.Actions ----

    @Override public boolean locked() { return locked; }

    @Override public void tap() {
        if (locked) controls.showUnlock();
        else controls.toggle();
    }

    @Override public void doubleTap(int zone) {
        if (zone == 0) {
            togglePlay();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastDoubleTap > 1200 || zone != doubleTapZone) doubleTapTotal = 0;
        lastDoubleTap = now;
        doubleTapZone = zone;
        doubleTapTotal += 10;
        seekBy(10 * zone);
        controls.message((zone < 0 ? "-" : "+") + doubleTapTotal + " detik");
    }

    @Override public void holdFast(boolean active) {
        if (!loaded) return;
        if (active) {
            speedBeforeHold = (float) mpv.number("speed");
            mpv.set("speed", "2");
            controls.message("2x");
        } else {
            mpv.set("speed", String.valueOf(speedBeforeHold));
        }
    }

    @Override public void brightness(float delta) {
        if (!brightnessTouched) {
            brightnessTouched = true;
            brightness = 0.5f;
        }
        // di bawah 0 = ekstra redup dengan lapisan hitam
        brightness = Math.max(-0.8f, Math.min(1, brightness + delta * 1.3f));
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = Math.max(0.01f, brightness);
        getWindow().setAttributes(params);
        controls.dim(Math.max(0, -brightness));
        controls.message("Kecerahan " + Math.round(brightness * 100) + "%");
    }

    @Override public void volume(float delta) {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        float system = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                / (float) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        // samakan lagi kalau volume diubah lewat tombol HP
        if (Math.abs(system - Math.min(1, volume)) > 0.08f) volume = system;
        setVolumeLevel(volume + delta * 1.5f);
    }

    @Override public void seekDrag(float fraction) {
        if (!loaded) return;
        double offset = fraction * 120;
        seekTarget = Math.max(0, Math.min(duration, position + offset));
        controls.message((offset >= 0 ? "+" : "-") + Controls.time(Math.abs(offset))
                + "  ->  " + Controls.time(seekTarget));
    }

    @Override public void seekCommit() { seekTo(seekTarget); }

    @Override public void zoom(float factor) {
        view.zoomBy(factor);
        controls.message("Zoom " + Math.round(view.zoom() * 100) + "%");
    }

    @Override public void pan(float dx, float dy) { view.panBy(dx, dy); }

    @Override public boolean zoomed() { return view.zoom() > 1.01f; }

    // ---- siklus hidup ----

    @Override
    protected void onStart() {
        super.onStart();
        if (savedVideoTrack != null) {
            mpv.set("vid", savedVideoTrack);
            savedVideoTrack = null;
        }
        view.start();
    }

    @Override
    protected void onPause() {
        savePosition();
        super.onPause();
    }

    @Override
    protected void onStop() {
        pause();
        String track = mpv.get("vid");
        if (loaded && !track.isEmpty() && !track.equals("no")) {
            savedVideoTrack = track;
            mpv.set("vid", "no");       // lepaskan decoder hardware selagi tidak terlihat
        }
        view.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        integration.release();
        mpv.destroy();
        super.onDestroy();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}

package com.example.smoothplayer;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.util.Log;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

import dev.jdtech.mpv.MPVLib;

/** Pembungkus libmpv: decoding (hardware dengan fallback software), audio, subtitle. */
final class Mpv implements MPVLib.EventObserver, MPVLib.LogObserver {

    interface Listener {
        void onFileLoaded();
        void onPlaybackError();
        void onPauseChanged(boolean paused);
        void onPosition(double seconds);
        void onDuration(double seconds);
        void onVideoSize(int width, int height);
        void onEnded();
    }

    static final class Track {
        int id;
        String type;
        String label;
        boolean selected;
    }

    static final String HWDEC_AUTO = "mediacodec,mediacodec-copy";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final ArrayDeque<String> log = new ArrayDeque<>();
    private MPVLib lib;
    private final File dir;
    private boolean attached;
    private String pending;
    private long dw, dh, rotate;
    private int lastSecond = -1;

    Mpv(Context context, Listener listener) {
        this.listener = listener;
        dir = new File(context.getFilesDir(), "mpv");
        fontsDir().mkdirs();
        prepareFiles();

        lib = MPVLib.create(context);
        if (lib == null) throw new IllegalStateException("libmpv gagal dibuat");
        option("config", "yes");
        option("config-dir", dir.getAbsolutePath());
        option("profile", "fast");
        option("vo", "gpu");
        option("gpu-context", "android");
        option("opengl-es", "yes");
        option("hwdec", HWDEC_AUTO);
        option("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
        option("ao", "audiotrack,opensles");
        option("tls-verify", "yes");
        option("tls-ca-file", new File(dir, "cacert.pem").getAbsolutePath());
        option("volume-max", "300");
        option("keep-open", "yes");
        option("idle", "yes");
        option("osd-level", "0");
        option("sub-auto", "fuzzy");
        option("slang", "id,ind,en,eng");
        option("subs-fallback", "yes");       // tampilkan subtitle walau tidak ditandai default
        option("sub-fonts-dir", fontsDir().getAbsolutePath());
        option("sub-font", "Roboto");
        option("demuxer-max-bytes", "64MiB");
        option("demuxer-max-back-bytes", "32MiB");
        lib.addLogObserver(this);
        lib.init();
        lib.requestLogMessages("warn");
        lib.addObserver(this);
        observe("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("video-params/dw", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/dh", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/rotate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
    }

    File fontsDir() { return new File(dir, "fonts"); }

    private void option(String name, String value) {
        if (lib.setOptionString(name, value) < 0) Log.w("SmoothPlayer", "opsi ditolak: " + name);
    }

    private void observe(String name, int format) { lib.observeProperty(name, format); }

    /** Font untuk subtitle dan sertifikat TLS, diambil dari sistem Android. */
    private void prepareFiles() {
        String[] fonts = {"Roboto-Regular.ttf", "NotoNaskhArabic-Regular.ttf",
                "NotoSansHebrew-Regular.ttf", "NotoSansCJK-Regular.ttc"};
        for (String name : fonts) {
            File from = new File("/system/fonts", name);
            File to = new File(fontsDir(), name);
            if (from.exists() && !to.exists()) copy(from, to);
        }
        File fallback = new File(dir, "subfont.ttf");
        File roboto = new File("/system/fonts/Roboto-Regular.ttf");
        if (roboto.exists() && !fallback.exists()) copy(roboto, fallback);

        File ca = new File(dir, "cacert.pem");
        if (ca.exists()) return;
        try (OutputStream out = new FileOutputStream(ca)) {
            KeyStore store = KeyStore.getInstance("AndroidCAStore");
            store.load(null);
            Enumeration<String> names = store.aliases();
            while (names.hasMoreElements()) {
                String alias = names.nextElement();
                if (!alias.startsWith("system:")) continue;
                Certificate cert = store.getCertificate(alias);
                String pem = "-----BEGIN CERTIFICATE-----\n"
                        + Base64.encodeToString(cert.getEncoded(), Base64.DEFAULT)
                        + "-----END CERTIFICATE-----\n";
                out.write(pem.getBytes(StandardCharsets.US_ASCII));
            }
        } catch (Exception e) {
            Log.w("SmoothPlayer", "gagal menyiapkan sertifikat", e);
        }
    }

    private static void copy(File from, File to) {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        } catch (Exception e) {
            Log.w("SmoothPlayer", "gagal menyalin " + from, e);
        }
    }

    // ---- surface ----

    void attach(Surface surface) {
        if (lib == null) return;
        if (attached) detach();
        lib.attachSurface(surface);
        attached = true;
        lib.setOptionString("force-window", "yes");
        if (pending != null) {
            command("loadfile", pending);
            pending = null;
        } else {
            set("vo", "gpu");
        }
    }

    private void detach() {
        set("vo", "null");
        lib.setOptionString("force-window", "no");
        lib.detachSurface();
        attached = false;
    }

    void setSurfaceSize(int width, int height) {
        set("android-surface-size", width + "x" + height);
    }

    // ---- pemutaran ----

    void load(Context context, Uri uri) {
        String path = uri.toString();
        if ("content".equals(uri.getScheme())) {
            try {
                ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(uri, "r");
                if (fd == null) throw new IllegalStateException("tidak ada descriptor");
                path = "fdclose://" + fd.detachFd();
            } catch (Exception e) {
                Log.w("SmoothPlayer", "tidak bisa membuka " + uri, e);
                ui.post(listener::onPlaybackError);
                return;
            }
        } else if ("file".equals(uri.getScheme())) {
            path = uri.getPath();
        }
        dw = dh = rotate = 0;
        lastSecond = -1;
        if (attached) command("loadfile", path);
        else pending = path;
    }

    void command(String... args) { if (lib != null) lib.command(args); }

    void set(String name, String value) { if (lib != null) lib.setPropertyString(name, value); }

    String get(String name) {
        String value = lib == null ? null : lib.getPropertyString(name);
        return value == null ? "" : value;
    }

    double number(String name) {
        Double value = lib == null ? null : lib.getPropertyDouble(name);
        return value == null ? 0 : value;
    }

    boolean paused() {
        Boolean value = lib.getPropertyBoolean("pause");
        return value != null && value;
    }

    void setPaused(boolean paused) { if (lib != null) lib.setPropertyBoolean("pause", paused); }

    List<Track> tracks(String type) {
        List<Track> result = new ArrayList<>();
        try {
            JSONArray list = new JSONArray(get("track-list"));
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                if (!type.equals(o.optString("type"))) continue;
                Track t = new Track();
                t.id = o.getInt("id");
                t.type = type;
                t.selected = o.optBoolean("selected");
                StringBuilder s = new StringBuilder("#").append(t.id);
                String lang = o.optString("lang");
                if (!lang.isEmpty()) s.append(' ').append(new Locale(lang).getDisplayLanguage());
                String title = o.optString("title");
                if (!title.isEmpty()) s.append(" - ").append(title);
                s.append(" [").append(o.optString("codec"));
                int channels = o.optInt("demux-channel-count");
                if (channels > 0) s.append(", ").append(channels).append(" kanal");
                int w = o.optInt("demux-w");
                if (w > 0) s.append(", ").append(w).append('x').append(o.optInt("demux-h"));
                if (o.optBoolean("external")) s.append(", file luar");
                t.label = s.append(']').toString();
                result.add(t);
            }
        } catch (Exception e) {
            Log.w("SmoothPlayer", "track-list tidak terbaca", e);
        }
        return result;
    }

    /** Judul dan waktu mulai tiap bab, urut. */
    List<String[]> chapters() {
        List<String[]> result = new ArrayList<>();
        try {
            JSONArray list = new JSONArray(get("chapter-list"));
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                result.add(new String[]{o.optString("title", "Bab " + (i + 1)),
                        String.valueOf(o.optDouble("time"))});
            }
        } catch (Exception ignored) {
            // file tanpa bab
        }
        return result;
    }

    String logText() {
        synchronized (log) {
            return String.join("", log);
        }
    }

    void destroy() {
        if (lib == null) return;
        lib.removeObserver(this);
        lib.removeLogObserver(this);
        if (attached) detach();
        ui.removeCallbacksAndMessages(null);
        lib.destroy();
        lib = null;
    }

    // ---- callback dari thread mpv ----

    @Override
    public void event(int eventId) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) ui.post(listener::onFileLoaded);
    }

    @Override
    public void eventEndFile(int reason, int error) {
        if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) {
            ui.post(listener::onPlaybackError);
        }
    }

    @Override
    public void eventProperty(String property) {}

    @Override
    public void eventProperty(String property, long value) {
        switch (property) {
            case "video-params/dw": dw = value; break;
            case "video-params/dh": dh = value; break;
            case "video-params/rotate": rotate = value; break;
            default: return;
        }
        long w = dw, h = dh;
        if (w > 0 && h > 0) {
            boolean swap = rotate % 180 != 0;
            int outW = (int) (swap ? h : w), outH = (int) (swap ? w : h);
            ui.post(() -> listener.onVideoSize(outW, outH));
        }
    }

    @Override
    public void eventProperty(String property, double value) {
        if ("duration".equals(property)) {
            ui.post(() -> listener.onDuration(value));
        } else if ("time-pos".equals(property) && (int) value != lastSecond) {
            lastSecond = (int) value;
            ui.post(() -> listener.onPosition(value));
        }
    }

    @Override
    public void eventProperty(String property, boolean value) {
        if ("pause".equals(property)) ui.post(() -> listener.onPauseChanged(value));
        else if ("eof-reached".equals(property) && value) ui.post(listener::onEnded);
    }

    @Override
    public void eventProperty(String property, String value) {}

    @Override
    public void logMessage(String prefix, int level, String text) {
        synchronized (log) {
            log.add("[" + prefix + "] " + text);
            while (log.size() > 300) log.removeFirst();
        }
    }
}

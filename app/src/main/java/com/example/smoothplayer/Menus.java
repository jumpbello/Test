package com.example.smoothplayer;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Dialog pengaturan audio, subtitle, video, pemutaran, dan info. */
final class Menus {
    private final MainActivity a;

    Menus(MainActivity activity) { a = activity; }

    private Mpv mpv() { return a.mpv; }

    private void list(String title, IntConsumer pick, String... items) {
        new AlertDialog.Builder(a).setTitle(title)
                .setItems(items, (d, i) -> pick.accept(i))
                .setNegativeButton("Tutup", null)
                .show();
    }

    private void choose(String title, String[] items, int checked, IntConsumer pick) {
        new AlertDialog.Builder(a).setTitle(title)
                .setSingleChoiceItems(items, checked, (d, i) -> {
                    d.dismiss();
                    pick.accept(i);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static String yes(boolean value) { return value ? "Ya" : "Tidak"; }

    private static String ms(double seconds) {
        return String.format(Locale.US, "%+d ms", Math.round(seconds * 1000));
    }

    private void tracks(String title, String type, String property) {
        List<Mpv.Track> tracks = mpv().tracks(type);
        String[] items = new String[tracks.size() + 1];
        items[0] = "Mati";
        String current = mpv().get(property);
        int checked = 0;
        for (int i = 0; i < tracks.size(); i++) {
            items[i + 1] = tracks.get(i).label;
            if (String.valueOf(tracks.get(i).id).equals(current)
                    || (property.equals("aid") || property.equals("sid")) && tracks.get(i).selected
                    && !mpv().get("secondary-sid").equals(String.valueOf(tracks.get(i).id))) {
                checked = i + 1;
            }
        }
        choose(title, items, checked, i ->
                mpv().set(property, i == 0 ? "no" : String.valueOf(tracks.get(i - 1).id)));
    }

    // ---- audio ----

    void audio() {
        boolean downmix = mpv().get("audio-channels").equals("stereo");
        list("Audio", i -> {
            if (i == 0) tracks("Trek audio", "audio", "aid");
            else if (i == 1) delay("Geser suara (lip-sync)", "audio-delay", this::audio);
            else if (i == 2) {
                String[] levels = {"100%", "150%", "200%", "300%"};
                float[] values = {1, 1.5f, 2, 3};
                choose("Volume boost", levels, -1, k -> a.setVolumeLevel(values[k]));
            } else {
                a.setDownmix(!downmix);
                audio();
            }
        }, "Trek audio",
                "Geser suara: " + ms(mpv().number("audio-delay")),
                "Volume boost: " + Math.round(a.volumeLevel() * 100) + "%",
                "Downmix stereo + perjelas dialog: " + yes(downmix));
    }

    private void delay(String title, String property, Runnable back) {
        double value = mpv().number(property);
        double[] steps = {-0.5, -0.05, 0.05, 0.5};
        list(title + ": " + ms(value), i -> {
            double next = i < steps.length ? value + steps[i] : 0;
            mpv().set(property, String.format(Locale.US, "%.3f", next));
            if (property.equals("audio-delay")) a.settings.edit().putFloat("audioDelay", (float) next).apply();
            delay(title, property, back);
        }, "-500 ms", "-50 ms", "+50 ms", "+500 ms", "Reset");
    }

    // ---- subtitle ----

    void subtitle() {
        boolean override = mpv().get("sub-ass-override").equals("force");
        list("Subtitle", i -> {
            switch (i) {
                case 0: tracks("Trek subtitle", "sub", "sid"); break;
                case 1: tracks("Subtitle kedua (tampil di atas)", "sub", "secondary-sid"); break;
                case 2: a.pickSubtitle(); break;
                case 3: delay("Delay subtitle", "sub-delay", this::subtitle); break;
                case 4: {
                    String[] names = {"Normal", "Sub 23.976 fps untuk video 25 fps", "Sub 25 fps untuk video 23.976 fps"};
                    String[] values = {"1", "0.95904", "1.04271"};
                    choose("Sesuaikan framerate", names, -1, k -> mpv().set("sub-speed", values[k]));
                    break;
                }
                case 5: {
                    String[] names = {"Kecil", "Normal", "Besar", "Sangat besar"};
                    String[] values = {"0.75", "1", "1.35", "1.7"};
                    choose("Ukuran", names, -1, k -> mpv().set("sub-scale", values[k]));
                    break;
                }
                case 6: {
                    String[] names = {"Paling bawah", "Agak naik", "Tengah bawah", "Tengah"};
                    String[] values = {"100", "90", "75", "50"};
                    choose("Posisi", names, -1, k -> mpv().set("sub-pos", values[k]));
                    break;
                }
                case 7: style(); break;
                case 8:
                    mpv().set("sub-ass-override", override ? "scale" : "force");
                    subtitle();
                    break;
                case 9: {
                    int checked = 0;
                    for (int k = 0; k < Subtitles.ENCODINGS.length; k++) {
                        if (Subtitles.ENCODINGS[k].equals(a.encoding)) checked = k;
                    }
                    choose("Encoding file subtitle", Subtitles.ENCODINGS, checked, k -> {
                        a.encoding = Subtitles.ENCODINGS[k];
                        a.controls.message("Muat ulang file subtitle untuk menerapkan");
                    });
                    break;
                }
                default: a.pickFont(); break;
            }
        }, "Trek subtitle", "Subtitle kedua", "Muat file subtitle...",
                "Delay: " + ms(mpv().number("sub-delay")), "Framerate (23.976 / 25)", "Ukuran",
                "Posisi", "Warna dan latar", "Abaikan style ASS: " + yes(override),
                "Encoding: " + a.encoding, "Pakai font sendiri...");
    }

    private void style() {
        list("Warna dan latar", i -> {
            if (i == 0) mpv().set("sub-color", "#FFFFFFFF");
            else if (i == 1) mpv().set("sub-color", "#FFFFFF00");
            else if (i == 2) {
                mpv().set("sub-border-style", "outline-and-shadow");
                mpv().set("sub-outline-size", "3");
                mpv().set("sub-shadow-offset", "0");
            } else if (i == 3) {
                mpv().set("sub-border-style", "outline-and-shadow");
                mpv().set("sub-outline-size", "1.5");
                mpv().set("sub-shadow-offset", "3");
            } else {
                mpv().set("sub-border-style", "background-box");
                mpv().set("sub-back-color", "#A0000000");
                mpv().set("sub-shadow-offset", "4");
            }
        }, "Teks putih", "Teks kuning", "Garis tepi", "Bayangan", "Kotak latar");
    }

    // ---- video ----

    void video() {
        boolean software = mpv().get("hwdec").equals("no");
        list("Video", i -> {
            switch (i) {
                case 0:
                    choose("Interpolasi", MainActivity.MODE_NAMES, a.mode, a::setMode);
                    break;
                case 1: {
                    int[] fps = {60, 90, 120};
                    choose("Target fps", new String[]{"60", "90", "120"},
                            a.targetFps == 60 ? 0 : a.targetFps == 90 ? 1 : 2,
                            k -> a.setTargetFps(fps[k]));
                    break;
                }
                case 2:
                    choose("Resolusi proses", new String[]{"720p (ringan)", "1080p"},
                            a.maxSide == 1280 ? 0 : 1, k -> a.setMaxSide(k == 0 ? 1280 : 1920));
                    break;
                case 3:
                    mpv().set("hwdec", software ? Mpv.HWDEC_AUTO : "no");
                    a.controls.message(software ? "Decoder hardware" : "Decoder software");
                    break;
                case 4:
                    choose("Rasio aspek", PlayerView.ASPECTS, a.view.aspect(), a.view::setAspect);
                    break;
                case 5: a.view.setRotationDegrees((a.view.rotationDegrees() + 90) % 360); break;
                case 6: a.view.setMirror(!a.view.mirrored()); break;
                case 7: a.view.resetZoom(); break;
                case 8: a.toggleCutout(); break;
                default: a.screenshot(); break;
            }
        }, "Interpolasi: " + MainActivity.MODE_NAMES[a.mode],
                "Target: " + a.targetFps + " fps",
                "Resolusi proses: " + (a.maxSide == 1280 ? "720p" : "1080p"),
                "Decoder: " + (software ? "software" : "hardware (otomatis)"),
                "Rasio aspek: " + PlayerView.ASPECTS[a.view.aspect()],
                "Putar gambar 90 derajat",
                "Cermin: " + yes(a.view.mirrored()),
                "Reset zoom",
                "Area poni/kamera: " + (a.fillCutout() ? "dipakai" : "dihindari"),
                "Screenshot");
    }

    // ---- pemutaran ----

    void playback() {
        String loopA = mpv().get("ab-loop-a"), loopB = mpv().get("ab-loop-b");
        String ab = loopA.equals("no") ? "set titik A" : loopB.equals("no") ? "set titik B" : "hapus";
        boolean loop = mpv().get("loop-file").equals("inf");
        list("Pemutaran", i -> {
            switch (i) {
                case 0: {
                    String[] names = {"0.25x", "0.5x", "0.75x", "1x", "1.25x", "1.5x", "2x", "3x", "4x"};
                    choose("Kecepatan", names, -1,
                            k -> mpv().set("speed", names[k].substring(0, names[k].length() - 1)));
                    break;
                }
                case 1:
                    mpv().command("ab-loop");
                    a.controls.message("A-B repeat: " + ab);
                    break;
                case 2: chapters(); break;
                case 3: mpv().command("frame-step"); break;
                case 4: mpv().command("frame-back-step"); break;
                case 5:
                    a.exactSeek = !a.exactSeek;
                    a.settings.edit().putBoolean("exact", a.exactSeek).apply();
                    playback();
                    break;
                default: mpv().set("loop-file", loop ? "no" : "inf"); break;
            }
        }, "Kecepatan: " + mpv().number("speed") + "x", "A-B repeat: " + ab, "Daftar bab",
                "Maju 1 frame", "Mundur 1 frame",
                "Cara lompat: " + (a.exactSeek ? "akurat" : "cepat (keyframe)"),
                "Ulangi file: " + yes(loop));
    }

    private void chapters() {
        List<String[]> chapters = mpv().chapters();
        if (chapters.isEmpty()) {
            a.controls.message("Video ini tidak punya bab");
            return;
        }
        String[] names = new String[chapters.size()];
        for (int i = 0; i < names.length; i++) {
            String[] c = chapters.get(i);
            names[i] = Controls.time(Double.parseDouble(c[1])) + "  " + c[0];
        }
        list("Bab", i -> mpv().set("chapter", String.valueOf(i)), names);
    }

    // ---- lain-lain ----

    void info() {
        list("Info", i -> {
            if (i == 0) a.toggleStats();
            else {
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, a.statsText() + "\n\n" + mpv().logText());
                a.startActivity(Intent.createChooser(share, "Bagikan log"));
            }
        }, "Tampilkan / sembunyikan statistik", "Bagikan log untuk laporan bug");
    }

    void openUrl() {
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(48, 16, 48, 0);
        EditText url = field(form, "http(s):// atau rtsp://");
        EditText agent = field(form, "User-Agent (opsional)");
        EditText referer = field(form, "Referer (opsional)");
        EditText headers = field(form, "Header lain, satu per baris (opsional)");
        headers.setSingleLine(false);
        new AlertDialog.Builder(a).setTitle("Buka URL").setView(form)
                .setPositiveButton("Putar", (d, w) -> {
                    String address = url.getText().toString().trim();
                    if (address.isEmpty()) return;
                    a.open(Uri.parse(address), agent.getText().toString().trim(),
                            referer.getText().toString().trim(), headers.getText().toString());
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private EditText field(LinearLayout form, String hint) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(e);
        return e;
    }
}

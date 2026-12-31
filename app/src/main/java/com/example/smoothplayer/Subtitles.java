package com.example.smoothplayer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Menyalin file subtitle / font pilihan pengguna, dan mengubah teks ke UTF-8. */
final class Subtitles {
    static final String[] ENCODINGS = {"Otomatis", "UTF-8", "Shift_JIS", "windows-1256",
            "windows-1255", "windows-1251", "windows-1252", "GB18030", "Big5", "EUC-KR"};

    static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {
            // bukan content URI
        }
        String last = uri.getLastPathSegment();
        return last == null ? uri.toString() : last;
    }

    static byte[] read(Context context, Uri uri, int limit) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
                if (out.size() > limit) throw new IllegalStateException("file terlalu besar");
            }
            return out.toByteArray();
        }
    }

    /** Mengembalikan daftar path yang perlu diberikan ke perintah sub-add. */
    static List<String> prepare(Context context, List<Uri> uris, String encoding) throws Exception {
        File dir = new File(context.getCacheDir(), "subs");
        dir.mkdirs();
        List<String> paths = new ArrayList<>();
        boolean hasIdx = false;
        for (Uri uri : uris) {
            String name = displayName(context, uri).replace('/', '_');
            String lower = name.toLowerCase(Locale.ROOT);
            byte[] data = read(context, uri, 200 * 1024 * 1024);
            boolean text = lower.endsWith(".srt") || lower.endsWith(".ass") || lower.endsWith(".ssa")
                    || lower.endsWith(".vtt") || lower.endsWith(".smi") || lower.endsWith(".ttml");
            if (text) data = toUtf8(data, encoding);
            File file = new File(dir, name);
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(data);
            }
            hasIdx |= lower.endsWith(".idx");
            paths.add(file.getAbsolutePath());
        }
        if (hasIdx) paths.removeIf(p -> p.toLowerCase(Locale.ROOT).endsWith(".sub"));
        return paths;
    }

    private static String decode(byte[] data, int offset, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, offset, data.length - offset))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    static byte[] toUtf8(byte[] data, String encoding) {
        String text = null;
        if (data.length >= 2 && ((data[0] == (byte) 0xFF && data[1] == (byte) 0xFE)
                || (data[0] == (byte) 0xFE && data[1] == (byte) 0xFF))) {
            text = new String(data, StandardCharsets.UTF_16);
        } else if (!ENCODINGS[0].equals(encoding)) {
            text = new String(data, Charset.forName(encoding));
        } else if (decode(data, 0, StandardCharsets.UTF_8) != null) {
            return data;
        } else {
            String japanese = decode(data, 0, Charset.forName("Shift_JIS"));
            if (japanese != null && japanese.codePoints().filter(c -> c >= 0x3041 && c <= 0x30FF).count() > 10) {
                text = japanese;
            } else {
                String language = Locale.getDefault().getLanguage();
                String guess = "windows-1252";
                int high = 0, letters = 1;
                for (byte b : data) {
                    int v = b & 0xFF;
                    if (v >= 0xC0) high++;
                    if (v >= 0xC0 || Character.isLetter((char) v)) letters++;
                }
                if (high * 2 > letters) {
                    guess = "ru".equals(language) || "uk".equals(language) ? "windows-1251"
                            : "zh".equals(language) ? "GB18030"
                            : "ko".equals(language) ? "EUC-KR" : "windows-1256";
                }
                text = new String(data, Charset.forName(guess));
            }
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** Nama keluarga font dari tabel "name" pada file TTF/OTF. */
    static String fontFamily(File file) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            f.seek(4);
            int tables = f.readUnsignedShort();
            f.seek(12);
            for (int i = 0; i < tables; i++) {
                byte[] tag = new byte[4];
                f.readFully(tag);
                f.readInt();
                long offset = f.readInt() & 0xFFFFFFFFL;
                f.readInt();
                if (!"name".equals(new String(tag, StandardCharsets.US_ASCII))) continue;
                f.seek(offset + 2);
                int count = f.readUnsignedShort();
                long strings = offset + f.readUnsignedShort();
                for (int j = 0; j < count; j++) {
                    f.seek(offset + 6 + j * 12L);
                    int platform = f.readUnsignedShort();
                    f.readInt();
                    int id = f.readUnsignedShort();
                    int length = f.readUnsignedShort();
                    int at = f.readUnsignedShort();
                    if (id != 1 || (platform != 3 && platform != 0)) continue;
                    byte[] value = new byte[length];
                    f.seek(strings + at);
                    f.readFully(value);
                    return new String(value, StandardCharsets.UTF_16BE);
                }
            }
        } catch (Exception ignored) {
            // bukan font yang dikenali
        }
        return null;
    }

    private Subtitles() {}
}

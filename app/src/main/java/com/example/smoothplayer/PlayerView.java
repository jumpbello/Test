package com.example.smoothplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.view.Choreographer;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Menerima frame dari mpv lalu menggambarnya lewat engine pada tiap vsync. */
final class PlayerView extends GLSurfaceView
        implements GLSurfaceView.Renderer, Choreographer.FrameCallback {

    interface Listener {
        void onVideoSurface(Surface surface);
        void onProcessingSize(int width, int height);
        void onEngineError();
        void onStats(int sourceFps, int displayFps);
    }

    static final String[] ASPECTS = {"Pas (Fit)", "Penuh (Crop)", "Regangkan", "Ukuran asli",
            "16:9", "4:3", "21:9", "20:9"};
    private static final float[] FORCED = {0, 0, 0, 0, 16f / 9, 4f / 3, 21f / 9, 20f / 9};

    private final Listener listener;
    private final AtomicBoolean frameAvailable = new AtomicBoolean();
    private final float[] matrix = new float[16];
    private final FloatBuffer corners = (FloatBuffer) ByteBuffer.allocateDirect(32)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
            .put(new float[]{0, 0, 1, 0, 0, 1, 1, 1}).position(0);

    private volatile long arrivalNs;
    private volatile long vsyncNs;
    private volatile int videoWidth, videoHeight;
    private volatile int maxSide = 1280;
    private volatile int mode = 1;          // 0 asli, 1 halus, 2 bandingkan
    private volatile int targetFps = 60;
    private volatile boolean rebuild;
    private volatile int aspect;
    private volatile int rotation;
    private volatile boolean mirror;
    private volatile float zoom = 1, panX, panY;
    private volatile Consumer<Bitmap> screenshot;

    private SurfaceTexture surfaceTexture;
    private int oesTexture;
    private long engine;
    private int fallback;                 // program sederhana kalau engine tidak bisa jalan
    private int bufferW = 1280, bufferH = 720;
    private int screenW, screenH;
    private int sourceFrames, drawnFrames;
    private long statsStart, lastDrawVsync;
    private boolean running;
    private boolean hasFrame;

    PlayerView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setEGLContextClientVersion(3);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    void setVideoSize(int w, int h) {
        if (w == videoWidth && h == videoHeight) return;
        videoWidth = w;
        videoHeight = h;
        rebuild = true;
    }

    void setMaxSide(int side) {
        maxSide = side;
        rebuild = true;
    }

    void setMode(int value) { mode = value; }
    void setTargetFps(int fps) { targetFps = fps; }
    void setAspect(int value) { aspect = value; resetZoom(); }
    void setRotationDegrees(int degrees) { rotation = degrees; resetZoom(); }
    void setMirror(boolean value) { mirror = value; }
    int aspect() { return aspect; }
    int rotationDegrees() { return rotation; }
    boolean mirrored() { return mirror; }

    void zoomBy(float factor) {
        zoom = Math.max(1f, Math.min(5f, zoom * factor));
        if (zoom == 1f) { panX = 0; panY = 0; }
    }

    void panBy(float dx, float dy) {
        if (zoom <= 1f) return;
        panX += dx;
        panY += dy;
    }

    void resetZoom() {
        zoom = 1;
        panX = 0;
        panY = 0;
    }

    float zoom() { return zoom; }

    /** Ambil gambar frame pada resolusi proses (tanpa tombol-tombol UI). */
    void takeScreenshot(Consumer<Bitmap> result) { screenshot = result; }

    void start() {
        if (running) return;
        running = true;
        onResume();
        Choreographer.getInstance().postFrameCallback(this);
    }

    void stop() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        onPause();
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        vsyncNs = frameTimeNanos;
        requestRender();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        // Context baru: objek GL lama sudah hilang, jangan dihapus lagi.
        engine = 0;
        rebuild = true;
        hasFrame = false;
        fallback = 0;
        if (surfaceTexture != null) surfaceTexture.release();
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        oesTexture = id[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        surfaceTexture = new SurfaceTexture(oesTexture);
        surfaceTexture.setDefaultBufferSize(bufferW, bufferH);
        surfaceTexture.setOnFrameAvailableListener(st -> {
            arrivalNs = System.nanoTime();
            frameAvailable.set(true);
        });
        Surface surface = new Surface(surfaceTexture);
        final int w = bufferW, h = bufferH;
        post(() -> {
            listener.onVideoSurface(surface);
            listener.onProcessingSize(w, h);
        });
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        screenW = width;
        screenH = height;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        boolean repush = false;
        if (rebuild && videoWidth > 0 && videoHeight > 0) {
            rebuild = false;
            if (engine != 0) Native.destroy(engine);
            float scale = Math.min(1f, (float) maxSide / Math.max(videoWidth, videoHeight));
            bufferW = Math.max(64, Math.round(videoWidth * scale) & ~1);
            bufferH = Math.max(64, Math.round(videoHeight * scale) & ~1);
            surfaceTexture.setDefaultBufferSize(bufferW, bufferH);
            final int w = bufferW, h = bufferH;
            post(() -> listener.onProcessingSize(w, h));
            engine = Native.create(bufferW, bufferH);
            if (engine == 0) post(listener::onEngineError);
            repush = hasFrame;   // supaya gambar tidak hilang saat video dijeda
        }

        boolean fresh = frameAvailable.getAndSet(false);
        if (fresh) {
            surfaceTexture.updateTexImage();
            surfaceTexture.getTransformMatrix(matrix);
            hasFrame = true;
            sourceFrames++;
        }
        if ((fresh || repush) && engine != 0) {
            Native.pushFrame(engine, oesTexture,
                    matrix[0], matrix[1], matrix[4], matrix[5], matrix[12], matrix[13],
                    surfaceTexture.getTimestamp(), arrivalNs, mode != 0);
        }

        if (!hasFrame) {
            GLES20.glClearColor(0, 0, 0, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            return;
        }

        // Kalau layar lebih cepat dari target (mis. layar 120Hz, target 60), tahan waktunya.
        long now = vsyncNs;
        long minGap = 1_000_000_000L / targetFps - 2_000_000L;
        if (now - lastDrawVsync >= minGap) {
            lastDrawVsync = now;
            drawnFrames++;
        }

        Consumer<Bitmap> shot = screenshot;
        if (shot != null && engine != 0) {
            screenshot = null;
            capture(shot);
        }
        draw();

        if (now - statsStart >= 1_000_000_000L) {
            final int src = sourceFrames, out = drawnFrames;
            sourceFrames = 0;
            drawnFrames = 0;
            statsStart = now;
            post(() -> listener.onStats(src, out));
        }
    }

    private void draw() {
        int rot = rotation;
        boolean swap = rot % 180 != 0;
        float vw = swap ? videoHeight : videoWidth;
        float vh = swap ? videoWidth : videoHeight;
        if (vw <= 0 || vh <= 0) return;
        float w, h;
        int a = aspect;
        if (a == 2) {                       // regangkan
            w = screenW;
            h = screenH;
        } else if (a == 3) {                // piksel asli
            w = vw;
            h = vh;
        } else {
            float ratio = FORCED[a] > 0 ? FORCED[a] : vw / vh;
            boolean wider = (float) screenW / screenH > ratio;
            boolean matchHeight = a == 1 ? !wider : wider;
            h = matchHeight ? screenH : screenW / ratio;
            w = matchHeight ? screenH * ratio : screenW;
        }
        w *= zoom;
        h *= zoom;
        int x = Math.round((screenW - w) / 2 + panX);
        int y = Math.round((screenH - h) / 2 - panY);

        // uv = M * p: rotasi searah jarum jam lalu cermin
        float[] m;
        switch (rot) {
            case 90:  m = new float[]{0, 1, -1, 0, 1, 0}; break;
            case 180: m = new float[]{-1, 0, 0, -1, 1, 1}; break;
            case 270: m = new float[]{0, -1, 1, 0, 0, 1}; break;
            default:  m = new float[]{1, 0, 0, 1, 0, 0};
        }
        if (mirror) {                       // p.x -> 1 - p.x
            m[4] += m[0];
            m[5] += m[1];
            m[0] = -m[0];
            m[1] = -m[1];
        }
        GLES20.glViewport(0, 0, screenW, screenH);
        if (engine == 0) {
            drawPlain(x, y, Math.round(w), Math.round(h), m);
            return;
        }
        Native.render(engine, 0, lastDrawVsync, x, y, Math.round(w), Math.round(h),
                m[0], m[1], m[2], m[3], m[4], m[5], mode);
    }

    /** Tampilkan video apa adanya (GLES 2) supaya tidak layar hitam di GPU lama. */
    private void drawPlain(int x, int y, int w, int h, float[] m) {
        if (fallback == 0) {
            fallback = GLES20.glCreateProgram();
            attach(GLES20.GL_VERTEX_SHADER,
                    "attribute vec2 p; uniform mat4 tex; uniform vec3 ux; uniform vec3 uy; varying vec2 uv;"
                    + "void main(){ vec3 h = vec3(p, 1.0);"
                    + " uv = (tex * vec4(dot(ux, h), dot(uy, h), 0.0, 1.0)).xy;"
                    + " gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0); }");
            attach(GLES20.GL_FRAGMENT_SHADER,
                    "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float; uniform samplerExternalOES s; varying vec2 uv;"
                    + "void main(){ gl_FragColor = texture2D(s, uv); }");
            GLES20.glBindAttribLocation(fallback, 0, "p");
            GLES20.glLinkProgram(fallback);
        }
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glViewport(x, y, w, h);
        GLES20.glUseProgram(fallback);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(fallback, "tex"), 1, false, matrix, 0);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(fallback, "ux"), m[0], m[2], m[4]);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(fallback, "uy"), m[1], m[3], m[5]);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, corners);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(0);
    }

    private void attach(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        GLES20.glAttachShader(fallback, shader);
        GLES20.glDeleteShader(shader);
    }

    private void capture(Consumer<Bitmap> result) {
        int w = bufferW, h = bufferH;
        int[] tex = new int[1], fbo = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, fbo, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, tex[0], 0);
        Native.render(engine, fbo[0], lastDrawVsync, 0, 0, w, h, 1, 0, 0, 1, 0, 0,
                mode == 0 ? 0 : 1);
        ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glDeleteFramebuffers(1, fbo, 0);
        GLES20.glDeleteTextures(1, tex, 0);

        Bitmap raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        raw.copyPixelsFromBuffer(pixels);
        Matrix flip = new Matrix();
        flip.preScale(1, -1);               // baris OpenGL terbalik
        Bitmap image = Bitmap.createBitmap(raw, 0, 0, w, h, flip, false);
        post(() -> result.accept(image));
    }
}

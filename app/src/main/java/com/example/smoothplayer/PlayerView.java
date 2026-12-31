package com.example.smoothplayer;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.view.Choreographer;
import android.view.Surface;

import java.util.concurrent.atomic.AtomicBoolean;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Menerima frame dari MediaPlayer lalu menggambarnya lewat engine pada tiap vsync. */
final class PlayerView extends GLSurfaceView
        implements GLSurfaceView.Renderer, Choreographer.FrameCallback {

    interface Listener {
        void onVideoSurface(Surface surface);
        void onEngineError();
        void onStats(int sourceFps, int displayFps);
    }

    private final Listener listener;
    private final AtomicBoolean frameAvailable = new AtomicBoolean();
    private final float[] matrix = new float[16];

    private volatile long arrivalNs;
    private volatile long vsyncNs;
    private volatile int videoWidth, videoHeight;
    private volatile int maxSide = 1280;
    private volatile int mode = 1;          // 0 asli, 1 halus, 2 bandingkan
    private volatile int targetFps = 60;
    private volatile boolean rebuild;

    private SurfaceTexture surfaceTexture;
    private int oesTexture;
    private long engine;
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

    void start() {
        onResume();
        if (!running) {
            running = true;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    void stop() {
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
        surfaceTexture.setOnFrameAvailableListener(st -> {
            arrivalNs = System.nanoTime();
            frameAvailable.set(true);
        });
        Surface surface = new Surface(surfaceTexture);
        post(() -> listener.onVideoSurface(surface));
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
            int w = Math.round(videoWidth * scale) & ~1;
            int h = Math.round(videoHeight * scale) & ~1;
            engine = Native.create(w, h);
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
        if (fresh || repush) {
            if (engine != 0) {
                Native.pushFrame(engine, oesTexture,
                        matrix[0], matrix[1], matrix[4], matrix[5], matrix[12], matrix[13],
                        surfaceTexture.getTimestamp(), arrivalNs, mode != 0);
            }
        }

        if (engine == 0) {
            GLES20.glClearColor(0, 0, 0, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            return;
        }

        // Kalau layar lebih cepat dari target (mis. layar 120Hz, target 60), lewati vsync.
        long now = vsyncNs;
        long minGap = 1_000_000_000L / targetFps - 2_000_000L;
        boolean due = now - lastDrawVsync >= minGap;
        if (due) {
            lastDrawVsync = now;
            drawnFrames++;
        }
        // GLSurfaceView selalu menukar buffer, jadi tetap harus digambar ulang.
        Native.render(engine, lastDrawVsync, screenW, screenH, mode);

        if (now - statsStart >= 1_000_000_000L) {
            final int src = sourceFrames, out = drawnFrames;
            sourceFrames = 0;
            drawnFrames = 0;
            statsStart = now;
            post(() -> listener.onStats(src, out));
        }
    }
}

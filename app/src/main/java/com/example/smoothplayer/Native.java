package com.example.smoothplayer;

/** Fungsi-fungsi engine Rust (rust/src/jni.rs). Panggil hanya dari thread OpenGL. */
final class Native {
    static { System.loadLibrary("smoothcore"); }

    static native long create(int width, int height);
    static native void destroy(long handle);
    static native void pushFrame(long handle, int oesTexture,
                                 float a, float b, float c, float d, float tx, float ty,
                                 long ptsNs, long arrivalNs, boolean estimate);
    static native void render(long handle, int framebuffer, long vsyncNs,
                              int x, int y, int width, int height,
                              float a, float b, float c, float d, float tx, float ty, int mode);

    private Native() {}
}

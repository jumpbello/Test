package com.example.smoothplayer;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Gestur layar: ketuk, ketuk ganda, tahan, geser, dan cubit. */
final class Gestures implements View.OnTouchListener {

    interface Actions {
        boolean locked();
        void tap();
        void doubleTap(int zone);          // -1 kiri, 0 tengah, 1 kanan
        void holdFast(boolean active);
        void brightness(float delta);      // fraksi tinggi layar
        void volume(float delta);
        void seekDrag(float delta);        // fraksi lebar layar, kumulatif
        void seekCommit();
        void zoom(float factor);
        void pan(float dx, float dy);
        boolean zoomed();
    }

    private enum Drag { NONE, SEEK, BRIGHTNESS, VOLUME, PAN }

    private final Actions actions;
    private final GestureDetector taps;
    private final ScaleGestureDetector scale;
    private final float deadZone;
    private Drag drag = Drag.NONE;
    private boolean holding, multiTouch, edge;
    private float seekTotal, lastFocusX, lastFocusY;
    private View view;

    Gestures(Context context, Actions actions) {
        this.actions = actions;
        deadZone = 28 * context.getResources().getDisplayMetrics().density;
        taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                actions.tap();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (actions.locked()) return true;
                float x = e.getX() / view.getWidth();
                actions.doubleTap(x < 0.35f ? -1 : x > 0.65f ? 1 : 0);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (actions.locked() || multiTouch) return;
                holding = true;
                actions.holdFast(true);
            }

            @Override
            public boolean onScroll(MotionEvent start, MotionEvent now, float dx, float dy) {
                if (start == null || actions.locked() || multiTouch || holding || edge) return true;
                if (drag == Drag.NONE) {
                    if (actions.zoomed()) drag = Drag.PAN;
                    else if (Math.abs(dx) > Math.abs(dy)) drag = Drag.SEEK;
                    else drag = start.getX() < view.getWidth() / 2f ? Drag.BRIGHTNESS : Drag.VOLUME;
                }
                switch (drag) {
                    case SEEK:
                        seekTotal -= dx / view.getWidth();
                        actions.seekDrag(seekTotal);
                        break;
                    case BRIGHTNESS: actions.brightness(dy / view.getHeight()); break;
                    case VOLUME: actions.volume(dy / view.getHeight()); break;
                    case PAN: actions.pan(-dx, -dy); break;
                    default: break;
                }
                return true;
            }
        });
        scale = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (actions.locked()) return true;
                actions.zoom(d.getScaleFactor());
                actions.pan(d.getFocusX() - lastFocusX, d.getFocusY() - lastFocusY);
                lastFocusX = d.getFocusX();
                lastFocusY = d.getFocusY();
                return true;
            }

            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                lastFocusX = d.getFocusX();
                lastFocusY = d.getFocusY();
                return true;
            }
        });
        scale.setQuickScaleEnabled(false);
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        view = v;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            drag = Drag.NONE;
            seekTotal = 0;
            multiTouch = false;
            // tepi kiri/kanan dibiarkan untuk gestur "kembali" Android
            edge = event.getX() < deadZone || event.getX() > v.getWidth() - deadZone;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multiTouch = true;
        }
        scale.onTouchEvent(event);
        taps.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (holding) {
                holding = false;
                actions.holdFast(false);
            }
            if (drag == Drag.SEEK && action == MotionEvent.ACTION_UP) actions.seekCommit();
            drag = Drag.NONE;
        }
        return true;
    }
}

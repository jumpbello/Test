package com.example.smoothplayer;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Semua tombol dan teks di atas video. */
final class Controls {
    final TextView title, position, duration, stats;
    final SeekBar seek;
    final Button play, smooth;
    private final MainActivity activity;
    private final FrameLayout panel;
    private final View dim;
    private final TextView indicator;
    private final Button unlock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int unlockTaps;

    private final Runnable hidePanel;
    private final Runnable hideIndicator;
    private final Runnable hideUnlock;

    Controls(MainActivity activity, FrameLayout root) {
        this.activity = activity;

        dim = new View(activity);
        dim.setBackgroundColor(Color.BLACK);
        dim.setAlpha(0);
        root.addView(dim);

        stats = label("");
        stats.setTextSize(11);
        stats.setPadding(dp(16), dp(64), dp(16), 0);
        stats.setVisibility(View.GONE);
        root.addView(stats, params(-2, -2, Gravity.TOP | Gravity.START));

        panel = new FrameLayout(activity);
        root.addView(panel);

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        top.setBackgroundColor(0x80000000);
        title = label("SmoothPlayer");
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        button(top, "Buka", v -> activity.pickVideo());
        button(top, "URL", v -> activity.menus().openUrl());
        button(top, "Kunci", v -> activity.setLocked(true));
        panel.addView(top, params(-1, -2, Gravity.TOP));

        LinearLayout center = new LinearLayout(activity);
        button(center, "-10", v -> activity.seekBy(-10));
        play = button(center, "Putar", v -> activity.togglePlay());
        button(center, "+10", v -> activity.seekBy(10));
        panel.addView(center, params(-2, -2, Gravity.CENTER));

        LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0x80000000);
        bottom.setPadding(dp(8), dp(4), dp(8), dp(8));
        LinearLayout time = new LinearLayout(activity);
        time.setGravity(Gravity.CENTER_VERTICAL);
        position = label("00:00");
        duration = label("00:00");
        seek = new SeekBar(activity);
        time.addView(position);
        time.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        time.addView(duration);
        bottom.addView(time);
        LinearLayout row = new LinearLayout(activity);
        smooth = button(row, "Halus", v -> activity.cycleMode());
        button(row, "Audio", v -> activity.menus().audio());
        button(row, "Subtitle", v -> activity.menus().subtitle());
        button(row, "Video", v -> activity.menus().video());
        button(row, "Putaran", v -> activity.menus().playback());
        button(row, "Info", v -> activity.menus().info());
        button(row, "PiP", v -> activity.enterPip());
        button(row, "Rotasi", v -> activity.toggleOrientation());
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.addView(row);
        bottom.addView(scroll);
        panel.addView(bottom, params(-1, -2, Gravity.BOTTOM));

        indicator = label("");
        indicator.setTextSize(18);
        indicator.setPadding(dp(16), dp(10), dp(16), dp(10));
        indicator.setBackground(rounded(0xB0000000));
        indicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams at = params(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        at.topMargin = dp(80);
        root.addView(indicator, at);

        unlock = new Button(activity);
        style(unlock);
        unlock.setVisibility(View.GONE);
        unlock.setOnClickListener(v -> {
            if (++unlockTaps >= 2) activity.setLocked(false);
            else unlock.setText("Ketuk sekali lagi untuk membuka");
        });
        root.addView(unlock, params(-2, -2, Gravity.CENTER));

        hidePanel = () -> panel.setVisibility(View.GONE);
        hideIndicator = () -> indicator.setVisibility(View.GONE);
        hideUnlock = () -> unlock.setVisibility(View.GONE);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams params(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }

    private static GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(24);
        return shape;
    }

    private TextView label(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setShadowLayer(4, 0, 0, Color.BLACK);
        view.setPadding(dp(6), 0, dp(6), 0);
        return view;
    }

    private void style(Button b) {
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackground(rounded(0x90303030));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(14), 0, dp(14), 0);
    }

    private Button button(LinearLayout row, String text, View.OnClickListener action) {
        Button b = new Button(activity);
        style(b);
        b.setText(text);
        b.setOnClickListener(v -> {
            action.onClick(v);
            keepVisible();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(4), dp(2), dp(4), dp(2));
        row.addView(b, p);
        return b;
    }

    void keepVisible() {
        handler.removeCallbacks(hidePanel);
        if (activity.playing()) handler.postDelayed(hidePanel, 5000);
    }

    void show() {
        panel.setVisibility(View.VISIBLE);
        keepVisible();
    }

    void hide() {
        handler.removeCallbacks(hidePanel);
        panel.setVisibility(View.GONE);
    }

    void toggle() {
        if (panel.getVisibility() == View.VISIBLE) hide();
        else show();
    }

    void message(String text) {
        indicator.setText(text);
        indicator.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideIndicator);
        handler.postDelayed(hideIndicator, 900);
    }

    void dim(float alpha) { dim.setAlpha(alpha); }

    void showUnlock() {
        unlockTaps = 0;
        unlock.setText("Terkunci. Ketuk 2x untuk membuka");
        unlock.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideUnlock);
        handler.postDelayed(hideUnlock, 3000);
    }

    void hideAll() {
        hide();
        unlock.setVisibility(View.GONE);
        indicator.setVisibility(View.GONE);
    }

    static String time(double seconds) {
        long s = Math.max(0, (long) seconds);
        return s >= 3600
                ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }
}

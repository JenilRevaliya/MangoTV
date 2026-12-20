package com.gathin.tvhome.rooster;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Single unified, zero-animation, zero-jitter alert card rendered over HDMI and MangoTV.
 * Appears instantaneously, stays rock-steady for exactly 10 seconds, and disappears cleanly.
 */
public class RoosterHdmiHudOverlay {
    private static final String TAG = "RoosterHud";
    private static final long STAY_MS = 10_000L;

    private final Context context;
    private final WindowManager windowManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private LinearLayout cardView;
    private TextView timeText;
    private TextView gameRow;
    private TextView metaRow;
    private boolean attached = false;
    private Runnable hideTask;
    private long alertSeq = 0L;

    public RoosterHdmiHudOverlay(Context context) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
    }

    public boolean canDrawOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(context);
        }
        return true;
    }

    public void showTimerAlert(String timeLabel, String stationLabel, String playerName, long durationMs) {
        showTimerAlert(timeLabel, stationLabel, playerName, "", durationMs);
    }

    public void showTimerAlert(
            String timeLabel,
            String stationLabel,
            String playerName,
            String gameTitle,
            long durationMs
    ) {
        if (!canDrawOverlay() || windowManager == null) {
            Log.w(TAG, "Cannot draw overlay: canDrawOverlay=" + canDrawOverlay());
            return;
        }
        mainHandler.post(() -> {
            final long mySeq = ++alertSeq;
            if (hideTask != null) {
                mainHandler.removeCallbacks(hideTask);
                hideTask = null;
            }
            ensureAttached();
            if (!attached || cardView == null || timeText == null || gameRow == null || metaRow == null) return;

            String t = (timeLabel == null || timeLabel.trim().isEmpty()) ? "⏱  5 min left" : timeLabel.trim();
            timeText.setText(t);

            if (gameTitle != null && !gameTitle.trim().isEmpty()) {
                gameRow.setText("🎮  " + gameTitle.trim());
                gameRow.setVisibility(View.VISIBLE);
            } else {
                gameRow.setVisibility(View.GONE);
            }

            StringBuilder meta = new StringBuilder();
            if (stationLabel != null && !stationLabel.trim().isEmpty()) {
                meta.append("📺  ").append(stationLabel.trim());
            }
            if (playerName != null && !playerName.trim().isEmpty()) {
                if (meta.length() > 0) meta.append("   ·   ");
                meta.append("👤  ").append(playerName.trim());
            }
            if (meta.length() > 0) {
                metaRow.setText(meta.toString());
                metaRow.setVisibility(View.VISIBLE);
            } else {
                metaRow.setVisibility(View.GONE);
            }

            cardView.setVisibility(View.VISIBLE);

            long stayMs = Math.max(STAY_MS, Math.min(durationMs, 15_000L));
            Log.i(TAG, "Alert shown seq=" + mySeq + " stayMs=" + stayMs + " title=" + t);

            hideTask = () -> {
                if (mySeq != alertSeq) return;
                detachImmediate();
                Log.i(TAG, "Alert dismissed seq=" + mySeq);
            };
            mainHandler.postDelayed(hideTask, stayMs);
        });
    }

    public void hide() {
        mainHandler.post(() -> {
            alertSeq++;
            if (hideTask != null) {
                mainHandler.removeCallbacks(hideTask);
                hideTask = null;
            }
            detachImmediate();
        });
    }

    private void detachImmediate() {
        if (attached && cardView != null && windowManager != null) {
            try {
                windowManager.removeViewImmediate(cardView);
            } catch (Exception ignored) {}
            attached = false;
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;
    }

    private int overlayFlags() {
        return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
    }

    private void ensureAttached() {
        if (attached || windowManager == null) return;
        try {
            if (cardView == null) {
                cardView = new LinearLayout(context);
                cardView.setOrientation(LinearLayout.VERTICAL);
                cardView.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                cardView.setPadding(dp(24), dp(14), dp(26), dp(14));

                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(18));
                bg.setColor(Color.parseColor("#E6111216"));
                bg.setStroke(dp(2), Color.parseColor("#F36B32"));
                cardView.setBackground(bg);

                timeText = new TextView(context);
                timeText.setTextColor(Color.WHITE);
                timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
                timeText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                timeText.setSingleLine(true);
                cardView.addView(timeText);

                gameRow = new TextView(context);
                gameRow.setTextColor(Color.parseColor("#FDBA74"));
                gameRow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                gameRow.setTypeface(Typeface.DEFAULT_BOLD);
                gameRow.setSingleLine(true);
                gameRow.setPadding(0, dp(4), 0, 0);
                cardView.addView(gameRow);

                metaRow = new TextView(context);
                metaRow.setTextColor(Color.parseColor("#E4E4E7"));
                metaRow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                metaRow.setTypeface(Typeface.DEFAULT_BOLD);
                metaRow.setSingleLine(true);
                metaRow.setPadding(0, dp(4), 0, 0);
                cardView.addView(metaRow);
            }

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    overlayFlags(),
                    PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = dp(24);
            lp.y = dp(24);
            windowManager.addView(cardView, lp);
            attached = true;
        } catch (Exception e) {
            Log.w(TAG, "Unable to attach unified HUD card: " + e.getMessage());
            attached = false;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()
        ));
    }
}

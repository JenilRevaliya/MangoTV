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
import android.view.animation.AccelerateInterpolator;
import android.view.animation.Animation;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.TranslateAnimation;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Single unified, zero-jitter alert overlay rendered over both HDMI and MangoTV.
 *
 * Root cause fix for TCL Android 11 (C06) HWC flicker/vanish:
 *  - Avoids View.LAYER_TYPE_HARDWARE + FLAG_HARDWARE_ACCELERATED on TYPE_APPLICATION_OVERLAY
 *    which TCL's HDMI compositor drops during GPU texture swaps.
 *  - Uses a fixed-size transparent FrameLayout container so WindowManager never relayouts.
 *  - Uses classic TranslateAnimation (fillAfter=true) for silky 60fps slide-in / 10s hold / slide-out.
 */
public class RoosterHdmiHudOverlay {
    private static final String TAG = "RoosterHud";
    private static final int CONTAINER_WIDTH_DP = 440;
    private static final int CONTAINER_HEIGHT_DP = 104;
    private static final long STAY_MS = 10_000L;

    private final Context context;
    private final WindowManager windowManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private FrameLayout containerView;
    private LinearLayout cardView;
    private TextView timeText;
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
            if (!attached || cardView == null || timeText == null || metaRow == null) return;

            String t = (timeLabel == null || timeLabel.trim().isEmpty()) ? "⏱  5 min left" : timeLabel.trim();
            timeText.setText(t);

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

            cardView.clearAnimation();
            cardView.setVisibility(View.VISIBLE);

            TranslateAnimation slideIn = new TranslateAnimation(
                    Animation.RELATIVE_TO_PARENT, 1.0f,
                    Animation.RELATIVE_TO_PARENT, 0.0f,
                    Animation.RELATIVE_TO_SELF, 0.0f,
                    Animation.RELATIVE_TO_SELF, 0.0f
            );
            slideIn.setDuration(360L);
            slideIn.setInterpolator(new DecelerateInterpolator(2.0f));
            slideIn.setFillAfter(true);
            cardView.startAnimation(slideIn);

            long stayMs = Math.max(STAY_MS, Math.min(durationMs, 15_000L));
            Log.i(TAG, "Alert shown seq=" + mySeq + " stayMs=" + stayMs + " title=" + t);

            hideTask = () -> {
                if (mySeq != alertSeq) return;
                slideOutAndHide(mySeq);
            };
            mainHandler.postDelayed(hideTask, stayMs);
        });
    }

    private void slideOutAndHide(long mySeq) {
        if (!attached || cardView == null) return;
        TranslateAnimation slideOut = new TranslateAnimation(
                Animation.RELATIVE_TO_PARENT, 0.0f,
                Animation.RELATIVE_TO_PARENT, 1.0f,
                Animation.RELATIVE_TO_SELF, 0.0f,
                Animation.RELATIVE_TO_SELF, 0.0f
        );
        slideOut.setDuration(280L);
        slideOut.setInterpolator(new AccelerateInterpolator(1.8f));
        slideOut.setFillAfter(true);
        slideOut.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {}

            @Override
            public void onAnimationEnd(Animation animation) {
                if (mySeq != alertSeq) return;
                detachImmediate();
                Log.i(TAG, "Alert dismissed seq=" + mySeq);
            }

            @Override
            public void onAnimationRepeat(Animation animation) {}
        });
        cardView.startAnimation(slideOut);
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
        if (cardView != null) {
            cardView.clearAnimation();
        }
        if (attached && containerView != null && windowManager != null) {
            try {
                windowManager.removeViewImmediate(containerView);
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
            if (containerView == null) {
                containerView = new FrameLayout(context);
                containerView.setClipChildren(true);
                containerView.setClipToPadding(true);
                containerView.setPadding(dp(8), dp(8), dp(24), dp(8));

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

                metaRow = new TextView(context);
                metaRow.setTextColor(Color.parseColor("#E4E4E7"));
                metaRow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                metaRow.setTypeface(Typeface.DEFAULT_BOLD);
                metaRow.setSingleLine(true);
                metaRow.setPadding(0, dp(4), 0, 0);
                cardView.addView(metaRow);

                FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.END | Gravity.TOP
                );
                containerView.addView(cardView, cardLp);
            }

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    dp(CONTAINER_WIDTH_DP),
                    dp(CONTAINER_HEIGHT_DP),
                    overlayType(),
                    overlayFlags(),
                    PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = 0;
            lp.y = dp(20);
            windowManager.addView(containerView, lp);
            attached = true;
        } catch (Exception e) {
            Log.w(TAG, "Unable to attach unified HUD container: " + e.getMessage());
            attached = false;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()
        ));
    }
}

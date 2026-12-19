package com.gathin.tvhome.rooster;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public class RoosterOverlayController {
    private final Activity activity;
    private final ViewGroup root;
    private final SessionStateManager stateManager;
    private final TvStatusReporter reporter;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout overlayRoot;
    private FrameLayout toastRoot;
    private AudioFocusRequest activeAudioFocusRequest;
    private AudioTrack silentAudioTrack;
    private Thread silentAudioThread;
    private volatile boolean silentAudioRunning = false;

    private Runnable identifyCountdownTick;
    private Runnable blinkTick;
    private Runnable activeTimerTick;
    private Runnable toastCountdownTick;
    private ValueAnimator gradientBorderAnimator;

    public RoosterOverlayController(
            Activity activity,
            ViewGroup root,
            SessionStateManager stateManager,
            TvStatusReporter reporter
    ) {
        this.activity = activity;
        this.root = root;
        this.stateManager = stateManager;
        this.reporter = reporter;
    }

    public boolean isLocked() {
        SessionState st = stateManager.getSnapshot().state;
        return st == SessionState.EXPIRED_LOCK
                || (st == SessionState.OWNER_INTERACTION
                    && stateManager.getSnapshot().previousState == SessionState.EXPIRED_LOCK);
    }

    /**
     * Strictly debug-build visual preview helper (no-op in release builds where FLAG_DEBUGGABLE == 0).
     * Never mutates persisted session state or unlocks a real locked session.
     */
    public boolean renderDebugPreview(String screenType, String stationLabel, String gameTitle) {
        boolean isDebuggable = (activity.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!isDebuggable || screenType == null) return false;
        long now = System.currentTimeMillis();
        String label = (stationLabel == null || stationLabel.trim().isEmpty()) ? "PS5 Zone TV1" : stationLabel.trim();
        String game = (gameTitle == null || gameTitle.trim().isEmpty()) ? "EA SPORTS FC 25" : gameTitle.trim();
        if ("SHOW_EXPIRY".equalsIgnoreCase(screenType)) {
            SessionState.Snapshot preview = new SessionState.Snapshot(
                    SessionState.EXPIRED_LOCK, SessionState.ACTIVE,
                    "preview-station", label, "preview-session", game,
                    1L, 1L, now - 1000L, "debug-preview-expiry",
                    "Play Rooster", "Ahmedabad", "", 0L, now
            );
            render(preview);
            return true;
        }
        if ("IDENTIFY".equalsIgnoreCase(screenType)) {
            SessionState.Snapshot preview = new SessionState.Snapshot(
                    SessionState.OWNER_INTERACTION, SessionState.READY,
                    "preview-station", label, "preview-session", game,
                    1L, 1L, now + 10_000L, "debug-preview-identify",
                    "Play Rooster", "Ahmedabad", "TV IDENTIFIED · " + label, 10_000L, now
            );
            render(preview);
            return true;
        }
        return false;
    }

    public boolean handleKeyEvent(KeyEvent event) {
        SessionState st = stateManager.getSnapshot().state;
        if (st != SessionState.EXPIRED_LOCK && st != SessionState.OWNER_INTERACTION) {
            return false;
        }
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return false;
        }
        return true;
    }

    public void render(SessionState.Snapshot snapshot) {
        stopTimers();
        ensureOverlayRoot();

        switch (snapshot.state) {
            case READY:
                releaseSilentPriorityAudio();
                overlayRoot.removeAllViews();
                overlayRoot.setVisibility(View.GONE);
                reporter.publish(snapshot, "LAUNCHER_READY");
                break;

            case ACTIVE:
                releaseSilentPriorityAudio();
                renderActiveHud(snapshot);
                reporter.publish(snapshot, "ACTIVE_SESSION_HUD");
                break;

            case EXPIRED_LOCK:
                acquireSilentPriorityAudio();
                renderExpiredLock(snapshot);
                reporter.publish(snapshot, "EXPIRY_LOCK_FULLSCREEN");
                break;

            case OWNER_INTERACTION:
                renderIdentifyScreen(snapshot);
                reporter.publish(snapshot, "OWNER_IDENTIFY_SCREEN");
                break;

            case RECOVERING:
            case UNAVAILABLE:
                renderExpiredLock(snapshot);
                reporter.publish(snapshot, snapshot.state.name());
                break;
        }
    }

    /**
     * Shows an attractive top-right live countdown notification overlay for 10 seconds
     * (10:00, 5:00, 1:00 remaining, or Test Notification) without interrupting gameplay.
     */
    public void showCountdownNotification(long minutesRemaining, String stationLabel, String gameTitle) {
        ensureToastRoot();
        if (toastCountdownTick != null) {
            handler.removeCallbacks(toastCountdownTick);
            toastCountdownTick = null;
        }
        toastRoot.removeAllViews();
        toastRoot.setVisibility(View.VISIBLE);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(14), dp(20), dp(14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.argb(235, 18, 16, 15));
        cardBg.setStroke(dp(2), Color.parseColor("#F36B32"));
        cardBg.setCornerRadius(dp(16));
        card.setBackground(cardBg);

        TextView brand = new TextView(activity);
        brand.setText("PLAY ROOSTER · " + (stationLabel == null || stationLabel.isEmpty() ? "STATION" : stationLabel.toUpperCase()));
        brand.setTextColor(Color.parseColor("#F36B32"));
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.12f);
        card.addView(brand);

        TextView timerText = new TextView(activity);
        timerText.setTextColor(Color.WHITE);
        timerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        timerText.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(timerText);

        TextView gameText = new TextView(activity);
        String gameLabel = (gameTitle == null || gameTitle.isEmpty()) ? "Active Console Session" : gameTitle;
        gameText.setText(gameLabel + " · Time remaining");
        gameText.setTextColor(Color.parseColor("#D6D3D1"));
        gameText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        card.addView(gameText);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END
        );
        lp.topMargin = dp(24);
        lp.rightMargin = dp(28);
        toastRoot.addView(card, lp);

        final long initialSeconds = Math.max(10L, minutesRemaining * 60L);
        final long shownAtMs = System.currentTimeMillis();
        toastCountdownTick = new Runnable() {
            @Override
            public void run() {
                long elapsedSec = (System.currentTimeMillis() - shownAtMs) / 1000L;
                if (elapsedSec >= 10L) {
                    toastRoot.removeAllViews();
                    toastRoot.setVisibility(View.GONE);
                    toastCountdownTick = null;
                    return;
                }
                long remSec = Math.max(0L, initialSeconds - elapsedSec);
                long m = remSec / 60L;
                long s = remSec % 60L;
                timerText.setText(String.format("%02d:%02d LEFT", m, s));
                handler.postDelayed(this, 1000L);
            }
        };
        handler.post(toastCountdownTick);
    }

    private void ensureOverlayRoot() {
        if (overlayRoot != null) return;
        overlayRoot = new FrameLayout(activity);
        overlayRoot.setElevation(999f);
        overlayRoot.setClickable(true);
        overlayRoot.setFocusable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        root.addView(overlayRoot, lp);
    }

    private void ensureToastRoot() {
        if (toastRoot != null) return;
        toastRoot = new FrameLayout(activity);
        toastRoot.setElevation(1050f);
        toastRoot.setClickable(false);
        toastRoot.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        root.addView(toastRoot, lp);
    }

    private void renderExpiredLock(SessionState.Snapshot snap) {
        overlayRoot.removeAllViews();
        overlayRoot.setVisibility(View.VISIBLE);
        overlayRoot.setBackgroundColor(Color.parseColor("#0B0A09"));
        overlayRoot.setClickable(true);
        overlayRoot.setFocusable(true);
        overlayRoot.setFocusableInTouchMode(true);
        overlayRoot.requestFocus();

        // Moving Play Rooster gradient border around the full screen
        MovingGradientBorderView borderView = new MovingGradientBorderView(activity, dp(10));
        overlayRoot.addView(borderView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        gradientBorderAnimator = ValueAnimator.ofFloat(0f, 360f);
        gradientBorderAnimator.setDuration(3600L);
        gradientBorderAnimator.setRepeatCount(ValueAnimator.INFINITE);
        gradientBorderAnimator.setInterpolator(new LinearInterpolator());
        gradientBorderAnimator.addUpdateListener(anim -> borderView.setAngle((float) anim.getAnimatedValue()));
        gradientBorderAnimator.start();

        // Top-left: ONLY website
        TextView brand = new TextView(activity);
        brand.setText("WWW.PLAYROOSTER.IN");
        brand.setTextColor(Color.parseColor("#F36B32"));
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.16f);
        FrameLayout.LayoutParams brandLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START
        );
        brandLp.topMargin = dp(34);
        brandLp.leftMargin = dp(42);
        overlayRoot.addView(brand, brandLp);

        // Top-right: Cafe Name + District below it
        LinearLayout cafeCorner = new LinearLayout(activity);
        cafeCorner.setOrientation(LinearLayout.VERTICAL);
        cafeCorner.setGravity(Gravity.END);
        TextView cafeTitle = new TextView(activity);
        cafeTitle.setText(snap.cafeName.isEmpty() ? "Play Rooster" : snap.cafeName);
        cafeTitle.setTextColor(Color.WHITE);
        cafeTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        cafeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        cafeTitle.setGravity(Gravity.END);
        cafeCorner.addView(cafeTitle);
        if (!snap.district.isEmpty()) {
            TextView distText = new TextView(activity);
            distText.setText(snap.district);
            distText.setTextColor(Color.parseColor("#A8A29E"));
            distText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            distText.setGravity(Gravity.END);
            cafeCorner.addView(distText);
        }
        FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END
        );
        cornerLp.topMargin = dp(32);
        cornerLp.rightMargin = dp(42);
        overlayRoot.addView(cafeCorner, cornerLp);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(56), dp(48), dp(56), dp(48));

        // Lock SVG/Vector Icon
        LockIconView lockIcon = new LockIconView(activity);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        box.addView(lockIcon, iconLp);

        // Station pill (never show raw model codes)
        if (!snap.stationLabel.isEmpty() && !"Station".equalsIgnoreCase(snap.stationLabel)) {
            TextView stationPill = new TextView(activity);
            stationPill.setText(snap.stationLabel);
            stationPill.setTextColor(Color.WHITE);
            stationPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            stationPill.setTypeface(Typeface.DEFAULT_BOLD);
            stationPill.setPadding(dp(22), dp(8), dp(22), dp(8));
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(Color.parseColor("#1C1917"));
            pillBg.setStroke(dp(1), Color.parseColor("#3F3A36"));
            pillBg.setCornerRadius(dp(999));
            stationPill.setBackground(pillBg);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(18);
            box.addView(stationPill, stLp);
        }

        // Only show PS5 + Game Name when an active/ended game exists
        if (!snap.gameTitle.isEmpty()) {
            LinearLayout gameRow = new LinearLayout(activity);
            gameRow.setOrientation(LinearLayout.HORIZONTAL);
            gameRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams gRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            gRowLp.topMargin = dp(16);

            TextView ps5Badge = new TextView(activity);
            ps5Badge.setText("PS5");
            ps5Badge.setTextColor(Color.WHITE);
            ps5Badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            ps5Badge.setTypeface(Typeface.DEFAULT_BOLD);
            ps5Badge.setLetterSpacing(0.12f);
            ps5Badge.setPadding(dp(14), dp(6), dp(14), dp(6));
            GradientDrawable ps5Bg = new GradientDrawable();
            ps5Bg.setColor(Color.parseColor("#00439C"));
            ps5Bg.setCornerRadius(dp(999));
            ps5Badge.setBackground(ps5Bg);
            gameRow.addView(ps5Badge);

            TextView gameName = new TextView(activity);
            gameName.setText(snap.gameTitle);
            gameName.setTextColor(Color.parseColor("#FDBA74"));
            gameName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            gameName.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            gLp.leftMargin = dp(12);
            gameRow.addView(gameName, gLp);
            box.addView(gameRow, gRowLp);
        }

        TextView title = new TextView(activity);
        title.setText("SESSION TIME UP");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleLp.topMargin = dp(20);
        box.addView(title, titleLp);

        TextView subtitle = new TextView(activity);
        subtitle.setText("Please contact the admin at the front desk.");
        subtitle.setTextColor(Color.parseColor("#D6D3D1"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        subLp.topMargin = dp(14);
        box.addView(subtitle, subLp);

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        overlayRoot.addView(box, boxLp);
    }

    private void renderIdentifyScreen(SessionState.Snapshot snap) {
        overlayRoot.removeAllViews();
        overlayRoot.setVisibility(View.VISIBLE);
        overlayRoot.setBackgroundColor(Color.BLACK);
        overlayRoot.setClickable(true);
        overlayRoot.setFocusable(true);
        overlayRoot.requestFocus();

        // Border-hugging decreasing progress line around all 4 edges
        BorderProgressView borderProgress = new BorderProgressView(activity, dp(14), Color.parseColor("#22C55E"));
        overlayRoot.addView(borderProgress, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(56), dp(48), dp(56), dp(48));

        SmileyIconView smiley = new SmileyIconView(activity);
        LinearLayout.LayoutParams smileLp = new LinearLayout.LayoutParams(dp(84), dp(84));
        box.addView(smiley, smileLp);

        TextView header = new TextView(activity);
        header.setText("I am here!");
        header.setTextColor(Color.parseColor("#4ADE80"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 54);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        hLp.topMargin = dp(18);
        box.addView(header, hLp);

        String label = snap.identifyMessage.isEmpty() ? snap.stationLabel : snap.identifyMessage;
        if (!label.isEmpty() && !"Station".equalsIgnoreCase(label)) {
            TextView station = new TextView(activity);
            station.setText(label);
            station.setTextColor(Color.parseColor("#BBF7D0"));
            station.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            station.setTypeface(Typeface.DEFAULT_BOLD);
            station.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(10);
            box.addView(station, stLp);
        }

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        overlayRoot.addView(box, boxLp);

        // Blinking Black & Green background
        final boolean[] greenBg = {false};
        blinkTick = new Runnable() {
            @Override
            public void run() {
                greenBg[0] = !greenBg[0];
                overlayRoot.setBackgroundColor(greenBg[0] ? Color.parseColor("#052E16") : Color.BLACK);
                handler.postDelayed(this, 420L);
            }
        };
        handler.post(blinkTick);

        final long totalMs = snap.identifyDurationMs;
        final long startMs = System.currentTimeMillis();
        identifyCountdownTick = new Runnable() {
            @Override
            public void run() {
                long elapsed = System.currentTimeMillis() - startMs;
                long rem = Math.max(0L, totalMs - elapsed);
                float fraction = (float) rem / (float) Math.max(1L, totalMs);
                borderProgress.setProgress(fraction);
                if (rem <= 0L) {
                    SessionState.Snapshot restored = stateManager.restoreAfterIdentify();
                    render(restored);
                } else {
                    handler.postDelayed(this, 33L);
                }
            }
        };
        handler.post(identifyCountdownTick);
    }

    private void renderActiveHud(SessionState.Snapshot snap) {
        overlayRoot.removeAllViews();
        if (snap.expiresAtEpochMs <= 0L) {
            overlayRoot.setVisibility(View.GONE);
            return;
        }
        overlayRoot.setVisibility(View.VISIBLE);
        overlayRoot.setBackgroundColor(Color.TRANSPARENT);
        overlayRoot.setClickable(false);
        overlayRoot.setFocusable(false);

        TextView pill = new TextView(activity);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(215, 24, 24, 27));
        bg.setStroke(dp(1), Color.parseColor("#F36B32"));
        bg.setCornerRadius(dp(999));
        pill.setBackground(bg);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END
        );
        lp.topMargin = dp(20);
        lp.rightMargin = dp(24);
        overlayRoot.addView(pill, lp);

        activeTimerTick = new Runnable() {
            @Override
            public void run() {
                long remMs = Math.max(0L, snap.expiresAtEpochMs - System.currentTimeMillis());
                long totalSec = remMs / 1000L;
                long mins = totalSec / 60L;
                long secs = totalSec % 60L;
                pill.setText(String.format("%s · %02d:%02d", snap.stationLabel, mins, secs));
                handler.postDelayed(this, 1000L);
            }
        };
        handler.post(activeTimerTick);
    }

    /**
     * Occupies exclusive audio focus AND streams silent PCM ("nothingness") so console/background
     * audio is silenced without muting the TV's volume level.
     */
    private void acquireSilentPriorityAudio() {
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeAudioFocusRequest == null) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                activeAudioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .setAudioAttributes(attrs)
                        .build();
                am.requestAudioFocus(activeAudioFocusRequest);
            }
            if (!silentAudioRunning) {
                int sampleRate = 16000;
                int minBuf = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                );
                if (minBuf > 0) {
                    AudioAttributes trackAttrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    AudioFormat format = new AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build();
                    silentAudioTrack = new AudioTrack(
                            trackAttrs,
                            format,
                            minBuf,
                            AudioTrack.MODE_STREAM,
                            AudioManager.AUDIO_SESSION_ID_GENERATE
                    );
                    silentAudioRunning = true;
                    silentAudioTrack.play();
                    final byte[] zeroPcm = new byte[minBuf];
                    silentAudioThread = new Thread(() -> {
                        while (silentAudioRunning && silentAudioTrack != null) {
                            try {
                                silentAudioTrack.write(zeroPcm, 0, zeroPcm.length);
                            } catch (Throwable ignored) {
                                break;
                            }
                        }
                    }, "RoosterSilentAudio");
                    silentAudioThread.start();
                }
            }
        } catch (Exception ignored) {}
    }

    private void releaseSilentPriorityAudio() {
        silentAudioRunning = false;
        if (silentAudioThread != null) {
            silentAudioThread.interrupt();
            silentAudioThread = null;
        }
        if (silentAudioTrack != null) {
            try {
                silentAudioTrack.stop();
                silentAudioTrack.release();
            } catch (Exception ignored) {}
            silentAudioTrack = null;
        }
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeAudioFocusRequest != null) {
                am.abandonAudioFocusRequest(activeAudioFocusRequest);
                activeAudioFocusRequest = null;
            }
        } catch (Exception ignored) {}
    }

    public void stopTimers() {
        if (identifyCountdownTick != null) {
            handler.removeCallbacks(identifyCountdownTick);
            identifyCountdownTick = null;
        }
        if (blinkTick != null) {
            handler.removeCallbacks(blinkTick);
            blinkTick = null;
        }
        if (activeTimerTick != null) {
            handler.removeCallbacks(activeTimerTick);
            activeTimerTick = null;
        }
        if (gradientBorderAnimator != null) {
            gradientBorderAnimator.cancel();
            gradientBorderAnimator = null;
        }
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static final class MovingGradientBorderView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int strokePx;
        private float angle = 0f;
        private LinearGradient shader;
        private final Matrix matrix = new Matrix();

        MovingGradientBorderView(Context context, int strokePx) {
            super(context);
            this.strokePx = strokePx;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);
        }

        void setAngle(float deg) {
            this.angle = deg;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            shader = new LinearGradient(
                    0, 0, w, h,
                    new int[]{
                            Color.parseColor("#F36B32"),
                            Color.parseColor("#F59E0B"),
                            Color.parseColor("#EF4444"),
                            Color.parseColor("#F36B32")
                    },
                    null,
                    Shader.TileMode.CLAMP
            );
            paint.setShader(shader);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (shader != null) {
                matrix.setRotate(angle, getWidth() / 2f, getHeight() / 2f);
                shader.setLocalMatrix(matrix);
            }
            float half = strokePx / 2f;
            canvas.drawRect(half, half, getWidth() - half, getHeight() - half, paint);
        }
    }

    private static final class BorderProgressView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int strokePx;
        private float progress = 1f;

        BorderProgressView(Context context, int strokePx, int color) {
            super(context);
            this.strokePx = strokePx;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
        }

        void setProgress(float fraction) {
            this.progress = Math.max(0f, Math.min(1f, fraction));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float perimeter = 2f * (w + h);
            float rem = perimeter * progress;
            float s = strokePx;

            // Top edge (left -> right)
            if (rem > 0) {
                float seg = Math.min(w, rem);
                canvas.drawRect(0, 0, seg, s, paint);
                rem -= seg;
            }
            // Right edge (top -> bottom)
            if (rem > 0) {
                float seg = Math.min(h, rem);
                canvas.drawRect(w - s, 0, w, seg, paint);
                rem -= seg;
            }
            // Bottom edge (right -> left)
            if (rem > 0) {
                float seg = Math.min(w, rem);
                canvas.drawRect(w - seg, h - s, w, h, paint);
                rem -= seg;
            }
            // Left edge (bottom -> top)
            if (rem > 0) {
                float seg = Math.min(h, rem);
                canvas.drawRect(0, h - seg, s, h, paint);
            }
        }
    }

    private static final class LockIconView extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

        LockIconView(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(7f);
            stroke.setColor(Color.parseColor("#F36B32"));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.parseColor("#F36B32"));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            RectF shackle = new RectF(w * 0.28f, h * 0.10f, w * 0.72f, h * 0.56f);
            canvas.drawArc(shackle, 180f, 180f, false, stroke);
            RectF body = new RectF(w * 0.18f, h * 0.40f, w * 0.82f, h * 0.88f);
            canvas.drawRoundRect(body, w * 0.12f, w * 0.12f, fill);
            Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
            hole.setColor(Color.parseColor("#0B0A09"));
            canvas.drawCircle(w * 0.50f, h * 0.62f, w * 0.07f, hole);
        }
    }

    private static final class SmileyIconView extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

        SmileyIconView(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(8f);
            stroke.setColor(Color.parseColor("#4ADE80"));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.parseColor("#4ADE80"));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) * 0.44f;
            canvas.drawCircle(w / 2f, h / 2f, r, stroke);
            canvas.drawCircle(w * 0.36f, h * 0.40f, r * 0.12f, fill);
            canvas.drawCircle(w * 0.64f, h * 0.40f, r * 0.12f, fill);
            RectF smile = new RectF(w * 0.30f, h * 0.36f, w * 0.70f, h * 0.74f);
            canvas.drawArc(smile, 20f, 140f, false, stroke);
        }
    }
}

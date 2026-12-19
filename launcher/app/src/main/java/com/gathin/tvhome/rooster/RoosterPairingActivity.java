package com.gathin.tvhome.rooster;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.Map;
import org.json.JSONObject;

/**
 * Clean, minimal, D-pad-friendly Play Rooster TV Pairing & Status App.
 *
 * Unpaired mode: checks internet, shows editable backend URL (TLS-enforced),
 *                displays a scannable ZXing QR code, polls once every 3s.
 * Paired mode:   displays Cafe Logo/Initials, Cafe Name, Address, live Cloud status,
 *                Check Status (ping/pong), HDMI PoC, and Logout (always available).
 */
public class RoosterPairingActivity extends Activity {
    private static final int MAX_LOGO_BYTES = 512 * 1024;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SecureDeviceStore secureStore;

    private LinearLayout rootContainer;
    private LinearLayout unpairedPanel;
    private LinearLayout pairedPanel;

    // Unpaired UI
    private View unpairedStatusDot;
    private TextView unpairedStatusText;
    private TextView apiUrlText;
    private ImageView qrImageView;
    private TextView pairingTokenHint;
    private Button btnRetryPair;
    private Button btnCheckStatus;

    // Paired UI
    private ImageView cafeLogoView;
    private TextView cafeInitialsView;
    private TextView cafeNameText;
    private TextView cafeAddressText;
    private View pairedStatusDot;
    private TextView pairedStatusText;

    private volatile boolean polling = false;
    private volatile boolean destroyed = false;
    private Runnable statusLoop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        secureStore = new SecureDeviceStore(this);
        buildUi();
        renderMode();

        statusLoop = new Runnable() {
            @Override
            public void run() {
                if (destroyed) return;
                if (secureStore.isPaired()) {
                    refreshPairedStatus();
                }
                mainHandler.postDelayed(this, 1_500L);
            }
        };
        mainHandler.post(statusLoop);
    }

    private void buildUi() {
        rootContainer = new LinearLayout(this);
        rootContainer.setOrientation(LinearLayout.VERTICAL);
        rootContainer.setGravity(Gravity.CENTER);
        rootContainer.setBackgroundColor(Color.parseColor("#0B0C0F"));
        rootContainer.setPadding(dp(40), dp(28), dp(40), dp(28));

        TextView brand = new TextView(this);
        brand.setText("PLAY ROOSTER");
        brand.setTextColor(Color.parseColor("#F36B32"));
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.14f);
        brand.setGravity(Gravity.CENTER);
        rootContainer.addView(brand);

        unpairedPanel = buildUnpairedPanel();
        pairedPanel = buildPairedPanel();

        rootContainer.addView(unpairedPanel);
        rootContainer.addView(pairedPanel);

        setContentView(rootContainer);
    }

    private LinearLayout buildUnpairedPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, dp(16), 0, 0);

        LinearLayout unpairedStatusRow = new LinearLayout(this);
        unpairedStatusRow.setOrientation(LinearLayout.HORIZONTAL);
        unpairedStatusRow.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable uPill = new GradientDrawable();
        uPill.setColor(Color.parseColor("#18181B"));
        uPill.setStroke(dp(1), Color.parseColor("#27272A"));
        uPill.setCornerRadius(dp(999));
        unpairedStatusRow.setBackground(uPill);
        unpairedStatusRow.setPadding(dp(14), dp(6), dp(16), dp(6));

        unpairedStatusDot = new View(this);
        LinearLayout.LayoutParams uDotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        uDotLp.setMargins(0, 0, dp(8), 0);
        unpairedStatusRow.addView(unpairedStatusDot, uDotLp);

        unpairedStatusText = new TextView(this);
        unpairedStatusText.setTextColor(Color.WHITE);
        unpairedStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        unpairedStatusText.setTypeface(Typeface.DEFAULT_BOLD);
        unpairedStatusRow.addView(unpairedStatusText);
        box.addView(unpairedStatusRow);

        // QR Frame (crisp white padding for instant camera scan)
        LinearLayout qrWrap = new LinearLayout(this);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setColor(Color.WHITE);
        qrBg.setCornerRadius(dp(16));
        qrWrap.setBackground(qrBg);
        qrWrap.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams qrWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        qrWrapLp.setMargins(0, dp(18), 0, dp(14));
        qrWrap.setLayoutParams(qrWrapLp);

        qrImageView = new ImageView(this);
        qrImageView.setLayoutParams(new LinearLayout.LayoutParams(dp(220), dp(220)));
        qrWrap.addView(qrImageView);
        box.addView(qrWrap);

        pairingTokenHint = new TextView(this);
        pairingTokenHint.setTextColor(Color.parseColor("#A1A1AA"));
        pairingTokenHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pairingTokenHint.setTypeface(Typeface.MONOSPACE);
        pairingTokenHint.setGravity(Gravity.CENTER);
        box.addView(pairingTokenHint);

        // Backend URL row
        apiUrlText = new TextView(this);
        apiUrlText.setTextColor(Color.parseColor("#71717A"));
        apiUrlText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        apiUrlText.setGravity(Gravity.CENTER);
        apiUrlText.setPadding(0, dp(10), 0, dp(14));
        box.addView(apiUrlText);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        btnRetryPair = makeButton("Retry", "#F36B32");
        btnRetryPair.setOnClickListener(v -> initiateCloudPairing());
        actions.addView(btnRetryPair);

        Button btnEditUrl = makeButton("Edit URL", "#27272A");
        btnEditUrl.setOnClickListener(v -> showEditUrlDialog());
        actions.addView(btnEditUrl);

        Button btnBack = makeButton("Back", "#27272A");
        btnBack.setOnClickListener(v -> finish());
        actions.addView(btnBack);

        box.addView(actions);
        return box;
    }

    private LinearLayout buildPairedPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, dp(24), 0, 0);

        // Circular Cafe Logo / Initials
        LinearLayout avatarWrap = new LinearLayout(this);
        avatarWrap.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(92), dp(92));
        avatarLp.setMargins(0, 0, 0, dp(16));
        avatarWrap.setLayoutParams(avatarLp);

        cafeLogoView = new ImageView(this);
        cafeLogoView.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(92)));
        cafeLogoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cafeLogoView.setVisibility(View.GONE);
        avatarWrap.addView(cafeLogoView);

        cafeInitialsView = new TextView(this);
        cafeInitialsView.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(92)));
        cafeInitialsView.setGravity(Gravity.CENTER);
        cafeInitialsView.setTextColor(Color.WHITE);
        cafeInitialsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        cafeInitialsView.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable initBg = new GradientDrawable();
        initBg.setShape(GradientDrawable.OVAL);
        initBg.setColor(Color.parseColor("#F36B32"));
        cafeInitialsView.setBackground(initBg);
        avatarWrap.addView(cafeInitialsView);

        box.addView(avatarWrap);

        cafeNameText = new TextView(this);
        cafeNameText.setTextColor(Color.WHITE);
        cafeNameText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        cafeNameText.setTypeface(Typeface.DEFAULT_BOLD);
        cafeNameText.setGravity(Gravity.CENTER);
        box.addView(cafeNameText);

        cafeAddressText = new TextView(this);
        cafeAddressText.setTextColor(Color.parseColor("#A1A1AA"));
        cafeAddressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cafeAddressText.setGravity(Gravity.CENTER);
        cafeAddressText.setPadding(0, dp(4), 0, dp(18));
        box.addView(cafeAddressText);

        // Minimal status dot + label
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable statusPill = new GradientDrawable();
        statusPill.setColor(Color.parseColor("#18181B"));
        statusPill.setStroke(dp(1), Color.parseColor("#27272A"));
        statusPill.setCornerRadius(dp(999));
        statusRow.setBackground(statusPill);
        statusRow.setPadding(dp(16), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams statusRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        statusRow.setLayoutParams(statusRowLp);

        pairedStatusDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.setMargins(0, 0, dp(10), 0);
        statusRow.addView(pairedStatusDot, dotLp);

        pairedStatusText = new TextView(this);
        pairedStatusText.setTextColor(Color.WHITE);
        pairedStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pairedStatusText.setTypeface(Typeface.DEFAULT_BOLD);
        statusRow.addView(pairedStatusText);
        box.addView(statusRow);

        // Action row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(0, dp(26), 0, 0);

        btnCheckStatus = makeButton("Check Status", "#F36B32");
        btnCheckStatus.setOnClickListener(v -> triggerCloudPing());
        actions.addView(btnCheckStatus);

        Button btnPoc = makeButton("HDMI Test", "#27272A");
        btnPoc.setOnClickListener(v -> startActivity(new Intent(this, RoosterHdmiPocActivity.class)));
        actions.addView(btnPoc);

        Button btnLogout = makeButton("Logout", "#991B1B");
        btnLogout.setOnClickListener(v -> confirmLogout());
        actions.addView(btnLogout);

        Button btnBack = makeButton("Back", "#27272A");
        btnBack.setOnClickListener(v -> finish());
        actions.addView(btnBack);

        box.addView(actions);
        return box;
    }

    private void renderMode() {
        boolean paired = secureStore.isPaired();
        unpairedPanel.setVisibility(paired ? View.GONE : View.VISIBLE);
        pairedPanel.setVisibility(paired ? View.VISIBLE : View.GONE);

        if (paired) {
            polling = false;
            String cafeName = secureStore.getCafeName();
            if (cafeName.isEmpty()) cafeName = secureStore.getStationLabel();
            if (cafeName.isEmpty()) cafeName = "Play Rooster Cafe";
            cafeNameText.setText(cafeName);
            String addr = secureStore.getCafeAddress();
            cafeAddressText.setText(addr.isEmpty() ? "Connected Station" : addr);
            cafeInitialsView.setText(initialsOf(cafeName));
            cafeLogoView.setVisibility(View.GONE);
            cafeInitialsView.setVisibility(View.VISIBLE);
            loadCafeLogoAsync(secureStore.getCafeLogoUrl());
            refreshPairedStatus();
            startCloudServiceSafe(null);
            if (btnCheckStatus != null) btnCheckStatus.post(btnCheckStatus::requestFocus);
        } else {
            apiUrlText.setText(secureStore.getApiBaseUrl());
            if (btnRetryPair != null) btnRetryPair.post(btnRetryPair::requestFocus);
            initiateCloudPairing();
        }
    }

    private void setUnpairedStatus(String dotHex, String label) {
        if (unpairedStatusDot != null) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Color.parseColor(dotHex));
            unpairedStatusDot.setBackground(d);
        }
        if (unpairedStatusText != null) {
            unpairedStatusText.setText(label);
        }
    }

    private void refreshPairedStatus() {
        String st = RoosterCloudService.connectionState;
        String dotColor;
        String label;
        if (!hasInternet()) {
            dotColor = "#EF4444";
            label = "No internet";
        } else if ("CONNECTED".equals(st)) {
            dotColor = "#22C55E";
            label = "Connected to Cloud";
        } else if ("FEATURE_DISABLED".equals(st)) {
            dotColor = "#EF4444";
            label = "Offline · Disabled by Admin";
        } else if ("CONNECTING".equals(st)) {
            dotColor = "#FACC15";
            label = "Connecting...";
        } else {
            dotColor = "#F97316";
            label = "Offline";
        }
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(Color.parseColor(dotColor));
        pairedStatusDot.setBackground(d);
        pairedStatusText.setText(label);
    }

    private void triggerCloudPing() {
        if (!hasInternet()) {
            refreshPairedStatus();
            Toast.makeText(this, "No internet", Toast.LENGTH_SHORT).show();
            return;
        }
        startCloudServiceSafe("SYNC_NOW");
        Toast.makeText(this, "Checking cloud status...", Toast.LENGTH_SHORT).show();
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("Logout TV?")
                .setMessage("Unpairs this TV from the cafe and shows a new QR code.")
                .setPositiveButton("Logout", (d, w) -> performLogout())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void performLogout() {
        polling = false;
        String baseUrl = secureStore.getApiBaseUrl();
        String accessToken = secureStore.getAccessToken();
        new Thread(() -> {
            if (accessToken != null && !accessToken.isEmpty()) {
                try {
                    RoosterCloudClient.postJson(baseUrl + "/device-agent/tv/unpair", new JSONObject(), accessToken);
                } catch (Exception ignored) {}
            }
            runOnUiThread(() -> {
                secureStore.clearPairing();
                startCloudServiceSafe("DISCONNECT_LOGOUT");
                Toast.makeText(this, "Logged out", Toast.LENGTH_SHORT).show();
                renderMode();
            });
        }).start();
    }

    private void showEditUrlDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(secureStore.getApiBaseUrl());
        input.setSingleLine(true);

        new AlertDialog.Builder(this)
                .setTitle("Cloud Backend URL")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String next = input.getText().toString().trim().replaceAll("/+$", "");
                    if (next.isEmpty()) return;
                    try {
                        RoosterCloudClient.assertSecureBaseUrl(next);
                        secureStore.setApiBaseUrl(next);
                        apiUrlText.setText(next);
                        initiateCloudPairing();
                    } catch (Exception e) {
                        Toast.makeText(this, "Use https:// URL", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void initiateCloudPairing() {
        polling = false;
        if (!hasInternet()) {
            setUnpairedStatus("#EF4444", "No internet");
            pairingTokenHint.setText("Check Wi-Fi and press Retry");
            qrImageView.setImageBitmap(null);
            return;
        }
        setUnpairedStatus("#FACC15", "Connecting to cloud...");
        pairingTokenHint.setText("");
        qrImageView.setImageBitmap(null);

        String baseUrl = secureStore.getApiBaseUrl();
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject()
                        .put("deviceName", Build.MANUFACTURER + " " + Build.MODEL)
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("model", Build.MODEL)
                        .put("androidVersion", Build.VERSION.RELEASE)
                        .put("appVersion", "2.4")
                        .put("hardwareFingerprint", computeHardwareFingerprint());
                JSONObject res = RoosterCloudClient.postJson(baseUrl + "/device-agent/pair/tv/start", body, null);
                String token = res.optString("pairingToken", "");
                String qrPayload = res.optString("qrPayload", token);
                Bitmap qr = generateQrBitmap(qrPayload, 520);

                runOnUiThread(() -> {
                    if (destroyed) return;
                    setUnpairedStatus("#22C55E", "Connected to Cloud · Scan QR");
                    qrImageView.setImageBitmap(qr);
                    pairingTokenHint.setText(token.length() > 14 ? token.substring(0, 14) + "…" : token);
                });
                if (!token.isEmpty()) {
                    pollPairing(baseUrl, token);
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    setUnpairedStatus("#F97316", hasInternet() ? "Offline" : "No internet");
                    pairingTokenHint.setText(e.getMessage() == null ? "Check backend URL" : e.getMessage());
                });
            }
        }).start();
    }

    private void pollPairing(String baseUrl, String pairingToken) {
        polling = true;
        new Thread(() -> {
            long deadline = System.currentTimeMillis() + 9 * 60_000L;
            while (polling && !destroyed && System.currentTimeMillis() < deadline) {
                try {
                    String encoded = URLEncoder.encode(pairingToken, "UTF-8");
                    JSONObject res = RoosterCloudClient.getJson(baseUrl + "/device-agent/pair/tv/status?pairingToken=" + encoded, null);
                    String status = res.optString("status", "");
                    if ("PAIRED".equalsIgnoreCase(status)) {
                        String deviceId = res.optString("tvDeviceId", "");
                        String refresh = res.optString("refreshToken", "");
                        String access = res.optString("accessToken", "");
                        long expMs = System.currentTimeMillis() + res.optLong("expiresInSeconds", 900L) * 1_000L;
                        secureStore.saveCredentials(
                                baseUrl,
                                deviceId,
                                refresh,
                                access,
                                expMs,
                                res.optString("tenantId", ""),
                                res.optString("branchId", ""),
                                res.optString("deviceName", "")
                        );
                        secureStore.saveCafeBranding(
                                res.optString("cafeName", res.optString("branchName", "")),
                                res.optString("cafeAddress", ""),
                                res.optString("cafeLogoUrl", ""),
                                res.optString("pairedByUserId", "")
                        );
                        polling = false;
                        runOnUiThread(() -> {
                            Toast.makeText(this, "TV Connected", Toast.LENGTH_SHORT).show();
                            renderMode();
                        });
                        return;
                    } else if ("EXPIRED".equalsIgnoreCase(status)) {
                        polling = false;
                        runOnUiThread(this::initiateCloudPairing);
                        return;
                    }
                } catch (Exception ignored) {}
                try {
                    Thread.sleep(3_000L);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        }).start();
    }

    private void loadCafeLogoAsync(String logoUrl) {
        if (logoUrl == null || logoUrl.isEmpty() || !logoUrl.startsWith("https://")) return;
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(logoUrl).openConnection();
                conn.setConnectTimeout(6_000);
                conn.setReadTimeout(6_000);
                if (conn.getResponseCode() >= 400) return;
                if (conn.getContentLength() > MAX_LOGO_BYTES) return;
                try (InputStream in = conn.getInputStream()) {
                    Bitmap raw = BitmapFactory.decodeStream(in);
                    if (raw == null) return;
                    Bitmap circle = toCircularBitmap(raw);
                    runOnUiThread(() -> {
                        if (destroyed) return;
                        cafeLogoView.setImageBitmap(circle);
                        cafeLogoView.setVisibility(View.VISIBLE);
                        cafeInitialsView.setVisibility(View.GONE);
                    });
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private Bitmap toCircularBitmap(Bitmap src) {
        int size = Math.min(src.getWidth(), src.getHeight());
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        int left = (src.getWidth() - size) / 2;
        int top = (src.getHeight() - size) / 2;
        canvas.drawBitmap(src, new Rect(left, top, left + size, top + size), new Rect(0, 0, size, size), paint);
        return out;
    }

    private Bitmap generateQrBitmap(String content, int sizePx) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 1);
        BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565);
        for (int x = 0; x < sizePx; x++) {
            for (int y = 0; y < sizePx; y++) {
                bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
            }
        }
        return bmp;
    }

    private boolean hasInternet() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        }
        return cm.getActiveNetworkInfo() != null && cm.getActiveNetworkInfo().isConnected();
    }

    private String computeHardwareFingerprint() {
        String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        String raw = (androidId == null ? "unknown" : androidId)
                + "|" + Build.MANUFACTURER
                + "|" + Build.MODEL
                + "|" + Build.BRAND
                + "|" + Build.DEVICE
                + "|" + Build.FINGERPRINT;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "tvfp-" + Integer.toHexString(raw.hashCode()) + "-android";
        }
    }

    private String initialsOf(String name) {
        if (name == null || name.trim().isEmpty()) return "PR";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase();
        }
        return name.trim().substring(0, Math.min(2, name.trim().length())).toUpperCase();
    }

    private void startCloudServiceSafe(String action) {
        try {
            Intent svc = new Intent(this, RoosterCloudService.class);
            if (action != null) svc.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) {}
    }

    private Button makeButton(String text, String hexColor) {
        Button b = new Button(this);
        b.setId(View.generateViewId());
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setFocusable(true);
        b.setFocusableInTouchMode(false);
        b.setClickable(true);

        int baseColor = Color.parseColor(hexColor);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(baseColor);
        normal.setCornerRadius(dp(10));
        normal.setStroke(dp(2), Color.TRANSPARENT);

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(baseColor);
        focused.setCornerRadius(dp(10));
        focused.setStroke(dp(3), Color.WHITE);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.parseColor("#EA580C"));
        pressed.setCornerRadius(dp(10));
        pressed.setStroke(dp(3), Color.WHITE);

        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        b.setBackground(states);

        b.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate()
                    .scaleX(hasFocus ? 1.08f : 1.0f)
                    .scaleY(hasFocus ? 1.08f : 1.0f)
                    .setDuration(110L)
                    .start();
            v.setElevation(hasFocus ? dp(6) : 0f);
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(dp(8), 0, dp(8), 0);
        b.setLayoutParams(lp);
        b.setPadding(dp(20), dp(11), dp(20), dp(11));
        return b;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        polling = false;
        if (statusLoop != null) mainHandler.removeCallbacks(statusLoop);
        super.onDestroy();
    }
}

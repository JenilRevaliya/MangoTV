package com.gathin.tvhome.rooster;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Secure, zero-secret helper for fetching authenticated TV session context,
 * downsampled HTTPS-only images (game covers & reward items), and generating
 * Google Review QR codes on-device using ZXing.
 */
public final class RoosterImageAndQrHelper {
    private static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024; // 2 MB hard cap
    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final LruCache<String, Bitmap> BITMAP_CACHE = new LruCache<String, Bitmap>(12 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return Math.max(1, bitmap.getByteCount() / 1024);
        }
    };

    private RoosterImageAndQrHelper() {}

    public static final class SessionContextData {
        public String platform = "PS5";
        public String tvLabel = "TV 01";
        public String cafeName = "Play Rooster";
        public String district = "";
        public String googleReviewUrl = "";
        public String reviewRewardType = "NONE";
        public String reviewRewardLabel = "";
        public String reviewRewardImageUrl = "";
        public String gameTitle = "";
        public String gameCoverUrl = "";
        public String customerName = "";
        public int playerCount = 1;
        public int additionalPlayersCount = 0;
        public String startTimeIso = "";
        public String endTimeIso = "";
        public boolean hasSession = false;
    }

    public interface ContextCallback {
        void onLoaded(SessionContextData data);
    }

    public interface BitmapCallback {
        void onLoaded(Bitmap bitmap);
        void onError();
    }

    public static boolean isSafeHttpsUrl(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.isEmpty() || t.length() > 1024) return false;
        return t.toLowerCase(Locale.US).startsWith("https://");
    }

    public static void fetchSessionContextAsync(Context context, ContextCallback callback) {
        if (context == null || callback == null) return;
        final Context appCtx = context.getApplicationContext();
        IO_POOL.execute(() -> {
            try {
                SecureDeviceStore store = new SecureDeviceStore(appCtx);
                String baseUrl = store.getApiBaseUrl();
                String token = store.getAccessToken();
                if (baseUrl == null || baseUrl.trim().isEmpty() || token == null || token.trim().isEmpty()) {
                    return;
                }
                String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
                JSONObject res = RoosterCloudClient.getJson(cleanBase + "/api/v1/device-agent/tv/session-context", token);
                SessionContextData data = new SessionContextData();
                data.platform = nonEmpty(res.optString("platform", ""), "PS5").toUpperCase(Locale.US);
                data.tvLabel = nonEmpty(res.optString("tvLabel", ""), store.getStationLabel());
                data.cafeName = nonEmpty(res.optString("cafeName", ""), "Play Rooster");
                data.district = res.optString("district", "");
                data.googleReviewUrl = safeOptHttps(res, "googleReviewUrl");
                data.reviewRewardType = nonEmpty(res.optString("reviewRewardType", "NONE"), "NONE").toUpperCase(Locale.US);
                data.reviewRewardLabel = res.optString("reviewRewardLabel", "");
                data.reviewRewardImageUrl = safeOptHttps(res, "reviewRewardImageUrl");

                JSONObject sessionObj = res.optJSONObject("activeSession");
                if (sessionObj == null) {
                    sessionObj = res.optJSONObject("lastSession");
                }
                if (sessionObj != null) {
                    data.hasSession = true;
                    data.gameTitle = sessionObj.optString("gameTitle", "");
                    data.gameCoverUrl = safeOptHttps(sessionObj, "gameCoverUrl");
                    data.customerName = sessionObj.optString("customerName", "");
                    data.playerCount = Math.max(1, sessionObj.optInt("playerCount", 1));
                    data.additionalPlayersCount = Math.max(0, sessionObj.optInt("additionalPlayersCount", data.playerCount - 1));
                    data.startTimeIso = sessionObj.optString("startTimeIso", "");
                    data.endTimeIso = sessionObj.optString("endTimeIso", "");
                    if (!sessionObj.optString("platform", "").isEmpty()) {
                        data.platform = sessionObj.optString("platform", data.platform).toUpperCase(Locale.US);
                    }
                    if (!sessionObj.optString("tvLabel", "").isEmpty()) {
                        data.tvLabel = sessionObj.optString("tvLabel", data.tvLabel);
                    }
                }
                MAIN.post(() -> callback.onLoaded(data));
            } catch (Exception ignored) {
                // Fail silently on lock screen; cached snapshot remains rendered cleanly
            }
        });
    }

    public static void loadBitmapAsync(String rawUrl, int maxDimPx, BitmapCallback callback) {
        if (callback == null) return;
        if (!isSafeHttpsUrl(rawUrl)) {
            MAIN.post(callback::onError);
            return;
        }
        final String url = rawUrl.trim();
        Bitmap cached = BITMAP_CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            MAIN.post(() -> callback.onLoaded(cached));
            return;
        }
        IO_POOL.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8_000);
                conn.setReadTimeout(10_000);
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    MAIN.post(callback::onError);
                    return;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int read;
                int total = 0;
                try (InputStream in = conn.getInputStream()) {
                    while ((read = in.read(buf)) != -1) {
                        total += read;
                        if (total > MAX_IMAGE_BYTES) {
                            MAIN.post(callback::onError);
                            return;
                        }
                        baos.write(buf, 0, read);
                    }
                }
                byte[] bytes = baos.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                int sample = 1;
                int target = Math.max(64, maxDimPx);
                while (bounds.outWidth / sample > target * 2 || bounds.outHeight / sample > target * 2) {
                    sample *= 2;
                }
                BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
                decodeOpts.inSampleSize = sample;
                decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, decodeOpts);
                if (bmp != null) {
                    BITMAP_CACHE.put(url, bmp);
                    MAIN.post(() -> callback.onLoaded(bmp));
                } else {
                    MAIN.post(callback::onError);
                }
            } catch (Exception ignored) {
                MAIN.post(callback::onError);
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static Bitmap generateQrBitmap(String content, int sizePx) {
        if (!isSafeHttpsUrl(content)) return null;
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new QRCodeWriter().encode(content.trim(), BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String safeOptHttps(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        String val = obj.optString(key, "");
        return isSafeHttpsUrl(val) ? val.trim() : "";
    }

    private static String nonEmpty(String value, String fallback) {
        return (value == null || value.trim().isEmpty()) ? fallback : value.trim();
    }
}

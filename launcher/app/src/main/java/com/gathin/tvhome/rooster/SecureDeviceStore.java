package com.gathin.tvhome.rooster;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Hardware-backed Android Keystore AES-256-GCM storage for Play Rooster TV credentials,
 * pairing configuration, and monotonic clock-rollback-resistant session expiry anchors.
 */
public class SecureDeviceStore {
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "gr_rooster_tv_aes_v1";
    private static final String PREFS_NAME = "gr_rooster_secure_prefs";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final String KEY_API_BASE_URL = "api_base_url";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_REFRESH_CRED = "refresh_credential";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_ACCESS_EXP_MS = "access_token_exp_ms";
    private static final String KEY_TENANT_ID = "tenant_id";
    private static final String KEY_BRANCH_ID = "branch_id";
    private static final String KEY_STATION_LABEL = "station_label";
    private static final String KEY_CAFE_NAME = "cafe_name";
    private static final String KEY_CAFE_ADDRESS = "cafe_address";
    private static final String KEY_CAFE_LOGO_URL = "cafe_logo_url";
    private static final String KEY_PAIRED_BY_USER_ID = "paired_by_user_id";
    private static final String KEY_PAIRED_HDMI_ID = "paired_hdmi_input_id";
    private static final String KEY_HDMI_POC_VERDICT = "hdmi_poc_verdict";
    private static final String KEY_HDMI_POC_FINGERPRINT = "hdmi_poc_fingerprint";
    private static final String KEY_HDMI_POC_LATENCY_MS = "hdmi_poc_latency_ms";

    // Monotonic server-time anchor (prevents wall-clock rollback bypass attacks)
    private static final String KEY_ANCHOR_SERVER_MS = "anchor_server_epoch_ms";
    private static final String KEY_ANCHOR_ELAPSED_MS = "anchor_elapsed_realtime_ms";
    private static final String KEY_LOCK_DEADLINE_MS = "session_lock_deadline_epoch_ms";

    private final SharedPreferences prefs;

    public SecureDeviceStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        gen.init(
                new KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
                )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
        );
        return gen.generateKey();
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) return null;
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return "v1:" + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    public String decrypt(String encoded) {
        if (encoded == null || !encoded.startsWith("v1:")) return null;
        try {
            byte[] combined = Base64.decode(encoded.substring(3), Base64.NO_WRAP);
            if (combined.length <= GCM_IV_BYTES) return null;
            byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_BYTES);
            byte[] ct = Arrays.copyOfRange(combined, GCM_IV_BYTES, combined.length);
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private void putSecret(String key, String value) {
        if (value == null || value.isEmpty()) {
            prefs.edit().remove(key).apply();
            return;
        }
        String enc = encrypt(value);
        if (enc != null) {
            prefs.edit().putString(key, enc).apply();
        }
    }

    private String getSecret(String key) {
        return decrypt(prefs.getString(key, null));
    }

    public boolean isPaired() {
        String devId = getDeviceId();
        String refresh = getRefreshCredential();
        return devId != null && !devId.isEmpty() && refresh != null && !refresh.isEmpty();
    }

    public void saveCredentials(
            String apiBaseUrl,
            String deviceId,
            String refreshCredential,
            String accessToken,
            long accessTokenExpiresAtMs,
            String tenantId,
            String branchId,
            String stationLabel
    ) {
        putSecret(KEY_API_BASE_URL, apiBaseUrl);
        putSecret(KEY_DEVICE_ID, deviceId);
        putSecret(KEY_REFRESH_CRED, refreshCredential);
        putSecret(KEY_ACCESS_TOKEN, accessToken);
        prefs.edit().putLong(KEY_ACCESS_EXP_MS, accessTokenExpiresAtMs).apply();
        putSecret(KEY_TENANT_ID, tenantId);
        putSecret(KEY_BRANCH_ID, branchId);
        putSecret(KEY_STATION_LABEL, stationLabel);
    }

    public void updateAccessToken(String accessToken, long expiresAtMs) {
        putSecret(KEY_ACCESS_TOKEN, accessToken);
        prefs.edit().putLong(KEY_ACCESS_EXP_MS, expiresAtMs).apply();
    }

    public void updateRefreshCredential(String refreshCredential) {
        putSecret(KEY_REFRESH_CRED, refreshCredential);
    }

    public void saveCafeBranding(String cafeName, String cafeAddress, String cafeLogoUrl, String pairedByUserId) {
        putSecret(KEY_CAFE_NAME, cafeName);
        putSecret(KEY_CAFE_ADDRESS, cafeAddress);
        putSecret(KEY_CAFE_LOGO_URL, cafeLogoUrl);
        putSecret(KEY_PAIRED_BY_USER_ID, pairedByUserId);
    }

    public String getCafeName() {
        String v = getSecret(KEY_CAFE_NAME);
        return v == null ? "" : v;
    }

    public String getCafeAddress() {
        String v = getSecret(KEY_CAFE_ADDRESS);
        return v == null ? "" : v;
    }

    public String getCafeLogoUrl() {
        String v = getSecret(KEY_CAFE_LOGO_URL);
        return v == null ? "" : v;
    }

    public String getPairedByUserId() {
        String v = getSecret(KEY_PAIRED_BY_USER_ID);
        return v == null ? "" : v;
    }

    public void clearPairing() {
        prefs.edit()
                .remove(KEY_DEVICE_ID)
                .remove(KEY_REFRESH_CRED)
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_ACCESS_EXP_MS)
                .remove(KEY_TENANT_ID)
                .remove(KEY_BRANCH_ID)
                .remove(KEY_STATION_LABEL)
                .remove(KEY_CAFE_NAME)
                .remove(KEY_CAFE_ADDRESS)
                .remove(KEY_CAFE_LOGO_URL)
                .remove(KEY_PAIRED_BY_USER_ID)
                .remove(KEY_LOCK_DEADLINE_MS)
                .apply();
    }

    public String getApiBaseUrl() {
        String v = getSecret(KEY_API_BASE_URL);
        return (v == null || v.isEmpty()) ? "https://api.playrooster.in/api/v1" : v;
    }

    public void setApiBaseUrl(String url) {
        putSecret(KEY_API_BASE_URL, url);
    }

    public String getDeviceId() {
        return getSecret(KEY_DEVICE_ID);
    }

    public String getRefreshCredential() {
        return getSecret(KEY_REFRESH_CRED);
    }

    public String getAccessToken() {
        return getSecret(KEY_ACCESS_TOKEN);
    }

    public long getAccessTokenExpiresAtMs() {
        return prefs.getLong(KEY_ACCESS_EXP_MS, 0L);
    }

    public String getTenantId() {
        return getSecret(KEY_TENANT_ID);
    }

    public String getBranchId() {
        return getSecret(KEY_BRANCH_ID);
    }

    public String getStationLabel() {
        return getSecret(KEY_STATION_LABEL);
    }

    public void setSelectedHdmiInputId(String inputId) {
        prefs.edit().putString(KEY_PAIRED_HDMI_ID, inputId == null ? "" : inputId).apply();
    }

    public String getSelectedHdmiInputId() {
        return prefs.getString(KEY_PAIRED_HDMI_ID, "");
    }

    public void saveHdmiPocResult(String verdict, String firmwareFingerprint, long latencyMs) {
        prefs.edit()
                .putString(KEY_HDMI_POC_VERDICT, verdict == null ? "UNVERIFIED" : verdict)
                .putString(KEY_HDMI_POC_FINGERPRINT, firmwareFingerprint == null ? "" : firmwareFingerprint)
                .putLong(KEY_HDMI_POC_LATENCY_MS, latencyMs)
                .apply();
    }

    public String getHdmiPocVerdict() {
        return prefs.getString(KEY_HDMI_POC_VERDICT, "UNVERIFIED");
    }

    public String getHdmiPocFingerprint() {
        return prefs.getString(KEY_HDMI_POC_FINGERPRINT, "");
    }

    public long getHdmiPocLatencyMs() {
        return prefs.getLong(KEY_HDMI_POC_LATENCY_MS, -1L);
    }

    /**
     * Anchors server time to monotonic elapsedRealtime() so rolling back the TV's
     * wall clock cannot bypass session expiry.
     */
    public void anchorServerTime(long serverEpochMs) {
        if (serverEpochMs <= 0L) return;
        prefs.edit()
                .putLong(KEY_ANCHOR_SERVER_MS, serverEpochMs)
                .putLong(KEY_ANCHOR_ELAPSED_MS, SystemClock.elapsedRealtime())
                .apply();
    }

    public long getTrustedNowEpochMs() {
        long anchorServer = prefs.getLong(KEY_ANCHOR_SERVER_MS, 0L);
        long anchorElapsed = prefs.getLong(KEY_ANCHOR_ELAPSED_MS, 0L);
        long currentElapsed = SystemClock.elapsedRealtime();
        if (anchorServer > 0L && anchorElapsed > 0L && currentElapsed >= anchorElapsed) {
            return anchorServer + (currentElapsed - anchorElapsed);
        }
        // Fallback after reboot before first cloud sync: never roll backward below last known server time
        return Math.max(System.currentTimeMillis(), anchorServer);
    }

    public void setSessionLockDeadlineEpochMs(long deadlineEpochMs) {
        prefs.edit().putLong(KEY_LOCK_DEADLINE_MS, deadlineEpochMs).apply();
    }

    public long getSessionLockDeadlineEpochMs() {
        return prefs.getLong(KEY_LOCK_DEADLINE_MS, 0L);
    }
}

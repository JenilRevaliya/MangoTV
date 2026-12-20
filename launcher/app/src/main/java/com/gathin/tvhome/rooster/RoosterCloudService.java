package com.gathin.tvhome.rooster;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import com.gathin.tvhome.MainActivity;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent foreground service maintaining direct TLS wss:// connectivity between MangoTV
 * and Play Rooster cloud backend, plus an offline fail-closed monotonic expiry watchdog.
 *
 * Eliminates the need for a separate Mac Controller.
 */
public class RoosterCloudService extends Service {
    private static final String TAG = "RoosterCloud";
    private static final String CHANNEL_ID = "rooster_cloud_channel";
    private static final int NOTIFICATION_ID = 4102;

    public static volatile String connectionState = "DISCONNECTED";
    public static volatile String lastErrorMessage = "";
    public static volatile long lastHeartbeatEpochMs = 0L;

    public interface CloudCommandSink {
        void onCloudCommand(SessionStateManager.Command command, long trustedNowMs);
    }

    public interface ConnectionStateListener {
        void onConnectionStateChanged(String newState);
    }

    private static volatile CloudCommandSink activeSink;
    private static volatile ConnectionStateListener stateListener;

    public static void setCommandSink(CloudCommandSink sink) {
        activeSink = sink;
    }

    public static void setConnectionStateListener(ConnectionStateListener listener) {
        stateListener = listener;
    }

    private static void setConnectionState(String next) {
        connectionState = next;
        ConnectionStateListener l = stateListener;
        if (l != null) {
            l.onConnectionStateChanged(next);
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SecureDeviceStore secureStore;
    private TvCapabilityManager capabilityManager;
    private LocalStateRepository stateRepo;
    private RoosterCloudClient cloudClient;
    private RoosterHdmiHudOverlay hdmiHudOverlay;
    private volatile long hudVisibleUntilElapsedMs = 0L;
    private volatile boolean serviceRunning = false;
    private volatile long currentBackoffMs = 1_500L;
    private volatile String lastLinkAddresses = "";
    private volatile int heartbeatTickCount = 0;
    private final java.util.LinkedHashSet<String> recentCommandIds = new java.util.LinkedHashSet<>();
    private Thread wsThread;
    private final Object wsSleepLock = new Object();
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private ScheduledExecutorService heartbeatExecutor;
    private ScheduledFuture<?> heartbeatFuture;
    private Runnable expiryWatchdogTask;

    @Override
    public void onCreate() {
        super.onCreate();
        secureStore = new SecureDeviceStore(this);
        capabilityManager = new TvCapabilityManager(this);
        stateRepo = new LocalStateRepository(this);
        cloudClient = new RoosterCloudClient();
        hdmiHudOverlay = new RoosterHdmiHudOverlay(this);
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "RoosterHeartbeat");
            t.setDaemon(true);
            return t;
        });
        acquireKeepAliveLocks();
        registerNetworkWatcher();
        startForegroundSafe();
        serviceRunning = true;
        startExpiryWatchdog();
        startCloudLoop();
    }

    private void acquireKeepAliveLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlayRooster:CloudKeepAlive");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception ignored) {}
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wifiLock == null) {
                int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wm.createWifiLock(mode, "PlayRooster:WifiKeepAlive");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Exception ignored) {}
    }

    private void releaseKeepAliveLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
        wakeLock = null;
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception ignored) {}
        wifiLock = null;
    }

    private void registerNetworkWatcher() {
        try {
            connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivityManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    // Reset backoff and wake reconnect loop immediately when Wi-Fi/Ethernet returns
                    currentBackoffMs = 1_500L;
                    synchronized (wsSleepLock) {
                        wsSleepLock.notifyAll();
                    }
                }

                @Override
                public void onLost(Network network) {
                    // Immediately break any hung half-open socket instead of waiting for SO_TIMEOUT
                    lastLinkAddresses = "";
                    setConnectionState("DISCONNECTED");
                    cloudClient.closeWebSocket();
                    synchronized (wsSleepLock) {
                        wsSleepLock.notifyAll();
                    }
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        if (!cloudClient.isConnected()) {
                            currentBackoffMs = 1_500L;
                            synchronized (wsSleepLock) {
                                wsSleepLock.notifyAll();
                            }
                        }
                    }
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties props) {
                    if (props == null) return;
                    String currentAddrs = props.getLinkAddresses().toString();
                    if (!lastLinkAddresses.isEmpty() && !lastLinkAddresses.equals(currentAddrs)) {
                        // Local IP / DHCP lease changed — drop old socket and reconnect immediately
                        Log.i(TAG, "LAN IP changed — reconnecting WSS immediately");
                        currentBackoffMs = 1_500L;
                        cloudClient.closeWebSocket();
                        synchronized (wsSleepLock) {
                            wsSleepLock.notifyAll();
                        }
                    }
                    lastLinkAddresses = currentAddrs;
                }
            };
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "SYNC_NOW".equals(intent.getAction())) {
            new Thread(() -> {
                try {
                    cloudClient.sendText(new JSONObject().put("type", "PING").toString());
                    cloudClient.sendText(new JSONObject().put("type", "SYNC_REQUEST").toString());
                    sendHeartbeatNowAsync();
                } catch (Exception ignored) {}
            }).start();
        } else if (intent != null && "DISCONNECT_LOGOUT".equals(intent.getAction())) {
            setConnectionState("NOT_PAIRED");
            lastErrorMessage = "";
            hudVisibleUntilElapsedMs = 0L;
            hdmiHudOverlay.hide();
            cloudClient.closeWebSocket();
        } else if (intent != null && "PREVIEW_HUD".equals(intent.getAction())) {
            boolean isDebuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            if (isDebuggable) {
                long durationMs = intent.getLongExtra("durationMs", 4 * 60_000L + 30_000L);
                secureStore.setSessionLockDeadlineEpochMs(secureStore.getTrustedNowEpochMs() + durationMs);
                hdmiHudOverlay.showTimerAlert("⏱  04:30 left", "PS5 Zone TV1", "", 10_000L);
            }
        }
        // Always ensure the WSS loop is alive when started/restarted while paired
        if (serviceRunning && (wsThread == null || !wsThread.isAlive())) {
            startCloudLoop();
        }
        synchronized (wsSleepLock) {
            wsSleepLock.notifyAll();
        }
        return START_STICKY;
    }

    private void startForegroundSafe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "Play Rooster Cloud Sync",
                        NotificationManager.IMPORTANCE_LOW
                );
                nm.createNotificationChannel(ch);
            }
            Notification n = new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Play Rooster TV Agent")
                    .setContentText("Cloud session lock active")
                    .setSmallIcon(android.R.drawable.ic_lock_lock)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIFICATION_ID, n);
        }
    }

    /**
     * Offline Fail-Closed Watchdog: ticks every second using monotonic elapsedRealtime()
     * anchored to server time. If an ACTIVE session expires while Wi-Fi is unplugged or
     * the TV clock was rolled back, locks the TV immediately.
     */
    private void startExpiryWatchdog() {
        expiryWatchdogTask = new Runnable() {
            @Override
            public void run() {
                if (!serviceRunning) return;
                try {
                    long deadline = secureStore.getSessionLockDeadlineEpochMs();
                    long trustedNow = secureStore.getTrustedNowEpochMs();
                    if (deadline > 0L && trustedNow >= deadline) {
                        // ALWAYS clear the stale deadline immediately so the watchdog never loops hide() every 1s
                        secureStore.setSessionLockDeadlineEpochMs(0L);
                        SessionState.Snapshot snap = stateRepo.loadSnapshot();
                        if (snap.state == SessionState.ACTIVE) {
                            hdmiHudOverlay.hide();
                            SessionStateManager.Command expireCmd = new SessionStateManager.Command(
                                    "local-expire-" + deadline,
                                    "SHOW_EXPIRY",
                                    snap.stationId,
                                    snap.stationLabel,
                                    snap.sessionId,
                                    snap.gameTitle,
                                    snap.sessionVersion,
                                    snap.stationStateVersion,
                                    0L,
                                    0L,
                                    snap.cafeName,
                                    snap.district,
                                    "Session time ended",
                                    8000L,
                                    false
                            );
                            dispatchCommand(expireCmd, trustedNow);
                            bringLauncherToFront();
                        }
                    }
                } catch (Exception ignored) {}
                mainHandler.postDelayed(this, 1_000L);
            }
        };
        mainHandler.postDelayed(expiryWatchdogTask, 1_000L);
    }

    private void startCloudLoop() {
        wsThread = new Thread(() -> {
            currentBackoffMs = 1_500L;
            while (serviceRunning) {
                if (!secureStore.isPaired()) {
                    setConnectionState("NOT_PAIRED");
                    sleepSafe(3_000L);
                    continue;
                }
                try {
                    setConnectionState("CONNECTING");
                    String token = ensureValidAccessToken();
                    cloudClient.connectWebSocket(
                            secureStore.getApiBaseUrl(),
                            token,
                            new RoosterCloudClient.WsListener() {
                                @Override
                                public void onOpen() {
                                    currentBackoffMs = 1_500L;
                                    heartbeatTickCount = 0;
                                    setConnectionState("CONNECTED");
                                    lastErrorMessage = "";
                                    startHeartbeatSender();
                                    sendCapabilityReportAsync();
                                    sendHeartbeatNowAsync();
                                }

                                @Override
                                public void onMessage(String jsonText) {
                                    handleServerFrame(jsonText);
                                }

                                @Override
                                public void onClose(String reason, int closeCode) {
                                    stopHeartbeatSender();
                                    if (closeCode == 4003) {
                                        setConnectionState("FEATURE_DISABLED");
                                        lastErrorMessage = "Disabled by admin";
                                        hdmiHudOverlay.hide();
                                    } else {
                                        setConnectionState("DISCONNECTED");
                                        lastErrorMessage = reason;
                                    }
                                    if (closeCode == 4001) {
                                        secureStore.updateAccessToken("", 0L);
                                    }
                                }
                            }
                    );
                } catch (Exception e) {
                    String msg = e.getMessage() == null ? "Connection failed" : e.getMessage();
                    if (msg.contains("403") || msg.toLowerCase().contains("disabled")) {
                        setConnectionState("FEATURE_DISABLED");
                        lastErrorMessage = "Disabled by admin";
                        hdmiHudOverlay.hide();
                        currentBackoffMs = 60_000L;
                    } else {
                        setConnectionState("DISCONNECTED");
                        lastErrorMessage = msg;
                    }
                    Log.w(TAG, "Cloud WSS error: " + lastErrorMessage);
                    if (msg.contains("401")) {
                        secureStore.updateAccessToken("", 0L);
                    }
                }
                if (!serviceRunning) break;
                long maxBackoff = "FEATURE_DISABLED".equals(connectionState) ? 60_000L : 15_000L;
                long jitter = (long) (Math.random() * 1_500L);
                sleepSafe(Math.min(currentBackoffMs + jitter, maxBackoff));
                currentBackoffMs = Math.min(currentBackoffMs * 2L, maxBackoff);
            }
        }, "RoosterCloudWss");
        wsThread.start();
    }

    private String ensureValidAccessToken() throws Exception {
        long now = secureStore.getTrustedNowEpochMs();
        String existing = secureStore.getAccessToken();
        long exp = secureStore.getAccessTokenExpiresAtMs();
        if (existing != null && !existing.isEmpty() && exp > now + 120_000L) {
            return existing;
        }
        String refresh = secureStore.getRefreshCredential();
        if (refresh == null || refresh.isEmpty()) {
            throw new IllegalStateException("TV is not paired.");
        }
        JSONObject req = new JSONObject();
        req.put("deviceType", "TV");
        req.put("refreshToken", refresh);
        JSONObject res = RoosterCloudClient.postJson(
                secureStore.getApiBaseUrl() + "/device-agent/auth/refresh",
                req,
                null
        );
        String newAccess = res.getString("accessToken");
        long expiresInSec = res.optLong("expiresInSeconds", 900L);
        secureStore.updateAccessToken(newAccess, now + expiresInSec * 1_000L);
        String nextRefresh = res.optString("refreshToken", res.optString("refreshCredential", ""));
        if (!nextRefresh.isEmpty()) {
            secureStore.updateRefreshCredential(nextRefresh);
        }
        return newAccess;
    }

    private void handleServerFrame(String rawJson) {
        try {
            JSONObject msg = new JSONObject(rawJson);
            String type = msg.optString("type", "");
            String serverTimeIso = msg.optString("serverTimeIso", "");
            if (!serverTimeIso.isEmpty()) {
                try {
                    secureStore.anchorServerTime(Instant.parse(serverTimeIso).toEpochMilli());
                } catch (Exception ignored) {}
            }

            if ("CONNECTED".equals(type)) {
                JSONArray pending = msg.optJSONArray("pendingCommands");
                if (pending != null) {
                    for (int i = 0; i < pending.length(); i++) {
                        JSONObject cmdObj = pending.optJSONObject(i);
                        if (cmdObj != null) applyAndAckCloudCommand(cmdObj);
                    }
                }
            } else if ("COMMAND".equals(type)) {
                JSONObject cmdObj = msg.optJSONObject("command");
                if (cmdObj != null) applyAndAckCloudCommand(cmdObj);
            } else if ("HEARTBEAT_ACK".equals(type)) {
                lastHeartbeatEpochMs = System.currentTimeMillis();
            } else if ("PONG".equals(type)) {
                lastHeartbeatEpochMs = System.currentTimeMillis();
            } else if ("ERROR".equals(type) && "FEATURE_DISABLED".equals(msg.optString("code", ""))) {
                connectionState = "FEATURE_DISABLED";
                lastErrorMessage = "Disabled by admin";
                hdmiHudOverlay.hide();
            }
        } catch (Exception e) {
            Log.w(TAG, "Malformed cloud frame ignored: " + e.getMessage());
        }
    }

    private void applyAndAckCloudCommand(JSONObject cmdObj) {
        String commandId = cmdObj.optString("id", cmdObj.optString("commandId", ""));
        String commandType = cmdObj.optString("commandType", "");
        JSONObject payload = cmdObj.optJSONObject("commandPayload");
        if (payload == null) payload = cmdObj.optJSONObject("payload");
        if (payload == null) payload = new JSONObject();

        // Strict in-memory + persisted deduplication so duplicate WSS frames never fire twice
        if (!commandId.isEmpty()) {
            boolean duplicate;
            synchronized (recentCommandIds) {
                duplicate = !recentCommandIds.add(commandId);
                while (recentCommandIds.size() > 200) {
                    java.util.Iterator<String> it = recentCommandIds.iterator();
                    if (it.hasNext()) {
                        it.next();
                        it.remove();
                    }
                }
            }
            if (duplicate || stateRepo.loadSnapshot().lastCommandId.equals(commandId)) {
                Log.i(TAG, "Ignored duplicate commandId=" + commandId + " type=" + commandType);
                sendCommandAck(commandId);
                return;
            }
        }
        Log.i(TAG, "RX cloud command type=" + commandType + " id=" + commandId);

        boolean isUnlockSync = "SYNC_SESSION".equalsIgnoreCase(commandType)
                && (payload.optBoolean("dismissExpiry", false) || payload.optBoolean("resetReady", false));
        long expiresAt = payload.optLong("expiresAtEpochMs", 0L);
        if (expiresAt <= 0L) {
            String endsAtIso = payload.optString("endsAtIso", "");
            if (!endsAtIso.isEmpty()) {
                try {
                    expiresAt = Instant.parse(endsAtIso).toEpochMilli();
                } catch (Exception ignored) {}
            }
        }
        if ("ACTIVATE_SESSION".equalsIgnoreCase(commandType) && expiresAt > 0L) {
            secureStore.setSessionLockDeadlineEpochMs(expiresAt);
        } else if ("OWNER_UNLOCK".equalsIgnoreCase(commandType)
                || "RESET_READY".equalsIgnoreCase(commandType)
                || isUnlockSync
                || "SHOW_EXPIRY".equalsIgnoreCase(commandType)) {
            secureStore.setSessionLockDeadlineEpochMs(0L);
            hdmiHudOverlay.hide();
        }

        if ("REQUEST_TV_STATUS".equalsIgnoreCase(commandType)) {
            sendHeartbeatNowAsync();
        }

        if ("SHOW_WARNING".equalsIgnoreCase(commandType) || "TEST_NOTIFICATION".equalsIgnoreCase(commandType)) {
            String station = payload.optString("stationLabel", payload.optString("stationName", secureStore.getStationLabel()));
            String playerName = payload.optString("playerName", "");
            String gameTitle = payload.optString("gameTitle", "");
            int mins = payload.optInt("remainingMinutes", payload.optInt("minutesRemaining", payload.optInt("warningMinutes", 0)));
            String timeLabel = mins > 0 ? ("⏱  " + mins + " min left") : "⏱  Time Warning";
            hdmiHudOverlay.showTimerAlert(timeLabel, station, playerName, gameTitle, 10_000L);
            if (expiresAt > secureStore.getTrustedNowEpochMs()) {
                secureStore.setSessionLockDeadlineEpochMs(expiresAt);
            }
            if (!commandId.isEmpty()) sendCommandAck(commandId);
            return; // Single unified overlay — never dispatch duplicate in-activity alert boxes
        }

        if ("HDMI_INPUT_SWITCH".equalsIgnoreCase(commandType)) {
            String requestedInput = payload.optString("inputId", payload.optString("hdmiInputId", ""));
            mainHandler.post(() -> RoosterHdmiLauncher.launchLastOrDefaultHdmi(this, secureStore, requestedInput));
        }

        if ("ACTIVATE_SESSION".equalsIgnoreCase(commandType) || "OWNER_UNLOCK".equalsIgnoreCase(commandType) || isUnlockSync) {
            boolean launchHdmi = payload.optBoolean("launchHdmi", true);
            if (launchHdmi) {
                String requestedInput = payload.optString("inputId", payload.optString("hdmiInputId", ""));
                mainHandler.post(() -> RoosterHdmiLauncher.launchLastOrDefaultHdmi(this, secureStore, requestedInput));
            }
        }

        String effectiveCommandType = isUnlockSync ? "OWNER_UNLOCK" : commandType;
        long cmdExpiresForManager = "OWNER_UNLOCK".equalsIgnoreCase(effectiveCommandType) ? 0L : expiresAt;
        SessionStateManager.Command cmd = new SessionStateManager.Command(
                commandId,
                effectiveCommandType,
                payload.optString("stationId", ""),
                payload.optString("stationName", ""),
                payload.optString("sessionId", payload.optString("bookingId", "")),
                payload.optString("gameTitle", ""),
                payload.optLong("sessionVersion", 0L),
                payload.optLong("stationStateVersion", 0L),
                cmdExpiresForManager,
                0L,
                payload.optString("cafeName", ""),
                payload.optString("district", ""),
                payload.optString("message", ""),
                8000L,
                "ACTIVATE_SESSION".equalsIgnoreCase(commandType)
        );

        long trustedNow = secureStore.getTrustedNowEpochMs();
        boolean isLockCmd = "SHOW_EXPIRY".equalsIgnoreCase(effectiveCommandType) || "EXIT_HDMI".equalsIgnoreCase(effectiveCommandType);

        // Persist state synchronously BEFORE bringing activity to front so onNewIntent/onResume always reads authoritative state
        if (isLockCmd || "OWNER_UNLOCK".equalsIgnoreCase(effectiveCommandType)) {
            try {
                new SessionStateManager(stateRepo).applyCommand(cmd, trustedNow);
            } catch (Exception e) {
                Log.e(TAG, "Sync state persist failed: " + e.getMessage());
            }
        }

        dispatchCommand(cmd, trustedNow);

        if (isLockCmd) {
            bringLauncherToFront();
            sendHeartbeatNowAsync();
        } else if ("OWNER_UNLOCK".equalsIgnoreCase(effectiveCommandType)) {
            sendHeartbeatNowAsync();
        }

        if (!commandId.isEmpty()) {
            sendCommandAck(commandId);
        }
    }

    private void sendCommandAck(String commandId) {
        try {
            JSONObject ack = new JSONObject()
                    .put("type", "COMMAND_ACK")
                    .put("commandId", commandId)
                    .put("payload", new JSONObject()
                            .put("status", "TV_ACKNOWLEDGED")
                            .put("verificationEvidence", new JSONObject()
                                    .put("reportedAtIso", Instant.now().toString())));
            cloudClient.sendText(ack.toString());
        } catch (Exception ignored) {}
    }

    private void dispatchCommand(SessionStateManager.Command cmd, long trustedNow) {
        CloudCommandSink sink = activeSink;
        if (sink != null) {
            mainHandler.post(() -> sink.onCloudCommand(cmd, trustedNow));
        } else {
            SessionStateManager mgr = new SessionStateManager(stateRepo);
            mgr.applyCommand(cmd, trustedNow);
        }
    }

    private void bringLauncherToFront() {
        mainHandler.post(() -> {
            try {
                Intent launch = new Intent(this, MainActivity.class);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                launch.putExtra("commandType", "RESTORE_LOCK");
                startActivity(launch);
                Log.i(TAG, "bringLauncherToFront dispatched MainActivity");
            } catch (Exception e) {
                Log.e(TAG, "bringLauncherToFront FAILED: " + e.getMessage(), e);
            }
        });
    }

    private void startHeartbeatSender() {
        stopHeartbeatSender();
        if (heartbeatExecutor == null || heartbeatExecutor.isShutdown()) return;
        // Dedicated background scheduler (every 15s) with stale-pong half-open socket watchdog.
        // Never stalls if UI thread is behind HDMI; minimizes backend writes by sending full HEARTBEAT every 30s.
        heartbeatFuture = heartbeatExecutor.scheduleAtFixedRate(() -> {
            if (!serviceRunning || !"CONNECTED".equals(connectionState)) return;
            long lastRx = cloudClient.getLastInboundElapsedMs();
            if (lastRx > 0L && (SystemClock.elapsedRealtime() - lastRx) > 35_000L) {
                Log.w(TAG, "Stale WSS connection (>35s no server frame) — forcing instant reconnect");
                cloudClient.closeWebSocket();
                synchronized (wsSleepLock) {
                    wsSleepLock.notifyAll();
                }
                return;
            }
            try {
                heartbeatTickCount++;
                // Lightweight keepalive ping every 15s
                cloudClient.sendText("{\"type\":\"PING\"}");
                // Full telemetry heartbeat every 30s (every 2nd tick)
                if (heartbeatTickCount % 2 == 0) {
                    SessionState.Snapshot snap = stateRepo.loadSnapshot();
                    String screen = mapCurrentScreen(snap.state);
                    JSONObject hbPayload = new JSONObject()
                            .put("appVersion", "2.4")
                            .put("androidVersion", Build.VERSION.RELEASE)
                            .put("model", Build.MODEL)
                            .put("manufacturer", Build.MANUFACTURER)
                            .put("currentScreen", screen)
                            .put("backendConnected", true)
                            .put("cachedSessionValid", secureStore.getSessionLockDeadlineEpochMs() > secureStore.getTrustedNowEpochMs());
                    JSONObject hb = new JSONObject()
                            .put("type", "HEARTBEAT")
                            .put("payload", hbPayload);
                    cloudClient.sendText(hb.toString());
                }
            } catch (Exception e) {
                // Write failed -> broken pipe / half-open socket; reconnect immediately
                cloudClient.closeWebSocket();
                synchronized (wsSleepLock) {
                    wsSleepLock.notifyAll();
                }
            }
        }, 1_000L, 15_000L, TimeUnit.MILLISECONDS);
    }

    private void stopHeartbeatSender() {
        if (heartbeatFuture != null) {
            heartbeatFuture.cancel(false);
            heartbeatFuture = null;
        }
    }

    private String mapCurrentScreen(SessionState state) {
        if (state == null) return "READY";
        switch (state) {
            case ACTIVE:
                return "ACTIVE_SESSION";
            case EXPIRED_LOCK:
                return "EXPIRY";
            case UNAVAILABLE:
                return "OFFLINE";
            case OWNER_INTERACTION:
            case RECOVERING:
            case READY:
            default:
                return "READY";
        }
    }

    private void sendCapabilityReportAsync() {
        new Thread(() -> {
            try {
                String deviceId = secureStore.getDeviceId();
                if (deviceId == null || deviceId.isEmpty()) return;
                JSONObject caps = capabilityManager.probeCapabilities();
                boolean hdmiVerified = "SUPPORTED".equalsIgnoreCase(caps.optString("hdmiSwitchSupported"));
                boolean hdmiUnsupported = "UNSUPPORTED".equalsIgnoreCase(caps.optString("hdmiSwitchSupported"));
                String hdmiState = hdmiVerified ? "SUPPORTED" : (hdmiUnsupported ? "UNSUPPORTED" : "UNKNOWN");
                String lockTaskState = caps.optBoolean("isDeviceOwner") ? "SUPPORTED" : "REQUIRES_SETUP";
                String homeState = caps.optBoolean("isDefaultHome") ? "SUPPORTED" : "REQUIRES_SETUP";

                JSONArray items = new JSONArray()
                        .put(new JSONObject().put("capabilityKey", "launch_application").put("status", "SUPPORTED"))
                        .put(new JSONObject().put("capabilityKey", "home_action").put("status", homeState))
                        .put(new JSONObject().put("capabilityKey", "hdmi_switch").put("status", hdmiState))
                        .put(new JSONObject().put("capabilityKey", "fullscreen_expiry").put("status", hdmiVerified ? "SUPPORTED" : "UNKNOWN"))
                        .put(new JSONObject().put("capabilityKey", "remote_key_restriction").put("status", lockTaskState));

                JSONObject msg = new JSONObject()
                        .put("type", "CAPABILITY_REPORT")
                        .put("payload", new JSONObject()
                                .put("tvDeviceId", deviceId)
                                .put("testVersion", "m1-m2-2.4")
                                .put("deviceOsSnapshot", Build.MANUFACTURER + " " + Build.MODEL + " Android " + Build.VERSION.RELEASE)
                                .put("capabilities", items));
                cloudClient.sendText(msg.toString());
            } catch (Exception ignored) {}
        }).start();
    }

    private void sleepSafe(long ms) {
        synchronized (wsSleepLock) {
            try {
                wsSleepLock.wait(Math.max(100L, ms));
            } catch (InterruptedException ignored) {}
        }
    }

    private void sendHeartbeatNowAsync() {
        new Thread(() -> {
            try {
                SessionState.Snapshot snap = stateRepo.loadSnapshot();
                String screen = mapCurrentScreen(snap.state);
                JSONObject hbPayload = new JSONObject()
                        .put("appVersion", "2.4")
                        .put("androidVersion", Build.VERSION.RELEASE)
                        .put("model", Build.MODEL)
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("currentScreen", screen)
                        .put("backendConnected", true)
                        .put("cachedSessionValid", secureStore.getSessionLockDeadlineEpochMs() > secureStore.getTrustedNowEpochMs());
                JSONObject hb = new JSONObject()
                        .put("type", "HEARTBEAT")
                        .put("payload", hbPayload);
                cloudClient.sendText(hb.toString());
            } catch (Exception ignored) {}
        }).start();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (secureStore != null && secureStore.isPaired()) {
            try {
                Intent restart = new Intent(getApplicationContext(), RoosterCloudService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(restart);
                } else {
                    startService(restart);
                }
            } catch (Exception ignored) {}
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        stopHeartbeatSender();
        if (heartbeatExecutor != null) heartbeatExecutor.shutdownNow();
        if (connectivityManager != null && networkCallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
        }
        releaseKeepAliveLocks();
        if (expiryWatchdogTask != null) mainHandler.removeCallbacks(expiryWatchdogTask);
        if (hdmiHudOverlay != null) hdmiHudOverlay.hide();
        cloudClient.closeWebSocket();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

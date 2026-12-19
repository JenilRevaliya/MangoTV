package com.gathin.tvhome.rooster;

import android.content.Intent;
import android.util.Log;

/**
 * Hardened command dispatcher for Play Rooster TV enforcement.
 *
 * SECURITY: State-changing commands (OWNER_UNLOCK, RESET_READY, ACTIVATE_SESSION,
 * SHOW_EXPIRY, SYNC_SESSION) are NEVER accepted from exported Android Intents.
 * Only the authenticated in-process RoosterCloudService (connected over TLS wss://
 * with a short-lived server-issued TV JWT) may call handleAuthenticatedCloudCommand().
 */
public class SessionCommandHandler {
    private static final String TAG = "RoosterCmd";
    private final SessionStateManager stateManager;
    private final RoosterOverlayController overlay;
    private final TvStatusReporter reporter;

    public SessionCommandHandler(
            SessionStateManager stateManager,
            RoosterOverlayController overlay,
            TvStatusReporter reporter
    ) {
        this.stateManager = stateManager;
        this.overlay = overlay;
        this.reporter = reporter;
    }

    public void restorePersistedState() {
        overlay.render(stateManager.reloadFromStore());
    }

    /**
     * External/exported Intent entry point. Strictly read-only restore — rejects all
     * spoofed commandType extras so no local APK or ADB user can unlock the TV.
     */
    public void handleIntent(Intent intent) {
        if (intent != null && intent.hasExtra("commandType")) {
            String cmdType = intent.getStringExtra("commandType");
            boolean debugPreview = intent.getBooleanExtra("debugPreview", false);
            if (debugPreview && ("SHOW_EXPIRY".equalsIgnoreCase(cmdType) || "IDENTIFY".equalsIgnoreCase(cmdType))) {
                String label = intent.getStringExtra("stationLabel");
                String game = intent.getStringExtra("gameTitle");
                if (overlay.renderDebugPreview(cmdType, label, game)) {
                    Log.i(TAG, "Rendered debug-only visual preview: " + cmdType);
                    return;
                }
            }
            if (!"RESTORE_LOCK".equalsIgnoreCase(cmdType)) {
                Log.w(TAG, "Blocked unauthenticated external Intent commandType=" + cmdType);
            }
        }
        restorePersistedState();
    }

    /**
     * Authenticated in-process entry point called ONLY by RoosterCloudService after
     * receiving a verified frame over TLS wss:// from Play Rooster cloud backend.
     */
    public SessionStateManager.Result handleAuthenticatedCloudCommand(
            SessionStateManager.Command cmd,
            long trustedNowMs
    ) {
        if (cmd == null) {
            return new SessionStateManager.Result(false, "FAILED", "Null command", stateManager.getSnapshot());
        }
        String resolvedType = cmd.commandType;
        if ("TEST_NOTIFICATION".equals(resolvedType) || "SHOW_WARNING".equals(resolvedType)) {
            overlay.showCountdownNotification(
                    5L,
                    cmd.stationLabel != null ? cmd.stationLabel : stateManager.getSnapshot().stationLabel,
                    cmd.gameTitle != null ? cmd.gameTitle : stateManager.getSnapshot().gameTitle
            );
            reporter.publish(stateManager.getSnapshot(), "COUNTDOWN_NOTIFICATION");
            return new SessionStateManager.Result(true, "APP_STATE_CONFIRMED", "Warning shown", stateManager.getSnapshot());
        }

        SessionStateManager.Result res = stateManager.applyCommand(cmd, trustedNowMs);
        if (res.accepted) {
            overlay.render(res.snapshot);
        } else {
            reporter.publish(res.snapshot, "COMMAND_REJECTED:" + res.reason);
        }
        return res;
    }
}

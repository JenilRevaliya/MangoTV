package com.gathin.tvhome.rooster;

public class SessionStateManager {

    public static final class Command {
        public final String commandId;
        public final String commandType; // SHOW_EXPIRY | OWNER_UNLOCK | ACTIVATE_SESSION | SYNC_SESSION | SHOW_WARNING | RESET_READY | RESTORE_LOCK
        public final String stationId;
        public final String stationLabel;
        public final String sessionId;
        public final String gameTitle;
        public final long sessionVersion;
        public final long stationStateVersion;
        public final long expiresAtEpochMs;
        public final long commandExpiresAtEpochMs;
        public final String cafeName;
        public final String district;
        public final String message;
        public final long durationMs;
        public final boolean sessionActive;

        public Command(
                String commandId,
                String commandType,
                String stationId,
                String stationLabel,
                String sessionId,
                String gameTitle,
                long sessionVersion,
                long stationStateVersion,
                long expiresAtEpochMs,
                long commandExpiresAtEpochMs,
                String cafeName,
                String district,
                String message,
                long durationMs,
                boolean sessionActive
        ) {
            this.commandId = commandId == null ? "" : commandId.trim();
            this.commandType = commandType == null ? "" : commandType.trim().toUpperCase();
            this.stationId = stationId == null ? "" : stationId.trim();
            this.stationLabel = stationLabel == null || stationLabel.trim().isEmpty() ? null : stationLabel.trim();
            this.sessionId = sessionId == null ? "" : sessionId.trim();
            this.gameTitle = gameTitle == null || gameTitle.trim().isEmpty() ? null : gameTitle.trim();
            this.sessionVersion = sessionVersion;
            this.stationStateVersion = stationStateVersion;
            this.expiresAtEpochMs = expiresAtEpochMs;
            this.commandExpiresAtEpochMs = commandExpiresAtEpochMs;
            this.cafeName = cafeName == null || cafeName.trim().isEmpty() ? null : cafeName.trim();
            this.district = district == null || district.trim().isEmpty() ? null : district.trim();
            this.message = message == null ? "" : message.trim();
            this.durationMs = durationMs <= 0 ? 8000L : Math.min(durationMs, 30_000L);
            this.sessionActive = sessionActive;
        }
    }

    public static final class Result {
        public final boolean accepted;
        public final String outcome;
        public final String reason;
        public final SessionState.Snapshot snapshot;

        public Result(boolean accepted, String outcome, String reason, SessionState.Snapshot snapshot) {
            this.accepted = accepted;
            this.outcome = outcome;
            this.reason = reason;
            this.snapshot = snapshot;
        }
    }

    private final StateStore store;
    private SessionState.Snapshot current;

    public interface StateStore {
        SessionState.Snapshot loadSnapshot();
        void saveSnapshot(SessionState.Snapshot snapshot);
        boolean hasProcessedCommand(String commandId);
        void markCommandProcessed(String commandId);
    }

    public SessionStateManager(StateStore store) {
        this.store = store;
        this.current = store.loadSnapshot();
    }

    public synchronized SessionState.Snapshot getSnapshot() {
        return current;
    }

    public synchronized SessionState.Snapshot reloadFromStore() {
        this.current = store.loadSnapshot();
        return this.current;
    }

    public synchronized Result applyCommand(Command cmd, long nowMs) {
        if (cmd == null || cmd.commandType.isEmpty()) {
            return new Result(false, "FAILED", "Missing commandType", current);
        }
        if (cmd.commandExpiresAtEpochMs > 0 && nowMs > cmd.commandExpiresAtEpochMs) {
            return new Result(false, "FAILED", "Command expired before delivery", current);
        }
        if (!cmd.commandId.isEmpty() && store.hasProcessedCommand(cmd.commandId)) {
            this.current = store.loadSnapshot();
            return new Result(true, "APP_STATE_CONFIRMED", "Idempotent duplicate command ignored", current);
        }

        if ("RESTORE_LOCK".equals(cmd.commandType)) {
            return new Result(true, "APP_STATE_CONFIRMED", "Restored persisted state", current);
        }

        // Enforce monotonic stationStateVersion when provided (> 0).
        if (cmd.stationStateVersion > 0 && cmd.stationStateVersion < current.stationStateVersion) {
            return new Result(false, "FAILED", "Stale stationStateVersion rejected", current);
        }
        // Reject stale sessionVersion for the same session.
        if (!cmd.sessionId.isEmpty()
                && cmd.sessionId.equals(current.sessionId)
                && cmd.sessionVersion > 0
                && cmd.sessionVersion < current.sessionVersion) {
            return new Result(false, "FAILED", "Stale sessionVersion rejected", current);
        }

        String nextStationId = cmd.stationId.isEmpty() ? current.stationId : cmd.stationId;
        String nextStationLabel = cmd.stationLabel != null ? cmd.stationLabel : current.stationLabel;
        String nextGameTitle = cmd.gameTitle != null ? cmd.gameTitle : current.gameTitle;
        String nextCafeName = cmd.cafeName != null ? cmd.cafeName : current.cafeName;
        String nextDistrict = cmd.district != null ? cmd.district : current.district;
        long nextStationVer = Math.max(current.stationStateVersion, cmd.stationStateVersion);

        SessionState.Snapshot next = null;
        String reason = "Transition applied";

        switch (cmd.commandType) {
            case "SHOW_EXPIRY":
            case "EXIT_HDMI": {
                SessionState prevForIdentify = SessionState.EXPIRED_LOCK;
                next = new SessionState.Snapshot(
                        current.state == SessionState.OWNER_INTERACTION ? SessionState.OWNER_INTERACTION : SessionState.EXPIRED_LOCK,
                        current.state == SessionState.OWNER_INTERACTION ? prevForIdentify : SessionState.EXPIRED_LOCK,
                        nextStationId,
                        nextStationLabel,
                        cmd.sessionId.isEmpty() ? current.sessionId : cmd.sessionId,
                        nextGameTitle,
                        Math.max(current.sessionVersion, cmd.sessionVersion),
                        nextStationVer,
                        0L,
                        cmd.commandId,
                        nextCafeName,
                        nextDistrict,
                        current.identifyMessage,
                        current.identifyDurationMs,
                        nowMs
                );
                reason = "Entered EXPIRED_LOCK";
                break;
            }
            case "OWNER_UNLOCK": {
                next = new SessionState.Snapshot(
                        SessionState.READY,
                        SessionState.READY,
                        nextStationId,
                        nextStationLabel,
                        "",
                        "",
                        Math.max(current.sessionVersion, cmd.sessionVersion),
                        nextStationVer,
                        0L,
                        cmd.commandId,
                        nextCafeName,
                        nextDistrict,
                        "",
                        8000L,
                        nowMs
                );
                reason = "Unlocked to READY by owner";
                break;
            }
            case "ACTIVATE_SESSION":
            case "SYNC_SESSION": {
                if (cmd.sessionActive && !cmd.sessionId.isEmpty()) {
                    // Direct transition into ACTIVE (even from EXPIRED_LOCK, without brief READY gap).
                    next = new SessionState.Snapshot(
                            SessionState.ACTIVE,
                            SessionState.ACTIVE,
                            nextStationId,
                            nextStationLabel,
                            cmd.sessionId,
                            nextGameTitle,
                            Math.max(current.sessionVersion, cmd.sessionVersion),
                            nextStationVer,
                            cmd.expiresAtEpochMs,
                            cmd.commandId,
                            nextCafeName,
                            nextDistrict,
                            "",
                            8000L,
                            nowMs
                    );
                    reason = "Session ACTIVE";
                } else {
                    // Non-active sync (e.g. future booking) MUST NOT unlock EXPIRED_LOCK.
                    if (current.state == SessionState.EXPIRED_LOCK
                            || (current.state == SessionState.OWNER_INTERACTION && current.previousState == SessionState.EXPIRED_LOCK)) {
                        return new Result(false, "FAILED", "Inactive booking cannot unlock EXPIRED_LOCK", current);
                    }
                    next = new SessionState.Snapshot(
                            SessionState.READY,
                            SessionState.READY,
                            nextStationId,
                            nextStationLabel,
                            "",
                            "",
                            Math.max(current.sessionVersion, cmd.sessionVersion),
                            nextStationVer,
                            0L,
                            cmd.commandId,
                            nextCafeName,
                            nextDistrict,
                            "",
                            8000L,
                            nowMs
                    );
                    reason = "Synced to READY";
                }
                break;
            }
            case "RESET_READY": {
                if (current.state == SessionState.EXPIRED_LOCK
                        || (current.state == SessionState.OWNER_INTERACTION && current.previousState == SessionState.EXPIRED_LOCK)) {
                    return new Result(false, "FAILED", "RESET_READY cannot bypass EXPIRED_LOCK; use OWNER_UNLOCK", current);
                }
                next = new SessionState.Snapshot(
                        SessionState.READY,
                        SessionState.READY,
                        nextStationId,
                        nextStationLabel,
                        "",
                        "",
                        Math.max(current.sessionVersion, cmd.sessionVersion),
                        nextStationVer,
                        0L,
                        cmd.commandId,
                        nextCafeName,
                        nextDistrict,
                        "",
                        8000L,
                        nowMs
                );
                reason = "Reset to READY";
                break;
            }
            case "SHOW_WARNING": {
                // OWNER_INTERACTION preserves exact previousState (never unlocks EXPIRED_LOCK).
                SessionState restoreTarget = current.state == SessionState.OWNER_INTERACTION
                        ? current.previousState
                        : current.state;
                String msg = cmd.message.isEmpty() ? nextStationLabel : cmd.message;
                next = new SessionState.Snapshot(
                        SessionState.OWNER_INTERACTION,
                        restoreTarget,
                        nextStationId,
                        nextStationLabel,
                        current.sessionId,
                        nextGameTitle,
                        current.sessionVersion,
                        nextStationVer,
                        current.expiresAtEpochMs,
                        cmd.commandId,
                        nextCafeName,
                        nextDistrict,
                        msg,
                        cmd.durationMs,
                        nowMs
                );
                reason = "Entered OWNER_INTERACTION";
                break;
            }
            default:
                return new Result(false, "FAILED", "Unsupported commandType: " + cmd.commandType, current);
        }

        current = next;
        store.saveSnapshot(current);
        if (!cmd.commandId.isEmpty()) {
            store.markCommandProcessed(cmd.commandId);
        }
        return new Result(true, "APP_STATE_CONFIRMED", reason, current);
    }

    public synchronized SessionState.Snapshot restoreAfterIdentify() {
        if (current.state != SessionState.OWNER_INTERACTION) {
            return current;
        }
        SessionState target = current.previousState == SessionState.OWNER_INTERACTION
                ? SessionState.READY
                : current.previousState;
        current = current.withState(target, target);
        store.saveSnapshot(current);
        return current;
    }
}

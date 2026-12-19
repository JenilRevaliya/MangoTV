package com.gathin.tvhome.rooster;

import org.json.JSONException;
import org.json.JSONObject;

public enum SessionState {
    READY,
    ACTIVE,
    EXPIRED_LOCK,
    OWNER_INTERACTION,
    RECOVERING,
    UNAVAILABLE;

    public static SessionState fromString(String raw, SessionState fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return SessionState.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    public static final class Snapshot {
        public final SessionState state;
        public final SessionState previousState;
        public final String stationId;
        public final String stationLabel;
        public final String sessionId;
        public final String gameTitle;
        public final long sessionVersion;
        public final long stationStateVersion;
        public final long expiresAtEpochMs;
        public final String lastCommandId;
        public final String cafeName;
        public final String district;
        public final String identifyMessage;
        public final long identifyDurationMs;
        public final long updatedAtEpochMs;

        public Snapshot(
                SessionState state,
                SessionState previousState,
                String stationId,
                String stationLabel,
                String sessionId,
                String gameTitle,
                long sessionVersion,
                long stationStateVersion,
                long expiresAtEpochMs,
                String lastCommandId,
                String cafeName,
                String district,
                String identifyMessage,
                long identifyDurationMs,
                long updatedAtEpochMs
        ) {
            this.state = state;
            this.previousState = previousState;
            this.stationId = stationId == null ? "" : stationId;
            this.stationLabel = stationLabel == null ? "Station" : stationLabel;
            this.sessionId = sessionId == null ? "" : sessionId;
            this.gameTitle = gameTitle == null ? "" : gameTitle;
            this.sessionVersion = sessionVersion;
            this.stationStateVersion = stationStateVersion;
            this.expiresAtEpochMs = expiresAtEpochMs;
            this.lastCommandId = lastCommandId == null ? "" : lastCommandId;
            this.cafeName = cafeName == null ? "Play Rooster" : cafeName;
            this.district = district == null ? "" : district;
            this.identifyMessage = identifyMessage == null ? "" : identifyMessage;
            this.identifyDurationMs = identifyDurationMs <= 0 ? 8000L : identifyDurationMs;
            this.updatedAtEpochMs = updatedAtEpochMs;
        }

        public static Snapshot initial() {
            return new Snapshot(
                    SessionState.READY,
                    SessionState.READY,
                    "",
                    "Station",
                    "",
                    "",
                    0L,
                    0L,
                    0L,
                    "",
                    "Play Rooster",
                    "",
                    "",
                    8000L,
                    System.currentTimeMillis()
            );
        }

        public Snapshot withState(SessionState nextState, SessionState nextPrevious) {
            return new Snapshot(
                    nextState,
                    nextPrevious,
                    stationId,
                    stationLabel,
                    sessionId,
                    gameTitle,
                    sessionVersion,
                    stationStateVersion,
                    expiresAtEpochMs,
                    lastCommandId,
                    cafeName,
                    district,
                    identifyMessage,
                    identifyDurationMs,
                    System.currentTimeMillis()
            );
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("state", state.name());
                obj.put("previousState", previousState.name());
                obj.put("stationId", stationId);
                obj.put("stationLabel", stationLabel);
                obj.put("sessionId", sessionId);
                obj.put("gameTitle", gameTitle);
                obj.put("sessionVersion", sessionVersion);
                obj.put("stationStateVersion", stationStateVersion);
                obj.put("expiresAtEpochMs", expiresAtEpochMs);
                obj.put("lastCommandId", lastCommandId);
                obj.put("cafeName", cafeName);
                obj.put("district", district);
                obj.put("identifyMessage", identifyMessage);
                obj.put("identifyDurationMs", identifyDurationMs);
                obj.put("updatedAtEpochMs", updatedAtEpochMs);
            } catch (JSONException ignored) {}
            return obj;
        }

        public static Snapshot fromJson(String raw) {
            if (raw == null || raw.trim().isEmpty()) return initial();
            try {
                JSONObject obj = new JSONObject(raw);
                SessionState st = SessionState.fromString(obj.optString("state"), SessionState.READY);
                SessionState prev = SessionState.fromString(obj.optString("previousState"), SessionState.READY);
                return new Snapshot(
                        st,
                        prev,
                        obj.optString("stationId", ""),
                        obj.optString("stationLabel", "Station"),
                        obj.optString("sessionId", ""),
                        obj.optString("gameTitle", ""),
                        obj.optLong("sessionVersion", 0L),
                        obj.optLong("stationStateVersion", 0L),
                        obj.optLong("expiresAtEpochMs", 0L),
                        obj.optString("lastCommandId", ""),
                        obj.optString("cafeName", "Play Rooster"),
                        obj.optString("district", ""),
                        obj.optString("identifyMessage", ""),
                        obj.optLong("identifyDurationMs", 8000L),
                        obj.optLong("updatedAtEpochMs", System.currentTimeMillis())
                );
            } catch (JSONException ignored) {
                return initial();
            }
        }
    }
}

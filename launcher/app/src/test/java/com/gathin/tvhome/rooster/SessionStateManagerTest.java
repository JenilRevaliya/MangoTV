package com.gathin.tvhome.rooster;

import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class SessionStateManagerTest {

    private static final class InMemoryStore implements SessionStateManager.StateStore {
        private SessionState.Snapshot snap = SessionState.Snapshot.initial();
        private final Set<String> processed = new HashSet<>();

        @Override
        public SessionState.Snapshot loadSnapshot() {
            return snap;
        }

        @Override
        public void saveSnapshot(SessionState.Snapshot snapshot) {
            this.snap = snapshot;
        }

        @Override
        public boolean hasProcessedCommand(String commandId) {
            return processed.contains(commandId);
        }

        @Override
        public void markCommandProcessed(String commandId) {
            processed.add(commandId);
        }
    }

    @Test
    public void expiryLockCannotBeBypassedByFutureBookingOrResetReadyOrIdentify() {
        InMemoryStore store = new InMemoryStore();
        SessionStateManager mgr = new SessionStateManager(store);

        // 1. Activate session v1
        SessionStateManager.Result active = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-1", "ACTIVATE_SESSION", "st-1", "PS5-01", "sess-1", "FC 25", 1, 1,
                200_000L, 0L, "D Zone", "Ahmedabad", "", 0L, true
        ), 100_000L);
        assertTrue(active.accepted);
        assertEquals(SessionState.ACTIVE, active.snapshot.state);

        // 2. Expire session v2 -> EXPIRED_LOCK
        SessionStateManager.Result expired = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-2", "SHOW_EXPIRY", "st-1", "PS5-01", "sess-1", "FC 25", 2, 2,
                0L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 101_000L);
        assertTrue(expired.accepted);
        assertEquals(SessionState.EXPIRED_LOCK, expired.snapshot.state);

        // 3. Future booking (sessionActive=false) MUST NOT unlock EXPIRED_LOCK
        SessionStateManager.Result futureBooking = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-3", "SYNC_SESSION", "st-1", "PS5-01", "sess-future", "GTA V", 1, 3,
                300_000L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 102_000L);
        assertFalse(futureBooking.accepted);
        assertEquals(SessionState.EXPIRED_LOCK, mgr.getSnapshot().state);

        // 4. RESET_READY MUST NOT bypass EXPIRED_LOCK
        SessionStateManager.Result resetAttempt = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-4", "RESET_READY", "st-1", "PS5-01", "", "", 0, 3,
                0L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 103_000L);
        assertFalse(resetAttempt.accepted);
        assertEquals(SessionState.EXPIRED_LOCK, mgr.getSnapshot().state);

        // 5. Identify (OWNER_INTERACTION) must restore EXPIRED_LOCK when finished
        SessionStateManager.Result identify = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-5", "SHOW_WARNING", "st-1", "PS5-01", "", "", 0, 3,
                0L, 0L, "D Zone", "Ahmedabad", "PS5-01", 8000L, false
        ), 104_000L);
        assertTrue(identify.accepted);
        assertEquals(SessionState.OWNER_INTERACTION, identify.snapshot.state);
        assertEquals(SessionState.EXPIRED_LOCK, identify.snapshot.previousState);
        SessionState.Snapshot restored = mgr.restoreAfterIdentify();
        assertEquals(SessionState.EXPIRED_LOCK, restored.state);

        // 6. Owner unlock transitions EXPIRED_LOCK -> READY (v4)
        SessionStateManager.Result unlocked = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-6", "OWNER_UNLOCK", "st-1", "PS5-01", "", "", 0, 4,
                0L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 105_000L);
        assertTrue(unlocked.accepted);
        assertEquals(SessionState.READY, unlocked.snapshot.state);

        // 7. Old expiry command (v2 < v4) MUST be rejected after owner unlock
        SessionStateManager.Result staleExpiry = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-7-old", "SHOW_EXPIRY", "st-1", "PS5-01", "sess-1", "FC 25", 2, 2,
                0L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 106_000L);
        assertFalse(staleExpiry.accepted);
        assertEquals(SessionState.READY, mgr.getSnapshot().state);
    }

    @Test
    public void activeReplacementSessionUnlocksExpiredLockDirectlyWithoutReadyGap() {
        InMemoryStore store = new InMemoryStore();
        SessionStateManager mgr = new SessionStateManager(store);

        mgr.applyCommand(new SessionStateManager.Command(
                "cmd-exp", "SHOW_EXPIRY", "st-1", "PS5-01", "sess-1", "FC 25", 1, 1,
                0L, 0L, "D Zone", "Ahmedabad", "", 0L, false
        ), 10_000L);
        assertEquals(SessionState.EXPIRED_LOCK, mgr.getSnapshot().state);

        SessionStateManager.Result nextActive = mgr.applyCommand(new SessionStateManager.Command(
                "cmd-new", "ACTIVATE_SESSION", "st-1", "PS5-01", "sess-2", "GTA V", 2, 2,
                999_000L, 0L, "D Zone", "Ahmedabad", "", 0L, true
        ), 11_000L);
        assertTrue(nextActive.accepted);
        assertEquals(SessionState.ACTIVE, nextActive.snapshot.state);
        assertEquals("sess-2", nextActive.snapshot.sessionId);
    }
}

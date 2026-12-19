package com.gathin.tvhome.rooster;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/**
 * Keystore AES-256-GCM encrypted local persistence for TV session state & anti-replay IDs.
 * Fails closed: if an encrypted snapshot is corrupted or tampered with, preserves safe defaults.
 */
public class LocalStateRepository implements SessionStateManager.StateStore {
    private static final String PREFS_NAME = "play_rooster_session_prefs";
    private static final String KEY_SNAPSHOT_ENC = "rooster_snapshot_enc_v1";
    private static final String KEY_SNAPSHOT_LEGACY = "rooster_snapshot_json";
    private static final String KEY_RECENT_CMDS = "rooster_recent_cmd_ids";
    private static final String FILE_NAME = "rooster_state.enc";
    private static final int MAX_RECENT_COMMANDS = 256;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final SecureDeviceStore secureStore;

    public LocalStateRepository(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.secureStore = new SecureDeviceStore(this.appContext);
    }

    public synchronized SessionState.Snapshot loadSnapshot() {
        String enc = prefs.getString(KEY_SNAPSHOT_ENC, null);
        String raw = null;
        if (enc != null && !enc.isEmpty()) {
            raw = secureStore.decrypt(enc);
        }
        if (raw == null || raw.isEmpty()) {
            String fileEnc = readMirrorFile();
            if (fileEnc != null) {
                raw = secureStore.decrypt(fileEnc);
            }
        }
        // Migrate legacy plaintext snapshot if present
        if (raw == null || raw.isEmpty()) {
            String legacy = prefs.getString(KEY_SNAPSHOT_LEGACY, null);
            if (legacy != null && !legacy.trim().isEmpty()) {
                raw = legacy;
                prefs.edit().remove(KEY_SNAPSHOT_LEGACY).apply();
            }
        }
        SessionState.Snapshot snap = SessionState.Snapshot.fromJson(raw);
        if (snap.state == SessionState.OWNER_INTERACTION) {
            return snap.withState(snap.previousState, snap.previousState);
        }
        return snap;
    }

    public synchronized void saveSnapshot(SessionState.Snapshot snapshot) {
        String json = snapshot.toJson().toString();
        String enc = secureStore.encrypt(json);
        if (enc != null) {
            prefs.edit()
                    .putString(KEY_SNAPSHOT_ENC, enc)
                    .remove(KEY_SNAPSHOT_LEGACY)
                    .commit();
            writeMirrorFile(enc);
        }
    }

    public synchronized boolean hasProcessedCommand(String commandId) {
        if (commandId == null || commandId.trim().isEmpty()) return false;
        return loadRecentCommandIds().contains(commandId.trim());
    }

    public synchronized void markCommandProcessed(String commandId) {
        if (commandId == null || commandId.trim().isEmpty()) return;
        String clean = commandId.trim();
        List<String> recent = loadRecentCommandIds();
        recent.remove(clean);
        recent.add(clean);
        while (recent.size() > MAX_RECENT_COMMANDS) {
            recent.remove(0);
        }
        prefs.edit().putString(KEY_RECENT_CMDS, new JSONArray(recent).toString()).commit();
    }

    private List<String> loadRecentCommandIds() {
        List<String> out = new ArrayList<>();
        String raw = prefs.getString(KEY_RECENT_CMDS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String item = arr.optString(i, "");
                if (!item.isEmpty()) out.add(item);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private String readMirrorFile() {
        File f = new File(appContext.getFilesDir(), FILE_NAME);
        if (!f.exists() || f.length() <= 0 || f.length() > 131072) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int read = in.read(buf);
            if (read <= 0) return null;
            return new String(buf, 0, read, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void writeMirrorFile(String content) {
        File tmp = new File(appContext.getFilesDir(), FILE_NAME + ".tmp");
        File target = new File(appContext.getFilesDir(), FILE_NAME);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (Exception ignored) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(target);
    }
}

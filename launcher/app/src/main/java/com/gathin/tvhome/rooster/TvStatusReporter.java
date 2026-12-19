package com.gathin.tvhome.rooster;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Reports TV state strictly to internal app storage and (in debug builds only) Logcat.
 * Never leaks sessionId, stationId, or capabilities to world-readable external storage.
 */
public class TvStatusReporter {
    private static final String TAG = "RoosterStatus";
    private static final String STATUS_FILE = "rooster_status.json";

    private final Context appContext;
    private final TvCapabilityManager capabilityManager;
    private final boolean isDebuggable;

    public TvStatusReporter(Context context) {
        this.appContext = context.getApplicationContext();
        this.capabilityManager = new TvCapabilityManager(this.appContext);
        this.isDebuggable = (appContext.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    public void publish(SessionState.Snapshot snapshot, String displayEvidence) {
        try {
            JSONObject status = new JSONObject();
            status.put("packageName", appContext.getPackageName());
            status.put("state", snapshot.state.name());
            status.put("previousState", snapshot.previousState.name());
            status.put("stationId", snapshot.stationId);
            status.put("stationLabel", snapshot.stationLabel);
            status.put("sessionVersion", snapshot.sessionVersion);
            status.put("stationStateVersion", snapshot.stationStateVersion);
            status.put("displayEvidence", displayEvidence == null ? "" : displayEvidence);
            status.put("capabilities", capabilityManager.probeCapabilities());
            status.put("reportedAtEpochMs", System.currentTimeMillis());

            String json = status.toString();
            if (isDebuggable) {
                Log.i(TAG, "[ROOSTER_STATUS] state=" + snapshot.state.name() + " evidence=" + displayEvidence);
            }
            writeFile(new File(appContext.getFilesDir(), STATUS_FILE), json);
        } catch (Exception ignored) {}
    }

    private void writeFile(File target, String content) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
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

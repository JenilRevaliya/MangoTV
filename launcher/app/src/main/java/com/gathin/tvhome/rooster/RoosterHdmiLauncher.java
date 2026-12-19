package com.gathin.tvhome.rooster;

import android.content.Context;
import android.content.Intent;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.media.tv.TvContract;
import android.net.Uri;
import android.util.Log;
import java.util.List;

/**
 * Hardware-verified HDMI passthrough resolver & launcher for Android TV / TCL Google TV.
 *
 * Resolution priority (most gaming cafes plug a single PS5 into one HDMI port):
 *  1. Saved previously used HDMI input ID (if still registered by TvInputManager)
 *  2. First connected TYPE_HDMI input (INPUT_STATE_CONNECTED)
 *  3. First available TYPE_HDMI input
 *
 * Uses strictly public Android TV Input Framework APIs (no hidden/system calls).
 */
public final class RoosterHdmiLauncher {
    private static final String TAG = "RoosterHdmi";

    private RoosterHdmiLauncher() {}

    public static String resolveBestHdmiInputId(Context context, SecureDeviceStore store, String requestedInputId) {
        TvInputManager tim = (TvInputManager) context.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return "";

        List<TvInputInfo> inputs;
        try {
            inputs = tim.getTvInputList();
        } catch (Exception e) {
            Log.w(TAG, "Failed to query TvInputManager: " + e.getMessage());
            return "";
        }
        if (inputs == null || inputs.isEmpty()) return "";

        String saved = store != null ? store.getSelectedHdmiInputId() : "";
        String firstConnected = "";
        String firstAnyHdmi = "";
        boolean requestedExists = false;
        boolean savedExists = false;

        for (TvInputInfo info : inputs) {
            if (info == null || info.getType() != TvInputInfo.TYPE_HDMI) continue;
            String id = info.getId();
            if (id == null || id.isEmpty()) continue;

            if (requestedInputId != null && !requestedInputId.isEmpty() && requestedInputId.equals(id)) {
                requestedExists = true;
            }
            if (saved != null && !saved.isEmpty() && saved.equals(id)) {
                savedExists = true;
            }
            if (firstAnyHdmi.isEmpty()) {
                firstAnyHdmi = id;
            }
            if (firstConnected.isEmpty()) {
                try {
                    if (tim.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED) {
                        firstConnected = id;
                    }
                } catch (Exception ignored) {}
            }
        }

        if (requestedExists) return requestedInputId;
        if (savedExists) return saved;
        if (!firstConnected.isEmpty()) return firstConnected;
        return firstAnyHdmi;
    }

    /**
     * Switches the TV to the previously used HDMI input (or single connected/available HDMI port).
     * Persists the resolved input ID so future unlocks return to the exact same console port.
     */
    public static boolean launchLastOrDefaultHdmi(Context context, SecureDeviceStore store, String requestedInputId) {
        String inputId = resolveBestHdmiInputId(context, store, requestedInputId);
        if (inputId == null || inputId.isEmpty()) {
            Log.w(TAG, "No HDMI passthrough input found on this TV.");
            return false;
        }
        try {
            if (store != null) {
                store.setSelectedHdmiInputId(inputId);
            }
            Uri passthroughUri = TvContract.buildChannelUriForPassthroughInput(inputId);
            Intent viewHdmi = new Intent(Intent.ACTION_VIEW, passthroughUri);
            viewHdmi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(viewHdmi);
            Log.i(TAG, "Launched HDMI passthrough input: " + inputId);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Failed to launch HDMI input " + inputId + ": " + e.getMessage());
            return false;
        }
    }
}

package com.gathin.tvhome.rooster;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Device Owner / Device Admin receiver for Play Rooster kiosk enforcement on TCL Google TV.
 * Provision on a freshly wiped TV (no Google accounts) via:
 *   adb shell dpm set-device-owner com.gathin.tvhome/.rooster.RoosterDeviceAdminReceiver
 */
public class RoosterDeviceAdminReceiver extends DeviceAdminReceiver {
    private static final String TAG = "RoosterAdmin";

    @Override
    public void onEnabled(Context context, Intent intent) {
        Log.i(TAG, "Play Rooster Device Admin enabled.");
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Log.w(TAG, "Play Rooster Device Admin disabled.");
    }
}

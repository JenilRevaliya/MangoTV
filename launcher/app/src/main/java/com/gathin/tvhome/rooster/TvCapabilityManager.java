package com.gathin.tvhome.rooster;

import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Honest hardware & OS capability probe for Play Rooster TV enforcement.
 * Never reports HDMI locking or LockTask kiosk as SUPPORTED unless verified at runtime.
 */
public class TvCapabilityManager {
    private final Context context;
    private final SecureDeviceStore secureStore;

    public TvCapabilityManager(Context context) {
        this.context = context.getApplicationContext();
        this.secureStore = new SecureDeviceStore(this.context);
    }

    public boolean isDeviceOwner() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isDeviceOwnerApp(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isLockTaskPermitted() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isLockTaskPermitted(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isDefaultHomeLauncher() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo info = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return info != null && info.activityInfo != null
                    && context.getPackageName().equals(info.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    public ComponentName getAdminComponent() {
        return new ComponentName(context, RoosterDeviceAdminReceiver.class);
    }

    public JSONObject probeCapabilities() {
        JSONObject root = new JSONObject();
        try {
            root.put("manufacturer", Build.MANUFACTURER);
            root.put("model", Build.MODEL);
            root.put("supportedAndroidVersion", Build.VERSION.RELEASE);
            root.put("sdkInt", Build.VERSION.SDK_INT);
            root.put("firmwareFingerprint", Build.FINGERPRINT);

            TvInputManager tim = (TvInputManager) context.getSystemService(Context.TV_INPUT_SERVICE);
            JSONArray hdmiList = new JSONArray();
            boolean hasHdmi = false;
            if (tim != null) {
                List<TvInputInfo> infos = tim.getTvInputList();
                if (infos != null) {
                    for (TvInputInfo info : infos) {
                        if (info.isPassthroughInput() && info.getType() == TvInputInfo.TYPE_HDMI) {
                            hasHdmi = true;
                            JSONObject h = new JSONObject();
                            h.put("id", info.getId());
                            CharSequence lbl = info.loadLabel(context);
                            h.put("label", lbl != null ? lbl.toString() : "HDMI");
                            h.put("state", tim.getInputState(info.getId()));
                            hdmiList.put(h);
                        }
                    }
                }
            }
            root.put("hdmiInputsDetected", hasHdmi);
            root.put("hdmiInputs", hdmiList);

            // Honest verdict: only SUPPORTED after Milestone 1 PoC verifies TvView tune + lock on this exact firmware
            String storedVerdict = secureStore.getHdmiPocVerdict();
            String storedFp = secureStore.getHdmiPocFingerprint();
            boolean verifiedForThisFirmware = Build.FINGERPRINT.equals(storedFp)
                    && "VERIFIED_TVVIEW_LOCK".equals(storedVerdict);
            if (!hasHdmi) {
                root.put("hdmiSwitchSupported", "UNSUPPORTED");
            } else if (verifiedForThisFirmware) {
                root.put("hdmiSwitchSupported", "SUPPORTED");
            } else if ("UNSUPPORTED_HDMI_LOCK".equals(storedVerdict) && Build.FINGERPRINT.equals(storedFp)) {
                root.put("hdmiSwitchSupported", "UNSUPPORTED");
            } else {
                root.put("hdmiSwitchSupported", "UNVERIFIED");
            }
            root.put("hdmiPocVerdict", storedVerdict);
            root.put("hdmiPocLatencyMs", secureStore.getHdmiPocLatencyMs());

            boolean canOverlay = Settings.canDrawOverlays(context);
            root.put("overlaySupported", canOverlay ? "PERMISSION_GRANTED" : "REQUIRES_PERMISSION");
            root.put("overlayOverHdmiVerified", "NOT_RECOMMENDED");
            root.put("appForegroundLaunchSupported", "SUPPORTED");

            boolean deviceOwner = isDeviceOwner();
            boolean lockTaskAllowed = isLockTaskPermitted();
            boolean defaultHome = isDefaultHomeLauncher();
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            root.put("isDeviceOwner", deviceOwner);
            root.put("isDefaultHome", defaultHome);
            root.put("lockTaskSupported", (am != null && (deviceOwner || lockTaskAllowed)) ? "SUPPORTED" : "REQUIRES_DEVICE_OWNER");
            root.put("kioskMode", deviceOwner ? "DEVICE_OWNER" : (defaultHome ? "DEFAULT_HOME" : "UNPRIVILEGED"));

            boolean hasLeanback = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
            root.put("remoteInputRestrictionSupported", (hasLeanback && deviceOwner) ? "SUPPORTED" : "PARTIAL");

            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            root.put("powerStateObservable", pm != null ? "SUPPORTED" : "UNSUPPORTED");
            root.put("wakeSupported", pm != null ? "SUPPORTED" : "UNKNOWN");
            root.put("sleepSupported", "UNKNOWN");
            root.put("backgroundRecoverySupported", (deviceOwner || defaultHome) ? "SUPPORTED" : "PARTIAL");
        } catch (Exception ignored) {}
        return root;
    }
}

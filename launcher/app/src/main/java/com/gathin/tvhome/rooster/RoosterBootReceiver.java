package com.gathin.tvhome.rooster;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import com.gathin.tvhome.MainActivity;

public class RoosterBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }
        try {
            Intent cloudSvc = new Intent(context, RoosterCloudService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(cloudSvc);
            } else {
                context.startService(cloudSvc);
            }
        } catch (Exception ignored) {}
        LocalStateRepository repo = new LocalStateRepository(context);
        SessionState.Snapshot snap = repo.loadSnapshot();
        if (snap.state == SessionState.EXPIRED_LOCK || snap.state == SessionState.ACTIVE) {
            Intent launch = new Intent(context, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            launch.putExtra("commandType", "RESTORE_LOCK");
            try {
                context.startActivity(launch);
            } catch (Exception ignored) {}
        }
    }
}

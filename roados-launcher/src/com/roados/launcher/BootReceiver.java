package com.roados.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * Starts RoadOS redesigned Apple Dock overlay automatically on head unit boot.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Settings.canDrawOverlays(context)) {
            Intent svc = new Intent(context, DockOverlayService.class);
            context.startForegroundService(svc);
        }
    }
}

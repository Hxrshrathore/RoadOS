package com.roados.obd;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Starts RoadObdService automatically when the head unit finishes booting.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Intent svc = new Intent(context, RoadObdService.class);
        context.startForegroundService(svc);
    }
}

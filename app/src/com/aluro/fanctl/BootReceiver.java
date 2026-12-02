package com.aluro.fanctl;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Starts the foreground fan service after boot, but only when the owner has
 * enabled AUTO. Every failure is swallowed: a broken boot receiver must never
 * prevent the head unit from finishing its boot sequence.
 */
public final class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "AluroFanBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        try {
            Prefs prefs = new Prefs(context);
            if (!prefs.enabled()) {
                return;
            }
            Intent service = new Intent(context, FanService.class);
            service.setAction(FanService.ACTION_START);
            context.startForegroundService(service);
        } catch (Throwable throwable) {
            Log.w(TAG, "could not start FanService after boot", throwable);
        }
    }
}

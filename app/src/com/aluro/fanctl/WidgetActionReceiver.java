package com.aluro.fanctl;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Non-exported receiver for the home-screen widget's own actions.
 *
 * <p>The widget click is delivered by a {@link android.app.PendingIntent} that
 * explicitly targets this component. A {@code PendingIntent} is sent with the
 * identity of the application that created it, so the system can deliver the
 * broadcast to this non-exported receiver on Android 10 (and later). Arbitrary
 * applications cannot send a direct broadcast to it; only the widget host can
 * fire the immutable click {@code PendingIntent}, and it cannot retarget or
 * rewrite it ({@code FLAG_IMMUTABLE}).</p>
 *
 * <p>Only {@link FanWidgetProvider#ACTION_CYCLE_PRESET} is accepted and every
 * other action is ignored. Moving the action out of the exported
 * {@link FanWidgetProvider} is deliberate: the provider must stay exported for
 * the system {@code APPWIDGET_UPDATE} broadcast, but an arbitrary application
 * must not be able to change the user's preset by sending a direct broadcast to
 * the provider.</p>
 */
public final class WidgetActionReceiver extends BroadcastReceiver {

    private static final String TAG = "AluroFanWidgetAction";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!FanWidgetProvider.ACTION_CYCLE_PRESET.equals(intent.getAction())) {
            return;
        }
        try {
            FanWidgetProvider.cyclePreset(context);
        } catch (Throwable throwable) {
            Log.w(TAG, "widget action failed", throwable);
        }
    }
}

package com.aluro.fanctl;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Invisible entry point for automation apps (Tasker, MacroDroid, ...).
 *
 * <p>The component is exported so an external automation app can start the fan
 * control without launching a UI. Because it is exported, it accepts only START
 * and the two manual controls through
 * {@link ServicePolicy#headlessAction(String)}; destructive commands are
 * downgraded to START. It starts the foreground service and finishes
 * immediately; the {@code Theme.NoDisplay} theme guarantees no visual artifact
 * and {@code noHistory}/{@code excludeFromRecents} keep the task list clean.</p>
 */
public final class HeadlessActivity extends Activity {

    private static final String TAG = "AluroFanHeadless";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            String action = null;
            Intent incoming = getIntent();
            if (incoming != null) {
                action = incoming.getAction();
            }
            Intent service = new Intent(this, FanService.class);
            service.setAction(ServicePolicy.headlessAction(action));
            startForegroundService(service);
        } catch (Throwable throwable) {
            Log.w(TAG, "could not start FanService", throwable);
        } finally {
            finish();
        }
    }
}

package com.aluro.fanctl;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.RemoteViews;

import java.util.Locale;

/**
 * Compact 2×1 home-screen widget (resizable down to 1×1).
 *
 * <p>The widget shows the smoothed SoC temperature, a coloured fan indicator
 * and the current preset. Tapping it cycles the preset through the
 * non-exported {@link WidgetActionReceiver}: this provider stays exported only
 * because the system delivers {@code APPWIDGET_UPDATE} to it. It never uses
 * {@code updatePeriodMillis} alarms: the foreground service calls
 * {@link #refreshFromService(Context)} after each tick, and the widget only
 * rebuilds its RemoteViews when the visible state actually changes.</p>
 */
public final class FanWidgetProvider extends AppWidgetProvider {

    private static final String TAG = "AluroFanWidget";

    /**
     * Broadcast action used by the widget click to cycle the preset. It is
     * handled by {@link WidgetActionReceiver}, never by this exported provider.
     */
    public static final String ACTION_CYCLE_PRESET =
            "com.aluro.fanctl.action.WIDGET_CYCLE_PRESET";

    private static final int REQUEST_CYCLE = 11;
    private static final int DEFAULT_MIN_WIDTH_DP = 110;
    private static final long MIN_FRESH_WINDOW_MS = 120000L;

    private static final int PENDING_INTENT_FLAGS =
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

    /** Last state rendered from the service, used to skip duplicate updates. */
    private static volatile String lastServiceKey = "";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager,
                         int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) {
            return;
        }
        for (int appWidgetId : appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId);
        }
        lastServiceKey = buildStateKey(context);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context,
                                          AppWidgetManager appWidgetManager,
                                          int appWidgetId,
                                          Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId,
                newOptions);
        if (context != null && appWidgetManager != null) {
            updateWidget(context, appWidgetManager, appWidgetId);
        }
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    /**
     * Cycles to the next preset, asks the running service to reload its
     * settings and repaints every widget instance.
     *
     * <p>Package-private on purpose: the only caller is the non-exported
     * {@link WidgetActionReceiver}. Keeping the action out of the exported
     * provider means an arbitrary application cannot flip the preset by
     * broadcasting directly to that provider.</p>
     */
    static void cyclePreset(Context context) {
        try {
            Prefs prefs = new Prefs(context);
            prefs.setPreset(nextPreset(prefs.preset()));
            notifyService(context);
            refreshAll(context);
        } catch (Throwable throwable) {
            Log.w(TAG, "preset cycling failed", throwable);
        }
    }

    private static FanControllerEngine.Preset nextPreset(
            FanControllerEngine.Preset current) {
        if (current == null) {
            return FanControllerEngine.Preset.STANDARD;
        }
        switch (current) {
            case QUIET:
                return FanControllerEngine.Preset.STANDARD;
            case STANDARD:
                return FanControllerEngine.Preset.SUMMER;
            case SUMMER:
                return FanControllerEngine.Preset.CUSTOM;
            case CUSTOM:
            default:
                return FanControllerEngine.Preset.QUIET;
        }
    }

    /**
     * Asks a running service to re-read the settings through its registered
     * receiver. A package-scoped broadcast is used instead of startService so
     * the widget never trips the background-service restrictions.
     */
    private static void notifyService(Context context) {
        try {
            Intent intent = new Intent(FanService.ACTION_RELOAD_SETTINGS);
            intent.setPackage(context.getPackageName());
            context.sendBroadcast(intent);
        } catch (Throwable throwable) {
            Log.w(TAG, "settings broadcast failed", throwable);
        }
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    /**
     * Rebuilds every widget instance. Safe to call from any thread; the
     * foreground service calls it after publishing a new status snapshot.
     */
    public static void refreshAll(Context context) {
        if (context == null) {
            return;
        }
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName provider = new ComponentName(context,
                    FanWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(provider);
            for (int appWidgetId : ids) {
                updateWidget(context, manager, appWidgetId);
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "widget refresh failed", throwable);
        }
    }

    /**
     * Service-tick entry point. The RemoteViews are only rebuilt when the
     * visible state (temperature, fan state, preset, connection) changed.
     */
    public static void refreshFromService(Context context) {
        if (context == null) {
            return;
        }
        String key = buildStateKey(context);
        if (key.equals(lastServiceKey)) {
            return;
        }
        lastServiceKey = key;
        refreshAll(context);
    }

    private static void updateWidget(Context context,
                                     AppWidgetManager manager,
                                     int appWidgetId) {
        try {
            FanService.Status status = FanService.getLastStatus();
            Prefs prefs = new Prefs(context);
            int minWidthDp = minWidthDp(manager, appWidgetId);
            boolean compact = WidgetSizePolicy.isCompact(minWidthDp);
            StatusPresentation.State presentation = presentation(status, prefs);
            int stateRes = StatusUiMap.badgeLabelRes(presentation.badge);
            int dotRes = StatusUiMap.dotResource(presentation.dot);
            String temperature = temperatureText(context, status, prefs);

            RemoteViews views = new RemoteViews(context.getPackageName(),
                    compact ? R.layout.widget_fan_compact
                            : R.layout.widget_fan);
            views.setTextViewText(R.id.widget_temp, temperature);
            views.setImageViewResource(R.id.widget_dot, dotRes);
            if (!compact) {
                views.setTextViewText(R.id.widget_preset,
                        context.getString(presetLabelRes(prefs.preset())));
            }
            views.setContentDescription(R.id.widget_root,
                    context.getString(R.string.widget_content_description,
                            temperature, context.getString(stateRes)));
            views.setOnClickPendingIntent(R.id.widget_root,
                    cyclePendingIntent(context));
            manager.updateAppWidget(appWidgetId, views);
        } catch (Throwable throwable) {
            Log.w(TAG, "widget update failed", throwable);
        }
    }

    private static int minWidthDp(AppWidgetManager manager, int appWidgetId) {
        try {
            Bundle options = manager.getAppWidgetOptions(appWidgetId);
            return options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,
                    DEFAULT_MIN_WIDTH_DP);
        } catch (Throwable ignored) {
            return DEFAULT_MIN_WIDTH_DP;
        }
    }

    private static StatusPresentation.State presentation(
            FanService.Status status, Prefs prefs) {
        boolean connected = status != null && status.connected
                && FanService.isRunning();
        boolean emergency = status != null && status.emergency;
        boolean accPaused = status != null && status.accPaused;
        boolean dataAvailable = status != null && !status.dataMissing
                && !Float.isNaN(status.tempC) && isFresh(status, prefs);
        boolean desiredOn = status != null && status.desiredOn;
        boolean actualOn = status != null && status.actualOn;
        boolean actualKnown = status != null && status.actualKnown;
        return StatusPresentation.evaluate(connected, emergency, accPaused,
                dataAvailable, desiredOn, actualOn, actualKnown,
                feedbackOf(status));
    }

    private static StatusPresentation.Feedback feedbackOf(
            FanService.Status status) {
        if (status == null || status.feedbackStatus == null) {
            return StatusPresentation.Feedback.UNKNOWN;
        }
        switch (status.feedbackStatus) {
            case CONFIRMED_ON:
                return StatusPresentation.Feedback.CONFIRMED_ON;
            case CONFIRMED_OFF:
                return StatusPresentation.Feedback.CONFIRMED_OFF;
            case SENT_ON:
                return StatusPresentation.Feedback.SENT_ON;
            case SENT_OFF:
                return StatusPresentation.Feedback.SENT_OFF;
            case UNKNOWN:
            default:
                return StatusPresentation.Feedback.UNKNOWN;
        }
    }

    private static boolean isFresh(FanService.Status status, Prefs prefs) {
        if (status == null || status.timestampMs <= 0L) {
            return false;
        }
        long maxAge = Math.max(MIN_FRESH_WINDOW_MS, prefs.interval() * 3000L);
        return System.currentTimeMillis() - status.timestampMs <= maxAge;
    }

    private static String temperatureText(Context context,
                                          FanService.Status status,
                                          Prefs prefs) {
        if (status == null || status.dataMissing || Float.isNaN(status.tempC)
                || !isFresh(status, prefs)) {
            return context.getString(R.string.value_unknown);
        }
        return context.getString(R.string.temperature_value_format,
                String.format(Locale.US, "%.0f", status.tempC));
    }

    private static int presetLabelRes(FanControllerEngine.Preset preset) {
        if (preset == null) {
            return R.string.preset_standard;
        }
        switch (preset) {
            case QUIET:
                return R.string.preset_quiet;
            case SUMMER:
                return R.string.preset_summer;
            case CUSTOM:
                return R.string.preset_custom;
            case STANDARD:
            default:
                return R.string.preset_standard;
        }
    }

    private static PendingIntent cyclePendingIntent(Context context) {
        // Explicit component + immutable flags: the broadcast is sent with this
        // app's identity, so the non-exported receiver accepts it. Arbitrary
        // apps cannot address that receiver directly; only the widget host can
        // fire this PendingIntent.
        Intent intent = new Intent(context, WidgetActionReceiver.class);
        intent.setAction(ACTION_CYCLE_PRESET);
        return PendingIntent.getBroadcast(context, REQUEST_CYCLE, intent,
                PENDING_INTENT_FLAGS);
    }

    private static String buildStateKey(Context context) {
        FanService.Status status = FanService.getLastStatus();
        Prefs prefs = new Prefs(context);
        StringBuilder builder = new StringBuilder(64);
        builder.append(FanService.isRunning() ? '1' : '0');
        builder.append('/').append((int) (status.tempC + 0.5f));
        builder.append('/').append(status.desiredOn ? '1' : '0');
        builder.append(status.actualOn ? '1' : '0');
        builder.append(status.actualKnown ? '1' : '0');
        builder.append(status.emergency ? '1' : '0');
        builder.append(status.accPaused ? '1' : '0');
        builder.append(status.dataMissing ? '1' : '0');
        builder.append(status.connected ? '1' : '0');
        builder.append(status.feedbackStatus == null
                ? '?' : status.feedbackStatus.name().charAt(0));
        builder.append('/').append(prefs.preset().name());
        builder.append('/').append(prefs.interval());
        return builder.toString();
    }
}

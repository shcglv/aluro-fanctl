package com.aluro.fanctl;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.util.Locale;

/**
 * Foreground fan-control service.
 *
 * <p>All sysfs reads and all {@code com.syu.ms} Binder work happen on a
 * dedicated background {@link HandlerThread}; the main thread only receives
 * lifecycle calls and publishes the notification. The UI consumes
 * {@link #getLastStatus()} (one smoothed temperature and the decision flags)
 * and {@link #getSessionStats()} for the graph.</p>
 */
public final class FanService extends Service {

    private static final String TAG = "AluroFanService";

    public static final String ACTION_START = ServicePolicy.ACTION_START;
    public static final String ACTION_MANUAL_ON = ServicePolicy.ACTION_MANUAL_ON;
    public static final String ACTION_MANUAL_OFF = ServicePolicy.ACTION_MANUAL_OFF;
    public static final String ACTION_STOP = ServicePolicy.ACTION_STOP;
    public static final String ACTION_RESET_MANUAL = ServicePolicy.ACTION_RESET_MANUAL;
    public static final String ACTION_TEST_5S = ServicePolicy.ACTION_TEST_5S;
    public static final String ACTION_RELOAD_SETTINGS =
            ServicePolicy.ACTION_RELOAD_SETTINGS;
    public static final String ACTION_ACC_OFF = ServicePolicy.ACTION_ACC_OFF;
    public static final String ACTION_ACC_ON = ServicePolicy.ACTION_ACC_ON;
    public static final String ACTION_SHUTDOWN = ServicePolicy.ACTION_SHUTDOWN;
    public static final String ACTION_SCREEN_ON = ServicePolicy.ACTION_SCREEN_ON;

    private static final String CHANNEL_CONTROL = "fan_control";
    private static final String CHANNEL_ALERT = "fan_alert";
    private static final int NOTIFICATION_ID = 42;
    private static final int ALERT_ID = 43;

    private static final int REQUEST_CONTENT = 1;
    private static final int REQUEST_MANUAL_ON = 2;
    private static final int REQUEST_MANUAL_OFF = 3;
    private static final int REQUEST_STOP = 4;

    private static final int PENDING_INTENT_FLAGS =
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

    /** Immutable UI snapshot published after every tick. */
    public static final class Status {
        public final float tempC;
        public final boolean dataMissing;
        public final boolean desiredOn;
        public final boolean actualOn;
        public final boolean actualKnown;
        public final boolean emergency;
        public final boolean watchdog;
        public final long manualRemainingMs;
        public final FanControllerEngine.ManualMode manualMode;
        public final FanControllerEngine.Reason reason;
        public final FanControllerEngine.Preset preset;
        public final int onTemp;
        public final int offTemp;
        public final int emergencyTemp;
        public final boolean connected;
        public final boolean callbackRegistered;
        public final boolean callbackRegistrationAttempted;
        public final boolean accPaused;
        public final MsIpc.FeedbackStatus feedbackStatus;
        public final long timestampMs;

        private Status(float tempC, boolean dataMissing, boolean desiredOn,
                       boolean actualOn, boolean actualKnown, boolean emergency,
                       boolean watchdog, long manualRemainingMs,
                       FanControllerEngine.ManualMode manualMode,
                       FanControllerEngine.Reason reason,
                       FanControllerEngine.Preset preset, int onTemp,
                       int offTemp, int emergencyTemp, boolean connected,
                       boolean callbackRegistered,
                       boolean callbackRegistrationAttempted,
                       boolean accPaused,
                       MsIpc.FeedbackStatus feedbackStatus, long timestampMs) {
            this.tempC = tempC;
            this.dataMissing = dataMissing;
            this.desiredOn = desiredOn;
            this.actualOn = actualOn;
            this.actualKnown = actualKnown;
            this.emergency = emergency;
            this.watchdog = watchdog;
            this.manualRemainingMs = manualRemainingMs;
            this.manualMode = manualMode;
            this.reason = reason;
            this.preset = preset;
            this.onTemp = onTemp;
            this.offTemp = offTemp;
            this.emergencyTemp = emergencyTemp;
            this.connected = connected;
            this.callbackRegistered = callbackRegistered;
            this.callbackRegistrationAttempted = callbackRegistrationAttempted;
            this.accPaused = accPaused;
            this.feedbackStatus = feedbackStatus;
            this.timestampMs = timestampMs;
        }

        private static Status unknown() {
            return new Status(Float.NaN, true, false, false, false, false, false,
                    0L, FanControllerEngine.ManualMode.NONE,
                    FanControllerEngine.Reason.INITIAL,
                    FanControllerEngine.Preset.STANDARD, 0, 0, 0, false,
                    false, false, false, MsIpc.FeedbackStatus.UNKNOWN, 0L);
        }
    }

    private static volatile Status lastStatus = Status.unknown();
    private static volatile SessionStats lastStats = new SessionStats();
    private static volatile boolean running;

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            final String action = intent.getAction();
            Handler workerHandler = worker;
            if (workerHandler != null) {
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        handleAction(action);
                    }
                });
            }
        }
    };

    private HandlerThread workerThread;
    private Handler worker;
    private Handler mainHandler;
    private Prefs prefs;
    private FanControllerEngine engine;
    private MsIpc ipc;
    private FanCommandGate gate;
    private SessionStats stats;
    private BroadcastReceiver registeredReceiver;
    private volatile boolean ticking;
    private volatile boolean destroyed;
    private volatile boolean foregroundStarted;
    private volatile boolean accPaused;
    private boolean testActive;
    private boolean testPreviousDesired;
    private boolean cooldownActive;
    private volatile boolean alertShown;
    private volatile String alertTitle = "";
    private volatile String alertText = "";

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || !ticking) {
                ticking = false;
                return;
            }
            try {
                doTick();
            } catch (Throwable throwable) {
                Log.e(TAG, "tick failed", throwable);
            } finally {
                if (!destroyed && ticking) {
                    int intervalSec = prefs == null ? 5 : prefs.interval();
                    worker.postDelayed(this, Math.max(2, intervalSec) * 1000L);
                }
            }
        }
    };

    private final Runnable testRestoreRunnable = new Runnable() {
        @Override
        public void run() {
            finishTest();
        }
    };

    private final Runnable cooldownRunnable = new Runnable() {
        @Override
        public void run() {
            finishCooldown();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        engine = prefs.createEngine();
        // One gate in front of the only Binder command path. The sink is the
        // private sendFanCommand method; nothing else may reach it.
        gate = new FanCommandGate(prefs.remWarningAccepted(),
                new FanCommandGate.Sink() {
                    @Override
                    public boolean send(boolean on) {
                        return sendFanCommand(on);
                    }
                });
        stats = new SessionStats();
        lastStats = stats;
        workerThread = new HandlerThread("AluroFanIo",
                Process.THREAD_PRIORITY_BACKGROUND);
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        mainHandler = new Handler(Looper.getMainLooper());

        ipc = new MsIpc(this, worker);
        ipc.configure(prefs.moduleId(), prefs.cmdId());
        // MsIpc also re-sends the cached desired state every 60 s. That path
        // bypasses the service, so it must be switched off until the owner has
        // accepted the AMP/REM warning; syncSettingsToEngine() keeps it in sync
        // while the service is running.
        ipc.setReassertEnabled(prefs.reassertEnabled()
                && prefs.remWarningAccepted());
        ipc.setListener(new MsIpc.Listener() {
            @Override
            public void onConnectionChanged(final boolean connected) {
                Handler workerHandler = worker;
                if (workerHandler == null) {
                    return;
                }
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) {
                            return;
                        }
                        publishStatus();
                        if (connected) {
                            syncEngineToIpc();
                            ipc.reassertNow();
                            requestImmediateTick();
                        }
                        updateNotification();
                    }
                });
            }

            @Override
            public void onFeedbackChanged(final MsIpc.FeedbackStatus status) {
                Handler workerHandler = worker;
                if (workerHandler == null) {
                    return;
                }
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) {
                            return;
                        }
                        if (status == MsIpc.FeedbackStatus.CONFIRMED_ON) {
                            engine.onFanConfirmed(true);
                        } else if (status == MsIpc.FeedbackStatus.CONFIRMED_OFF) {
                            engine.onFanConfirmed(false);
                        }
                        publishStatus();
                        updateNotification();
                    }
                });
            }
        });

        createNotificationChannels();
        registerSystemReceiver();
        running = true;

        worker.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed) {
                    return;
                }
                ipc.setDesiredState(engine.isFanDesiredOn());
                ipc.bind();
                publishStatus();
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
            foregroundStarted = true;
        } catch (Throwable throwable) {
            Log.e(TAG, "startForeground failed", throwable);
        }

        final String action = intent == null || intent.getAction() == null
                ? ACTION_START : intent.getAction();
        Handler workerHandler = worker;
        if (workerHandler != null) {
            workerHandler.post(new Runnable() {
                @Override
                public void run() {
                    handleAction(action);
                }
            });
        }
        if (ACTION_STOP.equals(action) || ACTION_SHUTDOWN.equals(action)) {
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        running = false;
        ticking = false;
        unregisterSystemReceiver();
        cancelAlert();
        if (worker != null) {
            worker.removeCallbacks(tickRunnable);
            worker.removeCallbacks(testRestoreRunnable);
            worker.removeCallbacks(cooldownRunnable);
            final MsIpc ipcToRelease = ipc;
            // All Binder I/O must stay on the worker. quitSafely() processes
            // already-due tasks, including this cleanup, before terminating
            // the looper.
            worker.post(new Runnable() {
                @Override
                public void run() {
                    if (ipcToRelease != null) {
                        ipcToRelease.unbind();
                    }
                }
            });
        }
        if (workerThread != null) {
            workerThread.quitSafely();
        }
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foregroundStarted = false;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Public UI accessors
    // ------------------------------------------------------------------

    public static Status getLastStatus() {
        return lastStatus;
    }

    public static SessionStats getSessionStats() {
        return lastStats;
    }

    public static boolean isRunning() {
        return running;
    }

    // ------------------------------------------------------------------
    // Event handling (worker thread)
    // ------------------------------------------------------------------

    private void handleAction(String action) {
        if (destroyed) {
            return;
        }
        ServicePolicy.Action actionType = ServicePolicy.actionOf(action);
        if (actionType == ServicePolicy.Action.TEST) {
            beginTest();
            return;
        }
        if (actionType == ServicePolicy.Action.ACC_OFF) {
            handleAccOff();
            return;
        }
        if (actionType == ServicePolicy.Action.RELOAD_SETTINGS) {
            reloadSettings();
            return;
        }

        // STOP follows the "turn off on stop" setting; SHUTDOWN follows the
        // "turn off on ACC OFF" setting, matching the receiver behaviour.
        boolean turnOffSetting = actionType == ServicePolicy.Action.SHUTDOWN
                ? prefs.turnOffOnAccOff() : prefs.turnOffOnStop();
        ServicePolicy.Decision decision = ServicePolicy.decisionForAction(
                action, turnOffSetting);
        if (decision == null) {
            // Defensive fallback; TEST/ACC_OFF were handled above and all
            // other actions have a context-free decision.
            decision = ServicePolicy.start();
            actionType = ServicePolicy.Action.START;
        }

        switch (actionType) {
            case MANUAL_ON:
                accPaused = false;
                cancelTest();
                cancelCooldown();
                if (decision.startTick) {
                    startTicking();
                }
                engine.manualOn(now());
                syncEngineToIpc();
                publishStatus();
                updateNotification();
                updateAlert();
                return;
            case MANUAL_OFF:
                accPaused = false;
                cancelTest();
                cancelCooldown();
                if (decision.startTick) {
                    startTicking();
                }
                engine.manualOff(now());
                syncEngineToIpc();
                publishStatus();
                updateNotification();
                updateAlert();
                return;
            case RESET_MANUAL:
                cancelTest();
                if (decision.startTick) {
                    startTicking();
                }
                engine.manualReset(now());
                syncEngineToIpc();
                publishStatus();
                updateNotification();
                updateAlert();
                return;
            case STOP:
                stopEverything(decision);
                return;
            case SHUTDOWN:
                handleShutdown(decision);
                return;
            case SCREEN_ON:
                handleScreenOn(decision);
                return;
            case ACC_ON:
                handleAccOn(decision);
                return;
            case START:
            case UNKNOWN:
            default:
                startAutomatic(decision);
                return;
        }
    }

    /**
     * Applies edited settings, presets and sensor selections to the live
     * engine without restarting the service. The UI and the widget send
     * {@link ServicePolicy#ACTION_RELOAD_SETTINGS} after a change.
     */
    private void reloadSettings() {
        if (destroyed) {
            return;
        }
        try {
            syncSettingsToEngine();
            publishStatus();
            updateNotification();
            if (engine.isAutoEnabled()
                    || engine.getManualMode()
                    != FanControllerEngine.ManualMode.NONE) {
                requestImmediateTick();
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "settings reload failed", throwable);
        }
    }

    private void startAutomatic(ServicePolicy.Decision decision) {
        // ACTION_START and unknown entry points: return to automatic control.
        // Do not touch the engine when it was never paused: a plain start from
        // an external automation app must not silently cancel an active manual
        // override.
        cancelTest();
        boolean wasPaused = accPaused;
        accPaused = false;
        cancelCooldown();
        if (wasPaused) {
            engine.setAutoEnabled(prefs.enabled(), now());
        }
        if (decision.startTick) {
            startTicking();
        }
        syncEngineToIpc();
        publishStatus();
        updateNotification();
        updateAlert();
    }

    private void doTick() {
        if (accPaused || testActive) {
            publishStatus();
            updateNotification();
            return;
        }
        syncSettingsToEngine();
        TempReader reader = new TempReader(new File(TempReader.DEFAULT_ROOT),
                prefs.enabledZones(), prefs.excludedZones());
        TempReader.ScanResult result;
        try {
            result = reader.scan();
        } catch (Throwable throwable) {
            Log.w(TAG, "thermal scan failed", throwable);
            result = TempReader.ScanResult.empty(System.currentTimeMillis());
        }
        float rawTemp = result.getWorkingTempC();
        long now = now();
        engine.tick(now, rawTemp);

        boolean blocked = prefs != null && !prefs.remWarningAccepted();
        boolean fanOnForStats = engine.isActualStateKnown()
                ? engine.isFanActualOn()
                : (!blocked && engine.isFanDesiredOn());
        float statsTemp = Float.isNaN(rawTemp) ? Float.NaN : engine.getSmoothedTempC();
        stats.addSample(now, statsTemp, fanOnForStats, engine.isEmergency());

        syncEngineToIpc();
        publishStatus();
        updateNotification();
        updateAlert();
    }

    /**
     * Picks up settings edits made by a UI while the service is running.
     * Thresholds are only pushed when the snapshot really changed so the
     * two-sample confirmation is not reset on every tick.
     */
    private void syncSettingsToEngine() {
        try {
            if (ipc.getModuleId() != prefs.moduleId()
                    || ipc.getCmdId() != prefs.cmdId()) {
                ipc.configure(prefs.moduleId(), prefs.cmdId());
            }
            if (ipc.isReassertEnabled() != reassertWanted()) {
                ipc.setReassertEnabled(reassertWanted());
            }
            FanControllerEngine.PresetConfig config = prefs.toPresetConfig();
            if (!config.equals(engine.getConfig())) {
                engine.setConfig(config);
            }
            long manualDurationMs = prefs.manualDurationSec() * 1000L;
            if (engine.getManualDurationMs() != manualDurationMs) {
                engine.setManualDurationMs(manualDurationMs);
            }
            // ACC OFF deliberately pauses automatic control. A settings reload
            // (UI edit, widget preset tap) must never silently resume AUTO
            // while the ignition is off; ACC ON does that explicitly.
            if (!accPaused && engine.isAutoEnabled() != prefs.enabled()) {
                engine.setAutoEnabled(prefs.enabled(), now());
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "settings refresh failed", throwable);
        }
    }

    private void syncEngineToIpc() {
        if (ipc == null) {
            return;
        }
        boolean desired = engine.isFanDesiredOn();
        ipc.setDesiredState(desired);
        if (!ipc.isConnected()) {
            engine.markActualUnknown();
            return;
        }
        if (!engine.isActualStateKnown() || engine.isFanActualOn() != desired) {
            dispatchFanCommand(desired);
        }
    }

    private void startTicking() {
        if (destroyed) {
            return;
        }
        if (!ticking) {
            ticking = true;
            worker.post(tickRunnable);
        }
    }

    private void requestImmediateTick() {
        if (destroyed) {
            return;
        }
        ticking = true;
        worker.removeCallbacks(tickRunnable);
        worker.post(tickRunnable);
    }

    private void stopTicking() {
        ticking = false;
        if (worker != null) {
            worker.removeCallbacks(tickRunnable);
        }
    }

    private long now() {
        return System.currentTimeMillis();
    }

    /**
     * Sends one fan command and records the honest result: a delivered
     * one-way transaction becomes the known actual state, while a missing
     * link or a failed transaction clears it so the UI cannot keep showing a
     * stale "running" flag.
     *
     * <p>Only reachable through the {@link FanCommandGate} sink. The
     * desired-state cache is refreshed by {@link #dispatchFanCommand(boolean)}
     * before the gate, because that cache is bookkeeping rather than a
     * command.</p>
     */
    private boolean sendFanCommand(boolean on) {
        if (engine == null) {
            return false;
        }
        if (ipc == null) {
            engine.markActualUnknown();
            return false;
        }
        if (!ipc.isConnected()) {
            engine.markActualUnknown();
            return false;
        }
        boolean delivered = ipc.setFan(on);
        if (delivered) {
            engine.onFanCommandResult(true, on);
        } else {
            engine.markActualUnknown();
        }
        return delivered;
    }

    /**
     * The only way any caller in this service reaches the fan output.
     *
     * <p>The AMP/REM acknowledgement is re-read from storage on every call so
     * the gate is authoritative even when the flag changes without the service
     * being restarted (the dialog stores it from the UI, the service picks it up
     * on its next tick or reload). While the flag is false the gate sends
     * nothing and the observed state is marked unknown, exactly like a failed
     * transaction, so the UI never claims the fan is running when it was never
     * commanded.</p>
     *
     * <p>The desired-state cache is updated before the gate on purpose: it is
     * bookkeeping for the 60 s re-assert, not a command. Leaving it stale while
     * blocked would let the re-assert push an old ON immediately after the
     * consent is granted (for example after the ACC cooldown requested ON
     * without sending anything). {@link MsIpc#setFan(boolean)} remains the only
     * Binder transaction, and it is unreachable while the gate is closed.</p>
     *
     * @return true only when a command was actually delivered to the MCU
     */
    private boolean dispatchFanCommand(boolean on) {
        FanCommandGate current = gate;
        if (current == null) {
            if (engine != null) {
                engine.markActualUnknown();
            }
            return false;
        }
        if (ipc != null) {
            ipc.setDesiredState(on);
        }
        current.setAccepted(prefs != null && prefs.remWarningAccepted());
        boolean delivered = current.dispatch(on);
        if (!delivered && !current.isAccepted() && engine != null) {
            engine.markActualUnknown();
        }
        return delivered;
    }

    /** Re-assert is only useful (and only allowed) after the warning consent. */
    private boolean reassertWanted() {
        return prefs != null && prefs.reassertEnabled()
                && prefs.remWarningAccepted();
    }

    // ------------------------------------------------------------------
    // Stop / ACC / shutdown / test
    // ------------------------------------------------------------------

    private void stopEverything(ServicePolicy.Decision decision) {
        prefs.setEnabled(false);
        accPaused = false;
        if (decision.pauseAuto) {
            engine.stop();
        }
        cancelTest();
        stopTicking();
        worker.removeCallbacks(cooldownRunnable);
        if (decision.sendFanOff) {
            // Update the engine with the real OFF result BEFORE the Binder is
            // released and before publishStatus(), otherwise the UI would
            // keep rendering the pre-stop "actualOn=true" snapshot. The single
            // gate stays authoritative: while the AMP/REM warning is not
            // accepted nothing is sent and the observed state is cleared.
            dispatchFanCommand(false);
        }
        if (decision.cancelAlert) {
            cancelAlert();
        }
        if (decision.unbind && ipc != null) {
            ipc.unbind();
        }
        publishStatus();
        final Service service = this;
        final boolean removeForeground = decision.stopForeground;
        final boolean stopService = decision.stopService;
        if (mainHandler != null) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (removeForeground && foregroundStarted) {
                        service.stopForeground(STOP_FOREGROUND_REMOVE);
                        foregroundStarted = false;
                    }
                    if (stopService) {
                        service.stopSelf();
                    }
                }
            });
        } else {
            if (removeForeground && foregroundStarted) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                foregroundStarted = false;
            }
            if (stopService) {
                stopSelf();
            }
        }
    }

    private void handleAccOff() {
        long now = now();
        prefs.setLastAccOffMs(now);
        ServicePolicy.Decision decision = ServicePolicy.accOff(
                prefs.turnOffOnAccOff(),
                engine.isFanDesiredOn() || engine.isFanActualOn());
        cancelTest();
        cancelCooldown();
        accPaused = decision.pauseAuto;
        engine.setAutoEnabled(false, now);
        if (decision.sendFanOff) {
            dispatchFanCommand(false);
            if (decision.cancelAlert) {
                cancelAlert();
            }
        } else if (decision.keepCooling) {
            if (decision.sendFanOn) {
                dispatchFanCommand(true);
            } else if (ipc != null) {
                ipc.setDesiredState(true);
                engine.markActualUnknown();
            } else {
                engine.markActualUnknown();
            }
            cooldownActive = true;
            worker.postDelayed(cooldownRunnable, decision.cooldownMs);
        } else {
            if (ipc != null) {
                ipc.setDesiredState(false);
            }
            if (decision.cancelAlert) {
                cancelAlert();
            }
        }
        publishStatus();
        updateNotification();
        updateAlert();
    }

    private void finishCooldown() {
        if (!cooldownActive || destroyed) {
            return;
        }
        cooldownActive = false;
        dispatchFanCommand(false);
        cancelAlert();
        publishStatus();
        updateNotification();
    }

    private void handleAccOn(ServicePolicy.Decision decision) {
        long now = now();
        prefs.setLastAccOnMs(now);
        cancelTest();
        cancelCooldown();
        accPaused = false;
        if (decision.resumeAuto) {
            engine.setAutoEnabled(prefs.enabled(), now);
        }
        if (decision.startTick) {
            requestImmediateTick();
        }
        if (decision.reassert && ipc != null) {
            ipc.reassertNow();
        }
        publishStatus();
        updateNotification();
    }

    private void handleShutdown(ServicePolicy.Decision decision) {
        long now = now();
        prefs.setLastShutdownMs(now);
        accPaused = false;
        cancelTest();
        cancelCooldown();
        stopTicking();
        if (decision.pauseAuto) {
            engine.stop();
        }
        if (decision.sendFanOff) {
            // Same ordering rule as stopEverything(): record the real OFF
            // result before unbind() and publishStatus(). Routed through the
            // gate so a shutdown without consent cannot touch the MCU line.
            dispatchFanCommand(false);
        }
        if (decision.cancelAlert) {
            cancelAlert();
        }
        if (decision.unbind && ipc != null) {
            ipc.unbind();
        }
        publishStatus();
        final Service service = this;
        final boolean removeForeground = decision.stopForeground;
        final boolean stopService = decision.stopService;
        if (mainHandler != null) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (removeForeground && foregroundStarted) {
                        service.stopForeground(STOP_FOREGROUND_REMOVE);
                        foregroundStarted = false;
                    }
                    if (stopService) {
                        service.stopSelf();
                    }
                }
            });
        } else {
            if (removeForeground && foregroundStarted) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                foregroundStarted = false;
            }
            if (stopService) {
                stopSelf();
            }
        }
    }

    private void handleScreenOn(ServicePolicy.Decision decision) {
        prefs.setLastScreenOnMs(now());
        if (accPaused) {
            return;
        }
        if (decision.reassert && ipc != null) {
            ipc.onScreenOn();
        }
        if (decision.startTick) {
            requestImmediateTick();
        }
        publishStatus();
    }

    private void beginTest() {
        if (testActive || ipc == null) {
            return;
        }
        accPaused = false;
        cancelCooldown();
        boolean previousDesired = engine.isFanDesiredOn();
        ServicePolicy.Decision decision = ServicePolicy.test5s(previousDesired);
        testPreviousDesired = decision.restoreFanOn;
        testActive = true;
        startTicking();
        if (decision.sendFanOn) {
            dispatchFanCommand(true);
        }
        publishStatus();
        updateNotification();
        worker.removeCallbacks(testRestoreRunnable);
        if (decision.scheduleRestore) {
            worker.postDelayed(testRestoreRunnable, decision.testDurationMs);
        }
    }

    private void finishTest() {
        if (!testActive || destroyed) {
            return;
        }
        testActive = false;
        boolean previous = testPreviousDesired;
        dispatchFanCommand(previous);
        publishStatus();
        updateNotification();
        updateAlert();
        requestImmediateTick();
    }

    private void cancelTest() {
        testActive = false;
        if (worker != null) {
            worker.removeCallbacks(testRestoreRunnable);
        }
    }

    private void cancelCooldown() {
        cooldownActive = false;
        if (worker != null) {
            worker.removeCallbacks(cooldownRunnable);
        }
    }

    // ------------------------------------------------------------------
    // Status and notifications
    // ------------------------------------------------------------------

    private void publishStatus() {
        if (engine == null || ipc == null) {
            return;
        }
        long now = now();
        boolean dataMissing = engine.isDataMissing();
        Status status = new Status(
                dataMissing ? Float.NaN : engine.getSmoothedTempC(),
                dataMissing,
                engine.isFanDesiredOn(),
                engine.isFanActualOn(),
                engine.isActualStateKnown(),
                engine.isEmergency(),
                engine.isWatchdog(),
                engine.getManualRemainingMs(now),
                engine.getManualMode(),
                engine.getReason(),
                engine.getPreset(),
                engine.getOnTemp(),
                engine.getOffTemp(),
                engine.getEmergencyTemp(),
                ipc.isConnected(),
                ipc.isCallbackRegistered(),
                ipc.isCallbackRegistrationAttempted(),
                accPaused,
                ipc.getFeedbackStatus(),
                now);
        lastStatus = status;
        try {
            FanWidgetProvider.refreshFromService(this);
        } catch (Throwable throwable) {
            Log.w(TAG, "widget refresh failed", throwable);
        }
    }

    private void createNotificationChannels() {
        NotificationManager manager = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel control = new NotificationChannel(
                CHANNEL_CONTROL,
                getString(R.string.notification_channel_control_name),
                NotificationManager.IMPORTANCE_LOW);
        control.setDescription(getString(
                R.string.notification_channel_control_description));
        control.setShowBadge(false);
        manager.createNotificationChannel(control);

        NotificationChannel alert = new NotificationChannel(
                CHANNEL_ALERT,
                getString(R.string.notification_channel_alert_name),
                NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription(getString(
                R.string.notification_channel_alert_description));
        manager.createNotificationChannel(alert);
    }

    private void updateNotification() {
        if (destroyed || !foregroundStarted) {
            return;
        }
        NotificationManager manager = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        try {
            manager.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable throwable) {
            Log.w(TAG, "notification update failed", throwable);
        }
    }

    private Notification buildNotification() {
        String title;
        String text;
        // While the AMP/REM warning is not accepted the gate cannot send
        // anything. The notification must say so instead of claiming a fan
        // state the MCU never received, and it must not offer command buttons
        // that cannot act.
        boolean blocked = prefs != null && !prefs.remWarningAccepted();

        if (blocked) {
            title = getString(R.string.notification_title_blocked);
            text = getString(R.string.notification_text_blocked);
        } else if (accPaused) {
            title = getString(R.string.notification_title_acc_off);
            text = getString(R.string.notification_text_acc_off);
        } else if (!ipc.isConnected()) {
            title = getString(R.string.notification_title_disconnected);
            text = getString(R.string.notification_text_disconnected);
        } else if (engine.isDataMissing()
                || engine.getReason() == FanControllerEngine.Reason.NO_DATA
                || Float.isNaN(engine.getSmoothedTempC())) {
            title = getString(R.string.notification_title_no_data);
            text = getString(R.string.notification_text_no_data);
        } else if (engine.isEmergency()) {
            title = getString(R.string.notification_title_emergency);
            text = getString(R.string.notification_text_temperature,
                    formatTemperature(engine.getSmoothedTempC()),
                    engine.getOnTemp(), engine.getOffTemp());
        } else if (engine.getManualMode() != FanControllerEngine.ManualMode.NONE) {
            title = engine.getManualMode() == FanControllerEngine.ManualMode.ON
                    ? getString(R.string.notification_title_manual_on)
                    : getString(R.string.notification_title_manual_off);
            text = getString(R.string.notification_text_manual,
                    formatRemaining(engine.getManualRemainingMs()));
        } else if (engine.isFanDesiredOn()) {
            title = getString(R.string.notification_title_fan_on);
            text = getString(R.string.notification_text_temperature,
                    formatTemperature(engine.getSmoothedTempC()),
                    engine.getOnTemp(), engine.getOffTemp());
        } else {
            title = getString(R.string.notification_title_fan_off);
            text = getString(R.string.notification_text_temperature,
                    formatTemperature(engine.getSmoothedTempC()),
                    engine.getOnTemp(), engine.getOffTemp());
        }

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_CONTROL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentPendingIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (!blocked) {
            int manualMinutes = Math.max(1,
                    (int) Math.round(prefs.manualDurationSec() / 60.0d));
            addAction(builder, android.R.drawable.ic_media_play,
                    getString(R.string.notification_action_on, manualMinutes),
                    servicePendingIntent(ACTION_MANUAL_ON, REQUEST_MANUAL_ON));
            addAction(builder, android.R.drawable.ic_media_pause,
                    getString(R.string.notification_action_off, manualMinutes),
                    servicePendingIntent(ACTION_MANUAL_OFF, REQUEST_MANUAL_OFF));
            addAction(builder, android.R.drawable.ic_menu_close_clear_cancel,
                    getString(R.string.notification_action_stop),
                    servicePendingIntent(ACTION_STOP, REQUEST_STOP));
        }
        return builder.build();
    }

    private void addAction(Notification.Builder builder, int iconResource,
                           CharSequence title, PendingIntent intent) {
        // The action icons are framework drawables, so name the framework
        // package explicitly instead of resolving a framework id against the
        // app's resource package.
        Notification.Action action = new Notification.Action.Builder(
                Icon.createWithResource("android", iconResource),
                title, intent).build();
        builder.addAction(action);
    }

    private void updateAlert() {
        // Without the AMP/REM consent the controller never forced the fan on,
        // so an overheat/watchdog alert ("the fan was forced on") would be a
        // lie. Clear whatever was shown and wait for the acknowledgement.
        if (prefs != null && !prefs.remWarningAccepted()) {
            cancelAlert();
            return;
        }
        boolean wanted = prefs.notificationsEnabled()
                && (engine.isEmergency() || engine.isWatchdog());
        if (!wanted) {
            cancelAlert();
            return;
        }
        String title;
        String text;
        float alertTemp = engine.isDataMissing()
                ? Float.NaN : engine.getSmoothedTempC();
        if (engine.isEmergency()) {
            title = getString(R.string.notification_alert_overheat_title);
            text = getString(R.string.notification_alert_overheat_text,
                    formatTemperature(alertTemp));
        } else {
            title = getString(R.string.notification_alert_watchdog_title);
            text = getString(R.string.notification_alert_watchdog_text,
                    formatTemperature(alertTemp));
        }
        if (alertShown && title.equals(alertTitle) && text.equals(alertText)) {
            return;
        }
        alertShown = true;
        alertTitle = title;
        alertText = text;
        NotificationManager manager = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        Notification notification = new Notification.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentPendingIntent())
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setCategory(Notification.CATEGORY_ERROR)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build();
        try {
            manager.notify(ALERT_ID, notification);
        } catch (Throwable throwable) {
            Log.w(TAG, "alert notification failed", throwable);
        }
    }

    /** Cancels the high-priority alert; safe to call from any thread. */
    public void cancelAlert() {
        alertShown = false;
        alertTitle = "";
        alertText = "";
        NotificationManager manager = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.cancel(ALERT_ID);
        }
    }

    private PendingIntent servicePendingIntent(String action, int requestCode) {
        Intent intent = new Intent(this, FanService.class);
        intent.setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PENDING_INTENT_FLAGS);
    }

    private PendingIntent contentPendingIntent() {
        Intent intent;
        if (prefs != null && !prefs.remWarningAccepted()) {
            // HeadlessActivity has no window and finishes immediately, so a
            // boot-started, un-consented user could never reach the warning.
            // The tap must open the real UI with its modal consent dialog.
            intent = new Intent(this, MainActivity.class);
        } else {
            intent = new Intent(this, HeadlessActivity.class);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, REQUEST_CONTENT, intent,
                PENDING_INTENT_FLAGS);
    }

    private String formatTemperature(float tempC) {
        if (Float.isNaN(tempC) || Float.isInfinite(tempC)) {
            return getString(R.string.value_unknown);
        }
        return getString(R.string.temperature_value_format,
                String.format(Locale.US, "%.0f", tempC));
    }

    private String formatRemaining(long remainingMs) {
        long seconds = Math.max(0L, remainingMs / 1000L);
        long minutes = seconds / 60L;
        long rest = seconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, rest);
    }

    // ------------------------------------------------------------------
    // Receiver
    // ------------------------------------------------------------------

    private void registerSystemReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_ACC_OFF);
        filter.addAction(ACTION_ACC_ON);
        filter.addAction(ACTION_RELOAD_SETTINGS);
        filter.addAction(Intent.ACTION_SHUTDOWN);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        try {
            registerReceiver(systemReceiver, filter);
            registeredReceiver = systemReceiver;
        } catch (Throwable throwable) {
            Log.w(TAG, "system receiver registration failed", throwable);
        }
    }

    private void unregisterSystemReceiver() {
        if (registeredReceiver == null) {
            return;
        }
        try {
            unregisterReceiver(registeredReceiver);
        } catch (Throwable ignored) {
            // Already unregistered by the framework.
        }
        registeredReceiver = null;
    }
}

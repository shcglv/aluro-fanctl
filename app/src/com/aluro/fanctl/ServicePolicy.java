package com.aluro.fanctl;

/**
 * Pure service policy for lifecycle intents and system broadcasts.
 *
 * <p>Android service code is hard to exercise on a plain JVM, so all safety
 * relevant decisions (what to send on STOP, ACC OFF/ON, shutdown, screen-on
 * and the five-second test) live here as side-effect-free functions. The
 * service only executes the returned {@link Decision}.</p>
 */
public final class ServicePolicy {

    /** How long an ACC-off cooldown keeps the fan running when configured. */
    public static final long ACC_COOLDOWN_MS = 30L * 1000L;

    /** Duration of the explicit "test fan for five seconds" command. */
    public static final long TEST_DURATION_MS = 5L * 1000L;

    // Canonical action strings. FanService aliases these constants so there is
    // exactly one source of truth for intents, the headless allowlist and the
    // pure decision mapping below.
    public static final String ACTION_START = "com.aluro.fanctl.action.START";
    public static final String ACTION_MANUAL_ON = "com.aluro.fanctl.action.MANUAL_ON";
    public static final String ACTION_MANUAL_OFF = "com.aluro.fanctl.action.MANUAL_OFF";
    public static final String ACTION_STOP = "com.aluro.fanctl.action.STOP";
    public static final String ACTION_RESET_MANUAL = "com.aluro.fanctl.action.RESET_MANUAL";
    public static final String ACTION_TEST_5S = "com.aluro.fanctl.action.TEST_5S";
    /** Asks a running service to re-read prefs without restarting it. */
    public static final String ACTION_RELOAD_SETTINGS =
            "com.aluro.fanctl.action.RELOAD_SETTINGS";
    /**
     * Ignition broadcasts for external automation. Any app that knows the
     * head unit's ignition state can send these to the running service; the
     * actions used to live in another product's namespace and were renamed to
     * this app's own namespace in 1.0.1.
     */
    public static final String ACTION_ACC_OFF = "com.aluro.fanctl.action.ACC_OFF";
    public static final String ACTION_ACC_ON = "com.aluro.fanctl.action.ACC_ON";
    public static final String ACTION_SHUTDOWN = "android.intent.action.ACTION_SHUTDOWN";
    public static final String ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON";

    /** Parsed service entry point, used for dispatch and tests. */
    public enum Action {
        START,
        MANUAL_ON,
        MANUAL_OFF,
        RESET_MANUAL,
        TEST,
        RELOAD_SETTINGS,
        STOP,
        ACC_OFF,
        ACC_ON,
        SHUTDOWN,
        SCREEN_ON,
        UNKNOWN
    }

    public enum Kind {
        START,
        MANUAL,
        RESET_MANUAL,
        TEST,
        RELOAD_SETTINGS,
        STOP,
        ACC_OFF,
        ACC_ON,
        SHUTDOWN,
        SCREEN_ON
    }

    /** Immutable action plan for one service event. */
    public static final class Decision {
        public final Kind kind;
        public final boolean sendFanOff;
        public final boolean sendFanOn;
        public final boolean cancelAlert;
        public final boolean stopForeground;
        public final boolean unbind;
        public final boolean stopService;
        public final boolean pauseAuto;
        public final boolean resumeAuto;
        public final boolean startTick;
        public final boolean reassert;
        public final boolean keepCooling;
        public final boolean scheduleRestore;
        public final boolean restoreFanOn;
        public final long cooldownMs;
        public final long testDurationMs;

        private Decision(Kind kind, boolean sendFanOff, boolean sendFanOn,
                         boolean cancelAlert, boolean stopForeground,
                         boolean unbind, boolean stopService, boolean pauseAuto,
                         boolean resumeAuto, boolean startTick, boolean reassert,
                         boolean keepCooling, boolean scheduleRestore,
                         boolean restoreFanOn, long cooldownMs, long testDurationMs) {
            this.kind = kind;
            this.sendFanOff = sendFanOff;
            this.sendFanOn = sendFanOn;
            this.cancelAlert = cancelAlert;
            this.stopForeground = stopForeground;
            this.unbind = unbind;
            this.stopService = stopService;
            this.pauseAuto = pauseAuto;
            this.resumeAuto = resumeAuto;
            this.startTick = startTick;
            this.reassert = reassert;
            this.keepCooling = keepCooling;
            this.scheduleRestore = scheduleRestore;
            this.restoreFanOn = restoreFanOn;
            this.cooldownMs = cooldownMs;
            this.testDurationMs = testDurationMs;
        }

        private static Decision simple(Kind kind, boolean startTick) {
            return new Decision(kind, false, false, false, false, false, false,
                    false, false, startTick, false, false, false, false, 0L, 0L);
        }
    }

    private ServicePolicy() {
        // Static only.
    }

    /** Parses an action string; unknown and null map to {@link Action#UNKNOWN}. */
    public static Action actionOf(String action) {
        if (ACTION_START.equals(action)) {
            return Action.START;
        }
        if (ACTION_MANUAL_ON.equals(action)) {
            return Action.MANUAL_ON;
        }
        if (ACTION_MANUAL_OFF.equals(action)) {
            return Action.MANUAL_OFF;
        }
        if (ACTION_RESET_MANUAL.equals(action)) {
            return Action.RESET_MANUAL;
        }
        if (ACTION_TEST_5S.equals(action)) {
            return Action.TEST;
        }
        if (ACTION_RELOAD_SETTINGS.equals(action)) {
            return Action.RELOAD_SETTINGS;
        }
        if (ACTION_STOP.equals(action)) {
            return Action.STOP;
        }
        if (ACTION_ACC_OFF.equals(action)) {
            return Action.ACC_OFF;
        }
        if (ACTION_ACC_ON.equals(action)) {
            return Action.ACC_ON;
        }
        if (ACTION_SHUTDOWN.equals(action)) {
            return Action.SHUTDOWN;
        }
        if (ACTION_SCREEN_ON.equals(action)) {
            return Action.SCREEN_ON;
        }
        return Action.UNKNOWN;
    }

    /**
     * HeadlessActivity is exported for external automation apps (Tasker,
     * MacroDroid, the head unit's own launcher, ...), so it accepts only the
     * three harmless entry points: START and the two manual controls. STOP and
     * TEST_5S are downgraded to START; they are only honoured on the
     * non-exported service path, never through the exported activity.
     *
     * <p>ACC OFF/ON are a separate case: they are plain broadcasts handled by a
     * dynamically registered receiver that no permission protects, so any app
     * on the device can send them. {@link #headlessAction(String)} still
     * downgrades them when an app tries to route them through the exported
     * activity, because that component is not their delivery path.</p>
     */
    public static String headlessAction(String requested) {
        Action action = actionOf(requested);
        if (action == Action.START
                || action == Action.MANUAL_ON
                || action == Action.MANUAL_OFF) {
            return requested;
        }
        return ACTION_START;
    }

    /**
     * Maps a context-free action to its service decision. TEST_5S and ACC_OFF
     * return {@code null} because their decisions need runtime context
     * (previous fan state / ignition setting and current fan state); the
     * service handles those two with {@link #test5s(boolean)} and
     * {@link #accOff(boolean, boolean)}.
     *
     * @param turnFanOff the caller's turn-off setting for this action: the
     *                   "on stop" setting for STOP, the "on ACC OFF" setting
     *                   for SHUTDOWN
     */
    public static Decision decisionForAction(String action, boolean turnFanOff) {
        switch (actionOf(action)) {
            case MANUAL_ON:
            case MANUAL_OFF:
                return manual();
            case RESET_MANUAL:
                return resetManual();
            case STOP:
                return stop(turnFanOff);
            case SHUTDOWN:
                return shutdown(turnFanOff);
            case SCREEN_ON:
                return screenOn();
            case ACC_ON:
                return accOn();
            case TEST:
            case ACC_OFF:
            case RELOAD_SETTINGS:
                return null;
            case START:
            case UNKNOWN:
            default:
                return start();
        }
    }

    public static Decision start() {
        return Decision.simple(Kind.START, true);
    }

    /**
     * Every manual ON/OFF action must (re)start the tick loop so the 15-minute
     * timer and the overheat protection stay alive on a cold service start.
     */
    public static Decision manual() {
        return Decision.simple(Kind.MANUAL, true);
    }

    public static Decision resetManual() {
        return Decision.simple(Kind.RESET_MANUAL, true);
    }

    /**
     * "Test fan for 5 s" turns the fan on and restores the state that was
     * requested before the test.
     */
    public static Decision test5s(boolean previousFanOn) {
        return new Decision(Kind.TEST, false, true, false, false, false, false,
                false, false, false, false, false, true, previousFanOn,
                TEST_DURATION_MS, TEST_DURATION_MS);
    }

    /**
     * Honest explicit stop (a user override over automatic/emergency control).
     * When the "turn the fan off on stop" setting is enabled the caller must
     * send an OFF command even if the last known state is unknown; the alert is
     * cancelled, the Binder is released and the foreground notification is
     * removed. The engine's {@code stop()} clears the emergency latch.
     */
    public static Decision stop(boolean turnOffOnStop) {
        return new Decision(Kind.STOP, turnOffOnStop, false, true, true, true,
                true, true, false, false, false, false, false, false, 0L, 0L);
    }

    /**
     * ACC OFF / ignition off. When the setting is enabled the fan is switched
     * off immediately. otherwise it is kept on for a short cooldown so the
     * head unit can dissipate residual heat before power disappears.
     *
     * <p>The foreground service intentionally stays alive so the ACC ON
     * broadcast can resume control without waiting for a reboot.</p>
     */
    public static Decision accOff(boolean turnOffOnAccOff, boolean fanRunning) {
        if (turnOffOnAccOff) {
            return new Decision(Kind.ACC_OFF, true, false, true, false, false,
                    false, true, false, false, false, false, false, false,
                    0L, 0L);
        }
        if (!fanRunning) {
            // Ignition is going away and the fan is already off: nothing to
            // cool and no reason to start it just before power disappears.
            return new Decision(Kind.ACC_OFF, false, false, false, false, false,
                    false, true, false, false, false, false, false, false,
                    0L, 0L);
        }
        return new Decision(Kind.ACC_OFF, false, true, false, false, false,
                false, true, false, false, false, true, false, false,
                ACC_COOLDOWN_MS, 0L);
    }

    /** ACC ON: resume the AUTO setting and resynchronise the fan state. */
    public static Decision accOn() {
        return new Decision(Kind.ACC_ON, false, false, false, false, false, false,
                false, true, true, true, false, false, false, 0L, 0L);
    }

    /**
     * System shutdown. The service is going away, so it sends OFF (following
     * the ACC-off setting), cancels alerts and releases everything cleanly.
     */
    public static Decision shutdown(boolean turnOffOnShutdown) {
        return new Decision(Kind.SHUTDOWN, turnOffOnShutdown, false, true, true,
                true, true, true, false, false, false, false, false, false,
                0L, 0L);
    }

    /** Screen on: re-send the desired state to defeat a silent MCU reset. */
    public static Decision screenOn() {
        return new Decision(Kind.SCREEN_ON, false, false, false, false, false,
                false, false, false, true, true, false, false, false, 0L, 0L);
    }
}

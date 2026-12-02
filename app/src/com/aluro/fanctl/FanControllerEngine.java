package com.aluro.fanctl;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/**
 * Deterministic fan-control state machine.
 *
 * <p>The engine is plain Java 8: it has no Android imports and receives time
 * through an injectable {@link Clock}. Everything the service needs to decide
 * is computed here so the safety rules can be exercised by ordinary JVM
 * tests.</p>
 *
 * <p>Decision priority, highest first:</p>
 * <ol>
 *   <li><b>Emergency overheat</b> at {@code temp >= emergencyTemp}: forces the
 *       fan on even during a manual OFF and latches until the temperature
 *       falls to {@code emergencyTemp - 8}.</li>
 *   <li><b>Watchdog</b>: while the fan is supposed to run and the smoothed
 *       temperature stays at or above {@code onTemp + 8} for five minutes, a
 *       warning flag is raised. The watchdog never silently changes the
 *       requested state.</li>
 *   <li><b>Manual mode</b>: an explicit ON/OFF for a limited time. When the
 *       timer expires the engine returns to exactly the mode that was active
 *       before the command (AUTO or STOPPED), never to a silent AUTO.</li>
 *   <li><b>Automatic mode</b>: 3-sample smoothing, 2-sample confirmation,
 *       hysteresis, min-on/min-off and the start delay. A rapid rise of at
 *       least +4 °C within 10 seconds bypasses only the two-sample
 *       confirmation; {@code startDelay} and {@code minOff} remain mandatory
 *       relay/timing guards.</li>
 * </ol>
 *
 * <p>Missing data ({@code NaN} or infinite temperature) never changes any
 * state.</p>
 */
public final class FanControllerEngine {

    /** Time source used by convenience methods that do not receive a time. */
    public interface Clock {
        long nowMs();
    }

    /** Temperature presets with the exact values specified by the roadmap. */
    public enum Preset {
        QUIET,
        STANDARD,
        SUMMER,
        CUSTOM;

        /** Returns the immutable factory configuration for this preset. */
        public PresetConfig defaultConfig() {
            switch (this) {
                case QUIET:
                    return new PresetConfig(QUIET, 64, 52, 5, 30, 90, 25, 80);
                case SUMMER:
                    return new PresetConfig(SUMMER, 50, 42, 3, 45, 30, 10, 80);
                case CUSTOM:
                    return new PresetConfig(CUSTOM, 58, 48, 5, 30, 60, 20, 80);
                case STANDARD:
                default:
                    return new PresetConfig(STANDARD, 58, 48, 5, 30, 60, 20, 80);
            }
        }
    }

    /** Which manual override is currently active. */
    public enum ManualMode {
        NONE,
        ON,
        OFF
    }

    /** Explains the last decision; intended for the UI and for tests. */
    public enum Reason {
        INITIAL,
        NO_DATA,
        STOPPED,
        STARTUP_DELAY,
        CONFIRMING_ON,
        CONFIRMING_OFF,
        MIN_ON,
        MIN_OFF,
        AUTO_ON,
        AUTO_OFF,
        FAST_START,
        EMERGENCY,
        MANUAL_ON,
        MANUAL_OFF
    }

    /** Minimum difference between the ON and OFF thresholds, in Celsius. */
    public static final int HYSTERESIS_MARGIN_C = 4;

    /** The effective emergency threshold is at least ON + this margin. */
    public static final int EMERGENCY_MARGIN_C = 6;

    /** A latched overheat alarm clears only at emergency - this margin. */
    public static final int EMERGENCY_RESET_MARGIN_C = 8;

    /** Watchdog threshold relative to the ON threshold. */
    public static final int WATCHDOG_MARGIN_C = 8;

    /** How long the fan may run above the watchdog threshold before warning. */
    public static final long WATCHDOG_MS = 5L * 60L * 1000L;

    /** A rise of this many degrees within {@link #FAST_START_WINDOW_MS} is fast. */
    public static final float FAST_START_RISE_C = 4f;

    /** Time window used by the rapid-start detector. */
    public static final long FAST_START_WINDOW_MS = 10L * 1000L;

    /** Number of raw samples used by the moving average. */
    public static final int SMOOTHING_SAMPLES = 3;

    /** Number of smoothed samples required to confirm a transition. */
    public static final int CONFIRMATION_SAMPLES = 2;

    /** Default duration of a manual ON/OFF command. */
    public static final long DEFAULT_MANUAL_DURATION_MS = 15L * 60L * 1000L;

    /** Default configured emergency threshold. */
    public static final int DEFAULT_EMERGENCY_TEMP = 80;

    private static final int RAW_HISTORY_LIMIT = 32;

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nowMs() {
            return System.currentTimeMillis();
        }
    };

    /**
     * Immutable threshold/timing set. Any invalid combination is rejected in
     * the constructor, which makes it impossible to create an engine with
     * {@code offTemp > onTemp - 4} or an OFF threshold at/above the effective
     * emergency threshold.
     */
    public static final class PresetConfig {
        public final Preset preset;
        public final int onTemp;
        public final int offTemp;
        public final int intervalSec;
        public final int minOnSec;
        public final int minOffSec;
        public final int startDelaySec;
        public final int emergencyConfigured;

        public PresetConfig(Preset preset, int onTemp, int offTemp, int intervalSec,
                            int minOnSec, int minOffSec, int startDelaySec,
                            int emergencyConfigured) {
            if (preset == null) {
                throw new IllegalArgumentException("preset must not be null");
            }
            if (intervalSec < 1) {
                throw new IllegalArgumentException("intervalSec must be >= 1");
            }
            if (minOnSec < 0 || minOffSec < 0 || startDelaySec < 0) {
                throw new IllegalArgumentException("timings must not be negative");
            }
            if (emergencyConfigured < 0) {
                throw new IllegalArgumentException("emergencyConfigured must not be negative");
            }
            int effectiveEmergency = effectiveEmergencyTemp(onTemp, emergencyConfigured);
            // Defense-in-depth: with the hysteresis invariant below, a valid
            // OFF is always < on - 4 < on + 6 <= effective emergency. The
            // explicit check documents the safety invariant and protects
            // future changes to the margins/validation order.
            if (offTemp >= effectiveEmergency) {
                throw new IllegalArgumentException("offTemp (" + offTemp
                        + ") must be lower than the effective emergency temperature ("
                        + effectiveEmergency + ")");
            }
            if (offTemp > onTemp - HYSTERESIS_MARGIN_C) {
                throw new IllegalArgumentException("offTemp (" + offTemp
                        + ") must be <= onTemp - " + HYSTERESIS_MARGIN_C
                        + " (onTemp=" + onTemp + ")");
            }
            this.preset = preset;
            this.onTemp = onTemp;
            this.offTemp = offTemp;
            this.intervalSec = intervalSec;
            this.minOnSec = minOnSec;
            this.minOffSec = minOffSec;
            this.startDelaySec = startDelaySec;
            this.emergencyConfigured = emergencyConfigured;
        }

        /** Effective emergency threshold: {@code max(configured, on + 6)}. */
        public int emergencyTemp() {
            return effectiveEmergencyTemp(onTemp, emergencyConfigured);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof PresetConfig)) {
                return false;
            }
            PresetConfig that = (PresetConfig) other;
            return preset == that.preset
                    && onTemp == that.onTemp
                    && offTemp == that.offTemp
                    && intervalSec == that.intervalSec
                    && minOnSec == that.minOnSec
                    && minOffSec == that.minOffSec
                    && startDelaySec == that.startDelaySec
                    && emergencyConfigured == that.emergencyConfigured;
        }

        @Override
        public int hashCode() {
            int result = preset.hashCode();
            result = 31 * result + onTemp;
            result = 31 * result + offTemp;
            result = 31 * result + intervalSec;
            result = 31 * result + minOnSec;
            result = 31 * result + minOffSec;
            result = 31 * result + startDelaySec;
            result = 31 * result + emergencyConfigured;
            return result;
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "%s{on=%d, off=%d, interval=%d, minOn=%d, minOff=%d,"
                            + " startDelay=%d, emergency=%d (effective=%d)}",
                    preset, onTemp, offTemp, intervalSec, minOnSec, minOffSec,
                    startDelaySec, emergencyConfigured, emergencyTemp());
        }
    }

    private static final class RawSample {
        final long timestampMs;
        final float tempC;

        RawSample(long timestampMs, float tempC) {
            this.timestampMs = timestampMs;
            this.tempC = tempC;
        }
    }

    private final Clock clock;
    private final float[] smoothingWindow = new float[SMOOTHING_SAMPLES];
    private final Deque<RawSample> rawHistory = new ArrayDeque<RawSample>();

    private PresetConfig config;
    private Preset preset;
    private boolean autoEnabled;
    private boolean desiredOn;
    private boolean actualOn;
    private boolean actualKnown;
    private boolean hasCommandState;
    private boolean emergencyLatched;
    private boolean watchdogActive;

    private ManualMode manualMode = ManualMode.NONE;
    private long manualUntilMs;
    private long manualDurationMs = DEFAULT_MANUAL_DURATION_MS;
    private boolean manualReturnAuto;
    private boolean manualReturnDesiredOn;

    private long autoEnabledAtMs;
    private long lastTransitionMs;
    private long lastTickMs;
    private long watchdogSinceMs;

    private int smoothingCount;
    private int smoothingPos;
    private int hotCount;
    private int coolCount;
    private float lastRawTempC = Float.NaN;
    private float smoothedTempC = Float.NaN;
    private boolean dataMissing = true;
    private Reason reason = Reason.INITIAL;

    /** Creates a STANDARD engine with an AUTO mode and the system clock. */
    public FanControllerEngine() {
        this(SYSTEM_CLOCK);
    }

    /** Creates a STANDARD engine with AUTO enabled and the supplied clock. */
    public FanControllerEngine(Clock clock) {
        this(clock, Preset.STANDARD.defaultConfig(), true);
    }

    /** Creates an engine using the preset's factory values. */
    public FanControllerEngine(Clock clock, Preset preset, boolean autoEnabled) {
        this(clock, preset == null ? null : preset.defaultConfig(), autoEnabled);
    }

    /** Creates a fully configured engine. */
    public FanControllerEngine(Clock clock, PresetConfig config, boolean autoEnabled) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.clock = clock;
        this.config = config;
        this.preset = config.preset;
        this.autoEnabled = autoEnabled;
        long now = clock.nowMs();
        this.autoEnabledAtMs = now;
        this.lastTransitionMs = now;
        this.lastTickMs = now;
    }

    // ------------------------------------------------------------------
    // Configuration
    // ------------------------------------------------------------------

    public synchronized PresetConfig getConfig() {
        return config;
    }

    public synchronized Preset getPreset() {
        return preset;
    }

    /**
     * Switches to a preset. Choosing CUSTOM keeps the currently effective
     * numbers as the starting point for the user's own values.
     */
    public synchronized void setPreset(Preset newPreset) {
        if (newPreset == null) {
            throw new IllegalArgumentException("preset must not be null");
        }
        if (newPreset == Preset.CUSTOM) {
            this.config = new PresetConfig(Preset.CUSTOM, config.onTemp, config.offTemp,
                    config.intervalSec, config.minOnSec, config.minOffSec,
                    config.startDelaySec, config.emergencyConfigured);
        } else {
            this.config = newPreset.defaultConfig();
        }
        this.preset = newPreset;
        resetConfirmation();
    }

    /** Replaces all thresholds and timings after validating them. */
    public synchronized void setConfig(PresetConfig newConfig) {
        if (newConfig == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.config = newConfig;
        this.preset = newConfig.preset;
        resetConfirmation();
    }

    public synchronized void setCustomConfig(int onTemp, int offTemp, int intervalSec,
                                            int minOnSec, int minOffSec, int startDelaySec) {
        setCustomConfig(onTemp, offTemp, intervalSec, minOnSec, minOffSec,
                startDelaySec, DEFAULT_EMERGENCY_TEMP);
    }

    public synchronized void setCustomConfig(int onTemp, int offTemp, int intervalSec,
                                            int minOnSec, int minOffSec, int startDelaySec,
                                            int emergencyConfigured) {
        setConfig(new PresetConfig(Preset.CUSTOM, onTemp, offTemp, intervalSec,
                minOnSec, minOffSec, startDelaySec, emergencyConfigured));
    }

    public synchronized int getOnTemp() {
        return config.onTemp;
    }

    public synchronized int getOffTemp() {
        return config.offTemp;
    }

    public synchronized int getIntervalSec() {
        return config.intervalSec;
    }

    public synchronized int getMinOnSec() {
        return config.minOnSec;
    }

    public synchronized int getMinOffSec() {
        return config.minOffSec;
    }

    public synchronized int getStartDelaySec() {
        return config.startDelaySec;
    }

    public synchronized int getConfiguredEmergencyTemp() {
        return config.emergencyConfigured;
    }

    public synchronized int getEmergencyTemp() {
        return config.emergencyTemp();
    }

    public synchronized boolean isAutoEnabled() {
        return autoEnabled;
    }

    public synchronized boolean isStopped() {
        return !autoEnabled && manualMode == ManualMode.NONE;
    }

    public synchronized void setAutoEnabled(boolean enabled) {
        setAutoEnabled(enabled, clock.nowMs());
    }

    /**
     * Switches AUTO on or off. Disabling AUTO is a full, explicit user stop:
     * the manual override is cleared, the emergency latch and watchdog are
     * reset and the fan is requested off. Enabling AUTO starts a fresh
     * start-delay window.
     *
     * <p>This is the deliberate safety policy: the emergency rule wins while
     * the engine is ticking, but an explicit STOP is a user override that
     * clears the latch so the service can honestly switch the fan off.</p>
     */
    public synchronized void setAutoEnabled(boolean enabled, long nowMs) {
        if (enabled) {
            if (!autoEnabled) {
                autoEnabled = true;
                autoEnabledAtMs = nowMs;
                manualMode = ManualMode.NONE;
                manualUntilMs = 0L;
                reason = Reason.STOPPED;
            }
            return;
        }
        autoEnabled = false;
        manualMode = ManualMode.NONE;
        manualUntilMs = 0L;
        emergencyLatched = false;
        watchdogActive = false;
        watchdogSinceMs = 0L;
        hotCount = 0;
        coolCount = 0;
        hasCommandState = true;
        setDesired(false, nowMs);
        reason = Reason.STOPPED;
    }

    /**
     * Full explicit stop: AUTO off, manual override cleared, emergency latch
     * cleared and fan requested off. See
     * {@link #setAutoEnabled(boolean, long)} for the user-override policy.
     */
    public synchronized void stop() {
        setAutoEnabled(false, clock.nowMs());
    }

    // ------------------------------------------------------------------
    // Manual override
    // ------------------------------------------------------------------

    public synchronized void setManualDurationMs(long durationMs) {
        if (durationMs <= 0L) {
            throw new IllegalArgumentException("manual duration must be positive");
        }
        this.manualDurationMs = durationMs;
    }

    public synchronized long getManualDurationMs() {
        return manualDurationMs;
    }

    public synchronized void manualOn() {
        manualOn(clock.nowMs());
    }

    /** Requests a manual ON for the configured manual duration. */
    public synchronized void manualOn(long nowMs) {
        beginManual(ManualMode.ON, nowMs);
        hasCommandState = true;
        if (emergencyLatched) {
            setDesired(true, nowMs);
            reason = Reason.EMERGENCY;
        } else {
            setDesired(true, nowMs);
            reason = Reason.MANUAL_ON;
        }
    }

    public synchronized void manualOff() {
        manualOff(clock.nowMs());
    }

    /** Requests a manual OFF. An active overheat emergency still wins. */
    public synchronized void manualOff(long nowMs) {
        beginManual(ManualMode.OFF, nowMs);
        hasCommandState = true;
        if (emergencyLatched) {
            setDesired(true, nowMs);
            reason = Reason.EMERGENCY;
        } else {
            setDesired(false, nowMs);
            reason = Reason.MANUAL_OFF;
        }
    }

    /**
     * Ends the manual override immediately and restores the pre-command mode.
     * With AUTO previously active the normal rules evaluate again; with
     * STOPPED previously active the fan stays off.
     */
    public synchronized void manualReset() {
        manualReset(clock.nowMs());
    }

    public synchronized void manualReset(long nowMs) {
        if (manualMode == ManualMode.NONE) {
            return;
        }
        boolean returnAuto = manualReturnAuto;
        boolean returnDesiredOn = manualReturnDesiredOn;
        manualMode = ManualMode.NONE;
        manualUntilMs = 0L;
        if (emergencyLatched) {
            setDesired(true, nowMs);
            reason = Reason.EMERGENCY;
            return;
        }
        if (!returnAuto) {
            autoEnabled = false;
            hasCommandState = true;
            setDesired(false, nowMs);
            reason = Reason.STOPPED;
            return;
        }
        autoEnabled = true;
        if (dataMissing || Float.isNaN(smoothedTempC)) {
            // No usable data to evaluate: return to the exact desired state
            // that was active before the manual command instead of keeping
            // the manual ON/OFF forever.
            hasCommandState = true;
            setDesired(returnDesiredOn, nowMs);
            reason = returnDesiredOn ? Reason.AUTO_ON : Reason.AUTO_OFF;
            return;
        }
        evaluateAutomatic(nowMs, lastRawTempC, smoothedTempC);
    }

    private void beginManual(ManualMode mode, long nowMs) {
        if (manualMode == ManualMode.NONE) {
            manualReturnAuto = autoEnabled;
            manualReturnDesiredOn = desiredOn;
        }
        manualMode = mode;
        manualUntilMs = nowMs + manualDurationMs;
    }

    public synchronized ManualMode getManualMode() {
        return manualMode;
    }

    /** True when the manual override was entered from AUTO (not STOPPED). */
    public synchronized boolean isManualReturnAuto() {
        return manualMode != ManualMode.NONE && manualReturnAuto;
    }

    public synchronized long getManualUntilMs() {
        return manualUntilMs;
    }

    public synchronized long getManualRemainingMs() {
        return getManualRemainingMs(clock.nowMs());
    }

    public synchronized long getManualRemainingMs(long nowMs) {
        if (manualMode == ManualMode.NONE) {
            return 0L;
        }
        long remaining = manualUntilMs - nowMs;
        return remaining > 0L ? remaining : 0L;
    }

    // ------------------------------------------------------------------
    // Tick
    // ------------------------------------------------------------------

    /**
     * Feeds one temperature reading into the controller.
     *
     * @param nowMs monotonic-enough wall clock in milliseconds
     * @param tempC measured temperature in Celsius; NaN/infinite is ignored
     */
    public synchronized void tick(long nowMs, float tempC) {
        if (nowMs > lastTickMs) {
            lastTickMs = nowMs;
        }

        // Manual expiry must happen even when the sensor is dead. Otherwise a
        // NaN feed would pin the manual ON/OFF state forever.
        boolean manualExpired = false;
        boolean expiredReturnAuto = false;
        boolean expiredReturnDesiredOn = false;
        if (manualMode != ManualMode.NONE && nowMs >= manualUntilMs) {
            manualExpired = true;
            expiredReturnAuto = manualReturnAuto;
            expiredReturnDesiredOn = manualReturnDesiredOn;
            manualMode = ManualMode.NONE;
            manualUntilMs = 0L;
            autoEnabled = expiredReturnAuto;
        }

        if (Float.isNaN(tempC) || Float.isInfinite(tempC)) {
            dataMissing = true;
            if (manualExpired) {
                if (!expiredReturnAuto) {
                    autoEnabled = false;
                    hasCommandState = true;
                    setDesired(false, nowMs);
                } else if (!emergencyLatched) {
                    autoEnabled = true;
                    hasCommandState = true;
                    setDesired(expiredReturnDesiredOn, nowMs);
                }
            }
            reason = Reason.NO_DATA;
            return;
        }

        if (manualExpired && !expiredReturnAuto) {
            // Explicit return to STOPPED: no AUTO may be silently enabled.
            autoEnabled = false;
            hasCommandState = true;
            setDesired(false, nowMs);
        }

        addRawSample(nowMs, tempC);
        float smoothed = smooth(tempC);
        lastRawTempC = tempC;
        smoothedTempC = smoothed;
        dataMissing = false;

        updateEmergency(tempC, nowMs);
        updateWatchdog(smoothed, nowMs);

        if (emergencyLatched) {
            hasCommandState = true;
            setDesired(true, nowMs);
            reason = Reason.EMERGENCY;
            return;
        }

        if (manualMode != ManualMode.NONE) {
            setDesired(manualMode == ManualMode.ON, nowMs);
            reason = manualMode == ManualMode.ON ? Reason.MANUAL_ON : Reason.MANUAL_OFF;
            return;
        }

        if (!autoEnabled) {
            setDesired(false, nowMs);
            reason = Reason.STOPPED;
            return;
        }

        evaluateAutomatic(nowMs, tempC, smoothed);
    }

    private void evaluateAutomatic(long nowMs, float rawTempC, float smoothed) {
        hotCount = smoothed >= config.onTemp ? hotCount + 1 : 0;
        coolCount = smoothed <= config.offTemp ? coolCount + 1 : 0;

        boolean fastStart = !desiredOn && detectFastStart(nowMs, rawTempC);
        long minOnMs = config.minOnSec * 1000L;
        long minOffMs = config.minOffSec * 1000L;
        boolean startupDelay = (nowMs - autoEnabledAtMs) < config.startDelaySec * 1000L;

        if (desiredOn) {
            if (coolCount < CONFIRMATION_SAMPLES) {
                reason = coolCount == 0 ? Reason.AUTO_ON : Reason.CONFIRMING_OFF;
                return;
            }
            if (nowMs - lastTransitionMs < minOnMs) {
                reason = Reason.MIN_ON;
                return;
            }
            setDesired(false, nowMs);
            reason = Reason.AUTO_OFF;
            return;
        }

        // Fast start removes ONLY the two-sample confirmation. The start
        // delay and minOff relay protection remain mandatory.
        if (!fastStart && hotCount < CONFIRMATION_SAMPLES) {
            reason = hotCount == 0 ? Reason.AUTO_OFF : Reason.CONFIRMING_ON;
            return;
        }
        if (startupDelay) {
            reason = Reason.STARTUP_DELAY;
            return;
        }
        if (hasCommandState && nowMs - lastTransitionMs < minOffMs) {
            reason = Reason.MIN_OFF;
            return;
        }
        setDesired(true, nowMs);
        reason = fastStart ? Reason.FAST_START : Reason.AUTO_ON;
    }

    private void updateEmergency(float rawTempC, long nowMs) {
        int emergencyTemp = config.emergencyTemp();
        if (rawTempC >= emergencyTemp) {
            emergencyLatched = true;
            return;
        }
        if (emergencyLatched
                && rawTempC <= emergencyTemp - EMERGENCY_RESET_MARGIN_C) {
            emergencyLatched = false;
        }
    }

    private void updateWatchdog(float smoothed, long nowMs) {
        boolean running = desiredOn || (actualKnown && actualOn);
        float threshold = config.onTemp + WATCHDOG_MARGIN_C;
        if (!running || smoothed < threshold) {
            watchdogSinceMs = 0L;
            watchdogActive = false;
            return;
        }
        if (watchdogSinceMs == 0L) {
            watchdogSinceMs = nowMs;
        }
        if (nowMs - watchdogSinceMs >= WATCHDOG_MS) {
            watchdogActive = true;
        }
    }

    private boolean detectFastStart(long nowMs, float currentRawC) {
        if (currentRawC < config.onTemp) {
            return false;
        }
        for (RawSample sample : rawHistory) {
            long age = nowMs - sample.timestampMs;
            if (age < 0L || age > FAST_START_WINDOW_MS) {
                continue;
            }
            if (currentRawC - sample.tempC >= FAST_START_RISE_C) {
                return true;
            }
        }
        return false;
    }

    private void addRawSample(long nowMs, float tempC) {
        rawHistory.addLast(new RawSample(nowMs, tempC));
        while (rawHistory.size() > RAW_HISTORY_LIMIT) {
            rawHistory.removeFirst();
        }
        while (!rawHistory.isEmpty()
                && nowMs - rawHistory.peekFirst().timestampMs > FAST_START_WINDOW_MS * 4L) {
            rawHistory.removeFirst();
        }
    }

    private float smooth(float tempC) {
        smoothingWindow[smoothingPos] = tempC;
        smoothingPos = (smoothingPos + 1) % smoothingWindow.length;
        if (smoothingCount < smoothingWindow.length) {
            smoothingCount++;
        }
        float sum = 0f;
        for (int i = 0; i < smoothingCount; i++) {
            sum += smoothingWindow[i];
        }
        return sum / smoothingCount;
    }

    private void resetConfirmation() {
        hotCount = 0;
        coolCount = 0;
    }

    private void setDesired(boolean on, long nowMs) {
        if (desiredOn == on) {
            return;
        }
        desiredOn = on;
        hasCommandState = true;
        lastTransitionMs = nowMs;
    }

    // ------------------------------------------------------------------
    // Observed / actual state
    // ------------------------------------------------------------------

    /**
     * Reports whether the last one-way command reached the remote Binder.
     * Failed transactions leave the previous actual state untouched.
     */
    public synchronized void onFanCommandResult(boolean delivered, boolean on) {
        if (!delivered) {
            return;
        }
        actualOn = on;
        actualKnown = true;
    }

    /**
     * Forgets the observed fan state after a lost link or an undelivered
     * command. Used by the service before it publishes a stop status so the UI
     * cannot claim "running" from a stale flag.
     */
    public synchronized void markActualUnknown() {
        actualKnown = false;
        actualOn = false;
    }

    /** Records an MCU confirmation callback (0x3f7) for the fan state. */
    public synchronized void onFanConfirmed(boolean on) {
        actualOn = on;
        actualKnown = true;
    }

    public synchronized boolean isFanDesiredOn() {
        return desiredOn;
    }

    public synchronized boolean isFanActualOn() {
        return actualOn;
    }

    public synchronized boolean isActualStateKnown() {
        return actualKnown;
    }

    public synchronized boolean hasCommandState() {
        return hasCommandState;
    }

    public synchronized boolean isEmergency() {
        return emergencyLatched;
    }

    public synchronized boolean isWatchdog() {
        return watchdogActive;
    }

    public synchronized long getWatchdogElapsedMs(long nowMs) {
        if (watchdogSinceMs == 0L) {
            return 0L;
        }
        long elapsed = nowMs - watchdogSinceMs;
        return elapsed > 0L ? elapsed : 0L;
    }

    public synchronized float getSmoothedTempC() {
        return smoothedTempC;
    }

    public synchronized float getLastRawTempC() {
        return lastRawTempC;
    }

    public synchronized Reason getReason() {
        return reason;
    }

    public synchronized long getLastTickMs() {
        return lastTickMs;
    }

    public synchronized boolean isStartupDelayActive(long nowMs) {
        return autoEnabled
                && (nowMs - autoEnabledAtMs) < config.startDelaySec * 1000L;
    }

    /**
     * True when the last tick had no usable temperature data. The smoothed
     * value intentionally retains the last known temperature, so the UI must
     * use this flag (or {@link #getReason()} == {@link Reason#NO_DATA}) instead
     * of testing {@link #getSmoothedTempC()} for NaN after a sensor loss.
     */
    public synchronized boolean isDataMissing() {
        return dataMissing;
    }

    /** True when the last decision was based on valid temperature data. */
    public synchronized boolean hasValidTemperature() {
        return !dataMissing;
    }

    /**
     * Static helper used by the constructor and by settings validation.
     *
     * @return {@code max(configuredEmergency, onTemp + 6)}
     */
    public static int effectiveEmergencyTemp(int onTemp, int configuredEmergency) {
        return Math.max(configuredEmergency, onTemp + EMERGENCY_MARGIN_C);
    }

    /** Validates the hard threshold invariants, throwing on violation. */
    public static void validateThresholds(int onTemp, int offTemp, int configuredEmergency) {
        int effective = effectiveEmergencyTemp(onTemp, configuredEmergency);
        if (offTemp >= effective) {
            throw new IllegalArgumentException("offTemp (" + offTemp
                    + ") must be lower than the effective emergency temperature ("
                    + effective + ")");
        }
        if (offTemp > onTemp - HYSTERESIS_MARGIN_C) {
            throw new IllegalArgumentException("offTemp (" + offTemp
                    + ") must be <= onTemp - " + HYSTERESIS_MARGIN_C
                    + " (onTemp=" + onTemp + ")");
        }
    }
}

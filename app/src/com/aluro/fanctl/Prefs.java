package com.aluro.fanctl;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Typed, validated access to the on-device settings.
 *
 * <p>Every value is validated before it is written. Invalid or corrupted
 * values read back from disk are clamped, and the threshold pair is always
 * normalised to the hard invariant {@code offTemp <= onTemp - 4}. The
 * effective emergency threshold is exposed as
 * {@code max(configuredEmergency, onTemp + 6)}, exactly like the engine.</p>
 */
public final class Prefs {

    public static final String NAME = "fanctl";

    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_PRESET = "preset";
    public static final String KEY_ON_TEMP = "onTemp";
    public static final String KEY_OFF_TEMP = "offTemp";
    public static final String KEY_INTERVAL = "interval";
    public static final String KEY_MIN_ON = "minOn";
    public static final String KEY_MIN_OFF = "minOff";
    public static final String KEY_START_DELAY = "startDelay";
    public static final String KEY_EMERGENCY = "emergencyTemp";
    public static final String KEY_MANUAL_DURATION = "manualDurationSec";
    public static final String KEY_ENABLED_ZONES = "enabledZones";
    public static final String KEY_EXCLUDED_ZONES = "excludedZones";
    public static final String KEY_TURN_OFF_ON_STOP = "turnOffOnStop";
    public static final String KEY_TURN_OFF_ON_ACC = "turnOffOnAccOff";
    public static final String KEY_REASSERT = "reassertEnabled";
    public static final String KEY_NOTIFICATIONS = "notificationsEnabled";
    public static final String KEY_MODULE_ID = "moduleId";
    public static final String KEY_CMD_ID = "cmdId";
    /**
     * Explicit acknowledgement of the AMP/REM hardware risk. It is deliberately
     * {@code false} on a fresh install: until the owner reads the warning and
     * ticks the checkbox, the service must not send a single fan command.
     */
    public static final String KEY_REM_WARNING_ACCEPTED = "remWarningAccepted";
    public static final String KEY_LAST_ACC_OFF = "lastAccOffMs";
    public static final String KEY_LAST_ACC_ON = "lastAccOnMs";
    public static final String KEY_LAST_SHUTDOWN = "lastShutdownMs";
    public static final String KEY_LAST_SCREEN_ON = "lastScreenOnMs";

    public static final int DEFAULT_ON_TEMP = 58;
    public static final int DEFAULT_OFF_TEMP = 48;
    public static final int DEFAULT_INTERVAL = 5;
    public static final int DEFAULT_MIN_ON = 30;
    public static final int DEFAULT_MIN_OFF = 60;
    public static final int DEFAULT_START_DELAY = 20;
    public static final int DEFAULT_EMERGENCY = 80;
    public static final int DEFAULT_MANUAL_DURATION_SEC = 900;
    public static final int DEFAULT_MODULE_ID = 4;
    public static final int DEFAULT_CMD_ID = 7;

    public static final int MIN_ON_TEMP = 35;
    public static final int MAX_ON_TEMP = 95;
    public static final int MIN_OFF_TEMP = 20;
    public static final int MAX_OFF_TEMP = 90;
    public static final int MIN_INTERVAL = 2;
    public static final int MAX_INTERVAL = 60;
    public static final int MIN_MIN_ON = 10;
    public static final int MAX_MIN_ON = 600;
    public static final int MIN_MIN_OFF = 10;
    public static final int MAX_MIN_OFF = 900;
    public static final int MIN_START_DELAY = 0;
    public static final int MAX_START_DELAY = 300;
    public static final int MIN_EMERGENCY = 60;
    public static final int MAX_EMERGENCY = 110;
    public static final int MIN_MANUAL_DURATION = 30;
    public static final int MAX_MANUAL_DURATION = 3600;
    public static final int MAX_MODULE_ID = 255;
    public static final int MAX_CMD_ID = 255;
    public static final int MAX_ZONE_ENTRIES = 256;

    private static final Set<String> EMPTY_ZONES =
            Collections.unmodifiableSet(new HashSet<String>());

    private final SharedPreferences sp;

    public Prefs(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null");
        }
        this.sp = context.getApplicationContext()
                .getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------
    // AUTO flag
    // ------------------------------------------------------------------

    public boolean enabled() {
        return sp.getBoolean(KEY_ENABLED, false);
    }

    public synchronized void setEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    // ------------------------------------------------------------------
    // Preset and thresholds
    // ------------------------------------------------------------------

    public FanControllerEngine.Preset preset() {
        String raw = sp.getString(KEY_PRESET, FanControllerEngine.Preset.STANDARD.name());
        if (raw != null) {
            try {
                return FanControllerEngine.Preset.valueOf(raw);
            } catch (IllegalArgumentException ignored) {
                // Corrupted value: fall back to the documented default.
            }
        }
        return FanControllerEngine.Preset.STANDARD;
    }

    /**
     * Selects a preset. Non-custom presets write their factory thresholds and
     * timings. Selecting CUSTOM keeps the currently stored numbers as the
     * starting point for the owner's own values.
     */
    public synchronized void setPreset(FanControllerEngine.Preset preset) {
        if (preset == null) {
            throw new IllegalArgumentException("preset must not be null");
        }
        SharedPreferences.Editor editor = sp.edit();
        editor.putString(KEY_PRESET, preset.name());
        if (preset != FanControllerEngine.Preset.CUSTOM) {
            FanControllerEngine.PresetConfig config = preset.defaultConfig();
            editor.putInt(KEY_ON_TEMP, config.onTemp);
            editor.putInt(KEY_OFF_TEMP, config.offTemp);
            editor.putInt(KEY_INTERVAL, config.intervalSec);
            editor.putInt(KEY_MIN_ON, config.minOnSec);
            editor.putInt(KEY_MIN_OFF, config.minOffSec);
            editor.putInt(KEY_START_DELAY, config.startDelaySec);
            editor.putInt(KEY_EMERGENCY, config.emergencyConfigured);
        }
        editor.apply();
    }

    public synchronized int onTemp() {
        return thresholds()[0];
    }

    public synchronized int offTemp() {
        return thresholds()[1];
    }

    /** Sets ON and lowers OFF when the hard invariant would be violated. */
    public synchronized void setOnTemp(int value) {
        int[] current = thresholds();
        int on = clamp(value, MIN_ON_TEMP, MAX_ON_TEMP);
        int off = current[1];
        if (off > on - FanControllerEngine.HYSTERESIS_MARGIN_C) {
            off = on - FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        if (off < MIN_OFF_TEMP) {
            off = MIN_OFF_TEMP;
            on = Math.max(on, off + FanControllerEngine.HYSTERESIS_MARGIN_C);
        }
        persistThresholds(on, off);
    }

    /** Sets OFF and raises ON when the hard invariant would be violated. */
    public synchronized void setOffTemp(int value) {
        int[] current = thresholds();
        int on = current[0];
        int off = clamp(value, MIN_OFF_TEMP, MAX_OFF_TEMP);
        if (off > on - FanControllerEngine.HYSTERESIS_MARGIN_C) {
            on = off + FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        if (on > MAX_ON_TEMP) {
            on = MAX_ON_TEMP;
            off = on - FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        persistThresholds(on, off);
    }

    /** Atomically sets both thresholds, normalising them if needed. */
    public synchronized void setThresholds(int onTemp, int offTemp) {
        int on = clamp(onTemp, MIN_ON_TEMP, MAX_ON_TEMP);
        int off = clamp(offTemp, MIN_OFF_TEMP, MAX_OFF_TEMP);
        if (off > on - FanControllerEngine.HYSTERESIS_MARGIN_C) {
            off = on - FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        if (off < MIN_OFF_TEMP) {
            off = MIN_OFF_TEMP;
            on = Math.max(on, off + FanControllerEngine.HYSTERESIS_MARGIN_C);
        }
        persistThresholds(on, off);
    }

    private void persistThresholds(int on, int off) {
        int safeOn = clamp(on, MIN_ON_TEMP, MAX_ON_TEMP);
        int safeOff = clamp(off, MIN_OFF_TEMP, MAX_OFF_TEMP);
        if (safeOff > safeOn - FanControllerEngine.HYSTERESIS_MARGIN_C) {
            safeOff = safeOn - FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_ON_TEMP, safeOn)
                .putInt(KEY_OFF_TEMP, safeOff)
                .apply();
    }

    private int[] thresholds() {
        int on = clamp(sp.getInt(KEY_ON_TEMP, DEFAULT_ON_TEMP),
                MIN_ON_TEMP, MAX_ON_TEMP);
        int off = clamp(sp.getInt(KEY_OFF_TEMP, DEFAULT_OFF_TEMP),
                MIN_OFF_TEMP, MAX_OFF_TEMP);
        if (off > on - FanControllerEngine.HYSTERESIS_MARGIN_C) {
            off = on - FanControllerEngine.HYSTERESIS_MARGIN_C;
        }
        if (off < MIN_OFF_TEMP) {
            off = MIN_OFF_TEMP;
            on = Math.max(on, off + FanControllerEngine.HYSTERESIS_MARGIN_C);
        }
        return new int[]{on, off};
    }

    /** Configured emergency threshold; the effective one is never lower. */
    public int configuredEmergencyTemp() {
        return clamp(sp.getInt(KEY_EMERGENCY, DEFAULT_EMERGENCY),
                MIN_EMERGENCY, MAX_EMERGENCY);
    }

    /** Effective emergency threshold: max(configured, on + 6). */
    public int emergencyTemp() {
        return FanControllerEngine.effectiveEmergencyTemp(onTemp(),
                configuredEmergencyTemp());
    }

    public synchronized void setEmergencyTemp(int value) {
        int configured = clamp(value, MIN_EMERGENCY, MAX_EMERGENCY);
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_EMERGENCY, configured)
                .apply();
    }

    // ------------------------------------------------------------------
    // Timings
    // ------------------------------------------------------------------

    public int interval() {
        return clamp(sp.getInt(KEY_INTERVAL, DEFAULT_INTERVAL),
                MIN_INTERVAL, MAX_INTERVAL);
    }

    public synchronized void setInterval(int seconds) {
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_INTERVAL, clamp(seconds, MIN_INTERVAL, MAX_INTERVAL))
                .apply();
    }

    public int minOn() {
        return clamp(sp.getInt(KEY_MIN_ON, DEFAULT_MIN_ON),
                MIN_MIN_ON, MAX_MIN_ON);
    }

    public synchronized void setMinOn(int seconds) {
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_MIN_ON, clamp(seconds, MIN_MIN_ON, MAX_MIN_ON))
                .apply();
    }

    public int minOff() {
        return clamp(sp.getInt(KEY_MIN_OFF, DEFAULT_MIN_OFF),
                MIN_MIN_OFF, MAX_MIN_OFF);
    }

    public synchronized void setMinOff(int seconds) {
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_MIN_OFF, clamp(seconds, MIN_MIN_OFF, MAX_MIN_OFF))
                .apply();
    }

    public int startDelay() {
        return clamp(sp.getInt(KEY_START_DELAY, DEFAULT_START_DELAY),
                MIN_START_DELAY, MAX_START_DELAY);
    }

    public synchronized void setStartDelay(int seconds) {
        sp.edit()
                .putString(KEY_PRESET, FanControllerEngine.Preset.CUSTOM.name())
                .putInt(KEY_START_DELAY,
                        clamp(seconds, MIN_START_DELAY, MAX_START_DELAY))
                .apply();
    }

    public int manualDurationSec() {
        return clamp(sp.getInt(KEY_MANUAL_DURATION,
                        DEFAULT_MANUAL_DURATION_SEC),
                MIN_MANUAL_DURATION, MAX_MANUAL_DURATION);
    }

    public synchronized void setManualDurationSec(int seconds) {
        sp.edit().putInt(KEY_MANUAL_DURATION,
                clamp(seconds, MIN_MANUAL_DURATION,
                        MAX_MANUAL_DURATION)).apply();
    }

    // ------------------------------------------------------------------
    // Zone overrides
    // ------------------------------------------------------------------

    public Set<String> enabledZones() {
        return readZoneSet(KEY_ENABLED_ZONES);
    }

    public synchronized void setEnabledZones(Set<String> zones) {
        Set<String> enabled = sanitizeZones(zones);
        Set<String> excluded = readZoneSet(KEY_EXCLUDED_ZONES);
        removeAllIgnoreCase(enabled, excluded);
        sp.edit().putStringSet(KEY_ENABLED_ZONES, enabled).apply();
    }

    public Set<String> excludedZones() {
        return readZoneSet(KEY_EXCLUDED_ZONES);
    }

    public synchronized void setExcludedZones(Set<String> zones) {
        Set<String> excluded = sanitizeZones(zones);
        Set<String> enabled = readZoneSet(KEY_ENABLED_ZONES);
        removeAllIgnoreCase(enabled, excluded);
        SharedPreferences.Editor editor = sp.edit();
        editor.putStringSet(KEY_EXCLUDED_ZONES, excluded);
        editor.putStringSet(KEY_ENABLED_ZONES, enabled);
        editor.apply();
    }

    private Set<String> readZoneSet(String key) {
        Set<String> stored = sp.getStringSet(key, EMPTY_ZONES);
        return sanitizeZones(stored);
    }

    private static Set<String> sanitizeZones(Set<String> zones) {
        Set<String> result = new HashSet<String>();
        if (zones == null) {
            return result;
        }
        for (String raw : zones) {
            if (raw == null) {
                continue;
            }
            String value = raw.trim();
            if (value.isEmpty() || value.length() > 128) {
                continue;
            }
            result.add(value);
            if (result.size() >= MAX_ZONE_ENTRIES) {
                break;
            }
        }
        return result;
    }

    private static void removeAllIgnoreCase(Set<String> target, Set<String> remove) {
        if (target.isEmpty() || remove.isEmpty()) {
            return;
        }
        Set<String> normalized = new HashSet<String>();
        for (String value : remove) {
            normalized.add(value.toLowerCase(java.util.Locale.US));
        }
        java.util.Iterator<String> iterator = target.iterator();
        while (iterator.hasNext()) {
            String candidate = iterator.next();
            if (normalized.contains(candidate.toLowerCase(java.util.Locale.US))) {
                iterator.remove();
            }
        }
    }

    // ------------------------------------------------------------------
    // Toggles and hardware ids
    // ------------------------------------------------------------------

    public boolean turnOffOnStop() {
        return sp.getBoolean(KEY_TURN_OFF_ON_STOP, true);
    }

    public synchronized void setTurnOffOnStop(boolean value) {
        sp.edit().putBoolean(KEY_TURN_OFF_ON_STOP, value).apply();
    }

    public boolean turnOffOnAccOff() {
        return sp.getBoolean(KEY_TURN_OFF_ON_ACC, true);
    }

    public synchronized void setTurnOffOnAccOff(boolean value) {
        sp.edit().putBoolean(KEY_TURN_OFF_ON_ACC, value).apply();
    }

    public boolean reassertEnabled() {
        return sp.getBoolean(KEY_REASSERT, true);
    }

    public synchronized void setReassertEnabled(boolean value) {
        sp.edit().putBoolean(KEY_REASSERT, value).apply();
    }

    public boolean notificationsEnabled() {
        return sp.getBoolean(KEY_NOTIFICATIONS, true);
    }

    public synchronized void setNotificationsEnabled(boolean value) {
        sp.edit().putBoolean(KEY_NOTIFICATIONS, value).apply();
    }

    public int moduleId() {
        return clamp(sp.getInt(KEY_MODULE_ID, DEFAULT_MODULE_ID),
                0, MAX_MODULE_ID);
    }

    public synchronized void setModuleId(int value) {
        sp.edit().putInt(KEY_MODULE_ID, clamp(value, 0, MAX_MODULE_ID)).apply();
    }

    public int cmdId() {
        return clamp(sp.getInt(KEY_CMD_ID, DEFAULT_CMD_ID), 0, MAX_CMD_ID);
    }

    public synchronized void setCmdId(int value) {
        sp.edit().putInt(KEY_CMD_ID, clamp(value, 0, MAX_CMD_ID)).apply();
    }

    // ------------------------------------------------------------------
    // AMP / REM warning consent
    // ------------------------------------------------------------------

    /**
     * True only after the owner acknowledged that the fan output may share the
     * {@code AMP / REM} line with an external amplifier. The default is
     * {@code false}, so a fresh install (and a service started from BOOT or by
     * the widget) stays silent until the acknowledgement is stored.
     */
    public boolean remWarningAccepted() {
        return sp.getBoolean(KEY_REM_WARNING_ACCEPTED, false);
    }

    public synchronized void setRemWarningAccepted(boolean accepted) {
        sp.edit().putBoolean(KEY_REM_WARNING_ACCEPTED, accepted).apply();
    }

    // ------------------------------------------------------------------
    // Last system events (shown on the "System" screen)
    // ------------------------------------------------------------------

    public long lastAccOffMs() {
        return sp.getLong(KEY_LAST_ACC_OFF, 0L);
    }

    public synchronized void setLastAccOffMs(long value) {
        sp.edit().putLong(KEY_LAST_ACC_OFF, value).apply();
    }

    public long lastAccOnMs() {
        return sp.getLong(KEY_LAST_ACC_ON, 0L);
    }

    public synchronized void setLastAccOnMs(long value) {
        sp.edit().putLong(KEY_LAST_ACC_ON, value).apply();
    }

    public long lastShutdownMs() {
        return sp.getLong(KEY_LAST_SHUTDOWN, 0L);
    }

    public synchronized void setLastShutdownMs(long value) {
        sp.edit().putLong(KEY_LAST_SHUTDOWN, value).apply();
    }

    public long lastScreenOnMs() {
        return sp.getLong(KEY_LAST_SCREEN_ON, 0L);
    }

    public synchronized void setLastScreenOnMs(long value) {
        sp.edit().putLong(KEY_LAST_SCREEN_ON, value).apply();
    }

    // ------------------------------------------------------------------
    // Engine integration and reset
    // ------------------------------------------------------------------

    /**
     * Builds an engine configuration from the stored, normalised values. The
     * whole snapshot is taken under one lock so a concurrent UI edit cannot
     * produce a mismatched ON/OFF pair.
     */
    public synchronized FanControllerEngine.PresetConfig toPresetConfig() {
        int[] thresholds = thresholds();
        return new FanControllerEngine.PresetConfig(preset(), thresholds[0],
                thresholds[1], interval(), minOn(), minOff(), startDelay(),
                configuredEmergencyTemp());
    }

    /** Applies thresholds/timings/manual duration to an existing engine. */
    public void applyToEngine(FanControllerEngine engine) {
        if (engine == null) {
            throw new IllegalArgumentException("engine must not be null");
        }
        engine.setConfig(toPresetConfig());
        engine.setManualDurationMs(manualDurationSec() * 1000L);
    }

    /** Creates an engine matching the current settings and AUTO flag. */
    public FanControllerEngine createEngine() {
        FanControllerEngine engine = new FanControllerEngine();
        applyToEngine(engine);
        engine.setAutoEnabled(enabled());
        return engine;
    }

    /**
     * Restores documented defaults. The AUTO flag, the advanced module/cmd ids
     * and the AMP/REM acknowledgement are preserved because they describe the
     * device or an explicit hardware decision rather than tuning preferences.
     *
     * <p>The acknowledgement is kept on purpose: consent to a hardware risk is
     * not a tuning value. Dropping it on reset would silently re-block every
     * command while the modal warning only appears in {@code onCreate}, so the
     * owner would see a controller that stopped working with no explanation.
     * Keeping it also means a settings reset can never be mistaken for a new
     * acknowledgement. The flag changes only when the checkbox is ticked again
     * or the app data is cleared.</p>
     */
    public synchronized void resetDefaults() {
        boolean enabled = enabled();
        int moduleId = moduleId();
        int cmdId = cmdId();
        boolean remWarningAccepted = remWarningAccepted();
        SharedPreferences.Editor editor = sp.edit();
        editor.clear();
        editor.putBoolean(KEY_ENABLED, enabled);
        editor.putInt(KEY_MODULE_ID, moduleId);
        editor.putInt(KEY_CMD_ID, cmdId);
        editor.putBoolean(KEY_REM_WARNING_ACCEPTED, remWarningAccepted);
        editor.apply();
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }
}

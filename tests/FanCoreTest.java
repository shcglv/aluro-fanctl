import com.aluro.fanctl.FanControllerEngine;
import com.aluro.fanctl.SessionStats;
import com.aluro.fanctl.ServicePolicy;
import com.aluro.fanctl.TempReader;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Plain-JVM acceptance tests for F2.
 *
 * <p>No JUnit and no Android runtime: {@code tests/run-tests.ps1} executes
 * {@link #main(String[])} and a non-zero exit code is a failure. The test
 * covers the exact preset numbers, threshold validation, emergency priority
 * over manual OFF, manual-mode return semantics, fast start, min-on/min-off,
 * start delay, NaN/negative temperatures, the thermal-zone reader with a fake
 * sysfs tree, service lifecycle policy and session statistics.</p>
 */
public final class FanCoreTest {

    private static final String ANDROID_NAMESPACE =
            "http://schemas.android.com/apk/res/android";

    private static int checks;

    private FanCoreTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        testPresetNumbers();
        testValidation();
        testEmergencyPriorityOverManualOff();
        testEmergencyExactThreshold();
        testManualModeReturnSemantics();
        testManualExpiryWithoutData();
        testStopAndAutoSwitch();
        testFastStart();
        testMinOnAndMinOff();
        testStartDelay();
        testNanAndNegativeTemperatures();
        testWatchdog();
        testActualStateReporting();
        testTempReaderFakeSysfs();
        testSessionStats();
        testServicePolicy();
        testServiceWiringSource();
        testF2Manifest();
        System.out.println("FanCoreTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------
    // Engine: presets and validation
    // ------------------------------------------------------------------

    private static void testPresetNumbers() {
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L));
        assertConfig(engine, FanControllerEngine.Preset.STANDARD,
                58, 48, 5, 30, 60, 20, 80);

        engine.setPreset(FanControllerEngine.Preset.QUIET);
        assertConfig(engine, FanControllerEngine.Preset.QUIET,
                64, 52, 5, 30, 90, 25, 80);

        engine.setPreset(FanControllerEngine.Preset.SUMMER);
        assertConfig(engine, FanControllerEngine.Preset.SUMMER,
                50, 42, 3, 45, 30, 10, 80);

        engine.setCustomConfig(70, 60, 4, 20, 120, 5, 90);
        checkEquals(FanControllerEngine.Preset.CUSTOM, engine.getPreset(),
                "custom preset label");
        checkEquals(70, engine.getOnTemp(), "custom onTemp");
        checkEquals(60, engine.getOffTemp(), "custom offTemp");
        checkEquals(4, engine.getIntervalSec(), "custom interval");
        checkEquals(20, engine.getMinOnSec(), "custom minOn");
        checkEquals(120, engine.getMinOffSec(), "custom minOff");
        checkEquals(5, engine.getStartDelaySec(), "custom startDelay");
        checkEquals(90, engine.getConfiguredEmergencyTemp(),
                "custom configured emergency");
        checkEquals(80, FanControllerEngine.Preset.QUIET.defaultConfig()
                .emergencyTemp(), "QUIET effective emergency");
        checkTrue(FanControllerEngine.Preset.QUIET.defaultConfig().equals(
                        FanControllerEngine.Preset.QUIET.defaultConfig()),
                "preset config value equality");

        FanControllerEngine customEmergency = new FanControllerEngine(
                new FakeClock(0L));
        customEmergency.setCustomConfig(90, 86, 5, 30, 60, 20, 80);
        checkEquals(96, customEmergency.getEmergencyTemp(),
                "emergency = max(configured, on + 6)");
        checkEquals(96, FanControllerEngine.effectiveEmergencyTemp(90, 80),
                "effective emergency helper");
        checkEquals(80, FanControllerEngine.effectiveEmergencyTemp(58, 80),
                "default emergency keeps 80");
        checkEquals(76, FanControllerEngine.effectiveEmergencyTemp(70, 60),
                "configured emergency below ON + 6 is raised");
    }

    private static void testValidation() {
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new FanControllerEngine.PresetConfig(
                        FanControllerEngine.Preset.STANDARD,
                        58, 55, 5, 30, 60, 20, 80);
            }
        }, "offTemp > onTemp - 4 must be rejected");

        // The exact boundary is legal.
        new FanControllerEngine.PresetConfig(FanControllerEngine.Preset.STANDARD,
                58, 54, 5, 30, 60, 20, 80);

        // The emergency check is defense-in-depth: the hysteresis invariant
        // implies off < on - 4 < on + 6 <= effective emergency for every valid
        // config. This probe violates both rules, so it proves the dangerous
        // combination is rejected, not that the emergency branch is isolated.
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new FanControllerEngine.PresetConfig(
                        FanControllerEngine.Preset.CUSTOM,
                        70, 80, 5, 30, 60, 20, 80);
            }
        }, "dangerous OFF/emergency combination is rejected (defense-in-depth)");

        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                // 90/86 is valid (effective 96); the boundary probe 90/96 also
                // violates hysteresis, kept as defense-in-depth coverage.
                FanControllerEngine.validateThresholds(90, 86, 60);
                FanControllerEngine.validateThresholds(90, 96, 60);
            }
        }, "offTemp at/above the effective emergency boundary is rejected");

        FanControllerEngine.validateThresholds(90, 86, 80);
        checkEquals(96, FanControllerEngine.effectiveEmergencyTemp(90, 60),
                "effective emergency honors onTemp + 6");
        checkEquals(86, FanControllerEngine.effectiveEmergencyTemp(80, 80),
                "emergency threshold from the 80 C default");
        FanControllerEngine.PresetConfig boundary = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                80, 76, 5, 0, 0, 0, 80);
        checkEquals(86, boundary.emergencyTemp(),
                "valid config keeps OFF below effective emergency");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                new FanControllerEngine.PresetConfig(
                        FanControllerEngine.Preset.CUSTOM,
                        80, 77, 5, 0, 0, 0, 80);
            }
        }, "offTemp above onTemp - 4 is rejected");
    }

    // ------------------------------------------------------------------
    // Engine: safety priority
    // ------------------------------------------------------------------

    private static void testEmergencyPriorityOverManualOff() {
        // The service-level ACTION_MANUAL_OFF policy must start the tick loop;
        // otherwise the 15-minute timer and this emergency protection die on a
        // cold service start.
        checkTrue(ServicePolicy.manual().startTick,
                "ACTION_MANUAL_OFF starts the tick loop");
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L));
        engine.manualOff(1000L);
        checkEquals(FanControllerEngine.ManualMode.OFF, engine.getManualMode(),
                "manual OFF is active on a cold start");
        checkFalse(engine.isFanDesiredOn(), "cold manual OFF requests OFF");
        checkEquals(FanControllerEngine.DEFAULT_MANUAL_DURATION_MS,
                engine.getManualDurationMs(),
                "default manual duration is 15 minutes");

        engine.tick(5000L, 70f);
        checkFalse(engine.isFanDesiredOn(),
                "manual OFF keeps the fan off during the start delay");
        checkEquals(FanControllerEngine.ManualMode.OFF, engine.getManualMode(),
                "manual OFF survives ticks");

        engine.tick(10000L, 85f);
        checkTrue(engine.isFanDesiredOn(),
                "emergency overheat forces the fan on despite manual OFF");
        checkTrue(engine.isEmergency(), "emergency flag is latched");
        checkEquals(FanControllerEngine.Reason.EMERGENCY, engine.getReason(),
                "emergency reason wins over manual OFF");

        // A manual OFF command while the emergency latch is active must not
        // report a false MANUAL_OFF reason or request OFF.
        engine.manualOff(12000L);
        checkTrue(engine.isFanDesiredOn(),
                "manual OFF cannot override a latched emergency");
        checkEquals(FanControllerEngine.Reason.EMERGENCY, engine.getReason(),
                "manual OFF during emergency reports EMERGENCY, not MANUAL_OFF");

        engine.tick(15000L, 79f);
        checkTrue(engine.isEmergency(),
                "emergency stays latched until emergency - 8");
        checkTrue(engine.isFanDesiredOn(), "forced fan stays on while latched");

        engine.tick(20000L, 72f);
        checkFalse(engine.isEmergency(),
                "emergency resets at emergency - 8 (exact boundary)");
        checkFalse(engine.isFanDesiredOn(),
                "after the alarm clears, the still-active manual OFF wins again");
        checkEquals(FanControllerEngine.ManualMode.OFF, engine.getManualMode(),
                "manual OFF remains active after the emergency");

        long remaining = engine.getManualRemainingMs(30000L);
        checkTrue(remaining > 800000L && remaining <= 900000L,
                "manual countdown is exposed: " + remaining);

        // An emergency must also ignore the start delay on a fresh engine.
        FanControllerEngine cold = new FanControllerEngine(new FakeClock(0L));
        cold.tick(1000L, 85f);
        checkTrue(cold.isFanDesiredOn(), "emergency ignores startDelay");
        checkTrue(cold.isEmergency(), "cold emergency latched");
    }

    private static void testEmergencyExactThreshold() {
        FanControllerEngine engine = new FanControllerEngine(
                new FakeClock(0L), FanControllerEngine.Preset.CUSTOM, true);
        engine.setCustomConfig(50, 40, 5, 10, 10, 0, 80);
        engine.tick(0L, 80f);
        checkTrue(engine.isEmergency(),
                "temp >= emergencyTemp triggers at the exact threshold");
        checkTrue(engine.isFanDesiredOn(),
                "exact-threshold emergency forces the fan on");
    }

    private static void testManualModeReturnSemantics() {
        // STOPPED before the manual command: do not silently enable AUTO.
        FanControllerEngine stopped = new FanControllerEngine(
                new FakeClock(0L), FanControllerEngine.Preset.STANDARD, false);
        stopped.manualOn(0L);
        checkTrue(stopped.isFanDesiredOn(), "manual ON requests ON");
        stopped.tick(900001L, 40f);
        checkFalse(stopped.isAutoEnabled(),
                "manual expiry from STOPPED must not enable AUTO");
        checkFalse(stopped.isFanDesiredOn(),
                "manual expiry from STOPPED returns to OFF");
        checkEquals(FanControllerEngine.ManualMode.NONE,
                stopped.getManualMode(), "manual mode cleared on expiry");
        checkEquals(FanControllerEngine.Reason.STOPPED, stopped.getReason(),
                "manual expiry from STOPPED reports STOPPED");

        // AUTO before the command: auto control resumes exactly.
        FanControllerEngine auto = new FanControllerEngine(new FakeClock(0L));
        auto.manualOff(0L);
        auto.tick(900001L, 40f);
        checkTrue(auto.isAutoEnabled(),
                "manual expiry from AUTO keeps AUTO enabled");
        checkFalse(auto.isFanDesiredOn(),
                "AUTO is back but the cool temperature keeps the fan off");
        checkEquals(FanControllerEngine.ManualMode.NONE,
                auto.getManualMode(), "AUTO manual mode cleared");
        checkEquals(FanControllerEngine.Reason.AUTO_OFF, auto.getReason(),
                "AUTO control evaluates again after manual expiry");

        // manualReset restores STOPPED immediately.
        FanControllerEngine resetStopped = new FanControllerEngine(
                new FakeClock(0L), FanControllerEngine.Preset.STANDARD, false);
        resetStopped.manualOn(0L);
        resetStopped.manualReset(1000L);
        checkFalse(resetStopped.isAutoEnabled(),
                "manualReset from STOPPED stays STOPPED");
        checkFalse(resetStopped.isFanDesiredOn(),
                "manualReset from STOPPED requests OFF");
        checkEquals(FanControllerEngine.ManualMode.NONE,
                resetStopped.getManualMode(), "manualReset clears manual mode");

        // manualReset restores AUTO immediately.
        FanControllerEngine resetAuto = new FanControllerEngine(new FakeClock(0L));
        resetAuto.manualOff(0L);
        resetAuto.manualReset(1000L);
        checkTrue(resetAuto.isAutoEnabled(),
                "manualReset from AUTO restores AUTO");
        checkEquals(FanControllerEngine.ManualMode.NONE,
                resetAuto.getManualMode(), "manualReset clears AUTO override");
    }

    private static void testManualExpiryWithoutData() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 0, 0, 80);

        // AUTO with the fan pre-manually OFF: after manual ON expires during a
        // dead sensor the engine must return to AUTO+OFF, not stay manual ON.
        FanControllerEngine fromAutoOff = new FanControllerEngine(
                new FakeClock(0L), config, true);
        fromAutoOff.tick(0L, 40f);
        checkFalse(fromAutoOff.isFanDesiredOn(), "pre-manual AUTO state is OFF");
        fromAutoOff.manualOn(1000L);
        checkTrue(fromAutoOff.isFanDesiredOn(), "manual ON overrides AUTO");
        fromAutoOff.tick(901001L, Float.NaN);
        checkEquals(FanControllerEngine.ManualMode.NONE,
                fromAutoOff.getManualMode(),
                "manual mode expires even when temperature is NaN");
        checkEquals(0L, fromAutoOff.getManualRemainingMs(901001L),
                "manual countdown does not stay stuck after NaN expiry");
        checkTrue(fromAutoOff.isAutoEnabled(),
                "manual expiry during NaN returns to AUTO");
        checkFalse(fromAutoOff.isFanDesiredOn(),
                "manual expiry during NaN restores the pre-manual AUTO OFF state");
        checkEquals(FanControllerEngine.Reason.NO_DATA, fromAutoOff.getReason(),
                "NaN tick is reported as no-data");
        checkTrue(fromAutoOff.isDataMissing(),
                "manual expiry during NaN keeps the missing-data flag");

        // AUTO with the fan pre-manually ON: manual OFF expiry during NaN must
        // restore the pre-manual AUTO ON state.
        FanControllerEngine fromAutoOn = new FanControllerEngine(
                new FakeClock(0L), config, true);
        fromAutoOn.tick(0L, 60f);
        fromAutoOn.tick(5000L, 60f);
        checkTrue(fromAutoOn.isFanDesiredOn(), "pre-manual AUTO state is ON");
        fromAutoOn.manualOff(6000L);
        checkFalse(fromAutoOn.isFanDesiredOn(), "manual OFF overrides AUTO");
        fromAutoOn.tick(906001L, Float.NaN);
        checkEquals(FanControllerEngine.ManualMode.NONE,
                fromAutoOn.getManualMode(), "manual OFF expires during NaN");
        checkTrue(fromAutoOn.isAutoEnabled(),
                "manual OFF expiry during NaN returns to AUTO");
        checkTrue(fromAutoOn.isFanDesiredOn(),
                "manual expiry during NaN restores the pre-manual AUTO ON state");

        // STOPPED must remain STOPPED/OFF even when the sensor is dead.
        FanControllerEngine stopped = new FanControllerEngine(
                new FakeClock(0L), config, false);
        stopped.manualOn(0L);
        stopped.tick(900001L, Float.NaN);
        checkEquals(FanControllerEngine.ManualMode.NONE,
                stopped.getManualMode(), "STOPPED manual expiry during NaN");
        checkFalse(stopped.isAutoEnabled(),
                "manual expiry during NaN must not silently enable AUTO");
        checkFalse(stopped.isFanDesiredOn(),
                "STOPPED manual expiry during NaN requests OFF");

        // manualReset must also avoid evaluating a stale smoothed value after
        // the sensor has gone missing.
        FanControllerEngine resetNoData = new FanControllerEngine(
                new FakeClock(0L), config, true);
        resetNoData.manualOn(0L);
        resetNoData.manualReset(1000L);
        checkEquals(FanControllerEngine.ManualMode.NONE,
                resetNoData.getManualMode(), "manualReset clears no-data override");
        checkTrue(resetNoData.isAutoEnabled(), "manualReset keeps AUTO");
        checkFalse(resetNoData.isFanDesiredOn(),
                "manualReset with no data restores the pre-manual OFF state");
    }

    // ------------------------------------------------------------------
    // Engine: timing rules
    // ------------------------------------------------------------------

    private static void testStopAndAutoSwitch() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 0, 0, 80);
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                config, true);
        engine.tick(0L, 60f);
        engine.tick(5000L, 60f);
        checkTrue(engine.isFanDesiredOn(), "engine runs before stop");

        engine.setAutoEnabled(false, 10000L);
        checkFalse(engine.isAutoEnabled(), "setAutoEnabled(false) disables AUTO");
        checkFalse(engine.isFanDesiredOn(), "setAutoEnabled(false) requests OFF");
        checkTrue(engine.isStopped(), "engine reports STOPPED");

        engine.setAutoEnabled(true, 20000L);
        checkTrue(engine.isAutoEnabled(), "setAutoEnabled(true) re-enables AUTO");
        engine.tick(25000L, 60f);
        engine.tick(30000L, 60f);
        checkTrue(engine.isFanDesiredOn(), "AUTO can start the fan again");

        engine.stop();
        checkFalse(engine.isAutoEnabled(), "stop() disables AUTO");
        checkFalse(engine.isFanDesiredOn(), "stop() requests OFF");

        // Explicit STOP is the chosen user override: it clears a latched
        // emergency and requests OFF so the service can honestly stop.
        FanControllerEngine emergency = new FanControllerEngine(
                new FakeClock(0L), config, true);
        emergency.tick(0L, 90f);
        checkTrue(emergency.isEmergency(), "emergency latched before stop");
        checkTrue(emergency.isFanDesiredOn(), "emergency fan on before stop");
        emergency.stop();
        checkFalse(emergency.isEmergency(),
                "explicit stop() clears the emergency latch");
        checkFalse(emergency.isFanDesiredOn(),
                "explicit stop() requests OFF even after an emergency");
        checkFalse(emergency.isAutoEnabled(), "explicit stop() disables AUTO");
    }

    private static void testFastStart() {
        FanControllerEngine.PresetConfig fastConfig = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 0, 0, 80);

        FanControllerEngine fast = new FanControllerEngine(new FakeClock(0L),
                fastConfig, true);
        fast.tick(0L, 45f);
        checkFalse(fast.isFanDesiredOn(), "45 C is below the ON threshold");
        fast.tick(5000L, 50f);
        checkTrue(fast.isFanDesiredOn(),
                "a +5 C rise within 5 s starts the fan immediately");
        checkEquals(FanControllerEngine.Reason.FAST_START, fast.getReason(),
                "fast start reason is reported");

        FanControllerEngine slow = new FanControllerEngine(new FakeClock(0L),
                fastConfig, true);
        slow.tick(0L, 45f);
        slow.tick(11000L, 50f);
        checkFalse(slow.isFanDesiredOn(),
                "a rise spread over 11 s is not a fast start");
        checkEquals(FanControllerEngine.Reason.AUTO_OFF, slow.getReason(),
                "slow rise stays in automatic mode");

        FanControllerEngine below = new FanControllerEngine(new FakeClock(0L),
                fastConfig, true);
        below.tick(0L, 40f);
        below.tick(5000L, 44f);
        checkFalse(below.isFanDesiredOn(),
                "a fast rise below the ON threshold must not start the fan");

        FanControllerEngine boundary = new FanControllerEngine(new FakeClock(0L),
                fastConfig, true);
        boundary.tick(0L, 46f);
        boundary.tick(10000L, 50f);
        checkTrue(boundary.isFanDesiredOn(),
                "+4 C at exactly 10 s is a fast start");

        // Fast start removes the two-sample confirmation ONLY. The start
        // delay still blocks it.
        FanControllerEngine.PresetConfig delayConfig = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 10, 0, 300, 80);
        FanControllerEngine delayed = new FanControllerEngine(new FakeClock(0L),
                delayConfig, true);
        delayed.tick(0L, 45f);
        delayed.tick(5000L, 50f);
        checkFalse(delayed.isFanDesiredOn(),
                "fast start cannot bypass the start delay");
        checkEquals(FanControllerEngine.Reason.STARTUP_DELAY,
                delayed.getReason(), "start delay wins over fast start");
        delayed.tick(300000L, 45f);
        delayed.tick(305000L, 50f);
        checkTrue(delayed.isFanDesiredOn(),
                "fast start works immediately after the start delay expires");
        checkEquals(FanControllerEngine.Reason.FAST_START, delayed.getReason(),
                "fast-start reason after delay expiry");

        // Fast start also cannot bypass minOff relay protection.
        FanControllerEngine.PresetConfig minOffConfig = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 600, 0, 80);
        FanControllerEngine minOff = new FanControllerEngine(new FakeClock(0L),
                minOffConfig, true);
        minOff.tick(0L, 55f);
        minOff.tick(5000L, 55f);
        checkTrue(minOff.isFanDesiredOn(), "fan on before minOff test");
        minOff.tick(10000L, 30f);
        minOff.tick(15000L, 30f);
        minOff.tick(20000L, 30f);
        checkFalse(minOff.isFanDesiredOn(),
                "cooling turns the fan off before the rapid rise");
        minOff.tick(25000L, 50f);
        checkFalse(minOff.isFanDesiredOn(),
                "fast rise cannot bypass minOff");
        checkEquals(FanControllerEngine.Reason.MIN_OFF, minOff.getReason(),
                "minOff wins over fast start");
        minOff.tick(615000L, 45f);
        minOff.tick(620000L, 50f);
        checkTrue(minOff.isFanDesiredOn(),
                "fast start works immediately after minOff expires");
        checkEquals(FanControllerEngine.Reason.FAST_START, minOff.getReason(),
                "fast-start reason after minOff expiry");
    }

    private static void testMinOnAndMinOff() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 60, 120, 0, 80);
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                config, true);

        engine.tick(0L, 55f);
        engine.tick(5000L, 55f);
        checkTrue(engine.isFanDesiredOn(),
                "fan starts after two hot samples when no earlier off state exists");

        engine.tick(10000L, 30f);
        engine.tick(15000L, 30f);
        engine.tick(20000L, 30f);
        checkTrue(engine.isFanDesiredOn(),
                "minOn keeps the fan on before 60 s");
        checkEquals(FanControllerEngine.Reason.MIN_ON, engine.getReason(),
                "minOn reason is reported");

        engine.tick(65000L, 30f);
        checkFalse(engine.isFanDesiredOn(),
                "fan turns off once minOn has elapsed");
        checkEquals(FanControllerEngine.Reason.AUTO_OFF, engine.getReason(),
                "off transition reason");

        // minOff is tested on a separate engine: a large temperature jump
        // would legitimately trigger the rapid-start path instead.
        FanControllerEngine minOffEngine = new FanControllerEngine(
                new FakeClock(0L), config, true);
        minOffEngine.manualOff(0L);
        minOffEngine.manualReset(1000L);
        minOffEngine.tick(5000L, 55f);
        minOffEngine.tick(10000L, 55f);
        checkFalse(minOffEngine.isFanDesiredOn(),
                "minOff keeps the fan off before 120 s");
        checkEquals(FanControllerEngine.Reason.MIN_OFF,
                minOffEngine.getReason(), "minOff reason is reported");

        minOffEngine.tick(120000L, 55f);
        checkTrue(minOffEngine.isFanDesiredOn(),
                "fan restarts after minOff has elapsed");
        checkEquals(FanControllerEngine.Reason.AUTO_ON,
                minOffEngine.getReason(), "on transition reason after minOff");
    }

    private static void testStartDelay() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 10, 10, 30, 80);
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                config, true);

        engine.tick(0L, 55f);
        engine.tick(5000L, 55f);
        checkFalse(engine.isFanDesiredOn(),
                "start delay blocks automatic ON");
        checkEquals(FanControllerEngine.Reason.STARTUP_DELAY, engine.getReason(),
                "start delay reason is reported");

        engine.tick(30000L, 55f);
        checkTrue(engine.isFanDesiredOn(),
                "fan starts when the start delay has elapsed");

        // The start delay must not block a manual ON command.
        FanControllerEngine manual = new FanControllerEngine(new FakeClock(0L),
                config, true);
        manual.tick(0L, 55f);
        manual.manualOn(1000L);
        checkTrue(manual.isFanDesiredOn(),
                "manual ON bypasses the start delay");
    }

    private static void testNanAndNegativeTemperatures() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 0, 0, 80);
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                config, true);
        engine.tick(0L, 60f);
        engine.tick(5000L, 60f);
        checkTrue(engine.isFanDesiredOn(), "warm engine running before NaN");
        checkFalse(engine.isDataMissing(), "valid data is marked fresh");

        float smoothedBefore = engine.getSmoothedTempC();
        boolean desiredBefore = engine.isFanDesiredOn();
        engine.tick(20000L, Float.NaN);
        checkEquals(FanControllerEngine.Reason.NO_DATA, engine.getReason(),
                "NaN reports no data");
        checkTrue(engine.isDataMissing(),
                "NaN marks the data as missing even though smoothed is stale");
        checkFalse(engine.hasValidTemperature(),
                "no-data flag is reflected by hasValidTemperature");
        checkEquals(Boolean.valueOf(desiredBefore),
                Boolean.valueOf(engine.isFanDesiredOn()),
                "NaN does not change the desired state");
        checkEquals(Float.valueOf(smoothedBefore),
                Float.valueOf(engine.getSmoothedTempC()),
                "NaN does not change the smoothed value");

        engine.tick(25000L, Float.POSITIVE_INFINITY);
        checkEquals(FanControllerEngine.Reason.NO_DATA, engine.getReason(),
                "infinite temperature reports no data");
        checkEquals(Boolean.valueOf(desiredBefore),
                Boolean.valueOf(engine.isFanDesiredOn()),
                "infinite temperature does not change state");

        // Emergency remains latched while data is missing.
        FanControllerEngine emergency = new FanControllerEngine(new FakeClock(0L));
        emergency.tick(0L, 85f);
        emergency.tick(5000L, Float.NaN);
        checkTrue(emergency.isEmergency(), "NaN does not clear the emergency latch");
        checkTrue(emergency.isFanDesiredOn(), "NaN does not turn off emergency cooling");

        // -15 C is a valid reading, not a reason to discard the sensor.
        FanControllerEngine cold = new FanControllerEngine(new FakeClock(0L),
                config, true);
        cold.tick(0L, -15f);
        checkFalse(cold.isFanDesiredOn(), "-15 C does not start the fan");
        checkFalse(Float.isNaN(cold.getLastRawTempC()),
                "-15 C is accepted as a raw temperature");
        checkEquals(-15f, cold.getLastRawTempC(), "-15 C raw value");
        cold.tick(5000L, -15f);
        checkEquals(-15f, cold.getSmoothedTempC(), "negative smoothed value");

        // A positive temperature is still needed to start.
        cold.tick(10000L, 51f);
        cold.tick(15000L, 51f);
        cold.tick(20000L, 51f);
        cold.tick(25000L, 51f);
        checkTrue(cold.isFanDesiredOn(), "valid heat starts the fan after cold data");
    }

    private static void testWatchdog() {
        FanControllerEngine.PresetConfig config = new FanControllerEngine.PresetConfig(
                FanControllerEngine.Preset.CUSTOM,
                50, 40, 5, 0, 0, 0, 80);

        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                config, true);
        engine.tick(0L, 55f);
        engine.tick(5000L, 55f);
        checkTrue(engine.isFanDesiredOn(), "fan on before watchdog");

        // Reach the watchdog threshold (58 C) with the 3-sample average.
        engine.tick(10000L, 59f);
        engine.tick(15000L, 59f);
        engine.tick(20000L, 59f);
        checkFalse(engine.isWatchdog(), "watchdog not raised before five minutes");

        engine.tick(320000L, 59f);
        checkTrue(engine.isWatchdog(),
                "watchdog raised after five minutes above onTemp + 8");
        checkTrue(engine.getWatchdogElapsedMs(320000L) >= 300000L,
                "watchdog elapsed time is exposed");
        checkTrue(engine.isFanDesiredOn(), "watchdog does not silently stop the fan");

        engine.tick(325000L, 30f);
        checkFalse(engine.isWatchdog(), "watchdog clears when temperature drops");

        // The watchdog also runs while a manual ON is active.
        FanControllerEngine manual = new FanControllerEngine(new FakeClock(0L),
                config, true);
        manual.manualOn(0L);
        manual.tick(0L, 55f);
        manual.tick(5000L, 55f);
        manual.tick(10000L, 59f);
        manual.tick(15000L, 59f);
        manual.tick(20000L, 59f);
        manual.tick(320000L, 59f);
        checkEquals(FanControllerEngine.ManualMode.ON, manual.getManualMode(),
                "manual ON remains active during watchdog");
        checkTrue(manual.isWatchdog(),
                "watchdog runs independently of the manual mode");
    }

    private static void testActualStateReporting() {
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(0L),
                new FanControllerEngine.PresetConfig(
                        FanControllerEngine.Preset.CUSTOM,
                        50, 40, 5, 0, 0, 0, 80), true);
        engine.tick(0L, 60f);
        engine.tick(5000L, 60f);
        checkTrue(engine.isFanDesiredOn(), "desired state is ON");
        checkFalse(engine.isActualStateKnown(), "actual state starts unknown");
        checkFalse(engine.isFanActualOn(), "unknown actual state is off");

        engine.onFanCommandResult(false, true);
        checkFalse(engine.isActualStateKnown(),
                "failed transaction does not change the actual state");
        engine.onFanCommandResult(true, true);
        checkTrue(engine.isActualStateKnown(), "delivered command becomes known");
        checkTrue(engine.isFanActualOn(), "delivered ON becomes actual ON");
        engine.onFanConfirmed(false);
        checkFalse(engine.isFanActualOn(),
                "MCU 0x3f7 confirmation updates the actual state");
    }

    // ------------------------------------------------------------------
    // TempReader
    // ------------------------------------------------------------------

    private static void testTempReaderFakeSysfs() throws Exception {
        Path root = Files.createTempDirectory("fanctl-tempreader-");
        try {
            createZone(root, 0, "cpu-thermal", "65000");
            createZone(root, 1, "sc27xx-fgu", "65000");
            createZone(root, 2, "gpu-thmzone", "-15000");
            createZone(root, 3, "ambient-thermal", "40000");
            createZoneWithInvalidTemp(root, 4, "broken-zone");
            createZone(root, 5, "battery", "95000");
            createZone(root, 6, "cpu-thermal", "200000");

            TempReader reader = new TempReader(root.toFile());
            TempReader.ScanResult result = reader.scan();
            checkEquals(7, result.getZones().size(), "all thermal zones listed");
            checkEquals(65f, result.getWorkingTempC(),
                    "priority max wins over other/battery zones");
            checkTrue(result.getWorkingZone() != null
                            && "cpu-thermal".equals(result.getWorkingZone().getType()),
                    "working zone is the CPU priority zone");
            checkEquals(2, result.getPriorityCount(), "priority zone count");
            checkEquals(1, result.getOtherCount(), "other zone count");
            checkEquals(2, result.getIgnoredBatteryCount(),
                    "battery/fgu zones counted as ignored");
            checkEquals(2, result.getInvalidCount(), "invalid zone count");

            TempReader.Zone gpu = findZone(result, "thermal_zone2");
            checkEquals(TempReader.Classification.PRIORITY,
                    gpu.getClassification(), "GPU is a priority zone");
            checkEquals(-15f, gpu.getTempC(), "negative zone temperature preserved");
            checkTrue(gpu.isSelected(), "negative priority zone is selected");

            TempReader.Zone fgu = findZone(result, "thermal_zone1");
            checkEquals(TempReader.Classification.IGNORED_BATTERY,
                    fgu.getClassification(), "fuel-gauge zone is ignored");
            checkFalse(fgu.isSelected(), "ignored battery zone is not selected");

            TempReader.Zone other = findZone(result, "thermal_zone3");
            checkEquals(TempReader.Classification.OTHER,
                    other.getClassification(), "ambient zone is OTHER");

            TempReader.Zone invalid = findZone(result, "thermal_zone4");
            checkEquals(TempReader.Classification.INVALID,
                    invalid.getClassification(), "unparsable zone is INVALID");
            checkFalse(invalid.isSelected(), "invalid zone is not selected");

            // Exclusion by directory key.
            Set<String> excluded = new HashSet<String>();
            excluded.add("thermal_zone0");
            TempReader excludedCpu = new TempReader(root.toFile(),
                    Collections.<String>emptySet(), excluded);
            checkEquals(-15f, excludedCpu.scan().getWorkingTempC(),
                    "excluding the only warm priority zone falls back to GPU priority");

            // Exclude all priority zones: fall back to OTHER 40 C, never battery.
            excluded.add("thermal_zone2");
            TempReader noPriority = new TempReader(root.toFile(),
                    Collections.<String>emptySet(), excluded);
            TempReader.ScanResult noPriorityResult = noPriority.scan();
            checkEquals(40f, noPriorityResult.getWorkingTempC(),
                    "OTHER zone is used when no priority zone remains");
            checkEquals("ambient-thermal",
                    noPriorityResult.getWorkingZone().getType(),
                    "fallback zone is ambient");

            // A non-empty enabled set is a strict whitelist.
            Set<String> onlyAmbient = new HashSet<String>();
            onlyAmbient.add("ambient-thermal");
            TempReader whitelisted = new TempReader(root.toFile(), onlyAmbient,
                    Collections.<String>emptySet());
            TempReader.ScanResult whitelistResult = whitelisted.scan();
            checkEquals(40f, whitelistResult.getWorkingTempC(),
                    "enabled zone whitelist selects only the requested zone");
            checkFalse(findZone(whitelistResult, "thermal_zone0").isSelected(),
                    "non-whitelisted priority zone is not selected");

            // Explicitly enabling a battery zone overrides the heuristic.
            Set<String> battery = new HashSet<String>();
            battery.add("thermal_zone5");
            TempReader manualBattery = new TempReader(root.toFile(), battery,
                    Collections.<String>emptySet());
            TempReader.ScanResult batteryResult = manualBattery.scan();
            checkEquals(95f, batteryResult.getWorkingTempC(),
                    "explicitly enabled battery zone is usable");
            TempReader.Zone batteryZone = findZone(batteryResult, "thermal_zone5");
            checkEquals(TempReader.Classification.IGNORED_BATTERY,
                    batteryZone.getClassification(),
                    "manual override keeps the raw classification for the UI");
            checkTrue(batteryZone.isManuallyEnabled(),
                    "manually enabled flag is exposed");
            checkTrue(batteryZone.isPriorityEligible(),
                    "manually enabled battery zone is treated as prioritized");

            // Excluded always wins over enabled.
            Set<String> both = new HashSet<String>();
            both.add("thermal_zone3");
            TempReader bothReader = new TempReader(root.toFile(), both, both);
            checkTrue(Float.isNaN(bothReader.scan().getWorkingTempC()),
                    "excluded wins over enabled");

            // Boundary range and missing root.
            Path rangeRoot = Files.createTempDirectory("fanctl-range-");
            try {
                createZone(rangeRoot, 0, "soc-thermal", "-40000");
                createZone(rangeRoot, 1, "cluster0-thmzone", "150000");
                TempReader rangeReader = new TempReader(rangeRoot.toFile());
                TempReader.ScanResult rangeResult = rangeReader.scan();
                checkEquals(150f, rangeResult.getWorkingTempC(),
                        "+150 C boundary is valid");
                checkEquals(2, rangeResult.getPriorityCount(),
                        "both boundary zones are priority");
                checkEquals(0, rangeResult.getInvalidCount(),
                        "boundary temperatures are not invalid");
            } finally {
                deleteRecursively(rangeRoot);
            }

            TempReader missing = new TempReader(
                    new File(root.toFile(), "does-not-exist"));
            TempReader.ScanResult empty = missing.scan();
            checkTrue(Float.isNaN(empty.getWorkingTempC()),
                    "missing sysfs root yields no working temperature");
            checkFalse(empty.hasData(), "missing root has no data");

            TempReader.ScanResult asyncResult = new TempReader(root.toFile())
                    .scan();
            checkEquals(65f, asyncResult.getWorkingTempC(),
                    "direct scan remains deterministic");
        } finally {
            deleteRecursively(root);
        }
    }

    // ------------------------------------------------------------------
    // Session statistics
    // ------------------------------------------------------------------

    private static void testSessionStats() {
        SessionStats stats = new SessionStats();
        checkEquals(720, stats.capacity(), "default history capacity is 720");
        for (int i = 0; i < 730; i++) {
            stats.addSample(i * 1000L, 40f + (i % 20), i % 2 == 1, false);
        }
        checkEquals(720, stats.size(), "ring keeps at most 720 points");
        SessionStats.Snapshot full = stats.snapshot();
        checkEquals(10000L, full.windowStartMs(),
                "oldest retained timestamp after overwrite");
        checkEquals(729000L, full.windowEndMs(),
                "newest retained timestamp");
        checkEquals(719000L, full.windowMs(),
                "graph window uses real timestamps");

        SessionStats windowed = new SessionStats();
        windowed.addSample(1000L, 40f, false, false);
        windowed.addSample(6000L, 50f, false, false);
        windowed.addSample(11000L, 60f, true, false);
        windowed.addSample(31000L, 55f, true, true);
        windowed.addSample(41000L, 45f, true, false);
        SessionStats.Snapshot snapshot = windowed.snapshot();
        checkEquals(5, snapshot.size(), "all five samples retained");
        checkEquals(40000L, snapshot.windowMs(),
                "graph window is last - first, not interval * points");
        checkEquals(30000L, snapshot.onTimeMs(),
                "time-weighted on duration");
        checkEquals(75d, snapshot.onPercent(), "time-weighted on percentage");
        checkEquals(1, snapshot.cycles(), "one fan-on cycle");
        checkEquals(40f, snapshot.minTempC(), "minimum temperature");
        checkEquals(60f, snapshot.maxTempC(), "maximum temperature");
        checkEquals(10000L, snapshot.emergencyTimeMs(),
                "emergency time is tracked");
        SessionStats.Point[] points = snapshot.points();
        checkEquals(1000L, points[0].timestampMs,
                "snapshot points are oldest to newest");
        checkTrue(points[0] != null && !points[0].fanOn,
                "snapshot point values are retained");

        // A single point has no elapsed window and cannot claim a percentage.
        SessionStats single = new SessionStats();
        single.addSample(5000L, 55f, true, false);
        SessionStats.Snapshot singleSnapshot = single.snapshot();
        checkEquals(0L, singleSnapshot.windowMs(), "single-point window is zero");
        checkEquals(0d, singleSnapshot.onPercent(),
                "single-point on percentage is zero");
        checkEquals(1, singleSnapshot.cycles(),
                "a session starting with the fan on counts one cycle");

        SessionStats tiny = new SessionStats(2);
        tiny.addSample(100L, 50f, false, false);
        tiny.addSample(200L, 51f, true, false);
        tiny.addSample(300L, 52f, true, false);
        checkEquals(2, tiny.size(), "small capacity honoured");
        checkEquals(200L, tiny.snapshot().windowStartMs(),
                "small ring drops the oldest point");

        SessionStats nan = new SessionStats();
        nan.addSample(0L, Float.NaN, false, false);
        nan.addSample(1000L, 50f, true, false);
        SessionStats.Snapshot nanSnapshot = nan.snapshot();
        checkTrue(nanSnapshot.hasTemperature(),
                "NaN samples do not hide valid temperatures");
        checkEquals(50f, nanSnapshot.minTempC(),
                "NaN is ignored by min/max");

        // Non-monotonic timestamps can make interval sums exceed the observed
        // span. The public percentage must still stay in 0..100.
        SessionStats outOfOrder = new SessionStats();
        outOfOrder.addSample(0L, 50f, false, false);
        outOfOrder.addSample(1000L, 50f, true, false);
        outOfOrder.addSample(2000L, 50f, true, false);
        outOfOrder.addSample(500L, 50f, true, false);
        outOfOrder.addSample(3000L, 50f, true, false);
        SessionStats.Snapshot outOfOrderSnapshot = outOfOrder.snapshot();
        checkTrue(outOfOrderSnapshot.onPercent() >= 0d
                        && outOfOrderSnapshot.onPercent() <= 100d,
                "onPercent is clamped to 0..100 for out-of-order timestamps");
    }

    // ------------------------------------------------------------------
    // Service lifecycle policy
    // ------------------------------------------------------------------

    private static void testServicePolicy() {
        ServicePolicy.Decision stop = ServicePolicy.stop(true);
        checkTrue(stop.sendFanOff,
                "honest STOP sends OFF when the setting is enabled");
        checkTrue(stop.cancelAlert, "STOP cancels the alert");
        checkTrue(stop.stopForeground, "STOP removes the foreground notification");
        checkTrue(stop.unbind, "STOP releases the Binder");
        checkTrue(stop.stopService, "STOP stops the service");
        checkFalse(ServicePolicy.stop(false).sendFanOff,
                "STOP does not send OFF when the setting is disabled");
        checkTrue(ServicePolicy.stop(false).unbind,
                "cleanup still happens when OFF-on-stop is disabled");

        checkTrue(ServicePolicy.manual().startTick,
                "manual command always starts the tick loop");
        checkTrue(ServicePolicy.manual().kind == ServicePolicy.Kind.MANUAL,
                "manual kind");
        checkTrue(ServicePolicy.resetManual().startTick,
                "manual reset starts the tick loop");

        // Action -> policy mapping is pure and used by FanService.handleAction.
        checkEquals(ServicePolicy.Action.MANUAL_OFF,
                ServicePolicy.actionOf(ServicePolicy.ACTION_MANUAL_OFF),
                "ACTION_MANUAL_OFF is parsed");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_MANUAL_OFF, true).startTick,
                "manual action mapping keeps the tick loop alive");
        ServicePolicy.Decision mappedStop = ServicePolicy.decisionForAction(
                ServicePolicy.ACTION_STOP, true);
        checkTrue(mappedStop.sendFanOff && mappedStop.cancelAlert
                        && mappedStop.unbind && mappedStop.stopForeground
                        && mappedStop.stopService,
                "STOP mapping drives the full cleanup");
        checkTrue(mappedStop.pauseAuto,
                "STOP mapping pauses AUTO");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_START, true).startTick,
                "START mapping starts the loop");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_SHUTDOWN, true).stopService,
                "SHUTDOWN mapping stops the service");
        checkFalse(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_SHUTDOWN, false).sendFanOff,
                "SHUTDOWN respects the passed turn-off setting");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_SCREEN_ON, true).reassert,
                "SCREEN_ON mapping re-asserts");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_TEST_5S, true) == null,
                "TEST_5S needs runtime context and is not context-free");
        checkTrue(ServicePolicy.decisionForAction(
                        ServicePolicy.ACTION_ACC_OFF, true) == null,
                "ACC_OFF needs runtime context and is not context-free");
        checkEquals(ServicePolicy.Action.UNKNOWN,
                ServicePolicy.actionOf("not-an-action"), "unknown action is UNKNOWN");

        // Exported HeadlessActivity allowlist: START + manual controls only.
        checkEquals(ServicePolicy.ACTION_START,
                ServicePolicy.headlessAction(null), "headless null -> START");
        checkEquals(ServicePolicy.ACTION_START,
                ServicePolicy.headlessAction(ServicePolicy.ACTION_START),
                "headless START stays START");
        checkEquals(ServicePolicy.ACTION_MANUAL_ON,
                ServicePolicy.headlessAction(ServicePolicy.ACTION_MANUAL_ON),
                "headless MANUAL_ON is allowed");
        checkEquals(ServicePolicy.ACTION_MANUAL_OFF,
                ServicePolicy.headlessAction(ServicePolicy.ACTION_MANUAL_OFF),
                "headless MANUAL_OFF is allowed");
        for (String forbidden : new String[]{ServicePolicy.ACTION_STOP,
                ServicePolicy.ACTION_TEST_5S, ServicePolicy.ACTION_RESET_MANUAL,
                ServicePolicy.ACTION_ACC_OFF, ServicePolicy.ACTION_ACC_ON,
                ServicePolicy.ACTION_SHUTDOWN, ServicePolicy.ACTION_SCREEN_ON,
                "anything-else"}) {
            checkEquals(ServicePolicy.ACTION_START,
                    ServicePolicy.headlessAction(forbidden),
                    "headless forbids " + forbidden);
        }

        ServicePolicy.Decision accOff = ServicePolicy.accOff(true, true);
        checkTrue(accOff.sendFanOff, "ACC OFF sends OFF when configured");
        checkTrue(accOff.cancelAlert, "ACC OFF cancels the alert");
        checkTrue(accOff.pauseAuto, "ACC OFF pauses automatic control");
        checkFalse(accOff.stopService,
                "ACC OFF keeps the service alive for ACC ON");

        ServicePolicy.Decision cooldown = ServicePolicy.accOff(false, true);
        checkFalse(cooldown.sendFanOff,
                "ACC OFF keeps the fan on when the setting is disabled");
        checkTrue(cooldown.sendFanOn, "ACC OFF re-asserts the running fan");
        checkTrue(cooldown.keepCooling, "ACC OFF uses a cooldown when configured");
        checkFalse(cooldown.cancelAlert,
                "ACC OFF cooldown keeps cooling instead of cancelling the alert");
        checkEquals(ServicePolicy.ACC_COOLDOWN_MS, cooldown.cooldownMs,
                "ACC OFF cooldown length");
        checkTrue(cooldown.pauseAuto, "ACC OFF cooldown still pauses AUTO");

        ServicePolicy.Decision alreadyOff = ServicePolicy.accOff(false, false);
        checkFalse(alreadyOff.sendFanOn,
                "ACC OFF does not start a fan that was already off");
        checkFalse(alreadyOff.keepCooling,
                "ACC OFF skips cooling when the fan was already off");
        checkTrue(alreadyOff.pauseAuto,
                "ACC OFF still pauses AUTO when the fan was already off");

        ServicePolicy.Decision accOn = ServicePolicy.accOn();
        checkTrue(accOn.resumeAuto, "ACC ON resumes AUTO");
        checkTrue(accOn.startTick, "ACC ON requests a tick");
        checkTrue(accOn.reassert, "ACC ON re-asserts the desired state");

        ServicePolicy.Decision shutdown = ServicePolicy.shutdown(true);
        checkTrue(shutdown.sendFanOff, "shutdown sends OFF when configured");
        checkTrue(shutdown.cancelAlert, "shutdown cancels alerts");
        checkTrue(shutdown.unbind && shutdown.stopForeground
                        && shutdown.stopService,
                "shutdown performs a complete cleanup");

        ServicePolicy.Decision test = ServicePolicy.test5s(true);
        checkTrue(test.sendFanOn, "five-second test turns the fan on");
        checkTrue(test.scheduleRestore && test.restoreFanOn,
                "five-second test restores the previous ON state");
        checkEquals(5000L, test.testDurationMs, "five-second test duration");
        ServicePolicy.Decision testOff = ServicePolicy.test5s(false);
        checkFalse(testOff.restoreFanOn,
                "five-second test can restore a previous OFF state");

        ServicePolicy.Decision screenOn = ServicePolicy.screenOn();
        checkTrue(screenOn.startTick && screenOn.reassert,
                "screen-on resynchronises the fan");
    }

    // ------------------------------------------------------------------
    // Service source wiring (Android code is not runnable on a plain JVM)
    // ------------------------------------------------------------------

    private static void testServiceWiringSource() throws Exception {
        File serviceFile = new File(repoRoot(),
                "app/src/com/aluro/fanctl/FanService.java");
        String source = readText(serviceFile);

        String handleAction = extractMethod(source,
                "private void handleAction(String action)",
                "private void startAutomatic");
        checkTrue(handleAction.contains("ServicePolicy.decisionForAction"),
                "handleAction uses the pure action->policy mapping");

        int manualOnStart = handleAction.indexOf("case MANUAL_ON:");
        int manualOffStart = handleAction.indexOf("case MANUAL_OFF:");
        int resetStart = handleAction.indexOf("case RESET_MANUAL:");
        checkTrue(manualOnStart >= 0 && manualOffStart > manualOnStart
                        && resetStart > manualOffStart,
                "manual switch branches are present in order");
        String manualOn = handleAction.substring(manualOnStart, manualOffStart);
        String manualOff = handleAction.substring(manualOffStart, resetStart);
        checkTrue(manualOn.contains("decision.startTick")
                        && manualOn.contains("startTicking()"),
                "MANUAL_ON branch starts the tick loop from its policy decision");
        checkTrue(manualOff.contains("decision.startTick")
                        && manualOff.contains("startTicking()"),
                "MANUAL_OFF branch starts the tick loop from its policy decision");

        int stopStart = handleAction.indexOf("case STOP:");
        int shutdownStart = handleAction.indexOf("case SHUTDOWN:");
        checkTrue(stopStart >= 0 && shutdownStart > stopStart,
                "STOP branch is present");
        checkTrue(handleAction.substring(stopStart, shutdownStart)
                        .contains("stopEverything(decision)"),
                "STOP branch executes its mapped cleanup decision");
        checkTrue(handleAction.contains(
                        "actionType == ServicePolicy.Action.ACC_OFF")
                        && handleAction.contains("handleAccOff()"),
                "ACC_OFF is routed through the context-aware service handler");
        checkTrue(handleAction.contains("prefs.turnOffOnAccOff()")
                        && handleAction.contains("ServicePolicy.Action.SHUTDOWN"),
                "SHUTDOWN follows the ACC-off turn-off setting");
        checkTrue(handleAction.contains(
                        "actionType == ServicePolicy.Action.TEST")
                        && handleAction.contains("beginTest()"),
                "TEST_5S is routed through the context-aware service handler");

        String startAutomatic = extractMethod(source,
                "private void startAutomatic(ServicePolicy.Decision decision)",
                "private void doTick()");
        checkTrue(startAutomatic.contains("decision.startTick")
                        && startAutomatic.contains("startTicking()"),
                "START branch keeps the tick loop tied to its policy decision");

        String onStartCommand = extractMethod(source,
                "public int onStartCommand(Intent intent",
                "@Override\n    public IBinder onBind");
        checkFalse(onStartCommand.contains("ipc."),
                "onStartCommand/main never calls MsIpc directly");

        String onDestroy = extractMethod(source,
                "public void onDestroy()",
                "public static Status getLastStatus()");
        checkFalse(onDestroy.contains("ipc."),
                "onDestroy/main never calls MsIpc directly; unbind is posted to worker");
        int unbindPost = onDestroy.indexOf("worker.post");
        int unbindCall = onDestroy.indexOf("ipcToRelease.unbind()");
        int quitSafely = onDestroy.indexOf("quitSafely()", unbindCall);
        checkTrue(unbindPost >= 0 && unbindCall > unbindPost
                        && quitSafely > unbindCall,
                "unbind is posted to the worker before quitSafely()");

        String buildNotification = extractMethod(source,
                "private Notification buildNotification()",
                "private void addAction");
        checkTrue(buildNotification.contains("ipc.isConnected()"),
                "notification uses the cached connection flag");
        checkTrue(buildNotification.contains("engine.isDataMissing()"),
                "notification uses the engine missing-data flag, not stale smoothed NaN");
        checkFalse(buildNotification.contains("isBinderAlive"),
                "notification build performs no Binder liveness transaction");

        File headlessFile = new File(repoRoot(),
                "app/src/com/aluro/fanctl/HeadlessActivity.java");
        String headless = readText(headlessFile);
        checkTrue(headless.contains("ServicePolicy.headlessAction"),
                "HeadlessActivity uses the pure allowlist normalizer");
    }

    private static String extractMethod(String source, String signature,
                                        String nextSignature) {
        int start = source.indexOf(signature);
        if (start < 0) {
            throw new AssertionError("source signature not found: " + signature);
        }
        int end = source.indexOf(nextSignature, start + signature.length());
        if (end < 0) {
            throw new AssertionError("next source signature not found: "
                    + nextSignature);
        }
        return source.substring(start, end);
    }

    // ------------------------------------------------------------------
    // Manifest wiring
    // ------------------------------------------------------------------

    private static void testF2Manifest() throws Exception {
        File manifestFile = new File(repoRoot(), "app/AndroidManifest.xml");
        checkTrue(manifestFile.isFile(), "manifest exists");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(manifestFile);
        Element manifest = document.getDocumentElement();
        checkFalse(manifest.hasAttributeNS(ANDROID_NAMESPACE, "sharedUserId"),
                "manifest has no sharedUserId");

        NodeList permissions = document.getElementsByTagName("uses-permission");
        checkEquals(2, permissions.getLength(),
                "exactly two permissions remain");
        Set<String> names = new HashSet<String>();
        for (int i = 0; i < permissions.getLength(); i++) {
            Element permission = (Element) permissions.item(i);
            names.add(permission.getAttributeNS(ANDROID_NAMESPACE, "name"));
        }
        checkTrue(names.contains("android.permission.FOREGROUND_SERVICE"),
                "FOREGROUND_SERVICE permission");
        checkTrue(names.contains("android.permission.RECEIVE_BOOT_COMPLETED"),
                "RECEIVE_BOOT_COMPLETED permission");
        checkFalse(names.contains("android.permission.INTERNET"),
                "INTERNET must not be requested");

        NodeList services = document.getElementsByTagName("service");
        checkEquals(1, services.getLength(), "one service declared");
        Element service = (Element) services.item(0);
        checkEquals(".FanService", service.getAttributeNS(
                ANDROID_NAMESPACE, "name"), "service class");
        checkEquals("false", service.getAttributeNS(ANDROID_NAMESPACE, "exported"),
                "service is not exported");

        NodeList receivers = document.getElementsByTagName("receiver");
        Element bootReceiver = null;
        for (int i = 0; i < receivers.getLength(); i++) {
            Element candidate = (Element) receivers.item(i);
            if (".BootReceiver".equals(candidate.getAttributeNS(
                    ANDROID_NAMESPACE, "name"))) {
                bootReceiver = candidate;
                break;
            }
        }
        checkTrue(bootReceiver != null, "boot receiver is declared");
        checkEquals(".BootReceiver", bootReceiver.getAttributeNS(
                ANDROID_NAMESPACE, "name"), "receiver class");
        checkEquals("true", bootReceiver.getAttributeNS(
                ANDROID_NAMESPACE, "exported"), "boot receiver is exported");
        boolean bootAction = false;
        NodeList actions = bootReceiver.getElementsByTagName("action");
        for (int i = 0; i < actions.getLength(); i++) {
            Element action = (Element) actions.item(i);
            if ("android.intent.action.BOOT_COMPLETED".equals(
                    action.getAttributeNS(ANDROID_NAMESPACE, "name"))) {
                bootAction = true;
            }
        }
        checkTrue(bootAction, "boot receiver listens for BOOT_COMPLETED");

        NodeList activities = document.getElementsByTagName("activity");
        Element headlessActivity = null;
        for (int i = 0; i < activities.getLength(); i++) {
            Element candidate = (Element) activities.item(i);
            if (".HeadlessActivity".equals(candidate.getAttributeNS(
                    ANDROID_NAMESPACE, "name"))) {
                headlessActivity = candidate;
                break;
            }
        }
        checkTrue(headlessActivity != null, "headless activity is declared");
        Element activity = headlessActivity;
        checkEquals(".HeadlessActivity", activity.getAttributeNS(
                ANDROID_NAMESPACE, "name"), "headless activity class");
        checkEquals("true", activity.getAttributeNS(ANDROID_NAMESPACE, "exported"),
                "headless activity is exported");
        checkEquals("true", activity.getAttributeNS(ANDROID_NAMESPACE,
                "excludeFromRecents"), "headless activity excluded from recents");
        checkEquals("true", activity.getAttributeNS(ANDROID_NAMESPACE, "noHistory"),
                "headless activity has no history");
        checkEquals("@android:style/Theme.NoDisplay", activity.getAttributeNS(
                ANDROID_NAMESPACE, "theme"), "headless activity uses NoDisplay");
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static final class FakeClock implements FanControllerEngine.Clock {
        private final long now;

        FakeClock(long now) {
            this.now = now;
        }

        @Override
        public long nowMs() {
            return now;
        }
    }

    private static void assertConfig(FanControllerEngine engine,
                                     FanControllerEngine.Preset preset,
                                     int on, int off, int interval, int minOn,
                                     int minOff, int startDelay, int emergency) {
        checkEquals(preset, engine.getPreset(), preset + " preset");
        checkEquals(on, engine.getOnTemp(), preset + " onTemp");
        checkEquals(off, engine.getOffTemp(), preset + " offTemp");
        checkEquals(interval, engine.getIntervalSec(), preset + " interval");
        checkEquals(minOn, engine.getMinOnSec(), preset + " minOn");
        checkEquals(minOff, engine.getMinOffSec(), preset + " minOff");
        checkEquals(startDelay, engine.getStartDelaySec(), preset + " startDelay");
        checkEquals(emergency, engine.getConfiguredEmergencyTemp(),
                preset + " configured emergency");
        checkEquals(Math.max(emergency, on + 6), engine.getEmergencyTemp(),
                preset + " effective emergency");
    }

    private static void createZone(Path root, int id, String type, String rawTemp)
            throws Exception {
        Path zone = root.resolve("thermal_zone" + id);
        Files.createDirectories(zone);
        Files.write(zone.resolve("type"), type.getBytes(StandardCharsets.UTF_8));
        Files.write(zone.resolve("temp"), rawTemp.getBytes(StandardCharsets.UTF_8));
    }

    private static void createZoneWithInvalidTemp(Path root, int id, String type)
            throws Exception {
        Path zone = root.resolve("thermal_zone" + id);
        Files.createDirectories(zone);
        Files.write(zone.resolve("type"), type.getBytes(StandardCharsets.UTF_8));
        Files.write(zone.resolve("temp"), "not-a-number".getBytes(StandardCharsets.UTF_8));
    }

    private static TempReader.Zone findZone(TempReader.ScanResult result,
                                            String zoneName) {
        for (TempReader.Zone zone : result.getZones()) {
            if (zoneName.equals(zone.getZoneName())) {
                return zone;
            }
        }
        throw new AssertionError("zone not found: " + zoneName);
    }

    private static String readText(File file) throws Exception {
        if (!file.isFile()) {
            throw new AssertionError("file not found: " + file.getPath());
        }
        return new String(Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8);
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> stream = Files.walk(root)) {
            paths = stream.sorted(Comparator.reverseOrder())
                    .collect(java.util.stream.Collectors.toList());
        }
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
    }

    private static File repoRoot() {
        String root = System.getProperty("fanctl.repoRoot");
        if (root == null || root.trim().isEmpty()) {
            throw new AssertionError("System property fanctl.repoRoot is not set");
        }
        return new File(root);
    }

    private static void expectIllegalArgument(Runnable action, String what) {
        checks++;
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(what);
    }

    private static void checkEquals(Object expected, Object actual, String what) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkEquals(int expected, int actual, String what) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkEquals(long expected, long actual, String what) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkEquals(float expected, float actual, String what) {
        checks++;
        if (Float.compare(expected, actual) != 0) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkEquals(double expected, double actual, String what) {
        checks++;
        if (Double.compare(expected, actual) != 0) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkTrue(boolean condition, String what) {
        checks++;
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    private static void checkFalse(boolean condition, String what) {
        checks++;
        if (condition) {
            throw new AssertionError(what);
        }
    }
}

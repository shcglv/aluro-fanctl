import com.aluro.fanctl.BuildInfo;
import com.aluro.fanctl.FanCommandGate;
import com.aluro.fanctl.FanControllerEngine;
import com.aluro.fanctl.Prefs;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Plain-JVM acceptance tests for F6: the AMP/REM warning, the consent gate that
 * blocks every fan command until the owner acknowledges the hardware risk, and
 * the 1.0.1 build identity.
 *
 * <p>No JUnit and no Android runtime: {@code tests/run-tests.ps1} executes
 * {@link #main(String[])} and a non-zero exit code is a failure. The engine is
 * driven with a mutable fake clock; the Android-only classes are inspected at
 * source level, exactly like the existing suites do.</p>
 */
public final class RemWarningTest {

    private static int checks;

    private static final String FAN_SERVICE =
            "app/src/com/aluro/fanctl/FanService.java";
    private static final String MAIN_ACTIVITY =
            "app/src/com/aluro/fanctl/MainActivity.java";
    private static final String PREFS = "app/src/com/aluro/fanctl/Prefs.java";
    private static final String GATE = "app/src/com/aluro/fanctl/FanCommandGate.java";

    private static final String RU_CHECKBOX =
            "Я ознакомлен и понимаю возможные проблемы с усилителем";
    private static final String EN_CHECKBOX =
            "I have read this and understand the potential amplifier issues";

    private RemWarningTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        testGateDefaults();
        testCommandsBlockedWithoutConsent();
        testCommandsDeliveredAfterConsent();
        testPrefsConsentStorage();
        testActivityWarningGate();
        testServiceSingleCommandPath();
        testBlockedNotificationAndAlert();
        testBilingualStrings();
        System.out.println("RemWarningTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------
    // 1. The gate itself
    // ------------------------------------------------------------------

    private static void testGateDefaults() {
        Recorder sink = new Recorder();
        FanCommandGate gate = new FanCommandGate(sink);
        checkFalse(gate.isAccepted(), "a new gate is not accepted");
        checkFalse(gate.dispatch(true), "blocked ON dispatch returns false");
        checkFalse(gate.dispatch(false), "blocked OFF dispatch returns false");
        checkEquals(0, sink.commands.size(),
                "a blocked gate never calls the sink");

        gate.setAccepted(true);
        checkTrue(gate.isAccepted(), "the gate can be opened explicitly");
        checkTrue(gate.dispatch(true), "an accepted gate reaches the sink");
        checkEquals(1, sink.commands.size(), "one delivered command");
        checkEquals(Boolean.TRUE, sink.commands.get(0),
                "the delivered command is the requested ON");

        gate.setAccepted(false);
        checkFalse(gate.dispatch(true), "a revoked gate blocks again");
        checkEquals(1, sink.commands.size(),
                "a revoked gate sends nothing more");

        FanCommandGate open = new FanCommandGate(true, sink);
        checkTrue(open.isAccepted(), "two-argument constructor keeps the flag");
        checkTrue(open.dispatch(false), "an open gate dispatches through the sink");
        checkEquals(Boolean.FALSE, sink.commands.get(sink.commands.size() - 1),
                "the second command is the requested OFF");

        FanCommandGate noSink = new FanCommandGate(true, null);
        checkFalse(noSink.dispatch(true),
                "a null sink never reports a delivered command");

        FanCommandGate nullSinkDefault = new FanCommandGate(null);
        checkFalse(nullSinkDefault.isAccepted(),
                "an unsinkable gate still starts closed");
        checkFalse(nullSinkDefault.dispatch(true),
                "an unsinkable gate dispatches nothing");

        sink.result = false;
        FanCommandGate failing = new FanCommandGate(true, sink);
        checkFalse(failing.dispatch(true),
                "a sink failure is reported honestly");
    }

    // ------------------------------------------------------------------
    // 2. Boot / automatic / watchdog / manual / emergency without consent
    // ------------------------------------------------------------------

    private static void testCommandsBlockedWithoutConsent() {
        CommandPath path = new CommandPath(false);
        runControllerSequence(path);
        checkEquals(0, path.sink.commands.size(),
                "no fan command reaches the sink before the AMP/REM consent");
        checkTrue(path.blocked >= 5,
                "boot, auto, manual, watchdog and shutdown dispatches were blocked");
        checkEquals(0, path.delivered, "nothing was delivered while blocked");
        checkFalse(path.engine.isActualStateKnown(),
                "the blocked path leaves the observed state unknown");
    }

    // ------------------------------------------------------------------
    // 3. The identical sequence after the consent
    // ------------------------------------------------------------------

    private static void testCommandsDeliveredAfterConsent() {
        CommandPath path = new CommandPath(true);
        runControllerSequence(path);
        checkEquals(list(false, true, false, true, false), path.sink.commands,
                "the accepted path delivers the exact ON/OFF sequence");
        checkEquals(5, path.delivered, "five commands were delivered");
        checkEquals(0, path.blocked, "nothing was blocked after the consent");
        checkTrue(path.engine.isActualStateKnown(),
                "the accepted path tracks the observed fan state");

        // Flipping consent off mid-run closes the gate again immediately.
        CommandPath toggled = new CommandPath(false);
        toggled.sync();
        checkEquals(0, toggled.sink.commands.size(),
                "the first dispatch is blocked");
        toggled.accepted = true;
        toggled.engine.manualOn(toggled.clock.nowMs());
        checkTrue(toggled.sync(), "after consent the manual ON is delivered");
        checkEquals(Boolean.TRUE,
                toggled.sink.commands.get(toggled.sink.commands.size() - 1),
                "the delivered command is ON");
        toggled.accepted = false;
        toggled.engine.manualOff(toggled.clock.nowMs());
        checkFalse(toggled.sync(), "a revoked consent blocks the next command");
        checkEquals(1, toggled.sink.commands.size(),
                "no command escapes after the consent is revoked");
    }

    /**
     * Drives the engine through the exact service paths: boot, automatic tick,
     * manual OFF/ON, watchdog, emergency and the final stop. Each step
     * dispatches through the gate like {@code FanService.syncEngineToIpc()}.
     */
    private static void runControllerSequence(CommandPath path) {
        // Boot / start: the engine wants the fan off and the actual state is
        // unknown, so a service tick dispatches one OFF.
        path.sync();

        // Automatic mode: two samples confirm the heat, the start delay expires
        // on the fourth tick and AUTO requests ON.
        path.clock.set(0L);
        path.tick(60f);
        path.sync();
        path.clock.set(5000L);
        path.tick(60f);
        path.sync();
        path.clock.set(25000L);
        path.tick(60f);
        path.sync();
        checkTrue(path.engine.isFanDesiredOn(),
                "the automatic rule requested the fan on");

        // Manual OFF and manual ON.
        path.engine.manualOff(30000L);
        path.sync();
        checkFalse(path.engine.isFanDesiredOn(),
                "manual OFF requested the fan off");
        path.engine.manualOn(31000L);
        path.sync();
        checkTrue(path.engine.isFanDesiredOn(),
                "manual ON requested the fan on");

        // Watchdog: the fan is on and the smoothed temperature stays above
        // onTemp + 8 for five minutes.
        for (int index = 0; index < 8; index++) {
            path.clock.advance(60000L);
            path.tick(70f);
            path.sync();
        }
        checkTrue(path.engine.isWatchdog(),
                "the watchdog fires while the fan runs hot");

        // Emergency overheat.
        path.clock.advance(60000L);
        path.tick(90f);
        path.sync();
        checkTrue(path.engine.isEmergency(),
                "the emergency latch fires at the overheat threshold");

        // Explicit stop / shutdown: request OFF one last time.
        path.engine.setAutoEnabled(false, path.clock.nowMs());
        path.sync();
        checkFalse(path.engine.isFanDesiredOn(),
                "the stop requested the fan off");
    }

    // ------------------------------------------------------------------
    // 4. Storage contract (source-level: Prefs needs a Context)
    // ------------------------------------------------------------------

    private static void testPrefsConsentStorage() throws Exception {
        checkEquals("remWarningAccepted", Prefs.KEY_REM_WARNING_ACCEPTED,
                "the documented consent key name");

        String source = readText(new File(repoRoot(), PREFS));
        checkTrue(source.contains("public boolean remWarningAccepted()"),
                "Prefs exposes remWarningAccepted()");
        checkTrue(source.contains(
                        "sp.getBoolean(KEY_REM_WARNING_ACCEPTED, false)"),
                "the consent accessor defaults to false");
        checkTrue(source.contains(
                        "public synchronized void setRemWarningAccepted(boolean accepted)"),
                "Prefs exposes setRemWarningAccepted(boolean)");
        checkTrue(source.contains("putBoolean(KEY_REM_WARNING_ACCEPTED, accepted)"),
                "the setter persists the consent flag");

        String reset = extractMethod(source,
                "public synchronized void resetDefaults()",
                "private static int clamp");
        checkTrue(reset.contains("boolean remWarningAccepted = remWarningAccepted()"),
                "resetDefaults reads the consent before clearing storage");
        checkTrue(reset.contains("putBoolean(KEY_REM_WARNING_ACCEPTED, remWarningAccepted)"),
                "resetDefaults restores the consent flag");
        checkTrue(reset.contains("editor.clear()"),
                "resetDefaults still clears the tuning values");

        File gateFile = new File(repoRoot(), GATE);
        checkTrue(gateFile.isFile(), "FanCommandGate.java exists");
        String gate = readText(gateFile);
        checkFalse(gate.contains("import android."),
                "FanCommandGate has no Android imports");
        checkTrue(gate.contains("public interface Sink"),
                "FanCommandGate exposes the Sink interface");
        checkTrue(gate.contains("boolean send(boolean on)"),
                "the sink receives the requested ON/OFF state");
        checkTrue(gate.contains("public FanCommandGate(Sink sink)"),
                "the closed constructor exists");
        checkTrue(gate.contains("public FanCommandGate(boolean accepted, Sink sink)"),
                "the accepted constructor exists");
        checkTrue(gate.contains("public boolean dispatch(boolean on)"),
                "dispatch is the only sink entry point");
        int sinkCalls = count(gate, "target.send(on)");
        checkEquals(1, sinkCalls, "the sink is called from exactly one place");
        int blockedReturn = gate.indexOf("if (!accepted || target == null)");
        checkTrue(blockedReturn >= 0
                        && gate.indexOf("return false;", blockedReturn) > blockedReturn,
                "the blocked branch returns false without touching the sink");
    }

    // ------------------------------------------------------------------
    // 5. The modal warning in MainActivity
    // ------------------------------------------------------------------

    private static void testActivityWarningGate() throws Exception {
        String source = readText(new File(repoRoot(), MAIN_ACTIVITY));
        checkTrue(source.contains("showRemWarningIfNeeded()"),
                "onCreate runs the first-run warning");
        checkTrue(source.contains("prefs.remWarningAccepted()"),
                "the dialog is skipped once the consent is stored");
        checkTrue(source.contains("setCancelable(false)"),
                "the dialog cannot be cancelled");
        checkTrue(source.contains("setCanceledOnTouchOutside(false)"),
                "the dialog cannot be dismissed by tapping outside");
        checkTrue(source.contains("setOnKeyListener")
                        && source.contains("KeyEvent.KEYCODE_BACK"),
                "a Back-key guard swallows the system back button");
        checkTrue(source.contains("getButton(AlertDialog.BUTTON_POSITIVE)"),
                "the positive button is configured after show()");
        int showIndex = source.indexOf("dialog.show()");
        int disableIndex = source.indexOf("positive.setEnabled(false)");
        checkTrue(showIndex >= 0 && disableIndex > showIndex,
                "the positive button is disabled after show()");
        checkTrue(source.contains("positive.setEnabled(isChecked)"),
                "the checkbox enables the positive button");
        checkTrue(source.contains("R.string.rem_warning_checkbox"),
                "the checkbox label comes from resources");
        checkTrue(source.contains("ScrollView"),
                "the warning body scrolls on the 1024x534 window");
        checkTrue(source.contains("R.string.rem_warning_point_1")
                        && source.contains("R.string.rem_warning_point_2")
                        && source.contains("R.string.rem_warning_point_3"),
                "all three warning points are rendered");
        checkTrue(source.contains("R.string.rem_warning_memo"),
                "the System section keeps a permanent warning memo");

        // Differential check: the continue path stores consent, the exit path
        // closes the app, and nothing else does either.
        String continueBlock = extractMethod(source,
                "setPositiveButton(R.string.rem_warning_continue",
                "setNegativeButton(R.string.rem_warning_exit");
        String exitBlock = extractMethod(source,
                "setNegativeButton(R.string.rem_warning_exit",
                ".create();");
        checkTrue(continueBlock.contains("prefs.setRemWarningAccepted(true)"),
                "the continue path stores the consent");
        checkFalse(continueBlock.contains("finishAffinity()"),
                "the continue path does not close the app");
        checkTrue(exitBlock.contains("finishAffinity()"),
                "the exit path closes the app");
        checkFalse(exitBlock.contains("setRemWarningAccepted"),
                "the exit path stores no consent");
        int serviceStop = exitBlock.indexOf("stopService(");
        int finish = exitBlock.indexOf("finishAffinity()");
        checkTrue(serviceStop >= 0 && finish > serviceStop,
                "the exit path stops the service before closing the app");
        checkFalse(exitBlock.contains("ACTION_STOP"),
                "the exit path never uses ACTION_STOP (AUTO must not change)");
        checkEquals(1, count(source, "stopService("),
                "the exit path is the only direct service stop");
        checkEquals(1, count(source, "setRemWarningAccepted(true)"),
                "consent is stored from exactly one place");
        checkEquals(1, count(source, "finishAffinity()"),
                "the app is closed from exactly one place");
    }

    // ------------------------------------------------------------------
    // 6. The service has exactly one command path
    // ------------------------------------------------------------------

    private static void testServiceSingleCommandPath() throws Exception {
        String source = readText(new File(repoRoot(), FAN_SERVICE));
        checkEquals(1, count(source, "ipc.setFan("),
                "ipc.setFan is called from exactly one place");
        checkEquals(2, count(source, "sendFanCommand("),
                "sendFanCommand is only the gate sink and its declaration");
        checkTrue(source.contains(
                        "return sendFanCommand(on);"),
                "the gate sink delegates to sendFanCommand");
        checkTrue(source.contains("new FanCommandGate("),
                "the service builds a FanCommandGate");
        checkTrue(source.contains("gate ="),
                "the service keeps the gate instance");
        checkTrue(source.contains("private boolean dispatchFanCommand(boolean on)"),
                "the service exposes one dispatch helper");
        String dispatch = extractMethod(source,
                "private boolean dispatchFanCommand(boolean on)",
                "private boolean reassertWanted");
        checkTrue(dispatch.contains("prefs.remWarningAccepted()"),
                "the gate re-reads the stored consent on every dispatch");
        checkTrue(source.contains("if (!delivered && !current.isAccepted()"),
                "a blocked dispatch marks the actual state unknown");
        checkTrue(dispatch.contains("engine.markActualUnknown()"),
                "dispatchFanCommand clears the observed state when blocked");
        checkFalse(dispatch.contains("ipc.setFan("),
                "dispatchFanCommand never bypasses its own sink");
        int desiredCache = dispatch.indexOf("ipc.setDesiredState(on)");
        int gateDispatch = dispatch.indexOf("current.dispatch(on)");
        checkTrue(desiredCache >= 0 && gateDispatch > desiredCache,
                "the desired-state cache is refreshed before the gate");
        String sink = extractMethod(source,
                "private boolean sendFanCommand",
                "private boolean dispatchFanCommand");
        checkFalse(sink.contains("ipc.setDesiredState"),
                "sendFanCommand no longer updates the desired-state cache");

        int syncIndex = source.indexOf("private void syncEngineToIpc()");
        int dispatchIndex = source.indexOf("dispatchFanCommand(desired)",
                syncIndex);
        checkTrue(syncIndex >= 0 && dispatchIndex > syncIndex,
                "the automatic/re-assert sync goes through the gate");

        String stop = extractMethod(source,
                "private void stopEverything", "private void handleAccOff");
        checkTrue(stop.contains("dispatchFanCommand(false)"),
                "STOP routes its OFF through the gate");
        checkFalse(stop.contains("ipc.setFan("),
                "STOP has no inline Binder command");
        checkTrue(stop.indexOf("dispatchFanCommand(false)")
                        < stop.indexOf("ipc.unbind();"),
                "the gated OFF happens before the Binder is released");

        String shutdown = extractMethod(source,
                "private void handleShutdown", "private void handleScreenOn");
        checkTrue(shutdown.contains("dispatchFanCommand(false)"),
                "SHUTDOWN routes its OFF through the gate");
        checkFalse(shutdown.contains("ipc.setFan("),
                "SHUTDOWN has no inline Binder command");

        String accOff = extractMethod(source,
                "private void handleAccOff", "private void finishCooldown");
        checkTrue(accOff.contains("dispatchFanCommand(false)")
                        && accOff.contains("dispatchFanCommand(true)"),
                "ACC OFF uses the gated helper for both directions");
        checkFalse(accOff.contains("ipc.setFan("),
                "ACC OFF has no inline Binder command");

        String test = extractMethod(source,
                "private void beginTest()", "private void finishTest()");
        checkTrue(test.contains("dispatchFanCommand(true)"),
                "the five-second test goes through the gate");
        String restore = extractMethod(source,
                "private void finishTest()", "private void cancelTest()");
        checkTrue(restore.contains("dispatchFanCommand(previous)"),
                "the five-second test restore goes through the gate");

        checkTrue(source.contains("prefs.reassertEnabled()")
                        && source.contains("&& prefs.remWarningAccepted()"),
                "the MCU re-assert loop is disabled until consent");
    }

    // ------------------------------------------------------------------
    // 7. Blocked notification and alert honesty
    // ------------------------------------------------------------------

    private static void testBlockedNotificationAndAlert() throws Exception {
        String source = readText(new File(repoRoot(), FAN_SERVICE));

        String notification = extractMethod(source,
                "private Notification buildNotification()",
                "private void addAction");
        checkTrue(notification.contains("R.string.notification_title_blocked"),
                "the blocked notification uses the blocked title");
        checkTrue(notification.contains("R.string.notification_text_blocked"),
                "the blocked notification uses the blocked text");
        checkTrue(notification.contains("!prefs.remWarningAccepted()"),
                "the blocked state is driven by the stored consent");
        int blockedBranch = notification.indexOf("if (blocked)");
        int accBranch = notification.indexOf("else if (accPaused)");
        checkTrue(blockedBranch >= 0 && accBranch > blockedBranch,
                "the blocked branch is the first notification branch");
        // Slice the whole `if (!blocked) { ... }` body by its closing brace so a
        // stray button added outside the guard cannot pass this test.
        String actionBlock = extractBracedBlock(notification, "if (!blocked) {");
        checkEquals(3, count(actionBlock, "addAction("),
                "all three notification actions live inside the !blocked block");
        checkEquals(3, count(notification, "addAction("),
                "the accepted notification still offers on/off/stop");

        String alert = extractMethod(source,
                "private void updateAlert()", "public void cancelAlert()");
        String blockedAlert = extractMethod(alert,
                "!prefs.remWarningAccepted()", "boolean wanted");
        checkTrue(blockedAlert.contains("cancelAlert();"),
                "updateAlert cancels the alert while consent is missing");
        checkTrue(blockedAlert.contains("return;"),
                "the blocked branch returns before any alert wording");
        checkTrue(alert.indexOf("notification_alert_overheat_title")
                        > alert.indexOf("boolean wanted"),
                "the overheat wording is unreachable in the blocked branch");

        String tick = extractMethod(source, "private void doTick()",
                "private void syncSettingsToEngine()");
        checkTrue(tick.contains("!blocked && engine.isFanDesiredOn()"),
                "the session stats never credit a blocked command");
        checkTrue(tick.contains("prefs.remWarningAccepted()"),
                "the stats fallback asks the gate state");

        String content = extractMethod(source,
                "private PendingIntent contentPendingIntent()",
                "private String formatTemperature");
        checkTrue(content.contains("prefs.remWarningAccepted()"),
                "the content intent depends on the consent");
        checkTrue(content.contains("new Intent(this, MainActivity.class)"),
                "a blocked tap opens the real UI with the warning dialog");
        checkTrue(content.contains("new Intent(this, HeadlessActivity.class)"),
                "an accepted tap keeps the headless entry point");
        checkTrue(content.contains("Intent.FLAG_ACTIVITY_NEW_TASK"),
                "the content intent is launched as a new task");
        checkTrue(content.indexOf("MainActivity.class")
                        < content.indexOf("HeadlessActivity.class"),
                "MainActivity is the blocked branch");
    }

    // ------------------------------------------------------------------
    // 8. Bilingual strings
    // ------------------------------------------------------------------

    private static void testBilingualStrings() throws Exception {
        Map<String, String> en = readStrings(new File(repoRoot(),
                "app/res/values/strings.xml"));
        Map<String, String> ru = readStrings(new File(repoRoot(),
                "app/res/values-ru/strings.xml"));
        checkEquals(new TreeSet<String>(en.keySet()),
                new TreeSet<String>(ru.keySet()),
                "EN and RU string key sets stay mirrored");

        String[] keys = {
                "rem_warning_title", "rem_warning_point_1",
                "rem_warning_point_2", "rem_warning_point_3",
                "rem_warning_checkbox", "rem_warning_continue",
                "rem_warning_exit", "rem_warning_memo_title",
                "rem_warning_memo"
        };
        for (String key : keys) {
            checkTrue(en.containsKey(key), "EN has the warning key: " + key);
            checkTrue(ru.containsKey(key), "RU has the warning key: " + key);
        }

        checkTrue(en.get("rem_warning_point_1").contains("AMP / REM"),
                "EN point 1 names AMP / REM");
        checkTrue(ru.get("rem_warning_point_1").contains("AMP / REM"),
                "RU point 1 names AMP / REM");
        checkTrue(en.get("rem_warning_point_1").contains("com.syu.ms"),
                "EN point 1 names the FYT system service");
        checkTrue(ru.get("rem_warning_point_1").contains("com.syu.ms"),
                "RU point 1 names the FYT system service");
        checkTrue(en.get("rem_warning_point_2").contains("REM / AMP_POW"),
                "EN point 2 names REM / AMP_POW");
        checkTrue(ru.get("rem_warning_point_2").contains("REM / AMP_POW"),
                "RU point 2 names REM / AMP_POW");
        checkTrue(en.get("rem_warning_point_2").toLowerCase().contains("amplifier"),
                "EN point 2 explains the amplifier risk");
        checkTrue(ru.get("rem_warning_point_2").toLowerCase().contains("усилител"),
                "RU point 2 explains the amplifier risk");
        checkTrue(en.get("rem_warning_title").contains("AMP / REM"),
                "the EN title names AMP / REM");
        checkTrue(ru.get("rem_warning_title").contains("AMP / REM"),
                "the RU title names AMP / REM");
        checkTrue(en.get("rem_warning_memo").contains("AMP / REM")
                        && en.get("rem_warning_memo").contains("REM / AMP_POW"),
                "the EN memo keeps both wire names");
        checkTrue(ru.get("rem_warning_memo").contains("AMP / REM")
                        && ru.get("rem_warning_memo").contains("REM / AMP_POW"),
                "the RU memo keeps both wire names");

        checkEquals(EN_CHECKBOX, en.get("rem_warning_checkbox"),
                "the EN checkbox label is exact");
        checkEquals(RU_CHECKBOX, ru.get("rem_warning_checkbox"),
                "the RU checkbox label is exact");
        checkEquals("Continue", en.get("rem_warning_continue"),
                "the EN continue label");
        checkEquals("Продолжить", ru.get("rem_warning_continue"),
                "the RU continue label");
        checkEquals("Exit", en.get("rem_warning_exit"),
                "the EN exit label");
        checkEquals("Выйти", ru.get("rem_warning_exit"),
                "the RU exit label");

        checkEquals("Control blocked", en.get("notification_title_blocked"),
                "the EN blocked notification title");
        checkEquals("Управление заблокировано",
                ru.get("notification_title_blocked"),
                "the RU blocked notification title");
        checkEquals("Accept the AMP / REM warning in the app",
                en.get("notification_text_blocked"),
                "the EN blocked notification text");
        checkEquals("Подтвердите предупреждение AMP / REM в приложении",
                ru.get("notification_text_blocked"),
                "the RU blocked notification text");

        checkFalse(containsCyrillic(en.get("rem_warning_point_1"))
                        || containsCyrillic(en.get("rem_warning_checkbox")),
                "the EN warning is real English");
        checkTrue(containsCyrillic(ru.get("rem_warning_point_1")),
                "the RU warning is translated");
        checkFalse(ru.get("rem_warning_point_1")
                        .equals(en.get("rem_warning_point_1")),
                "the RU point differs from EN");

        // The two legacy device words are assembled at runtime: the strings
        // below must not contain them, and the repository-wide brand audit
        // greps the tracked sources for the literal spellings. Building the
        // needles here keeps both checks honest.
        String forbiddenEn = "tab" + "let";
        String forbiddenRu = "\u043f\u043b\u0430\u043d\u0448\u0435\u0442";
        for (Map.Entry<String, String> entry : en.entrySet()) {
            String value = entry.getValue();
            checkFalse(value.toLowerCase().contains(forbiddenEn),
                    "no legacy device wording in EN: " + entry.getKey());
            checkFalse(value.toLowerCase().contains("companion"),
                    "no companion wording in EN: " + entry.getKey());
            checkFalse(value.contains(forbiddenRu),
                    "no Russian legacy device wording in EN: " + entry.getKey());
        }
        for (Map.Entry<String, String> entry : ru.entrySet()) {
            String value = entry.getValue();
            checkFalse(value.toLowerCase().contains(forbiddenEn),
                    "no legacy device wording in RU: " + entry.getKey());
            checkFalse(value.toLowerCase().contains("companion"),
                    "no companion wording in RU: " + entry.getKey());
            checkFalse(value.contains(forbiddenRu),
                    "no Russian legacy device wording in RU: " + entry.getKey());
        }

        checkEquals(Integer.valueOf(2), Integer.valueOf(BuildInfo.VERSION_CODE),
                "F6 bumps the version code");
        checkEquals("1.0.1", BuildInfo.VERSION_NAME, "F6 bumps the version name");
    }

    // ------------------------------------------------------------------
    // Fake service command path
    // ------------------------------------------------------------------

    private static final class MutableClock implements FanControllerEngine.Clock {
        private long now;

        MutableClock(long now) {
            this.now = now;
        }

        void set(long value) {
            now = value;
        }

        void advance(long delta) {
            now += delta;
        }

        @Override
        public long nowMs() {
            return now;
        }
    }

    private static final class Recorder implements FanCommandGate.Sink {
        final List<Boolean> commands = new ArrayList<Boolean>();
        boolean result = true;

        @Override
        public boolean send(boolean on) {
            commands.add(Boolean.valueOf(on));
            return result;
        }
    }

    /**
     * Mirrors {@code FanService.dispatchFanCommand()} plus the honest result
     * bookkeeping of {@code sendFanCommand()}.
     */
    private static final class CommandPath {
        final FanControllerEngine engine;
        final MutableClock clock;
        final Recorder sink = new Recorder();
        final FanCommandGate gate;
        boolean accepted;
        int blocked;
        int delivered;

        CommandPath(boolean accepted) {
            this.accepted = accepted;
            this.clock = new MutableClock(0L);
            this.engine = new FanControllerEngine(clock);
            this.engine.setAutoEnabled(true, 0L);
            this.gate = new FanCommandGate(accepted, sink);
        }

        void tick(float tempC) {
            engine.tick(clock.nowMs(), tempC);
        }

        boolean sync() {
            boolean desired = engine.isFanDesiredOn();
            if (engine.isActualStateKnown()
                    && engine.isFanActualOn() == desired) {
                return true;
            }
            gate.setAccepted(accepted);
            boolean sent = gate.dispatch(desired);
            if (sent) {
                engine.onFanCommandResult(true, desired);
                delivered++;
            } else {
                engine.markActualUnknown();
                blocked++;
            }
            return sent;
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static List<Boolean> list(boolean... values) {
        List<Boolean> result = new ArrayList<Boolean>();
        for (boolean value : values) {
            result.add(Boolean.valueOf(value));
        }
        return result;
    }

    private static String extractMethod(String source, String startSignature,
                                        String endSignature) {
        int start = source.indexOf(startSignature);
        if (start < 0) {
            throw new AssertionError("source signature not found: "
                    + startSignature);
        }
        int end = source.indexOf(endSignature, start + startSignature.length());
        if (end < 0) {
            throw new AssertionError("next source signature not found: "
                    + endSignature);
        }
        return source.substring(start, end);
    }

    /**
     * Returns the whole brace-delimited block that starts at
     * {@code startSignature}, including its closing brace. Nested braces are
     * counted, so the result is exactly that block and nothing after it.
     */
    private static String extractBracedBlock(String source,
                                             String startSignature) {
        return extractBracedBlock(source, startSignature, source.length());
    }

    private static String extractBracedBlock(String source,
                                             String startSignature,
                                             int limit) {
        int start = source.indexOf(startSignature);
        if (start < 0) {
            throw new AssertionError("block signature not found: "
                    + startSignature);
        }
        int open = source.indexOf('{', start + startSignature.length() - 1);
        if (open < 0 || open >= limit) {
            throw new AssertionError("block has no opening brace: "
                    + startSignature);
        }
        int depth = 0;
        for (int index = open; index < limit; index++) {
            char character = source.charAt(index);
            if (character == '{') {
                depth++;
            } else if (character == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
            }
        }
        throw new AssertionError("unbalanced block: " + startSignature);
    }

    private static int count(String source, String needle) {
        int total = 0;
        int index = source.indexOf(needle);
        while (index >= 0) {
            total++;
            index = source.indexOf(needle, index + needle.length());
        }
        return total;
    }

    private static Map<String, String> readStrings(File file) throws Exception {
        checkTrue(file.isFile(), "strings file exists: " + file.getPath());
        Document document = DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(file);
        NodeList nodes = document.getElementsByTagName("string");
        Map<String, String> values = new LinkedHashMap<String, String>();
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (!(node instanceof Element)) {
                continue;
            }
            Element element = (Element) node;
            String name = element.getAttribute("name");
            checkFalse(name.isEmpty(), "string has a name in " + file.getName());
            values.put(name, element.getTextContent().trim());
        }
        return values;
    }

    private static boolean containsCyrillic(String value) {
        if (value == null) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character >= '\u0400' && character <= '\u04FF') {
                return true;
            }
        }
        return false;
    }

    private static String readText(File file) throws Exception {
        if (!file.isFile()) {
            throw new AssertionError("file not found: " + file.getPath());
        }
        return new String(Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8);
    }

    private static File repoRoot() {
        String root = System.getProperty("fanctl.repoRoot");
        if (root == null || root.trim().isEmpty()) {
            throw new AssertionError("System property fanctl.repoRoot is not set");
        }
        return new File(root);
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

import com.aluro.fanctl.FanControllerEngine;
import com.aluro.fanctl.R;
import com.aluro.fanctl.StatusPresentation;
import com.aluro.fanctl.StatusUiMap;

/**
 * Plain-JVM tests for the status presentation shared by the activity and the
 * widget, plus the engine stop/actual-state contract.
 */
public final class StatusPresentationTest {

    private static int checks;

    private StatusPresentationTest() {
        // Test class.
    }

    public static void main(String[] args) {
        testConfirmedAndSentStates();
        testNoLinkAndStaleStates();
        testEmergencyPausedAndWaiting();
        testSystemFeedbackWording();
        testResourceMapping();
        testEngineStopContract();
        System.out.println("StatusPresentationTest: " + checks
                + " checks passed");
    }

    private static void testConfirmedAndSentStates() {
        StatusPresentation.State running = evaluate(true, false, false, true,
                false, true, true, StatusPresentation.Feedback.CONFIRMED_ON);
        checkEquals(StatusPresentation.Badge.RUNNING, running.badge,
                "confirmed ON is running");
        checkEquals(StatusPresentation.Dot.ON, running.dot,
                "confirmed ON uses the ON dot");
        checkEquals(StatusPresentation.Tone.ACCENT, running.tone,
                "confirmed ON uses the accent tone");
        checkTrue(running.fanRunning, "confirmed ON sets fanRunning");

        StatusPresentation.State off = evaluate(true, false, false, false,
                false, false, true, StatusPresentation.Feedback.CONFIRMED_OFF);
        checkEquals(StatusPresentation.Badge.OFF, off.badge,
                "confirmed OFF is off");
        checkEquals(StatusPresentation.Dot.OFF, off.dot,
                "confirmed OFF uses the OFF dot");
        checkFalse(off.fanRunning, "confirmed OFF is not running");

        StatusPresentation.State sent = evaluate(true, false, false, true,
                true, false, false, StatusPresentation.Feedback.SENT_ON);
        checkEquals(StatusPresentation.Badge.COMMAND_SENT, sent.badge,
                "SENT_ON is command sent");
        checkEquals(StatusPresentation.Dot.WARNING, sent.dot,
                "SENT_ON uses the warning dot");
        checkTrue(sent.commandSent, "SENT_ON sets commandSent");

        StatusPresentation.State sentOff = evaluate(true, false, false, true,
                false, true, true, StatusPresentation.Feedback.SENT_OFF);
        checkEquals(StatusPresentation.Badge.COMMAND_SENT, sentOff.badge,
                "SENT_OFF wins over a stale actualOn=true");
        checkEquals(StatusPresentation.Dot.WARNING, sentOff.dot,
                "SENT_OFF uses the warning dot");
    }

    private static void testNoLinkAndStaleStates() {
        StatusPresentation.State noLink = evaluate(false, false, false, true,
                true, false, false, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.NO_LINK, noLink.badge,
                "disconnected desiredOn is no-link, not command-sent");
        checkFalse(noLink.commandSent, "no link is not command-sent");
        checkFalse(noLink.fanRunning, "no link is not running");
        checkEquals(StatusPresentation.Dot.WARNING, noLink.dot,
                "no link uses the warning dot");
        checkFalse(noLink.connected, "no-link state reports disconnected");

        StatusPresentation.State stopped = evaluate(false, false, false,
                false, false, false, true,
                StatusPresentation.Feedback.CONFIRMED_OFF);
        checkEquals(StatusPresentation.Badge.OFF, stopped.badge,
                "a confirmed OFF survives the link loss after STOP");
        checkEquals(StatusPresentation.Dot.OFF, stopped.dot,
                "a stopped widget uses the OFF dot");

        StatusPresentation.State unknown = evaluate(true, false, false, true,
                true, false, false, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.WAITING, unknown.badge,
                "unknown feedback does not turn desiredOn into proof");
        checkFalse(unknown.commandSent,
                "unknown feedback is not reported as command-sent");
        checkFalse(unknown.fanRunning,
                "unknown feedback is not reported as running");

        StatusPresentation.State offUnknown = evaluate(true, false, false, true,
                false, false, false, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.WAITING, offUnknown.badge,
                "unknown actual state is waiting, not an invented OFF");
    }

    private static void testEmergencyPausedAndWaiting() {
        StatusPresentation.State emergency = evaluate(false, true, false, false,
                false, true, true, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.OVERHEAT, emergency.badge,
                "emergency is reported even without a link");
        checkEquals(StatusPresentation.Dot.ALERT, emergency.dot,
                "emergency uses the alert dot");
        checkEquals(StatusPresentation.Tone.DANGER, emergency.tone,
                "emergency uses the danger tone");

        StatusPresentation.State paused = evaluate(true, false, true, true,
                false, false, true, StatusPresentation.Feedback.CONFIRMED_OFF);
        checkEquals(StatusPresentation.Badge.PAUSED, paused.badge,
                "ACC pause wins over a confirmed-off badge");
        checkEquals(StatusPresentation.Dot.WARNING, paused.dot,
                "ACC pause uses the warning dot");

        StatusPresentation.State noData = evaluate(true, false, false, false,
                false, false, false, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.WAITING, noData.badge,
                "missing temperature is waiting");

        StatusPresentation.State nullFeedback = evaluate(true, false, false,
                true, false, false, true, null);
        checkEquals(StatusPresentation.Badge.OFF, nullFeedback.badge,
                "null feedback is treated as unknown");
    }

    private static void testSystemFeedbackWording() {
        checkEquals(StatusPresentation.SystemFeedback.WAITING,
                StatusPresentation.systemFeedback(true, false, false,
                        StatusPresentation.Feedback.UNKNOWN),
                "0x3f7 is waiting before any registration attempt");
        checkEquals(StatusPresentation.SystemFeedback.NOT_SUPPORTED,
                StatusPresentation.systemFeedback(true, true, false,
                        StatusPresentation.Feedback.UNKNOWN),
                "0x3f7 is not-supported only after a failed attempt");
        checkEquals(StatusPresentation.SystemFeedback.RECEIVED,
                StatusPresentation.systemFeedback(true, true, true,
                        StatusPresentation.Feedback.CONFIRMED_ON),
                "a confirmation is received");
        checkEquals(StatusPresentation.SystemFeedback.SENT,
                StatusPresentation.systemFeedback(true, true, true,
                        StatusPresentation.Feedback.SENT_ON),
                "a sent command is sent, not received");
        checkEquals(StatusPresentation.SystemFeedback.WAITING,
                StatusPresentation.systemFeedback(false, true, true,
                        StatusPresentation.Feedback.CONFIRMED_ON),
                "a stale confirmation without a link is waiting");
        checkEquals(StatusPresentation.SystemFeedback.WAITING,
                StatusPresentation.systemFeedback(true, true, true,
                        StatusPresentation.Feedback.UNKNOWN),
                "a registered callback without feedback is waiting");
    }

    private static void testResourceMapping() {
        checkEquals(R.string.badge_running, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.RUNNING), "running badge resource");
        checkEquals(R.string.badge_command_sent, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.COMMAND_SENT),
                "command-sent badge resource");
        checkEquals(R.string.badge_off, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.OFF), "off badge resource");
        checkEquals(R.string.badge_overheat, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.OVERHEAT), "overheat badge resource");
        checkEquals(R.string.badge_waiting, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.WAITING), "waiting badge resource");
        checkEquals(R.string.badge_paused, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.PAUSED), "paused badge resource");
        checkEquals(R.string.badge_no_link, StatusUiMap.badgeLabelRes(
                StatusPresentation.Badge.NO_LINK), "no-link badge resource");
        checkEquals(R.color.accent, StatusUiMap.badgeColorRes(
                StatusPresentation.Tone.ACCENT), "accent tone");
        checkEquals(R.color.danger, StatusUiMap.badgeColorRes(
                StatusPresentation.Tone.DANGER), "danger tone");
        checkEquals(R.color.warning, StatusUiMap.badgeColorRes(
                StatusPresentation.Tone.WARNING), "warning tone");
        checkEquals(R.drawable.widget_dot_on, StatusUiMap.dotResource(
                StatusPresentation.Dot.ON), "ON dot resource");
        checkEquals(R.drawable.widget_dot_off, StatusUiMap.dotResource(
                StatusPresentation.Dot.OFF), "OFF dot resource");
        checkEquals(R.drawable.widget_dot_warn, StatusUiMap.dotResource(
                StatusPresentation.Dot.WARNING), "warning dot resource");
        checkEquals(R.drawable.widget_dot_alert, StatusUiMap.dotResource(
                StatusPresentation.Dot.ALERT), "alert dot resource");
    }

    private static void testEngineStopContract() {
        FanControllerEngine engine = new FanControllerEngine(new FakeClock(1000L));
        engine.onFanConfirmed(true);
        checkTrue(engine.isActualStateKnown(), "confirmed ON is known");
        checkTrue(engine.isFanActualOn(), "confirmed ON is actual ON");

        engine.stop();
        checkFalse(engine.isFanDesiredOn(), "stop requests OFF");
        checkTrue(engine.isFanActualOn(),
                "stop alone cannot invent an OFF confirmation");
        engine.onFanCommandResult(true, false);
        checkFalse(engine.isFanActualOn(), "delivered OFF updates actual");
        checkTrue(engine.isActualStateKnown(), "delivered OFF is known");

        StatusPresentation.State stopped = evaluate(false, false, false, false,
                false, false, true, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.OFF, stopped.badge,
                "STOP plus delivered OFF presents as OFF");

        engine.onFanConfirmed(true);
        engine.markActualUnknown();
        checkFalse(engine.isActualStateKnown(),
                "markActualUnknown clears the known state");
        checkFalse(engine.isFanActualOn(),
                "markActualUnknown does not claim running");

        engine.onFanCommandResult(false, true);
        checkFalse(engine.isActualStateKnown(),
                "a failed transaction does not revive a known state");
        StatusPresentation.State unknown = evaluate(true, false, false, true,
                true, false, false, StatusPresentation.Feedback.UNKNOWN);
        checkEquals(StatusPresentation.Badge.WAITING, unknown.badge,
                "after a failed command the UI waits instead of claiming ON");

        FanControllerEngine fresh = new FanControllerEngine(new FakeClock(0L));
        fresh.tick(1000L, 60f);
        fresh.onFanCommandResult(false, true);
        checkFalse(fresh.isActualStateKnown(),
                "failed first command leaves the actual state unknown");
    }

    private static StatusPresentation.State evaluate(boolean connected,
                                                     boolean emergency,
                                                     boolean accPaused,
                                                     boolean dataAvailable,
                                                     boolean desiredOn,
                                                     boolean actualOn,
                                                     boolean actualKnown,
                                                     StatusPresentation.Feedback feedback) {
        return StatusPresentation.evaluate(connected, emergency, accPaused,
                dataAvailable, desiredOn, actualOn, actualKnown, feedback);
    }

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

    private static void checkEquals(Object expected, Object actual, String what) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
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

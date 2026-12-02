package com.aluro.fanctl;

/**
 * Pure-Java presentation policy for the fan status badge, indicator colour and
 * system-feedback wording.
 *
 * <p>The activity and the home-screen widget both render the same
 * {@link State}; no UI code is allowed to invent its own "desired = running"
 * shortcut. The class has no Android imports, so the JVM test suite exercises
 * the exact rules used on the device.</p>
 *
 * <p>Honesty rules:</p>
 * <ul>
 *   <li>{@code desiredOn} alone is never proof that a command reached the
 *       system or that the fan runs.</li>
 *   <li>A confirmed MCU state wins over a stale {@code actualOn} flag; a sent
 *       (but unconfirmed) command is reported as "command sent".</li>
 *   <li>Without a link the badge says "no connection" unless an OFF state was
 *       already confirmed (for example immediately after a clean STOP).</li>
 *   <li>"Not supported" for {@code 0x3f7} is shown only after a real failed
 *       registration attempt.</li>
 * </ul>
 */
public final class StatusPresentation {

    /** Honest feedback state, mirroring the MCU callback without Android types. */
    public enum Feedback {
        UNKNOWN,
        SENT_ON,
        SENT_OFF,
        CONFIRMED_ON,
        CONFIRMED_OFF
    }

    /** Badge shown on the Overview card and in the widget description. */
    public enum Badge {
        RUNNING,
        COMMAND_SENT,
        OFF,
        OVERHEAT,
        WAITING,
        PAUSED,
        NO_LINK
    }

    /** Semantic colour family for the badge. */
    public enum Tone {
        ACCENT,
        WARNING,
        DANGER,
        MUTED
    }

    /** Indicator dot family used by the widget. */
    public enum Dot {
        ON,
        OFF,
        WARNING,
        ALERT
    }

    /** Wording for the {@code 0x3f7} confirmation row. */
    public enum SystemFeedback {
        WAITING,
        RECEIVED,
        NOT_SUPPORTED,
        SENT
    }

    /** Immutable result consumed by both UIs. */
    public static final class State {
        public final Badge badge;
        public final Tone tone;
        public final Dot dot;
        public final boolean connected;
        public final boolean fanRunning;
        public final boolean commandSent;
        public final boolean waiting;

        private State(Badge badge, Tone tone, Dot dot, boolean connected) {
            this.badge = badge;
            this.tone = tone;
            this.dot = dot;
            this.connected = connected;
            this.fanRunning = badge == Badge.RUNNING;
            this.commandSent = badge == Badge.COMMAND_SENT;
            this.waiting = badge == Badge.WAITING || badge == Badge.NO_LINK;
        }

        @Override
        public String toString() {
            return "State{" + badge + ", tone=" + tone + ", dot=" + dot
                    + ", connected=" + connected + "}";
        }
    }

    private StatusPresentation() {
        // Static policy.
    }

    /**
     * Evaluates the visible status.
     *
     * @param connected     a live Binder link exists (service running and
     *                      {@code isConnected()})
     * @param emergency     the overheat latch is active
     * @param accPaused     automatic control is paused because ACC is off
     * @param dataAvailable a fresh temperature is available
     * @param desiredOn     the engine's requested state
     * @param actualOn      the last observed/confirmed fan state
     * @param actualKnown   whether {@code actualOn} is meaningful
     * @param feedback      MCU feedback state; never null in practice
     */
    public static State evaluate(boolean connected, boolean emergency,
                                 boolean accPaused, boolean dataAvailable,
                                 boolean desiredOn, boolean actualOn,
                                 boolean actualKnown, Feedback feedback) {
        Feedback safeFeedback = feedback == null ? Feedback.UNKNOWN : feedback;

        if (emergency) {
            return new State(Badge.OVERHEAT, Tone.DANGER, Dot.ALERT, connected);
        }
        if (accPaused) {
            return new State(Badge.PAUSED, Tone.WARNING, Dot.WARNING, connected);
        }
        // A confirmed OFF also survives a link loss: STOP can close the Binder
        // right after the MCU accepted the OFF command.
        if (safeFeedback == Feedback.CONFIRMED_OFF
                || (actualKnown && !actualOn)) {
            return new State(Badge.OFF, Tone.MUTED, Dot.OFF, connected);
        }
        if (!connected) {
            return new State(Badge.NO_LINK, Tone.WARNING, Dot.WARNING,
                    false);
        }
        if (safeFeedback == Feedback.CONFIRMED_ON) {
            return new State(Badge.RUNNING, Tone.ACCENT, Dot.ON, true);
        }
        // SENT must be reported before a possibly stale actualOn flag.
        if (safeFeedback == Feedback.SENT_ON
                || safeFeedback == Feedback.SENT_OFF) {
            return new State(Badge.COMMAND_SENT, Tone.WARNING, Dot.WARNING,
                    true);
        }
        if (actualKnown && actualOn) {
            return new State(Badge.RUNNING, Tone.ACCENT, Dot.ON, true);
        }
        // Unknown feedback and unknown actual state: desiredOn is only a
        // request, never proof of delivery or of a running fan.
        return new State(Badge.WAITING, Tone.WARNING, Dot.WARNING, true);
    }

    /**
     * Evaluates the {@code 0x3f7} row. "Not supported" requires a real failed
     * registration attempt; before that the honest wording is "waiting".
     */
    public static SystemFeedback systemFeedback(boolean connected,
                                                boolean registrationAttempted,
                                                boolean callbackRegistered,
                                                Feedback feedback) {
        Feedback safeFeedback = feedback == null ? Feedback.UNKNOWN : feedback;
        if (!connected) {
            return SystemFeedback.WAITING;
        }
        if (safeFeedback == Feedback.CONFIRMED_ON
                || safeFeedback == Feedback.CONFIRMED_OFF) {
            return SystemFeedback.RECEIVED;
        }
        if (!registrationAttempted) {
            return SystemFeedback.WAITING;
        }
        if (!callbackRegistered) {
            return SystemFeedback.NOT_SUPPORTED;
        }
        if (safeFeedback == Feedback.SENT_ON
                || safeFeedback == Feedback.SENT_OFF) {
            return SystemFeedback.SENT;
        }
        return SystemFeedback.WAITING;
    }
}

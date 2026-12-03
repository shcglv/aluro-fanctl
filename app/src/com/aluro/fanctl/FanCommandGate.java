package com.aluro.fanctl;

/**
 * Single enforcement gate for every outgoing fan command.
 *
 * <p>On many FYT head units ({@code com.syu.ms}) the fan output shares one line
 * with the turn-on signal of an external amplifier: {@code AMP / REM}. If an
 * amplifier or an active subwoofer is wired to {@code REM / AMP_POW}, switching
 * the fan off also switches the amplifier off, which causes sound dropouts,
 * clicks and broken audio. The owner therefore has to read that warning and
 * acknowledge it before the controller may drive the line at all.</p>
 *
 * <p>This class is the one place where that rule is enforced: {@link #dispatch}
 * is the only method that can reach the {@link Sink}, and while the gate is not
 * {@linkplain #isAccepted() accepted} it returns {@code false} without calling
 * anything. The service refreshes the accepted flag from storage on every
 * dispatch, so a stale in-memory copy can never re-enable the output.</p>
 *
 * <p>The class is plain Java 8 with no Android imports so the JVM test suite
 * can prove the blocked and accepted paths without an emulator.</p>
 */
public final class FanCommandGate {

    /** Receives one fan command; only reachable through {@link #dispatch}. */
    public interface Sink {
        /** Sends the command and reports whether the transport accepted it. */
        boolean send(boolean on);
    }

    private final Sink sink;
    private volatile boolean accepted;

    /** Creates a closed gate ({@code accepted == false}) around the sink. */
    public FanCommandGate(Sink sink) {
        this(false, sink);
    }

    /** Creates a gate with the given initial state around the sink. */
    public FanCommandGate(boolean accepted, Sink sink) {
        this.accepted = accepted;
        this.sink = sink;
    }

    /** True when the owner acknowledged the AMP/REM warning. */
    public boolean isAccepted() {
        return accepted;
    }

    /** Updates the acknowledgement state; the service calls this per dispatch. */
    public void setAccepted(boolean accepted) {
        this.accepted = accepted;
    }

    /**
     * Sends one command when the gate is accepted and a sink exists.
     *
     * @return the sink result, or {@code false} when nothing was sent
     */
    public boolean dispatch(boolean on) {
        Sink target = sink;
        if (!accepted || target == null) {
            return false;
        }
        return target.send(on);
    }
}

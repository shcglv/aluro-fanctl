package com.aluro.fanctl;

import java.util.Arrays;

/**
 * Bounded in-memory session history and derived statistics.
 *
 * <p>Every point stores a real timestamp, so the graph window is
 * {@code lastTimestamp - firstTimestamp}, never {@code interval * points}.
 * Percentages are time-weighted: a sample describes the fan state from its own
 * timestamp until the next sample. That makes "fan was on for 75 % of the
 * observed time" honest even when ticks are irregular or missing.</p>
 *
 * <p>The class is plain Java 8, thread-safe and Android-free.</p>
 */
public final class SessionStats {

    /** The roadmap caps the ring at 720 points. */
    public static final int MAX_CAPACITY = 720;

    /** One immutable history sample. */
    public static final class Point {
        public final long timestampMs;
        public final float tempC;
        public final boolean fanOn;
        public final boolean emergency;

        public Point(long timestampMs, float tempC, boolean fanOn, boolean emergency) {
            this.timestampMs = timestampMs;
            this.tempC = tempC;
            this.fanOn = fanOn;
            this.emergency = emergency;
        }
    }

    /** Immutable statistics over the retained history. */
    public static final class Snapshot {
        private final Point[] points;
        private final long windowStartMs;
        private final long windowEndMs;
        private final long windowMs;
        private final long onTimeMs;
        private final long emergencyTimeMs;
        private final double onPercent;
        private final int cycles;
        private final float minTempC;
        private final float maxTempC;

        private Snapshot(Point[] points, long windowStartMs, long windowEndMs,
                         long windowMs, long onTimeMs, long emergencyTimeMs,
                         double onPercent, int cycles, float minTempC, float maxTempC) {
            this.points = points;
            this.windowStartMs = windowStartMs;
            this.windowEndMs = windowEndMs;
            this.windowMs = windowMs;
            this.onTimeMs = onTimeMs;
            this.emergencyTimeMs = emergencyTimeMs;
            this.onPercent = onPercent;
            this.cycles = cycles;
            this.minTempC = minTempC;
            this.maxTempC = maxTempC;
        }

        /** Oldest-to-newest copy of the retained samples. */
        public Point[] points() {
            return points.clone();
        }

        public int size() {
            return points.length;
        }

        public long windowStartMs() {
            return windowStartMs;
        }

        public long windowEndMs() {
            return windowEndMs;
        }

        /** Real elapsed time between the oldest and newest retained samples. */
        public long windowMs() {
            return windowMs;
        }

        public long onTimeMs() {
            return onTimeMs;
        }

        public long emergencyTimeMs() {
            return emergencyTimeMs;
        }

        /** Fan-on time as a percentage of the observed window, 0..100. */
        public double onPercent() {
            return onPercent;
        }

        /** Number of fan-on cycles observed in the retained history. */
        public int cycles() {
            return cycles;
        }

        public float minTempC() {
            return minTempC;
        }

        public float maxTempC() {
            return maxTempC;
        }

        public boolean hasTemperature() {
            return !Float.isNaN(minTempC);
        }
    }

    private final Point[] ring;
    private int head;
    private int count;

    public SessionStats() {
        this(MAX_CAPACITY);
    }

    /**
     * @param capacity number of points to retain; clamped to 1..720
     */
    public SessionStats(int capacity) {
        int effective = capacity;
        if (effective < 1) {
            effective = 1;
        }
        if (effective > MAX_CAPACITY) {
            effective = MAX_CAPACITY;
        }
        this.ring = new Point[effective];
    }

    public int capacity() {
        return ring.length;
    }

    public synchronized int size() {
        return count;
    }

    /**
     * Appends a sample, overwriting the oldest point when the ring is full.
     * Timestamps are expected to be non-decreasing; out-of-order samples are
     * retained but cannot subtract from the measured window.
     */
    public synchronized void addSample(long timestampMs, float tempC,
                                       boolean fanOn, boolean emergency) {
        Point point = new Point(timestampMs, tempC, fanOn, emergency);
        if (count < ring.length) {
            ring[(head + count) % ring.length] = point;
            count++;
            return;
        }
        ring[head] = point;
        head = (head + 1) % ring.length;
    }

    public synchronized void clear() {
        Arrays.fill(ring, null);
        head = 0;
        count = 0;
    }

    /** Returns an immutable snapshot of the current history and statistics. */
    public synchronized Snapshot snapshot() {
        Point[] points = new Point[count];
        for (int i = 0; i < count; i++) {
            points[i] = ring[(head + i) % ring.length];
        }
        if (points.length == 0) {
            return new Snapshot(new Point[0], 0L, 0L, 0L, 0L, 0L, 0d, 0,
                    Float.NaN, Float.NaN);
        }

        long firstMs = points[0].timestampMs;
        long lastMs = points[points.length - 1].timestampMs;
        long windowMs = Math.max(0L, lastMs - firstMs);
        long onTimeMs = 0L;
        long emergencyTimeMs = 0L;
        int cycles = 0;
        float min = Float.NaN;
        float max = Float.NaN;

        for (int i = 0; i < points.length; i++) {
            Point point = points[i];
            if (!Float.isNaN(point.tempC) && !Float.isInfinite(point.tempC)) {
                if (Float.isNaN(min) || point.tempC < min) {
                    min = point.tempC;
                }
                if (Float.isNaN(max) || point.tempC > max) {
                    max = point.tempC;
                }
            }
            if (i == 0) {
                if (point.fanOn) {
                    cycles++;
                }
                continue;
            }
            Point previous = points[i - 1];
            long delta = point.timestampMs - previous.timestampMs;
            if (delta > 0L) {
                if (previous.fanOn) {
                    onTimeMs += delta;
                }
                if (previous.emergency) {
                    emergencyTimeMs += delta;
                }
            }
            if (!previous.fanOn && point.fanOn) {
                cycles++;
            }
        }

        double onPercent = 0d;
        if (windowMs > 0L) {
            onPercent = 100d * (double) onTimeMs / (double) windowMs;
            // Out-of-order timestamps can make interval sums exceed the
            // first..last span; a percentage is still bounded by definition.
            if (onPercent < 0d) {
                onPercent = 0d;
            } else if (onPercent > 100d) {
                onPercent = 100d;
            }
        }
        return new Snapshot(points, firstMs, lastMs, windowMs, onTimeMs,
                emergencyTimeMs, onPercent, cycles, min, max);
    }
}

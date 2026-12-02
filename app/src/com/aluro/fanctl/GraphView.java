package com.aluro.fanctl;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import java.util.Locale;

/**
 * Session temperature graph for the Overview screen.
 *
 * <p>The view draws a smooth temperature curve, dashed ON/OFF/emergency
 * threshold lines, soft cyan bands for the intervals where the fan was on and
 * an honest window label. The window always comes from the real
 * {@link SessionStats} timestamps; only a history with fewer than two points
 * falls back to {@code interval × points}.</p>
 *
 * <p>All text is sized in {@code sp} through
 * {@link TypedValue#COMPLEX_UNIT_SP}, so the graph honours the head unit font
 * scale. The measured height reserves room for the header lines plus a
 * minimum plot area, so labels are never clipped when the view is short.</p>
 *
 * <p>The static helpers at the bottom contain the pure geometry and window
 * math. They are deliberately free of Android runtime calls so the JVM test
 * suite can verify them without an emulator.</p>
 */
public final class GraphView extends View {

    /** Default fallback interval when the caller passes an invalid value. */
    public static final int DEFAULT_INTERVAL_SEC = 5;

    /** Minimum plot height; the measured header height is added on top. */
    public static final int MIN_PLOT_HEIGHT_DP = 96;

    /** Temperature padding above the highest and below the lowest value. */
    public static final float TEMP_PADDING_C = 4f;

    /** Minimum temperature span so a flat history still looks sane. */
    public static final float MIN_TEMP_SPAN_C = 16f;

    /** Immutable graph window in wall-clock milliseconds. */
    public static final class Window {
        public final long startMs;
        public final long endMs;
        public final boolean fromTimestamps;

        private Window(long startMs, long endMs, boolean fromTimestamps) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.fromTimestamps = fromTimestamps;
        }

        public long spanMs() {
            return Math.max(0L, endMs - startMs);
        }

        @Override
        public String toString() {
            return "Window{" + startMs + ".." + endMs + ", span=" + spanMs()
                    + ", fromTimestamps=" + fromTimestamps + "}";
        }
    }

    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint onPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint offPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emergencyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint isolatedPointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint windowTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint statsTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final Path curvePath = new Path();
    private final RectF plotRect = new RectF();
    private final float[] labelY = new float[3];

    private int onTemp;
    private int offTemp;
    private int emergencyTemp;
    private int intervalSec = DEFAULT_INTERVAL_SEC;
    private SessionStats.Snapshot snapshot;
    private Window window = windowFor(null, DEFAULT_INTERVAL_SEC);
    private float[] bounds = new float[]{20f, 100f};

    private final int colorLine;
    private final int colorText;
    private final int colorMuted;
    private final int colorDanger;

    public GraphView(Context context) {
        this(context, null);
    }

    public GraphView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GraphView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        colorLine = context.getColor(R.color.graph_line);
        colorText = context.getColor(R.color.text_primary);
        colorMuted = context.getColor(R.color.text_secondary);
        colorDanger = context.getColor(R.color.danger);

        Typeface regular = typeface(context, R.font.inter_regular);
        Typeface semibold = typeface(context, R.font.inter_semibold);
        float density = getResources().getDisplayMetrics().density;

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(2.4f * density);
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);
        curvePaint.setColor(colorLine);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(9f * density);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setColor(withAlpha(colorLine, 0x2E));

        bandPaint.setStyle(Paint.Style.FILL);
        bandPaint.setColor(withAlpha(context.getColor(R.color.accent_secondary), 0x1F));

        configureThresholdPaint(onPaint, colorLine);
        configureThresholdPaint(offPaint, colorMuted);
        configureThresholdPaint(emergencyPaint, colorDanger);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(colorDanger);
        isolatedPointPaint.setStyle(Paint.Style.FILL);
        isolatedPointPaint.setColor(colorLine);

        configureTextPaint(windowTextPaint, sp(13f), colorText, semibold);
        configureTextPaint(statsTextPaint, sp(12f), colorMuted, regular);
        configureTextPaint(labelTextPaint, sp(12f), colorMuted, regular);
        configureTextPaint(emptyTextPaint, sp(12f), colorMuted, regular);
        emptyTextPaint.setTextAlign(Paint.Align.CENTER);

        setFocusable(false);
    }

    private static Typeface typeface(Context context, int fontRes) {
        try {
            return context.getResources().getFont(fontRes);
        } catch (Throwable ignored) {
            return Typeface.DEFAULT;
        }
    }

    private static void configureThresholdPaint(Paint paint, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(color);
        paint.setPathEffect(new DashPathEffect(new float[]{6f, 5f}, 0f));
    }

    private static void configureTextPaint(Paint paint, float sizePx, int color,
                                           Typeface typeface) {
        paint.setTextSize(sizePx);
        paint.setColor(color);
        paint.setTypeface(typeface);
        paint.setAntiAlias(true);
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    // ------------------------------------------------------------------
    // Data
    // ------------------------------------------------------------------

    /**
     * Replaces the displayed history and thresholds. Any argument is allowed,
     * but a {@code null} snapshot is treated as an empty history and a
     * non-positive interval falls back to {@link #DEFAULT_INTERVAL_SEC}.
     */
    public void setData(SessionStats.Snapshot snapshot, int intervalSec,
                        int onTemp, int offTemp, int emergencyTemp) {
        this.snapshot = snapshot;
        this.intervalSec = intervalSec > 0 ? intervalSec : DEFAULT_INTERVAL_SEC;
        this.onTemp = onTemp;
        this.offTemp = offTemp;
        this.emergencyTemp = emergencyTemp;
        this.window = windowFor(snapshot, this.intervalSec);
        this.bounds = tempBoundsFor(snapshot, onTemp, offTemp, emergencyTemp);
        String description = buildStatsLine();
        setContentDescription(description.isEmpty()
                ? getContext().getString(R.string.graph_no_data) : description);
        invalidate();
    }

    // ------------------------------------------------------------------
    // Measuring and drawing
    // ------------------------------------------------------------------

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        float header = headerHeight();
        int desired = Math.round(header + dp(MIN_PLOT_HEIGHT_DP)
                + getPaddingTop() + getPaddingBottom());
        int height = resolveSize(desired, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    private float headerHeight() {
        Paint.FontMetrics metrics = statsTextPaint.getFontMetrics();
        float line = metrics.descent - metrics.ascent;
        return line * 3f + dp(6f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        if (right <= left || getHeight() <= getPaddingTop()) {
            return;
        }

        String windowText = fitText(windowTextPaint, formatWindow(window),
                right - left);
        String fullStats = buildStatsLine();
        String workStats = buildWorkLine();
        String rangeStats = buildRangeLine();

        Paint.FontMetrics windowMetrics = windowTextPaint.getFontMetrics();
        Paint.FontMetrics statsMetrics = statsTextPaint.getFontMetrics();
        float windowLineHeight = windowMetrics.descent - windowMetrics.ascent;
        float statsLineHeight = statsMetrics.descent - statsMetrics.ascent;
        float baseline = getPaddingTop() - windowMetrics.ascent;
        float windowWidth = windowTextPaint.measureText(windowText);

        canvas.drawText(windowText, left, baseline, windowTextPaint);

        float headerBottom = baseline + statsLineHeight;
        if (!fullStats.isEmpty()) {
            float besideWidth = right - left - windowWidth - dp(12f);
            boolean fitsBesideWindow = besideWidth > dp(80f)
                    && statsTextPaint.measureText(fullStats) <= besideWidth;
            if (fitsBesideWindow) {
                String beside = fitText(statsTextPaint, fullStats, besideWidth);
                canvas.drawText(beside, right
                                - statsTextPaint.measureText(beside),
                        baseline, statsTextPaint);
                headerBottom = baseline + windowLineHeight * 0.35f;
            } else {
                float statsBaseline = baseline + statsLineHeight;
                if (statsTextPaint.measureText(fullStats) <= right - left) {
                    canvas.drawText(fullStats, left, statsBaseline,
                            statsTextPaint);
                } else {
                    canvas.drawText(fitText(statsTextPaint, workStats,
                            right - left), left, statsBaseline, statsTextPaint);
                    float rangeBaseline = statsBaseline + statsLineHeight;
                    if (!rangeStats.isEmpty()) {
                        canvas.drawText(fitText(statsTextPaint, rangeStats,
                                right - left), left, rangeBaseline,
                                statsTextPaint);
                    }
                    statsBaseline = rangeBaseline;
                }
                headerBottom = statsBaseline + statsLineHeight * 0.6f;
            }
        } else {
            headerBottom = baseline + windowLineHeight * 0.4f;
        }

        float rightInset = labelWidth() + dp(10f);
        float plotTop = headerBottom + dp(8f);
        float plotBottom = getHeight() - getPaddingBottom();
        if (plotBottom - plotTop < dp(28f) || right - rightInset - left < dp(40f)) {
            // The view is shorter than the header itself. The text above is
            // already drawn; shrinking the plot keeps every label intact.
            return;
        }
        plotRect.set(left, plotTop, right - rightInset, plotBottom);

        drawBands(canvas);
        canvas.save();
        canvas.clipRect(plotRect);
        drawThresholdLines(canvas);
        drawCurve(canvas);
        canvas.restore();
        drawThresholdLabels(canvas, right, rightInset);

        if (pointCount(snapshot) == 0 || !hasTemperature(snapshot)) {
            float centerY = (plotRect.top + plotRect.bottom) / 2f;
            String emptyText = fitText(emptyTextPaint,
                    getContext().getString(R.string.graph_no_data),
                    plotRect.width());
            canvas.drawText(emptyText, (plotRect.left + plotRect.right) / 2f,
                    centerY, emptyTextPaint);
        }
    }

    private void drawBands(Canvas canvas) {
        if (snapshot == null || snapshot.size() < 2) {
            return;
        }
        SessionStats.Point[] points = snapshot.points();
        canvas.save();
        canvas.clipRect(plotRect);
        for (int i = 1; i < points.length; i++) {
            SessionStats.Point previous = points[i - 1];
            SessionStats.Point current = points[i];
            if (!previous.fanOn || current.timestampMs <= previous.timestampMs) {
                continue;
            }
            float startX = xFor(previous.timestampMs);
            float endX = xFor(current.timestampMs);
            if (endX <= plotRect.left || startX >= plotRect.right) {
                continue;
            }
            canvas.drawRect(Math.max(plotRect.left, startX), plotRect.top,
                    Math.min(plotRect.right, endX), plotRect.bottom, bandPaint);
        }
        canvas.restore();
    }

    private void drawThresholdLines(Canvas canvas) {
        drawThresholdLine(canvas, offTemp, offPaint);
        drawThresholdLine(canvas, onTemp, onPaint);
        drawThresholdLine(canvas, emergencyTemp, emergencyPaint);
    }

    private void drawThresholdLine(Canvas canvas, int value, Paint paint) {
        if (value <= 0) {
            return;
        }
        float y = thresholdY(value, bounds[0], bounds[1], plotRect.top,
                plotRect.bottom);
        canvas.drawLine(plotRect.left, y, plotRect.right, y, paint);
    }

    private void drawCurve(Canvas canvas) {
        int count = pointCount(snapshot);
        if (count == 0) {
            return;
        }
        SessionStats.Point[] points = snapshot.points();
        curvePath.reset();
        boolean started = false;
        float previousX = 0f;
        float previousY = 0f;
        int validCount = 0;
        int segmentPoints = 0;
        float segmentX = 0f;
        float segmentY = 0f;
        boolean segmentEmergency = false;
        float[] isolatedX = new float[points.length];
        float[] isolatedY = new float[points.length];
        boolean[] isolatedEmergency = new boolean[points.length];
        int isolatedCount = 0;

        for (SessionStats.Point point : points) {
            if (Float.isNaN(point.tempC) || Float.isInfinite(point.tempC)) {
                if (started && segmentPoints == 1) {
                    isolatedX[isolatedCount] = segmentX;
                    isolatedY[isolatedCount] = segmentY;
                    isolatedEmergency[isolatedCount] = segmentEmergency;
                    isolatedCount++;
                }
                started = false;
                segmentPoints = 0;
                continue;
            }
            float x = xFor(point.timestampMs);
            float y = yForTemp(point.tempC, bounds[0], bounds[1], plotRect.top,
                    plotRect.bottom);
            validCount++;
            if (!started) {
                curvePath.moveTo(x, y);
                segmentX = x;
                segmentY = y;
                segmentEmergency = point.emergency;
                segmentPoints = 1;
                started = true;
            } else {
                float midX = (previousX + x) / 2f;
                curvePath.cubicTo(midX, previousY, midX, y, x, y);
                segmentPoints++;
            }
            if (point.emergency) {
                canvas.drawCircle(x, y, 2.6f * getResources()
                        .getDisplayMetrics().density, dotPaint);
            }
            previousX = x;
            previousY = y;
        }

        if (started && segmentPoints == 1) {
            isolatedX[isolatedCount] = segmentX;
            isolatedY[isolatedCount] = segmentY;
            isolatedEmergency[isolatedCount] = segmentEmergency;
            isolatedCount++;
        }
        if (validCount == 0) {
            return;
        }
        if (validCount > isolatedCount) {
            canvas.drawPath(curvePath, glowPaint);
            canvas.drawPath(curvePath, curvePaint);
        }
        // An isolated valid sample between two NaN gaps has no path segment
        // (moveTo alone draws nothing), so draw it as an explicit dot.
        float radius = 3f * getResources().getDisplayMetrics().density;
        for (int index = 0; index < isolatedCount; index++) {
            canvas.drawCircle(isolatedX[index], isolatedY[index], radius,
                    isolatedEmergency[index] ? dotPaint : isolatedPointPaint);
        }
    }

    private void drawThresholdLabels(Canvas canvas, float right, float rightInset) {
        float labelX = right - rightInset + dp(6f);
        Paint.FontMetrics metrics = labelTextPaint.getFontMetrics();
        float lineHeight = metrics.descent - metrics.ascent;
        int[] values = {offTemp, onTemp, emergencyTemp};
        int[] colors = {colorMuted, colorLine, colorDanger};
        Paint[] paints = {offPaint, onPaint, emergencyPaint};
        int[] names = {R.string.graph_threshold_off, R.string.graph_threshold_on,
                R.string.graph_threshold_emergency};
        for (int i = 0; i < values.length; i++) {
            if (values[i] <= 0) {
                labelY[i] = Float.NaN;
                continue;
            }
            labelY[i] = thresholdY(values[i], bounds[0], bounds[1],
                    plotRect.top, plotRect.bottom);
        }
        // Labels can crowd together (ON and OFF are only four degrees apart).
        // Sort the three indices by desired y and push only the text down;
        // the dashed lines themselves stay exactly at the real thresholds.
        int[] order = new int[3];
        int orderSize = 0;
        for (int i = 0; i < 3; i++) {
            if (Float.isNaN(labelY[i])) {
                continue;
            }
            int insert = orderSize;
            while (insert > 0 && labelY[order[insert - 1]] > labelY[i]) {
                order[insert] = order[insert - 1];
                insert--;
            }
            order[insert] = i;
            orderSize++;
        }
        float minimum = plotRect.top + metrics.descent;
        for (int i = 0; i < orderSize; i++) {
            int index = order[i];
            float y = Math.max(minimum, labelY[index]);
            if (i > 0) {
                y = Math.max(y, labelY[order[i - 1]] + lineHeight);
            }
            y = Math.min(y, plotRect.bottom - metrics.descent);
            labelY[index] = y;
            labelTextPaint.setColor(colors[index]);
            labelTextPaint.setPathEffect(null);
            String label = getContext().getString(names[index], values[index]);
            canvas.drawText(fitText(labelTextPaint, label, right - labelX),
                    labelX, y, labelTextPaint);
        }
    }

    private float labelWidth() {
        float widest = 0f;
        int[] values = {offTemp, onTemp, emergencyTemp};
        int[] names = {R.string.graph_threshold_off, R.string.graph_threshold_on,
                R.string.graph_threshold_emergency};
        for (int i = 0; i < values.length; i++) {
            if (values[i] <= 0) {
                continue;
            }
            widest = Math.max(widest, labelTextPaint.measureText(
                    getContext().getString(names[i], values[i])));
        }
        return Math.max(dp(52f), widest);
    }

    private float xFor(long timestampMs) {
        long span = window.spanMs();
        if (span <= 0L) {
            return plotRect.left;
        }
        float ratio = (timestampMs - window.startMs) / (float) span;
        if (ratio < 0f) {
            ratio = 0f;
        } else if (ratio > 1f) {
            ratio = 1f;
        }
        return plotRect.left + plotRect.width() * ratio;
    }

    // ------------------------------------------------------------------
    // Labels
    // ------------------------------------------------------------------

    private String formatWindow(Window value) {
        long spanSeconds = Math.max(1L, Math.round(value.spanMs() / 1000.0d));
        if (spanSeconds < 90L) {
            return getContext().getString(R.string.graph_window_seconds,
                    (int) spanSeconds);
        }
        long spanMinutes = Math.max(1L, Math.round(spanSeconds / 60.0d));
        if (spanMinutes < 90L) {
            return getContext().getString(R.string.graph_window_minutes,
                    (int) spanMinutes);
        }
        long spanHours = Math.max(1L, Math.round(spanMinutes / 60.0d));
        return getContext().getString(R.string.graph_window_hours,
                (int) spanHours);
    }

    /** Fits a label into the available width, with an ellipsis if needed. */
    private static String fitText(Paint paint, String text, float maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 1f) {
            return "";
        }
        if (paint.measureText(text) <= maxWidth) {
            return text;
        }
        TextPaint textPaint = paint instanceof TextPaint
                ? (TextPaint) paint : new TextPaint(paint);
        return TextUtils.ellipsize(text, textPaint, maxWidth,
                TextUtils.TruncateAt.END).toString();
    }

    private String buildStatsLine() {
        float[] stats = statsValues();
        if (stats == null) {
            return "";
        }
        return getContext().getString(R.string.graph_stats_line,
                (int) stats[0], (int) stats[1],
                formatTemperature(stats[2]), formatTemperature(stats[3]));
    }

    private String buildWorkLine() {
        float[] stats = statsValues();
        if (stats == null) {
            return "";
        }
        return getContext().getString(R.string.graph_stats_work,
                (int) stats[0], (int) stats[1]);
    }

    private String buildRangeLine() {
        float[] stats = statsValues();
        if (stats == null) {
            return "";
        }
        return getContext().getString(R.string.graph_stats_minmax,
                formatTemperature(stats[2]), formatTemperature(stats[3]));
    }

    /**
     * @return {percent, cycles, min, max} or {@code null} without a usable
     * temperature history
     */
    private float[] statsValues() {
        if (snapshot == null || snapshot.size() == 0 || !snapshot.hasTemperature()) {
            return null;
        }
        return new float[]{(float) Math.round(snapshot.onPercent()),
                snapshot.cycles(), snapshot.minTempC(), snapshot.maxTempC()};
    }

    private String formatTemperature(float valueC) {
        if (Float.isNaN(valueC) || Float.isInfinite(valueC)) {
            return getContext().getString(R.string.value_unknown);
        }
        return String.format(Locale.US, "%.0f", valueC);
    }

    // ------------------------------------------------------------------
    // Pure static helpers (JVM-testable, no Android runtime)
    // ------------------------------------------------------------------

    /**
     * Computes the graph window. Two or more samples with a positive
     * timestamp span use the real history. A single sample (or an empty
     * history) falls back to {@code interval × points}, exactly as documented
     * by the roadmap.
     */
    public static Window windowFor(SessionStats.Snapshot snapshot,
                                   int intervalSec) {
        int interval = intervalSec > 0 ? intervalSec : DEFAULT_INTERVAL_SEC;
        long fallbackUnitMs = interval * 1000L;
        if (snapshot == null || snapshot.size() == 0) {
            return new Window(0L, fallbackUnitMs, false);
        }
        if (snapshot.size() >= 2 && snapshot.windowMs() > 0L) {
            return new Window(snapshot.windowStartMs(), snapshot.windowEndMs(),
                    true);
        }
        SessionStats.Point[] points = snapshot.points();
        long endMs = points.length == 0 ? 0L
                : points[points.length - 1].timestampMs;
        long span = fallbackUnitMs * Math.max(1, snapshot.size());
        return new Window(Math.max(0L, endMs - span), endMs, false);
    }

    /** Number of retained samples; {@code 0} for a null snapshot. */
    public static int pointCount(SessionStats.Snapshot snapshot) {
        return snapshot == null ? 0 : snapshot.size();
    }

    /**
     * Counts valid temperature samples that are isolated between NaN gaps.
     * The renderer draws those as explicit dots because a path made of a
     * single {@code moveTo} would be invisible.
     */
    public static int isolatedPointCount(SessionStats.Snapshot snapshot) {
        if (snapshot == null || snapshot.size() == 0) {
            return 0;
        }
        int isolated = 0;
        int run = 0;
        for (SessionStats.Point point : snapshot.points()) {
            if (Float.isNaN(point.tempC) || Float.isInfinite(point.tempC)) {
                if (run == 1) {
                    isolated++;
                }
                run = 0;
            } else {
                run++;
            }
        }
        if (run == 1) {
            isolated++;
        }
        return isolated;
    }

    /**
     * Temperature range for the vertical axis. The range always covers all
     * four thresholds with a little padding, so the dashed lines never land on
     * the very edge of the plot.
     *
     * @return {@code {min, max}} with {@code max > min}
     */
    public static float[] tempBoundsFor(SessionStats.Snapshot snapshot,
                                        int onTemp, int offTemp,
                                        int emergencyTemp) {
        float min = Float.NaN;
        float max = Float.NaN;
        int count = pointCount(snapshot);
        if (count > 0) {
            SessionStats.Point[] points = snapshot.points();
            for (SessionStats.Point point : points) {
                if (Float.isNaN(point.tempC) || Float.isInfinite(point.tempC)) {
                    continue;
                }
                if (Float.isNaN(min) || point.tempC < min) {
                    min = point.tempC;
                }
                if (Float.isNaN(max) || point.tempC > max) {
                    max = point.tempC;
                }
            }
        }
        float lowThreshold = Float.MAX_VALUE;
        float highThreshold = -Float.MAX_VALUE;
        if (offTemp > 0) {
            lowThreshold = Math.min(lowThreshold, offTemp);
            highThreshold = Math.max(highThreshold, offTemp);
        }
        if (onTemp > 0) {
            lowThreshold = Math.min(lowThreshold, onTemp);
            highThreshold = Math.max(highThreshold, onTemp);
        }
        if (emergencyTemp > 0) {
            lowThreshold = Math.min(lowThreshold, emergencyTemp);
            highThreshold = Math.max(highThreshold, emergencyTemp);
        }
        if (lowThreshold == Float.MAX_VALUE) {
            lowThreshold = 30f;
            highThreshold = 90f;
        }
        if (Float.isNaN(min)) {
            min = lowThreshold;
        }
        if (Float.isNaN(max)) {
            max = highThreshold;
        }
        min = Math.min(min, lowThreshold) - TEMP_PADDING_C;
        max = Math.max(max, highThreshold) + TEMP_PADDING_C;
        if (max - min < MIN_TEMP_SPAN_C) {
            float center = (max + min) / 2f;
            min = center - MIN_TEMP_SPAN_C / 2f;
            max = center + MIN_TEMP_SPAN_C / 2f;
        }
        return new float[]{min, max};
    }

    /**
     * Maps a threshold temperature to a y coordinate. Higher temperatures are
     * closer to {@code top}; values outside the range are clamped.
     */
    public static float thresholdY(int thresholdC, float minTempC,
                                   float maxTempC, float top, float bottom) {
        return yForTemp(thresholdC, minTempC, maxTempC, top, bottom);
    }

    /** Maps any temperature to a y coordinate within {@code top..bottom}. */
    public static float yForTemp(float tempC, float minTempC, float maxTempC,
                                 float top, float bottom) {
        float upper = Math.min(top, bottom);
        float lower = Math.max(top, bottom);
        if (Float.isNaN(tempC) || Float.isNaN(minTempC)
                || Float.isNaN(maxTempC)) {
            return (upper + lower) / 2f;
        }
        if (maxTempC - minTempC <= 0f) {
            return (upper + lower) / 2f;
        }
        float ratio = (tempC - minTempC) / (maxTempC - minTempC);
        if (ratio < 0f) {
            ratio = 0f;
        } else if (ratio > 1f) {
            ratio = 1f;
        }
        return lower - ratio * (lower - upper);
    }

    /** True when the history contains at least one finite temperature. */
    public static boolean hasTemperature(SessionStats.Snapshot snapshot) {
        if (snapshot == null || snapshot.size() == 0) {
            return false;
        }
        return snapshot.hasTemperature();
    }
}

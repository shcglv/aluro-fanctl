package com.aluro.fanctl;

/**
 * Pure sizing policy for the home-screen widget.
 *
 * <p>Android reports the widget's minimum width in dp through
 * {@code AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH}. The wide 2×1 layout
 * needs roughly 110 dp; below
 * {@link #COMPACT_WIDTH_THRESHOLD_DP} the provider inflates the dedicated
 * 1×1 compact layout instead of trying to squeeze the preset into a 40 dp
 * card.</p>
 */
public final class WidgetSizePolicy {

    /** Width below which the compact temperature-only layout is used. */
    public static final int COMPACT_WIDTH_THRESHOLD_DP = 110;

    /** The provider advertises this as its minimum resize size. */
    public static final int MIN_RESIZE_DP = 40;

    private WidgetSizePolicy() {
        // Static policy.
    }

    /** True when the 1×1 compact layout must be used. */
    public static boolean isCompact(int minWidthDp) {
        return minWidthDp < COMPACT_WIDTH_THRESHOLD_DP;
    }
}

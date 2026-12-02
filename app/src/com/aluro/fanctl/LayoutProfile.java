package com.aluro.fanctl;

/**
 * Pure-Java layout policy for the adaptive Aluro Fan UI.
 *
 * <p>The activity never hardcodes a column count or a navigation position.
 * It asks this class for a profile built from the current window size and the
 * user font scale, then renders one of three layouts:</p>
 *
 * <ul>
 *   <li>{@link Mode#COMPACT_PORTRAIT}: {@code widthDp < 600} or
 *       {@code heightDp > widthDp}. Bottom bar with four tabs and a single
 *       scrollable column. This covers portrait head units such as
 *       {@code 768×1024} and split-screen windows.</li>
 *   <li>{@link Mode#LANDSCAPE_STANDARD}: {@code 600 <= widthDp < 960}. Left
 *       navigation rail (84 dp) and a balanced two-column cockpit.</li>
 *   <li>{@link Mode#ULTRAWIDE}: {@code widthDp >= 960} or
 *       {@code widthDp / heightDp >= 2.1}. Left navigation rail and a
 *       multi-column grid whose content width is capped so cards are not
 *       stretched across a 2400 px panel.</li>
 * </ul>
 *
 * <h3>Reference profiles (FYT density 1.5)</h3>
 * <p>Pixel sizes are converted to dp with {@link #pxToDp(int, float)}, which
 * truncates exactly like Android's density bucketing. The expected results are
 * part of the acceptance criteria:</p>
 * <pre>
 *   px 1024×534 @1.25  ->  682×356 dp -> LANDSCAPE_STANDARD (2 columns, 84 dp rail)
 *   px 1024×534 @1.5   ->  682×356 dp -> LANDSCAPE_STANDARD (2 columns, 84 dp rail)
 *   px 1280×720  @1.5  ->  853×480 dp -> LANDSCAPE_STANDARD (2 columns, 84 dp rail)
 *   px 2000×1200 @1.5  -> 1333×800 dp -> ULTRAWIDE          (3 columns, content <= 1180 dp)
 *   px 1920×720  @1.5  -> 1280×480 dp -> ULTRAWIDE          (3 columns, content <= 1180 dp)
 *   px 2400×900  @1.5  -> 1600×600 dp -> ULTRAWIDE          (3 columns, content capped at 1180 dp)
 *   px 768×1024  @1.5  ->  512×682 dp -> COMPACT_PORTRAIT   (1 column, bottom bar; Configuration rounds this to 683)
 *   px 512×534 split   ->  341×356 dp -> COMPACT_PORTRAIT   (1 column, bottom bar)
 *   px 1080×1920 @1.5  ->  720×1280 dp -> COMPACT_PORTRAIT  (1 column, bottom bar)
 * </pre>
 *
 * <p>The font scale never changes the mode; it only adds a little breathing
 * room around the content so large system fonts stay comfortable. Text sizes
 * themselves are expressed in {@code sp} by the activity and therefore scale
 * with the system setting automatically.</p>
 *
 * <p>This class has no Android imports and is fully covered by the plain JVM
 * test runner.</p>
 */
public final class LayoutProfile {

    /** Which of the three layouts the shell must build. */
    public enum Mode {
        COMPACT_PORTRAIT,
        LANDSCAPE_STANDARD,
        ULTRAWIDE
    }

    /** Where the four-section navigation lives. */
    public enum Navigation {
        BOTTOM,
        LEFT
    }

    /** Width below which the compact layout is always used. */
    public static final int COMPACT_WIDTH_DP = 600;

    /** Width at which the ultrawide layout starts even without a wide aspect. */
    public static final int ULTRAWIDE_WIDTH_DP = 960;

    /** Aspect ratio at which the ultrawide layout starts on narrower panels. */
    public static final float ULTRAWIDE_ASPECT = 2.1f;

    /** Fixed width of the left navigation rail. */
    public static final int NAV_WIDTH_DP = 84;

    /** Minimum size of every interactive control, in dp. */
    public static final int MIN_TOUCH_TARGET_DP = 48;

    /** Minimum size of primary labels, in sp. */
    public static final int MIN_LABEL_SP = 12;

    /** Maximum content width for the compact one-column feed. */
    public static final int MAX_CONTENT_WIDTH_COMPACT_DP = 640;

    /** Maximum content width for the standard two-column cockpit. */
    public static final int MAX_CONTENT_WIDTH_LANDSCAPE_DP = 1000;

    /** Maximum content width for the ultrawide grid. */
    public static final int MAX_CONTENT_WIDTH_ULTRAWIDE_DP = 1180;

    /** The ultrawide grid switches from two to three columns at this width. */
    public static final int THREE_COLUMN_MIN_CONTENT_WIDTH_DP = 1080;

    /** Extra outer padding added when the system font scale is large. */
    public static final float LARGE_FONT_SCALE = 1.4f;

    private final float widthDp;
    private final float heightDp;
    private final float fontScale;
    private final Mode mode;
    private final Navigation navigation;
    private final int navWidthDp;
    private final int maxContentWidthDp;
    private final int contentWidthDp;
    private final int contentSideInsetDp;
    private final int columns;
    private final int outerPaddingDp;
    private final int cardSpacingDp;

    private LayoutProfile(float widthDp, float heightDp, float fontScale) {
        this.widthDp = widthDp;
        this.heightDp = heightDp;
        this.fontScale = fontScale;
        this.mode = modeFor(widthDp, heightDp);
        this.navigation = mode == Mode.COMPACT_PORTRAIT
                ? Navigation.BOTTOM : Navigation.LEFT;
        this.navWidthDp = navigation == Navigation.LEFT ? NAV_WIDTH_DP : 0;
        this.maxContentWidthDp = maxContentWidthFor(mode);
        int available = Math.max(0, Math.round(widthDp) - navWidthDp);
        this.contentWidthDp = Math.min(available, maxContentWidthDp);
        this.contentSideInsetDp = Math.max(0,
                (available - contentWidthDp) / 2);
        this.columns = columnsFor(mode, contentWidthDp);
        this.outerPaddingDp = outerPaddingFor(mode, fontScale);
        this.cardSpacingDp = cardSpacingFor(mode);
    }

    // ------------------------------------------------------------------
    // Factories and helpers
    // ------------------------------------------------------------------

    /**
     * Builds a profile from already-converted dp values.
     *
     * @param widthDp  window width in dp, must be finite and positive
     * @param heightDp window height in dp, must be finite and positive
     * @param fontScale system font scale, must be finite and positive
     * @throws IllegalArgumentException for non-positive or non-finite input
     */
    public static LayoutProfile create(float widthDp, float heightDp,
                                       float fontScale) {
        requirePositive(widthDp, "widthDp");
        requirePositive(heightDp, "heightDp");
        requirePositive(fontScale, "fontScale");
        return new LayoutProfile(widthDp, heightDp, fontScale);
    }

    /**
     * Builds a profile from raw pixels. This is the helper the activity uses
     * for a real {@code DisplayMetrics} or a {@code Configuration} fallback.
     *
     * @param widthPx  window width in pixels
     * @param heightPx window height in pixels
     * @param density  display density, e.g. 1.5
     * @param fontScale system font scale, e.g. 1.25
     * @throws IllegalArgumentException for non-positive dimensions, density or
     *                                  font scale
     */
    public static LayoutProfile fromPixels(int widthPx, int heightPx,
                                           float density, float fontScale) {
        if (widthPx <= 0 || heightPx <= 0) {
            throw new IllegalArgumentException(
                    "pixel dimensions must be positive");
        }
        requirePositive(density, "density");
        return create(pxToDp(widthPx, density), pxToDp(heightPx, density),
                fontScale);
    }

    /**
     * Converts pixels to whole dp. The cast truncates, which matches the
     * reference values in the class documentation ({@code 1024 px / 1.5 = 682 dp}).
     */
    public static int pxToDp(int px, float density) {
        requirePositive(density, "density");
        return (int) (px / density);
    }

    /** Converts pixels to fractional dp. */
    public static float pxToDp(float px, float density) {
        requirePositive(density, "density");
        return px / density;
    }

    /** Classifies a window without building a full profile. */
    public static Mode modeFor(float widthDp, float heightDp) {
        requirePositive(widthDp, "widthDp");
        requirePositive(heightDp, "heightDp");
        if (widthDp < COMPACT_WIDTH_DP || heightDp > widthDp) {
            return Mode.COMPACT_PORTRAIT;
        }
        if (widthDp >= ULTRAWIDE_WIDTH_DP
                || aspectRatio(widthDp, heightDp) >= ULTRAWIDE_ASPECT) {
            return Mode.ULTRAWIDE;
        }
        return Mode.LANDSCAPE_STANDARD;
    }

    /** Width / height ratio; both values must be positive. */
    public static float aspectRatio(float widthDp, float heightDp) {
        requirePositive(widthDp, "widthDp");
        requirePositive(heightDp, "heightDp");
        return widthDp / heightDp;
    }

    /** True for windows that use the compact single-column feed. */
    public static boolean isCompactWidth(float widthDp) {
        requirePositive(widthDp, "widthDp");
        return widthDp < COMPACT_WIDTH_DP;
    }

    /** True for windows that are taller than they are wide. */
    public static boolean isPortrait(float widthDp, float heightDp) {
        requirePositive(widthDp, "widthDp");
        requirePositive(heightDp, "heightDp");
        return heightDp > widthDp;
    }

    /** Number of content columns for the mode and the capped content width. */
    public static int columnsFor(Mode mode, int contentWidthDp) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        if (mode == Mode.COMPACT_PORTRAIT) {
            return 1;
        }
        if (mode == Mode.LANDSCAPE_STANDARD) {
            return 2;
        }
        return contentWidthDp >= THREE_COLUMN_MIN_CONTENT_WIDTH_DP ? 3 : 2;
    }

    /** Navigation rail width in dp: 84 for left navigation, 0 for bottom. */
    public static int navWidthFor(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        return mode == Mode.COMPACT_PORTRAIT ? 0 : NAV_WIDTH_DP;
    }

    /** Maximum content width for a mode. */
    public static int maxContentWidthFor(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        switch (mode) {
            case COMPACT_PORTRAIT:
                return MAX_CONTENT_WIDTH_COMPACT_DP;
            case ULTRAWIDE:
                return MAX_CONTENT_WIDTH_ULTRAWIDE_DP;
            case LANDSCAPE_STANDARD:
            default:
                return MAX_CONTENT_WIDTH_LANDSCAPE_DP;
        }
    }

    /** Recommended outer padding for a mode and font scale. */
    public static int outerPaddingFor(Mode mode, float fontScale) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        int base;
        switch (mode) {
            case COMPACT_PORTRAIT:
                base = 12;
                break;
            case ULTRAWIDE:
                base = 20;
                break;
            case LANDSCAPE_STANDARD:
            default:
                base = 16;
                break;
        }
        return fontScale >= LARGE_FONT_SCALE ? base + 2 : base;
    }

    /** Recommended gap between cards for a mode. */
    public static int cardSpacingFor(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        switch (mode) {
            case COMPACT_PORTRAIT:
                return 10;
            case ULTRAWIDE:
                return 14;
            case LANDSCAPE_STANDARD:
            default:
                return 12;
        }
    }

    // ------------------------------------------------------------------
    // Instance accessors
    // ------------------------------------------------------------------

    public float widthDp() {
        return widthDp;
    }

    public float heightDp() {
        return heightDp;
    }

    public float fontScale() {
        return fontScale;
    }

    public Mode mode() {
        return mode;
    }

    public Navigation navigation() {
        return navigation;
    }

    public int navWidthDp() {
        return navWidthDp;
    }

    public int columns() {
        return columns;
    }

    public int maxContentWidthDp() {
        return maxContentWidthDp;
    }

    /** Width actually available to cards after the navigation and the cap. */
    public int contentWidthDp() {
        return contentWidthDp;
    }

    /**
     * Left/right inset that centres the capped content area inside the space
     * that is left after the navigation rail.
     */
    public int contentSideInsetDp() {
        return contentSideInsetDp;
    }

    public int outerPaddingDp() {
        return outerPaddingDp;
    }

    public int cardSpacingDp() {
        return cardSpacingDp;
    }

    public boolean isCompact() {
        return mode == Mode.COMPACT_PORTRAIT;
    }

    public boolean isUltrawide() {
        return mode == Mode.ULTRAWIDE;
    }

    public boolean isPortrait() {
        return heightDp > widthDp;
    }

    public boolean isLeftNavigation() {
        return navigation == Navigation.LEFT;
    }

    public float aspectRatio() {
        return widthDp / heightDp;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof LayoutProfile)) {
            return false;
        }
        LayoutProfile that = (LayoutProfile) other;
        return Float.compare(widthDp, that.widthDp) == 0
                && Float.compare(heightDp, that.heightDp) == 0
                && Float.compare(fontScale, that.fontScale) == 0;
    }

    @Override
    public int hashCode() {
        int result = Float.floatToIntBits(widthDp);
        result = 31 * result + Float.floatToIntBits(heightDp);
        result = 31 * result + Float.floatToIntBits(fontScale);
        return result;
    }

    @Override
    public String toString() {
        return "LayoutProfile{" + widthDp + "x" + heightDp + " dp, scale="
                + fontScale + ", " + mode + ", columns=" + columns
                + ", nav=" + navigation + "(" + navWidthDp + " dp)"
                + ", maxContent=" + maxContentWidthDp + "}";
    }

    private static void requirePositive(float value, String name) {
        if (Float.isNaN(value) || Float.isInfinite(value) || value <= 0f) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}

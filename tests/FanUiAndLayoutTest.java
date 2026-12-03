import com.aluro.fanctl.GraphView;
import com.aluro.fanctl.LayoutProfile;
import com.aluro.fanctl.SessionStats;
import com.aluro.fanctl.WidgetSizePolicy;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain-JVM acceptance tests for F3: the adaptive layout policy, bilingual UI
 * strings, the graph math and the source-level UI contracts.
 *
 * <p>No JUnit, no Android runtime and no emulator: {@code run-tests.ps1}
 * executes {@link #main(String[])}; a non-zero exit code is a failure.</p>
 */
public final class FanUiAndLayoutTest {

    private static final String ANDROID_NAMESPACE =
            "http://schemas.android.com/apk/res/android";
    private static final float EPSILON = 0.01f;

    private static final String MAIN_ACTIVITY =
            "app/src/com/aluro/fanctl/MainActivity.java";
    private static final String GRAPH_VIEW =
            "app/src/com/aluro/fanctl/GraphView.java";
    private static final String WIDGET_PROVIDER =
            "app/src/com/aluro/fanctl/FanWidgetProvider.java";
    private static final String WIDGET_ACTION_RECEIVER =
            "app/src/com/aluro/fanctl/WidgetActionReceiver.java";
    private static final String FAN_SERVICE =
            "app/src/com/aluro/fanctl/FanService.java";
    private static final String ENGINE =
            "app/src/com/aluro/fanctl/FanControllerEngine.java";
    private static final String MSIPC = "app/src/com/aluro/fanctl/MsIpc.java";

    private static final String[] OVERVIEW_KEYS = {
            "tab_overview",
            "overview_temp_caption", "overview_link_ok", "overview_link_lost",
            "overview_thresholds", "overview_auto", "overview_auto_caption",
            "overview_manual_title", "overview_manual_on",
            "overview_manual_off", "overview_manual_reset",
            "overview_manual_left", "overview_manual_idle",
            "badge_running", "badge_command_sent", "badge_off", "badge_overheat",
            "badge_waiting", "badge_paused", "badge_no_link",
            "presets_title", "preset_quiet", "preset_standard",
            "preset_summer", "preset_custom",
            "graph_no_data", "graph_window_seconds", "graph_window_minutes",
            "graph_window_hours", "graph_stats_line", "graph_stats_work",
            "graph_stats_minmax", "graph_threshold_on",
            "graph_threshold_off", "graph_threshold_emergency",
            "value_unknown", "temperature_value_format", "desc_temperature"
    };

    private static final String[] REQUIRED_KEYS = {
            "tab_overview", "tab_sensors", "tab_settings", "tab_system",
            "overview_temp_caption", "overview_link_ok", "overview_link_lost",
            "overview_thresholds", "overview_auto", "overview_auto_caption",
            "overview_manual_title", "overview_manual_on",
            "overview_manual_off", "overview_manual_reset",
            "overview_manual_left", "overview_manual_idle",
            "badge_running", "badge_command_sent", "badge_off", "badge_overheat",
            "badge_waiting", "badge_paused", "badge_no_link", "badge_priority",
            "badge_ignored_battery", "badge_other", "badge_manual",
            "badge_excluded", "badge_invalid",
            "presets_title", "preset_quiet", "preset_standard",
            "preset_summer", "preset_custom",
            "graph_no_data", "graph_window_seconds", "graph_window_minutes",
            "graph_window_hours", "graph_stats_line", "graph_stats_work",
            "graph_stats_minmax", "graph_threshold_on",
            "graph_threshold_off", "graph_threshold_emergency",
            "sensors_hint", "sensors_empty", "sensors_summary",
            "sensors_reset",
            "settings_thresholds", "settings_on", "settings_off",
            "settings_emergency", "settings_timings", "settings_interval",
            "settings_min_on", "settings_min_off", "settings_start_delay",
            "settings_behavior", "settings_turn_off_stop",
            "settings_turn_off_acc", "settings_reassert",
            "settings_notifications", "settings_custom_hint",
            "settings_system", "settings_battery", "settings_app_details",
            "settings_reset", "settings_seconds", "settings_degrees",
            "settings_number", "settings_decrease", "settings_increase",
            "symbol_minus", "symbol_plus",
            "system_link", "system_link_connected", "system_link_disconnected",
            "system_feedback", "system_feedback_confirmed",
            "system_feedback_not_supported", "system_feedback_sent",
            "system_feedback_unknown", "system_feedback_waiting",
            "system_acc_title",
            "system_last_acc_off", "system_last_acc_on", "system_never",
            "system_diagnostics", "system_test_fan", "system_module",
            "system_cmd", "system_module_hint", "system_stock_switch_note",
            "system_about", "about_version", "about_license", "about_github",
            "about_ai",
            "widget_description", "widget_content_description",
            "toast_settings_reset", "toast_settings_unavailable",
            "toast_link_unavailable", "desc_temperature"
    };

    private static int checks;

    private FanUiAndLayoutTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        testLayoutProfiles();
        testLayoutModeEdges();
        testLayoutInvalidInputs();
        testStringParityAndKeys();
        testOverviewHasNoRawServiceName();
        testNoHardcodedUiStrings();
        testGraphMath();
        testGraphSource();
        testWidgetResources();
        testWidgetSizing();
        testWidgetSource();
        testWidgetActionReceiver();
        testActivitySource();
        testStopAndPresentationWiring();
        testSensorResetAndFeedbackWiring();
        testF3Manifest();
        System.out.println("FanUiAndLayoutTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------
    // LayoutProfile
    // ------------------------------------------------------------------

    private static void testLayoutProfiles() {
        LayoutProfile compact125 = profile(1024, 534, 1.25f, 682, 356);
        assertMode(compact125, LayoutProfile.Mode.LANDSCAPE_STANDARD, 2, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1000);
        checkEquals(598, compact125.contentWidthDp(),
                "1024x534 content width after the 84 dp rail");
        checkEquals(0, compact125.contentSideInsetDp(),
                "1024x534 needs no centering inset");

        LayoutProfile compact150 = profile(1024, 534, 1.5f, 682, 356);
        assertMode(compact150, LayoutProfile.Mode.LANDSCAPE_STANDARD, 2, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1000);

        LayoutProfile hd = profile(1280, 720, 1.5f, 853, 480);
        assertMode(hd, LayoutProfile.Mode.LANDSCAPE_STANDARD, 2, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1000);

        LayoutProfile qhd = profile(2000, 1200, 1.5f, 1333, 800);
        assertMode(qhd, LayoutProfile.Mode.ULTRAWIDE, 3, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1180);
        checkEquals(1180, qhd.contentWidthDp(),
                "2000x1200 content width is capped");
        checkTrue(qhd.contentSideInsetDp() > 0,
                "2000x1200 content is centred inside the wide window");

        LayoutProfile wide = profile(1920, 720, 1.5f, 1280, 480);
        assertMode(wide, LayoutProfile.Mode.ULTRAWIDE, 3, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1180);
        checkTrue(wide.contentSideInsetDp() > 0,
                "1920x720 content is centred");

        LayoutProfile portrait = profile(768, 1024, 1.5f, 512, 682);
        assertMode(portrait, LayoutProfile.Mode.COMPACT_PORTRAIT, 1, 0,
                LayoutProfile.Navigation.BOTTOM, true, true, 640);

        LayoutProfile split = profile(512, 534, 1.5f, 341, 356);
        assertMode(split, LayoutProfile.Mode.COMPACT_PORTRAIT, 1, 0,
                LayoutProfile.Navigation.BOTTOM, true, true, 640);

        LayoutProfile ultra2400 = profile(2400, 900, 1.5f, 1600, 600);
        assertMode(ultra2400, LayoutProfile.Mode.ULTRAWIDE, 3, 84,
                LayoutProfile.Navigation.LEFT, false, false, 1180);
        checkEquals(1180, ultra2400.contentWidthDp(),
                "2400 px content is never stretched past the cap");
        checkTrue(ultra2400.contentSideInsetDp() >= 100,
                "2400 px window gets wide side margins");

        LayoutProfile tall = profile(1080, 1920, 1.5f, 720, 1280);
        assertMode(tall, LayoutProfile.Mode.COMPACT_PORTRAIT, 1, 0,
                LayoutProfile.Navigation.BOTTOM, true, true, 640);

        checkTrue(compact150.outerPaddingDp() >= 12,
                "recommended outer padding is usable");
        checkTrue(compact150.cardSpacingDp() >= 8,
                "recommended card spacing is usable");
        checkTrue(compact125.isLeftNavigation(), "landscape uses the left rail");
        checkTrue(split.isCompact(), "split screen is compact");
        checkFalse(split.isPortrait() && split.heightDp() <= split.widthDp(),
                "split-screen portrait flag is consistent");

        LayoutProfile bigFont = LayoutProfile.create(682f, 356f, 2f);
        checkEquals(LayoutProfile.Mode.LANDSCAPE_STANDARD, bigFont.mode(),
                "font scale never changes the layout mode");
        checkEquals(2, bigFont.columns(), "font scale never changes the columns");
        checkTrue(bigFont.outerPaddingDp() > compact125.outerPaddingDp(),
                "large fonts get extra breathing room");
        checkEquals(compact150, LayoutProfile.create(682f, 356f, 1.5f),
                "LayoutProfile value equality");
    }

    private static void testLayoutModeEdges() {
        checkEquals(LayoutProfile.Mode.COMPACT_PORTRAIT,
                LayoutProfile.modeFor(599f, 400f), "just below 600 dp is compact");
        checkEquals(LayoutProfile.Mode.LANDSCAPE_STANDARD,
                LayoutProfile.modeFor(600f, 400f), "600 dp starts landscape");
        checkEquals(LayoutProfile.Mode.ULTRAWIDE,
                LayoutProfile.modeFor(960f, 900f), "960 dp starts ultrawide");
        checkEquals(LayoutProfile.Mode.ULTRAWIDE,
                LayoutProfile.modeFor(900f, 400f), "aspect >= 2.1 starts ultrawide");
        checkEquals(LayoutProfile.Mode.LANDSCAPE_STANDARD,
                LayoutProfile.modeFor(900f, 500f), "aspect 1.8 stays landscape");
        checkEquals(LayoutProfile.Mode.COMPACT_PORTRAIT,
                LayoutProfile.modeFor(720f, 1280f), "portrait is always compact");
        checkEquals(LayoutProfile.Mode.LANDSCAPE_STANDARD,
                LayoutProfile.modeFor(682f, 356f), "FYT 1024x534 profile");

        checkEquals(2, LayoutProfile.columnsFor(
                LayoutProfile.Mode.ULTRAWIDE, 1079),
                "ultrawide drops to two columns when the cap is tight");
        checkEquals(3, LayoutProfile.columnsFor(
                LayoutProfile.Mode.ULTRAWIDE, 1080),
                "ultrawide uses three columns at 1080 dp");
        checkEquals(2, LayoutProfile.columnsFor(
                LayoutProfile.Mode.LANDSCAPE_STANDARD, 4000),
                "standard landscape is always two columns");
        checkEquals(1, LayoutProfile.columnsFor(
                LayoutProfile.Mode.COMPACT_PORTRAIT, 4000),
                "compact is always one column");
        checkEquals(84, LayoutProfile.navWidthFor(
                LayoutProfile.Mode.LANDSCAPE_STANDARD), "rail width");
        checkEquals(0, LayoutProfile.navWidthFor(
                LayoutProfile.Mode.COMPACT_PORTRAIT), "bottom bar has no width");
        checkEquals(640, LayoutProfile.maxContentWidthFor(
                LayoutProfile.Mode.COMPACT_PORTRAIT), "compact content cap");
        checkEquals(1000, LayoutProfile.maxContentWidthFor(
                LayoutProfile.Mode.LANDSCAPE_STANDARD), "landscape content cap");
        checkEquals(1180, LayoutProfile.maxContentWidthFor(
                LayoutProfile.Mode.ULTRAWIDE), "ultrawide content cap");

        checkEquals(682, LayoutProfile.pxToDp(1024, 1.5f),
                "1024 px at density 1.5 truncates to 682 dp");
        checkEquals(356, LayoutProfile.pxToDp(534, 1.5f),
                "534 px at density 1.5 truncates to 356 dp");
        checkTrue(Math.abs(LayoutProfile.pxToDp(1024f, 1.5f) - 682.666f) < 0.01f,
                "fractional dp helper");
        checkTrue(Math.abs(LayoutProfile.aspectRatio(1920f, 720f) - 2.6666f)
                        < 0.01f,
                "aspect ratio helper");
        checkTrue(LayoutProfile.isCompactWidth(599f), "compact width helper");
        checkFalse(LayoutProfile.isCompactWidth(600f), "landscape width helper");
        checkTrue(LayoutProfile.isPortrait(512f, 683f), "portrait helper");
        checkEquals(LayoutProfile.NAV_WIDTH_DP, 84, "documented rail width");
        checkEquals(LayoutProfile.MIN_TOUCH_TARGET_DP, 48,
                "documented minimum touch target");
        checkEquals(LayoutProfile.MIN_LABEL_SP, 12,
                "documented minimum label size");
    }

    private static void testLayoutInvalidInputs() {
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.create(0f, 100f, 1f);
            }
        }, "zero width is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.create(100f, -1f, 1f);
            }
        }, "negative height is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.create(100f, 100f, 0f);
            }
        }, "zero font scale is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.fromPixels(0, 100, 1.5f, 1f);
            }
        }, "zero pixel width is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.pxToDp(100, 0f);
            }
        }, "zero density is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.create(Float.NaN, 100f, 1f);
            }
        }, "NaN width is rejected");
        expectIllegalArgument(new Runnable() {
            @Override
            public void run() {
                LayoutProfile.columnsFor(null, 1000);
            }
        }, "null mode is rejected");
    }

    private static LayoutProfile profile(int widthPx, int heightPx,
                                         float fontScale, int expectedWidthDp,
                                         int expectedHeightDp) {
        LayoutProfile profile = LayoutProfile.fromPixels(widthPx, heightPx,
                1.5f, fontScale);
        checkEquals(expectedWidthDp, Math.round(profile.widthDp()),
                widthPx + "x" + heightPx + " width in dp");
        checkEquals(expectedHeightDp, Math.round(profile.heightDp()),
                widthPx + "x" + heightPx + " height in dp");
        return profile;
    }

    private static void assertMode(LayoutProfile profile,
                                   LayoutProfile.Mode mode, int columns,
                                   int navWidth, LayoutProfile.Navigation navigation,
                                   boolean compact, boolean portrait,
                                   int maxContentWidth) {
        String label = profile.widthDp() + "x" + profile.heightDp();
        checkEquals(mode, profile.mode(), label + " mode");
        checkEquals(columns, profile.columns(), label + " columns");
        checkEquals(navWidth, profile.navWidthDp(), label + " nav width");
        checkEquals(navigation, profile.navigation(), label + " navigation");
        checkEquals(compact, profile.isCompact(), label + " compact flag");
        checkEquals(portrait, profile.isPortrait(), label + " portrait flag");
        checkEquals(maxContentWidth, profile.maxContentWidthDp(),
                label + " max content width");
        checkTrue(profile.contentWidthDp() <= maxContentWidth,
                label + " content width respects the cap");
        checkTrue(profile.contentWidthDp() > 0, label + " content width is usable");
        checkTrue(profile.outerPaddingDp() >= 12, label + " outer padding");
        checkTrue(profile.cardSpacingDp() >= 8, label + " card spacing");
    }

    // ------------------------------------------------------------------
    // Strings
    // ------------------------------------------------------------------

    private static void testStringParityAndKeys() throws Exception {
        File root = repoRoot();
        Map<String, String> en = readStrings(new File(root,
                "app/res/values/strings.xml"));
        Map<String, String> ru = readStrings(new File(root,
                "app/res/values-ru/strings.xml"));
        Set<String> enKeys = new TreeSet<String>(en.keySet());
        Set<String> ruKeys = new TreeSet<String>(ru.keySet());
        checkEquals(enKeys, ruKeys, "EN/RU string key parity");
        checkTrue(enKeys.size() >= 100, "the F3 string catalogue is present");

        for (String key : REQUIRED_KEYS) {
            checkTrue(en.containsKey(key), "EN has F3 key: " + key);
            checkTrue(ru.containsKey(key), "RU has F3 key: " + key);
        }
        for (Map.Entry<String, String> entry : en.entrySet()) {
            checkFalse(entry.getValue().trim().isEmpty(),
                    "EN string is not empty: " + entry.getKey());
        }
        for (Map.Entry<String, String> entry : ru.entrySet()) {
            checkFalse(entry.getValue().trim().isEmpty(),
                    "RU string is not empty: " + entry.getKey());
        }
        checkTrue(containsCyrillic(ru.get("tab_overview")),
                "RU tab_overview is translated");
        checkFalse(ru.get("tab_overview").equals(en.get("tab_overview")),
                "RU tab_overview differs from EN");
        checkTrue(en.get("graph_stats_line").contains("%%"),
                "graph stats line escapes the literal percent sign");
        checkTrue(en.get("about_version").contains("%1$s"),
                "about version takes the version argument");
        checkTrue(en.get("overview_link_ok").toLowerCase().contains("system"),
                "overview link label speaks about the system, not the service");
        checkFalse(containsJoxit(en) || containsJoxit(ru),
                "no Joxit branding in the string resources");
        checkFalse(en.get("about_ai").toLowerCase().contains("real hardware"),
                "about note does not claim unverified hardware testing");
        checkFalse(ru.get("about_ai").toLowerCase().contains(
                        "\u0440\u0435\u0430\u043b\u044c\u043d\u043e\u043c "
                                + "\u0436\u0435\u043b\u0435\u0437\u0435"),
                "RU about note does not claim unverified hardware testing");
        checkTrue(en.get("toast_settings_reset").toLowerCase().contains("kept"),
                "reset toast admits AUTO/module preservation");
        checkTrue(ru.get("toast_settings_reset").contains(
                        "\u0441\u043e\u0445\u0440\u0430\u043d\u0435\u043d\u044b"),
                "RU reset toast admits AUTO/module preservation");
        checkTrue(en.get("settings_custom_hint").toLowerCase()
                        .contains("threshold"),
                "custom hint mentions thresholds, not every setting");
        checkTrue(en.get("settings_custom_hint").toLowerCase()
                        .contains("timing"),
                "custom hint mentions timings");
        checkTrue(en.get("badge_no_link").toLowerCase().contains("connection"),
                "no-link badge is explicit");
    }

    private static void testOverviewHasNoRawServiceName() throws Exception {
        File root = repoRoot();
        Map<String, String> en = readStrings(new File(root,
                "app/res/values/strings.xml"));
        Map<String, String> ru = readStrings(new File(root,
                "app/res/values-ru/strings.xml"));
        Pattern rawMs = Pattern.compile("(?i)(^|[^a-z])ms([^a-z]|$)");
        for (String key : OVERVIEW_KEYS) {
            String enValue = en.get(key);
            String ruValue = ru.get(key);
            checkTrue(enValue != null, "overview EN key exists: " + key);
            checkTrue(ruValue != null, "overview RU key exists: " + key);
            checkFalse(rawMs.matcher(enValue).find(),
                    "no raw ms in EN overview string: " + key);
            checkFalse(rawMs.matcher(ruValue).find(),
                    "no raw ms in RU overview string: " + key);
        }
    }

    private static void testNoHardcodedUiStrings() throws Exception {
        File root = repoRoot();
        String[] files = {MAIN_ACTIVITY, GRAPH_VIEW, WIDGET_PROVIDER};
        for (String relative : files) {
            String source = readText(new File(root, relative));
            checkFalse(CYRILLIC.matcher(source).find(),
                    "no Cyrillic literals in " + relative);
            checkFalse(source.contains("Joxit"), "no Joxit in " + relative);
            checkFalse(Pattern.compile("setText\\(\\s*\"").matcher(source).find(),
                    "setText is never called with a literal in " + relative);
            checkFalse(Pattern.compile("setContentDescription\\(\\s*\"")
                            .matcher(source).find(),
                    "content descriptions use resources in " + relative);
            checkFalse(Pattern.compile("Toast\\.makeText\\([^;]*,\\s*\"")
                            .matcher(source).find(),
                    "Toast text comes from resources in " + relative);
            String withoutComments = stripComments(source);
            String withoutLogs = LOG_CALL.matcher(withoutComments).replaceAll(" ");
            for (String literal : stringLiterals(withoutLogs)) {
                if (literal.isEmpty()) {
                    continue;
                }
                checkFalse(TWO_WORDS.matcher(literal).find(),
                        "no hardcoded UI phrase in " + relative + ": " + literal);
            }
        }
    }

    private static boolean containsJoxit(Map<String, String> values) {
        for (String value : values.values()) {
            if (value.toLowerCase().contains("joxit")) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // GraphView math
    // ------------------------------------------------------------------

    private static void testGraphMath() {
        SessionStats stats = new SessionStats();
        stats.addSample(1000L, 50f, false, false);
        stats.addSample(2000L, 56f, false, false);
        stats.addSample(3000L, 61f, true, false);
        stats.addSample(4000L, 60f, true, false);
        stats.addSample(5000L, 55f, false, false);
        SessionStats.Snapshot snapshot = stats.snapshot();

        GraphView.Window window = GraphView.windowFor(snapshot, 5);
        checkTrue(window.fromTimestamps,
                "five samples use real timestamps");
        checkEquals(1000L, window.startMs, "window start from timestamps");
        checkEquals(5000L, window.endMs, "window end from timestamps");
        checkEquals(4000L, window.spanMs(), "window span from timestamps");
        checkEquals(5, GraphView.pointCount(snapshot), "point count");

        SessionStats one = new SessionStats();
        one.addSample(7000L, 44f, false, false);
        GraphView.Window fallback = GraphView.windowFor(one.snapshot(), 5);
        checkFalse(fallback.fromTimestamps,
                "one sample falls back to interval x points");
        checkEquals(2000L, fallback.startMs, "fallback window start");
        checkEquals(7000L, fallback.endMs, "fallback window end");
        checkEquals(5000L, fallback.spanMs(), "fallback span is interval x points");

        GraphView.Window empty = GraphView.windowFor(new SessionStats().snapshot(),
                7);
        checkFalse(empty.fromTimestamps, "empty window is a fallback");
        checkEquals(7000L, empty.spanMs(), "empty fallback uses the interval");
        checkEquals(0, GraphView.pointCount(null), "null snapshot has no points");
        checkEquals(5000L, GraphView.windowFor(null, 0).spanMs(),
                "invalid interval uses the default five seconds");
        checkFalse(GraphView.hasTemperature(null), "null snapshot has no data");
        checkFalse(GraphView.hasTemperature(new SessionStats().snapshot()),
                "empty snapshot has no data");
        checkTrue(GraphView.hasTemperature(snapshot), "sample snapshot has data");

        float[] bounds = GraphView.tempBoundsFor(snapshot, 58, 48, 80);
        checkTrue(bounds[0] < 48f, "axis minimum covers the OFF threshold");
        checkTrue(bounds[1] > 80f, "axis maximum covers the emergency threshold");
        checkTrue(bounds[1] > bounds[0], "axis range is positive");

        float[] noDataBounds = GraphView.tempBoundsFor(null, 58, 48, 80);
        checkTrue(noDataBounds[0] < 48f, "no-data axis still covers OFF");
        checkTrue(noDataBounds[1] > 80f, "no-data axis still covers emergency");

        float[] flatBounds = GraphView.tempBoundsFor(one.snapshot(), 58, 48, 80);
        checkTrue(flatBounds[1] - flatBounds[0]
                        >= GraphView.MIN_TEMP_SPAN_C,
                "flat history keeps a readable temperature span");

        checkEquals(100f, GraphView.thresholdY(90, 30f, 90f, 100f, 200f),
                "top threshold maps to the top edge");
        checkEquals(200f, GraphView.thresholdY(30, 30f, 90f, 100f, 200f),
                "bottom threshold maps to the bottom edge");
        checkEquals(150f, GraphView.thresholdY(60, 30f, 90f, 100f, 200f),
                "middle threshold maps to the middle");
        checkEquals(100f, GraphView.yForTemp(200f, 30f, 90f, 100f, 200f),
                "temperatures above the axis are clamped to the top");
        checkEquals(200f, GraphView.yForTemp(-50f, 30f, 90f, 100f, 200f),
                "temperatures below the axis are clamped to the bottom");
        checkEquals(150f, GraphView.yForTemp(Float.NaN, 30f, 90f, 100f, 200f),
                "NaN temperature lands in the middle");
        checkEquals(150f, GraphView.yForTemp(60f, 60f, 60f, 100f, 200f),
                "degenerate axis lands in the middle");
        checkEquals(150f, GraphView.yForTemp(60f, 30f, 90f, 200f, 100f),
                "swapped top/bottom still maps correctly");
        checkEquals(44f, Math.round(bounds[0]), "sample axis minimum");
        checkEquals(84f, Math.round(bounds[1]), "sample axis maximum");

        SessionStats gaps = new SessionStats();
        gaps.addSample(1000L, 50f, false, false);
        gaps.addSample(2000L, Float.NaN, false, false);
        gaps.addSample(3000L, 60f, false, false);
        gaps.addSample(4000L, Float.NaN, false, false);
        gaps.addSample(5000L, Float.NaN, false, false);
        gaps.addSample(6000L, 70f, false, false);
        checkEquals(3, GraphView.isolatedPointCount(gaps.snapshot()),
                "three isolated samples between NaN gaps");
        checkEquals(0, GraphView.isolatedPointCount(snapshot),
                "a continuous run has no isolated points");
        checkEquals(0, GraphView.isolatedPointCount(null),
                "null history has no isolated points");
        SessionStats pair = new SessionStats();
        pair.addSample(1000L, 50f, false, false);
        pair.addSample(2000L, 51f, false, false);
        checkEquals(0, GraphView.isolatedPointCount(pair.snapshot()),
                "a two-point run is a segment, not an isolated dot");
    }

    private static void testGraphSource() throws Exception {
        String source = readText(new File(repoRoot(), GRAPH_VIEW));
        checkTrue(source.contains("extends View"), "GraphView extends View");
        checkTrue(source.contains("COMPLEX_UNIT_SP"),
                "GraphView sizes text in sp");
        checkFalse(source.contains("COMPLEX_UNIT_PX"),
                "GraphView never uses raw pixels for text");
        checkTrue(source.contains("cubicTo"), "GraphView uses a cubic path");
        checkTrue(source.contains("DashPathEffect"),
                "GraphView draws dashed threshold lines");
        checkTrue(source.contains("drawBands"), "GraphView draws fan-on bands");
        checkTrue(source.contains("thresholdY"), "GraphView has a threshold helper");
        checkTrue(source.contains("windowFor"), "GraphView has a window helper");
        checkTrue(source.contains("tempBoundsFor"), "GraphView has axis bounds");
        checkTrue(source.contains("setClipToPadding(false)")
                        || source.contains("clipRect"),
                "GraphView clips the plot instead of clipping text");
        checkFalse(Pattern.compile("setTextSize\\(\\s*[0-9]")
                        .matcher(source).find(),
                "GraphView paint sizes are computed in sp, not raw numbers");
        checkTrue(source.contains("fontScale")
                        || source.contains("applyDimension"),
                "GraphView honours the display metrics");
        checkTrue(source.contains("isolatedPointCount"),
                "GraphView counts isolated samples");
        checkTrue(source.contains("isolatedPointPaint"),
                "GraphView has a paint for isolated samples");
        checkTrue(source.contains("drawCurve"), "GraphView draws the curve");
    }

    // ------------------------------------------------------------------
    // Widget
    // ------------------------------------------------------------------

    private static void testWidgetResources() throws Exception {
        File root = repoRoot();
        File layout = new File(root, "app/res/layout/widget_fan.xml");
        checkTrue(layout.isFile(), "widget layout exists");
        Document layoutDocument = parseXml(layout);
        String[] requiredIds = {"widget_root", "widget_temp", "widget_preset",
                "widget_dot"};
        for (String id : requiredIds) {
            checkTrue(findViewById(layoutDocument, id) != null,
                    "widget layout has id @" + id);
        }
        Element rootView = layoutDocument.getDocumentElement();
        checkEquals("@drawable/widget_background",
                rootView.getAttributeNS(ANDROID_NAMESPACE, "background"),
                "widget uses the v2.1 dark card");

        File compactLayout = new File(root,
                "app/res/layout/widget_fan_compact.xml");
        checkTrue(compactLayout.isFile(), "compact 1x1 widget layout exists");
        Document compactDocument = parseXml(compactLayout);
        checkTrue(findViewById(compactDocument, "widget_root") != null,
                "compact layout has @widget_root");
        checkTrue(findViewById(compactDocument, "widget_temp") != null,
                "compact layout has @widget_temp");
        checkTrue(findViewById(compactDocument, "widget_dot") != null,
                "compact layout has @widget_dot");
        checkTrue(findViewById(compactDocument, "widget_preset") == null,
                "compact layout does not squeeze the preset");
        Element compactRoot = compactDocument.getDocumentElement();
        checkEquals("vertical",
                compactRoot.getAttributeNS(ANDROID_NAMESPACE, "orientation"),
                "compact layout is vertical");
        checkEquals("4dp",
                compactRoot.getAttributeNS(ANDROID_NAMESPACE, "padding"),
                "compact layout uses a 4 dp padding");
        checkEquals("@drawable/widget_background",
                compactRoot.getAttributeNS(ANDROID_NAMESPACE, "background"),
                "compact layout uses the same dark card");

        File info = new File(root, "app/res/xml/fan_widget_info.xml");
        checkTrue(info.isFile(), "widget provider info exists");
        Element provider = parseXml(info).getDocumentElement();
        checkEquals("@layout/widget_fan",
                provider.getAttributeNS(ANDROID_NAMESPACE, "initialLayout"),
                "widget initial layout");
        checkEquals("@string/widget_description",
                provider.getAttributeNS(ANDROID_NAMESPACE, "description"),
                "widget description");
        checkEquals("110dp",
                provider.getAttributeNS(ANDROID_NAMESPACE, "minWidth"),
                "widget minWidth");
        checkEquals("40dp",
                provider.getAttributeNS(ANDROID_NAMESPACE, "minHeight"),
                "widget minHeight");
        checkEquals("40dp",
                provider.getAttributeNS(ANDROID_NAMESPACE, "minResizeWidth"),
                "widget minResizeWidth for 1x1");
        checkEquals("40dp",
                provider.getAttributeNS(ANDROID_NAMESPACE, "minResizeHeight"),
                "widget minResizeHeight for 1x1");
        checkEquals("0",
                provider.getAttributeNS(ANDROID_NAMESPACE, "updatePeriodMillis"),
                "widget has no updatePeriodMillis alarm");
        String resizeMode = provider.getAttributeNS(ANDROID_NAMESPACE,
                "resizeMode");
        checkTrue(resizeMode.contains("horizontal")
                        && resizeMode.contains("vertical"),
                "widget is resizable in both directions");

        // The widget temperature and caption must be laid out in sp and use
        // the bundled Inter family through the styled TextViews.
        checkTrue(readText(new File(root, "app/res/values/styles.xml"))
                        .contains("WidgetTemperature"),
                "widget temperature style exists");
        File fontFamily = new File(root, "app/res/font/inter.xml");
        checkTrue(fontFamily.isFile(), "Inter font family resource exists");
        String family = readText(fontFamily);
        checkTrue(family.contains("@font/inter_regular")
                        && family.contains("@font/inter_semibold")
                        && family.contains("@font/inter_bold"),
                "font family references all three Inter weights");

        File colors = new File(root, "app/res/values/colors.xml");
        String palette = readText(colors).toUpperCase();
        for (String color : new String[]{"#0B1117", "#111827", "#1E293B",
                "#38BDF8", "#22D3EE"}) {
            checkTrue(palette.contains(color), "palette contains " + color);
        }
        File theme = new File(root, "app/res/values/themes.xml");
        String themeSource = readText(theme);
        checkTrue(themeSource.contains("Theme.Material.NoActionBar"),
                "theme has no action bar");
        checkTrue(themeSource.contains("android:statusBarColor"),
                "theme sets the status bar colour");
    }

    private static void testWidgetSizing() {
        checkTrue(WidgetSizePolicy.isCompact(40),
                "40 dp widget uses the compact layout");
        checkTrue(WidgetSizePolicy.isCompact(70),
                "70 dp widget uses the compact layout");
        checkTrue(WidgetSizePolicy.isCompact(100),
                "100 dp widget still lacks room for the preset");
        checkTrue(WidgetSizePolicy.isCompact(109),
                "109 dp widget still uses the compact layout");
        checkFalse(WidgetSizePolicy.isCompact(110),
                "2x1 widget uses the wide layout");
        checkEquals(110, WidgetSizePolicy.COMPACT_WIDTH_THRESHOLD_DP,
                "documented compact threshold");
        checkEquals(40, WidgetSizePolicy.MIN_RESIZE_DP,
                "documented minimum resize size");
    }

    private static void testWidgetSource() throws Exception {
        File root = repoRoot();
        String source = readText(new File(root, WIDGET_PROVIDER));
        checkTrue(source.contains("extends AppWidgetProvider"),
                "FanWidgetProvider extends AppWidgetProvider");
        checkTrue(source.contains("public void onUpdate"), "widget has onUpdate");
        checkFalse(source.contains("public void onReceive"),
                "widget provider does not intercept broadcasts itself");
        checkTrue(source.contains("onAppWidgetOptionsChanged"),
                "widget adapts to 1x1 resizes");
        checkTrue(source.contains("refreshFromService"),
                "service ticks refresh the widget");
        checkTrue(source.contains("ACTION_CYCLE_PRESET"),
                "one tap cycles the preset");
        checkTrue(source.contains("WidgetActionReceiver.class"),
                "widget click targets the non-exported action receiver");
        checkTrue(source.contains("FLAG_IMMUTABLE"),
                "widget click pending intent is immutable");
        checkFalse(source.contains("AlarmManager"),
                "widget uses no alarm manager");
        checkFalse(stripComments(source).contains("updatePeriodMillis"),
                "widget source never schedules periodic updates");
        checkTrue(source.contains("getLastStatus"),
                "widget reads the service snapshot");
        checkTrue(source.contains("R.layout.widget_fan"),
                "widget inflates its wide layout");
        checkTrue(source.contains("R.layout.widget_fan_compact"),
                "widget inflates the compact 1x1 layout");
        checkTrue(source.contains("WidgetSizePolicy.isCompact"),
                "widget chooses the layout through the pure size policy");
        checkFalse(source.contains("setViewVisibility"),
                "widget does not fake a 1x1 layout by hiding the preset");
        checkTrue(source.contains("StatusPresentation.evaluate"),
                "widget uses the shared status presentation");
        checkTrue(source.contains("StatusUiMap.badgeLabelRes"),
                "widget uses the shared badge mapping");
        checkTrue(source.contains("StatusUiMap.dotResource"),
                "widget uses the shared dot mapping");

        Class<?> provider = Class.forName("com.aluro.fanctl.FanWidgetProvider",
                false, FanUiAndLayoutTest.class.getClassLoader());
        checkTrue(android.appwidget.AppWidgetProvider.class
                        .isAssignableFrom(provider),
                "widget class is an AppWidgetProvider at runtime");
        checkTrue(provider.getDeclaredMethod("onUpdate", android.content.Context.class,
                        android.appwidget.AppWidgetManager.class, int[].class)
                        != null,
                "widget onUpdate signature");
        boolean declaresOnReceive = false;
        for (Method method : provider.getDeclaredMethods()) {
            if ("onReceive".equals(method.getName())) {
                declaresOnReceive = true;
            }
        }
        checkFalse(declaresOnReceive,
                "AppWidgetProvider handles lifecycle broadcasts, not custom actions");

        String service = readText(new File(root, FAN_SERVICE));
        checkTrue(service.contains("FanWidgetProvider.refreshFromService"),
                "FanService refreshes the widget on published status");
        checkTrue(service.contains("ACTION_RELOAD_SETTINGS"),
                "service supports the reload action");
    }

    /**
     * The widget action must not travel through the exported provider. It is
     * handled by a non-exported receiver reached only through this app's own
     * immutable PendingIntent.
     */
    private static void testWidgetActionReceiver() throws Exception {
        File root = repoRoot();
        File receiverFile = new File(root, WIDGET_ACTION_RECEIVER);
        checkTrue(receiverFile.isFile(), "widget action receiver exists");
        String source = readText(receiverFile);
        checkTrue(source.contains("extends BroadcastReceiver"),
                "WidgetActionReceiver extends BroadcastReceiver");
        checkTrue(source.contains("FanWidgetProvider.ACTION_CYCLE_PRESET"),
                "receiver accepts the widget cycle action");
        checkTrue(source.contains("FanWidgetProvider.cyclePreset"),
                "receiver reuses the widget preset cycle logic");
        checkFalse(source.contains("sendBroadcast"),
                "receiver never forwards or re-broadcasts the action");

        Class<?> receiver = Class.forName("com.aluro.fanctl.WidgetActionReceiver",
                false, FanUiAndLayoutTest.class.getClassLoader());
        checkTrue(android.content.BroadcastReceiver.class.isAssignableFrom(receiver),
                "WidgetActionReceiver is a BroadcastReceiver at runtime");
        checkTrue(receiver.getDeclaredMethod("onReceive",
                        android.content.Context.class,
                        android.content.Intent.class) != null,
                "receiver onReceive signature");

        Class<?> provider = Class.forName("com.aluro.fanctl.FanWidgetProvider",
                false, FanUiAndLayoutTest.class.getClassLoader());
        Method cycle = provider.getDeclaredMethod("cyclePreset",
                android.content.Context.class);
        checkTrue(Modifier.isStatic(cycle.getModifiers()),
                "preset cycling is a static helper shared with the receiver");
        checkFalse(Modifier.isPrivate(cycle.getModifiers()),
                "preset cycling is reachable from the non-exported receiver");
    }

    // ------------------------------------------------------------------
    // Activity source
    // ------------------------------------------------------------------

    private static void testActivitySource() throws Exception {
        String source = readText(new File(repoRoot(), MAIN_ACTIVITY));
        checkTrue(source.contains("buildOverviewScreen"),
                "activity builds the Overview section");
        checkTrue(source.contains("buildSensorsScreen"),
                "activity builds the Sensors section");
        checkTrue(source.contains("buildSettingsScreen"),
                "activity builds the Settings section");
        checkTrue(source.contains("buildSystemScreen"),
                "activity builds the System section");
        checkTrue(source.contains("R.string.tab_overview")
                        && source.contains("R.string.tab_sensors")
                        && source.contains("R.string.tab_settings")
                        && source.contains("R.string.tab_system"),
                "all four section labels come from resources");

        checkTrue(source.contains("setOnApplyWindowInsetsListener"),
                "activity applies real window insets");
        checkTrue(source.contains("setClipToPadding(false)"),
                "scroll views keep clipToPadding false");
        checkTrue(source.contains("ScrollView"),
                "all content lives in a ScrollView");
        checkTrue(source.contains("onConfigurationChanged"),
                "activity handles configuration changes");
        checkTrue(source.contains("COMPLEX_UNIT_SP"),
                "activity sizes text in sp");
        checkTrue(source.contains("MIN_TOUCH_TARGET_DP"),
                "activity enforces the 48 dp minimum target");
        checkTrue(source.contains("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS"),
                "battery settings action is used");
        checkTrue(source.contains("ACTION_APPLICATION_DETAILS_SETTINGS"),
                "app details action is used");
        checkTrue(source.contains("FanService.getLastStatus()"),
                "activity reads the service status snapshot");
        checkTrue(source.contains("FanService.getSessionStats()"),
                "activity reads the session statistics snapshot");
        checkTrue(source.contains("GraphView"), "activity hosts the GraphView");
        checkTrue(source.contains("buildOverviewScreen")
                        && source.contains("R.string.presets_title"),
                "overview contains the one-tap presets");
        checkTrue(source.contains("ACTION_MANUAL_ON")
                        && source.contains("ACTION_MANUAL_OFF")
                        && source.contains("ACTION_RESET_MANUAL"),
                "overview has manual on/off/reset actions");
        checkTrue(source.contains("ACTION_TEST_5S"),
                "system screen has the five-second fan test");
        checkTrue(source.contains("ACTION_RELOAD_SETTINGS"),
                "settings changes reload the live service");
        checkTrue(source.contains("StatusPresentation.evaluate"),
                "overview uses the shared status presentation");
        checkTrue(source.contains("StatusUiMap.badgeLabelRes"),
                "overview uses the shared badge mapping");
        checkTrue(source.contains("callbackRegistrationAttempted"),
                "system screen knows whether 0x3f7 was attempted");
        checkTrue(source.contains("StatusPresentation.systemFeedback"),
                "system screen uses the shared 0x3f7 wording");

        // Every TextView text size call must name the sp unit.
        String[] lines = source.split("\\r?\\n");
        for (String line : lines) {
            if (line.contains(".setTextSize(")) {
                checkTrue(line.contains("COMPLEX_UNIT_SP"),
                        "every setTextSize uses sp: " + line.trim());
            }
        }
        // No interactive minimum height below 48 dp.
        Matcher minimum = Pattern.compile(
                "setMinimumHeight\\(dp\\((\\d+)\\)\\)").matcher(source);
        while (minimum.find()) {
            int value = Integer.parseInt(minimum.group(1));
            checkTrue(value >= LayoutProfile.MIN_TOUCH_TARGET_DP,
                    "minimum height is at least 48 dp: " + value);
        }
    }

    private static void testStopAndPresentationWiring() throws Exception {
        File root = repoRoot();
        String service = readText(new File(root, FAN_SERVICE));

        String stop = extractMethod(service,
                "private void stopEverything", "private void handleAccOff");
        int stopOff = stop.indexOf("dispatchFanCommand(false)");
        int stopUnbind = stop.indexOf("ipc.unbind();");
        int stopPublish = stop.indexOf("publishStatus();", stopUnbind);
        checkTrue(stopOff >= 0 && stopUnbind > stopOff
                        && stopPublish > stopUnbind,
                "STOP sends the gated OFF before unbind() and publishStatus()");
        checkFalse(stop.contains("ipc.setFan("),
                "STOP no longer sends the OFF command behind the gate");

        String shutdown = extractMethod(service,
                "private void handleShutdown", "private void handleScreenOn");
        int shutdownOff = shutdown.indexOf("dispatchFanCommand(false)");
        int shutdownUnbind = shutdown.indexOf("ipc.unbind();");
        int shutdownPublish = shutdown.indexOf("publishStatus();",
                shutdownUnbind);
        checkTrue(shutdownOff >= 0 && shutdownUnbind > shutdownOff
                        && shutdownPublish > shutdownUnbind,
                "SHUTDOWN sends the gated OFF before unbind/publish");

        String sink = extractMethod(service,
                "private boolean sendFanCommand",
                "private boolean dispatchFanCommand");
        checkTrue(sink.contains("engine.onFanCommandResult(true, on)"),
                "the shared command helper records delivered results");
        checkTrue(sink.contains("engine.markActualUnknown()"),
                "the shared command helper clears unknown results");
        checkFalse(sink.contains("current.dispatch(on)"),
                "the raw Binder sink does not dispatch through the gate it feeds");
        checkFalse(sink.contains("prefs.remWarningAccepted()"),
                "the consent is read by dispatchFanCommand, not by its sink");
        String dispatch = extractMethod(service,
                "private boolean dispatchFanCommand",
                "private boolean reassertWanted");
        checkTrue(dispatch.contains("current.dispatch(on)"),
                "every command goes through the AMP/REM gate");
        checkTrue(dispatch.contains("prefs.remWarningAccepted()"),
                "the gate re-reads the stored consent on every dispatch");
        checkTrue(service.contains("dispatchFanCommand(false)"),
                "cooldown OFF goes through the gated helper");
        checkTrue(service.contains("dispatchFanCommand(previous)"),
                "test restore goes through the gated helper");

        String engine = readText(new File(root, ENGINE));
        checkTrue(engine.contains("public synchronized void markActualUnknown()"),
                "engine exposes markActualUnknown()");

        String activity = readText(new File(root, MAIN_ACTIVITY));
        checkTrue(activity.contains("StatusPresentation.evaluate"),
                "activity renders through StatusPresentation");
        String widget = readText(new File(root, WIDGET_PROVIDER));
        checkTrue(widget.contains("StatusPresentation.evaluate"),
                "widget renders through StatusPresentation");
    }

    private static void testSensorResetAndFeedbackWiring() throws Exception {
        File root = repoRoot();
        String activity = readText(new File(root, MAIN_ACTIVITY));
        String reset = extractMethod(activity,
                "private void resetSensorSelection", "private void addStepper");
        checkTrue(reset.contains("updateSensors(sensors)"),
                "sensor reset rebuilds the visible rows immediately");
        checkTrue(reset.contains("zoneSignature = \"reset\""),
                "sensor reset invalidates the stale signature");

        String system = extractMethod(activity,
                "private void updateSystem", "private String formatTimestamp");
        checkTrue(system.contains("StatusPresentation.systemFeedback"),
                "system feedback wording comes from the pure policy");
        checkTrue(system.contains("callbackRegistrationAttempted"),
                "not-supported wording is gated by the attempt flag");
        checkFalse(system.contains("else if (!status.callbackRegistered)"),
                "not-supported is not inferred from a missing callback alone");

        String msIpc = readText(new File(root, MSIPC));
        checkTrue(msIpc.contains("callbackRegistrationAttempted = true"),
                "MsIpc records a real registration attempt");
        checkTrue(msIpc.contains("isCallbackRegistrationAttempted()"),
                "MsIpc exposes the attempt flag");
        String service = readText(new File(root, FAN_SERVICE));
        checkTrue(service.contains("ipc.isCallbackRegistrationAttempted()"),
                "FanService publishes the attempt flag");
    }

    private static String extractMethod(String source, String startSignature,
                                        String endSignature) {
        int start = source.indexOf(startSignature);
        checkTrue(start >= 0, "source signature found: " + startSignature);
        int end = source.indexOf(endSignature, start + startSignature.length());
        checkTrue(end > start, "next source signature found: " + endSignature);
        return source.substring(start, end);
    }

    private static void testF3Manifest() throws Exception {
        File manifestFile = new File(repoRoot(), "app/AndroidManifest.xml");
        Document document = parseXml(manifestFile);
        Element application = (Element) document
                .getElementsByTagName("application").item(0);
        checkEquals("@style/Theme.AluroFan",
                application.getAttributeNS(ANDROID_NAMESPACE, "theme"),
                "application uses the Aluro theme");

        NodeList permissionNodes = document.getElementsByTagName("uses-permission");
        checkEquals(2, permissionNodes.getLength(),
                "F3 keeps exactly two permissions");
        for (int i = 0; i < permissionNodes.getLength(); i++) {
            String name = ((Element) permissionNodes.item(i))
                    .getAttributeNS(ANDROID_NAMESPACE, "name");
            checkFalse("android.permission.INTERNET".equals(name),
                    "no INTERNET permission");
            checkFalse("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
                            .equals(name),
                    "no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission");
        }

        NodeList activities = document.getElementsByTagName("activity");
        Element main = null;
        for (int i = 0; i < activities.getLength(); i++) {
            Element candidate = (Element) activities.item(i);
            if (".MainActivity".equals(candidate.getAttributeNS(
                    ANDROID_NAMESPACE, "name"))) {
                main = candidate;
            }
        }
        checkTrue(main != null, "MainActivity is declared");
        checkEquals("true", main.getAttributeNS(ANDROID_NAMESPACE, "exported"),
                "MainActivity is exported for the launcher");
        String configChanges = main.getAttributeNS(ANDROID_NAMESPACE,
                "configChanges");
        checkTrue(configChanges.contains("orientation")
                        && configChanges.contains("screenSize")
                        && configChanges.contains("fontScale"),
                "MainActivity handles orientation/size/font changes itself");
        boolean launcher = false;
        NodeList mainActions = main.getElementsByTagName("action");
        for (int i = 0; i < mainActions.getLength(); i++) {
            if ("android.intent.action.MAIN".equals(((Element) mainActions.item(i))
                    .getAttributeNS(ANDROID_NAMESPACE, "name"))) {
                launcher = true;
            }
        }
        boolean launcherCategory = false;
        NodeList categories = main.getElementsByTagName("category");
        for (int i = 0; i < categories.getLength(); i++) {
            if ("android.intent.category.LAUNCHER".equals(
                    ((Element) categories.item(i))
                            .getAttributeNS(ANDROID_NAMESPACE, "name"))) {
                launcherCategory = true;
            }
        }
        checkTrue(launcher && launcherCategory,
                "MainActivity is the launcher entry point");

        NodeList receivers = document.getElementsByTagName("receiver");
        Element widget = null;
        for (int i = 0; i < receivers.getLength(); i++) {
            Element candidate = (Element) receivers.item(i);
            if (".FanWidgetProvider".equals(candidate.getAttributeNS(
                    ANDROID_NAMESPACE, "name"))) {
                widget = candidate;
            }
        }
        checkTrue(widget != null, "widget receiver is declared");
        checkEquals("true", widget.getAttributeNS(ANDROID_NAMESPACE, "exported"),
                "widget receiver is exported");
        boolean appWidgetAction = false;
        NodeList widgetActions = widget.getElementsByTagName("action");
        for (int i = 0; i < widgetActions.getLength(); i++) {
            if ("android.appwidget.action.APPWIDGET_UPDATE".equals(
                    ((Element) widgetActions.item(i))
                            .getAttributeNS(ANDROID_NAMESPACE, "name"))) {
                appWidgetAction = true;
            }
        }
        checkTrue(appWidgetAction, "widget receiver handles APPWIDGET_UPDATE");
        NodeList meta = widget.getElementsByTagName("meta-data");
        checkEquals(1, meta.getLength(), "widget receiver has one meta-data");
        checkEquals("android.appwidget.provider",
                ((Element) meta.item(0)).getAttributeNS(ANDROID_NAMESPACE, "name"),
                "widget provider meta-data name");
        checkEquals("@xml/fan_widget_info",
                ((Element) meta.item(0)).getAttributeNS(ANDROID_NAMESPACE,
                        "resource"),
                "widget provider meta-data resource");

        Element widgetAction = null;
        for (int i = 0; i < receivers.getLength(); i++) {
            Element candidate = (Element) receivers.item(i);
            if (".WidgetActionReceiver".equals(candidate.getAttributeNS(
                    ANDROID_NAMESPACE, "name"))) {
                widgetAction = candidate;
            }
        }
        checkTrue(widgetAction != null, "widget action receiver is declared");
        checkEquals("false",
                widgetAction.getAttributeNS(ANDROID_NAMESPACE, "exported"),
                "widget action receiver is not exported");
        checkEquals(0,
                widgetAction.getElementsByTagName("intent-filter").getLength(),
                "widget action receiver has no intent filter");

        checkFalse(document.getDocumentElement().hasAttributeNS(
                        ANDROID_NAMESPACE, "sharedUserId"),
                "no sharedUserId");
    }

    // ------------------------------------------------------------------
    // Small XML / text helpers
    // ------------------------------------------------------------------

    private static final Pattern CYRILLIC =
            Pattern.compile("[\\u0400-\\u04FF]");
    private static final Pattern TWO_WORDS =
            Pattern.compile("[A-Za-z]{2,}\\s+[A-Za-z]{2,}");
    private static final Pattern LOG_CALL =
            Pattern.compile("Log\\.[a-zA-Z]+\\([^;]*\\);");

    private static String stripComments(String source) {
        String withoutBlocks = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        return withoutBlocks.replaceAll("(?m)//.*$", " ");
    }

    private static java.util.List<String> stringLiterals(String source) {
        java.util.List<String> values = new java.util.ArrayList<String>();
        Matcher matcher = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"")
                .matcher(source);
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }

    private static boolean containsCyrillic(String value) {
        return value != null && CYRILLIC.matcher(value).find();
    }

    private static Map<String, String> readStrings(File file) throws Exception {
        checkTrue(file.isFile(), "strings file exists: " + file.getPath());
        Document document = parseXml(file);
        NodeList stringNodes = document.getElementsByTagName("string");
        Map<String, String> values = new LinkedHashMap<String, String>();
        for (int i = 0; i < stringNodes.getLength(); i++) {
            Node node = stringNodes.item(i);
            if (!(node instanceof Element)) {
                continue;
            }
            Element element = (Element) node;
            String name = element.getAttribute("name");
            checkFalse(name.isEmpty(), "string has a name in " + file.getName());
            values.put(name, element.getTextContent().trim());
        }
        checkTrue(values.size() > 0, "strings file is not empty");
        return values;
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file);
    }

    private static Element findViewById(Document document, String id) {
        NodeList nodes = document.getElementsByTagName("*");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            String value = element.getAttributeNS(ANDROID_NAMESPACE, "id");
            if (("@+id/" + id).equals(value) || ("@id/" + id).equals(value)) {
                return element;
            }
        }
        return null;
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
        checkEquals(Integer.valueOf(expected), Integer.valueOf(actual), what);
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
        if (Math.abs(expected - actual) > EPSILON) {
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

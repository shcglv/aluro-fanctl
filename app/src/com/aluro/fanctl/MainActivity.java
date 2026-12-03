package com.aluro.fanctl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Layout;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single adaptive activity with four sections: Overview, Sensors, Settings and
 * System.
 *
 * <p>The activity builds its whole view tree in code (no layout XML for the
 * shell), asks {@link LayoutProfile} for the navigation position, column count
 * and content cap, and rebuilds itself on {@link #onConfigurationChanged}
 * without being recreated by the system. Every section is a
 * {@link ScrollView} with {@code setClipToPadding(false)}; all cards are
 * {@code WRAP_CONTENT}; every interactive control is at least
 * {@value LayoutProfile#MIN_TOUCH_TARGET_DP} dp; every text size is expressed
 * in {@code sp} through {@link TypedValue#COMPLEX_UNIT_SP}.</p>
 *
 * <p>The activity reads the service snapshot through
 * {@link FanService#getLastStatus()} and {@link FanService#getSessionStats()}.
 * It only talks to the service through intent actions/broadcasts; all file I/O
 * (the local thermal scan that feeds the sensor inspector) runs on a dedicated
 * executor and never on the main thread.</p>
 */
@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {

    private static final String TAG = "AluroFanUi";

    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_SENSORS = 1;
    private static final int TAB_SETTINGS = 2;
    private static final int TAB_SYSTEM = 3;
    private static final int TAB_COUNT = 4;

    private static final long REFRESH_INTERVAL_MS = 1000L;
    private static final long SCAN_INTERVAL_MS = 3000L;

    private static final FanControllerEngine.Preset[] PRESET_ORDER = {
            FanControllerEngine.Preset.QUIET,
            FanControllerEngine.Preset.STANDARD,
            FanControllerEngine.Preset.SUMMER,
            FanControllerEngine.Preset.CUSTOM
    };

    private static final int[] PRESET_LABELS = {
            R.string.preset_quiet,
            R.string.preset_standard,
            R.string.preset_summer,
            R.string.preset_custom
    };

    private static final int[] TAB_LABELS = {
            R.string.tab_overview,
            R.string.tab_sensors,
            R.string.tab_settings,
            R.string.tab_system
    };

    /** The three AMP/REM points, shared by the modal warning and the memo. */
    private static final int[] REM_WARNING_POINTS = {
            R.string.rem_warning_point_1,
            R.string.rem_warning_point_2,
            R.string.rem_warning_point_3
    };

    private Prefs prefs;
    private LayoutProfile profile;
    private Handler mainHandler;
    private Typeface regularTypeface;
    private Typeface semiboldTypeface;
    private Typeface boldTypeface;

    private ExecutorService scanner;
    private volatile boolean scanning;
    private volatile boolean resumed;
    private volatile TempReader.ScanResult localScan;

    private FrameLayout screenHost;
    private LinearLayout shellView;
    private final TextView[] navigationItems = new TextView[TAB_COUNT];
    private final Screen[] screens = new Screen[TAB_COUNT];
    private int currentTab = TAB_OVERVIEW;
    private boolean updatingControls;

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            if (!resumed) {
                return;
            }
            refreshCurrentScreen();
            mainHandler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    private final Runnable scanRunnable = new Runnable() {
        @Override
        public void run() {
            if (!resumed) {
                return;
            }
            requestScan();
            mainHandler.postDelayed(this, SCAN_INTERVAL_MS);
        }
    };

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        mainHandler = new Handler(Looper.getMainLooper());
        regularTypeface = loadTypeface(R.font.inter_regular);
        semiboldTypeface = loadTypeface(R.font.inter_semibold);
        boldTypeface = loadTypeface(R.font.inter_bold);
        scanner = Executors.newSingleThreadExecutor();
        profile = resolveProfile(getResources().getConfiguration());
        configureWindow();
        rebuildUi();
        showRemWarningIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (prefs.enabled() && !FanService.isRunning()) {
            sendServiceAction(FanService.ACTION_START, true);
        }
        refreshAllScreens();
        mainHandler.removeCallbacks(refreshRunnable);
        mainHandler.post(refreshRunnable);
        mainHandler.removeCallbacks(scanRunnable);
        mainHandler.post(scanRunnable);
    }

    @Override
    protected void onPause() {
        resumed = false;
        mainHandler.removeCallbacks(refreshRunnable);
        mainHandler.removeCallbacks(scanRunnable);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(refreshRunnable);
        mainHandler.removeCallbacks(scanRunnable);
        if (scanner != null) {
            scanner.shutdownNow();
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        profile = resolveProfile(newConfig);
        rebuildUi();
        refreshAllScreens();
        requestScan();
    }

    private LayoutProfile resolveProfile(Configuration configuration) {
        int widthDp = configuration == null ? 0 : configuration.screenWidthDp;
        int heightDp = configuration == null ? 0 : configuration.screenHeightDp;
        float fontScale = configuration == null ? 1f : configuration.fontScale;
        if (widthDp <= 0 || heightDp <= 0) {
            android.util.DisplayMetrics metrics = getResources()
                    .getDisplayMetrics();
            widthDp = LayoutProfile.pxToDp(metrics.widthPixels, metrics.density);
            heightDp = LayoutProfile.pxToDp(metrics.heightPixels, metrics.density);
        }
        if (widthDp <= 0) {
            widthDp = LayoutProfile.COMPACT_WIDTH_DP;
        }
        if (heightDp <= 0) {
            heightDp = 360;
        }
        if (fontScale <= 0f || Float.isNaN(fontScale)) {
            fontScale = 1f;
        }
        return LayoutProfile.create(widthDp, heightDp, fontScale);
    }

    private void configureWindow() {
        Window window = getWindow();
        window.setStatusBarColor(color(R.color.background));
        window.setNavigationBarColor(color(R.color.background));
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        window.getDecorView().setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsets onApplyWindowInsets(View view,
                                                            WindowInsets insets) {
                        if (shellView != null) {
                            shellView.setPadding(
                                    insets.getSystemWindowInsetLeft(),
                                    insets.getSystemWindowInsetTop(),
                                    insets.getSystemWindowInsetRight(),
                                    insets.getSystemWindowInsetBottom());
                        }
                        return insets.consumeSystemWindowInsets();
                    }
                });
    }

    // ------------------------------------------------------------------
    // AMP / REM first-run warning
    // ------------------------------------------------------------------

    /**
     * Modal, first-run safety gate for the shared {@code AMP / REM} line.
     *
     * <p>It is shown once, on top of the freshly built screen, and cannot be
     * dismissed by tapping outside or with the system Back button. The positive
     * button stays disabled until the checkbox is ticked, so nobody can reach
     * the fan controls by reflex-tapping through a dialog. The same warning
     * stays readable later as the memo card in the System section.</p>
     */
    private void showRemWarningIfNeeded() {
        if (prefs == null || prefs.remWarningAccepted()) {
            return;
        }

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(12), dp(20), dp(4));

        TextView heading = newTextView(R.string.rem_warning_title, 18f,
                R.color.text_primary, true);
        body.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int index = 0; index < REM_WARNING_POINTS.length; index++) {
            TextView point = newTextView(REM_WARNING_POINTS[index], 14f,
                    R.color.text_secondary, false);
            LinearLayout.LayoutParams pointParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            pointParams.topMargin = dp(10);
            body.addView(point, pointParams);
        }

        final CheckBox acknowledge = new CheckBox(this);
        acknowledge.setText(R.string.rem_warning_checkbox);
        setTextSizeSp(acknowledge, 14f);
        acknowledge.setTextColor(color(R.color.text_primary));
        acknowledge.setTypeface(regularTypeface);
        acknowledge.setPadding(dp(4), dp(8), dp(4), dp(8));
        applyTouchTarget(acknowledge);
        LinearLayout.LayoutParams acknowledgeParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        acknowledgeParams.topMargin = dp(12);
        body.addView(acknowledge, acknowledgeParams);

        // The 1024x534 landscape window is short; the body scrolls so the
        // buttons and the checkbox always stay reachable.
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setCancelable(false)
                .setView(scroll)
                .setPositiveButton(R.string.rem_warning_continue,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface instance,
                                                int which) {
                                // The only path that stores the consent.
                                prefs.setRemWarningAccepted(true);
                                sendSettingsBroadcast();
                                refreshAllScreens();
                            }
                        })
                .setNegativeButton(R.string.rem_warning_exit,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface instance,
                                                int which) {
                                // No consent is written. The v1.0.0 upgrade
                                // path can already have started the service
                                // (AUTO stayed enabled), so stop it directly.
                                // Do not send the STOP action: it writes
                                // enabled=false and would silently change the
                                // owner's AUTO setting.
                                stopService(new Intent(MainActivity.this,
                                        FanService.class));
                                finishAffinity();
                            }
                        })
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface instance, int keyCode,
                                 KeyEvent event) {
                // Swallow Back so the dialog cannot be skipped.
                return keyCode == KeyEvent.KEYCODE_BACK;
            }
        });
        dialog.show();
        final Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        positive.setEnabled(false);
        positive.setAlpha(0.5f);
        acknowledge.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView,
                                                 boolean isChecked) {
                        positive.setEnabled(isChecked);
                        positive.setAlpha(isChecked ? 1f : 0.5f);
                    }
                });
    }

    // ------------------------------------------------------------------
    // Shell construction
    // ------------------------------------------------------------------

    private void rebuildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(color(R.color.background));

        final LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(profile.isLeftNavigation()
                ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        shell.setBackgroundColor(color(R.color.background));
        shellView = shell;

        screenHost = new FrameLayout(this);
        screenHost.setBackgroundColor(color(R.color.background));
        for (int tab = 0; tab < TAB_COUNT; tab++) {
            Screen screen = new Screen(tab);
            screens[tab] = screen;
            buildScreen(screen);
            screenHost.addView(screen.scroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        if (profile.isLeftNavigation()) {
            shell.addView(buildSideNavigation(), new LinearLayout.LayoutParams(
                    dp(profile.navWidthDp()),
                    ViewGroup.LayoutParams.MATCH_PARENT));
            shell.addView(screenHost, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            shell.addView(screenHost, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            shell.addView(buildBottomNavigation(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        getWindow().getDecorView().requestApplyInsets();
        selectTab(currentTab);
    }

    private LinearLayout buildSideNavigation() {
        LinearLayout navigation = new LinearLayout(this);
        navigation.setOrientation(LinearLayout.VERTICAL);
        navigation.setBackgroundColor(color(R.color.surface));
        navigation.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        navigation.setPadding(0, dp(8), 0, dp(8));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dp(24), dp(24));
        iconParams.bottomMargin = dp(6);
        navigation.addView(icon, iconParams);

        // The compact FYT landscape (356 dp tall) is too short for the word
        // mark and two-line tab labels at font scale 1.5. Show the word mark
        // only where there is real vertical room.
        if (profile.heightDp() >= 480f) {
            TextView appName = newTextView(R.string.app_name, 12f,
                    R.color.text_secondary, false);
            appName.setGravity(Gravity.CENTER);
            appName.setMaxLines(2);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            nameParams.bottomMargin = dp(10);
            navigation.addView(appName, nameParams);
        }

        for (int tab = 0; tab < TAB_COUNT; tab++) {
            TextView item = buildNavItem(tab, true);
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            itemParams.setMargins(dp(1), dp(2), dp(1), dp(2));
            navigation.addView(item, itemParams);
            navigationItems[tab] = item;
        }

        View spacer = new View(this);
        navigation.addView(spacer, new LinearLayout.LayoutParams(
                1, 0, 1f));
        return navigation;
    }

    private LinearLayout buildBottomNavigation() {
        LinearLayout navigation = new LinearLayout(this);
        navigation.setOrientation(LinearLayout.HORIZONTAL);
        navigation.setBackgroundColor(color(R.color.surface));
        navigation.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int tab = 0; tab < TAB_COUNT; tab++) {
            TextView item = buildNavItem(tab, false);
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            itemParams.setMargins(dp(1), 0, dp(1), 0);
            navigation.addView(item, itemParams);
            navigationItems[tab] = item;
        }
        return navigation;
    }

    private TextView buildNavItem(final int tab, boolean singleLine) {
        TextView item = newTextView(TAB_LABELS[tab], singleLine ? 11f : 12f,
                R.color.text_secondary, false);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(singleLine ? 2 : 4), dp(8),
                dp(singleLine ? 2 : 4), dp(8));
        // The 84 dp rail is too narrow for the Russian "Settings" label
        // ("Nastroyki") at 12 sp and font scale 1.25: Android breaks the word
        // mid-syllable or ellipsizes it. The rail uses an 11 sp label and
        // stays on one line; the bottom navigation keeps 12 sp and may use
        // two lines.
        item.setSingleLine(singleLine);
        item.setMaxLines(singleLine ? 1 : 2);
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_FULL);
        item.setBackgroundResource(R.drawable.bg_nav_item);
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(getString(TAB_LABELS[tab]));
        applyTouchTarget(item);
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                selectTab(tab);
            }
        });
        return item;
    }

    private void selectTab(int tab) {
        if (tab < 0 || tab >= TAB_COUNT) {
            return;
        }
        currentTab = tab;
        for (int i = 0; i < TAB_COUNT; i++) {
            Screen screen = screens[i];
            if (screen != null) {
                screen.scroll.setVisibility(i == tab ? View.VISIBLE : View.GONE);
            }
            TextView item = navigationItems[i];
            if (item != null) {
                boolean selected = i == tab;
                item.setSelected(selected);
                item.setTextColor(color(selected
                        ? R.color.accent : R.color.text_secondary));
                item.setTypeface(selected ? semiboldTypeface : regularTypeface);
            }
        }
        if (tab == TAB_SENSORS) {
            requestScan();
        }
        refreshCurrentScreen();
    }

    private void refreshAllScreens() {
        if (screens[TAB_OVERVIEW] != null) {
            updateOverview(screens[TAB_OVERVIEW], FanService.getLastStatus());
        }
        if (screens[TAB_SENSORS] != null) {
            updateSensors(screens[TAB_SENSORS]);
        }
        if (screens[TAB_SETTINGS] != null) {
            refreshSettingsValues();
        }
        if (screens[TAB_SYSTEM] != null) {
            updateSystem(screens[TAB_SYSTEM], FanService.getLastStatus());
        }
    }

    private void refreshCurrentScreen() {
        FanService.Status status = FanService.getLastStatus();
        switch (currentTab) {
            case TAB_SENSORS:
                updateSensors(screens[TAB_SENSORS]);
                break;
            case TAB_SETTINGS:
                refreshSettingsValues();
                break;
            case TAB_SYSTEM:
                updateSystem(screens[TAB_SYSTEM], status);
                break;
            case TAB_OVERVIEW:
            default:
                updateOverview(screens[TAB_OVERVIEW], status);
                break;
        }
    }

    // ------------------------------------------------------------------
    // Screen content
    // ------------------------------------------------------------------

    private void buildScreen(Screen screen) {
        screen.content.removeAllViews();
        screen.values.clear();
        screen.switches.clear();
        switch (screen.tab) {
            case TAB_SENSORS:
                buildSensorsScreen(screen);
                break;
            case TAB_SETTINGS:
                buildSettingsScreen(screen);
                break;
            case TAB_SYSTEM:
                buildSystemScreen(screen);
                break;
            case TAB_OVERVIEW:
            default:
                buildOverviewScreen(screen);
                break;
        }
    }

    private void buildOverviewScreen(Screen screen) {
        addScreenTitle(screen.content, R.string.tab_overview);
        List<Block> blocks = new ArrayList<Block>(4);
        blocks.add(new Block(buildStatusCard(screen), 3f));
        blocks.add(new Block(buildGraphCard(screen), 4f));
        blocks.add(new Block(buildManualCard(screen), 2f));
        blocks.add(new Block(buildPresetsCard(screen), 2f));
        addBlocks(screen.content, blocks);
    }

    private LinearLayout buildStatusCard(final Screen screen) {
        LinearLayout card = card();

        screen.tempView = newTextView(R.string.value_unknown, 48f,
                R.color.text_primary, true);
        screen.tempView.setTypeface(boldTypeface);
        screen.tempView.setTextAppearance(R.style.TextAppearance_AluroFan_Metric);
        setTextSizeSp(screen.tempView, 48f);
        screen.tempView.setContentDescription(getString(
                R.string.desc_temperature, getString(R.string.value_unknown)));
        card.addView(screen.tempView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);
        metricsRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView caption = newTextView(R.string.overview_temp_caption, 12f,
                R.color.text_secondary, false);
        metricsRow.addView(caption, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        screen.badgeView = new TextView(this);
        screen.badgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        screen.badgeView.setTypeface(semiboldTypeface);
        screen.badgeView.setPadding(dp(10), dp(5), dp(10), dp(5));
        screen.badgeView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.leftMargin = dp(8);
        metricsRow.addView(screen.badgeView, badgeParams);
        card.addView(metricsRow);

        screen.thresholdsView = newTextView("", 12f,
                R.color.text_secondary, false);
        addWithMargins(card, screen.thresholdsView, 10, 0, true);

        screen.linkView = new TextView(this);
        screen.linkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        screen.linkView.setTypeface(regularTypeface);
        screen.linkView.setPadding(dp(10), dp(6), dp(10), dp(6));
        addWithMargins(card, screen.linkView, 10, 0, false);

        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(0, dp(12), 0, 0);

        LinearLayout autoColumn = new LinearLayout(this);
        autoColumn.setOrientation(LinearLayout.VERTICAL);
        TextView autoLabel = newTextView(R.string.overview_auto, 14f,
                R.color.text_primary, true);
        autoColumn.addView(autoLabel);
        TextView autoCaption = newTextView(R.string.overview_auto_caption, 12f,
                R.color.text_muted, false);
        autoColumn.addView(autoCaption);
        autoRow.addView(autoColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        screen.autoSwitch = new Switch(this);
        screen.autoSwitch.setChecked(prefs.enabled());
        screen.autoSwitch.setContentDescription(getString(
                R.string.overview_auto_caption));
        applyTouchTarget(screen.autoSwitch);
        screen.autoSwitch.setPadding(dp(8), 0, dp(8), 0);
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        switchParams.leftMargin = dp(8);
        autoRow.addView(screen.autoSwitch, switchParams);
        screen.autoSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton button,
                                                 boolean checked) {
                        if (updatingControls) {
                            return;
                        }
                        onAutoToggled(checked);
                    }
                });
        card.addView(autoRow);
        return card;
    }

    private LinearLayout buildGraphCard(Screen screen) {
        LinearLayout card = card();
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        screen.graph = new GraphView(this);
        card.addView(screen.graph, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private LinearLayout buildManualCard(Screen screen) {
        LinearLayout card = card();
        addCardTitle(card, R.string.overview_manual_title);
        screen.manualCountdown = newTextView(R.string.overview_manual_idle, 12f,
                R.color.text_secondary, false);
        card.addView(screen.manualCountdown);

        int minutes = Math.max(1, Math.round(prefs.manualDurationSec() / 60f));
        Button on = newButton(getString(R.string.overview_manual_on, minutes),
                false);
        on.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                sendServiceAction(FanService.ACTION_MANUAL_ON, true);
            }
        });
        Button off = newButton(getString(R.string.overview_manual_off, minutes),
                false);
        off.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                sendServiceAction(FanService.ACTION_MANUAL_OFF, true);
            }
        });
        addButtonRow(card, on, off);

        screen.manualReset = newButton(R.string.overview_manual_reset, false);
        screen.manualReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                sendServiceAction(FanService.ACTION_RESET_MANUAL, false);
            }
        });
        addWithMargins(card, screen.manualReset, 8, 0, true);
        return card;
    }

    private LinearLayout buildPresetsCard(final Screen screen) {
        LinearLayout card = card();
        addCardTitle(card, R.string.presets_title);
        LinearLayout firstRow = new LinearLayout(this);
        firstRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout secondRow = new LinearLayout(this);
        secondRow.setOrientation(LinearLayout.HORIZONTAL);

        for (int index = 0; index < PRESET_ORDER.length; index++) {
            final FanControllerEngine.Preset preset = PRESET_ORDER[index];
            Button button = newButton(PRESET_LABELS[index], false);
            button.setTag(preset);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    applyPreset(preset);
                }
            });
            screen.presetButtons[index] = button;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index % 2 == 1) {
                params.leftMargin = dp(8);
            }
            (index < 2 ? firstRow : secondRow).addView(button, params);
        }
        card.addView(firstRow);
        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        secondParams.topMargin = dp(8);
        card.addView(secondRow, secondParams);
        applyPresetStyles(screen);
        return card;
    }

    private void buildSensorsScreen(Screen screen) {
        addScreenTitle(screen.content, R.string.tab_sensors);

        LinearLayout infoCard = card();
        TextView hint = newTextView(R.string.sensors_hint, 12f,
                R.color.text_secondary, false);
        infoCard.addView(hint);
        screen.sensorsSummary = newTextView(R.string.sensors_empty, 12f,
                R.color.text_muted, false);
        addWithMargins(infoCard, screen.sensorsSummary, 6, 0, true);

        LinearLayout listCard = card();
        screen.sensorList = new LinearLayout(this);
        screen.sensorList.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(screen.sensorList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        screen.sensorsEmpty = newTextView(R.string.sensors_empty, 12f,
                R.color.text_muted, false);
        listCard.addView(screen.sensorsEmpty);

        Button reset = newButton(R.string.sensors_reset, false);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                resetSensorSelection();
            }
        });

        List<Block> blocks = new ArrayList<Block>(3);
        blocks.add(new Block(infoCard, 1f));
        blocks.add(new Block(listCard, 5f));
        blocks.add(new Block(reset, 1f));
        addBlocks(screen.content, blocks, 2);
        updateSensors(screen);
    }

    private void buildSettingsScreen(Screen screen) {
        addScreenTitle(screen.content, R.string.tab_settings);

        LinearLayout thresholds = card();
        addCardTitle(thresholds, R.string.settings_thresholds);
        addStepper(screen, thresholds, R.string.settings_on,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.onTemp();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setOnTemp(value);
                    }
                }, 1, Prefs.MIN_ON_TEMP, Prefs.MAX_ON_TEMP,
                R.string.settings_degrees);
        addStepper(screen, thresholds, R.string.settings_off,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.offTemp();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setOffTemp(value);
                    }
                }, 1, Prefs.MIN_OFF_TEMP, Prefs.MAX_OFF_TEMP,
                R.string.settings_degrees);
        addStepper(screen, thresholds, R.string.settings_emergency,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.configuredEmergencyTemp();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setEmergencyTemp(value);
                    }
                }, 1, Prefs.MIN_EMERGENCY, Prefs.MAX_EMERGENCY,
                R.string.settings_degrees);
        TextView thresholdHint = newTextView(R.string.settings_custom_hint, 12f,
                R.color.text_muted, false);
        addWithMargins(thresholds, thresholdHint, 6, 0, true);

        LinearLayout timings = card();
        addCardTitle(timings, R.string.settings_timings);
        addStepper(screen, timings, R.string.settings_interval,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.interval();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setInterval(value);
                    }
                }, 1, Prefs.MIN_INTERVAL, Prefs.MAX_INTERVAL,
                R.string.settings_seconds);
        addStepper(screen, timings, R.string.settings_min_on,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.minOn();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setMinOn(value);
                    }
                }, 5, Prefs.MIN_MIN_ON, Prefs.MAX_MIN_ON,
                R.string.settings_seconds);
        addStepper(screen, timings, R.string.settings_min_off,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.minOff();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setMinOff(value);
                    }
                }, 5, Prefs.MIN_MIN_OFF, Prefs.MAX_MIN_OFF,
                R.string.settings_seconds);
        addStepper(screen, timings, R.string.settings_start_delay,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.startDelay();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setStartDelay(value);
                    }
                }, 5, Prefs.MIN_START_DELAY, Prefs.MAX_START_DELAY,
                R.string.settings_seconds);
        TextView timingHint = newTextView(R.string.settings_custom_hint, 12f,
                R.color.text_muted, false);
        addWithMargins(timings, timingHint, 6, 0, true);

        LinearLayout behaviour = card();
        addCardTitle(behaviour, R.string.settings_behavior);
        addSwitchRow(screen, behaviour, R.string.settings_turn_off_stop,
                new BoolGetter() {
                    @Override
                    public boolean get() {
                        return prefs.turnOffOnStop();
                    }
                },
                new BoolSetter() {
                    @Override
                    public void set(boolean value) {
                        prefs.setTurnOffOnStop(value);
                    }
                });
        addSwitchRow(screen, behaviour, R.string.settings_turn_off_acc,
                new BoolGetter() {
                    @Override
                    public boolean get() {
                        return prefs.turnOffOnAccOff();
                    }
                },
                new BoolSetter() {
                    @Override
                    public void set(boolean value) {
                        prefs.setTurnOffOnAccOff(value);
                    }
                });
        addSwitchRow(screen, behaviour, R.string.settings_reassert,
                new BoolGetter() {
                    @Override
                    public boolean get() {
                        return prefs.reassertEnabled();
                    }
                },
                new BoolSetter() {
                    @Override
                    public void set(boolean value) {
                        prefs.setReassertEnabled(value);
                    }
                });
        addSwitchRow(screen, behaviour, R.string.settings_notifications,
                new BoolGetter() {
                    @Override
                    public boolean get() {
                        return prefs.notificationsEnabled();
                    }
                },
                new BoolSetter() {
                    @Override
                    public void set(boolean value) {
                        prefs.setNotificationsEnabled(value);
                    }
                });

        LinearLayout system = card();
        addCardTitle(system, R.string.settings_system);
        Button battery = newButton(R.string.settings_battery, false);
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openBatterySettings();
            }
        });
        addWithMargins(system, battery, 0, 8, true);
        Button details = newButton(R.string.settings_app_details, false);
        details.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openAppDetails();
            }
        });
        addWithMargins(system, details, 0, 8, true);
        Button reset = newButton(R.string.settings_reset, true);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                resetSettings();
            }
        });
        addWithMargins(system, reset, 0, 0, true);

        List<Block> blocks = new ArrayList<Block>(4);
        blocks.add(new Block(thresholds, 3f));
        blocks.add(new Block(timings, 3f));
        blocks.add(new Block(behaviour, 2f));
        blocks.add(new Block(system, 1f));
        addBlocks(screen.content, blocks);
        refreshSettingsValues();
    }

    private void buildSystemScreen(Screen screen) {
        addScreenTitle(screen.content, R.string.tab_system);

        LinearLayout link = card();
        addCardTitle(link, R.string.system_link);
        TextView packageName = newTextView(MsIpc.MS_PACKAGE, 12f,
                R.color.text_muted, false);
        link.addView(packageName);
        screen.systemLinkValue = newTextView(R.string.system_link_disconnected,
                14f, R.color.text_primary, true);
        addWithMargins(link, screen.systemLinkValue, 6, 0, true);

        LinearLayout feedback = card();
        addCardTitle(feedback, R.string.system_feedback);
        screen.systemFeedbackValue = newTextView(
                R.string.system_feedback_unknown, 14f,
                R.color.text_primary, true);
        feedback.addView(screen.systemFeedbackValue);

        LinearLayout acc = card();
        addCardTitle(acc, R.string.system_acc_title);
        screen.systemAccOffValue = newTextView("", 12f,
                R.color.text_secondary, false);
        acc.addView(screen.systemAccOffValue);
        screen.systemAccOnValue = newTextView("", 12f,
                R.color.text_secondary, false);
        addWithMargins(acc, screen.systemAccOnValue, 4, 0, true);

        // Permanent copy of the first-run warning: the modal dialog appears
        // only once, but the amplifier-risk memo must stay readable.
        LinearLayout memo = card();
        addCardTitle(memo, R.string.rem_warning_memo_title);
        TextView memoText = newTextView(R.string.rem_warning_memo, 12f,
                R.color.text_secondary, false);
        memo.addView(memoText);

        LinearLayout diagnostics = card();
        addCardTitle(diagnostics, R.string.system_diagnostics);
        Button test = newButton(R.string.system_test_fan, false);
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                sendServiceAction(FanService.ACTION_TEST_5S, true);
            }
        });
        addWithMargins(diagnostics, test, 0, 10, true);
        addStepper(screen, diagnostics, R.string.system_module,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.moduleId();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setModuleId(value);
                    }
                }, 1, 0, Prefs.MAX_MODULE_ID, R.string.settings_number);
        addStepper(screen, diagnostics, R.string.system_cmd,
                new IntGetter() {
                    @Override
                    public int get() {
                        return prefs.cmdId();
                    }
                },
                new IntSetter() {
                    @Override
                    public void set(int value) {
                        prefs.setCmdId(value);
                    }
                }, 1, 0, Prefs.MAX_CMD_ID, R.string.settings_number);
        TextView moduleHint = newTextView(R.string.system_module_hint, 12f,
                R.color.text_muted, false);
        addWithMargins(diagnostics, moduleHint, 6, 0, true);
        TextView stockSwitchNote = newTextView(
                R.string.system_stock_switch_note, 12f,
                R.color.text_muted, false);
        addWithMargins(diagnostics, stockSwitchNote, 8, 0, true);

        LinearLayout about = card();
        addCardTitle(about, R.string.system_about);
        TextView version = newTextView(getString(R.string.about_version,
                BuildInfo.VERSION_NAME), 14f, R.color.text_primary, true);
        about.addView(version);
        TextView license = newTextView(R.string.about_license, 12f,
                R.color.text_secondary, false);
        addWithMargins(about, license, 4, 0, true);
        TextView github = newTextView(R.string.about_github, 14f,
                R.color.accent, false);
        github.setPaintFlags(github.getPaintFlags()
                | Paint.UNDERLINE_TEXT_FLAG);
        github.setClickable(true);
        github.setFocusable(true);
        applyTouchTarget(github);
        github.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openProjectPage();
            }
        });
        addWithMargins(about, github, 8, 0, true);
        TextView aboutAi = newTextView(R.string.about_ai, 12f,
                R.color.text_muted, false);
        addWithMargins(about, aboutAi, 8, 0, true);

        List<Block> blocks = new ArrayList<Block>(6);
        blocks.add(new Block(link, 2f));
        blocks.add(new Block(feedback, 2f));
        blocks.add(new Block(acc, 1f));
        blocks.add(new Block(memo, 2f));
        blocks.add(new Block(diagnostics, 4f));
        blocks.add(new Block(about, 2f));
        addBlocks(screen.content, blocks);
        updateSystem(screen, FanService.getLastStatus());
    }

    // ------------------------------------------------------------------
    // Overview updates
    // ------------------------------------------------------------------

    private void updateOverview(Screen screen, FanService.Status status) {
        if (screen == null || screen.tempView == null) {
            return;
        }
        float temperature = currentTemperature(status);
        if (Float.isNaN(temperature)) {
            screen.tempView.setText(R.string.value_unknown);
            screen.tempView.setTextColor(color(R.color.text_primary));
        } else {
            screen.tempView.setText(temperatureText(temperature, "%.0f"));
            screen.tempView.setTextColor(color(R.color.text_primary));
        }
        screen.tempView.setContentDescription(getString(
                R.string.desc_temperature,
                temperatureText(temperature, "%.0f")));

        StatusPresentation.State presentation = presentationOf(status,
                temperature);
        applyBadge(screen.badgeView,
                StatusUiMap.badgeLabelRes(presentation.badge),
                StatusUiMap.badgeColorRes(presentation.tone));

        boolean connected = presentation.connected;
        applyPill(screen.linkView, connected
                        ? R.string.overview_link_ok : R.string.overview_link_lost,
                connected ? R.color.success : R.color.danger);

        int onTemp = prefs.onTemp();
        int offTemp = prefs.offTemp();
        int emergencyTemp = prefs.emergencyTemp();
        screen.thresholdsView.setText(getString(R.string.overview_thresholds,
                onTemp, offTemp, emergencyTemp));

        boolean autoEnabled = prefs.enabled();
        if (screen.autoSwitch.isChecked() != autoEnabled) {
            updatingControls = true;
            screen.autoSwitch.setChecked(autoEnabled);
            updatingControls = false;
        }

        boolean manualActive = status != null && status.timestampMs > 0
                && status.manualMode != null
                && status.manualMode != FanControllerEngine.ManualMode.NONE
                && statusFresh(status);
        if (manualActive) {
            long elapsed = Math.max(0L,
                    System.currentTimeMillis() - status.timestampMs);
            long remaining = Math.max(0L, status.manualRemainingMs - elapsed);
            screen.manualCountdown.setText(getString(
                    R.string.overview_manual_left, formatRemaining(remaining)));
            screen.manualCountdown.setTextColor(color(R.color.accent));
        } else {
            screen.manualCountdown.setText(R.string.overview_manual_idle);
            screen.manualCountdown.setTextColor(color(R.color.text_secondary));
        }
        screen.manualReset.setEnabled(manualActive);
        screen.manualReset.setAlpha(manualActive ? 1f : 0.5f);

        if (screen.graph != null) {
            screen.graph.setData(FanService.getSessionStats().snapshot(),
                    prefs.interval(), onTemp, offTemp, emergencyTemp);
        }
        applyPresetStyles(screen);
    }

    private float currentTemperature(FanService.Status status) {
        if (status != null && !status.dataMissing
                && !Float.isNaN(status.tempC) && !Float.isInfinite(status.tempC)
                && statusFresh(status)) {
            return status.tempC;
        }
        TempReader.ScanResult scan = localScan;
        if (scan != null && scan.hasData()) {
            return scan.getWorkingTempC();
        }
        return Float.NaN;
    }

    private boolean statusFresh(FanService.Status status) {
        if (status == null || status.timestampMs <= 0L) {
            return false;
        }
        long maxAge = Math.max(15000L, prefs.interval() * 2000L);
        return System.currentTimeMillis() - status.timestampMs <= maxAge;
    }

    private StatusPresentation.State presentationOf(FanService.Status status,
                                                    float temperature) {
        boolean running = FanService.isRunning();
        boolean connected = status != null && status.connected && running;
        boolean emergency = status != null && status.emergency;
        boolean accPaused = status != null && status.accPaused;
        boolean dataAvailable = !Float.isNaN(temperature)
                && !Float.isInfinite(temperature);
        boolean desiredOn = status != null && status.desiredOn;
        boolean actualOn = status != null && status.actualOn;
        boolean actualKnown = status != null && status.actualKnown;
        return StatusPresentation.evaluate(connected, emergency, accPaused,
                dataAvailable, desiredOn, actualOn, actualKnown,
                feedbackOf(status));
    }

    private static StatusPresentation.Feedback feedbackOf(FanService.Status status) {
        if (status == null || status.feedbackStatus == null) {
            return StatusPresentation.Feedback.UNKNOWN;
        }
        switch (status.feedbackStatus) {
            case CONFIRMED_ON:
                return StatusPresentation.Feedback.CONFIRMED_ON;
            case CONFIRMED_OFF:
                return StatusPresentation.Feedback.CONFIRMED_OFF;
            case SENT_ON:
                return StatusPresentation.Feedback.SENT_ON;
            case SENT_OFF:
                return StatusPresentation.Feedback.SENT_OFF;
            case UNKNOWN:
            default:
                return StatusPresentation.Feedback.UNKNOWN;
        }
    }

    private void onAutoToggled(boolean enabled) {
        prefs.setEnabled(enabled);
        if (enabled) {
            sendServiceAction(FanService.ACTION_START, true);
        } else if (FanService.isRunning()) {
            sendServiceAction(FanService.ACTION_STOP, false);
        }
        FanWidgetProvider.refreshAll(this);
        refreshCurrentScreen();
    }

    private void applyPreset(FanControllerEngine.Preset preset) {
        if (preset == null) {
            return;
        }
        prefs.setPreset(preset);
        sendSettingsBroadcast();
        if (screens[TAB_OVERVIEW] != null) {
            applyPresetStyles(screens[TAB_OVERVIEW]);
            updateOverview(screens[TAB_OVERVIEW], FanService.getLastStatus());
        }
        refreshSettingsValues();
        FanWidgetProvider.refreshAll(this);
    }

    private void applyPresetStyles(Screen screen) {
        if (screen == null) {
            return;
        }
        FanControllerEngine.Preset current = prefs.preset();
        for (int index = 0; index < screen.presetButtons.length; index++) {
            Button button = screen.presetButtons[index];
            if (button == null) {
                continue;
            }
            boolean selected = PRESET_ORDER[index] == current;
            button.setBackgroundResource(selected
                    ? R.drawable.bg_button_selected : R.drawable.bg_button);
            button.setTextColor(color(selected
                    ? R.color.accent : R.color.text_primary));
            button.setSelected(selected);
        }
    }

    // ------------------------------------------------------------------
    // Sensors screen
    // ------------------------------------------------------------------

    private void updateSensors(Screen screen) {
        if (screen == null || screen.sensorList == null) {
            return;
        }
        TempReader.ScanResult scan = localScan;
        List<TempReader.Zone> zones = scan == null
                ? new ArrayList<TempReader.Zone>() : scan.getZones();
        String signature = zoneSignature(scan);
        if (!signature.equals(screen.zoneSignature)) {
            screen.zoneSignature = signature;
            rebuildSensorRows(screen, zones);
        }
        if (screen.sensorsSummary != null) {
            String working = scan == null || !scan.hasData()
                    ? getString(R.string.value_unknown)
                    : temperatureText(scan.getWorkingTempC(), "%.1f");
            screen.sensorsSummary.setText(getString(R.string.sensors_summary,
                    zones.size(), working));
        }
        if (screen.sensorsEmpty != null) {
            screen.sensorsEmpty.setVisibility(zones.isEmpty()
                    ? View.VISIBLE : View.GONE);
        }
        if (screen.sensorList == null) {
            return;
        }
        // Rows keep the Zone instance they were built with. Read the fresh
        // Zone objects from this scan instead of the row tags, otherwise the
        // temperatures freeze at the value they had when the list was built
        // while the summary above keeps updating.
        for (TempReader.Zone zone : zones) {
            updateSensorRow(screen, zone);
        }
    }

    private String zoneSignature(TempReader.ScanResult scan) {
        if (scan == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (TempReader.Zone zone : scan.getZones()) {
            builder.append(zone.getZoneName()).append(':')
                    .append(zone.getClassification()).append(':')
                    .append(zone.isSelected() ? '1' : '0')
                    .append(zone.isManuallyEnabled() ? '1' : '0')
                    .append(zone.isManuallyExcluded() ? '1' : '0')
                    .append(';');
        }
        return builder.toString();
    }

    private void rebuildSensorRows(Screen screen, List<TempReader.Zone> zones) {
        if (screen.sensorList == null) {
            return;
        }
        screen.sensorList.removeAllViews();
        screen.sensorTemperatures.clear();
        screen.sensorBadges.clear();
        for (TempReader.Zone zone : zones) {
            View row = buildSensorRow(screen, zone);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(6);
            screen.sensorList.addView(row, params);
        }
    }

    private View buildSensorRow(Screen screen, final TempReader.Zone zone) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackgroundResource(zone.isSelected()
                ? R.drawable.bg_zone_selected : R.drawable.bg_row);
        row.setTag(zone);
        boolean clickable = zone.getClassification()
                != TempReader.Classification.INVALID;
        row.setClickable(clickable);
        row.setFocusable(clickable);
        applyTouchTarget(row);
        if (clickable) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    toggleZone(zone);
                }
            });
        } else {
            row.setAlpha(0.6f);
        }

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView name = newTextView(zone.getType().isEmpty()
                ? zone.getZoneName() : zone.getType(), 14f,
                R.color.text_primary, false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(name);
        TextView zoneId = newTextView(zone.getZoneName(), 12f,
                R.color.text_muted, false);
        zoneId.setSingleLine(true);
        zoneId.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(zoneId);
        topRow.addView(names, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView temperature = newTextView(R.string.value_unknown, 20f,
                R.color.text_primary, true);
        temperature.setGravity(Gravity.END);
        LinearLayout.LayoutParams temperatureParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        temperatureParams.leftMargin = dp(8);
        topRow.addView(temperature, temperatureParams);
        row.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        badge.setTypeface(semiboldTypeface);
        badge.setPadding(dp(8), dp(4), dp(8), dp(4));
        badge.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.topMargin = dp(6);
        row.addView(badge, badgeParams);
        screen.sensorTemperatures.put(zone.getZoneName(), temperature);
        screen.sensorBadges.put(zone.getZoneName(), badge);
        updateSensorRow(screen, zone);
        return row;
    }

    private void updateSensorRow(Screen screen, TempReader.Zone zone) {
        TextView temperature = screen.sensorTemperatures.get(zone.getZoneName());
        TextView badge = screen.sensorBadges.get(zone.getZoneName());
        if (temperature != null) {
            boolean valid = !Float.isNaN(zone.getTempC());
            temperature.setText(valid
                    ? temperatureText(zone.getTempC(), "%.1f")
                    : getString(R.string.value_unknown));
            temperature.setTextColor(color(zone.isSelected()
                    ? R.color.text_primary : R.color.text_muted));
        }
        if (badge != null) {
            applyBadge(badge, sensorBadgeLabel(zone), sensorBadgeColor(zone));
        }
    }

    private int sensorBadgeLabel(TempReader.Zone zone) {
        if (zone.getClassification() == TempReader.Classification.INVALID) {
            return R.string.badge_invalid;
        }
        if (zone.isManuallyExcluded()) {
            return R.string.badge_excluded;
        }
        if (zone.isManuallyEnabled()) {
            return R.string.badge_manual;
        }
        switch (zone.getClassification()) {
            case PRIORITY:
                return R.string.badge_priority;
            case IGNORED_BATTERY:
                return R.string.badge_ignored_battery;
            case OTHER:
            default:
                return R.string.badge_other;
        }
    }

    private int sensorBadgeColor(TempReader.Zone zone) {
        if (zone.getClassification() == TempReader.Classification.INVALID
                || zone.isManuallyExcluded()) {
            return R.color.danger;
        }
        if (zone.isManuallyEnabled()) {
            return R.color.accent_secondary;
        }
        switch (zone.getClassification()) {
            case PRIORITY:
                return R.color.accent;
            case IGNORED_BATTERY:
                return R.color.warning;
            case OTHER:
            default:
                return R.color.text_secondary;
        }
    }

    private void toggleZone(TempReader.Zone zone) {
        if (zone == null
                || zone.getClassification() == TempReader.Classification.INVALID) {
            return;
        }
        String key = zone.getZoneName();
        Set<String> enabled = prefs.enabledZones();
        Set<String> excluded = prefs.excludedZones();
        if (zone.isSelected()) {
            enabled.remove(key);
            excluded.add(key);
        } else {
            excluded.remove(key);
            if (zone.getClassification()
                    == TempReader.Classification.IGNORED_BATTERY) {
                if (enabled.isEmpty() && localScan != null) {
                    for (TempReader.Zone candidate : localScan.getZones()) {
                        if (candidate.isSelected()) {
                            enabled.add(candidate.getZoneName());
                        }
                    }
                }
                enabled.add(key);
            } else if (!enabled.isEmpty()) {
                enabled.add(key);
            }
        }
        prefs.setExcludedZones(excluded);
        prefs.setEnabledZones(enabled);
        sendSettingsBroadcast();
        if (screens[TAB_SENSORS] != null) {
            screens[TAB_SENSORS].zoneSignature = "";
        }
        requestScan();
        refreshCurrentScreen();
    }

    private void resetSensorSelection() {
        prefs.setEnabledZones(new HashSet<String>());
        prefs.setExcludedZones(new HashSet<String>());
        sendSettingsBroadcast();
        localScan = null;
        Screen sensors = screens[TAB_SENSORS];
        if (sensors != null) {
            // Force an immediate empty rebuild; do not leave rows with stale
            // "excluded"/"manual" badges on screen until the next scan.
            sensors.zoneSignature = "reset";
            updateSensors(sensors);
        }
        requestScan();
        refreshCurrentScreen();
    }

    // ------------------------------------------------------------------
    // Settings screen
    // ------------------------------------------------------------------

    private void addStepper(Screen screen, LinearLayout card, int labelRes,
                            final IntGetter getter, final IntSetter setter,
                            final int step, final int min, final int max,
                            int formatRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));

        TextView label = newTextView(labelRes, 14f, R.color.text_primary, false);
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView value = newTextView("", 16f, R.color.text_primary, true);
        value.setGravity(Gravity.CENTER);
        final ValueBinding binding = new ValueBinding(value, getter, formatRes);
        screen.values.add(binding);
        refreshBinding(binding);

        Button minus = newButton(R.string.symbol_minus, false);
        minus.setContentDescription(getString(R.string.settings_decrease));
        minus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams minusParams = new LinearLayout.LayoutParams(
                dp(LayoutProfile.MIN_TOUCH_TARGET_DP),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        minusParams.rightMargin = dp(6);
        row.addView(minus, minusParams);

        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                dp(72), ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.rightMargin = dp(6);
        row.addView(value, valueParams);

        Button plus = newButton(R.string.symbol_plus, false);
        plus.setContentDescription(getString(R.string.settings_increase));
        plus.setGravity(Gravity.CENTER);
        row.addView(plus, new LinearLayout.LayoutParams(
                dp(LayoutProfile.MIN_TOUCH_TARGET_DP),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                changeStepper(screen, getter, setter, -step, min, max);
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                changeStepper(screen, getter, setter, step, min, max);
            }
        });

        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(4);
        card.addView(row, rowParams);
    }

    private void changeStepper(Screen screen, IntGetter getter, IntSetter setter,
                               int delta, int min, int max) {
        int current = getter.get();
        int next = Math.max(min, Math.min(max, current + delta));
        if (next == current) {
            return;
        }
        setter.set(next);
        refreshScreenValues(screen);
        sendSettingsBroadcast();
        FanWidgetProvider.refreshAll(this);
    }

    private void refreshScreenValues(Screen screen) {
        if (screen == null) {
            return;
        }
        for (ValueBinding binding : screen.values) {
            refreshBinding(binding);
        }
    }

    private void addSwitchRow(Screen screen, LinearLayout card, int labelRes,
                              final BoolGetter getter,
                              final BoolSetter setter) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));

        TextView label = newTextView(labelRes, 14f, R.color.text_primary, false);
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch toggle = new Switch(this);
        toggle.setChecked(getter.get());
        toggle.setContentDescription(getString(labelRes));
        applyTouchTarget(toggle);
        toggle.setPadding(dp(8), 0, dp(8), 0);
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        toggle.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (updatingControls) {
                    return;
                }
                setter.set(checked);
                sendSettingsBroadcast();
                FanWidgetProvider.refreshAll(MainActivity.this);
            }
        });
        screen.switches.add(new SwitchBinding(toggle, getter));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(2);
        card.addView(row, rowParams);
    }

    private void refreshSettingsValues() {
        Screen screen = screens[TAB_SETTINGS];
        if (screen == null) {
            return;
        }
        refreshScreenValues(screen);
        updatingControls = true;
        for (SwitchBinding binding : screen.switches) {
            boolean wanted = binding.getter.get();
            if (binding.toggle.isChecked() != wanted) {
                binding.toggle.setChecked(wanted);
            }
        }
        updatingControls = false;
    }

    private void refreshBinding(ValueBinding binding) {
        if (binding == null || binding.view == null) {
            return;
        }
        binding.view.setText(getString(binding.formatRes,
                binding.getter.get()));
    }

    private void resetSettings() {
        prefs.resetDefaults();
        refreshSettingsValues();
        if (screens[TAB_SENSORS] != null) {
            screens[TAB_SENSORS].zoneSignature = "";
        }
        localScan = null;
        requestScan();
        if (screens[TAB_OVERVIEW] != null) {
            applyPresetStyles(screens[TAB_OVERVIEW]);
            updateOverview(screens[TAB_OVERVIEW], FanService.getLastStatus());
        }
        sendSettingsBroadcast();
        FanWidgetProvider.refreshAll(this);
        Toast.makeText(this, R.string.toast_settings_reset,
                Toast.LENGTH_SHORT).show();
    }

    private void openBatterySettings() {
        Intent intent = new Intent(
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        if (!startActivitySafely(intent)) {
            openAppDetails();
        }
    }

    private void openAppDetails() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        if (!startActivitySafely(intent)) {
            Toast.makeText(this, R.string.toast_settings_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private boolean startActivitySafely(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException exception) {
            return false;
        } catch (Throwable throwable) {
            Log.w(TAG, "open settings", throwable);
            return false;
        }
    }

    private void openProjectPage() {
        Intent intent = new Intent(Intent.ACTION_VIEW,
                Uri.parse(BuildInfo.PROJECT_URL));
        try {
            startActivity(intent);
        } catch (Throwable throwable) {
            Log.w(TAG, "open project", throwable);
            Toast.makeText(this, R.string.toast_link_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------
    // System screen
    // ------------------------------------------------------------------

    private void updateSystem(Screen screen, FanService.Status status) {
        if (screen == null || screen.systemLinkValue == null) {
            return;
        }
        boolean connected = status != null && status.connected
                && FanService.isRunning();
        screen.systemLinkValue.setText(connected
                ? R.string.system_link_connected
                : R.string.system_link_disconnected);
        screen.systemLinkValue.setTextColor(color(connected
                ? R.color.success : R.color.danger));

        StatusPresentation.SystemFeedback systemFeedback =
                StatusPresentation.systemFeedback(connected,
                        status != null && status.callbackRegistrationAttempted,
                        status != null && status.callbackRegistered,
                        feedbackOf(status));
        int feedbackRes;
        int feedbackColor;
        switch (systemFeedback) {
            case RECEIVED:
                feedbackRes = R.string.system_feedback_confirmed;
                feedbackColor = R.color.success;
                break;
            case NOT_SUPPORTED:
                feedbackRes = R.string.system_feedback_not_supported;
                feedbackColor = R.color.warning;
                break;
            case SENT:
                feedbackRes = R.string.system_feedback_sent;
                feedbackColor = R.color.text_secondary;
                break;
            case WAITING:
            default:
                feedbackRes = R.string.system_feedback_waiting;
                feedbackColor = R.color.text_muted;
                break;
        }
        screen.systemFeedbackValue.setText(feedbackRes);
        screen.systemFeedbackValue.setTextColor(color(feedbackColor));

        screen.systemAccOffValue.setText(getString(
                R.string.system_last_acc_off,
                formatTimestamp(prefs.lastAccOffMs())));
        screen.systemAccOnValue.setText(getString(
                R.string.system_last_acc_on,
                formatTimestamp(prefs.lastAccOnMs())));
    }

    private String formatTimestamp(long timestampMs) {
        if (timestampMs <= 0L) {
            return getString(R.string.system_never);
        }
        try {
            return DateFormat.getDateTimeInstance(DateFormat.SHORT,
                    DateFormat.SHORT).format(new Date(timestampMs));
        } catch (Throwable throwable) {
            return getString(R.string.system_never);
        }
    }

    // ------------------------------------------------------------------
    // Service and thermal scan plumbing
    // ------------------------------------------------------------------

    private void sendSettingsBroadcast() {
        try {
            Intent intent = new Intent(FanService.ACTION_RELOAD_SETTINGS);
            intent.setPackage(getPackageName());
            sendBroadcast(intent);
        } catch (Throwable throwable) {
            Log.w(TAG, "settings broadcast", throwable);
        }
    }

    private void sendServiceAction(String action, boolean foreground) {
        Intent intent = new Intent(this, FanService.class);
        intent.setAction(action);
        try {
            if (foreground) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "service action", throwable);
        }
    }

    private void requestScan() {
        if (scanning || scanner == null || scanner.isShutdown()) {
            return;
        }
        scanning = true;
        final Set<String> enabled = prefs.enabledZones();
        final Set<String> excluded = prefs.excludedZones();
        scanner.execute(new Runnable() {
            @Override
            public void run() {
                final TempReader.ScanResult result = scanThermal(enabled,
                        excluded);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        scanning = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        localScan = result;
                        if (!resumed) {
                            return;
                        }
                        if (currentTab == TAB_SENSORS
                                && screens[TAB_SENSORS] != null) {
                            updateSensors(screens[TAB_SENSORS]);
                        } else if (currentTab == TAB_OVERVIEW
                                && screens[TAB_OVERVIEW] != null) {
                            updateOverview(screens[TAB_OVERVIEW],
                                    FanService.getLastStatus());
                        }
                    }
                });
            }
        });
    }

    private TempReader.ScanResult scanThermal(Set<String> enabled,
                                              Set<String> excluded) {
        try {
            TempReader reader = new TempReader(new File(TempReader.DEFAULT_ROOT),
                    enabled, excluded);
            return reader.scan();
        } catch (Throwable throwable) {
            Log.w(TAG, "thermal scan", throwable);
            return TempReader.ScanResult.empty(System.currentTimeMillis());
        }
    }

    // ------------------------------------------------------------------
    // View factories and small utilities
    // ------------------------------------------------------------------

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private void addCardTitle(LinearLayout card, int textRes) {
        TextView title = newTextView(textRes, 16f, R.color.text_primary, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        card.addView(title, params);
    }

    private void addScreenTitle(LinearLayout content, int textRes) {
        TextView title = newTextView(textRes, 20f, R.color.text_primary, true);
        title.setTextAppearance(R.style.TextAppearance_AluroFan_Title);
        setTextSizeSp(title, 20f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(10);
        content.addView(title, params);
    }

    private void addBlocks(LinearLayout parent, List<Block> blocks) {
        addBlocks(parent, blocks, profile.columns());
    }

    private void addBlocks(LinearLayout parent, List<Block> blocks,
                           int maxColumns) {
        if (parent == null || blocks == null || blocks.isEmpty()) {
            return;
        }
        int columns = Math.min(Math.min(profile.columns(), maxColumns),
                blocks.size());
        if (columns <= 1) {
            for (Block block : blocks) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                params.bottomMargin = dp(profile.cardSpacingDp());
                parent.addView(block.view, params);
            }
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        LinearLayout[] columnViews = new LinearLayout[columns];
        float[] weights = new float[columns];
        for (int index = 0; index < columns; index++) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index > 0) {
                columnParams.leftMargin = dp(profile.cardSpacingDp());
            }
            row.addView(column, columnParams);
            columnViews[index] = column;
        }
        for (Block block : blocks) {
            int target = 0;
            for (int index = 1; index < columns; index++) {
                if (weights[index] < weights[target]) {
                    target = index;
                }
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(profile.cardSpacingDp());
            columnViews[target].addView(block.view, params);
            weights[target] += block.weight;
        }
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private Button newButton(int textRes, boolean primary) {
        return newButton(getString(textRes), primary);
    }

    private Button newButton(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        setTextSizeSp(button, 14f);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setTypeface(semiboldTypeface);
        button.setTextColor(color(primary
                ? R.color.background : R.color.text_primary));
        button.setBackgroundResource(primary
                ? R.drawable.bg_button_primary : R.drawable.bg_button);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        applyTouchTarget(button);
        return button;
    }

    private void addButtonRow(LinearLayout parent, Button... buttons) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int index = 0; index < buttons.length; index++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index > 0) {
                params.leftMargin = dp(8);
            }
            row.addView(buttons[index], params);
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(10);
        parent.addView(row, rowParams);
    }

    private void addWithMargins(LinearLayout parent, View child, int topDp,
                                int bottomDp, boolean fullWidth) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                fullWidth ? ViewGroup.LayoutParams.MATCH_PARENT
                        : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        params.bottomMargin = dp(bottomDp);
        parent.addView(child, params);
    }

    private TextView newTextView(int textRes, float sizeSp, int colorRes,
                                 boolean semibold) {
        return newTextView(getString(textRes), sizeSp, colorRes, semibold);
    }

    private TextView newTextView(String text, float sizeSp, int colorRes,
                                 boolean semibold) {
        TextView view = new TextView(this);
        view.setText(text);
        setTextSizeSp(view, sizeSp);
        view.setTextColor(color(colorRes));
        view.setTypeface(semibold ? semiboldTypeface : regularTypeface);
        view.setIncludeFontPadding(false);
        return view;
    }

    private void applyTouchTarget(View view) {
        view.setMinimumWidth(dp(LayoutProfile.MIN_TOUCH_TARGET_DP));
        view.setMinimumHeight(dp(LayoutProfile.MIN_TOUCH_TARGET_DP));
    }

    private void applyBadge(TextView badge, int textRes, int colorRes) {
        if (badge == null) {
            return;
        }
        badge.setText(textRes);
        int color = color(colorRes);
        badge.setTextColor(color);
        Drawable background = getDrawable(R.drawable.bg_badge);
        if (background != null) {
            background = background.mutate();
            background.setTint(withAlpha(color, 0x33));
            badge.setBackground(background);
        }
    }

    private void applyPill(TextView pill, int textRes, int colorRes) {
        if (pill == null) {
            return;
        }
        pill.setText(textRes);
        int color = color(colorRes);
        pill.setTextColor(color);
        Drawable background = getDrawable(R.drawable.bg_pill);
        if (background != null) {
            background = background.mutate();
            background.setTint(withAlpha(color, 0x26));
            pill.setBackground(background);
        }
    }

    private String temperatureText(float valueC, String pattern) {
        if (Float.isNaN(valueC) || Float.isInfinite(valueC)) {
            return getString(R.string.value_unknown);
        }
        return getString(R.string.temperature_value_format,
                String.format(Locale.US, pattern, valueC));
    }

    private String formatRemaining(long remainingMs) {
        long seconds = Math.max(0L, remainingMs / 1000L);
        long minutes = seconds / 60L;
        long rest = seconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, rest);
    }

    private int color(int colorRes) {
        return getColor(colorRes);
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    private void setTextSizeSp(TextView view, float sizeSp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private Typeface loadTypeface(int fontRes) {
        try {
            return getResources().getFont(fontRes);
        } catch (Throwable throwable) {
            return Typeface.DEFAULT;
        }
    }

    // ------------------------------------------------------------------
    // Small value holder types
    // ------------------------------------------------------------------

    private interface IntGetter {
        int get();
    }

    private interface IntSetter {
        void set(int value);
    }

    private interface BoolGetter {
        boolean get();
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private static final class Block {
        final View view;
        final float weight;

        Block(View view, float weight) {
            this.view = view;
            this.weight = weight;
        }
    }

    private static final class ValueBinding {
        final TextView view;
        final IntGetter getter;
        final int formatRes;

        ValueBinding(TextView view, IntGetter getter, int formatRes) {
            this.view = view;
            this.getter = getter;
            this.formatRes = formatRes;
        }
    }

    private static final class SwitchBinding {
        final Switch toggle;
        final BoolGetter getter;

        SwitchBinding(Switch toggle, BoolGetter getter) {
            this.toggle = toggle;
            this.getter = getter;
        }
    }

    private final class Screen {
        final int tab;
        final ScrollView scroll;
        final LinearLayout content;
        final List<ValueBinding> values = new ArrayList<ValueBinding>();
        final List<SwitchBinding> switches = new ArrayList<SwitchBinding>();
        final Button[] presetButtons = new Button[PRESET_ORDER.length];

        TextView tempView;
        TextView badgeView;
        TextView linkView;
        TextView thresholdsView;
        TextView manualCountdown;
        Button manualReset;
        Switch autoSwitch;
        GraphView graph;

        TextView sensorsSummary;
        TextView sensorsEmpty;
        LinearLayout sensorList;
        final Map<String, TextView> sensorTemperatures =
                new HashMap<String, TextView>();
        final Map<String, TextView> sensorBadges =
                new HashMap<String, TextView>();
        String zoneSignature = "";

        TextView systemLinkValue;
        TextView systemFeedbackValue;
        TextView systemAccOffValue;
        TextView systemAccOnValue;

        Screen(int tab) {
            this.tab = tab;
            scroll = new ScrollView(MainActivity.this);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setBackgroundColor(color(R.color.background));
            content = new LinearLayout(MainActivity.this);
            content.setOrientation(LinearLayout.VERTICAL);
            int horizontal = dp(profile.outerPaddingDp()
                    + profile.contentSideInsetDp());
            content.setPadding(horizontal, dp(4), horizontal, dp(28));
            scroll.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }
}

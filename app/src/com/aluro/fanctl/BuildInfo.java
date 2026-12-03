package com.aluro.fanctl;

/**
 * Compile-time identity of the application.
 *
 * <p>This class deliberately has no Android SDK imports so that it can be
 * exercised by the plain JVM test runner. Keep {@link #VERSION_CODE} and
 * {@link #VERSION_NAME} in sync with {@code app/AndroidManifest.xml}; the test
 * suite checks both sources.</p>
 */
public final class BuildInfo {

    /** Application package name. */
    public static final String PACKAGE_NAME = "com.aluro.fanctl";

    /** Monotonically increasing version code used by the Android package manager. */
    public static final int VERSION_CODE = 2;

    /** Human-readable semantic version. */
    public static final String VERSION_NAME = "1.0.1";

    /** Minimum supported Android API level. */
    public static final int MIN_SDK = 29;

    /** Target Android API level. */
    public static final int TARGET_SDK = 29;

    /** Public project page; the About card opens it with an ACTION_VIEW. */
    public static final String PROJECT_URL =
            "https://github.com/shcglv/aluro-fanctl";

    private BuildInfo() {
        // Constants only.
    }
}

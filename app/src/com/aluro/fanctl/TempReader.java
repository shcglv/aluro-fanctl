package com.aluro.fanctl;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Reader for {@code /sys/class/thermal/thermal_zone*}.
 *
 * <p>The class has no Android imports. The sysfs root and the manual zone
 * overrides are injectable, which lets the JVM tests build a fake thermal tree
 * in a temporary directory. Real callers must invoke {@link #scan()} on a
 * background thread; {@link #scanAsync(Executor, ScanCallback)} is provided for
 * convenience.</p>
 *
 * <p>Rules implemented here:</p>
 * <ul>
 *   <li>temperature range is {@code -40 .. +150 °C}; negative cold-start
 *       readings are valid and are not discarded;</li>
 *   <li>battery/fuel-gauge/charger style zones are classified as
 *       {@link Classification#IGNORED_BATTERY} unless the owner explicitly
 *       enables that exact zone;</li>
 *   <li>CPU/GPU/SoC/cluster style zones are {@link Classification#PRIORITY};
 *       the rest are {@link Classification#OTHER};</li>
 *   <li>unreadable or out-of-range zones are {@link Classification#INVALID};</li>
 *   <li>the working temperature is the hottest usable PRIORITY zone, falling
 *       back to the hottest usable OTHER zone. Excluded zones never contribute,
 *       and a non-empty enabled set acts as a strict whitelist.</li>
 * </ul>
 */
public final class TempReader {

    /** Default sysfs thermal root on Android. */
    public static final String DEFAULT_ROOT = "/sys/class/thermal";

    public static final float MIN_TEMP_C = -40f;
    public static final float MAX_TEMP_C = 150f;

    private static final String ZONE_PREFIX = "thermal_zone";

    private static final String[] BATTERY_TOKENS = {
            "battery", "batt", "fgu", "sc27xx", "bms", "charger", "charge",
            "pcba", "fuel", "gauge", "vbat", "vbus", "usb", "pmic"
    };

    private static final String[] PRIORITY_TOKENS = {
            "cpu", "gpu", "soc", "cluster", "cputop", "core", "mali", "tsens"
    };

    /** How a thermal zone is treated by the aggregation. */
    public enum Classification {
        PRIORITY,
        IGNORED_BATTERY,
        OTHER,
        INVALID
    }

    /** One immutable thermal-zone reading. */
    public static final class Zone {
        private final int zoneId;
        private final String zoneName;
        private final String type;
        private final float tempC;
        private final Classification classification;
        private final boolean manuallyEnabled;
        private final boolean manuallyExcluded;
        private final boolean selected;
        private final boolean priorityEligible;

        private Zone(int zoneId, String zoneName, String type, float tempC,
                     Classification classification, boolean manuallyEnabled,
                     boolean manuallyExcluded, boolean selected,
                     boolean priorityEligible) {
            this.zoneId = zoneId;
            this.zoneName = zoneName;
            this.type = type;
            this.tempC = tempC;
            this.classification = classification;
            this.manuallyEnabled = manuallyEnabled;
            this.manuallyExcluded = manuallyExcluded;
            this.selected = selected;
            this.priorityEligible = priorityEligible;
        }

        public int getZoneId() {
            return zoneId;
        }

        /** Directory name such as {@code thermal_zone0}. */
        public String getZoneName() {
            return zoneName;
        }

        /** Stable key used by the UI and by the enabled/excluded sets. */
        public String getKey() {
            return zoneName;
        }

        /** Contents of the {@code type} file, or an empty string. */
        public String getType() {
            return type;
        }

        /** Temperature in Celsius, or {@code NaN} for an invalid zone. */
        public float getTempC() {
            return tempC;
        }

        public Classification getClassification() {
            return classification;
        }

        /** True when the owner explicitly put this zone in the enabled set. */
        public boolean isManuallyEnabled() {
            return manuallyEnabled;
        }

        /** True when the owner explicitly put this zone in the excluded set. */
        public boolean isManuallyExcluded() {
            return manuallyExcluded;
        }

        /** True when the zone is usable for the working temperature. */
        public boolean isSelected() {
            return selected;
        }

        public boolean isPriorityEligible() {
            return priorityEligible;
        }

        @Override
        public String toString() {
            return "Zone{" + zoneName + ", type=" + type + ", " + tempC
                    + "C, " + classification + ", selected=" + selected + "}";
        }
    }

    /** Result of one complete scan. */
    public static final class ScanResult {
        private final List<Zone> zones;
        private final float workingTempC;
        private final Zone workingZone;
        private final long timestampMs;
        private final int priorityCount;
        private final int otherCount;
        private final int ignoredBatteryCount;
        private final int invalidCount;

        private ScanResult(List<Zone> zones, Zone workingZone, long timestampMs,
                           int priorityCount, int otherCount,
                           int ignoredBatteryCount, int invalidCount) {
            this.zones = Collections.unmodifiableList(new ArrayList<Zone>(zones));
            this.workingZone = workingZone;
            this.workingTempC = workingZone == null ? Float.NaN : workingZone.getTempC();
            this.timestampMs = timestampMs;
            this.priorityCount = priorityCount;
            this.otherCount = otherCount;
            this.ignoredBatteryCount = ignoredBatteryCount;
            this.invalidCount = invalidCount;
        }

        public static ScanResult empty(long timestampMs) {
            return new ScanResult(Collections.<Zone>emptyList(), null, timestampMs,
                    0, 0, 0, 0);
        }

        /** All discovered zones, sorted by zone id/name. */
        public List<Zone> getZones() {
            return zones;
        }

        /** Hottest usable priority zone, else hottest usable other zone. */
        public float getWorkingTempC() {
            return workingTempC;
        }

        /** The zone the working temperature came from, or {@code null}. */
        public Zone getWorkingZone() {
            return workingZone;
        }

        public long getTimestampMs() {
            return timestampMs;
        }

        public int getPriorityCount() {
            return priorityCount;
        }

        public int getOtherCount() {
            return otherCount;
        }

        public int getIgnoredBatteryCount() {
            return ignoredBatteryCount;
        }

        public int getInvalidCount() {
            return invalidCount;
        }

        public boolean hasData() {
            return workingZone != null;
        }
    }

    /** Callback used by {@link #scanAsync(Executor, ScanCallback)}. */
    public interface ScanCallback {
        void onScanComplete(ScanResult result);
    }

    private final File root;
    private final Set<String> enabledZones;
    private final Set<String> excludedZones;

    public TempReader() {
        this(new File(DEFAULT_ROOT), null, null);
    }

    public TempReader(File root) {
        this(root, null, null);
    }

    public TempReader(File root, Set<String> enabledZones, Set<String> excludedZones) {
        if (root == null) {
            throw new IllegalArgumentException("root must not be null");
        }
        this.root = root;
        this.enabledZones = copySet(enabledZones);
        this.excludedZones = copySet(excludedZones);
    }

    public File getRoot() {
        return root;
    }

    public Set<String> getEnabledZones() {
        return new HashSet<String>(enabledZones);
    }

    public Set<String> getExcludedZones() {
        return new HashSet<String>(excludedZones);
    }

    /**
     * Scans all zones synchronously. This performs file I/O: call it from a
     * worker thread on Android.
     */
    public ScanResult scan() {
        long timestampMs = System.currentTimeMillis();
        File[] entries = root.listFiles();
        if (entries == null || entries.length == 0) {
            return ScanResult.empty(timestampMs);
        }
        List<File> directories = new ArrayList<File>();
        for (File entry : entries) {
            if (entry != null && entry.isDirectory()
                    && entry.getName().startsWith(ZONE_PREFIX)) {
                directories.add(entry);
            }
        }
        Collections.sort(directories, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                int leftId = parseZoneId(left.getName());
                int rightId = parseZoneId(right.getName());
                if (leftId != rightId) {
                    return leftId < rightId ? -1 : 1;
                }
                return left.getName().compareTo(right.getName());
            }
        });

        List<Zone> zones = new ArrayList<Zone>(directories.size());
        int priorityCount = 0;
        int otherCount = 0;
        int ignoredBatteryCount = 0;
        int invalidCount = 0;
        Zone bestPriority = null;
        Zone bestOther = null;

        for (File directory : directories) {
            Zone zone = readZone(directory);
            zones.add(zone);
            switch (zone.getClassification()) {
                case PRIORITY:
                    priorityCount++;
                    break;
                case OTHER:
                    otherCount++;
                    break;
                case IGNORED_BATTERY:
                    ignoredBatteryCount++;
                    break;
                case INVALID:
                default:
                    invalidCount++;
                    break;
            }
            if (!zone.isSelected()) {
                continue;
            }
            if (zone.isPriorityEligible()) {
                if (bestPriority == null || zone.getTempC() > bestPriority.getTempC()) {
                    bestPriority = zone;
                }
            } else if (bestOther == null || zone.getTempC() > bestOther.getTempC()) {
                bestOther = zone;
            }
        }

        Zone workingZone = bestPriority != null ? bestPriority : bestOther;
        return new ScanResult(zones, workingZone, timestampMs, priorityCount,
                otherCount, ignoredBatteryCount, invalidCount);
    }

    /**
     * Runs {@link #scan()} on the supplied executor. The callback receives an
     * empty result if scanning fails unexpectedly; it is never invoked with an
     * exception.
     */
    public void scanAsync(Executor executor, final ScanCallback callback) {
        if (executor == null) {
            throw new IllegalArgumentException("executor must not be null");
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                ScanResult result;
                try {
                    result = scan();
                } catch (Throwable ignored) {
                    result = ScanResult.empty(System.currentTimeMillis());
                }
                if (callback != null) {
                    try {
                        callback.onScanComplete(result);
                    } catch (Throwable ignored) {
                        // A UI callback must never break the scanner.
                    }
                }
            }
        });
    }

    private Zone readZone(File directory) {
        String zoneName = directory.getName();
        int zoneId = parseZoneId(zoneName);
        String type = readText(new File(directory, "type"));
        String rawText = readText(new File(directory, "temp"));
        if (rawText.isEmpty()) {
            return invalidZone(zoneId, zoneName, type);
        }
        float rawValue;
        try {
            rawValue = Float.parseFloat(rawText);
        } catch (NumberFormatException exception) {
            return invalidZone(zoneId, zoneName, type);
        }
        float tempC = rawValue / 1000f;
        if (Float.isNaN(tempC) || Float.isInfinite(tempC)
                || tempC < MIN_TEMP_C || tempC > MAX_TEMP_C) {
            return invalidZone(zoneId, zoneName, type);
        }

        Classification classification = classify(type, zoneName);
        String keyType = type == null ? "" : type;
        boolean manuallyEnabled = matchesAny(enabledZones, zoneId, zoneName, keyType);
        boolean manuallyExcluded = matchesAny(excludedZones, zoneId, zoneName, keyType);
        boolean whitelisted = enabledZones.isEmpty() || manuallyEnabled;
        boolean selected = !manuallyExcluded && whitelisted
                && (classification != Classification.IGNORED_BATTERY || manuallyEnabled);
        boolean priorityEligible = selected && (classification == Classification.PRIORITY
                || (classification == Classification.IGNORED_BATTERY && manuallyEnabled));

        return new Zone(zoneId, zoneName, keyType, tempC, classification,
                manuallyEnabled, manuallyExcluded, selected, priorityEligible);
    }

    private static Zone invalidZone(int zoneId, String zoneName, String type) {
        return new Zone(zoneId, zoneName, type == null ? "" : type, Float.NaN,
                Classification.INVALID, false, false, false, false);
    }

    private static Classification classify(String type, String zoneName) {
        String safeType = type == null ? "" : type;
        String haystack = (safeType + " " + zoneName).toLowerCase(Locale.US);
        if (containsAny(haystack, BATTERY_TOKENS)) {
            return Classification.IGNORED_BATTERY;
        }
        if (containsAny(haystack, PRIORITY_TOKENS)) {
            return Classification.PRIORITY;
        }
        return Classification.OTHER;
    }

    private static boolean containsAny(String haystack, String[] tokens) {
        for (String token : tokens) {
            if (haystack.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAny(Set<String> values, int zoneId,
                                      String zoneName, String type) {
        if (values == null || values.isEmpty()) {
            return false;
        }
        String numericId = zoneId >= 0 ? String.valueOf(zoneId) : null;
        for (String raw : values) {
            if (raw == null) {
                continue;
            }
            String value = raw.trim();
            if (value.isEmpty()) {
                continue;
            }
            if (value.equalsIgnoreCase(zoneName) || value.equalsIgnoreCase(type)) {
                return true;
            }
            if (numericId != null && value.equals(numericId)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> copySet(Set<String> source) {
        Set<String> copy = new HashSet<String>();
        if (source == null) {
            return copy;
        }
        for (String value : source) {
            if (value != null) {
                String trimmed = value.trim();
                if (!trimmed.isEmpty()) {
                    copy.add(trimmed);
                }
            }
        }
        return copy;
    }

    private static int parseZoneId(String zoneName) {
        if (zoneName == null || !zoneName.startsWith(ZONE_PREFIX)) {
            return -1;
        }
        String suffix = zoneName.substring(ZONE_PREFIX.length());
        try {
            return Integer.parseInt(suffix);
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private static String readText(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                    // Ignore close failures on sysfs.
                }
            }
        }
    }
}

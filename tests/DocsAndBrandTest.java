import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Plain-JVM acceptance tests for F7: the public README set, the header assets,
 * local links and a repository-wide brand audit.
 *
 * <p>No JUnit and no Android runtime: {@code tests/run-tests.ps1} executes
 * {@link #main(String[])} and a non-zero exit code is a failure. The brand
 * audit derives its candidate list from git and the banned spellings are
 * assembled at runtime on purpose — the audit greps the tracked sources for
 * those literals, so this file must not contain them.</p>
 */
public final class DocsAndBrandTest {

    private static int checks;

    private static final String ICON = "docs/assets/app-icon.png";
    private static final String RELEASE_URL =
            "https://github.com/shcglv/aluro-fanctl/releases/latest";
    private static final String H1 = "<h1 align=\"center\">Aluro Fan</h1>";

    private static final String[] SCREENSHOTS = {
            "docs/screenshots/overview-ru.png",
            "docs/screenshots/sensors-ru.png",
            "docs/screenshots/settings-ru.png",
            "docs/screenshots/system-ru.png"
    };

    private static final String[] SCREENSHOT_CAPTIONS_RU = {
            "**Обзор**", "**Датчики**", "**Настройки**", "**Система**"
    };

    private static final String[] SCREENSHOT_CAPTIONS_EN = {
            "**Overview**", "**Sensors**", "**Settings**", "**System**"
    };

    /** Public documents whose relative links must resolve. */
    private static final String[] LINKED_DOCUMENTS = {
            "README.md", "README.en.md", "CHANGELOG.md", "CONTRIBUTING.md",
            "SECURITY.md", "THIRD_PARTY_NOTICES.md",
            "docs/PRIVACY-AUDIT.md",
            ".github/ISSUE_TEMPLATE/bug_report.md",
            ".github/ISSUE_TEMPLATE/device_report.md"
    };

    private static final String[] FIXED_PUBLIC_FILES = {
            "README.md", "README.en.md", "CHANGELOG.md", "CONTRIBUTING.md",
            "SECURITY.md", "THIRD_PARTY_NOTICES.md",
            "docs/PRIVACY-AUDIT.md",
            "app/res/values/strings.xml",
            "app/res/values-ru/strings.xml"
    };

    /** Binary assets that the text scan must not try to decode. */
    private static final String[] BINARY_EXTENSIONS = {
            ".png", ".jpg", ".jpeg", ".webp", ".gif", ".ttf", ".otf", ".woff",
            ".ico", ".apk", ".aab", ".idsig", ".jar", ".class", ".dex", ".so",
            ".zip", ".jks", ".keystore", ".p12", ".pem"
    };

    /**
     * Brand audit needles. Every one of them is built at runtime from harmless
     * fragments so this test file itself never contains the literal spelling it
     * searches for.
     */
    private static final String[] BANNED = {
            "Aluro" + " Companion",
            "aluro" + ".companion",
            "\u043f\u043b\u0430\u043d\u0448\u0435\u0442",
            "tab" + "let",
            "\u043d\u0435 \u043f\u0440\u043e\u0442\u0435\u0441\u0442\u0438"
                    + "\u0440\u043e\u0432\u0430\u043d",
            "\u043d\u0435 \u043f\u0440\u043e\u0432\u0435\u0440\u0435\u043d",
            "un" + "tested",
            "not" + " tested"
    };

    /** Human-readable labels for the audit failure messages. */
    private static final String[] BANNED_LABELS = {
            "legacy product name",
            "legacy product package",
            "legacy device word (RU)",
            "legacy device word (EN)",
            "legacy absence claim (RU, tested)",
            "legacy absence claim (RU, verified)",
            "legacy absence claim (EN, tested)",
            "legacy absence claim (EN, checked)"
    };

    private DocsAndBrandTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        testReadmeSet();
        testHeader();
        testScreenshotGrid();
        testWarningAndDisclaimer();
        testFacts();
        testIconAsset();
        testPublicBrandAudit();
        testFirmwareMention();
        testRelativeLinks();
        System.out.println("DocsAndBrandTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------
    // 1. Which README files exist
    // ------------------------------------------------------------------

    private static void testReadmeSet() {
        File root = repoRoot();
        File russian = new File(root, "README.md");
        File english = new File(root, "README.en.md");
        checkTrue(russian.isFile(), "README.md exists");
        checkTrue(english.isFile(), "README.en.md exists");
        checkFalse(new File(root, "README.ru.md").exists(),
                "the obsolete README.ru.md is gone");
        checkTrue(russian.length() > 8000, "the Russian README is substantial");
        checkTrue(english.length() > 8000, "the English README is substantial");
    }

    // ------------------------------------------------------------------
    // 2. Header: icon, title, slogan, switcher, release link
    // ------------------------------------------------------------------

    private static void testHeader() throws Exception {
        String ru = readText("README.md");
        String en = readText("README.en.md");

        String[] sources = {ru, en};
        String[] names = {"README.md", "README.en.md"};
        for (int index = 0; index < sources.length; index++) {
            String source = sources[index];
            String name = names[index];
            int icon = source.indexOf(ICON);
            int h1 = source.indexOf(H1);
            checkTrue(icon >= 0, name + " references the app icon");
            checkTrue(h1 >= 0, name + " has the centred H1 title");
            checkTrue(icon < h1, name + " puts the icon above the title");
            checkTrue(source.contains("width=\"128\""),
                    name + " displays the icon at 128 px");
            checkTrue(source.contains("<p align=\"center\">"),
                    name + " centres the header block");
            int firstSection = source.indexOf("\n## ");
            checkTrue(firstSection > h1, name + " has long sections below");
            checkTrue(icon < firstSection && h1 < firstSection,
                    name + " keeps the icon and title above every section");
            int release = source.indexOf(RELEASE_URL);
            checkTrue(release > h1 && release < firstSection,
                    name + " links to the latest release inside the header");
        }

        checkTrue(ru.contains("**Русский** | [English](README.en.md)"),
                "the Russian README has the exact language switcher");
        checkTrue(en.contains("[Русский](README.md) | **English**"),
                "the English README has the exact language switcher");

        checkTrue(ru.contains("магнитолы"),
                "the Russian slogan names the head unit");
        checkTrue(en.contains("head unit"),
                "the English slogan names the head unit");
        checkTrue(ru.contains("зимой") && ru.contains("летом"),
                "the Russian slogan covers winter and summer");
        checkTrue(en.toLowerCase(Locale.ROOT).contains("winter")
                        && en.toLowerCase(Locale.ROOT).contains("summer"),
                "the English slogan covers winter and summer");
    }

    // ------------------------------------------------------------------
    // 3. The 2x2 screenshot grid
    // ------------------------------------------------------------------

    private static void testScreenshotGrid() throws Exception {
        String ru = readText("README.md");
        String en = readText("README.en.md");
        String[] sources = {ru, en};
        String[] names = {"README.md", "README.en.md"};
        String[][] captions = {SCREENSHOT_CAPTIONS_RU, SCREENSHOT_CAPTIONS_EN};
        for (int index = 0; index < sources.length; index++) {
            String source = sources[index];
            String name = names[index];
            int firstSection = source.indexOf("\n## ");
            checkEquals(4, count(source, "docs/screenshots/"),
                    name + " references exactly the four screenshots");
            for (int shot = 0; shot < SCREENSHOTS.length; shot++) {
                String reference = SCREENSHOTS[shot];
                int position = source.indexOf(reference);
                checkTrue(position >= 0,
                        name + " references " + reference);
                checkTrue(position < firstSection,
                        name + " shows " + reference + " above the sections");
                checkTrue(new File(repoRoot(), reference).isFile(),
                        "the referenced screenshot exists: " + reference);
            }
            for (String reference : referencedScreenshots(source)) {
                checkTrue(new File(repoRoot(), reference).isFile(),
                        name + " has no dead screenshot link: " + reference);
            }

            // The grid must be a real 2-row x 2-column table, not four images
            // scattered above the sections.
            List<String> rows = tableBlock(source);
            checkEquals(4, rows.size(),
                    name + " has a header row, a separator row and two body rows");
            checkTrue(rows.get(0).replace("|", "").trim().isEmpty(),
                    name + " uses an empty grid header");
            checkEquals(2, count(rows.get(1), ":--:"),
                    name + " declares exactly two centred columns");
            int imagesInRows = 0;
            for (int row = 0; row < 2; row++) {
                String body = rows.get(2 + row);
                checkEquals(2, count(body, "<img"),
                        name + " row " + (row + 1) + " has exactly two images");
                checkEquals(2, count(body, "docs/screenshots/"),
                        name + " row " + (row + 1) + " links two screenshots");
                checkEquals(2, count(body, "<br>**"),
                        name + " row " + (row + 1) + " has two captions");
                imagesInRows += count(body, "<img");
                int left = body.indexOf(SCREENSHOTS[row * 2]);
                int right = body.indexOf(SCREENSHOTS[row * 2 + 1]);
                checkTrue(left >= 0 && right > left,
                        name + " row " + (row + 1) + " orders its images left to right");
                int leftCaption = body.indexOf(captions[index][row * 2]);
                int rightCaption = body.indexOf(captions[index][row * 2 + 1]);
                checkTrue(leftCaption >= 0 && rightCaption > leftCaption,
                        name + " row " + (row + 1) + " orders its captions left to right");
            }
            checkEquals(4, imagesInRows,
                    name + " keeps all four images inside the grid rows");
        }
    }

    /**
     * Returns the contiguous markdown table block that contains the screenshot
     * references, header and separator rows included.
     */
    private static List<String> tableBlock(String source) {
        String[] lines = source.split("\\r?\\n", -1);
        int marker = -1;
        for (int index = 0; index < lines.length; index++) {
            if (lines[index].contains("docs/screenshots/")) {
                marker = index;
                break;
            }
        }
        if (marker < 0) {
            return new ArrayList<String>();
        }
        int start = marker;
        while (start > 0 && lines[start - 1].trim().startsWith("|")) {
            start--;
        }
        int end = marker;
        while (end + 1 < lines.length && lines[end + 1].trim().startsWith("|")) {
            end++;
        }
        List<String> rows = new ArrayList<String>();
        for (int index = start; index <= end; index++) {
            rows.add(lines[index].trim());
        }
        return rows;
    }

    private static Set<String> referencedScreenshots(String source) {
        Set<String> found = new TreeSet<String>();
        String marker = "docs/screenshots/";
        int index = source.indexOf(marker);
        while (index >= 0) {
            int end = index;
            while (end < source.length() && isPathCharacter(source.charAt(end))) {
                end++;
            }
            found.add(source.substring(index, end));
            index = source.indexOf(marker, end);
        }
        return found;
    }

    private static boolean isPathCharacter(char character) {
        return (character >= 'a' && character <= 'z')
                || (character >= 'A' && character <= 'Z')
                || (character >= '0' && character <= '9')
                || character == '/' || character == '.' || character == '-'
                || character == '_';
    }

    // ------------------------------------------------------------------
    // 4. AMP / REM warning and the AS IS disclaimer
    // ------------------------------------------------------------------

    private static void testWarningAndDisclaimer() throws Exception {
        String ru = readText("README.md");
        String en = readText("README.en.md");
        String[] sources = {ru, en};
        String[] names = {"README.md", "README.en.md"};
        for (int index = 0; index < sources.length; index++) {
            String source = sources[index];
            String name = names[index];
            int warning = source.indexOf("> [!WARNING]");
            checkTrue(warning >= 0, name + " has a WARNING callout");
            int warningEnd = source.indexOf("\n\n", warning);
            checkTrue(warningEnd > warning, name + " closes the warning block");
            String block = source.substring(warning, warningEnd);
            checkTrue(block.contains("AMP / REM"),
                    name + " titles the warning with AMP / REM");
            checkTrue(block.contains("REM / AMP_POW"),
                    name + " names REM / AMP_POW inside the warning");
            checkTrue(source.contains("com.syu.ms"),
                    name + " names the FYT system service");
        }

        checkTrue(ru.contains("REM / AMP_POW"), "the Russian warning keeps the wire");
        checkTrue(en.contains("REM / AMP_POW"), "the English warning keeps the wire");
        checkTrue(ru.contains("усилител"), "the Russian warning explains amplifiers");
        checkTrue(en.toLowerCase(Locale.ROOT).contains("amplifier"),
                "the English warning explains amplifiers");
        checkTrue(ru.contains("com.syu.ms"), "the Russian warning names com.syu.ms");

        // The first-launch consent gate must be documented in both files.
        checkTrue(ru.contains("подтвердите") && ru.contains("первом запуске"),
                "the Russian README documents the first-run confirmation");
        checkTrue(en.toLowerCase(Locale.ROOT).contains("first launch"),
                "the English README documents the first-run confirmation");
        checkTrue(en.toLowerCase(Locale.ROOT).contains("confirm"),
                "the English README documents the confirmation");

        // AS IS disclaimer phrases, per language.
        String[] russianPhrases = {"AS IS", "«как есть»", "для себя",
                "без каких-либо гарантий", "не несёт ответственности",
                "не обязуется"};
        for (String phrase : russianPhrases) {
            checkTrue(ru.contains(phrase),
                    "the Russian disclaimer contains: " + phrase);
        }
        String[] englishPhrases = {"AS IS", "as is", "for himself",
                "without warranty", "accepts no responsibility",
                "no obligation"};
        for (String phrase : englishPhrases) {
            checkTrue(en.contains(phrase),
                    "the English disclaimer contains: " + phrase);
        }
    }

    // ------------------------------------------------------------------
    // 5. Version and packaging facts
    // ------------------------------------------------------------------

    private static void testFacts() throws Exception {
        String ru = readText("README.md");
        String en = readText("README.en.md");
        String[] sources = {ru, en};
        String[] names = {"README.md", "README.en.md"};
        String[] facts = {"com.aluro.fanctl", "1.0.1", "versionCode 2",
                "minSdk 29", "MIT", "INTERNET", "FYT UIS7862"};
        for (int index = 0; index < sources.length; index++) {
            for (String fact : facts) {
                checkTrue(sources[index].contains(fact),
                        names[index] + " states the fact: " + fact);
            }
            checkTrue(sources[index].contains("[![Tests]"),
                    names[index] + " keeps the tests badge");
            checkTrue(sources[index].contains("suites"),
                    names[index] + " states the real suite count");
        }
        checkTrue(ru.contains("versionCode 2"), "the Russian README pins versionCode 2");
        checkTrue(en.contains("versionCode 2"), "the English README pins versionCode 2");
    }

    // ------------------------------------------------------------------
    // 6. The icon PNG itself
    // ------------------------------------------------------------------

    private static void testIconAsset() throws Exception {
        File icon = new File(repoRoot(), ICON);
        checkTrue(icon.isFile(), "docs/assets/app-icon.png exists");
        byte[] data = Files.readAllBytes(icon.toPath());
        checkTrue(data.length > 8, "the icon is not empty");
        checkTrue(data.length < 100 * 1024, "the icon stays below 100 KB");
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
        for (int index = 0; index < signature.length; index++) {
            checkEquals(Integer.valueOf(signature[index] & 0xFF),
                    Integer.valueOf(data[index] & 0xFF),
                    "the icon has the PNG signature byte " + index);
        }

        List<String> chunks = new ArrayList<String>();
        int width = -1;
        int height = -1;
        int offset = 8;
        while (offset < data.length) {
            checkTrue(offset + 12 <= data.length, "the chunk header fits");
            int length = readInt(data, offset);
            checkTrue(length >= 0 && offset + 12 + length <= data.length,
                    "the chunk payload fits");
            String type = new String(data, offset + 4, 4,
                    StandardCharsets.US_ASCII);
            CRC32 crc = new CRC32();
            crc.update(data, offset + 4, 4 + length);
            long stored = ((long) (data[offset + 8 + length] & 0xFF) << 24)
                    | ((long) (data[offset + 9 + length] & 0xFF) << 16)
                    | ((long) (data[offset + 10 + length] & 0xFF) << 8)
                    | (long) (data[offset + 11 + length] & 0xFF);
            checkEquals(Long.valueOf(crc.getValue()), Long.valueOf(stored),
                    "chunk CRC matches: " + type);
            if ("IHDR".equals(type)) {
                width = readInt(data, offset + 8);
                height = readInt(data, offset + 12);
            }
            chunks.add(type);
            offset += 12 + length;
        }

        checkEquals(192, width, "the icon is 192 px wide");
        checkEquals(192, height, "the icon is 192 px high");
        checkEquals(Integer.valueOf(8), Integer.valueOf(data[24] & 0xFF),
                "the icon is an 8-bit PNG");
        checkEquals(Arrays.asList("IHDR", "IDAT", "IEND"), chunks,
                "the icon carries only IHDR, IDAT and IEND");
        String[] forbidden = {"tEXt", "iTXt", "zTXt", "eXIf", "iCCP", "pHYs",
                "sRGB", "gAMA"};
        for (String type : forbidden) {
            checkFalse(chunks.contains(type),
                    "the icon carries no " + type + " metadata chunk");
        }
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    // ------------------------------------------------------------------
    // 7. Repository-wide brand audit
    // ------------------------------------------------------------------

    private static void testPublicBrandAudit() throws Exception {
        List<String> candidates = gitCandidates();
        Set<String> names = new TreeSet<String>();
        int binarySkipped = 0;
        int textScanned = 0;
        for (String relative : candidates) {
            if (relative.startsWith("ROADMAP_")) {
                // Local planning notes: ignored by git and excluded explicitly.
                continue;
            }
            File file = new File(repoRoot(), relative);
            if (!file.isFile()) {
                // Unstaged deletion (README.ru.md): the index lists it, the
                // working tree has no content to scan.
                continue;
            }
            names.add(relative);
            if (isProbablyBinary(relative, file)) {
                binarySkipped++;
                continue;
            }
            textScanned++;
            String text = readText(relative);
            String lower = text.toLowerCase(Locale.ROOT);
            for (int index = 0; index < BANNED.length; index++) {
                checkFalse(lower.contains(BANNED[index].toLowerCase(Locale.ROOT)),
                        "no " + BANNED_LABELS[index] + " in " + relative);
            }
        }
        checkTrue(textScanned >= 60,
                "the brand audit scans the whole repository, not a short list");
        checkTrue(binarySkipped >= 15,
                "binary assets are filtered out of the text scan");
        checkTrue(names.size() == textScanned + binarySkipped,
                "every existing candidate is either scanned or skipped as binary");

        checkTrue(names.contains("README.md"), "the audit covers README.md");
        checkTrue(names.contains("README.en.md"),
                "the audit covers README.en.md");
        checkTrue(names.contains("tests/DocsAndBrandTest.java"),
                "the audit covers its own source");
        checkTrue(names.contains("app/src/com/aluro/fanctl/FanService.java"),
                "the audit covers the application sources");
        checkTrue(names.contains("app/res/values/strings.xml"),
                "the audit covers the string resources");
        checkFalse(names.contains("README.ru.md"),
                "the audit has no README.ru.md");
    }

    /**
     * Candidate files exactly as git sees them: tracked files plus new files
     * that are not ignored. Local roadmaps, build output and the agent
     * coordination directory are ignored by {@code .gitignore}, so they never
     * appear here.
     */
    private static List<String> gitCandidates() throws Exception {
        List<String> command = Arrays.asList("git", "-C",
                repoRoot().getAbsolutePath(), "-c", "core.quotePath=false",
                "ls-files", "--cached", "--others", "--exclude-standard");
        ProcessBuilder builder = new ProcessBuilder(command);
        Process process = builder.start();
        List<String> lines = new ArrayList<String>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) {
                    lines.add(line.replace('\\', '/'));
                }
            }
        } finally {
            reader.close();
        }
        int exit = process.waitFor();
        checkEquals(0, exit,
                "git ls-files --cached --others --exclude-standard succeeds");
        checkTrue(lines.size() >= 60, "git lists the repository files");
        return lines;
    }

    private static boolean isProbablyBinary(String relative, File file)
            throws Exception {
        String lower = relative.toLowerCase(Locale.ROOT);
        for (String extension : BINARY_EXTENSIONS) {
            if (lower.endsWith(extension)) {
                return true;
            }
        }
        byte[] data = Files.readAllBytes(file.toPath());
        int probe = Math.min(data.length, 8000);
        for (int index = 0; index < probe; index++) {
            if (data[index] == 0) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 8. The single firmware mention
    // ------------------------------------------------------------------

    private static void testFirmwareMention() throws Exception {
        String ru = readText("README.md");
        String en = readText("README.en.md");
        String word = "DUD" + "UOS";
        int russianSection = ru.indexOf(
                "## \u041d\u0430 \u0447\u0451\u043c \u0434\u0435\u043b\u0430"
                        + "\u043b\u043e\u0441\u044c \u0438 \u043f\u0440\u043e"
                        + "\u0432\u0435\u0440\u044f\u043b\u043e\u0441\u044c");
        int englishSection = en.indexOf("## Where it was built and tested");
        checkTrue(russianSection > 0, "README.md has a test-environment section");
        checkTrue(englishSection > 0,
                "README.en.md has a test-environment section");

        checkEquals(1, count(ru, word), "README.md mentions the firmware once");
        checkEquals(1, count(en, word),
                "README.en.md mentions the firmware once");
        checkTrue(ru.indexOf(word) > russianSection,
                "the Russian firmware mention is inside its section");
        checkTrue(en.indexOf(word) > englishSection,
                "the English firmware mention is inside its section");
        // The line itself must describe the test environment.
        String russianLine = lineContaining(ru, word);
        String englishLine = lineContaining(en, word);
        checkTrue(russianLine.contains("\u043f\u0440\u043e\u0448\u0438\u0432"
                        + "\u043a\u0430"),
                "the Russian mention says it is the firmware");
        checkTrue(englishLine.toLowerCase(Locale.ROOT).contains("firmware"),
                "the English mention says it is the firmware");

        // No other public text file may mention it at all.
        for (File file : publicTextFiles()) {
            String relative = relativePath(file);
            if ("README.md".equals(relative) || "README.en.md".equals(relative)) {
                continue;
            }
            String text = readText(relative);
            checkEquals(0, count(text, word),
                    "no firmware name in " + relative);
            checkEquals(0, count(text.toLowerCase(Locale.ROOT),
                            word.toLowerCase(Locale.ROOT)),
                    "no lowercase firmware name in " + relative);
        }
    }

    private static String lineContaining(String text, String needle) {
        int index = text.indexOf(needle);
        if (index < 0) {
            return "";
        }
        int start = text.lastIndexOf('\n', index) + 1;
        int end = text.indexOf('\n', index);
        if (end < 0) {
            end = text.length();
        }
        return text.substring(start, end);
    }

    // ------------------------------------------------------------------
    // 9. Relative links and image sources
    // ------------------------------------------------------------------

    private static void testRelativeLinks() throws Exception {
        Set<String> checked = new TreeSet<String>();
        for (String document : LINKED_DOCUMENTS) {
            String text = readText(document);
            String base = document.contains("/")
                    ? document.substring(0, document.lastIndexOf('/')) : "";
            for (String target : linkTargets(text)) {
                if (target.startsWith("http://")
                        || target.startsWith("https://")
                        || target.startsWith("mailto:")
                        || target.startsWith("#")) {
                    continue;
                }
                String path = target;
                int hash = path.indexOf('#');
                if (hash >= 0) {
                    path = path.substring(0, hash);
                }
                int query = path.indexOf('?');
                if (query >= 0) {
                    path = path.substring(0, query);
                }
                if (path.isEmpty()) {
                    continue;
                }
                String resolved = normalize(base.isEmpty()
                        ? path : base + "/" + path);
                checked.add(resolved);
                checkTrue(existsCaseSensitively(resolved),
                        document + " links to an existing path: " + resolved);
            }
        }
        checkTrue(checked.contains("LICENSE"),
                "LICENSE is among the checked targets");
        checkTrue(checked.contains(".gitignore"),
                ".gitignore is among the checked targets");
        checkTrue(checked.contains("docs/assets/app-icon.png"),
                "the app icon is among the checked targets");
        checkTrue(checked.size() >= 10,
                "the link audit covers the documented paths");
    }

    /** Markdown link targets and HTML src/href targets, unsorted. */
    private static Set<String> linkTargets(String text) {
        Set<String> targets = new TreeSet<String>();
        Matcher markdown = Pattern.compile("\\]\\(([^)\\s]+)\\)").matcher(text);
        while (markdown.find()) {
            targets.add(markdown.group(1));
        }
        Matcher html = Pattern.compile("(?:src|href)=\"([^\"]+)\"")
                .matcher(text);
        while (html.find()) {
            targets.add(html.group(1));
        }
        return targets;
    }

    private static String normalize(String path) {
        List<String> segments = new ArrayList<String>();
        for (String segment : path.replace('\\', '/').split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!segments.isEmpty()) {
                    segments.remove(segments.size() - 1);
                }
                continue;
            }
            segments.add(segment);
        }
        StringBuilder builder = new StringBuilder();
        for (String segment : segments) {
            if (builder.length() > 0) {
                builder.append('/');
            }
            builder.append(segment);
        }
        return builder.toString();
    }

    /**
     * Case-sensitive existence check. Windows treats {@code Readme.md} and
     * {@code README.md} as the same file, so every path segment is compared
     * against the real directory listing instead of asking the file system.
     */
    private static boolean existsCaseSensitively(String relative) {
        File current = repoRoot();
        for (String segment : relative.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                current = current.getParentFile();
                if (current == null) {
                    return false;
                }
                continue;
            }
            String[] children = current.list();
            if (children == null) {
                return false;
            }
            boolean found = false;
            for (String child : children) {
                if (child.equals(segment)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
            current = new File(current, segment);
        }
        return current.exists();
    }

    // ------------------------------------------------------------------
    // Public text set for the firmware check
    // ------------------------------------------------------------------

    /**
     * Public text files for the firmware check: the fixed list plus every
     * docs/*.md and .github/ISSUE_TEMPLATE/*.md written on the working tree.
     */
    private static List<File> publicTextFiles() {
        File root = repoRoot();
        Set<File> files = new LinkedHashSet<File>();
        for (String relative : FIXED_PUBLIC_FILES) {
            files.add(new File(root, relative));
        }
        addMarkdownFiles(files, new File(root, "docs"));
        addMarkdownFiles(files, new File(root, ".github/ISSUE_TEMPLATE"));
        return new ArrayList<File>(files);
    }

    private static void addMarkdownFiles(Set<File> files, File directory) {
        checkTrue(directory.isDirectory(),
                "directory exists: " + directory.getName());
        File[] children = directory.listFiles();
        checkTrue(children != null,
                "directory is readable: " + directory.getName());
        if (children == null) {
            return;
        }
        Arrays.sort(children);
        for (File child : children) {
            if (child.isFile()
                    && child.getName().toLowerCase(Locale.ROOT).endsWith(".md")) {
                files.add(child);
            }
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static int count(String source, String needle) {
        int total = 0;
        int index = source.indexOf(needle);
        while (index >= 0) {
            total++;
            index = source.indexOf(needle, index + needle.length());
        }
        return total;
    }

    private static String relativePath(File file) {
        String root = repoRoot().getAbsolutePath();
        String path = file.getAbsolutePath();
        if (path.startsWith(root)) {
            path = path.substring(root.length());
        }
        return path.replace('\\', '/').replaceAll("^/+", "");
    }

    private static String readText(String relative) throws Exception {
        File file = new File(repoRoot(), relative);
        if (!file.isFile()) {
            throw new AssertionError("file not found: " + relative);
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

    private static void checkEquals(Object expected, Object actual, String what) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + ": expected <" + expected
                    + "> but was <" + actual + ">");
        }
    }

    private static void checkEquals(int expected, int actual, String what) {
        checks++;
        if (expected != actual) {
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

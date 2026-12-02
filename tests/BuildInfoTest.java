import com.aluro.fanctl.BuildInfo;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.HashSet;
import java.util.Set;

/**
 * Plain-JVM test for the compile-time build identity and the Android manifest.
 *
 * <p>Runs without Android and without JUnit: {@code tests/run-tests.ps1} executes
 * {@link #main(String[])} and treats a non-zero exit code as a failure.</p>
 */
public final class BuildInfoTest {

    private static final String ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android";
    private static int checks;

    private BuildInfoTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        checkBuildInfoConstants();
        checkManifest();
        System.out.println("BuildInfoTest: " + checks + " checks passed");
    }

    private static void checkBuildInfoConstants() {
        checkEquals("com.aluro.fanctl", BuildInfo.PACKAGE_NAME, "BuildInfo.PACKAGE_NAME");
        checkEquals(Integer.valueOf(1), Integer.valueOf(BuildInfo.VERSION_CODE), "BuildInfo.VERSION_CODE");
        checkEquals("1.0.0", BuildInfo.VERSION_NAME, "BuildInfo.VERSION_NAME");
        checkEquals(Integer.valueOf(29), Integer.valueOf(BuildInfo.MIN_SDK), "BuildInfo.MIN_SDK");
        checkEquals(Integer.valueOf(29), Integer.valueOf(BuildInfo.TARGET_SDK), "BuildInfo.TARGET_SDK");
    }

    private static void checkManifest() throws Exception {
        File manifestFile = new File(repoRoot(), "app/AndroidManifest.xml");
        checkTrue(manifestFile.isFile(), "app/AndroidManifest.xml must exist");

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document = builder.parse(manifestFile);
        Element manifest = document.getDocumentElement();

        checkEquals("manifest", manifest.getTagName(), "manifest root element");
        checkEquals(BuildInfo.PACKAGE_NAME, manifest.getAttribute("package"), "manifest package");
        checkEquals(String.valueOf(BuildInfo.VERSION_CODE),
                manifest.getAttributeNS(ANDROID_NAMESPACE, "versionCode"), "manifest versionCode");
        checkEquals(BuildInfo.VERSION_NAME,
                manifest.getAttributeNS(ANDROID_NAMESPACE, "versionName"), "manifest versionName");
        checkFalse(manifest.hasAttributeNS(ANDROID_NAMESPACE, "sharedUserId"),
                "manifest must not declare sharedUserId");

        NodeList sdkNodes = document.getElementsByTagName("uses-sdk");
        checkEquals(Integer.valueOf(1), Integer.valueOf(sdkNodes.getLength()), "exactly one uses-sdk element");
        Element sdk = (Element) sdkNodes.item(0);
        checkEquals(String.valueOf(BuildInfo.MIN_SDK),
                sdk.getAttributeNS(ANDROID_NAMESPACE, "minSdkVersion"), "uses-sdk minSdkVersion");
        checkEquals(String.valueOf(BuildInfo.TARGET_SDK),
                sdk.getAttributeNS(ANDROID_NAMESPACE, "targetSdkVersion"), "uses-sdk targetSdkVersion");

        Element application = firstElement(document, "application");
        checkEqualStrings("false", application.getAttributeNS(ANDROID_NAMESPACE, "allowBackup"),
                "application allowBackup");
        checkEqualStrings("@string/app_name", application.getAttributeNS(ANDROID_NAMESPACE, "label"),
                "application label");
        checkEqualStrings("false", application.getAttributeNS(ANDROID_NAMESPACE, "supportsRtl"),
                "application supportsRtl");
        checkEqualStrings("@mipmap/ic_launcher", application.getAttributeNS(ANDROID_NAMESPACE, "icon"),
                "application icon");
        checkEqualStrings("@mipmap/ic_launcher_round",
                application.getAttributeNS(ANDROID_NAMESPACE, "roundIcon"), "application roundIcon");

        NodeList permissionNodes = document.getElementsByTagName("uses-permission");
        checkEquals(Integer.valueOf(2), Integer.valueOf(permissionNodes.getLength()),
                "exactly two uses-permission entries");
        Set<String> permissions = new HashSet<String>();
        for (int i = 0; i < permissionNodes.getLength(); i++) {
            Element permission = (Element) permissionNodes.item(i);
            permissions.add(permission.getAttributeNS(ANDROID_NAMESPACE, "name"));
        }
        checkTrue(permissions.contains("android.permission.FOREGROUND_SERVICE"),
                "FOREGROUND_SERVICE is declared");
        checkTrue(permissions.contains("android.permission.RECEIVE_BOOT_COMPLETED"),
                "RECEIVE_BOOT_COMPLETED is declared");
        checkFalse(permissions.contains("android.permission.INTERNET"), "INTERNET is not declared");
        checkFalse(permissions.contains("android.permission.ACCESS_NETWORK_STATE"),
                "ACCESS_NETWORK_STATE is not declared");
        checkFalse(permissions.contains("android.permission.ACCESS_FINE_LOCATION"),
                "ACCESS_FINE_LOCATION is not declared");
        checkFalse(permissions.contains("android.permission.ACCESS_COARSE_LOCATION"),
                "ACCESS_COARSE_LOCATION is not declared");
        checkFalse(permissions.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"),
                "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS is not declared");
    }

    private static Element firstElement(Document document, String tagName) {
        NodeList nodes = document.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) {
            throw new AssertionError("Element <" + tagName + "> not found");
        }
        Node node = nodes.item(0);
        if (!(node instanceof Element)) {
            throw new AssertionError("Element <" + tagName + "> is not an element");
        }
        return (Element) node;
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
            throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void checkEqualStrings(String expected, String actual, String what) {
        checkEquals(expected, actual, what);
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

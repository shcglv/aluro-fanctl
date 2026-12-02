import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Plain-JVM checks for the F1 resources: bilingual string parity, bundled Inter
 * fonts, adaptive icon definitions and generated PNG launcher icons.
 */
public final class ResourceAssetTest {

    private static final String ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android";
    private static int checks;

    private ResourceAssetTest() {
        // Test class.
    }

    public static void main(String[] args) throws Exception {
        File root = repoRoot();
        checkStringParity(root);
        checkFonts(root);
        checkAdaptiveIcons(root);
        checkLegacyPngs(root);
        System.out.println("ResourceAssetTest: " + checks + " checks passed");
    }

    private static void checkStringParity(File root) throws Exception {
        File enFile = new File(root, "app/res/values/strings.xml");
        File ruFile = new File(root, "app/res/values-ru/strings.xml");

        Map<String, String> en = readStrings(enFile);
        Map<String, String> ru = readStrings(ruFile);

        Set<String> enKeys = new TreeSet<String>(en.keySet());
        Set<String> ruKeys = new TreeSet<String>(ru.keySet());
        checkEquals(enKeys, ruKeys, "EN and RU string key sets");
        checkTrue(en.containsKey("app_name"), "EN app_name is present");
        checkTrue(ru.containsKey("app_name"), "RU app_name is present");
        checkEquals("Aluro Fan", en.get("app_name"), "EN app_name value");
        checkEquals("Aluro Fan", ru.get("app_name"), "RU app_name value");

        for (Map.Entry<String, String> entry : en.entrySet()) {
            checkTrue(!entry.getValue().trim().isEmpty(), "EN string is not empty: " + entry.getKey());
        }
        for (Map.Entry<String, String> entry : ru.entrySet()) {
            checkTrue(!entry.getValue().trim().isEmpty(), "RU string is not empty: " + entry.getKey());
        }
        checkTrue(containsCyrillic(ru.get("app_description")), "RU app_description is translated");
        checkFalse(ru.get("app_description").equals(en.get("app_description")),
                "RU app_description differs from EN");
    }

    private static void checkFonts(File root) {
        String[] names = {"inter_regular.ttf", "inter_semibold.ttf", "inter_bold.ttf"};
        for (String name : names) {
            File font = new File(root, "app/res/font/" + name);
            checkTrue(font.isFile(), "font exists: " + name);
            checkTrue(font.length() > 100000L, "font looks complete: " + name);
            try {
                byte[] bytes = Files.readAllBytes(font.toPath());
                int signature = ((bytes[0] & 0xFF) << 24) | ((bytes[1] & 0xFF) << 16)
                        | ((bytes[2] & 0xFF) << 8) | (bytes[3] & 0xFF);
                boolean valid = signature == 0x00010000
                        || signature == 0x4F54544F   // OTTO
                        || signature == 0x74727565   // true
                        || signature == 0x74746366;  // ttcf
                checkTrue(valid, "font has a TrueType/OpenType signature: " + name);
            } catch (IOException exception) {
                throw new AssertionError("cannot read font " + name + ": " + exception.getMessage());
            }
        }
    }

    private static void checkAdaptiveIcons(File root) throws Exception {
        String[] iconFiles = {"ic_launcher.xml", "ic_launcher_round.xml"};
        for (String iconFile : iconFiles) {
            File file = new File(root, "app/res/mipmap-anydpi-v26/" + iconFile);
            checkTrue(file.isFile(), "adaptive icon exists: " + iconFile);
            Document document = parseXml(file);
            Element rootElement = document.getDocumentElement();
            checkEquals("adaptive-icon", rootElement.getTagName(), iconFile + " root element");
            Element background = firstElement(document, "background");
            Element foreground = firstElement(document, "foreground");
            checkEquals("@drawable/ic_launcher_background",
                    background.getAttributeNS(ANDROID_NAMESPACE, "drawable"),
                    iconFile + " background reference");
            checkEquals("@drawable/ic_launcher_foreground",
                    foreground.getAttributeNS(ANDROID_NAMESPACE, "drawable"),
                    iconFile + " foreground reference");
        }

        checkVectorDrawable(new File(root, "app/res/drawable/ic_launcher_background.xml"));
        checkVectorDrawable(new File(root, "app/res/drawable/ic_launcher_foreground.xml"));
    }

    private static void checkVectorDrawable(File file) throws Exception {
        checkTrue(file.isFile(), "vector drawable exists: " + file.getName());
        Document document = parseXml(file);
        checkEquals("vector", document.getDocumentElement().getTagName(),
                file.getName() + " root element");
        NodeList paths = document.getElementsByTagName("path");
        checkTrue(paths.getLength() > 0, file.getName() + " contains path data");
    }

    private static void checkLegacyPngs(File root) throws Exception {
        String[] densities = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
        int[] sizes = {48, 72, 96, 144, 192};
        for (int i = 0; i < densities.length; i++) {
            String density = densities[i];
            int expected = sizes[i];
            checkPng(new File(root, "app/res/mipmap-" + density + "/ic_launcher.png"), expected);
            checkPng(new File(root, "app/res/mipmap-" + density + "/ic_launcher_round.png"), expected);
        }
    }

    private static void checkPng(File file, int expectedSize) throws Exception {
        checkTrue(file.isFile(), "PNG exists: " + file.getPath());
        checkTrue(file.length() > 500L, "PNG is non-trivial: " + file.getPath());
        BufferedImage image = ImageIO.read(file);
        if (image == null) {
            throw new AssertionError("PNG cannot be decoded: " + file.getPath());
        }
        checkEquals(Integer.valueOf(expectedSize), Integer.valueOf(image.getWidth()),
                file.getName() + " width");
        checkEquals(Integer.valueOf(expectedSize), Integer.valueOf(image.getHeight()),
                file.getName() + " height");
    }

    private static Map<String, String> readStrings(File file) throws Exception {
        checkTrue(file.isFile(), "strings file exists: " + file.getPath());
        byte[] bytes = Files.readAllBytes(file.toPath());
        String xml = decodeUtf8Strict(bytes, file.getName());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(Charset.forName("UTF-8"))));
        NodeList stringNodes = document.getElementsByTagName("string");
        Map<String, String> values = new LinkedHashMap<String, String>();
        for (int i = 0; i < stringNodes.getLength(); i++) {
            Node node = stringNodes.item(i);
            if (!(node instanceof Element)) {
                continue;
            }
            Element element = (Element) node;
            String name = element.getAttribute("name");
            checkTrue(!name.isEmpty(), "string has a name in " + file.getName());
            values.put(name, element.getTextContent().trim());
        }
        checkTrue(values.size() > 0, "strings file is not empty: " + file.getName());
        return values;
    }

    private static String decodeUtf8Strict(byte[] bytes, String what) {
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw new AssertionError(what + " is not valid UTF-8: " + exception.getMessage());
        }
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file);
    }

    private static Element firstElement(Document document, String tagName) {
        NodeList nodes = document.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) {
            throw new AssertionError("Element <" + tagName + "> not found");
        }
        return (Element) nodes.item(0);
    }

    private static boolean containsCyrillic(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character >= '\u0400' && character <= '\u04FF') {
                return true;
            }
        }
        return false;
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

package com.relayx.app.privacy;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.Assert.*;

/** Regression guard for the app-owned manifest and backup policy; uses no device or user data. */
public class PrivacyManifestTest {
    private static final String A = "http://schemas.android.com/apk/res/android";
    private static final Set<String> DOMAINS = new HashSet<>(Arrays.asList(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref"));

    private Element xml(String file) throws Exception {
        File main = new File("src/main");
        if (!new File(main, "AndroidManifest.xml").isFile()) main = new File("app/src/main");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new File(main, file)).getDocumentElement();
    }

    private Element only(Element root, String tag) {
        NodeList list = root.getElementsByTagName(tag);
        assertEquals(tag, 1, list.getLength());
        return (Element) list.item(0);
    }

    private void noneTransferred(Element source) {
        assertEquals(0, source.getElementsByTagName("include").getLength());
        NodeList nodes = source.getElementsByTagName("exclude");
        Set<String> actual = new HashSet<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element node = (Element) nodes.item(i);
            assertEquals(".", node.getAttribute("path"));
            assertTrue(actual.add(node.getAttribute("domain")));
        }
        assertEquals(DOMAINS, actual);
    }

    @Test public void noBackupOrCleartextAndBothPoliciesReferenced() throws Exception {
        Element app = only(xml("AndroidManifest.xml"), "application");
        assertEquals("false", app.getAttributeNS(A, "allowBackup"));
        assertEquals("false", app.getAttributeNS(A, "usesCleartextTraffic"));
        assertEquals("@xml/relayx_backup_rules", app.getAttributeNS(A, "fullBackupContent"));
        assertEquals("@xml/relayx_extraction_rules", app.getAttributeNS(A, "dataExtractionRules"));
    }

    @Test public void legacyBackupExcludesAllPrivateDomains() throws Exception {
        Element file = xml("res/xml/relayx_backup_rules.xml");
        assertEquals("full-backup-content", file.getTagName());
        noneTransferred(file);
    }

    @Test public void cloudAndPhoneMigrationHaveIndependentDenials() throws Exception {
        Element file = xml("res/xml/relayx_extraction_rules.xml");
        assertEquals("data-extraction-rules", file.getTagName());
        noneTransferred(only(file, "cloud-backup"));
        noneTransferred(only(file, "device-transfer"));
    }

    @Test public void appRequestsOnlyItsThreeScopedPermissions() throws Exception {
        NodeList nodes = xml("AndroidManifest.xml").getElementsByTagName("uses-permission");
        Set<String> allowed = new HashSet<>();
        for (int i = 0; i < nodes.getLength(); i++)
            allowed.add(((Element) nodes.item(i)).getAttributeNS(A, "name"));
        assertEquals(new HashSet<>(Arrays.asList("android.permission.INTERNET",
                "android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS")), allowed);
    }
}

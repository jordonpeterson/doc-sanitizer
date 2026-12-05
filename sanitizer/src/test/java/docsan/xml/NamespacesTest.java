package docsan.xml;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import javax.xml.XMLConstants;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

public class NamespacesTest {
    @Test
    public void scopes() {
        Namespaces ns = new Namespaces();
        Check.eq(XMLConstants.XML_NS_URI, ns.uri("xml"), "xml is always bound");
        Check.eq("", ns.uri(""), "no default namespace");
        Check.eq(null, ns.uri("p"), "undeclared");
        ns.push();
        ns.declare("p", "urn:a");
        ns.declare("", "urn:d");
        ns.push();
        ns.declare("p", "urn:b");
        Check.eq("urn:b", ns.uri("p"), "inner");
        Check.eq("urn:d", ns.uri(""), "default inherited");
        ns.pop();
        Check.eq("urn:a", ns.uri("p"), "outer again");
        ns.pop();
        Check.eq(null, ns.uri("p"), "gone");
        Check.eq("", ns.uri(""), "default gone");
    }

    @Test
    public void knownNamespaces() throws Exception {
        Check.isTrue(Namespaces.known("http://schemas.openxmlformats.org/wordprocessingml/2006/main"), "wml");
        Check.isTrue(Namespaces.known("http://schemas.openxmlformats.org/markup-compatibility/2006"), "mc");
        Check.isTrue(Namespaces.known("urn:schemas-microsoft-com:vml"), "vml");
        Check.isFalse(Namespaces.known("urn:example:invented"), "invented");
        Check.isFalse(Namespaces.known("http://schemas.openxmlformats.org/wordprocessingml/2006/main/"), "exact only");
        Set<String> lines = new HashSet<>();
        for (String line : Files.readAllLines(TestPaths.sanitizer().resolve("src/main/resources/docsan/xml/namespaces.txt"))) {
            String s = line.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            Check.eq(line, s, "no surrounding space: " + line);
            Check.isTrue(s.matches("(https?://|urn:)[A-Za-z0-9./:#_-]+"), "looks like a namespace URI: " + s);
            Check.isTrue(lines.add(s), "listed once: " + s);
        }
        Check.eq(lines, Namespaces.knownUris(), "all loaded");
    }
}

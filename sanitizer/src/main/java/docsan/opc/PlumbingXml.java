package docsan.opc;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.xml.XmlOracle;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the two package plumbing formats ({@code [Content_Types].xml} and relationships parts, ECMA-376 Part 2, 10.1
 * and 9.3): the part is checked by {@link XmlOracle} (exit 5 when it is not well-formed, or when the lossless scanner
 * and StAX disagree), its root must be {@code root}, and the children of the root that are in the same namespace are
 * returned in document order with their unqualified attributes. Everything else (comments, instructions, text,
 * elements in other namespaces, deeper elements, qualified attributes) is ignored: both formats are regenerated from
 * what is read here (CONTRACT 1.8), so nothing ignored reaches an output.
 */
final class PlumbingXml {
    /** One child of the root: its local name and its unqualified attributes, decoded. */
    record Child(String localName, Map<String, String> attributes) {
        String attr(String name) {
            return attributes.get(name);
        }
    }

    private PlumbingXml() {
    }

    /**
     * The root's children named in {@code ns}. {@code invalid} is the reason (with {@code index}) for a root other
     * than {@code {ns}root}.
     */
    static List<Child> children(byte[] part, String ns, String root, LogCode invalid, int index, Budget budget)
            throws SanitizeException {
        XmlOracle.check(part, budget);
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        List<Child> out = new ArrayList<>();
        boolean sawRoot = false;
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s)) {
                continue;
            }
            int depth = c.path().depth();
            if (depth == 1) {
                if (sawRoot || !new QName(ns, root).equals(s.name())) {
                    throw new SanitizeException(ExitCode.CORRUPT_INPUT, invalid, index);
                }
                sawRoot = true;
            } else if (depth == 2 && ns.equals(s.name().getNamespaceURI())) {
                Map<String, String> attrs = new HashMap<>();
                for (XmlToken.Attr a : s.attributes()) {
                    if (!a.declaration() && a.name().getNamespaceURI().isEmpty()) {
                        attrs.put(a.name().getLocalPart(), a.value());
                    }
                }
                out.add(new Child(s.name().getLocalPart(), attrs));
            }
        }
        if (!sawRoot) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, invalid, index);
        }
        return out;
    }

    /** {@code v} escaped for a double-quoted attribute value: markup characters and every control character. */
    static void attr(StringBuilder out, String v) {
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            switch (ch) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> {
                    if (ch < 0x20) {
                        out.append("&#x").append(Integer.toHexString(ch).toUpperCase(java.util.Locale.ROOT))
                                .append(';');
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
    }

    /**
     * Records as kept everything fixed that the package layer writes in the two plumbing formats: the declaration,
     * the namespaces, the element and attribute names, the {@code External} mode (review M3-2-a). These are the
     * vocabulary of ECMA-376 Part 2, 9.3 and 10.1.2, never input text.
     */
    static void keepFixed(docsan.leak.KeptTokens kept) {
        kept.keep(DECLARATION);
        kept.keep(ContentTypes.NS);
        kept.keep(Relationships.NS);
        kept.keep("xmlns Types Default Override Extension ContentType PartName");
        kept.keep("Relationships Relationship Id Type Target TargetMode External");
    }

    /** The declaration every regenerated plumbing part starts with, as Office writes it. */
    static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n";
}

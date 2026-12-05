package docsan.xml;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.TestPaths;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** Helpers for the XML tests. */
final class XmlKit {
    private XmlKit() {
    }

    static byte[] resource(String name) throws Exception {
        return Files.readAllBytes(TestPaths.resource("docsan/xml/" + name));
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] withBom(byte[] bom, String s, Charset cs) {
        byte[] body = s.getBytes(cs);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return out;
    }

    /** A same-length stand-in for the engine: letters move one place in their case, digits one place. */
    static String shift(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') {
                b.append((char) ('a' + (c - 'a' + 1) % 26));
            } else if (c >= 'A' && c <= 'Z') {
                b.append((char) ('A' + (c - 'A' + 1) % 26));
            } else if (c >= '0' && c <= '9') {
                b.append((char) ('0' + (c - '0' + 1) % 10));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Replaces every value (attributes other than declarations, text, comments, instruction data) by {@code f}. */
    static final class AllValues implements XmlVisitor {
        final UnaryOperator<String> f;
        final List<String> seen;

        AllValues(UnaryOperator<String> f) {
            this(f, true);
        }

        /** {@code record}: keep what was seen (false for parts too large to list). */
        AllValues(UnaryOperator<String> f, boolean record) {
            this.f = f;
            this.seen = record ? new ArrayList<>() : new java.util.AbstractList<>() {
                @Override
                public boolean add(String s) {
                    return true;
                }

                @Override
                public String get(int i) {
                    throw new IndexOutOfBoundsException();
                }

                @Override
                public int size() {
                    return 0;
                }
            };
        }

        @Override
        public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
            for (int i = 0; i < e.attributes().size(); i++) {
                XmlToken.Attr a = e.attributes().get(i);
                if (!a.declaration()) {
                    seen.add("@" + a.name().getLocalPart() + "=" + a.value());
                    edit.replaceAttr(i, f.apply(a.value()));
                }
            }
        }

        @Override
        public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) {
            seen.add("#" + path.last().getLocalPart() + "=" + t.value());
            edit.replaceText(f.apply(t.value()));
        }

        @Override
        public void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) {
            seen.add("!" + c.value());
            edit.replaceText(f.apply(c.value()));
        }

        @Override
        public void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) {
            seen.add("?" + p.target() + "=" + p.value());
            edit.replaceText(f.apply(p.value()));
        }
    }

    /** A visitor that changes nothing. */
    static class Nothing implements XmlVisitor {
        @Override
        public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
        }

        @Override
        public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) {
        }

        @Override
        public void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) {
        }

        @Override
        public void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) {
        }
    }

    /**
     * What StAX reports for {@code part}: attribute values ({@code @local=value}), text nodes inside elements
     * (coalesced, {@code #element=value}), comments and instructions, in document order.
     */
    static List<String> staxValues(byte[] part) throws Exception {
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        XMLStreamReader r = f.createXMLStreamReader(new ByteArrayInputStream(part));
        List<String> out = new ArrayList<>();
        List<String> stack = new ArrayList<>();
        while (r.hasNext()) {
            int ev = r.next();
            switch (ev) {
                case XMLStreamConstants.START_ELEMENT -> {
                    stack.add(r.getLocalName());
                    for (int i = 0; i < r.getAttributeCount(); i++) {
                        out.add("@" + r.getAttributeLocalName(i) + "=" + r.getAttributeValue(i));
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> stack.remove(stack.size() - 1);
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (!stack.isEmpty()) {
                        out.add("#" + stack.get(stack.size() - 1) + "=" + r.getText());
                    }
                }
                case XMLStreamConstants.COMMENT -> out.add("!" + r.getText());
                case XMLStreamConstants.PROCESSING_INSTRUCTION -> out.add("?" + r.getPITarget() + "=" + r.getPIData());
                default -> {
                }
            }
        }
        return out;
    }

    interface Body {
        void run() throws Exception;
    }

    /** Runs {@code body}, which must end with exit {@code code} and log code {@code reason}. */
    static void refuses(ExitCode code, LogCode reason, Body body, String what) {
        SanitizeException e = Check.fails(SanitizeException.class, body::run, what);
        Check.eq(code, e.code(), what + ": exit");
        Check.eq(reason, e.reason(), what + ": reason");
    }
}

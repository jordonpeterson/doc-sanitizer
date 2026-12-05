package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import javax.xml.XMLConstants;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static docsan.xml.XmlKit.refuses;
import static docsan.xml.XmlKit.utf8;

/** PLAN.md 6, {@code xml}: the lossless scanner. */
public class XmlScannerTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /** The spans tile the text: every character belongs to exactly one token, in order. */
    @Test
    public void spansCoverEveryCharacter() throws Exception {
        byte[] part = XmlKit.resource("sample-document.xml");
        String text = XmlScanner.decode(part).text();
        List<XmlToken> tokens = XmlScanner.scan(part);
        int at = 0;
        StringBuilder joined = new StringBuilder();
        for (XmlToken t : tokens) {
            Check.eq(at, t.start(), "contiguous at " + t);
            joined.append(text, t.start(), t.end());
            at = t.end();
        }
        Check.eq(text.length(), at, "covers the end");
        Check.eq(text, joined.toString(), "joined");
    }

    @Test
    public void tokensAndDecodedValues() throws Exception {
        List<XmlToken> tokens = XmlScanner.scan(XmlKit.resource("sample-document.xml"));
        XmlToken.Decl d = (XmlToken.Decl) tokens.get(0);
        Check.eq("1.0", d.version(), "version");
        Check.eq("UTF-8", d.encoding(), "encoding");
        Check.eq("yes", d.standalone(), "standalone");
        XmlToken.Pi pi = (XmlToken.Pi) tokens.get(2);
        Check.eq("mso-application", pi.target(), "target");
        Check.eq("progid=\"Plover.Document\"", pi.value(), "pi data");
        XmlToken.Comment c = (XmlToken.Comment) tokens.get(4);
        Check.eq(" drafted by Quillon Marbeck ", c.value(), "comment");

        List<String> texts = tokens.stream().filter(t -> t instanceof XmlToken.Text).map(t -> ((XmlToken.Text) t).value())
                .toList();
        Check.isTrue(texts.contains("Vellamore & Tisk, line one\nline two"), "CR LF normalized, &amp; decoded");
        Check.isTrue(texts.contains("Ostrel Marrow Meadow <draft> said \"hi\""), "references");
        Check.isTrue(texts.contains("Before "), "text before CDATA");
        XmlToken.CData cd = (XmlToken.CData) tokens.stream().filter(t -> t instanceof XmlToken.CData).findFirst()
                .orElseThrow();
        Check.eq("Brannock <cell> & co", cd.value(), "cdata");

        XmlToken.Start link = start(tokens, "hyperlink");
        Check.isTrue(link.empty(), "empty element");
        XmlToken.Attr tip = link.attributes().get(0);
        Check.eq("Grenwick\nPallory 'ref'", tip.value(), "&#10; is a newline, &apos;");
        Check.eq('\'', tip.quote(), "quote");
        Check.eq(new javax.xml.namespace.QName(W, "tooltip"), tip.name(), "qualified attribute");
        XmlToken.Attr note = link.attributes().get(1);
        Check.eq("tab here", note.value(), "literal tab normalized to a space");
        Check.eq("urn:example:invented", note.name().getNamespaceURI(), "prefix resolved");
        int i = tokens.indexOf(link);
        XmlToken.End end = (XmlToken.End) tokens.get(i + 1);
        Check.eq(link.end(), end.start(), "zero-width end at the tag's end");
        Check.eq(link.end(), end.end(), "zero-width end");

        XmlToken.Start t = start(tokens, "t");
        Check.eq(new javax.xml.namespace.QName(XMLConstants.XML_NS_URI, "space"), t.attributes().get(0).name(),
                "xml prefix is bound");
    }

    private static XmlToken.Start start(List<XmlToken> tokens, String local) {
        return tokens.stream().filter(t -> t instanceof XmlToken.Start s && s.name().getLocalPart().equals(local))
                .map(t -> (XmlToken.Start) t).findFirst().orElseThrow();
    }

    @Test
    public void namespaceScopes() throws Exception {
        List<XmlToken> tokens = XmlScanner.scan(utf8(
                "<a xmlns='urn:one' xmlns:p='urn:p' b='1' p:c='2'><x xmlns=''><p:y xmlns:p='urn:q'/></x><z/></a>"));
        XmlToken.Start a = (XmlToken.Start) tokens.get(0);
        Check.eq("urn:one", a.name().getNamespaceURI(), "default namespace");
        Check.eq("", a.attributes().get(2).name().getNamespaceURI(), "unprefixed attribute has no namespace");
        Check.eq("urn:p", a.attributes().get(3).name().getNamespaceURI(), "prefixed attribute");
        Check.isTrue(a.attributes().get(0).declaration(), "declaration");
        Check.eq(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, a.attributes().get(1).name().getNamespaceURI(), "xmlns ns");
        Check.eq("p", a.attributes().get(1).name().getLocalPart(), "declared prefix");
        Check.eq("", ((XmlToken.Start) tokens.get(1)).name().getNamespaceURI(), "xmlns='' undeclares");
        Check.eq("urn:q", ((XmlToken.Start) tokens.get(2)).name().getNamespaceURI(), "inner rebinding");
        Check.eq("urn:one", ((XmlToken.Start) tokens.get(5)).name().getNamespaceURI(), "scope restored");
    }

    @Test
    public void countsMatchTheOracle() throws Exception {
        byte[] part = XmlKit.resource("sample-document.xml");
        XmlScanner.Counts c = XmlScanner.check(XmlScanner.decode(part), Budget.unlimited());
        Check.eq(c, XmlOracle.count(part, Budget.unlimited()), "counts");
        Check.eq(c, XmlOracle.check(part, Budget.unlimited()), "check");
        Check.eq(3L, c.declarations(), "declarations");
    }

    @Test
    public void encodings() throws Exception {
        String doc = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><r a=\"é中\">t😀</r>";
        byte[] le = XmlKit.withBom(new byte[] {(byte) 0xFF, (byte) 0xFE}, doc, StandardCharsets.UTF_16LE);
        byte[] be = XmlKit.withBom(new byte[] {(byte) 0xFE, (byte) 0xFF}, doc, StandardCharsets.UTF_16BE);
        for (byte[] b : List.of(le, be)) {
            XmlScanner.Source s = XmlScanner.decode(b);
            Check.eq(2, s.bomLength(), "bom");
            Check.eq(doc, s.text(), "text");
            Check.eq(XmlOracle.count(b, Budget.unlimited()), XmlScanner.check(s, Budget.unlimited()), "oracle agrees");
        }
        Check.eq(XmlScanner.Form.UTF16LE, XmlScanner.decode(le).form(), "le");
        Check.eq(XmlScanner.Form.UTF16BE, XmlScanner.decode(be).form(), "be");
        byte[] noBom = doc.replace("UTF-16", "UTF-16LE").getBytes(StandardCharsets.UTF_16LE);
        Check.eq(XmlScanner.Form.UTF16LE, XmlScanner.decode(noBom).form(), "le without bom");
        byte[] u8bom = XmlKit.withBom(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, "<r/>", StandardCharsets.UTF_8);
        Check.eq(3, XmlScanner.decode(u8bom).bomLength(), "utf-8 bom");
        Check.eq(XmlScanner.Form.UTF8, XmlScanner.decode(utf8("<?xml version='1.0' encoding='utf-8'?><r/>")).form(),
                "label case");
    }

    @Test
    public void encodingRefusals() {
        refuses(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_ENCODING_UNSUPPORTED,
                () -> XmlScanner.decode("<?xml version='1.0' encoding='ISO-8859-1'?><r>é</r>"
                        .getBytes(StandardCharsets.ISO_8859_1)), "latin-1");
        refuses(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_ENCODING_UNSUPPORTED,
                () -> XmlScanner.decode(new byte[] {0, 0, (byte) 0xFE, (byte) 0xFF, 0, 0, 0, '<'}), "utf-32");
        refuses(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_VERSION_UNSUPPORTED,
                () -> XmlScanner.decode(utf8("<?xml version='1.1'?><r/>")), "xml 1.1");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_ENCODING_MISMATCH,
                () -> XmlScanner.decode(utf8("<?xml version='1.0' encoding='UTF-16'?><r/>")), "utf-8 bytes, utf-16 label");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_ENCODING_MISMATCH,
                () -> XmlScanner.decode(XmlKit.withBom(new byte[] {(byte) 0xFF, (byte) 0xFE},
                        "<?xml version='1.0' encoding='UTF-8'?><r/>", StandardCharsets.UTF_16LE)), "bom vs label");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_ENCODING_MISMATCH,
                () -> XmlScanner.decode("<?pi x?><r/>".getBytes(StandardCharsets.UTF_16LE)), "utf-16 without bom or label");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES,
                () -> XmlScanner.decode(new byte[] {'<', 'r', '>', (byte) 0xC3, 0x28, '<', '/', 'r', '>'}), "bad utf-8");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES,
                () -> XmlScanner.decode(new byte[] {'<', 'r', '>', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '<', '/', 'r', '>'}),
                "encoded surrogate");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES,
                () -> XmlScanner.decode(utf8("<r>￾</r>")), "noncharacter");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES,
                () -> XmlScanner.decode(utf8("<r>\u0001</r>")), "control character");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES,
                () -> XmlScanner.decode(new byte[] {(byte) 0xFF, (byte) 0xFE, '<', 0, 'r', 0, 0, (byte) 0xD8, '/', 0, '>', 0}),
                "lone surrogate in utf-16");
    }

    @Test
    public void doctypeRefused() {
        String laughs = "<?xml version='1.0'?><!DOCTYPE lolz [<!ENTITY lol 'lol'>"
                + "<!ENTITY lol2 '&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;'>]><lolz>&lol2;</lolz>";
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE, () -> XmlScanner.scan(utf8(laughs)), "internal subset");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE,
                () -> XmlScanner.scan(utf8("<!DOCTYPE r SYSTEM 'http://example.invalid/r.dtd'><r/>")), "external");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE,
                () -> XmlOracle.check(utf8("<!-- c --><!DOCTYPE r><r/>"), Budget.unlimited()), "after a comment");
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_MALFORMED,
                () -> XmlScanner.scan(utf8("<r><!DOCTYPE r></r>")), "inside the root");
    }

    /** Not well-formed: the scanner and StAX both refuse. Both verdicts are checked so the two cannot drift. */
    @Test
    public void malformedAsStaxSeesIt() throws Exception {
        String[] bad = {
            "", "   ", "text", "<r>", "<r></s>", "<r/><s/>", "<r/>x", "x<r/>", "&amp;<r/>", "<r>&undeclared;</r>",
            "<r>&amp</r>", "<r>&#1;</r>", "<r>&#xD800;</r>", "<r>&#x110000;</r>", "<r>&#;</r>", "<r>&#X41;</r>",
            "<r>a]]>b</r>", "<r><!-- a--b --></r>", "<r><!-- a ---></r>", "<r><?xml version='1.0'?></r>",
            "<r><?XmL x?></r>", " <?xml version='1.0'?><r/>", "<?xml version='1.0'?><?xml version='1.0'?><r/>",
            "<r a='1' a='2'/>", "<r xmlns:p='u' xmlns:q='u' p:x='1' q:x='2'/>", "<p:r/>", "<r p:a='1'/>",
            "<r xmlns:p=''/>", "<r xmlns:xml='urn:x'/>", "<r xmlns:xmlns='urn:x'/>",
            "<r xmlns:p='http://www.w3.org/XML/1998/namespace'/>", "<r xmlns='http://www.w3.org/2000/xmlns/'/>",
            "<a:b:c xmlns:a='u'/>", "<r: xmlns:r='u'/>", "<xmlns:r xmlns:xmlns='u'/>",
            "<r a='<'/>", "<r a='1'b='2'/>", "<r a=1/>", "<r a/>", "<r a='1/>", "<1r/>", "<r><![CDATA[x</r>",
            "<![CDATA[x]]><r/>", "<r><!x></r>", "<r><!-- x</r>", "<r><?pi x</r>", "<?xml version='1.0' ?><r",
            "<?xml version=\"1.0'?><r/>", "<?xml encoding='UTF-8' version='1.0'?><r/>", "<?xml version='1.0'encoding='UTF-8'?><r/>",
            "<?xml version='1.0' standalone='maybe'?><r/>", "<?xml version='2.0'?><r/>", "<?xml?><r/>",
            "<r></r >x", "<r>\u0085</r ", "<r a=' ' a='1'/>", "<r xmlns:p='u'><p:x></x></r>",
        };
        for (String s : bad) {
            byte[] b = utf8(s);
            Check.fails(SanitizeException.class, () -> XmlScanner.check(XmlScanner.decode(b), Budget.unlimited()),
                    "scanner refuses " + s);
            SanitizeException e = Check.fails(SanitizeException.class, () -> XmlOracle.count(b, Budget.unlimited()),
                    "StAX refuses " + s);
            Check.eq(ExitCode.CORRUPT_INPUT, e.code(), "StAX: exit 5 for " + s);
        }
    }

    /**
     * Where the JDK's parser is more lenient than XML 1.0 with Namespaces, the scanner refuses (it runs first), so
     * the part is refused either way.
     */
    @Test
    public void stricterThanStax() throws Exception {
        String[] lenient = {"<:r/>", "<?xml version='1.1'?><r/>"};
        for (String s : lenient) {
            byte[] b = utf8(s);
            XmlOracle.count(b, Budget.unlimited());
            Check.fails(SanitizeException.class, () -> XmlOracle.check(b, Budget.unlimited()), "refused: " + s);
        }
    }

    /** Well-formed corners: both accept and count the same. */
    @Test
    public void wellFormedAsStaxSeesIt() throws Exception {
        String[] good = {
            "<r/>", "<r></r >", "<r\n\ta = \"1\"\r\n/>", "<?xml version='1.0'?><r/>", "<?xml  version = '1.0'  encoding = 'UTF-8' ?><r/>",
            "<r><?t?></r>", "<r><?t-x data ?></r>", "<r><?a:b x?></r>", "<r>\u0085 </r>", "<r>]]&gt;</r>", "<r>]></r>",
            "<r>a]b]]c</r>", "<r><![CDATA[x]]]></r>", "<r><![CDATA[]]></r>", "<r><!----></r>", "<r><!-- - --></r>",
            "<r>&#0000065;&#x10FFFF;&#x1F600;</r>", "<r a='&#10;&#9;&#13;'/>", "<r a=\"'\" b='\"'/>", "<r>\r\r\n\n</r>",
            "<r xmlns:xml='http://www.w3.org/XML/1998/namespace' xml:lang='en'/>", "<xmlns/>", "<r xmlns:p='u' p:a='1' a='2'/>",
            "<r xmlns='u' xmlns:p='u' a='1' p:a='2'/>", "<!-- a --><?pi?>\n<r/>\n<!-- b --><?pi x?>\n",
            "<À̀·-.9/>", "<r>😀</r>",
        };
        for (String s : good) {
            byte[] b = utf8(s);
            XmlScanner.Counts c = XmlScanner.check(XmlScanner.decode(b), Budget.unlimited());
            Check.eq(c, XmlOracle.count(b, Budget.unlimited()), "counts for " + s);
        }
    }

    @Test
    public void pathDuringTheScan() throws Exception {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(utf8("<a><b/>t</a>")), Budget.unlimited());
        Check.eq(0, c.path().depth(), "before");
        c.next();
        Check.eq("a", c.path().last().getLocalPart(), "after a");
        c.next();
        Check.eq("b", c.path().last().getLocalPart(), "after b");
        Check.eq("a", c.path().parent().getLocalPart(), "parent");
        c.next();
        Check.eq("b", c.path().last().getLocalPart(), "the end of b still has b");
        XmlToken t = c.next();
        Check.isTrue(t instanceof XmlToken.Text, "text");
        Check.eq(1, c.path().depth(), "inside a");
        c.next();
        Check.isTrue(c.next() == null, "end");
        Check.eq(0, c.path().depth(), "after");
    }
}

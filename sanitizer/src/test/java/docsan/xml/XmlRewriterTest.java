package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static docsan.xml.XmlKit.refuses;
import static docsan.xml.XmlKit.utf8;

/** PLAN.md 6, {@code xml}: lossless rewriting. */
public class XmlRewriterTest {
    private static XmlRewriter.Result rewrite(byte[] part, XmlVisitor v) throws SanitizeException {
        return XmlRewriter.rewrite(part, v, Budget.unlimited());
    }

    private static String rewriteAll(String doc, UnaryOperator<String> f) throws SanitizeException {
        return new String(rewrite(utf8(doc), new XmlKit.AllValues(f)).bytes(), StandardCharsets.UTF_8);
    }

    @Test
    public void nothingChangedIsByteIdentical() throws Exception {
        byte[] part = XmlKit.resource("sample-document.xml");
        XmlRewriter.Result r = rewrite(part, new XmlKit.Nothing());
        Check.isFalse(r.changed(), "unchanged");
        Check.bytesEq(part, r.bytes(), "same bytes");
        XmlRewriter.Result same = rewrite(part, new XmlKit.AllValues(s -> s));
        Check.isFalse(same.changed(), "every value given back unchanged");
        Check.bytesEq(part, same.bytes(), "same bytes when every value is replaced by itself");
    }

    /**
     * Skeleton identity (PLAN.md 6): with every value span blanked, input and output are equal byte for byte; and
     * StAX reads exactly the values asked for.
     */
    @Test
    public void skeletonIdentity() throws Exception {
        byte[] part = XmlKit.resource("sample-document.xml");
        XmlKit.AllValues v = new XmlKit.AllValues(XmlKit::shift);
        byte[] out = rewrite(part, v).bytes();
        Check.eq(skeleton(part), skeleton(out), "markup unchanged");
        Check.eq(part.length, out.length, "same length");
        List<String> expected = new ArrayList<>();
        for (String s : XmlKit.staxValues(part)) {
            expected.add(s.charAt(0) + shiftValue(s));
        }
        Check.eq(expected, XmlKit.staxValues(out), "StAX reads the new values");
        String text = new String(out, StandardCharsets.UTF_8);
        Check.isTrue(text.contains("Wfmmbnpsf &amp; Ujtl, mjof pof\r\nmjof uxp"), "CR LF and &amp; kept as written");
        Check.isTrue(text.contains("Ptusfm &#x4E;bsspx &#78;fbepx &lt;esbgu&gt; tbje &quot;ij&quot;"),
                "changed referenced letters stay references in the same radix");
        Check.isTrue(text.contains("w:tooltip='Hsfoxjdl&#10;Qbmmpsz &apos;sfg&apos;'"), "&#10; and &apos; kept");
        Check.isTrue(text.contains("x:note=\"ubc\tifsf\""), "literal tab kept");
        Check.isTrue(text.contains("<![CDATA[Csboopdl <dfmm> & dp]]>"), "CDATA kept as a section");
    }

    /** {@code @name=value} etc. from {@link XmlKit#staxValues} with the value shifted. */
    private static String shiftValue(String s) {
        int eq = s.indexOf('=');
        if (s.charAt(0) == '!') {
            return XmlKit.shift(s.substring(1));
        }
        return s.substring(1, eq + 1) + XmlKit.shift(s.substring(eq + 1));
    }

    /** The part with every value span removed: attribute values, text inside the root, CDATA bodies, comments, PIs. */
    private static String skeleton(byte[] part) throws Exception {
        String t = XmlScanner.decode(part).text();
        StringBuilder b = new StringBuilder();
        int at = 0;
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), Budget.unlimited());
        for (XmlToken tok; (tok = c.next()) != null; ) {
            List<int[]> cut = new ArrayList<>();
            switch (tok) {
                case XmlToken.Start s -> {
                    for (XmlToken.Attr a : s.attributes()) {
                        if (!a.declaration()) {
                            cut.add(new int[] {a.valueStart(), a.valueEnd()});
                        }
                    }
                }
                case XmlToken.Text x -> {
                    if (c.path().depth() > 0) {
                        cut.add(new int[] {x.start(), x.end()});
                    }
                }
                case XmlToken.CData x -> cut.add(new int[] {x.start() + 9, x.end() - 3});
                case XmlToken.Comment x -> cut.add(new int[] {x.start() + 4, x.end() - 3});
                case XmlToken.Pi x -> cut.add(new int[] {x.start() + 2 + x.target().length(), x.end() - 2});
                default -> {
                }
            }
            for (int[] k : cut) {
                b.append(t, at, k[0]).append('|');
                at = k[1];
            }
        }
        b.append(t, at, t.length());
        return b.toString();
    }

    @Test
    public void whitespaceReferencesInAttributesAndText() throws Exception {
        Check.eq("<r a=\"q&#10;z\"/>", rewriteAll("<r a=\"x&#10;y\"/>", s -> s.replace('x', 'q').replace('y', 'z')),
                "&#10; kept");
        Check.eq("<r>xy&#13;zw</r>", rewriteAll("<r>ab&#13;cd</r>", s -> s.replace("ab", "xy").replace("cd", "zw")),
                "&#13; kept");
        Check.eq("<r a=\"&#10;&#9;&#13;\"/>", rewriteAll("<r a=\"xyz\"/>", s -> "\n\t\r"),
                "new whitespace in an attribute is written as references");
        Check.eq("<r>\n\t&#13;</r>", rewriteAll("<r>xyz</r>", s -> "\n\t\r"), "new CR in text is a reference");
        Check.eq("<r>&#13;\n</r>", rewriteAll("<r>\r\nz</r>", s -> "\r\n"), "new CR LF in text is not a line end");
    }

    @Test
    public void escapingAndQuotes() throws Exception {
        Check.eq("<r a=\"&amp;&lt;&gt;&quot;'\"/>", rewriteAll("<r a=\"abcde\"/>", s -> "&<>\"'"), "double-quoted");
        Check.eq("<r a='&amp;&lt;&gt;&quot;&apos;'/>", rewriteAll("<r a='abcde'/>", s -> "&<>\"'"), "single-quoted");
        Check.eq("<r>&amp;&lt;&gt;\"'</r>", rewriteAll("<r>abcde</r>", s -> "&<>\"'"), "text");
        Check.eq("<r>]]&gt;</r>", rewriteAll("<r>]]x</r>", s -> "]]>"), "no ]]> in text");
        Check.eq("<r a=\"longer value\"/>", rewriteAll("<r a=\"x\"/>", s -> "longer value"), "length change");
        Check.eq("<r a=\"\"/>", rewriteAll("<r a=\"x&amp;y\"/>", s -> ""), "emptied");
    }

    @Test
    public void textAcrossCdataSections() throws Exception {
        Check.eq("<r>bc<![CDATA[de]]>f</r>", rewriteAll("<r>ab<![CDATA[cd]]>e</r>", XmlKit::shift),
                "same length: each section keeps its part");
        Check.eq("<r>XYZW<![CDATA[]]></r>", rewriteAll("<r>ab<![CDATA[cd]]>e</r>", s -> "XYZW"),
                "other length: all in the first character data, sections kept empty");
        Check.eq("<r><![CDATA[XYZW]]></r>", rewriteAll("<r><![CDATA[cd]]></r>", s -> "XYZW"), "only a section: it takes the value");
        Check.eq("<r><![CDATA[]]>]]&gt;</r>", rewriteAll("<r><![CDATA[abc]]></r>", s -> "]]>"),
                "]]> cannot stand in a section: it follows it as character data");
        Check.eq("<r><![CDATA[a]]]></r>", rewriteAll("<r><![CDATA[b]]]></r>", s -> s.replace('b', 'a')),
                "a section may end with ]");
    }

    /** Review M3-1-a item 2: a value a CDATA piece cannot hold falls back to character data, never exit 70. */
    @Test
    public void cdataFallbacks() throws Exception {
        String nasty = "a\tb\nc\rd\"e'f<g>&h]]>i\r\nj \ud83d\ude00";
        for (String doc : List.of("<r>pre<![CDATA[ <b>bold</b> ]]>mid<![CDATA[x\r\ny]]>post</r>",
                "<r><![CDATA[ab]]]]><![CDATA[>cd]]></r>", "<r><![CDATA[abc]]></r>", "<r>ab<![CDATA[cde]]></r>")) {
            String old = XmlKit.staxValues(utf8(doc)).get(0).substring(3);
            StringBuilder same = new StringBuilder(old);
            same.setCharAt(old.length() - 1, '\r');
            same.setCharAt(0, ']');
            for (String nv : List.of(nasty, same.toString(), "]]>", "x]]>" + old, old.replace('b', '\r'))) {
                String out = rewriteAll(doc, s -> nv);
                Check.eq(List.of("#r=" + nv), XmlKit.staxValues(utf8(out)), doc + " -> " + nv);
            }
        }
        Check.eq("<r>ab]]&gt;<![CDATA[]]></r>", rewriteAll("<r>ab<![CDATA[cde]]></r>", s -> "ab]]>"),
                "same length, ]]> where the section was: all in the character data");
        Check.eq("<r><![CDATA[]]><![CDATA[]]>x]]&gt;</r>", rewriteAll("<r><![CDATA[ab]]]]><![CDATA[>cd]]></r>", s -> "x]]>"),
                "sections only: the value follows them as character data");
    }

    @Test
    public void commentsAndInstructions() throws Exception {
        Check.eq("<!-- Bcd --><r/>", rewriteAll("<!-- Abc --><r/>", XmlKit::shift), "comment before the root");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r><!-- abc --></r>", s -> "a--b"), "-- in a comment");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r><!--abc--></r>", s -> "ab-"), "comment ending with -");
        Check.eq("<r><?t ijou?></r>", rewriteAll("<r><?t hint?></r>", XmlKit::shift), "instruction data");
        Check.eq("<r><?t data?></r>", rewriteAll("<r><?t?></r>", s -> "data"), "data added: a space separates it");
        Check.eq("<r><?t  data?></r>", rewriteAll("<r><?t  ?></r>", s -> "data"), "space kept");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r><?t abc?></r>", s -> "a?>"), "?> in an instruction");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r><?t abc?></r>", s -> " ab"), "leading space would be lost");
    }

    @Test
    public void unwritableCharacters() {
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r>abc</r>", s -> "a\u0001c"), "control character");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r a='abc'/>", s -> "a\ud800c"), "lone surrogate");
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE,
                () -> rewriteAll("<r>abc</r>", s -> "a￾c"), "noncharacter");
    }

    @Test
    public void surrogatePairsAcrossPieces() throws Exception {
        String out = rewriteAll("<r a='ab'>xy</r>", s -> "😀");
        Check.eq("<r a='😀'>😀</r>", out, "a pair where two letters were");
        Check.eq("<r>ab</r>", rewriteAll("<r>&#x1F600;</r>", s -> "ab"), "two letters where a pair was");
        Check.eq("<r>a😀<![CDATA[]]></r>", rewriteAll("<r>ab<![CDATA[c]]></r>", s -> "a😀"),
                "a pair across a section boundary goes into the character data");
    }

    @Test
    public void utf16PartsKeepTheirEncoding() throws Exception {
        String doc = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>\r\n<r a=\"Fenwick\">Ordway été 中</r>";
        byte[][] boms = {{(byte) 0xFF, (byte) 0xFE}, {(byte) 0xFE, (byte) 0xFF}};
        Charset[] cs = {StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE};
        for (int i = 0; i < 2; i++) {
            byte[] part = XmlKit.withBom(boms[i], doc, cs[i]);
            byte[] out = rewrite(part, new XmlKit.AllValues(XmlKit::shift)).bytes();
            Check.eq(boms[i][0], out[0], "bom kept");
            Check.eq(boms[i][1], out[1], "bom kept");
            String expected = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>\r\n<r a=\"Gfoxjdl\">Psexbz éué 中</r>";
            Check.bytesEq(XmlKit.withBom(boms[i], expected, cs[i]), out, "bytes");
            Check.eq(List.of("@a=Gfoxjdl", "#r=Psexbz éué 中"), XmlKit.staxValues(out), "values");
            Check.bytesEq(part, rewrite(part, new XmlKit.Nothing()).bytes(), "identity");
        }
    }

    @Test
    public void visitorSeesPathsAndValues() throws Exception {
        List<String> seen = new ArrayList<>();
        XmlVisitor v = new XmlKit.Nothing() {
            @Override
            public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
                seen.add("start " + path.depth() + " " + path.last().getLocalPart());
            }

            @Override
            public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) {
                seen.add("text " + path.last().getLocalPart() + " " + t.value());
            }

            @Override
            public void end(XmlToken.End e, ElementPath path) {
                seen.add("end " + path.last().getLocalPart());
            }
        };
        rewrite(utf8("<a>x&amp;<![CDATA[y]]><b/>z</a>"), v);
        Check.eq(List.of("start 1 a", "text a x&y", "start 2 b", "end b", "text a z", "end a"), seen, "order");
    }

    @Test
    public void wrongEditMethodsFail() {
        XmlVisitor attrOnText = new XmlKit.Nothing() {
            @Override
            public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) {
                edit.replaceAttr(0, "x");
            }
        };
        Check.fails(IllegalStateException.class, () -> rewrite(utf8("<r>t</r>"), attrOnText), "replaceAttr on text");
        XmlVisitor textOnStart = new XmlKit.Nothing() {
            @Override
            public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
                edit.replaceText("x");
            }
        };
        Check.fails(IllegalStateException.class, () -> rewrite(utf8("<r/>"), textOnStart), "replaceText on a tag");
        XmlVisitor badIndex = new XmlKit.Nothing() {
            @Override
            public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
                edit.replaceAttr(1, "x");
            }
        };
        Check.fails(IllegalArgumentException.class, () -> rewrite(utf8("<r a='1'/>"), badIndex), "index");
    }

    /** A namespace declaration changed to a value that breaks the part: the output check catches it (exit 70). */
    @Test
    public void outputCheckCatchesBrokenOutput() {
        XmlVisitor emptyPrefix = new XmlKit.Nothing() {
            @Override
            public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
                if (!e.attributes().isEmpty()) {
                    edit.replaceAttr(0, "");
                }
            }
        };
        refuses(ExitCode.INTERNAL_ERROR, LogCode.XML_OUTPUT_CHECK,
                () -> rewrite(utf8("<p:r xmlns:p='urn:x'/>"), emptyPrefix), "xmlns:p=''");
    }

    @Test
    public void malformedInputIsRefusedBeforeTheVisitor() {
        List<String> calls = new ArrayList<>();
        XmlVisitor v = new XmlKit.Nothing() {
            @Override
            public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
                calls.add("start");
            }
        };
        refuses(ExitCode.CORRUPT_INPUT, LogCode.XML_MALFORMED, () -> rewrite(utf8("<r><s/></r><t/>"), v), "two roots");
        Check.eq(List.of(), calls, "visitor never called");
    }
}

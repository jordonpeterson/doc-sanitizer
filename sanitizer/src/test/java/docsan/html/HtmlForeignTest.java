package docsan.html;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.css.CssRewriter;
import docsan.css.CssVocabulary;
import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** M6-3: foreign content in the tokenizer, the SVG and MathML tables, Office class names and SVG data. Invented words. */
public class HtmlForeignTest {
    /** One line per event that foreign content changes: start tags with their namespace, CDATA, raw and RCDATA bodies. */
    private static List<String> events(String s) throws SanitizeException {
        List<String> out = new ArrayList<>();
        HtmlTokenizer.run(s, 0, s.length(), new HtmlTokenizer.Sink() {
            @Override
            public void text(int from, int to) {
                out.add("text:" + s.substring(from, to));
            }

            @Override
            public void cdata(int from, int to) {
                out.add("cdata:" + s.substring(from, to));
            }

            @Override
            public void rcdata(int from, int to, String element) {
                out.add("rcdata/" + element + ":" + s.substring(from, to));
            }

            @Override
            public void rawText(int from, int to, String element) {
                out.add("raw/" + element + ":" + s.substring(from, to));
            }

            @Override
            public void startTag(HtmlTokenizer.Tag t) {
                out.add("start:" + t.ns() + ":" + t.name(s));
            }

            @Override
            public void endTag(HtmlTokenizer.Tag t) {
                out.add("end:" + t.ns() + ":" + t.name(s));
            }

            @Override
            public void comment(int from, int to) {
                out.add("comment");
            }

            @Override
            public void doctype(int from, int to) {
                out.add("doctype");
            }

            @Override
            public void bogus(int from, int to, String opening) {
                out.add("bogus" + opening + ":" + s.substring(from, to));
            }

            @Override
            public void ignored(int from, int to) {
                out.add("ignored");
            }
        });
        return out;
    }

    @Test
    public void svgAndMathAreForeignContent() throws Exception {
        Check.eq(List.of("start:HTML:p", "start:SVG:svg", "start:SVG:rect", "end:SVG:rect", "end:SVG:svg", "start:HTML:b"),
                events("<p><svg><rect></rect></svg><b>"), "svg");
        Check.eq(List.of("start:MATH:math", "start:MATH:mi", "text:x", "end:MATH:mi", "end:MATH:math"),
                events("<math><mi>x</mi></math>"), "mathml");
    }

    @Test
    public void cdataIsTextInForeignContentAndABogusCommentElsewhere() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:text", "cdata:a<b>c", "end:SVG:text", "end:SVG:svg"),
                events("<svg><text><![CDATA[a<b>c]]></text></svg>"), "in svg");
        Check.eq(List.of("start:HTML:p", "bogus<!:[CDATA[quillborne]]", "end:HTML:p"),
                events("<p><![CDATA[quillborne]]></p>"), "in html");
    }

    @Test
    public void integrationPointsReturnToHtml() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:HTML:p", "start:HTML:b", "end:HTML:b", "end:HTML:p"),
                events("<svg><foreignObject><p><b></b></p>"), "foreignObject holds html");
        // An svg title is an element of its own, not RCDATA: markup inside it is markup.
        // review M6-3-a F1: with an HTML b open in it, </title> is processed by the HTML rules and ignored (the svg
        // title is a special element): it stays open, and the end tag is HTML
        Check.eq(List.of("start:SVG:svg", "start:SVG:title", "start:HTML:b", "end:HTML:title"),
                events("<svg><title><b></title>"), "title in svg");
        Check.eq(List.of("start:SVG:svg", "start:SVG:title", "start:HTML:b", "end:HTML:b", "end:SVG:title"),
                events("<svg><title><b></b></title>"), "closed in order");
        Check.eq(List.of("start:HTML:title", "rcdata/title:<b>", "end:HTML:title"), events("<title><b></title>"), "title in html");
    }

    @Test
    public void aBreakoutTagEndsForeignContent() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:HTML:div", "start:HTML:rect"), events("<svg><div><rect>"),
                "a div is html and so is what follows it");
    }

    @Test
    public void styleInSvgIsRawTextToo() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:style", "raw/style:a<b{}", "end:SVG:style"),
                events("<svg><style>a<b{}</style>"), "raw text");
    }

    // ---- the tables -------------------------------------------------------------------------------------------------

    private static final AttrPolicy P = AttrPolicy.standard();

    @Test
    public void foreignElementsAreAClosedList() {
        for (String e : new String[] {"svg", "rect", "path", "text", "tspan", "g", "defs", "lineargradient", "fegaussianblur",
            "foreignobject", "style", "title", "desc", "metadata", "use", "a"}) {
            Check.isTrue(P.element(HtmlTokenizer.Ns.SVG, e), "svg " + e);
        }
        for (String e : new String[] {"math", "mi", "mn", "mo", "mfrac", "msqrt", "mtable", "semantics", "annotation-xml"}) {
            Check.isTrue(P.element(HtmlTokenizer.Ns.MATH, e), "math " + e);
        }
        Check.isFalse(P.element(HtmlTokenizer.Ns.SVG, "quillborne"), "unknown svg element");
        Check.isFalse(P.element(HtmlTokenizer.Ns.SVG, "mi"), "a math element is no svg element");
        Check.isFalse(P.element(HtmlTokenizer.Ns.MATH, "rect"), "an svg element is no math element");
        Check.isFalse(P.element("rect"), "and neither is an html element");
        Check.isFalse(P.element("svg:rect"), "no tag name is spelled with the namespace key");
    }

    @Test
    public void foreignAttributesAreReadByTheirClass() {
        Object[][] cases = {{"rect", "fill", "CSSVALUE"}, {"path", "d", "PATH"}, {"polygon", "points", "NUMBERS"},
            {"a", "xlink:href", "URL"}, {"a", "href", "URL"}, {"svg", "xmlns", "NAMESPACE"}, {"svg", "xmlns:xlink", "NAMESPACE"},
            {"g", "id", "NAME"}, {"g", "class", "NAME"}, {"g", "style", "STYLE"}, {"g", "onclick", "SCRIPT"}, {"g", "aria-label", "TEXT"},
            {"use", "xlink:show", "ENUM"}};
        for (Object[] c : cases) {
            AttrPolicy.Rule r = P.rule(HtmlTokenizer.Ns.SVG, (String) c[0], (String) c[1]);
            Check.isTrue(r != null, c[0] + " " + c[1] + " has a rule");
            Check.eq(c[2], r.cls().name(), c[0] + " " + c[1]);
        }
        Check.isTrue(P.rule(HtmlTokenizer.Ns.SVG, "rect", "quillborne") == null, "unknown attribute");
        Check.isTrue(P.rule(HtmlTokenizer.Ns.SVG, "rect", "href") != null, "href");
        Check.isTrue(P.rule(HtmlTokenizer.Ns.SVG, "rect", "src") == null, "an html attribute that svg does not have");
        Check.eq("CSSVALUE", P.rule(HtmlTokenizer.Ns.MATH, "mi", "mathcolor").cls().name(), "mathml");
        Check.eq("TEXT", P.rule(HtmlTokenizer.Ns.MATH, "math", "alttext").cls().name(), "alttext is text");
        Check.isTrue(P.rule(HtmlTokenizer.Ns.MATH, "mi", "quillborne") == null, "unknown mathml attribute");
    }

    @Test
    public void officeNamesAndNamespaces() {
        Check.isTrue(P.officeElement("o:p", false), "o:p anywhere");
        // review M6-3-b judgement 7: VML only inside a conditional comment, where Office writes it
        Check.isFalse(P.officeElement("v:shape", false), "vml outside a conditional comment");
        Check.isTrue(P.officeElement("v:shape", true), "vml inside one");
        Check.isFalse(P.officeElement("x:clientdata", false) || P.officeElement("w10:wrap", false), "x: and w10: outside");
        Check.isFalse(P.officeElement("w:worddocument", false), "an island element outside a conditional comment");
        Check.isTrue(P.officeElement("w:worddocument", true), "an island element inside one");
        Check.isFalse(P.officeElement("o:quillborne", true), "an unlisted name");
        Check.isTrue(P.xmlnsKnown("urn:schemas-microsoft-com:office:office"), "office");
        Check.isTrue(P.xmlnsKnown("http://www.w3.org/TR/REC-html40"), "html 4");
        Check.isFalse(P.xmlnsKnown("urn:quillborne:vantreck"), "unknown");
        Check.isTrue(P.officeRule("style") == AttrPolicy.Cls.STYLE, "style of an office element");
        Check.isTrue(P.officeRule("quillborne") == null, "unknown attribute of an office element");
    }

    @Test
    public void selectorsKnowTheNamesOfEveryTable() {
        for (String e : new String[] {"p", "rect", "mi", "foreignobject"}) {
            Check.isTrue(P.elementKnown(e), e);
        }
        Check.isFalse(P.elementKnown("quillborne"), "unknown");
        Check.isTrue(P.attributeKnown("href") && P.attributeKnown("viewbox"), "attribute names");
        Check.isFalse(P.attributeKnown("quillborne"), "unknown attribute");
    }

    // ---- Office class names -----------------------------------------------------------------------------------------

    @Test
    public void onlyOfficesOwnClassNamesAreKept() {
        for (String c : new String[] {"MsoNormal", "MsoHeading1", "MsoListParagraph", "MsoTableGrid", "MsoToc1", "MsoHeader",
            "MsoCommentText", "WordSection1", "WordSection12", "xl65", "xl1234", "style0", "style21"}) {
            Check.isTrue(MsoClasses.known(c), c);
        }
        for (String c : new String[] {"msonormal", "MsoQuillborne", "Mso", "MsoNormal2", "WordSection", "WordSection12345", "xl",
            "xl12345", "style", "Quillborne", "", "MsoNormal ", "quillborne"}) {
            Check.isFalse(MsoClasses.known(c), "'" + c + "'");
        }
    }

    // ---- SVG data -----------------------------------------------------------------------------------------------------

    private static String data(boolean path, String in) {
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("svg data".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText("quillborne vantreck"));
        CssRewriter css = new CssRewriter(engine, new KeptTokens(), CssVocabulary.standard(), new CssRewriter.Env() {
            @Override
            public String url(String decoded) {
                return decoded;
            }

            @Override
            public String className(String decoded) {
                return decoded;
            }

            @Override
            public boolean element(String lower) {
                return false;
            }

            @Override
            public boolean attribute(String lower) {
                return false;
            }

            @Override
            public boolean charset(String label) {
                return false;
            }
        }, Budget.unlimited());
        return path ? SvgData.path(in, css, engine) : SvgData.numbers(in, css, engine);
    }

    @Test
    public void pathDataKeepsItsCommandsAndShortNumbers() {
        for (String d : new String[] {"M10 10 L 90.5 20 C 1 2, 3 4, 5 6 z", "m-1.5-2.5l.5.5z", "M1e2,2E-1 h3", "M0 0H10V10Z", "M 1,2 3,4"}) {
            Check.eq(d, data(true, d), "kept as written");
        }
    }

    @Test
    public void pathDataScramblesWhatIsNotPathData() {
        // review M6-3-b F4: a value that is not path data is not kept in part; null tells the caller to scramble it whole
        Check.eq(null, data(true, "M10 quillborne vantreck 20 L 5 5"), "words in path data");
        String big = data(true, "M12345678 1.23456789");
        Check.isFalse(big.contains("12345678") || big.contains("23456789"), "numbers beyond the bound: " + big);
        Check.isTrue(big.startsWith("M") && big.contains("."), "structure stays: " + big);
    }

    @Test
    public void numberListsKeepOnlyNumbers() {
        Check.eq("10,10 20,20 30,10", data(false, "10,10 20,20 30,10"), "points");
        Check.eq("0;0.5;1", data(false, "0;0.5;1"), "punctuation between numbers is text that has nothing to scramble");
        Check.eq(null, data(false, "1 2 quillborne 3"), "a word in a number list: scrambled whole by the caller");
        Check.eq(null, data(false, "M 1 2"), "a command letter is no part of a number list");
    }
}

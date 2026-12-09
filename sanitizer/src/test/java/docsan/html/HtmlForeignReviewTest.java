package docsan.html;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.css.CssRewriter;
import docsan.css.CssVocabulary;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Review M6-3-a/b round 1: how the tokenizer leaves foreign content (WHATWG 13.2.6.5), the bodies of foreign
 * {@code style} and {@code script}, the strict grammars of SVG data, and the cost of deep foreign content.
 */
public class HtmlForeignReviewTest {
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
            public void foreignBody(int from, int to, String element) {
                out.add("foreign/" + element + ":" + s.substring(from, to));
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

    private static void unresolved(String s) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> events(s), "unresolved: " + s);
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6 for " + s);
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "log code for " + s);
    }

    @Test
    public void pAndBrEndTagsLeaveForeignContent() throws Exception {
        Check.eq(List.of("start:SVG:svg", "end:HTML:p", "start:HTML:title", "rcdata/title:<b>x</b>", "end:HTML:title"),
                events("<svg></p><title><b>x</b></title>"), "</p>");
        Check.eq(List.of("start:SVG:svg", "start:SVG:g", "end:HTML:br", "start:HTML:title", "rcdata/title:x", "end:HTML:title"),
                events("<svg><g></br><title>x</title>"), "</br>");
        // inside an integration point the pop stops at the integration point
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:SVG:svg", "start:SVG:g", "end:HTML:p",
            "start:HTML:title", "rcdata/title:x", "end:HTML:title"), events("<svg><foreignObject><svg><g></p><title>x</title>"),
                "pops to foreignObject");
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:HTML:g", "end:HTML:p"),
                events("<svg><foreignObject><g></p>"), "a g among foreignObject's children is an HTML element");
    }

    @Test
    public void anEndTagThatReachesHtmlIsUnresolved() {
        unresolved("<div><svg></div><title>x</title>");
        unresolved("<table><tr><td><svg></td></tr></table>");
        unresolved("<svg><a></b>");
        unresolved("<svg><g><foreignObject><div><svg><rect></foreignObject>");
    }

    @Test
    public void anEndTagThatNamesAnOpenForeignElementClosesUpToIt() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:g", "start:SVG:a", "end:SVG:g", "start:SVG:rect"),
                events("<svg><g><a></g><rect>"), "closes a and g");
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:SVG:svg", "start:SVG:g", "end:SVG:foreignobject",
            "start:SVG:title", "start:HTML:b"), events("<svg><foreignObject><svg><g></foreignObject><title><b>"),
                "an svg directly in a foreignObject is closed with it");
    }

    @Test
    public void endTagsAmongTheHtmlChildrenOfAnIntegrationPointFollowHtmlRules() throws Exception {
        // </g> is ignored (a browser stops at the div, a special element): the title is HTML.
        Check.eq(List.of("start:SVG:svg", "start:SVG:g", "start:SVG:foreignobject", "start:HTML:div", "end:HTML:g",
            "start:HTML:title", "rcdata/title:x", "end:HTML:title"),
                events("<svg><g><foreignObject><div></g><title>x</title>"), "ignored end tag");
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:HTML:div", "start:HTML:p", "text:x",
            "end:HTML:div", "end:SVG:foreignobject", "start:SVG:title", "start:HTML:b"),
                events("<svg><foreignObject><div><p>x</div></foreignObject><title><b>"), "implied end tags");
        unresolved("<svg><foreignObject><b><p>x</b>");
        unresolved("<svg><foreignObject><table>");
        unresolved("<svg><foreignObject><div></template>");
        unresolved("<svg><foreignObject><span><b>x</span>");
    }

    @Test
    public void cdataFollowsTheAdjustedCurrentNode() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:title", "cdata:x"), events("<svg><title><![CDATA[x]]>"),
                "an svg title with no html child is foreign");
        Check.eq(List.of("start:SVG:svg", "start:SVG:foreignobject", "start:HTML:p", "bogus<!:[CDATA[x]]"),
                events("<svg><foreignObject><p><![CDATA[x]]>"), "inside an html child it is a bogus comment");
    }

    @Test
    public void mathAndAnnotationXml() throws Exception {
        Check.eq(List.of("start:MATH:math", "start:MATH:mi", "start:MATH:mglyph", "end:MATH:mglyph"),
                events("<math><mi><mglyph></mglyph>"), "mglyph stays MathML");
        Check.eq(List.of("start:MATH:math", "start:MATH:mi", "start:HTML:b"), events("<math><mi><b>"), "html in mi");
        Check.eq(List.of("start:MATH:math", "start:MATH:annotation-xml", "start:SVG:svg", "start:SVG:rect"),
                events("<math><annotation-xml><svg><rect>"), "svg in annotation-xml is svg");
    }

    @Test
    public void foreignStyleAndScriptBodiesAreReadAsABrowserDoes() throws Exception {
        Check.eq(List.of("start:SVG:svg", "start:SVG:style", "foreign/style:<![CDATA[a{content:\"</style>\"}]]>",
            "end:SVG:style", "end:SVG:svg"), events("<svg><style><![CDATA[a{content:\"</style>\"}]]></style></svg>"),
                "a CDATA section hides an end tag");
        Check.eq(List.of("start:SVG:svg", "start:SVG:script", "start:SVG:text", "text:x"), events("<svg><script/><text>x"),
                "a self-closing svg script has no body");
        Check.eq(List.of("start:HTML:script", "raw/script:a", "end:HTML:script"), events("<script/>a</script>"),
                "an html script ignores the flag");
    }

    @Test
    public void deepForeignContentIsLinear() throws Exception {
        int n = 100_000;
        String a = "<svg>" + "<g>".repeat(n) + "</g>".repeat(n) + "</svg>";
        long t0 = System.nanoTime();
        Check.eq(2 * n + 2, events(a).size(), "events");
        String b = "<svg><foreignObject>" + "<div>".repeat(n) + "</a>".repeat(n);
        Check.eq(2 * n + 2, events(b).size(), "events");
        String c = "<svg><foreignObject>" + "<span>".repeat(n) + "<li>".repeat(10) + "<p>".repeat(n);
        events(c);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < 20_000, "linear: " + ms + " ms");
    }

    // ---- SVG data grammars ------------------------------------------------------------------------------------------

    private static final ScrambleEngine ENGINE = new ScrambleEngine(
            RunKey.fromSeed("svg data review".getBytes(StandardCharsets.US_ASCII)), AvoidSet.ofText("smith thomas mascha"));
    private static final CssRewriter CSS = new CssRewriter(ENGINE, new KeptTokens(), CssVocabulary.standard(),
            new CssRewriter.Env() {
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

    @Test
    public void pathDataFollowsTheGrammarOrIsText() {
        for (String d : new String[] {"M10 10 L 90.5 20 C 1 2, 3 4, 5 6 z", "m-1.5-2.5l.5.5z", "M1e2,2E-1 h3", "M0 0H10V10Z",
            "M 1,2 3,4", "M0 0 a25,25 -30 0,1 50,-25", "M0 0a1 1 0 0010 10", "M0 0 Q1 2 3 4 T5 6 S1 2 3 4", ""}) {
            Check.eq(d, SvgData.path(d, CSS, ENGINE), "kept: " + d);
        }
        for (String d : new String[] {"M0 0 Smith Thomas", "M0 0 Mascha", "Mascha", "L 1 2", "M1", "M1 2 C 1 2 3",
            "M0 0 A1 1 0 2 0 1 1", "M0 0 z 5", "M0 0 x"}) {
            Check.eq(null, SvgData.path(d, CSS, ENGINE), "not path data: " + d);
        }
    }

    @Test
    public void numberListsTransformsAndViewBoxesFollowTheirGrammar() {
        Check.eq("10,10 20,20 30,10", SvgData.numbers("10,10 20,20 30,10", CSS, ENGINE), "points");
        Check.eq("0;0.5;1", SvgData.numbers("0;0.5;1", CSS, ENGINE), "a semicolon list");
        Check.eq("0 0 1 1; 0 .5 .5 1", SvgData.numbers("0 0 1 1; 0 .5 .5 1", CSS, ENGINE), "keySplines");
        Check.eq(null, SvgData.numbers("1 2 smith 3", CSS, ENGINE), "a word");
        Check.eq(null, SvgData.numbers("M 1 2", CSS, ENGINE), "a command letter");
        Check.eq(null, SvgData.numbers("red;blue", CSS, ENGINE), "colours");
        Check.eq("translate(10, 20) rotate(45) scale(2)", SvgData.transform("translate(10, 20) rotate(45) scale(2)", CSS, ENGINE),
                "a transform list");
        Check.eq("matrix(1 0 0 1 0 0),skewX(5)", SvgData.transform("matrix(1 0 0 1 0 0),skewX(5)", CSS, ENGINE), "comma");
        Check.eq(null, SvgData.transform("smith(1)", CSS, ENGINE), "an unknown function");
        Check.eq(null, SvgData.transform("rotate(smith)", CSS, ENGINE), "a word inside");
        Check.eq(null, SvgData.transform("rotate(1 2)", CSS, ENGINE), "a wrong number of arguments");
    }
}

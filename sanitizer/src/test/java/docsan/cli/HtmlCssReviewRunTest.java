package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review M6-3-a/b round 1: the repros of both reports, end to end. Every word is invented; {@code quillborne} and the
 * long numbers stand for content that must not survive.
 */
public class HtmlCssReviewRunTest {
    private static String page(String body) {
        return "<!DOCTYPE html><html><head><title>t</title></head><body>" + body + "</body></html>";
    }

    private static String sanitize(String html) throws Exception {
        return sanitize(html.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private static String sanitize(byte[] in, Charset cs) throws Exception {
        try (Sandbox s = new Sandbox("a.html", in)) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Check.eq("", r.stderr(), "nothing logged");
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), cs);
        }
    }

    private static String refused(String html, int exit, String code) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(exit, r.exit(), "exit for " + html + "; log " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: " + code), "log " + code + " for " + html + ": " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output for " + html);
            Check.isFalse(r.stderr().toLowerCase(Locale.ROOT).contains("quillborne"), "no content in the log");
            return r.stderr();
        }
    }

    private static void absent(String out, String... words) {
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : words) {
            Check.isFalse(low.contains(w.toLowerCase(Locale.ROOT)), w + " survives in " + out);
        }
    }

    private static String styleBody(String out) {
        Matcher m = Pattern.compile("<style>(.*?)</style>", Pattern.DOTALL).matcher(out);
        Check.isTrue(m.find(), "a style element in " + out);
        return m.group(1);
    }

    // ---- a-F1: leaving foreign content ----------------------------------------------------------------------------------

    @Test
    public void endTagsThatLeaveForeignContentAreFollowed() throws Exception {
        // </p> and </br> leave svg: the title after them is HTML, RCDATA, so markup inside it is refused like any RCDATA.
        refused(page("<svg></p><title><p data-zork987654321=\"1\">x</p></title></svg>"), 6, "E0610");
        refused(page("<svg></br><title><p data-zork987654321=\"1\">x</p></title></svg>"), 6, "E0610");
        // and text in it is scrambled as the text it is
        String out = sanitize(page("<svg></p><title>quillborne vantreck</title></svg>"));
        absent(out, "quillborne", "vantreck");
    }

    @Test
    public void anEndTagThatCannotBeResolvedIsRefused() throws Exception {
        refused(page("<div><svg></div><title><p data-zork987654321=\"1\">x</p></title>"), 6, "E0610 0 8");
        refused(page("<table><tr><td><svg></td></tr></table><title><b xmlns:zorkprefix987654321=\"\">x</b></title>"), 6,
                "E0610 0 8");
        refused(page("<svg><a></b></a></svg><p>quillborne</p>"), 6, "E0610 0 8");
        refused(page("<svg><foreignObject><table><tr><td>quillborne</td></tr></table></foreignObject></svg>"), 6,
                "E0610 0 8");
    }

    @Test
    public void anEndTagInsideAnIntegrationPointDoesNotCloseForeignElements() throws Exception {
        // </g> among foreignObject's HTML children is ignored by a browser: the title after it is HTML (RCDATA).
        refused(page("<svg><g><foreignObject><div></g><title><p data-zork987654321=\"1\">x</p></title></div></svg>"), 6,
                "E06");
    }

    @Test
    public void wellFormedForeignContentStillRuns() throws Exception {
        String out = sanitize(page("<svg><g><foreignObject><div><p>quillborne</div></foreignObject>"
                + "<title>vantreck</title></g></svg><p>marrowpins</p>"));
        absent(out, "quillborne", "vantreck", "marrowpins");
        Check.isTrue(out.contains("<svg><g><foreignObject><div><p>"), out);
    }

    // ---- b-F1: escapes written back as markup ---------------------------------------------------------------------------

    @Test
    public void decodedEscapesNeverBecomeMarkup() throws Exception {
        String out = sanitize(page("<svg><style>a{content:\"\\3c b\\3e Quillborne\\3c/b\\3e\"}</style><rect/></svg>"));
        String body = styleBody(out);
        Check.isFalse(body.contains("<") || body.contains(">"), "no markup character in an svg style: " + body);
        Check.isTrue(body.contains("\\3c ") && body.contains("\\3e "), "written as escapes with their space: " + body);
        String id = styleBody(sanitize(page("<svg><style>#\\3c b{fill:red}</style><rect/></svg>")));
        Check.isFalse(id.contains("<"), "an identifier: " + id);
        String cdata = sanitize(page("<svg><style><![CDATA[a{content:\"\\5d\\5d\\3e\"}]]></style><rect/></svg>"));
        Check.eq(1, cdata.split(Pattern.quote("]]>"), -1).length - 1, "one end of the CDATA section: " + cdata);
        String html = styleBody(sanitize(page("<style>a{content:\"\\3c/script\\3e\"} b{content:\"\\26 \\3c!--\"}</style>")));
        Check.isFalse(html.contains("</") || html.contains("<!--") || html.contains("&"), "an html style: " + html);
    }

    // ---- b-F4: path data ------------------------------------------------------------------------------------------------

    @Test
    public void pathDataThatIsNotPathDataIsScrambledWhole() throws Exception {
        String out = sanitize(page("<svg><path d=\"M0 0 Smith Thomas Quillborne\"/></svg>"));
        absent(out, "mith", "homas", "uillborne", "smdth", "Thwmas");
        Check.isFalse(out.contains("d=\"M0 0 S"), "the command letters inside words are not kept: " + out);
        for (String w : new String[] {"Mascha", "Hammaz"}) {
            String o = sanitize(page("<svg><path d=\"M0 0 " + w + "\"/></svg>"));
            absent(o, w);
        }
        String ok = sanitize(page("<svg><path d=\"M10 10 L 90.5 20 C 1 2, 3 4, 5 6 z\"/></svg>"));
        Check.isTrue(ok.contains("d=\"M10 10 L 90.5 20 C 1 2, 3 4, 5 6 z\""), ok);
        for (String[] a : new String[][] {{"points", "10,10 Quillborne"}, {"viewBox", "0 0 Quillborne 10"},
            {"transform", "rotate(Quillborne)"}, {"transform", "quillborne(1)"}}) {
            String o = sanitize(page("<svg><polygon " + a[0] + "=\"" + a[1] + "\"/></svg>"));
            absent(o, "quillborne");
        }
        String tr = sanitize(page("<svg><g transform=\"translate(10, 20) rotate(45) scale(2)\"><rect/></g></svg>"));
        Check.isTrue(tr.contains("transform=\"translate(10, 20) rotate(45) scale(2)\""), tr);
        String an = sanitize(page("<svg><animate values=\"0;1;0\" keyTimes=\"0; 0.5; 1\" keySplines=\"0 0 1 1;0 0 1 1\"/></svg>"));
        Check.isTrue(an.contains("values=\"0;1;0\" keyTimes=\"0; 0.5; 1\" keySplines=\"0 0 1 1;0 0 1 1\""), an);
        String vals = sanitize(page("<svg><animate values=\"red;Quillborne\"/></svg>"));
        absent(vals, "quillborne");
    }

    // ---- b-F2, b-F7: tokens keep their frame ----------------------------------------------------------------------------

    @Test
    public void aBadUrlStaysABadUrl() throws Exception {
        String body = styleBody(sanitize(page("<style>a{background:url(Quillborne(y)} p{color:red} div{color:blue}</style>")));
        absent(body, "quillborne");
        Check.isTrue(body.startsWith("a{background:url("), body);
        Check.isTrue(body.endsWith(")} p{color:red} div{color:blue}"), "the rules after it stay rules: " + body);
        String range = styleBody(sanitize(page("<style>@font-face{unicode-range:U+ABCDEF}</style>")));
        Check.isTrue(Pattern.compile("unicode-range:U\\+[0-9A-Fa-f]{6}}").matcher(range).find(), range);
        String eof = sanitize(page("<p style=\"background:url(quillborne\">x</p>"));
        Check.isTrue(Pattern.compile("style=\"background:url\\([^)\"]*\"").matcher(eof).find(),
                "an unterminated url( gains no closer: " + eof);
    }

    // ---- a-F2: kinds that are not built ---------------------------------------------------------------------------------

    @Test
    public void base64FormulaAndFieldKindsAreNotBuilt() throws Exception {
        String cc = "<!--[if gte vml 1]>%s<![endif]-->";
        refused(page(String.format(cc, "<v:shape o:gfxdata=\"cXVpbGxib3JuZQ==\"></v:shape>")), 70, "E7014");
        refused(page(String.format(cc, "<v:shape><x:ClientData><x:FmlaLink>quillborne!A1</x:FmlaLink></x:ClientData></v:shape>")),
                70, "E7014");
        refused(page(String.format(cc, "<o:FieldCodes>HYPERLINK quillborne</o:FieldCodes>")), 70, "E7014");
    }

    // ---- b-F6: data: in @import -----------------------------------------------------------------------------------------

    @Test
    public void aDataUrlInAnImportIsSanitized() throws Exception {
        // M6-4 built data: URLs: the style sheet of an @import is rewritten like any other, a text payload scrambled.
        for (String css : new String[] {"<style>@import url(data:text/css,.quillborne{color:red});</style>",
            "<style>@import \"data:text/css,.quillborne{color:red}\";</style>",
            "<style>@import url(x.css) supports(background:url(data:,quillborne));</style>"}) {
            String out = sanitize(page(css));
            absent(out, "quillborne");
            Check.isTrue(out.contains("data:"), "still a data: URL: " + out);
        }
        Check.isTrue(sanitize(page("<style>@import url(data:text/css,.quillborne{color:red});</style>"))
                .contains("{color:red}"), "the sheet in the URL keeps its vocabulary");
    }

    // ---- judgement 7: VML only where Office writes it -------------------------------------------------------------------

    @Test
    public void vmlIsAdmittedOnlyInsideConditionalComments() throws Exception {
        refused(page("<p><v:shape></v:shape></p>"), 6, "E0611");
        refused(page("<p><x:ClientData></x:ClientData></p>"), 6, "E0611");
        refused(page("<p><w10:wrap></w10:wrap></p>"), 6, "E0611");
        String out = sanitize(page("<p>x<o:p></o:p></p><!--[if gte vml 1]><v:shape id=\"quillborne\"><v:textbox>y"
                + "</v:textbox></v:shape><![endif]-->"));
        absent(out, "quillborne");
    }

    // ---- a-F3: a character the page's encoding cannot hold ---------------------------------------------------------------

    @Test
    public void wordBulletsInAWindows1252PageAreWrittenAsEscapes() throws Exception {
        Charset cp = Charset.forName("windows-1252");
        byte[] in = ("<html><head><meta http-equiv=Content-Type content=\"text/html; charset=windows-1252\">"
                + "<style>@list l0:level1 {mso-level-text:\\F0B7;}</style></head><body><p>x</p></body></html>").getBytes(cp);
        String out = sanitize(in, cp);
        Check.isTrue(out.toLowerCase(Locale.ROOT).contains("mso-level-text:\\f0b7 "), out);
    }

    // ---- a-F4, b-F3: data-* in selectors and attr() ---------------------------------------------------------------------

    @Test
    public void dataAttributeNamesInCssAreKeptAsInHtml() throws Exception {
        // review M6-3-c F1: with no element that has the attribute, the name is not kept (exit 0, prefix kept)
        String a = sanitize(page("<style>[data-zorkx]{color:red}</style><p>x</p>"));
        Check.isTrue(a.contains("[data-") && !a.contains("zorkx"), a);
        String b = sanitize(page("<p style=\"content: attr(data-zorkx)\">x</p>"));
        Check.isTrue(b.contains("attr(data-") && !b.contains("zorkx"), b);
        String b2 = sanitize(page("<p data-zorkx=\"1\" style=\"content: attr(data-zorkx)\">x</p>"));
        Check.isTrue(b2.contains("attr(data-zorkx)"), b2);
        String c = sanitize(page("<style>[data-zorkx]{color:red}</style><p data-zorkx=\"1\">x</p>"));
        Check.isTrue(c.contains("[data-zorkx]") && c.contains("<p data-zorkx="), "the selector still matches: " + c);
    }

    // ---- b-F7: @property ------------------------------------------------------------------------------------------------

    @Test
    public void propertySyntaxStringsKeepTheirComponentNamesOnly() throws Exception {
        String out = styleBody(sanitize(page("<style>@property --quillborne{syntax:\"<length>\";inherits:false;"
                + "initial-value:0px} @property --x{syntax:\"<length> | vantreck+ | <marrowpins>#\"}</style>")));
        absent(out, "quillborne", "vantreck", "marrowpins");
        Check.isTrue(out.contains("syntax:\"\\3c length\\3e \""), out);
        Check.isTrue(out.contains("inherits:false") && out.contains("initial-value:0px"), out);
    }

    // ---- a-F5: CDATA in svg script --------------------------------------------------------------------------------------

    @Test
    public void cdataMarkersOfAnSvgScriptStay() throws Exception {
        String out = sanitize(page("<svg><script><![CDATA[ var quillborne = 1; ]]></script></svg>"));
        absent(out, "quillborne");
        Check.isTrue(out.contains("<svg><script><![CDATA[ ") && out.contains(" ]]></script></svg>"), out);
        refused(page("<svg><script>if (a<b) { quillborne(); }</script></svg>"), 6, "E0610");
    }
}

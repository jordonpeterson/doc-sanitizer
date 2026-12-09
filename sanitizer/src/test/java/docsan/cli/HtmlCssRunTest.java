package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M6-3: style sheets, style attributes, foreign content (SVG, MathML) and Office HTML, end to end through the controller
 * (pass 3, the report, the output check). The pages and every word in them are hand-made
 * ({@code src/test/resources/docsan/css/sheet.html}, {@code docsan/html/foreign.html}, {@code docsan/html/office.html}).
 */
public class HtmlCssRunTest {
    private static final List<String> WORDS = List.of("harrowgate", "tidewrack", "pellimore", "dunstan", "wickersham",
            "corvindale", "quarterhouse", "bramblewick", "ostrander", "quayside", "thornapple", "lowermarsh", "alder",
            "fenwhistle", "gallowmere", "kestrelmoor", "harbour", "nettlecombe", "larkspur", "juniperwold", "umberleigh",
            "glise", "quillborne", "vantreck", "marrowpins", "brannoway", "ostrelline", "plovercorp", "quillgrid",
            "marrowpins", "quillpi");

    private static String read(String resource) throws IOException {
        return new String(Files.readAllBytes(TestPaths.resource(resource)), StandardCharsets.UTF_8);
    }

    private static String sanitize(String html) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Check.eq("", r.stderr(), "nothing logged");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
            Check.eq(List.of(), s.strays(), "no stray writes");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), StandardCharsets.UTF_8);
        }
    }

    private static void refused(String html, int exit, String code) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(exit, r.exit(), "exit for " + html + "; log " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: " + code), "log " + code + " for " + html + ": " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output for " + html);
            Check.isFalse(r.stderr().toLowerCase(Locale.ROOT).contains("quillborne"), "no content in the log");
        }
    }

    private static void noWords(String out) {
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(low.contains(w), "word survives: " + w + " in " + out);
        }
    }

    private static void sameMarkup(String in, String out) throws Exception {
        Check.eq(HtmlRunTest.skeleton(in.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8),
                HtmlRunTest.skeleton(out.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "the markup is the same");
    }

    private static String first(String regex, String in, String what) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(in);
        Check.isTrue(m.find(), what + " not found in " + in);
        return m.group(1);
    }

    private static void contains(String out, String piece) {
        Check.isTrue(out.contains(piece), "missing: " + piece + " in " + out);
    }

    @Test
    public void aStyleSheetAndStyleAttributesAreRewritten() throws Exception {
        String in = read("docsan/css/sheet.html");
        String out = sanitize(in);
        noWords(out);
        sameMarkup(in, out);
        for (String w : new String[] {"expression", "behavior", "-moz-binding", "alert", "12345678", "plovercorp"}) {
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains(w), w + " survives: " + out);
        }
        // What the closed vocabulary keeps.
        for (String piece : new String[] {"@charset \"utf-8\";", "@font-face {", "format(\"woff2\")", "no-repeat", "!important",
            "rgb(1, 2, 3)", "@media screen and (min-width: 600px) {", "nth-child(2n+1)", "::after", ":hover", "margin: 0 auto; color: red;",
            "<style media=\"", "--"}) {
            contains(out, piece);
        }
        // One mapping for names: the class and id attributes and the selectors that name them.
        String classes = first("<p class=\"([^\"]*)\" id=\"([^\"]*)\"", out, "the first paragraph");
        String id = first("<p class=\"[^\"]*\" id=\"([^\"]*)\"", out, "the id");
        String[] c = classes.split(" ");
        contains(out, "." + c[0] + " > a[href^=");
        contains(out, ":not(." + c[1] + ")");
        contains(out, "#" + id + ",");
        Check.eq(2, c.length, "two classes");
        for (String url : new String[] {"url(\"https://example.invalid/", "url(https://example.invalid/", "url('https://example.invalid/"}) {
            contains(out, url);
        }
    }

    @Test
    public void foreignContentIsRewrittenByItsOwnTables() throws Exception {
        String in = read("docsan/html/foreign.html");
        String out = sanitize(in);
        noWords(out);
        sameMarkup(in, out);
        for (String piece : new String[] {"<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"0 0 200 100\"",
            "d=\"M10 10 L 90.5 20 C 1 2, 3 4, 5 6 z\"", "points=\"10,10 20,20 30,10\"", "stroke=\"blue\"", "stop-color=\"red\"",
            "<math><mi>", "<mn>", "<foreignObject width=\"50\" height=\"50\"><p>", "offset=\"100%\"", "<![CDATA[", "]]></text>",
            "color: green", "font-size:12px", "stroke-width: 2px", "xlink:href=\"https://example.invalid/", "<?"}) {
            contains(out, piece);
        }
        String gradient = first("<linearGradient id=\"([^\"]*)\"", out, "the gradient id");
        contains(out, "fill=\"url(#" + gradient + ")\"");
        String cls = first("<svg [^>]*class=\"([^\"]*)\"", out, "the svg class");
        contains(out, "svg ." + cls + " {");
        String pathClass = first("<path [^>]*class=\"([^\"]*)\"", out, "the path class");
        contains(out, "." + pathClass + " { font-family: \"");
        Check.eq(2, out.split(Pattern.quote("<![CDATA["), -1).length - 1, "two CDATA sections");
        Check.isFalse(out.contains("<b>raw</b>") && out.contains("raw"), "the text of a CDATA section is scrambled");
    }

    @Test
    public void officeHtmlKeepsOfficesOwnVocabularyOnly() throws Exception {
        String in = read("docsan/html/office.html");
        String out = sanitize(in);
        noWords(out);
        sameMarkup(in, out);
        for (String piece : new String[] {"xmlns:v=\"urn:schemas-microsoft-com:vml\"", "xmlns=\"http://www.w3.org/TR/REC-html40\"",
            "xmlns:m=\"http://schemas.microsoft.com/office/2004/12/omml\"", "<p class=MsoNormal>", "<o:p></o:p>", "<![if !supportLists]>",
            "<![endif]>", "p.MsoNormal, li.MsoNormal, div.MsoNormal", "mso-style-unhide:no; mso-style-qformat:yes; margin:0cm;",
            "@page WordSection1", "div.WordSection1", "<div class=WordSection1>", "<p class=MsoListParagraph ", "mso-header-margin:36.0pt",
            "mso-style-name:\"", "mso-wrap-style:none", "<v:shape id=\"", "o:spid=\"", "<v:textbox>", "<w:WordDocument>",
            "<!--[if gte mso 9]>", "mso-bookmark:"}) {
            contains(out, piece);
        }
        String other = first("<p class=\"MsoNormal ([^\"]*)\"", out, "a kept and a scrambled class");
        Check.isFalse(other.equalsIgnoreCase("Nettlecombe"), "the class that is not Office's is scrambled");
        Check.isFalse(out.contains("#a1b2c3"), "a hexadecimal colour is scrambled");
        contains(out, "mso-style-parent:\"\"");
    }

    @Test
    public void everyRuleOfAStyleSheetMapsNamesLikeTheAttributesDo() throws Exception {
        String out = sanitize("<style>.quillborne .vantreck#marrowpins { color: red }</style>"
                + "<p class=\"quillborne vantreck\" id=\"marrowpins\">x</p><a href=\"#marrowpins\">y</a>");
        String cls = first("<p class=\"([^\"]*)\"", out, "class");
        String id = first("id=\"([^\"]*)\"", out, "id");
        String[] c = cls.split(" ");
        contains(out, "." + c[0] + " ." + c[1] + "#" + id + " {");
        contains(out, "href=\"#" + id + "\"");
    }

    @Test
    public void aLongPathKeepsItsFirstNumbersOnly() throws Exception {
        StringBuilder d = new StringBuilder("M");
        for (int i = 0; i < 300; i++) {
            d.append(' ').append(100 + i);
        }
        String out = sanitize("<svg><path d=\"" + d + "\"/></svg>");
        String got = first("d=\"([^\"]*)\"", out, "the path data");
        String[] a = d.toString().split(" ");
        String[] b = got.split(" ");
        Check.eq(a.length, b.length, "the shape stays");
        Check.eq("M", b[0], "the command stays");
        for (int i = 1; i <= 256; i++) {
            Check.eq(a[i], b[i], "number " + i + " within the bound is kept");
        }
        int changed = 0;
        for (int i = 257; i < a.length; i++) {
            changed += a[i].equals(b[i]) ? 0 : 1;
        }
        Check.isTrue(changed >= (a.length - 257) / 2, "the numbers beyond the bound are scrambled: " + changed);
    }

    @Test
    public void styleAttributesAreDecodedBeforeTheyAreRead() throws Exception {
        String out = sanitize("<p style=\"font-family: &quot;Quillborne&quot;; c&#111;lor: r&#101;d\">x</p>"
                + "<p style='background:url(&quot;https://plovercorp.com/vantreck.png&quot;)'>y</p>");
        noWords(out);
        contains(out, "color: red");
        Check.isFalse(out.contains("https://plovercorp"), "the URL is rewritten");
        contains(out, "https://example.invalid/");
    }

    @Test
    public void unknownNamesOfForeignContentAreRefused() throws Exception {
        refused("<svg><quillborne/></svg>", 6, "E0611");
        refused("<svg quillborne=\"x\"></svg>", 6, "E0611");
        refused("<svg><rect quillborne=\"x\"/></svg>", 6, "E0611");
        refused("<math><quillborne>x</quillborne></math>", 6, "E0611");
        refused("<math quillborne=\"1\"></math>", 6, "E0611");
        refused("<p>x</p><v:quillborne></v:quillborne>", 6, "E0611");
        refused("<p>x</p><w:WordDocument>x</w:WordDocument>", 6, "E0611");
        refused("<o:p quillborne=\"x\"></o:p>", 6, "E0611");
    }

    @Test
    public void markupInAStyleBodyIsRefused() throws Exception {
        refused("<style>p { color: red } <b>quillborne</b></style>", 6, "E0610");
        // review M6-3-b F7: markup inside a CSS string is read as text by a browser; it is accepted and written back with
        // its markup characters as escapes, so the output holds no tag
        String str = sanitize("<style>p { content: \"</p><script>quillborne</script>\" }</style>");
        Check.isFalse(str.contains("</p>") || str.contains("<script") || str.toLowerCase(Locale.ROOT).contains("quillborne"), str);
        refused("<style>p { color: red } /* <b>quillborne</b> */</style>", 6, "E0610");
        refused("<svg><style>p { x: y } <![CDATA[ quillborne ]]> </style></svg>", 6, "E0610");
    }

    @Test
    public void styleCommentMarksAndNeverEndTheElementEarly() throws Exception {
        String out = sanitize("<style><!-- p { color: red } --></style><style>a[x=\"<\"] { color: blue }</style>");
        contains(out, "<!-- p { color: red } -->");
        contains(out, "{ color: blue }</style>");
        Check.eq(2, out.split("</style>", -1).length - 1, "two style elements, none ended early");
    }

    @Test
    public void unknownNamespacesBecomePlaceholders() throws Exception {
        String out = sanitize("<html xmlns=\"https://plovercorp.com/ns/quillborne\" xmlns:o=\"urn:quillborne:vantreck\"><p>x</p></html>");
        noWords(out);
        contains(out, "xmlns=\"https://example.invalid");
        contains(out, "xmlns:o=\"");
    }

    @Test
    public void aCdataSectionOutsideForeignContentIsABogusComment() throws Exception {
        String in = "<p>x</p><![CDATA[quillborne vantreck]]><p>y</p>";
        String out = sanitize(in);
        noWords(out);
        sameMarkup(in, out);
    }
}

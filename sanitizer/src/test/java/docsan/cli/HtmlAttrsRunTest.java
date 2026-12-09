package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M6-2: attributes, URLs, names, scripts and {@code srcdoc} of an HTML page, end to end through the controller (pass 3,
 * the report, the output check). The page and every word in it are hand-made
 * ({@code src/test/resources/docsan/html/attrs.html}).
 */
public class HtmlAttrsRunTest {
    /** Words planted in attrs.html, in names, URLs, scripts, JSON-LD and the nested document. */
    static final List<String> WORDS = List.of("harrowgate", "tidewrack", "pellimore", "dunstan", "wickersham",
            "corvindale", "quarterhouse", "bramblewick", "ostrander", "quayside", "thornapple", "lowermarsh", "alder",
            "fenwhistle", "gallowmere", "kestrelmoor", "harbour", "nettlecombe", "larkspur", "juniperwold",
            "umberleigh", "glise", "plovercorp", "quillgrid", "quillrole", "dunstanframe", "marrowpins", "7731", "4417");

    private static String page() throws IOException {
        return new String(Files.readAllBytes(TestPaths.resource("docsan/html/attrs.html")), StandardCharsets.UTF_8);
    }

    private static String sanitize(String html) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Check.eq("", r.stderr(), "nothing logged");
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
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

    /** The values of every attribute {@code name} (lower case) in {@code html}, double-quoted or not. */
    private static List<String> values(String html, String name) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\\s" + Pattern.quote(name) + "=(?:\"([^\"]*)\"|([^\\s>]+))").matcher(html);
        while (m.find()) {
            out.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        return out;
    }

    @Test
    public void thePageComesOutWithNoWordAndTheSameMarkup() throws Exception {
        String in = page();
        String out = sanitize(in);
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(low.contains(w), "word survives: " + w);
        }
        Check.eq(HtmlRunTest.skeleton(in.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8),
                HtmlRunTest.skeleton(out.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "markup skeleton");
    }

    @Test
    public void everyUrlGoesToThePlaceholderOrStaysRelative() throws Exception {
        String out = sanitize(page());
        Check.isFalse(out.contains("plovercorp"), "no original host");
        for (String name : new String[] {"href", "src", "action", "formaction"}) {
            for (String v : values(out, name)) {
                Check.isTrue(!v.matches("(?i)[a-z][a-z0-9+.-]*:.*") || v.startsWith("https://example.invalid/")
                        || v.startsWith("mailto:") && v.contains("@example.invalid") || v.startsWith("javascript:"),
                        name + " value: " + v);
            }
        }
        Check.isTrue(out.contains("<base href=\"https://example.invalid/"), "base on the placeholder: " + out);
        Check.isTrue(values(out, "href").get(0).endsWith("/"), "a base that names a folder still does");
        Check.isTrue(out.contains("content=\"30; url=https://example.invalid/"), "refresh keeps delay and keyword");
        Check.isTrue(out.contains("srcset=\"") && out.contains(" 1x, https://example.invalid/") && out.contains(" 2x\""),
                "srcset keeps its descriptors");
        Check.isTrue(out.contains("href=\"mailto:") && out.contains("@example.invalid"), "mailto");
        Check.isTrue(out.contains("href=\"//") == false, "no protocol-relative URL");
    }

    @Test
    public void namesStayConsistent() throws Exception {
        String out = sanitize(page());
        String navId = values(out, "id").get(0);
        Check.eq(navId, values(out, "aria-labelledby").get(0), "aria-labelledby names the heading's id");
        String secId = values(out, "id").get(1);
        Check.isTrue(values(out, "href").contains("#" + secId), "a fragment reaches its id");
        Check.eq(secId, values(out, "aria-describedby").get(0), "aria-describedby");
        Matcher mm = Pattern.compile("<map name=\"([^\"]*)\"").matcher(out);
        Check.isTrue(mm.find(), "a map: " + out);
        String mapName = mm.group(1);
        Check.eq("#" + mapName, values(out, "usemap").get(0), "usemap names the map");
        String formId = values(out, "id").get(2);
        Check.eq(formId, values(out, "form").get(0), "form= names the form");
        String inId = values(out, "id").get(3);
        Check.eq(inId, values(out, "for").get(0), "label for");
        Check.eq(inId, values(out, "for").get(1), "output for");
        String listId = values(out, "id").get(4);
        Check.eq(listId, values(out, "list").get(0), "list names the datalist");
        String thId = values(out, "id").get(5);
        Check.isTrue(values(out, "headers").get(0).startsWith(thId + " "), "headers name the cell");
        Check.isFalse(values(out, "class").get(0).equals("nav-link pellimore-wide"), "class scrambled");
        Check.eq(2, values(out, "class").get(0).split(" ").length, "class is still two tokens");
        Check.isTrue(values(out, "class").get(0).split(" ")[0].matches("[a-z]+-[a-z]+"), "the hyphen stays");
    }

    @Test
    public void theUnitOfANameMapsTheSameInTextAndScript() throws Exception {
        String in = "<p id=\"quillborne\">x</p><a href=\"#quillborne\">quillborne</a><script>go('quillborne')</script>"
                + "<button onclick=\"go('quillborne')\">y</button>";
        String out = sanitize(in);
        String id = values(out, "id").get(0);
        Check.isTrue(out.contains("href=\"#" + id + "\">" + id + "</a>"), "fragment and text: " + out);
        Check.isTrue(out.matches("(?s).*<script>\\w+\\('" + id + "'\\)</script>.*"), "script string: " + out);
        Check.isTrue(values(out, "onclick").get(0).matches("\\w+\\('" + id + "'\\)"), "handler string: " + out);
    }

    @Test
    public void closedVocabulariesAreKeptAndEverythingElseIsNot() throws Exception {
        String out = sanitize(page());
        for (String kept : new String[] {"name=\"description\"", "http-equiv=\"refresh\"", "rel=\"stylesheet alternate ",
            "rel=\"canonical\"", "hreflang=\"de\"", "type=\"text/css\"", "target=\"_blank\"", "type=\"application/ld+json\"",
            "method=\"post\"", "type=\"email\"", "type=\"checkbox\"", "type=\"submit\"", "autocomplete=\"off\"",
            "autocomplete=\"email ", "role=\"button navigation ", "aria-hidden=\"true\"", "colspan=\"2\"", "align=\"left\"",
            "bgcolor=\"red\"", "width=\"640\"", "coords=\"0,0,50,50\"", "shape=\"rect\"", "rel=\"noopener "}) {
            Check.isTrue(out.contains(kept), "kept: " + kept + "\n" + out);
        }
        Check.isFalse(out.contains("quillgrid") || out.contains("quillrole") || out.contains("section-"),
                "tokens outside the vocabulary are scrambled");
        Check.isTrue(out.contains("<meta name=\"") && !out.contains("name=\"quarterhouse-tag\""),
                "a meta name outside the list is scrambled");
        Check.isTrue(out.contains("<script>"), "plain script element");
    }

    @Test
    public void scriptsHandlersAndJsonLdAreScrambledWhole() throws Exception {
        String in = "<script>var quillborne = \"vantreck\"; // marrowpins\nvar n = 4471902;</script>"
                + "<script type=\"application/ld+json\">{\"@type\":\"Organization\",\"name\":\"Brannoway\",\"n\":4471902}</script>"
                + "<a href=\"javascript:run(&quot;ostrelline&quot;)\" onmouseover=\"hover(&#x71;uillborne)\">z</a>";
        String out = sanitize(in);
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : new String[] {"quillborne", "vantreck", "marrowpins", "4471902", "organization", "brannoway",
            "ostrelline", "var ", "name", "run(", "hover"}) {
            Check.isFalse(low.contains(w), "survives: " + w + " in " + out);
        }
        Check.isTrue(out.contains("href=\"javascript:"), "javascript: scheme kept: " + out);
        Check.isTrue(out.contains("type=\"application/ld+json\""), "data block type kept");
        Check.isTrue(out.contains("</script>") && out.contains("; // ") && out.contains("\n"), "punctuation and lines stay");
    }

    @Test
    public void aSrcdocIsADocumentOfItsOwn() throws Exception {
        String inner = "<p class=\"quillborne\">Vantreck &amp; marrowpins</p><a href=\"https://plovercorp.example/brannoway\">l</a>"
                + "<script>var ostrelline = 1;</script><iframe srcdoc=\"&lt;b&gt;harrowgate&lt;/b&gt;\"></iframe>";
        String esc = inner.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        String out = sanitize("<iframe srcdoc=\"" + esc + "\"></iframe>");
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : new String[] {"quillborne", "vantreck", "marrowpins", "plovercorp", "brannoway", "ostrelline",
            "harrowgate"}) {
            Check.isFalse(low.contains(w), "survives: " + w + " in " + out);
        }
        // Decoded once, the nested page keeps its tags; decoded twice, its own srcdoc does.
        String v = values(out, "srcdoc").get(0).replace("&#60;", "<").replace("&#62;", ">").replace("&#34;", "\"")
                .replace("&#38;", "&");
        Check.isTrue(v.startsWith("<p class=\"") && v.contains("<a href=\"https://example.invalid/") && v.contains("<script>")
                && v.contains("<iframe srcdoc=\"&#60;b&#62;"), "the nested page keeps its markup: " + v);
        Check.isFalse(out.contains("&lt;") || out.contains("&amp;") || out.contains("&quot;"),
                "no named reference is written: " + out);
    }

    @Test
    public void srcdocNestingIsLimited() throws Exception {
        String doc = "<p>quillborne</p>";
        for (int i = 0; i < 8; i++) {
            doc = "<iframe srcdoc=\"" + doc.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;") + "\"></iframe>";
        }
        sanitize(doc);   // 8 levels of documents inside the page
        String tooDeep = "<iframe srcdoc=\"" + doc.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;") + "\"></iframe>";
        refused(tooDeep, 8, "E0808");
    }

    @Test
    public void unquotedAndSingleQuotedValuesAreWrittenSafely() throws Exception {
        String out = sanitize("<a href=https://plovercorp.example/a?b=quillborne&amp;c=vantreck>x</a>"
                + "<a href='/marrowpins/it\"s'>y</a><img src=pic.png srcset='a.png 2x,b.png 1x'>");
        Check.isFalse(out.toLowerCase(Locale.ROOT).contains("quillborne"), out);
        Check.isTrue(out.contains("<a href=https://example.invalid/") && out.matches("(?s).*<a href=https://example\\.invalid/[^\\s>\"']*>[^<]*</a>.*"),
                "an unquoted value stays unquoted and has no character that ends it: " + out);
        Check.isTrue(out.contains("<a href='/"), "single quotes stay: " + out);
    }

    @Test
    public void refusals() throws Exception {
        refused("<p onquillborne=\"x\">y</p>", 6, "E0611");
        refused("<div name=\"quillborne\">y</div>", 6, "E0611");
        // M6-4: a data: URL is decoded; one that does not decode, or whose payload is not its type, is refused.
        refused("<a href=\"data:text/plain;base64,AAAAA\">y</a>", 5, "E0527");
        refused("<p><img src=\"data:image/png;base64,AAAA\"></p>", 6, "E0616");
        refused("<p quillborne:style=\"color:red\">y</p>", 6, "E0611");
        refused("<meta name=\"quillborne\" content=\"x\" quillborne=\"y\">", 6, "E0611");
        refused("<p aria-quillborne=\"x\">y</p>", 6, "E0611");
    }

    @Test
    public void sameSeedSameOutput() throws Exception {
        Check.eq(sanitize(page()), sanitize(page()), "deterministic for the same seed");
    }
}

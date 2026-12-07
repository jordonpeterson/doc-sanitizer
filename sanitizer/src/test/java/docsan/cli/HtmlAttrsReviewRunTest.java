package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** M6-2 review round 1: impossible references, exit 7 on valid pages, quadratic time. Hand-made inputs. */
public class HtmlAttrsReviewRunTest {
    private static String sanitize(String html, String... extra) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args(extra));
            Check.eq(0, r.exit(), "exit for " + html + "; log " + r.stderr());
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), StandardCharsets.UTF_8);
        }
    }

    /** No run of 7 or more digits and no run of 4 or more zeros inside a reference, no digit string of the planted ones. */
    private static void noSpelling(String out, String what) {
        noSpelling(out, what, true);
    }

    private static void noSpelling(String out, String what, boolean decoded) {
        for (String d : new String[] {"123456789", "987654321", "1234567", "0000000065", "99999999999999"}) {
            Check.isFalse(out.contains(d), "digits " + d + " survive in " + what + ": " + out);
        }
        // Comments and script bodies have no references: their digits are scrambled like any digits, so a long run may stand.
        Check.isFalse(decoded && Pattern.compile("(?i)&#x?[0-9a-f]*[0-9a-f]{7}").matcher(out).find(), "a long reference in " + what + ": " + out);
        Check.isFalse(Pattern.compile("(?i)&#x?0{4}").matcher(out).find(), "leading zeros in " + what + ": " + out);
    }

    private static final String[] IMPOSSIBLE = {"&#123456789;", "&#x123456789;", "&#987654321987654321;", "&#1234567;",
        "&#0000000065;", "&#xD800;", "&#0;", "&#x110000;", "&#123456789", "&#x7fffffff"};

    @Test
    public void anImpossibleNumericReferenceIsWrittenAsTheReplacementCharacter() throws Exception {
        Check.eq("<p title=\"&#65533;\">&#65533;</p>", sanitize("<p title=\"&#123456789;\">&#987654321;</p>"), "the report's repro");
        for (String ref : IMPOSSIBLE) {
            String[] pages = {"<p>a" + ref + "b</p>", "<p title=\"a" + ref + "b\">x</p>", "<p id='" + ref + "'>x</p>",
                "<p class=a" + ref + "b>x</p>", "<a href=\"/a" + ref + "b/c.html?q=" + ref + "#" + ref + "\">x</a>",
                "<!-- " + ref + " -->", "<textarea>" + ref + "</textarea>", "<title>" + ref + "</title>",
                "<img srcset=\"a" + ref + ".png 2x\" alt=\"" + ref + "\">", "<meta http-equiv=refresh content=\"3; url=" + ref + "\">",
                "<script>var a = '" + ref + "';</script>", "<p onclick=\"" + ref + "\">y</p>",
                "<iframe srcdoc=\"&lt;p title=&quot;" + ref.replace("&", "&amp;") + "&quot;&gt;" + ref.replace("&", "&amp;")
                        + "&lt;/p&gt;\"></iframe>"};
            for (String p : pages) {
                noSpelling(sanitize(p), p, !p.startsWith("<!--") && !p.startsWith("<script"));
            }
        }
    }

    @Test
    public void otherSpellingsOfOneCharacterAreWrittenInOneForm() throws Exception {
        Check.eq("<p>&#8364;&#8364;&#33;&#x21;&#X21;&#xa;</p>", sanitize("<p>&#128;&#x80;&#0033;&#x0021;&#X21;&#xA;</p>"),
                "C1 remaps are written as the character they decode to, leading zeros are dropped");
        Check.eq("<p>.&#65533;.</p>", sanitize("<p>.&#0;.</p>"), "NUL");
        String zeros = sanitize("<p>&#0000000001;</p>");
        Check.eq("<p>&#1;</p>", zeros, "a removed control keeps its meaning, not its spelling");
        Check.eq("<p>&#65533;;</p>", sanitize("<p>&#xFFFFFFFF;;</p>"), "the semicolon is part of the reference only once");
    }

    @Test
    public void aKeptValueIsNotWrittenWithItsReferences() throws Exception {
        Check.eq("<p dir=\"ltr\" lang=\"en\">x</p>", sanitize("<p dir=\"&#0000000108;t&#x72;\" lang=\"&#101;&#0000000110;\">x</p>")
                .replaceAll(">[a-z]</p>", ">x</p>"), "an enumerated value spelled with references");
        Check.isFalse(sanitize("<a href=\"&copy;\">x</a><p title=\"&amp;\">y</p>").contains("&copy;"), "a URL that has no letter");
    }

    @Test
    public void malformedReferencesAreScrambledLikeText() throws Exception {
        for (String t : new String[] {"&#;", "&#x;", "&#xZZ;", "&#xq123456789;", "&nosuchentity123456789;", "&#abc;"}) {
            String out = sanitize("<p>" + t + "</p><p title=\"" + t + "\">x</p>");
            noSpelling(out, t);
            Check.isFalse(out.contains("nosuchentity") || out.contains("xq") || out.contains("abc"), "words survive: " + out);
        }
    }

    @Test
    public void impossibleReferencesInAnAltChunkPage() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"html\" ContentType=\"text/html\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument"
                + ".wordprocessingml.document.main+xml\"/></Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
                + "officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        z.add("word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:body>"
                + "<w:altChunk r:id=\"rId9\"/></w:body></w:document>");
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId9\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/aFChunk\" "
                + "Target=\"afchunk.html\"/></Relationships>");
        z.add("word/afchunk.html", "<p title=\"&#123456789;\">&#987654321; Quillborne &#x123456789;</p>");
        try (Sandbox s = new Sandbox("a.docx", z.bytes())) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            List<String> l = TestPaths.listing(s.out);
            String chunk = null;
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(s.out.resolve(l.get(0)))))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (e.getName().endsWith(".html")) {
                        chunk = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
            Check.isTrue(chunk != null, "the page is in the output");
            noSpelling(chunk, "altChunk");
            Check.isFalse(chunk.toLowerCase(Locale.ROOT).contains("quillborne"), "words scrambled: " + chunk);
        }
    }

    // ---- exit 7 on valid input ---------------------------------------------------------------------------------------

    @Test
    public void aNamedReferenceNextToAPercentEscapeIsValid() throws Exception {
        String[] pages = {"<p>Tom &amp; Jerry</p><a href=\"files/annual%20report.pdf\">x</a>",
            "<p>Tom &amp; Jerry</p><img title=\"100%25 sure\">", "<input id='%41' value='a&amp;b'>",
            "<p>Tom &quot;Jerry&quot; &apos;x&apos; &nbsp; &copy;</p><a href=\"a b\">x</a>",
            "<p>Tom &amp; Jerry</p>\n<a href=\"a b\">x</a>", "<a href=\"a&quot;b c\">x</a><p>&quot;</p>"};
        for (String p : pages) {
            String out = sanitize(p);
            Check.isFalse(out.contains("&amp;") || out.contains("&quot;") || out.contains("&apos;") || out.contains("&nbsp;"),
                    "no named reference is kept as a word: " + out);
        }
    }

    @Test
    public void mixedReferencesEscapesAndQuotesAlwaysPass() throws Exception {
        String[] atoms = {"Quillborne", "vantreck", "&amp;", "&lt;", "&quot;", "&apos;", "&nbsp;", "&copy;", "&#38;", "&#x26;",
            "&#233;", "&#xE9;", "%41", "%20", "%25", "%7a%6f", "+", "a+b", "\"", "'", " ", "\n", "=", "&", "&amp", "100%", "%zz"};
        Random rnd = new Random(20261207L);
        for (int i = 0; i < 300; i++) {
            StringBuilder v = new StringBuilder();
            StringBuilder t = new StringBuilder();
            for (int k = 1 + rnd.nextInt(6); k > 0; k--) {
                v.append(atoms[rnd.nextInt(atoms.length)]);
                t.append(atoms[rnd.nextInt(atoms.length)]);
            }
            String vv = v.toString().replace("\"", "&#34;");
            String page = switch (i % 4) {
                case 0 -> "<p>" + t + "</p><a href=\"" + vv + "\">" + t + "</a>";
                case 1 -> "<img title=\"" + vv + "\" alt='" + v.toString().replace("'", "&#39;") + "'><p>" + t + "</p>";
                case 2 -> "<p>" + t + "</p>\n<input value=\"" + vv + "\"><!-- " + t + " -->";
                default -> "<div id=\"" + vv + "\" class=" + v.toString().replaceAll("[\\s\"'=]", "") + ">" + t + "</div>";
            };
            String out = sanitize(page).toLowerCase(Locale.ROOT);
            Check.isFalse(out.contains("quillborne") || out.contains("vantreck"), "word survives in " + page);
        }
    }

    // ---- time --------------------------------------------------------------------------------------------------------

    @Test
    public void manyContentAttributesOnOneMetaAreLinear() throws Exception {
        String page = "<html><head><meta " + "content=a ".repeat(40000) + "http-equiv=refresh></head><body>x</body></html>";
        long t0 = System.nanoTime();
        try (Sandbox s = new Sandbox("a.html", page.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args("--timeout", "20s"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < 15_000, "40k attributes took " + ms + " ms");
    }
}

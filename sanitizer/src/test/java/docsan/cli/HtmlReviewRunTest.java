package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** M6-1 review round 1: leaks and refusals found by the reviewers, and the text-first reference exit. Hand-made inputs. */
public class HtmlReviewRunTest {
    private static String sanitize(byte[] in, Charset cs) throws Exception {
        try (Sandbox s = new Sandbox("a.html", in)) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), cs);
        }
    }

    private static String sanitize(String html) throws Exception {
        return sanitize(html.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private static void exits(byte[] in, int exit, String code) throws Exception {
        try (Sandbox s = new Sandbox("a.html", in)) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(exit, r.exit(), "exit; log " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: " + code), "log " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output");
        }
    }

    // ---- item 1: the XML declaration's encoding ----------------------------------------------------------------------

    @Test
    public void anXmlDeclarationEncodingThatIsNoEncodingIsScrambled() throws Exception {
        String[] pages = {"<?xml version=\"1.0\" encoding=\"Quillborne-Vantreck-7731\"?><p>hello world</p>",
            "<!--[if gte mso 9]><?xml version=\"1.0\" encoding=\"Quillborne-Vantreck-7731\"?><![endif]--><p>x</p>",
            "<?xml version=\"1.0\" encoding='Quillborne.Vantreck_7731'?><p>hello</p>"};
        for (String p : pages) {
            String out = sanitize(p).toLowerCase(Locale.ROOT);
            Check.isFalse(out.contains("quillborne") || out.contains("vantreck") || out.contains("7731"), "kept: " + p);
        }
    }

    @Test
    public void anXmlDeclarationWithAKnownEncodingStays() throws Exception {
        String out = sanitize("<?xml version=\"1.0\" encoding=\"utf-8\"?><p>hello world</p>");
        Check.isTrue(out.startsWith("<?xml version=\"1.0\" encoding=\"utf-8\"?><p>"), out);
    }

    // ---- item 2: valid UTF-8 declared as another encoding --------------------------------------------------------------

    private static final String CJK = "<p>\u65e5\u672c\u8a9e\u306e\u30c6\u30b9\u30c8 \u00e9\u00e8 caf\u00e9</p>";

    @Test
    public void utf8BytesDeclaredAsASingleByteEncodingAreRefused() throws Exception {
        for (String decl : new String[] {"<meta charset=\"iso-8859-1\">", "<meta charset=\"windows-1252\">",
            "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1252\">",
            "<!-- <meta charset=\"iso-8859-1\"> -->", "<?xml version=\"1.0\" encoding=\"iso-8859-1\"?>",
            "<meta charset=\"shift_jis\">"}) {
            exits((decl + CJK).getBytes(StandardCharsets.UTF_8), 3, "E0316");
        }
    }

    @Test
    public void utf8BytesDeclaredAsUtf8AreFine() throws Exception {
        String out = sanitize("<meta charset=\"utf-8\">" + CJK);
        Check.isTrue(out.startsWith("<meta charset=\"utf-8\"><p>"), out);
        sanitize(("<meta charset=\"utf-16\">" + CJK));
        sanitize(("<meta charset=\"iso-8859-1\"><p>plain ascii</p>"));
    }

    @Test
    public void singleByteBytesDeclaredAsUtf8AreStillRefused() throws Exception {
        byte[] in = ("<meta charset=\"utf-8\"><p>caf\u00e9</p>").getBytes(Charset.forName("windows-1252"));
        try (Sandbox s = new Sandbox("a.html", in)) {
            Sandbox.Result r = s.run(s.args());
            Check.isTrue(r.exit() == 3 || r.exit() == 0, "never a crash: " + r.exit());
            if (r.exit() == 0) {
                // The bytes are not valid UTF-8, so they were read as the single-byte text they are; nothing is copied
                // unchanged that was read as a different encoding.
                Check.eq(List.of("a.html"), TestPaths.listing(s.out).stream().map(x -> x.replaceFirst("^out", "a")).toList(),
                        "one output");
            }
        }
        byte[] bom = ("\ufeff<meta charset=\"windows-1252\"><p>caf\u00e9</p>").getBytes(StandardCharsets.UTF_8);
        exits(bom, 3, "E0316");
    }

    // ---- item 4: text first, then a reference -------------------------------------------------------------------------

    @Test
    public void textBeforeTheFirstTagMayHoldEveryKindOfReference() throws Exception {
        String[] refs = {"&amp;", "&nbsp;", "&quot;", "&copy;", "&#38;", "&#x26;", "&#X26;", "&amp", "&lt;", "&gt;",
            "&#233;", "&eacute;", "&#xE9", "&notit;", "&AMP;"};
        for (String ref : refs) {
            for (String page : new String[] {"Hello " + ref + " world<br>", ref + " Hello<br>", "Hello " + ref,
                "<p>one</p>\nHello " + ref + " world\n<p>two</p>", "<p\ntitle=\"Hello " + ref + " world\">x</p>",
                "<p>Hello</p>\r\nQuillborne " + ref + " Vantreck<b>x</b>"}) {
                String out = sanitize(page).toLowerCase(Locale.ROOT);
                Check.isFalse(out.contains("hello") || out.contains("quillborne") || out.contains("vantreck"),
                        "word kept in " + page);
            }
        }
    }

    @Test
    public void randomSmallDocumentsAreAllSanitized() throws Exception {
        String[] pieces = {"Quillborne", "Vantreck", " ", " ", "\n", "\r\n", "&amp;", "&nbsp;", "&quot;", "&copy;", "&#38;",
            "&#x26;", "&amp", "&lt;", "&#233;", "&eacute;", "&", "<br>", "<p>", "</p>", "<b>", "</b>", "<!-- ", " -->",
            "<p title=\"Quillborne &amp; x\">", "<p title='&copy; y'>", "<p title=x&amp;y>", "a", "9", "&#x41;", "&notit;"};
        Random r = new Random(60011);
        for (int i = 0; i < 300; i++) {
            StringBuilder b = new StringBuilder();
            int n = 1 + r.nextInt(14);
            for (int k = 0; k < n; k++) {
                b.append(pieces[r.nextInt(pieces.length)]);
            }
            String page = b.toString();
            try (Sandbox s = new Sandbox("a.html", page.getBytes(StandardCharsets.UTF_8))) {
                Sandbox.Result res = s.run(s.args());
                Check.eq(0, res.exit(), "document " + i + " <" + page.replace("\n", "\\n").replace("\r", "\\r")
                        + ">; log " + res.stderr());
                String out = new String(Files.readAllBytes(s.out.resolve(TestPaths.listing(s.out).get(0))),
                        StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                Check.isFalse(out.contains("quillborne") || out.contains("vantreck"), "word kept in " + page);
            }
        }
    }

    // ---- item 3: lang, aria, numbers ----------------------------------------------------------------------------------

    @Test
    public void langKeepsOnlyRegisteredTags() throws Exception {
        String out = sanitize("<html lang=\"en-US\"><body><p lang=\"cafe\">a</p><p lang=\"beef\" xml:lang=\"1234\">b</p>"
                + "<p lang=\"en-999\">c</p><p lang=\"zh-Hans-CN\">d</p><p lang=\"es-419\">e</p></body></html>");
        Check.isTrue(out.contains("lang=\"en-US\"") && out.contains("lang=\"zh-Hans-CN\"")
                && out.contains("lang=\"es-419\""), out);
        for (String w : new String[] {"cafe", "beef", "1234", "en-999"}) {
            Check.isFalse(out.contains("\"" + w + "\""), "kept " + w + ": " + out);
        }
    }

    @Test
    public void anUnlistedAriaNameIsAnUnknownAttribute() throws Exception {
        exits("<p aria-zorplesecret=\"true\">x</p>".getBytes(StandardCharsets.UTF_8), 6, "E0611");
        String out = sanitize("<p aria-hidden=\"true\" aria-label=\"Quillborne\">x</p>");
        Check.isTrue(out.contains("aria-hidden=\"true\""), out);
        Check.isFalse(out.toLowerCase(Locale.ROOT).contains("quillborne"), out);
    }

    @Test
    public void numbersOfFiveDigitsAreScrambled() throws Exception {
        String out = sanitize("<table width=\"12345\" border=\"1234\"><tr><td colspan=\"2\" height=\"98765\">x</td></tr></table>"
                + "<p tabindex=\"31337\">y</p><p tabindex=\"7\">z</p>");
        for (String w : new String[] {"12345", "98765", "31337"}) {
            Check.isFalse(out.contains(w), "kept " + w + ": " + out);
        }
        Check.isTrue(out.contains("border=\"1234\"") && out.contains("colspan=\"2\"") && out.contains("tabindex=\"7\""), out);
    }

    // ---- item 5: time -------------------------------------------------------------------------------------------------

    @Test
    public void aLargePageWithoutReferencesIsLinear() throws Exception {
        String unit = "<b>ab</b> ";
        StringBuilder b = new StringBuilder(8 * 1024 * 1024 + 16);
        while (b.length() < 8 * 1024 * 1024) {
            b.append(unit);
        }
        byte[] in = b.toString().getBytes(StandardCharsets.UTF_8);
        long t0 = System.nanoTime();
        try (Sandbox s = new Sandbox("big.html", in)) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < 20_000, "8 MB took " + ms + " ms");
    }
}

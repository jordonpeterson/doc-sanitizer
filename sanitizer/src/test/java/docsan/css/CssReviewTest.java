package docsan.css;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** Review M6-3-a/b round 1: escapes, token frames, attribute names, @property, encodability and cost. Invented words. */
public class CssReviewTest {
    private static final class Fixture implements CssRewriter.Env {
        final ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("css review".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText("quillborne vantreck marrowpins"));
        final KeptTokens kept = new KeptTokens();
        final CssRewriter css = new CssRewriter(engine, kept, CssVocabulary.standard(), this, Budget.unlimited());
        boolean latin1;

        @Override
        public String url(String decoded) {
            return "https://example.invalid/x";
        }

        @Override
        public String className(String decoded) {
            return engine.text(decoded);
        }

        @Override
        public boolean element(String lower) {
            return Set.of("p", "a").contains(lower);
        }

        @Override
        public boolean attribute(String lower) {
            return Set.of("href", "class").contains(lower);
        }

        @Override
        public boolean charset(String label) {
            return false;
        }

        @Override
        public boolean encodable(int cp) {
            return !latin1 || cp < 0x100;
        }

        @Override
        public boolean attributeInDocument(String lower) {
            return Set.of("data-zorkx", "xmlns:o").contains(lower);
        }
    }

    @Test
    public void markupCharactersAreNeverWrittenRawFromAnEscape() {
        for (String c : new String[] {"<", ">", "&", "]", "\"", "'"}) {
            String n = CssTokenizer.encodeName("a" + c + "b", false);
            Check.isFalse(n.contains(c), "name: " + n);
            Check.isTrue(Pattern.matches("a\\\\[0-9a-f]+ b", n), "a hex escape with its space: " + n);
            String s = CssTokenizer.encodeString("a" + c + "b", '"');
            Check.isFalse(s.contains(c), "string: " + s);
        }
    }

    @Test
    public void noOutputSpellsATagOrAReference() throws SanitizeException {
        Fixture f = new Fixture();
        for (String in : new String[] {"a{content:\"\\3c b\\3e\"}", "#\\3c b{x:y}", "<\\62 {x:y}", "&\\61 mp{x:y}",
            "a{background:url(<\\62 )}", "a{content:\"\\5d\\5d\\3e\"}"}) {
            String out = f.css.stylesheet(in);
            Check.isFalse(Pattern.compile("[<&][A-Za-z]").matcher(out).find(), "markup in " + out + " from " + in);
            Check.isFalse(out.contains("]]>"), "a CDATA end in " + out);
        }
    }

    @Test
    public void badUrlsAndUnicodeRangesKeepTheirFrame() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.css.stylesheet("a{background:url(Quillborne(y)} p{color:red}");
        Check.isTrue(out.startsWith("a{background:url(") && out.endsWith(")} p{color:red}"), out);
        Check.isFalse(out.toLowerCase().contains("quillborne"), out);
        CssTokenizer.Tokens t = CssTokenizer.tokenize(out);
        int bad = 0;
        for (int i = 0; i < t.size(); i++) {
            bad += t.type(i) == CssTokenizer.Type.BAD_URL ? 1 : 0;
        }
        Check.eq(1, bad, "still one bad url: " + out);
        String r = f.css.stylesheet("@font-face{unicode-range:U+ABCDEF, U+1234-5678AB}");
        Check.isTrue(Pattern.compile("U\\+[0-9A-Fa-f]{6}, U\\+[0-9A-Fa-f]{4}-[0-9A-Fa-f]{6}}").matcher(r).find(), r);
        String open = f.css.stylesheet("a{background:url(x");
        Check.isTrue(open.startsWith("a{background:url(") && !open.endsWith(")"), "no closer added: " + open);
        Check.isFalse(f.css.declarations("background:url(quillborne").endsWith(")"), "no closer added at the end");
    }

    @Test
    public void dataAttributeNamesAreKeptAndRecorded() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("[data-zorkx]{color:red}", f.css.stylesheet("[data-zorkx]{color:red}"), "selector");
        Check.eq("content:attr(data-zorkx)", f.css.declarations("content:attr(data-zorkx)"), "attr()");
        Check.isTrue(f.kept.test("data") && f.kept.test("zorkx"), "recorded as kept");
        // review M6-3-c F1: a name spelled with an escape is not kept, nor one no element of the document has
        String x = f.css.stylesheet("[xmlns\\:o]{color:red}");
        Check.isTrue(x.startsWith("[xmlns\\:") && !x.equals("[xmlns\\:o]{color:red}"), "an escaped name: " + x);
        String y = f.css.stylesheet("[data-quillborne]{color:red}");
        Check.isTrue(y.startsWith("[data-") && !y.contains("quillborne"), "not in the document: " + y);
        Check.isTrue(f.kept.test("data"), "the prefix is recorded");
    }

    @Test
    public void propertySyntax() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("@property --x{syntax:\"\\3c length\\3e \"}", f.css.stylesheet("@property --x{syntax:\"<length>\"}").replaceFirst(
                "--[a-z]+", "--x"), "a component name");
        Check.eq("syntax:\"*\"", f.css.declarations("syntax:\"*\""), "the universal syntax");
        String out = f.css.declarations("syntax:\"<length>+ | quillborne | <vantreck># | <color>\"");
        Check.isFalse(out.contains("quillborne") || out.contains("vantreck"), out);
        Check.isTrue(out.contains("\\3c length\\3e +") && out.contains("\\3c color\\3e "), out);
    }

    @Test
    public void unencodableCharactersAreWrittenAsEscapes() throws SanitizeException {
        Fixture f = new Fixture();
        f.latin1 = true;
        Check.eq("p{mso-level-text:\\f0b7 }", f.css.stylesheet("p{mso-level-text:\\F0B7}"), "an identifier");
        String s = f.css.stylesheet("p{content:\"\\F0B7\"}");
        Check.isTrue(s.contains("\\f0b7 "), s);
    }

    @Test
    public void keyframeItemsAreLinear() throws SanitizeException {
        Fixture f = new Fixture();
        String in = "@keyframes k{" + "a;".repeat(200_000) + "}";
        long t0 = System.nanoTime();
        f.css.stylesheet(in);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < 20_000, "linear: " + ms + " ms");
    }
}

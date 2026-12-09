package docsan.css;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** M6-3: what the CSS rewriter keeps and what it scrambles. Every word is invented. */
public class CssRewriterTest {
    private static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "brannoway", "ostrelline",
            "plovercorp", "harrowgate", "fenwhistle");

    private static final class Fixture implements CssRewriter.Env {
        final ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("css rewriter".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(String.join(" ", WORDS)));
        final KeptTokens kept = new KeptTokens();
        final CssRewriter css = new CssRewriter(engine, kept, CssVocabulary.standard(), this, Budget.unlimited());
        int urls;

        @Override
        public String url(String decoded) {
            urls++;
            return "https://example.invalid/" + engine.text(decoded).replaceAll("[^A-Za-z0-9]", "");
        }

        @Override
        public String className(String decoded) {
            return engine.text(decoded);
        }

        @Override
        public boolean element(String lower) {
            return Set.of("p", "div", "a", "span", "body", "table", "td").contains(lower);
        }

        @Override
        public boolean attribute(String lower) {
            return Set.of("id", "class", "href", "type", "lang", "title").contains(lower);
        }

        @Override
        public boolean charset(String label) {
            return label.equalsIgnoreCase("utf-8");
        }

        String sheet(String in) throws SanitizeException {
            return css.stylesheet(in);
        }
    }

    private static void noWords(String out) {
        for (String w : WORDS) {
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains(w), "word survives: " + out);
        }
    }

    @Test
    public void aSheetOfTheClosedVocabularyIsUnchanged() throws SanitizeException {
        Fixture f = new Fixture();
        for (String in : new String[] {"p { color: red; margin: 0 auto; }", "a:hover, a:focus { text-decoration: underline }",
            "table { border-collapse: collapse; width: 100% }", "p { font: bold 12px/1.5 serif !important }",
            "@media screen and (min-width: 600px) { p { color: blue } }", "div > p + p ~ span { margin: -1.5em }",
            "p::first-line { font-variant: small-caps }", "td:nth-child(2n+1) { padding: 1px 2px 3px 4px }",
            "p { background: rgb(1, 2, 3) }", "p { transform: translate(10px, 20px) rotate(45deg) }",
            "@font-face { font-family: serif; src: local(serif) format(\"woff2\") }"}) {
            String out;
            try {
                out = f.sheet(in);
            } catch (SanitizeException e) {
                throw new AssertionError("refused: " + in, e);
            }
            // font-family and local() names are scrambled unless generic: compare only the sheets without them
            if (!in.startsWith("@font-face")) {
                Check.eq(in, out, "kept as written");
            }
        }
    }

    @Test
    public void escapesAreDecodedBeforeAWordIsJudged() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("p { color: red }", f.sheet("p { c\\6flor: \\72 ed }"), "an escaped keyword is the keyword, written plainly");
        String out = f.sheet("p { quillborne: \\76 antreck }");
        noWords(out);
        Check.isTrue(Pattern.matches("p \\{ [a-z]+: [a-z]+ \\}", out), "unknown names are scrambled whatever their spelling: " + out);
        String hex = f.sheet("p { content: \"\\71 uillborne\" }");
        noWords(hex);
        Check.isFalse(hex.contains("\\71"), "the escape does not survive: " + hex);
    }

    @Test
    public void unknownNamesAreScrambledNotKept() throws SanitizeException {
        Fixture f = new Fixture();
        String in = "quillborne { vantreck: marrowpins; color: brannoway; width: ostrelline(1) }";
        String out = f.sheet(in);
        noWords(out);
        Check.isTrue(out.contains("color:"), "a property of the list stays: " + out);
        Check.eq(in.length(), out.length(), "the shape stays");
    }

    @Test
    public void scriptCapableCssNeverSurvives() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.sheet("p { width: expression(alert(quillborne)); behavior: url(quillborne.htc); "
                + "-moz-binding: url(quillborne.xml#x); -ms-behavior: url(x.htc); BEHAVIOR : none }");
        noWords(out);
        for (String w : new String[] {"expression", "behavior", "binding", "alert"}) {
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains(w), w + " survives: " + out);
        }
        String esc = f.sheet("p { \\62 ehavior: x; w\\69 dth: \\65 xpression(1) }");
        for (String w : new String[] {"expression", "behavior"}) {
            Check.isFalse(esc.toLowerCase(Locale.ROOT).contains(w), w + " survives an escape: " + esc);
        }
        Check.isFalse(f.sheet("@import url(data:text/css,p{color:red});").contains("data:"), "a data: import is not kept");
    }

    @Test
    public void classAndIdSelectorsMapAsTheHtmlNamesDo() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.sheet(".quillborne .vantreck#marrowpins, [class~=brannoway] { color: red }");
        String q = f.engine.text("quillborne");
        String v = f.engine.text("vantreck");
        String m = f.engine.text("marrowpins");
        String b = f.engine.text("brannoway");
        Check.eq("." + q + " ." + v + "#" + m + ", [class~=" + b + "] { color: red }", out, "one mapping for names everywhere");
        noWords(out);
    }

    @Test
    public void selectorsKeepOnlyWhatThePageVocabularyKnows() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("a[href] { color: red }", f.sheet("a[href] { color: red }"), "a known attribute name");
        String out = f.sheet("a[quillborne=\"vantreck\"], quillborne[href^=\"marrowpins\"], :is(.brannoway, #ostrelline) > p {}");
        noWords(out);
        Check.isTrue(out.contains("[href^="), "known names stay: " + out);
        Check.isTrue(out.contains(":is("), "a pseudo-class of the list stays: " + out);
        String pseudo = f.sheet("p:quillborne(vantreck) {}");
        noWords(pseudo);
    }

    @Test
    public void stringsAndCommentsAreScrambled() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.sheet("/* quillborne vantreck */ p::before { content: \"marrowpins \\\"brannoway\\\"\" } /* ostrelline */");
        noWords(out);
        Check.isTrue(out.startsWith("/* ") && out.contains("*/ p::before { content: \""), "markup and structure stay: " + out);
    }

    @Test
    public void urlsGoThroughTheHost() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.sheet("p { background: url(https://plovercorp.com/quillborne.png) } "
                + "p { background: url('https://plovercorp.com/vantreck.png') } @import \"https://plovercorp.com/marrowpins.css\"; "
                + "@import url(https://plovercorp.com/brannoway.css) screen;");
        noWords(out);
        Check.eq(4, f.urls, "every URL went to the host");
        Check.isTrue(out.contains("@import "), "the rule stays: " + out);
    }

    @Test
    public void customPropertiesAndTheirValuesAreScrambled() throws SanitizeException {
        Fixture f = new Fixture();
        String out = f.sheet(":root { --quillborne: vantreck 12px red; --x: { marrowpins: brannoway } } p { color: var(--quillborne) }");
        noWords(out);
        Check.isTrue(out.contains("--"), "the dashes stay: " + out);
        Check.isTrue(out.contains("var("), "var() stays: " + out);
        int a = out.indexOf("--");
        String name = out.substring(a, out.indexOf(':', a));
        Check.eq(2, out.split(Pattern.quote(name), -1).length - 1, "the name maps the same in both places: " + out);
    }

    @Test
    public void numbersBeyondTheBoundAreScrambled() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("p { margin: 1234px 0.1234em 12.5% }", f.sheet("p { margin: 1234px 0.1234em 12.5% }"), "within the bound");
        String big = f.sheet("p { width: 12345678px; height: 1.234567em }");
        Check.isFalse(big.contains("12345678"), "a long integer is scrambled: " + big);
        Check.isFalse(big.contains("234567"), "a long fraction is scrambled: " + big);
        Check.isTrue(big.contains("px") && big.contains("em"), "the units stay: " + big);
        String hex = f.sheet("p { color: #a1b2c3; background: #fff }");
        Check.isFalse(hex.contains("a1b2c3") || hex.contains("#fff"), "hexadecimal colours are scrambled: " + hex);
    }

    @Test
    public void officeVocabularyStays() throws SanitizeException {
        Fixture f = new Fixture();
        String in = "p { mso-style-parent: none; mso-pagination: widow-orphan; mso-bidi-font-size: 10pt; mso-hide: all }";
        Check.eq(in, f.sheet(in), "mso properties and their keywords");
        String name = f.sheet("p { mso-style-name: \"Quillborne Vantreck\"; mso-quillborne: x }");
        noWords(name);
        Check.isTrue(name.contains("mso-style-name"), "the property stays: " + name);
    }

    @Test
    public void atRulesAreChecked() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("@charset \"utf-8\";", f.sheet("@charset \"utf-8\";"), "a known charset");
        noWords(f.sheet("@charset \"quillborne\";"));
        String out = f.sheet("@quillborne vantreck { p { color: red } } @keyframes marrowpins { from { opacity: 0 } to { opacity: 1 } }");
        noWords(out);
        Check.isTrue(out.contains("from {") && out.contains("opacity: 0"), "keyframe selectors and properties stay: " + out);
        String page = f.sheet("@page :first { margin: 1in } @page WordSection1 { size: 8.5in 11in }");
        Check.isTrue(page.contains("@page :first") && page.contains("@page WordSection1"), "Word's page names stay: " + page);
    }

    @Test
    public void declarationsAndSingleValues() throws SanitizeException {
        Fixture f = new Fixture();
        Check.eq("color: red; margin: 0", f.css.declarations("color: red; margin: 0"), "a style attribute");
        String out = f.css.declarations("quillborne: vantreck; color:marrowpins");
        noWords(out);
        Check.eq("red", f.css.value("red", "fill"), "an SVG presentation value");
        Check.eq("none", f.css.value("none", "stroke"), "none");
        noWords(f.css.value("url(#quillborne)", "fill"));
        noWords(f.css.value("quillborne", "fill"));
    }

    @Test
    public void brokenCssIsRewrittenNotRefused() throws SanitizeException {
        Fixture f = new Fixture();
        for (String in : new String[] {"p { color: quillborne", "}} p { x: y }{", "@media {", "p { content: \"quillborne", "/* quillborne",
            "p { background: url(quillborne", "p { a: (b [c { d } ) ] }", ";;;", "{", "}", "p {{{{ quillborne"}) {
            noWords(f.sheet(in));
        }
    }

    @Test
    public void limitsEndTheRunWithExit8() {
        Fixture f = new Fixture();
        String deep = "a{".repeat(CssRewriter.MAX_DEPTH + 10);
        SanitizeException e = Check.fails(SanitizeException.class, () -> f.sheet(deep), "nesting");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit code of deep nesting");
        String blocks = "(".repeat(CssRewriter.MAX_DEPTH + 10);
        SanitizeException e2 = Check.fails(SanitizeException.class, () -> f.sheet("p { a: " + blocks + " }"), "parentheses");
        Check.eq(ExitCode.RESOURCE_LIMIT, e2.code(), "exit code of deep parentheses");
    }

    @Test
    public void theNumberRuleAlone() {
        Fixture f = new Fixture();
        Check.eq("12.5", f.css.number("12.5"), "short");
        Check.eq("-0.0001", f.css.number("-0.0001"), "signed");
        Check.eq("1e3", f.css.number("1e3"), "exponent");
        String big = f.css.number("-123456.789012");
        Check.isTrue(big.startsWith("-") && big.contains("."), "sign and point stay: " + big);
        Check.isFalse(big.contains("123456") || big.contains("789012"), "digits change: " + big);
    }
}

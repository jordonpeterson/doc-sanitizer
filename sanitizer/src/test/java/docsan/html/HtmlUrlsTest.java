package docsan.html;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** M6-2: what URL-bearing attribute values become (PLAN.md 3d, 3i; CONTRACT C3, C7). Every word is invented. */
public class HtmlUrlsTest {
    private static final List<String> WORDS = List.of("plovercorp", "quillborne", "vantreck", "marrowpins",
            "brannoway", "ostrelline", "intranet", "harrowgate");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)^(?:https://example\\.invalid(?:[/?#].*)?|mailto:[^@]*@example\\.invalid)$");

    private static HtmlUrls urls(KeptTokens kept) {
        String text = String.join(" ", WORDS);
        return new HtmlUrls(new ScrambleEngine(RunKey.fromSeed("html urls".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(text)), kept);
    }

    private static void noWords(String out, String what) {
        for (String w : WORDS) {
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains(w), "word survives in " + what + ": " + out);
        }
    }

    @Test
    public void everyAbsoluteFormGoesToThePlaceholderHost() throws SanitizeException {
        HtmlUrls u = urls(new KeptTokens());
        String[] in = {"https://intranet.plovercorp.com/quillborne/vantreck.pdf?user=brannoway#marrowpins",
            "HTTP://plovercorp.com", "ftp://plovercorp.com/marrowpins.txt", "//plovercorp.com/quillborne",
            "\\\\plovercorp\\share\\brannoway\\vantreck.docx", "file:///C:/Users/brannoway/Quillborne.html",
            "C:\\Users\\brannoway\\vantreck.html", "tel:+15551234567", "about:blank", "  https://plovercorp.com/x \t",
            "ht\ttps://plovercorp.com/quillborne", "mailto:quillborne@plovercorp.com?subject=marrowpins",
            "MAILTO:brannoway@plovercorp.com"};
        for (String t : in) {
            String o = u.url(t);
            Check.isTrue(PLACEHOLDER.matcher(o).matches(), "placeholder form: " + t + " -> " + o);
            noWords(o, t);
            Check.isFalse(o.contains("\\") || o.contains(" ") || o.contains("C:"), "no path syntax: " + o);
        }
    }

    @Test
    public void relativeReferencesStayRelativeAndEveryNameIsScrambled() throws SanitizeException {
        HtmlUrls u = urls(new KeptTokens());
        for (String t : new String[] {"quillborne/vantreck.html", "../marrowpins/brannoway.png?q=ostrelline#intranet",
            "/harrowgate/plovercorp.css", "./vantreck", "?quillborne=1", "#marrowpins"}) {
            String o = u.url(t);
            Check.isFalse(UrlRewriterAbsolute.is(o), "still relative: " + t + " -> " + o);
            noWords(o, t);
        }
        Check.eq("", u.url(""), "empty");
        Check.eq("  ", u.url("  "), "white space only");
        Check.eq("#", u.url("#"), "bare fragment");
        String o = u.url("../quillborne/./vantreck.html");
        Check.isTrue(o.startsWith("../") && o.contains("/./"), "dot segments stay: " + o);
    }

    /** One alias so the test reads as what it checks. */
    private static final class UrlRewriterAbsolute {
        static boolean is(String s) {
            return docsan.url.UrlRewriter.absolute(s);
        }
    }

    @Test
    public void aFragmentMapsLikeTheNameItPointsAt() throws SanitizeException {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("html urls".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(String.join(" ", WORDS)));
        HtmlUrls u = new HtmlUrls(e, new KeptTokens());
        Check.eq("#" + e.text("quillborne-2"), u.url("#quillborne-2"), "same text, same output");
        Check.eq("page.html#" + e.text("marrowpins"), "page.html#" + e.text("marrowpins"), "sanity");
        Check.isTrue(u.url("vantreck.html#marrowpins").endsWith("#" + e.text("marrowpins")), "after a path");
        Check.isTrue(u.url("https://plovercorp.com/a#marrowpins").endsWith("#" + e.text("marrowpins")), "absolute");
    }

    @Test
    public void aBaseStaysConsistentWithTheLinksUnderIt() throws Exception {
        HtmlUrls u = urls(new KeptTokens());
        String[][] cases = {{"https://plovercorp.com/quillborne/vantreck/", "marrowpins/brannoway.html"},
            {"https://plovercorp.com/quillborne/vantreck/", "../brannoway.html?x=ostrelline#intranet"},
            {"https://plovercorp.com/quillborne/vantreck/", "/harrowgate/a.png"},
            {"https://plovercorp.com/quillborne/vantreck/", "#marrowpins"},
            {"https://plovercorp.com/quillborne/vantreck/index.html", "marrowpins.html"}};
        for (String[] c : cases) {
            String base = u.url(c[0]);
            Check.isTrue(base.startsWith("https://example.invalid/"), "base: " + base);
            if (c[0].endsWith("/")) {
                Check.isTrue(base.endsWith("/"), "a folder base is still a folder: " + base);
            }
            String viaOriginal = u.url(URI.create(c[0]).resolve(c[1]).toString());
            String viaRewritten = URI.create(base).resolve(u.url(c[1])).toString();
            Check.eq(viaOriginal, viaRewritten, "resolving commutes with rewriting: " + c[0] + " + " + c[1]);
        }
    }

    @Test
    public void javascriptKeepsItsSchemeAndScramblesTheBody() throws SanitizeException {
        KeptTokens kept = new KeptTokens();
        HtmlUrls u = urls(kept);
        for (String t : new String[] {"javascript:alert('quillborne')", "JavaScript:void(vantreck)",
            "  java\nscript:marrowpins(1)", "javascript:"}) {
            String o = u.url(t);
            Check.isTrue(o.startsWith("javascript:"), "scheme kept: " + o);
            noWords(o, t);
        }
        Check.eq(u.url("javascript:alert(1)").length(), "javascript:alert(1)".length(), "same length");
    }

    @Test
    public void aDataUrlIsDecodedAndSanitized() throws SanitizeException {
        // M6-4 built data: URLs. Without a document around the URL only text payloads are taken; HTML is exit 6.
        HtmlUrls u = urls(new KeptTokens());
        Check.eq("data:text/plain;base64,AAAA", u.url("data:text/plain;base64,AAAA"), "three NUL bytes: no unit");
        String o = u.url("da\nta:,quillborne");
        Check.isTrue(o.startsWith("data:,") && o.length() == "data:,quillborne".length(), "text scrambled: " + o);
        noWords(o, "a text payload");
        try {
            u.url(" DATA:text/html,%3Cp%3E");
            Check.isTrue(false, "no exit for an HTML payload without a document");
        } catch (SanitizeException e) {
            Check.eq(6, e.code().code(), "exit 6 for an HTML payload with no HTML handler");
        }
    }

    @Test
    public void srcsetKeepsItsGrammarAndScramblesTheUrls() throws SanitizeException {
        HtmlUrls u = urls(new KeptTokens());
        String in = "https://plovercorp.com/quillborne.png 1x, vantreck/a,b.png 2.5x ,marrowpins.png 640w,\n"
                + "  brannoway.png  ,ostrelline.png 100000w, intranet.png 1x 2x(a, b)  ";
        String out = u.srcset(in);
        noWords(out, in);
        Check.isTrue(out.startsWith("https://example.invalid/"), "absolute candidate: " + out);
        Check.isTrue(out.contains(" 1x, ") && out.contains(" 2.5x ,") && out.contains(" 640w,\n  "),
                "descriptors and separators stay: " + out);
        Check.isFalse(out.contains("100000w"), "a descriptor of 6 digits is scrambled: " + out);
        Check.eq("", u.srcset(""), "empty");
        Check.eq(" , ", u.srcset(" , "), "separators only");
    }

    @Test
    public void aTrailingCommaEndsTheUrlLikeInABrowser() throws SanitizeException {
        HtmlUrls u = urls(new KeptTokens());
        String out = u.srcset("a.png, b.png,,c.png 2x");
        Check.eq(3L, out.chars().filter(c -> c == ',').count(), "the commas stay: " + out);
        Check.isTrue(out.contains(",,"), "an empty slot stays: " + out);
        Check.isTrue(out.endsWith(" 2x"), out);
    }

    @Test
    public void refreshKeepsDelayAndKeywordAndScramblesTheUrl() throws SanitizeException {
        KeptTokens kept = new KeptTokens();
        HtmlUrls u = urls(kept);
        String[][] cases = {{"900; url=https://plovercorp.com/quillborne", "900; url=https://example.invalid/"},
            {"0;URL='https://plovercorp.com/a b'", "0;URL='https://example.invalid/"},
            {"5, url = \"vantreck/page.html\"", "5, url = \""},
            {"3 marrowpins/x.html", "3 "}, {"2.5;brannoway.html", "2.5;"}, {"12", "12"}, {" 7 ", " 7 "}};
        for (String[] c : cases) {
            String o = u.refresh(c[0]);
            Check.isTrue(o != null && o.startsWith(c[1]), c[0] + " -> " + o);
            noWords(o, c[0]);
        }
        Check.isTrue(u.refresh("1234567; url=x").matches("[0-9]{7}; url=.*") && !u.refresh("1234567; url=x").startsWith("1234567"),
                "a long delay is scrambled");
        for (String bad : new String[] {"quillborne", "url=x", "5x", "5; url", "5; url x", "", ";"}) {
            Check.isTrue(u.refresh(bad) == null, "not refresh grammar: <" + bad + ">");
        }
        String quoted = u.refresh("0; url='a'b'");
        Check.isTrue(quoted != null && quoted.startsWith("0; url='"), quoted);
    }

    @Test
    public void aListOfUrlsIsRewrittenOneByOne() throws SanitizeException {
        HtmlUrls u = urls(new KeptTokens());
        String out = u.urls("https://plovercorp.com/a  quillborne/b.html\nmailto:vantreck@plovercorp.com");
        noWords(out, "list");
        String[] parts = out.split("\\s+");
        Check.eq(3, parts.length, out);
        Check.isTrue(parts[0].startsWith("https://example.invalid/") && parts[2].startsWith("mailto:"), out);
        Check.isTrue(out.contains("  ") && out.contains("\n"), "white space stays: " + out);
    }

    @Test
    public void attributeEncodingNeverEmitsANamedReference() {
        Check.eq("a&#38;b&#60;c&#62;d&#34;e", HtmlRewriter.encodeAttribute("a&b<c>d\"e", '"'), "double quoted");
        Check.eq("a&#38;b&#39;c\"d", HtmlRewriter.encodeAttribute("a&b'c\"d", '\''), "single quoted");
        String unq = HtmlRewriter.encodeAttribute("a b=c'd\"e`f>g", '\0');
        Check.eq("a&#32;b&#61;c&#39;d&#34;e&#96;f&#62;g", unq, "unquoted");
    }
}

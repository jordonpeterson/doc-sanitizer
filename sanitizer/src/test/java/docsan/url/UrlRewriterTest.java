package docsan.url;

import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** M3-2: external relationship targets go to the placeholder host (CONTRACT C3, 1.8; PLAN.md 3i). Invented words. */
public class UrlRewriterTest {
    /** The forms CONTRACT 1.8 allows for an external target. */
    private static final Pattern OK = Pattern.compile(
            "(?i)^(?:https?://example\\.invalid(?:[/?#].*)?|mailto:[^@]*@example\\.invalid)$");
    private static final List<String> WORDS = List.of("plovercorp", "quillborne", "vantreck", "marrowpins",
            "brannoway", "ostrelline", "share", "users", "intranet");

    private static UrlRewriter rewriter(KeptTokens kept) {
        String text = String.join(" ", WORDS);
        return new UrlRewriter(new ScrambleEngine(RunKey.fromSeed("url seed".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(text)), kept);
    }

    @Test
    public void everyExternalFormGoesToThePlaceholder() {
        KeptTokens kept = new KeptTokens();
        UrlRewriter u = rewriter(kept);
        String[] in = {
            "https://intranet.plovercorp.com/quillborne/vantreck.docx?user=brannoway#marrowpins",
            "http://plovercorp.com",
            "ftp://plovercorp.com/marrowpins.txt",
            "\\\\plovercorp\\share\\Users\\brannoway\\vantreck.xlsx",
            "//plovercorp.com/quillborne",
            "file:///C:/Users/brannoway/Templates/Quillborne.dotm",
            "file://plovercorp/share/vantreck.dotx",
            "C:\\Users\\brannoway\\vantreck.docx",
            "D:/marrowpins",
            "../Quillborne/vantreck.docx",
            "vantreck.docx",
            "#marrowpins",
            "  https://plovercorp.com/x  ",
            "onenote:///\\\\plovercorp\\Ostrelline\\notes.one",
            "mailto:quillborne.vantreck@plovercorp.com?subject=marrowpins",
            "MAILTO:brannoway@plovercorp.com",
            "mailto:",
        };
        for (String t : in) {
            String o = u.external(t);
            Check.isTrue(OK.matcher(o).matches(), "placeholder form: " + t + " -> " + o);
            for (String w : WORDS) {
                Check.isFalse(o.toLowerCase(Locale.ROOT).contains(w), "word survives: " + t + " -> " + o);
            }
            Check.isFalse(o.contains("\\") || o.contains(" ") || o.contains("C:"), "no path syntax left: " + o);
        }
        Check.isTrue(u.external("https://plovercorp.com/a/vantreck.docx").matches(
                "https://example\\.invalid/[a-z]/[a-z]{8}\\.docx"), "segments scrambled in shape, extension kept");
        Check.isTrue(u.external("mailto:quillborne@plovercorp.com").matches("mailto:[a-z]{10}@example\\.invalid"),
                "mailbox scrambled in shape");
        Check.eq(u.external("https://a.example/Vantreck"), u.external("\\\\b\\Vantreck"),
                "one mapping: the host never matters, the same segment maps the same");
        Check.isTrue(kept.test("example") && kept.test("invalid") && kept.test("https") && kept.test("mailto"),
                "the words the tool writes are kept on purpose");
    }

    /** Review M3-2-a2: an extension a segment keeps is kept on purpose, so the self-check matches the output. */
    @Test
    public void keptExtensionsAreRecorded() {
        for (String ext : List.of("docx", "dotm", "csv", "pptx", "xlsx")) {
            KeptTokens kept = new KeptTokens();
            String o = rewriter(kept).external("https://plovercorp.com/a/Quillborne." + ext + "?x=" + ext);
            Check.isTrue(o.contains("." + ext + "?"), "extension kept: " + o);
            Check.isTrue(kept.test(ext), "and recorded: " + ext);
        }
        KeptTokens kept = new KeptTokens();
        rewriter(kept).external("https://plovercorp.com/Quillborne.vantreck");
        Check.isFalse(kept.test("vantreck"), "an unknown extension is scrambled, never recorded");
        KeptTokens rel = new KeptTokens();
        rewriter(rel).relative("../Quillborne.docx");
        Check.isTrue(rel.test("docx"), "relative references record it too");
    }

    @Test
    public void escapesAreDecodedAndReapplied() {
        UrlRewriter u = rewriter(new KeptTokens());
        String o = u.external("https://plovercorp.com/Quillborne%20vantreck/%C3%A9t%C3%A9.docx?q=a%26b");
        Check.isTrue(o.matches("https://example\\.invalid/[A-Z][a-z]{9}%20[a-z]{8}/(%[0-9A-F]{2}){2}[a-z]"
                + "(%[0-9A-F]{2}){2}\\.docx\\?[a-z]=[a-z]%26[a-z]"), "escapes at the same places: " + o);
        Check.isFalse(o.contains("%C3%A9t%C3%A9"), "the escaped word changed too");
        String spaces = u.external("https://plovercorp.com/a b\"c<d>");
        Check.isTrue(spaces.matches("https://example\\.invalid/[a-z]%20[a-z]%22[a-z]%3C[a-z]%3E"),
                "characters a URI cannot hold are escaped: " + spaces);
        String bad = u.external("https://plovercorp.com/%ZZ%C3");
        Check.isTrue(bad.matches("https://example\\.invalid/%25[A-Z]{2}%25[A-Z]\\d"), "a malformed escape is text: " + bad);
    }

    @Test
    public void relativeReferencesStayRelative() {
        UrlRewriter u = rewriter(new KeptTokens());
        String o = u.relative("../Quillborne/./vantreck.docx#marrowpins");
        Check.isTrue(o.matches("\\.\\./[A-Z][a-z]{9}/\\./[a-z]{8}\\.docx#[a-z]{10}"), "shape kept: " + o);
        Check.isTrue(UrlRewriter.absolute("\\\\x\\y") && UrlRewriter.absolute("C:\\a") && UrlRewriter.absolute("//x")
                && UrlRewriter.absolute("http://x") && !UrlRewriter.absolute("a/b.xml")
                && !UrlRewriter.absolute("../a"), "what points outside");
        Check.eq(null, UrlRewriter.scheme("C:\\a"), "a drive is no scheme");
        Check.eq("https", UrlRewriter.scheme("HTTPS://x"), "scheme");
    }

    /** M6-4, H16: a relative link between archive members follows the members' output names. */
    @Test
    public void aLinkToAnotherMemberFollowsItsOutputName() {
        java.util.Map<String, String> names = java.util.Map.of(
                "Quillborne.htm", "Xqzzmbkrne.htm",
                "Quillborne_files", "Xqzzmbkrne_files", "Quillborne_files/", "Xqzzmbkrne_files/",
                "Quillborne_files/image 001.png", "Quillborne_files/kqwmz 731.png".replace("Quillborne", "Xqzzmbkrne"),
                "Quillborne_files/filelist.xml", "Xqzzmbkrne_files/tpwhrovn.xml");
        KeptTokens kept = new KeptTokens();
        UrlRewriter u = rewriter(kept);
        java.util.function.UnaryOperator<String> out = names::get;
        String page = "Quillborne.htm";
        String list = "Quillborne_files/filelist.xml";
        Check.eq("Xqzzmbkrne_files/kqwmz%20731.png", u.member("Quillborne_files/image%20001.png", page, out),
                "escapes re-applied where they were");
        Check.eq("./Xqzzmbkrne_files/tpwhrovn.xml", u.member("./Quillborne_files/filelist.xml", page, out), "dot");
        Check.eq("../Xqzzmbkrne.htm", u.member("../Quillborne.htm", list, out), "up from the folder");
        Check.eq("tpwhrovn.xml", u.member("filelist.xml", list, out), "beside it");
        Check.eq("Xqzzmbkrne_files/", u.member("Quillborne_files/", page, out), "a folder");
        String q = u.member("Quillborne.htm?quillborne=1#vantreck", list.replace("Quillborne_files/", ""), out);
        Check.isTrue(q != null && q.startsWith("Xqzzmbkrne.htm?") && q.contains("#"), "query and fragment: " + q);
        Check.isFalse(q.toLowerCase(java.util.Locale.ROOT).contains("quillborne")
                || q.toLowerCase(java.util.Locale.ROOT).contains("vantreck"), "scrambled: " + q);
        Check.eq(null, u.member("vantreck.htm", page, out), "no such member");
        Check.eq(null, u.member("../Quillborne.htm", page, out), "above the archive");
        Check.eq(null, u.member("/Quillborne.htm", page, out), "absolute path");
        Check.eq(null, u.member("https://plovercorp.com/Quillborne.htm", page, out), "a scheme");
        Check.eq(null, u.member("#vantreck", page, out), "a fragment only");
        Check.eq(null, u.member("Quillborne_files%2Ffilelist.xml", page, out), "an escaped separator");
        Check.eq(null, u.member("Quillborne_files//filelist.xml", page, out), "an empty segment");
        Check.eq(null, u.member("Quillborne.htm", null, out), "no member to stand in");
    }
}

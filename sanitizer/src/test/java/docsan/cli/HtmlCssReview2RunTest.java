package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Review M6-3-c (round 2): attribute names in CSS keep author text only when the page has that attribute, and a heading
 * directly inside an integration point does not crash. The twelve pages under {@code docsan/html/review-m63c/} are the
 * reviewer's fuzz pages that crashed (invented words starting with {@code qv}, random 9-digit numbers).
 */
public class HtmlCssReview2RunTest {
    private static String page(String body) {
        return "<!DOCTYPE html><html><head><title>t</title></head><body>" + body + "</body></html>";
    }

    private static Sandbox.Result run(byte[] in, Sandbox[] keep) throws Exception {
        Sandbox s = new Sandbox("a.html", in);
        keep[0] = s;
        return s.run(s.args());
    }

    private static String sanitize(String html) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), StandardCharsets.UTF_8);
        }
    }

    private static void absent(String out, String... words) {
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : words) {
            Check.isFalse(low.contains(w.toLowerCase(Locale.ROOT)), w + " survives in " + out);
        }
    }

    @Test
    public void freeTextInADataSelectorIsScrambled() throws Exception {
        String a = sanitize(page("<style>[data-Patient\\ Quillborne\\ Zorkowski\\,\\ SSN\\ 987654321]{color:red}</style><p>x</p>"));
        absent(a, "patient", "quillborne", "zorkowski", "987654321");
        String b = sanitize(page("<p style=\"content:attr(data-Quillborne\\ Zorkowski\\ 987654321)\">x</p>"));
        absent(b, "quillborne", "zorkowski", "987654321");
        String c = sanitize(page("<style>[xmlns\\:Quillborne\\ Zorkowski\\ 987654321]{color:red}</style><p>x</p>"));
        absent(c, "quillborne", "zorkowski", "987654321");
    }

    @Test
    public void aDataNameIsKeptOnlyWhenThePageHasThatAttribute() throws Exception {
        String absentAttr = sanitize(page("<style>[data-quillborne]{color:red}</style><p>x</p>"));
        absent(absentAttr, "quillborne");
        Check.isTrue(absentAttr.contains("[data-"), "the prefix stays: " + absentAttr);
        String present = sanitize(page("<style>[data-quillborne]{color:red}</style><p data-Quillborne=\"1\">x</p>"));
        Check.isTrue(present.contains("[data-quillborne]{") && present.contains("<p data-Quillborne="),
                "an attribute of the page, even after the style: " + present);
        String escaped = sanitize(page("<style>[data-quill\\62 orne]{color:red}</style><p data-quillborne=\"1\">x</p>"));
        Check.isFalse(escaped.contains("[data-quill\\62 orne]") || escaped.contains("[data-quillborne]"),
                "a name spelled with escapes is not kept: " + escaped);
        String cc = sanitize(page("<style>[data-quillborne]{color:red}</style><!--[if gte mso 9]><p data-quillborne=\"1\">x</p>"
                + "<![endif]-->"));
        Check.isTrue(cc.contains("[data-quillborne]{"), "an attribute inside a conditional comment counts: " + cc);
    }

    @Test
    public void aHeadingDirectlyInsideAnIntegrationPointIsInserted() throws Exception {
        absent(sanitize(page("<svg><foreignObject><h1>Quillborne</h1></foreignObject></svg>")), "quillborne");
        absent(sanitize(page("<math><mi><h2>Quillborne</h2></mi></math>")), "quillborne");
        absent(sanitize(page("<svg><foreignObject><div><h1>Quillborne</h1></div></foreignObject></svg>")), "quillborne");
    }

    @Test
    public void theReviewersFuzzPagesDoNotCrash() throws Exception {
        Pattern planted = Pattern.compile("qv[a-z]{4,}|[0-9]{9}");
        for (int k = 1; k <= 12; k++) {
            byte[] in = Files.readAllBytes(TestPaths.resource("docsan/html/review-m63c/p" + k + ".html"));
            Sandbox[] box = new Sandbox[1];
            try {
                Sandbox.Result r = run(in, box);
                Check.isTrue(r.exit() == 0 || r.exit() == 6, "p" + k + ": exit " + r.exit() + " " + r.stderr());
                Check.isFalse(r.stderr().contains("Exception"), "p" + k + ": no stack trace");
                java.util.Set<String> words = new java.util.HashSet<>();
                java.util.regex.Matcher m = planted.matcher(new String(in, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT));
                while (m.find()) {
                    words.add(m.group());
                }
                for (String f : TestPaths.listing(box[0].out)) {
                    String out = new String(Files.readAllBytes(box[0].out.resolve(f)), StandardCharsets.UTF_8);
                    for (String w : words) {
                        Check.isFalse(out.toLowerCase(Locale.ROOT).contains(w), "p" + k + ": " + w + " in " + out);
                    }
                }
            } finally {
                if (box[0] != null) {
                    box[0].close();
                }
            }
        }
    }
}

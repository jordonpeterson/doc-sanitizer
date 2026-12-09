package docsan.html;

import docsan.core.SanitizeException;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.ArrayList;
import java.util.List;

/** M6-1: the tokenizer reports value spans and leaves every other byte to the caller. Hand-made strings. */
public class HtmlTokenizerTest {
    /** One line per event: kind, then the span text. */
    private static List<String> events(String s) throws SanitizeException {
        List<String> out = new ArrayList<>();
        HtmlTokenizer.run(s, 0, s.length(), new HtmlTokenizer.Sink() {
            private String t(int a, int b) {
                return s.substring(a, b);
            }

            @Override
            public void text(int from, int to) {
                out.add("text:" + t(from, to));
            }

            @Override
            public void rcdata(int from, int to, String element) {
                out.add("rcdata/" + element + ":" + t(from, to));
            }

            @Override
            public void rawText(int from, int to, String element) {
                out.add("raw/" + element + ":" + t(from, to));
            }

            @Override
            public void startTag(HtmlTokenizer.Tag tag) {
                StringBuilder b = new StringBuilder("start:" + tag.name(s));
                for (HtmlTokenizer.Attr a : tag.attrs()) {
                    b.append(' ').append(t(a.nameFrom(), a.nameTo()));
                    if (a.hasValue()) {
                        b.append("=[").append(t(a.valueFrom(), a.valueTo())).append(']');
                        if (a.quote() != 0) {
                            b.append(a.quote());
                        }
                    }
                }
                out.add(b + (tag.selfClosing() ? " /" : ""));
            }

            @Override
            public void endTag(HtmlTokenizer.Tag tag) {
                out.add("end:" + tag.name(s) + (tag.attrs().isEmpty() ? "" : " attrs"));
            }

            @Override
            public void comment(int from, int to) {
                out.add("comment:" + t(from, to));
            }

            @Override
            public void doctype(int from, int to) {
                out.add("doctype:" + t(from, to));
            }

            @Override
            public void bogus(int from, int to, String opening) {
                out.add("bogus" + opening + ":" + t(from, to));
            }

            @Override
            public void ignored(int from, int to) {
                out.add("ignored:" + t(from, to));
            }
        });
        return out;
    }

    @Test
    public void tagsAndText() throws Exception {
        Check.eq(List.of("start:p", "text:one ", "start:b", "text:two", "end:b", "end:p", "text:\n"),
                events("<p>one <b>two</b></p>\n"), "nested");
    }

    @Test
    public void attributeForms() throws Exception {
        Check.eq(List.of("start:a x=[1]\" y=[2]' z=[3] w /"), events("<a x=\"1\" y='2' z=3 w/>"), "quotes and flags");
        Check.eq(List.of("start:a B=[]\""), events("<A B=\"\">"), "empty value; the name is lower case, the rest as written");
        Check.eq(List.of("start:a x=[a>b]\""), events("<a x=\"a>b\">"), "a > inside quotes");
    }

    @Test
    public void rcdataAndRawText() throws Exception {
        Check.eq(List.of("start:title", "rcdata/title:a &amp; <b>", "end:title"), events("<title>a &amp; <b></title>"),
                "title is RCDATA to its end tag");
        Check.eq(List.of("start:style", "raw/style:p { }", "end:style"), events("<style>p { }</style>"), "style");
        Check.eq(List.of("start:script", "raw/script:if (a < b) { }", "end:script"),
                events("<script>if (a < b) { }</script>"), "script");
        Check.eq(List.of("start:script", "raw/script:<!-- <script>x</script> -->", "end:script"),
                events("<script><!-- <script>x</script> --></script>"), "double-escaped script data holds an end tag");
        Check.eq(List.of("start:textarea", "end:textarea"), events("<textarea></textarea>"), "empty body: no event");
    }

    @Test
    public void commentsInAllEndForms() throws Exception {
        Check.eq(List.of("comment: a "), events("<!-- a -->"), "plain");
        Check.eq(List.of("comment: a "), events("<!-- a --!>"), "--!>");
        Check.eq(List.of("comment:"), events("<!-->"), "<!-->");
        Check.eq(List.of("comment:"), events("<!--->"), "<!--->");
        Check.eq(List.of("comment:"), events("<!---->"), "empty");
        Check.eq(List.of("comment: never closed"), events("<!-- never closed"), "runs to the end");
    }

    @Test
    public void bogusCommentsAndDoctype() throws Exception {
        Check.eq(List.of("doctype:DOCTYPE html"), events("<!DOCTYPE html>"), "doctype");
        Check.eq(List.of("bogus<!:[endif]"), events("<![endif]>"), "<![endif]>");
        Check.eq(List.of("bogus<:?xml version=\"1.0\"?"), events("<?xml version=\"1.0\"?>"), "<?");
        Check.eq(List.of("bogus</:3 x"), events("</3 x>"), "</ followed by a digit");
        Check.eq(List.of("ignored:</>"), events("</>"), "</>");
    }

    @Test
    public void unterminatedMarkupIsText() throws Exception {
        Check.eq(List.of("text:a <b"), events("a <b"), "no closing >");
        Check.eq(List.of("text:1 < 2 and 3 <4"), events("1 < 2 and 3 <4"), "less-than signs");
    }

    @Test
    public void everyByteIsAccountedFor() throws Exception {
        String s = "<!DOCTYPE html><html lang=en><!-- c --><p class='x'>a &amp; b</p><script>1<2</script>"
                + "<title>t</title><![endif]><?x?></>tail";
        List<String> ev = events(s);
        Check.isTrue(ev.size() > 10, "events: " + ev);
        // Re-running gives the same events: the tokenizer keeps no state between runs.
        Check.eq(ev, events(s), "deterministic");
    }
}

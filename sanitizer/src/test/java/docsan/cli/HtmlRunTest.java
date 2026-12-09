package docsan.cli;

import docsan.core.SanitizeException;
import docsan.html.HtmlTokenizer;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M6-1: an HTML file end to end through the controller, with pass 3 and the report. The sample page and every word in
 * it are hand-made ({@code src/test/resources/docsan/html/page.html}).
 */
public class HtmlRunTest {
    /** The distinctive words planted in page.html, in text, attributes, comments, the title and a conditional comment. */
    static final List<String> WORDS = List.of("harrowgate", "tidewrack", "pellimore", "dunstan", "wickersham",
            "corvindale", "quarterhouse", "bramblewick", "ostrander", "quayside", "thornapple", "lowermarsh", "alder",
            "fenwhistle", "gallowmere", "kestrelmoor", "harbour", "nettlecombe", "larkspur", "juniperwold",
            "umberleigh", "glise");

    static byte[] page() throws IOException {
        return Files.readAllBytes(TestPaths.resource("docsan/html/page.html"));
    }

    /** What the tokenizer sees besides values: tag and attribute names, quote marks, the kind and place of the rest. */
    static String skeleton(byte[] data, Charset cs) throws SanitizeException {
        String s = new String(data, cs);
        List<String> out = new ArrayList<>();
        HtmlTokenizer.run(s, 0, s.length(), new HtmlTokenizer.Sink() {
            @Override
            public void text(int from, int to) {
                out.add("text");
            }

            @Override
            public void rcdata(int from, int to, String element) {
                out.add("rcdata " + element);
            }

            @Override
            public void rawText(int from, int to, String element) {
                out.add("raw " + element);
            }

            private void tag(String kind, HtmlTokenizer.Tag t) {
                StringBuilder b = new StringBuilder(kind + " " + t.name(s));
                for (HtmlTokenizer.Attr a : t.attrs()) {
                    b.append(' ').append(s, a.nameFrom(), a.nameTo()).append(a.hasValue() ? "=" + (int) a.quote() : "");
                }
                out.add(b.toString());
            }

            @Override
            public void startTag(HtmlTokenizer.Tag t) {
                tag("start", t);
            }

            @Override
            public void endTag(HtmlTokenizer.Tag t) {
                tag("end", t);
            }

            @Override
            public void comment(int from, int to) {
                out.add("comment");
            }

            @Override
            public void doctype(int from, int to) {
                out.add("doctype " + s.substring(from, to).toLowerCase(Locale.ROOT));
            }

            @Override
            public void bogus(int from, int to, String opening) {
                out.add("bogus " + opening);
            }

            @Override
            public void ignored(int from, int to) {
                out.add("ignored");
            }
        });
        return String.join("\n", out);
    }

    private static Path only(Sandbox s) throws IOException {
        List<String> l = TestPaths.listing(s.out);
        Check.eq(1, l.size(), "one output file: " + l);
        return s.out.resolve(l.get(0));
    }

    private static void refused(String name, String html, int exit, String code) throws Exception {
        try (Sandbox s = new Sandbox(name, html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(exit, r.exit(), "exit for " + html);
            Check.isTrue(r.stderr().startsWith("docsan: " + code + " "), "log " + code + " for " + html + ": " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output for " + html);
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema for " + html);
            Check.eq(List.of(), s.strays(), "no stray writes");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
            String log = r.stderr() + new String(r.report(), StandardCharsets.UTF_8);
            Check.isFalse(log.toLowerCase(Locale.ROOT).contains("quillborne"), "the log and report carry no content");
        }
    }

    @Test
    public void aPageIsScrambledAndItsMarkupStays() throws Exception {
        byte[] in = page();
        try (Sandbox s = new Sandbox("page.html", in)) {
            Sandbox.Result r = s.run(s.args("--strictness", "strict"));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Check.eq("", r.stderr(), "nothing logged");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq("html", ((Map<?, ?>) m.get("input")).get("detected_type"), "detected by content");
            byte[] out = Files.readAllBytes(only(s));
            String text = new String(out, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(text.contains(w), "word survives: " + w);
            }
            Check.eq(skeleton(in, StandardCharsets.UTF_8), skeleton(out, StandardCharsets.UTF_8), "markup skeleton");
            Check.isTrue(text.contains("<meta charset=\"utf-8\">"), "the charset declaration is kept as written");
            Check.isTrue(text.contains("<html lang=\"en\">"), "lang kept");
            Check.isTrue(text.contains("width=\"640\" height=\"480\""), "sizes kept");
            Check.isTrue(text.contains("colspan=\"2\" align=\"left\""), "table attributes kept");
            Check.isTrue(text.contains("<o:documentproperties>"), "Office element inside a conditional comment kept");
            Check.isFalse(new String(out, StandardCharsets.UTF_8).equals(new String(in, StandardCharsets.UTF_8)), "changed");
            Check.eq(List.of(), s.strays(), "strays");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
        }
    }

    @Test
    public void sameSeedSameOutput() throws Exception {
        byte[] first;
        try (Sandbox s = new Sandbox("page.html", page())) {
            Check.eq(0, s.run(s.args()).exit(), "exit");
            first = Files.readAllBytes(only(s));
        }
        try (Sandbox s = new Sandbox("page.html", page())) {
            Check.eq(0, s.run(s.args()).exit(), "exit");
            Check.bytesEq(first, Files.readAllBytes(only(s)), "deterministic for the same seed");
        }
    }

    @Test
    public void lineEndingsAndOpaqueBytesStay() throws Exception {
        byte[] in = ("<p>Quillborne\r\nVantreck</p>\r\n<!-- Marrowpins -->\r\n").getBytes(StandardCharsets.UTF_8);
        try (Sandbox s = new Sandbox("a.html", in)) {
            Check.eq(0, s.run(s.args()).exit(), "exit");
            String out = new String(Files.readAllBytes(only(s)), StandardCharsets.UTF_8);
            Check.eq(in.length, out.length(), "same length");
            Check.eq(3, out.chars().filter(c -> c == '\r').count(), "carriage returns kept");
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains("quillborne"), "scrambled");
        }
    }

    @Test
    public void aLegacyEncodingIsKept() throws Exception {
        Charset cp = Charset.forName("windows-1252");
        byte[] in = "<meta charset=\"windows-1252\"><p>Quillborne café Vantreck</p>".getBytes(cp);
        try (Sandbox s = new Sandbox("a.html", in)) {
            Check.eq(0, s.run(s.args()).exit(), "exit; the declaration drives the decoding");
            byte[] out = Files.readAllBytes(only(s));
            Check.eq(in.length, out.length, "same length: one byte per character");
            String text = new String(out, cp);
            Check.isTrue(text.startsWith("<meta charset=\"windows-1252\"><p>"), "declaration kept");
            Check.isFalse(text.toLowerCase(Locale.ROOT).contains("quillborne"), "scrambled");
            Check.eq(skeleton(in, cp), skeleton(out, cp), "skeleton");
        }
    }

    @Test
    public void referencesAreScrambledWithoutBecomingNewOnes() throws Exception {
        byte[] in = "<p>Quillborne &amp; Vantreck &#233;glise &copy Marrowpins &lt;b&gt;</p>"
                .getBytes(StandardCharsets.UTF_8);
        try (Sandbox s = new Sandbox("a.html", in)) {
            Check.eq(0, s.run(s.args()).exit(), "exit; log " + s.run(s.args()).stderr());
            String out = new String(Files.readAllBytes(only(s)), StandardCharsets.UTF_8);
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains("glise"), "the word behind the reference is gone");
            Check.eq(skeleton(new String(in, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8),
                    skeleton(out.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no tag appears from a reference");
        }
    }

    /** References that the self-check would read raw (no semicolon, unquoted value, comment) must not leave a name. */
    @Test
    public void unchangedReferencesInPlacesReadRawAreRespelled() throws Exception {
        String[] pages = {"<p>Quillborne &amp Vantreck</p>", "<p title=Quillborne&amp;Vantreck>x</p>",
            "<!-- Quillborne &amp; Vantreck &lt; -->", "<!--[if gte mso 9]><p>Quillborne &amp; Vantreck</p><![endif]-->",
            "<p>&amp;&amp;&amp;Quillborne&#38;&#x26;Vantreck&amp</p>", "<p>Quillborne&nbsp;Vantreck&nbsp</p>"};
        for (String page : pages) {
            byte[] in = page.getBytes(StandardCharsets.UTF_8);
            try (Sandbox s = new Sandbox("a.html", in)) {
                Sandbox.Result r = s.run(s.args("--strictness", "strict"));
                Check.eq(0, r.exit(), "exit for " + page + "; log " + r.stderr());
                String out = new String(Files.readAllBytes(only(s)), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                Check.isFalse(out.contains("quillborne") || out.contains("vantreck"), "words gone in " + page);
                Check.eq(skeleton(in, StandardCharsets.UTF_8), skeleton(out.getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8), "skeleton of " + page);
            }
        }
    }

    @Test
    public void kindsOfHtmlThatAreNotBuiltEndTheRun() throws Exception {
        // M6-2 built the URL, name, script and srcdoc classes, M6-3 style and namespaces, M6-4 data: URLs. What remains
        // is VML data in conditional comments (base64, formulas, field codes).
        refused("a.html", "<!--[if gte vml 1]><v:shape o:gfxdata=\"cXVpbGxib3JuZQ==\"></v:shape><![endif]-->", 70, "E7014");
        // A data: URL is decoded wherever it stands (M6-4); one whose payload is not what its type says is refused, in a
        // style sheet and in a srcdoc as everywhere else, never copied.
        refused("a.html", "<img src=\"data:image/png;base64,AAAA\">", 6, "E0616");
        refused("a.html", "<style>.quillborne { background: url(data:image/png;base64,AAAA) }</style>", 6, "E0616");
        refused("a.html", "<p style=\"background: url(data:image/png;base64,AAAA)\">x</p>", 6, "E0616");
        refused("a.html", "<iframe srcdoc=\"&lt;img src=&quot;data:image/png;base64,AAAA&quot;&gt;\"></iframe>", 6, "E0616");
    }

    @Test
    public void unknownMarkupIsRefusedWithoutContent() throws Exception {
        refused("a.html", "<quillborne>x</quillborne>", 6, "E0611");
        refused("a.html", "<p quillborne=\"x\">x</p>", 6, "E0611");
        refused("a.html", "<svg><quillborne>x</quillborne></svg>", 6, "E0611");
        refused("a.html", "<svg><text quillborne=\"x\">y</text></svg>", 6, "E0611");
        refused("a.html", "<math><quillborne>x</quillborne></math>", 6, "E0611");
        refused("a.html", "<x-quillborne>y</x-quillborne>", 6, "E0611");
        refused("a.html", "</p quillborne=\"x\">", 6, "E0611");
        refused("a.html", "<textarea>quillborne <b>x</b></textarea>", 6, "E0610");
        refused("a.html", "<xmp>quillborne <i>x</i></xmp>", 6, "E0610");
        refused("a.html", "<p>x</p><o:quillborne>quillborne</o:quillborne>", 6, "E0611");
        refused("a.html", "<p>x</p><w:quillborne>quillborne</w:quillborne>", 6, "E0611");
    }

    @Test
    public void conflictingEncodingsAreRefused() throws Exception {
        byte[] in = ("﻿<meta charset=\"windows-1252\"><p>quillborne café</p>").getBytes(StandardCharsets.UTF_8);
        try (Sandbox s = new Sandbox("a.html", in)) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(3, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E0316"), "log: " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
        }
    }
}

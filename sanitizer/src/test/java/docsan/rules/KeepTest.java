package docsan.rules;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** Every keep kind keeps the shapes its specification gives and rejects a value outside them (PLAN.md 6). */
public class KeepTest {
    private static void check(String kind, Predicate<String> p, String[] yes, String[] no) {
        for (String v : yes) {
            Check.isTrue(p.test(v), kind + " keeps " + v);
        }
        for (String v : no) {
            Check.isFalse(p.test(v), kind + " rejects " + v);
        }
    }

    @Test
    public void booleans() {
        check("bool", Keep::bool, new String[] {"true", "false", "1", "0", "on", "off", "t", "f"},
                new String[] {"", "yes", "TRUE", "True", "2", "trueish", "Quillborne", " true"});
    }

    @Test
    public void integers() {
        check("int range", v -> Keep.integer(v, 1L, 100L), new String[] {"1", "100", "+50"},
                new String[] {"", "0", "101", "-3", "1.5", "12pt", "1e3", "x12", "--1", "1 2", "Twelve",
                        "4111111111111111", "078051120", "07"});
        Check.isFalse(Keep.integer("5", null, 10L) || Keep.integer("5", 0L, null), "both bounds required");
    }

    /** Review M5-3-a F1: a short number has at most 6 integer, 6 fraction and 6 significant digits; a list, 64 items. */
    @Test
    public void shortNumbersAndShortLists() {
        check("short number", Keep::shortNumber,
                new String[] {"0", "5", "-3", "+7", "0.6", ".5", "12345", "123456", "100000", "-654321", "0.123456",
                        "1234.56", "0.001234", "12.5%", "100%", "000042"},
                new String[] {"", "-", ".", "1234567", "123456.5", "1234.567", "0.1234567", "482917365", "-482917365",
                        "482917365.5", "12345678901", "1e3", "4.8e8", "NaN", "INF", "1 2", "12pt", "0x10"});
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 64; i++) {
            b.append(i > 1 ? " " : "").append(i);
        }
        Check.isTrue(Keep.integers(b.toString(), 0L, 99999L), "64 items kept");
        Check.isFalse(Keep.integers(b + " 65", 0L, 99999L), "65 items: scrambled");
        Check.isFalse(Keep.integers("1 482917365", 0L, 99999L), "an item beyond the range");
    }

    @Test
    public void measures() {
        check("measure", Keep::measure,
                new String[] {"12", "-3.5", ".5in", "12.7mm", "1cm", "10pt", "1pc", "2pi", "50%", "3px", "1.5em",
                        "2ex", "65536f", "-5898240fd", "914400", "5486400", "914400emu", "27273042316900"},
                new String[] {"", "12 pt", "twelve", "12km", "12pts", "pt", "1.2.3", "-", "Quillmm", "1e3",
                        "4111111111111111pt", "123456789.987654321mm", "1.5e10emu", "0784512345%", "123456pt",
                        "12.345678pt", "27273042316901", "4111111111111111", "4294967296f", "100000%"});
    }

    @Test
    public void colours() {
        check("color", Keep::color,
                new String[] {"1F497D", "ff00aa", "FF1F497D", "auto", "#fff", "#4f81bd", "#4f81bd [3204]",
                        "black [3213]", "Black", "windowText", "rgb(1, 2, 3)", "fill darken(118)", "line",
                        "buttonFace"},
                new String[] {"", "1F497", "GG0000", "Auto ", "Quillborne", "#12345", "rgb(1,2)", "redish",
                        "fill brighten(3)", "#4f81bd [x]", "automatic", "red [99999]", "#123456 [12345]"});
    }

    @Test
    public void languages() {
        check("lang", Keep::lang,
                new String[] {"en", "en-US", "de-DE", "zh-Hans-CN", "zh-Hant", "sr-Latn-RS", "es-419", "x-none",
                        "0409", "haw-US", "fil-PH", "ja-JP", "ar-SA"},
                new String[] {"", "english", "en-USA", "en-Quil", "zz-ZZ", "en-US-quillbor", "x-quillbor",
                        "en_US", "en-", "i-klingon", "en-US-x-secret", "qqq"});
    }

    @Test
    public void fonts() {
        check("font", Keep::font,
                new String[] {"Calibri", "Times New Roman", "+mn-lt", "+mj-ea", "ＭＳ 明朝", "Segoe UI Semilight",
                        "Wingdings 2", "Frutiger LT 55 Roman", "HGP創英角ﾎﾟｯﾌﾟ体", "St. Ryde", "Arial-BoldMT"},
                new String[] {"", " Calibri", "Calibri ", "Tab\tFont", "A font name that is far too long for a face",
                        "New\nLine", "SSN 078051120", "4111111111111111", "jane.doe@acme.com", "+1 801 555 0199",
                        "C:\\Fonts\\x", "http://x", "a/b", "50%", "Room 101", "+mn-secret", "@MS Mincho",
                        "Font; drop", "A1 B2 C3"});
    }

    @Test
    public void enumerations() {
        Set<String> v = Set.of("left", "center", "right");
        check("enum", s -> Keep.enumValue(s, v, false), new String[] {"left", "center"},
                new String[] {"", "Left", "middle", "left center", " left"});
        check("enum list", s -> Keep.enumValue(s, v, true), new String[] {"left", "left center", " right  left "},
                new String[] {"", " ", "left middle", "Quillborne"});
    }

    @Test
    public void references() {
        check("cell", Keep::cell,
                new String[] {"A1", "$B$2", "XFD1048576", "A1:C10", "$A$1:$B$2", "A:C", "$A:$A", "3:5", "$1:$1"},
                new String[] {"", "a1", "XFE1", "A0", "A1048577", "A1:", "Sheet1!A1", "ZZZZ1", "A1:B", "1",
                        "DOG"});
        check("cells", Keep::cells, new String[] {"A1", "A1 B2:C3", "A1:B2 D4"},
                new String[] {"", "A1 Quillborne", "A1,B2"});
        check("index", Keep::index, new String[] {"0", "-1", "4294967295", "+3"},
                new String[] {"", "1.0", "x1", "123456789012345678901"});
    }

    @Test
    public void prefixTable() {
        check("prefix", Prefixes::acceptable,
                new String[] {"", "w", "w14", "x14ac", "mc", "wps", "dcterms", "ns0", "ns12", "a", "q7", "xml", "xmlns"},
                new String[] {"henrietta", "henriettablackwood", "ns1234", "ab", "ab12", "w1234", "W14x", "secret",
                        "Q7", "nsx"});
        for (String line : lines()) {
            String uri = line.split("[ \t]+")[0];
            Check.isTrue(docsan.xml.Namespaces.known(uri), "prefix table names a known namespace: " + uri);
        }
    }

    private static String[] lines() {
        try {
            return java.nio.file.Files.readAllLines(docsan.testkit.TestPaths.sanitizer()
                            .resolve("src/main/resources/docsan/rules/prefixes.txt")).stream()
                    .map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toArray(String[]::new);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The review's fuzz: no kept value with a 6+ digit run or an '@' except where a spec type needs it. */
    @Test
    public void noLongDigitRunsOrMailAddresses() {
        String[] hostile = {"4111111111111111", "078051120", "SSN 078051120", "jane.doe@acme.com", "@Henrietta",
                "123456", "1234567", "4111111111111111pt", "078051120%", "A078051120", "en-078051120"};
        Set<String> vocab = Set.of("left");
        for (String v : hostile) {
            Check.isFalse(Keep.bool(v), "bool " + v);
            Check.isFalse(Keep.integer(v, 0L, 3276L), "int " + v);
            Check.isFalse(Keep.font(v), "font " + v);
            Check.isFalse(Keep.lang(v), "lang " + v);
            Check.isFalse(Keep.enumValue(v, vocab, true), "enum " + v);
            Check.isFalse(Keep.index(v) && v.replaceAll("\\D", "").length() > 10, "index " + v);
            Check.isFalse(Keep.color(v) && !v.matches("[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8}"), "color " + v);
        }
    }

    @Test
    public void namespaces() {
        Map<String, String> declared = Map.of("w14", "http://schemas.microsoft.com/office/word/2010/wordml",
                "w15", "http://schemas.microsoft.com/office/word/2012/wordml", "ns1", "urn:example:invented",
                "henrietta", "http://schemas.microsoft.com/office/word/2010/wordml");
        UnaryOperator<String> scope = declared::get;
        Predicate<javax.xml.namespace.QName> names = q -> q.getLocalPart().equals("para");
        check("uri", Keep::nsUri,
                new String[] {"", "http://schemas.openxmlformats.org/wordprocessingml/2006/main"},
                new String[] {"urn:example:invented", "http://quillborne.example/ns"});
        check("prefixes", v -> Keep.prefixes(v, scope), new String[] {"w14", "w14 w15", "w14 ns1", " w15 "},
                new String[] {"", " ", "w16", "w14 w16", "w14:x", "1x", "henrietta", "w14 henrietta"});
        check("qnames", v -> Keep.qnames(v, scope, names), new String[] {"w14:para", "w14:* w15:para"},
                new String[] {"", "w14", "ns1:para", "w16:para", ":x", "w14:1x", "w14:x:y", "w14:HenriettaBlackwood",
                        "henrietta:para", "henrietta:*"});
        check("qnames without a name table", v -> Keep.qnames(v, scope, null), new String[] {"w14:*"},
                new String[] {"w14:para"});
    }
}

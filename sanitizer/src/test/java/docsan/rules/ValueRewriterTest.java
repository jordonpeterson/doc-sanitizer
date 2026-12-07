package docsan.rules;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.DateShift;
import docsan.scramble.Idents;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;
import docsan.text.Units;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ValueRewriterTest {
    private static final ValueRewriter.Scope NONE = new ValueRewriter.Scope(p -> null, null, null);

    private static ScrambleEngine engine(String seed, String avoid) {
        return new ScrambleEngine(RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII)), AvoidSet.ofText(avoid));
    }

    private static Rule rule(String kindAndArgs) {
        String text = "format 1\nvocab v left center\nelement e\nattr e a " + kindAndArgs + "\n";
        return RuleLoader.parse("t", text).attrRule(null, new javax.xml.namespace.QName("", "e"),
                new javax.xml.namespace.QName("", "a"));
    }

    private static boolean sameShape(String a, String b) {
        return Uni.mask(a).equals(Uni.mask(b));
    }

    @Test
    public void textAndNames() throws Exception {
        String input = "Quillborne Vantreck Halvering";
        ScrambleEngine e = engine("vr", input);
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        String t = v.rewrite(rule("TEXT"), "Quillborne Vantreck", NONE);
        Check.isTrue(sameShape(t, "Quillborne Vantreck"), "text keeps its shape");
        Check.isFalse(t.contains("Quillborne"), "text scrambled");
        String n = v.rewrite(rule("NAME"), "Quillborne", NONE);
        Check.eq(e.text("Quillborne"), n, "a name maps as its text does (F7)");
        Check.eq(n, v.rewrite(rule("NAME"), "Quillborne", NONE), "same name, same output");
        Check.eq("", v.rewrite(rule("NAME"), "", NONE), "empty stays empty");
        Check.eq(0, kept.size(), "nothing kept");
    }

    /** Short names collide in the engine once half their shape is taken; names of a scope never do. */
    @Test
    public void namesAreUniquePerScope() {
        ScrambleEngine e = engine("names", "");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        Set<String> out = new HashSet<>();
        int collisionsInText = 0;
        Set<String> textOut = new HashSet<>();
        for (char c = 'A'; c <= 'Z'; c++) {
            for (char d = '1'; d <= '9'; d++) {
                String name = "" + c + d;
                String o = v.name("sheet", name);
                Check.isTrue(sameShape(o, name), "shape kept: " + name);
                Check.isTrue(out.add(Uni.norm(o)), "unique in its scope: " + name);
                if (!textOut.add(Uni.norm(e.text(name)))) {
                    collisionsInText++;
                }
            }
        }
        Check.isTrue(collisionsInText > 0, "the test exercises re-draws (text alone collides)");
        // names equal after case folding are one name, so they may share an output
        String lower = v.name("sheet", "a1");
        Check.isTrue(sameShape(lower, "a1"), "shape");
        // another scope is independent
        Check.eq(e.text("Q7"), new ValueRewriter(e, new KeptTokens()).name("other", "Q7"), "fresh scope uses text");
    }

    @Test
    public void numbersAndDates() throws Exception {
        ScrambleEngine e = engine("nd", "");
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        String n = v.rewrite(rule("NUMBER_DATA"), "-123456.75", NONE);
        Check.isTrue(n.matches("-[1-9]\\d{5}\\.\\d\\d"), "number keeps sign, digits, decimals: " + n);
        Check.isFalse(n.equals("-123456.75"), "changed");
        String exp = v.rewrite(rule("NUMBER_DATA"), "1.25E+12", NONE);
        Check.isTrue(exp.endsWith("E+12") && exp.matches("[1-9]\\.\\d\\dE\\+12"), "exponent kept: " + exp);
        String notNum = v.rewrite(rule("NUMBER_DATA"), "Quillborne", NONE);
        Check.isTrue(sameShape(notNum, "Quillborne") && !notNum.equals("Quillborne"), "not a number: text");
        String d = v.rewrite(rule("DATE"), "2021-04-05T10:11:12Z", NONE);
        Check.isTrue(d.matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ"), "ISO shape: " + d);
        Check.isFalse(d.equals("2021-04-05T10:11:12Z"), "shifted");
        Check.eq(e.dateTime("44000", DateShift.Form.SERIAL_1900), v.rewrite(rule("DATE serial1900"), "44000", NONE),
                "serial form");
        Check.eq(0L, kept.count("NUMBER_DATA") + kept.count("DATE"), "nothing kept when changed");

        ScrambleEngine keepAll = new ScrambleEngine(RunKey.fromSeed(new byte[] {1}), AvoidSet.EMPTY, UserLists.NONE,
                Options.Numbers.KEEP, Options.Dates.KEEP);
        KeptTokens k2 = new KeptTokens();
        ValueRewriter v2 = new ValueRewriter(keepAll, k2);
        Check.eq("4417829", v2.rewrite(rule("NUMBER_DATA"), "4417829", NONE), "--numbers keep");
        Check.eq("2021-04-05", v2.rewrite(rule("DATE"), "2021-04-05", NONE), "--dates keep");
        Check.isTrue(k2.test("4417829"), "a number kept by the user's choice is recorded");
        Check.eq(1L, k2.count("DATE"), "date kept recorded");
    }

    @Test
    public void identifiers() throws Exception {
        ScrambleEngine e = engine("id", "");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        String h = v.rewrite(rule("IDENT hex"), "00A1B2C3", NONE);
        Check.isTrue(h.matches("[0-9A-F]{8}") && !h.equals("00A1B2C3"), "hex regenerated: " + h);
        Check.eq(h, v.rewrite(rule("IDENT hex"), "00A1B2C3", NONE), "consistent");
        String g = v.rewrite(rule("IDENT guid"), "{3F2504E0-4F89-41D3-9A0C-0305E82C3301}", NONE);
        Check.isTrue(g.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-41D3-9A0C-[0-9A-F]{12}}") || g.matches(
                "\\{[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-[89AB][0-9A-F]{3}-[0-9A-F]{12}}"), "guid: " + g);
        String dec = v.rewrite(rule("IDENT decimal"), "4417829", NONE);
        Check.isTrue(dec.matches("[1-9]\\d{6}") && !dec.equals("4417829"), "decimal: " + dec);
        // a value outside the shape is scrambled as text: nothing outside the shape is copied
        String bad = v.rewrite(rule("IDENT hex"), "Quillborne", NONE);
        Check.isTrue(sameShape(bad, "Quillborne") && !bad.toLowerCase().contains("quill"), "not hex: text " + bad);
        String badDec = v.rewrite(rule("IDENT decimal"), "12ab", NONE);
        Check.isFalse(badDec.contains("ab"), "not decimal: text");
        String a = v.rewrite(rule("IDENT alnum"), "Quill-42", NONE);
        Check.isTrue(sameShape(a, "Quill-42") && !a.startsWith("Quill"), "alnum");
    }

    @Test
    public void urls() throws Exception {
        ScrambleEngine e = engine("url", "quillborne vantreck");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        String abs = v.rewrite(rule("URL"), "https://quillborne.example.com/vantreck/report.docx", NONE);
        Check.isTrue(abs.startsWith("https://example.invalid/"), "absolute to the placeholder: " + abs);
        Check.isFalse(abs.contains("quillborne") || abs.contains("vantreck"), "names scrambled");
        String unc = v.rewrite(rule("URL"), "\\\\quillborne\\share\\vantreck.xlsx", NONE);
        Check.isTrue(unc.startsWith("https://example.invalid/"), "UNC to the placeholder: " + unc);
        String rel = v.rewrite(rule("URL"), "../vantreck/plan.docx#Quillborne", NONE);
        Check.isTrue(rel.startsWith("../") && !rel.contains("vantreck") && !rel.contains("Quillborne"),
                "relative stays relative: " + rel);
        String mail = v.rewrite(rule("URL"), "mailto:quillborne@vantreck.example", NONE);
        Check.isTrue(mail.startsWith("mailto:") && mail.endsWith("@example.invalid"), "mailto: " + mail);
    }

    @Test
    public void keepKindsKeepValidValuesOnly() throws Exception {
        String input = "Garamondish Quillborne";
        ScrambleEngine e = engine("keep", input);
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        Map<String, List<String>> cases = Map.of(
                "KEEP_ENUM v", List.of("center", "Quillborne"),
                "KEEP_BOOL", List.of("true", "Quillborne"),
                "KEEP_INT 1..100", List.of("24", "240"),
                "KEEP_MEASURE", List.of("12.5pt", "12 Quill"),
                "KEEP_COLOR", List.of("1F497D", "Quillborne"),
                "KEEP_LANG", List.of("en-US", "en-Quil"),
                "KEEP_FONT", List.of("Garamondish", " Garamondish"),
                "KEEP_REF index", List.of("17", "Quill7"),
                "KEEP_REF cell", List.of("B12", "Quillborne12"),
                "KEEP_NS uri", List.of("http://schemas.openxmlformats.org/wordprocessingml/2006/main",
                        "urn:example:quillborne"));
        for (Map.Entry<String, List<String>> c : cases.entrySet()) {
            Rule r = rule(c.getKey());
            String good = c.getValue().get(0);
            String bad = c.getValue().get(1);
            long before = kept.count(r.kind().name());
            Check.eq(good, v.rewrite(r, good, NONE), c.getKey() + " keeps " + good);
            Check.eq(before + 1, kept.count(r.kind().name()), c.getKey() + " records the kept value");
            String out = v.rewrite(r, bad, NONE);
            Check.isFalse(out.equals(bad), c.getKey() + " scrambles " + bad);
            Check.isTrue(Uni.mask(out).equals(Uni.mask(bad)), c.getKey() + " scrambles as text");
            Check.eq(before + 1, kept.count(r.kind().name()), c.getKey() + " records nothing for " + bad);
        }
        Check.isTrue(kept.test("garamondish"), "a kept font's token is let through");
        Check.isFalse(kept.test("quillborne"), "a scrambled value's token is not");
    }

    /** Added in M5-1: KEEP_INT with a vocabulary keeps the range and the vocabulary's words, nothing else. */
    @Test
    public void keepIntWithAVocabularyKeepsItsWords() throws Exception {
        ScrambleEngine e = engine("int-vocab", "Quillborne");
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        Rule r = rule("KEEP_INT 0..100 v");
        Check.eq(List.of("v"), r.args().subList(1, 2), "the vocabulary is the second argument");
        Check.eq("24", v.rewrite(r, "24", NONE), "a number in range is kept");
        Check.eq("center", v.rewrite(r, "center", NONE), "a word of the vocabulary is kept");
        Check.eq(2L, kept.count("KEEP_INT"), "both recorded");
        for (String bad : List.of("240", "Center", "centre", "Quillborne", "center left")) {
            String out = v.rewrite(r, bad, NONE);
            Check.isFalse(out.equals(bad), "scrambled: " + bad);
            Check.isTrue(sameShape(out, bad), "as text: " + bad);
        }
        Check.eq(2L, kept.count("KEEP_INT"), "nothing else recorded");
        Check.isTrue(rule("KEEP_INT 0..100").vocabulary() == null, "no vocabulary without the argument");
    }

    @Test
    public void denyListBeatsKeepRules() throws Exception {
        UserLists lists = UserLists.parse(null, "Garamond\n".getBytes(StandardCharsets.UTF_8));
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(new byte[] {2}), AvoidSet.ofText("Garamondish"), lists,
                Options.DEFAULT_NUMBERS, Options.DEFAULT_DATES);
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        String out = v.rewrite(rule("KEEP_FONT"), "Garamondish", NONE);
        Check.isFalse(out.equals("Garamondish"), "a denied value is not kept");
        Check.eq(0L, kept.count("KEEP_FONT"), "not recorded");
    }

    @Test
    public void relationshipIds() throws Exception {
        ScrambleEngine e = engine("rel", "rId7 rId9");
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        ValueRewriter.Scope scope = new ValueRewriter.Scope(p -> null, id -> id.equals("rId7") ? "rId2" : null, null);
        Check.eq("rId2", v.rewrite(rule("KEEP_REF rel"), "rId7", scope), "mapped through the plan");
        Check.eq(1L, kept.count("KEEP_REF"), "recorded");
        String dropped = v.rewrite(rule("KEEP_REF rel"), "rId9", scope);
        Check.isFalse(dropped.equals("rId9"), "an id the plan does not know is scrambled");
        Check.isFalse(v.rewrite(rule("KEEP_REF rel"), "rId7", NONE).equals("rId7"), "no relationships: scrambled");
    }

    @Test
    public void markupCompatibilityLists() throws Exception {
        ScrambleEngine e = engine("mc", "");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        Map<String, String> declared = Map.of("w14", "http://schemas.microsoft.com/office/word/2010/wordml");
        ValueRewriter.Scope scope = new ValueRewriter.Scope(declared::get, null, q -> true);
        Check.eq("w14", v.rewrite(rule("KEEP_NS prefixes"), "w14", scope), "declared prefix kept");
        Check.isFalse(v.rewrite(rule("KEEP_NS prefixes"), "w14 zz", scope).equals("w14 zz"), "undeclared scrambled");
        Check.eq("w14:*", v.rewrite(rule("KEEP_NS qnames"), "w14:*", scope), "qname kept");
    }

    @Test
    public void kindsNotBuiltEndTheRunWithExit70() throws Exception {
        ValueRewriter v = new ValueRewriter(engine("nb", ""), new KeptTokens());
        for (Kind k : Kind.values()) {
            if (k.built()) {
                continue;
            }
            SanitizeException x = Check.fails(SanitizeException.class,
                    () -> v.rewrite(rule(k.name() + " anything"), "Quillborne", NONE), "not built: " + k);
            Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70: " + k);
            Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "reason: " + k);
            Check.eq(k.ordinal(), x.numbers()[0], "number: " + k);
        }
        v.plug(Kind.FIELD, (r, value, s) -> "plugged");
        Check.eq("plugged", v.rewrite(rule("FIELD"), "PAGE", NONE), "a later item plugs its kind in");
        Check.fails(IllegalArgumentException.class, () -> v.plug(Kind.TEXT, (r, value, s) -> value), "built in");
        // a plug without an argument never receives a rule that has one (review M3-5-a finding 3)
        v.plug(Kind.FORMULA, (r, value, s) -> "spreadsheet");
        Check.eq("spreadsheet", v.rewrite(rule("FORMULA"), "SUM(A1)", NONE), "rules without arguments");
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> v.rewrite(rule("FORMULA dml-guide formula"), "val 5", NONE), "not plugged for its argument");
        Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
        v.plug(Kind.FORMULA, "dml-guide", (r, value, s) -> "guide");
        Check.eq("guide", v.rewrite(rule("FORMULA dml-guide formula"), "val 5", NONE), "plugged by argument");
        Check.eq("spreadsheet", v.rewrite(rule("FORMULA"), "SUM(A1)", NONE), "the other plug is untouched");
        Check.eq("", v.rewrite(rule("STYLE_ID"), "", NONE), "an empty value needs no rewriter");
    }

    @Test
    public void keptTokensCountByKind() {
        KeptTokens k = new KeptTokens();
        k.keep("Calibri", "KEEP_FONT");
        k.keep("Calibri Light", "KEEP_FONT");
        k.keep("w:document");
        Check.eq(2L, k.count("KEEP_FONT"), "two fonts");
        Check.eq(1L, k.count(KeptTokens.STRUCTURE), "structure");
        Check.isTrue(k.test("calibri") && k.test("light") && k.test("document"), "tokens");
        Check.eq(List.of("KEEP_FONT", KeptTokens.STRUCTURE), List.copyOf(k.counts().keySet()), "sorted kinds");
        Check.isTrue(Units.tokens("Calibri").stream().allMatch(k), "tokens as Units gives them");
    }

    @Test
    public void identShapesMatchEngine() {
        // the shapes the rule file names are the engine's
        for (Idents.Shape s : Idents.Shape.values()) {
            Check.eq(s, rule("IDENT " + s.name().toLowerCase(java.util.Locale.ROOT)).shape(), "shape " + s);
        }
    }

    /** {@code IDENT SHAPE list} (M5-2): each item regenerated as the same identifier is anywhere, whitespace kept. */
    @Test
    public void identifierLists() throws Exception {
        ScrambleEngine e = engine("ids", "");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        String a = "{7D1C2A3B-4E5F-4A6B-9C7D-8E9F0A1B2C3D}";
        String b = "{2B3C4D5E-6F70-4182-93A4-B5C6D7E8F901}";
        Rule list = rule("IDENT guid list");
        Check.isTrue(list.list() && list.vocabulary() == null, "the word list, not a vocabulary");
        String one = v.rewrite(rule("IDENT guid"), a, NONE);
        String two = v.rewrite(rule("IDENT guid"), b, NONE);
        Check.eq(two + "  " + one + "\t", v.rewrite(list, b + "  " + a + "\t", NONE), "item by item, whitespace kept");
        Check.eq(one, v.rewrite(list, a, NONE), "a list of one");
        String odd = v.rewrite(list, a + " Quillborne", NONE);
        Check.isTrue(odd.startsWith(one + " ") && !odd.endsWith("Quillborne"), "an item not of the shape: text");
        Check.fails(RuleLoader.RuleFileException.class, () -> rule("IDENT guid lists"), "an unknown word or vocabulary");
    }

    /** {@code URL ppaction} (M5-2): the rule form; the rewriting is {@code PpActionTest}'s. */
    @Test
    public void hyperlinkActionRules() throws Exception {
        ScrambleEngine e = engine("act", "Quillborne");
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        Check.eq("ppaction://hlinkshowjump?jump=nextslide", v.rewrite(rule("URL ppaction"),
                "ppaction://hlinkshowjump?jump=nextslide", NONE), "a reserved action kept");
        Check.isTrue(kept.count("URL") > 0, "recorded as kept");
        Check.isTrue(v.rewrite(rule("URL"), "ppaction://hlinkfile", NONE).startsWith("https://example.invalid/"),
                "without the argument it is an ordinary URL");
        Check.fails(RuleLoader.RuleFileException.class, () -> rule("URL mailto"), "URL [ppaction] only");
    }

    /** {@code IDENT uint32} (M5-2, review M5-2-a): random unsigned ids regenerated in range, a '+' dropped. */
    @Test
    public void unsignedRandomIds() throws Exception {
        ScrambleEngine e = engine("u32", "");
        ValueRewriter v = new ValueRewriter(e, new KeptTokens());
        Rule r = rule("IDENT uint32");
        for (String id : List.of("4294967295", "3999999999", "2633453893", "1840937265", "739218465", "7")) {
            String out = v.rewrite(r, id, NONE);
            Check.isTrue(out.matches("\\d{" + id.length() + "}") && !out.equals(id)
                    && Long.parseLong(out) <= 4294967295L && out.charAt(0) != '0', id + " -> " + out);
            Check.eq(out, v.rewrite(r, "+" + id, NONE), "'+" + id + "' is the same number, written without its sign");
        }
        Check.eq("0", v.rewrite(r, "0", NONE), "a lone zero has no other form");
        for (String bad : List.of("4294967296", "-12", "12a", "12345678901")) {
            String out = v.rewrite(r, bad, NONE);
            Check.isFalse(out.equals(bad), "not of the shape, scrambled as text: " + bad);
        }
    }

    /**
     * M5-3, the rule-file forms DrawingML diagrams need: {@code KEEP_INT MIN..MAX list} (dgm:ST_Ints),
     * {@code KEEP_MEASURE VOCAB} (dgm:ST_ParameterVal, xsd:double's special values) and {@code IDENT model}
     * (dgm:ST_ModelId: a GUID or an xsd:int).
     */
    @Test
    public void diagramForms() throws Exception {
        ScrambleEngine e = engine("dgm", "Quillborne");
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        Rule ints = rule("KEEP_INT -2147483648..2147483647 list");
        Check.isTrue(ints.list(), "a list");
        for (String ok : List.of("1", "-1 2  3", " 0\t7 ")) {
            Check.eq(ok, v.rewrite(ints, ok, NONE), "kept: " + ok);
        }
        for (String bad : List.of("1 x", "2147483648", "1,2", "1.5")) {
            Check.isFalse(bad.equals(v.rewrite(ints, bad, NONE)), "not a list of xsd:int, scrambled: " + bad);
        }
        Rule unsigned = rule("KEEP_INT 0..4294967295 list");
        Check.isFalse("-1".equals(v.rewrite(unsigned, "-1", NONE)), "out of the range");
        Rule measure = rule("KEEP_MEASURE v");
        for (String ok : List.of("left", "center", "0.25", "-3", "65")) {
            Check.eq(ok, v.rewrite(measure, ok, NONE), "a word of the vocabulary or a measure: " + ok);
        }
        for (String bad : List.of("Quillborne", "Left", "left center")) {
            Check.isFalse(bad.equals(v.rewrite(measure, bad, NONE)), "anything else scrambled: " + bad);
        }
        Check.isFalse("left".equals(v.rewrite(rule("KEEP_MEASURE"), "left", NONE)), "no vocabulary, no word");
        Rule shortOnes = rule("KEEP_MEASURE short v");   // review M5-3-a F1
        for (String ok : List.of("left", "0.25", "-3", "123456", "65")) {
            Check.eq(ok, v.rewrite(shortOnes, ok, NONE), "a word, or a number of at most 6 significant digits: " + ok);
        }
        for (String bad : List.of("482917365", "-482917365", "1234567", "482917365.5")) {
            String out = v.rewrite(shortOnes, bad, NONE);
            Check.isFalse(bad.equals(out), "a longer number is scrambled: " + bad);
            Check.eq(bad.length(), out.length(), "digit by digit: " + bad);
        }
        Check.eq(1L, v.rewrite(rule("KEEP_INT 0..99999 list"), "1 2", NONE).length() > 0 ? 1L : 0L, "a list");
        for (String bad : List.of("482917365", "1 2 482917365", "-1")) {
            Check.isFalse(bad.equals(v.rewrite(rule("KEEP_INT 0..99999 list"), bad, NONE)), "scrambled: " + bad);
        }
        Rule model = rule("IDENT model");
        String guid = "{6F9619FF-8B86-4011-B42D-00C04FC964FF}";
        String g = v.rewrite(model, guid, NONE);
        Check.isTrue(g.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-B[0-9A-F]{3}-[0-9A-F]{12}}") && !g.equals(guid),
                "a GUID regenerated as a GUID: " + g);
        Check.eq(e.ident(docsan.scramble.Idents.Shape.GUID, guid), g, "as the same GUID under IDENT guid");
        for (String id : List.of("7341298", "-12", "2147483647", "5")) {
            String out = v.rewrite(model, id, NONE);
            Check.isTrue(out.matches("-?[0-9]+") && out.length() == id.length() && !out.equals(id)
                    && Long.parseLong(out) >= Integer.MIN_VALUE && Long.parseLong(out) <= Integer.MAX_VALUE,
                    "an int regenerated as an xsd:int: " + id + " -> " + out);
            Check.eq(out, v.rewrite(model, id, NONE), "the same every time");
        }
        Check.eq("0", v.rewrite(model, "0", NONE), "a lone zero has no other form");
        for (String bad : List.of("2147483648", "Quillborne", "{1234}")) {
            Check.isFalse(bad.equals(v.rewrite(model, bad, NONE)), "neither a GUID nor an xsd:int, scrambled: " + bad);
        }
    }
}

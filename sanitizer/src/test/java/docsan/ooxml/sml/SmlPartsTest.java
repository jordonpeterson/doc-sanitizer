package docsan.ooxml.sml;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.opc.OpcHandler;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.DateShift;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import javax.xml.namespace.QName;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The workbook core (M4-1): the SpreadsheetML rule table cites its sources and uses the kinds it may; a hand-made
 * workbook with a planted word in every place the item covers (shared strings plain, rich, phonetic and unreferenced;
 * inline strings; string results; sheet names of visible, hidden and very hidden sheets; hidden rows and columns;
 * numbers; serial and ISO dates; custom cell and table styles) goes through the standard registry in strict mode:
 * every planted word is gone, pass 3 passes, the markup is unchanged, cells keep their types and shapes, and
 * references (shared-string indexes, style names) still match. Every word is invented.
 */
public class SmlPartsTest {
    static final String X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String SML = "application/vnd.openxmlformats-officedocument.spreadsheetml.";

    /** Every invented word planted in the sample workbook, in any place. */
    static final List<String> WORDS = List.of("brackenholt", "quillmarsh", "ledger", "sorrelbank", "4829137",
            "wrenfallow", "nettlecombe", "nettle", "combe", "quorvath", "kestrelmoor", "morrowfen", "glaskettle",
            "tindlebury", "tindle", "暁峠", "アカツキ", "ostravane", "cindermoss", "velloway", "harkenvale",
            "gallowmere", "45123", "2024-05-06");

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void everyRuleCitesItsSource() throws Exception {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/rules/sml.rules"), StandardCharsets.UTF_8);
        String previous = "";
        int rules = 0;
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith("element ") || s.startsWith("attr ") || s.startsWith("vocab ")) {
                rules++;
                Check.isTrue(s.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                        && !s.startsWith("vocab "), "no source for: " + s);
                if (s.startsWith("attr ")) {
                    Check.isTrue(s.contains("#"), "an attribute rule names its type: " + s);
                }
            }
            if (!s.isEmpty()) {
                previous = s;
            }
        }
        Check.isTrue(rules > 1900, "sml: " + rules + " statements");
    }

    @Test
    public void everyRuleUsesAKindWithItsArguments() {
        RuleSet rules = SmlParts.rules();
        Check.eq(List.of("xml", "mc", "dml", "vml", "graphic", "sml", "smltc", "slicer", "xsd"), rules.files(),
                "load order (smltc: M4-3; graphic, slicer: M4-5)");
        int styles = 0;
        for (Rule r : rules.rules()) {
            switch (r.kind()) {
                case STYLE_ID -> {
                    styles++;
                    Check.isTrue(r.args().size() == 1 && StyleNames.ARGUMENTS.contains(r.args().get(0)),
                            "STYLE_ID " + r.args());
                }
                case NUMFMT, HEADER_FOOTER, PATH, PREFIX_MAP -> Check.eq(List.of(), r.args(),
                        r.kind() + " without arguments here");
                // H-3b: XML maps (XmlMapNames): an XPath, or one of the name forms of the embedded schema
                case XPATH -> Check.isTrue(r.args().isEmpty() || r.args().size() == 1
                        && List.of("ncname", "qname", "qnames", "unique", "xsd-type", "derivation", "nslist", "typed", "pattern", "count")
                        .contains(r.args().get(0)), "XPATH without arguments, or an XML map form: " + r.args());
                // H-2: password hashes and salts are regenerated by docsan.rules.Protection ("verifier")
                case BASE64 -> Check.isTrue(r.args().isEmpty() || r.args().equals(List.of("verifier")),
                        "BASE64 without arguments, or a verifier: " + r.args());
                case FORMULA -> Check.isTrue(r.args().isEmpty() || r.args().get(0).equals("dml-guide"),
                        "spreadsheet formulas have no argument (M4-2 plugs the argument-less form): " + r.args());
                case VML_STYLE, FIELD -> {
                }
                default -> Check.isTrue(r.kind().built(), "built kind: " + r.kind());
            }
        }
        Check.isTrue(styles >= 13, "style rules: " + styles);
    }

    @Test
    public void kindsFollowTheSchemaAndTheClauses() {
        RuleSet r = SmlParts.rules();
        QName none = null;
        Check.eq("sheet", r.attrRule(none, x("sheet"), a("name")).scope(), "sheet names are names");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, x("sheet"), a("state")).kind(), "sheet state");
        Check.eq(Rule.Ref.REL, r.attrRule(none, x("sheet"), new QName(T.replace("relationships/", "relationships"),
                "id")).ref(), "r:id");
        Check.eq(Rule.Ref.CELL, r.attrRule(x("row"), x("c"), a("r")).ref(), "x:ST_CellRef");
        Check.eq(Rule.Ref.CELLS, r.attrRule(none, x("selection"), a("sqref")).ref(), "x:ST_Sqref");
        Check.eq(Rule.Ref.CELLS, r.attrRule(none, x("row"), a("spans")).ref(), "x:ST_CellSpans");
        Check.isTrue(r.attrRule(x("row"), x("c"), a("t")).vocabulary().containsAll(List.of("s", "n", "b", "e",
                "str", "inlineStr", "d")), "cell types, d included");
        Check.eq(Kind.TEXT, r.textRule(x("c"), x("v")).kind(), "a cell value is text until the visitor decides");
        Check.eq(Kind.TEXT, r.textRule(x("si"), x("t")).kind(), "shared strings");
        Check.eq(Kind.TEXT, r.textRule(x("rPh"), x("t")).kind(), "phonetic runs");
        Check.eq(Kind.FORMULA, r.textRule(none, x("f")).kind(), "x:ST_Formula");
        Check.eq(Kind.FORMULA, r.textRule(x("definedNames"), x("definedName")).kind(), "defined names' formulas");
        Check.eq("defined-name", r.attrRule(x("definedNames"), x("definedName"), a("name")).scope(), "their names");
        Check.eq(Kind.NUMFMT, r.attrRule(none, x("numFmt"), a("formatCode")).kind(), "format codes (M4-3)");
        Check.eq(Kind.HEADER_FOOTER, r.textRule(none, x("oddHeader")).kind(), "headers (M4-3)");
        Check.eq(Kind.KEEP_FONT, r.attrRule(none, x("name"), a("val")).kind(), "font names");
        Check.eq(Kind.KEEP_FONT, r.attrRule(none, x("rFont"), a("val")).kind(), "run font names");
        Check.eq(Kind.KEEP_COLOR, r.attrRule(none, x("color"), a("rgb")).kind(), "x:ST_UnsignedIntHex");
        Check.eq(Kind.KEEP_MEASURE, r.attrRule(none, x("col"), a("width")).kind(), "a width is a measure");
        Check.eq(Kind.NUMBER_DATA, r.attrRule(none, x("n"), a("v")).kind(), "a pivot-cache number is data");
        Check.eq(Kind.DATE, r.attrRule(none, x("d"), a("v")).kind(), "xsd:dateTime");
        Check.eq(Kind.BASE64, r.attrRule(none, x("sheetProtection"), a("hashValue")).kind(), "hashes: BASE64");
        Check.eq(Kind.IDENT, r.attrRule(none, x("sheetProtection"), a("password")).kind(), "legacy hash");
        Check.eq("author", r.attrRule(none, x("userInfo"), a("name")).scope(), "user names");
        Check.eq(List.of("cell-style"), r.attrRule(none, x("cellStyle"), a("name")).args(), "cell styles");
        Check.eq(List.of("table-style"), r.attrRule(none, x("tableStyles"), a("defaultTableStyle")).args(),
                "table styles");
        Check.eq(Kind.KEEP_INT, r.attrRule(x("row"), x("c"), a("s")).kind(), "style indexes");
    }

    static QName x(String local) {
        return new QName(X, local);
    }

    static QName a(String local) {
        return new QName("", local);
    }

    // ---- a workbook through the standard registry -------------------------------------------------------------------

    static String resource(String name) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/sml/" + name), StandardCharsets.UTF_8);
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + T + type + "\" Target=\"" + target + "\"/>";
    }

    static String over(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    /** The sample workbook; {@code replace} maps a part name to other content for it. */
    static byte[] sample(Map<String, String> replace) throws IOException {
        return sample(replace, null);
    }

    /** The sample workbook, with {@code strayStyles} (when not null) as a styles part no relationship names. */
    static byte[] sample(Map<String, String> replace, String strayStyles) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/worksheets/sheet2.xml", SML + "worksheet+xml")
                + over("/xl/worksheets/sheet3.xml", SML + "worksheet+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/calcChain.xml", SML + "calcChain+xml")
                + over("/xl/styles.xml", SML + "styles+xml")
                + (strayStyles == null ? "" : over("/xl/stray/styles.xml", SML + "styles+xml"))
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        if (strayStyles != null) {
            z.add("xl/stray/styles.xml", strayStyles);
        }
        z.add("xl/workbook.xml", replace.getOrDefault("workbook.xml", resource("workbook.xml")));
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "worksheet", "worksheets/sheet1.xml") + rel("rId2", "worksheet", "worksheets/sheet2.xml")
                + rel("rId3", "worksheet", "worksheets/sheet3.xml") + rel("rId4", "sharedStrings", "sharedStrings.xml")
                + rel("rId5", "calcChain", "calcChain.xml") + rel("rId6", "styles", "styles.xml")
                + "</Relationships>");
        for (String p : List.of("sheet1.xml", "sheet2.xml", "sheet3.xml")) {
            z.add("xl/worksheets/" + p, replace.getOrDefault(p, resource(p)));
        }
        z.add("xl/sharedStrings.xml", replace.getOrDefault("sharedStrings.xml", resource("sharedStrings.xml")));
        z.add("xl/calcChain.xml", resource("calcChain.xml"));
        // the styles part last: the index reads it before any sheet is rewritten
        z.add("xl/styles.xml", replace.getOrDefault("styles.xml", resource("styles.xml")));
        return z.bytes();
    }

    record Run(Map<String, String> members, PartRecord record, SelfLeakCheck.Result check, KeptTokens kept) {
        String part(String name) {
            String s = members.get(name);
            Check.isTrue(s != null, "member " + name);
            return s;
        }
    }

    static Run run(byte[] pkg, Options.Strictness strictness) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("workbook core".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.xlsx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a.xlsx"), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, strictness, root, "out.xlsx");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            byte[] out = new OpcHandler(PartRegistry.standard()).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            return new Run(members(out), record, check, kept);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Map<String, String> members(byte[] zip) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                m.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    static Run strict() throws Exception {
        return run(sample(Map.of()), Options.Strictness.STRICT);
    }

    static List<String> attrs(String xml, String element, String attr) {
        Matcher m = Pattern.compile("<" + Pattern.quote(element) + "\\b[^>]*?\\s" + Pattern.quote(attr)
                + "=\"([^\"]*)\"").matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** The value of cell {@code ref} of a worksheet part. */
    static String cell(String sheet, String ref) {
        Matcher m = Pattern.compile("<c r=\"" + ref + "\"[^>]*>(?:<v>([^<]*)</v>)?").matcher(sheet);
        Check.isTrue(m.find(), "cell " + ref);
        return m.group(1);
    }

    /** The part's markup with every attribute value and text node blanked: what must not change. */
    static String skeleton(String xml) {
        return xml.replaceAll("=\"[^\"]*\"", "=\"\"").replaceAll(">[^<]+<", "><");
    }

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.eq("file.text", new SmlParts().id(), "handler id: words of the report vocabulary");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : List.of("xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml",
                "xl/worksheets/sheet3.xml", "xl/sharedStrings.xml", "xl/calcChain.xml", "xl/styles.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        Run r = strict();
        for (String p : List.of("workbook.xml", "sharedStrings.xml", "styles.xml", "calcChain.xml")) {
            Check.eq(skeleton(resource(p)), skeleton(r.part("xl/" + p)), "skeleton of " + p);
        }
        for (String p : List.of("sheet1.xml", "sheet2.xml", "sheet3.xml")) {
            Check.eq(skeleton(resource(p)), skeleton(r.part("xl/worksheets/" + p)), "skeleton of " + p);
        }
        Check.eq(resource("calcChain.xml"), r.part("xl/calcChain.xml"), "the calculation chain holds references only");
    }

    @Test
    public void sharedStringsAreScrambledInPlaceEveryOne() throws Exception {
        Run r = strict();
        String sst = r.part("xl/sharedStrings.xml");
        Matcher t = Pattern.compile("<t(?: [^>]*)?>([^<]*)</t>").matcher(sst);
        List<String> texts = new ArrayList<>();
        while (t.find()) {
            texts.add(t.group(1));
        }
        Check.eq(List.of(21, 6, 4, 2, 4, 9, 19), texts.stream().map(String::length).toList(),
                "every string keeps its length: " + texts);
        Check.isTrue(texts.get(0).matches("[A-Z][a-z]{8} [a-z]{10} "), "classes and spaces kept: " + texts.get(0));
        Check.isTrue(texts.get(3).codePoints().allMatch(c -> Character.UnicodeScript.of(c)
                == Character.UnicodeScript.HAN), "Han stays Han: " + texts.get(3));
        Check.isTrue(texts.get(4).codePoints().allMatch(c -> Character.UnicodeBlock.of(c)
                == Character.UnicodeBlock.KATAKANA), "phonetic katakana stays katakana: " + texts.get(4));
        Check.isTrue(texts.get(6).matches("[A-Z][a-z]{9} [a-z]{8}"), "an unreferenced string is scrambled too");
        Check.eq(List.of("0"), attrs(sst, "rPh", "sb"), "phonetic positions kept");
        Check.eq(List.of("2"), attrs(sst, "rPh", "eb"), "phonetic positions kept");
    }

    @Test
    public void cellsKeepTheirTypesAndShapes() throws Exception {
        Run r = strict();
        String s1 = r.part("xl/worksheets/sheet1.xml");
        Check.eq("0", cell(s1, "A1"), "shared-string index kept");
        Check.eq("1", cell(s1, "B1"), "shared-string index kept");
        Check.eq("2", cell(s1, "A4"), "in a hidden row too");
        Check.eq("3", cell(r.part("xl/worksheets/sheet3.xml"), "A1"), "and on a very hidden sheet");
        String a2 = cell(s1, "A2");
        Check.isTrue(a2.matches("[1-9]\\d{6}") && !a2.equals("4829137"), "an integer keeps its digit count: " + a2);
        String b2 = cell(s1, "B2");
        Check.isTrue(b2.matches("[1-9]\\d{3}\\.\\d{2}") && !b2.startsWith("1250."), "a decimal keeps its shape: " + b2);
        Check.isTrue(cell(s1, "C2").matches("-0\\.\\d"), "sign and leading zero kept: " + cell(s1, "C2"));
        long dateShift = Long.parseLong(cell(s1, "D2")) - 45123;
        Check.isTrue(Math.abs(dateShift) >= DateShift.MIN_DAYS && Math.abs(dateShift) <= DateShift.MAX_DAYS,
                "a serial date in a date format moves by whole days: " + cell(s1, "D2"));
        String e2 = cell(s1, "E2");
        Check.isTrue(e2.matches("\\d{5}\\.\\d{4}"), "a date-time keeps its decimals: " + e2);
        long dayOfE2 = Long.parseLong(e2.substring(0, 5)) - 45123;
        Check.isTrue(dayOfE2 == dateShift || dayOfE2 == dateShift + 1, "by the same offset: " + e2);
        String f2 = cell(s1, "F2");
        Check.isTrue(f2.matches("[1-9]\\d{4}") && !f2.equals(cell(s1, "D2")),
                "the same value in a number format is scrambled as a number: " + f2);
        Check.isTrue(cell(s1, "F4").matches("\\d\\.\\dE\\+3"), "an exponent form in a date format stays a number: "
                + cell(s1, "F4"));
        String iso = cell(s1, "A3");
        Check.isTrue(iso.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}") && !iso.startsWith("2024-05-06"),
                "an ISO date is shifted in its form: " + iso);
        Check.eq("1", cell(s1, "B3"), "a boolean is kept");
        Check.eq("#N/A", cell(s1, "C3"), "an error value is kept");
        String bad = cell(s1, "F3");
        Check.isTrue(bad.length() == 10 && bad.startsWith("#") && bad.endsWith("!") && !bad.contains("QUORVATH"),
                "an error value the format does not list is scrambled: " + bad);
        String str = cell(s1, "D3");
        Check.isTrue(str.matches("[A-Z][a-z]{9} [a-z]{5}"), "a string result is text: " + str);
        Matcher inline = Pattern.compile("<c r=\"E3\"[^>]*><is><r><t>([^<]*)</t></r><r>.*?<t>([^<]*)</t>")
                .matcher(s1);
        Check.isTrue(inline.find() && inline.group(1).matches("[A-Z][a-z]{5}") && inline.group(2).matches("[a-z]{5}"),
                "an inline rich string is scrambled run by run");
        String s2 = r.part("xl/worksheets/sheet2.xml");
        Check.isTrue(s2.matches("(?s).*<is><t>[A-Z][a-z]{10}</t></is>.*"), "an inline string on a hidden sheet");
        Check.isTrue(cell(s2, "B1").matches("[1-9]\\d{3}") && !cell(s2, "B1").equals("7731"), "its number too");
        Check.eq(List.of("C4:D4"), attrs(s1, "mergeCell", "ref"), "cell references kept");
        Check.eq(List.of("B2 C3:D4"), attrs(s1, "selection", "sqref"), "reference lists kept");
        Check.eq(List.of("1:6", "1:6", "1:6"), attrs(s1, "row", "spans"), "column spans kept");
        Check.eq(List.of("FF5B6C7D"), attrs(s1, "tabColor", "rgb"), "colours kept");
    }

    @Test
    public void sheetNamesAreNamesWhateverTheirState() throws Exception {
        Run r = strict();
        String wb = r.part("xl/workbook.xml");
        List<String> names = attrs(wb, "sheet", "name");
        Check.eq(3, names.size(), "three sheets");
        Check.isTrue(names.get(0).matches("[A-Z][a-z]{10}"), "visible: " + names);
        Check.isTrue(names.get(1).matches("[A-Z][a-z]{9} [A-Z][a-z]{5}"), "hidden: " + names);
        Check.isTrue(names.get(2).matches("[A-Z][a-z]{9}"), "very hidden: " + names);
        Check.eq(List.of("hidden", "veryHidden"), attrs(wb, "sheet", "state"), "states kept");
        Check.eq(List.of("1", "2", "3"), attrs(wb, "sheet", "sheetId"), "sheet ids kept");
        Check.eq(List.of("rId1", "rId2", "rId3"), attrs(wb, "sheet", "r:id"), "relationship ids mapped");
    }

    @Test
    public void builtInStylesKeptCustomOnesScrambledAlike() throws Exception {
        Run r = strict();
        String st = r.part("xl/styles.xml");
        List<String> cellStyles = attrs(st, "cellStyle", "name");
        Check.eq(List.of("Normal", "Good", "RowLevel_2"), cellStyles.subList(0, 3), "built-in names kept");
        Check.isFalse(cellStyles.get(3).equals("Title"), "a built-in name on another builtinId is scrambled");
        Check.isTrue(cellStyles.get(4).matches("[A-Z][a-z]{9} [A-Z][a-z]{5}"), "custom: " + cellStyles.get(4));
        Check.eq(List.of("Calibri", "Cambria"), attrs(st, "name", "val"), "fonts kept (decision 8)");
        List<String> tableStyles = attrs(st, "tableStyle", "name");
        Check.eq("TableStyleMedium2", attrs(st, "tableStyles", "defaultTableStyle").get(0), "predefined kept");
        Check.eq(tableStyles.get(0), attrs(st, "tableStyles", "defaultPivotStyle").get(0),
                "a custom style maps alike in its definition and its use: " + tableStyles);
        Check.isTrue(tableStyles.get(0).matches("[A-Z][a-z]{9} [A-Z][a-z]{4}"), "custom table style scrambled");
        Check.isFalse(tableStyles.get(1).equals("TableStyleLight9"), "a predefined name redefined: scrambled");
        Check.eq(List.of("90"), attrs(st, "alignment", "textRotation"), "rotation kept");
        Check.isTrue(r.kept().test("normal") && r.kept().test("calibri"), "kept values recorded");
    }

    /**
     * Review M4-1-a finding 2: ST_Xstring's escapes (ECMA-376 Part 1, 22.9.2.19: {@code _xHHHH_} for a UTF-16 code
     * unit; Excel writes {@code _x000D_} for every carriage return in a cell) are decoded before scrambling and written
     * back in the same form, the escaped characters scrambled by their class like any other.
     */
    @Test
    public void escapedCharactersKeepTheirEscapes() throws Exception {
        String sst = "<sst xmlns=\"" + X + "\" count=\"5\" uniqueCount=\"5\"><si><t>Rookline one_x000D_\nRookline "
                + "two _x0053__x0065__x0063_</t></si><si><t>Tindle</t></si><si><t>a_x005F_x0041_b</t></si>"
                + "<si><t>Vexmoor_x00e9_d</t></si><si><t>Cindermoss</t></si></sst>";
        Run r = run(sample(Map.of("sharedStrings.xml", sst)), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Matcher t = Pattern.compile("<t>([^<]*)</t>").matcher(r.part("xl/sharedStrings.xml"));
        List<String> texts = new ArrayList<>();
        while (t.find()) {
            texts.add(t.group(1));
        }
        String first = texts.get(0);
        Check.isTrue(first.matches("[A-Z][a-z]{7} [a-z]{3}_x000D_\n[A-Z][a-z]{7} [a-z]{3} "
                + "_x00[0-9A-F]{2}__x00[0-9A-F]{2}__x00[0-9A-F]{2}_"), "escapes stay escapes: " + first);
        String sec = decode(first.substring(first.lastIndexOf(' ') + 1));
        Check.isTrue(sec.matches("[A-Z][a-z]{2}") && !sec.equals("Sec"), "escaped letters scrambled by class: " + sec);
        Check.eq(decode(first.substring(0, first.indexOf('_'))), first.substring(0, first.indexOf('_')), "plain");
        String lit = texts.get(2);
        Check.isTrue(lit.matches("[a-z]_x005F_[a-z]\\d{4}_[a-z]"), "an escaped underscore stays escaped: " + lit);
        String acute = texts.get(3);
        Check.isTrue(acute.matches("[A-Z][a-z]{6}_x00[0-9a-f]{2}_[a-z]"), "lower-case hex kept: " + acute);
        Check.isTrue(Character.isLowerCase(decode(acute).charAt(7)) && decode(acute).charAt(7) > 0x7F,
                "an escaped accented letter stays one: " + acute);
    }

    static String decode(String s) {
        Matcher m = Pattern.compile("_x([0-9A-Fa-f]{4})_").matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(b, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1), 16))));
        }
        m.appendTail(b);
        return b.toString();
    }

    /**
     * Review M4-1-b finding 1: Excel stores column widths in 1/256 of a character, so it writes 5 to 8 decimals
     * ({@code 10.7109375}); they are kept (KEEP_MEASURE chars: 0 to 255, up to 10 decimals), and anything outside that
     * shape is scrambled.
     */
    @Test
    public void columnWidthsAsExcelWritesThemAreKept() throws Exception {
        String ws = "<worksheet xmlns=\"" + X + "\"><sheetFormatPr defaultColWidth=\"8.85546875\" "
                + "defaultRowHeight=\"15\"/><cols><col min=\"1\" max=\"1\" width=\"10.7109375\" customWidth=\"1\"/>"
                + "<col min=\"2\" max=\"2\" width=\"255\"/><col min=\"3\" max=\"3\" width=\"9.140625\"/><col "
                + "min=\"4\" max=\"4\" width=\"482913.5\"/></cols><sheetData/></worksheet>";
        Run r = run(sample(Map.of("sheet3.xml", ws)), Options.Strictness.STRICT);
        String out = r.part("xl/worksheets/sheet3.xml");
        Check.eq(List.of("10.7109375", "255", "9.140625"), attrs(out, "col", "width").subList(0, 3), "widths kept");
        Check.eq(List.of("8.85546875"), attrs(out, "sheetFormatPr", "defaultColWidth"), "default width kept");
        Check.isFalse(attrs(out, "col", "width").get(3).equals("482913.5"), "not a width Excel allows: scrambled");
        Check.eq(List.of("chars"), SmlParts.rules().attrRule(null, x("col"), a("width")).args(), "the rule");
        for (String v : List.of("0", "10.7109375", "255", "0.0000000001", "8.5")) {
            Check.isTrue(docsan.rules.Keep.columnWidth(v), "a width: " + v);
        }
        for (String v : List.of("255.5", "256", "-1", "1e3", "10.71093751234", "12pt", "", ".", "1.2.3")) {
            Check.isFalse(docsan.rules.Keep.columnWidth(v), "not a width: " + v);
        }
    }

    /**
     * Review M4-1-a finding 3: a shared-string index is kept only when it names a string of the shared-strings part;
     * one that names none is a corrupt workbook (CONTRACT 1.2: reject, no salvage), exit 5.
     */
    @Test
    public void aSharedStringIndexMustNameAString() throws Exception {
        String ws = "<worksheet xmlns=\"" + X + "\"><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>4</v></c></row>"
                + "</sheetData></worksheet>";
        Check.isTrue(run(sample(Map.of("sheet3.xml", ws)), Options.Strictness.STRICT).check().passed(),
                "the last of five strings");
        for (String v : List.of("5", "98765432", "-1", "x", "04")) {
            SanitizeException e = refused("sheet3.xml", ws.replace("<v>4</v>", "<v>" + v + "</v>"));
            Check.eq(ExitCode.CORRUPT_INPUT, e.code(), "an index that names no string: " + v);
            Check.eq(LogCode.SML_SHARED_STRING_INDEX, e.reason(), "reason");
        }
    }

    /**
     * Review M4-1-a finding 4: only the styles part the workbook's relationships name tells which cell formats are
     * dates; another styles part of the package, before it, does not shift the indexes.
     */
    @Test
    public void onlyTheWorkbooksStylesPartCounts() throws Exception {
        String stray = "<styleSheet xmlns=\"" + X + "\"><cellXfs count=\"4\"><xf numFmtId=\"0\"/><xf numFmtId=\"0\"/>"
                + "<xf numFmtId=\"0\"/><xf numFmtId=\"14\"/></cellXfs></styleSheet>";
        Run r = run(sample(Map.of(), stray), Options.Strictness.STRICT);
        Run plain = strict();
        String s1 = r.part("xl/worksheets/sheet1.xml");
        Check.eq(cell(plain.part("xl/worksheets/sheet1.xml"), "D2"), cell(s1, "D2"), "a date cell still shifted");
        Check.eq(cell(plain.part("xl/worksheets/sheet1.xml"), "F2"), cell(s1, "F2"), "a number cell still a number");
    }

    @Test
    public void sameSeedSameBytes() throws Exception {
        Check.eq(strict().members(), strict().members(), "a seeded run is repeatable");
    }

    // ---- what is not built ------------------------------------------------------------------------------------------

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> run(sample(Map.of(part, content)),
                Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void aRuleSetWithoutThePlugsStillEndsWithExit70() throws Exception {
        // formulas and defined names are built since M4-2, format codes and header and footer text since M4-3
        // (SheetFeaturesTest); a rule set used without SmlParts' plugs still ends with exit 70 for each: STYLE_ID,
        // NUMFMT and HEADER_FOOTER stay "not built" (PLAN.md 2.2)
        ValueRewriter plain = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {1}),
                AvoidSet.EMPTY), new KeptTokens());
        RuleSet rules = SmlParts.rules();
        for (Rule r : List.of(rules.attrRule(null, x("cellStyle"), a("name")),
                rules.attrRule(null, x("numFmt"), a("formatCode")), rules.textRule(x("headerFooter"), x("oddHeader")))) {
            SanitizeException p = Check.fails(SanitizeException.class, () -> plain.rewrite(r, "Normal", null),
                    "not plugged: " + r.kind());
            Check.eq(ExitCode.INTERNAL_ERROR, p.code(), "exit 70");
            Check.eq((long) r.kind().ordinal(), p.numbers()[0], "the kind");
        }
        Check.isFalse(Kind.NUMFMT.built() || Kind.HEADER_FOOTER.built(), "built by plugs only");
    }

    @Test
    public void markupWithNoRuleIsRefused() {
        SanitizeException e = refused("sheet3.xml", "<worksheet xmlns=\"" + X + "\"><sheetData/><quillmarsh/>"
                + "</worksheet>");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a name SpreadsheetML does not have: exit 6");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "foreign name");
        e = refused("sheet3.xml", "<worksheet xmlns=\"" + X + "\"><sheetData>Vexmoor</sheetData></worksheet>");
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "text where no rule expects it (strict)");
    }

    @Test
    public void theStandardRegistryClaimsTheCoreParts() throws Exception {
        PartRegistry r = PartRegistry.standard();
        PartName n = PartName.ofMember("xl/a.xml", 0);
        for (String type : List.of(SML + "sheet.main+xml", SML + "template.main+xml",
                "application/vnd.ms-excel.sheet.macroEnabled.main+xml",
                "application/vnd.ms-excel.template.macroEnabled.main+xml", SML + "worksheet+xml",
                SML + "sharedStrings+xml", SML + "styles+xml", SML + "calcChain+xml",
                SML + "comments+xml", SML + "table+xml", "application/vnd.ms-excel.threadedcomments+xml",
                "application/vnd.ms-excel.person+xml")) {
            Check.isTrue(r.handlerFor(type, List.of(), n) instanceof SmlParts, "claimed (M4-1, M4-3): " + type);
        }
        for (String type : List.of(SML + "pivotCacheDefinition+xml", SML + "pivotCacheRecords+xml",
                SML + "pivotTable+xml", SML + "externalLink+xml", SML + "connections+xml", SML + "queryTable+xml")) {
            Check.isTrue(r.handlerFor(type, List.of(), n) instanceof SmlParts, "claimed (M4-4): " + type);
        }
        for (String type : List.of(SML + "printerSettings", "application/vnd.openxmlformats-officedocument"
                + ".wordprocessingml.printerSettings", "application/vnd.openxmlformats-officedocument"
                + ".presentationml.printerSettings")) {
            Check.isTrue(r.handlerFor(type, List.of(), PartName.ofMember("xl/printerSettings/p.bin", 0))
                    instanceof docsan.ooxml.common.PrinterSettings, "zeroed (M4-4): " + type);
        }
        for (String type : List.of(SML + "chartsheet+xml", "application/vnd.ms-excel.slicer+xml",
                "application/vnd.ms-excel.slicerCache+xml", "application/vnd.ms-excel.timeline+xml",
                "application/vnd.ms-excel.timelineCache+xml")) {
            Check.isTrue(r.handlerFor(type, List.of(), n) instanceof SmlParts, "claimed (M4-5): " + type);
        }
    }

    // ---- the workbook index alone -----------------------------------------------------------------------------------

    static WorkbookIndex index(String workbook, String styles) throws Exception {
        WorkbookIndex w = new WorkbookIndex();
        Map<Long, String> codes = new HashMap<>();
        List<Long> xfs = new ArrayList<>();
        if (workbook != null) {
            w.workbook(workbook.getBytes(StandardCharsets.UTF_8), Budget.unlimited());
        }
        if (styles != null) {
            w.styles(styles.getBytes(StandardCharsets.UTF_8), Budget.unlimited(), codes, xfs);
        }
        return w;
    }

    @Test
    public void theIndexReadsSheetsDateSystemAndDefinedNames() throws Exception {
        String wb = "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + T.replace("relationships/", "relationships")
                + "\"><workbookPr date1904=\"1\"/><sheets><sheet name=\"Lattimore\" sheetId=\"4\" r:id=\"rId9\"/>"
                + "<sheet name=\"Quaysend\" sheetId=\"2\" state=\"hidden\" r:id=\"rId8\"/></sheets><definedNames>"
                + "<definedName name=\"Mistle\" localSheetId=\"1\">Quaysend!$A$1</definedName><definedName "
                + "name=\"_xlnm.Print_Area\">Lattimore!$A$1:$B$2</definedName></definedNames></workbook>";
        WorkbookIndex w = index(wb, null);
        Check.eq(DateShift.Form.SERIAL_1904, w.dateForm(), "date1904");
        Check.eq(List.of(new WorkbookIndex.Sheet("Lattimore", "visible", "4", "rId9"),
                new WorkbookIndex.Sheet("Quaysend", "hidden", "2", "rId8")), w.sheets(), "sheets in order");
        Check.eq(List.of(new WorkbookIndex.DefinedName("Mistle", 1L),
                new WorkbookIndex.DefinedName("_xlnm.Print_Area", null)), w.definedNames(), "defined names");
        Check.eq(DateShift.Form.SERIAL_1900, index(wb.replace("date1904=\"1\"", "date1904=\"false\""), null)
                .dateForm(), "the 1900 system otherwise");
    }

    @Test
    public void theIndexKnowsWhichCellFormatsAreDates() throws Exception {
        String st = "<styleSheet xmlns=\"" + X + "\"><numFmts count=\"4\"><numFmt numFmtId=\"164\" "
                + "formatCode=\"yyyy\\-mm\\-dd\"/><numFmt numFmtId=\"165\" formatCode=\"&quot;Day&quot; 0.00\"/>"
                + "<numFmt numFmtId=\"166\" formatCode=\"[Red][&lt;=100]0;[h]\\:0\"/><numFmt numFmtId=\"167\" "
                + "formatCode=\"[$-409]h:mm AM/PM\"/></numFmts><cellXfs count=\"7\"><xf numFmtId=\"0\"/><xf "
                + "numFmtId=\"14\"/><xf numFmtId=\"164\"/><xf numFmtId=\"165\"/><xf numFmtId=\"166\"/><xf "
                + "numFmtId=\"167\"/><xf/></cellXfs></styleSheet>";
        WorkbookIndex w = new WorkbookIndex();
        Map<Long, String> codes = new HashMap<>();
        List<Long> xfs = new ArrayList<>();
        w.styles(st.getBytes(StandardCharsets.UTF_8), Budget.unlimited(), codes, xfs);
        Check.eq(List.of(0L, 14L, 164L, 165L, 166L, 167L, 0L), xfs, "each cell format's number format");
        Check.eq(4, codes.size(), "custom codes");
        // what load() does with them
        List<Boolean> dates = new ArrayList<>();
        for (Long id : xfs) {
            dates.add(NumberFormats.builtInDate(id) || codes.containsKey(id) && NumberFormats.dateCode(codes.get(id)));
        }
        Check.eq(List.of(false, true, true, false, false, true, false), dates, "dates and times only");
    }

    @Test
    public void numberFormatsThatShowDates() {
        for (long id : new long[] {14, 15, 17, 22, 27, 36, 45, 47, 50, 58}) {
            Check.isTrue(NumberFormats.builtInDate(id), "built-in date " + id);
        }
        for (long id : new long[] {0, 1, 4, 9, 13, 23, 26, 37, 44, 48, 49, 59, 164}) {
            Check.isFalse(NumberFormats.builtInDate(id), "not a built-in date " + id);
        }
        for (String c : List.of("d/m/yyyy", "yyyy\\-mm\\-dd", "h:mm:ss", "[$-F800]dddd, mmmm dd, yyyy", "mm:ss.0",
                "[h]:mm", "0.00;[Red]dd")) {
            Check.isTrue(NumberFormats.dateCode(c), "date: " + c);
        }
        for (String c : List.of("General", "0.00", "#,##0_);[Red](#,##0)", "\"days\" 0", "0.0E+00", "@", "[h]",
                "\\d0", "_d0", "*d0", "[Color10]0", "0 \"hrs\"")) {
            Check.isFalse(NumberFormats.dateCode(c), "not a date: " + c);
        }
    }

    @Test
    public void sheetReferencesInAnotherCaseMapToTheDefinition() throws Exception {
        String wb = "<workbook xmlns=\"" + X + "\"><sheets><sheet name=\"Pelliquist Data\" sheetId=\"1\"/>"
                + "<sheet name=\"Ünterfeld\" sheetId=\"2\"/></sheets></workbook>";
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed(new byte[] {9}), AvoidSet.ofText(wb));
        ValueRewriter values = new ValueRewriter(engine, new KeptTokens());
        WorkbookIndex w = new WorkbookIndex();
        w.workbook(wb.getBytes(StandardCharsets.UTF_8), Budget.unlimited());
        w.draw(values);
        String out = w.sheetName("Pelliquist Data");
        Check.eq(values.name(SmlParts.SHEET_SCOPE, "Pelliquist Data"), out, "a defined name maps as the definition");
        Check.eq(out.toUpperCase(Locale.ROOT), w.sheetName("PELLIQUIST DATA"), "another case: the same, re-cased");
        Check.eq(out.toLowerCase(Locale.ROOT), w.sheetName("pelliquist data"), "lower case too");
        String u = w.sheetName("Ünterfeld");
        Check.eq(u.substring(0, 1).toLowerCase(Locale.ROOT) + u.substring(1), w.sheetName("ünterfeld"),
                "non-ASCII letters too");
        String other = w.sheetName("Rookhaven");
        Check.isTrue(other.length() == 9 && !other.equals("Rookhaven"), "a sheet of another workbook: its own name");
        Check.eq(null, WorkbookIndex.recase("ab", "abc", "xyz"), "lengths must line up");
    }

    @Test
    public void builtInCellStylesFollowTheirIds() throws Exception {
        Check.eq("Normal", StyleNames.builtInCellStyle(0, 0), "0");
        Check.eq("RowLevel_1", StyleNames.builtInCellStyle(1, 0), "1 at level 0");
        Check.eq("ColLevel_7", StyleNames.builtInCellStyle(2, 6), "2 at level 6");
        Check.eq(null, StyleNames.builtInCellStyle(2, 7), "levels 0-6 only");
        Check.eq("Comma [0]", StyleNames.builtInCellStyle(6, 0), "6");
        Check.eq("60% - Accent6", StyleNames.builtInCellStyle(52, 0), "52");
        Check.eq("Explanatory Text", StyleNames.builtInCellStyle(53, 0), "53");
        Check.eq(null, StyleNames.builtInCellStyle(54, 0), "no more");
        Check.isTrue(StyleNames.PREDEFINED_TABLE_STYLES.contains("TableStyleDark11")
                && !StyleNames.PREDEFINED_TABLE_STYLES.contains("TableStyleDark12")
                && StyleNames.PREDEFINED_TABLE_STYLES.contains("PivotStyleLight16"), "predefined table styles");
        StyleNames s = new StyleNames();
        s.cellStyle("Normal", 0L, null);
        s.cellStyle("Bad", 3L, null);
        s.tableStyle("PivotStyleDark2");
        KeptTokens kept = new KeptTokens();
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed(new byte[] {2}), AvoidSet.EMPTY);
        ValueRewriter values = new ValueRewriter(engine, kept);
        Check.eq("Normal", s.rewrite("cell-style", "Normal", values, kept), "built-in kept");
        Check.isFalse(s.rewrite("cell-style", "Bad", values, kept).equals("Bad"), "wrong id: scrambled");
        Check.isFalse(s.rewrite("cell-style", "Good", values, kept).equals("Good"), "no such cellStyle: scrambled");
        Check.eq("PivotStyleDark3", s.rewrite("table-style", "PivotStyleDark3", values, kept), "predefined kept");
        Check.isFalse(s.rewrite("table-style", "PivotStyleDark2", values, kept).equals("PivotStyleDark2"),
                "redefined by the workbook: scrambled");
        ScrambleEngine denying = new ScrambleEngine(RunKey.fromSeed(new byte[] {2}), AvoidSet.EMPTY,
                UserLists.parse(null, "Normal\n".getBytes(StandardCharsets.UTF_8)), Options.DEFAULT_NUMBERS,
                Options.DEFAULT_DATES);
        Check.isFalse(s.rewrite("cell-style", "Normal", new ValueRewriter(denying, kept), kept).equals("Normal"),
                "a deny-list entry is never kept");
    }

    // ---- a workbook inside a Word document (docx/D14's hiding place) ------------------------------------------------

    @Test
    public void aWorkbookEmbeddedInADocumentIsSanitizedOneLevelDown() throws Exception {
        String wml = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"xlsx\" ContentType=\"" + SML + "sheet\"/>"
                + over("/word/document.xml", wml + "document.main+xml") + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "word/document.xml") + "</Relationships>");
        z.add("word/document.xml", "<w:document xmlns:w=\"" + W + "\"><w:body><w:p><w:r><w:t>Juniperwold</w:t>"
                + "</w:r></w:p></w:body></w:document>");
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "package", "embeddings/Rookhaven.xlsx") + "</Relationships>");
        z.add("word/embeddings/Rookhaven.xlsx", sample(Map.of()));
        Run r = run(z.bytes(), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String embedded = null;
        for (String name : r.members().keySet()) {
            if (name.startsWith("word/embeddings/")) {
                embedded = name;
            }
        }
        Check.isTrue(embedded != null && embedded.matches("word/embeddings/[A-Z][a-z]{8}\\.xlsx"),
                "the embedding's name scrambled, its extension kept: " + embedded);
        Check.isFalse(r.members().toString().toLowerCase(Locale.ROOT).contains("juniperwold"), "host text");
        PartRecord nested = null;
        for (PartRecord c : r.record().children()) {
            if (embedded.equals(c.path())) {
                nested = c;
            }
        }
        Check.isTrue(nested != null && !nested.children().isEmpty(), "the workbook's parts are reported under it");
    }
}

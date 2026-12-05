package docsan.ooxml.sml;

import docsan.core.Budget;
import docsan.core.Options;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.ooxml.sml.formula.Functions;
import docsan.ooxml.sml.formula.Shapes;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spreadsheet formulas and defined names (M4-2; PLAN.md 3e, section 6 "S-06 formulas", which the gate does not
 * check): the grammar's structure, references and function names are kept; sheet names, defined names, table and
 * column names, parameters, string literals and numbers are scrambled with their shapes, consistently with their
 * definitions; a formula keeps its length and every character's class; output formulas re-tokenize, every sheet
 * reference names a sheet of the output workbook, every other name is a defined name or a function, and cell
 * references are unchanged. Every word is invented.
 */
public class FormulaTest {
    static final String X = SmlPartsTest.X;
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    static final String WORKBOOK = "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheets>"
            + "<sheet name=\"Lattimore\" sheetId=\"1\" r:id=\"rId1\"/>"
            + "<sheet name=\"Quay's end\" sheetId=\"2\" r:id=\"rId2\"/>"
            + "<sheet name=\"Orrin2024\" sheetId=\"3\" r:id=\"rId3\"/></sheets><definedNames>"
            + "<definedName name=\"Mistlewood\">Lattimore!$A$1</definedName>"
            + "<definedName name=\"Harrowgate\" localSheetId=\"1\">'Quay''s end'!$B$2</definedName>"
            + "<definedName name=\"Tallyfen\">_xlfn.LAMBDA(_xlpm.cask,_xlpm.cask*2)</definedName>"
            + "<definedName name=\"_xlnm.Print_Area\" localSheetId=\"0\">Lattimore!$A$1:$C$9</definedName>"
            + "</definedNames></workbook>";

    /** A rewriter over {@link #WORKBOOK} as the package handler makes it, with the engine avoiding {@code avoid}. */
    record Setup(FormulaRewriter f, ValueRewriter values, KeptTokens kept, WorkbookIndex book) {
        String sheet(String name) {
            return book.sheetName(name);
        }
    }

    static Setup setup(String workbook, String... avoid) throws Exception {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("formulas".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(avoid));
        KeptTokens kept = new KeptTokens();
        ValueRewriter v = new ValueRewriter(e, kept);
        WorkbookIndex w = new WorkbookIndex();
        w.workbook(workbook.getBytes(StandardCharsets.UTF_8), Budget.unlimited());
        w.draw(v);
        FormulaRewriter f = new FormulaRewriter(v, kept, w);
        for (WorkbookIndex.DefinedName d : w.definedNames()) {
            f.definedName(d.name());
        }
        return new Setup(f, v, kept, w);
    }

    static Setup setup() throws Exception {
        return setup(WORKBOOK, WORKBOOK);
    }

    /** Each character's class: a letter by case, a digit, or the character itself. */
    static String mask(String s) {
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(c -> b.append(Character.isUpperCase(c) ? 'A' : Character.isLowerCase(c) ? 'a'
                : Character.isLetter(c) ? 'L' : Character.isDigit(c) ? '9' : (char) c));
        return b.toString();
    }

    static String same(Setup s, String formula) {
        String out = s.f().formula(formula);
        Check.eq(formula, out, "kept whole");
        return out;
    }

    static String shaped(Setup s, String formula) {
        String out = s.f().formula(formula);
        Check.eq(mask(formula), mask(out), "length and classes of " + formula + " -> " + out);
        return out;
    }

    // ---- what is kept -----------------------------------------------------------------------------------------------

    @Test
    public void structureReferencesFunctionsAndConstantsAreKept() throws Exception {
        Setup s = setup();
        for (String f : List.of(
                "SUM($A$1:B2,C:C,$D:$F,$1:$3,4:4)",
                "IF(ISERROR(A1),TRUE,FALSE)",
                "IFERROR(VLOOKUP(A1,B:D,3,FALSE),#N/A)",
                "SUM(A1:A3 B2:B4)+(A1,B1)",
                "_xlfn.XLOOKUP(A1,B:B,C:C,#REF!,0,-1)",
                "_xlfn._xlws.SORT(A1:B9,2,-1)",
                "_xlfn.SINGLE(A1:A9)+@A1:A2+A1#+_xlfn.ANCHORARRAY(B1)",
                "{TRUE,FALSE;#N/A,#DIV/0!}",
                "SUBTOTAL(109,A1:A9)*-A1%",
                "=XFD1048576&$A$1&a1",
                "INDEX(A1:C9,MATCH(A1,B:B,0),2)",
                "DATEDIF(A1,B1,\"ym\")&CELL(\"filename\",A1)",
                "A1+#REF!+#NAME?",
                "LOG10(A1)+ATAN2(B1,C1)")) {
            same(s, f);
        }
        Check.isTrue(s.kept().count("FORMULA") > 40,
                "kept pieces recorded with the kind");
    }

    /**
     * Review M4-2-a finding 1: stored formulas are A1, so an R1C1-shaped word is a name and scrambled (it may hold a
     * long digit run); a reference with a non-canonical row (a leading zero) is not kept either.
     */
    @Test
    public void r1c1ShapesAndNonCanonicalRowsAreNotKept() throws Exception {
        Setup s = setup(WORKBOOK, "R1234567 C12345 R[-987654]C[123] A0123456 $0001:$0002 R2C3");
        Check.isTrue(s.f().formula("R1234567+C12345").endsWith("+C12345"), "C12345 is an A1 cell: kept");
        for (String f : List.of("R1234567+C12345", "R[-987654]C[123]", "A0123456+$A$1", "SUM($0001:$0002)",
                "R2C3+RC")) {
            String out = shaped(s, f);
            for (String digits : List.of("1234567", "987654", "0123456", "0001", "0002")) {
                Check.isFalse(out.contains(digits) && f.contains(digits), "not kept: " + digits + " in " + out);
            }
            Check.isFalse(out.contains("R2C3") || out.contains("+RC"), "an R1C1 word is a name: " + out);
        }
        Check.isFalse(s.kept().test("1234567") || s.kept().test("0123456") || s.kept().test("987654"),
                "nothing of them recorded as kept");
        Check.isFalse(Shapes.cell("A0123456") || Shapes.row("$0001"), "canonical rows only");
        Check.isFalse(Shapes.keeps("Tallyfen").test("a0123"), "a name never takes a shape a parser may read as a cell");
    }

    @Test
    public void builtInNamesAndPrefixesAreKept() throws Exception {
        Setup s = setup();
        Check.eq("_xlnm.Print_Area", s.f().definedName("_xlnm.Print_Area"), "a built-in name");
        Check.eq("_xlnm._FilterDatabase", s.f().definedName("_xlnm._FilterDatabase"), "another");
        same(s, "ROWS(_xlnm.Print_Titles)");
        String unknown = s.f().definedName("_xlnm.Kestrelmoor");
        Check.isFalse(unknown.toLowerCase(Locale.ROOT).contains("kestrel"), "an _xlnm. name not listed: " + unknown);
        String udf = shaped(s, "_xludf.Brindlecote(A1)");
        Check.isTrue(udf.startsWith("_xludf.") && !udf.contains("Brindlecote"), "a user-defined function: " + udf);
        String unknownFn = shaped(s, "_xlfn.GORSEWICK(A1)");
        Check.isTrue(unknownFn.startsWith("_xlfn.") && !unknownFn.contains("GORSEWICK"), "an unknown future name");
    }

    // ---- what is scrambled ------------------------------------------------------------------------------------------

    @Test
    public void literalsAreScrambledInShape() throws Exception {
        Setup s = setup(WORKBOOK, "Wrenfallow total 7731");
        String out = shaped(s, "IF(A1=\"Wrenfallow \"\"total\"\"\",ROUND(A1*1.0725,2)+7731,\"\")");
        Check.isFalse(out.contains("Wrenfallow") || out.contains("total") || out.contains("7731")
                || out.contains("0725"), "literal text and data numbers: " + out);
        Check.isTrue(out.startsWith("IF(A1=\"") && out.contains("\"\"") && out.matches("IF\\(A1=\"[^\"]+\"\"[a-z]+\"\"\",ROUND\\(A1\\*\\d\\.\\d{4},\\d\\)\\+\\d{4},\"\"\\)"),
                "structure kept: " + out);
        Check.isTrue(out.endsWith(",\"\")"), "an empty literal stays empty");
        String c = shaped(s, "CONCATENATE(\"filename\")&INDEX(A1:A9,2+1)");
        Check.isFalse(c.contains("filename"), "a keyword only where its function takes it: " + c);
        String e = shaped(s, "1.5E+10+.25+0");
        Check.isTrue(e.matches("[1-9]\\.\\dE\\+10\\+\\.\\d\\d\\+0") && !e.startsWith("1.5E"),
                "exponent, separators and zero kept: " + e);
    }

    @Test
    public void sheetNamesMapLikeTheirDefinitions() throws Exception {
        Setup s = setup();
        String lattimore = s.sheet("Lattimore");
        String quay = s.sheet("Quay's end");
        Check.isFalse(lattimore.equals("Lattimore") || quay.contains("Quay"), "sheet names scrambled");
        Check.eq(lattimore + "!A1", shaped(s, "Lattimore!A1"), "unquoted");
        Check.eq("'" + quay.replace("'", "''") + "'!$B$2", shaped(s, "'Quay''s end'!$B$2"), "quoted, '' kept");
        Check.eq(lattimore.toUpperCase(Locale.ROOT) + "!A1", shaped(s, "LATTIMORE!A1"),
                "another case: the definition's output in that case");
        Check.eq("SUM(" + lattimore + ":" + s.sheet("Orrin2024") + "!A1)", shaped(s, "SUM(Lattimore:Orrin2024!A1)"),
                "an unquoted 3D reference");
        Check.eq("'" + lattimore + ":" + quay.replace("'", "''") + "'!A1", shaped(s, "'Lattimore:Quay''s end'!A1"),
                "a quoted 3D reference");
        Check.eq("[1]" + lattimore + "!A1+[0]!" + s.f().definedName("Mistlewood"),
                shaped(s, "[1]Lattimore!A1+[0]!Mistlewood"), "external book indexes kept");
        String path = shaped(s, "'C:\\Ledgers\\[Brackenholt.xlsx]Sorrel'!A1");
        Check.isFalse(path.contains("Ledgers") || path.contains("Brackenholt") || path.contains("Sorrel"),
                "a path and an external sheet scrambled: " + path);
        Check.isTrue(path.matches("'[A-Z]:\\\\[A-Z][a-z]{6}\\\\\\[[A-Z][a-z]{10}\\.[a-z]{4}][A-Z][a-z]{5}'!A1"),
                "the reference's form kept: " + path);
    }

    @Test
    public void definedNamesParametersAndTablesAreConsistent() throws Exception {
        Setup s = setup();
        String mistle = s.f().definedName("Mistlewood");
        Check.isFalse(mistle.equalsIgnoreCase("Mistlewood"), "scrambled: " + mistle);
        Check.eq("SUM(" + mistle + ")*" + mistle.toUpperCase(Locale.ROOT), shaped(s, "SUM(Mistlewood)*MISTLEWOOD"),
                "the definition's output, in each use's case");
        String tally = s.f().definedName("Tallyfen");
        Check.eq(tally + "(A1)", shaped(s, "Tallyfen(A1)"), "a LAMBDA called by its defined name");
        String let = shaped(s, "_xlfn.LET(_xlpm.rate,A1,_xlpm.rate*_xlpm.rate)");
        Matcher p = Pattern.compile("_xlpm\\.([A-Za-z]+)").matcher(let);
        Set<String> params = new HashSet<>();
        while (p.find()) {
            params.add(p.group(1));
        }
        Check.isTrue(params.size() == 1 && !params.contains("rate"), "one parameter, one output: " + let);
        String bare = s.f().formula("Gorsefold+Gorsefold");
        Check.isTrue(bare.substring(0, 9).equals(bare.substring(10)) && !bare.contains("orsefold"),
                "an undefined name maps one way: " + bare);
        String t = shaped(s, "SUM(Ledgerbook[Quill marsh])+Ledgerbook[[#This Row],[Quill marsh]]+[@Quill]"
                + "+Ledgerbook[#All]+Ledgerbook[@[Quill marsh]:[Fen''s]]");
        Check.isFalse(t.contains("Ledgerbook") || t.contains("Quill") || t.contains("marsh") || t.contains("Fen"),
                "table and column names scrambled: " + t);
        String table = s.values().name(FormulaRewriter.TABLE_SCOPE, "Ledgerbook");
        String col = s.values().engine().text("Quill marsh");
        Check.isTrue(t.startsWith("SUM(" + table + "[" + col + "])+" + table + "[[#This Row],[" + col + "]]"),
                "the table's name and a column as their own rules write them: " + t);
        Check.isTrue(t.contains("[#All]") && t.contains("[@" + s.values().engine().text("Quill") + "]"),
                "item specifiers and @ kept: " + t);
    }

    @Test
    public void scrambledNamesKeepTheirShapeClass() throws Exception {
        Check.isFalse(Shapes.keeps("Tallyfen").test("abc12"), "a name never becomes a cell reference");
        Check.isFalse(Shapes.keeps("Tallyfen").test("r2c3"), "nor an R1C1 reference");
        Check.isFalse(Shapes.keeps("Fenny").test("abc"), "nor a column");
        Check.isTrue(Shapes.keeps("Fen").test("abc"), "unless it was one (FEN is a column)");
        Check.isFalse(Shapes.keeps("Fenny").test("false"), "nor a boolean");
        Check.isFalse(Shapes.keeps("Fenny").test("count"), "nor a function name");
        Check.isTrue(Shapes.keeps("Ab12").test("xy34"), "a name that was one may stay one");
        Check.isTrue(Shapes.keeps("Fen").test("zzz"), "beyond XFD is no column");
        Check.isTrue(Shapes.cell("$XFD$1048576") && !Shapes.cell("XFE1") && !Shapes.cell("A1048577")
                && !Shapes.cell("A0"), "bounds");
        // the condition reaches the draw: a plain scramble the condition refuses is re-drawn in shape
        ValueRewriter v = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {3}), AvoidSet.EMPTY),
                new KeptTokens());
        String plain = v.engine().text("Morrowfen");
        String drawn = v.name("x", "Morrowfen", n -> !n.equals(plain.toLowerCase(Locale.ROOT)));
        Check.isTrue(!drawn.equals(plain) && mask(drawn).equals(mask("Morrowfen")), "re-drawn: " + drawn);
        Check.eq(drawn, v.name("x", "Morrowfen"), "and memoized");
    }

    @Test
    public void anUnreadableFormulaIsScrambledWhole() throws Exception {
        Setup s = setup();
        for (String f : List.of("SUM(A1", "SUM(A1))", "Kestrel|Moor", "\"Kestrel", "'Kestrel'", "A1:$Kestrel",
                "{1,2", "Ledgerbook[#Kestrel]", "1Kestrel")) {
            String out = shaped(s, f);
            Check.isFalse(out.contains("Kestrel") || out.contains("SUM") || out.contains("Ledgerbook"),
                    "nothing of it kept: " + out);
        }
    }

    @Test
    public void theFunctionTableParses() {
        Functions fn = Functions.standard();
        Check.isTrue(fn.known("SUM") && fn.known("sum") && fn.known("_xlfn.XLOOKUP") && fn.known("XLOOKUP")
                && fn.known("_xlfn._xlws.FILTER") && fn.known("ERROR.TYPE") && !fn.known("GORSEWICK"), "names");
        Check.isTrue(fn.selects("VLOOKUP", 3) && !fn.selects("VLOOKUP", 2) && fn.selects("CHOOSECOLS", 7),
                "selectors");
        Check.isTrue(fn.keyword("DATEDIF", 3, "md") && !fn.keyword("DATEDIF", 3, "mdy"), "keywords");
        Check.eq(SheetVisitor.ERRORS, FormulaRewriter.ERRORS, "one list of error values");
    }

    // ---- a workbook through the standard registry (S-06) ------------------------------------------------------------

    static final String SHEET = "<worksheet xmlns=\"" + X + "\"><sheetData>"
            + "<row r=\"1\"><c r=\"A1\" t=\"str\"><f>IF(B1&gt;0,\"Wrenfallow\",'Quillmarsh Ledger'!A1)</f>"
            + "<v>Wrenfallow</v></c><c r=\"B1\"><f>SUM(Brackenholt!B2:B9)*Velloway+COUNTIF(A1:A9,\"Harkenvale\")</f>"
            + "<v>4829137</v></c><c r=\"C1\" t=\"e\"><f>Sorrelbank!A1/0</f><v>#DIV/0!</v></c>"
            + "<c r=\"D1\" t=\"b\"><f>ISNUMBER(_xlnm.Print_Area)</f><v>1</v></c>"
            + "<c r=\"E1\"><f t=\"shared\" ref=\"E1:E3\" si=\"0\">VLOOKUP(A1,'Quillmarsh Ledger'!A:C,3,FALSE)</f>"
            + "<v>12</v></c></row><row r=\"2\"><c r=\"E2\"><f t=\"shared\" si=\"0\"/><v>13</v></c></row></sheetData>"
            + "<hyperlinks><hyperlink ref=\"A1\" location=\"'Quillmarsh Ledger'!A1\"/></hyperlinks></worksheet>";

    static String book() throws Exception {
        return SmlPartsTest.resource("workbook.xml").replace("</sheets>", "</sheets><definedNames>"
            + "<definedName name=\"Velloway\" comment=\"Gallowmere cask\">Brackenholt!$B$2</definedName>"
            + "<definedName name=\"_xlnm.Print_Area\" localSheetId=\"0\">Brackenholt!$A$1:$F$4</definedName>"
            + "<definedName name=\"Cindermoss\" hidden=\"1\">'Quillmarsh Ledger'!$A$1:$B$2,Sorrelbank!$1:$2"
            + "</definedName></definedNames>");
    }

    static final List<String> PLANTED = List.of("brackenholt", "quillmarsh", "ledger", "sorrelbank", "wrenfallow",
            "velloway", "harkenvale", "gallowmere", "cindermoss", "4829137");

    static List<String> all(String xml, String regex) {
        Matcher m = Pattern.compile(regex).matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** Every formula of a part: cell formulas, defined names' formulas, hyperlink locations. */
    static List<String> formulas(String xml) {
        List<String> f = new ArrayList<>(all(xml, "<f(?: [^>]*)?>([^<]*)</f>"));
        f.addAll(all(xml, "<definedName [^>]*>([^<]*)</definedName>"));
        f.addAll(all(xml, "location=\"([^\"]*)\""));
        return f.stream().map(s -> s.replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&")).toList();
    }

    /**
     * S-06, read without the rewriter's scanner: string literals blanked, every {@code name(} is a function of the
     * table or a defined name, every {@code sheet!} names a sheet of {@code sheets}, every other word is a cell
     * reference, a column, a boolean or a defined name of {@code names}.
     */
    static void integrity(String formula, Set<String> sheets, Set<String> names) {
        String f = formula.replaceAll("\"(?:[^\"]|\"\")*\"", "\"\"")
                .replaceAll("#(?:NULL!|DIV/0!|VALUE!|REF!|NAME\\?|NUM!|N/A)", "");
        Matcher q = Pattern.compile("'((?:[^']|'')+)'!").matcher(f);
        while (q.find()) {
            Check.isTrue(sheets.contains(q.group(1).replace("''", "'").toLowerCase(Locale.ROOT)),
                    "a quoted sheet of the workbook: " + formula);
        }
        f = q.replaceAll("S!");
        Matcher w = Pattern.compile("([A-Za-z_\\\\][A-Za-z0-9_.\\\\]*)(!|\\()?").matcher(f);
        while (w.find()) {
            String word = w.group(1);
            String after = w.group(2);
            if (w.start() > 0 && (f.charAt(w.start() - 1) == '$' || Character.isLetterOrDigit(f.charAt(w.start() - 1)))
                    || word.equals("S") && "!".equals(after)) {
                continue;
            }
            if ("!".equals(after)) {
                Check.isTrue(sheets.contains(word.toLowerCase(Locale.ROOT)), "a sheet of the workbook: " + formula);
            } else if ("(".equals(after)) {
                Check.isTrue(Functions.standard().known(word), "a known function: " + word + " in " + formula);
            } else {
                Check.isTrue(Shapes.cell(word) || Shapes.column(word) || word.equalsIgnoreCase("TRUE")
                        || word.equalsIgnoreCase("FALSE") || names.contains(word.toLowerCase(Locale.ROOT)),
                        "a reference or a defined name: " + word + " in " + formula);
            }
        }
    }

    /** The cell references of a formula, string literals and quoted sheets blanked, in order. */
    static List<String> cells(String formula) {
        String f = formula.replaceAll("\"(?:[^\"]|\"\")*\"", "\"\"").replaceAll("'(?:[^']|'')+'!", "S!");
        return all(f, "(?<![A-Za-z0-9_.\\\\$])(\\$?[A-Z]{1,3}\\$?[0-9]+|\\$?[0-9]+:\\$?[0-9]+|\\$?[A-Z]{1,3}:\\$?[A-Z]{1,3})"
                + "(?![A-Za-z0-9_.(!])");
    }

    static void checkWorkbook(SmlPartsTest.Run r, Map<String, String> input) {
        String wb = r.part("xl/workbook.xml");
        Set<String> sheets = new HashSet<>();
        attrsLower(wb, "sheet", "name", sheets);
        Set<String> names = new HashSet<>();
        attrsLower(wb, "definedName", "name", names);
        List<String> in = new ArrayList<>();
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : input.entrySet()) {
            in.addAll(formulas(e.getValue()));
            out.addAll(formulas(r.part(e.getKey())));
        }
        Check.eq(in.size(), out.size(), "every formula still there");
        Check.isTrue(out.size() >= 9, "formulas: " + out);
        for (int i = 0; i < in.size(); i++) {
            integrity(out.get(i), sheets, names);
            Check.eq(cells(in.get(i)), cells(out.get(i)), "cell references unchanged: " + out.get(i));
            Check.eq(mask(in.get(i)), mask(out.get(i)), "length and classes: " + out.get(i));
        }
    }

    static void attrsLower(String xml, String element, String attr, Set<String> into) {
        for (String v : SmlPartsTest.attrs(xml, element, attr)) {
            into.add(v.replace("&apos;", "'").toLowerCase(Locale.ROOT));
        }
    }

    /** The cached value of formula cell {@code ref}. */
    static String formulaCell(String sheet, String ref) {
        Matcher m = Pattern.compile("<c r=\"" + ref + "\"[^>]*>(?:<f[^>]*>[^<]*</f>|<f[^>]*/>)<v>([^<]*)</v>")
                .matcher(sheet);
        Check.isTrue(m.find(), "cell " + ref);
        return m.group(1);
    }

    @Test
    public void aWorkbooksFormulasStayIntact() throws Exception {
        String book = book();
        byte[] pkg = SmlPartsTest.sample(Map.of("workbook.xml", book, "sheet1.xml", SHEET));
        SmlPartsTest.Run r = SmlPartsTest.run(pkg, Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : PLANTED) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
        }
        checkWorkbook(r, Map.of("xl/workbook.xml", book, "xl/worksheets/sheet1.xml", SHEET));
        String wb = r.part("xl/workbook.xml");
        Check.isTrue(wb.contains("name=\"_xlnm.Print_Area\""), "the built-in name kept");
        String s1 = r.part("xl/worksheets/sheet1.xml");
        String velloway = SmlPartsTest.attrs(wb, "definedName", "name").get(0);
        Check.isTrue(s1.contains("*" + velloway + "+COUNTIF("), "a defined name maps as defined: " + velloway);
        String a1 = formulaCell(s1, "A1");
        Check.isTrue(s1.contains("&quot;" + a1 + "&quot;") || s1.contains("\"" + a1 + "\""),
                "a string result and the literal it came from map alike: " + a1);
        Check.isTrue(formulaCell(s1, "B1").matches("[1-9]\\d{6}"), "a number result is a number");
        Check.eq("#DIV/0!", formulaCell(s1, "C1"), "an error result kept");
        Check.eq("1", formulaCell(s1, "D1"), "a boolean result kept");
        Check.isTrue(s1.contains("<f t=\"shared\" si=\"0\"/>"), "a shared formula's later cells unchanged");
        Check.isTrue(s1.contains(",3,FALSE)"), "a column selector kept");
        Check.isTrue(r.kept().count("FORMULA") > 10, "kept pieces recorded");

        // O3 / X-01: sanitizing the output again gives a valid output with the same properties
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            z.add(e.getKey(), e.getValue());
        }
        SmlPartsTest.Run again = SmlPartsTest.run(z.bytes(), Options.Strictness.STRICT);
        Check.isTrue(again.check().passed(), "the output sanitizes again");
        checkWorkbook(again, Map.of("xl/workbook.xml", wb, "xl/worksheets/sheet1.xml", s1));
        Check.eq(SmlPartsTest.run(pkg, Options.Strictness.STRICT).members(), r.members(), "seeded runs repeat");
    }

    @Test
    public void formulasInAWorkbooksDrawingsAreRewrittenWhateverComesFirst() throws Exception {
        String vml = Files.readString(TestPaths.resource("docsan/ooxml/common/vml-note.vml"), StandardCharsets.UTF_8)
                .replace("<x:Visible/>", "<x:FmlaLink>Brackenholt!$A$1</x:FmlaLink><x:FmlaMacro>[0]!Velloway"
                        + "</x:FmlaMacro>");
        String ct = SmlPartsTest.CT_NS;
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ct + "\"><Default Extension=\"rels\" ContentType=\""
                + "application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"vml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument.vmlDrawing\"/>"
                + SmlPartsTest.over("/xl/workbook.xml", SmlPartsTest.SML + "sheet.main+xml")
                + SmlPartsTest.over("/xl/worksheets/sheet1.xml", SmlPartsTest.SML + "worksheet+xml") + "</Types>");
        z.add("xl/drawings/vmlDrawing1.vml", vml);   // before the workbook: the drawing is rewritten first
        z.add("_rels/.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheets><sheet "
                + "name=\"Brackenholt\" sheetId=\"1\" r:id=\"rId1\"/></sheets><definedNames><definedName "
                + "name=\"Velloway\">Brackenholt!$B$2</definedName></definedNames></workbook>");
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "worksheet", "worksheets/sheet1.xml") + "</Relationships>");
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetData/>"
                + "<legacyDrawing r:id=\"rId1\"/></worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "vmlDrawing", "../drawings/vmlDrawing1.vml") + "</Relationships>");
        SmlPartsTest.Run r = SmlPartsTest.run(z.bytes(), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String wb = r.part("xl/workbook.xml");
        String sheet = SmlPartsTest.attrs(wb, "sheet", "name").get(0);
        String name = SmlPartsTest.attrs(wb, "definedName", "name").get(0);
        String out = r.part("xl/drawings/vmlDrawing1.vml");
        Check.isTrue(out.contains("<x:FmlaLink>" + sheet + "!$A$1</x:FmlaLink>"), "a linked cell: " + sheet);
        Check.isTrue(out.contains("<x:FmlaMacro>[0]!" + name + "</x:FmlaMacro>"), "a macro name: " + name);
    }

    @Test
    public void withoutThePlugAFormulaStillEndsWithExit70() {
        ValueRewriter plain = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {1}), AvoidSet.EMPTY),
                new KeptTokens());
        Rule f = SmlParts.rules().textRule(null, SmlPartsTest.x("f"));
        Check.eq(Kind.FORMULA, f.kind(), "x:ST_Formula");
        Check.isFalse(Kind.FORMULA.built(), "plugged per package, not built in");
        Check.fails(docsan.core.SanitizeException.class, () -> plain.rewrite(f, "SUM(A1)", null), "exit 70");
    }
}

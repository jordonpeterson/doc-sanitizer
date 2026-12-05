package docsan.ooxml.sml;

import docsan.core.Options;
import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sheet features (M4-3; PLAN.md 3e, 4 "xlsx" X10-X13, X15, X16, X26, X28): number format codes and header and footer
 * text keep their codes and scramble their literal text, with the value's length and classes; a hand-made workbook
 * with comments, VML notes, threaded comments, persons, a table with structured references, data validation,
 * conditional formats, header and footer, filters and sort lists, custom number formats and cell styles and
 * hyperlinks goes through the standard registry in strict mode: every planted word is gone, pass 3 passes, the markup
 * is unchanged, and every link between values still holds (persons and comments, threads and legacy authors, table
 * and column names in formulas and header cells, a percent threshold within 0 to 100). Every word is invented.
 */
public class SheetFeaturesTest {
    static final String X = SmlPartsTest.X;
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String TC = "http://schemas.microsoft.com/office/spreadsheetml/2018/threadedcomments";
    static final String MS_REL = "http://schemas.microsoft.com/office/2017/10/relationships/";

    /** Every invented word planted in the workbook. */
    static final List<String> WORDS = List.of("brackenfold", "quillon", "marrowby", "ostrava", "sumwell", "tarnwick",
            "pellingham", "harrowmere", "kvrr", "penhallow", "orla", "tobin", "ashcombe", "quernstone", "kettlewick",
            "ravelstone", "ashgrove", "birchmont", "fernwhistle", "quillfen", "lowmarsh", "highmarsh", "wexborough",
            "brindlemoor", "intranet", "4321987", "\uFF18\uFF10\uFF11\uFF15");

    static ScrambleEngine engine(String... avoid) {
        return new ScrambleEngine(RunKey.fromSeed("sheet features".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(avoid));
    }

    // ---- number format codes ----------------------------------------------------------------------------------------

    static String fmt(String code) {
        return new FormatCodes(engine(code), new KeptTokens()).code(code);
    }

    @Test
    public void formatCodesKeepTheirCodes() {
        for (String code : List.of("General", "0", "0.00", "#,##0.00_);[Red](#,##0.00)", "0%", "0.00E+00",
                "# ?/8", "# ??/100", "yyyy-mm-dd hh:mm:ss", "yyyymmdd", "m/d/yy h:mm AM/PM", "h:mm a/p",
                "[h]:mm:ss", "[mm]:ss", "[$-409]mmmm d, yyyy;@", "[$-x-sysdate]dddd, mmmm dd, yyyy",
                "[<=9999999]###-####;(###) ###-####", "[Color10]0;[Blue]-0;[Green]0", "[>=100][Magenta]0;0",
                "_(* #,##0_);_(* (#,##0);_(* \"-\"_);_(@_)", "[DBNum1]General", "@", "000000000",
                "[$-F800]dddd, mmmm dd, yyyy", "ggge\"\"m\"\"d", "B2yyyy/mm/dd", "aaaa", "\\-0", "0;-0;;@")) {
            Check.eq(code, fmt(code), "kept whole");
        }
    }

    @Test
    public void formatCodesScrambleTheirLiterals() {
        Map<String, String> cases = Map.of(
                "0.00\" Harrowmere\"", "0.00\" ",
                "[$Kvrr-414] #,##0.00;[Red]-[$Kvrr-414] #,##0.00", "-414] #,##0.00;[Red]-[$",
                "0 \\H\\a\\r\\r\\o\\w", "0 \\",
                "0 Tallowin", "0 ",
                "[Rotwick]0", "[",
                "0.00 4321987", "0.00 ",
                "*Q0", "*",
                "0_Kx", "0_");
        for (Map.Entry<String, String> e : cases.entrySet()) {
            String in = e.getKey();
            String out = fmt(in);
            Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "length and classes: " + in + " -> " + out);
            Check.isFalse(out.equals(in), "literal scrambled: " + in);
            Check.isTrue(out.startsWith(e.getValue()) || out.contains(e.getValue()), "codes kept: " + out);
            for (String w : List.of("Harrowmere", "Kvrr", "Harrow", "Tallowin", "Rotwick", "4321987")) {
                Check.isFalse(out.contains(w), "literal gone: " + w + " in " + out);
            }
        }
        // a run of escapes is one text: the same word quoted or escaped maps alike
        ScrambleEngine e = engine("Harrow");
        FormatCodes f = new FormatCodes(e, new KeptTokens());
        String quoted = f.code("0 \"Harrow\"");
        String escaped = f.code("0 \\H\\a\\r\\r\\o\\w");
        Check.eq(quoted.substring(3, 9), escaped.replace("\\", "").substring(2, 8), "one text");
        // an unterminated quote or bracket: the rest is text
        Check.isFalse(fmt("0 \"Harrowmere").contains("Harrowmere"), "unterminated quote");
        Check.isFalse(fmt("[Harrowmere 0").contains("Harrowmere"), "unterminated bracket");
    }

    /** Every ASCII letter word of {@code code} (outside quotes, escapes, brackets): what Excel reads as codes. */
    static List<String> words(String code) {
        String bare = code.replaceAll("\"[^\"]*\"", " ").replaceAll("\\[[^\\]]*]", " ").replaceAll("[\\\\_*].", " ");
        List<String> out = new java.util.ArrayList<>();
        Matcher m = Pattern.compile("[A-Za-z]+").matcher(bare);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    @Test
    public void wordsSpelledWithCodeLettersAreNotKept() {
        // review M4-3-a finding 1: a word is a code only when its runs have the lengths 18.8.31 gives them
        for (String in : List.of("0 Bess Deb Ed Meg", "0 shed", "0 seeded geese", "yyyy hedges mesh", "DDDD Bede",
                "0 Edd", "0 Tallowin")) {
            String out = fmt(in);
            Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "shape: " + in + " -> " + out);
            for (String w : List.of("bess", "deb", "meg", "shed", "seeded", "geese", "hedges", "mesh", "bede", "edd",
                    "tallowin")) {
                Check.isFalse(words(out.toLowerCase(Locale.ROOT)).contains(w), "word kept: " + w + " in " + out);
            }
            for (String w : words(out)) {
                Check.isTrue(w.matches("(?i)(?:[dmyhs]+|E)"), "replaced by code letters, so the format stays valid: "
                        + out);
            }
        }
        KeptTokens kept = new KeptTokens();
        new FormatCodes(engine(), kept).code("0 Bess shed");
        Check.isFalse(kept.test("bess") || kept.test("shed"), "not recorded as kept");
        for (String code : List.of("dddd", "mmmmm", "yy", "yyyy", "d", "m", "yyyymmdd", "hhmmss", "ggge", "ge",
                "aaa", "[$-411]ge.m.d", "B1yyyy")) {
            Check.eq(code, fmt(code), "a real code word kept");
        }
    }

    @Test
    public void authorChosenNumbersInFormatCodesAreScrambled() {
        // review M4-3-a finding 2: only constants of the standard formats, denominators and B1/B2 are kept
        Map<String, String> gone = Map.of("[=8015551234]\"x\"0;0", "8015551234", "[>=73519]0;0", "73519",
                "0 84045", "84045", "[$-DEADBEEF]0", "DEADBEEF", "0 #1#25", "25");
        for (Map.Entry<String, String> e : gone.entrySet()) {
            String out = fmt(e.getKey());
            Check.eq(FormulaTest.mask(e.getKey()), FormulaTest.mask(out), "shape: " + out);
            Check.isFalse(out.contains(e.getValue()), "number gone: " + out);
        }
        Check.isTrue(fmt("[$-DEADBEEF]0").matches("\\[\\$-[0-9A-F]{8}]0"), "an LCID stays hex: " + fmt("[$-DEADBEEF]0"));
        Check.isTrue(fmt("[>=73519]0;0").matches("\\[>=[1-9][0-9]{4}]0;0"), "a condition keeps its digit count");
        for (String code : List.of("[<=9999999]###-####", "[<=99999]00000", "[>=1000000]0.0,,", "[<0]-0;0",
                "[=1]0", "# ?/16", "# ???/365", "[$-409]0", "[$-0409]0", "[$-F800]dddd", "[$-F400]h:mm",
                "B2yyyy", "0000")) {
            Check.eq(code, fmt(code), "kept: " + code);
        }
    }

    @Test
    public void digitsOfAnyBlockAreDigits() {
        // review M4-3-a finding 3: full-width and Arabic-Indic digits were copied, which ended the run with exit 7
        for (String in : List.of("0 \uFF18\uFF10\uFF11\uFF15\uFF15\uFF15\uFF11", "0 \u0668\u0660\u0661\u0665\u0665\u0665\u0661")) {
            String out = fmt(in);
            Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "shape: " + out);
            Check.isFalse(out.substring(2).equals(in.substring(2)), "digits scrambled: " + out);
            for (int k = 2; k < out.length(); k++) {
                Check.eq(Character.UnicodeBlock.of(in.charAt(k)), Character.UnicodeBlock.of(out.charAt(k)),
                        "same digit block");
            }
        }
    }

    @Test
    public void keptFormatPiecesAreRecordedAndDeniedOnesAreNot() {
        KeptTokens kept = new KeptTokens();
        new FormatCodes(engine(), kept).code("[Red]yyyy-mmmm \"Harrowmere\" General");
        Check.isTrue(kept.test("yyyy") && kept.test("mmmm") && kept.test("general") && kept.test("red"),
                "codes recorded");
        Check.isFalse(kept.test("harrowmere"), "literal not recorded");
    }

    // ---- header and footer ------------------------------------------------------------------------------------------

    static String hf(String text) {
        return new HeaderFooterCodes(engine(text), new KeptTokens()).text(text);
    }

    @Test
    public void headerFooterCodesAreKeptAndTextScrambled() {
        for (String same : List.of("&L&P&C&N&R&D &T", "&A&F&Z&G", "&B&I&U&E&S&X&Y&O&H", "&\"Arial,Bold\"&14&P",
                "&\"-,Bold Italic\"&8&P", "&KFF0000&P", "&K01+50&N", "&&", "&\"Times New Roman,Regular\"&P",
                "&p / &n")) {
            Check.eq(same, hf(same), "codes kept: " + same);
        }
        String in = "&L&\"Arial,Bold\"&14Quarterly Kettlewick&C&P of &N&R&KFF0000Brindlemoor &D";
        String out = hf(in);
        Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "length and classes: " + out);
        Check.isTrue(out.startsWith("&L&\"Arial,Bold\"&14"), "section, font and size kept: " + out);
        Check.isTrue(out.contains("&C&P") && out.contains("&N&R&KFF0000") && out.endsWith(" &D"), "codes: " + out);
        Check.isFalse(out.contains("Kettlewick") || out.contains("Quarterly") || out.contains("Brindlemoor"),
                "text gone: " + out);
        // a code takes one letter; fonts and styles outside the known shapes are text
        String bold = hf("&Boldwick");
        Check.isTrue(bold.startsWith("&B") && !bold.contains("oldwick"), "&B then text: " + bold);
        String font = hf("&\"Kettlewick Sans 2024,Fettwick\"&P");
        Check.isFalse(font.contains("Kettlewick") || font.contains("2024") || font.contains("Fettwick"),
                "unknown font and style scrambled: " + font);
        Check.isTrue(font.startsWith("&\"") && font.endsWith("\"&P") && font.contains(","), "quotes kept: " + font);
        Check.isFalse(hf("&\"Kettlewick").contains("Kettlewick"), "unterminated font");
        Check.isFalse(hf("&KZZ1234Kettlewick").contains("Kettlewick"), "a colour of no shape: text");
        Check.isTrue(hf("Smith &&Kettlewick").contains("&&"), "&& kept");
    }

    // ---- TEXT in formulas -------------------------------------------------------------------------------------------

    @Test
    public void theFormatArgumentOfTextIsAFormatCode() throws Exception {
        FormulaTest.Setup s = FormulaTest.setup(FormulaTest.WORKBOOK, FormulaTest.WORKBOOK, "Pellingham");
        String in = "TEXT(A1,\"yyyy-mm-dd \"\"Pellingham\"\"\")&TEXT(B1,\"0.00\")&\"yyyy\"&TEXT(C1,\"0 shed \"\"Meg\"\" 84045\")";
        String out = s.f().formula(in);
        Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "shape: " + out);
        Check.isTrue(out.startsWith("TEXT(A1,\"yyyy-mm-dd \"\""), "codes kept: " + out);
        Check.isTrue(out.contains("TEXT(B1,\"0.00\")"), "a plain code kept: " + out);
        Check.isFalse(out.contains("Pellingham"), "literal in the code scrambled: " + out);
        Check.isFalse(out.contains("&\"yyyy\"&"), "a literal elsewhere is text: " + out);
        Check.isFalse(out.contains("shed") || out.contains("Meg") || out.contains("84045"),
                "words and numbers in a TEXT format scrambled (review M4-3-a finding 1): " + out);
    }

    @Test
    public void structuredReferencesFollowTheirTablesWithoutRegardToCase() throws Exception {
        KeptTokens kept = new KeptTokens();
        ScrambleEngine e = engine("Gorsedale Tally Rendle");
        docsan.rules.ValueRewriter v = new docsan.rules.ValueRewriter(e, kept);
        WorkbookIndex w = new WorkbookIndex();
        w.workbook(FormulaTest.WORKBOOK.getBytes(StandardCharsets.UTF_8), docsan.core.Budget.unlimited());
        w.table(("<table xmlns=\"" + X + "\" id=\"1\" name=\"Gorsedale\" displayName=\"Gorsedale\" ref=\"A1:B2\">"
                + "<tableColumns count=\"2\"><tableColumn id=\"1\" name=\"Rendle [kr]\"/><tableColumn id=\"2\" "
                + "name=\"Tally#\"/></tableColumns></table>").getBytes(StandardCharsets.UTF_8),
                docsan.core.Budget.unlimited());
        w.draw(v);
        Check.eq(1, w.tables().size(), "one table");
        Check.isTrue(w.isTable("GORSEDALE"), "table names compare without regard to case");
        docsan.ooxml.sml.formula.FormulaRewriter f = new docsan.ooxml.sml.formula.FormulaRewriter(v, kept, w);
        String name = w.tableName("Gorsedale");
        String rendle = e.text("Rendle");
        String tally = e.text("Tally");
        String in = "SUM(Gorsedale[Rendle '[kr']])+SUM(gorsedale[[#This Row],[TALLY'#]])+ROWS(GORSEDALE)";
        String out = f.formula(in);
        Check.eq(FormulaTest.mask(in), FormulaTest.mask(out), "shape: " + out);
        Check.eq("SUM(" + name + "[" + rendle + " '[" + e.text("kr") + "']])+SUM(" + name.toLowerCase(Locale.ROOT)
                + "[[#This Row],[" + tally.toUpperCase(Locale.ROOT) + "'#]])+ROWS(" + name.toUpperCase(Locale.ROOT)
                + ")", out, "names, columns and escapes");
        Check.eq(name, f.tableName("Gorsedale"), "the table part's own name maps alike");
    }

    // ---- the threaded-comments rule file ----------------------------------------------------------------------------

    @Test
    public void everyThreadedCommentRuleNamesItsType() throws Exception {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/rules/smltc.rules"), StandardCharsets.UTF_8);
        int rules = 0;
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith("element ") || s.startsWith("attr ")) {
                rules++;
                Check.isTrue(s.contains("#"), "a rule names its type: " + s);
            }
        }
        Check.isTrue(rules >= 20, "smltc: " + rules);
    }

    // ---- a workbook through the standard registry -------------------------------------------------------------------

    static final String GUID1 = "{1A2B3C4D-0000-4E5F-8A9B-0C1D2E3F4A5B}";
    static final String GUID2 = "{2B3C4D5E-1111-4F60-9BAC-1D2E3F4A5B6C}";
    static final String GUID3 = "{3C4D5E6F-2222-4071-ACBD-2E3F4A5B6C7D}";
    static final String P1 = "{4D5E6F70-3333-4182-BDCE-3F4A5B6C7D8E}";
    static final String P2 = "{5E6F7081-4444-4293-CEDF-4A5B6C7D8E9F}";

    static String full(String id, String type, String target, boolean external) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\""
                + (external ? " TargetMode=\"External\"" : "") + "/>";
    }

    static byte[] workbook() {
        String sml = SmlPartsTest.SML;
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + SmlPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"vml\" ContentType=\"application/vnd.openxmlformats-officedocument.vmlDrawing\"/>"
                + SmlPartsTest.over("/xl/workbook.xml", sml + "sheet.main+xml")
                + SmlPartsTest.over("/xl/worksheets/sheet1.xml", sml + "worksheet+xml")
                + SmlPartsTest.over("/xl/sharedStrings.xml", sml + "sharedStrings+xml")
                + SmlPartsTest.over("/xl/styles.xml", sml + "styles+xml")
                + SmlPartsTest.over("/xl/comments1.xml", sml + "comments+xml")
                + SmlPartsTest.over("/xl/tables/table1.xml", sml + "table+xml")
                + SmlPartsTest.over("/xl/threadedComments/threadedComment1.xml",
                        "application/vnd.ms-excel.threadedcomments+xml")
                + SmlPartsTest.over("/xl/persons/person.xml", "application/vnd.ms-excel.person+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheets>"
                + "<sheet name=\"Brackenfold\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "worksheet", "worksheets/sheet1.xml")
                + SmlPartsTest.rel("rId2", "sharedStrings", "sharedStrings.xml")
                + SmlPartsTest.rel("rId3", "styles", "styles.xml")
                + full("rId4", MS_REL + "person", "persons/person.xml", false) + "</Relationships>");
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\"><f>SUM(Tarnwick[Marrowby])+SUM(TARNWICK[marrowby])</f><v>6</v></c>"
                + "<c r=\"D1\" t=\"str\"><f>TEXT(B2,\"yyyy-mm-dd \"\"Pellingham\"\"\")</f><v>1900-01-03 x</v></c>"
                + "<c r=\"E1\"><f>ROWS(Tarnwick)+ROWS(tarnwick[#Data])</f><v>4</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c><c r=\"B2\" s=\"1\"><v>3.5</v></c>"
                + "<c r=\"C2\" s=\"3\"><v>45000</v></c><c r=\"D2\" s=\"4\"><v>0.5</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>2</v></c><c r=\"B3\" s=\"2\"><v>2.5</v></c></row>"
                + "<row r=\"4\"><c r=\"A4\" t=\"s\"><v>3</v></c><c r=\"B4\"><f>SUBTOTAL(109,Tarnwick[Marrowby])</f>"
                + "<v>6</v></c></row></sheetData>"
                + "<autoFilter ref=\"A1:B3\"><filterColumn colId=\"0\"><filters><filter val=\"Quillfen\"/><dateGroupItem year=\"2024\" month=\"2\" "
                + "dateTimeGrouping=\"month\"/></filters>"
                + "</filterColumn><filterColumn colId=\"1\"><customFilters><customFilter operator=\"notEqual\" "
                + "val=\"Ostrava*\"/></customFilters></filterColumn></autoFilter>"
                + "<sortState ref=\"A2:B3\"><sortCondition ref=\"A2:A3\" customList=\"Lowmarsh,Highmarsh\"/></sortState>"
                + "<conditionalFormatting sqref=\"A2:A9\"><cfRule type=\"containsText\" dxfId=\"0\" priority=\"1\" "
                + "operator=\"containsText\" text=\"Fernwhistle\"><formula>NOT(ISERROR(SEARCH(\"Fernwhistle\",A2)))"
                + "</formula></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"B2:B9\"><cfRule type=\"colorScale\" priority=\"2\"><colorScale>"
                + "<cfvo type=\"percentile\" val=\"50\"/><cfvo type=\"percent\" val=\"100\"/>"
                + "<cfvo type=\"num\" val=\"4321987\"/><cfvo type=\"percent\" val=\"$B$2\"/>"
                + "<color rgb=\"FFF8696B\"/><color rgb=\"FFFFEB84\"/><color rgb=\"FF63BE7B\"/><color rgb=\"FF63BE7B\"/>"
                + "</colorScale></cfRule></conditionalFormatting>"
                + "<dataValidations count=\"3\"><dataValidation type=\"list\" allowBlank=\"1\" showInputMessage=\"1\" "
                + "showErrorMessage=\"1\" errorTitle=\"Ravelstone\" error=\"Not a Ravelstone value\" "
                + "promptTitle=\"Ravelstone\" prompt=\"Choose Ashgrove\" sqref=\"A2:A3\">"
                + "<formula1>\"Ashgrove,Birchmont\"</formula1></dataValidation>"
                + "<dataValidation type=\"date\" operator=\"greaterThan\" sqref=\"C2:C9\"><formula1>45000</formula1>"
                + "</dataValidation><dataValidation type=\"time\" sqref=\"D2:D9\"><formula1>0.5</formula1>"
                + "<formula2>$D$1</formula2></dataValidation></dataValidations>"
                + "<hyperlinks><hyperlink ref=\"A1\" r:id=\"rId3\" display=\"Wexborough portal\" "
                + "tooltip=\"Visit Wexborough\"/><hyperlink ref=\"A2\" location=\"'Brackenfold'!B2\" "
                + "display=\"Back to Brackenfold\"/></hyperlinks>"
                + "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
                + "<headerFooter><oddHeader>&amp;L&amp;\"Arial,Bold\"Kettlewick&amp;C&amp;P/&amp;N</oddHeader>"
                + "<oddFooter>&amp;R&amp;D Kettlewick_x000A_Quernstone</oddFooter></headerFooter>"
                + "<legacyDrawing r:id=\"rId2\"/><tableParts count=\"1\"><tablePart r:id=\"rId4\"/></tableParts>"
                + "</worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + SmlPartsTest.rel("rId1", "comments", "../comments1.xml")
                + SmlPartsTest.rel("rId2", "vmlDrawing", "../drawings/vmlDrawing1.vml")
                + full("rId3", SmlPartsTest.T + "hyperlink", "https://intranet.kettlewick.example/quernstone", true)
                + SmlPartsTest.rel("rId4", "table", "../tables/table1.xml")
                + full("rId5", MS_REL + "threadedComment", "../threadedComments/threadedComment1.xml", false)
                + "</Relationships>");
        z.add("xl/comments1.xml", "<comments xmlns=\"" + X + "\"><authors><author>tc=" + GUID1 + "</author>"
                + "<author>Orla Penhallow</author></authors><commentList>"
                + "<comment ref=\"A1\" authorId=\"0\"><text><t>[Threaded comment] Quernstone ledger</t></text></comment>"
                + "<comment ref=\"B1\" authorId=\"1\"><text><r><rPr><b/><sz val=\"9\"/><color indexed=\"81\"/>"
                + "<rFont val=\"Tahoma\"/><family val=\"2\"/></rPr><t>Orla Penhallow:</t></r><r><rPr><sz val=\"9\"/>"
                + "<rFont val=\"Tahoma\"/></rPr><t xml:space=\"preserve\"> check Quernstone</t></r></text></comment>"
                + "</commentList></comments>");
        z.add("xl/drawings/vmlDrawing1.vml", "<xml xmlns:v=\"urn:schemas-microsoft-com:vml\" "
                + "xmlns:o=\"urn:schemas-microsoft-com:office:office\" xmlns:x=\"urn:schemas-microsoft-com:office:excel\">"
                + "<o:shapelayout v:ext=\"edit\"><o:idmap v:ext=\"edit\" data=\"1\"/></o:shapelayout>"
                + "<v:shapetype id=\"_x0000_t202\" coordsize=\"21600,21600\" o:spt=\"202\" path=\"m,l,21600r21600,l21600,xe\">"
                + "<v:stroke joinstyle=\"miter\"/><v:path gradientshapeok=\"t\" o:connecttype=\"rect\"/></v:shapetype>"
                + "<v:shape id=\"_x0000_s1025\" type=\"#_x0000_t202\" style=\"position:absolute;margin-left:60pt;"
                + "margin-top:2pt;width:108pt;height:60pt;z-index:1;visibility:hidden\" fillcolor=\"#ffffe1\" "
                + "o:insetmode=\"auto\"><v:fill color2=\"#ffffe1\"/><v:textbox style=\"mso-direction-alt:auto\">"
                + "<div style=\"text-align:left\">Brindlemoor note</div></v:textbox><x:ClientData ObjectType=\"Note\">"
                + "<x:MoveWithCells/><x:SizeWithCells/><x:Anchor>1, 15, 0, 2, 3, 15, 3, 16</x:Anchor>"
                + "<x:AutoFill>False</x:AutoFill><x:Row>0</x:Row><x:Column>1</x:Column></x:ClientData></v:shape></xml>");
        z.add("xl/threadedComments/threadedComment1.xml", "<ThreadedComments xmlns=\"" + TC + "\" xmlns:x=\"" + X
                + "\"><threadedComment ref=\"A1\" dT=\"2025-03-04T10:11:12.13\" personId=\"" + P1 + "\" id=\"" + GUID1
                + "\"><text>Quernstone ledger</text></threadedComment><threadedComment ref=\"A1\" "
                + "dT=\"2025-03-05T08:00:00.00\" personId=\"" + P2 + "\" id=\"" + GUID2 + "\" parentId=\"" + GUID1
                + "\" done=\"1\"><text>@Orla Penhallow see Quernstone</text><mentions><mention mentionpersonId=\""
                + P1 + "\" mentionId=\"" + GUID3 + "\" startIndex=\"0\" length=\"15\"/></mentions></threadedComment>"
                + "</ThreadedComments>");
        z.add("xl/persons/person.xml", "<personList xmlns=\"" + TC + "\" xmlns:x=\"" + X + "\">"
                + "<person displayName=\"Orla Penhallow\" id=\"" + P1 + "\" userId=\"orla.penhallow@kettlewick.example\" "
                + "providerId=\"AD\"/><person displayName=\"Tobin Ashcombe\" id=\"" + P2 + "\" userId=\"Tobin Ashcombe\" "
                + "providerId=\"None\"/></personList>");
        z.add("xl/tables/table1.xml", "<table xmlns=\"" + X + "\" id=\"1\" name=\"Tarnwick\" displayName=\"Tarnwick\" "
                + "ref=\"A1:B4\" totalsRowCount=\"1\"><autoFilter ref=\"A1:B3\"/><tableColumns count=\"2\">"
                + "<tableColumn id=\"1\" name=\"Quillon\" totalsRowLabel=\"Sumwell\"/>"
                + "<tableColumn id=\"2\" name=\"Marrowby\" totalsRowFunction=\"sum\"/></tableColumns>"
                + "<tableStyleInfo name=\"TableStyleMedium2\" showFirstColumn=\"0\" showLastColumn=\"0\" "
                + "showRowStripes=\"1\" showColumnStripes=\"0\"/></table>");
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + X + "\" count=\"5\" uniqueCount=\"4\"><si><t>Quillon</t></si>"
                + "<si><t>Marrowby</t></si><si><t>Ostrava Fen</t></si><si><t>Sumwell</t></si></sst>");
        z.add("xl/styles.xml", "<styleSheet xmlns=\"" + X + "\"><numFmts count=\"3\">"
                + "<numFmt numFmtId=\"164\" formatCode=\"0.00&quot; Harrowmere&quot;\"/>"
                + "<numFmt numFmtId=\"165\" formatCode=\"[$Kvrr-414] #,##0.00;[Red]-[$Kvrr-414] #,##0.00\"/>"
                + "<numFmt numFmtId=\"166\" formatCode=\"0 \uFF18\uFF10\uFF11\uFF15\uFF15\uFF15\uFF11\"/>"
                + "</numFmts><fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill "
                + "patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border><left/><right/><top/><bottom/>"
                + "<diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" "
                + "borderId=\"0\"/></cellStyleXfs><cellXfs count=\"5\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" "
                + "borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" "
                + "applyNumberFormat=\"1\"/><xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" "
                + "applyNumberFormat=\"1\"/><xf numFmtId=\"14\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" "
                + "applyNumberFormat=\"1\"/><xf numFmtId=\"20\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" "
                + "applyNumberFormat=\"1\"/></cellXfs><cellStyles count=\"2\"><cellStyle name=\"Normal\" xfId=\"0\" "
                + "builtinId=\"0\"/><cellStyle name=\"Penhallow Accent\" xfId=\"0\"/></cellStyles>"
                + "<dxfs count=\"1\"><dxf><font><color rgb=\"FF9C0006\"/></font></dxf></dxfs></styleSheet>");
        return z.bytes();
    }

    static SmlPartsTest.Run strict() throws Exception {
        return SmlPartsTest.run(workbook(), Options.Strictness.STRICT);
    }

    static String one(String xml, String element, String attr) {
        List<String> v = SmlPartsTest.attrs(xml, element, attr);
        Check.isTrue(!v.isEmpty(), element + "/@" + attr);
        return v.get(0);
    }

    static String text(String xml, String element) {
        Matcher m = Pattern.compile("<" + element + "(?: [^>]*)?>([^<]*)</" + element + ">").matcher(xml);
        Check.isTrue(m.find(), element);
        return m.group(1);
    }

    @Test
    public void everyPlantedWordIsGoneAndTheMarkupStays() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Map<String, String> in = SmlPartsTest.members(workbook());
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            if (e.getKey().startsWith("xl/") && !e.getKey().endsWith(".rels")) {
                Check.eq(SmlPartsTest.skeleton(in.get(e.getKey())), SmlPartsTest.skeleton(e.getValue()),
                        "markup of " + e.getKey());
            }
        }
        Check.eq(in.keySet(), r.members().keySet(), "same members (no part renamed or removed)");
    }

    @Test
    public void commentsThreadsAndPersonsStillLink() throws Exception {
        SmlPartsTest.Run r = strict();
        String persons = r.part("xl/persons/person.xml");
        String threads = r.part("xl/threadedComments/threadedComment1.xml");
        String comments = r.part("xl/comments1.xml");
        List<String> ids = SmlPartsTest.attrs(persons, "person", "id");
        List<String> names = SmlPartsTest.attrs(persons, "person", "displayName");
        List<String> users = SmlPartsTest.attrs(persons, "person", "userId");
        Check.isFalse(ids.get(0).equals(P1) || ids.get(1).equals(P2), "person ids regenerated");
        Check.eq(ids, SmlPartsTest.attrs(threads, "threadedComment", "personId"), "comments name their persons");
        Check.eq(ids.get(0), one(threads, "mention", "mentionpersonId"), "a mention names its person");
        List<String> threadIds = SmlPartsTest.attrs(threads, "threadedComment", "id");
        Check.isFalse(threadIds.contains(GUID1), "thread ids regenerated");
        Check.eq(threadIds.get(0), one(threads, "threadedComment", "parentId"), "a reply names its thread");
        Matcher authors = Pattern.compile("<author>([^<]*)</author>").matcher(comments);
        Check.isTrue(authors.find(), "first author");
        Check.eq("tc=" + threadIds.get(0), authors.group(1), "the legacy author names the thread");
        Check.isTrue(authors.find(), "second author");
        Check.eq(names.get(0), authors.group(1), "one person, one name: comment author and person");
        Check.eq(names.get(1), users.get(1), "a user id equal to the name maps as the name");
        Check.eq("AD", SmlPartsTest.attrs(persons, "person", "providerId").get(0), "provider kept");
        Check.isFalse(one(threads, "threadedComment", "dT").equals("2025-03-04T10:11:12.13"), "date shifted");
        Check.eq("1", one(threads, "threadedComment", "done"), "done kept");
        Check.isTrue(text(threads, "text").length() == "Quernstone ledger".length(), "text keeps its length");
        Check.eq("15", one(threads, "mention", "length"), "a mention's place kept");
    }

    @Test
    public void tableNamesAndColumnsMatchFormulasAndHeaderCells() throws Exception {
        SmlPartsTest.Run r = strict();
        String table = r.part("xl/tables/table1.xml");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        String strings = r.part("xl/sharedStrings.xml");
        String name = one(table, "table", "name");
        Check.eq(name, one(table, "table", "displayName"), "name and display name alike");
        List<String> columns = SmlPartsTest.attrs(table, "tableColumn", "name");
        Matcher si = Pattern.compile("<t>([^<]*)</t>").matcher(strings);
        Check.isTrue(si.find(), "string 0");
        Check.eq(columns.get(0), si.group(1), "column 1 and its header cell");
        Check.isTrue(si.find(), "string 1");
        Check.eq(columns.get(1), si.group(1), "column 2 and its header cell");
        si.find();
        Check.isTrue(si.find(), "string 3");
        Check.eq(one(table, "tableColumn", "totalsRowLabel"), si.group(1), "totals label and its cell");
        String c = columns.get(1);
        Check.isTrue(sheet.contains("<f>SUM(" + name + "[" + c + "])+SUM(" + name.toUpperCase(Locale.ROOT) + "["
                + c.toLowerCase(Locale.ROOT) + "])</f>"), "structured references, case-insensitively: " + sheet);
        Check.isTrue(sheet.contains("<f>SUBTOTAL(109," + name + "[" + c + "])</f>"), "selector and reference kept");
        Check.isTrue(sheet.contains("<f>ROWS(" + name + ")+ROWS(" + name.toLowerCase(Locale.ROOT) + "[#Data])</f>"),
                "a table's name standing alone maps as the table: " + sheet);
        Check.eq("TableStyleMedium2", one(table, "tableStyleInfo", "name"), "built-in table style kept");
    }

    @Test
    public void sheetFeaturesKeepTheirStructure() throws Exception {
        SmlPartsTest.Run r = strict();
        String sheet = r.part("xl/worksheets/sheet1.xml");
        // conditional formats: the rule's text and the formula's literal alike; percent thresholds within 0..100
        String text = one(sheet, "cfRule", "text");
        Check.isTrue(sheet.contains("<formula>NOT(ISERROR(SEARCH(\"" + text + "\",A2)))</formula>"), "text rule");
        List<String> cfvo = SmlPartsTest.attrs(sheet, "cfvo", "val");
        BigDecimal p = new BigDecimal(cfvo.get(0));
        Check.isTrue(p.signum() >= 0 && p.compareTo(BigDecimal.valueOf(100)) <= 0 && cfvo.get(0).length() == 2,
                "percentile within range: " + cfvo);
        Check.eq("100", cfvo.get(1), "100 has no other value of its shape in range");
        Check.isFalse(cfvo.get(2).equals("4321987"), "a number threshold is data: " + cfvo);
        Check.eq(7, cfvo.get(2).length(), "digit count kept");
        Check.eq("$B$2", cfvo.get(3), "a formula threshold: a reference kept");
        // data validation: titles and messages text, the list a literal of the same shape
        String list = text(sheet, "formula1");
        Check.isTrue(list.matches("\"[A-Za-z]{8},[A-Za-z]{9}\""), "list literal shape: " + list);
        Check.eq(one(sheet, "dataValidation", "errorTitle"), one(sheet, "dataValidation", "promptTitle"),
                "the same title maps alike");
        // review M4-3-b F2: date and time bounds are shifted as the cells are, so the rule keeps its meaning
        List<String> bounds = new java.util.ArrayList<>();
        Matcher fm = Pattern.compile("<formula[12]>([^<]*)</formula[12]>").matcher(sheet);
        while (fm.find()) {
            bounds.add(fm.group(1));
        }
        Check.eq(SmlPartsTest.cell(sheet, "C2"), bounds.get(1), "a date bound shifts as the date cell: " + bounds);
        Check.eq(SmlPartsTest.cell(sheet, "D2"), bounds.get(2), "a time bound shifts as the time cell: " + bounds);
        Check.eq("$D$1", bounds.get(3), "a reference bound stays a formula");
        // header and footer: codes kept
        String header = text(sheet, "oddHeader");
        Check.isTrue(header.startsWith("&amp;L&amp;\"Arial,Bold\"") && header.endsWith("&amp;C&amp;P/&amp;N"),
                "header codes: " + header);
        String footer = text(sheet, "oddFooter");
        Check.isTrue(footer.startsWith("&amp;R&amp;D ") && footer.indexOf("_x000A_") == 23, "footer codes and the "
                + "escaped line break: " + footer);
        // filters and sort lists: text, the same unit the same
        Check.eq(8, one(sheet, "filter", "val").length(), "filter value shape");
        Check.isTrue(one(sheet, "customFilter", "val").endsWith("*"), "wildcard kept");
        int year = Integer.parseInt(one(sheet, "dateGroupItem", "year"));
        int month = Integer.parseInt(one(sheet, "dateGroupItem", "month"));
        Check.isTrue(year >= 2013 && year <= 2035 && month >= 1 && month <= 12 && (year != 2024 || month != 2),
                "a date group is shifted as dates are: " + year + "-" + month);
        Check.eq("month", one(sheet, "dateGroupItem", "dateTimeGrouping"), "grouping kept");
        Check.isTrue(one(sheet, "sortCondition", "customList").matches("[A-Za-z]{8},[A-Za-z]{9}"), "custom list");
        // hyperlinks: the location is a formula with the sheet's new name; the target goes to the placeholder host
        String sheetName = one(r.part("xl/workbook.xml"), "sheet", "name");
        Check.eq("'" + sheetName + "'!B2", SmlPartsTest.attrs(sheet, "hyperlink", "location").get(0), "location");
        Check.isTrue(r.part("xl/worksheets/_rels/sheet1.xml.rels").contains("https://example.invalid/"),
                "external target");
        Check.eq("Visit Wexborough".length(), one(sheet, "hyperlink", "tooltip").length(), "tooltip keeps its length");
        // TEXT's format argument
        Check.isTrue(sheet.contains("<f>TEXT(B2,\"yyyy-mm-dd \"\""), "TEXT format kept: " + sheet);
    }

    @Test
    public void numberFormatsAndCellStyles() throws Exception {
        SmlPartsTest.Run r = strict();
        String styles = r.part("xl/styles.xml");
        List<String> codes = SmlPartsTest.attrs(styles, "numFmt", "formatCode");
        Check.isTrue(codes.get(0).startsWith("0.00&quot; ") && codes.get(0).endsWith("&quot;"), "literal: " + codes);
        Check.isTrue(codes.get(1).startsWith("[$") && codes.get(1).contains("-414] #,##0.00;[Red]-[$"),
                "codes kept, currency text scrambled: " + codes);
        List<String> names = SmlPartsTest.attrs(styles, "cellStyle", "name");
        Check.eq("Normal", names.get(0), "built-in style kept");
        Check.eq("Penhallow Accent".length(), names.get(1).length(), "custom style scrambled in shape");
        Check.eq(SmlPartsTest.attrs(SmlPartsTest.members(workbook()).get("xl/styles.xml"), "xf", "numFmtId"),
                SmlPartsTest.attrs(styles, "xf", "numFmtId"), "format ids unchanged");
    }

    @Test
    public void sameSeedSameBytes() throws Exception {
        Check.eq(strict().members(), strict().members(), "a seeded run is repeatable");
    }

    @Test
    public void theOutputSanitizesAgain() throws Exception {
        SmlPartsTest.Run once = strict();
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, String> e : once.members().entrySet()) {
            z.add(e.getKey(), e.getValue());
        }
        SmlPartsTest.Run twice = SmlPartsTest.run(z.bytes(), Options.Strictness.STRICT);
        Check.isTrue(twice.check().passed(), "O3: a sanitized workbook sanitizes again");
    }
}

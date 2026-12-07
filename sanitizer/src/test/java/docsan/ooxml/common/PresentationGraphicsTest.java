package docsan.ooxml.common;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.util.List;
import java.util.Map;

import static docsan.ooxml.common.ChartPartsTest.all;
import static docsan.ooxml.common.ChartPartsTest.cell;
import static docsan.ooxml.common.ChartPartsTest.members;
import static docsan.ooxml.common.ChartPartsTest.numCache;
import static docsan.ooxml.common.ChartPartsTest.one;
import static docsan.ooxml.common.ChartPartsTest.over;
import static docsan.ooxml.common.ChartPartsTest.rel;
import static docsan.ooxml.common.ChartPartsTest.rels;
import static docsan.ooxml.common.ChartPartsTest.rich;
import static docsan.ooxml.common.ChartPartsTest.sst;
import static docsan.ooxml.common.ChartPartsTest.str;
import static docsan.ooxml.common.ChartPartsTest.strCache;

/**
 * Charts, embedded fonts and media in presentations (work item M5-3; PLAN.md 4 pptx P05, P16; decision D4). A slide's
 * chart reads an embedded workbook, as in a Word document (M4-5): its caches equal the sanitized cells and its
 * references name the sanitized sheet. An embedded font (P16) and embedded audio or video are refused with exit 6 while
 * the package is planned, whatever relationship or content type marks them; linked media is not a part and stays
 * allowed; an embedded-font entry without a font part has its typeface scrambled.
 */
public class PresentationGraphicsTest {
    static final String P = DiagramPartsTest.P;
    static final String PML = DiagramPartsTest.PML;
    static final String A = ChartPartsTest.A;
    static final String C = ChartPartsTest.C;
    static final String R = ChartPartsTest.R;

    static final String SLIDE_HEAD = "<p:sld xmlns:a=\"" + A + "\" xmlns:p=\"" + P + "\" xmlns:r=\"" + R + "\">"
            + "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
            + "<p:grpSpPr/>";
    static final String SLIDE_TAIL = "</p:spTree></p:cSld></p:sld>";

    /**
     * A presentation of one slide holding {@code shapes}, with the slide's relationships {@code slideRels}, the
     * presentation's extra markup {@code presExtra} and relationships {@code presRels}, extra {@code types} and
     * {@code members} (name, content) pairs.
     */
    static byte[] deck(String shapes, String slideRels, String presExtra, String presRels, String types,
                       Map<String, byte[]> extra) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/ppt/presentation.xml", PML + "presentation.main+xml")
                + over("/ppt/slides/slide1.xml", PML + "slide+xml") + types + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "ppt/presentation.xml")));
        z.add("ppt/presentation.xml", "<p:presentation xmlns:p=\"" + P + "\" xmlns:r=\"" + R + "\"><p:sldIdLst>"
                + "<p:sldId id=\"256\" r:id=\"rId2\"/></p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/>"
                + "<p:notesSz cx=\"6858000\" cy=\"9144000\"/>" + presExtra + "</p:presentation>");
        z.add("ppt/_rels/presentation.xml.rels", rels(rel("rId2", "slide", "slides/slide1.xml") + presRels));
        z.add("ppt/slides/slide1.xml", SLIDE_HEAD + shapes + SLIDE_TAIL);
        z.add("ppt/slides/_rels/slide1.xml.rels", rels(slideRels));
        for (Map.Entry<String, byte[]> e : extra.entrySet()) {
            z.add(e.getKey(), e.getValue());
        }
        return z.bytes();
    }

    // ---- a slide's chart (P05) --------------------------------------------------------------------------------------

    static final String FRAME = "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"5\" name=\"Chart Orrin\"/>"
            + "<p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x=\"0\" y=\"0\"/>"
            + "<a:ext cx=\"6000000\" cy=\"4000000\"/></p:xfrm><a:graphic><a:graphicData uri=\"" + C + "\">"
            + "<c:chart xmlns:c=\"" + C + "\" r:id=\"rId9\"/></a:graphicData></a:graphic></p:graphicFrame>";

    static String chart() {
        String q = "'Quillbrook Data'";
        return "<c:chartSpace xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\">"
                + "<c:date1904 val=\"0\"/><c:chart><c:title>" + rich("Orrin Plantings") + "</c:title>"
                + "<c:plotArea><c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:ser>"
                + "<c:idx val=\"0\"/><c:order val=\"0\"/><c:tx>" + strCache(q + "!$B$1", "Larkspen Count") + "</c:tx>"
                + "<c:cat>" + strCache(q + "!$A$2:$A$3", "Sedgemire", "Wexcombe") + "</c:cat><c:val>"
                + numCache(q + "!$B$2:$B$3", "General", "602481", "17.25") + "</c:val></c:ser>"
                + "<c:axId val=\"1\"/><c:axId val=\"2\"/></c:barChart><c:catAx><c:axId val=\"1\"/><c:scaling>"
                + "<c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/>"
                + "<c:crossAx val=\"2\"/></c:catAx><c:valAx><c:axId val=\"2\"/><c:scaling>"
                + "<c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/>"
                + "<c:crossAx val=\"1\"/></c:valAx></c:plotArea></c:chart>"
                + "<c:externalData r:id=\"rId1\"><c:autoUpdate val=\"0\"/></c:externalData></c:chartSpace>";
    }

    static byte[] embedded() {
        String x = ChartPartsTest.X;
        String sml = ChartPartsTest.SML;
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", sml + "sheet.main+xml") + over("/xl/worksheets/sheet1.xml", sml + "worksheet+xml")
                + over("/xl/sharedStrings.xml", sml + "sharedStrings+xml") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "xl/workbook.xml")));
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + x + "\" xmlns:r=\"" + R + "\"><sheets>"
                + "<sheet name=\"Quillbrook Data\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        z.add("xl/_rels/workbook.xml.rels", rels(rel("rId1", "worksheet", "worksheets/sheet1.xml"),
                rel("rId2", "sharedStrings", "sharedStrings.xml")));
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + x + "\"><sheetData>"
                + "<row r=\"1\"><c r=\"B1\" t=\"s\"><v>0</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"B2\"><v>602481</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>2</v></c><c r=\"B3\"><v>17.25</v></c></row>"
                + "</sheetData></worksheet>");
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + x + "\" count=\"3\" uniqueCount=\"3\">"
                + "<si><t>Larkspen Count</t></si><si><t>Sedgemire</t></si><si><t>Wexcombe</t></si></sst>");
        return z.bytes();
    }

    static byte[] chartDeck() {
        String dml = ChartPartsTest.DML;
        return deck(FRAME, rel("rId9", "chart", "../charts/chart7.xml"), "", "",
                over("/ppt/charts/chart7.xml", dml + "chart+xml")
                        + "<Default Extension=\"xlsx\" ContentType=\"" + ChartPartsTest.SML + "sheet\"/>",
                Map.of("ppt/charts/chart7.xml", chart().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "ppt/charts/_rels/chart7.xml.rels", rels(rel("rId1", "package",
                                "../embeddings/Microsoft_Excel_Worksheet3.xlsx"))
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "ppt/embeddings/Microsoft_Excel_Worksheet3.xlsx", embedded()));
    }

    @Test
    public void aSlideChartMatchesItsEmbeddedWorkbook() throws Exception {
        ChartPartsTest.Run r = ChartPartsTest.run(chartDeck(), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        ChartPartsTest.noWords(r.members(), "");
        String slideRels = r.part("ppt/slides/_rels/slide1.xml.rels");
        String chartName = one(slideRels, "Target=\"\\.\\./(charts/[^\"]*)\"");
        Check.eq("<c:chart xmlns:c=\"" + C + "\" r:id=\"rId1\"/>", one(r.part("ppt/slides/slide1.xml"),
                "(<c:chart [^>]*/>)"), "the frame names the chart by its renumbered relationship");
        String chart = r.part("ppt/" + chartName);
        Check.eq(ChartPartsTest.skeleton(chart()), ChartPartsTest.skeleton(chart), "the chart's markup is unchanged");
        String chartRels = r.part("ppt/charts/_rels/" + chartName.substring("charts/".length()) + ".rels");
        String target = one(chartRels, "Target=\"\\.\\./(embeddings/[^\"]*)\"");
        Map<String, byte[]> inner = members(r.members().get("ppt/" + target));
        String sheetName = one(str(inner.get("xl/workbook.xml")), "<sheet name=\"([^\"]*)\"");
        String sheet = str(inner.get("xl/worksheets/sheet1.xml"));
        List<String> s = sst(str(inner.get("xl/sharedStrings.xml")));
        Check.isFalse(sheetName.equals("Quillbrook Data"), "embedded sheet renamed");
        String q = "'" + sheetName + "'";
        Check.eq(List.of(q + "!$B$1", q + "!$A$2:$A$3", q + "!$B$2:$B$3"), all(chart, "<c:f>([^<]*)</c:f>"),
                "the chart's references name the embedded workbook's sheet");
        Check.eq(List.of(s.get(0), s.get(1), s.get(2), cell(sheet, "B2"), cell(sheet, "B3")),
                all(chart, "<c:v>([^<]*)</c:v>"), "every cache equals the embedded cell it copies");
        Check.isTrue(chart.contains("<c:externalData r:id=\"rId1\">"), "the chart still names its workbook");
    }

    /** A line chart over dates whose cache writes each whole-day serial with a ".0", as python-pptx does. */
    @Test
    public void wholeDayDatesWithAZeroFractionMatchTheirCells() throws Exception {
        ChartPartsTest.Run r = wholeDayRun("45352.0", "45444.0");
        String out = r.part("ppt/charts/chart1.xml");
        String sheet = wholeDaySheet(r);
        Check.isFalse(cell(sheet, "A2").equals("45352"), "the date cell shifted");
        Check.eq(List.of(cell(sheet, "A2") + ".0", cell(sheet, "A3") + ".0", cell(sheet, "B2") + ".0",
                cell(sheet, "B3") + ".0"), all(out, "<c:v>([^<]*)</c:v>"), "each cache is its cell, as \".0\"");
    }

    /** Review M5-3-a F2: a cache with a long run of zeros is not copied (seven zeros are a number token). */
    @Test
    public void aWholeDayDateWithALongZeroFractionIsWrittenAsDotZero() throws Exception {
        ChartPartsTest.Run r = wholeDayRun("45352.000000000000", "45444.0000000");
        String out = r.part("ppt/charts/chart1.xml");
        String sheet = wholeDaySheet(r);
        Check.eq(List.of(cell(sheet, "A2") + ".0", cell(sheet, "A3") + ".0", cell(sheet, "B2") + ".0",
                cell(sheet, "B3") + ".0"), all(out, "<c:v>([^<]*)</c:v>"), "each cache is its cell, as \".0\"");
    }

    private static String wholeDaySheet(ChartPartsTest.Run r) throws Exception {
        String target = one(r.part("ppt/charts/_rels/chart1.xml.rels"), "Target=\"\\.\\./(embeddings/[^\"]*)\"");
        return str(members(r.members().get("ppt/" + target)).get("xl/worksheets/sheet1.xml"));
    }

    private static ChartPartsTest.Run wholeDayRun(String d1, String d2) throws Exception {
        String x = ChartPartsTest.X;
        String sml = ChartPartsTest.SML;
        ZipMaker w = new ZipMaker();
        w.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", sml + "sheet.main+xml") + over("/xl/worksheets/sheet1.xml", sml + "worksheet+xml")
                + over("/xl/styles.xml", sml + "styles+xml") + "</Types>");
        w.add("_rels/.rels", rels(rel("rId1", "officeDocument", "xl/workbook.xml")));
        w.add("xl/workbook.xml", "<workbook xmlns=\"" + x + "\" xmlns:r=\"" + R + "\"><sheets>"
                + "<sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        w.add("xl/_rels/workbook.xml.rels", rels(rel("rId1", "worksheet", "worksheets/sheet1.xml"),
                rel("rId2", "styles", "styles.xml")));
        w.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + x + "\"><sheetData>"
                + "<row r=\"2\"><c r=\"A2\" s=\"1\"><v>45352</v></c><c r=\"B2\"><v>31415</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" s=\"1\"><v>45444</v></c><c r=\"B3\"><v>27182</v></c></row>"
                + "</sheetData></worksheet>");
        w.add("xl/styles.xml", "<styleSheet xmlns=\"" + x + "\"><numFmts count=\"1\"><numFmt numFmtId=\"164\" "
                + "formatCode=\"yyyy\\-mm\\-dd\"/></numFmts><fonts count=\"1\"><font><sz val=\"11\"/></font></fonts>"
                + "<fills count=\"1\"><fill><patternFill patternType=\"none\"/></fill></fills><borders count=\"1\">"
                + "<border/></borders><cellXfs count=\"2\"><xf numFmtId=\"0\"/><xf numFmtId=\"164\" "
                + "applyNumberFormat=\"1\"/></cellXfs></styleSheet>");
        String chart = "<c:chartSpace xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\">"
                + "<c:date1904 val=\"0\"/><c:chart><c:plotArea><c:lineChart><c:grouping val=\"standard\"/><c:ser>"
                + "<c:idx val=\"0\"/><c:order val=\"0\"/><c:cat>"
                + numCache("Sheet1!$A$2:$A$3", "yyyy\\-mm\\-dd", d1, d2) + "</c:cat><c:val>"
                + numCache("Sheet1!$B$2:$B$3", "General", "31415.0", "27182.0") + "</c:val></c:ser>"
                + "<c:axId val=\"1\"/><c:axId val=\"2\"/></c:lineChart><c:dateAx><c:axId val=\"1\"/><c:scaling>"
                + "<c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/>"
                + "<c:crossAx val=\"2\"/></c:dateAx><c:valAx><c:axId val=\"2\"/><c:scaling><c:orientation "
                + "val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:crossAx val=\"1\"/>"
                + "</c:valAx></c:plotArea></c:chart><c:externalData r:id=\"rId1\"/></c:chartSpace>";
        byte[] deck = deck(FRAME, rel("rId9", "chart", "../charts/chart1.xml"), "", "",
                over("/ppt/charts/chart1.xml", ChartPartsTest.DML + "chart+xml")
                        + "<Default Extension=\"xlsx\" ContentType=\"" + sml + "sheet\"/>",
                Map.of("ppt/charts/chart1.xml", chart.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "ppt/charts/_rels/chart1.xml.rels", rels(rel("rId1", "package",
                                "../embeddings/Microsoft_Excel_Sheet1.xlsx")).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "ppt/embeddings/Microsoft_Excel_Sheet1.xlsx", w.bytes()));
        ChartPartsTest.Run r = ChartPartsTest.run(deck, "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        return r;
    }

    // ---- embedded fonts (P16) and media: D4 -------------------------------------------------------------------------

    static SanitizeException refused(byte[] deck) {
        return Check.fails(SanitizeException.class, () -> ChartPartsTest.run(deck, "pptx"), "refused");
    }

    static final String FONT_LIST = "<p:embeddedFontLst><p:embeddedFont><p:font typeface=\"Brackmoor Sans\" "
            + "pitchFamily=\"34\" charset=\"0\"/><p:regular r:id=\"rId7\"/></p:embeddedFont></p:embeddedFontLst>";

    @Test
    public void anEmbeddedFontIsRefused() throws Exception {
        byte[] font = "\0\1\0\0Brackmoor Sans Regular Copyright Vellowind Foundry".getBytes(
                java.nio.charset.StandardCharsets.ISO_8859_1);
        SanitizeException x = refused(deck("", "", FONT_LIST, rel("rId7", "font", "fonts/font1.fntdata"),
                "<Default Extension=\"fntdata\" ContentType=\"application/x-fontdata\"/>",
                Map.of("ppt/fonts/font1.fntdata", font)));
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 (D4)");
        Check.eq(LogCode.EMBEDDED_FONT, x.reason(), "E0614");
        // the font relationship alone marks a font, whatever the content type says
        x = refused(deck("", "", FONT_LIST, rel("rId7", "font", "fonts/font1.bin"),
                "<Default Extension=\"bin\" ContentType=\"application/vnd.openxmlformats-officedocument.oleObject\"/>",
                Map.of("ppt/fonts/font1.bin", font)));
        Check.eq(LogCode.EMBEDDED_FONT, x.reason(), "a font by its relationship");
    }

    @Test
    public void anEmbeddedFontEntryWithoutItsFontIsText() throws Exception {
        String list = FONT_LIST.replace("<p:regular r:id=\"rId7\"/>", "");
        ChartPartsTest.Run r = ChartPartsTest.run(deck("", "", list, "", "", Map.of()), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String pres = r.part("ppt/presentation.xml");
        String face = one(pres, "<p:font typeface=\"([^\"]*)\"");
        Check.isFalse(face.toLowerCase(java.util.Locale.ROOT).contains("brackmoor"), "the font's name is scrambled: "
                + face);
        Check.eq(14, face.length(), "as text, in its shape");
        Check.isTrue(pres.contains("pitchFamily=\"34\" charset=\"0\""), "its structure kept");
    }

    static final String VIDEO_PIC = "<p:pic><p:nvPicPr><p:cNvPr id=\"6\" name=\"Clip\"/><p:cNvPicPr/><p:nvPr>"
            + "<a:videoFile r:link=\"rId3\"/></p:nvPr></p:nvPicPr><p:blipFill><a:blip/></p:blipFill><p:spPr/></p:pic>";

    @Test
    public void embeddedAudioAndVideoAreRefused() throws Exception {
        byte[] media = "\0\0\0\u0018ftypmp42 Tarnwold interview".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        String[][] cases = {
                // content type, relationship type, member
                {"video/mp4", "video", "ppt/media/media1.mp4"},
                {"audio/mpeg", "audio", "ppt/media/media1.mp3"},
                {"audio/wav", "http://schemas.microsoft.com/office/2007/relationships/media", "ppt/media/media1.wav"},
                // the relationship alone marks media, whatever the content type says
                {"application/vnd.openxmlformats-officedocument.oleObject", "video", "ppt/media/media1.bin"},
        };
        for (String[] c : cases) {
            String ext = c[2].substring(c[2].lastIndexOf('.') + 1);
            SanitizeException x = refused(deck(VIDEO_PIC, rel("rId3", c[1], "../" + c[2].substring(4)), "", "",
                    "<Default Extension=\"" + ext + "\" ContentType=\"" + c[0] + "\"/>", Map.of(c[2], media)));
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 (D4): " + c[0]);
            Check.eq(LogCode.EMBEDDED_MEDIA, x.reason(), "E0615: " + c[0]);
            Check.eq(615, LogCode.EMBEDDED_MEDIA.number(), "E0615");
        }
        // a media part no relationship names is refused by its content type
        SanitizeException x = refused(deck("", "", "", "", "<Default Extension=\"wmv\" ContentType=\"video/x-ms-wmv\"/>",
                Map.of("ppt/media/media2.wmv", media)));
        Check.eq(LogCode.EMBEDDED_MEDIA, x.reason(), "by content type");
    }

    @Test
    public void linkedVideoIsNotRefused() throws Exception {
        ChartPartsTest.Run r = ChartPartsTest.run(deck(VIDEO_PIC, "<Relationship Id=\"rId3\" Type=\""
                + "http://schemas.openxmlformats.org/officeDocument/2006/relationships/video\" "
                + "Target=\"file:///C:/Users/Tarnwold/clip.mp4\" TargetMode=\"External\"/>", "", "", "", Map.of()), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.isTrue(r.part("ppt/slides/_rels/slide1.xml.rels").contains("Target=\"https://example.invalid/"),
                "the link goes to the placeholder host");
    }

    @Test
    public void theStandardRegistryRefusesMedia() throws Exception {
        PartRegistry reg = PartRegistry.standard();
        PartName n = PartName.ofMember("ppt/media/media1.mp4", 0);
        for (String t : List.of("video/mp4", "video/x-ms-wmv", "audio/mpeg", "audio/x-wav", "audio/mp4")) {
            Check.isTrue(reg.handlerFor(t, List.of(), n) instanceof EmbeddedMedia, "claimed: " + t);
        }
        Check.isTrue(reg.handlerFor("image/png", List.of(), n) instanceof ImagePart, "an image is not media");
    }
}

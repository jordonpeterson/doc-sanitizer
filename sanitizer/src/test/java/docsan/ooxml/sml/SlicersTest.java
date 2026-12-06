package docsan.ooxml.sml;

import docsan.core.Options;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Slicers and timelines (work item M4-5; PLAN.md 4 xlsx X27, which has no fixture): a hand-made workbook with a pivot
 * cache and a pivot table, a slicer cache filtering the pivot table on a text field, two slicers on it (one in a
 * predefined style, one in a style of the workbook's own), a timeline cache and a timeline on a date field, the
 * drawing's slicer and timeline frames, the workbook's, worksheet's, styles part's and pivot cache's references to
 * them, and the defined names Excel gives each cache, goes through the standard registry in strict mode: every planted
 * word is gone, pass 3 passes, the markup is unchanged, and every name still names what it named (slicers and their
 * frames, caches and their defined names, the pivot table, the source fields, the styles). Every word is invented.
 */
public class SlicersTest {
    static final String X = SmlPartsTest.X;
    static final String R = SheetFeaturesTest.R;
    static final String SML = SmlPartsTest.SML;
    static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";
    static final String X15 = "http://schemas.microsoft.com/office/spreadsheetml/2010/11/main";
    static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    static final String XDR = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";
    static final String SLE = "http://schemas.microsoft.com/office/drawing/2010/slicer";
    static final String TSLE = "http://schemas.microsoft.com/office/drawing/2012/timeslicer";
    static final String MS07 = "http://schemas.microsoft.com/office/2007/relationships/";
    static final String MS11 = "http://schemas.microsoft.com/office/2011/relationships/";

    static final List<String> WORDS = List.of("wrenmoor", "grangefield", "thornbury", "ellingworth", "quarrington",
            "hollowbeck", "plantdate", "sallowfen", "brockwell", "tansley");

    static String rel(String id, String type, String target) {
        return SmlPartsTest.rel(id, type, target);
    }

    static String full(String id, String type, String target) {
        return SheetFeaturesTest.full(id, type, target, false);
    }

    static String over(String part, String type) {
        return SmlPartsTest.over(part, type);
    }

    static String anchor(String inner) {
        return "<xdr:twoCellAnchor editAs=\"oneCell\"><xdr:from><xdr:col>8</xdr:col><xdr:colOff>0</xdr:colOff>"
                + "<xdr:row>1</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>11</xdr:col>"
                + "<xdr:colOff>0</xdr:colOff><xdr:row>14</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>" + inner
                + "<xdr:clientData/></xdr:twoCellAnchor>";
    }

    static String frame(String id, String shape, String uri, String inner) {
        return "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"" + id + "\" name=\"" + shape
                + "\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/>"
                + "<a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm><a:graphic><a:graphicData uri=\"" + uri + "\">" + inner
                + "</a:graphicData></a:graphic></xdr:graphicFrame>";
    }

    static String fallback(String text) {
        return "<mc:Fallback>" + anchor("<xdr:sp macro=\"\" textlink=\"\"><xdr:nvSpPr><xdr:cNvPr id=\"0\" "
                + "name=\"\"/><xdr:cNvSpPr><a:spLocks noTextEdit=\"1\"/></xdr:cNvSpPr></xdr:nvSpPr><xdr:spPr/>"
                + "<xdr:txBody><a:bodyPr/><a:p><a:r><a:t>" + text + "</a:t></a:r></a:p></xdr:txBody></xdr:sp>")
                + "</mc:Fallback>";
    }

    static byte[] workbook() {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + SmlPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/styles.xml", SML + "styles+xml")
                + over("/xl/pivotCache/pivotCacheDefinition1.xml", SML + "pivotCacheDefinition+xml")
                + over("/xl/pivotTables/pivotTable1.xml", SML + "pivotTable+xml")
                + over("/xl/slicerCaches/slicerCache1.xml", "application/vnd.ms-excel.slicerCache+xml")
                + over("/xl/slicers/slicer1.xml", "application/vnd.ms-excel.slicer+xml")
                + over("/xl/timelineCaches/timelineCache1.xml", "application/vnd.ms-excel.timelineCache+xml")
                + over("/xl/timelines/timeline1.xml", "application/vnd.ms-excel.timeline+xml")
                + over("/xl/drawings/drawing1.xml", "application/vnd.openxmlformats-officedocument.drawing+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\" xmlns:mc=\"" + MC + "\" "
                + "xmlns:x15=\"" + X15 + "\" mc:Ignorable=\"x15\"><sheets>"
                + "<sheet name=\"Wrenmoor Sales\" sheetId=\"1\" r:id=\"rId1\"/></sheets><definedNames>"
                + "<definedName name=\"NativeTimeline_Plantdate\">#N/A</definedName>"
                + "<definedName name=\"Slicer_Grangefield\">#N/A</definedName></definedNames>"
                + "<pivotCaches><pivotCache cacheId=\"1\" r:id=\"rId4\"/></pivotCaches><extLst>"
                + "<ext uri=\"{BBE1A952-AA13-448e-AADC-164F8A28A991}\" xmlns:x14=\"" + X14 + "\"><x14:slicerCaches>"
                + "<x14:slicerCache r:id=\"rId5\"/></x14:slicerCaches></ext>"
                + "<ext uri=\"{D0CA8CA8-9F24-4464-BF8E-62219DCF47F9}\"><x15:timelineCacheRefs>"
                + "<x15:timelineCacheRef r:id=\"rId6\"/></x15:timelineCacheRefs></ext></extLst></workbook>");
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "worksheet", "worksheets/sheet1.xml") + rel("rId2", "sharedStrings", "sharedStrings.xml")
                + rel("rId3", "styles", "styles.xml")
                + rel("rId4", "pivotCacheDefinition", "pivotCache/pivotCacheDefinition1.xml")
                + full("rId5", MS07 + "slicerCache", "slicerCaches/slicerCache1.xml")
                + full("rId6", MS11 + "timelineCache", "timelineCaches/timelineCache1.xml") + "</Relationships>");
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\" xmlns:mc=\"" + MC
                + "\" xmlns:x14=\"" + X14 + "\" mc:Ignorable=\"x14\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\" t=\"s\"><v>2</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>3</v></c><c r=\"B2\" s=\"1\"><v>44197</v></c>"
                + "<c r=\"C2\"><v>10</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>4</v></c><c r=\"B3\" s=\"1\"><v>44228</v></c>"
                + "<c r=\"C3\"><v>20</v></c></row></sheetData><drawing r:id=\"rId1\"/><extLst>"
                + "<ext uri=\"{A8765BA9-456A-4dab-B4F3-ACF838C121DE}\"><x14:slicerList><x14:slicer r:id=\"rId3\"/>"
                + "</x14:slicerList></ext><ext uri=\"{7E03D99C-DC04-49d9-9315-930204A7B6E9}\" xmlns:x15=\"" + X15
                + "\"><x15:timelineRefs><x15:timelineRef r:id=\"rId4\"/></x15:timelineRefs></ext></extLst>"
                + "</worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "drawing", "../drawings/drawing1.xml")
                + rel("rId2", "pivotTable", "../pivotTables/pivotTable1.xml")
                + full("rId3", MS07 + "slicer", "../slicers/slicer1.xml")
                + full("rId4", MS11 + "timeline", "../timelines/timeline1.xml") + "</Relationships>");
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + X + "\" count=\"5\" uniqueCount=\"5\">"
                + "<si><t>Grangefield</t></si><si><t>Plantdate</t></si><si><t>Yield</t></si>"
                + "<si><t>Thornbury</t></si><si><t>Ellingworth</t></si></sst>");
        z.add("xl/styles.xml", "<styleSheet xmlns=\"" + X + "\" xmlns:mc=\"" + MC + "\" xmlns:x14=\"" + X14
                + "\" xmlns:x15=\"" + X15 + "\" mc:Ignorable=\"x14 x15\"><fonts count=\"1\"><font><sz val=\"11\"/>"
                + "</font></fonts><fills count=\"1\"><fill><patternFill patternType=\"none\"/></fill></fills>"
                + "<borders count=\"1\"><border/></borders><cellXfs count=\"2\"><xf numFmtId=\"0\"/>"
                + "<xf numFmtId=\"14\" applyNumberFormat=\"1\"/></cellXfs><dxfs count=\"1\"><dxf><font><b/></font>"
                + "</dxf></dxfs><tableStyles count=\"1\" defaultTableStyle=\"TableStyleMedium2\" "
                + "defaultPivotStyle=\"PivotStyleLight16\"><tableStyle name=\"Hollowbeck Slicer Style\" pivot=\"0\" "
                + "table=\"0\" count=\"0\"/></tableStyles><extLst><ext uri=\"{EB79DEF2-80B8-43e5-95BD-54CBDDF9020C}\">"
                + "<x14:slicerStyles defaultSlicerStyle=\"SlicerStyleLight1\"><x14:slicerStyle "
                + "name=\"Hollowbeck Slicer Style\"><x14:slicerStyleElements><x14:slicerStyleElement "
                + "type=\"selectedItemWithData\" dxfId=\"0\"/></x14:slicerStyleElements></x14:slicerStyle>"
                + "</x14:slicerStyles></ext><ext uri=\"{9260A510-F301-46a8-8635-F512D64BE5F5}\">"
                + "<x15:timelineStyles defaultTimelineStyle=\"TimeSlicerStyleLight1\"/></ext></extLst>"
                + "</styleSheet>");
        z.add("xl/pivotCache/pivotCacheDefinition1.xml", "<pivotCacheDefinition xmlns=\"" + X + "\" xmlns:r=\""
                + R + "\" refreshOnLoad=\"1\" recordCount=\"2\"><cacheSource type=\"worksheet\">"
                + "<worksheetSource ref=\"A1:C3\" sheet=\"Wrenmoor Sales\"/></cacheSource><cacheFields count=\"3\">"
                + "<cacheField name=\"Grangefield\" numFmtId=\"0\"><sharedItems count=\"2\"><s v=\"Thornbury\"/>"
                + "<s v=\"Ellingworth\"/></sharedItems></cacheField><cacheField name=\"Plantdate\" numFmtId=\"14\">"
                + "<sharedItems containsSemiMixedTypes=\"0\" containsNonDate=\"0\" containsDate=\"1\" "
                + "containsString=\"0\" minDate=\"2021-01-01T00:00:00\" maxDate=\"2021-02-01T00:00:00\"/>"
                + "</cacheField><cacheField name=\"Yield\" numFmtId=\"0\"><sharedItems containsSemiMixedTypes=\"0\" "
                + "containsString=\"0\" containsNumber=\"1\" containsInteger=\"1\" minValue=\"10\" maxValue=\"20\"/>"
                + "</cacheField></cacheFields><extLst><ext uri=\"{725AE2AE-9491-48be-B2B4-4EB974FC3084}\" "
                + "xmlns:x14=\"" + X14 + "\"><x14:pivotCacheDefinition pivotCacheId=\"1\"/></ext></extLst>"
                + "</pivotCacheDefinition>");
        z.add("xl/pivotTables/pivotTable1.xml", "<pivotTableDefinition xmlns=\"" + X + "\" name=\"Quarrington Pivot\""
                + " cacheId=\"1\" dataCaption=\"Values\"><location ref=\"E1:F3\" firstHeaderRow=\"1\" "
                + "firstDataRow=\"1\" firstDataCol=\"1\"/><pivotFields count=\"3\"><pivotField axis=\"axisRow\" "
                + "showAll=\"0\"><items count=\"3\"><item x=\"0\"/><item x=\"1\"/><item t=\"default\"/></items>"
                + "</pivotField><pivotField numFmtId=\"14\" showAll=\"0\"/><pivotField dataField=\"1\" showAll=\"0\"/>"
                + "</pivotFields><rowFields count=\"1\"><field x=\"0\"/></rowFields><dataFields count=\"1\">"
                + "<dataField name=\"Total Sallowfen\" fld=\"2\" baseField=\"0\" baseItem=\"0\"/></dataFields>"
                + "</pivotTableDefinition>");
        z.add("xl/pivotTables/_rels/pivotTable1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "pivotCacheDefinition", "../pivotCache/pivotCacheDefinition1.xml") + "</Relationships>");
        z.add("xl/slicerCaches/slicerCache1.xml", "<slicerCacheDefinition xmlns=\"" + X14 + "\" xmlns:mc=\"" + MC
                + "\" xmlns:x=\"" + X + "\" mc:Ignorable=\"x\" name=\"Slicer_Grangefield\" sourceName=\"Grangefield\">"
                + "<pivotTables><pivotTable tabId=\"1\" name=\"Quarrington Pivot\"/></pivotTables><data>"
                + "<tabular pivotCacheId=\"1\"><items count=\"2\"><i x=\"0\" s=\"1\"/><i x=\"1\" s=\"1\"/></items>"
                + "</tabular></data></slicerCacheDefinition>");
        z.add("xl/slicers/slicer1.xml", "<slicers xmlns=\"" + X14 + "\" xmlns:mc=\"" + MC + "\" xmlns:x=\"" + X
                + "\" mc:Ignorable=\"x\"><slicer name=\"Grangefield\" cache=\"Slicer_Grangefield\" "
                + "caption=\"Grangefield Region\" rowHeight=\"241300\" style=\"SlicerStyleLight2\"/>"
                + "<slicer name=\"Grangefield 1\" cache=\"Slicer_Grangefield\" caption=\"Tansley Picks\" "
                + "columnCount=\"2\" rowHeight=\"241300\" style=\"Hollowbeck Slicer Style\"/></slicers>");
        z.add("xl/timelineCaches/timelineCache1.xml", "<timelineCacheDefinition xmlns=\"" + X15 + "\" "
                + "name=\"NativeTimeline_Plantdate\" sourceName=\"Plantdate\"><pivotTables>"
                + "<pivotTable tabId=\"1\" name=\"Quarrington Pivot\"/></pivotTables><state minimalRefreshVersion=\"6\" "
                + "lastRefreshVersion=\"6\" pivotCacheId=\"1\" filterType=\"dateBetween\">"
                + "<selection startDate=\"2021-01-01T00:00:00\" endDate=\"2021-01-31T00:00:00\"/>"
                + "<bounds startDate=\"2021-01-01T00:00:00\" endDate=\"2022-01-01T00:00:00\"/></state>"
                + "</timelineCacheDefinition>");
        z.add("xl/timelines/timeline1.xml", "<timelines xmlns=\"" + X15 + "\"><timeline name=\"Plantdate\" "
                + "cache=\"NativeTimeline_Plantdate\" caption=\"Plantdate Window\" level=\"2\" selectionLevel=\"2\" "
                + "scrollPosition=\"2021-01-01T00:00:00\" style=\"TimeSlicerStyleLight1\"/></timelines>");
        z.add("xl/drawings/drawing1.xml", "<xdr:wsDr xmlns:xdr=\"" + XDR + "\" xmlns:a=\"" + A + "\">"
                + "<mc:AlternateContent xmlns:mc=\"" + MC + "\"><mc:Choice xmlns:a14=\"http://schemas.microsoft.com/"
                + "office/drawing/2010/main\" Requires=\"a14\">" + anchor(frame("2", "Grangefield", SLE,
                "<sle:slicer xmlns:sle=\"" + SLE + "\" name=\"Grangefield\"/>")) + "</mc:Choice>"
                + fallback("Brockwell slicer note") + "</mc:AlternateContent>"
                + "<mc:AlternateContent xmlns:mc=\"" + MC + "\"><mc:Choice xmlns:tsle=\"" + TSLE + "\" "
                + "Requires=\"tsle\">" + anchor(frame("3", "Plantdate", TSLE, "<tsle:timeslicer xmlns:tsle=\"" + TSLE
                + "\" name=\"Plantdate\"/>")) + "</mc:Choice>" + fallback("Brockwell timeline note")
                + "</mc:AlternateContent></xdr:wsDr>");
        return z.bytes();
    }

    static SmlPartsTest.Run strict() throws Exception {
        return SmlPartsTest.run(workbook(), Options.Strictness.STRICT);
    }

    static String one(String xml, String element, String attr) {
        return SheetFeaturesTest.one(xml, element, attr);
    }

    static List<String> attrs(String xml, String element, String attr) {
        return SmlPartsTest.attrs(xml, element, attr);
    }

    @Test
    public void everyPlantedWordIsGoneAndTheMarkupStays() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Map<String, String> in = SmlPartsTest.members(workbook());
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = (e.getKey() + e.getValue()).toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            if (e.getKey().startsWith("xl/") && !e.getKey().endsWith(".rels")) {
                Check.eq(SmlPartsTest.skeleton(in.get(e.getKey())), SmlPartsTest.skeleton(e.getValue()),
                        "markup of " + e.getKey());
            }
        }
    }

    @Test
    public void namesStillNameWhatTheyNamed() throws Exception {
        SmlPartsTest.Run r = strict();
        String book = r.part("xl/workbook.xml");
        String slicers = r.part("xl/slicers/slicer1.xml");
        String cache = r.part("xl/slicerCaches/slicerCache1.xml");
        String timeline = r.part("xl/timelines/timeline1.xml");
        String tcache = r.part("xl/timelineCaches/timelineCache1.xml");
        String drawing = r.part("xl/drawings/drawing1.xml");
        String pivot = r.part("xl/pivotTables/pivotTable1.xml");
        String def = r.part("xl/pivotCache/pivotCacheDefinition1.xml");
        List<String> names = attrs(book, "definedName", "name");
        // slicers and timelines are named alike in their parts and in the drawing's frames
        Check.eq(attrs(slicers, "slicer", "name").get(0), one(drawing, "sle:slicer", "name"), "slicer frame");
        Check.eq(one(timeline, "timeline", "name"), one(drawing, "tsle:timeslicer", "name"), "timeline frame");
        Check.isFalse(one(drawing, "sle:slicer", "name").equals("Grangefield"), "slicer name scrambled");
        // caches are named as their defined names, and their slicers name them so
        Check.eq(names.get(1), one(cache, "slicerCacheDefinition", "name"), "slicer cache and its defined name");
        Check.eq(List.of(names.get(1), names.get(1)), attrs(slicers, "slicer", "cache"), "slicers name their cache");
        Check.eq(names.get(0), one(tcache, "timelineCacheDefinition", "name"), "timeline cache and its name");
        Check.eq(names.get(0), one(timeline, "timeline", "cache"), "the timeline names its cache");
        Check.isFalse(names.contains("Slicer_Grangefield"), "defined name scrambled: " + names);
        // the pivot table and the source fields
        String table = one(pivot, "pivotTableDefinition", "name");
        Check.eq(table, one(cache, "pivotTable", "name"), "slicer cache's pivot table");
        Check.eq(table, one(tcache, "pivotTable", "name"), "timeline cache's pivot table");
        List<String> fields = attrs(def, "cacheField", "name");
        Check.eq(fields.get(0), one(cache, "slicerCacheDefinition", "sourceName"), "slicer source field");
        Check.eq(fields.get(1), one(tcache, "timelineCacheDefinition", "sourceName"), "timeline source field");
        // items are indexes into the cache's shared items; sheet ids and cache ids kept
        Check.eq(List.of("0", "1"), attrs(cache, "i", "x"), "items kept");
        Check.eq("1", one(cache, "pivotTable", "tabId"), "tabId kept");
        Check.eq("1", one(def, "x14:pivotCacheDefinition", "pivotCacheId"), "pivot cache id kept");
        // styles: predefined ones kept, the workbook's own scrambled alike wherever it is named
        Check.eq(List.of("SlicerStyleLight2"), attrs(slicers, "slicer", "style").subList(0, 1), "predefined kept");
        String custom = attrs(slicers, "slicer", "style").get(1);
        String styles = r.part("xl/styles.xml");
        Check.isFalse(custom.equals("Hollowbeck Slicer Style"), "custom style scrambled");
        Check.eq(custom, one(styles, "tableStyle", "name"), "custom style as its table style");
        Check.eq(custom, one(styles, "x14:slicerStyle", "name"), "custom style as its slicer style");
        Check.eq("SlicerStyleLight1", one(styles, "x14:slicerStyles", "defaultSlicerStyle"), "default kept");
        Check.eq("TimeSlicerStyleLight1", one(timeline, "timeline", "style"), "timeline style kept");
        // the timeline's dates are shifted, as dates
        String start = one(tcache, "selection", "startDate");
        Check.isTrue(start.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}")
                && !start.equals("2021-01-01T00:00:00"), "selection shifted: " + start);
        Check.eq("dateBetween", one(tcache, "state", "filterType"), "filter type kept");
        // review M4-5-a 3: midnight dates move by whole days, as the date cells and cached date items do
        java.time.LocalDate first = java.time.LocalDate.of(1899, 12, 30).plusDays(
                Long.parseLong(SmlPartsTest.cell(r.part("xl/worksheets/sheet1.xml"), "B2")));
        Check.eq(first + "T00:00:00", start, "selection starts on the first date cell's day");
        Check.eq(first + "T00:00:00", one(tcache, "bounds", "startDate"), "bounds start on it too");
        Check.eq(first + "T00:00:00", one(timeline, "timeline", "scrollPosition"), "scroll position likewise");
        Check.eq(first.toString(), one(def, "sharedItems", "minDate").substring(0, 10), "the cache's first date");
        // review M4-5-a 4: the extension URIs that wire slicers and timelines in are kept
        for (String[] e : new String[][] {{book, "{BBE1A952-AA13-448e-AADC-164F8A28A991}"},
                {book, "{D0CA8CA8-9F24-4464-BF8E-62219DCF47F9}"},
                {r.part("xl/worksheets/sheet1.xml"), "{A8765BA9-456A-4dab-B4F3-ACF838C121DE}"},
                {r.part("xl/worksheets/sheet1.xml"), "{7E03D99C-DC04-49d9-9315-930204A7B6E9}"},
                {styles, "{EB79DEF2-80B8-43e5-95BD-54CBDDF9020C}"}, {styles, "{9260A510-F301-46a8-8635-F512D64BE5F5}"},
                {def, "{725AE2AE-9491-48be-B2B4-4EB974FC3084}"}}) {
            Check.isTrue(e[0].contains("uri=\"" + e[1] + "\""), "extension URI kept: " + e[1]);
        }
        // the references still resolve
        Check.isTrue(r.part("xl/_rels/workbook.xml.rels").contains("slicerCaches/slicerCache1.xml")
                && r.part("xl/worksheets/_rels/sheet1.xml.rels").contains("timelines/timeline1.xml"), "relationships");
        Check.eq("rId5", one(book, "x14:slicerCache", "r:id"), "the workbook's slicer cache reference");
    }
}

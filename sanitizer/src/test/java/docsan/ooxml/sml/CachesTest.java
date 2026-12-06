package docsan.ooxml.sml;

import docsan.core.Options;
import docsan.leak.KeptTokens;
import docsan.report.PartRecord;
import docsan.scramble.RunKey;
import docsan.scramble.AvoidSet;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;
import docsan.url.FilePaths;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Caches, externals and removals (M4-4; PLAN.md 3e "Caches", 4 "xlsx" X17, X19, X20, X22, X24): a hand-made
 * macro-enabled workbook with two pivot caches (one read from a sheet range, one from a defined name), their records,
 * a pivot table, an external link with cached cells, data connections (database, text file, web), a query table, a
 * form control on a VML shape, printer settings, a VBA project and a custom XML part goes through the standard
 * registry in strict mode: every planted word is gone, pass 3 passes, the markup is unchanged, and every copy of a
 * value still equals its source (cache items and header and data cells, numbers and dates in records and cells,
 * source sheets and names, external sheet names in the link and in formulas, the query table and its defined name,
 * the control and its VML shape). Every word is invented.
 */
public class CachesTest {
    static final String X = SmlPartsTest.X;
    static final String R = SheetFeaturesTest.R;
    static final String SML = SmlPartsTest.SML;
    static final String MS = "http://schemas.microsoft.com/office/2006/relationships/";

    /** Every invented word planted in the workbook. */
    static final List<String> WORDS = List.of("brackenfold", "quillon", "marrowby", "tarnwick", "sumwell",
            "ashgrove", "birchmont", "lowmarsh", "ostrava", "penhallow", "kettlewick", "fileserver", "orla",
            "finance", "wexborough", "fernwhistle", "brindlemoor", "quillfen", "highmarsh", "ravelstone", "ashcombe",
            "tobin", "intranet", "quernstone", "pellingham", "harrowmere", "harrowgate", "kvrrstead", "exports",
            "4321987");

    static String full(String id, String type, String target, boolean external) {
        return SheetFeaturesTest.full(id, type, target, external);
    }

    static String rel(String id, String type, String target) {
        return SmlPartsTest.rel(id, type, target);
    }

    static String over(String part, String type) {
        return SmlPartsTest.over(part, type);
    }

    /** The device name a printer driver writes first in its settings, as UTF-16LE, then zeros. */
    static byte[] printerSettings() {
        byte[] b = new byte[220];
        byte[] name = "Ravelstone Laser".getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(name, 0, b, 0, name.length);
        b[64] = 4;
        b[66] = (byte) 0xDC;
        return b;
    }

    static byte[] workbook() {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + SmlPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"vml\" ContentType=\"application/vnd.openxmlformats-officedocument.vmlDrawing\"/>"
                + over("/xl/workbook.xml", "application/vnd.ms-excel.sheet.macroEnabled.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/worksheets/sheet2.xml", SML + "worksheet+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/styles.xml", SML + "styles+xml")
                + over("/xl/pivotCache/pivotCacheDefinition1.xml", SML + "pivotCacheDefinition+xml")
                + over("/xl/pivotCache/pivotCacheRecords1.xml", SML + "pivotCacheRecords+xml")
                + over("/xl/pivotCache/pivotCacheDefinition2.xml", SML + "pivotCacheDefinition+xml")
                + over("/xl/pivotTables/pivotTable1.xml", SML + "pivotTable+xml")
                + over("/xl/externalLinks/externalLink1.xml", SML + "externalLink+xml")
                + over("/xl/externalLinks/externalLink2.xml", SML + "externalLink+xml")
                + over("/xl/connections.xml", SML + "connections+xml")
                + over("/xl/queryTables/queryTable1.xml", SML + "queryTable+xml")
                + over("/xl/printerSettings/printerSettings1.bin", SML + "printerSettings")
                + over("/xl/vbaProject.bin", "application/vnd.ms-office.vbaProject")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\">"
                + "<workbookPr dateCompatibility=\"1\"/><sheets>"
                + "<sheet name=\"Brackenfold Data\" sheetId=\"1\" r:id=\"rId1\"/>"
                + "<sheet name=\"Pellingham\" sheetId=\"2\" r:id=\"rId2\"/></sheets>"
                + "<externalReferences><externalReference r:id=\"rId7\"/>"
                + "<externalReference r:id=\"rId11\"/></externalReferences><definedNames>"
                + "<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"0\" hidden=\"1\">"
                + "'Brackenfold Data'!$A$1:$D$3</definedName>"
                + "<definedName name=\"Brindlemoor_Query\" localSheetId=\"0\">'Brackenfold Data'!$F$1:$G$2"
                + "</definedName><definedName name=\"Quillon_Range\">'Brackenfold Data'!$A$1:$D$3</definedName>"
                + "</definedNames><pivotCaches><pivotCache cacheId=\"1\" r:id=\"rId5\"/>"
                + "<pivotCache cacheId=\"2\" r:id=\"rId6\"/></pivotCaches></workbook>");
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "worksheet", "worksheets/sheet1.xml") + rel("rId2", "worksheet", "worksheets/sheet2.xml")
                + rel("rId3", "sharedStrings", "sharedStrings.xml") + rel("rId4", "styles", "styles.xml")
                + rel("rId5", "pivotCacheDefinition", "pivotCache/pivotCacheDefinition1.xml")
                + rel("rId6", "pivotCacheDefinition", "pivotCache/pivotCacheDefinition2.xml")
                + rel("rId7", "externalLink", "externalLinks/externalLink1.xml")
                + rel("rId8", "connections", "connections.xml")
                + full("rId9", MS + "vbaProject", "vbaProject.bin", false)
                + rel("rId10", "customXml", "../customXml/item1.xml")
                + rel("rId11", "externalLink", "externalLinks/externalLink2.xml") + "</Relationships>");
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\" t=\"s\"><v>2</v></c><c r=\"D1\" t=\"s\"><v>3</v></c>"
                + "<c r=\"F1\" t=\"s\"><v>8</v></c><c r=\"G1\" t=\"s\"><v>9</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>4</v></c><c r=\"B2\"><v>1250</v></c>"
                + "<c r=\"C2\" s=\"1\"><v>45000</v></c><c r=\"D2\" t=\"e\"><v>#N/A</v></c>"
                + "<c r=\"E2\" t=\"str\"><f>[1]Ostrava!A1</f><v>Lowmarsh Ledger</v></c>"
                + "<c r=\"F2\"><v>17</v></c><c r=\"G2\"><v>4321987</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>5</v></c><c r=\"B3\"><v>75</v></c>"
                + "<c r=\"C3\" s=\"1\"><v>45031</v></c><c r=\"D3\" t=\"s\"><v>6</v></c>"
                + "<c r=\"E3\"><f>[1]!Penhallow*2</f><v>8643974</v></c></row>"
                + "<row r=\"4\"><c r=\"E4\"><f>[1]'Ostrava'!B1</f><v>4321987</v></c></row></sheetData>"
                + "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
                + "<pageSetup paperSize=\"9\" orientation=\"portrait\" r:id=\"rId1\"/>"
                + "<legacyDrawing r:id=\"rId2\"/>"
                + "<controls><control shapeId=\"1025\" r:id=\"rId9\" name=\"Quillfen Box\"/>"
                + "<control shapeId=\"3073\" r:id=\"rId9\" name=\"Quillfen Two\"/></controls>"
                + "</worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "printerSettings", "../printerSettings/printerSettings1.bin")
                + rel("rId2", "vmlDrawing", "../drawings/vmlDrawing1.vml")
                + rel("rId3", "queryTable", "../queryTables/queryTable1.xml") + "</Relationships>");
        z.add("xl/drawings/vmlDrawing1.vml", "<xml xmlns:v=\"urn:schemas-microsoft-com:vml\" "
                + "xmlns:o=\"urn:schemas-microsoft-com:office:office\" xmlns:x=\"urn:schemas-microsoft-com:office:excel\">"
                + "<o:shapelayout v:ext=\"edit\"><o:idmap v:ext=\"edit\" data=\"1\"/></o:shapelayout>"
                + "<v:shapetype id=\"_x0000_t201\" coordsize=\"21600,21600\" o:spt=\"201\" path=\"m,l,21600r21600,l21600,xe\">"
                + "<v:stroke joinstyle=\"miter\"/><v:path shadowok=\"f\" o:extrusionok=\"f\" strokeok=\"f\" fillok=\"f\" "
                + "o:connecttype=\"rect\"/></v:shapetype>"
                + "<v:shape id=\"_x0000_s1025\" type=\"#_x0000_t201\" style=\"position:absolute;margin-left:60pt;"
                + "margin-top:2pt;width:108pt;height:20pt;z-index:1\" stroked=\"f\" filled=\"f\" o:insetmode=\"auto\">"
                + "<v:textbox style=\"mso-direction-alt:auto\"><div style=\"text-align:left\">Quillfen Box</div>"
                + "</v:textbox><x:ClientData ObjectType=\"Checkbox\"><x:Anchor>5, 0, 1, 0, 7, 0, 2, 0</x:Anchor>"
                + "<x:AutoFill>False</x:AutoFill><x:AutoLine>False</x:AutoLine><x:TextVAlign>Center</x:TextVAlign>"
                + "<x:FmlaLink>$H$1</x:FmlaLink><x:NoThreeD/></x:ClientData></v:shape>"
                + "<v:shape id=\"_x0000_s1026\" o:spid=\"_x0000_s1026\" type=\"#_x0000_t201\" "
                + "style=\"position:absolute;width:10pt;height:10pt;mso-next-textbox:#_x0000_s1025\"/>"
                + "<v:rect id=\"Quillfen_widget\" style=\"position:absolute;width:10pt;height:10pt\"/>"
                + "<v:shape id=\"_x0000_s3073\" o:spid=\"_x0000_s3073\" type=\"#_x0000_t201\"/>"
                + "<v:shape id=\"_x0000_s4111111111\" type=\"#_x0000_t201\"/></xml>");
        z.add("xl/worksheets/sheet2.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetData>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>0</v></c><c r=\"B3\" t=\"s\"><v>7</v></c></row>"
                + "<row r=\"4\"><c r=\"A4\" t=\"s\"><v>10</v></c><c r=\"B4\"><v>1250</v></c></row>"
                + "<row r=\"5\"><c r=\"A5\" t=\"s\"><v>5</v></c><c r=\"B5\"><v>75</v></c></row>"
                + "<row r=\"6\"><c r=\"A6\" t=\"s\"><v>11</v></c><c r=\"B6\"><v>1325</v></c></row></sheetData>"
                + "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
                + "</worksheet>");
        z.add("xl/worksheets/_rels/sheet2.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "pivotTable", "../pivotTables/pivotTable1.xml") + "</Relationships>");
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + X + "\" count=\"14\" uniqueCount=\"12\">"
                + "<si><t>Quillon Region</t></si><si><t>Marrowby</t></si><si><t>Tarnwick Date</t></si>"
                + "<si><t>Sumwell</t></si><si><t>Ashgrove</t></si><si><t>Birchmont</t></si><si><t>Lowmarsh</t></si>"
                + "<si><t>Sum of Marrowby</t></si><si><t>Wexborough Code</t></si><si><t>Fernwhistle</t></si>"
                + "<si><t>Ashgrove North</t></si><si><t>Pellingham Total</t></si></sst>");
        z.add("xl/styles.xml", "<styleSheet xmlns=\"" + X + "\"><fonts count=\"1\"><font><sz val=\"11\"/>"
                + "<name val=\"Calibri\"/></font></fonts><fills count=\"2\"><fill><patternFill patternType=\"none\"/>"
                + "</fill><fill><patternFill patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border>"
                + "<left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"2\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"14\" "
                + "fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>");
        z.add("xl/pivotCache/pivotCacheDefinition1.xml", "<pivotCacheDefinition xmlns=\"" + X + "\" xmlns:r=\"" + R
                + "\" r:id=\"rId1\" refreshedBy=\"Orla Penhallow\" refreshedDate=\"45412.6034722222\" "
                + "createdVersion=\"6\" refreshedVersion=\"6\" minRefreshableVersion=\"3\" recordCount=\"2\">"
                + "<cacheSource type=\"worksheet\"><worksheetSource ref=\"A1:D3\" sheet=\"Brackenfold Data\"/>"
                + "</cacheSource><cacheFields count=\"5\">"
                + "<cacheField name=\"Quillon Region\" numFmtId=\"0\"><sharedItems count=\"2\"><s v=\"Ashgrove\"/>"
                + "<s v=\"Birchmont\"/></sharedItems></cacheField>"
                + "<cacheField name=\"Marrowby\" numFmtId=\"0\"><sharedItems containsSemiMixedTypes=\"0\" "
                + "containsString=\"0\" containsNumber=\"1\" containsInteger=\"1\" minValue=\"75\" maxValue=\"1250\"/>"
                + "</cacheField><cacheField name=\"Tarnwick Date\" numFmtId=\"14\"><sharedItems "
                + "containsSemiMixedTypes=\"0\" containsNonDate=\"0\" containsDate=\"1\" containsString=\"0\" "
                + "minDate=\"2023-03-15T00:00:00\" maxDate=\"2023-04-15T00:00:00\" minValue=\"45000\" "
                + "maxValue=\"45031\"/></cacheField>"
                + "<cacheField name=\"Sumwell\" numFmtId=\"0\"><sharedItems containsMixedTypes=\"1\" count=\"2\">"
                + "<e v=\"#N/A\"/><s v=\"Lowmarsh\"/></sharedItems></cacheField>"
                + "<cacheField name=\"Harrowgate Calc\" numFmtId=\"0\" formula=\"Marrowby*2\" databaseField=\"0\">"
                + "<sharedItems containsSemiMixedTypes=\"0\" containsString=\"0\" containsNumber=\"1\" "
                + "minValue=\"1111\" maxValue=\"9999\"/></cacheField></cacheFields></pivotCacheDefinition>");
        z.add("xl/pivotCache/_rels/pivotCacheDefinition1.xml.rels", "<Relationships xmlns=\""
                + SmlPartsTest.REL_NS + "\">" + rel("rId1", "pivotCacheRecords", "pivotCacheRecords1.xml")
                + "</Relationships>");
        z.add("xl/pivotCache/pivotCacheRecords1.xml", "<pivotCacheRecords xmlns=\"" + X + "\" xmlns:r=\"" + R
                + "\" count=\"2\"><r><x v=\"0\"/><n v=\"1250\"/><n v=\"45000\"/><x v=\"0\"/></r>"
                + "<r><x v=\"1\"/><n v=\"75\"/><n v=\"45031\"/><x v=\"1\"/></r></pivotCacheRecords>");
        z.add("xl/pivotCache/pivotCacheDefinition2.xml", "<pivotCacheDefinition xmlns=\"" + X + "\" xmlns:r=\"" + R
                + "\" saveData=\"0\" refreshOnLoad=\"1\" createdVersion=\"6\" refreshedVersion=\"6\" "
                + "minRefreshableVersion=\"3\"><cacheSource type=\"worksheet\"><worksheetSource name=\"Quillon_Range\"/>"
                + "</cacheSource><cacheFields count=\"1\"><cacheField name=\"Quillon Region\" numFmtId=\"0\">"
                + "<sharedItems/></cacheField></cacheFields></pivotCacheDefinition>");
        z.add("xl/pivotTables/pivotTable1.xml", "<pivotTableDefinition xmlns=\"" + X + "\" name=\"Harrowmere Pivot\" "
                + "cacheId=\"1\" applyNumberFormats=\"0\" applyBorderFormats=\"0\" applyFontFormats=\"0\" "
                + "applyPatternFormats=\"0\" applyAlignmentFormats=\"0\" applyWidthHeightFormats=\"1\" "
                + "dataCaption=\"Values\" grandTotalCaption=\"Pellingham Total\" updatedVersion=\"6\" "
                + "minRefreshableVersion=\"3\" useAutoFormatting=\"1\" itemPrintTitles=\"1\" createdVersion=\"6\" "
                + "indent=\"0\" outline=\"1\" outlineData=\"1\" multipleFieldFilters=\"0\">"
                + "<location ref=\"A3:B6\" firstHeaderRow=\"1\" firstDataRow=\"1\" firstDataCol=\"1\"/>"
                + "<pivotFields count=\"5\"><pivotField axis=\"axisRow\" showAll=\"0\"><items count=\"3\">"
                + "<item n=\"Ashgrove North\" x=\"0\"/><item x=\"1\"/><item t=\"default\"/></items></pivotField>"
                + "<pivotField dataField=\"1\" showAll=\"0\"/><pivotField numFmtId=\"14\" showAll=\"0\"/>"
                + "<pivotField showAll=\"0\"/><pivotField showAll=\"0\"/></pivotFields><rowFields count=\"1\"><field x=\"0\"/></rowFields>"
                + "<rowItems count=\"3\"><i><x/></i><i><x v=\"1\"/></i><i t=\"grand\"><x/></i></rowItems>"
                + "<colItems count=\"1\"><i/></colItems><dataFields count=\"1\"><dataField name=\"Sum of Marrowby\" "
                + "fld=\"1\" baseField=\"0\" baseItem=\"0\"/></dataFields><pivotTableStyleInfo "
                + "name=\"PivotStyleLight16\" showRowHeaders=\"1\" showColHeaders=\"1\" showRowStripes=\"0\" "
                + "showColStripes=\"0\" showLastColumn=\"1\"/></pivotTableDefinition>");
        z.add("xl/pivotTables/_rels/pivotTable1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS + "\">"
                + rel("rId1", "pivotCacheDefinition", "../pivotCache/pivotCacheDefinition1.xml") + "</Relationships>");
        z.add("xl/externalLinks/externalLink1.xml", "<externalLink xmlns=\"" + X + "\" xmlns:r=\"" + R + "\">"
                + "<externalBook r:id=\"rId1\"><sheetNames><sheetName val=\"Ostrava\"/></sheetNames><definedNames>"
                + "<definedName name=\"Penhallow\" refersTo=\"=Ostrava!$B$1\"/></definedNames><sheetDataSet>"
                + "<sheetData sheetId=\"0\"><row r=\"1\"><cell r=\"A1\" t=\"str\"><v>Lowmarsh Ledger</v></cell>"
                + "<cell r=\"B1\"><v>4321987</v></cell><cell r=\"C1\" t=\"b\"><v>1</v></cell>"
                + "<cell r=\"D1\" t=\"e\"><v>#REF!</v></cell></row></sheetData></sheetDataSet></externalBook>"
                + "</externalLink>");
        z.add("xl/externalLinks/_rels/externalLink1.xml.rels", "<Relationships xmlns=\"" + SmlPartsTest.REL_NS
                + "\">" + full("rId1", SmlPartsTest.T + "externalLinkPath",
                "file:///\\\\fileserver-orla\\finance\\Kettlewick%20Ledger.xlsx", true) + "</Relationships>");
        z.add("xl/externalLinks/externalLink2.xml", "<externalLink xmlns=\"" + X + "\"><ddeLink ddeService=\"Excel\" "
                + "ddeTopic=\"\\\\fileserver-orla\\finance\\Quernstone.xlsx\"><ddeItems><ddeItem name=\"R1C1\"/>"
                + "</ddeItems></ddeLink></externalLink>");
        z.add("xl/connections.xml", "<connections xmlns=\"" + X + "\">"
                + "<connection id=\"1\" name=\"Quillfen Feed\" description=\"Pulls Highmarsh orders\" type=\"1\" "
                + "refreshedVersion=\"6\" savePassword=\"1\" "
                + "odcFile=\"C:\\Users\\orla\\Documents\\My Data Sources\\Kettlewick Sales.odc\" background=\"1\">"
                + "<dbPr connection=\"Provider=SQLOLEDB.1;Data Source=ravelstone-sql;Initial Catalog=Ashcombe;"
                + "User ID=penhallow\" command=\"SELECT Wexborough FROM Brindlemoor WHERE Tobin = 4321987\" "
                + "commandType=\"2\"/></connection>"
                + "<connection id=\"2\" name=\"Highmarsh Text\" type=\"6\" refreshedVersion=\"6\" background=\"1\">"
                + "<textPr codePage=\"65001\" sourceFile=\"exports\\highmarsh orders.csv\" delimited=\"0\" "
                + "comma=\"1\"/></connection>"
                + "<connection id=\"3\" name=\"Quernstone Web\" type=\"4\" refreshedVersion=\"6\">"
                + "<webPr url=\"https://intranet.kettlewick.example/quernstone?q=tobin\"/></connection>"
                + "</connections>");
        z.add("xl/queryTables/queryTable1.xml", "<queryTable xmlns=\"" + X + "\" name=\"Brindlemoor_Query\" "
                + "connectionId=\"1\" autoFormatId=\"16\" applyNumberFormats=\"0\" applyBorderFormats=\"0\" "
                + "applyFontFormats=\"0\" applyPatternFormats=\"0\" applyAlignmentFormats=\"0\" "
                + "applyWidthHeightFormats=\"0\"><queryTableRefresh nextId=\"3\"><queryTableFields count=\"2\">"
                + "<queryTableField id=\"1\" name=\"Wexborough Code\"/><queryTableField id=\"2\" "
                + "name=\"Fernwhistle\"/></queryTableFields></queryTableRefresh></queryTable>");
        z.add("xl/printerSettings/printerSettings1.bin", printerSettings());
        z.add("xl/vbaProject.bin", "Attribute VB_Name = \"Harrowgate\"\nSub Harrowgate()\nEnd Sub\n"
                .getBytes(StandardCharsets.US_ASCII));
        z.add("customXml/item1.xml", "<DataMashup xmlns=\"http://schemas.microsoft.com/DataMashup\">"
                + "S3Z ycnJzdGVhZA== Kvrrstead</DataMashup>");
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

    /** The shared strings of a shared-strings part, in order. */
    static List<String> strings(String sst) {
        Matcher t = Pattern.compile("<t(?: [^>]*)?>([^<]*)</t>").matcher(sst);
        List<String> out = new ArrayList<>();
        while (t.find()) {
            out.add(t.group(1));
        }
        return out;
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
            if (e.getKey().startsWith("xl/") && !e.getKey().endsWith(".rels") && !e.getKey().endsWith(".bin")) {
                Check.eq(SmlPartsTest.skeleton(in.get(e.getKey())), SmlPartsTest.skeleton(e.getValue()),
                        "markup of " + e.getKey());
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : List.of("xl/pivotCache/pivotCacheDefinition1.xml", "xl/pivotCache/pivotCacheRecords1.xml",
                "xl/pivotCache/pivotCacheDefinition2.xml", "xl/pivotTables/pivotTable1.xml",
                "xl/externalLinks/externalLink1.xml", "xl/connections.xml", "xl/queryTables/queryTable1.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
        Check.isTrue(actions.contains("xl/printerSettings/printerSettings1.bin replaced"), "report: " + actions);
        Check.isTrue(actions.contains("null removed"), "VBA and custom XML removed: " + actions);
    }

    @Test
    public void vbaAndCustomXmlAreRemovedWithTheirRelationships() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isFalse(r.members().containsKey("xl/vbaProject.bin"), "VBA removed");
        Check.isFalse(r.members().containsKey("customXml/item1.xml"), "custom XML removed");
        String rels = r.part("xl/_rels/workbook.xml.rels");
        Check.isFalse(rels.contains("vbaProject") || rels.contains("customXml"), "relationships dropped: " + rels);
        String types = r.part("[Content_Types].xml");
        Check.isFalse(types.contains("vbaProject"), "content type dropped: " + types);
        Check.isTrue(types.contains("application/vnd.ms-excel.sheet.macroEnabled.main+xml"),
                "the workbook keeps its macro-enabled type (.xlsm)");
    }

    @Test
    public void printerSettingsAreZeroedInPlace() throws Exception {
        SmlPartsTest.Run r = strict();
        String p = r.part("xl/printerSettings/printerSettings1.bin");
        Check.eq(printerSettings().length, p.length(), "same length");
        Check.isTrue(p.chars().allMatch(c -> c == 0), "every byte zero");
        Check.eq("rId1", one(r.part("xl/worksheets/sheet1.xml"), "pageSetup", "r:id"), "page setup still links");
        Check.isTrue(r.part("xl/worksheets/_rels/sheet1.xml.rels").contains("printerSettings1.bin"), "relationship");
    }

    @Test
    public void pivotCachesMatchTheirSourceData() throws Exception {
        SmlPartsTest.Run r = strict();
        List<String> sst = strings(r.part("xl/sharedStrings.xml"));
        String book = r.part("xl/workbook.xml");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        String def = r.part("xl/pivotCache/pivotCacheDefinition1.xml");
        String rec = r.part("xl/pivotCache/pivotCacheRecords1.xml");
        // the source: the sheet's new name, the range kept; a cache read from a name reads the name's new form
        Check.eq(attrs(book, "sheet", "name").get(0), one(def, "worksheetSource", "sheet"), "source sheet");
        Check.eq("A1:D3", one(def, "worksheetSource", "ref"), "source range kept");
        Check.eq(attrs(book, "definedName", "name").get(2),
                one(r.part("xl/pivotCache/pivotCacheDefinition2.xml"), "worksheetSource", "name"), "source name");
        // field names are the header cells, string items the data cells
        Check.eq(List.of(sst.get(0), sst.get(1), sst.get(2), sst.get(3)), attrs(def, "cacheField", "name")
                .subList(0, 4), "field names and header cells");
        Check.eq(List.of(sst.get(4), sst.get(5), sst.get(6)), attrs(def, "s", "v"), "string items and data cells");
        Check.eq("#N/A", one(def, "e", "v"), "an error item is kept as the error cell is");
        Check.eq("#N/A", SmlPartsTest.cell(sheet, "D2"), "the error cell");
        // numbers in the records as the cells; dates of a date field shifted as the date cells
        List<String> n = attrs(rec, "n", "v");
        Check.eq(List.of(SmlPartsTest.cell(sheet, "B2"), SmlPartsTest.cell(sheet, "C2"),
                SmlPartsTest.cell(sheet, "B3"), SmlPartsTest.cell(sheet, "C3")), n, "record items and cells");
        Check.isFalse(n.get(0).equals("1250") || n.get(1).equals("45000"), "scrambled and shifted: " + n);
        Check.eq(List.of("0", "0", "1", "1"), attrs(rec, "x", "v"), "item indexes kept");
        // a number field's bounds are its least and greatest items as written
        BigDecimal a = new BigDecimal(n.get(0));
        BigDecimal b = new BigDecimal(n.get(2));
        Check.eq(a.min(b).toPlainString(), attrs(def, "sharedItems", "minValue").get(0), "least item");
        Check.eq(a.max(b).toPlainString(), attrs(def, "sharedItems", "maxValue").get(0), "greatest item");
        // review M4-4-b: a calculated field (no items, no record items) keeps its bounds in order
        BigDecimal lo = new BigDecimal(attrs(def, "sharedItems", "minValue").get(2));
        BigDecimal hi = new BigDecimal(attrs(def, "sharedItems", "maxValue").get(2));
        Check.isTrue(lo.compareTo(hi) <= 0 && lo.toPlainString().length() == 4 && hi.toPlainString().length() == 4,
                "calculated field bounds scrambled in order: " + lo + " " + hi);
        Check.isFalse(lo.toPlainString().equals("1111") && hi.toPlainString().equals("9999"), "bounds scrambled");
        Check.eq(List.of(n.get(1), n.get(3)), List.of(attrs(def, "sharedItems", "minValue").get(1),
                attrs(def, "sharedItems", "maxValue").get(1)), "a date field's serial bounds shift as its dates");
        // a date field's bounds shifted by the run's offset, as its dates
        long shift = Long.parseLong(n.get(1)) - 45000;
        Check.eq(java.time.LocalDate.of(2023, 3, 15).plusDays(shift).atStartOfDay().toString() + ":00",
                one(def, "sharedItems", "minDate"), "first date shifted as the cells");
        // the refresh: a user's name scrambled, the date shifted
        Check.eq("Orla Penhallow".length(), one(def, "pivotCacheDefinition", "refreshedBy").length(), "user");
        Check.isFalse(one(def, "pivotCacheDefinition", "refreshedDate").startsWith("45412."), "refresh date shifted");
    }

    @Test
    public void pivotTablesMatchTheirCacheAndCells() throws Exception {
        SmlPartsTest.Run r = strict();
        List<String> sst = strings(r.part("xl/sharedStrings.xml"));
        String pt = r.part("xl/pivotTables/pivotTable1.xml");
        String name = one(pt, "pivotTableDefinition", "name");
        Check.eq("Harrowmere Pivot".length(), name.length(), "name scrambled in shape");
        Check.isTrue(name.matches("[A-Z][a-z]{9} [A-Z][a-z]{4}"), "classes: " + name);
        Check.eq(sst.get(7), one(pt, "dataField", "name"), "data field name and its header cell");
        Check.eq(sst.get(10), one(pt, "item", "n"), "an item's caption and its cell");
        Check.eq(sst.get(11), one(pt, "pivotTableDefinition", "grandTotalCaption"), "grand total caption and cell");
        Check.eq("A3:B6", one(pt, "location", "ref"), "location kept");
        Check.eq("PivotStyleLight16", one(pt, "pivotTableStyleInfo", "name"), "built-in pivot style kept");
        Check.eq("1", one(pt, "pivotTableDefinition", "cacheId"), "cache id kept");
        Check.eq("rId1", one(r.part("xl/pivotTables/_rels/pivotTable1.xml.rels"), "Relationship", "Id"), "link");
    }

    @Test
    public void externalLinksMatchTheFormulasThatUseThem() throws Exception {
        SmlPartsTest.Run r = strict();
        String link = r.part("xl/externalLinks/externalLink1.xml");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        String ext = one(link, "sheetName", "val");
        Check.eq(7, ext.length(), "external sheet name in shape");
        Check.isTrue(sheet.contains("<f>[1]" + ext + "!A1</f>"), "a formula names the external sheet alike: " + sheet);
        String dn = one(link, "definedName", "name");
        Check.isTrue(sheet.contains("<f>[1]!" + dn + "*"), "a formula names the external name alike: " + sheet);
        Check.eq("=" + ext + "!$B$1", one(link, "definedName", "refersTo"), "the name's formula");
        // review M4-4-b: a book index outside the quotes is kept, as LibreOffice and Excel read it
        Check.isTrue(sheet.contains("<f>[1]'" + ext + "'!B1</f>"), "[1]'Sheet'!: the index kept: " + sheet);
        String dde = one(r.part("xl/externalLinks/externalLink2.xml"), "ddeLink", "ddeTopic");
        Check.isTrue(dde.startsWith("https://example.invalid/") && !dde.contains("\\"),
                "a DDE topic's file path goes to the placeholder host (review M4-4-b): " + dde);
        Matcher v = Pattern.compile("<v>([^<]*)</v>").matcher(link);
        List<String> cached = new ArrayList<>();
        while (v.find()) {
            cached.add(v.group(1));
        }
        Check.eq(4, cached.size(), "cached cells: " + cached);
        Matcher e2 = Pattern.compile("<c r=\"E2\"[^>]*><f>[^<]*</f><v>([^<]*)</v>").matcher(sheet);
        Check.isTrue(e2.find(), "E2");
        Check.eq(e2.group(1), cached.get(0), "a cached string as the formula's cached result");
        Check.isTrue(cached.get(1).matches("[1-9][0-9]{6}") && !cached.get(1).equals("4321987"), "a number");
        Check.eq("1", cached.get(2), "a boolean kept");
        Check.eq("#REF!", cached.get(3), "an error kept");
        String rels = r.part("xl/externalLinks/_rels/externalLink1.xml.rels");
        Check.isTrue(rels.contains("Target=\"https://example.invalid/") && rels.contains(".xlsx\""),
                "the linked workbook goes to the placeholder host, its extension kept: " + rels);
        Check.isFalse(rels.contains("file:") || rels.contains("\\"), "no file URL, no UNC path: " + rels);
    }

    @Test
    public void connectionsAndQueryTables() throws Exception {
        SmlPartsTest.Run r = strict();
        String c = r.part("xl/connections.xml");
        List<String> odc = attrs(c, "connection", "odcFile");
        Check.isTrue(odc.get(0).matches("https://example\\.invalid/[^:\\\\]+\\.[a-z]{3}"),
                "an absolute path goes to the placeholder host: " + odc);
        Check.isFalse(odc.get(0).contains("/C/") || odc.get(0).contains("Users"), "no drive: " + odc);
        String src = one(c, "textPr", "sourceFile");
        Check.isTrue(src.matches("[a-z]{7}\\\\[a-z]{9}[^\\\\]*\\.csv"), "a relative path keeps its separators: "
                + src);
        String conn = one(c, "dbPr", "connection");
        Check.eq(("Provider=SQLOLEDB.1;Data Source=ravelstone-sql;Initial Catalog=Ashcombe;User ID=penhallow")
                .length(), conn.length(), "a connection string is text: " + conn);
        Check.eq(("SELECT Wexborough FROM Brindlemoor WHERE Tobin = 4321987").length(),
                one(c, "dbPr", "command").length(), "a command is text");
        Check.isTrue(one(c, "webPr", "url").startsWith("https://example.invalid/"), "a web query's URL");
        Check.eq(List.of("1", "2", "3"), attrs(c, "connection", "id"), "connection ids kept");
        String q = r.part("xl/queryTables/queryTable1.xml");
        Check.eq(attrs(r.part("xl/workbook.xml"), "definedName", "name").get(1), one(q, "queryTable", "name"),
                "a query table and its defined name map alike");
        Check.eq("1", one(q, "queryTable", "connectionId"), "its connection kept");
        List<String> sst = strings(r.part("xl/sharedStrings.xml"));
        Check.eq(List.of(sst.get(8), sst.get(9)), attrs(q, "queryTableField", "name"), "fields and header cells");
    }

    @Test
    public void controlsFollowTheirVmlShapes() throws Exception {
        // review M4-4-a: Excel ties a control to its VML shape by _x0000_s + shapeId, in the blocks o:idmap lists;
        // Office's generated shape ids are application numbers, kept on both sides
        SmlPartsTest.Run r = strict();
        String vml = r.part("xl/drawings/vmlDrawing1.vml");
        List<String> ids = attrs(vml, "v:shape", "id");
        Check.eq(List.of("_x0000_s1025", "_x0000_s1026"), ids.subList(0, 2), "Office shape ids kept");
        Check.eq("_x0000_s1026", one(vml, "v:shape", "o:spid"), "o:spid kept");
        Check.eq("1", one(vml, "o:idmap", "data"), "idmap kept");
        Check.isTrue(vml.contains("mso-next-textbox:#_x0000_s1025"), "a text-box chain names the kept id: " + vml);
        List<String> controls = attrs(r.part("xl/worksheets/sheet1.xml"), "control", "shapeId");
        Check.eq("1025", controls.get(0), "the control names it");
        // review M4-4-c: an id whose block o:idmap does not list, or whose number has more than six digits, is
        // scrambled whole as text, and the control naming it maps as the id's digit unit
        Check.isFalse(ids.get(2).equals("_x0000_s3073") || ids.get(3).contains("4111111111"), "scrambled: " + ids);
        Check.eq(ids.get(2), attrs(vml, "v:shape", "o:spid").get(1), "id and o:spid alike");
        Check.isTrue(ids.get(2).endsWith(controls.get(1)) && !controls.get(1).equals("3073"),
                "the control's number maps as the id's digits: " + ids.get(2) + " " + controls.get(1));
        String other = one(vml, "v:rect", "id");
        Check.eq("Quillfen_widget".length(), other.length(), "any other id scrambled as text: " + other);
        Check.isFalse(other.equals("Quillfen_widget"), "scrambled");
    }

    @Test
    public void officeShapeIdsAreKeptOnlyInShape() {
        // review M4-4-c: canonical numbers of at most six digits
        for (String id : List.of("_x0000_s1025", "_x0000_t75", "_x0000_i1025", "_x0000_s999999", "_x0000_s0")) {
            Check.isTrue(docsan.rules.Keep.vmlShapeId(id), id);
        }
        for (String id : List.of("_x0000_s4111111111", "_x0000_s1000000", "_x0000_s01025", "_x0000_q1025",
                "_x0001_s1025", "_x0000_s", "Quillfen")) {
            Check.isFalse(docsan.rules.Keep.vmlShapeId(id), id);
        }
        java.util.Set<Long> blocks = java.util.Set.of(1L, 2L);
        Check.isTrue(docsan.rules.VmlShapeIds.inBlocks("_x0000_s2050", blocks), "block 2 listed");
        Check.isFalse(docsan.rules.VmlShapeIds.inBlocks("_x0000_s3073", blocks), "block 3 not listed");
    }

    @Test
    public void filePathsAreRewrittenByForm() {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("paths".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText("Kettlewick", "Ledger"));
        KeptTokens kept = new KeptTokens();
        FilePaths p = new FilePaths(e, kept);
        for (String abs : List.of("C:\\Kettlewick\\Ledger.xlsx", "\\\\server\\Kettlewick\\Ledger.xlsx",
                "file:///C:/Kettlewick/Ledger.xlsx", "//server/Kettlewick/Ledger.xlsx")) {
            String out = p.rewrite(abs);
            Check.isTrue(out.startsWith("https://example.invalid/") && out.endsWith(".xlsx"), abs + " -> " + out);
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains("kettlewick") || out.contains("server"), out);
        }
        String rel = p.rewrite("..\\Kettlewick/./Ledger.xlsx");
        Check.isTrue(rel.startsWith("..\\") && rel.contains("/./") && rel.endsWith(".xlsx")
                && rel.length() == "..\\Kettlewick/./Ledger.xlsx".length(), "relative: " + rel);
        Check.eq(p.rewrite("Ledger.xlsx"), rel.substring(rel.lastIndexOf('/') + 1), "a name maps alike everywhere");
        Check.eq("", p.rewrite(""), "empty stays empty");
        Check.isTrue(kept.test("xlsx"), "the kept extension is recorded");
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

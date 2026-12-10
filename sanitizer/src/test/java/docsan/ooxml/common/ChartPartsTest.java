package docsan.ooxml.common;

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
import docsan.opc.OpcHandler;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Charts (work item M4-5; PLAN.md 3e "Caches", 4 xlsx X18, pptx P05, section 6 "one sample per hiding place, including
 * those without a fixture"). Hand-made packages with invented words: a workbook whose drawing holds a bar chart (title,
 * series and axis names, string and number caches, a defined name as a series' values, data labels with a custom
 * format, the Office 2010, 2013 and 2016 extensions Excel writes, a pivot chart's source, header text, user shapes, a
 * chart style and a colour style part), a chartsheet with a line chart over dates, and a chartex waterfall chart; and a
 * Word document whose chart reads an embedded workbook in the 1904 date system. Every planted word is gone, pass 3
 * passes, the markup is unchanged, every cached value equals the cell it copies, and every reference names what it
 * named.
 */
public class ChartPartsTest {
    static final String X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    static final String C = "http://schemas.openxmlformats.org/drawingml/2006/chart";
    static final String CDR = "http://schemas.openxmlformats.org/drawingml/2006/chartDrawing";
    static final String CX = "http://schemas.microsoft.com/office/drawing/2014/chartex";
    static final String CS = "http://schemas.microsoft.com/office/drawing/2012/chartStyle";
    static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String XDR = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";
    static final String SML = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
    static final String DML = "application/vnd.openxmlformats-officedocument.drawingml.";
    static final String MS11 = "http://schemas.microsoft.com/office/2011/relationships/";

    /** Every invented word planted, in any place. */
    static final List<String> WORDS = List.of("fernhollow", "quistmoor", "bramblecote", "tindlewick", "harrowvane",
            "mossbury", "ravenmoor", "dunwhistle", "corbelstone", "thornapple", "ashwyke", "kestrelford",
            "gildersleeve", "pondersby", "marlpit", "wexcombe", "pellcastle", "quillbrook", "sedgemire", "larkspen",
            "orrin", "873412", "602481", "6123457", "4817263");

    // ---- package building -------------------------------------------------------------------------------------------

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + (type.startsWith("http") ? type : T + type)
                + "\" Target=\"" + target + "\"/>";
    }

    static String rels(String... r) {
        return "<Relationships xmlns=\"" + REL_NS + "\">" + String.join("", r) + "</Relationships>";
    }

    static String over(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    static String rich(String text) {
        return "<c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang=\"en-GB\"/><a:t>" + text
                + "</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/>";
    }

    static String strCache(String f, String... values) {
        StringBuilder b = new StringBuilder("<c:strRef><c:f>" + f + "</c:f><c:strCache><c:ptCount val=\""
                + values.length + "\"/>");
        for (int i = 0; i < values.length; i++) {
            b.append("<c:pt idx=\"").append(i).append("\"><c:v>").append(values[i]).append("</c:v></c:pt>");
        }
        return b.append("</c:strCache></c:strRef>").toString();
    }

    static String numCache(String f, String format, String... values) {
        StringBuilder b = new StringBuilder("<c:numRef><c:f>" + f + "</c:f><c:numCache><c:formatCode>" + format
                + "</c:formatCode><c:ptCount val=\"" + values.length + "\"/>");
        for (int i = 0; i < values.length; i++) {
            b.append("<c:pt idx=\"").append(i).append("\"><c:v>").append(values[i]).append("</c:v></c:pt>");
        }
        return b.append("</c:numCache></c:numRef>").toString();
    }

    static final String AXES = "<c:catAx><c:axId val=\"55512345\"/><c:scaling><c:orientation val=\"minMax\"/>"
            + "</c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:title>" + rich("Dunwhistle Groves")
            + "</c:title><c:numFmt formatCode=\"General\" sourceLinked=\"1\"/><c:majorTickMark val=\"out\"/>"
            + "<c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"55512346\"/>"
            + "<c:crosses val=\"autoZero\"/><c:auto val=\"1\"/><c:lblAlgn val=\"ctr\"/><c:lblOffset val=\"100\"/>"
            + "<c:noMultiLvlLbl val=\"0\"/></c:catAx><c:valAx><c:axId val=\"55512346\"/><c:scaling>"
            + "<c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/>"
            + "<c:numFmt formatCode=\"General\" sourceLinked=\"1\"/><c:majorTickMark val=\"out\"/>"
            + "<c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"55512345\"/>"
            + "<c:crosses val=\"autoZero\"/><c:crossBetween val=\"between\"/><c:dispUnits>"
            + "<c:builtInUnit val=\"thousands\"/><c:dispUnitsLbl/></c:dispUnits></c:valAx>";

    static final String SHEET = "'Fernhollow Ledger'";

    /** The bar chart: everything a chart part of Excel's carries. */
    static String barChart() {
        return "<c:chartSpace xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\" xmlns:mc=\"" + MC
                + "\" xmlns:c16r2=\"http://schemas.microsoft.com/office/drawing/2015/06/chart\" mc:Ignorable=\"c16r2\">"
                + "<c:date1904 val=\"0\"/><c:lang val=\"en-GB\"/><c:roundedCorners val=\"0\"/>"
                + "<mc:AlternateContent><mc:Choice Requires=\"c14\" xmlns:c14=\"http://schemas.microsoft.com/office/"
                + "drawing/2007/8/2/chart\"><c14:style val=\"102\"/></mc:Choice><mc:Fallback><c:style val=\"2\"/>"
                + "</mc:Fallback></mc:AlternateContent>"
                + "<c:pivotSource><c:name>[Kestrelford.xlsx]" + SHEET + "!Gildersleeve</c:name>"
                + "<c:fmtId val=\"0\"/></c:pivotSource>"
                + "<c:chart><c:title>" + rich("Ravenmoor Harvest") + "</c:title><c:autoTitleDeleted val=\"0\"/>"
                + "<c:plotArea><c:layout/><c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/>"
                + "<c:varyColors val=\"0\"/><c:ser><c:idx val=\"0\"/><c:order val=\"0\"/><c:tx>"
                + strCache(SHEET + "!$B$1", "Bramblecote Yield") + "</c:tx>"
                + "<c:dLbls><c:numFmt formatCode=\"&quot;Corbelstone &quot;0.0\" sourceLinked=\"0\"/>"
                + "<c:showLegendKey val=\"0\"/><c:showVal val=\"1\"/><c:showCatName val=\"0\"/>"
                + "<c:showSerName val=\"0\"/><c:showPercent val=\"0\"/><c:showBubbleSize val=\"0\"/>"
                + "<c:separator>; </c:separator><c:extLst><c:ext uri=\"{CE6537A1-D6FC-4f65-9D91-7224C49458BB}\" "
                + "xmlns:c15=\"http://schemas.microsoft.com/office/drawing/2012/chart\"><c15:showLeaderLines val=\"1\"/>"
                + "<c15:leaderLines><c:spPr><a:ln w=\"9525\"/></c:spPr></c15:leaderLines></c:ext></c:extLst></c:dLbls>"
                + "<c:cat>" + strCache(SHEET + "!$A$2:$A$3", "Tindlewick", "Harrowvane") + "</c:cat>"
                + "<c:val>" + numCache("Mossbury_Range", "#,##0.0;[Red]\"Thornapple \"0", "1250.5", "873412")
                + "</c:val><c:extLst><c:ext uri=\"{C3380CC4-5D6E-409C-BE32-E72D297353CC}\" "
                + "xmlns:c16=\"http://schemas.microsoft.com/office/drawing/2014/chart\">"
                + "<c16:uniqueId val=\"{00000000-0001-0000-0000-000000000000}\"/></c:ext></c:extLst></c:ser>"
                + "<c:gapWidth val=\"150\"/><c:axId val=\"55512345\"/><c:axId val=\"55512346\"/>"
                + "<c:extLst><c:ext uri=\"{02D57815-91ED-43cb-92C2-25804820EDAC}\" "
                + "xmlns:c15=\"http://schemas.microsoft.com/office/drawing/2012/chart\"><c15:filteredBarSeries><c15:ser>"
                + "<c:idx val=\"1\"/><c:order val=\"1\"/><c:tx>" + strCache(SHEET + "!$C$1", "Planted") + "</c:tx>"
                + "<c:invertIfNegative val=\"0\"/><c:val>" + numCache(SHEET + "!$B$2:$B$3", "General", "1250.5",
                "873412") + "</c:val></c15:ser></c15:filteredBarSeries></c:ext></c:extLst></c:barChart>"
                + AXES.replace("<c:valAx><c:axId val=\"55512346\"/><c:scaling><c:orientation val=\"minMax\"/>"
                        + "</c:scaling>", "<c:valAx><c:axId val=\"55512346\"/><c:scaling><c:orientation "
                        + "val=\"minMax\"/><c:max val=\"6123457\"/><c:min val=\"1000000\"/></c:scaling>")
                        .replace("<c:crossBetween val=\"between\"/>", "<c:crossBetween val=\"between\"/>"
                        + "<c:majorUnit val=\"1234567\"/>") + "</c:plotArea><c:legend><c:legendPos val=\"r\"/><c:overlay val=\"0\"/></c:legend>"
                + "<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart>"
                + "<c:printSettings><c:headerFooter><c:oddHeader>&amp;LAshwyke Report&amp;RPage &amp;P</c:oddHeader>"
                + "</c:headerFooter><c:pageMargins b=\"0.75\" l=\"0.7\" r=\"0.7\" t=\"0.75\" "
                + "header=\"0.78740157480315\" footer=\"0.3\"/><c:pageSetup/></c:printSettings><c:userShapes r:id=\"rId1\"/></c:chartSpace>";
    }

    /** The line chart of the chartsheet: dates on the category axis, a point with a format of its own. */
    static String lineChart() {
        return "<c:chartSpace xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\">"
                + "<c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:p><a:fld id=\"{5E3A1B2C-0000-4000-8000-0000000000A1}\" "
                + "type=\"CELLRANGE\"><a:rPr lang=\"en-GB\"/><a:t>[CELLRANGE]</a:t></a:fld><a:r><a:t>Larkspen "
                + "Timeline</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title><c:plotArea><c:lineChart>"
                + "<c:grouping val=\"standard\"/><c:varyColors val=\"0\"/><c:ser><c:idx val=\"0\"/>"
                + "<c:order val=\"0\"/><c:tx>" + strCache(SHEET + "!$B$1", "Bramblecote Yield") + "</c:tx>"
                + "<c:trendline><c:name>Marlpit Trend</c:name><c:trendlineType val=\"linear\"/>"
                + "<c:dispRSqr val=\"0\"/><c:dispEq val=\"0\"/></c:trendline>"
                + "<c:cat>" + numCache(SHEET + "!$C$2:$C$3", "yyyy\\-mm\\-dd", "44197", "44562") + "</c:cat>"
                + "<c:val><c:numRef><c:f>" + SHEET + "!$B$2:$B$3</c:f><c:numCache><c:formatCode>General"
                + "</c:formatCode><c:ptCount val=\"3\"/><c:pt idx=\"0\"><c:v>1250.5</c:v></c:pt>"
                + "<c:pt idx=\"1\" formatCode=\"d-mmm-yy\"><c:v>44562</c:v></c:pt><c:pt idx=\"2\"><c:v>#N/A</c:v></c:pt>"
                + "</c:numCache></c:numRef></c:val>"
                + "<c:smooth val=\"0\"/></c:ser><c:marker val=\"1\"/><c:axId val=\"55512345\"/>"
                + "<c:axId val=\"55512346\"/></c:lineChart>" + AXES.replace("<c:catAx><c:axId val=\"55512345\"/>"
                + "<c:scaling><c:orientation val=\"minMax\"/></c:scaling>", "<c:catAx><c:axId val=\"55512345\"/>"
                + "<c:scaling><c:orientation val=\"minMax\"/><c:max val=\"44562\"/></c:scaling>")
                + "</c:plotArea><c:plotVisOnly val=\"1\"/><c:extLst><c:ext uri=\"{56B9EC1D-385E-4148-901F-78D8002777C0}\" "
                + "xmlns:c16r3=\"http://schemas.microsoft.com/office/drawing/2017/03/chart\">"
                + "<c16r3:dataDisplayOptions16><c16r3:dispNaAsBlank val=\"1\"/></c16r3:dataDisplayOptions16></c:ext>"
                + "</c:extLst></c:chart></c:chartSpace>";
    }

    static String chartex() {
        return "<cx:chartSpace xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\" xmlns:cx=\"" + CX + "\"><cx:chartData>"
                + "<cx:data id=\"0\"><cx:strDim type=\"cat\"><cx:f>" + SHEET + "!$A$2:$A$3</cx:f>"
                + "<cx:lvl ptCount=\"2\"><cx:pt idx=\"0\">Tindlewick</cx:pt><cx:pt idx=\"1\">Harrowvane</cx:pt>"
                + "</cx:lvl></cx:strDim><cx:numDim type=\"val\"><cx:f>" + SHEET + "!$B$2:$B$3</cx:f>"
                + "<cx:lvl ptCount=\"2\" formatCode=\"General\"><cx:pt idx=\"0\">1250.5</cx:pt>"
                + "<cx:pt idx=\"1\">873412</cx:pt></cx:lvl></cx:numDim></cx:data><cx:data id=\"1\"><cx:numDim type=\"val\">"
                + "<cx:f>" + SHEET + "!$C$2:$C$3</cx:f><cx:lvl ptCount=\"2\" formatCode=\"yyyy-mm-dd\">"
                + "<cx:pt idx=\"0\">44197</cx:pt><cx:pt idx=\"1\">44562</cx:pt></cx:lvl></cx:numDim></cx:data>"
                + "</cx:chartData><cx:chart>"
                + "<cx:title pos=\"t\" align=\"ctr\" overlay=\"0\"><cx:tx><cx:txData><cx:v>Wexcombe Waterfall</cx:v>"
                + "</cx:txData></cx:tx></cx:title><cx:plotArea><cx:plotAreaRegion><cx:series layoutId=\"waterfall\" "
                + "uniqueId=\"{6A1B2C3D-0000-4000-8000-123456789ABC}\"><cx:tx><cx:txData><cx:f>" + SHEET
                + "!$B$1</cx:f><cx:v>Bramblecote Yield</cx:v></cx:txData></cx:tx><cx:dataLabels pos=\"outEnd\">"
                + "<cx:visibility seriesName=\"0\" categoryName=\"0\" value=\"1\"/></cx:dataLabels>"
                + "<cx:dataId val=\"0\"/><cx:layoutPr><cx:binning intervalClosed=\"r\" underflow=\"44197\" "
                + "overflow=\"auto\"><cx:binSize val=\"30\"/></cx:binning><cx:subtotals><cx:idx val=\"1\"/></cx:subtotals></cx:layoutPr>"
                + "</cx:series></cx:plotAreaRegion><cx:axis id=\"0\"><cx:catScaling gapWidth=\"0.5\"/>"
                + "<cx:tickLabels/></cx:axis><cx:axis id=\"1\"><cx:valScaling max=\"4817263\" min=\"auto\"/>"
                + "<cx:majorGridlines/><cx:tickLabels/></cx:axis></cx:plotArea><cx:legend pos=\"t\" align=\"ctr\" "
                + "overlay=\"0\"/></cx:chart></cx:chartSpace>";
    }

    static final String STYLE = "<cs:chartStyle xmlns:cs=\"" + CS + "\" xmlns:a=\"" + A + "\" id=\"201\">"
            + "<cs:axisTitle><cs:lnRef idx=\"0\"/><cs:fillRef idx=\"0\"/><cs:effectRef idx=\"0\"/>"
            + "<cs:fontRef idx=\"minor\"><a:schemeClr val=\"tx1\"><a:lumMod val=\"65000\"/><a:lumOff val=\"35000\"/>"
            + "</a:schemeClr></cs:fontRef><cs:defRPr sz=\"1330\" kern=\"1200\"/></cs:axisTitle>"
            + "<cs:chartArea mods=\"allowNoFillOverride allowNoLineOverride\"><cs:lnRef idx=\"0\"/>"
            + "<cs:fillRef idx=\"0\"/><cs:effectRef idx=\"0\"/><cs:fontRef idx=\"minor\"><a:schemeClr val=\"tx1\"/>"
            + "</cs:fontRef><cs:spPr><a:solidFill><a:schemeClr val=\"bg1\"/></a:solidFill></cs:spPr>"
            + "<cs:defRPr sz=\"1330\"/><cs:bodyPr rot=\"0\" vert=\"horz\"/></cs:chartArea><cs:dataPoint>"
            + "<cs:lnRef idx=\"0\"/><cs:fillRef idx=\"1\"><cs:styleClr val=\"auto\"/></cs:fillRef>"
            + "<cs:effectRef idx=\"0\"/><cs:fontRef idx=\"minor\"><a:schemeClr val=\"tx1\"/></cs:fontRef>"
            + "</cs:dataPoint><cs:dataPointMarkerLayout symbol=\"circle\" size=\"5\"/></cs:chartStyle>";
    static final String COLORS = "<cs:colorStyle xmlns:cs=\"" + CS + "\" xmlns:a=\"" + A + "\" meth=\"cycle\" "
            + "id=\"10\"><a:schemeClr val=\"accent1\"/><a:schemeClr val=\"accent2\"/><cs:variation/><cs:variation>"
            + "<a:lumMod val=\"60000\"/></cs:variation></cs:colorStyle>";
    static final String USER_SHAPES = "<c:userShapes xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:cdr=\""
            + CDR + "\"><cdr:relSizeAnchor><cdr:from><cdr:x>0.1</cdr:x><cdr:y>0.1</cdr:y></cdr:from><cdr:to>"
            + "<cdr:x>0.4</cdr:x><cdr:y>0.2</cdr:y></cdr:to><cdr:sp macro=\"\" textlink=\"\"><cdr:nvSpPr>"
            + "<cdr:cNvPr id=\"2\" name=\"Pondersby Note\"/><cdr:cNvSpPr txBox=\"1\"/></cdr:nvSpPr><cdr:spPr>"
            + "<a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"100\" cy=\"100\"/></a:xfrm><a:prstGeom prst=\"rect\">"
            + "<a:avLst/></a:prstGeom></cdr:spPr><cdr:txBody><a:bodyPr/><a:p><a:r><a:t>Pondersby annotation</a:t>"
            + "</a:r></a:p></cdr:txBody></cdr:sp></cdr:relSizeAnchor></c:userShapes>";

    static String frame(String id, String inner, String uri) {
        return "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"" + id + "\" name=\"Chart "
                + id + "\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/>"
                + "<a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm><a:graphic><a:graphicData uri=\"" + uri + "\">" + inner
                + "</a:graphicData></a:graphic></xdr:graphicFrame>";
    }

    static final String ANCHOR = "<xdr:from><xdr:col>4</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>1</xdr:row>"
            + "<xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>10</xdr:col><xdr:colOff>0</xdr:colOff>"
            + "<xdr:row>15</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>";

    /** The workbook: a sheet with the chart data, its drawing (a chart and a chartex chart), a chartsheet. */
    static byte[] workbook() {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/chartsheets/sheet1.xml", SML + "chartsheet+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/styles.xml", SML + "styles+xml")
                + over("/xl/drawings/drawing1.xml", "application/vnd.openxmlformats-officedocument.drawing+xml")
                + over("/xl/drawings/drawing2.xml", "application/vnd.openxmlformats-officedocument.drawing+xml")
                + over("/xl/drawings/drawing3.xml", DML + "chartshapes+xml")
                + over("/xl/charts/chart1.xml", DML + "chart+xml")
                + over("/xl/charts/chart2.xml", DML + "chart+xml")
                + over("/xl/charts/chartEx1.xml", "application/vnd.ms-office.chartex+xml")
                + over("/xl/charts/style1.xml", "application/vnd.ms-office.chartstyle+xml")
                + over("/xl/charts/colors1.xml", "application/vnd.ms-office.chartcolorstyle+xml")
                + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "xl/workbook.xml")));
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheets>"
                + "<sheet name=\"Fernhollow Ledger\" sheetId=\"1\" r:id=\"rId1\"/>"
                + "<sheet name=\"Sedgemire Chart\" sheetId=\"2\" r:id=\"rId2\"/></sheets><definedNames>"
                + "<definedName name=\"Mossbury_Range\">" + SHEET + "!$B$2:$B$3</definedName></definedNames>"
                + "</workbook>");
        z.add("xl/_rels/workbook.xml.rels", rels(rel("rId1", "worksheet", "worksheets/sheet1.xml"),
                rel("rId2", "chartsheet", "chartsheets/sheet1.xml"), rel("rId3", "sharedStrings", "sharedStrings.xml"),
                rel("rId4", "styles", "styles.xml")));
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\" t=\"s\"><v>2</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>3</v></c><c r=\"B2\"><v>1250.5</v></c>"
                + "<c r=\"C2\" s=\"1\"><v>44197</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>4</v></c><c r=\"B3\"><v>873412</v></c>"
                + "<c r=\"C3\" s=\"1\"><v>44562</v></c></row></sheetData><pageMargins left=\"0.7\" right=\"0.7\" "
                + "top=\"1.05277777777778\" bottom=\"1.05277777777778\" header=\"0.78740157480315\" "
                + "footer=\"0.78740157480315\"/><drawing r:id=\"rId1\"/></worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", rels(rel("rId1", "drawing", "../drawings/drawing1.xml")));
        z.add("xl/chartsheets/sheet1.xml", "<chartsheet xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"><sheetPr/>"
                + "<sheetViews><sheetView zoomScale=\"90\" workbookViewId=\"0\" zoomToFit=\"1\"/></sheetViews>"
                + "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
                + "<headerFooter><oddFooter>&amp;CQuistmoor copy</oddFooter></headerFooter>"
                + "<drawing r:id=\"rId1\"/></chartsheet>");
        z.add("xl/chartsheets/_rels/sheet1.xml.rels", rels(rel("rId1", "drawing", "../drawings/drawing2.xml")));
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + X + "\" count=\"5\" uniqueCount=\"5\">"
                + "<si><t>Quistmoor Orchard</t></si><si><t>Bramblecote Yield</t></si><si><t>Planted</t></si>"
                + "<si><t>Tindlewick</t></si><si><t>Harrowvane</t></si></sst>");
        z.add("xl/styles.xml", "<styleSheet xmlns=\"" + X + "\"><fonts count=\"1\"><font><sz val=\"11\"/>"
                + "<name val=\"Calibri\"/></font></fonts><fills count=\"1\"><fill><patternFill patternType=\"none\"/>"
                + "</fill></fills><borders count=\"1\"><border/></borders><cellXfs count=\"2\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/>"
                + "<xf numFmtId=\"14\" fontId=\"0\" fillId=\"0\" borderId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
                + "</styleSheet>");
        z.add("xl/drawings/drawing1.xml", "<xdr:wsDr xmlns:xdr=\"" + XDR + "\" xmlns:a=\"" + A + "\">"
                + "<xdr:twoCellAnchor>" + ANCHOR + frame("2", "<c:chart xmlns:c=\"" + C + "\" xmlns:r=\"" + R
                + "\" r:id=\"rId1\"/>", C) + "<xdr:clientData/></xdr:twoCellAnchor>"
                + "<mc:AlternateContent xmlns:mc=\"" + MC + "\"><mc:Choice xmlns:cx1=\"http://schemas.microsoft.com/"
                + "office/drawing/2015/9/8/chartex\" Requires=\"cx1\"><xdr:twoCellAnchor>" + ANCHOR
                + frame("3", "<cx:chart xmlns:cx=\"" + CX + "\" xmlns:r=\"" + R + "\" r:id=\"rId2\"/>", CX)
                + "<xdr:clientData/></xdr:twoCellAnchor></mc:Choice><mc:Fallback><xdr:twoCellAnchor>" + ANCHOR
                + "<xdr:sp macro=\"\" textlink=\"\"><xdr:nvSpPr><xdr:cNvPr id=\"4\" name=\"\"/><xdr:cNvSpPr/>"
                + "</xdr:nvSpPr><xdr:spPr/><xdr:txBody><a:bodyPr/><a:p><a:r><a:t>Pellcastle chart unavailable</a:t>"
                + "</a:r></a:p></xdr:txBody></xdr:sp><xdr:clientData/></xdr:twoCellAnchor></mc:Fallback>"
                + "</mc:AlternateContent></xdr:wsDr>");
        z.add("xl/drawings/_rels/drawing1.xml.rels", rels(rel("rId1", "chart", "../charts/chart1.xml"),
                rel("rId2", "http://schemas.microsoft.com/office/2014/relationships/chartEx", "../charts/chartEx1.xml")));
        z.add("xl/drawings/drawing2.xml", "<xdr:wsDr xmlns:xdr=\"" + XDR + "\" xmlns:a=\"" + A + "\">"
                + "<xdr:absoluteAnchor><xdr:pos x=\"0\" y=\"0\"/><xdr:ext cx=\"8666000\" cy=\"6293000\"/>"
                + frame("2", "<c:chart xmlns:c=\"" + C + "\" xmlns:r=\"" + R + "\" r:id=\"rId1\"/>", C)
                + "<xdr:clientData/></xdr:absoluteAnchor></xdr:wsDr>");
        z.add("xl/drawings/_rels/drawing2.xml.rels", rels(rel("rId1", "chart", "../charts/chart2.xml")));
        z.add("xl/drawings/drawing3.xml", USER_SHAPES);
        z.add("xl/charts/chart1.xml", barChart());
        z.add("xl/charts/_rels/chart1.xml.rels", rels(rel("rId1", "chartUserShapes", "../drawings/drawing3.xml"),
                rel("rId2", MS11 + "chartStyle", "style1.xml"), rel("rId3", MS11 + "chartColorStyle", "colors1.xml")));
        z.add("xl/charts/chart2.xml", lineChart());
        z.add("xl/charts/chartEx1.xml", chartex());
        z.add("xl/charts/style1.xml", STYLE);
        z.add("xl/charts/colors1.xml", COLORS);
        return z.bytes();
    }

    // ---- running ----------------------------------------------------------------------------------------------------

    record Run(Map<String, byte[]> members, PartRecord record, SelfLeakCheck.Result check) {
        String part(String name) {
            byte[] b = members.get(name);
            Check.isTrue(b != null, "member " + name);
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    static Run run(byte[] pkg, String ext) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("chart parts".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out." + ext, OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a." + ext), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, Options.Strictness.STRICT, root,
                    "out." + ext);
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            byte[] out = new OpcHandler(PartRegistry.standard()).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            return new Run(members(out), record, check);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Map<String, byte[]> members(byte[] zip) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                m.put(e.getName(), in.readAllBytes());
            }
        }
        return m;
    }

    static String str(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    static List<String> all(String xml, String regex) {
        Matcher m = Pattern.compile(regex).matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    static String one(String xml, String regex) {
        List<String> v = all(xml, regex);
        Check.isTrue(!v.isEmpty(), "found " + regex);
        return v.get(0);
    }

    static String skeleton(String xml) {
        return xml.replaceAll("=\"[^\"]*\"", "=\"\"").replaceAll(">[^<]+<", "><");
    }

    static void noWords(Map<String, byte[]> members, String where) throws IOException {
        for (Map.Entry<String, byte[]> e : members.entrySet()) {
            String s = (e.getKey() + str(e.getValue())).toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(s.contains(w), "planted word in " + where + e.getKey() + ": " + w);
            }
            if (e.getKey().endsWith(".xlsx")) {
                noWords(members(e.getValue()), e.getKey() + "!");
            }
        }
    }

    static List<String> sst(String part) {
        return all(part, "<t(?: [^>]*)?>([^<]*)</t>");
    }

    static String cell(String sheet, String ref) {
        return one(sheet, "<c r=\"" + ref + "\"[^>]*><v>([^<]*)</v>");
    }

    // ---- the workbook -----------------------------------------------------------------------------------------------

    @Test
    public void everyPlantedWordIsGoneAndTheMarkupStays() throws Exception {
        Run r = run(workbook(), "xlsx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        noWords(r.members(), "");
        Map<String, byte[]> in = members(workbook());
        for (Map.Entry<String, byte[]> e : r.members().entrySet()) {
            if (e.getKey().startsWith("xl/") && !e.getKey().endsWith(".rels")) {
                Check.eq(skeleton(str(in.get(e.getKey()))), skeleton(str(e.getValue())), "markup of " + e.getKey());
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : List.of("xl/charts/chart1.xml", "xl/charts/chart2.xml", "xl/charts/chartEx1.xml",
                "xl/charts/style1.xml", "xl/charts/colors1.xml", "xl/drawings/drawing3.xml",
                "xl/chartsheets/sheet1.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void cachesMatchTheirCellsAndFormulasTheirSheet() throws Exception {
        Run r = run(workbook(), "xlsx");
        List<String> s = sst(r.part("xl/sharedStrings.xml"));
        String sheet = r.part("xl/worksheets/sheet1.xml");
        String book = r.part("xl/workbook.xml");
        String bar = r.part("xl/charts/chart1.xml");
        String sheetName = one(book, "<sheet name=\"([^\"]*)\"");
        String definedName = one(book, "<definedName name=\"([^\"]*)\"");
        Check.isFalse(sheetName.equals("Fernhollow Ledger"), "sheet renamed");
        // string caches as the shared strings, number caches as the number cells
        List<String> v = all(bar, "<c:v>([^<]*)</c:v>");
        Check.eq(List.of(s.get(1), s.get(3), s.get(4), cell(sheet, "B2"), cell(sheet, "B3"), s.get(2),
                cell(sheet, "B2"), cell(sheet, "B3")), v, "bar caches, the filtered series too (review M4-5-a 2)");
        Check.isFalse(cell(sheet, "B3").equals("873412"), "numbers scrambled");
        // references name the renamed sheet and the renamed defined name
        Check.eq(List.of("'" + sheetName + "'!$B$1", "'" + sheetName + "'!$A$2:$A$3", definedName,
                "'" + sheetName + "'!$C$1", "'" + sheetName + "'!$B$2:$B$3"), all(bar, "<c:f>([^<]*)</c:f>"),
                "bar references");
        // the line chart: dates shifted as the date cells, a point with a date format of its own too
        String line = r.part("xl/charts/chart2.xml");
        List<String> lv = all(line, "<c:v>([^<]*)</c:v>");
        Check.eq(List.of(s.get(1), cell(sheet, "C2"), cell(sheet, "C3"), cell(sheet, "B2"), cell(sheet, "C3"), "#N/A"),
                lv, "line caches: name, dates, a number, a point formatted as a date, an error kept");
        Check.isFalse(cell(sheet, "C2").equals("44197"), "dates shifted");
        Check.eq(Long.parseLong(cell(sheet, "C3")) - Long.parseLong(cell(sheet, "C2")), 44562 - 44197,
                "whole-day dates keep their distance");
        // the chartex chart: the same caches, the same references
        String ex = r.part("xl/charts/chartEx1.xml");
        Check.eq(List.of(s.get(3), s.get(4), cell(sheet, "B2"), cell(sheet, "B3"), cell(sheet, "C2"),
                cell(sheet, "C3")), all(ex, "<cx:pt idx=\"[0-9]+\">([^<]*)</cx:pt>"), "chartex caches, dates shifted");
        Check.eq(List.of("'" + sheetName + "'!$A$2:$A$3", "'" + sheetName + "'!$B$2:$B$3", "'" + sheetName
                + "'!$C$2:$C$3", "'" + sheetName + "'!$B$1"), all(ex, "<cx:f>([^<]*)</cx:f>"), "chartex references");
        // review M4-5-a 1: bins over dates are dates, shifted as the cells; a data-scale bound is data
        Check.eq(cell(sheet, "C2"), one(ex, "underflow=\"([^\"]*)\""), "a date bin bound shifted as its cell");
        String vmax = one(ex, "<cx:valScaling max=\"([^\"]*)\"");
        Check.isTrue(vmax.matches("[1-9][0-9]{6}") && !vmax.equals("4817263"), "value bound scrambled: " + vmax);
        Check.isTrue(ex.contains("overflow=\"auto\""), "auto kept");
        // review M4-5-a 1: a category axis over dates keeps its bound on its data (the series' date format)
        Check.eq(cell(sheet, "C3"), one(line, "<c:catAx><c:axId val=\"55512345\"/><c:scaling><c:orientation "
                + "val=\"minMax\"/><c:max val=\"([^\"]*)\""), "date category bound shifted as its cell");
        String max = one(bar, "<c:max val=\"([^\"]*)\"");
        String min = one(bar, "<c:min val=\"([^\"]*)\"");
        String unit = one(bar, "<c:majorUnit val=\"([^\"]*)\"");
        Check.isTrue(max.matches("[1-9][0-9]{6}") && !max.equals("6123457") && min.matches("[1-9][0-9]{6}")
                && !min.equals("1000000") && unit.matches("[1-9][0-9]{6}") && !unit.equals("1234567"),
                "value axis bounds and unit are data: " + max + " " + min + " " + unit);
        Check.eq(s.get(1), one(ex, "<cx:v>([^<]*)</cx:v>(?=</cx:txData></cx:tx><cx:dataLabels)"), "series name");
    }

    @Test
    public void structureIsKeptAndNamesAreConsistent() throws Exception {
        Run r = run(workbook(), "xlsx");
        String bar = r.part("xl/charts/chart1.xml");
        String sheetName = one(r.part("xl/workbook.xml"), "<sheet name=\"([^\"]*)\"");
        // formatting and structure kept
        for (String kept : List.of("<c14:style val=\"102\"/>", "<c:style val=\"2\"/>", "<c:lang val=\"en-GB\"/>",
                "<c:axId val=\"55512345\"/>", "<c:builtInUnit val=\"thousands\"/>", "<c:gapWidth val=\"150\"/>",
                "<c15:showLeaderLines val=\"1\"/>", "mc:Ignorable=\"c16r2\"", "<c:separator>; </c:separator>",
                "<c:formatCode>#,##0.0;[Red]\"", "formatCode=\"&quot;", "&quot;0.0\"", "<c:userShapes r:id=\"rId1\"/>")) {
            Check.isTrue(bar.contains(kept), "kept: " + kept);
        }
        // review M4-5-a 4: extension URIs Office wires extensions by are kept when listed
        Check.isTrue(bar.contains("uri=\"{CE6537A1-D6FC-4f65-9D91-7224C49458BB}\"")
                && bar.contains("uri=\"{C3380CC4-5D6E-409C-BE32-E72D297353CC}\"")
                && bar.contains("uri=\"{02D57815-91ED-43cb-92C2-25804820EDAC}\""), "c15, c16 extension URIs kept");
        String line = r.part("xl/charts/chart2.xml");
        Check.isTrue(line.contains("uri=\"{56B9EC1D-385E-4148-901F-78D8002777C0}\""), "c16r3 extension URI kept");
        // review M4-5-a 5: a chart field type is kept
        Check.eq("CELLRANGE", one(line, "<a:fld [^>]*type=\"([^\"]*)\""), "chart field type kept");
        // review M4-5-a 6: page margins as LibreOffice writes them are kept
        String ws = r.part("xl/worksheets/sheet1.xml");
        Check.isTrue(ws.contains("top=\"1.05277777777778\"") && ws.contains("header=\"0.78740157480315\""),
                "page margins kept: " + one(ws, "(<pageMargins[^>]*>)"));
        Check.isTrue(bar.contains("header=\"0.78740157480315\""), "chart page margins kept");
        // the header keeps its codes; ids are regenerated in shape
        String header = one(bar, "<c:oddHeader>([^<]*)</c:oddHeader>");
        Check.isTrue(header.startsWith("&amp;L") && header.contains("&amp;R") && header.endsWith("&amp;P"),
                "header codes: " + header);
        String id = one(bar, "<c16:uniqueId val=\"([^\"]*)\"/>");
        Check.isTrue(id.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}}")
                && !id.equals("{00000000-0001-0000-0000-000000000000}"), "unique id regenerated: " + id);
        // the pivot source: the file name with its extension, the sheet as the workbook names it
        String source = one(bar, "<c:name>([^<]*)</c:name>");
        Check.isTrue(source.matches("\\[[A-Za-z]{11}\\.xlsx]'" + Pattern.quote(sheetName.replace("'", "''"))
                + "'![A-Za-z]{12}"), "pivot source: " + source);
        // chart style and colour parts are formatting only: unchanged
        Map<String, byte[]> in = members(workbook());
        Check.eq(str(in.get("xl/charts/style1.xml")), r.part("xl/charts/style1.xml"), "chart style kept");
        Check.eq(str(in.get("xl/charts/colors1.xml")), r.part("xl/charts/colors1.xml"), "colour style kept");
        String ex = r.part("xl/charts/chartEx1.xml");
        Check.isTrue(ex.contains(" min=\"auto\"/>")
                && ex.contains("<cx:catScaling gapWidth=\"0.5\"/>") && ex.contains("layoutId=\"waterfall\""),
                "chartex settings kept");
        // the user shapes: names and text scrambled, geometry kept
        String shapes = r.part("xl/drawings/drawing3.xml");
        Check.isTrue(shapes.contains("<cdr:x>0.4</cdr:x>") && shapes.contains("prst=\"rect\""), "geometry");
        // the drawing's chart and chartex frames still point at their parts
        String rels = r.part("xl/drawings/_rels/drawing1.xml.rels");
        Check.isTrue(rels.contains("charts/chart1.xml") && rels.contains("charts/chartEx1.xml"), "frames: " + rels);
        Check.eq("rId2", one(r.part("xl/drawings/drawing1.xml"), "<cx:chart [^>]*r:id=\"([^\"]*)\""), "cx:chart");
    }

    @Test
    public void reSanitizingTheOutputWorks() throws Exception {
        Run r = run(workbook(), "xlsx");
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, byte[]> e : r.members().entrySet()) {
            z.add(e.getKey(), e.getValue());
        }
        Run again = run(z.bytes(), "xlsx");
        Check.isTrue(again.check().passed(), "pass 3 passes on the second output (O3)");
    }

    @Test
    public void unknownExtensionMarkupIsRefused() throws Exception {
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, byte[]> e : members(workbook()).entrySet()) {
            String v = str(e.getValue());
            if (e.getKey().equals("xl/charts/chart2.xml")) {
                v = v.replace("<c:smooth val=\"0\"/></c:ser>", "<c:smooth val=\"0\"/><c:extLst><c:ext uri=\"{"
                        + "56B9EC1D-385E-4148-901F-78D8002777C0}\" xmlns:c16r3=\"http://schemas.microsoft.com/office/"
                        + "drawing/2017/03/chart\"><c16r3:mystery val=\"1\"/></c:ext></c:extLst></c:ser>");
            }
            z.add(e.getKey(), v.getBytes(StandardCharsets.UTF_8));
        }
        SanitizeException x = Check.fails(SanitizeException.class, () -> run(z.bytes(), "xlsx"), "refused");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 for an extension element no rule names");
    }

    // ---- a Word document whose chart reads an embedded workbook -----------------------------------------------------

    static byte[] embedded() {
        return embedded(false);
    }

    /**
     * The embedded workbook; with {@code excel365} (work item H-1c) as Excel 365 writes it: revision uids and pointer,
     * the absolute path, descent and known-fonts flags, a workbook extension.
     */
    static byte[] embedded(boolean excel365) {
        String ms = "http://schemas.microsoft.com/office/spreadsheetml/";
        String ns = excel365 ? " xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" "
                + "mc:Ignorable=\"x14ac xr xr6 xr10 xr2\" xmlns:x14ac=\"" + ms + "2009/9/ac\" xmlns:x15=\"" + ms
                + "2010/11/main\" xmlns:xr=\"" + ms + "2014/revision\" xmlns:xr2=\"" + ms + "2015/revision2\" "
                + "xmlns:xr6=\"" + ms + "2016/revision6\" xmlns:xr10=\"" + ms + "2016/revision10\"" : "";
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/styles.xml", SML + "styles+xml") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "xl/workbook.xml")));
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + R + "\"" + ns + "><workbookPr "
                + "date1904=\"1\"/>" + (excel365 ? "<mc:AlternateContent><mc:Choice Requires=\"x15\"><x15ac:absPath "
                + "url=\"\\\\Wexmoor\\Shared\\Quillbrook\\\" xmlns:x15ac=\"" + ms + "2010/11/ac\"/></mc:Choice>"
                + "</mc:AlternateContent><xr:revisionPtr revIDLastSave=\"0\" documentId=\"8_{6A1F3C2B-7D4E-4A5B-9C8D-"
                + "0E1F2A3B4C5D}\" xr6:coauthVersionLast=\"47\" xr6:coauthVersionMax=\"47\" xr10:uidLastSave=\"{"
                + "5D4C3B2A-1F0E-4D9C-8B7A-6E5D4C3B2A1F}\"/><bookViews><workbookView xr2:uid=\"{0A9B8C7D-6E5F-4A3B-"
                + "8C1D-2E3F4A5B6C7D}\"/></bookViews>" : "")
                + "<sheets><sheet name=\"Quillbrook Data\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" + (excel365
                ? "<extLst><ext uri=\"{140A7094-0E35-4892-8432-C4D2E57EDEB5}\"><x15:workbookPr chartTrackingRefBase="
                + "\"1\"/></ext></extLst>" : "") + "</workbook>");
        z.add("xl/_rels/workbook.xml.rels", rels(rel("rId1", "worksheet", "worksheets/sheet1.xml"),
                rel("rId2", "sharedStrings", "sharedStrings.xml"), rel("rId3", "styles", "styles.xml")));
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + X + "\"" + ns + (excel365 ? " xr:uid=\"{"
                + "7B6A5F4E-3D2C-4B1A-9F8E-7D6C5B4A3F2E}\"><sheetFormatPr defaultRowHeight=\"15\" x14ac:dyDescent="
                + "\"0.25\"/>" : ">") + "<sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" s=\"1\"><v>42005</v></c><c r=\"B2\"><v>602481</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\" s=\"1\"><v>42370</v></c><c r=\"B3\"><v>17.25</v></c></row>"
                + "</sheetData></worksheet>");
        z.add("xl/sharedStrings.xml", "<sst xmlns=\"" + X + "\" count=\"2\" uniqueCount=\"2\">"
                + "<si><t>Orrin Season</t></si><si><t>Larkspen Count</t></si></sst>");
        z.add("xl/styles.xml", "<styleSheet xmlns=\"" + X + "\"" + ns + "><fonts count=\"1\"" + (excel365
                ? " x14ac:knownFonts=\"1\"" : "") + "><font><sz val=\"11\"/></font>"
                + "</fonts><fills count=\"1\"><fill><patternFill patternType=\"none\"/></fill></fills>"
                + "<borders count=\"1\"><border/></borders><cellXfs count=\"2\"><xf numFmtId=\"0\"/>"
                + "<xf numFmtId=\"14\" applyNumberFormat=\"1\"/></cellXfs></styleSheet>");
        return z.bytes();
    }

    static byte[] document() {
        return document(false);
    }

    /** The Word document; with {@code excel365} its embedded workbook is as Excel 365 writes it (H-1c). */
    static byte[] document(boolean excel365) {
        String q = "'Quillbrook Data'";
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"xlsx\" ContentType=\"" + SML + "sheet\"/>"
                + over("/word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml"
                + ".document.main+xml") + over("/word/charts/chart1.xml", DML + "chart+xml") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "word/document.xml")));
        z.add("word/document.xml", "<w:document xmlns:w=\"" + W + "\" xmlns:wp=\"http://schemas.openxmlformats.org/"
                + "drawingml/2006/wordprocessingDrawing\" xmlns:a=\"" + A + "\" xmlns:c=\"" + C + "\" xmlns:r=\""
                + R + "\"><w:body><w:p><w:r><w:t>Sedgemire planting record</w:t></w:r></w:p><w:p><w:r><w:drawing>"
                + "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"5486400\" "
                + "cy=\"3200400\"/><wp:docPr id=\"1\" name=\"Chart 1\"/><wp:cNvGraphicFramePr/><a:graphic>"
                + "<a:graphicData uri=\"" + C + "\"><c:chart r:id=\"rId2\"/></a:graphicData></a:graphic>"
                + "</wp:inline></w:drawing></w:r></w:p></w:body></w:document>");
        z.add("word/_rels/document.xml.rels", rels(rel("rId2", "chart", "charts/chart1.xml")));
        z.add("word/charts/chart1.xml", "<c:chartSpace xmlns:c=\"" + C + "\" xmlns:a=\"" + A + "\" xmlns:r=\""
                + R + "\"><c:date1904 val=\"1\"/><c:chart><c:title>" + rich("Orrin Plantings") + "</c:title>"
                + "<c:plotArea><c:lineChart><c:grouping val=\"standard\"/><c:ser><c:idx val=\"0\"/>"
                + "<c:order val=\"0\"/><c:tx>" + strCache(q + "!$B$1", "Larkspen Count") + "</c:tx><c:cat>"
                + numCache(q + "!$A$2:$A$3", "m/d/yyyy", "42005", "42370") + "</c:cat><c:val>"
                + numCache(q + "!$B$2:$B$3", "General", "602481", "17.25") + "</c:val></c:ser>"
                + "<c:axId val=\"1\"/><c:axId val=\"2\"/></c:lineChart><c:dateAx><c:axId val=\"1\"/><c:scaling>"
                + "<c:orientation val=\"minMax\"/><c:max val=\"42370\"/><c:min val=\"42005\"/></c:scaling>"
                + "<c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx val=\"2\"/><c:crossesAt val=\"42005\"/>"
                + "</c:dateAx><c:valAx><c:axId val=\"2\"/><c:scaling><c:orientation val=\"minMax\"/>"
                + "<c:max val=\"700000\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/>"
                + "<c:crossAx val=\"1\"/></c:valAx></c:plotArea><c:extLst><c:ext "
                + "uri=\"{0A1B2C3D-4E5F-4061-8273-94A5B6C7D8E9}\" xmlns:c16r3=\"http://schemas.microsoft.com/office/"
                + "drawing/2017/03/chart\"><c16r3:dataDisplayOptions16><c16r3:dispNaAsBlank val=\"0\"/>"
                + "</c16r3:dataDisplayOptions16></c:ext></c:extLst></c:chart>"
                + "<c:externalData r:id=\"rId1\"><c:autoUpdate val=\"0\"/></c:externalData></c:chartSpace>");
        z.add("word/charts/_rels/chart1.xml.rels", rels(rel("rId1", "package",
                "../embeddings/Microsoft_Excel_Worksheet.xlsx")));
        z.add("word/embeddings/Microsoft_Excel_Worksheet.xlsx", embedded(excel365));
        return z.bytes();
    }

    @Test
    public void aDocumentChartMatchesItsEmbeddedWorkbook() throws Exception {
        Run r = run(document(), "docx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        noWords(r.members(), "");
        String chart = r.part("word/charts/chart1.xml");
        String chartRels = r.part("word/charts/_rels/chart1.xml.rels");
        String target = one(chartRels, "Target=\"\\.\\./(embeddings/[^\"]*)\"");
        Map<String, byte[]> inner = members(r.members().get("word/" + target));
        String book = str(inner.get("xl/workbook.xml"));
        String sheet = str(inner.get("xl/worksheets/sheet1.xml"));
        List<String> s = sst(str(inner.get("xl/sharedStrings.xml")));
        String sheetName = one(book, "<sheet name=\"([^\"]*)\"");
        Check.isFalse(sheetName.equals("Quillbrook Data"), "embedded sheet renamed");
        Check.eq(List.of("'" + sheetName + "'!$B$1", "'" + sheetName + "'!$A$2:$A$3", "'" + sheetName + "'!$B$2:$B$3"),
                all(chart, "<c:f>([^<]*)</c:f>"), "the chart's references name the embedded workbook's sheet");
        Check.eq(List.of(s.get(1), cell(sheet, "A2"), cell(sheet, "A3"), cell(sheet, "B2"), cell(sheet, "B3")),
                all(chart, "<c:v>([^<]*)</c:v>"), "caches as the embedded cells, dates in the 1904 system");
        Check.isFalse(cell(sheet, "A2").equals("42005"), "dates shifted");
        // review M4-5-a 1: a date axis' bounds and crossing point shift as its dates; a value bound is data
        Check.eq(cell(sheet, "A3"), one(chart, "<c:dateAx>.*?<c:max val=\"([^\"]*)\""), "date axis max");
        Check.eq(cell(sheet, "A2"), one(chart, "<c:dateAx>.*?<c:min val=\"([^\"]*)\""), "date axis min");
        Check.eq(cell(sheet, "A2"), one(chart, "<c:crossesAt val=\"([^\"]*)\""), "date axis crossing");
        String vmax = one(chart, "<c:valAx>.*?<c:max val=\"([^\"]*)\"");
        Check.isTrue(vmax.matches("[1-9][0-9]{5}") && !vmax.equals("700000"), "value bound scrambled: " + vmax);
        // review M4-5-a 4: an extension URI not on the list is regenerated, as before
        Check.isFalse(chart.contains("0A1B2C3D-4E5F-4061-8273-94A5B6C7D8E9"), "unlisted extension URI regenerated");
        Check.isTrue(chart.contains("<c:externalData r:id=\"rId1\"><c:autoUpdate val=\"0\"/></c:externalData>"),
                "external data still points at the embedding, autoUpdate kept");
        Check.isTrue(r.part("word/document.xml").contains("<c:chart r:id=\"rId1\"/>"), "the inline chart's id");
    }

    /**
     * Work item H-1c: the embedded workbook of a document chart as Excel 365 writes it (revision uids, pointer and
     * absolute path, descent and known-fonts flags, a workbook extension) goes through; the path and every original
     * GUID are gone, and the chart still matches its workbook.
     */
    @Test
    public void anExcel365EmbeddedWorkbookGoesThrough() throws Exception {
        Run r = run(document(true), "docx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        noWords(r.members(), "");
        String target = one(r.part("word/charts/_rels/chart1.xml.rels"), "Target=\"\\.\\./(embeddings/[^\"]*)\"");
        Map<String, byte[]> inner = members(r.members().get("word/" + target));
        String book = str(inner.get("xl/workbook.xml"));
        String sheet = str(inner.get("xl/worksheets/sheet1.xml"));
        for (String gone : List.of("Wexmoor", "Shared", "6A1F3C2B", "5D4C3B2A", "0A9B8C7D", "7B6A5F4E", "0E1F2A3B4C5D")) {
            for (Map.Entry<String, byte[]> e : inner.entrySet()) {
                Check.isFalse(str(e.getValue()).contains(gone), "original in " + e.getKey() + ": " + gone);
            }
        }
        Check.isTrue(book.contains("x15:workbookPr chartTrackingRefBase=\"1\"")
                && book.contains("{140A7094-0E35-4892-8432-C4D2E57EDEB5}"), "a published extension kept");
        Check.isTrue(sheet.contains("x14ac:dyDescent=\"0.25\""), "the descent kept");
        Check.isTrue(str(inner.get("xl/styles.xml")).contains("x14ac:knownFonts=\"1\""), "the flag kept");
        String sheetName = one(book, "<sheet name=\"([^\"]*)\"");
        Check.eq(List.of("'" + sheetName + "'!$B$1", "'" + sheetName + "'!$A$2:$A$3", "'" + sheetName + "'!$B$2:$B$3"),
                all(r.part("word/charts/chart1.xml"), "<c:f>([^<]*)</c:f>"), "the chart still names the sheet");
    }

    // ---- the tables -------------------------------------------------------------------------------------------------

    /** Every statement of the chart, graphic and slicer tables says what justifies it. */
    @Test
    public void everyRuleCitesItsSource() throws Exception {
        for (String f : List.of("chart", "graphic", "slicer")) {
            List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                    .resolve("src/main/resources/docsan/rules/" + f + ".rules"), StandardCharsets.UTF_8);
            String previous = "";
            int rules = 0;
            for (String line : lines) {
                String st = line.strip();
                if (st.startsWith("element ") || st.startsWith("attr ") || st.startsWith("vocab ")) {
                    rules++;
                    Check.isTrue(st.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                            && !st.startsWith("vocab "), f + ": no source for: " + st);
                    if (st.startsWith("attr ")) {
                        Check.isTrue(st.contains("#"), f + ": an attribute rule names its type: " + st);
                    }
                }
                if (!st.isEmpty()) {
                    previous = st;
                }
            }
            Check.isTrue(rules > 6, f + ": " + rules + " statements");
        }
    }

    @Test
    public void kindsFollowTheSchemaAndTheClauses() {
        RuleSet r = ChartParts.rules();
        Check.eq(List.of("xml", "mc", "dml", "vml", "graphic", "chart"), r.files(), "load order");
        QName none = null;
        Check.eq(Kind.TEXT, r.text(c("v")), "a cached value is text by default (the visitor decides numbers)");
        Check.eq(Kind.FORMULA, r.text(c("f")), "c:f");
        Check.eq(Kind.NUMFMT, r.text(c("formatCode")), "c:formatCode");
        Check.eq(Kind.NUMFMT, r.attr(c("numFmt"), new QName("", "formatCode")), "c:numFmt/@formatCode");
        Check.eq(Kind.HEADER_FOOTER, r.text(c("oddHeader")), "header text");
        Check.eq(Rule.Ref.REL, r.attrRule(none, c("externalData"), new QName(R, "id")).ref(), "external data");
        Check.eq(Kind.KEEP_BOOL, r.attr(c("autoUpdate"), new QName("", "val")), "autoUpdate");
        Check.eq(Rule.Ref.REL, r.attrRule(none, c("userShapes"), new QName(R, "id")).ref(), "user shapes");
        Check.eq(Kind.KEEP_MEASURE, r.attr(c("gapWidth"), new QName("", "val")), "a percentage-or-number union");
        Check.eq(Kind.IDENT, r.attr(c("ext"), new QName("", "uri")), "extension uri");
        Check.eq("dml-shape", r.attrRule(none, new QName(CDR, "cNvPr"), new QName("", "name")).scope(), "shape");
        Check.eq(Rule.Ref.REL, r.attrRule(new QName(A, "graphicData"), c("chart"), new QName(R, "id")).ref(),
                "the chart a graphic frame holds");
        Check.eq(Kind.KEEP_INT, r.attr(c("axId"), new QName("", "val")), "axis ids");
        for (Rule rule : r.rules()) {
            switch (rule.kind()) {
                case FORMULA -> Check.isTrue(rule.args().isEmpty() || rule.args().get(0).equals("dml-guide"),
                        "spreadsheet formulas have no argument: " + rule.args());
                case NUMFMT, HEADER_FOOTER -> Check.eq(List.of(), rule.args(), rule.kind() + " without arguments");
                case VML_STYLE, FIELD, BASE64 -> {
                }
                case PATH, XPATH, PREFIX_MAP, STYLE_ID -> Check.isTrue(false, "not expected here: " + rule.kind());
                default -> Check.isTrue(rule.kind().built(), "built kind: " + rule.kind());
            }
        }
    }

    @Test
    public void theStandardRegistryClaimsChartParts() throws Exception {
        PartRegistry reg = PartRegistry.standard();
        PartName n = PartName.ofMember("xl/charts/a.xml", 0);
        for (String type : List.of(DML + "chart+xml", DML + "chartshapes+xml", "application/vnd.ms-office.chartstyle+xml",
                "application/vnd.ms-office.chartcolorstyle+xml", "application/vnd.ms-office.chartex+xml")) {
            Check.isTrue(reg.handlerFor(type, List.of(), n) instanceof ChartParts, "claimed: " + type);
        }
        Check.eq("file.text", new ChartParts().id(), "handler id: words of the report vocabulary");
    }

    static QName c(String local) {
        return new QName(C, local);
    }
}

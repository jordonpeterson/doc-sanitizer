package docsan.ooxml.common;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.scramble.Idents;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static docsan.ooxml.common.ChartPartsTest.all;
import static docsan.ooxml.common.ChartPartsTest.one;
import static docsan.ooxml.common.ChartPartsTest.over;
import static docsan.ooxml.common.ChartPartsTest.rel;
import static docsan.ooxml.common.ChartPartsTest.rels;
import static docsan.ooxml.common.ChartPartsTest.skeleton;
import static docsan.ooxml.common.ChartPartsTest.str;

/**
 * SmartArt (work item M5-3; PLAN.md 4 pptx P06, section 6 "one sample per hiding place, including those without a
 * fixture"). A hand-made basic block list diagram with invented words in every place a diagram holds text (the points'
 * text, the cached drawing's text, the layout, style and colour definitions' titles, descriptions, unique ids,
 * categories, layout-node, iterator and style-label names, placeholder text) and two invented numbers as model ids,
 * placed on a slide, in a Word document and in a worksheet drawing. Every planted word is gone, pass 3 passes, the
 * markup is unchanged, the diagram stays linked (model ids, names, unique ids, the data model's link to its drawing),
 * the vocabulary of ECMA-376 is kept, and markup no rule names is refused.
 */
public class DiagramPartsTest {
    static final String DGM = "http://schemas.openxmlformats.org/drawingml/2006/diagram";
    static final String DSP = "http://schemas.microsoft.com/office/drawing/2008/diagram";
    static final String A = ChartPartsTest.A;
    static final String R = ChartPartsTest.R;
    static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    static final String PML = "application/vnd.openxmlformats-officedocument.presentationml.";
    static final String DML = ChartPartsTest.DML;
    static final String MS07 = "http://schemas.microsoft.com/office/2007/relationships/";
    static final List<String> PARTS = List.of("data", "layout", "style", "colors", "drawing");

    /** Every invented word planted in the diagram resources. */
    static final List<String> WORDS = List.of("marrowind", "quentaby", "fenwyck", "ravelstone", "brindlecourt",
            "ottermead", "pellucid", "wexmoor", "harnwick", "slatebury", "corvalis", "tamsworth", "glimmerdale",
            "yarrowfen", "nodequill", "lanthorne", "8823417", "7341298");

    static String resource(String part) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/common/diagram-" + part + ".xml"),
                StandardCharsets.UTF_8);
    }

    static Map<String, String> diagram(Map<String, String> replace) throws IOException {
        Map<String, String> m = new HashMap<>();
        for (String p : PARTS) {
            m.put(p, replace.containsKey(p) ? replace.get(p) : resource(p));
        }
        return m;
    }

    static String diagramOverrides(String folder) {
        return over("/" + folder + "/diagrams/data1.xml", DML + "diagramData+xml")
                + over("/" + folder + "/diagrams/layout1.xml", DML + "diagramLayout+xml")
                + over("/" + folder + "/diagrams/quickStyle1.xml", DML + "diagramStyle+xml")
                + over("/" + folder + "/diagrams/colors1.xml", DML + "diagramColors+xml")
                + over("/" + folder + "/diagrams/drawing1.xml", "application/vnd.ms-office.drawingml.diagramDrawing+xml");
    }

    /** The holder's relationships to the five parts; the data part's extension names rId16, the drawing. */
    static String[] diagramRels(String prefix) {
        return new String[] {rel("rId12", "diagramData", prefix + "diagrams/data1.xml"),
                rel("rId13", "diagramLayout", prefix + "diagrams/layout1.xml"),
                rel("rId14", "diagramQuickStyle", prefix + "diagrams/quickStyle1.xml"),
                rel("rId15", "diagramColors", prefix + "diagrams/colors1.xml"),
                rel("rId16", MS07 + "diagramDrawing", prefix + "diagrams/drawing1.xml")};
    }

    static void addDiagram(ZipMaker z, String folder, Map<String, String> d) {
        z.add(folder + "/diagrams/data1.xml", d.get("data"));
        z.add(folder + "/diagrams/layout1.xml", d.get("layout"));
        z.add(folder + "/diagrams/quickStyle1.xml", d.get("style"));
        z.add(folder + "/diagrams/colors1.xml", d.get("colors"));
        z.add(folder + "/diagrams/drawing1.xml", d.get("drawing"));
    }

    static final String REL_IDS = "<a:graphic><a:graphicData uri=\"" + DGM + "\"><dgm:relIds xmlns:dgm=\"" + DGM
            + "\" xmlns:r=\"" + R + "\" r:dm=\"rId12\" r:lo=\"rId13\" r:qs=\"rId14\" r:cs=\"rId15\"/></a:graphicData>"
            + "</a:graphic>";

    static String slide(String frameName) {
        return "<p:sld xmlns:a=\"" + A + "\" xmlns:p=\"" + P + "\" xmlns:r=\"" + R + "\"><p:cSld><p:spTree>"
                + "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
                + "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"4\" name=\"" + frameName + "\"/>"
                + "<p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x=\"457200\" y=\"2286000\"/>"
                + "<a:ext cx=\"8229600\" cy=\"2400000\"/></p:xfrm>" + REL_IDS + "</p:graphicFrame>"
                + "</p:spTree></p:cSld></p:sld>";
    }

    /** A presentation whose slide holds the diagram; {@code slide2Rels}: a second slide naming the same data part. */
    static byte[] presentation(Map<String, String> d, String slide2Rels) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/ppt/presentation.xml", PML + "presentation.main+xml")
                + over("/ppt/slides/slide1.xml", PML + "slide+xml")
                + (slide2Rels == null ? "" : over("/ppt/slides/slide2.xml", PML + "slide+xml"))
                + diagramOverrides("ppt") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "ppt/presentation.xml")));
        z.add("ppt/presentation.xml", "<p:presentation xmlns:p=\"" + P + "\" xmlns:r=\"" + R + "\"><p:sldIdLst>"
                + "<p:sldId id=\"256\" r:id=\"rId2\"/>" + (slide2Rels == null ? "" : "<p:sldId id=\"257\" r:id=\"rId3\"/>")
                + "</p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>"
                + "</p:presentation>");
        z.add("ppt/_rels/presentation.xml.rels", slide2Rels == null ? rels(rel("rId2", "slide", "slides/slide1.xml"))
                : rels(rel("rId2", "slide", "slides/slide1.xml"), rel("rId3", "slide", "slides/slide2.xml")));
        z.add("ppt/slides/slide1.xml", slide("Diagram Brindlecourt"));
        z.add("ppt/slides/_rels/slide1.xml.rels", rels(diagramRels("../")));
        if (slide2Rels != null) {
            z.add("ppt/slides/slide2.xml", slide("Diagram Ottermead"));
            z.add("ppt/slides/_rels/slide2.xml.rels", slide2Rels);
        }
        addDiagram(z, "ppt", d);
        return z.bytes();
    }

    static byte[] document(Map<String, String> d) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml"
                + ".document.main+xml") + diagramOverrides("word") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "word/document.xml")));
        z.add("word/document.xml", "<w:document xmlns:w=\"" + ChartPartsTest.W + "\" xmlns:wp=\"http://schemas."
                + "openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:a=\"" + A + "\"><w:body><w:p><w:r>"
                + "<w:t>Corvalis memo</w:t></w:r></w:p><w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" "
                + "distL=\"0\" distR=\"0\"><wp:extent cx=\"5486400\" cy=\"3200400\"/><wp:docPr id=\"1\" "
                + "name=\"Diagram Brindlecourt\"/><wp:cNvGraphicFramePr/>" + REL_IDS + "</wp:inline></w:drawing>"
                + "</w:r></w:p></w:body></w:document>");
        z.add("word/_rels/document.xml.rels", rels(diagramRels("")));
        addDiagram(z, "word", d);
        return z.bytes();
    }

    static byte[] workbook(Map<String, String> d) {
        String x = ChartPartsTest.X;
        String sml = ChartPartsTest.SML;
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + ChartPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", sml + "sheet.main+xml") + over("/xl/worksheets/sheet1.xml", sml + "worksheet+xml")
                + over("/xl/drawings/drawing1.xml", "application/vnd.openxmlformats-officedocument.drawing+xml")
                + diagramOverrides("xl") + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "xl/workbook.xml")));
        z.add("xl/workbook.xml", "<workbook xmlns=\"" + x + "\" xmlns:r=\"" + R + "\"><sheets>"
                + "<sheet name=\"Corvalis\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        z.add("xl/_rels/workbook.xml.rels", rels(rel("rId1", "worksheet", "worksheets/sheet1.xml")));
        z.add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + x + "\" xmlns:r=\"" + R + "\"><sheetData/>"
                + "<drawing r:id=\"rId1\"/></worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", rels(rel("rId1", "drawing", "../drawings/drawing1.xml")));
        z.add("xl/drawings/drawing1.xml", "<xdr:wsDr xmlns:xdr=\"" + ChartPartsTest.XDR + "\" xmlns:a=\"" + A + "\">"
                + "<xdr:twoCellAnchor>" + ChartPartsTest.ANCHOR + "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr>"
                + "<xdr:cNvPr id=\"2\" name=\"Diagram Brindlecourt\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>"
                + "<xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm>" + REL_IDS
                + "</xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>");
        z.add("xl/drawings/_rels/drawing1.xml.rels", rels(diagramRels("../")));
        addDiagram(z, "xl", d);
        return z.bytes();
    }

    // ---- what the checks read ---------------------------------------------------------------------------------------

    /** The output diagram of a run: part name to content, and the holder's relationships part. */
    record Out(Map<String, String> parts, String holderRels, ChartPartsTest.Run run) {
        String get(String part) {
            return parts.get(part);
        }
    }

    static Out out(ChartPartsTest.Run r, String folder, String holderRels) {
        Map<String, String> m = new HashMap<>();
        String[] names = {"data1", "layout1", "quickStyle1", "colors1", "drawing1"};
        for (int i = 0; i < names.length; i++) {
            m.put(PARTS.get(i), r.part(folder + "/diagrams/" + names[i] + ".xml"));
        }
        return new Out(m, r.part(holderRels), r);
    }

    /** The model ids of a data and a drawing part, in document order. */
    static List<String> modelIds(String data, String drawing) {
        List<String> ids = new ArrayList<>(all(data,
                "\\b(?:modelId|cxnId|srcId|destId|parTransId|sibTransId|presAssocID)=\"([^\"]*)\""));
        ids.addAll(all(drawing, "<dsp:sp modelId=\"([^\"]*)\""));
        return ids;
    }

    /** Whether {@code a} and {@code b} have the same equality pattern: position by position a bijection. */
    static boolean bijection(List<String> a, List<String> b) {
        if (a.size() != b.size()) {
            return false;
        }
        Map<String, String> f = new HashMap<>();
        Map<String, String> g = new HashMap<>();
        for (int i = 0; i < a.size(); i++) {
            String fa = f.putIfAbsent(a.get(i), b.get(i));
            String gb = g.putIfAbsent(b.get(i), a.get(i));
            if (fa != null && !fa.equals(b.get(i)) || gb != null && !gb.equals(a.get(i))) {
                return false;
            }
        }
        return true;
    }

    static String relIdOf(String rels, String typeEnd) {
        return one(rels, "Id=\"([^\"]*)\" Type=\"[^\"]*/" + typeEnd + "\"");
    }

    /** Everything a sanitized diagram must satisfy, whatever holds it. */
    static void linked(Out o, Map<String, String> in, String holder) throws IOException {
        ChartPartsTest.Run r = o.run();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        ChartPartsTest.noWords(r.members(), "");
        for (String p : PARTS) {
            Check.eq(skeleton(in.get(p)), skeleton(o.get(p)), "the markup of the " + p + " part is unchanged");
        }
        // the graphic frame still names the four parts, the data model its drawing
        String relIds = one(holder, "(<dgm:relIds [^>]*>)");
        Check.eq(relIdOf(o.holderRels(), "diagramData"), one(relIds, "r:dm=\"([^\"]*)\""), "r:dm");
        Check.eq(relIdOf(o.holderRels(), "diagramLayout"), one(relIds, "r:lo=\"([^\"]*)\""), "r:lo");
        Check.eq(relIdOf(o.holderRels(), "diagramQuickStyle"), one(relIds, "r:qs=\"([^\"]*)\""), "r:qs");
        Check.eq(relIdOf(o.holderRels(), "diagramColors"), one(relIds, "r:cs=\"([^\"]*)\""), "r:cs");
        Check.eq(relIdOf(o.holderRels(), "diagramDrawing"), one(o.get("data"), "dataModelExt [^>]*relId=\"([^\"]*)\""),
                "the data model names its drawing by the holder's renumbered relationship");
        Check.isFalse("rId16".equals(relIdOf(o.holderRels(), "diagramDrawing")), "the relationship was renumbered");
        Check.isTrue(o.get("data").contains("<a:ext uri=\"http://schemas.microsoft.com/office/drawing/2008/diagram\">"),
                "the listed extension URI is kept");
        Check.isTrue(o.get("data").contains("minVer=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\""),
                "minVer, a namespace URI, kept");
        // model ids: the same pattern in data and drawing, every one regenerated in its type
        List<String> before = modelIds(in.get("data"), in.get("drawing"));
        List<String> after = modelIds(o.get("data"), o.get("drawing"));
        Check.isTrue(bijection(before, after), "model ids keep their equality pattern across data and drawing");
        Set<String> common = new HashSet<>(before);
        common.retainAll(after);
        Check.isTrue(common.isEmpty(), "every model id regenerated: " + common);
        for (int i = 0; i < before.size(); i++) {
            String b = before.get(i);
            String a = after.get(i);
            Check.isTrue(b.startsWith("{") ? a.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-[89AB][0-9A-F]{3}-"
                    + "[0-9A-F]{12}}") : a.matches("[1-9][0-9]{" + (b.length() - 1) + "}"), b + " -> " + a);
        }
        Check.isTrue(new HashSet<>(all(o.get("data"), "<dgm:pt modelId=\"([^\"]*)\"")).containsAll(
                all(o.get("drawing"), "<dsp:sp modelId=\"([^\"]*)\"")), "every drawn shape names a point");
        Check.isTrue(bijection(all(in.get("layout"), "\\b(?:modelId|srcId|destId)=\"([^\"]*)\""),
                all(o.get("layout"), "\\b(?:modelId|srcId|destId)=\"([^\"]*)\"")), "sample data keeps its links");
        // names and the references to them
        Set<String> nodes = new HashSet<>(all(o.get("layout"), "<dgm:layoutNode name=\"([^\"]*)\""));
        Check.isTrue(nodes.containsAll(all(o.get("data"), "presName=\"([^\"]*)\"")), "presName names layout nodes");
        Check.isTrue(nodes.containsAll(all(o.get("layout"), "(?:forName|refForName)=\"([^\"]*)\"")),
                "constraints name layout nodes");
        Set<String> labels = new LinkedHashSet<>(all(o.get("style"), "<dgm:styleLbl name=\"([^\"]*)\""));
        Check.eq(labels, new LinkedHashSet<>(all(o.get("colors"), "<dgm:styleLbl name=\"([^\"]*)\"")),
                "style and colour labels alike");
        Check.isTrue(labels.containsAll(all(o.get("data") + o.get("layout"), "(?:presStyleLbl|styleLbl)=\"([^\"]*)\"")),
                "every style label used is defined");
        String lo = one(o.get("layout"), "uniqueId=\"([^\"]*)\"");
        Check.eq(lo, one(o.get("data"), "loTypeId=\"([^\"]*)\""), "loTypeId names the layout");
        Check.eq(one(o.get("style"), "uniqueId=\"([^\"]*)\""), one(o.get("data"), "qsTypeId=\"([^\"]*)\""), "qsTypeId");
        Check.eq(one(o.get("colors"), "uniqueId=\"([^\"]*)\""), one(o.get("data"), "csTypeId=\"([^\"]*)\""), "csTypeId");
        Check.eq(Set.of(lo), new HashSet<>(all(o.get("data"), "presId=\"([^\"]*)\"")), "presId names the layout");
        Check.eq(one(o.get("layout"), "<dgm:cat type=\"([^\"]*)\""), one(o.get("data"), "loCatId=\"([^\"]*)\""),
                "loCatId names the layout's category");
        // text: the cached drawing shows the points' text
        List<String> text = all(o.get("data"), "<a:t>([^<]*)</a:t>");
        Check.eq(text, all(o.get("drawing"), "<a:t>([^<]*)</a:t>"), "data text and drawing text map alike");
        Check.eq(3, text.size(), "three points");
        // the vocabulary of ECMA-376 kept
        for (String v : List.of("type=\"snake\"", "<dgm:param type=\"grDir\" val=\"tL\"/>", "val=\"sameDir\"",
                "fact=\"NaN\"", "val=\"INF\"", "axis=\"followSib\" ptType=\"sibTrans\" cnt=\"1\"",
                "func=\"var\" arg=\"dir\" op=\"equ\" val=\"norm\"", "type=\"primFontSz\" for=\"ch\"", "fact=\"0.6\"",
                "r:blip=\"\"", "type=\"rect\"", "pri=\"10100\"/>")) {
            Check.isTrue(o.get("layout").contains(v) || o.get("style").contains(v), "kept: " + v);
        }
        Check.isTrue(o.get("colors").contains("<dgm:fillClrLst meth=\"repeat\"><a:schemeClr val=\"accent1\"/>"),
                "colour lists kept");
    }

    // ---- the tests --------------------------------------------------------------------------------------------------

    @Test
    public void aSlideDiagramIsScrambledAndStaysLinked() throws Exception {
        Map<String, String> in = diagram(Map.of());
        ChartPartsTest.Run r = ChartPartsTest.run(presentation(in, null), "pptx");
        Out o = out(r, "ppt", "ppt/slides/_rels/slide1.xml.rels");
        linked(o, in, r.part("ppt/slides/slide1.xml"));
        Check.isFalse(r.part("ppt/slides/slide1.xml").contains("Diagram Brindlecourt"), "the frame's name");
    }

    @Test
    public void aWordDiagramIsScrambledAndStaysLinked() throws Exception {
        Map<String, String> in = diagram(Map.of());
        ChartPartsTest.Run r = ChartPartsTest.run(document(in), "docx");
        linked(out(r, "word", "word/_rels/document.xml.rels"), in, r.part("word/document.xml"));
    }

    @Test
    public void aWorksheetDiagramIsScrambledAndStaysLinked() throws Exception {
        Map<String, String> in = diagram(Map.of());
        ChartPartsTest.Run r = ChartPartsTest.run(workbook(in), "xlsx");
        linked(out(r, "xl", "xl/drawings/_rels/drawing1.xml.rels"), in, r.part("xl/drawings/drawing1.xml"));
    }

    @Test
    public void reSanitizingTheOutputWorks() throws Exception {
        ChartPartsTest.Run once = ChartPartsTest.run(presentation(diagram(Map.of()), null), "pptx");
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, byte[]> e : once.members().entrySet()) {
            z.add(e.getKey(), e.getValue());
        }
        ChartPartsTest.Run twice = ChartPartsTest.run(z.bytes(), "pptx");
        Check.isTrue(twice.check().passed(), "pass 3 passes on the output (X-01)");
        Out o = out(twice, "ppt", "ppt/slides/_rels/slide1.xml.rels");
        Check.eq(relIdOf(o.holderRels(), "diagramDrawing"), one(o.get("data"), "relId=\"([^\"]*)\""), "still linked");
    }

    /** A data part two slides name: its link to the drawing is mapped only where every holder writes it alike. */
    @Test
    public void aDataPartTwoHoldersDisagreeOnIsUnlinkedNotKept() throws Exception {
        Map<String, String> in = diagram(Map.of());
        String agree = rels(diagramRels("../"));
        ChartPartsTest.Run r = ChartPartsTest.run(presentation(in, agree), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.eq(relIdOf(r.part("ppt/slides/_rels/slide1.xml.rels"), "diagramDrawing"),
                one(r.part("ppt/diagrams/data1.xml"), "relId=\"([^\"]*)\""), "two holders that agree");
        String disagree = rels(rel("rId12", "diagramData", "../diagrams/data1.xml"),
                rel("rId13", "diagramLayout", "../diagrams/layout1.xml"),
                rel("rId14", "diagramQuickStyle", "../diagrams/quickStyle1.xml"),
                rel("rId15", "diagramColors", "../diagrams/colors1.xml"),
                rel("rId3", MS07 + "diagramDrawing", "../diagrams/drawing1.xml"));
        r = ChartPartsTest.run(presentation(in, disagree), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String relId = one(r.part("ppt/diagrams/data1.xml"), "relId=\"([^\"]*)\"");
        Check.isFalse(relId.equals("rId16") || relId.matches("rId[0-9]+"), "rId16 is not slide 2's: scrambled, "
                + relId);
    }

    @Test
    public void valuesOutsideTheVocabularyAreScrambled() throws Exception {
        Map<String, String> in = diagram(Map.of(
                "layout", resource("layout").replace("<dgm:param type=\"off\" val=\"ctr\"/></dgm:alg></dgm:if>",
                        "<dgm:param type=\"off\" val=\"Wexmoor\"/></dgm:alg></dgm:if>")
                        .replace("fact=\"0.6\"", "fact=\"882341.75\""),
                // an extension with a URI the table does not list (dsp:dataModelExt is admitted under its own URI only:
                // dataModelExtIsAdmittedOnlyWhereTheSpecificationPutsIt)
                "data", resource("data").replaceAll("<dgm:extLst>.*</dgm:extLst>",
                        "<dgm:extLst><a:ext uri=\"{9F3C2A1B-4D5E-4F60-8A7B-1C2D3E4F5A6B}\"/></dgm:extLst>")));
        ChartPartsTest.Run r = ChartPartsTest.run(presentation(in, null), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String layout = r.part("ppt/diagrams/layout1.xml");
        Check.isTrue(layout.contains("<dgm:param type=\"off\" val=\"ctr\"/>"), "a word of the union kept");
        Check.isFalse(layout.toLowerCase(Locale.ROOT).contains("wexmoor"), "a string the union admits is scrambled");
        Check.isFalse(layout.contains("882341.75"), "a decimal beyond a measure's digits is scrambled");
        Check.isFalse(r.part("ppt/diagrams/data1.xml").contains("9F3C2A1B"), "an unlisted extension URI regenerated");
    }

    /** The layout part of {@code resource("layout")} with {@code n} in every slot that keeps a number (review M5-3-a F1). */
    private static String layoutWith(String n, String list) throws IOException {
        return resource("layout")
                .replace("<dgm:cat type=\"Wexmoor\" pri=\"400\"/>", "<dgm:cat type=\"Wexmoor\" pri=\"" + n + "\"/>")
                .replace("fact=\"0.6\"", "fact=\"" + n + "\"")
                .replace("op=\"equ\" val=\"65\"", "op=\"equ\" val=\"" + n + "\"")
                .replace("<dgm:rule type=\"primFontSz\" val=\"5\" fact=\"NaN\" max=\"NaN\"/>",
                        "<dgm:rule type=\"primFontSz\" val=\"" + n + "\" fact=\"" + n + "\" max=\"" + n + "\"/>")
                .replace("ptType=\"sibTrans\" cnt=\"1\">", "ptType=\"sibTrans\" cnt=\"" + list + "\" st=\"" + list
                        + "\" step=\"" + list + "\">")
                .replace("type=\"rect\" r:blip=\"\"", "type=\"rect\" rot=\"" + n + "\" zOrderOff=\"" + n + "\" r:blip=\"\"")
                .replace("<dgm:presOf axis=\"desOrSelf\" ptType=\"node\"/>", "<dgm:presOf axis=\"desOrSelf\" ptType=\"node\""
                        + " cnt=\"" + list + "\" st=\"" + list + "\" step=\"" + list + "\"/>")
                .replace("<dgm:param type=\"off\" val=\"ctr\"/>", "<dgm:param type=\"off\" val=\"" + n + "\"/>");
    }

    private static String dataWith(String n) throws IOException {
        return resource("data").replaceFirst("srcOrd=\"1\"", "srcOrd=\"" + n + "\"")
                .replace("destOrd=\"0\"", "destOrd=\"" + n + "\"")
                .replace("presStyleCnt=\"3\"", "presStyleCnt=\"" + n + "\"")
                .replace("presStyleIdx=\"1\"", "presStyleIdx=\"" + n + "\"");
    }

    private static String items(int count) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            b.append(i == 1 ? "" : " ").append(i);
        }
        return b.toString();
    }

    /**
     * Review M5-3-a F1: the numbers a diagram keeps are those a real diagram holds. A nine-digit value in any slot is
     * scrambled (never kept, never refused); a five-digit value, and a list of 64 of them, is kept; a list of 100 is
     * scrambled. The layout numbers of unbounded types keep at most six significant digits.
     */
    @Test
    public void nineDigitNumbersAreScrambledAndShortOnesKept() throws Exception {
        for (String n : List.of("12345", "99999")) {
            Map<String, String> in = diagram(Map.of("layout", layoutWith(n, "7 8 9"), "data", dataWith(n)));
            ChartPartsTest.Run r = ChartPartsTest.run(presentation(in, null), "pptx");
            Check.isTrue(r.check().passed(), "pass 3 passes");
            String layout = r.part("ppt/diagrams/layout1.xml");
            Check.eq(count(in.get("layout"), n), count(layout, n), "short numbers kept in the layout: " + n);
            Check.eq(count(in.get("data"), n), count(r.part("ppt/diagrams/data1.xml"), n), "and in the data: " + n);
            Check.eq(6, count(layout, "\"7 8 9\""), "short lists kept");
        }
        String nine = "482917365";
        Map<String, String> in = diagram(Map.of("layout", layoutWith(nine, nine + " -" + nine), "data", dataWith(nine)));
        ChartPartsTest.Run r = ChartPartsTest.run(presentation(in, null), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (String part : List.of("layout", "data")) {
            String out = r.part("ppt/diagrams/" + (part.equals("data") ? "data1" : "layout1") + ".xml");
            Check.isFalse(out.contains("482917365"), "a nine-digit number in the " + part + " part is scrambled");
        }
        // six significant digits, however written; more is scrambled
        for (String kept : List.of("123456", "0.123456", "1234.56", "100000", "-654321", "0.001234")) {
            Check.eq(1, count(factOut(kept), kept), "kept: " + kept);
        }
        for (String lost : List.of("1234567", "123456.5", "123456.78", "0.1234567", "12345678901", "1e3", "4.8e8")) {
            Check.eq(0, count(factOut(lost), "\"" + lost + "\""), "scrambled: " + lost);
        }
        // lists: 64 items kept, 100 scrambled
        in = diagram(Map.of("layout", layoutWith("5", items(64))));
        r = ChartPartsTest.run(presentation(in, null), "pptx");
        Check.eq(6, count(r.part("ppt/diagrams/layout1.xml"), "\"" + items(64) + "\""), "a list of 64 kept");
        in = diagram(Map.of("layout", layoutWith("5", items(100))));
        r = ChartPartsTest.run(presentation(in, null), "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.eq(0, count(r.part("ppt/diagrams/layout1.xml"), items(100)), "a list of 100 is scrambled, not kept");
    }

    /** The layout part of a run whose input has {@code n} as the factor of a constraint. */
    private static String factOut(String n) throws Exception {
        Map<String, String> in = diagram(Map.of("layout", resource("layout").replace("fact=\"0.6\"",
                "fact=\"" + n + "\"")));
        return ChartPartsTest.run(presentation(in, null), "pptx").part("ppt/diagrams/layout1.xml");
    }

    private static int count(String s, String of) {
        int n = 0;
        for (int i = s.indexOf(of); i >= 0; i = s.indexOf(of, i + of.length())) {
            n++;
        }
        return n;
    }

    /** Review M5-3-b note 1: dsp:dataModelExt is admitted in the data part, once, under the 2008 diagram URI only. */
    @Test
    public void dataModelExtIsAdmittedOnlyWhereTheSpecificationPutsIt() throws Exception {
        String data = resource("data");
        int at = data.indexOf("<dgm:extLst>");
        String ext = data.substring(at, data.indexOf("</dgm:extLst>") + "</dgm:extLst>".length());
        String inner = ext.substring(ext.indexOf("<dsp:dataModelExt"), ext.indexOf("</a:ext>"));
        List<Map<String, String>> bad = List.of(
                Map.of("data", data.replace(ext, ext.replace("</a:ext>", "</a:ext><a:ext uri=\"{C62137D5-CB1D-491B-B009-"
                        + "E17868A290BF}\">" + inner + "</a:ext>"))),
                Map.of("data", data.replace(ext, ext.replace("uri=\"http://schemas.microsoft.com/office/drawing/2008/"
                        + "diagram\"", "uri=\"{C62137D5-CB1D-491B-B009-E17868A290BF}\""))),
                Map.of("data", data.replace(ext, ext.replace("</a:ext>", inner + "</a:ext>"))),
                Map.of("layout", resource("layout").replace("<dgm:ruleLst/>", "<dgm:ruleLst/>" + ext)),
                Map.of("layout", resource("layout").replaceFirst("</dgm:layoutDef>\\s*$", ext + "</dgm:layoutDef>")),
                Map.of("data", data.replace(ext, "<dgm:extLst><a:ext uri=\"http://schemas.microsoft.com/office/drawing/"
                        + "2008/diagram\"><a:ext>" + inner + "</a:ext></a:ext></dgm:extLst>")));
        for (Map<String, String> b : bad) {
            SanitizeException x = Check.fails(SanitizeException.class,
                    () -> ChartPartsTest.run(presentation(diagram(b), null), "pptx"), "refused: " + b.keySet());
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
            Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "markup no rule admits there");
        }
        Check.isTrue(ChartPartsTest.run(presentation(diagram(Map.of()), null), "pptx").check().passed(),
                "in its place it is admitted");
    }

    @Test
    public void markupNoRuleNamesIsRefused() throws Exception {
        String ext = "<dgm:extLst><a:ext uri=\"{C62137D5-CB1D-491B-B009-E17868A290BF}\"><dgm14:cNvPr xmlns:dgm14="
                + "\"http://schemas.microsoft.com/office/drawing/2010/diagram\" id=\"0\" name=\"\" descr=\"Pellucid\"/>"
                + "</a:ext></dgm:extLst></dgm:pt>";
        String data = resource("data");
        int doc = data.indexOf("</dgm:pt>");
        List<Map<String, String>> bad = List.of(
                Map.of("data", data.substring(0, doc) + ext + data.substring(doc + "</dgm:pt>".length())),
                Map.of("data", data.replaceFirst("<dgm:pt ", "<dgm:pt quillbarrow=\"1\" ")),
                Map.of("drawing", resource("drawing").replace("<dsp:grpSpPr/>", "<dsp:grpSpPr/><dsp:quillbarrow/>")),
                Map.of("layout", resource("layout").replace("<dgm:ruleLst/>", "<dgm:ruleLst/><dgm:quillbarrow/>")));
        for (Map<String, String> b : bad) {
            SanitizeException x = Check.fails(SanitizeException.class,
                    () -> ChartPartsTest.run(presentation(diagram(b), null), "pptx"), "refused: " + b.keySet());
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
            Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "a name no rule knows");
        }
    }

    // ---- the tables -------------------------------------------------------------------------------------------------

    /** Every statement of the diagram table says what justifies it; every attribute rule names its type. */
    @Test
    public void everyRuleCitesItsSource() throws Exception {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/rules/diagram.rules"), StandardCharsets.UTF_8);
        String previous = "";
        int elements = 0;
        for (String line : lines) {
            String st = line.strip();
            if (st.startsWith("element ") || st.startsWith("attr ") || st.startsWith("vocab ")) {
                Check.isTrue(st.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                        && !st.startsWith("vocab "), "no source for: " + st);
                if (st.startsWith("attr ")) {
                    Check.isTrue(st.contains("#"), "an attribute rule names its type: " + st);
                }
                if (st.startsWith("element ")) {
                    elements++;
                }
            }
            if (!st.isEmpty()) {
                previous = st;
            }
        }
        Check.isTrue(elements > 75, "every dgm: element of the schema and the drawing part's: " + elements);
    }

    static QName dgm(String local) {
        return new QName(DGM, local);
    }

    static QName at(String local) {
        return new QName("", local);
    }

    @Test
    public void kindsFollowTheSchema() {
        RuleSet r = DiagramParts.rules();
        QName none = null;
        Rule model = r.attrRule(none, dgm("pt"), at("modelId"));
        Check.isTrue(model.kind() == Kind.IDENT && model.shape() == Idents.Shape.MODEL, "dgm:ST_ModelId");
        for (String a : List.of("srcId", "destId", "parTransId", "sibTransId", "modelId")) {
            Check.eq(Idents.Shape.MODEL, r.attrRule(none, dgm("cxn"), at(a)).shape(), "cxn/@" + a);
        }
        Check.eq(Idents.Shape.MODEL, r.attrRule(none, new QName(DSP, "sp"), at("modelId")).shape(), "dsp:sp/@modelId");
        Check.eq(Kind.TEXT, r.attrRule(none, dgm("cxn"), at("presId")).kind(), "presId names a layout: text");
        Rule val = r.attrRule(none, dgm("param"), at("val"));
        Check.isTrue(val.kind() == Kind.KEEP_MEASURE && val.vocabulary().containsAll(Set.of("tL", "sameDir", "true",
                "NaN", "fromL", "bCtrDes", "radial")), "dgm:ST_ParameterVal: its enumerations' words and numbers");
        Rule st = r.attrRule(none, dgm("forEach"), at("st"));
        Check.isTrue(st.kind() == Kind.KEEP_INT && st.list() && st.min() == -99999 && st.max() == 99999,
                "dgm:ST_Ints, narrowed to what a diagram holds (review M5-3-a F1)");
        Check.isTrue(val.args().contains("short"), "a parameter's number keeps at most 6 significant digits");
        Rule ord = r.attrRule(none, dgm("cxn"), at("srcOrd"));
        Check.isTrue(ord.min() == 0 && ord.max() == 99999, "an ordinal: 0..99999");
        Check.isTrue(r.attrRule(none, dgm("forEach"), at("axis")).list(), "dgm:ST_AxisTypes: a list");
        Rule fv = r.attrRule(none, dgm("if"), at("val"));
        Check.isTrue(fv.kind() == Kind.KEEP_INT && fv.vocabulary().containsAll(Set.of("norm", "true", "exact")),
                "dgm:ST_FunctionValue");
        for (String[] t : new String[][] {{"title", "val"}, {"desc", "val"}, {"layoutNode", "name"},
                {"layoutNode", "styleLbl"}, {"styleLbl", "name"}, {"cat", "type"}, {"layoutDef", "uniqueId"},
                {"prSet", "presName"}, {"prSet", "loTypeId"}, {"prSet", "phldrT"}, {"constr", "forName"},
                {"forEach", "ref"}, {"choose", "name"}}) {
            Check.eq(Kind.TEXT, r.attrRule(none, dgm(t[0]), at(t[1])).kind(), t[0] + "/@" + t[1] + " is text");
        }
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, dgm("alg"), at("type")).kind(), "algorithm types");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, dgm("constr"), at("type")).kind(), "constraint types");
        Check.eq(Kind.KEEP_NS, r.attrRule(none, dgm("layoutDef"), at("minVer")).kind(), "minVer");
        Check.eq(Rule.Ref.REL, r.attrRule(none, dgm("shape"), new QName(R, "blip")).ref(), "r:blip");
        Check.eq(Rule.Ref.REL, r.attrRule(new QName(A, "ext"), new QName(DSP, "dataModelExt"), at("relId")).ref(),
                "dataModelExt/@relId");
        Check.isFalse(r.knowsName(new QName("http://schemas.microsoft.com/office/drawing/2010/diagram", "cNvPr")),
                "dgm14 is not covered (H-1)");
        RuleSet g = DrawingRules.load();
        Check.eq(Rule.Ref.REL, g.attrRule(new QName(A, "graphicData"), dgm("relIds"), new QName(R, "dm")).ref(),
                "every drawing-capable rule set knows the frame's reference");
    }

    @Test
    public void theStandardRegistryClaimsDiagramParts() throws Exception {
        PartRegistry reg = PartRegistry.standard();
        PartName n = PartName.ofMember("ppt/diagrams/data1.xml", 0);
        for (String t : List.of(DML + "diagramData+xml", DML + "diagramLayout+xml", DML + "diagramStyle+xml",
                DML + "diagramColors+xml", "application/vnd.ms-office.drawingml.diagramDrawing+xml")) {
            Check.isTrue(reg.handlerFor(t, List.of(), n) instanceof DiagramParts, "claimed: " + t);
        }
    }
}

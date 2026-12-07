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
import docsan.image.ImageKit;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.opc.NestedPackageHandler;
import docsan.opc.OpcHandler;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.opc.RemovalHandler;
import docsan.report.PartRecord;
import docsan.report.WarningCode;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.text.Units;
import docsan.xml.XmlRewriter;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The shared DrawingML and VML rule tables (M3-5): every rule cites its source and uses a kind that exists; hand-made
 * DrawingML and VML samples go through them in strict mode with nothing of the input left but what a rule kept; the
 * drawing part handlers work inside a package. Every word is invented.
 */
public class DrawingRulesTest {
    static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    static final String V = "urn:schemas-microsoft-com:vml";
    static final String X = "urn:schemas-microsoft-com:office:excel";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    record Out(String xml, KeptTokens kept, List<WarningCode> warnings) {
    }

    static String resource(String name) throws Exception {
        return Files.readString(TestPaths.resource("docsan/ooxml/common/" + name), StandardCharsets.UTF_8);
    }

    static Out run(String xml, Options.Strictness s, UnaryOperator<String> rels) throws Exception {
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("drawing".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(xml));
        KeptTokens kept = new KeptTokens();
        List<WarningCode> warnings = new ArrayList<>();
        RuleVisitor.Policy policy = new RuleVisitor.Policy(s, 2, warnings::add);
        ValueRewriter values = DrawingRules.plug(new ValueRewriter(engine, kept), new VmlStyle(engine, kept, policy),
                new ShapeGuides(engine, kept));
        RuleVisitor v = new RuleVisitor(DrawingRules.load(), values, kept, policy, rels);
        byte[] out = XmlRewriter.rewrite(xml.getBytes(StandardCharsets.UTF_8), v, Budget.unlimited()).bytes();
        return new Out(new String(out, StandardCharsets.UTF_8), kept, warnings);
    }

    static Out strict(String xml) throws Exception {
        return run(xml, Options.Strictness.STRICT, id -> id.equals("rId9") ? "rId2" : id.equals("rId7") ? "rId1"
                : id.equals("rId3") ? "rId1" : id.equals("rId4") ? "rId3" : null);
    }

    /** Output tokens that are input tokens and were not kept on purpose: what pass 3 would find. */
    static Set<String> survivors(String in, Out out) {
        Set<String> s = new TreeSet<>(Units.tokens(out.xml()));
        s.retainAll(Units.tokens(in));
        s.removeIf(out.kept());
        return s;
    }

    static String attr(String xml, String element, String attr) {
        Matcher m = Pattern.compile("<" + Pattern.quote(element) + "\\b[^>]*?\\s" + Pattern.quote(attr)
                + "=\"([^\"]*)\"").matcher(xml);
        Check.isTrue(m.find(), "found " + element + "/@" + attr);
        return m.group(1);
    }

    static String text(String xml, String element) {
        Matcher m = Pattern.compile("<" + Pattern.quote(element) + "(?:\\s[^>]*)?>([^<]*)<").matcher(xml);
        Check.isTrue(m.find(), "found text of " + element);
        return m.group(1);
    }

    static void clean(String in, Out out, String... words) {
        Check.eq(Set.of(), survivors(in, out), "no unkept input token in the output");
        Check.eq(List.of(), out.warnings(), "no warnings");
        for (String w : words) {
            Check.isFalse(out.xml().contains(w), "scrambled: " + w);
        }
    }

    static SanitizeException refused(String xml) {
        return Check.fails(SanitizeException.class, () -> strict(xml), "refused");
    }

    // ---- the tables -------------------------------------------------------------------------------------------------

    /** Every statement of the two tables says what justifies it: a comment on its line or right above it. */
    @Test
    public void everyRuleCitesItsSource() throws Exception {
        for (String f : DrawingRules.FILES) {
            List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                    .resolve("src/main/resources/docsan/rules/" + f + ".rules"), StandardCharsets.UTF_8);
            String previous = "";
            int rules = 0;
            for (String line : lines) {
                String s = line.strip();
                if (s.startsWith("element ") || s.startsWith("attr ") || s.startsWith("vocab ")) {
                    rules++;
                    Check.isTrue(s.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                            && !s.startsWith("vocab "), f + ": no source for: " + s);
                    if (s.startsWith("attr ")) {
                        Check.isTrue(s.contains("#"), f + ": an attribute rule names its type: " + s);
                    }
                }
                if (!s.isEmpty()) {
                    previous = s;
                }
            }
            // graphic.rules (M4-5) is the short table of graphic objects by reference; the two generated tables are long
            Check.isTrue(rules > (f.equals("graphic") ? 6 : 900), f + ": " + rules + " statements");
        }
    }

    /** The kinds the tables use exist, and a kind that is not built is named with the arguments its builder reads. */
    @Test
    public void everyRuleUsesAKindWithItsArguments() {
        RuleSet rules = DrawingRules.load();
        Check.eq(List.of("xml", "mc", "dml", "vml", "graphic"), rules.files(), "load order (graphic: M4-5)");
        int vml = 0;
        int guides = 0;
        for (Rule r : rules.rules()) {
            switch (r.kind()) {
                case VML_STYLE -> {
                    vml++;
                    Check.isTrue(VmlStyle.syntax(r) != null, "VML_STYLE names a syntax: " + r.args());
                }
                case FORMULA -> {
                    Check.isTrue(r.args().isEmpty() || r.args().size() == 2 && r.args().get(0).equals("dml-guide")
                            && Set.of("name", "formula", "coordinate", "angle").contains(r.args().get(1)),
                            "FORMULA " + r.args());
                    guides += r.args().isEmpty() ? 0 : 1;
                }
                case FIELD, BASE64 -> Check.eq(List.of(), r.args(), "no arguments");
                case PATH, NUMFMT, HEADER_FOOTER, XPATH, PREFIX_MAP, STYLE_ID ->
                        Check.isTrue(false, "kind not expected in the drawing tables: " + r.kind());
                default -> Check.isTrue(r.kind().built(), "built kind: " + r.kind());
            }
        }
        Check.isTrue(vml > 100 && guides > 20, "counts " + vml + " " + guides);
    }

    /** A few lookups that the item's description names: the kind follows the schema type. */
    @Test
    public void kindsFollowTheSchemaTypes() {
        RuleSet r = DrawingRules.load();
        QName none = null;
        Check.eq(Kind.TEXT, r.textRule(none, new QName(A, "t")).kind(), "a:t is xsd:string");
        Check.eq("dml-shape", r.attrRule(none, new QName(WP, "docPr"), new QName("", "name")).scope(), "shape names");
        Check.eq(Kind.TEXT, r.attrRule(none, new QName(WP, "docPr"), new QName("", "descr")).kind(), "alt text");
        Check.eq(Kind.TEXT, r.attrRule(none, new QName(WP, "docPr"), new QName("", "title")).kind(), "title");
        Check.eq(Rule.Ref.REL, r.attrRule(none, new QName(A, "blip"), new QName(R, "embed")).ref(), "r:embed");
        Check.eq(Rule.Ref.REL, r.attrRule(none, new QName(A, "blip"), new QName(R, "link")).ref(), "r:link");
        Check.eq(Rule.Ref.REL, r.attrRule(none, new QName(A, "hlinkHover"), new QName(R, "id")).ref(), "r:id");
        Check.eq(Kind.TEXT, r.attrRule(none, new QName(A, "hlinkClick"), new QName("", "tooltip")).kind(), "tooltip");
        Check.eq(Kind.KEEP_MEASURE, r.attrRule(none, new QName(A, "off"), new QName("", "x")).kind(), "coordinate");
        Check.eq(Kind.KEEP_COLOR, r.attrRule(none, new QName(A, "srgbClr"), new QName("", "val")).kind(), "colour");
        Check.eq(Kind.KEEP_FONT, r.attrRule(none, new QName(A, "latin"), new QName("", "typeface")).kind(), "font");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, new QName(A, "prstGeom"), new QName("", "prst")).kind(), "enum");
        Check.eq(List.of("dml-guide", "formula"), r.attrRule(none, new QName(A, "gd"), new QName("", "fmla")).args(),
                "guide");
        Check.eq(Kind.KEEP_ENUM, r.textRule(new QName(WP, "positionH"), new QName(WP, "align")).kind(), "align H");
        Check.isTrue(r.textRule(new QName(WP, "positionH"), new QName(WP, "align")).vocabulary().contains("left")
                && r.textRule(new QName(WP, "positionV"), new QName(WP, "align")).vocabulary().contains("top"),
                "wp:align has the vocabulary of its parent's type");
        Check.isFalse(r.knows(null, new QName(WP, "align")), "only under its parents");
        Check.eq(List.of("style"), r.attrRule(none, new QName(V, "shape"), new QName("", "style")).args(), "style");
        Check.eq(List.of("path"), r.attrRule(none, new QName(V, "shapetype"), new QName("", "path")).args(), "path");
        Check.eq(Kind.KEEP_REF, r.attrRule(none, new QName(V, "shape"), new QName("", "id")).kind(),
                "VML shape ids: Office's generated form kept, any other scrambled as text (M4-4)");
        Check.eq(List.of("spid"), r.attrRule(none, new QName(V, "shape"), new QName("", "id")).args(), "spid");
        Check.eq(Kind.TEXT, r.attrRule(none, new QName(V, "fill"), new QName("", "id")).kind(), "other VML ids");
        Check.eq(Kind.KEEP_INT, r.textRule(none, new QName(X, "Row")).kind(), "x:Row");
        Check.eq(Kind.FORMULA, r.textRule(none, new QName(X, "FmlaLink")).kind(), "x:FmlaLink");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, new QName(X, "ClientData"), new QName("", "ObjectType")).kind(),
                "object type");
    }

    // ---- samples ----------------------------------------------------------------------------------------------------

    @Test
    public void floatingWordShape() throws Exception {
        String in = resource("word-anchor.xml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Quellmarsh", "Harbor", "Brandiwick", "tannery", "ledger", "Ostrevane", "Fenwhistle", "quarry",
                "Invented");
        Check.eq(in.length(), o.length(), "every value kept its length");
        Check.eq("251659264", attr(o, "wp:anchor", "relativeHeight"), "z-order kept");
        Check.eq("114300", attr(o, "wp:anchor", "distL"), "wrap distance kept");
        Check.eq("center", text(o, "wp:align"), "alignment kept");
        Check.eq("-127000", text(o, "wp:posOffset"), "offset kept");
        Check.eq("12", attr(o, "wp:docPr", "id"), "drawing id kept");
        Check.eq("rId2", attr(o, "a:hlinkClick", "r:id"), "hyperlink id mapped through the plan");
        Check.eq("5400000", attr(o, "a:xfrm", "rot"), "angle kept");
        Check.eq("1F497D", attr(o, "a:srgbClr", "val"), "colour kept");
        Check.eq("75%", attr(o, "a:lumMod", "val"), "percentage kept");
        Check.eq("sysDash", attr(o, "a:prstDash", "val"), "enumeration kept");
        Check.eq("http://schemas.microsoft.com/office/word/2010/wordprocessingShape",
                attr(o, "a:graphicData", "uri"), "graphic kind kept");
        Check.eq("40000", text(o, "wp14:pctWidth"), "extension measure kept");
        Check.eq("margin", attr(o, "wp14:sizeRelH", "relativeFrom"), "extension enumeration kept");
        String anchorId = attr(o, "wp:anchor", "wp14:anchorId");
        Check.isTrue(anchorId.matches("[0-9A-F]{8}") && !anchorId.equals("3F2A19C4"), "Word's id regenerated");
        String creation = attr(o, "a16:creationId", "id");
        Check.isTrue(creation.matches("\\{[0-9A-F-]{36}}") && !creation.contains("0A1B2C3D"), "GUID regenerated");
        // review M4-5-a 4 (manager's decision): a listed extension URI, whose content the rules handle, is kept
        Check.isTrue(o.contains("uri=\"{FF2B5EF4-FFF2-40B4-BE49-F238E27FC236}\""), "a16 extension URI kept");
        Check.isTrue(out.kept().count("KEEP_MEASURE") > 10 && out.kept().count("KEEP_REF") >= 2, "kept by kind");
    }

    @Test
    public void inlineWordPicture() throws Exception {
        String in = resource("word-inline.xml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Quellmarsh", "Harbor", "Corvine", "silo");
        Check.eq(attr(o, "wp:docPr", "name"), attr(o, "pic:cNvPr", "name"), "one name maps the same everywhere");
        Check.eq("rId1", attr(o, "a:blip", "r:embed"), "image reference mapped through the plan");
        Check.eq("print", attr(o, "a:blip", "cstate"), "enumeration kept");
        Check.eq("1250", attr(o, "a:srcRect", "l"), "crop kept");
        Check.eq("0", attr(o, "a14:useLocalDpi", "val"), "extension boolean kept");
    }

    @Test
    public void tableTextFieldsAndHyperlinks() throws Exception {
        String in = resource("slide-table.xml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Thistlewade", "granary", "audit", "Pellucid", "marrowfen", "Marrowfen", "4417829");
        Check.eq("slidenum", attr(o, "a:fld", "type"), "field type kept");
        Check.isFalse(attr(o, "a:fld", "id").contains("B6F15528"), "field id regenerated");
        Check.isFalse(o.contains("5C22544A"), "table style id regenerated");
        Check.eq("ppaction://hlinksldjump", attr(o, "a:hlinkClick", "action"), "parameterless action kept");
        Check.eq("rId3", attr(o, "a:hlinkClick", "r:id"), "hyperlink id mapped");
        Check.eq("en-GB", attr(o, "a:rPr", "lang"), "language kept");
        Check.eq("de-DE", attr(o, "a:rPr", "altLang"), "alternative language kept");
        Check.eq("Garamondish", attr(o, "a:latin", "typeface"), "font kept");
        Check.eq("Wingdings", attr(o, "a:buFont", "typeface"), "bullet font kept");
        Check.eq("2", attr(o, "a:buFont", "pitchFamily"), "pitch family as Office writes it");
        Check.eq("§", attr(o, "a:buChar", "char"), "a symbol is copied as the engine copies symbols");
        Check.eq("3048000", attr(o, "a:gridCol", "w"), "column width kept");
        Check.isTrue(text(o, "a:t").length() == "Thistlewade granary audit".length(), "text keeps its length");
    }

    @Test
    public void worksheetDrawing() throws Exception {
        String in = resource("sheet-drawing.xml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Vesperline", "crate", "Oldbrook", "pressings", "Glimmerholt", "brine", "tally");
        Check.eq("3", text(o, "xdr:col"), "anchor column kept");
        Check.eq("190500", text(o, "xdr:rowOff"), "anchor offset kept");
        Check.eq("oneCell", attr(o, "xdr:twoCellAnchor", "editAs"), "enumeration kept");
        Check.eq("rId1", attr(o, "a:blip", "r:embed"), "picture reference mapped");
        Check.isTrue(o.indexOf(attr(o, "xdr:cNvPr", "name")) != o.lastIndexOf(attr(o, "xdr:cNvPr", "name")),
                "a shape name used twice maps the same twice");
        // a shape linked to a cell holds a spreadsheet formula: outside a workbook (no formula plug, M4-2) exit 70,
        // never scrambled as text
        SanitizeException x = refused(in.replace("textlink=\"\"", "textlink=\"$B$4\""));
        Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
        Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "reason");
        Check.eq((long) Kind.FORMULA.ordinal(), x.numbers()[0], "FORMULA");
    }

    /** Shape guides (review M3-5-a finding 3): their grammar is kept, the author's guide names are not. */
    @Test
    public void shapeGuides() throws Exception {
        String head = "<a:spPr xmlns:a=\"" + A + "\">";
        String preset = head + "<a:prstGeom prst=\"hexagon\"><a:avLst><a:gd name=\"adj\" fmla=\"val 37500\"/>"
                + "<a:gd name=\"vf\" fmla=\"val 115470\"/></a:avLst></a:prstGeom></a:spPr>";
        Out p = strict(preset);
        Check.eq(preset, p.xml(), "preset adjust values kept as they are");
        String in = head + "<a:custGeom><a:avLst/><a:gdLst><a:gd name=\"quellmarsh\" fmla=\"*/ w 3 4\"/>"
                + "<a:gd name=\"brandiwick\" fmla=\"+- quellmarsh 0 hd2\"/>"
                + "<a:gd name=\"wallheater\" fmla=\"val 99999999999999999\"/></a:gdLst>"
                + "<a:ahLst><a:ahXY gdRefX=\"brandiwick\" minX=\"0\" maxX=\"w\"><a:pos x=\"brandiwick\" y=\"vc\"/>"
                + "</a:ahXY></a:ahLst><a:cxnLst><a:cxn ang=\"3cd4\"><a:pos x=\"hc\" y=\"t\"/></a:cxn>"
                + "<a:cxn ang=\"5400000\"><a:pos x=\"quellmarsh\" y=\"-12700\"/></a:cxn></a:cxnLst>"
                + "<a:rect l=\"l\" t=\"t\" r=\"r\" b=\"b\"/><a:pathLst><a:path w=\"3001\" h=\"3001\"><a:moveTo>"
                + "<a:pt x=\"0\" y=\"0\"/></a:moveTo><a:lnTo><a:pt x=\"brandiwick\" y=\"1in\"/></a:lnTo>"
                + "</a:path></a:pathLst></a:custGeom></a:spPr>";
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "quellmarsh", "brandiwick", "wallheater", "99999999999999999");
        Check.isTrue(o.contains("<a:rect l=\"l\" t=\"t\" r=\"r\" b=\"b\"/>") && o.contains("ang=\"3cd4\"")
                && o.contains("x=\"hc\" y=\"t\"") && o.contains("ang=\"5400000\"") && o.contains("y=\"-12700\"")
                && o.contains("y=\"1in\"") && o.contains("maxX=\"w\"") && o.contains("y=\"vc\""),
                "built-in names and numbers kept: " + o);
        Matcher g = Pattern.compile("<a:gd name=\"([^\"]+)\" fmla=\"([^\"]+)\"/>").matcher(o);
        List<String[]> gds = new ArrayList<>();
        while (g.find()) {
            gds.add(new String[] {g.group(1), g.group(2)});
        }
        Check.eq(3, gds.size(), "three guides");
        String q = gds.get(0)[0];
        String b = gds.get(1)[0];
        Check.eq("*/ w 3 4", gds.get(0)[1], "operators, built-ins and numbers kept");
        Check.eq("+- " + q + " 0 hd2", gds.get(1)[1], "a reference to a guide maps as its definition");
        Check.isTrue(gds.get(2)[1].startsWith("val ") && gds.get(2)[1].length() == "val 99999999999999999".length(),
                "a number beyond ST_Coordinate scrambled: " + gds.get(2)[1]);
        Check.eq(b, attr(o, "a:ahXY", "gdRefX"), "handle reference");
        Check.isTrue(o.contains("<a:pos x=\"" + b + "\"") && o.contains("<a:pos x=\"" + q + "\"")
                && o.contains("<a:pt x=\"" + b + "\""), "coordinates that name guides follow them");
        Check.isFalse(ShapeGuides.BUILT_IN.contains(q) || ShapeGuides.BUILT_IN.contains(b), "never a built-in name");
        Check.isTrue(out.kept().count("FORMULA") > 10, "kept with the kind");

        // a guide name of digits only cannot be referenced; its digits are scrambled (review M3-5-a2 finding 1)
        Out digits = strict(head + "<a:custGeom><a:gdLst><a:gd name=\"4417829\" fmla=\"val 0\"/>"
                + "<a:gd name=\"12\" fmla=\"val 0\"/></a:gdLst></a:custGeom></a:spPr>");
        Check.isFalse(digits.xml().contains("4417829"), "numeric name scrambled: " + digits.xml());
        Check.isTrue(digits.xml().matches("(?s).*name=\"\\d{7}\".*name=\"\\d{2}\".*"), "digits stay digits");

        // a formula that does not parse is scrambled whole; an angle beyond xsd:int is scrambled
        Out bad = strict(head + "<a:custGeom><a:gdLst><a:gd name=\"g\" fmla=\"letter wall 1\"/></a:gdLst>"
                + "<a:cxnLst><a:cxn ang=\"99999999999\"><a:pos x=\"0\" y=\"0\"/></a:cxn></a:cxnLst>"
                + "</a:custGeom></a:spPr>");
        Check.isFalse(bad.xml().contains("letter") || bad.xml().contains("wall") || bad.xml().contains("99999999999"),
                "unparsable formula and out-of-range angle scrambled: " + bad.xml());
    }

    @Test
    public void theme() throws Exception {
        String in = resource("theme.xml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Harrowgate", "Livery", "Pemberley", "Serif", "Ormsgill", "Viet");
        Check.eq("Cambria", attr(o, "a:latin", "typeface"), "theme font kept");
        Check.isTrue(o.contains("typeface=\"Meiryo\"") && o.contains("typeface=\"Times New Roman\""), "fonts kept");
        Check.eq("Jpan", attr(o, "a:font", "script"), "ISO 15924 code kept");
        String panose = attr(o, "a:latin", "panose");
        Check.isTrue(panose.matches("[0-9A-F]{20}") && !panose.equals("02040503050406030204"), "panose regenerated");
        Check.eq("windowText", attr(o, "a:sysClr", "val"), "system colour kept");
        Check.eq("000000", attr(o, "a:sysClr", "lastClr"), "last colour kept");
        Check.eq("16200000", attr(o, "a:lin", "ang"), "gradient angle kept");
        Check.eq("300000", attr(o, "a:satMod", "val"), "percentage kept");
        Check.eq(attr(o, "a:theme", "name"), attr(o, "a:clrScheme", "name"), "one name, one scramble");
        Check.eq(attr(o, "a:theme", "name"), attr(o, "thm15:themeFamily", "name"), "the theme family's name too");
        Check.isFalse(o.contains("62F939B6") || o.contains("4A3DCA0B"), "theme family ids regenerated");
    }

    @Test
    public void legacyNote() throws Exception {
        String in = resource("vml-note.vml");
        Out out = strict(in);
        String o = out.xml();
        clean(in, out, "Gorsemoor", "Vale", "Lantherby", "cask", "tight");
        Check.eq("m,l,21600r21600,l21600,xe", attr(o, "v:shapetype", "path"), "path kept");
        Check.isTrue(o.contains("path=\"m@0,nfqx0@0l0@2qy@0,21600em@1,nfqx21600@0l21600@2qy@1,21600em@0,l@1,nsm@0,"
                + "21600l@1,21600nse\""), "a path with references kept");
        Check.isTrue(o.contains("eqn=\"sum width 0 #0\"") && o.contains("eqn=\"prod @0 2929 10000\""), "formulas");
        Check.eq("21600,21600", attr(o, "v:shapetype", "coordsize"), "number list kept");
        Check.eq("@3,@3,@4,@5", attr(o, "v:path", "textboxrect"), "references kept");
        Check.eq("#0,topLeft", attr(o, "v:h", "position"), "handle position kept");
        Check.eq("0 #ffffe1;.5 black", attr(o, "v:fill", "colors"), "colour list kept");
        Check.eq("52429f", attr(o, "v:shape", "opacity"), "fixed-point opacity kept");
        Check.eq("2.88pt,2.88pt,2.88pt,2.88pt", attr(o, "v:textbox", "inset"), "inset kept");
        String style = attr(o, "v:shape", "style");
        Check.isTrue(style.startsWith("position:absolute;margin-left:60pt;margin-top:2pt;width:108pt;height:60pt;"
                + "z-index:1;visibility:hidden;mso-wrap-style:") && !style.endsWith("tight"),
                "style kept but for a value its property does not take: " + style);
        Check.eq("text-align:left", attr(o, "div", "style"), "note text style kept");
        Check.eq("Tahoma", attr(o, "font", "face"), "font kept");
        Check.eq("1, 15, 0, 2, 3, 15, 3, 16", text(o, "x:Anchor"), "anchor kept");
        Check.eq("False", text(o, "x:AutoFill"), "client-data boolean kept");
        Check.eq("Left", text(o, "x:TextHAlign"), "alignment kept");
        Check.eq("Note", attr(o, "x:ClientData", "ObjectType"), "object type kept");
        Check.eq("#" + attr(o, "v:shapetype", "id"), attr(o, "v:shape", "type"),
                "an id and the reference to it are scrambled the same way");
        // review M4-4-a: Office's generated shape ids are application numbers that controls, objects and o:idmap
        // tie to; kept (Keep.vmlShapeId)
        Check.eq("_x0000_s1025", attr(o, "v:shape", "id"), "an Office shape id kept");
        Check.isTrue(out.kept().count("VML_STYLE") > 10, "VML values recorded as kept");

        for (String bad : List.of("<x:FmlaLink>$A$1</x:FmlaLink>", "<x:FmlaMacro>[0]!Gorsemoor</x:FmlaMacro>")) {
            SanitizeException x = refused(in.replace("<x:Visible/>", bad));
            Check.eq((long) Kind.FORMULA.ordinal(), x.numbers()[0], "spreadsheet formula outside a workbook: exit 70");
        }
        SanitizeException x = refused(in.replace("o:insetmode=\"auto\"", "o:gfxdata=\"UEsDBBQABgAIAAAAIQA=\""));
        Check.eq((long) Kind.BASE64.ordinal(), x.numbers()[0], "an embedded DrawingML package: BASE64, exit 70");
        x = refused(in.replace("mso-wrap-style:tight", "mso-wrap-style:tight;mso-gorsemoor:1"));
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "an unknown style property: exit 6 under strict");
        Out standard = run(in.replace("mso-wrap-style:tight", "mso-wrap-style:tight;mso-gorsemoor:1"),
                Options.Strictness.STANDARD, id -> null);
        Check.eq(List.of(WarningCode.UNKNOWN_TEXT), standard.warnings(), "a warning under standard");
        Check.isFalse(standard.xml().contains("gorsemoor"), "scrambled under standard");
    }

    /** LibreOffice writes ID="<shape name>" on VML shapes (review M3-5-a finding 4): a name, scrambled as names are. */
    @Test
    public void libreOfficeShapeIds() throws Exception {
        String in = "<wp:inline xmlns:wp=\"" + WP + "\" xmlns:v=\"" + V + "\"><wp:docPr id=\"1\" name=\"Quellmarsh Box 2\"/>"
                + "<v:rect ID=\"Quellmarsh Box 2\" style=\"width:144pt;height:36pt\"/></wp:inline>";
        Out out = strict(in);
        clean(in, out, "Quellmarsh");
        Check.eq(attr(out.xml(), "wp:docPr", "name"), attr(out.xml(), "v:rect", "ID"), "the same name, the same output");
    }

    @Test
    public void foreignNamesAreStillRefused() {
        SanitizeException x = refused("<a:graphic xmlns:a=\"" + A + "\"><a:graphicData uri=\"urn:x\">"
                + "<a:quellmarsh/></a:graphicData></a:graphic>");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "an element DrawingML does not have: exit 6");
        x = refused("<v:shape xmlns:v=\"" + V + "\" brandiwick=\"1\"/>");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "an attribute VML does not have: exit 6");
    }

    // ---- part handlers ----------------------------------------------------------------------------------------------

    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    static byte[] workbookLike() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + "<Default Extension=\"vml\" ContentType=\"application/vnd.openxmlformats-officedocument.vmlDrawing\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"" + CommonPartsTest.MAIN + "\"/>"
                + "<Override PartName=\"/word/theme/theme1.xml\""
                + " ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>"
                + "<Override PartName=\"/word/drawings/drawing1.xml\""
                + " ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>"
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + CommonPartsTest.rel("rId1", T + "officeDocument", "word/document.xml") + "</Relationships>");
        z.add("word/document.xml", "<document/>");
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + CommonPartsTest.rel("rId1", T + "theme", "theme/theme1.xml")
                + CommonPartsTest.rel("rId2", T + "drawing", "drawings/drawing1.xml")
                + CommonPartsTest.rel("rId3", T + "vmlDrawing", "drawings/vmlDrawing1.vml") + "</Relationships>");
        z.add("word/theme/theme1.xml", resource("theme.xml"));
        z.add("word/drawings/drawing1.xml", resource("sheet-drawing.xml"));
        z.add("word/drawings/_rels/drawing1.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + CommonPartsTest.rel("rId2", T + "hyperlink", "https://brandiwick.example.com/")
                        .replace("/>", " TargetMode=\"External\"/>")
                + CommonPartsTest.rel("rId3", T + "image", "../media/vesperline.png") + "</Relationships>");
        z.add("word/drawings/vmlDrawing1.vml", resource("vml-note.vml"));
        z.add("word/media/vesperline.png", ImageKit.png(4, 3, 8, 2, false, null));
        return z.bytes();
    }

    @Test
    public void drawingPartsInsideAPackage() throws Exception {
        byte[] pkg = workbookLike();
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("drawing parts".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.docx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a.docx"), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, Options.Strictness.STRICT, root,
                    "out.docx");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            PartRegistry registry = new PartRegistry(List.of(new RemovalHandler(), new NestedPackageHandler(),
                    new ImagePart(), new DrawingParts.Theme(), new DrawingParts.Vml(),
                    new DrawingParts.SpreadsheetDrawing(), new CommonPartsTest.Main()));
            byte[] out = new OpcHandler(registry).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            Check.isTrue(check.passed(), "pass 3 passes");
            var members = CommonPartsTest.members(out);
            String theme = new String(members.get("word/theme/theme1.xml"), StandardCharsets.UTF_8);
            Check.isFalse(theme.contains("Harrowgate") || theme.contains("Pemberley"), "theme names scrambled");
            Check.isTrue(theme.contains("typeface=\"Cambria\""), "theme fonts kept");
            String drawing = new String(members.get("word/drawings/drawing1.xml"), StandardCharsets.UTF_8);
            String rels = new String(members.get("word/drawings/_rels/drawing1.xml.rels"), StandardCharsets.UTF_8);
            String embed = attr(drawing, "a:blip", "r:embed");
            Matcher image = Pattern.compile("<Relationship Id=\"([^\"]+)\" Type=\"[^\"]*/image\"").matcher(rels);
            Check.isTrue(image.find(), "image relationship: " + rels);
            Check.eq(image.group(1), embed, "the picture's id is the image relationship's new id");
            Check.isFalse(drawing.contains("Vesperline"), "drawing text scrambled");
            String vml = new String(members.get("word/drawings/vmlDrawing1.vml"), StandardCharsets.UTF_8);
            Check.isFalse(vml.contains("Gorsemoor"), "note text scrambled");
            List<String> actions = new ArrayList<>();
            for (PartRecord c : record.children()) {
                actions.add(c.path() + " " + c.action().wire());
            }
            Check.isTrue(actions.contains("word/theme/theme1.xml scrambled")
                    && actions.contains("word/drawings/drawing1.xml scrambled")
                    && actions.contains("word/drawings/vmlDrawing1.vml scrambled"), "report: " + actions);
            Check.eq("file.text", new DrawingParts.Theme().id(), "handler id: words of the report vocabulary");
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    @Test
    public void theStandardRegistryClaimsDrawingParts() throws Exception {
        PartRegistry r = PartRegistry.standard();
        PartName n = PartName.ofMember("xl/drawings/a.xml", 0);
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.theme+xml", List.of(T + "theme"), n)
                instanceof DrawingParts.Theme, "theme");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.themeOverride+xml", List.of(), n)
                instanceof DrawingParts.Theme, "theme override");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.vmlDrawing", List.of(), n)
                instanceof DrawingParts.Vml, "vml");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.drawing+xml", List.of(), n)
                instanceof DrawingParts.SpreadsheetDrawing, "worksheet drawing");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.drawingml.chart+xml", List.of(), n)
                instanceof ChartParts, "charts (M4-5)");
    }

    /**
     * Review M4-1-b finding 2: an OLE object's ProgID names the server that opens it (Excel.Sheet.12 makes the
     * embedded workbook a spreadsheet again); the ProgIDs Office and LibreOffice register are kept, any other is
     * scrambled. The built-in VML shape types (_x0000_t0 to _x0000_t202, such as the picture frame _x0000_t75) are
     * kept in a shape's type and a shapetype's id alike, so the reference holds whether or not the part defines it.
     */
    @Test
    public void oleProgIdsAndBuiltInShapeTypesAreKept() throws Exception {
        String o = "urn:schemas-microsoft-com:office:office";
        String v = "urn:schemas-microsoft-com:vml";
        String w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
        String x = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        KeptTokens kept = new KeptTokens();
        ValueRewriter values = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {5}),
                AvoidSet.ofText("Quorvath Server Excel Sheet")), kept);
        QName none = null;
        RuleSet vml = DrawingRules.load();
        RuleSet wml = DrawingRules.load("math", "wml");
        RuleSet sml = DrawingRules.load("sml");
        List<Rule> progIds = List.of(vml.attrRule(none, new QName(o, "OLEObject"), new QName("", "ProgID")),
                wml.attrRule(none, new QName(w, "objectEmbed"), new QName(w, "progId")),
                wml.attrRule(none, new QName(w, "objectLink"), new QName(w, "progId")),
                sml.attrRule(none, new QName(x, "oleObject"), new QName("", "progId")),
                sml.attrRule(none, new QName(x, "oleLink"), new QName("", "progId")),
                // M5-1: PresentationML's OLE objects
                DrawingRules.load("pml").attrRule(none, new QName(
                        "http://schemas.openxmlformats.org/presentationml/2006/main", "oleObj"), new QName("", "progId")));
        for (Rule r : progIds) {
            Check.eq(progIds.get(0).vocabulary(), r.vocabulary(), "one ProgID list in every table");
            for (String id : List.of("Excel.Sheet.12", "Excel.Sheet.8", "Excel.SheetMacroEnabled.12",
                    "Word.Document.12", "PowerPoint.Show.12", "Package", "Equation.3")) {
                Check.eq(id, values.rewrite(r, id, null), "kept: " + id);
            }
            Check.isFalse(values.rewrite(r, "Quorvath.Server.1", null).contains("Quorvath"), "any other scrambled");
        }
        Rule type = vml.attrRule(none, new QName(v, "shape"), new QName("", "type"));
        Rule id = vml.attrRule(none, new QName(v, "shapetype"), new QName("", "id"));
        Check.eq("#_x0000_t75", values.rewrite(type, "#_x0000_t75", null), "the picture frame");
        Check.eq("#_x0000_t202", values.rewrite(type, "#_x0000_t202", null), "the text box");
        Check.eq("_x0000_t75", values.rewrite(id, "_x0000_t75", null), "its definition");
        Check.isFalse(values.rewrite(type, "#_x0000_t203", null).equals("#_x0000_t203"), "not a built-in type");
        Check.eq(values.rewrite(type, "#Quorvath1", null).substring(1), values.rewrite(id, "Quorvath1", null),
                "a custom shapetype and its use still map alike");
    }
}

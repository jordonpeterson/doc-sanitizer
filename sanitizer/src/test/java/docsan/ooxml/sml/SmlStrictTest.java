package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.PartNames;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.xml.Namespaces;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;
import docsan.core.Budget;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

import static docsan.ooxml.sml.SmlPartsTest.CT_NS;
import static docsan.ooxml.sml.SmlPartsTest.REL_NS;
import static docsan.ooxml.sml.SmlPartsTest.SML;
import static docsan.ooxml.sml.SmlPartsTest.over;

/**
 * ISO/IEC 29500 Strict workbooks (work item H-3c). A hand-made minimal Strict workbook, written the way Excel writes
 * one (strict namespaces and relationship types, transitional content types, the package namespaces unchanged), goes
 * through the standard registry in both strictnesses: the namespaces, prefixes and relationship types are written as
 * the input typed them, every planted word is gone, pass 3 passes and the markup is unchanged. Mixed namespaces,
 * unknown strict names and unlisted URIs are refused with exit 6. Every word is invented.
 */
public class SmlStrictTest {
    static final String S = "http://purl.oclc.org/ooxml/spreadsheetml/main";
    static final String R = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    static final String D = "http://purl.oclc.org/ooxml/drawingml/main";
    static final String XDR = "http://purl.oclc.org/ooxml/drawingml/spreadsheetDrawing";
    static final String RT = R + "/";
    static final String TR = SmlPartsTest.X;   // transitional spreadsheetml namespace
    static final String TR_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** Every strict URI and its transitional partner, written out in full: swapping two partners fails. */
    static final String[] PAIRS = {
        "http://purl.oclc.org/ooxml/spreadsheetml/main", "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
        "http://purl.oclc.org/ooxml/officeDocument/relationships",
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
        "http://purl.oclc.org/ooxml/drawingml/main", "http://schemas.openxmlformats.org/drawingml/2006/main",
        "http://purl.oclc.org/ooxml/drawingml/chart", "http://schemas.openxmlformats.org/drawingml/2006/chart",
        "http://purl.oclc.org/ooxml/drawingml/chartDrawing",
        "http://schemas.openxmlformats.org/drawingml/2006/chartDrawing",
        "http://purl.oclc.org/ooxml/drawingml/diagram", "http://schemas.openxmlformats.org/drawingml/2006/diagram",
        "http://purl.oclc.org/ooxml/drawingml/lockedCanvas",
        "http://schemas.openxmlformats.org/drawingml/2006/lockedCanvas",
        "http://purl.oclc.org/ooxml/drawingml/picture", "http://schemas.openxmlformats.org/drawingml/2006/picture",
        "http://purl.oclc.org/ooxml/drawingml/spreadsheetDrawing",
        "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing",
        "http://purl.oclc.org/ooxml/officeDocument/extendedProperties",
        "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties",
        "http://purl.oclc.org/ooxml/officeDocument/customProperties",
        "http://schemas.openxmlformats.org/officeDocument/2006/custom-properties",
        "http://purl.oclc.org/ooxml/officeDocument/docPropsVTypes",
        "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes",
    };

    static final List<String> WORDS = List.of("alderwick", "thistlemere", "ottersby", "marlowbrook", "fennimore",
            "gurnard", "lindenwhite", "brackwater", "pennyfold", "cobblesby");

    static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    static String workbook() {
        return HEAD + "<workbook xmlns=\"" + S + "\" xmlns:r=\"" + R + "\" conformance=\"strict\">"
                + "<fileVersion appName=\"xl\" lastEdited=\"6\" lowestEdited=\"4\" rupBuild=\"14420\"/>"
                + "<workbookPr dateCompatibility=\"false\" filterPrivacy=\"true\" defaultThemeVersion=\"124226\"/>"
                + "<bookViews><workbookView xWindow=\"480\" yWindow=\"465\" windowWidth=\"19320\" windowHeight=\"12120\"/>"
                + "</bookViews><sheets><sheet name=\"Alderwick Ledger\" sheetId=\"1\" r:id=\"rId1\"/>"
                + "<sheet name=\"Ottersby\" sheetId=\"2\" state=\"hidden\" r:id=\"rId2\"/></sheets>"
                + "<definedNames><definedName name=\"Marlowbrook_Total\" hidden=\"true\">'Alderwick Ledger'!$A$1:$A$3"
                + "</definedName></definedNames><calcPr calcId=\"152511\"/></workbook>";
    }

    static String sheet1(String ns, String rns) {
        return HEAD + "<worksheet xmlns=\"" + ns + "\" xmlns:r=\"" + rns + "\"><dimension ref=\"A1:C3\"/>"
                + "<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews><sheetFormatPr defaultRowHeight=\"15\"/>"
                + "<sheetData><row r=\"1\" spans=\"1:3\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\" t=\"b\"><v>1</v></c></row>"
                + "<row r=\"2\" spans=\"1:3\"><c r=\"A2\"><v>8241907</v></c><c r=\"B2\"><f>SUM(A2:A3)</f><v>16483814</v></c>"
                + "<c r=\"C2\" t=\"d\"><v>2024-05-06T10:20:30</v></c></row>"
                + "<row r=\"3\" spans=\"1:3\"><c r=\"A3\"><v>8241907</v></c></row></sheetData>"
                + "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
                + "<drawing r:id=\"rId1\"/></worksheet>";
    }

    static String drawing() {
        return HEAD + "<xdr:wsDr xmlns:xdr=\"" + XDR + "\" xmlns:a=\"" + D + "\">"
                + "<xdr:oneCellAnchor><xdr:from><xdr:col>0</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>8</xdr:row>"
                + "<xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:ext cx=\"914400\" cy=\"457200\"/>"
                + "<xdr:sp macro=\"\" textlink=\"\"><xdr:nvSpPr><xdr:cNvPr id=\"3\" name=\"Gurnard note\"/>"
                + "<xdr:cNvSpPr txBox=\"1\"/></xdr:nvSpPr><xdr:spPr><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>"
                + "</xdr:spPr><xdr:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang=\"en-US\" sz=\"1100\"/>"
                + "<a:t>Lindenwhite brine tally</a:t></a:r></a:p></xdr:txBody></xdr:sp><xdr:clientData/>"
                + "</xdr:oneCellAnchor></xdr:wsDr>";
    }

    static String sharedStrings() {
        return HEAD + "<sst xmlns=\"" + S + "\" count=\"2\" uniqueCount=\"2\"><si><t>Brackwater harvest</t></si>"
                + "<si><t>Pennyfold</t></si></sst>";
    }

    static String styles() {
        return HEAD + "<styleSheet xmlns=\"" + S + "\"><fonts count=\"1\"><font><sz val=\"11\"/><color theme=\"1\"/>"
                + "<name val=\"Calibri\"/><family val=\"2\"/></font></fonts><fills count=\"2\"><fill><patternFill "
                + "patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";
    }

    static String app(String ns, String vt) {
        return HEAD + "<Properties xmlns=\"" + ns + "\" xmlns:vt=\"" + vt + "\"><Application>Microsoft Excel</Application>"
                + "<Company>Fennimore Holdings</Company><HeadingPairs><vt:vector size=\"2\" baseType=\"variant\">"
                + "<vt:variant><vt:lpstr>Worksheets</vt:lpstr></vt:variant><vt:variant><vt:i4>2</vt:i4></vt:variant>"
                + "</vt:vector></HeadingPairs><TitlesOfParts><vt:vector size=\"2\" baseType=\"lpstr\">"
                + "<vt:lpstr>Alderwick Ledger</vt:lpstr><vt:lpstr>Ottersby</vt:lpstr></vt:vector></TitlesOfParts>"
                + "</Properties>";
    }

    /** A strict package; {@code edit} may change a part by name (the new content, or null to keep it). */
    static byte[] pkg(UnaryOperator<String> edit, String mainRel) throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/worksheets/sheet2.xml", SML + "worksheet+xml")
                + over("/xl/drawings/drawing1.xml", "application/vnd.openxmlformats-officedocument.drawing+xml")
                + over("/xl/sharedStrings.xml", SML + "sharedStrings+xml")
                + over("/xl/styles.xml", SML + "styles+xml")
                + over("/docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml")
                + over("/docProps/app.xml", "application/vnd.openxmlformats-officedocument.extended-properties+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + "<Relationship Id=\"rId3\" Type=\"" + RT + "extendedProperties\" Target=\"docProps/app.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/"
                + "metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId1\" Type=\"" + mainRel + "\" Target=\"xl/workbook.xml\"/></Relationships>");
        z.add("docProps/core.xml", "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/"
                + "metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:creator>Cobblesby"
                + "</dc:creator></cp:coreProperties>");
        z.add("docProps/app.xml", edit.apply("docProps/app.xml") != null ? edit.apply("docProps/app.xml")
                : app("http://purl.oclc.org/ooxml/officeDocument/extendedProperties",
                        "http://purl.oclc.org/ooxml/officeDocument/docPropsVTypes"));
        z.add("xl/workbook.xml", orElse(edit.apply("xl/workbook.xml"), workbook()));
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + RT + "worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + RT + "worksheet\" Target=\"worksheets/sheet2.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + RT + "sharedStrings\" Target=\"sharedStrings.xml\"/>"
                + "<Relationship Id=\"rId4\" Type=\"" + RT + "styles\" Target=\"styles.xml\"/></Relationships>");
        z.add("xl/styles.xml", orElse(edit.apply("xl/styles.xml"), styles()));
        z.add("xl/sharedStrings.xml", orElse(edit.apply("xl/sharedStrings.xml"), sharedStrings()));
        z.add("xl/worksheets/sheet1.xml", orElse(edit.apply("xl/worksheets/sheet1.xml"), sheet1(S, R)));
        z.add("xl/worksheets/sheet2.xml", HEAD + "<worksheet xmlns=\"" + S + "\"><sheetData/></worksheet>");
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + RT + "drawing\" Target=\"../drawings/drawing1.xml\"/>"
                + "</Relationships>");
        z.add("xl/drawings/drawing1.xml", orElse(edit.apply("xl/drawings/drawing1.xml"), drawing()));
        return z.bytes();
    }

    static String orElse(String a, String b) {
        return a != null ? a : b;
    }

    static byte[] strictPackage() throws Exception {
        return pkg(n -> null, RT + "officeDocument");
    }

    static byte[] with(String part, String content) throws Exception {
        return pkg(n -> n.equals(part) ? content : null, RT + "officeDocument");
    }

    static SanitizeException refused(byte[] pkg) {
        return Check.fails(SanitizeException.class, () -> SmlPartsTest.run(pkg, Options.Strictness.STRICT), "refused");
    }

    // ---- the closed table ------------------------------------------------------------------------------------------

    @Test
    public void everyStrictNamespaceMapsToAKnownTransitionalOne() throws Exception {
        Map<String, String> t = Namespaces.strictTable();
        Check.isTrue(t.size() >= 12, "the table: " + t.size());
        for (Map.Entry<String, String> e : t.entrySet()) {
            Check.isTrue(e.getKey().startsWith("http://purl.oclc.org/ooxml/"), "a strict URI: " + e.getKey());
            Check.isTrue(Namespaces.known(e.getKey()), "known: " + e.getKey());
            Check.isTrue(Namespaces.known(e.getValue()), "its transitional form is known: " + e.getValue());
            Check.isFalse(t.containsKey(e.getValue()), "no chains: " + e.getValue());
        }
        Check.eq(t.size(), t.values().stream().distinct().count(), "one strict URI per transitional one");
        Check.eq(PAIRS.length / 2, t.size(), "exactly the pinned pairs");
        for (int i = 0; i < PAIRS.length; i += 2) {
            Check.eq(PAIRS[i + 1], t.get(PAIRS[i]), "pair of " + PAIRS[i]);
        }
    }

    @Test
    public void theScannerReadsStrictNamesAsTransitionalOnesAndOnlyInAStrictPart() throws Exception {
        String strict = "<w xmlns=\"" + S + "\" xmlns:r=\"" + R + "\" r:id=\"x\"><c/></w>";
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(strict.getBytes(StandardCharsets.UTF_8)),
                Budget.unlimited());
        XmlToken t = c.next();
        Check.isTrue(t instanceof XmlToken.Start, "root");
        XmlToken.Start s = (XmlToken.Start) t;
        Check.eq(new QName(TR, "w"), s.name(), "root name read as transitional");
        Check.eq(new QName(TR_R, "id"), s.attributes().stream().filter(a -> !a.declaration()).findFirst().get().name(),
                "attribute name too");
        Check.eq("w", s.rawName(), "the raw name is as typed");
        Check.eq(S, s.attributes().get(0).value(), "the declaration is as typed");
        Check.isTrue(c.path().namespaces().strict(), "a strict part");

        String plain = "<w xmlns=\"" + TR + "\"/>";
        c = XmlScanner.cursor(XmlScanner.decode(plain.getBytes(StandardCharsets.UTF_8)), Budget.unlimited());
        s = (XmlToken.Start) c.next();
        Check.isFalse(c.path().namespaces().strict(), "a transitional part");
        Check.eq(new QName(TR, "w"), s.name(), "unchanged");

        // a strict URI below a transitional root is not read as the transitional one
        String below = "<w xmlns=\"" + TR + "\"><c xmlns=\"" + S + "\"/></w>";
        c = XmlScanner.cursor(XmlScanner.decode(below.getBytes(StandardCharsets.UTF_8)), Budget.unlimited());
        c.next();
        s = (XmlToken.Start) c.next();
        Check.eq(new QName(S, "c"), s.name(), "not mapped in a transitional part");
        Check.isTrue(c.path().namespaces().crosses(S), "and flagged as mixed");
    }

    @Test
    public void relationshipTypesStrictSpellingsAreListedExactly() {
        Check.isTrue(PartNames.knownType(RT + "officeDocument"), "officeDocument");
        Check.isTrue(PartNames.knownType(RT + "worksheet"), "worksheet");
        Check.isTrue(PartNames.knownType(RT + "extendedProperties"), "strict extendedProperties");
        Check.isTrue(PartNames.knownType(RT + "customProperties"), "strict customProperties");
        Check.isTrue(PartNames.knownType(TR_R + "/extended-properties"), "transitional extended-properties");
        Check.isFalse(PartNames.knownType(RT + "extended-properties"), "the hyphen form is transitional only");
        Check.isFalse(PartNames.knownType(TR_R + "/extendedProperties"), "and the camel form strict only");
        Check.isFalse(PartNames.knownType(RT + "custom-properties"), "custom-properties likewise");
    }

    // ---- a workbook through the standard registry ------------------------------------------------------------------

    @Test
    public void aStrictWorkbookIsSanitizedAndKeepsItsStrictNamespacesAndTypes() throws Exception {
        for (Options.Strictness s : Options.Strictness.values()) {
            SmlPartsTest.Run r = SmlPartsTest.run(strictPackage(), s);
            Check.isTrue(r.check().passed(), "pass 3 passes under " + s);
            for (Map.Entry<String, String> e : r.members().entrySet()) {
                String text = e.getValue().toLowerCase(Locale.ROOT);
                for (String w : WORDS) {
                    Check.isFalse(text.contains(w), "planted word in " + e.getKey() + ": " + w);
                }
                Check.isFalse(text.contains("8241907") && !e.getKey().endsWith("rels"), "number in " + e.getKey());
                Check.isFalse(text.contains("schemas.openxmlformats.org/spreadsheetml")
                        || text.contains("schemas.openxmlformats.org/drawingml")
                        || text.contains("schemas.openxmlformats.org/officedocument/2006/relationships")
                        || text.contains("schemas.openxmlformats.org/officedocument/2006/extended-properties"),
                        "a transitional namespace or type in " + e.getKey());
            }
            String book = r.part("xl/workbook.xml");
            Check.isTrue(book.contains("xmlns=\"" + S + "\"") && book.contains("xmlns:r=\"" + R + "\"")
                    && book.contains("conformance=\"strict\"") && book.contains("dateCompatibility=\"false\""),
                    "workbook root as typed: " + book);
            Check.eq(SmlPartsTest.skeleton(workbook()), SmlPartsTest.skeleton(book), "workbook markup unchanged");
            Check.eq(SmlPartsTest.skeleton(sheet1(S, R)), SmlPartsTest.skeleton(r.part("xl/worksheets/sheet1.xml")),
                    "sheet markup unchanged");
            Check.eq(SmlPartsTest.skeleton(drawing()), SmlPartsTest.skeleton(r.part("xl/drawings/drawing1.xml")),
                    "drawing markup unchanged");
            Check.isTrue(r.part("xl/drawings/drawing1.xml").contains("xmlns:xdr=\"" + XDR + "\""), "xdr as typed");
            String rootRels = r.part("_rels/.rels");
            Check.isTrue(rootRels.contains(RT + "officeDocument\"") && rootRels.contains(RT + "extendedProperties\""),
                    "package relationship types as typed: " + rootRels);
            String app = r.part("docProps/app.xml");
            Check.isTrue(app.contains("xmlns=\"http://purl.oclc.org/ooxml/officeDocument/extendedProperties\"")
                    && app.contains("xmlns:vt=\"http://purl.oclc.org/ooxml/officeDocument/docPropsVTypes\""),
                    "the regenerated extended properties are strict too: " + app);
            // the defined name still points at the renamed sheet, and the sheet name is a scrambled one
            String name = SmlPartsTest.attrs(book, "sheet", "name").get(0);
            Check.isTrue(r.part("xl/workbook.xml").contains("'" + name + "'!$A$1:$A$3")
                    || r.part("xl/workbook.xml").contains(name + "!$A$1:$A$3"), "defined name follows the sheet");
        }
    }

    @Test
    public void aTransitionalWorkbookIsNotChanged() throws Exception {
        // the same package in transitional markup passes as before and still writes transitional namespaces
        byte[] t = pkg(n -> switch (n) {
            case "xl/workbook.xml" -> workbook().replace(S, TR).replace(R, TR_R);
            case "xl/styles.xml" -> styles().replace(S, TR);
            case "xl/sharedStrings.xml" -> sharedStrings().replace(S, TR);
            case "xl/worksheets/sheet1.xml" -> sheet1(TR, TR_R);
            case "xl/drawings/drawing1.xml" -> drawing().replace(XDR, "http://schemas.openxmlformats.org/drawingml/"
                    + "2006/spreadsheetDrawing").replace(D, "http://schemas.openxmlformats.org/drawingml/2006/main");
            case "docProps/app.xml" -> app("http://schemas.openxmlformats.org/officeDocument/2006/extended-properties",
                    "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes");
            default -> null;
        }, TR_R + "/officeDocument");
        SmlPartsTest.Run r = SmlPartsTest.run(t, Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.isFalse(r.part("xl/workbook.xml").contains("purl.oclc.org"), "no strict URI appears");
        Check.isFalse(r.part("docProps/app.xml").contains("purl.oclc.org"), "nor in the properties");
    }

    // ---- what stays closed -----------------------------------------------------------------------------------------

    @Test
    public void strictAndTransitionalNamespacesAreNotMixedInOnePart() throws Exception {
        // a transitional relationships namespace on a strict worksheet root
        SanitizeException e = refused(with("xl/worksheets/sheet1.xml", sheet1(S, TR_R)));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "transitional r: on a strict sheet");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a foreign name");
        // a transitional element below a strict root
        e = refused(with("xl/sharedStrings.xml", sharedStrings().replace("<si><t>Pennyfold</t></si>",
                "<si xmlns=\"" + TR + "\"><t>Pennyfold</t></si>")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a transitional element in a strict part");
        // a strict namespace on a transitional part, even unused
        e = refused(with("xl/worksheets/sheet1.xml", sheet1(TR, TR_R).replace("<dimension", "<dimension "
                + "xmlns:q=\"" + D + "\"")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a strict namespace declared in a transitional part");
        // the root of a workbook in one class and its sheets in the other are refused by their own part's root
        e = refused(with("xl/drawings/drawing1.xml", drawing().replace(D, "http://schemas.openxmlformats.org/"
                + "drawingml/2006/main")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a drawing mixing xdr strict with a transitional a:");
    }

    @Test
    public void unknownStrictMarkupAndUnlistedUrisAreRefused() throws Exception {
        // an element the rules do not know, in the strict namespace
        SanitizeException e = refused(with("xl/worksheets/sheet1.xml", sheet1(S, R).replace("<pageMargins",
                "<thistlemere/><pageMargins")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "unknown strict element");
        e = refused(with("xl/workbook.xml", workbook().replace("<workbookPr ", "<workbookPr thistlemere=\"1\" ")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "unknown strict attribute");
        // a strict namespace the table does not map
        e = refused(with("xl/styles.xml", styles().replace(S, "http://purl.oclc.org/ooxml/spreadsheetml/alderwick")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an unlisted purl.oclc.org URI");
        // the strict WordprocessingML namespace is not in the table either
        e = refused(with("xl/styles.xml", styles().replace(S, "http://purl.oclc.org/ooxml/wordprocessingml/main")));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "strict WordprocessingML is not mapped");
        // a relationship type of the strict base nobody lists
        byte[] odd = pkg(n -> null, RT + "officeDocument");
        SanitizeException r = Check.fails(SanitizeException.class, () -> SmlPartsTest.run(
                replaceInRels(odd, "xl/_rels/workbook.xml.rels", RT + "styles", RT + "marlowbrook"),
                Options.Strictness.STRICT), "unknown type");
        Check.eq(LogCode.OPC_RELATIONSHIP_TYPE_UNKNOWN, r.reason(), "an unlisted strict relationship type");
    }

    @Test
    public void aWorkbookWithoutItsStrictTypesIsRefused() throws Exception {
        // the transitional spelling of the properties type under the strict base
        byte[] odd = replaceInRels(strictPackage(), "_rels/.rels", RT + "extendedProperties",
                RT + "extended-properties");
        SanitizeException r = Check.fails(SanitizeException.class, () -> SmlPartsTest.run(odd,
                Options.Strictness.STRICT), "hyphen form under the strict base");
        Check.eq(LogCode.OPC_RELATIONSHIP_TYPE_UNKNOWN, r.reason(), "not a type of either class");
    }

    /** {@code pkg} with {@code from} replaced by {@code to} in the member {@code name}. */
    static byte[] replaceInRels(byte[] pkg, String name, String from, String to) throws Exception {
        Map<String, String> m = SmlPartsTest.members(pkg);
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, String> e : m.entrySet()) {
            z.add(e.getKey(), e.getKey().equals(name) ? e.getValue().replace(from, to) : e.getValue());
        }
        return z.bytes();
    }

    @Test
    public void theTableFilesCiteTheirSources() throws Exception {
        String t = Files.readString(TestPaths.sanitizer().resolve("src/main/resources/docsan/xml/strict-namespaces.txt"),
                StandardCharsets.UTF_8);
        Check.isTrue(t.contains("ISO/IEC 29500-1:2016") && t.contains("Source and confidence"), "the namespace table cites its source");
        String p = Files.readString(TestPaths.sanitizer().resolve("src/main/resources/docsan/opc/part-names.rules"),
                StandardCharsets.UTF_8);
        Check.isTrue(p.contains("strict extendedProperties app") && p.contains("transitional extended-properties app"),
                "the two spellings are listed");
    }
}

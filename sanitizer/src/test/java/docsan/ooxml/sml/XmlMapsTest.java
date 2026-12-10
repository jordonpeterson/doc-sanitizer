package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static docsan.ooxml.sml.SmlPartsTest.CT_NS;
import static docsan.ooxml.sml.SmlPartsTest.REL_NS;
import static docsan.ooxml.sml.SmlPartsTest.SML;
import static docsan.ooxml.sml.SmlPartsTest.T;
import static docsan.ooxml.sml.SmlPartsTest.X;
import static docsan.ooxml.sml.SmlPartsTest.attrs;
import static docsan.ooxml.sml.SmlPartsTest.over;
import static docsan.ooxml.sml.SmlPartsTest.rel;
import static docsan.ooxml.sml.SmlPartsTest.skeleton;

/**
 * Excel XML maps and XML-mapped tables (work item H-3b; ECMA-376 Part 1, 12.3.19 and 18.4, 18.5.1): a hand-made
 * workbook with an XML maps part (an embedded schema with documentation), a table with {@code xmlColumnPr} and a
 * single-cell XML table goes through the standard registry. Every planted word is gone, pass 3 passes, the markup is
 * unchanged, and the same name is written the same way in the schema, the XPaths, the unique names, the root element
 * and the type references. Embedded schema constructs outside the closed vocabulary are exit 6. Every word, number and
 * path is invented.
 */
public class XmlMapsTest {
    static final String XS = "http://www.w3.org/2001/XMLSchema";
    static final String NS = "http://www.larkspurworks.example/orders";
    static final String HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    /** The invented words planted in the map: names, namespace, documentation, a file path. */
    static final List<String> WORDS = List.of("larkspur", "thistledown", "marrowmere", "pennyroyal", "oxbowcrest",
            "tansyfield", "ferrymoor", "harrowgate", "brindlewick", "fenwardine");

    static final String MAPS = "<MapInfo xmlns=\"" + X + "\" SelectionNamespaces=\"xmlns:ns1='" + NS + "'\">"
            + "<Schema ID=\"Schema7\" Namespace=\"" + NS + "\">"
            + "<xs:schema xmlns:xs=\"" + XS + "\" xmlns=\"" + NS + "\" xmlns:ns2=\"" + NS
            + "\" targetNamespace=\"" + NS + "\" elementFormDefault=\"qualified\">\n"
            + "<xs:element name=\"Thistledown\" type=\"Type_Thistledown\">"
            + "<xs:annotation><xs:documentation xml:lang=\"en\">Marrowmere pennyroyal notes</xs:documentation>"
            + "</xs:annotation></xs:element>\n"
            + "<xs:complexType name=\"Type_Thistledown\"><xs:sequence>"
            + "<xs:element name=\"Oxbowcrest\" type=\"xs:date\" minOccurs=\"0\"/>"
            + "<xs:element name=\"Tansyfield\" type=\"ns2:Type_Tansyfield\" maxOccurs=\"unbounded\"/>"
            + "<xs:element name=\"Status\"><xs:simpleType><xs:restriction base=\"xs:string\">"
            + "<xs:enumeration value=\"harrowgate\"/><xs:maxLength value=\"40\"/></xs:restriction></xs:simpleType>"
            + "</xs:element></xs:sequence><xs:attribute name=\"Ferrymoor\" type=\"xs:string\" use=\"required\"/>"
            + "</xs:complexType>\n"
            + "<xs:complexType name=\"Type_Tansyfield\"><xs:sequence>"
            + "<xs:element name=\"Brindlewick\" type=\"xs:decimal\"/></xs:sequence></xs:complexType>\n"
            + "</xs:schema></Schema>"
            + "<Map ID=\"2\" Name=\"Thistledown_Map\" RootElement=\"Thistledown\" SchemaID=\"Schema7\""
            + " ShowImportExportValidationErrors=\"false\" AutoFit=\"true\" Append=\"false\""
            + " PreserveSortAFLayout=\"true\" PreserveFormat=\"true\">"
            + "<DataBinding DataBindingName=\"Thistledown\" FileBinding=\"true\" ConnectionID=\"1\""
            + " FileBindingName=\"C:\\Users\\fenwardine\\harrowgate\\orders.xml\" DataBindingLoadMode=\"1\"/></Map>"
            + "</MapInfo>";

    static final String TABLE = HEADER + "<table xmlns=\"" + X + "\" id=\"1\" name=\"Table1\" displayName=\"Table1\""
            + " ref=\"A4:C5\" tableType=\"xml\" totalsRowShown=\"0\"><autoFilter ref=\"A4:C5\"/>"
            + "<tableColumns count=\"2\">"
            + "<tableColumn id=\"1\" uniqueName=\"Oxbowcrest\" name=\"Oxbowcrest\"><xmlColumnPr mapId=\"2\""
            + " xpath=\"/ns1:Thistledown/ns1:Oxbowcrest\" xmlDataType=\"date\"/></tableColumn>"
            + "<tableColumn id=\"2\" uniqueName=\"Brindlewick\" name=\"Brindlewick\"><xmlColumnPr mapId=\"2\""
            + " xpath=\"/ns1:Thistledown/ns1:Tansyfield/ns1:Brindlewick\" xmlDataType=\"decimal\"/></tableColumn>"
            + "</tableColumns><tableStyleInfo name=\"TableStyleMedium2\" showRowStripes=\"1\"/></table>";

    static final String SINGLE = HEADER + "<singleXmlCells xmlns=\"" + X + "\">"
            + "<singleXmlCell id=\"1\" r=\"A1\" connectionId=\"0\"><xmlCellPr id=\"1\" uniqueName=\"ns1:Thistledown\">"
            + "<xmlPr mapId=\"2\" xpath=\"/ns1:Thistledown/@Ferrymoor\" xmlDataType=\"string\"/></xmlCellPr>"
            + "</singleXmlCell></singleXmlCells>";

    static final String SHEET = HEADER + "<worksheet xmlns=\"" + X + "\" xmlns:r=\"" + T.replaceAll("/$", "")
            + "\"><sheetData><row r=\"4\"><c r=\"A4\" t=\"inlineStr\"><is><t>Oxbowcrest</t></is></c></row></sheetData>"
            + "<tableParts count=\"1\"><tablePart r:id=\"rId1\"/></tableParts></worksheet>";

    static final String WORKBOOK = HEADER + "<workbook xmlns=\"" + X + "\" xmlns:r=\"" + T.replaceAll("/$", "")
            + "\"><sheets><sheet name=\"Orders\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";

    static byte[] pkg(Map<String, String> replace) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/xl/workbook.xml", SML + "sheet.main+xml")
                + over("/xl/worksheets/sheet1.xml", SML + "worksheet+xml")
                + over("/xl/tables/table1.xml", SML + "table+xml")
                + over("/xl/tables/tableSingleCells1.xml", SML + "tableSingleCells+xml") + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "xl/workbook.xml") + "</Relationships>");
        z.add("xl/workbook.xml", replace.getOrDefault("workbook.xml", WORKBOOK));
        z.add("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "worksheet", "worksheets/sheet1.xml")
                + rel("rId2", replace.getOrDefault("mapsRel", "xmlMaps"), "xmlMaps.xml") + "</Relationships>");
        z.add("xl/xmlMaps.xml", replace.getOrDefault("xmlMaps.xml", MAPS));
        z.add("xl/worksheets/sheet1.xml", replace.getOrDefault("sheet1.xml", SHEET));
        z.add("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "table", "../tables/table1.xml")
                + rel("rId2", "tableSingleCells", "../tables/tableSingleCells1.xml") + "</Relationships>");
        z.add("xl/tables/table1.xml", replace.getOrDefault("table1.xml", TABLE));
        z.add("xl/tables/tableSingleCells1.xml", replace.getOrDefault("single.xml", SINGLE));
        return z.bytes();
    }

    static SmlPartsTest.Run run(Map<String, String> replace, Options.Strictness s) throws Exception {
        return SmlPartsTest.run(pkg(replace), s);
    }

    static SmlPartsTest.Run strict() throws Exception {
        return run(Map.of(), Options.Strictness.STRICT);
    }

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> run(Map.of(part, content), Options.Strictness.STRICT),
                "refused: " + part);
    }

    /** The map with {@code xml} spliced in before the first xs:complexType of the schema. */
    static String mapWith(String xml) {
        return MAPS.replaceFirst("<xs:complexType name=\"Type_Thistledown\">",
                Matcher.quoteReplacement(xml) + "<xs:complexType name=\"Type_Thistledown\">");
    }

    static List<String> all(String xml, String regex) {
        Matcher m = Pattern.compile(regex).matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            Check.isFalse(s.contains("larkspurworks") || s.contains("c:\\users"), "namespace and path in "
                    + e.getKey());
        }
    }

    @Test
    public void markupIsUnchangedAndXsdVocabularyIsKept() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.eq(skeleton(MAPS), skeleton(r.part("xl/xmlMaps.xml")), "the maps part keeps its markup");
        Check.eq(skeleton(TABLE), skeleton(r.part("xl/tables/table1.xml")), "the table keeps its markup");
        Check.eq(skeleton(SINGLE), skeleton(r.part("xl/tables/tableSingleCells1.xml")), "so does the single-cell table");
        String maps = r.part("xl/xmlMaps.xml");
        Check.isTrue(maps.contains("type=\"xs:date\"") && maps.contains("type=\"xs:decimal\"")
                && maps.contains("base=\"xs:string\"") && maps.contains("type=\"xs:string\""),
                "built-in datatypes are kept");
        Check.isTrue(maps.contains("use=\"required\"") && maps.contains("maxOccurs=\"unbounded\"")
                && maps.contains("minOccurs=\"0\"") && maps.contains("<xs:maxLength value=\"40\"/>")
                && maps.contains("elementFormDefault=\"qualified\"") && maps.contains("xml:lang=\"en\""),
                "the vocabulary words and small numbers are kept");
        Check.eq(List.of("date", "decimal"), attrs(r.part("xl/tables/table1.xml"), "xmlColumnPr", "xmlDataType"),
                "xmlDataType keeps the datatype");
        Check.eq(List.of("string"), attrs(r.part("xl/tables/tableSingleCells1.xml"), "xmlPr", "xmlDataType"),
                "in single cells too");
    }

    @Test
    public void theSameNameIsWrittenTheSameWayEverywhere() throws Exception {
        SmlPartsTest.Run r = strict();
        String maps = r.part("xl/xmlMaps.xml");
        String table = r.part("xl/tables/table1.xml");
        String single = r.part("xl/tables/tableSingleCells1.xml");
        // the root element: the schema's element, the map's RootElement, the type name, both XPaths and a unique name
        String root = attrs(maps, "xs:element", "name").get(0);
        Check.eq(root, attrs(maps, "Map", "RootElement").get(0), "the root element");
        Check.eq("Type_Thistledown".length(), attrs(maps, "xs:element", "type").get(0).length(), "type reference shape");
        Check.eq(attrs(maps, "xs:element", "type").get(0), attrs(maps, "xs:complexType", "name").get(0),
                "a type reference matches its definition");
        String prefixed = attrs(maps, "xs:element", "type").get(2);
        Check.isTrue(prefixed.startsWith("ns2:"), "a declared prefix is kept: " + prefixed);
        Check.eq(prefixed.substring(4), attrs(maps, "xs:complexType", "name").get(1),
                "a prefixed reference matches its definition");
        String child = attrs(maps, "xs:element", "name").get(1);   // Oxbowcrest
        Check.eq(attrs(table, "tableColumn", "uniqueName").get(0), attrs(table, "tableColumn", "name").get(0),
                "a column's unique name and header");
        String xp = attrs(table, "xmlColumnPr", "xpath").get(0);
        Check.eq("/ns1:" + root + "/ns1:" + child, xp, "a column's XPath names the schema's elements");
        Check.eq(child, attrs(table, "tableColumn", "uniqueName").get(0), "and its unique name the element");
        Check.eq("/ns1:" + root + "/@" + attrs(maps, "xs:attribute", "name").get(0),
                attrs(single, "xmlPr", "xpath").get(0), "a single cell's XPath names the attribute");
        Check.eq("ns1:" + root, attrs(single, "xmlCellPr", "uniqueName").get(0), "its unique name keeps the prefix");
        // schema and map references
        Check.eq(attrs(maps, "Schema", "ID").get(0), attrs(maps, "Map", "SchemaID").get(0), "schema id");
        Check.isFalse(attrs(maps, "Schema", "ID").get(0).equals("Schema7"), "the schema id is scrambled");
        // one namespace, four places
        String ns = attrs(maps, "Schema", "Namespace").get(0);
        Check.isFalse(ns.contains("example"), "the namespace is scrambled: " + ns);
        Check.eq(ns, attrs(maps, "xs:schema", "targetNamespace").get(0), "target namespace");
        Check.eq(ns, attrs(maps, "xs:schema", "xmlns").get(0), "default namespace");
        Check.eq(ns, attrs(maps, "xs:schema", "xmlns:ns2").get(0), "a prefixed declaration");
        Check.eq("xmlns:ns1='" + ns + "'", attrs(maps, "MapInfo", "SelectionNamespaces").get(0), "prefix mapping");
    }

    @Test
    public void longNumericIdsAreBoundedAndConsistent() throws Exception {
        String maps = MAPS.replace("<Map ID=\"2\"", "<Map ID=\"918273645\"");
        String table = TABLE.replace("mapId=\"2\"", "mapId=\"918273645\"");
        String single = SINGLE.replace("mapId=\"2\"", "mapId=\"918273645\"")
                .replace("<singleXmlCell id=\"1\"", "<singleXmlCell id=\"4829137561\"")
                .replace("<xmlCellPr id=\"1\"", "<xmlCellPr id=\"6172839405\"");
        SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", maps, "table1.xml", table, "single.xml", single),
                Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String id = attrs(r.part("xl/xmlMaps.xml"), "Map", "ID").get(0);
        Check.isTrue(id.matches("[1-9]\\d{5,9}") && !id.equals("918273645"), "a long map id is regenerated: " + id);
        Check.eq(List.of(id, id), attrs(r.part("xl/tables/table1.xml"), "xmlColumnPr", "mapId"), "table columns");
        Check.eq(List.of(id), attrs(r.part("xl/tables/tableSingleCells1.xml"), "xmlPr", "mapId"), "single cells");
        String cell = attrs(r.part("xl/tables/tableSingleCells1.xml"), "singleXmlCell", "id").get(0);
        String pr = attrs(r.part("xl/tables/tableSingleCells1.xml"), "xmlCellPr", "id").get(0);
        Check.isTrue(cell.matches("\\d{6,10}") && !cell.equals("4829137561"), "a long cell id: " + cell);
        Check.isTrue(pr.matches("\\d{6,10}") && !pr.equals("6172839405"), "a long cell property id: " + pr);
        // the small numbers Excel writes stay
        SmlPartsTest.Run small = strict();
        Check.eq(List.of("2"), attrs(small.part("xl/xmlMaps.xml"), "Map", "ID"), "a small map id is kept");
        Check.eq(List.of("1"), attrs(small.part("xl/xmlMaps.xml"), "DataBinding", "ConnectionID"), "connection id");
    }

    @Test
    public void aFileBindingNameIsAPath() throws Exception {
        String maps = r(MAPS.replace("C:\\Users\\fenwardine\\harrowgate\\orders.xml",
                "https://reports.larkspurworks.example/marrowmere/orders.xml"));
        Check.isTrue(maps.contains("FileBindingName=\"https://example.invalid/"), "a URL goes to the placeholder host: "
                + maps);
        String local = attrs(r(MAPS), "DataBinding", "FileBindingName").get(0);
        Check.isTrue(local.startsWith("https://example.invalid/"), "a drive path too: " + local);
    }

    private static String r(String maps) throws Exception {
        return run(Map.of("xmlMaps.xml", maps), Options.Strictness.STRICT).part("xl/xmlMaps.xml");
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), run(Map.of(), Options.Strictness.STANDARD).members(), "no warning-class event");
    }

    @Test
    public void everyConstructOfTheVocabularyIsAdmitted() throws Exception {
        String more = "<xs:import namespace=\"" + NS + "\" schemaLocation=\"http://schemas.larkspurworks.example/a.xsd\"/>"
                + "<xs:simpleType name=\"Penny\"><xs:union memberTypes=\"xs:int Penny2\"/></xs:simpleType>"
                + "<xs:simpleType name=\"Penny2\"><xs:list itemType=\"xs:token\"/></xs:simpleType>"
                + "<xs:group name=\"Fen\"><xs:choice><xs:element name=\"A1\" type=\"xs:int\"/>"
                + "<xs:any namespace=\"##other " + NS + "\" processContents=\"lax\"/></xs:choice></xs:group>"
                + "<xs:attributeGroup name=\"Brae\"><xs:attribute name=\"b\" default=\"marrowmere\"/>"
                + "<xs:anyAttribute namespace=\"##local\"/></xs:attributeGroup>"
                + "<xs:element name=\"Keyed\" block=\"#all\"><xs:complexType><xs:all>"
                + "<xs:element ref=\"Keyed\" minOccurs=\"0\"/></xs:all></xs:complexType>"
                + "<xs:key name=\"K1\"><xs:selector xpath=\"ns1:Thistledown/ns1:Tansyfield\"/><xs:field xpath=\"@Ferrymoor\"/></xs:key>"
                + "<xs:keyref name=\"K2\" refer=\"K1\"><xs:selector xpath=\".\"/><xs:field xpath=\"@a\"/></xs:keyref>"
                + "<xs:unique name=\"U\"><xs:selector xpath=\".\"/><xs:field xpath=\"@a\"/></xs:unique></xs:element>"
                + "<xs:complexType name=\"Cx\"><xs:simpleContent><xs:extension base=\"xs:decimal\">"
                + "<xs:attribute name=\"cur\" type=\"xs:string\" fixed=\"pennyroyal\"/></xs:extension></xs:simpleContent>"
                + "</xs:complexType>"
                + "<xs:simpleType name=\"R\"><xs:restriction base=\"xs:decimal\"><xs:minInclusive value=\"10.5\"/>"
                + "<xs:maxExclusive value=\"99.25\"/><xs:totalDigits value=\"9\"/><xs:fractionDigits value=\"2\"/>"
                + "<xs:pattern value=\"thistledown[0-9]+\"/><xs:whiteSpace value=\"collapse\"/>"
                + "</xs:restriction></xs:simpleType>"
                + "<xs:redefine schemaLocation=\"http://localhost/x.xsd\"><xs:simpleType name=\"Q\">"
                + "<xs:restriction base=\"Q\"/></xs:simpleType></xs:redefine>";
        SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", mapWith(more)), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String maps = r.part("xl/xmlMaps.xml").toLowerCase(Locale.ROOT);
        for (String word : WORDS) {
            Check.isFalse(maps.contains(word), "planted word: " + word);
        }
        Check.isTrue(maps.contains("namespace=\"##other ") && maps.contains("processcontents=\"lax\"")
                && maps.contains("block=\"#all\"") && maps.contains("membertypes=\"xs:int "),
                "the schema words are kept");
        Check.isTrue(maps.contains("<xs:mininclusive value=\"10.5\"/>") && maps.contains("<xs:maxexclusive value=\"99.25\"/>"),
                "a short decimal limit of its declared datatype is kept (valid, the pair stays ordered)");
        Check.isTrue(r.part("xl/xmlMaps.xml").contains("<xs:whiteSpace value=\"collapse\"/>"), "whitespace kept");
        Check.isFalse(r.part("xl/xmlMaps.xml").contains("localhost"), "a schema location is a URL");
    }

    @Test
    public void constructsOutsideTheVocabularyAreRefused() throws Exception {
        for (String bad : List.of(
                "<xs:annotation><xs:appinfo>marrowmere</xs:appinfo></xs:annotation>",
                "<xs:notation name=\"n\" public=\"p\"/>",
                "<xs:element name=\"x\" xs11:alternative=\"y\" xmlns:xs11=\"urn:invented\"/>",
                "<xs:element name=\"x\" dingle=\"marrowmere\"/>",
                "<xs:assert test=\"true()\"/>",
                "<xs:element name=\"x\"><fenwardine:foo xmlns:fenwardine=\"urn:marrowmere\"/></xs:element>",
                "<xs:element name=\"x\"><x:ext xmlns:x=\"" + X + "\"/></xs:element>")) {
            SanitizeException e = refused("xmlMaps.xml", mapWith(bad));
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6: " + bad);
        }
    }

    @Test
    public void constructsOutOfPlaceAreRefused() throws Exception {
        for (String bad : List.of(
                "<xs:restriction base=\"xs:string\"/>",                                     // under the schema
                "<xs:element name=\"x\"><xs:element name=\"y\"/></xs:element>",             // element in element
                "<xs:element name=\"x\"><xs:complexType><xs:enumeration value=\"a\"/></xs:complexType></xs:element>",
                "<xs:documentation>marrowmere</xs:documentation>")) {                       // outside an annotation
            SanitizeException e = refused("xmlMaps.xml", mapWith(bad));
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6: " + bad);
            Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a misplaced element: " + bad);
        }
        // the part's own grammar: wrong root, schema outside Schema, a foreign child of MapInfo
        for (String bad : List.of(
                "<worksheet xmlns=\"" + X + "\"/>",
                MAPS.replace("<Schema ID=\"Schema7\" Namespace=\"" + NS + "\">", "<Schema ID=\"Schema7\"><x:ext xmlns:x=\""
                        + X + "\"/>").replace("<xs:schema xmlns:xs=\"" + XS + "\" xmlns=\"" + NS + "\" targetNamespace=\""
                        + NS + "\" elementFormDefault=\"qualified\">", "<xs:schema xmlns:xs=\"" + XS + "\">"),
                MAPS.replace("</MapInfo>", "<ext/></MapInfo>"),
                MAPS.replace("<DataBinding ", "<Map ID=\"3\" Name=\"n\" RootElement=\"r\" SchemaID=\"Schema7\"/><DataBinding "))) {
            SanitizeException e = refused("xmlMaps.xml", bad);
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6: " + bad);
        }
    }

    @Test
    public void xmlMapMarkupStandsOnlyInItsOwnParts() throws Exception {
        // XML Schema elements and the map's elements in a worksheet, and the cell elements in the wrong place
        for (String bad : List.of("<xs:schema xmlns:xs=\"" + XS + "\"/>", "<MapInfo/>")) {
            SanitizeException e = refused("sheet1.xml", SHEET.replace("<sheetData>", bad + "<sheetData>"));
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6 in a worksheet: " + bad);
        }
        SanitizeException e = refused("table1.xml", TABLE.replace("<xmlColumnPr", "<xmlPr mapId=\"2\" xpath=\"/a\"/><xmlColumnPr"));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "xmlPr in a table");
        e = refused("single.xml", SINGLE.replace("<xmlPr ", "<xmlColumnPr "));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a column property in a single cell");
    }

    @Test
    public void thePartIsClaimedOnlyByItsRelationshipType() throws Exception {
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> run(Map.of("mapsRel", "customXml"), Options.Strictness.STRICT), "another relationship");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an unclaimed application/xml part: exit 6");
        Check.eq(LogCode.POLICY_UNCLAIMED, e.reason(), "unclaimed");
    }

    @Test
    public void anUndeclaredPrefixInATypeReferenceIsScrambledAsText() throws Exception {
        String maps = MAPS.replace("type=\"Type_Thistledown\"", "type=\"q9:Type_Thistledown\"");
        String out = run(Map.of("xmlMaps.xml", maps), Options.Strictness.STRICT).part("xl/xmlMaps.xml");
        Check.isFalse(out.contains("Type_") || out.toLowerCase(Locale.ROOT).contains("thistledown"),
                "the whole value is text");
    }

    @Test
    public void everyElementTheRulesDeclareHasItsParentsAndTheOtherWayRound() throws Exception {
        String rules;
        try (java.io.InputStream in = XmlMapsTest.class.getResourceAsStream("/docsan/rules/xsd.rules")) {
            rules = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        TreeSet<String> declared = new TreeSet<>(all(rules, "(?m)^element xs:([A-Za-z]+)"));
        Check.eq(new TreeSet<>(XmlMapVisitor.PARENTS.keySet()), declared, "xsd.rules and the parent table agree");
        Check.isFalse(declared.contains("appinfo") || declared.contains("notation"), "refused elements have no rule");
        for (String name : XmlMapNames.XSD_TYPES) {
            Check.isTrue(name.matches("[A-Za-z0-9]+"), "a datatype name: " + name);
        }
        Check.eq(46, XmlMapNames.XSD_TYPES.size(), "the 44 built-in datatypes of XML Schema 1.0 Part 2 and two ur-types");
    }

    // ---- the sanitized schema stays a valid XML Schema (review H-3b round 1) ----------------------------------------

    /** The errors the JDK's XML Schema compiler reports for {@code xsd}, one string each; empty: the schema loads. */
    static List<String> schemaErrors(String xsd) {
        List<String> errors = new ArrayList<>();
        javax.xml.validation.SchemaFactory sf =
                javax.xml.validation.SchemaFactory.newInstance(javax.xml.XMLConstants.W3C_XML_SCHEMA_NS_URI);
        sf.setErrorHandler(new org.xml.sax.ErrorHandler() {
            public void warning(org.xml.sax.SAXParseException x) {
            }

            public void error(org.xml.sax.SAXParseException x) {
                errors.add(x.getMessage());
            }

            public void fatalError(org.xml.sax.SAXParseException x) throws org.xml.sax.SAXException {
                errors.add(x.getMessage());
                throw x;
            }
        });
        try {
            sf.newSchema(new javax.xml.transform.stream.StreamSource(new java.io.StringReader(xsd)));
        } catch (org.xml.sax.SAXException e) {
            errors.add(String.valueOf(e.getMessage()));
        }
        return errors;
    }

    /** The embedded schemas of a maps part, each as a document of its own. */
    static List<String> schemas(String maps) {
        return all(maps, "(?s)(<xs:schema .*?</xs:schema>)");
    }

    static String esc(String v) {
        return v.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }

    static final String TYPED = "<xs:schema xmlns:xs=\"" + XS + "\" elementFormDefault=\"qualified\">"
            + "<xs:element name=\"Root\"><xs:complexType><xs:sequence>"
            + "<xs:element name=\"Flag\" type=\"xs:boolean\" default=\"true\"/>"
            + "<xs:element name=\"Count\" type=\"xs:int\" default=\"42\"/>"
            + "<xs:element name=\"Big\" type=\"xs:long\" fixed=\"-1234567890\"/>"
            + "<xs:element name=\"Small\" type=\"xs:unsignedByte\" default=\"200\"/>"
            + "<xs:element name=\"Price\" type=\"xs:decimal\" default=\"12345.678\"/>"
            + "<xs:element name=\"Rate\" type=\"xs:double\" default=\"1.5E10\"/>"
            + "<xs:element name=\"When\" type=\"xs:date\" default=\"2021-03-04\"/>"
            + "<xs:element name=\"Stamp\" type=\"xs:dateTime\" default=\"2021-03-04T05:06:07Z\"/>"
            + "<xs:element name=\"Clock\" type=\"xs:time\" default=\"05:06:07\"/>"
            + "<xs:element name=\"Span\" type=\"xs:duration\" default=\"P1Y2M\"/>"
            + "<xs:element name=\"Month\" type=\"xs:gYearMonth\" default=\"2021-03\"/>"
            + "<xs:element name=\"Hex\" type=\"xs:hexBinary\" default=\"CAFE\"/>"
            + "<xs:element name=\"Blob\" type=\"xs:base64Binary\" default=\"TWFycm93bWVyZQ==\"/>"
            + "<xs:element name=\"Lang\" type=\"xs:language\" default=\"de-CH\"/>"
            + "<xs:element name=\"Word\" type=\"xs:string\" default=\"marrowmere\"/>"
            + "<xs:element name=\"Other\" type=\"Thing\" default=\"pennyroyal\"/>"
            + "<xs:element name=\"Level\"><xs:simpleType><xs:restriction base=\"xs:int\">"
            + "<xs:minInclusive value=\"1\"/><xs:maxInclusive value=\"1234567\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Year\"><xs:simpleType><xs:restriction base=\"xs:date\">"
            + "<xs:minInclusive value=\"2000-01-01\"/><xs:maxExclusive value=\"2030-12-31\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Amount\"><xs:simpleType><xs:restriction base=\"xs:decimal\">"
            + "<xs:totalDigits value=\"8\"/><xs:fractionDigits value=\"2\"/><xs:minInclusive value=\"-0.5\"/>"
            + "<xs:maxInclusive value=\"98765432.1\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Size\"><xs:simpleType><xs:restriction base=\"xs:string\">"
            + "<xs:minLength value=\"2\"/><xs:maxLength value=\"2000000\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Digit\"><xs:simpleType><xs:restriction base=\"xs:int\">"
            + "<xs:enumeration value=\"1\"/><xs:enumeration value=\"2\"/><xs:enumeration value=\"300000\"/>"
            + "</xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Day\"><xs:simpleType><xs:restriction base=\"xs:date\">"
            + "<xs:enumeration value=\"2021-03-04\"/><xs:enumeration value=\"2021-03-05\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Kind\"><xs:simpleType><xs:restriction base=\"xs:string\">"
            + "<xs:enumeration value=\"tansyfield\"/><xs:enumeration value=\"harrowgate\"/>"
            + "<xs:pattern value=\"[A-Z]{3}-\\d{4}\"/><xs:pattern value=\"(harrowgate|tansyfield)[a-z]+x{2,5}\"/>"
            + "<xs:pattern value=\"\\p{L}+\\s*[^abc]{1,100000}\"/></xs:restriction></xs:simpleType></xs:element>"
            + "<xs:element name=\"Flagged\"><xs:simpleType><xs:restriction base=\"xs:boolean\">"
            + "<xs:pattern value=\"true\"/></xs:restriction></xs:simpleType></xs:element>"
            + "</xs:sequence><xs:attribute name=\"on\" type=\"xs:boolean\" default=\"false\"/>"
            + "<xs:attribute name=\"n\" type=\"xs:integer\" use=\"optional\" fixed=\"7\"/></xs:complexType></xs:element>"
            + "<xs:simpleType name=\"Thing\"><xs:restriction base=\"xs:string\"/></xs:simpleType></xs:schema>";

    static String mapsWithSchema(String schema) {
        return MAPS.replaceFirst("(?s)<xs:schema .*</xs:schema>", Matcher.quoteReplacement(schema))
                .replace("RootElement=\"Thistledown\"", "RootElement=\"Root\"");
    }

    @Test
    public void theSanitizedSchemaStillLoadsAsAnXmlSchema() throws Exception {
        String in = mapsWithSchema(TYPED);
        Check.eq(List.of(), schemaErrors(schemas(in).get(0)), "the hand-made schema is valid");
        SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", in), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String out = r.part("xl/xmlMaps.xml");
        List<String> errors = schemaErrors(schemas(out).get(0));
        Check.eq(List.of(), errors, "the sanitized schema is valid");
        String low = out.toLowerCase(Locale.ROOT);
        for (String w : List.of("marrowmere", "pennyroyal", "harrowgate", "tansyfield", "1234567890", "12345.678",
                "2021-03-04", "98765432", "cafe", "twfycm")) {
            Check.isFalse(low.contains(w), "planted value: " + w);
        }
        Check.isTrue(out.contains("default=\"true\"") && out.contains("default=\"false\"")
                && out.contains("default=\"42\"") && out.contains("fixed=\"7\""),
                "booleans and small integers are kept");
        Check.isTrue(out.contains("fixed=\"-99999\"") && out.contains("<xs:maxInclusive value=\"100001\"/>")
                && out.contains("<xs:enumeration value=\"99999\"/>") && out.contains("<xs:maxLength value=\"99999\"/>"),
                "long numbers become 99999");
        Check.isTrue(out.contains("default=\"00:00:00\"") && out.contains("default=\"P1D\"")
                && out.contains("default=\"2000-01\"") && out.contains("default=\"CAFE\"") == false
                && out.contains("default=\"0000\""), "other date and binary types are one valid value");
        Check.isTrue(!out.contains("default=\"2021-03-04\"") && out.matches("(?s).*default=\"\\d{4}-\\d{2}-\\d{2}\".*"),
                "a date is shifted");
        Check.isTrue(out.contains("[A-Z]{3}-\\d{4}") && out.contains("{1,100000}") == false && out.contains("{0,99999}")
                && out.contains("\\p{L}+\\s*[^"), "the pattern syntax is kept");
    }

    @Test
    public void everyPatternStaysAValidRegularExpression() throws Exception {
        docsan.scramble.ScrambleEngine engine = new docsan.scramble.ScrambleEngine(
                docsan.scramble.RunKey.fromSeed(new byte[] {5}), docsan.scramble.AvoidSet.EMPTY);
        XsdValues values = new XsdValues(engine, new docsan.leak.KeptTokens());
        List<String> valid = List.of("[A-Z]{3}-\\d{4}", "(harrowgate|tansyfield)[a-z]+x{2,5}", "\\p{L}+\\s*[^abc]{1,100000}",
                "[a-z-[aeiou]]+", "\\i\\c*", "a?b*c+", "(a(b|c))+", "[\\n\\t\\-]+", "\\.\\?\\*", "[0-9]{6,}",
                "x{1234567,}", "x{1234567,7654321}", "^start$", "[-a-c]", "[a-c-]", "(thistledown)", "\\p{IsBasicLatin}+",
                "\\{[0-9A-F]{8}-[0-9A-F]{4}\\}", "[\\w.-]+@[\\w.-]+", "a|b|", "[\\p{L}\\d_]{2,64}", "oxbow crest");
        for (String re : valid) {
            Check.eq(List.of(), schemaErrors(patternSchema(re)), "the input is valid: " + re);
            String out = values.pattern(re);
            Check.eq(List.of(), schemaErrors(patternSchema(out)), "valid: " + re + " -> " + out);
            for (String word : all(re.replace("IsBasicLatin", ""), "([a-zA-Z]{4,})")) {
                Check.isFalse(out.contains(word), "the author's word " + word + " is gone: " + out);
            }
        }
        for (String broken : List.of("a{", "(", "[", "\\q", "a)", "[z-a]", "[]", "*a", "a{3,1}", "x{", "[a-z-0]")) {
            Check.eq(".*", values.pattern(broken), "unreadable becomes a wildcard: " + broken);
        }
        Check.isTrue(values.pattern("harrowgate[a-z]").endsWith("[a-z]") && !values.pattern("harrowgate[a-z]").contains("harrow"),
                "the literal goes, the class stays");
        Check.eq("[A-Z]{3}-\\d{4}", values.pattern("[A-Z]{3}-\\d{4}"), "pure syntax is kept as it is");
        Check.eq("x{0,}", values.pattern("x{1234567,}").replaceAll("^.", "x"), "a wide quantifier becomes valid");
    }

    static String patternSchema(String re) {
        return "<xs:schema xmlns:xs=\"" + XS + "\"><xs:simpleType name=\"t\"><xs:restriction base=\"xs:string\">"
                + "<xs:pattern value=\"" + esc(re) + "\"/></xs:restriction></xs:simpleType></xs:schema>";
    }

    @Test
    public void aValueThatIsNotValidForItsTypeStaysText() throws Exception {
        String schema = "<xs:schema xmlns:xs=\"" + XS + "\"><xs:element name=\"A\" type=\"xs:boolean\" default=\"hobkMarrowmere\"/>"
                + "<xs:element name=\"B\" type=\"xs:unsignedByte\" default=\"-5\"/>"
                + "<xs:element name=\"C\" type=\"xs:date\" default=\"pennyroyal\"/></xs:schema>";
        String out = run(Map.of("xmlMaps.xml", mapsWithSchema(schema)), Options.Strictness.STRICT).part("xl/xmlMaps.xml")
                .toLowerCase(Locale.ROOT);
        Check.isFalse(out.contains("marrowmere") || out.contains("pennyroyal") || out.contains("default=\"-5\""),
                "scrambled as text");
    }

    @Test
    public void aColumnsUniqueNameKeepsThePrefixTheXPathsUse() throws Exception {
        String table = TABLE.replace("uniqueName=\"Oxbowcrest\"", "uniqueName=\"ns1:Oxbowcrest\"");
        SmlPartsTest.Run r = run(Map.of("table1.xml", table), Options.Strictness.STRICT);
        String t = r.part("xl/tables/table1.xml");
        String xp = attrs(t, "xmlColumnPr", "xpath").get(0);
        Check.eq(xp.substring(xp.lastIndexOf('/') + 1), attrs(t, "tableColumn", "uniqueName").get(0),
                "prefix and name agree with the XPath: " + xp);
        Check.isTrue(attrs(t, "tableColumn", "uniqueName").get(0).startsWith("ns1:"), "the prefix is kept");
    }

    // ---- review round 2: closed escape names, range endpoints, depth, ordered limits ---------------------------------

    static XsdValues values() {
        return new XsdValues(new docsan.scramble.ScrambleEngine(docsan.scramble.RunKey.fromSeed(new byte[] {6}),
                docsan.scramble.AvoidSet.EMPTY), new docsan.leak.KeptTokens());
    }

    @Test
    public void onlyTheCategoriesAndBlocksOfAppendixFAreKept() throws Exception {
        XsdValues v = values();
        Check.eq(36, XsdValues.CATEGORIES.size(), "the 36 general categories");
        for (String name : XsdValues.CATEGORIES) {
            Check.eq("\\p{" + name + "}", v.pattern("\\p{" + name + "}"), "kept: " + name);
            Check.eq("[\\P{" + name + "}]", v.pattern("[\\P{" + name + "}]"), "kept in a class: " + name);
        }
        for (String name : XsdValues.BLOCKS) {
            Check.eq("\\p{" + name + "}+", v.pattern("\\p{" + name + "}+"), "kept: " + name);
            Check.eq(List.of(), schemaErrors(patternSchema("\\p{" + name + "}")), "the JDK knows the block " + name);
        }
        for (String name : XsdValues.CATEGORIES) {
            Check.eq(List.of(), schemaErrors(patternSchema("\\p{" + name + "}")), "the JDK knows the category " + name);
        }
        for (String bad : List.of("\\p{Larkspur}", "[\\p{Marrowmere}]", "\\p{Thistle-Down}", "\\p{IsLarkspur}",
                "\\P{Larkspur}", "\\p{l}", "\\p{lu}", "\\p{L }", "\\p{Cs}", "\\p{IsBasicLatin-}", "\\p{isBasicLatin}",
                "\\p{IsBasicLatin}\\p{Pennyroyal}", "\\p{}", "\\p{L")) {
            Check.eq(".*", v.pattern(bad), "not in Appendix F: " + bad);
        }
    }

    @Test
    public void letterRangesAreNotKeptAsTheyAreWritten() throws Exception {
        XsdValues v = values();
        for (String re : List.of("[l-l][a-a][r-r][k-k]", "[a-larkspur]", "[A-Fa-f0-9]", "[a-c]+", "[x-z-[y]]", "[\\n-\\r]",
                "[0-9]", "\\d{3}", "[!-/]", "[a-a]")) {
            String out = v.pattern(re);
            Check.eq(List.of(), schemaErrors(patternSchema(out)), "valid: " + re + " -> " + out);
            Check.isFalse(out.matches(".*[a-z]-[a-z].*") && !out.contains("a-z"), "no letter range: " + out);
            Check.isFalse(out.contains("l-l") || out.contains("a-l") || out.contains("k-k"), "no spelled word: " + out);
        }
        Check.eq("[a-z]", v.pattern("[l-l]"), "a lower-case letter range is the alphabet");
        Check.eq("[A-Za-z0-9]", v.pattern("[A-Fa-f0-9]"), "ranges of either case");
        Check.eq("[0-9]", v.pattern("[0-9]"), "a digit range is syntax");
        Check.eq("[!-/]", v.pattern("[!-/]"), "so is a punctuation range");
        for (String re : List.of("[A-z]", "[\u0430-\u044f]",
                "[a-9]", "[\u00e0-\u00ff]")) {
            Check.eq(".*", v.pattern(re), "a range of other letters is not read: " + re);
        }
    }

    @Test
    public void deepOrLongPatternsFallBackToAWildcard() throws Exception {
        XsdValues v = values();
        Check.eq(".*", v.pattern("(".repeat(10000) + "a" + ")".repeat(10000)), "ten thousand groups");
        Check.eq(".*", v.pattern("[a-z-[".repeat(5000) + "a" + "]]".repeat(5000)), "deeply nested subtractions");
        String ok = "(".repeat(60) + "a" + ")".repeat(60);
        String out = v.pattern(ok);
        Check.eq(List.of(), schemaErrors(patternSchema(out)), "sixty groups stay valid");
        Check.isTrue(out.startsWith("(".repeat(60)), "and stay: " + out.length());
        Check.eq(".*", v.pattern("(".repeat(70) + "a" + ")".repeat(70)), "beyond the depth cap");
        Check.eq(".*", v.pattern("a".repeat(XsdValues.MAX_PATTERN + 1)), "beyond the length cap");
    }

    @Test
    public void limitsThatAreReplacedStayOrdered() throws Exception {
        String schema = "<xs:schema xmlns:xs=\"" + XS + "\">"
                + restr("integer", "<xs:minExclusive value=\"100000\"/><xs:maxInclusive value=\"200000\"/>")
                + restr("integer", "<xs:minExclusive value=\"100000\"/><xs:maxExclusive value=\"100002\"/>")
                + restr("long", "<xs:minInclusive value=\"-300000\"/><xs:maxExclusive value=\"-200000\"/>")
                + restr("int", "<xs:minExclusive value=\"-300000\"/><xs:maxExclusive value=\"500000\"/>")
                + restr("decimal", "<xs:minExclusive value=\"123456.5\"/><xs:maxExclusive value=\"234567.5\"/>")
                + restr("double", "<xs:minExclusive value=\"1.5E300\"/><xs:maxExclusive value=\"2.5E300\"/>")
                + restr("integer", "<xs:minExclusive value=\"5\"/><xs:maxExclusive value=\"200000\"/>")
                + restr("date", "<xs:minExclusive value=\"2001-02-03\"/><xs:maxExclusive value=\"2020-02-03\"/>")
                + restr("gYear", "<xs:minExclusive value=\"2001\"/><xs:maxExclusive value=\"2020\"/>")
                + restr("gYearMonth", "<xs:minExclusive value=\"2001-02\"/><xs:maxExclusive value=\"2020-02\"/>")
                + restr("time", "<xs:minExclusive value=\"01:02:03\"/><xs:maxExclusive value=\"04:05:06\"/>")
                + restr("gMonthDay", "<xs:minExclusive value=\"--02-03\"/><xs:maxExclusive value=\"--11-12\"/>")
                + restr("duration", "<xs:minExclusive value=\"P1Y\"/><xs:maxExclusive value=\"P5Y\"/>")
                + restr("string", "<xs:minLength value=\"200000\"/><xs:maxLength value=\"300000\"/>")
                + restr("decimal", "<xs:totalDigits value=\"2000000\"/><xs:fractionDigits value=\"1000000\"/>")
                + "</xs:schema>";
        Check.eq(List.of(), schemaErrors(schema), "the hand-made limits are valid");
        SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", mapsWithSchema(schema)), Options.Strictness.STRICT);
        String out = r.part("xl/xmlMaps.xml");
        Check.eq(List.of(), schemaErrors(schemas(out).get(0)), "the limits are still ordered after sanitizing");
        Check.isTrue(out.contains("value=\"100000\"") && out.contains("value=\"100001\"")
                && out.contains("value=\"-100001\"") && out.contains("value=\"-100000\""), "the replacements");
        Check.isTrue(r.check().passed(), "pass 3 passes");
    }

    // ---- review round 3: decimal limit pairs, defaults of declared types, digit ranges --------------------------------

    @Test
    public void everyDecimalLimitPairStaysValid() throws Exception {
        List<String> values = List.of("-12345.6", "-0.123456", "-100000.5", "-99999.9", "0.5", "12345.6", "20000",
                "99999.9", "100000.0", "100000.5", "123456.7", "0.123456", "0.000000", "1", "2", "99999", "100", "1000000",
                "-1000000", "0.12345", ".12345", "1E5", "1.5E10", "5E-9", "1E-999999999999", "1E999999999999", "0E999999999999",
                "99999.5", "INF", "-INF");
        List<String[]> kinds = List.of(new String[] {"minInclusive", "maxInclusive"},
                new String[] {"minExclusive", "maxInclusive"}, new String[] {"minInclusive", "maxExclusive"},
                new String[] {"minExclusive", "maxExclusive"});
        StringBuilder in = new StringBuilder("<xs:schema xmlns:xs=\"" + XS + "\">");
        StringBuilder out = new StringBuilder(in);
        int pairs = 0;
        for (String base : List.of("decimal", "double", "float")) {
            for (String lo : values) {
                for (String hi : values) {
                    for (String[] k : kinds) {
                        boolean inf = lo.contains("INF") || hi.contains("INF");
                        boolean huge = lo.contains("999999999999") || hi.contains("999999999999");
                        if (base.equals("decimal") && (inf || huge) || inf && huge) {
                            continue;   // not decimals; and a double beyond its range is INF, equal to INF
                        }
                        String a = "<xs:" + k[0] + " value=\"" + lo + "\"/><xs:" + k[1] + " value=\"" + hi + "\"/>";
                        String one = "<xs:schema xmlns:xs=\"" + XS + "\">" + restr(base, a) + "</xs:schema>";
                        if (!schemaErrors(one).isEmpty()) {
                            continue;   // the input pair is not a valid pair
                        }
                        XsdValues v = values();
                        String b = "<xs:" + k[0] + " value=\"" + v.typed(lo, base, -1) + "\"/><xs:" + k[1] + " value=\""
                                + v.typed(hi, base, 1) + "\"/>";
                        String two = "<xs:schema xmlns:xs=\"" + XS + "\">" + restr(base, b) + "</xs:schema>";
                        Check.eq(List.of(), schemaErrors(two), base + " " + k[0] + " " + lo + " " + k[1] + " " + hi
                                + " -> " + b);
                        pairs++;
                    }
                }
            }
        }
        Check.isTrue(pairs > 4000, "the pairs that were checked: " + pairs);
        XsdValues v = values();
        Check.eq("12345", v.typed("12345.6", "decimal", -1), "a lower limit is rounded down");
        Check.eq("12346", v.typed("12345.6", "decimal", 1), "an upper limit is rounded up");
        Check.eq("0.1234", v.typed("0.123456", "double", -1), "below one");
        Check.eq("100000", v.typed("1000000", "decimal", -1), "beyond five digits of integer part");
        Check.eq("100001", v.typed("1000000", "decimal", 1), "an upper limit");
    }

    private static String loaded(String body) {
        return "<xs:schema xmlns:xs=\"" + XS + "\" xmlns=\"urn:t\" targetNamespace=\"urn:t\">" + body + "</xs:schema>";
    }

    private static String sanitizedSchema(String schema) throws Exception {
        SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", mapsWithSchema(schema)), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        return schemas(r.part("xl/xmlMaps.xml")).get(0);
    }

    @Test
    public void aDefaultOnADeclaredSimpleTypeFollowsItsEnumeration() throws Exception {
        String e = "<xs:enumeration value=\"7\"/><xs:enumeration value=\"8\"/><xs:enumeration value=\"123456789\"/>";
        String schema = loaded(
                // the type is declared after its use, and through a chain
                "<xs:element name=\"A\" type=\"E2\" default=\"7\"/>"
                + "<xs:element name=\"B\" type=\"E1\" fixed=\"123456789\"/>"
                + "<xs:attribute name=\"c\" type=\"E2\" default=\"8\"/>"
                + "<xs:element name=\"D\"><xs:simpleType><xs:restriction base=\"xs:int\">" + e
                + "</xs:restriction></xs:simpleType></xs:element>"
                + "<xs:element name=\"F\" default=\"123456789\"><xs:simpleType><xs:restriction base=\"E1\"/>"
                + "</xs:simpleType></xs:element>"
                + "<xs:element name=\"G\" type=\"D1\" default=\"2019-03-14\"/>"
                + "<xs:element name=\"H\" type=\"Words\" default=\"larkspur\"/>"
                + "<xs:element name=\"I\" type=\"Code\" default=\"AB-12\"/>"
                + "<xs:simpleType name=\"E2\"><xs:restriction base=\"E1\"><xs:enumeration value=\"7\"/>"
                + "<xs:enumeration value=\"8\"/></xs:restriction></xs:simpleType>"
                + "<xs:simpleType name=\"E1\"><xs:restriction base=\"xs:int\">" + e + "</xs:restriction></xs:simpleType>"
                + "<xs:simpleType name=\"D1\"><xs:restriction base=\"xs:date\"><xs:enumeration value=\"2019-03-14\"/>"
                + "</xs:restriction></xs:simpleType>"
                + "<xs:simpleType name=\"Words\"><xs:restriction base=\"xs:token\"><xs:enumeration value=\"larkspur\"/>"
                + "<xs:pattern value=\"larkspur\"/></xs:restriction></xs:simpleType>"
                + "<xs:simpleType name=\"Code\"><xs:restriction base=\"xs:string\"><xs:pattern value=\"[A-Z]{2}-[0-9]{2}\"/>"
                + "</xs:restriction></xs:simpleType>");
        Check.eq(List.of(), schemaErrors(schema), "the hand-made schema is valid");
        String out = sanitizedSchema(schema);
        Check.eq(List.of(), schemaErrors(out), "the sanitized schema is valid: " + out);
        Check.isTrue(out.contains("default=\"7\"") && out.contains("default=\"8\"")
                && out.contains("<xs:enumeration value=\"7\"/>"), "small numbers stay: " + out);
        Check.isFalse(out.contains("larkspur") || out.contains("123456789"), "no author word or number: " + out);
    }

    @Test
    public void aTypeThatCannotBeResolvedStaysText() throws Exception {
        String schema = loaded(
                "<xs:element name=\"A\" type=\"L\" default=\"1 2 3\"/>"
                + "<xs:element name=\"B\" type=\"U\" default=\"5\"/>"
                + "<xs:element name=\"C\" type=\"Loop1\" default=\"larkspur\"/>"
                + "<xs:element name=\"D\" type=\"Missing\" default=\"thistledown\"/>"
                + "<xs:simpleType name=\"L\"><xs:list itemType=\"xs:int\"/></xs:simpleType>"
                + "<xs:simpleType name=\"U\"><xs:union memberTypes=\"xs:int xs:string\"/></xs:simpleType>"
                + "<xs:simpleType name=\"Loop1\"><xs:restriction base=\"Loop2\"/></xs:simpleType>"
                + "<xs:simpleType name=\"Loop2\"><xs:restriction base=\"Loop1\"/></xs:simpleType>");
        String out = sanitizedSchema(schema);
        Check.isFalse(out.contains("larkspur") || out.contains("thistledown"), "no author word: " + out);
        Check.isTrue(out.contains("<xs:element ") && !out.contains("default=\"5\""), "scrambled as text: " + out);
        // a chain longer than the cap is refused as text, not followed without end
        StringBuilder chain = new StringBuilder("<xs:element name=\"A\" type=\"T0\" default=\"7\"/>");
        for (int i = 0; i < 40; i++) {
            chain.append("<xs:simpleType name=\"T").append(i).append("\"><xs:restriction base=\"")
                    .append(i == 39 ? "xs:int" : "T" + (i + 1)).append("\"/></xs:simpleType>");
        }
        Check.isTrue(sanitizedSchema(loaded(chain.toString())).length() > 0, "a long chain is read");
    }

    @Test
    public void aRangeThatCouldSpellDigitsIsReplaced() throws Exception {
        XsdValues v = values();
        for (String re : List.of("[4-4][7-7][1-1][1-1]", "[3-5]", "[1-9]", "[0-8]", "[#-#]", "[\\.-\\.]", "[5-7]{2}",
                "[0-9][4-4]", "[\u0663-\u0663]")) {
            String out = v.pattern(re);
            Check.eq(List.of(), schemaErrors(patternSchema(out)), "valid: " + re + " -> " + out);
            Check.isFalse(out.replace("0-9", "").matches("(?s).*[0-9]-[0-9].*"), "no digit range but 0-9: " + out);
            Check.isFalse(out.contains("4711") || out.contains("4-4"), "nothing spells the digits: " + out);
        }
        Check.eq("[0-9][0-9][0-9][0-9]", v.pattern("[4-4][7-7][1-1][1-1]"), "four digit classes");
        Check.eq("[0-9]", v.pattern("[3-5]"), "a digit range is the whole range");
        Check.eq("[0-9]", v.pattern("[#-#]"), "so is a range of one character");
        Check.eq("[0-9]", v.pattern("[0-9]"), "0-9 is kept");
        Check.eq("[!-/]", v.pattern("[!-/]"), "an ASCII punctuation range is kept");
        Check.eq("\\d{3}", v.pattern("\\d{3}"), "\\d is syntax");
    }

    // ---- review round 4: exponents of six digits or more --------------------------------------------------------------

    @Test
    public void hugeExponentsNeitherCrashNorLeak() throws Exception {
        List<String> values = List.of("1e-1000000000", "1e-2000000000", "5e-2147483647", "1e-10000000", "1e-100000000",
                "1e-300000", "-1e-300000", "1E+2147483648", "-1E+2147483648", "1.5e300000", "0e300000", "0.0e-99999999999",
                "1E-99999", "-1E-99999", "1E99999", "9e-6", "-9e-6", "1e-000005");
        long t = System.nanoTime();
        for (String base : List.of("double", "float")) {
            for (String v : values) {
                for (int bound : new int[] {-1, 0, 1}) {
                    String out = values().typed(v, base, bound);
                    Check.isTrue(out.matches("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]{1,5})?"), "a number: " + v + " -> " + out);
                    Check.isFalse(out.matches(".*[0-9]{6}.*") && !List.of("100000", "100001", "-100000", "-100001").contains(out),
                            "no token of six digits but the constants: " + v + " -> " + out);
                }
            }
        }
        Check.isTrue(System.nanoTime() - t < 5_000_000_000L, "no value costs time");
        for (String v : List.of("1e-300000", "1E+2147483648", "-1e-300000", "5e-2147483647")) {
            String schema = "<xs:schema xmlns:xs=\"" + XS + "\">"
                    + "<xs:element name=\"A\" type=\"xs:double\" default=\"" + v + "\"/>"
                    + restr("double", "<xs:minInclusive value=\"" + v + "\"/><xs:maxInclusive value=\"INF\"/>")
                    + restr("float", "<xs:enumeration value=\"" + v + "\"/><xs:maxInclusive value=\"INF\"/>")
                    + "</xs:schema>";
            Check.eq(List.of(), schemaErrors(schema), "the hand-made schema loads: " + v);
            SmlPartsTest.Run r = run(Map.of("xmlMaps.xml", mapsWithSchema(schema)), Options.Strictness.STRICT);
            Check.isTrue(r.check().passed(), "pass 3 passes for " + v);
            Check.eq(List.of(), schemaErrors(schemas(r.part("xl/xmlMaps.xml")).get(0)), "and the schema loads: " + v);
        }
    }

    private static int restrictions;

    static String restr(String base, String facets) {
        return "<xs:simpleType name=\"t" + (restrictions++) + "\"><xs:restriction base=\"xs:" + base + "\">" + facets + "</xs:restriction></xs:simpleType>";
    }
}

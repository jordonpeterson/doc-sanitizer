package docsan.ooxml.sml;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The visitor of the XML maps part (work item H-3b; ECMA-376 Part 1, 12.3.19 "XML Maps Part", 18.4 "XML Mappings"): a
 * {@link SmlVisitor} that also checks where each element stands, so the part is the closed grammar it is and nothing
 * outside it is rewritten by a rule that happens to know the name.
 * <ul>
 *   <li>the root is {@code MapInfo}; {@code Schema} and {@code Map} are its children and {@code DataBinding} is a
 *       child of {@code Map} (CT_MapInfo, CT_Map);</li>
 *   <li>a {@code Schema} holds XML Schema documents ({@code xsd:schema}) and nothing else: an embedded schema is
 *       the author's text and identifiers. Only the vocabulary of XML Schema 1.0 Part 1, 3 ("Schema Component
 *       Details", the structures {@code xsd.rules} lists) is admitted, each element only where the schema for
 *       schemas puts it ({@link #PARENTS}); {@code appinfo}, {@code notation} and any other element, and any element
 *       of another namespace (including the Office extension markup), is exit 6.</li>
 * </ul>
 * Everything else is the rules'. A markup compatibility element or an extension list has no place in this part (the
 * grammar CT_MapInfo has no extension point), so it is refused here as in every position the specification does not
 * give it.
 */
final class XmlMapVisitor extends SmlVisitor {
    private static final String X = WorkbookIndex.X;
    private static final QName MAP_INFO = new QName(X, "MapInfo");
    private static final QName SCHEMA = new QName(X, "Schema");
    private static final QName MAP = new QName(X, "Map");
    private static final QName DATA_BINDING = new QName(X, "DataBinding");

    /** Where each element of the XML Schema vocabulary may stand: the local names of its parents. */
    static final Map<String, Set<String>> PARENTS = parents();

    private static Map<String, Set<String>> parents() {
        Set<String> structures = Set.of("schema", "element", "attribute", "complexType", "simpleType", "sequence",
                "choice", "all", "group", "attributeGroup", "complexContent", "simpleContent", "extension",
                "restriction", "list", "union", "any", "anyAttribute", "import", "include", "redefine", "unique", "key",
                "keyref", "selector", "field", "enumeration", "pattern", "length", "minLength", "maxLength",
                "totalDigits", "fractionDigits", "minInclusive", "maxInclusive", "minExclusive", "maxExclusive",
                "whiteSpace");
        Map<String, Set<String>> m = new java.util.HashMap<>();
        m.put("schema", Set.of());   // its parent is x:Schema, checked apart
        m.put("annotation", structures);
        m.put("documentation", Set.of("annotation"));
        m.put("import", Set.of("schema"));
        m.put("include", Set.of("schema"));
        m.put("redefine", Set.of("schema"));
        m.put("element", Set.of("schema", "sequence", "choice", "all"));
        m.put("attribute", Set.of("schema", "complexType", "extension", "restriction", "attributeGroup"));
        m.put("complexType", Set.of("schema", "element", "redefine"));
        m.put("simpleType", Set.of("schema", "element", "attribute", "restriction", "list", "union", "redefine"));
        m.put("sequence", Set.of("complexType", "restriction", "extension", "group", "sequence", "choice"));
        m.put("choice", Set.of("complexType", "restriction", "extension", "group", "sequence", "choice"));
        m.put("all", Set.of("complexType", "restriction", "extension", "group"));
        m.put("group", Set.of("schema", "redefine", "complexType", "sequence", "choice", "extension", "restriction"));
        m.put("attributeGroup", Set.of("schema", "redefine", "complexType", "extension", "restriction",
                "attributeGroup"));
        m.put("complexContent", Set.of("complexType"));
        m.put("simpleContent", Set.of("complexType"));
        m.put("extension", Set.of("complexContent", "simpleContent"));
        m.put("restriction", Set.of("complexContent", "simpleContent", "simpleType"));
        m.put("list", Set.of("simpleType"));
        m.put("union", Set.of("simpleType"));
        m.put("any", Set.of("sequence", "choice"));
        m.put("anyAttribute", Set.of("complexType", "extension", "restriction", "attributeGroup"));
        m.put("unique", Set.of("element"));
        m.put("key", Set.of("element"));
        m.put("keyref", Set.of("element"));
        m.put("selector", Set.of("unique", "key", "keyref"));
        m.put("field", Set.of("unique", "key", "keyref"));
        for (String facet : List.of("enumeration", "pattern", "length", "minLength", "maxLength", "totalDigits",
                "fractionDigits", "minInclusive", "maxInclusive", "minExclusive", "maxExclusive", "whiteSpace")) {
            m.put(facet, Set.of("restriction"));
        }
        return Map.copyOf(m);
    }

    private final XmlMapNames names;
    private final XmlMapTypes types;
    /** The number of start tags met so far: the next element's position in document order ({@link XmlMapTypes}). */
    private int ordinal;

    XmlMapVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                  UnaryOperator<String> relationships, FormulaRewriter formulas, WorkbookIndex book,
                  XmlMapNames names, XmlMapTypes types) {
        super(rules, values, kept, policy, relationships, formulas, book);
        this.names = names;
        this.types = types;
    }

    /** Whether {@code n} is markup of the XML maps part: its four SpreadsheetML elements and every XML Schema element. */
    static boolean mapName(QName n) {
        return n.getNamespaceURI().equals(XmlMapNames.XSD_NS)
                || n.equals(MAP_INFO) || n.equals(SCHEMA) || n.equals(MAP) || n.equals(DATA_BINDING);
    }

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        QName n = e.name();
        int ordinal = this.ordinal++;
        List<QName> at = path.snapshot();
        QName parent = at.size() > 1 ? at.get(at.size() - 2) : null;
        boolean ok;
        if (at.size() == 1) {
            ok = n.equals(MAP_INFO);
        } else if (n.equals(SCHEMA) || n.equals(MAP)) {
            ok = at.size() == 2;
        } else if (n.equals(DATA_BINDING)) {
            ok = at.size() == 3 && MAP.equals(parent);
        } else if (n.getNamespaceURI().equals(XmlMapNames.XSD_NS)) {
            Set<String> allowed = PARENTS.get(n.getLocalPart());
            ok = allowed != null && at.size() > 2 && SCHEMA.equals(at.get(1))
                    && (n.getLocalPart().equals("schema") ? at.size() == 3
                    : parent != null && parent.getNamespaceURI().equals(XmlMapNames.XSD_NS)
                    && allowed.contains(parent.getLocalPart()));
        } else {
            ok = false;
        }
        if (!ok) {
            throw misplaced();
        }
        names.declared(null, 0);
        XmlMapTypes.Declared d = types.at(ordinal);
        if (d != null) {
            String local = n.getLocalPart();
            int bound = local.startsWith("min") ? -1 : local.startsWith("max") ? 1 : 0;
            // a value of a type with a pattern is text, as the pattern's own literals are: the scramble of a value
            // matches the classes of the pattern where it matches the scramble of the pattern's literals
            names.declared(d.patterned() && bound == 0 && !n.getLocalPart().equals("pattern") ? null : d.builtin(), bound);
        }
        super.start(e, path, edit);
        names.declared(null, 0);
    }
}

package docsan.ooxml.sml;

import docsan.leak.KeptTokens;
import docsan.ooxml.wml.DataBinding;
import docsan.opc.PackagePlan;
import docsan.rules.Kind;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The names of an Excel XML map (work item H-3b; ECMA-376 Part 1, 18.4 "XML Mappings": {@code MapInfo},
 * {@code xmlCellPr}, {@code xmlColumnPr}, {@code xmlPr}; [MS-OI29500]): the kinds {@code XPATH} and {@code PREFIX_MAP}
 * of SpreadsheetML parts, in the forms {@code sml.rules} and {@code xsd.rules} name by their first argument.
 *
 * <p>An XML map ties cells and table columns to the elements and attributes of an XML Schema the workbook embeds
 * ({@code x:Schema}). Every name in it (the schema's element, attribute and type names, the root element, the XPaths
 * of cells and columns, the unique names, the prefixes and namespace URIs) is the author's, and the structure only
 * works when the same name is written the same way everywhere. So all of them go through the one name scope
 * {@code xpath-name} the Word data bindings use ({@link DataBinding}), and every namespace URI through the same rule as
 * a namespace declaration.
 * <ul>
 *   <li>(no argument) {@code XPATH}: an XPath ({@link DataBinding#xpath}); {@code PREFIX_MAP}: the prefix mappings of
 *       {@code MapInfo/@SelectionNamespaces} ({@link DataBinding#prefixMappings});</li>
 *   <li>{@code XPATH ncname}: an NCName defined by the schema or naming a schema's element (a schema's
 *       {@code name}, the map's {@code RootElement}); anything else is scrambled as text;</li>
 *   <li>{@code XPATH qname} and {@code XPATH qnames}: one QName, or a whitespace-separated list, that refers to a
 *       definition ({@code type}, {@code ref}, {@code base}, {@code itemType}, {@code memberTypes}, ...). The prefix
 *       is read in the scope of the element: a name of the XML Schema namespace that the XML Schema specification
 *       defines (a built-in datatype, {@link #XSD_TYPES}) is kept; any other local name is a name of the scope; a
 *       prefix that is not declared makes the value text;</li>
 *   <li>{@code XPATH unique}: a {@code uniqueName}, usually the element's QName, with a prefix the XPaths declare in
 *       the map's {@code SelectionNamespaces} and not in this part: a QName is rewritten as above without reading the
 *       prefix, any other string is a name of the scope;</li>
 *   <li>{@code XPATH derivation} and {@code XPATH nslist}: the words of a {@code block} or {@code final} list, and of
 *       a wildcard's {@code namespace} (the words XML Schema defines are kept, a namespace URI is scrambled as text);</li>
 *   <li>{@code XPATH typed}, {@code XPATH pattern}, {@code XPATH count}: a default, fixed value, enumeration or limit
 *       of a declared datatype, a regular expression, a length facet: kept valid ({@link XsdValues}); the declared
 *       datatype is the one {@link XmlMapVisitor} names with {@link #declared};</li>
 *   <li>{@code XPATH xsd-type}: {@code xmlDataType} ({@code x:ST_XmlDataType}, a built-in datatype name): kept when it
 *       is one of {@link #XSD_TYPES}, otherwise scrambled as text.</li>
 * </ul>
 * Kept words are recorded in {@link KeptTokens}.
 */
public final class XmlMapNames {
    /** The XML Schema namespace (XML Schema Part 1, 1.3.1). */
    static final String XSD_NS = "http://www.w3.org/2001/XMLSchema";
    /**
     * The built-in datatypes of XML Schema 1.0 Part 2, 3 (the primitive types 3.2, the derived types 3.3, and the
     * ur-types anySimpleType and anyType of Part 1, 3.4.7 and Part 2, 3.1): the only names of the XML Schema namespace
     * a QName of an XML map may refer to.
     */
    static final Set<String> XSD_TYPES = Set.of("anyType", "anySimpleType", "string", "boolean", "decimal", "float",
            "double", "duration", "dateTime", "time", "date", "gYearMonth", "gYear", "gMonthDay", "gDay", "gMonth",
            "hexBinary", "base64Binary", "anyURI", "QName", "NOTATION", "normalizedString", "token", "language",
            "NMTOKEN", "NMTOKENS", "Name", "NCName", "ID", "IDREF", "IDREFS", "ENTITY", "ENTITIES", "integer",
            "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte", "nonNegativeInteger",
            "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte", "positiveInteger");

    /** The words of a derivation list (XML Schema 1.0 Part 1, 3.3.2 {@code block}, {@code final}; the schema for schemas' derivationSet). */
    static final Set<String> DERIVATION = Set.of("#all", "extension", "restriction", "substitution", "list", "union");
    /** The words of a wildcard's namespace attribute besides namespace URIs (Part 1, 3.10.2). */
    static final Set<String> NAMESPACE_WORDS = Set.of("##any", "##other", "##local", "##targetNamespace");

    private static final String NC = "[\\p{L}_][\\p{L}\\p{N}._\\-\\p{M}]*";
    private static final Pattern NCNAME = Pattern.compile(NC);
    private static final Pattern QNAME = Pattern.compile("(?:(" + NC + "):)?(" + NC + ")");

    private final DataBinding binding;
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final XsdValues datatypes;
    /** The built-in datatype the value being rewritten is declared as, set by {@link XmlMapVisitor}; null: none. */
    private String type;
    /** -1, 0 or 1: the value is a lower limit, another value, an upper limit ({@link XsdValues#typed}). */
    private int bound;

    private XmlMapNames(ValueRewriter values, KeptTokens kept) {
        this.binding = new DataBinding(values, kept);
        this.engine = values.engine();
        this.kept = kept;
        this.datatypes = new XsdValues(engine, kept);
    }

    /** The package's XML map names (one per package). */
    static XmlMapNames of(ValueRewriter v, PackagePlan plan, KeptTokens kept) {
        return plan.shared(XmlMapNames.class, () -> new XmlMapNames(v, kept));
    }

    /** Sets the built-in datatype ({@code XSD_TYPES}) that the next {@code XPATH typed} values are declared as. */
    void declared(String builtin, int bound) {
        this.type = builtin;
        this.bound = bound;
    }

    /** Plugs the XML map forms of {@code XPATH} and {@code PREFIX_MAP} into {@code v} (once per package). */
    static void plug(ValueRewriter v, PackagePlan plan, KeptTokens kept) {
        XmlMapNames n = of(v, plan, kept);
        v.plug(Kind.XPATH, "typed", (rule, value, scope) -> n.datatypes.typed(value, n.type, n.bound));
        v.plug(Kind.XPATH, "pattern", (rule, value, scope) -> n.datatypes.pattern(value, n.type));
        v.plug(Kind.XPATH, "count", (rule, value, scope) -> n.datatypes.count(value));
        v.plug(Kind.XPATH, "", (rule, value, scope) -> n.binding.xpath(value));
        v.plug(Kind.PREFIX_MAP, "", (rule, value, scope) -> n.binding.prefixMappings(value));
        v.plug(Kind.XPATH, "ncname", (rule, value, scope) -> n.ncname(value));
        v.plug(Kind.XPATH, "qname", (rule, value, scope) -> n.qname(value, scope));
        v.plug(Kind.XPATH, "qnames", (rule, value, scope) -> n.qnames(value, scope));
        v.plug(Kind.XPATH, "unique", (rule, value, scope) -> n.unique(value));
        v.plug(Kind.XPATH, "xsd-type", (rule, value, scope) -> n.xsdType(value));
        v.plug(Kind.XPATH, "derivation", (rule, value, scope) -> n.words(value, DERIVATION));
        v.plug(Kind.XPATH, "nslist", (rule, value, scope) -> n.words(value, NAMESPACE_WORDS));
    }

    private String ncname(String value) {
        return NCNAME.matcher(value).matches() ? binding.name(value) : engine.text(value);
    }

    /** A whitespace-separated list: the words of {@code known} are kept, any other word is scrambled as text. */
    private String words(String value, Set<String> known) {
        StringBuilder out = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            int j = i;
            boolean space = isSpace(value.charAt(i));
            while (j < value.length() && isSpace(value.charAt(j)) == space) {
                j++;
            }
            String piece = value.substring(i, j);
            if (space) {
                out.append(piece);
            } else if (known.contains(piece) && !engine.denied(piece)) {
                kept.keep(piece, Kind.XPATH.name());
                out.append(piece);
            } else {
                out.append(engine.text(piece));
            }
            i = j;
        }
        return out.toString();
    }

    private String xsdType(String value) {
        if (XSD_TYPES.contains(value) && !engine.denied(value)) {
            kept.keep(value, Kind.XPATH.name());
            return value;
        }
        return engine.text(value);
    }

    private String unique(String value) {
        Matcher m = QNAME.matcher(value);
        if (!m.matches()) {
            return binding.name(value);
        }
        return (m.group(1) == null ? "" : binding.prefixName(m.group(1)) + ":") + binding.name(m.group(2));
    }

    private String qnames(String value, ValueRewriter.Scope scope) {
        StringBuilder out = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            int j = i;
            boolean space = isSpace(value.charAt(i));
            while (j < value.length() && isSpace(value.charAt(j)) == space) {
                j++;
            }
            String piece = value.substring(i, j);
            out.append(space ? piece : qname(piece, scope));
            i = j;
        }
        return out.toString();
    }

    private String qname(String value, ValueRewriter.Scope scope) {
        // a QName holds no white space; one value with leading or trailing white space keeps it
        int from = 0;
        int to = value.length();
        while (from < to && isSpace(value.charAt(from))) {
            from++;
        }
        while (to > from && isSpace(value.charAt(to - 1))) {
            to--;
        }
        Matcher m = QNAME.matcher(value.substring(from, to));
        if (!m.matches()) {
            return engine.text(value);
        }
        String prefix = m.group(1) == null ? "" : m.group(1);
        String local = m.group(2);
        String uri = scope == null || scope.prefixes() == null ? null : scope.prefixes().apply(prefix);
        if (uri == null) {
            return engine.text(value);   // an undeclared prefix: not a QName of this document
        }
        String name;
        if (uri.equals(XSD_NS) && XSD_TYPES.contains(local) && !engine.denied(local)) {
            kept.keep(local, Kind.XPATH.name());
            name = local;
        } else {
            name = binding.name(local);
        }
        return value.substring(0, from) + (prefix.isEmpty() ? "" : binding.prefixName(prefix) + ":") + name
                + value.substring(to);
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }
}

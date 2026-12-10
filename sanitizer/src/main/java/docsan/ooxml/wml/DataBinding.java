package docsan.ooxml.wml;

import docsan.leak.KeptTokens;
import docsan.rules.Kind;
import docsan.rules.Prefixes;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;
import docsan.xml.Namespaces;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The data binding of a content control ({@code w:dataBinding}, ECMA-376 Part 1, 17.5.2.6; Word 2013's
 * {@code w15:dataBinding}): the kinds {@code PREFIX_MAP} ({@code w:prefixMappings}) and {@code XPATH}
 * ({@code w:xpath}), built in work item M3-8.
 *
 * <p>The binding points into a custom XML part, and custom XML parts are removed (PLAN.md D1), so what is bound to no
 * longer exists: the binding only has to stay internally consistent and well formed.
 * <ul>
 *   <li><b>Prefix mappings</b> are namespace declarations as XML writes them ({@code xmlns:ns0='uri'}, separated by
 *       white space). A namespace URI the specifications define ({@link Namespaces#known}) is kept; any other is
 *       scrambled as text. A prefix is kept when {@link Prefixes#acceptable(String)} accepts it (a conventional prefix
 *       or a machine form such as {@code ns0}, the form Word writes); any other prefix is scrambled as a name in the
 *       scope {@code xml-prefix}, which the XPath uses too, so declaration and use still match. A value that is not
 *       such a list is scrambled whole as text.</li>
 *   <li><b>XPath</b> (XPath 1.0, 3.7 "Lexical Structure"): operators, brackets and the abbreviated syntax stay;
 *       axis names, node types, core function names and operator names are kept where the grammar puts them; a
 *       positional predicate ({@code [1]}) keeps its number; prefixes as above; every element and attribute name, a
 *       function or variable name the core library does not define, and every literal and other number are
 *       scrambled, names in the scope {@code xpath-name} (one name, one output, per document). A value the lexer
 *       cannot read is scrambled whole as text.</li>
 * </ul>
 * Kept words are recorded in {@link KeptTokens}. Every result has the input's length.
 */
public final class DataBinding {
    /** XPath 1.0, 2.2: the thirteen axes. */
    private static final Set<String> AXES = Set.of("ancestor", "ancestor-or-self", "attribute", "child",
            "descendant", "descendant-or-self", "following", "following-sibling", "namespace", "parent", "preceding",
            "preceding-sibling", "self");
    /** XPath 1.0, 3.7 NodeType, and the core function library (4.1 to 4.4). */
    private static final Set<String> FUNCTIONS = Set.of("comment", "text", "processing-instruction", "node", "last",
            "position", "count", "id", "local-name", "namespace-uri", "name", "string", "concat", "starts-with",
            "contains", "substring-before", "substring-after", "substring", "string-length", "normalize-space",
            "translate", "boolean", "not", "true", "false", "lang", "number", "sum", "floor", "ceiling", "round");
    /** XPath 1.0, 3.7 OperatorName. */
    private static final Set<String> OPERATOR_NAMES = Set.of("and", "or", "mod", "div");

    private static final Pattern MAPPING = Pattern.compile(
            "(\\s*xmlns)(?::([\\p{L}_][\\p{L}\\p{N}._\\-\\p{M}]*))?(\\s*=\\s*)(['\"])(.*?)\\4", Pattern.DOTALL);
    private static final Pattern POSITION = Pattern.compile("0|[1-9]\\d{0,8}");

    private final ValueRewriter values;
    private final ScrambleEngine engine;
    private final KeptTokens kept;

    public DataBinding(ValueRewriter values, KeptTokens kept) {
        this.values = values;
        this.engine = values.engine();
        this.kept = kept;
    }

    // ---- prefix mappings --------------------------------------------------------------------------------------------

    /** A {@code w:prefixMappings} value. */
    public String prefixMappings(String value) {
        Matcher m = MAPPING.matcher(value);
        StringBuilder out = new StringBuilder(value.length());
        int at = 0;
        while (at < value.length()) {
            if (!m.find(at) || m.start() != at) {
                if (!value.substring(at).isBlank()) {
                    return engine.text(value);
                }
                out.append(value, at, value.length());
                break;
            }
            out.append(m.group(1));
            if (m.group(2) != null) {
                out.append(':').append(prefix(m.group(2)));
            }
            String uri = m.group(5);
            out.append(m.group(3)).append(m.group(4))
                    .append(Namespaces.known(uri) && !engine.denied(uri) ? keepValue(uri, Kind.KEEP_NS)
                            : engine.text(uri))
                    .append(m.group(4));
            at = m.end();
        }
        kept.keep("xmlns", Kind.KEEP_NS.name());
        return out.length() == value.length() ? out.toString() : engine.text(value);
    }

    /** A namespace prefix of a binding: kept when acceptable, else a name of the scope {@code xml-prefix}. */
    private String prefix(String p) {
        if (Prefixes.acceptable(p) && !engine.denied(p)) {
            return keepValue(p, Kind.KEEP_NS);
        }
        String r = values.name("xml-prefix", p);
        return r.length() == p.length() ? r : engine.text(p);
    }

    // ---- XPath ------------------------------------------------------------------------------------------------------

    /** A {@code w:xpath} value. */
    public String xpath(String value) {
        String r = xpath0(value);
        return r != null && r.length() == value.length() ? r : engine.text(value);
    }

    private String xpath0(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        // whether the token before is an operand's end: then '*' multiplies and a name is an operator (3.7)
        boolean operand = false;
        boolean afterBracket = false;
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                out.append(c);
                i++;
                continue;
            }
            boolean bracket = false;
            if (c == '(' || c == '[' || c == ',' || c == '@' || c == '|' || c == '+' || c == '=') {
                out.append(c);
                operand = false;
                bracket = c == '[';
                i++;
            } else if (c == ')' || c == ']') {
                out.append(c);
                operand = true;
                i++;
            } else if (c == '/' || c == '-') {
                out.append(c);
                operand = false;
                i++;
            } else if (c == '!' || c == '<' || c == '>') {
                if (c == '!' && (i + 1 >= n || s.charAt(i + 1) != '=')) {
                    return null;
                }
                out.append(c);
                i++;
                if (i < n && s.charAt(i) == '=') {
                    out.append('=');
                    i++;
                }
                operand = false;
            } else if (c == ':' && i + 1 < n && s.charAt(i + 1) == ':') {
                out.append("::");
                operand = false;
                i += 2;
            } else if (c == '*') {
                out.append(c);
                operand = !operand;
                i++;
            } else if (c == '.' && !(i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                out.append(c);
                operand = true;
                i++;
            } else if (c == '"' || c == '\'') {
                int j = s.indexOf(c, i + 1);
                if (j < 0) {
                    return null;
                }
                out.append(c).append(engine.text(s.substring(i + 1, j))).append(c);
                operand = true;
                i = j + 1;
            } else if (Character.isDigit(c) || c == '.') {
                int j = i;
                while (j < n && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) {
                    j++;
                }
                String num = s.substring(i, j);
                int k = skipSpace(s, j);
                if (afterBracket && k < n && s.charAt(k) == ']' && POSITION.matcher(num).matches()
                        && !engine.denied(num)) {
                    out.append(keepValue(num, Kind.KEEP_REF));
                } else {
                    out.append(engine.text(num));
                }
                operand = true;
                i = j;
            } else if (c == '$') {
                int j = qname(s, i + 1);
                if (j < 0) {
                    return null;
                }
                out.append('$').append(qnameOut(s.substring(i + 1, j)));
                operand = true;
                i = j;
            } else if (ncStart(c)) {
                int j = ncName(s, i);
                String name = s.substring(i, j);
                int k = skipSpace(s, j);
                if (operand) {
                    if (!OPERATOR_NAMES.contains(name)) {
                        return null;
                    }
                    out.append(keepValue(name, Kind.XPATH));
                    operand = false;
                    i = j;
                } else if (s.startsWith("::", k)) {
                    out.append(AXES.contains(name) ? keepValue(name, Kind.XPATH) : values.name("xpath-name", name));
                    i = j;
                } else if (j < n && s.charAt(j) == ':' && j + 1 < n && s.charAt(j + 1) != ':') {
                    // a qualified name, or prefix:*
                    out.append(prefix(name)).append(':');
                    if (s.charAt(j + 1) == '*') {
                        out.append('*');
                        i = j + 2;
                    } else if (ncStart(s.charAt(j + 1))) {
                        int e = ncName(s, j + 1);
                        out.append(local(s.substring(j + 1, e)));
                        i = e;
                    } else {
                        return null;
                    }
                    operand = !(skipSpace(s, i) < n && s.charAt(skipSpace(s, i)) == '(');
                } else if (k < n && s.charAt(k) == '(') {
                    out.append(FUNCTIONS.contains(name) ? keepValue(name, Kind.XPATH) : local(name));
                    operand = false;
                    i = j;
                } else {
                    out.append(local(name));
                    operand = true;
                    i = j;
                }
            } else {
                return null;
            }
            afterBracket = bracket;
        }
        return out.toString();
    }

    private String local(String name) {
        String r = values.name("xpath-name", name);
        return r.length() == name.length() ? r : engine.text(name);
    }

    /**
     * Added in H-3b (Excel XML maps use the binding's name scope): an element, attribute or type name of an XML map,
     * as the same name is written in an XPath of the document: a name of the scope {@code xpath-name}.
     */
    public String name(String name) {
        return local(name);
    }

    /**
     * Added in H-3b: a namespace prefix as an XPath or a prefix mapping writes it: kept when conventional or a
     * machine form, else a name of the scope {@code xml-prefix}.
     */
    public String prefixName(String prefix) {
        return prefix(prefix);
    }

    private String qnameOut(String q) {
        int colon = q.indexOf(':');
        return colon < 0 ? local(q) : prefix(q.substring(0, colon)) + ":" + local(q.substring(colon + 1));
    }

    /** The end of a QName starting at {@code i}, or -1. */
    private static int qname(String s, int i) {
        if (i >= s.length() || !ncStart(s.charAt(i))) {
            return -1;
        }
        int j = ncName(s, i);
        if (j + 1 < s.length() && s.charAt(j) == ':' && ncStart(s.charAt(j + 1))) {
            j = ncName(s, j + 1);
        }
        return j;
    }

    private static boolean ncStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static int ncName(String s, int i) {
        int j = i + 1;
        while (j < s.length()) {
            char c = s.charAt(j);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_'
                    || Character.getType(c) == Character.NON_SPACING_MARK
                    || Character.getType(c) == Character.COMBINING_SPACING_MARK) {
                j++;
            } else {
                break;
            }
        }
        return j;
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length() && " \t\n\r".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        return i;
    }

    private String keepValue(String v, Kind kind) {
        kept.keep(v, kind.name());
        return v;
    }
}

package docsan.ooxml.sml;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.xml.ElementPath;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which datatype a value of an embedded XML Schema is declared as (work item H-3b, review round 3): the default or
 * fixed value of an element or attribute, and the enumeration and limit facets of a restriction, are values of the
 * type they restrict, and they must be rewritten by that type's rule ({@link XsdValues#typed}) alike, or a default
 * that equals an enumeration value is written differently from it and the schema no longer loads. That type is a
 * built-in datatype of XML Schema, or a simple type declared in the same schema that is a chain of restrictions down
 * to one, or an anonymous simple type of the declaration or the restriction.
 *
 * <p>The schema is read once before the part is rewritten, because a type may be declared after its use. The elements
 * are numbered in document order, as {@link XmlMapVisitor} meets them. A type that cannot be resolved (declared in
 * another namespace, a list, a union, a cycle or a chain deeper than {@link #DEPTH}, a name that is not a simple type
 * of this schema) has no entry: its values are text.
 */
final class XmlMapTypes {
    /** The built-in datatype the values are declared as, and whether the type or one it restricts has a pattern. */
    record Declared(String builtin, boolean patterned) {
    }

    /** The longest chain of restrictions followed. */
    static final int DEPTH = 16;
    private static final String XSD = XmlMapNames.XSD_NS;
    private static final XmlMapTypes NONE = new XmlMapTypes(Map.of());

    private final Map<Integer, Declared> declared;

    private XmlMapTypes(Map<Integer, Declared> declared) {
        this.declared = declared;
    }

    /** What is known about nothing: every value is text. */
    static XmlMapTypes none() {
        return NONE;
    }

    /** The declared datatype of the element numbered {@code ordinal} (counted from 0, in document order); or null. */
    Declared at(int ordinal) {
        return declared.get(ordinal);
    }

    private static final class Node {
        final int ordinal;
        final String local;   // null: not an element of the XML Schema namespace
        final Node parent;
        final List<Node> kids = new ArrayList<>();
        final Map<String, String> attrs = new HashMap<>();
        /** The expanded name of the {@code type} or {@code base} attribute: {namespace, local}; null when absent. */
        String[] ref;
        /** The nearest enclosing {@code xs:schema}. */
        Node schema;

        Node(int ordinal, String local, Node parent) {
            this.ordinal = ordinal;
            this.local = local;
            this.parent = parent;
        }
    }

    /** Reads the XML maps part {@code bytes}; a part that cannot be read has no types (the rewrite refuses it). */
    static XmlMapTypes scan(byte[] bytes, Budget budget) {
        try {
            return scan0(bytes, budget);
        } catch (SanitizeException | RuntimeException | StackOverflowError e) {
            return NONE;
        }
    }

    private static XmlMapTypes scan0(byte[] bytes, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(bytes), budget);
        ElementPath path = c.path();
        List<Node> all = new ArrayList<>();
        List<Node> stack = new ArrayList<>();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s)) {
                continue;
            }
            int depth = path.depth();
            while (stack.size() >= depth) {
                stack.remove(stack.size() - 1);
            }
            Node parent = stack.isEmpty() ? null : stack.get(stack.size() - 1);
            QName n = s.name();
            Node node = new Node(all.size(), n.getNamespaceURI().equals(XSD) ? n.getLocalPart() : null, parent);
            if (parent != null) {
                parent.kids.add(node);
                node.schema = "schema".equals(node.local) ? node : parent.schema;
            } else {
                node.schema = "schema".equals(node.local) ? node : null;
            }
            if (node.local != null) {
                for (XmlToken.Attr a : s.attributes()) {
                    if (a.declaration() || !a.name().getNamespaceURI().isEmpty()) {
                        continue;
                    }
                    String name = a.name().getLocalPart();
                    node.attrs.put(name, a.value());
                    if (name.equals("type") || name.equals("base")) {
                        node.ref = expand(a.value(), path);
                    }
                }
            }
            all.add(node);
            stack.add(node);
        }
        Map<Node, Map<String, Node>> named = new HashMap<>();
        for (Node n : all) {
            if ("simpleType".equals(n.local) && n.attrs.containsKey("name") && n.parent != null
                    && ("schema".equals(n.parent.local) || "redefine".equals(n.parent.local)
                    && n.parent.parent != null && "schema".equals(n.parent.parent.local))) {
                Node schema = n.parent.local.equals("schema") ? n.parent : n.parent.parent;
                named.computeIfAbsent(schema, k -> new HashMap<>()).putIfAbsent(n.attrs.get("name"), n);
            }
        }
        Map<Integer, Declared> out = new HashMap<>();
        for (Node n : all) {
            Declared d = null;
            if (n.local == null) {
                continue;
            }
            switch (n.local) {
                case "element", "attribute" -> {
                    if (n.attrs.containsKey("default") || n.attrs.containsKey("fixed")) {
                        d = n.ref != null ? resolve(n.ref, n.schema, named, 0) : inline(n, named);
                    }
                }
                case "enumeration", "minInclusive", "maxInclusive", "minExclusive", "maxExclusive", "pattern" -> {
                    if (n.parent != null && "restriction".equals(n.parent.local)) {
                        d = restriction(n.parent, named, 0);
                    }
                }
                default -> {
                }
            }
            if (d != null) {
                out.put(n.ordinal, d);
            }
        }
        return new XmlMapTypes(out);
    }

    /** The QName {@code value} as {namespace, local} in the scope of the element being read; null: not a QName. */
    private static String[] expand(String value, ElementPath path) {
        String v = value.strip();
        int colon = v.indexOf(':');
        String prefix = colon < 0 ? "" : v.substring(0, colon);
        String local = colon < 0 ? v : v.substring(colon + 1);
        String uri = path.namespaces().uri(prefix);
        return uri == null || local.isEmpty() ? null : new String[] {uri, local};
    }

    /** The type of an element or attribute that has no {@code type}: its anonymous simple type, if it has one. */
    private static Declared inline(Node declaration, Map<Node, Map<String, Node>> named) {
        for (Node k : declaration.kids) {
            if ("simpleType".equals(k.local)) {
                return simple(k, named, 0);
            }
        }
        return null;
    }

    private static Declared resolve(String[] ref, Node schema, Map<Node, Map<String, Node>> named, int depth) {
        if (ref == null || depth > DEPTH) {
            return null;
        }
        if (ref[0].equals(XSD)) {
            return XmlMapNames.XSD_TYPES.contains(ref[1]) ? new Declared(ref[1], false) : null;
        }
        if (schema == null) {
            return null;
        }
        String target = schema.attrs.getOrDefault("targetNamespace", "");
        Node type = ref[0].equals(target) ? named.getOrDefault(schema, Map.of()).get(ref[1]) : null;
        return type == null ? null : simple(type, named, depth + 1);
    }

    /** A simple type that is a restriction; a list and a union have no one datatype. */
    private static Declared simple(Node simpleType, Map<Node, Map<String, Node>> named, int depth) {
        if (depth > DEPTH) {
            return null;
        }
        for (Node k : simpleType.kids) {
            if ("restriction".equals(k.local)) {
                return restriction(k, named, depth + 1);
            }
        }
        return null;
    }

    private static Declared restriction(Node restriction, Map<Node, Map<String, Node>> named, int depth) {
        if (depth > DEPTH) {
            return null;
        }
        Declared base = restriction.ref != null ? resolve(restriction.ref, restriction.schema, named, depth + 1)
                : inline(restriction, named, depth + 1);
        if (base == null) {
            return null;
        }
        boolean pattern = base.patterned();
        for (Node k : restriction.kids) {
            // the pattern of such a type is replaced by one every value matches (XsdValues.pattern)
            pattern |= "pattern".equals(k.local) && !XsdValues.isTyped(base.builtin());
        }
        return new Declared(base.builtin(), pattern);
    }

    private static Declared inline(Node restriction, Map<Node, Map<String, Node>> named, int depth) {
        for (Node k : restriction.kids) {
            if ("simpleType".equals(k.local)) {
                return simple(k, named, depth);
            }
        }
        return null;
    }
}

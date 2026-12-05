package docsan.rules;

import javax.xml.namespace.QName;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the tool knows about the markup of a format (PLAN.md 2.2, frozen with the rule-file format before M3-5): which
 * elements exist, and the {@link Kind} of each attribute and text node. Built by {@link RuleLoader}; immutable.
 *
 * <p>Names are expanded names (namespace URI and local part), never prefixes. An element may be declared on its own
 * ({@code w:t}) or under a parent ({@code w:sdtPr/w:alias}); a lookup with a parent tries the parent-qualified
 * declaration first, then the plain one. An attribute rule may be global ({@code *}): it holds on every element.
 *
 * <p>The frozen methods ({@link #attr(QName, QName)}, {@link #text(QName)}, {@link #knows(QName)}) answer with
 * {@code TEXT} where no rule exists, as PLAN.md 2.2 has it. The rule driver ({@link RuleVisitor}) needs to tell "no
 * rule" from "a TEXT rule" for D6, so it uses the {@code Rule}-returning lookups, which answer null.
 */
public final class RuleSet {
    /** An element's rules. */
    static final class Element {
        Rule text;
        final Map<QName, Rule> attrs = new HashMap<>();
    }

    /** Parent and element, for parent-qualified declarations. */
    record Pair(QName parent, QName element) {
    }

    private final Map<QName, Element> elements;
    private final Map<Pair, Element> qualified;
    private final Map<QName, Rule> global;
    private final Map<String, Rule> instructions;
    private final Set<QName> anywhere;
    private final Set<QName> attributeNames;
    private final List<String> files;

    RuleSet(Map<QName, Element> elements, Map<Pair, Element> qualified, Map<QName, Rule> global,
            Map<String, Rule> instructions, List<String> files) {
        this.elements = Map.copyOf(elements);
        this.qualified = Map.copyOf(qualified);
        this.global = Map.copyOf(global);
        this.instructions = Map.copyOf(instructions);
        Set<QName> all = new HashSet<>(elements.keySet());
        for (Pair p : qualified.keySet()) {
            all.add(p.element());
        }
        this.anywhere = Collections.unmodifiableSet(all);
        Set<QName> attrs = new HashSet<>();
        for (Map<QName, Rule> m : attrMaps()) {
            attrs.addAll(m.keySet());
        }
        this.attributeNames = Collections.unmodifiableSet(attrs);
        this.files = List.copyOf(files);
    }

    // ---- frozen (PLAN.md 2.2) ---------------------------------------------------------------------------------------

    /** The kind of attribute {@code attr} of {@code element} (plain or global rule); {@code TEXT} when none. */
    public Kind attr(QName element, QName attr) {
        Rule r = attrRule(null, element, attr);
        return r == null ? Kind.TEXT : r.kind();
    }

    /** The kind of the text of {@code element} (plain declaration); {@code TEXT} when none. */
    public Kind text(QName element) {
        Rule r = textRule(null, element);
        return r == null ? Kind.TEXT : r.kind();
    }

    /** Whether {@code element} is declared anywhere, on its own or under some parent. */
    public boolean knows(QName element) {
        return anywhere.contains(element);
    }

    // ---- what the driver uses ---------------------------------------------------------------------------------------

    /**
     * Whether {@code name} is a name of the rule set's vocabulary: an element declared anywhere, or an attribute some
     * rule names (review M3-3-a: only such a name may stand in the output, since names are never rewritten).
     */
    public boolean knowsName(QName name) {
        return anywhere.contains(name) || attributeNames.contains(name);
    }

    /** Whether {@code element} is declared under {@code parent} (null: at the root or unknown) or on its own. */
    public boolean knows(QName parent, QName element) {
        return elements.containsKey(element) || parent != null && qualified.containsKey(new Pair(parent, element));
    }

    /**
     * The rule of attribute {@code attr} of {@code element} under {@code parent}: the parent-qualified declaration's,
     * else the plain declaration's, else a global rule; null when there is none.
     */
    public Rule attrRule(QName parent, QName element, QName attr) {
        if (parent != null) {
            Element q = qualified.get(new Pair(parent, element));
            if (q != null) {
                Rule r = q.attrs.get(attr);
                if (r != null) {
                    return r;
                }
            }
        }
        Element e = elements.get(element);
        if (e != null) {
            Rule r = e.attrs.get(attr);
            if (r != null) {
                return r;
            }
        }
        return global.get(attr);
    }

    /** The rule of the text of {@code element} under {@code parent}; null when there is none. */
    public Rule textRule(QName parent, QName element) {
        if (parent != null) {
            Element q = qualified.get(new Pair(parent, element));
            if (q != null && q.text != null) {
                return q.text;
            }
        }
        Element e = elements.get(element);
        return e == null ? null : e.text;
    }

    /** The rule of the data of processing instructions with {@code target}; null when there is none. */
    public Rule instruction(String target) {
        return instructions.get(target);
    }

    /** The rule files this set was loaded from, in order (for tests). */
    public List<String> files() {
        return files;
    }

    /** Every namespace URI an element or attribute rule names (for tests: each must be a known namespace). */
    public Set<String> namespaces() {
        Set<String> out = new HashSet<>();
        for (QName q : anywhere) {
            out.add(q.getNamespaceURI());
        }
        for (Pair p : qualified.keySet()) {
            out.add(p.parent().getNamespaceURI());
        }
        for (Map<QName, Rule> m : attrMaps()) {
            for (QName q : m.keySet()) {
                out.add(q.getNamespaceURI());
            }
        }
        out.remove("");
        return out;
    }

    private List<Map<QName, Rule>> attrMaps() {
        List<Map<QName, Rule>> out = new java.util.ArrayList<>();
        out.add(global);
        for (Element e : elements.values()) {
            out.add(e.attrs);
        }
        for (Element e : qualified.values()) {
            out.add(e.attrs);
        }
        return out;
    }

    /** Every rule in the set (for tests). */
    public List<Rule> rules() {
        List<Rule> out = new java.util.ArrayList<>(instructions.values());
        for (Map<QName, Rule> m : attrMaps()) {
            out.addAll(m.values());
        }
        for (Element e : elements.values()) {
            if (e.text != null) {
                out.add(e.text);
            }
        }
        for (Element e : qualified.values()) {
            if (e.text != null) {
                out.add(e.text);
            }
        }
        return out;
    }
}

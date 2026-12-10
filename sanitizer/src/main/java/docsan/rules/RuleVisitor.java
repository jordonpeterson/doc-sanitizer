package docsan.rules;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.opc.PackagePlan;
import docsan.opc.PartName;
import docsan.report.WarningCode;
import docsan.xml.ElementPath;
import docsan.xml.Namespaces;
import docsan.xml.XmlEdit;
import docsan.xml.XmlRewriter;
import docsan.xml.XmlToken;
import docsan.xml.XmlVisitor;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Applies a {@link RuleSet} to one XML part (PLAN.md 2.2, 2.7, D6): the generic driver part handlers use, directly or
 * by overriding its lookups.
 *
 * <ul>
 *   <li><b>Attributes</b> are rewritten by their rule; a namespace declaration's value is {@code KEEP_NS uri} (a URI
 *       the specifications define is kept, any other is scrambled as text).</li>
 *   <li><b>Text nodes</b> are rewritten by the rule of their element. Whitespace between elements needs none.</li>
 *   <li><b>Comments</b> are content (C8): scrambled as text, wherever they stand.</li>
 *   <li><b>Processing instructions</b> are rewritten by the rule of their target.</li>
 *   <li><b>Markup compatibility</b> (ECMA-376 Part 3) is in {@code mc.rules}: both branches of
 *       {@code mc:AlternateContent} are walked like any markup; the prefix lists of {@code Ignorable},
 *       {@code MustUnderstand} and {@code Requires} keep declared prefixes, and the name lists of
 *       {@code ProcessContent}, {@code PreserveElements} and {@code PreserveAttributes} keep {@code p:*} and names the
 *       rule set knows; other entries are handled as markup with no rule (below).</li>
 * </ul>
 *
 * <p><b>Markup with no rule (D6, review M3-3-a).</b> Element and attribute names, namespace prefixes and instruction
 * targets are never rewritten (F4), and they are tokens of the output. So:
 * <ul>
 *   <li>a name the rule set does not know ({@link RuleSet#knowsName}; also any name in a namespace the specifications
 *       do not define, {@link Namespaces#known}; an unprefixed attribute belongs to its element's namespace), an
 *       instruction target with no rule, or a prefix that is neither conventional nor a machine form
 *       ({@link Prefixes}) could carry content and cannot be changed: exit 6 ({@link LogCode#MARKUP_FOREIGN_NAME}) in
 *       every strictness;</li>
 *   <li>a known name where no rule expects it (an element under another parent, an attribute on another element),
 *       a non-whitespace text node where no rule expects text, or a markup-compatibility list entry with an
 *       undeclared prefix or an unknown name, is a warning-class event: under {@code strict} exit 6
 *       ({@link LogCode#MARKUP_NO_RULE}); under {@code standard} the value is scrambled as {@code TEXT} (a list entry
 *       is removed), and a warning is reported once per code and top-level part.</li>
 * </ul>
 *
 * <p><b>Kept tokens.</b> Every name the output keeps (elements, attributes, declarations, instruction targets), the
 * words of the XML declaration, the predefined entity names the rewriter may write, and {@code CDATA}, are recorded
 * in {@link KeptTokens}; values are recorded by {@link ValueRewriter}. So the self-check sees exactly what was kept on
 * purpose.
 */
public class RuleVisitor implements XmlVisitor {
    /**
     * How markup with no rule is treated, and where warnings go.
     *
     * @param strictness the run's {@code --strictness}
     * @param partIndex  the part's index in its package, for log numbers
     * @param warnings   receives each warning-class event under {@code standard}
     */
    public record Policy(Options.Strictness strictness, int partIndex, Consumer<WarningCode> warnings) {
    }

    /** What a log number says the unknown thing is. */
    static final int ELEMENT = 1;
    static final int ATTRIBUTE = 2;
    static final int TEXT = 3;
    static final int INSTRUCTION = 4;
    static final int PREFIX = 5;
    static final int LIST_ENTRY = 6;
    /** A namespace declaration that mixes strict and transitional markup in one part (H-3c). */
    static final int NAMESPACE = 7;

    /**
     * Markup words every rewritten part may hold outside the values: the XML declaration's words (XML 1.0, 2.8; the
     * scanner accepts only UTF-8 and UTF-16 labels), {@code CDATA} (2.7), and the predefined entities the rewriter
     * writes when it escapes (4.6).
     */
    public static final String MARKUP_WORDS = "xml version encoding standalone yes no UTF-8 UTF-16 CDATA amp lt gt quot apos";

    private final RuleSet rules;
    private final ValueRewriter values;
    private final KeptTokens kept;
    private final Policy policy;
    private final UnaryOperator<String> relationships;
    private final Set<String> namesKept = new HashSet<>();

    /**
     * @param relationships this part's relationship id to its output id ({@code PackagePlan.relationshipId}); null
     *                      when the part has none
     */
    public RuleVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                       UnaryOperator<String> relationships) {
        this.rules = rules;
        this.values = values;
        this.kept = kept;
        this.policy = policy;
        this.relationships = relationships;
        kept.keep(MARKUP_WORDS);
    }

    /** The policy of the part {@code ctx} is for: the run's strictness, warnings to the run's archive plan. */
    public static Policy policy(HandlerContext ctx) {
        int index = ctx.path().isRoot() ? 0 : ctx.path().last();
        return new Policy(ctx.options().strictness(), index, w -> ctx.archives().warn(w, ctx.path()));
    }

    /**
     * Rewrites part {@code part} of the package {@code plan} describes by {@code rules}: what a rule-driven
     * {@code PartHandler.transform} does.
     */
    public static Blob rewritePart(Blob in, HandlerContext ctx, PackagePlan plan, PartName part, RuleSet rules)
            throws SanitizeException, IOException {
        RuleVisitor v = new RuleVisitor(rules, ValueRewriter.of(ctx, plan), ctx.kept(), policy(ctx),
                id -> plan.relationshipId(part, id));
        byte[] bytes = in.bytes();
        v.shapeIdBlocks(bytes, ctx.budget());
        return Blob.of(XmlRewriter.rewrite(bytes, v, ctx.budget()).bytes());
    }

    // ---- lookups handlers may refine --------------------------------------------------------------------------------

    /** Whether the element of {@code e} is known where it stands. */
    protected boolean knows(XmlToken.Start e, ElementPath path) {
        return rules.knows(path.parent(), e.name());
    }

    /** The rule of attribute {@code a} of {@code e}; null when there is none. */
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        return rules.attrRule(path.parent(), e.name(), a.name());
    }

    /** The rule of a text node of the element {@code path} ends with; null when there is none. */
    protected Rule textRule(ElementPath path) {
        return rules.textRule(path.parent(), path.last());
    }

    /**
     * The value {@code value} of an attribute or text node becomes under {@code r} (added in M4-1, review M4-1-a
     * finding 2): the package's {@link ValueRewriter}. A format whose strings carry an escape syntax of their own
     * (SpreadsheetML's {@code _xHHHH_}) decodes it here and writes it back.
     */
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        return values.rewrite(r, value, scope);
    }

    // ---- the visitor ------------------------------------------------------------------------------------------------

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        QName el = e.name();
        for (XmlToken.Attr a : e.attributes()) {
            // declarations first: a prefix is refused whatever the names it is used in (review M3-3-a2)
            if (a.declaration() && !Prefixes.acceptable(a.rawName().equals("xmlns") ? "" : a.name().getLocalPart(),
                    a.value())) {
                throw foreign(PREFIX);
            }
            if (a.declaration() && path.namespaces().crosses(a.value())) {
                throw foreign(NAMESPACE);   // H-3c: strict and transitional namespaces are not mixed in one part
            }
        }
        if (!knows(e, path)) {
            if (!Namespaces.known(el.getNamespaceURI()) || !rules.knowsName(el)) {
                throw foreign(ELEMENT);
            }
            unknown(WarningCode.UNKNOWN_POSITION, ELEMENT);
        }
        keepName(e.rawName());
        ValueRewriter.Scope scope = scope(path);
        // H-2: a protection element's verifiers are regenerated together (Protection): they depend on each other
        java.util.Map<Integer, String> verifiers = Protection.protects(el)
                ? Protection.plan(e, values.engine(), kept, values.budget(), this::protectionUnknown)
                : java.util.Map.of();
        for (int i = 0; i < e.attributes().size(); i++) {
            XmlToken.Attr a = e.attributes().get(i);
            Rule r;
            String value = a.value();
            String fixed = verifiers.get(i);
            if (fixed != null) {
                if (attrRule(e, path, a) == null) {
                    throw foreign(ATTRIBUTE);   // only attributes the rules know are regenerated
                }
                keepName(a.rawName());
                if (!fixed.equals(a.value())) {
                    edit.replaceAttr(i, fixed);
                }
                continue;
            }
            if (a.declaration()) {
                r = Rule.NAMESPACE_URI;
            } else {
                r = attrRule(e, path, a);
                if (r == null) {
                    String uri = a.name().getNamespaceURI().isEmpty() ? el.getNamespaceURI()
                            : a.name().getNamespaceURI();
                    if (!Namespaces.known(uri) || !rules.knowsName(a.name())) {
                        throw foreign(ATTRIBUTE);
                    }
                    unknown(WarningCode.UNKNOWN_POSITION, ATTRIBUTE);
                    r = Rule.TEXT;
                } else if (r.kind() == Kind.KEEP_NS && r.ns() != Rule.Ns.URI) {
                    value = list(r, value, path);
                }
            }
            keepName(a.rawName());
            String v = rewrite(r, value, scope);
            if (!v.equals(a.value())) {
                edit.replaceAttr(i, v);
            }
        }
    }

    /**
     * A markup-compatibility list ({@code KEEP_NS prefixes} or {@code qnames}): a prefix that is not acceptable is
     * refused in every strictness ({@link Prefixes}); an entry whose prefix is not declared, or whose name the rules do
     * not know (review M3-3-a finding 1), is markup with no rule: under {@code strict} exit 6, under {@code standard}
     * the entry is removed (removing an entry of these lists only makes a consumer process less) with a warning.
     * Returns the list to write: the value itself when every entry stays.
     */
    private String list(Rule r, String value, ElementPath path) throws SanitizeException {
        if (whitespace(value)) {
            return value;
        }
        String[] entries = value.strip().split("[ \t\n\r]+");
        StringBuilder kept = new StringBuilder();
        boolean dropped = false;
        for (String entry : entries) {
            int colon = entry.indexOf(':');
            String prefix = r.ns() == Rule.Ns.PREFIXES || colon < 0 ? entry : entry.substring(0, colon);
            if (!Prefixes.acceptable(prefix)) {
                throw foreign(PREFIX);
            }
            boolean ok;
            String uri = path.namespaces().uri(prefix);
            if (r.ns() == Rule.Ns.PREFIXES) {
                ok = colon < 0 && !prefix.isEmpty() && uri != null;
            } else {
                String local = colon < 0 ? "" : entry.substring(colon + 1);
                ok = colon > 0 && uri != null && Namespaces.known(uri)
                        && (local.equals("*") || rules.knowsName(new QName(uri, local)));
            }
            if (ok) {
                if (kept.length() > 0) {
                    kept.append(' ');
                }
                kept.append(entry);
            } else {
                unknown(WarningCode.UNKNOWN_NAME, LIST_ENTRY);
                dropped = true;
            }
        }
        return dropped ? kept.toString() : value;
    }

    private ValueRewriter.Scope scope(ElementPath path) {
        return new ValueRewriter.Scope(path.namespaces()::uri, relationships, rules::knowsName, shapeIds);
    }

    /** Which Office VML shape ids this part keeps beyond their form; null: the part has no {@code o:idmap}. */
    private java.util.function.Predicate<String> shapeIds;

    /**
     * Added in M4-4 (review M4-4-c): reads the {@code o:idmap} blocks of the part {@code part} before it is rewritten
     * ({@link VmlShapeIds#idmap}), so a shape id of Office's form is kept only when its block is listed there.
     */
    public RuleVisitor shapeIdBlocks(byte[] part, docsan.core.Budget budget) throws SanitizeException {
        Set<Long> blocks = VmlShapeIds.idmap(part, budget);
        shapeIds = blocks == null ? null : id -> VmlShapeIds.inBlocks(id, blocks);
        return this;
    }

    @Override
    public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException {
        Rule r = textRule(path);
        if (r == null) {
            if (whitespace(t.value())) {
                return;
            }
            unknown(WarningCode.UNKNOWN_TEXT, TEXT);
            r = Rule.TEXT;
        }
        String v = rewrite(r, t.value(), scope(path));
        if (!v.equals(t.value())) {
            edit.replaceText(v);
        }
    }

    @Override
    public void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) throws SanitizeException {
        String v = values.rewrite(Rule.TEXT, c.value(), null);
        if (!v.equals(c.value())) {
            edit.replaceText(v);
        }
    }

    @Override
    public void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) throws SanitizeException {
        Rule r = rules.instruction(p.target());
        if (r == null) {
            throw foreign(INSTRUCTION);
        }
        keepName(p.target());
        String v = values.rewrite(r, p.value(), scope(path));
        if (!v.equals(p.value())) {
            edit.replaceText(v);
        }
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private void keepName(String raw) throws SanitizeException {
        if (namesKept.add(raw)) {
            int colon = raw.indexOf(':');
            if (colon > 0 && !Prefixes.acceptable(raw.substring(0, colon))) {
                throw foreign(PREFIX);
            }
            kept.keep(raw);
        }
    }

    private boolean protectionLogged;

    /**
     * H-2 (review H-2 finding 3): a verifier regenerated as random bytes is warning-class (D6): under {@code strict}
     * exit 6 ({@link LogCode#PROTECTION_HASH_UNKNOWN}), under {@code standard} the warning
     * {@link WarningCode#UNKNOWN_HASH_TYPE}, once per part.
     */
    private void protectionUnknown() throws SanitizeException {
        if (policy.strictness() == Options.Strictness.STRICT) {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.PROTECTION_HASH_UNKNOWN,
                    policy.partIndex());
        }
        if (!protectionLogged) {
            protectionLogged = true;
            policy.warnings().accept(WarningCode.UNKNOWN_HASH_TYPE);
        }
    }

    private void unknown(WarningCode code, int what) throws SanitizeException {
        if (policy.strictness() == Options.Strictness.STRICT) {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_NO_RULE, policy.partIndex(), what);
        }
        policy.warnings().accept(code);
    }

    /**
     * Added in M5-3 (review M5-3-b note 1): the refusal of an element a handler admits only in one place (exit 6,
     * {@code MARKUP_FOREIGN_NAME}), for a handler that checks the whole path where the rules' one-level parent cannot.
     */
    protected final SanitizeException misplaced() {
        return foreign(ELEMENT);
    }

    private SanitizeException foreign(int what) {
        return new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_FOREIGN_NAME, policy.partIndex(), what);
    }

    /** XML whitespace only (XML 1.0, 2.3 {@code S}). */
    static boolean whitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                return false;
            }
        }
        return true;
    }
}

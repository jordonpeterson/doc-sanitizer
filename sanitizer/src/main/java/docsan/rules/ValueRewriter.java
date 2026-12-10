package docsan.rules;

import docsan.container.HandlerContext;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.opc.PackagePlan;
import docsan.scramble.Idents;
import docsan.scramble.ScrambleEngine;
import docsan.text.Uni;
import docsan.url.PpAction;
import docsan.url.UrlRewriter;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Rewrites one value by its rule (PLAN.md 2.2, 2.7, 3i): the generic kinds, built in M3-3.
 *
 * <ul>
 *   <li>{@code TEXT}: scrambled unit by unit by the run's engine.</li>
 *   <li>{@code NAME}: scrambled as text (so a name maps as it does in running text, F7), and unique within its
 *       scope in this document: when two different names (compared after NFC and case folding) would come out
 *       equal, the later is re-drawn in its shape. One instance per document ({@link #of}), so names of a scope are
 *       unique per document and the same name maps the same in every part of it.</li>
 *   <li>{@code NUMBER_DATA}: an XML Schema decimal or double lexical form is scrambled as a number (sign, digit
 *       counts, separators, exponent kept; {@code --numbers}); anything else is scrambled as text.</li>
 *   <li>{@code DATE}: shifted by the run's offset in its form ({@code --dates}); what does not parse is scrambled.</li>
 *   <li>{@code IDENT}: a value the rule lists (review M4-5-a: extension URIs) is kept; a value of the rule's shape
 *       is regenerated in it (C9; {@code hex31} and {@code int32}, added
 *       in M3-6, keep the result within 1..0x7FFFFFFF and the signed 32-bit range); a value that is not of the shape
 *       (an "rsid" with letters beyond F) is scrambled as text, so nothing outside the shape is copied.
 *       {@code IDENT SHAPE list} (added in M5-2): each whitespace-separated item so, the whitespace kept.
 *       {@code IDENT uint32} (added in M5-2): a leading {@code +} is dropped first, so {@code +N} maps as N.
 *       {@code IDENT uint32 MIN..MAX} (added in review H-1a): the number (leading {@code +} and zeros dropped) is kept
 *       within the range and regenerated as {@code uint32} otherwise.
 *       {@code IDENT model} (added in M5-3): a GUID as {@code guid}, a signed 32-bit integer as {@code int32}.
 *       {@code IDENT sddl} (added in H-2): a security descriptor rewritten token by token
 *       ({@link docsan.scramble.Sddl}), scrambled as text outside its grammar.</li>
 *   <li>{@code URL}: an absolute reference (scheme, UNC, drive path, protocol-relative) goes to the placeholder
 *       host; a relative one stays relative with every name scrambled ({@link UrlRewriter}). {@code URL ppaction}
 *       (added in M5-2): a PresentationML hyperlink action ({@link PpAction}).</li>
 *   <li>{@code KEEP_*}: kept as it is, and its tokens recorded in {@link KeptTokens} with the kind, when the value
 *       has the shape of the kind ({@link Keep}) and holds no deny-list entry; otherwise scrambled as text, never
 *       kept. {@code KEEP_REF rel} is mapped through the package plan's relationship ids instead of kept. Added in
 *       M5-3: {@code KEEP_INT MIN..MAX list} keeps a whitespace-separated list of integers each within the range;
 *       {@code KEEP_MEASURE VOCAB} also keeps a value that is exactly one of the vocabulary's words.</li>
 * </ul>
 * A kind that is not built ends the run with exit 70 ({@link LogCode#RULE_KIND_NOT_BUILT}) unless the item that
 * builds it has {@link #plug plugged} its rewriter in. An empty value stays empty.
 *
 * <p>When the result equals the value for {@code NUMBER_DATA} or {@code DATE} ({@code --numbers keep},
 * {@code --dates keep}, or nothing to change), the value is recorded as kept: the user asked for it.
 */
public final class ValueRewriter {
    /**
     * What a value needs from where it stands.
     *
     * @param prefixes      prefix to namespace URI in scope, null when undeclared (markup compatibility)
     * @param relationships relationship id of this part to its output id, null when dropped or absent; null when the
     *                      part has no relationships
     * @param names         the expanded names the rule set knows ({@code KEEP_NS qnames} keeps only those); null:
     *                      none
     */
    public record Scope(UnaryOperator<String> prefixes, UnaryOperator<String> relationships,
                        java.util.function.Predicate<javax.xml.namespace.QName> names,
                        java.util.function.Predicate<String> shapeIds) {
        /**
         * Added in M4-4 (review M4-4-c): {@code shapeIds} narrows which VML shape ids of Office's form the part may
         * keep ({@code KEEP_REF spid}: those whose 1024-block the part's {@code o:idmap} lists,
         * {@link VmlShapeIds}); null: the part has no {@code o:idmap}, so {@link Keep#vmlShapeId} alone decides.
         */
        public Scope(UnaryOperator<String> prefixes, UnaryOperator<String> relationships,
                     java.util.function.Predicate<javax.xml.namespace.QName> names) {
            this(prefixes, relationships, names, null);
        }

        /** Whether the VML shape id {@code id} is kept in this part ({@code KEEP_REF spid}). */
        public boolean keepsShapeId(String id) {
            return Keep.vmlShapeId(id) && (shapeIds == null || shapeIds.test(id));
        }
    }

    /** The rewriter of a kind built after M3-3. */
    @FunctionalInterface
    public interface KindRewriter {
        String rewrite(Rule rule, String value, Scope scope) throws SanitizeException;
    }

    /** XML Schema {@code xsd:decimal} and {@code xsd:double} lexical forms (no INF or NaN: those are text). */
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");
    private static final Pattern HEX = Pattern.compile("[0-9A-Fa-f]+");
    private static final Pattern GUID = Pattern.compile(
            "\\{?[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}}?");
    private static final Pattern DECIMAL = Pattern.compile("\\d+");

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final UrlRewriter urls;
    /** kind to the rule's first argument ("" for a rule without arguments) to its rewriter */
    private final Map<Kind, Map<String, KindRewriter>> plugged = new EnumMap<>(Kind.class);
    /** scope to original name to output */
    private final Map<String, Map<String, String>> names = new HashMap<>();
    /** scope to normalized output to the normalized original that took it */
    private final Map<String, Map<String, String>> taken = new HashMap<>();

    public ValueRewriter(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
        this.urls = new UrlRewriter(engine, kept);
    }

    /** The rewriter of the document {@code plan} describes: one per package, shared by its part handlers. */
    public static ValueRewriter of(HandlerContext ctx, PackagePlan plan) {
        ValueRewriter v = plan.shared(ValueRewriter.class, () -> new ValueRewriter(ctx.engine(), ctx.kept()));
        v.budget = ctx.budget();
        return v;
    }

    /** The run's budget (added in H-2: {@link Protection} ticks it while hashing); null for a bare rewriter. */
    private docsan.core.Budget budget;

    /** The run's budget, or null when this rewriter was made without a context (tests). */
    public docsan.core.Budget budget() {
        return budget;
    }

    /** The kept tokens this rewriter records into (added in H-2). */
    public KeptTokens kept() {
        return kept;
    }

    /**
     * Lets the item that builds {@code kind} supply its rewriter for the rules of that kind that have no arguments.
     * Only for kinds not built here. A rule with arguments reaches only a rewriter plugged for its first argument
     * ({@link #plug(Kind, String, KindRewriter)}), so two items that build one kind for different values (spreadsheet
     * formulas, M4-2; DrawingML shape guides, {@code FORMULA dml-guide}, M3-5) never receive each other's values.
     */
    public ValueRewriter plug(Kind kind, KindRewriter rewriter) {
        return plug(kind, "", rewriter);
    }

    /** Lets the item that builds {@code kind} for rules whose first argument is {@code argument} supply its rewriter. */
    public ValueRewriter plug(Kind kind, String argument, KindRewriter rewriter) {
        if (kind.built()) {
            throw new IllegalArgumentException("kind is built in");
        }
        plugged.computeIfAbsent(kind, k -> new HashMap<>()).put(argument, rewriter);
        return this;
    }

    /** The run's engine. */
    public ScrambleEngine engine() {
        return engine;
    }

    /** The value {@code value} becomes under {@code rule}. */
    public String rewrite(Rule rule, String value, Scope scope) throws SanitizeException {
        if (value.isEmpty()) {
            return value;
        }
        Kind k = rule.kind();
        if (!k.built()) {
            Map<String, KindRewriter> byArgument = plugged.get(k);
            KindRewriter p = byArgument == null ? null
                    : byArgument.get(rule.args().isEmpty() ? "" : rule.args().get(0));
            if (p == null) {
                throw notBuilt(k);
            }
            return p.rewrite(rule, value, scope);
        }
        return switch (k) {
            case TEXT -> engine.text(value);
            case NAME -> name(rule.scope(), value);
            case NUMBER_DATA -> keptIfSame(NUMBER.matcher(value).matches() ? engine.number(value)
                    : engine.text(value), value, k);
            case DATE -> keptIfSame(engine.dateTime(value, rule.form()), value, k);
            case IDENT -> rule.list() ? identList(rule, value) : ident(rule, value);
            case URL -> value.isBlank() ? value
                    : rule.args().contains("ppaction") ? PpAction.rewrite(value, engine, kept)
                    : UrlRewriter.absolute(value) ? urls.external(value) : urls.relative(value);
            case KEEP_REF -> ref(rule, value, scope);
            default -> keep(rule, value, scope);
        };
    }

    /** The exception a value of a kind not built yet ends the run with (exit 70, never TEXT as a stopgap). */
    public static SanitizeException notBuilt(Kind k) {
        return new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.RULE_KIND_NOT_BUILT, k.ordinal());
    }

    // ---- kinds ------------------------------------------------------------------------------------------------------

    /** A name of {@code scope}: its text scramble, re-drawn only if another name of the scope already came out so. */
    public String name(String scope, String value) {
        return name(scope, value, n -> true);
    }

    /**
     * A name of {@code scope} whose output must also satisfy {@code acceptable} (added in M4-2: a scrambled sheet or
     * defined name must not take the shape of a cell reference, a boolean or a function name its original did not
     * have), which is given candidates after NFC and lower-casing. The condition applies to the name's first draw only:
     * a name already drawn keeps its output, so a scope's names are drawn with their condition before anything else
     * uses them ({@code WorkbookIndex}, M4-2's formula rewriter).
     */
    public String name(String scope, String value, java.util.function.Predicate<String> acceptable) {
        if (value.isEmpty()) {
            return value;
        }
        Map<String, String> memo = names.computeIfAbsent(scope, s -> new HashMap<>());
        String m = memo.get(value);
        if (m != null) {
            return m;
        }
        Map<String, String> owners = taken.computeIfAbsent(scope, s -> new HashMap<>());
        String self = Uni.norm(value);
        String out = engine.text(value);
        String owner = owners.get(Uni.norm(out));
        if (owner != null && !owner.equals(self) || !acceptable.test(Uni.norm(out))) {
            out = engine.memberNameRedraw(value, n -> {
                String o = owners.get(n);
                return (o == null || o.equals(self)) && acceptable.test(n);
            });
        }
        owners.putIfAbsent(Uni.norm(out), self);
        memo.put(value, out);
        return out;
    }

    private String ident(Rule rule, String value) {
        if (rule.shape() == Idents.Shape.UINT32 && value.length() > 1 && value.charAt(0) == '+') {
            value = value.substring(1);   // review M5-2-a: '+N' is the number N; the sign is not written back
        }
        if (rule.shape() == Idents.Shape.UINT32 && rule.min() != null && Idents.form(rule.shape(), value)) {
            // review H-1a: IDENT uint32 MIN..MAX. The number without leading zeros (so '007' maps as 7 does): kept
            // within the range, otherwise regenerated in its digit count with a non-zero first digit (so, with a
            // range 0..99999, a regenerated value has six digits or more and never equals a kept one)
            String n = value.replaceFirst("^0+(?=\\d)", "");
            long v = Long.parseLong(n);
            return v >= rule.min() && v <= rule.max() ? kept(true, n, Kind.IDENT)
                    : engine.ident(Idents.Shape.UINT32, n);
        }
        if (rule.shape() == Idents.Shape.SDDL) {
            // H-2: a security descriptor, token by token (docsan.scramble.Sddl); outside its grammar, text
            String r = docsan.scramble.Sddl.rewrite(value, engine, v -> kept.keep(v, Kind.IDENT.name()));
            return r == null ? engine.text(value) : r;
        }
        if (rule.shape() == Idents.Shape.INT32 && LONG_INTEGER.matcher(value).matches()
                && !Idents.form(Idents.Shape.INT32, value) && !listed(rule, value)) {
            return wideInt32(value);
        }
        return listed(rule, value) ? kept(true, value, Kind.IDENT)
                : shaped(rule.shape(), value) ? engine.ident(Idents.drawn(rule.shape(), value), value)
                : engine.text(value);
    }

    private static final Pattern LONG_INTEGER = Pattern.compile("[+-]?[0-9]{11,}");

    /**
     * Added in review H-1b round 1: an {@code IDENT int32} whose value is a decimal integer of more than ten digits
     * (outside every 32-bit value, so not of the shape) is still an id of a type the application reads as a signed
     * 32-bit integer ({@code w16cid:durableId} on {@code w:num}, content-control and division ids). It comes out as
     * a regenerated id of nine digits with the same sign, never with its own digit count, the same original giving the
     * same output: the original's digits are first redrawn as a {@code decimal} identifier (consistent per original),
     * and the last nine digits of that draw, with a non-zero first digit, are regenerated as {@code int32}.
     */
    private String wideInt32(String value) {
        String sign = value.startsWith("-") ? "-" : "";
        String digits = engine.ident(Idents.Shape.DECIMAL, value).replaceAll("[^0-9]", "");
        String nine = digits.substring(digits.length() - 9);
        if (nine.charAt(0) == '0') {
            nine = "1" + nine.substring(1);
        }
        return engine.ident(Idents.Shape.INT32, sign + nine);
    }

    /**
     * {@code IDENT SHAPE list} (added in M5-2): each item of a list separated by XML whitespace is rewritten as an
     * {@code IDENT} of the shape on its own (so an item maps as the same identifier does anywhere else); the
     * whitespace is kept.
     */
    private String identList(Rule rule, String value) {
        StringBuilder out = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            int j = i;
            while (j < value.length() && isXmlSpace(value.charAt(j))) {
                j++;
            }
            out.append(value, i, j);
            int k = j;
            while (k < value.length() && !isXmlSpace(value.charAt(k))) {
                k++;
            }
            if (k > j) {
                out.append(ident(rule, value.substring(j, k)));
            }
            i = k;
        }
        return out.toString();
    }

    private static boolean isXmlSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private String keptIfSame(String out, String value, Kind k) {
        if (out.equals(value)) {
            kept.keep(value, k.name());
        }
        return out;
    }

    /**
     * Whether {@code value} is one of the values an {@code IDENT} rule lists (review M4-5-a: extension URIs, the
     * constants Office wires its extensions by), compared without case: those are kept, not regenerated.
     */
    private static boolean listed(Rule rule, String value) {
        if (rule.vocabulary() == null) {
            return false;
        }
        for (String v : rule.vocabulary()) {
            if (v.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean shaped(Idents.Shape shape, String v) {
        return switch (shape) {
            case HEX -> HEX.matcher(v).matches();
            case GUID -> GUID.matcher(v).matches();
            case DECIMAL -> DECIMAL.matcher(v).matches();
            case ALNUM -> true;
            case HEX31, INT32, UINT32, MODEL, SDDL -> Idents.form(shape, v);
        };
    }

    private String ref(Rule rule, String value, Scope scope) {
        if (rule.ref() == Rule.Ref.REL) {
            String mapped = scope.relationships() == null ? null : scope.relationships().apply(value);
            if (mapped == null || engine.denied(mapped)) {
                return engine.text(value);
            }
            kept.keep(mapped, Kind.KEEP_REF.name());
            return mapped;
        }
        boolean ok = switch (rule.ref()) {
            case CELL -> Keep.cell(value);
            case CELLS -> Keep.cells(value);
            case INDEX -> Keep.index(value);
            case SPID -> scope == null ? Keep.vmlShapeId(value) : scope.keepsShapeId(value);
            default -> false;
        };
        return kept(ok, value, Kind.KEEP_REF);
    }

    private String keep(Rule rule, String value, Scope scope) {
        boolean ok = switch (rule.kind()) {
            case KEEP_ENUM -> rule.args().contains("fragment")
                    ? value.startsWith("#") && Keep.enumValue(value.substring(1), rule.vocabulary(), false)
                    : Keep.enumValue(value, rule.vocabulary(), rule.list());
            case KEEP_BOOL -> Keep.bool(value);
            case KEEP_INT -> rule.args().contains("hex4") ? Keep.shortHex(value, rule.min(), rule.max())
                    : rule.list() ? Keep.integers(value, rule.min(), rule.max())
                    : rule.args().contains("sig5") ? Keep.integer(value, rule.min(), rule.max())
                            && Keep.significant(value) <= 5
                    : Keep.integer(value, rule.min(), rule.max())
                    || rule.vocabulary() != null && Keep.enumValue(value, rule.vocabulary(), false);
            case KEEP_MEASURE -> rule.args().contains("chars") ? Keep.columnWidth(value)
                    : rule.args().contains("inches") ? Keep.inches(value)
                    : rule.args().contains("small") ? Keep.smallNumber(value)
                    : rule.args().contains("tint") ? Keep.tint(value)
                    : (rule.args().contains("short") ? Keep.shortNumber(value) : Keep.measure(value))
                    || rule.vocabulary() != null && Keep.enumValue(value, rule.vocabulary(), false);
            case KEEP_COLOR -> Keep.color(value);
            case KEEP_LANG -> Keep.lang(value);
            case KEEP_FONT -> Keep.font(value);
            case KEEP_NS -> switch (rule.ns()) {
                case URI -> Keep.nsUri(value);
                case PREFIXES -> scope.prefixes() != null && Keep.prefixes(value, scope.prefixes());
                case QNAMES -> scope.prefixes() != null && Keep.qnames(value, scope.prefixes(), scope.names());
            };
            default -> throw new IllegalStateException("not a keep kind");
        };
        return kept(ok, value, rule.kind());
    }

    /** Keeps {@code value} when it passed its validator and holds no deny-list entry; scrambles it otherwise. */
    private String kept(boolean valid, String value, Kind k) {
        if (valid && !engine.denied(value)) {
            kept.keep(value, k.name());
            return value;
        }
        return engine.text(value);
    }
}

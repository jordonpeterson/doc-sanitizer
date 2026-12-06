package docsan.ooxml.common;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.report.WarningCode;
import docsan.rules.Keep;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code VML_STYLE} kind (PLAN.md 2.2, 3i; work item M3-5): VML values that have a syntax of their own, which
 * ECMA-376 Part 4 defines in prose while the schema types them as plain strings. The rule's argument names the syntax:
 * <ul>
 *   <li>{@code style}: the {@code style} attribute, CSS-like declarations {@code name:value;...}. A declaration whose
 *       property is in {@link #PROPERTIES} and whose value has the shape that property takes is kept as it is. A known
 *       property with any other value keeps its name, and its value is scrambled as text. A property this table does
 *       not know is markup with no rule (D6): under {@code strict} exit 6, under {@code standard} the whole
 *       declaration is scrambled as text with the warning {@code UNKNOWN_TEXT}.</li>
 *   <li>{@code numbers}: a list of numbers ({@code coordsize="21600,21600"}, {@code adj=",,5400"},
 *       {@code x:Anchor}): items separated by commas, semicolons or white space, each a number or measure
 *       ({@link Keep#measure}), a formula or adjust reference ({@code @3}, {@code #0}), a colour ({@link Keep#color}),
 *       or one of the few keywords Part 4 allows in these lists ({@link #LIST_WORDS}). Checked item by item: an
 *       item that fails is scrambled, keeping a VML unit after its digits.</li>
 *   <li>{@code path}: path commands ({@code m,l,21600r21600,l21600,xe}): the commands of Part 4's path syntax
 *       ({@link #PATH_COMMANDS}), integers, and formula or adjust references.</li>
 *   <li>{@code formula}: a shape formula ({@code v:f/@eqn}, {@code sum #0 0 10800}): one operation of
 *       {@link #FORMULA_OPS} and one to three arguments, each an integer, a reference or a named value
 *       ({@link #FORMULA_VALUES}).</li>
 * </ul>
 * For {@code path} and {@code formula} the value is kept whole when every item passes, and scrambled as text whole
 * otherwise: as for every {@code KEEP_*} kind, a value is kept only in the shape the
 * specification gives that place (PLAN.md 2.7). A kept piece holding a deny-list entry is scrambled. Kept pieces are
 * recorded in {@link KeptTokens} with the kind {@code VML_STYLE}. Text scrambling keeps punctuation and white space,
 * so a scrambled value keeps its separators.
 *
 * <p>The kind is built here and plugged into the package's {@link ValueRewriter} by {@link DrawingRules}; a rule with
 * an argument not listed above ends the run with exit 70 (a rule-file error, caught by the rule tests).
 */
public final class VmlStyle implements ValueRewriter.KindRewriter {
    /** What the log's second number says the unknown thing is: a VML style property (after RuleVisitor's 1-6). */
    static final int STYLE_PROPERTY = 7;

    /** The syntaxes, by the rule argument that names them. */
    enum Syntax { STYLE, NUMBERS, PATH, FORMULA }

    /** The rule arguments that name a syntax. */
    public static final List<String> SYNTAXES = List.of("style", "numbers", "path", "formula");

    /** How the value of a style property is checked. */
    private enum Value { MEASURE, KEYWORD, BOOL, FONTS, COLOR, CONTENT, SHAPE_REF }

    private record Property(Value value, Set<String> words) {
    }

    /**
     * The style properties of VML shapes and text (ECMA-376 Part 4, the VML {@code style} attribute: the CSS2
     * positioning and font properties it takes, its {@code v-text-*} properties for text paths, and the Office
     * extensions {@code mso-*} described with it and in [MS-OI29500]), with the values each takes. Lower case;
     * property names are matched without case, as CSS does.
     */
    static final Map<String, Property> PROPERTIES = properties();

    private static Map<String, Property> properties() {
        Map<String, Property> m = new HashMap<>();
        // CSS2 visual formatting as VML uses it: lengths and offsets
        for (String p : List.of("left", "top", "width", "height", "margin-left", "margin-top", "margin-right",
                "margin-bottom", "z-index", "rotation", "font-size",
                "mso-wrap-distance-left", "mso-wrap-distance-top", "mso-wrap-distance-right",
                "mso-wrap-distance-bottom", "mso-width-percent", "mso-height-percent", "mso-left-percent",
                "mso-top-percent", "mso-text-scale", "mso-rotate", "v-text-spacing")) {
            m.put(p, new Property(Value.MEASURE, Set.of()));
        }
        keyword(m, "position", "absolute", "relative", "static");
        keyword(m, "visibility", "visible", "hidden", "inherit");
        keyword(m, "flip", "x", "y", "x y", "y x");
        keyword(m, "display", "none", "block", "inline");
        keyword(m, "direction", "ltr", "rtl");
        keyword(m, "text-align", "left", "right", "center", "justify");
        keyword(m, "font-style", "normal", "italic", "oblique");
        keyword(m, "font-variant", "normal", "small-caps");
        keyword(m, "font-weight", "normal", "bold", "bolder", "lighter", "100", "200", "300", "400", "500", "600",
                "700", "800", "900");
        keyword(m, "text-decoration", "none", "underline", "overline", "line-through");
        keyword(m, "layout-flow", "horizontal", "vertical", "vertical-ideographic", "horizontal-ideographic");
        keyword(m, "mso-layout-flow-alt", "top-to-bottom", "bottom-to-top");
        keyword(m, "mso-direction-alt", "auto", "context");
        keyword(m, "mso-position-horizontal", "absolute", "left", "center", "right", "inside", "outside");
        keyword(m, "mso-position-vertical", "absolute", "top", "center", "bottom", "inside", "outside");
        keyword(m, "mso-position-horizontal-relative", "margin", "page", "text", "char", "left-margin-area",
                "right-margin-area", "inner-margin-area", "outer-margin-area");
        keyword(m, "mso-position-vertical-relative", "margin", "page", "text", "line", "top-margin-area",
                "bottom-margin-area", "inner-margin-area", "outer-margin-area");
        keyword(m, "mso-width-relative", "margin", "page", "left-margin-area", "right-margin-area",
                "inner-margin-area", "outer-margin-area");
        keyword(m, "mso-height-relative", "margin", "page", "top-margin-area", "bottom-margin-area",
                "inner-margin-area", "outer-margin-area");
        keyword(m, "mso-wrap-style", "square", "none");
        keyword(m, "v-text-anchor", "top", "middle", "bottom", "top-center", "middle-center", "bottom-center",
                "top-baseline", "bottom-baseline", "top-center-baseline", "bottom-center-baseline");
        keyword(m, "v-text-align", "left", "right", "center", "justify", "letter-justify", "stretch-justify");
        keyword(m, "v-text-spacing-mode", "tightening", "tracking");
        for (String p : List.of("mso-wrap-edited", "mso-fit-shape-to-text", "mso-fit-text-to-shape",
                "mso-text-shadow", "v-rotate-letters", "v-same-letter-heights", "v-text-kern", "v-text-reverse")) {
            m.put(p, new Property(Value.BOOL, Set.of()));
        }
        m.put("font-family", new Property(Value.FONTS, Set.of()));
        m.put("color", new Property(Value.COLOR, Set.of()));
        // a reference to another shape's id: scrambled as ids are, so it still names the same shape
        // the next text box of a chain: '#' and its shape's id; Office's generated id kept as the shape's own (M4-4)
        m.put("mso-next-textbox", new Property(Value.SHAPE_REF, Set.of()));
        return Map.copyOf(m);
    }

    private static void keyword(Map<String, Property> m, String name, String... words) {
        m.put(name, new Property(Value.KEYWORD, Set.of(words)));
    }

    /** VML booleans (ECMA-376 Part 4, {@code ST_TrueFalse}). */
    private static final Set<String> BOOLEANS = Set.of("t", "f", "true", "false");

    /**
     * Words Part 4 allows inside number lists: handle positions ({@code v:h/@position}: {@code topLeft},
     * {@code bottomRight}, {@code center}) and the dash styles of {@code dashstyle}.
     */
    static final Set<String> LIST_WORDS = Set.of("topLeft", "bottomRight", "center", "solid", "shortdash",
            "shortdot", "shortdashdot", "shortdashdotdot", "dot", "dash", "longdash", "dashdot", "longdashdot",
            "longdashdotdot");

    /**
     * The path commands of ECMA-376 Part 4 ({@code v:path/@v}), longest first where one begins another, and the four
     * that take no parameters ({@link #NO_PARAMETERS}).
     */
    static final List<String> PATH_COMMANDS = List.of("nf", "ns", "ae", "al", "at", "ar", "wa", "wr", "qx", "qy",
            "qb", "m", "l", "c", "x", "e", "t", "r", "v");
    static final Set<String> NO_PARAMETERS = Set.of("x", "e", "nf", "ns");

    /** The operations of a shape formula (ECMA-376 Part 4, {@code v:f/@eqn}). */
    static final Set<String> FORMULA_OPS = Set.of("val", "sum", "prod", "mid", "abs", "min", "max", "if", "mod",
            "atan2", "sin", "cos", "cosatan2", "sinatan2", "sqrt", "sumangle", "ellipse", "tan");

    /** The named values a shape formula may use as an argument (ECMA-376 Part 4, {@code v:f/@eqn}). */
    static final Set<String> FORMULA_VALUES = Set.of("width", "height", "xcenter", "ycenter", "xlimo", "ylimo",
            "hasstroke", "hasfill", "pixellinewidth", "pixelwidth", "pixelheight", "emuwidth", "emuheight",
            "emuwidth2", "emuheight2", "hspan", "vspan", "lineDrawn");

    private static final Pattern REF = Pattern.compile("[@#]\\d{1,4}");
    private static final Pattern INT = Pattern.compile("-?\\d{1,10}");

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final RuleVisitor.Policy policy;

    /**
     * @param policy the part's strictness and warning sink, for style properties this table does not know
     */
    public VmlStyle(ScrambleEngine engine, KeptTokens kept, RuleVisitor.Policy policy) {
        this.engine = engine;
        this.kept = kept;
        this.policy = policy;
    }

    /** The syntax a rule names, or null when its argument is not one of them. */
    static Syntax syntax(Rule rule) {
        if (rule.args().size() != 1) {
            return null;
        }
        return switch (rule.args().get(0)) {
            case "style" -> Syntax.STYLE;
            case "numbers" -> Syntax.NUMBERS;
            case "path" -> Syntax.PATH;
            case "formula" -> Syntax.FORMULA;
            default -> null;
        };
    }

    @Override
    public String rewrite(Rule rule, String value, ValueRewriter.Scope scope) throws SanitizeException {
        Syntax s = syntax(rule);
        if (s == null) {
            throw ValueRewriter.notBuilt(Kind.VML_STYLE);
        }
        if (value.isEmpty()) {
            return value;
        }
        return switch (s) {
            case STYLE -> style(value, scope);
            case NUMBERS -> numberList(value);
            case PATH -> whole(path(value), value);
            case FORMULA -> whole(formula(value), value);
        };
    }

    private String whole(boolean valid, String value) {
        if (valid && !engine.denied(value)) {
            kept.keep(value, Kind.VML_STYLE.name());
            return value;
        }
        return engine.text(value);
    }

    // ---- style ------------------------------------------------------------------------------------------------------

    private String style(String value, ValueRewriter.Scope scope) throws SanitizeException {
        StringBuilder out = new StringBuilder(value.length());
        int start = 0;
        char quote = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == ';') {
                out.append(declaration(value.substring(start, i), scope)).append(';');
                start = i + 1;
            }
        }
        return out.append(declaration(value.substring(start), scope)).toString();
    }

    private String declaration(String d, ValueRewriter.Scope scope) throws SanitizeException {
        if (d.isBlank()) {
            return d;
        }
        int colon = d.indexOf(':');
        Property p = colon < 0 ? null : PROPERTIES.get(d.substring(0, colon).strip().toLowerCase(Locale.ROOT));
        if (p == null) {
            if (policy.strictness() == Options.Strictness.STRICT) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_NO_RULE, policy.partIndex(),
                        STYLE_PROPERTY);
            }
            policy.warnings().accept(WarningCode.UNKNOWN_TEXT);
            return engine.text(d);
        }
        String name = d.substring(0, colon);
        String v = d.substring(colon + 1);
        if (engine.denied(d)) {
            return engine.text(d);
        }
        kept.keep(name, Kind.VML_STYLE.name());
        if (valid(p, v.strip(), scope)) {
            kept.keep(v, Kind.VML_STYLE.name());
            return d;
        }
        return name + ':' + engine.text(v);
    }

    private static boolean valid(Property p, String v, ValueRewriter.Scope scope) {
        if (v.isEmpty()) {
            return false;
        }
        return switch (p.value()) {
            case MEASURE -> Keep.measure(v);
            case KEYWORD -> p.words().contains(v.toLowerCase(Locale.ROOT));
            case BOOL -> BOOLEANS.contains(v);
            case COLOR -> Keep.color(v);
            case FONTS -> fonts(v);
            case CONTENT -> false;
            case SHAPE_REF -> v.startsWith("#") && (scope == null ? Keep.vmlShapeId(v.substring(1))
                    : scope.keepsShapeId(v.substring(1)));   // kept exactly when the shape's id is
        };
    }

    /** A comma-separated list of font names, each bare or quoted ({@link Keep#font}). */
    private static boolean fonts(String v) {
        for (String f : v.split(",", -1)) {
            String t = f.strip();
            if (t.length() >= 2 && (t.charAt(0) == '"' || t.charAt(0) == '\'') && t.charAt(t.length() - 1) == t.charAt(0)) {
                t = t.substring(1, t.length() - 1);
            }
            if (!Keep.font(t)) {
                return false;
            }
        }
        return true;
    }

    // ---- numbers, paths, formulas -----------------------------------------------------------------------------------

    private static boolean separator(char c) {
        return c == ',' || c == ';' || c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    /** A number in a VML unit (ECMA-376 Part 4 lengths, fractions and fixed point), for scrambling its digits only. */
    private static final Pattern UNIT_NUMBER = Pattern.compile("([+-]?[0-9.]*[0-9][0-9.]*)(pt|px|in|cm|mm|pc|pi|em|ex|%|fd|f|emu)");

    /**
     * A number list, item by item (review M3-5-a finding 5): an item that passes is kept; any other is scrambled as
     * text, but a number with a VML unit keeps its unit and only its digits are scrambled, so the list still parses.
     * Separators are kept.
     */
    private String numberList(String v) {
        StringBuilder out = new StringBuilder(v.length());
        int i = 0;
        while (i < v.length()) {
            if (separator(v.charAt(i))) {
                out.append(v.charAt(i++));
                continue;
            }
            int j = i;
            while (j < v.length() && !separator(v.charAt(j))) {
                j++;
            }
            String item = v.substring(i, j);
            if (numbers(item) && !engine.denied(item)) {
                kept.keep(item, Kind.VML_STYLE.name());
                out.append(item);
            } else {
                Matcher m = UNIT_NUMBER.matcher(item);
                if (m.matches() && !engine.denied(m.group(2))) {
                    kept.keep(m.group(2), Kind.VML_STYLE.name());
                    out.append(engine.text(m.group(1))).append(m.group(2));
                } else {
                    out.append(engine.text(item));
                }
            }
            i = j;
        }
        return out.toString();
    }

    static boolean numbers(String v) {
        int i = 0;
        boolean any = false;
        while (i < v.length()) {
            if (separator(v.charAt(i))) {
                i++;
                continue;
            }
            int j = i;
            while (j < v.length() && !separator(v.charAt(j))) {
                j++;
            }
            String item = v.substring(i, j);
            if (!(Keep.measure(item) || REF.matcher(item).matches() || LIST_WORDS.contains(item)
                    || Keep.color(item))) {
                return false;
            }
            any = true;
            i = j;
        }
        return any;
    }

    /**
     * A VML path (review M3-5-a finding 1): commands, integers and references. Part 4's parameter rule holds: a command
     * that takes parameters (all but {@code x e nf ns}) is followed by a parameter (a digit, a sign, an {@code @} or
     * {@code #} reference) or by a comma (an empty parameter), after optional spaces, before any other command; and a
     * run of commands without parameters is {@code (nf|ns)? x? e?} in that order ({@code nsxe} ends Word's arc), never
     * {@code ee}, {@code ex} or {@code xx}. So a word made
     * of command letters ({@code letter}, {@code wall}) is not a path. Integers are signed 32-bit values in canonical
     * form, the coordinates Office stores.
     */
    static boolean path(String v) {
        int i = 0;
        boolean any = false;
        String previous = null;
        int bare = 0;
        while (i < v.length()) {
            char c = v.charAt(i);
            if (separator(c)) {
                i++;
                continue;
            }
            int j = i + 1;
            if (c == '-' || c == '+' || c >= '0' && c <= '9') {
                while (j < v.length() && v.charAt(j) >= '0' && v.charAt(j) <= '9') {
                    j++;
                }
                String n = v.substring(c == '+' ? i + 1 : i, j);
                if (!Keep.integer(n, (long) Integer.MIN_VALUE, (long) Integer.MAX_VALUE)) {
                    return false;
                }
                bare = 0;
            } else if (c == '@' || c == '#') {
                while (j < v.length() && v.charAt(j) >= '0' && v.charAt(j) <= '9') {
                    j++;
                }
                if (!REF.matcher(v.substring(i, j)).matches()) {
                    return false;
                }
                bare = 0;
            } else {
                String cmd = null;
                for (String k : PATH_COMMANDS) {
                    if (v.startsWith(k, i)) {
                        cmd = k;
                        break;
                    }
                }
                if (cmd == null) {
                    return false;
                }
                j = i + cmd.length();
                if (NO_PARAMETERS.contains(cmd)) {
                    // a run of parameterless commands is (nf|ns)? x? e? in that order (review M3-5-a2 finding 2)
                    int rank = cmd.equals("x") ? 2 : cmd.equals("e") ? 3 : 1;
                    if (rank <= bare) {
                        return false;
                    }
                    bare = rank;
                } else {
                    bare = 0;
                    int k = j;
                    while (k < v.length() && (v.charAt(k) == ' ' || v.charAt(k) == '\t')) {
                        k++;
                    }
                    if (k >= v.length()) {
                        return false;
                    }
                    char n = v.charAt(k);
                    if (!(n == ',' || n == '-' || n == '+' || n == '@' || n == '#' || n >= '0' && n <= '9')) {
                        return false;
                    }
                }
                previous = cmd;
            }
            any = true;
            i = j;
        }
        return any;
    }

    static boolean formula(String v) {
        String[] w = v.strip().split("[ \t\r\n]+");
        if (w.length < 2 || w.length > 4 || !FORMULA_OPS.contains(w[0])) {
            return false;
        }
        for (int k = 1; k < w.length; k++) {
            if (!(INT.matcher(w[k]).matches() || REF.matcher(w[k]).matches() || FORMULA_VALUES.contains(w[k]))) {
                return false;
            }
        }
        return true;
    }
}

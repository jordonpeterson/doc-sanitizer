package docsan.ooxml.common;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.rules.Keep;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;
import docsan.text.Uni;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DrawingML shape guides: the rules {@code FORMULA dml-guide ...} of {@code dml.rules} (work item M3-5, review M3-5-a
 * finding 3). ECMA-376 Part 1, 20.1.9 (shape definitions): a guide ({@code gd}) has a name and a formula of one
 * operator and its arguments; an argument, an adjust coordinate ({@code ST_AdjCoordinate}: path points, the text
 * rectangle, handles, connection sites) or an adjust angle ({@code ST_AdjAngle}) is a number or a guide name. The
 * grammar is closed, so the rule's second argument says which form the value has:
 * <ul>
 *   <li>{@code name}: a guide name ({@code gd/@name}, {@code ahXY/@gdRefX}, ...);</li>
 *   <li>{@code formula}: {@code gd/@fmla}: one of {@link #OPERATORS}, then its arguments, separated by spaces;</li>
 *   <li>{@code coordinate}: a coordinate ({@code ST_Coordinate}: an integer within its range, or a universal
 *       measure) or a guide name;</li>
 *   <li>{@code angle}: an angle ({@code ST_Angle}, {@code xsd:int}) or a guide name.</li>
 * </ul>
 * Kept: operators, numbers within their type's bounds (a formula's arguments within {@code ST_Coordinate}'s), the
 * built-in guide names ({@link #BUILT_IN}) and the adjust-value names preset shapes define ({@code adj},
 * {@code adj1}..., {@code hf}, {@code vf}; Part 1, Annex D). Any other guide name is the author's (or the producing
 * application's) and is scrambled as text, the same name to the same output in the whole document, re-drawn in its
 * shape when the scramble would be a kept name or another name's output, so every reference still finds its guide. A
 * number outside its bounds is scrambled as text. A formula that does not parse is scrambled as text whole. Kept
 * pieces are recorded in {@link KeptTokens} with the kind {@code FORMULA}. One instance per document
 * ({@link DrawingRules#values}).
 */
public final class ShapeGuides implements ValueRewriter.KindRewriter {
    /** The rule argument this rewriter is plugged for. */
    public static final String ARGUMENT = "dml-guide";

    /** The operators of a guide formula and their argument counts (ECMA-376 Part 1, 20.1.9.11 gd). */
    static final Map<String, Integer> OPERATORS = Map.ofEntries(Map.entry("*/", 3), Map.entry("+-", 3),
            Map.entry("+/", 3), Map.entry("?:", 3), Map.entry("abs", 1), Map.entry("at2", 2), Map.entry("cat2", 3),
            Map.entry("cos", 2), Map.entry("max", 2), Map.entry("min", 2), Map.entry("mod", 3), Map.entry("pin", 3),
            Map.entry("sat2", 3), Map.entry("sin", 2), Map.entry("sqrt", 1), Map.entry("tan", 2), Map.entry("val", 1));

    /**
     * The built-in guides every shape has (ECMA-376 Part 1, 20.1.9 and the preset shape definitions of Annex D): the
     * shape's sides, centre, width, height, short side and their fractions, and the angle constants.
     */
    static final Set<String> BUILT_IN = Set.of("3cd4", "3cd8", "5cd8", "7cd8", "b", "cd2", "cd4", "cd8", "h", "hc",
            "hd2", "hd3", "hd4", "hd5", "hd6", "hd8", "l", "ls", "r", "ss", "ssd2", "ssd4", "ssd6", "ssd8", "ssd16",
            "ssd32", "t", "vc", "w", "wd2", "wd3", "wd4", "wd5", "wd6", "wd8", "wd10", "wd32");

    /** The adjust-value names the preset shapes define (Annex D: {@code adj}, {@code adj1} to {@code adj8}, hf, vf). */
    private static final Pattern PRESET_ADJUST = Pattern.compile("adj[1-8]?|hf|vf");
    private static final Pattern UNIVERSAL = Pattern.compile("-?[0-9]+(\\.[0-9]+)?(mm|cm|in|pt|pc|pi)");
    private static final Pattern NUMBERISH = Pattern.compile("[+-]?[0-9][0-9.]*");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern PIECES = Pattern.compile(" +|[^ ]+");
    /** ST_CoordinateUnqualified (dml-main.xsd). */
    private static final long COORD_MIN = -27273042329600L;
    private static final long COORD_MAX = 27273042316900L;

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    /** original guide name to its output */
    private final Map<String, String> names = new HashMap<>();
    /** normalized output to the normalized original that took it */
    private final Map<String, String> taken = new HashMap<>();

    public ShapeGuides(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    @Override
    public String rewrite(Rule rule, String value, ValueRewriter.Scope scope) throws SanitizeException {
        List<String> a = rule.args();
        if (a.size() != 2 || !a.get(0).equals(ARGUMENT)) {
            throw ValueRewriter.notBuilt(Kind.FORMULA);
        }
        if (value.isEmpty()) {
            return value;
        }
        return switch (a.get(1)) {
            case "name" -> name(value);
            case "formula" -> formula(value);
            case "coordinate" -> numeric(value) ? number(value, true) : name(value);
            case "angle" -> NUMBERISH.matcher(value).matches() ? number(value, false) : name(value);
            default -> throw ValueRewriter.notBuilt(Kind.FORMULA);
        };
    }

    private String formula(String value) {
        Matcher m = PIECES.matcher(value);
        StringBuilder out = new StringBuilder(value.length());
        int args = -1;
        Integer expected = null;
        while (m.find()) {
            String p = m.group();
            if (p.charAt(0) == ' ') {
                out.append(p);
                continue;
            }
            if (args < 0) {
                expected = OPERATORS.get(p);
                if (expected == null || engine.denied(p)) {
                    return engine.text(value);
                }
                kept.keep(p, Kind.FORMULA.name());
                out.append(p);
            } else {
                out.append(numeric(p) ? number(p, true) : name(p));
            }
            args++;
        }
        if (expected == null || args != expected || value.startsWith(" ")) {
            return engine.text(value);
        }
        return out.toString();
    }

    private static boolean numeric(String v) {
        return NUMBERISH.matcher(v).matches() || UNIVERSAL.matcher(v).matches();
    }

    /** A number: kept when it is a coordinate (or an angle) of its type's range, scrambled as text otherwise. */
    private String number(String v, boolean coordinate) {
        boolean ok = coordinate ? Keep.integer(v, COORD_MIN, COORD_MAX) || UNIVERSAL.matcher(v).matches()
                && Keep.measure(v) : Keep.integer(v, (long) Integer.MIN_VALUE, (long) Integer.MAX_VALUE);
        if (ok && !engine.denied(v)) {
            kept.keep(v, Kind.FORMULA.name());
            return v;
        }
        return engine.text(v);
    }

    private static boolean keptName(String v) {
        return BUILT_IN.contains(v) || PRESET_ADJUST.matcher(v).matches();
    }

    /** A guide name: a built-in or preset name kept; any other scrambled, the same everywhere in the document. */
    String name(String v) {
        if (keptName(v) && !engine.denied(v)) {
            kept.keep(v, Kind.FORMULA.name());
            return v;
        }
        if (DIGITS.matcher(v).matches()) {
            // a name of digits only cannot be referenced (it would read as a number): its digits are scrambled as
            // text, which keeps it digits and the same everywhere, with no re-draw (review M3-5-a2 finding 1)
            return engine.text(v);
        }
        String m = names.get(v);
        if (m != null) {
            return m;
        }
        String self = Uni.norm(v);
        String out = engine.text(v);
        if (!free(out, self)) {
            out = engine.memberNameRedraw(v, n -> free(n, self));
        }
        taken.putIfAbsent(Uni.norm(out), self);
        names.put(v, out);
        return out;
    }

    private boolean free(String candidate, String self) {
        if (keptName(candidate) || numeric(candidate)) {
            return false;
        }
        String owner = taken.get(Uni.norm(candidate));
        return owner == null || owner.equals(self);
    }
}

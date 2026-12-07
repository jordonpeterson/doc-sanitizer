package docsan.rules;

import docsan.scramble.DateShift;
import docsan.scramble.Idents;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One rule: a {@link Kind} and the parameters some kinds take (see the rule-file format in {@link RuleLoader}). Fields
 * a kind does not use are null. Immutable.
 *
 * @param kind       the kind
 * @param vocabulary {@code KEEP_ENUM}: the values kept; {@code KEEP_INT} (added in M5-1) and {@code KEEP_MEASURE}
 *                   (added in M5-3): words kept beside the numbers
 * @param list       {@code KEEP_ENUM}: the value is a whitespace-separated list of vocabulary values; {@code IDENT}
 *                   (added in M5-2): a whitespace-separated list of identifiers of the shape; {@code KEEP_INT}
 *                   (added in M5-3): a whitespace-separated list of integers within the range
 * @param min        {@code KEEP_INT}: the smallest value kept, or null
 * @param max        {@code KEEP_INT}: the largest value kept, or null
 * @param shape      {@code IDENT}: the identifier's shape
 * @param form       {@code DATE}: ISO 8601 text or a spreadsheet serial
 * @param scope      {@code NAME}: names of one scope are unique within a document
 * @param ref        {@code KEEP_REF}: what is referred to
 * @param ns         {@code KEEP_NS}: a URI, a list of prefixes or a list of qualified names
 * @param args       the parameters as written in the rule file (a kind not built yet reads its own from here when
 *                   it is built)
 */
public record Rule(Kind kind, Set<String> vocabulary, boolean list, Long min, Long max, Idents.Shape shape,
                   DateShift.Form form, String scope, Ref ref, Ns ns, List<String> args) {

    /** What a {@code KEEP_REF} value refers to. */
    public enum Ref {
        /** A relationship id of the part ({@code r:id}): mapped through the package plan's renumbering. */
        REL,
        /** One A1-style cell reference or range ({@code A1}, {@code $B$2:C10}, {@code A:C}, {@code 3:5}). */
        CELL,
        /** A whitespace-separated list of cell references or ranges ({@code sqref}). */
        CELLS,
        /** An integer index or id assigned by the application ({@code w:id}, {@code s}, shape ids). */
        INDEX,
        /**
         * A VML shape id in Office's form ({@code _x0000_s1025}; added in M4-4): a fixed prefix and the shape's
         * number, which the application assigns ({@link Keep#vmlShapeId}).
         */
        SPID
    }

    /** What a {@code KEEP_NS} value holds (ECMA-376 Part 3). */
    public enum Ns {
        /** A namespace URI (a declaration's value). */
        URI,
        /** Whitespace-separated prefixes ({@code mc:Ignorable}, {@code MustUnderstand}, {@code Requires}). */
        PREFIXES,
        /** Whitespace-separated qualified names {@code p:local} or {@code p:*} ({@code ProcessContent}, ...). */
        QNAMES
    }

    public Rule {
        Objects.requireNonNull(kind);
        vocabulary = vocabulary == null ? null : Set.copyOf(vocabulary);
        args = args == null ? List.of() : List.copyOf(args);
    }

    /** The rule of a value no rule names (the default, PLAN.md 2.2). */
    public static final Rule TEXT = of(Kind.TEXT);

    /** A namespace declaration's value. */
    public static final Rule NAMESPACE_URI = new Rule(Kind.KEEP_NS, null, false, null, null, null, null, null, null,
            Ns.URI, List.of("uri"));

    /** A rule of a kind that takes no parameters. */
    public static Rule of(Kind kind) {
        return new Rule(kind, null, false, null, null, null, null, null, null, null, List.of());
    }
}

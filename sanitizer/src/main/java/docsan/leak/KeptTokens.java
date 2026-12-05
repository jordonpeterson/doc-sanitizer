package docsan.leak;

import docsan.text.Units;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The tokens of every value kept on purpose during a run (PLAN.md 2.8): an allowlist entry the engine used, the
 * package plumbing the tool writes itself, markup names, and every value a keep rule kept, recorded with the rule's
 * kind (completed in M3-3). Pass 3 lets exactly these tokens survive. Tokens are only looked up, never iterated; the
 * per-kind counts are for tests and logs, never the report (a kept value can be an input string, C10). Not
 * thread-safe.
 */
public final class KeptTokens implements Predicate<String> {
    /** The kind recorded by {@link #keep(CharSequence)}: plumbing and names the tool writes as they are. */
    public static final String STRUCTURE = "STRUCTURE";

    private final Set<String> tokens = new HashSet<>();
    private final SortedMap<String, Long> counts = new TreeMap<>();

    /** Records the checkable tokens of a kept value ({@link Units#addTokens}: NFC, lower case) as structure. */
    public void keep(CharSequence value) {
        keep(value, STRUCTURE);
    }

    /**
     * Records the checkable tokens of {@code value}, kept by a rule of {@code kind} (a rule kind's name, or
     * {@link #STRUCTURE}); counts one kept value for that kind.
     */
    public void keep(CharSequence value, String kind) {
        Units.addTokens(value, tokens);
        counts.merge(kind, 1L, Long::sum);
    }

    public void keepAll(Iterable<? extends CharSequence> values) {
        for (CharSequence v : values) {
            keep(v);
        }
    }

    /** Whether {@code token}, as {@link Units#addTokens} gives it, belongs to a kept value. */
    @Override
    public boolean test(String token) {
        return tokens.contains(token);
    }

    public int size() {
        return tokens.size();
    }

    /** Values kept so far, by kind, sorted by kind. */
    public SortedMap<String, Long> counts() {
        return Collections.unmodifiableSortedMap(counts);
    }

    /** Values kept so far under {@code kind}. */
    public long count(String kind) {
        return counts.getOrDefault(kind, 0L);
    }
}

package docsan.leak;

import docsan.text.Units;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The tokens of every value kept on purpose during a run: an allowlist entry the engine used, a value a keep rule
 * kept (M3-3 adds the rule's kind). Pass 3 lets exactly these survive (PLAN.md 2.8). Only looked up, never
 * iterated. Not thread-safe.
 */
public final class KeptTokens implements Predicate<String> {
    private final Set<String> tokens = new HashSet<>();

    /** Records the checkable tokens of a kept value ({@link Units#addTokens}: NFC, lower case). */
    public void keep(CharSequence value) {
        Units.addTokens(value, tokens);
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
}

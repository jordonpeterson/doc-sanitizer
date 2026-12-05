package docsan.scramble;

import docsan.text.Units;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The input's checkable tokens (PLAN.md 3a): every string the engine produces is tokenized and re-drawn when one
 * of its tokens is in this set (CONTRACT 1.7, "never reproduce an original token").
 *
 * <p>Tokens are held as {@link Units#addTokens} produces them: words after NFC and lower-casing, pair-script pairs
 * and digit runs as they stand. The set is only looked up, never iterated, so its order cannot reach an output.
 * It is a {@link HashSet}, not {@code Set.copyOf}: the immutable set probes linearly, and the hash codes of
 * two-letter pair tokens from one script are consecutive integers, which made its lookups cluster badly.
 */
public final class AvoidSet {
    public static final AvoidSet EMPTY = new AvoidSet(Set.of());

    private final Set<String> tokens;
    private final TokenSet compact;

    private AvoidSet(Set<String> tokens) {
        this.tokens = tokens;
        this.compact = null;
    }

    private AvoidSet(TokenSet compact) {
        this.tokens = null;
        this.compact = compact;
    }

    /**
     * A read-only view of pass 1's tokens, not a copy (review M1-5-a finding 2). The caller must not add to
     * {@code tokens} afterwards; pass 1's set is complete before the engine exists.
     */
    public static AvoidSet view(TokenSet tokens) {
        return new AvoidSet(tokens);
    }

    /** A set of tokens already in {@link Units} form (pass 1 collects them that way). */
    public static AvoidSet of(Collection<String> tokens) {
        return new AvoidSet(Collections.unmodifiableSet(new HashSet<>(tokens)));
    }

    /** The tokens of the given texts. */
    public static AvoidSet ofText(CharSequence... texts) {
        Set<String> out = new HashSet<>();
        for (CharSequence t : texts) {
            Units.addTokens(t, out);
        }
        return new AvoidSet(Collections.unmodifiableSet(out));
    }

    public int size() {
        return compact != null ? compact.size() : tokens.size();
    }

    public boolean contains(String token) {
        return compact != null ? compact.contains(token) : tokens.contains(token);
    }

    /** Whether any checkable token of {@code s} is in the set. */
    public boolean hitBy(CharSequence s) {
        if (size() == 0) {
            return false;
        }
        List<String> found = new ArrayList<>(4);
        Units.addTokens(s, found);
        for (String t : found) {
            if (contains(t)) {
                return true;
            }
        }
        return false;
    }
}

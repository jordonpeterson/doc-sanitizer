package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.scramble.AvoidSet;
import docsan.text.TextCodec;
import docsan.text.Units;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Pass 1 (PLAN.md 2.3 step 5, 3a): every checkable token of every layer of the input, in every reading
 * {@link LayerWalker} applies, as {@link Units#addTokens} produces them (words after NFC and lower-casing,
 * pair-script pairs, digit runs of six or more), and the legacy charsets the input is read in. The token set is the
 * scramble engine's avoid set and the self-check's reference (2.8).
 *
 * <p>The set is only looked up, never iterated, so its order cannot reach an output. Not thread-safe.
 */
public final class OriginalTokens implements LayerSink {
    private final Set<String> tokens = new HashSet<>();
    private final TreeMap<String, Charset> legacy = new TreeMap<>();
    private final List<String> scratch = new ArrayList<>();
    private TextCodec.Encoding encoding;

    /** Walks {@code input} and collects. */
    public static OriginalTokens collect(Blob input, LayerWalker walker, Budget budget) throws SanitizeException, IOException {
        OriginalTokens t = new OriginalTokens();
        t.encoding = walker.encodingOf(input);
        walker.walk(input, t, budget);
        return t;
    }

    /** The encoding the input was read in: pass 3 reads the output in it ({@link SelfLeakCheck}). Null if unknown. */
    public TextCodec.Encoding encoding() {
        return encoding;
    }

    /** The tokens of one piece that count for its kind ({@link LayerKind#minTokenLength}). */
    static void tokens(CharSequence piece, LayerKind kind, List<String> scratch, Consumer<String> out) {
        scratch.clear();
        Units.addTokens(piece, scratch);
        int min = kind.minTokenLength();
        for (String t : scratch) {
            if (min == 0 || t.codePointCount(0, t.length()) >= min) {
                out.accept(t);
            }
        }
    }

    @Override
    public void text(CharSequence decoded, LayerKind kind, int partIndex, long offset) {
        tokens(decoded, kind, scratch, tokens::add);
    }

    @Override
    public void legacy(Charset cs) {
        legacy.put(cs.name(), cs);
    }

    /** Distinct tokens ({@code self_leak_check.original_tokens}). */
    public int size() {
        return tokens.size();
    }

    public boolean contains(String token) {
        return tokens.contains(token);
    }

    /** Whether any checkable token of {@code s} is an original token. */
    public boolean hitBy(CharSequence s) {
        List<String> found = new ArrayList<>(4);
        Units.addTokens(s, found);
        for (String t : found) {
            if (tokens.contains(t)) {
                return true;
            }
        }
        return false;
    }

    /** The scramble engine's avoid set (a copy). */
    public AvoidSet avoidSet() {
        return AvoidSet.of(tokens);
    }

    /** Legacy charsets the input's parts are read in, by name: the engine's {@code restrictTo}. */
    public Set<Charset> legacyCharsets() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(legacy.values()));
    }

    /** The tokens of values kept on purpose (allowlist entries, keep rules): what the self-check lets survive. */
    public static Set<String> tokensOf(Iterable<? extends CharSequence> values) {
        Set<String> out = new HashSet<>();
        for (CharSequence v : values) {
            Units.addTokens(v, out);
        }
        return out;
    }
}

package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.core.ExitCode;
import docsan.log.LogCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.TokenSet;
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
    /**
     * Heap pass 1's token set may take (review M1-5-a2 finding 1), by {@link TokenSet#estimatedBytes}: room for
     * about 3M distinct words or 16M distinct pair-script pairs. Beyond it the run ends with exit 8 at once, instead
     * of thrashing towards an out-of-memory error. Measured at -Xmx1g: see PLAN.md 3f.
     */
    public static final long MAX_TOKEN_BYTES = 320L * 1024 * 1024;

    private final TokenSet tokens = new TokenSet();
    private final long maxTokenBytes;
    private final TreeMap<String, Charset> legacy = new TreeMap<>();
    private final List<String> scratch = new ArrayList<>();
    private TextCodec.Encoding encoding;

    private OriginalTokens(long maxTokenBytes) {
        this.maxTokenBytes = maxTokenBytes;
    }

    /** Walks {@code input} and collects. Exit 8 when the token set outgrows {@link #MAX_TOKEN_BYTES}. */
    public static OriginalTokens collect(Blob input, LayerWalker walker, Budget budget) throws SanitizeException, IOException {
        return collect(input, walker, budget, MAX_TOKEN_BYTES);
    }

    /** With another token bound, for tests. */
    static OriginalTokens collect(Blob input, LayerWalker walker, Budget budget, long maxTokenBytes)
            throws SanitizeException, IOException {
        OriginalTokens t = new OriginalTokens(maxTokenBytes);
        t.encoding = walker.encodingOf(input);
        try {
            walker.walk(input, t, budget);
        } catch (TooMany e) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOKENS);
        }
        return t;
    }

    /** Thrown out of {@link #text}, whose interface declares no checked exception; carries nothing. */
    private static final class TooMany extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooMany() {
            super(null, null, false, false);
        }
    }

    /** The encoding the input was read in: pass 3 reads the output in it ({@link SelfLeakCheck}). Null if unknown. */
    public TextCodec.Encoding encoding() {
        return encoding;
    }

    /**
     * The tokens of one piece that count for its kind ({@link LayerKind#minTokenLength}), in the piece as it reads and
     * in its {@link SymbolReading} (text spelled in symbols the scramble copies; review M1-5-a finding 1).
     */
    static void tokens(CharSequence piece, LayerKind kind, List<String> scratch, Consumer<String> out) {
        scratch.clear();
        Units.addTokens(piece, scratch);
        String folded = SymbolReading.of(piece);
        if (folded != null) {
            Units.addTokens(folded, scratch);
        }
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
        if (tokens.estimatedBytes() > maxTokenBytes) {
            throw new TooMany();
        }
    }

    @Override
    public void legacy(Charset cs) {
        legacy.put(cs.name(), cs);
    }

    /** Cut points by unit (review M6-4): see {@link LayerSink#cut}. Only looked up, never iterated for output. */
    private final java.util.Map<String, java.util.TreeSet<Integer>> cuts = new java.util.HashMap<>();
    private long cutCount;

    @Override
    public void cut(String unit, int offset) {
        if (cuts.computeIfAbsent(unit, u -> new java.util.TreeSet<>()).add(offset) && ++cutCount > MAX_CUTS) {
            throw new TooMany();
        }
    }

    /** Positions that must change, by unit (H-4a): see {@link LayerSink#differ}. */
    private final java.util.Map<String, java.util.TreeSet<Integer>> differs = new java.util.HashMap<>();
    private long differCount;

    @Override
    public void differ(String unit, int offset) {
        if (differs.computeIfAbsent(unit, u -> new java.util.TreeSet<>()).add(offset) && ++differCount > MAX_CUTS) {
            throw new TooMany();
        }
    }

    /** The positions of every unit that must change, for {@code ScrambleEngine#differs}. */
    public java.util.Map<String, int[]> differs() {
        java.util.Map<String, int[]> out = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, java.util.TreeSet<Integer>> e : differs.entrySet()) {
            out.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
        }
        return out;
    }

    /** Most cut points kept (each is a line break inside a word of a wrapped payload); exit 8 beyond. */
    static final long MAX_CUTS = 4L << 20;

    /** The cut points of every unit, for {@code ScrambleEngine#cuts}. */
    public java.util.Map<String, int[]> cuts() {
        java.util.Map<String, int[]> out = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, java.util.TreeSet<Integer>> e : cuts.entrySet()) {
            out.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
        }
        return out;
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

    /** The scramble engine's avoid set: a read-only view, so pass 1 must be finished (it is, once collected). */
    public AvoidSet avoidSet() {
        return AvoidSet.view(tokens);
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

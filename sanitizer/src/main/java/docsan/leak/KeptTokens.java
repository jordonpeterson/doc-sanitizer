package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.text.Units;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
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
    private final Set<String> generated = new HashSet<>();
    /** Constant tokens of placeholders: consulted only inside generated members. */
    private final Set<String> generatedTokens = new HashSet<>();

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

    /**
     * Records the tokens of six or more code points pass 3 finds in {@code b}, read as {@code walker} reads it, as
     * kept inside generated placeholders only (M3-4, review M3-4-a2 finding 2): {@code b} is the constant bytes the
     * tool writes in a placeholder (format signatures, the JPEG tables, a GIF run), which the input's own images
     * hold too. They are never consulted outside a {@link LayerKind#GENERATED} member ({@link #testGenerated}), and
     * shorter tokens are not kept at all, since such a member counts none. Counts one kept value for {@code kind}.
     */
    public void keepGenerated(Blob b, LayerWalker walker, Budget budget, String kind)
            throws SanitizeException, IOException {
        java.util.List<String> scratch = new ArrayList<>();
        walker.walk(b, new LayerSink() {
            @Override
            public void text(CharSequence decoded, LayerKind k, int partIndex, long offset) {
                OriginalTokens.tokens(decoded, LayerKind.GENERATED, scratch, generatedTokens::add);
            }

            @Override
            public void legacy(Charset cs) {
            }
        }, budget);
        counts.merge(kind, 1L, Long::sum);
    }

    /**
     * Records {@code b} as a binary placeholder the tool generated from canonical facts (added in review M3-4-a):
     * pass 3 reads an output member with exactly these bytes as the gate reads any binary layer
     * ({@link LayerKind#GENERATED}: tokens of six or more). Nothing is kept by this; its tokens are still checked.
     */
    public void generated(Blob b) throws IOException {
        try (java.io.InputStream in = b.open()) {
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) {
                sha.update(buf, 0, n);
            }
            generated.add(java.util.HexFormat.of().formatHex(sha.digest()));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }

    /** Whether {@code token} is a constant of a placeholder ({@link #keepGenerated}): for generated members only. */
    public boolean testGenerated(String token) {
        return generatedTokens.contains(token);
    }

    /** Whether {@code sha256Hex} is the digest of a generated placeholder ({@link #generated}). */
    public boolean isGenerated(String sha256Hex) {
        return generated.contains(sha256Hex);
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

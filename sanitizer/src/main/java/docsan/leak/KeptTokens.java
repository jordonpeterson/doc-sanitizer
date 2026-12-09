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
import java.util.List;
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
    /** Base64 runs written and not yet placed ({@link #encoded}, {@link #place}). */
    private final List<String> pending = new ArrayList<>();
    /** Placed runs by the digest of the document they stand in. Only looked up. */
    private final java.util.Map<String, List<Span>> blanks = new java.util.HashMap<>();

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

    /** A byte span of a layer to blank for its token readings (pass 3): offset, length, code-unit size, byte order. */
    public record Span(int offset, int length, int unit, boolean little) {
    }

    /**
     * Records {@code run}, a maximal run of base64 characters the tool just wrote as the encoding of a payload it
     * sanitized (review M6-4: the body of a {@code data:} URL, {@code docsan.url.DataUri}), when a leak checker would
     * blank it before reading words: {@value Decoders#BLOB_MIN_RUN} characters or more, mixing cases and digits as
     * {@link Decoders#blankBlobs} requires (gate {@code leak._blank_blobs}). It waits until the document it stands in
     * is finished ({@link #place}), which fixes where it is. Shorter or plainer runs are read as words, as the gate
     * reads them. Nothing is kept by this.
     */
    public void encoded(CharSequence run) {
        if (Decoders.blob(run)) {
            pending.add(run.toString());
        }
    }

    /** A character of a base64 run as runs are cut for blanking: both alphabets and the padding. */
    static boolean blobChar(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/'
                || c == '=' || c == '_' || c == '-';
    }

    /** Where runs recorded from now on start: what a document passes to {@link #place} when it is finished. */
    public int mark() {
        return pending.size();
    }

    /**
     * The document {@code doc} is finished: each run recorded since {@code mark}, in order, is located in it (written in
     * code units of {@code unit} bytes, UTF-16 in the given byte order when 2), and its exact byte span is recorded
     * under the document's SHA-256, which is the digest pass 3 meets the document by, as a part or as a decoded
     * payload. A run that is not found is not recorded (pass 3 then reads its words).
     */
    public void place(byte[] doc, int mark, int unit, boolean little) {
        if (pending.size() <= mark) {
            return;
        }
        List<Span> spans = new ArrayList<>();
        int from = 0;
        for (String run : pending.subList(mark, pending.size())) {
            byte[] r = new byte[run.length() * unit];
            for (int i = 0; i < run.length(); i++) {
                r[i * unit + (unit == 2 && !little ? 1 : 0)] = (byte) run.charAt(i);
            }
            int at = indexOf(doc, r, from);
            if (at >= 0) {
                spans.add(new Span(at, r.length, unit, little));
                from = at + r.length;
            }
        }
        if (unit == 2) {
            // Review M6-4-c F2: pass 3 decodes a UTF-16 document to UTF-8 and reads the data: URLs there; the runs are
            // placed in that layer too, so it is blanked for words and its payloads are still decoded.
            byte[] wide = Decoders.utf16(doc);
            if (wide != null) {
                List<Span> w = new ArrayList<>();
                int at = 0;
                for (String run : pending.subList(mark, pending.size())) {
                    int p = indexOf(wide, run.getBytes(java.nio.charset.StandardCharsets.US_ASCII), at);
                    if (p >= 0) {
                        w.add(new Span(p, run.length(), 1, true));
                        at = p + run.length();
                    }
                }
                if (!w.isEmpty()) {
                    blanks.computeIfAbsent(digest(wide), k -> new ArrayList<>()).addAll(w);
                }
            }
        }
        pending.subList(mark, pending.size()).clear();
        if (!spans.isEmpty()) {
            blanks.computeIfAbsent(digest(doc), k -> new ArrayList<>()).addAll(spans);
        }
    }

    /** The spans recorded for the layer whose SHA-256 is {@code sha256Hex}; null when none. */
    public List<Span> blanks(String sha256Hex) {
        return blanks.get(sha256Hex);
    }

    /** {@code d} with every span replaced by spaces of its code-unit size. */
    static byte[] blank(byte[] d, List<Span> spans) {
        byte[] t = d.clone();
        for (Span s : spans) {
            if (s.offset() < 0 || s.offset() + s.length() > t.length) {
                continue;
            }
            for (int i = s.offset(); i < s.offset() + s.length(); i += s.unit()) {
                if (s.unit() == 2) {
                    t[i] = s.little() ? (byte) ' ' : 0;
                    t[i + 1] = s.little() ? 0 : (byte) ' ';
                } else {
                    t[i] = ' ';
                }
            }
        }
        return t;
    }

    private static int indexOf(byte[] hay, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static String digest(byte[] b) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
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

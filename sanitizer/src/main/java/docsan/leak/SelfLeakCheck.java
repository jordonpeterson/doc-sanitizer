package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.report.ReportBuilder;
import docsan.scramble.RunKey;
import docsan.scramble.UserLists;
import docsan.text.Uni;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pass 3 (PLAN.md 2.3 step 7, 2.8): walks the finished output with the same {@link LayerWalker} as pass 1 and
 * looks for what must not be there.
 *
 * <ul>
 *   <li>{@code survivors = (output tokens ∩ original tokens) − kept tokens}, where kept tokens are those of values a
 *       keep rule or the user's allowlist kept on purpose. Tokens of {@link LayerKind#BINARY_RUNS} pieces count from
 *       six code points on both sides, as in pass 1.</li>
 *   <li>Every deny-list entry, searched as a substring of every piece after {@link Uni#norm}; kept or not.</li>
 *   <li>Outputs the scramble engine counted as exhausted ({@code ScrambleEngine.exhausted()}): a unit whose every
 *       draw held an input token or a deny-list entry. Such an output holds one by definition, so the run fails
 *       even when the walk does not locate it.</li>
 * </ul>
 * Any of them ends the run with exit 7. The report gets the number of original tokens, the number of survivors,
 * and for each surviving token its first location: part index, byte offset (see {@link LayerSink#text}) and a
 * token id, the first 16 hex digits of an HMAC of the token under the run key. Never the token. An id is re-drawn
 * if it happens to hold an original token itself (CONTRACT C10).
 *
 * <p>What it cannot catch: a wrong keep rule (PLAN.md section 6 covers keep rules with tests). A green self-check is
 * no proof of anonymity.
 */
public final class SelfLeakCheck {
    /** Locations listed in the report at most; {@code survivors} counts them all. */
    public static final int MAX_LOCATIONS = 64;
    private static final byte[] ID_DOMAIN = "docsan token id".getBytes(StandardCharsets.US_ASCII);

    /** One reported location. */
    public record Location(int partIndex, long offset, String tokenId) {
    }

    /** What the check found. */
    public record Result(long originalTokens, long found, long exhausted, List<Location> locations) {
        public Result {
            locations = List.copyOf(locations);
        }

        /** The report's {@code survivors}: tokens found, or the engine's count when that is larger. */
        public long survivors() {
            return Math.max(found, exhausted);
        }

        public boolean passed() {
            return survivors() == 0;
        }

        /**
         * Fills the report's {@code self_leak_check} block, then ends the run with exit 7
         * ({@link ExitCode#SELF_LEAK_CHECK_FAILED}) when anything survived.
         */
        public void applyTo(ReportBuilder report) throws SanitizeException {
            report.selfLeakCheck(originalTokens, survivors());
            for (Location l : locations) {
                report.selfLeakLocation(l.partIndex(), l.offset(), l.tokenId());
            }
            if (!passed()) {
                throw new SanitizeException(ExitCode.SELF_LEAK_CHECK_FAILED, LogCode.SELF_LEAK_SURVIVORS, found, exhausted);
            }
        }
    }

    private final OriginalTokens original;
    private final Predicate<String> kept;
    private final List<String> deny;
    private final RunKey key;

    /**
     * @param kept  tokens allowed to survive: those of values kept on purpose ({@link OriginalTokens#tokensOf})
     * @param lists the user's lists; their deny-list entries are searched for
     */
    public SelfLeakCheck(OriginalTokens original, Predicate<String> kept, UserLists lists, RunKey key) {
        this.original = original;
        this.kept = kept;
        this.deny = lists.denyNormalized();
        this.key = key;
    }

    /**
     * Walks {@code output} and returns what survived. The output is read in the encoding pass 1 found for the input
     * (the one the handler wrote), not in one detected afresh: a scrambled windows-1252 text can pass for Shift_JIS,
     * and a word copied through would then be read as kanji and missed.
     *
     * @param exhausted the scramble engine's {@code exhausted()} count for the run
     */
    public Result check(Blob output, LayerWalker walker, Budget budget, long exhausted) throws SanitizeException, IOException {
        Finder f = new Finder();
        LayerWalker w = kept instanceof KeptTokens k ? walker.withGenerated(k::isGenerated).withBlanks(k::blanks) : walker;
        w.pinnedTo(original.encoding()).walk(output, f, budget);
        return new Result(original.size(), f.distinct.size(), exhausted, f.locations);
    }

    /** The sink of pass 3. */
    private final class Finder implements LayerSink {
        final Set<String> distinct = new HashSet<>();
        final List<Location> locations = new ArrayList<>();
        private final List<String> scratch = new ArrayList<>();

        @Override
        public void text(CharSequence decoded, LayerKind kind, int partIndex, long offset) {
            // Review M4-1-a finding 1, as amended in M4-1-a2: a raw reading of markup decodes the well-formed
            // references in element text and attribute values in place, where the gate decodes them; everything
            // else (plain text, comments, CDATA, instructions) is read raw, as the gate reads it (MarkupReading).
            CharSequence read = kind == LayerKind.RAW ? MarkupReading.of(decoded) : decoded;
            OriginalTokens.tokens(read, kind, scratch, t -> {
                // A placeholder's constants count as kept inside generated members only (review M3-4-a2).
                boolean ok = kept.test(t) || kind == LayerKind.GENERATED && kept instanceof KeptTokens k
                        && k.testGenerated(t);
                if (original.contains(t) && !ok) {
                    found("t" + t, t, partIndex, offset);
                }
            });
            if (!deny.isEmpty()) {
                String norm = Uni.norm(decoded);
                for (String d : deny) {
                    if (norm.contains(d)) {
                        found("d" + d, d, partIndex, offset);
                    }
                }
            }
        }

        private void found(String what, String token, int partIndex, long offset) {
            if (distinct.add(what) && locations.size() < MAX_LOCATIONS) {
                locations.add(new Location(partIndex, offset, tokenId(token)));
            }
        }

        @Override
        public void legacy(Charset cs) {
            // the output's charsets are the input's; nothing to check
        }
    }

    /** First 16 hex digits of {@code HMAC(run key, domain ‖ attempt ‖ token)}, re-drawn while it holds an original token. */
    String tokenId(String token) {
        byte[] t = token.getBytes(StandardCharsets.UTF_8);
        String id = null;
        for (int attempt = 0; attempt < 256; attempt++) {
            ByteArrayOutputStream m = new ByteArrayOutputStream(ID_DOMAIN.length + 2 + t.length);
            m.writeBytes(ID_DOMAIN);
            m.write(0);
            m.write(attempt);
            m.writeBytes(t);
            id = HexFormat.of().formatHex(key.mac(m.toByteArray()), 0, 8);
            if (!original.hitBy(id)) {
                return id;
            }
        }
        return id;
    }
}

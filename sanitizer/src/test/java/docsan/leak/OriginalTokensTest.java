package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Random;

/** Review M1-5-a2 finding 1: pass 1's token set is compact for pairs and bounded, failing fast with exit 8. */
public class OriginalTokensTest {
    private static String kanji(int count, long seed) {
        Random r = new Random(seed);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < count; i++) {
            b.appendCodePoint(0x4E00 + r.nextInt(0x5000));
            if (i % 40 == 39) {
                b.append("。\n");
            }
        }
        return b.toString();
    }

    @Test
    public void pairsAndWordsAreFound() throws Exception {
        String text = kanji(2000, 1) + " quillborne 4471902 あいう\n";
        OriginalTokens t = OriginalTokens.collect(Blob.of(text.getBytes(StandardCharsets.UTF_8)),
                new LayerWalker(false), Budget.unlimited());
        Check.isTrue(t.contains(text.substring(0, 2)), "first pair");
        Check.isTrue(t.contains("あい") && t.contains("いう"), "kana pairs");
        Check.isFalse(t.contains("うあ"), "a pair not in the text");
        Check.isTrue(t.contains("quillborne") && t.contains("4471902"), "word and number");
        Check.isTrue(t.avoidSet().hitBy("x" + text.substring(10, 12)), "avoid set sees pairs");
        Check.isTrue(t.size() > 1900, "counted: " + t.size());
    }

    /** A pair costs a fraction of a word: 200,000 distinct pairs fit where 200,000 words would not. */
    @Test
    public void pairsAreStoredCompactly() throws Exception {
        String text = kanji(200_000, 2);
        OriginalTokens t = OriginalTokens.collect(Blob.of(text.getBytes(StandardCharsets.UTF_8)),
                new LayerWalker(false), Budget.unlimited(), 8L * 1024 * 1024);
        Check.isTrue(t.size() > 190_000, "pairs counted: " + t.size());
    }

    @Test
    public void tooManyTokensEndsWithExitEightAtOnce() {
        String text = kanji(200_000, 3);
        long start = System.nanoTime();
        SanitizeException e = Check.fails(SanitizeException.class, () -> OriginalTokens.collect(
                Blob.of(text.getBytes(StandardCharsets.UTF_8)), new LayerWalker(false), Budget.unlimited(), 512 * 1024),
                "refused");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(LogCode.LIMIT_TOKENS, e.reason(), "reason");
        Check.isTrue(System.nanoTime() - start < 5_000_000_000L, "fast");
        StringBuilder words = new StringBuilder();
        Random r = new Random(4);
        for (int i = 0; i < 60_000; i++) {
            for (int k = 0; k < 8; k++) {
                words.append((char) ('a' + r.nextInt(26)));
            }
            words.append(i % 12 == 11 ? '\n' : ' ');
        }
        e = Check.fails(SanitizeException.class, () -> OriginalTokens.collect(
                Blob.of(words.toString().getBytes(StandardCharsets.US_ASCII)), new LayerWalker(false),
                Budget.unlimited(), 512 * 1024), "words refused");
        Check.eq(LogCode.LIMIT_TOKENS, e.reason(), "words reason");
    }
}

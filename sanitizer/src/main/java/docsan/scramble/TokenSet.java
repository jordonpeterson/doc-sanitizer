package docsan.scramble;

import docsan.text.Uni;

import java.util.HashSet;

/**
 * A set of checkable tokens as {@code Units.addTokens} gives them, stored compactly (review M1-5-a2 finding 1): a
 * pair-script pair (two pair-script letters) as one {@code long} in an open-addressing table, about 16 bytes; any
 * other token as a {@code String} in a {@link HashSet}, about 100 bytes. A Japanese or Chinese text holds millions of
 * distinct pairs; as strings they ran a 16 MiB Shift_JIS text out of a 1 GiB heap. Only looked up, never iterated,
 * so its order cannot reach an output. Not thread-safe.
 */
public final class TokenSet {
    /** Bytes counted per word token and per slot of the pair table (for {@link #estimatedBytes}). */
    static final long WORD_BYTES = 112;
    static final long SLOT_BYTES = 8;
    private static final long EMPTY = 0;

    private final HashSet<String> words = new HashSet<>();
    private long[] pairs = new long[1024];
    private int pairCount;

    /** The pair as a long, or -1 when {@code token} is not exactly two pair-script letters. */
    static long pairKey(String token) {
        int n = token.length();
        if (n < 2 || n > 4) {
            return -1;
        }
        int a = token.codePointAt(0);
        int la = Character.charCount(a);
        if (la >= n) {
            return -1;
        }
        int b = token.codePointAt(la);
        if (la + Character.charCount(b) != n || Uni.cls(a) != Uni.Cls.PAIR_LETTER || Uni.cls(b) != Uni.Cls.PAIR_LETTER) {
            return -1;
        }
        return ((long) a << 21) | b;   // both below 2^21, never 0
    }

    /** Adds a token; true if it was new. */
    public boolean add(String token) {
        long k = pairKey(token);
        if (k < 0) {
            return words.add(token);
        }
        if ((pairCount + 1) * 2L > pairs.length) {
            grow();
        }
        if (insert(pairs, k)) {
            pairCount++;
            return true;
        }
        return false;
    }

    public boolean contains(String token) {
        long k = pairKey(token);
        if (k < 0) {
            return words.contains(token);
        }
        int mask = pairs.length - 1;
        for (int i = slot(k, mask); ; i = (i + 1) & mask) {
            long v = pairs[i];
            if (v == EMPTY) {
                return false;
            }
            if (v == k) {
                return true;
            }
        }
    }

    public int size() {
        return words.size() + pairCount;
    }

    /** Heap held, roughly: what pass 1 bounds ({@code OriginalTokens}). */
    public long estimatedBytes() {
        return words.size() * WORD_BYTES + (long) pairs.length * SLOT_BYTES;
    }

    private static int slot(long k, int mask) {
        long h = k * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32)) & mask;
    }

    private static boolean insert(long[] table, long k) {
        int mask = table.length - 1;
        for (int i = slot(k, mask); ; i = (i + 1) & mask) {
            long v = table[i];
            if (v == EMPTY) {
                table[i] = k;
                return true;
            }
            if (v == k) {
                return false;
            }
        }
    }

    private void grow() {
        long[] next = new long[pairs.length * 2];
        for (long v : pairs) {
            if (v != EMPTY) {
                insert(next, v);
            }
        }
        pairs = next;
    }
}

package docsan.scramble;

import docsan.text.TextCodec;
import docsan.text.Uni;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a letter or digit may become (CONTRACT 1.7, PLAN.md 3c).
 *
 * <p><b>Letters.</b> A letter is replaced by a letter with the same general category, the same pool word and the
 * same Unicode block. The pool word is the first word of the Unicode name ({@link Uni#nameWord}) with one
 * exception: Tangut ideographs form their own word, because the gate's Python has no name for them ({@code UNKNOWN})
 * while the JDK calls them {@code TANGUT} like the Tangut components (gate-issues/009). Keeping ideographs and
 * components apart keeps the mask equal on both sides. When a block pool has fewer than {@value #MIN_BLOCK_POOL}
 * members, the pool widens to every block (same category and pool word); with fewer than {@value #MIN_POOL}
 * members the letter stays as it is (the {@code µ} case).
 *
 * <p>The block restriction keeps the UTF-8 and UTF-16 length of every character, because no block straddles
 * U+0080, U+0800 or U+10000.
 *
 * <p><b>Digits.</b> A digit is replaced by a digit with the same zero (its block of ten). A leading digit draws
 * from the non-zero digits only; a leading zero is never replaced (the engine copies it).
 *
 * <p><b>Charsets.</b> An instance restricted to legacy charsets filters a character's pool by those of the charsets
 * that can encode the character itself: the replacement is then encodable wherever the original was, so the same
 * unit can map to the same output in a legacy member and a UTF-8 one. A charset that cannot encode the character
 * cannot hold it either, so it does not restrict it. The size rules above are applied after filtering. A character
 * whose filtered pool is too small has no encodable same-class alternative and stays as it is (CONTRACT 1.7; review
 * M1-5-a finding 4: U+02C6 under windows-1252; U+02D0, U+207F, U+2113 under EUC-KR; U+30FE under Big5). Until then
 * the unfiltered pool was used and the encoder refused the result with exit 70. A kept letter inside a longer unit
 * does not keep the unit: its other letters are drawn as usual.
 *
 * <p>Base pools (unfiltered) are computed once per JVM and cached; filtered pools and their ids belong to one
 * instance, which belongs to one engine.
 */
final class Pools {
    static final int MIN_BLOCK_POOL = 8;
    static final int MIN_POOL = 2;

    /** Pool word of Tangut ideographs; never a word of a Unicode name (it has a slash). */
    static final String TANGUT_IDEOGRAPH = "TANGUT/IDEOGRAPH";

    /** A set of code points one position may draw from. {@code id} is unique within one {@link Pools}. */
    static final class Pool {
        final int id;
        final int[] cps;

        Pool(int id, int[] cps) {
            this.id = id;
            this.cps = cps;
        }

        int size() {
            return cps.length;
        }

        int pick(int random) {
            return cps[Math.floorMod(random, cps.length)];
        }
    }

    private static final ConcurrentHashMap<String, int[]> BLOCK_POOLS = new ConcurrentHashMap<>();

    /** One per restricting charset; "can hold" is {@link TextCodec.Strict#canHold}, the encoder's own test. */
    private final List<TextCodec.Strict> encoders;
    /** base pool, then mask of applicable encoders, to the filtered pool */
    private final Map<int[], Map<Integer, Pool>> filtered = new IdentityHashMap<>();
    private final Map<Integer, Pool> letterCache = new HashMap<>();
    private final Map<Long, Pool> digitCache = new HashMap<>();
    private int nextId = 1;

    /** Pools restricted by the charsets in {@code restrict} (empty: no restriction). */
    Pools(Set<Charset> restrict) {
        List<TextCodec.Strict> e = new ArrayList<>();
        restrict.stream().sorted().forEach(cs -> e.add(new TextCodec.Strict(cs)));
        if (e.size() > 30) {
            throw new IllegalArgumentException("too many charsets");
        }
        this.encoders = List.copyOf(e);
    }

    /** The pool for a letter, or null when the letter has no alternative of its class. */
    Pool letter(int cp) {
        Pool p = letterCache.get(cp);
        if (p == null && !letterCache.containsKey(cp)) {
            int mask = applicable(cp);
            p = sized(cp, mask);
            letterCache.put(cp, p);
        }
        return p;
    }

    private Pool sized(int cp, int mask) {
        Pool p = filter(blockPool(cp), mask);
        if (p.size() < MIN_BLOCK_POOL) {
            p = filter(wordPool(cp), mask);
        }
        return p.size() < MIN_POOL ? null : p;
    }

    /** The pool for a decimal digit, non-zero digits only if {@code nonZero}; null when the digit must stay. */
    Pool digit(int cp, boolean nonZero) {
        int base = Uni.digitBase(cp);
        if (base < 0) {
            throw new IllegalArgumentException("not a decimal digit");
        }
        int mask = applicable(cp);
        long key = ((long) cp << 1) | (nonZero ? 1 : 0);
        Pool p = digitCache.get(key);
        if (p == null && !digitCache.containsKey(key)) {
            int[] block = digitBlock(base, nonZero);
            p = filter(block, mask);
            if (p.size() < MIN_POOL) {
                p = null;
            }
            digitCache.put(key, p);
        }
        return p;
    }

    /**
     * Bit i set when charset i can hold {@code cp}: it encodes strictly and decodes back to the same code point
     * (changed in the M1-3 review: {@code canEncode} accepts one-way mappings such as U+3094 in windows-31j, which
     * the text encoder then refuses).
     */
    private int applicable(int cp) {
        int mask = 0;
        if (!encoders.isEmpty()) {
            for (int i = 0; i < encoders.size(); i++) {
                if (encoders.get(i).canHold(cp)) {
                    mask |= 1 << i;
                }
            }
        }
        return mask;
    }

    private Pool filter(int[] base, int mask) {
        Map<Integer, Pool> byMask = filtered.computeIfAbsent(base, b -> new HashMap<>());
        Pool p = byMask.get(mask);
        if (p == null) {
            int[] keep = base;
            if (mask != 0) {
                int n = 0;
                int[] tmp = new int[base.length];
                for (int cp : base) {
                    if ((applicable(cp) & mask) == mask) {
                        tmp[n++] = cp;
                    }
                }
                keep = Arrays.copyOf(tmp, n);
            }
            p = new Pool(nextId++, keep);
            byMask.put(mask, p);
        }
        return p;
    }

    // ---- base pools, shared by every instance --------------------------------------------------------------

    /** The word a letter's pool is keyed by: the name word, with Tangut ideographs apart (gate-issues/009). */
    static String poolWord(int cp) {
        Character.UnicodeBlock b = Character.UnicodeBlock.of(cp);
        if (b == Character.UnicodeBlock.TANGUT || b == Character.UnicodeBlock.TANGUT_SUPPLEMENT) {
            return TANGUT_IDEOGRAPH;
        }
        return Uni.nameWord(cp);
    }

    private static boolean sameClass(int cp, int type, String word) {
        return Character.getType(cp) == type && poolWord(cp).equals(word);
    }

    /** Letters of the same category and pool word in the block of {@code cp}, ascending. */
    static int[] blockPool(int cp) {
        if (!Uni.isLetter(cp)) {
            throw new IllegalArgumentException("not a letter");
        }
        int type = Character.getType(cp);
        String word = poolWord(cp);
        Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
        String key = type + "|" + word + "|" + block;
        int[] p = BLOCK_POOLS.get(key);
        if (p == null) {
            int lo = cp;
            while (lo > 0 && Character.UnicodeBlock.of(lo - 1) == block) {
                lo--;
            }
            int hi = cp;
            while (hi < Character.MAX_CODE_POINT && Character.UnicodeBlock.of(hi + 1) == block) {
                hi++;
            }
            int[] tmp = new int[hi - lo + 1];
            int n = 0;
            for (int c = lo; c <= hi; c++) {
                if (sameClass(c, type, word)) {
                    tmp[n++] = c;
                }
            }
            p = Arrays.copyOf(tmp, n);
            int[] prev = BLOCK_POOLS.putIfAbsent(key, p);
            if (prev != null) {
                p = prev;
            }
        }
        return p;
    }

    /** Letters of the same category and pool word anywhere, ascending. */
    static int[] wordPool(int cp) {
        if (!Uni.isLetter(cp)) {
            throw new IllegalArgumentException("not a letter");
        }
        int[] p = WordIndex.POOLS.get(Character.getType(cp) + "|" + poolWord(cp));
        if (p == null) {
            throw new IllegalStateException("letter missing from the word index");
        }
        return p;
    }

    /** Every letter of Unicode by category and pool word; built once, on first use (one pass, well under a second). */
    private static final class WordIndex {
        static final Map<String, int[]> POOLS = build();

        private static Map<String, int[]> build() {
            Map<String, int[]> tmp = new HashMap<>();
            Map<String, Integer> fill = new HashMap<>();
            for (int c = 0; c <= Character.MAX_CODE_POINT; c++) {
                if (!Uni.isLetter(c)) {
                    continue;
                }
                String key = Character.getType(c) + "|" + poolWord(c);
                int[] a = tmp.get(key);
                int n = fill.getOrDefault(key, 0);
                if (a == null) {
                    a = new int[8];
                } else if (n == a.length) {
                    a = Arrays.copyOf(a, n * 2);
                }
                a[n] = c;
                tmp.put(key, a);
                fill.put(key, n + 1);
            }
            Map<String, int[]> out = new HashMap<>();
            for (Map.Entry<String, int[]> e : tmp.entrySet()) {
                out.put(e.getKey(), Arrays.copyOf(e.getValue(), fill.get(e.getKey())));
            }
            return Map.copyOf(out);
        }
    }

    private static final ConcurrentHashMap<Long, int[]> DIGIT_POOLS = new ConcurrentHashMap<>();

    /** The ten digits with zero {@code base} (or the nine non-zero ones), ascending. */
    static int[] digitBlock(int base, boolean nonZero) {
        long key = ((long) base << 1) | (nonZero ? 1 : 0);
        return DIGIT_POOLS.computeIfAbsent(key, k -> {
            int[] tmp = new int[10];
            int n = 0;
            for (int c = nonZero ? base + 1 : base; c <= base + 9; c++) {
                if (Uni.digitBase(c) == base) {
                    tmp[n++] = c;
                }
            }
            return Arrays.copyOf(tmp, n);
        });
    }
}

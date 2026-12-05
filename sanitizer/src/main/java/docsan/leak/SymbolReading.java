package docsan.leak;

import docsan.text.Uni;

import java.text.Normalizer;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A second reading of a piece for the self-check (review M1-5-a finding 1, gate-issues/016): text spelled in symbols
 * that CONTRACT 1.7 copies unchanged. Tag characters (U+E0020-E007E) read as the ASCII they shadow; a symbol whose
 * NFKC form holds exactly one letter or digit reads as that letter or digit (circled, parenthesized and squared
 * Latin, circled katakana, ...); a Braille cell of a letter of the English alphabet reads as that letter. Pass 1 and
 * pass 3 tokenize this reading too, so such text ends the run with exit 7 instead of passing silently.
 *
 * <p>Not folded: symbols whose NFKC form holds two or more letters or digits ({@code ™ ℡ ㍿ ㎡ Ⅻ}): fixed
 * abbreviations that cannot spell arbitrary text and would otherwise fail every run that keeps them. A folded
 * character from outside the enclosed-alphanumerics blocks whose NFKC form has other characters ({@code ㈱} is
 * {@code (株)}) reads with spaces around it, so it does not join its neighbours. The three RGI subdivision flags
 * (U+1F3F4, tag letters, U+E007F) are not read ({@link #flagEnd}).
 */
public final class SymbolReading {
    /** cp to its reading: a code point, KEEP, or SPACED | code point. */
    private static final ConcurrentHashMap<Integer, Integer> CACHE = new ConcurrentHashMap<>();
    private static final int KEEP = -1;
    private static final int WAVING_BLACK_FLAG = 0x1F3F4;
    private static final int CANCEL_TAG = 0xE007F;
    private static final String[] RGI_SUBDIVISIONS = {"gbeng", "gbsct", "gbwls"};
    private static final int SPACED = 1 << 30;
    /** Braille cells (dots as bits, U+2800 + bits) of the letters a-z, in Braille ASCII. */
    private static final int[] BRAILLE_LETTERS = {0x01, 0x03, 0x09, 0x19, 0x11, 0x0B, 0x1B, 0x13, 0x0A, 0x1A, 0x05,
        0x07, 0x0D, 0x1D, 0x15, 0x0F, 0x1F, 0x17, 0x0E, 0x1E, 0x25, 0x27, 0x3A, 0x2D, 0x3D, 0x35};
    private static final char[] BRAILLE = new char[256];

    static {
        for (int i = 0; i < BRAILLE_LETTERS.length; i++) {
            BRAILLE[BRAILLE_LETTERS[i]] = (char) ('a' + i);
        }
    }

    private SymbolReading() {
    }

    /** The folded reading of {@code s}, or null when nothing in it folds. */
    public static String of(CharSequence s) {
        StringBuilder b = null;
        int n = s.length();
        for (int i = 0; i < n; ) {
            int cp = Character.codePointAt(s, i);
            int len = Character.charCount(cp);
            if (cp == WAVING_BLACK_FLAG) {
                int end = flagEnd(s, i + len);
                if (end > 0) {
                    if (b != null) {
                        b.append(s, i, end);
                    }
                    i = end;
                    continue;
                }
            }
            int r = cp < 0xA0 ? KEEP : reading(cp);
            if (r != KEEP && b == null) {
                b = new StringBuilder(n + 16);
                b.append(s, 0, i);
            }
            if (b != null) {
                if (r == KEEP) {
                    b.appendCodePoint(cp);
                } else if ((r & SPACED) != 0) {
                    b.append(' ').appendCodePoint(r & ~SPACED).append(' ');
                } else {
                    b.appendCodePoint(r);
                }
            }
            i += len;
        }
        return b == null ? null : b.toString();
    }

    /**
     * Where the emoji tag sequence after U+1F3F4 ends when it is one of the RGI subdivision flags (England, Scotland,
     * Wales: tag letters {@code gbeng}, {@code gbsct}, {@code gbwls}, then U+E007F CANCEL TAG; UTS #51), else -1.
     * Those flags are emoji, not hidden text (review M1-5-a2 finding 2). Any other tag run, after a flag or not, is
     * still read as ASCII: a general UTS #51 tag spec would let six letters per flag through.
     */
    static int flagEnd(CharSequence s, int from) {
        for (String code : RGI_SUBDIVISIONS) {
            int i = from;
            boolean ok = true;
            for (int k = 0; k < code.length() && ok; k++) {
                ok = i < s.length() && Character.codePointAt(s, i) == 0xE0000 + code.charAt(k);
                i += 2;
            }
            if (ok && i < s.length() && Character.codePointAt(s, i) == CANCEL_TAG) {
                return i + 2;
            }
        }
        return -1;
    }

    private static int reading(int cp) {
        if (cp >= 0xE0000 && cp <= 0xE007F) {
            return cp >= 0xE0020 && cp <= 0xE007E ? cp - 0xE0000 : ' ';
        }
        if (cp >= 0x2800 && cp <= 0x28FF) {
            char c = BRAILLE[cp - 0x2800];
            return c == 0 ? ' ' : c;
        }
        if (Uni.isLetter(cp) || Uni.isMark(cp) || Uni.isDigit(cp)) {
            return KEEP;
        }
        Integer r = CACHE.get(cp);
        if (r == null) {
            r = compute(cp);
            CACHE.put(cp, r);
        }
        return r;
    }

    private static int compute(int cp) {
        String one = new String(Character.toChars(cp));
        String k = Normalizer.normalize(one, Normalizer.Form.NFKC);
        if (k.equals(one)) {
            return KEEP;
        }
        int found = KEEP;
        int count = 0;
        boolean other = false;
        for (int i = 0; i < k.length(); ) {
            int c = k.codePointAt(i);
            if (Uni.isLetter(c) || Uni.isDigit(c)) {
                found = c;
                count++;
            } else {
                other = true;
            }
            i += Character.charCount(c);
        }
        if (count != 1) {
            return KEEP;
        }
        boolean enclosed = (cp >= 0x2460 && cp <= 0x24FF) || (cp >= 0x1F100 && cp <= 0x1F1FF);
        return other && !enclosed ? found | SPACED : found;
    }
}

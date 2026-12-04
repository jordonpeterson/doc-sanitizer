package docsan.text;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Scramble units and checkable tokens (CONTRACT 1.7, PLAN.md 3c).
 *
 * <p><b>Unit.</b> A maximal run of letters together with the combining marks that follow them ({@link Kind#WORD}),
 * or a maximal run of decimal digits ({@link Kind#DIGITS}). A mark that does not follow a letter, and everything
 * that is neither letter, mark nor digit, belongs to no unit and is copied unchanged.
 *
 * <p><b>Tokens.</b> Within a word unit, letters of a pair script (CJK, Hiragana, Katakana, Hangul, Thai, Lao, Khmer,
 * Myanmar) and other letters form alternating segments; a mark stays in the segment of the letter before it.
 * A pair-script segment gives every two adjacent letters (marks skipped, not normalized). Another segment of
 * {@value #MIN_WORD} or more letters gives the segment itself after {@link Uni#norm}, unless it is spelled only
 * with {@code a}-{@code f} and is shorter than {@value #MIN_HEX_WORD} code points. A digit unit of
 * {@value #MIN_DIGIT_RUN} or more digits is a token as it stands.
 *
 * <p>Offsets are {@code char} indexes into the sequence; iteration is by code point.
 */
public final class Units {
    public static final int MIN_WORD = 3;
    public static final int MIN_DIGIT_RUN = 6;
    public static final int MIN_HEX_WORD = 6;

    public enum Kind {
        WORD("word"), DIGITS("digits");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** The name the tokenization vectors use. */
        public String label() {
            return label;
        }
    }

    /** One unit: {@code [start, end)} in chars. */
    public record Unit(int start, int end, Kind kind) {
        public String text(CharSequence s) {
            return s.subSequence(start, end).toString();
        }
    }

    /** Receives units in order, without a list being built. */
    public interface Sink {
        void unit(int start, int end, Kind kind);
    }

    private Units() {
    }

    /** Reports every unit of {@code s} to {@code sink}, in order. */
    public static void scan(CharSequence s, Sink sink) {
        int n = s.length();
        int i = 0;
        while (i < n) {
            int cp = Character.codePointAt(s, i);
            Uni.Cls c = Uni.cls(cp);
            if (c.isLetter()) {
                int j = i + Character.charCount(cp);
                while (j < n) {
                    int cq = Character.codePointAt(s, j);
                    Uni.Cls d = Uni.cls(cq);
                    if (!d.isLetter() && d != Uni.Cls.MARK) {
                        break;
                    }
                    j += Character.charCount(cq);
                }
                sink.unit(i, j, Kind.WORD);
                i = j;
            } else if (c == Uni.Cls.DIGIT) {
                int j = i + Character.charCount(cp);
                while (j < n) {
                    int cq = Character.codePointAt(s, j);
                    if (Uni.cls(cq) != Uni.Cls.DIGIT) {
                        break;
                    }
                    j += Character.charCount(cq);
                }
                sink.unit(i, j, Kind.DIGITS);
                i = j;
            } else {
                i += Character.charCount(cp);
            }
        }
    }

    /** Every unit of {@code s}, in order. */
    public static List<Unit> units(CharSequence s) {
        List<Unit> out = new ArrayList<>();
        scan(s, (a, b, k) -> out.add(new Unit(a, b, k)));
        return out;
    }

    /** The checkable tokens of {@code s}, sorted. */
    public static Set<String> tokens(CharSequence s) {
        Set<String> out = new TreeSet<>();
        addTokens(s, out);
        return out;
    }

    /** Adds the checkable tokens of {@code s} to {@code out}. */
    public static void addTokens(CharSequence s, Collection<String> out) {
        scan(s, (start, end, kind) -> {
            if (kind == Kind.DIGITS) {
                if (Character.codePointCount(s, start, end) >= MIN_DIGIT_RUN) {
                    out.add(s.subSequence(start, end).toString());
                }
            } else {
                wordTokens(s, start, end, out);
            }
        });
    }

    /** Splits a word unit into pair-script and other segments and adds each segment's tokens. */
    private static void wordTokens(CharSequence s, int start, int end, Collection<String> out) {
        int segStart = start;
        boolean segPair = Uni.cls(Character.codePointAt(s, start)) == Uni.Cls.PAIR_LETTER;
        int i = start;
        while (i < end) {
            int cp = Character.codePointAt(s, i);
            Uni.Cls c = Uni.cls(cp);
            if (c != Uni.Cls.MARK) {
                boolean pair = c == Uni.Cls.PAIR_LETTER;
                if (pair != segPair) {
                    segmentTokens(s, segStart, i, segPair, out);
                    segStart = i;
                    segPair = pair;
                }
            }
            i += Character.charCount(cp);
        }
        segmentTokens(s, segStart, end, segPair, out);
    }

    private static void segmentTokens(CharSequence s, int start, int end, boolean pair, Collection<String> out) {
        if (pair) {
            int prev = -1;
            for (int i = start; i < end; ) {
                int cp = Character.codePointAt(s, i);
                if (Uni.cls(cp) != Uni.Cls.MARK) {
                    if (prev >= 0) {
                        out.add(new StringBuilder(4).appendCodePoint(prev).appendCodePoint(cp).toString());
                    }
                    prev = cp;
                }
                i += Character.charCount(cp);
            }
            return;
        }
        int letters = 0;
        for (int i = start; i < end; ) {
            int cp = Character.codePointAt(s, i);
            if (Uni.cls(cp) != Uni.Cls.MARK) {
                letters++;
            }
            i += Character.charCount(cp);
        }
        if (letters < MIN_WORD) {
            return;
        }
        String word = Uni.norm(s.subSequence(start, end));
        if (checkable(word)) {
            out.add(word);
        }
    }

    /**
     * Whether a normalized word counts as a token: words spelled only with {@code a}-{@code f} look like pieces of
     * hex identifiers and count only from {@value #MIN_HEX_WORD} code points.
     */
    public static boolean checkable(String normalizedWord) {
        if (normalizedWord.codePointCount(0, normalizedWord.length()) >= MIN_HEX_WORD) {
            return true;
        }
        for (int i = 0; i < normalizedWord.length(); i++) {
            char c = normalizedWord.charAt(i);
            if (c < 'a' || c > 'f') {
                return true;
            }
        }
        return false;
    }
}

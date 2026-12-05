package docsan.scramble;

import docsan.text.Uni;

import java.util.regex.Pattern;

/**
 * Identifiers that link back to source systems (CONTRACT C9): regenerated in the same shape. The engine memoizes
 * them per shape and original, so every reference to one identifier gets the same new value.
 */
public final class Idents {
    private Idents() {
    }

    public enum Shape {
        /**
         * Hex digits ({@code w:rsidR}, {@code w14:paraId}, hashes). Each hex digit becomes a random hex digit, upper
         * case unless the original has a lower-case letter; every other character stays.
         */
        HEX,
        /**
         * A GUID, with or without braces. As {@link #HEX}, but the version digit and the variant digit stay, so the
         * result is still a GUID of the same version. A value that is not a GUID is treated as {@link #HEX}.
         */
        GUID,
        /** Decimal digits (numeric ids): each digit as in a digit run, leading zero or non-zero kept. */
        DECIMAL,
        /** Letters and digits of any script: each letter and digit as in a scramble unit; the rest stays. */
        ALNUM
    }

    private static final Pattern GUID = Pattern.compile(
            "\\{?[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}}?");

    static boolean hexDigit(int c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    private static final int[] UPPER_CPS = "0123456789ABCDEF".chars().toArray();
    private static final int[] LOWER_CPS = "0123456789abcdef".chars().toArray();

    /**
     * What each code point of {@code original} may become: an array of choices, or null where the character stays.
     * The engine draws from these and, when a draw cannot be made unique, walks them in order.
     */
    static int[][] choices(Shape shape, String original, Pools pools) {
        int n = original.codePointCount(0, original.length());
        int[][] out = new int[n][];
        int keepA = -1;
        int keepB = -1;
        if (shape == Shape.GUID && GUID.matcher(original).matches()) {
            int off = original.startsWith("{") ? 1 : 0;
            keepA = off + 14;
            keepB = off + 19;
        }
        boolean lower = original.chars().anyMatch(c -> c >= 'a' && c <= 'f');
        int prev = -1;
        int k = 0;
        for (int i = 0; i < original.length(); k++) {
            int cp = original.codePointAt(i);
            int[] c = null;
            switch (shape) {
                case HEX, GUID -> {
                    if (hexDigit(cp) && i != keepA && i != keepB) {
                        c = lower ? LOWER_CPS : UPPER_CPS;
                    }
                }
                case DECIMAL -> c = Uni.isDigit(cp) ? digit(cp, prev, pools) : null;
                case ALNUM -> {
                    if (Uni.isLetter(cp)) {
                        Pools.Pool p = pools.letter(cp);
                        c = p == null ? null : p.cps;
                    } else if (Uni.isDigit(cp)) {
                        c = digit(cp, prev, pools);
                    }
                }
                default -> throw new IllegalStateException();
            }
            out[k] = c;
            prev = cp;
            i += Character.charCount(cp);
        }
        return out;
    }

    /** A digit as in a digit run: a leading zero stays, a leading non-zero digit stays non-zero. */
    private static int[] digit(int cp, int prev, Pools pools) {
        boolean leading = prev < 0 || !Uni.isDigit(prev);
        if (leading && cp == Uni.digitBase(cp)) {
            return null;
        }
        Pools.Pool p = pools.digit(cp, leading);
        return p == null ? null : p.cps;
    }
}

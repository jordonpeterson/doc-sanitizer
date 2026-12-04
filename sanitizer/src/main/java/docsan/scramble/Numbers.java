package docsan.scramble;

/**
 * Numeric lexemes (CONTRACT 1.7 "Numbers", PLAN.md 3b). A number keeps its sign, digit count, decimal and grouping
 * positions and its whole exponent; the digit runs of the mantissa are scrambled as units, so the same digits map
 * the same way in a number and in running text (F7).
 */
public final class Numbers {
    private Numbers() {
    }

    /**
     * Where the exponent starts: the index of a trailing {@code e}/{@code E}, optional sign and ASCII digits that
     * follow a mantissa ending in a digit or a point; {@code s.length()} when there is none.
     */
    public static int exponentStart(CharSequence s) {
        int n = s.length();
        int i = n;
        while (i > 0 && s.charAt(i - 1) >= '0' && s.charAt(i - 1) <= '9') {
            i--;
        }
        if (i == n) {
            return n;
        }
        if (i > 0 && (s.charAt(i - 1) == '+' || s.charAt(i - 1) == '-')) {
            i--;
        }
        if (i < 2 || (s.charAt(i - 1) != 'e' && s.charAt(i - 1) != 'E')) {
            return n;
        }
        char before = s.charAt(i - 2);
        if (!(before >= '0' && before <= '9') && before != '.') {
            return n;
        }
        return i - 1;
    }
}

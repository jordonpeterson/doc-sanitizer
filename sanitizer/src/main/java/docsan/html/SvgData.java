package docsan.html;

import docsan.css.CssRewriter;
import docsan.scramble.ScrambleEngine;

import java.util.Map;

/**
 * SVG attribute values with a grammar of their own (M6-3; review M6-3-b F4): path data ({@code d}, SVG 2 section 9.3.9),
 * number lists ({@code points}, {@code viewBox}, {@code values}, {@code keyTimes}, {@code keySplines}, ...) and transform
 * lists ({@code transform}, {@code gradientTransform}, {@code patternTransform}, SVG 1.1 section 7.6). A value is kept
 * only when it matches its grammar exactly: the command letters (each a token of its own, followed by its arguments),
 * the transform names, separators, signs, points and exponent marks stay, every number goes through
 * {@link CssRewriter#number} (a bounded digit count is kept, a longer one has its digits scrambled), and beyond
 * {@link #MAX_KEPT} numbers in one value every number is scrambled. A value that does not match returns null: the
 * caller scrambles it whole as text, so no letter of a word survives because it happens to be a command letter.
 */
final class SvgData {
    /** How many numbers of one value may be kept (the rest are scrambled): 256, a few hundred path nodes at most. */
    static final int MAX_KEPT = 256;

    /** Arguments per path command (SVG 2, 9.3.9): the number of numbers in one repetition. */
    private static final Map<Character, Integer> ARGS = Map.ofEntries(Map.entry('M', 2), Map.entry('L', 2),
            Map.entry('T', 2), Map.entry('H', 1), Map.entry('V', 1), Map.entry('C', 6), Map.entry('S', 4),
            Map.entry('Q', 4), Map.entry('A', 7), Map.entry('Z', 0));
    /** Transform functions (SVG 1.1, 7.6) and how many arguments each takes. */
    private static final Map<String, int[]> TRANSFORMS = Map.of("matrix", new int[] {6}, "translate", new int[] {1, 2},
            "scale", new int[] {1, 2}, "rotate", new int[] {1, 3}, "skewX", new int[] {1}, "skewY", new int[] {1});

    private SvgData() {
    }

    /** The reading of one value: the output so far, the position, the numbers seen. */
    private static final class Reader {
        final String v;
        final CssRewriter css;
        final ScrambleEngine engine;
        final StringBuilder out;
        int i;
        int numbers;

        Reader(String v, CssRewriter css, ScrambleEngine engine) {
            this.v = v;
            this.css = css;
            this.engine = engine;
            this.out = new StringBuilder(v.length());
        }

        boolean end() {
            return i >= v.length();
        }

        char peek() {
            return v.charAt(i);
        }

        void wsp() {
            while (i < v.length() && white(v.charAt(i))) {
                out.append(v.charAt(i++));
            }
        }

        /** White space with at most one comma in it ({@code comma-wsp?}). */
        void commaWsp() {
            wsp();
            if (i < v.length() && v.charAt(i) == ',') {
                out.append(',');
                i++;
                wsp();
            }
        }

        boolean atNumber() {
            return numberEnd(v, i) > i;
        }

        boolean number() {
            int e = numberEnd(v, i);
            if (e == i) {
                return false;
            }
            String lexeme = v.substring(i, e);
            out.append(++numbers > MAX_KEPT ? engine.number(lexeme) : css.number(lexeme));
            i = e;
            return true;
        }

        boolean flag() {
            if (i < v.length() && (v.charAt(i) == '0' || v.charAt(i) == '1')) {
                out.append(v.charAt(i++));
                return true;
            }
            return false;
        }
    }

    /** The path data {@code v} rewritten, or null when it is not path data. */
    static String path(String v, CssRewriter css, ScrambleEngine engine) {
        Reader r = new Reader(v, css, engine);
        r.wsp();
        boolean first = true;
        while (!r.end()) {
            char c = r.peek();
            Integer n = ARGS.get(Character.toUpperCase(c));
            if (n == null || first && Character.toUpperCase(c) != 'M') {
                return null;
            }
            first = false;
            r.out.append(c);
            r.i++;
            r.wsp();
            if (n > 0) {
                boolean arc = Character.toUpperCase(c) == 'A';
                do {
                    for (int k = 0; k < n; k++) {
                        if (k > 0) {
                            r.commaWsp();
                        }
                        boolean ok = arc && (k == 3 || k == 4) ? r.flag() : r.number();
                        if (!ok) {
                            return null;
                        }
                    }
                    r.commaWsp();
                } while (!r.end() && r.atNumber());
            }
            r.wsp();
        }
        return r.out.toString();
    }

    /**
     * The number list {@code v} rewritten, or null when it holds anything but numbers and separators (white space,
     * commas, semicolons: {@code points}, {@code viewBox}, {@code values}, {@code keyTimes}, {@code keySplines} and the
     * filter number lists).
     */
    static String numbers(String v, CssRewriter css, ScrambleEngine engine) {
        Reader r = new Reader(v, css, engine);
        while (!r.end()) {
            char c = r.peek();
            if (white(c) || c == ',' || c == ';') {
                r.out.append(c);
                r.i++;
            } else if (!r.number()) {
                return null;
            }
        }
        return r.out.toString();
    }

    /** The transform list {@code v} rewritten, or null when it is not one. */
    static String transform(String v, CssRewriter css, ScrambleEngine engine) {
        Reader r = new Reader(v, css, engine);
        r.wsp();
        boolean first = true;
        while (!r.end()) {
            if (!first) {
                r.commaWsp();
                if (r.end()) {
                    return null;                                    // a trailing comma
                }
            }
            first = false;
            int s = r.i;
            while (r.i < v.length() && Character.isLetter(v.charAt(r.i))) {
                r.i++;
            }
            int[] counts = TRANSFORMS.get(v.substring(s, r.i));
            if (counts == null) {
                return null;
            }
            r.out.append(v, s, r.i);
            r.wsp();
            if (r.end() || r.peek() != '(') {
                return null;
            }
            r.out.append('(');
            r.i++;
            r.wsp();
            int got = 0;
            while (!r.end() && r.peek() != ')') {
                if (got > 0) {
                    r.commaWsp();
                }
                if (!r.number()) {
                    return null;
                }
                got++;
                r.wsp();
            }
            if (r.end()) {
                return null;
            }
            r.out.append(')');
            r.i++;
            boolean count = false;
            for (int c : counts) {
                count |= c == got;
            }
            if (!count) {
                return null;
            }
            r.wsp();
        }
        return r.out.toString();
    }

    private static boolean white(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    /** The end of the number that starts at {@code i} ({@code [+-]? (digits [. digits?] | . digits) ([eE] [+-]? digits)?}), or {@code i}. */
    private static int numberEnd(String v, int i) {
        int j = i;
        if (j < v.length() && (v.charAt(j) == '+' || v.charAt(j) == '-')) {
            j++;
        }
        int digits = 0;
        while (j < v.length() && isDigit(v.charAt(j))) {
            j++;
            digits++;
        }
        if (j < v.length() && v.charAt(j) == '.') {
            int k = j + 1;
            int frac = 0;
            while (k < v.length() && isDigit(v.charAt(k))) {
                k++;
                frac++;
            }
            if (digits > 0 || frac > 0) {
                j = k;
                digits += frac;
            }
        }
        if (digits == 0) {
            return i;
        }
        if (j < v.length() && (v.charAt(j) == 'e' || v.charAt(j) == 'E')) {
            int k = j + 1;
            if (k < v.length() && (v.charAt(k) == '+' || v.charAt(k) == '-')) {
                k++;
            }
            int e = k;
            while (k < v.length() && isDigit(v.charAt(k))) {
                k++;
            }
            if (k > e) {
                j = k;
            }
        }
        return j;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}

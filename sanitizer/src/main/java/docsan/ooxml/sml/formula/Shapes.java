package docsan.ooxml.sml.formula;

import docsan.text.Uni;

import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The shapes a word of a formula can have that make it something other than a name (ECMA-376 Part 1, 18.17.2 and
 * 18.17.4; work item M4-2): an A1 cell reference (a column up to {@code XFD} and a row up to 1048576), a column alone
 * (one side of {@code A:C}), an R1C1 reference ({@code R}, {@code C}, {@code R2C3}, {@code R[-1]C}; never kept in
 * a stored formula, which is A1, but never taken by a scrambled name either), a boolean, or a function name. Excel refuses a defined name of the first three shapes, and a sheet name of those shapes must be
 * quoted. A scrambled name must therefore not take a shape its original did not have, or a formula would read it as
 * something else: {@link #keeps} is the condition a name's draw is re-drawn under.
 */
public final class Shapes {
    /** The largest column (XFD) and row of a worksheet (ECMA-376 Part 1, 18.3.1.4 and 18.17.2.2). */
    public static final int MAX_COLUMN = 16384;
    public static final int MAX_ROW = 1048576;

    private static final Pattern CELL = Pattern.compile("\\$?([A-Za-z]{1,3})\\$?([0-9]{1,7})");
    private static final Pattern COLUMN = Pattern.compile("\\$?([A-Za-z]{1,3})");
    private static final Pattern ROW = Pattern.compile("\\$?([0-9]{1,7})");
    private static final Pattern R1C1 = Pattern.compile(
            "(?i)R(?:\\[-?[0-9]{1,7}]|[0-9]{1,7})?C(?:\\[-?[0-9]{1,5}]|[0-9]{1,5})?"
                    + "|(?i)R(?:\\[-?[0-9]{1,7}]|[0-9]{1,7})?|(?i)C(?:\\[-?[0-9]{1,5}]|[0-9]{1,5})?");

    private Shapes() {
    }

    /** Whether {@code s} is an A1 cell reference within the sheet's bounds, with or without {@code $}. */
    public static boolean cell(String s) {
        Matcher m = CELL.matcher(s);
        return m.matches() && columnNumber(m.group(1)) > 0 && rowNumber(m.group(2)) > 0;
    }

    /** Whether {@code s} is a column alone within the bounds ({@code A}, {@code $XFD}). */
    public static boolean column(String s) {
        Matcher m = COLUMN.matcher(s);
        return m.matches() && columnNumber(m.group(1)) > 0;
    }

    /** Whether {@code s} is a row alone within the bounds ({@code 1}, {@code $1048576}). */
    public static boolean row(String s) {
        Matcher m = ROW.matcher(s);
        return m.matches() && rowNumber(m.group(1)) > 0;
    }

    /** Whether {@code s} is an R1C1 reference ({@code R}, {@code C}, {@code RC}, {@code R2C3}, {@code R[1]C[-2]}). */
    public static boolean r1c1(String s) {
        return R1C1.matcher(s).matches();
    }

    /**
     * Whether {@code s} might read as a reference rather than a name: a cell with any row digits (a parser may take
     * {@code A0123} as {@code A123}) or an R1C1 form. Broader than what is kept, on purpose: a name never takes it.
     */
    static boolean reference(String s) {
        Matcher m = CELL.matcher(s);
        return m.matches() && columnNumber(m.group(1)) > 0 && Integer.parseInt(m.group(2)) > 0 || r1c1(s);
    }

    static boolean bool(String s) {
        return s.equalsIgnoreCase("TRUE") || s.equalsIgnoreCase("FALSE");
    }

    /**
     * The condition for the output of the name {@code original} ({@link docsan.rules.ValueRewriter#name}, which tests
     * its candidates after NFC and lower-casing): a candidate may be a reference, a column, a boolean or a known
     * function name only when the original was one too.
     */
    public static Predicate<String> keeps(String original) {
        String in = Uni.norm(original);
        boolean ref = reference(in);
        boolean col = column(in);
        boolean bool = bool(in);
        boolean fn = Functions.standard().known(in);
        return out -> (ref || !reference(out)) && (col || !column(out)) && (bool || !bool(out))
                && (fn || !Functions.standard().known(out));
    }

    /** The 1-based column number of letters {@code a} (1 to 3 letters), or 0 when it is beyond {@code XFD}. */
    static int columnNumber(String a) {
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            n = n * 26 + (Character.toUpperCase(a.charAt(i)) - 'A' + 1);
        }
        return n <= MAX_COLUMN ? n : 0;
    }

    /**
     * The row number of canonical digits {@code d}, or 0 when it has a leading zero, is 0 or is beyond the last row
     * (review M4-2-a finding 1: a non-canonical row is not kept).
     */
    public static int rowNumber(String d) {
        if (d.length() > 7 || d.startsWith("0")) {
            return 0;
        }
        int n = Integer.parseInt(d);
        return n <= MAX_ROW ? n : 0;
    }
}

package docsan.ooxml.sml;

/**
 * Whether a number format shows a date or a time (PLAN.md 3e "Dates and numbers", F9), so a cell in that format holds
 * a serial date to shift rather than a number to scramble.
 *
 * <ul>
 *   <li>A built-in format (ECMA-376 Part 1, 18.8.30 numFmt, the table of implied formats): 14 to 22 are dates and
 *       times, 45 to 47 times; 27 to 36 and 50 to 58 are the East Asian date formats the clause lists by
 *       locale.</li>
 *   <li>A format code (18.8.31): a date or time placeholder ({@code y m d h s}, either case; Part 1, 18.8.31 "Dates
 *       and times") outside quoted text, bracketed sections ({@code [Red]}, {@code [$-409]}, {@code [h]}),
 *       backslash escapes and the character after {@code _} or {@code *}. {@code General} holds none of those
 *       letters, nor does the exponent marker {@code E}.</li>
 * </ul>
 * Read only: format codes themselves are rewritten by the {@code NUMFMT} kind (M4-3).
 */
public final class NumberFormats {
    private NumberFormats() {
    }

    /** Whether built-in format {@code id} is a date or time format. */
    public static boolean builtInDate(long id) {
        return id >= 14 && id <= 22 || id >= 27 && id <= 36 || id >= 45 && id <= 47 || id >= 50 && id <= 58;
    }

    /** Whether the format code {@code code} shows a date or a time in any of its sections. */
    public static boolean dateCode(String code) {
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            switch (c) {
                case '"' -> {
                    int end = code.indexOf('"', i + 1);
                    i = end < 0 ? code.length() : end;
                }
                case '[' -> {
                    int end = code.indexOf(']', i + 1);
                    i = end < 0 ? code.length() : end;
                }
                case '\\', '_', '*' -> i++;
                case 'y', 'Y', 'm', 'M', 'd', 'D', 'h', 'H', 's', 'S' -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }
}

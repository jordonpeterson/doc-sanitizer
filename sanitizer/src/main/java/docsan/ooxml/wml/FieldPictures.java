package docsan.ooxml.wml;

import docsan.leak.KeptTokens;
import docsan.rules.Kind;
import docsan.scramble.ScrambleEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Date-time and numeric pictures of WordprocessingML fields (ECMA-376 Part 1, 17.16.4.1 "Date and time formatting"
 * ({@code \@}) and 17.16.4.2 "Numeric formatting" ({@code \#})), and the places outside an instruction that hold one:
 * a date content control's {@code w:dateFormat} and a text form field's {@code w:format} ({@code FIELD picture} in
 * {@code wml.rules}).
 *
 * <p>A picture is kept only when it is a valid picture string: outside literal text, nothing but the picture codes of
 * its clause and punctuation. Literal text (between apostrophes, and the {@code `item`} sequence references of a
 * numeric picture) is what the author typed and is scrambled as text; the apostrophes and back quotes stay. Any other
 * value (a letter that is no code, a code of a length the clause does not define) is scrambled whole as text, never
 * kept. The picture codes kept are recorded in {@link KeptTokens} (kind {@code FIELD}).
 *
 * <ul>
 *   <li>Date and time codes (17.16.4.1): {@code d} to {@code dddd}, {@code M} to {@code MMMM}, {@code y} to
 *       {@code yyyy}, {@code h hh H HH}, {@code m mm}, {@code s ss}, and {@code AM/PM}, {@code am/pm}, {@code A/P},
 *       {@code a/p}. Word reads {@code D} and {@code Y} as {@code d} and {@code y} and {@code S} as {@code s}; they are
 *       accepted too. At least one code is required.</li>
 *   <li>Numeric codes (17.16.4.2): {@code 0 # x . , - + % ;}, spaces, parentheses and currency symbols. At least one
 *       of the digit placeholders {@code 0 # x} is required.</li>
 *   <li>A text form field's format ({@code w:textInput/w:format}, ECMA-376 Part 1, the format element of {@code CT_FFTextInput}: a date or numeric
 *       picture, or for regular text one of Word's text formats {@code Uppercase}, {@code Lowercase},
 *       {@code First capital}, {@code Title case}, compared without case).</li>
 * </ul>
 */
final class FieldPictures {
    /** The rule argument the place-holding pictures are plugged for ({@code FIELD picture}). */
    static final String ARGUMENT = "picture";

    /** A text form field's text formats (the Text Form Field Options of Word; ECMA-376 Part 1, w:format). */
    private static final Set<String> TEXT_FORMATS = Set.of("uppercase", "lowercase", "first capital", "title case");
    private static final String[] AM_PM = {"AM/PM", "A/P"};

    private final ScrambleEngine engine;
    private final KeptTokens kept;

    FieldPictures(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    /** A {@code FIELD picture} value: a text format, a date picture or a numeric picture, else scrambled. */
    String place(String value) {
        if (TEXT_FORMATS.contains(value.toLowerCase(Locale.ROOT)) && !engine.denied(value)) {
            kept.keep(value, Kind.FIELD.name());
            return value;
        }
        String d = rewrite(value, true);
        if (d != null) {
            return d;
        }
        String n = rewrite(value, false);
        return n != null ? n : engine.text(value);
    }

    /** The argument of a {@code \@} switch. */
    String date(String value) {
        String d = rewrite(value, true);
        return d != null ? d : engine.text(value);
    }

    /** The argument of a {@code \#} switch. */
    String number(String value) {
        String n = rewrite(value, false);
        return n != null ? n : engine.text(value);
    }

    /**
     * {@code value} with its literal text scrambled and its codes kept, or null when it is not a valid picture of the
     * kind asked for ({@code date}: date and time, else numeric).
     */
    String rewrite(String value, boolean date) {
        StringBuilder out = new StringBuilder(value.length());
        List<String> codes = new ArrayList<>();
        boolean placeholder = false;
        int n = value.length();
        int i = 0;
        while (i < n) {
            char c = value.charAt(i);
            if (c == '\'' || !date && c == '`') {
                int j = value.indexOf(c, i + 1);
                int end = j < 0 ? n : j;
                out.append(c).append(engine.text(value.substring(i + 1, end)));
                if (j >= 0) {
                    out.append(c);
                }
                i = j < 0 ? n : j + 1;
                continue;
            }
            if (date) {
                String ampm = ampm(value, i);
                if (ampm != null) {
                    codes.add(ampm);
                    out.append(ampm);
                    placeholder = true;
                    i += ampm.length();
                    continue;
                }
                if (Character.isLetter(c)) {
                    int j = i;
                    while (j < n && value.charAt(j) == c) {
                        j++;
                    }
                    if (!dateCode(c, j - i)) {
                        return null;
                    }
                    String code = value.substring(i, j);
                    codes.add(code);
                    out.append(code);
                    placeholder = true;
                    i = j;
                    continue;
                }
                if (Character.isDigit(c) || Character.isSurrogate(c)) {
                    return null;
                }
                out.append(c);
                i++;
                continue;
            }
            if (c == '0' || c == '#' || c == 'x') {
                placeholder = true;
            } else if (Character.isLetterOrDigit(c) || Character.isSurrogate(c) || !numericPunctuation(c)) {
                return null;
            }
            if (c == 'x') {
                int j = i;
                while (j < n && value.charAt(j) == 'x') {
                    j++;
                }
                codes.add(value.substring(i, j));
                out.append(value, i, j);
                i = j;
                continue;
            }
            out.append(c);
            i++;
        }
        if (!placeholder) {
            return null;
        }
        for (String code : codes) {
            if (engine.denied(code)) {
                return null;
            }
        }
        for (String code : codes) {
            kept.keep(code, Kind.FIELD.name());
        }
        return out.toString();
    }

    private static String ampm(String v, int i) {
        for (String a : AM_PM) {
            if (v.regionMatches(true, i, a, 0, a.length())) {
                String found = v.substring(i, i + a.length());
                // upper or lower case as a whole (AM/PM, am/pm), not mixed
                if (found.equals(a) || found.equals(a.toLowerCase(Locale.ROOT))) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean dateCode(char c, int length) {
        return switch (c) {
            case 'd', 'D', 'M', 'y', 'Y' -> length <= 4;
            case 'h', 'H', 'm', 's', 'S' -> length <= 2;
            default -> false;
        };
    }

    /** What a numeric picture may hold outside literal text besides its placeholders (17.16.4.2). */
    private static boolean numericPunctuation(char c) {
        return ".,-+%; ()".indexOf(c) >= 0 || c == ' ' || Character.getType(c) == Character.CURRENCY_SYMBOL;
    }
}

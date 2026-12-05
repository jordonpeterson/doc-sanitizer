package docsan.ooxml.sml;

import docsan.leak.KeptTokens;
import docsan.rules.Rule;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;
import docsan.text.Uni;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Number format codes ({@code NUMFMT} without arguments; PLAN.md 3e "Other tokenizers", 3i "Format codes"; work item
 * M4-3): {@code numFmt/@formatCode}, {@code serverFormat/@format}, and the format argument of {@code TEXT} in formulas.
 * A lossless scanner over the grammar of ECMA-376 Part 1, 18.8.31 (numFmts, "Number Format Codes"), which copies
 * every character it does not rewrite and keeps the value's length and each character's class:
 *
 * <table>
 *   <tr><th>Piece</th><th>Output</th></tr>
 *   <tr><td>section separators {@code ;}, placeholders {@code 0 # ? @}, {@code . , % / E+ E- e+ e-}, and every other
 *       character that is not a letter or digit ({@code $ - + ( ) : ! ^ & ' ~ { } < > =} and spaces, which the clause
 *       displays as themselves)</td><td>copied</td></tr>
 *   <tr><td>{@code General} (any case), {@code AM/PM}, {@code A/P}, {@code B1}/{@code B2} (a calendar)</td>
 *       <td>kept</td></tr>
 *   <tr><td>a date or time code word ({@link #codeWord}): runs of {@code d} (1-4), {@code m} (1-5), {@code y} (2, 4),
 *       {@code h} {@code s} (1-2) of 18.8.31 "Dates and times", and {@code e} (1-2), {@code g} (1-3), {@code b} (2, 4),
 *       {@code aaa}/{@code aaaa} Excel writes for East Asian locales; one run ({@code dddd}), or runs of two or more
 *       ({@code yyyymmdd}, {@code hhmmss}), or {@code ge}/{@code ggge}</td><td>kept</td></tr>
 *   <tr><td>any other unquoted word of ASCII letters ({@code shed}: single-letter codes run together, or text Excel
 *       would have quoted)</td><td>replaced letter for letter by code letters the engine draws, so the format stays
 *       valid; other letters scrambled as text</td></tr>
 *   <tr><td>digits (of any digit block): a run of ASCII zeros (placeholders), a run right after {@code /} (a
 *       fraction's denominator)</td><td>kept; any other run is scrambled as text</td></tr>
 *   <tr><td>{@code [...]}: a colour ({@code [Red]}, {@code [Color12]} with 1 to 56), elapsed time ({@code [h]},
 *       {@code [mm]}, {@code [ss]}), {@code [$-x-sysdate]}, numeral systems ({@code [DBNum1]},
 *       {@code [NatNum1]})</td><td>kept</td></tr>
 *   <tr><td>a condition ({@code [>=1000]})</td><td>the operator kept; the number kept when it is a constant of the
 *       standard formats (zero, all nines, a power of ten: {@code [<=9999999]}), otherwise scrambled as a number</td>
 *       </tr>
 *   <tr><td>{@code [$cur-LCID]}</td><td>the currency text scrambled as text; a locale id of up to four hex digits
 *       ({@code 409}, {@code F800}) kept, a longer one regenerated as hex of the same shape</td></tr>
 *   <tr><td>quoted literal text {@code "..."}</td><td>quotes kept, content scrambled as text</td></tr>
 *   <tr><td>escaped literals {@code \x}: a run of consecutive escapes is one text ({@code \N\o} spells
 *       {@code No})</td><td>backslashes kept, the characters scrambled as text</td></tr>
 *   <tr><td>the character after {@code *} (repeated to fill) or {@code _} (its width is skipped)</td>
 *       <td>scrambled as text (punctuation stays as it is)</td></tr>
 * </table>
 * An unterminated quote or bracket leaves the rest of the code scrambled as text. Every kept piece is recorded in
 * {@link KeptTokens} with the kind {@code NUMFMT}; a kept piece that holds a deny-list entry is scrambled instead.
 * A kept condition may hold a run of six or more nines ({@code [<=9999999]}, the phone-number format): format, not
 * data (review M4-3-a finding 2; gate-issues/022).
 */
public final class FormatCodes implements ValueRewriter.KindRewriter {
    static final String KIND = "NUMFMT";

    private static final Set<String> COLOURS = Set.of("black", "blue", "cyan", "green", "magenta", "red", "white",
            "yellow");
    private static final Pattern COLOUR_INDEX = Pattern.compile("(?i)color([1-9]|[1-4][0-9]|5[0-6])");
    private static final Pattern CONDITION = Pattern.compile(
            "(<=|>=|<>|<|>|=)\\s*-?(?:\\d{1,15}(?:\\.\\d{1,15})?|\\.\\d{1,15})(?:[eE][+-]?\\d{1,3})?");
    private static final Pattern ELAPSED = Pattern.compile("(?i)h+|m+|s+");
    private static final Pattern NUMERALS = Pattern.compile("(?i)DBNum[1-4]|NatNum[0-9]{1,2}");
    private static final Pattern SYSTEM = Pattern.compile("(?i)\\$-x-sys(?:date|time)");
    private static final Pattern LCID = Pattern.compile("[0-9A-Fa-f]{1,8}");
    /** A condition: operator, spaces, number. */
    private static final Pattern CONDITION_PARTS = Pattern.compile("(<=|>=|<>|<|>|=)(\\s*)(.*)");
    /** Condition constants of the standard formats: zero, all nines, a power of ten. */
    private static final Pattern STANDARD_CONSTANT = Pattern.compile("-?(?:0|9+|10*)(?:\\.0+)?");
    /** The lengths a run of each code letter may have (18.8.31; e, g, b and aaa for East Asian locales). */
    private static final java.util.Map<Character, Set<Integer>> RUN_LENGTHS = java.util.Map.of(
            'd', Set.of(1, 2, 3, 4), 'm', Set.of(1, 2, 3, 4, 5), 'y', Set.of(2, 4), 'h', Set.of(1, 2),
            's', Set.of(1, 2), 'e', Set.of(1, 2), 'g', Set.of(1, 2, 3), 'b', Set.of(2, 4), 'a', Set.of(3, 4));
    /** Code letters a replacement is drawn from: for a run of two, and for a run of one or three. */
    private static final String PAIRS = "dmyhs";
    private static final String SINGLES = "dmhs";
    private static final String TRIPLES = "dm";

    private final ScrambleEngine engine;
    private final KeptTokens kept;

    public FormatCodes(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    @Override
    public String rewrite(Rule rule, String value, ValueRewriter.Scope scope) {
        return code(value);
    }

    /** The output of one format code: the same length, every character of the same class. */
    public String code(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '"') {
                int end = s.indexOf('"', i + 1);
                if (end < 0) {
                    out.append('"').append(engine.text(s.substring(i + 1)));
                    break;
                }
                out.append('"').append(engine.text(s.substring(i + 1, end))).append('"');
                i = end + 1;
            } else if (c == '\\') {
                i = escapes(s, i, out);
            } else if (c == '*' || c == '_') {
                out.append(c);
                i++;
                if (i < n) {
                    int len = Character.charCount(s.codePointAt(i));
                    out.append(engine.text(s.substring(i, i + len)));
                    i += len;
                }
            } else if (c == '[') {
                int end = s.indexOf(']', i + 1);
                if (end < 0) {
                    out.append('[').append(engine.text(s.substring(i + 1)));
                    break;
                }
                out.append('[').append(bracket(s.substring(i + 1, end))).append(']');
                i = end + 1;
            } else if (s.regionMatches(true, i, "AM/PM", 0, 5)) {
                i = keepTo(s, i, i + 5, out);
            } else if (s.regionMatches(true, i, "A/P", 0, 3)) {
                i = keepTo(s, i, i + 3, out);
            } else if (Uni.isDigit(s.codePointAt(i))) {
                int j = i;
                while (j < n && Uni.isDigit(s.codePointAt(j))) {
                    j += Character.charCount(s.codePointAt(j));
                }
                String run = s.substring(i, j);
                boolean ascii = run.chars().allMatch(d -> d >= '0' && d <= '9');
                // review M4-3-a findings 2 and 3: zeros are placeholders, a run after / a fraction's denominator;
                // any other digits (of any digit block) are the author's and scrambled
                if (ascii && (run.chars().allMatch(d -> d == '0') || i > 0 && s.charAt(i - 1) == '/')) {
                    i = keepTo(s, i, j, out);
                } else {
                    out.append(engine.text(run));
                    i = j;
                }
            } else if (Uni.isLetter(s.codePointAt(i))) {
                int j = i;
                while (j < n && (Uni.isLetter(s.codePointAt(j)) || Uni.isMark(s.codePointAt(j)))) {
                    j += Character.charCount(s.codePointAt(j));
                }
                String word = s.substring(i, j);
                if (word.equalsIgnoreCase("B") && j < n && (s.charAt(j) == '1' || s.charAt(j) == '2')) {
                    i = keepTo(s, i, j + 1, out);   // B1, B2: the calendar of what follows
                } else if (word.equalsIgnoreCase("General") || codeWord(word)) {
                    i = keepTo(s, i, j, out);
                } else if (word.chars().allMatch(ch -> ch < 0x80)) {
                    out.append(codeLetters(word));
                    i = j;
                } else {
                    out.append(engine.text(word));
                    i = j;
                }
            } else {
                int len = Character.charCount(s.codePointAt(i));
                out.append(s, i, i + len);   // not a letter or digit: the engine would copy it too
                i += len;
            }
        }
        return out.toString();
    }

    /** A run of consecutive escapes {@code \x\y...} from {@code i}: one text, backslashes kept. Returns the end. */
    private int escapes(String s, int i, StringBuilder out) {
        int n = s.length();
        StringBuilder chars = new StringBuilder();
        int j = i;
        while (j + 1 < n && s.charAt(j) == '\\') {
            int len = Character.charCount(s.codePointAt(j + 1));
            chars.append(s, j + 1, j + 1 + len);
            j += 1 + len;
        }
        if (chars.length() == 0) {   // a backslash at the very end
            out.append('\\');
            return i + 1;
        }
        String scrambled = engine.text(chars);
        int k = 0;
        for (int p = i; p < j; ) {
            out.append('\\');
            p++;
            int len = Character.charCount(s.codePointAt(p));
            out.append(scrambled, k, k + len);
            k += len;
            p += len;
        }
        return j;
    }

    /**
     * Whether {@code word} is a date or time code (review M4-3-a finding 1): its runs of one letter have the lengths
     * {@link #RUN_LENGTHS} allows, and it is one run ({@code dddd}), or every run has two letters or more
     * ({@code yyyymmdd}, {@code hhmmss}), or it is an era name followed by one era year ({@code ge}, {@code ggge}).
     * So {@code shed} or {@code Bess}, single-letter codes run together, are not codes but words.
     */
    static boolean codeWord(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        java.util.List<int[]> runs = new java.util.ArrayList<>();   // letter, length
        for (int k = 0; k < w.length(); ) {
            char c = w.charAt(k);
            int e = k;
            while (e < w.length() && w.charAt(e) == c) {
                e++;
            }
            Set<Integer> ok = RUN_LENGTHS.get(c);
            if (ok == null || !ok.contains(e - k)) {
                return false;
            }
            runs.add(new int[] {c, e - k});
            k = e;
        }
        if (runs.size() <= 1 || runs.stream().allMatch(r -> r[1] >= 2)) {
            return true;
        }
        return runs.size() == 2 && runs.get(0)[0] == 'g' && runs.get(1)[0] == 'e' && runs.get(1)[1] == 1;
    }

    /**
     * An unquoted word that is not a code, replaced letter for letter by code letters the engine chooses (runs of two,
     * the last of three for an odd length, each letter unlike the one before; case kept), so the format stays one
     * Excel accepts and nothing of the word remains.
     */
    private String codeLetters(String word) {
        String drawn = engine.text(word);
        int n = word.length();
        StringBuilder b = new StringBuilder(n);
        char previous = 0;
        for (int k = 0; k < n; ) {
            int len = n == 1 ? 1 : n - k == 3 ? 3 : 2;
            String from = len == 1 ? SINGLES : len == 3 ? TRIPLES : PAIRS;
            char c = from.charAt(drawn.charAt(k) % from.length());
            if (c == previous) {
                c = from.charAt((from.indexOf(c) + 1) % from.length());
            }
            for (int p = k; p < k + len; p++) {
                b.append(Character.isUpperCase(word.charAt(p)) ? Character.toUpperCase(c) : c);
            }
            previous = c;
            k += len;
        }
        return b.toString();
    }

    /**
     * A locale id the author did not choose from the system's short list: hex of the same length and case, digits
     * scrambled as digits and letters drawn from {@code A-F} (review M4-3-a finding 2).
     */
    private String hex(String v) {
        String drawn = engine.text(v);
        StringBuilder b = new StringBuilder(v.length());
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            if (c >= '0' && c <= '9') {
                b.append(drawn.charAt(k));
            } else {
                char h = (char) ('A' + drawn.charAt(k) % 6);
                b.append(Character.isLowerCase(c) ? Character.toLowerCase(h) : h);
            }
        }
        return b.toString();
    }

    /**
     * A condition: its operator kept, its number kept only when it is a constant of the standard formats (zero, all
     * nines, a power of ten: {@code [<=9999999]}, {@code [>=1000000]}); any other threshold is the author's and
     * scrambled as a number, which keeps its digit count (review M4-3-a finding 2).
     */
    private String condition(String content) {
        Matcher m = CONDITION_PARTS.matcher(content);
        if (!m.matches()) {
            return engine.text(content);
        }
        if (STANDARD_CONSTANT.matcher(m.group(3)).matches()) {
            return keep(content);
        }
        return keep(m.group(1)) + m.group(2) + engine.number(m.group(3));
    }

    /** The inside of {@code [...]}. */
    private String bracket(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        if (CONDITION.matcher(content).matches()) {
            return condition(content);
        }
        if (COLOURS.contains(lower) || COLOUR_INDEX.matcher(content).matches()
                || ELAPSED.matcher(content).matches()
                || NUMERALS.matcher(content).matches() || SYSTEM.matcher(content).matches()) {
            return keep(content);
        }
        if (content.startsWith("$")) {
            int dash = content.lastIndexOf('-');
            if (dash > 0 && LCID.matcher(content).region(dash + 1, content.length()).matches()) {
                String lcid = content.substring(dash + 1);
                return "$" + engine.text(content.substring(1, dash)) + "-"
                        + (lcid.length() <= 4 ? keep(lcid) : hex(lcid));
            }
            return "$" + engine.text(content.substring(1));   // a currency without a locale
        }
        return engine.text(content);
    }

    private String keep(String piece) {
        if (engine.denied(piece)) {
            return engine.text(piece);
        }
        kept.keep(piece, KIND);
        return piece;
    }

    private int keepTo(String s, int from, int to, StringBuilder out) {
        out.append(keep(s.substring(from, to)));
        return to;
    }
}

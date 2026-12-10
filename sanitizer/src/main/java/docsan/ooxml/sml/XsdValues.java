package docsan.ooxml.sml;

import docsan.leak.KeptTokens;
import docsan.rules.Kind;
import docsan.scramble.DateShift;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;

import java.math.BigInteger;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The values of an embedded XML Schema that a datatype or a regular expression constrains (work item H-3b, review
 * round 1): a default, a fixed value, an enumeration or a limit must stay a valid value of its type, and a pattern a
 * valid regular expression of XML Schema 1.0 Part 2, Appendix F, or the schema no longer loads. Scrambling them as text
 * ({@code TEXT}) breaks both, so:
 * <ul>
 *   <li><b>By datatype</b> ({@link #typed}), where the declaration names a built-in datatype of XML Schema
 *       ({@link XmlMapNames#XSD_TYPES}): {@code boolean} keeps only {@code true false 1 0}; the integer family keeps a
 *       value of at most five digits and writes {@code 99999} (signed as the input) for a longer one; {@code decimal},
 *       {@code float} and {@code double} keep at most five digits and scramble a longer number in its own shape
 *       ({@link ScrambleEngine#number}); {@code date} and {@code dateTime} are shifted as every date is, the other date
 *       and time types and {@code duration} become one fixed valid value of the type; {@code hexBinary},
 *       {@code base64Binary} and {@code language} become a fixed valid value of the input's length. A value that is not
 *       a valid lexical value of its type in the input, a string type, and any type the declaration does not name as a
 *       built-in one, is scrambled as text.</li>
 *   <li><b>Counts</b> ({@link #count}), {@code length}, {@code totalDigits} and the other facets of
 *       {@code xsd:nonNegativeInteger}: at most five digits kept, {@code 99999} for a longer number.</li>
 *   <li><b>Patterns</b> ({@link #pattern}): the expression is parsed by the grammar of Appendix F; its syntax (escapes,
 *       classes and their ranges, groups, alternation, quantifiers) stays, runs of literal characters are scrambled as
 *       text with their length, a quantifier with a number beyond five digits is replaced by a valid one; an expression
 *       the parser does not read becomes {@code .*}.</li>
 * </ul>
 * Every result is a valid value of the kind of its place; kept words and constants are recorded in {@link KeptTokens}.
 */
final class XsdValues {
    private static final Pattern INTEGER = Pattern.compile("[+-]?[0-9]+");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");
    private static final Pattern DOUBLE = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final String TZ = "(?:Z|[+-][0-9]{2}:[0-9]{2})?";
    private static final String YEAR = "-?[0-9]{4,}";
    private static final String TIME = "[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]+)?";
    private static final Map<String, Pattern> LEXICAL = Map.of(
            "date", Pattern.compile(YEAR + "-[0-9]{2}-[0-9]{2}" + TZ),
            "dateTime", Pattern.compile(YEAR + "-[0-9]{2}-[0-9]{2}T" + TIME + TZ),
            "time", Pattern.compile(TIME + TZ),
            "gYear", Pattern.compile(YEAR + TZ),
            "gYearMonth", Pattern.compile(YEAR + "-[0-9]{2}" + TZ),
            "gMonth", Pattern.compile("--[0-9]{2}" + TZ),
            "gMonthDay", Pattern.compile("--[0-9]{2}-[0-9]{2}" + TZ),
            "gDay", Pattern.compile("---[0-9]{2}" + TZ),
            "duration", Pattern.compile("-?P(?=[0-9T])(?:[0-9]+Y)?(?:[0-9]+M)?(?:[0-9]+D)?"
                    + "(?:T(?=[0-9])(?:[0-9]+H)?(?:[0-9]+M)?(?:[0-9]+(?:\\.[0-9]+)?S)?)?"));
    /** One valid value of each type the input's own value is replaced by. */
    private static final Map<String, String> FIXED = Map.of("date", "2000-01-01", "dateTime", "2000-01-01T00:00:00",
            "time", "00:00:00", "gYear", "2000", "gYearMonth", "2000-01", "gMonth", "--01", "gMonthDay", "--01-01",
            "gDay", "---01", "duration", "P1D");
    /** The fixed value of an upper limit: above {@link #FIXED}, so a lower limit stays below it. */
    private static final Map<String, String> FIXED_MAX = Map.of("date", "2001-01-01", "dateTime", "2001-01-01T00:00:00",
            "time", "23:59:59", "gYear", "9000", "gYearMonth", "9000-01", "gMonth", "--12", "gMonthDay", "--12-31",
            "gDay", "---31", "duration", "P2D");
    private static final Pattern HEX = Pattern.compile("(?:[0-9A-Fa-f]{2})+");
    private static final Pattern BASE64 = Pattern.compile("(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?");
    private static final Pattern LANGUAGE = Pattern.compile("[a-zA-Z]{1,8}(?:-[a-zA-Z0-9]{1,8})*");
    private static final Set<String> BOOLEAN = Set.of("true", "false", "1", "0");

    /** The range of each type of the integer family; null: unbounded on that side. */
    private static final Map<String, BigInteger[]> RANGES = Map.ofEntries(
            Map.entry("integer", new BigInteger[] {null, null}),
            Map.entry("nonPositiveInteger", new BigInteger[] {null, BigInteger.ZERO}),
            Map.entry("negativeInteger", new BigInteger[] {null, BigInteger.valueOf(-1)}),
            Map.entry("long", new BigInteger[] {BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE)}),
            Map.entry("int", new BigInteger[] {BigInteger.valueOf(Integer.MIN_VALUE), BigInteger.valueOf(Integer.MAX_VALUE)}),
            Map.entry("short", new BigInteger[] {BigInteger.valueOf(-32768), BigInteger.valueOf(32767)}),
            Map.entry("byte", new BigInteger[] {BigInteger.valueOf(-128), BigInteger.valueOf(127)}),
            Map.entry("nonNegativeInteger", new BigInteger[] {BigInteger.ZERO, null}),
            Map.entry("unsignedLong", new BigInteger[] {BigInteger.ZERO, new BigInteger("18446744073709551615")}),
            Map.entry("unsignedInt", new BigInteger[] {BigInteger.ZERO, BigInteger.valueOf(4294967295L)}),
            Map.entry("unsignedShort", new BigInteger[] {BigInteger.ZERO, BigInteger.valueOf(65535)}),
            Map.entry("unsignedByte", new BigInteger[] {BigInteger.ZERO, BigInteger.valueOf(255)}),
            Map.entry("positiveInteger", new BigInteger[] {BigInteger.ONE, null}));

    /** The general categories of XML Schema 1.0 Part 2, Appendix F ({@code \p{L}}, {@code \p{Lu}}, ...). */
    static final Set<String> CATEGORIES = Set.of("L", "Lu", "Ll", "Lt", "Lm", "Lo", "M", "Mn", "Mc", "Me", "N", "Nd",
            "Nl", "No", "P", "Pc", "Pd", "Ps", "Pe", "Pi", "Pf", "Po", "Z", "Zs", "Zl", "Zp", "S", "Sm", "Sc", "Sk",
            "So", "C", "Cc", "Cf", "Co", "Cn");
    /**
     * The Unicode blocks of XML Schema 1.0 Part 2, Appendix F ({@code \p{IsBasicLatin}}, ...), written from the
     * Appendix's block table; surrogate blocks are not in it. A name outside both lists is not kept.
     */
    static final Set<String> BLOCKS = Set.of("IsBasicLatin", "IsLatin-1Supplement", "IsLatinExtended-A",
            "IsLatinExtended-B", "IsIPAExtensions", "IsSpacingModifierLetters", "IsCombiningDiacriticalMarks",
            "IsGreek", "IsCyrillic", "IsArmenian", "IsHebrew", "IsArabic", "IsSyriac", "IsThaana", "IsDevanagari",
            "IsBengali", "IsGurmukhi", "IsGujarati", "IsOriya", "IsTamil", "IsTelugu", "IsKannada", "IsMalayalam",
            "IsSinhala", "IsThai", "IsLao", "IsTibetan", "IsMyanmar", "IsGeorgian", "IsHangulJamo", "IsEthiopic",
            "IsCherokee", "IsUnifiedCanadianAboriginalSyllabics", "IsOgham", "IsRunic", "IsKhmer", "IsMongolian",
            "IsLatinExtendedAdditional", "IsGreekExtended", "IsGeneralPunctuation", "IsSuperscriptsandSubscripts",
            "IsCurrencySymbols", "IsCombiningMarksforSymbols", "IsLetterlikeSymbols", "IsNumberForms", "IsArrows",
            "IsMathematicalOperators", "IsMiscellaneousTechnical", "IsControlPictures",
            "IsOpticalCharacterRecognition", "IsEnclosedAlphanumerics", "IsBoxDrawing", "IsBlockElements",
            "IsGeometricShapes", "IsMiscellaneousSymbols", "IsDingbats", "IsBraillePatterns",
            "IsCJKRadicalsSupplement", "IsKangxiRadicals", "IsIdeographicDescriptionCharacters",
            "IsCJKSymbolsandPunctuation", "IsHiragana", "IsKatakana", "IsBopomofo", "IsHangulCompatibilityJamo",
            "IsKanbun", "IsBopomofoExtended", "IsEnclosedCJKLettersandMonths", "IsCJKCompatibility",
            "IsCJKUnifiedIdeographsExtensionA", "IsCJKUnifiedIdeographs", "IsYiSyllables", "IsYiRadicals",
            "IsHangulSyllables", "IsPrivateUse", "IsCJKCompatibilityIdeographs", "IsAlphabeticPresentationForms",
            "IsArabicPresentationForms-A", "IsCombiningHalfMarks", "IsCJKCompatibilityForms", "IsSmallFormVariants",
            "IsArabicPresentationForms-B", "IsSpecials", "IsHalfwidthandFullwidthForms", "IsOldItalic", "IsGothic",
            "IsDeseret", "IsByzantineMusicalSymbols", "IsMusicalSymbols", "IsMathematicalAlphanumericSymbols",
            "IsCJKUnifiedIdeographsExtensionB", "IsCJKCompatibilityIdeographsSupplement", "IsTags");

    private static final BigInteger LIMIT = BigInteger.valueOf(99999);

    private final ScrambleEngine engine;
    private final KeptTokens kept;

    XsdValues(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    private String keep(String v) {
        kept.keep(v, Kind.XPATH.name());
        return v;
    }

    // ---- datatypes --------------------------------------------------------------------------------------------------

    /**
     * A value of the built-in datatype {@code type} (null: no such datatype is known here). {@code bound} is -1 for a
     * lower limit facet ({@code minInclusive}, {@code minExclusive}), +1 for an upper one and 0 for any other value:
     * a limit that has to be replaced gets a value that keeps lower limits below upper ones.
     */
    String typed(String value, String type, int bound) {
        try {
            return typed0(value, type, bound);
        } catch (ScrambleFailure f) {
            throw f;
        } catch (RuntimeException e) {
            return engine.text(value);   // a value this code cannot read is text, never a crash
        }
    }

    private String typed0(String value, String type, int bound) {
        if (type == null) {
            return engine.text(value);
        }
        String v = value.strip();
        if (type.equals("boolean")) {
            return BOOLEAN.contains(v) && !engine.denied(v) ? keep(value) : engine.text(value);
        }
        BigInteger[] range = RANGES.get(type);
        if (range != null) {
            return integer(value, v, range, bound);
        }
        switch (type) {
            case "decimal":
                return DECIMAL.matcher(v).matches() ? number(value, v, bound) : engine.text(value);
            case "float", "double":
                if (v.equals("INF") || v.equals("-INF") || v.equals("NaN")) {
                    return keep(value);
                }
                return DOUBLE.matcher(v).matches() ? number(value, v, bound) : engine.text(value);
            case "hexBinary":
                return HEX.matcher(v).matches() ? keep("0".repeat(v.length())) : engine.text(value);
            case "base64Binary":
                return BASE64.matcher(v).matches() && !v.isEmpty()
                        ? keep(v.replaceAll("[A-Za-z0-9+/]", "A")) : engine.text(value);
            case "language":
                return LANGUAGE.matcher(v).matches() ? keep("en") : engine.text(value);
            default:
                break;
        }
        Pattern p = LEXICAL.get(type);
        if (p == null || !p.matcher(v).matches()) {
            return engine.text(value);
        }
        if (type.equals("date") || type.equals("dateTime")) {
            String shifted = engine.dateTime(v, DateShift.Form.ISO);
            if (p.matcher(shifted).matches() && parses(type, shifted)) {
                return shifted;
            }
        }
        return keep(bound > 0 ? FIXED_MAX.get(type) : FIXED.get(type));
    }

    private static boolean parses(String type, String v) {
        try {
            if (type.equals("date")) {
                java.time.LocalDate.parse(v.substring(0, 10));
            } else {
                java.time.LocalDateTime.parse(v.substring(0, 19));
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private String integer(String value, String v, BigInteger[] range, int bound) {
        if (!INTEGER.matcher(v).matches()) {
            return engine.text(value);
        }
        BigInteger n = new BigInteger(v.startsWith("+") ? v.substring(1) : v);
        if (range[0] != null && n.compareTo(range[0]) < 0 || range[1] != null && n.compareTo(range[1]) > 0) {
            return engine.text(value);   // not a value of its type
        }
        if (n.abs().compareTo(LIMIT) <= 0) {
            return keep(n.toString());
        }
        return keep(beyond(n.signum() < 0, bound));
    }

    /**
     * The value that stands for a number of more than five digits: 99999 (signed), except for a limit facet: there a
     * lower limit becomes 100000 and an upper one 100001 (-100001 and -100000 below zero), which are values of every
     * datatype that held the input's, and keep a lower limit below an upper one, as the input's were.
     */
    private static String beyond(boolean negative, int bound) {
        if (bound == 0) {
            return negative ? "-99999" : "99999";
        }
        return negative ? (bound < 0 ? "-100001" : "-100000") : (bound < 0 ? "100000" : "100001");
    }

    /**
     * A decimal or floating-point value. A value that is not a limit: at most five digits kept, a longer one scrambled
     * in its shape. A limit ({@code bound} not 0): see {@link #limit}.
     */
    private String number(String value, String v, int bound) {
        if (bound != 0) {
            return limit(value, v, bound);
        }
        if (longExponent(v)) {
            // an exponent of six digits or more would stay as a number token of the input: a constant instead
            return keep(zeroMantissa(v) || v.charAt(exponentAt(v) + 1) == '-' ? "0" : v.startsWith("-") ? "-99999" : "99999");
        }
        int digits = 0;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == 'e' || c == 'E') {
                break;
            }
            if (c >= '0' && c <= '9') {
                digits++;
            }
        }
        int e = Math.max(v.indexOf('e'), v.indexOf('E'));
        boolean small = digits <= 5 && (e < 0 || v.length() - e <= 3);
        if (small && !engine.denied(v)) {
            return keep(value);
        }
        return engine.number(v);
    }

    /**
     * A limit facet of a decimal, float or double ({@code bound} -1: a lower limit, +1: an upper one). The input's pair
     * {@code lo <= hi} (or {@code lo < hi} when either is exclusive) has to stay a valid pair, so the replacement is
     * a function of the value and its role, never of its digits alone: a lower limit is replaced by a value that is
     * not above it and an upper limit by one that is not below it, so the images are ordered as the originals were.
     * A value of at most five digits is kept as written. Another value below 100000 in magnitude is rounded to five
     * digits, a lower limit downwards and an upper one upwards, and one of 100000 or more in magnitude becomes the
     * constants of {@link #beyond}, which lie beyond every value that is kept or rounded. INF, -INF and NaN are kept.
     */
    private String limit(String value, String v, int bound) {
        if (v.equals("INF") || v.equals("-INF") || v.equals("NaN")) {
            return keep(value);
        }
        boolean negative = v.startsWith("-");
        if (longExponent(v)) {
            // no BigDecimal is built from an exponent of six digits or more: zero, a value as near zero as can be
            // written (rounded as below), or one beyond every value kept
            if (zeroMantissa(v)) {
                return keep("0");
            }
            return keep(v.charAt(exponentAt(v) + 1) == '-' ? tiny(negative, bound) : beyond(negative, bound));
        }
        java.math.BigDecimal d = new java.math.BigDecimal(v.startsWith("+") ? v.substring(1) : v);
        if (d.abs().compareTo(java.math.BigDecimal.valueOf(100000)) >= 0) {
            return keep(beyond(d.signum() < 0, bound));
        }
        int digits = 0;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == 'e' || c == 'E') {
                break;
            }
            if (c >= '0' && c <= '9') {
                digits++;
            }
        }
        if (digits <= 5 && v.indexOf('e') < 0 && v.indexOf('E') < 0 && !engine.denied(v)) {
            return keep(value);
        }
        if (d.signum() != 0 && d.precision() - d.scale() < -4) {
            return keep(tiny(d.signum() < 0, bound));   // below 0.00001 in magnitude: no rounding needed
        }
        // five digits in all: the integer part (one digit for a value below 1) and what is left of them as fraction
        int integerDigits = d.abs().compareTo(java.math.BigDecimal.ONE) < 0 ? 1 : d.precision() - d.scale();
        int scale = Math.max(0, 5 - integerDigits);
        java.math.BigDecimal r = d.setScale(scale, bound < 0 ? java.math.RoundingMode.FLOOR
                : java.math.RoundingMode.CEILING);
        return keep(r.toPlainString());
    }

    /** The limit that stands for a value below 0.00001 in magnitude: rounded down for a lower limit, up for an upper. */
    private static String tiny(boolean negative, int bound) {
        return negative ? (bound < 0 ? "-0.0001" : "0") : (bound < 0 ? "0" : "0.0001");
    }

    private static int exponentAt(String v) {
        return Math.max(v.indexOf('e'), v.indexOf('E'));
    }

    /** Whether the exponent of a floating-point lexical value is written with six digits or more. */
    private static boolean longExponent(String v) {
        int e = exponentAt(v);
        if (e < 0) {
            return false;
        }
        int from = e + 1 < v.length() && (v.charAt(e + 1) == '+' || v.charAt(e + 1) == '-') ? e + 2 : e + 1;
        return v.length() - from >= 6;
    }

    /** Whether the mantissa of a floating-point lexical value (the text before its exponent) is zero. */
    private static boolean zeroMantissa(String v) {
        int e = exponentAt(v);
        for (int i = 0; i < (e < 0 ? v.length() : e); i++) {
            char c = v.charAt(i);
            if (c >= '1' && c <= '9') {
                return false;
            }
        }
        return true;
    }

    /** A value of {@code xsd:nonNegativeInteger} such as a length: at most five digits kept, else 99999. */
    String count(String value) {
        String v = value.strip();
        if (!v.matches("\\+?[0-9]+")) {
            return engine.text(value);
        }
        BigInteger n = new BigInteger(v.startsWith("+") ? v.substring(1) : v);
        return keep(n.compareTo(LIMIT) <= 0 ? n.toString() : "99999");
    }

    // ---- regular expressions ----------------------------------------------------------------------------------------

    /** Whether {@link #typed} rewrites a value of the built-in datatype {@code builtin} by its lexical form. */
    static boolean isTyped(String builtin) {
        return builtin != null && (builtin.equals("boolean") || RANGES.containsKey(builtin)
                || builtin.equals("decimal") || builtin.equals("float") || builtin.equals("double")
                || builtin.equals("hexBinary") || builtin.equals("base64Binary") || builtin.equals("language")
                || LEXICAL.containsKey(builtin));
    }

    /**
     * The pattern {@code re} of a restriction of the built-in datatype {@code builtin} (null: not known), valid and
     * without the author's literals; {@code .*} when it cannot be read. On a datatype whose values are rewritten by
     * their lexical form ({@link #isTyped}) the scrambled literals could no longer match any value of it, so the
     * pattern becomes {@code .*}, which every value matches.
     */
    String pattern(String re, String builtin) {
        if (isTyped(builtin)) {
            return keep(".*");
        }
        return pattern(re);
    }

    /** The pattern {@code re}, valid and without the author's literals; {@code .*} when it cannot be read. */
    String pattern(String re) {
        if (re.length() > MAX_PATTERN) {
            return keep(".*");
        }
        try {
            Walker w = new Walker(re);
            String out = w.regExp(false);
            if (w.at < re.length() || out.isEmpty()) {
                return keep(".*");
            }
            return out;
        } catch (IllegalArgumentException | StackOverflowError e) {
            return keep(".*");
        }
    }

    /** The longest pattern read, in characters, and the deepest nesting of groups and class subtractions. */
    static final int MAX_PATTERN = 8192;
    static final int MAX_DEPTH = 64;

    /** XML Schema 1.0 Part 2, Appendix F: the grammar of a pattern, read code point by code point. */
    private final class Walker {
        private final int[] cp;
        int at;

        Walker(String s) {
            this.cp = s.codePoints().toArray();
        }

        private int peek() {
            return at < cp.length ? cp[at] : -1;
        }

        private String str(int from, int to) {
            return new String(cp, from, to - from);
        }

        private IllegalArgumentException bad() {
            return new IllegalArgumentException();
        }

        /** regExp ::= branch ('|' branch)*, to the end or, inside a group, to its ')'. */
        String regExp(boolean group) {
            if (++depth > MAX_DEPTH) {
                throw bad();
            }
            try {
                return regExp0(group);
            } finally {
                depth--;
            }
        }

        private int depth;

        private String regExp0(boolean group) {
            StringBuilder out = new StringBuilder();
            StringBuilder run = new StringBuilder();
            boolean atom = false;
            while (at < cp.length) {
                int c = cp[at];
                if (c == ')') {
                    if (!group) {
                        throw bad();
                    }
                    break;
                }
                switch (c) {
                    case '|' -> {
                        flush(out, run);
                        out.append('|');
                        at++;
                        atom = false;
                    }
                    case '?', '*', '+' -> {
                        if (!atom) {
                            throw bad();
                        }
                        flush(out, run);
                        out.appendCodePoint(c);
                        at++;
                        atom = false;   // one quantifier per atom
                    }
                    case '{' -> {
                        if (!atom) {
                            throw bad();
                        }
                        flush(out, run);
                        out.append(quantity());
                        atom = false;
                    }
                    case '(' -> {
                        flush(out, run);
                        at++;
                        out.append('(').append(regExp(true));
                        if (peek() != ')') {
                            throw bad();
                        }
                        at++;
                        out.append(')');
                        atom = true;
                    }
                    case '[' -> {
                        flush(out, run);
                        out.append(charClass());
                        atom = true;
                    }
                    case '.' -> {
                        flush(out, run);
                        out.append('.');
                        at++;
                        atom = true;
                    }
                    case '\\' -> {
                        flush(out, run);
                        out.append(escape());
                        atom = true;
                    }
                    case ']', '}' -> throw bad();
                    default -> {
                        // a literal run is scrambled whole with its length: a quantifier after it still binds to
                        // the run's last character
                        run.appendCodePoint(c);
                        at++;
                        atom = true;
                    }
                }
            }
            flush(out, run);
            return out.toString();
        }

        private void flush(StringBuilder out, StringBuilder run) {
            if (run.length() == 0) {
                return;
            }
            String in = run.toString();
            String r = engine.text(in);
            if (r.codePointCount(0, r.length()) != in.codePointCount(0, in.length()) || r.isEmpty()) {
                throw bad();
            }
            if (r.matches(".*[.\\\\?*+{}()|\\[\\]\\-].*") && !in.matches(".*[.\\\\?*+{}()|\\[\\]\\-].*")) {
                throw bad();   // a literal never turns into syntax
            }
            out.append(r);
            run.setLength(0);
        }

        /** A quantity: {n}, {n,} or {n,m}; a number beyond five digits is replaced by a valid quantity. */
        private String quantity() {
            int start = at;
            at++;   // {
            int a = digits();
            boolean comma = false;
            int b = -1;
            if (peek() == ',') {
                comma = true;
                at++;
                if (peek() != '}') {
                    b = digits();
                }
            }
            if (peek() != '}') {
                throw bad();
            }
            at++;
            String text = str(start, at);
            boolean wide = text.replaceAll("[^0-9,]", "").length() > 0 && text.matches(".*[0-9]{6,}.*");
            if (!wide) {
                if (comma && b >= 0 && a > b) {
                    throw bad();
                }
                return text;
            }
            return comma ? (b < 0 ? "{0,}" : "{0,99999}") : "{1}";
        }

        private int digits() {
            int from = at;
            while (peek() >= '0' && peek() <= '9') {
                at++;
            }
            if (at == from) {
                throw bad();
            }
            String d = str(from, at);
            return d.length() > 9 ? Integer.MAX_VALUE : Integer.parseInt(d);
        }

        /** An escape outside a class: a single-character or multi-character escape, or a category escape. */
        private String escape() {
            int from = at;
            at++;   // backslash
            int e = peek();
            if (e < 0) {
                throw bad();
            }
            at++;
            if ("nrt\\|.-^?*+{}()[]".indexOf(e) >= 0 || "sSiIcCdDwW".indexOf(e) >= 0) {
                return str(from, at);
            }
            if (e == 'p' || e == 'P') {
                if (peek() != '{') {
                    throw bad();
                }
                int close = at;
                while (close < cp.length && cp[close] != '}') {
                    close++;
                }
                if (close >= cp.length || close == at + 1) {
                    throw bad();
                }
                String name = str(at + 1, close);
                if (!CATEGORIES.contains(name) && !BLOCKS.contains(name)) {
                    throw bad();   // a name Appendix F does not define is the author's
                }
                at = close + 1;
                return keep(str(from, at));
            }
            throw bad();
        }

        /** A character class expression, with its subtraction: ranges stay, runs of literal characters are scrambled. */
        private String charClass() {
            if (++depth > MAX_DEPTH) {
                throw bad();
            }
            try {
                return charClass0();
            } finally {
                depth--;
            }
        }

        private String charClass0() {
            StringBuilder out = new StringBuilder("[");
            StringBuilder run = new StringBuilder();
            at++;   // [
            if (peek() == '^') {
                out.append('^');
                at++;
            }
            int items = 0;
            while (true) {
                int c = peek();
                if (c < 0) {
                    throw bad();
                }
                if (c == ']') {
                    break;
                }
                items++;
                if (c == '[') {
                    throw bad();
                }
                if (c == '-') {
                    int next = at + 1 < cp.length ? cp[at + 1] : -1;
                    if (next == '[') {   // subtraction: -[charClassExpr]
                        flush(out, run);
                        at++;
                        out.append('-').append(charClass());
                        if (peek() != ']') {
                            throw bad();
                        }
                        break;
                    }
                    if (items == 1 || next == ']') {
                        flush(out, run);
                        out.append('-');
                        at++;
                        continue;
                    }
                    throw bad();
                }
                if (c == '\\') {
                    flush(out, run);
                    String esc = escape();
                    int single = single(esc);
                    if (single >= 0 && peek() == '-' && at + 1 < cp.length && cp[at + 1] != ']' && cp[at + 1] != '[') {
                        at++;
                        int end = endPoint();
                        if (end < single) {
                            throw bad();
                        }
                        out.append(range(single, esc, end, endText));
                        continue;
                    }
                    out.append(esc);
                    continue;
                }
                // a literal character: the start of a range, or part of a run
                int next = at + 1 < cp.length ? cp[at + 1] : -1;
                int after = at + 2 < cp.length ? cp[at + 2] : -1;
                if (next == '-' && after != ']' && after != '[' && after >= 0) {
                    flush(out, run);
                    at += 2;
                    int end = endPoint();
                    if (end < c) {
                        throw bad();
                    }
                    out.append(range(c, new String(Character.toChars(c)), end, endText));
                    continue;
                }
                run.appendCodePoint(c);
                at++;
            }
            flush(out, run);
            if (items == 0) {
                throw bad();
            }
            at++;   // ]
            return out.append(']').toString();
        }

        /**
         * A range of a class. A range can spell characters (a range {@code l-l} is the letter l, {@code 4-4} the digit
         * 4, and a few of them in a row an author's word or number), so only the ranges of the usual syntax stay:
         * the digits {@code 0-9}, and a range of two different ASCII characters that are neither letters nor digits.
         * Two ASCII letters of one case become the whole alphabet of that case; any other range with a digit
         * endpoint, and any range of equal endpoints or of other characters, becomes {@code 0-9}; a range with any
         * other letter endpoint is not read (the pattern becomes {@code .*}).
         */
        private String range(int start, String startText, int end, String endText) {
            if (Character.isLetter(start) || Character.isLetter(end)) {
                if (start < 128 && end < 128 && (Character.isLowerCase(start) && Character.isLowerCase(end)
                        || Character.isUpperCase(start) && Character.isUpperCase(end))) {
                    return Character.isLowerCase(start) ? "a-z" : "A-Z";
                }
                throw bad();
            }
            if (start == '0' && end == '9') {
                return "0-9";
            }
            if (start != end && start < 128 && end < 128 && !Character.isDigit(start) && !Character.isDigit(end)) {
                return startText + "-" + endText;
            }
            return "0-9";
        }

        /** The source text of the last range end read by {@link #endPoint}. */
        private String endText = "";

        /** The single character an escape stands for, or -1 when it stands for a set. */
        private int single(String esc) {
            return switch (esc.charAt(1)) {
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 's', 'S', 'i', 'I', 'c', 'C', 'd', 'D', 'w', 'W', 'p', 'P' -> -1;
                default -> esc.codePointAt(1);
            };
        }

        /** The end of a range: a literal or a single-character escape; advances past it and returns its code point. */
        private int endPoint() {
            int c = peek();
            if (c < 0 || c == '[' || c == ']' || c == '-') {
                throw bad();
            }
            int from = at;
            if (c == '\\') {
                String esc = escape();
                int s = single(esc);
                if (s < 0) {
                    throw bad();
                }
                endText = str(from, at);
                return s;
            }
            at++;
            endText = str(from, at);
            return c;
        }
    }
}

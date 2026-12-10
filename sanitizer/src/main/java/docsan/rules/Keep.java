package docsan.rules;

import docsan.xml.Namespaces;

import javax.xml.namespace.QName;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The validators of the {@code KEEP_*} kinds (PLAN.md 2.7, 3i): a value is kept only if it has the shape the format
 * specification gives that place. Every validator is a whole-value match; anything else is content. Each shape cites
 * its source; nothing here is taken from the gate's allowlist.
 *
 * <p>Public since M3-5 for the rewriters of kinds built outside this package (the VML value grammars of
 * {@code docsan.ooxml.common.VmlStyle} check their items with these shapes). Checking a value records nothing; only
 * {@link ValueRewriter} and those rewriters record what they keep.
 */
public final class Keep {
    private Keep() {
    }

    // ---- booleans ---------------------------------------------------------------------------------------------------

    /**
     * XML Schema {@code xsd:boolean} ({@code true false 1 0}); ECMA-376 Part 1, {@code ST_OnOff} (adds
     * {@code on off}); ECMA-376 Part 4, VML {@code ST_TrueFalse} (adds {@code t f}).
     */
    private static final Set<String> BOOLEANS = Set.of("true", "false", "1", "0", "on", "off", "t", "f");

    public static boolean bool(String v) {
        return BOOLEANS.contains(v);
    }

    // ---- numbers ----------------------------------------------------------------------------------------------------

    /** No leading zero: the canonical form the applications write (a leading zero is how identifiers look). */
    private static final Pattern INTEGER = Pattern.compile("[+-]?(?:0|[1-9]\\d{0,18})");

    /**
     * An XML Schema integer ({@code ST_DecimalNumber}, {@code xsd:int}, ...) in canonical form within the rule's range,
     * which the rule file must give (review M3-3-a finding 5); with a bound missing nothing is kept.
     */
    public static boolean integer(String v, Long min, Long max) {
        if (min == null || max == null || !INTEGER.matcher(v).matches()) {
            return false;
        }
        long n;
        try {
            n = Long.parseLong(v.startsWith("+") ? v.substring(1) : v);
        } catch (NumberFormatException e) {
            return false;
        }
        return (min == null || n >= min) && (max == null || n <= max);
    }

    /**
     * The significant digits of an integer in canonical form (added in review H-1b round 1, for {@code KEEP_INT ...
     * sig5}): its digits from the first non-zero one to the last non-zero one; 0 for zero. Applications write wide
     * numeric types (an angle in 60000ths of a degree, a length in EMU, a percentage in 1000ths) as a few digits
     * followed by zeros; a value with six or more significant digits is one an author or a generator chose.
     */
    public static int significant(String v) {
        String digits = v.replaceFirst("^[+-]", "").replaceFirst("^0+", "").replaceFirst("0+$", "");
        return digits.length();
    }

    /** The most items a kept list of integers holds (review M5-3-a F1); a longer list is scrambled. */
    static final int MAX_LIST = 64;

    /**
     * A whitespace-separated list of integers, at most {@link #MAX_LIST} of them, each within {@code min..max} (added in M5-3, for the list types of
     * DrawingML diagrams: {@code dgm:ST_Ints}, {@code dgm:ST_UnsignedInts}). Not blank.
     */
    public static boolean integers(String v, Long min, Long max) {
        if (v.isBlank()) {
            return false;
        }
        String[] items = v.strip().split("[ \t\n\r]+");
        if (items.length > MAX_LIST) {
            return false;   // review M5-3-a F1: a list is never a column of numbers
        }
        for (String s : items) {
            if (!integer(s, min, max)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A measure: a decimal number, then optionally a unit, with as many digits as the unit's values need and no more
     * (review M3-3-a finding 5: a kept measure must not be able to carry a long number).
     * <ul>
     *   <li>No unit, or {@code emu}: an integer of at most 14 digits within +-27273042316900, the range of
     *       {@code ST_Coordinate} (ECMA-376 Part 1, DrawingML), the widest unitless measure of the schemas (EMUs need
     *       six digits and more: 914400 per inch); or a decimal of at most 5 integer and 4 fraction digits (VML
     *       fractions, plain numbers such as line spacing).</li>
     *   <li>{@code mm cm in pt pc pi} ({@code ST_UniversalMeasure}), {@code px em ex} (VML, ECMA-376 Part 4): at most
     *       5 integer and 4 fraction digits (99999 pt is about 35 m, beyond any page or drawing).</li>
     *   <li>{@code %} ({@code ST_Percentage}): at most 4 integer and 4 fraction digits.</li>
     *   <li>{@code f}, {@code fd} (VML 16.16 fixed point and fixed-point degrees): an integer within the signed 32-bit
     *       range the fixed-point form has (65536f is 1.0; 23592960fd is 360 degrees).</li>
     * </ul>
     */
    private static final Pattern SHORT_HEX = Pattern.compile("[0-9A-Fa-f]{4}");

    /**
     * A {@code w:ST_ShortHexNumber} (ECMA-376 Part 1: two octets, written as exactly four hexadecimal digits) whose
     * number is within {@code min..max} (added in M3-8, for the character codes of a check-box content control's
     * symbols, [MS-DOCX] CT_SdtCheckboxSymbol): at most four hex digits, so no checkable token.
     */
    public static boolean shortHex(String v, Long min, Long max) {
        if (!SHORT_HEX.matcher(v).matches()) {
            return false;
        }
        long n = Long.parseLong(v, 16);
        return (min == null || n >= min) && (max == null || n <= max);
    }

    private static final Pattern MEASURE = Pattern.compile(
            "([+-]?)(\\d*)(?:\\.(\\d*))?(mm|cm|in|pt|pc|pi|px|em|ex|%|fd|f|emu)?");
    private static final long COORDINATE = 27273042316900L;

    public static boolean measure(String v) {
        Matcher m = MEASURE.matcher(v);
        if (!m.matches()) {
            return false;
        }
        String in = m.group(2);
        String frac = m.group(3);
        String unit = m.group(4) == null ? "" : m.group(4);
        if (in.isEmpty() && (frac == null || frac.isEmpty())) {
            return false;
        }
        int fd = frac == null ? 0 : frac.length();
        switch (unit) {
            case "", "emu" -> {
                if (frac == null) {
                    return in.length() <= 14 && Long.parseLong(in) <= COORDINATE;
                }
                return in.length() <= 5 && fd <= 4;
            }
            case "%" -> {
                return in.length() <= 4 && fd <= 4;
            }
            case "f", "fd" -> {
                if (frac != null || in.length() > 10) {
                    return false;
                }
                long n = Long.parseLong(in);
                return m.group(1).equals("-") ? n <= 2147483648L : n <= 2147483647L;
            }
            default -> {
                return in.length() <= 5 && fd <= 4;
            }
        }
    }

    private static final Pattern SHORT_NUMBER = Pattern.compile("[+-]?(\\d*)(?:\\.(\\d*))?%?");

    /**
     * A short number (added in M5-3, review M5-3-a F1; rule argument {@code short} of {@code KEEP_MEASURE}): the
     * value of a slot whose schema type is an unbounded {@code xsd:double} or {@code xsd:int} that holds a layout
     * number (a constraint, a factor, a rotation, a parameter). A sign, digits, an optional fraction and an optional
     * {@code %}, no exponent; at most 6 integer digits, at most 6 fraction digits and at most 6 significant digits
     * (from the first non-zero digit to the last non-zero one), so no run of seven digits or more survives and what
     * does survive is a number a layout has, not one an author chose.
     */
    public static boolean shortNumber(String v) {
        Matcher m = SHORT_NUMBER.matcher(v);
        if (!m.matches()) {
            return false;
        }
        String in = m.group(1);
        String frac = m.group(2) == null ? "" : m.group(2);
        if (in.isEmpty() && frac.isEmpty() || in.length() > 6 || frac.length() > 6) {
            return false;
        }
        String digits = (in + frac).replaceFirst("^0+", "").replaceFirst("0+$", "");
        return digits.length() <= 6;
    }

    private static final Pattern SMALL_NUMBER = Pattern.compile("-?\\d{1,2}(?:\\.\\d{1,4})?");

    /**
     * A small layout number (added in review H-1c round 1; rule argument {@code small} of {@code KEEP_MEASURE}): an
     * optional minus, at most two integer digits and at most four fraction digits, no exponent. For slots whose
     * schema type is an unbounded {@code xsd:double} but whose values are a few pixels or points: the descent Excel
     * writes on rows ({@code x14ac:dyDescent}, 0.25, 0.2, 0.3) and a sparkline's line weight (0.75, 1.25).
     */
    public static boolean smallNumber(String v) {
        return SMALL_NUMBER.matcher(v).matches();
    }

    private static final Pattern TINT = Pattern.compile("-?(?:0|1)(?:\\.\\d+)?|-?\\.\\d+");

    /**
     * A SpreadsheetML colour tint (added in review H-1c round 1; rule argument {@code tint} of {@code KEEP_MEASURE}):
     * ECMA-376 Part 1, 18.3.1.15 (color/@tint): a number from -1.0 to 1.0. Kept only within that range and with at
     * most five significant digits, so Excel's 17-digit tints ({@code 0.39997558519241921}) are scrambled.
     */
    public static boolean tint(String v) {
        if (!TINT.matcher(v).matches()) {
            return false;
        }
        java.math.BigDecimal d = new java.math.BigDecimal(v);
        if (d.abs().compareTo(java.math.BigDecimal.ONE) > 0) {
            return false;
        }
        String digits = v.replace("-", "").replace(".", "").replaceFirst("^0+", "").replaceFirst("0+$", "");
        return digits.length() <= 5;
    }

    private static final Pattern WIDTH =Pattern.compile("(\\d{1,3})(?:\\.(\\d{1,10}))?");

    /**
     * A SpreadsheetML column width in characters (added in M4-1, review M4-1-b finding 1; rule argument
     * {@code KEEP_MEASURE chars}): an unsigned decimal from 0 to 255 (the widest column Excel allows; ECMA-376 Part
     * 1, col, measures widths in characters of the default font), with up to ten decimals, because Excel stores
     * widths in 1/256 of a character and writes up to eight ({@code 10.7109375}).
     */
    private static final Pattern INCHES = Pattern.compile("\\d{1,2}(?:\\.\\d{1,17})?");

    /**
     * A page margin in inches (added in review M4-5-a; {@code x:pageMargins}, {@code c:pageMargins},
     * {@code cx:pageMargins}, xsd:double in ECMA-376 Part 1, 18.3.1.62 and 21.2.2.133): a non-negative number below
     * 100 with up to 17 decimals, so LibreOffice's precision ({@code 1.05277777777778}: a centimetre measure
     * converted) is kept rather than scrambled into another margin.
     */
    public static boolean inches(String v) {
        return INCHES.matcher(v).matches();
    }

    public static boolean columnWidth(String v) {
        Matcher m = WIDTH.matcher(v);
        if (!m.matches()) {
            return false;
        }
        int in = Integer.parseInt(m.group(1));
        return in < 255 || in == 255 && (m.group(2) == null || m.group(2).chars().allMatch(c -> c == '0'));
    }

    // ---- colours ----------------------------------------------------------------------------------------------------

    /**
     * Colour names: the sixteen HTML 4.01 colour names (VML colour attributes, ECMA-376 Part 4,
     * take them) and the CSS 2.1 system colours (CSS 2.1, 18.2), which VML also accepts. Matched without case.
     */
    private static final Set<String> COLOR_NAMES = Set.of(
            "black", "silver", "gray", "white", "maroon", "red", "purple", "fuchsia", "green", "lime", "olive",
            "yellow", "navy", "blue", "teal", "aqua",
            "activeborder", "activecaption", "appworkspace", "background", "buttonface", "buttonhighlight",
            "buttonshadow", "buttontext", "captiontext", "graytext", "highlight", "highlighttext", "inactiveborder",
            "inactivecaption", "inactivecaptiontext", "infobackground", "infotext", "menu", "menutext", "scrollbar",
            "threeddarkshadow", "threedface", "threedhighlight", "threedlightshadow", "threedshadow", "window",
            "windowframe", "windowtext");

    /**
     * {@code ST_HexColorRGB} (6 hex digits, ECMA-376 Part 1, WordprocessingML and DrawingML), SpreadsheetML ARGB
     * ({@code ST_UnsignedIntHex}, 8 hex digits), {@code ST_HexColorAuto} ({@code auto}); VML
     * colours (ECMA-376 Part 4, VML): {@code #rgb}, {@code #rrggbb}, a colour name, {@code rgb(r,g,b)},
     * {@code fill}/{@code line} with an optional {@code darken(n)}/{@code lighten(n)}, each optionally followed by a
     * scheme-colour index of at most four digits in brackets ({@code #4f81bd [3204]}).
     */
    private static final Pattern COLOR = Pattern.compile(
            "(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8}|#[0-9A-Fa-f]{3}|#[0-9A-Fa-f]{6}|#[0-9A-Fa-f]{8}|auto"
                    + "|rgb\\(\\s*\\d{1,3}\\s*,\\s*\\d{1,3}\\s*,\\s*\\d{1,3}\\s*\\)"
                    + "|(?:fill|line)(?:\\s+(?:darken|lighten)\\(\\d{1,3}\\))?"
                    + "|([A-Za-z]{3,19}))"
                    + "(?:\\s*\\[\\d{1,4}\\])?");

    public static boolean color(String v) {
        Matcher m = COLOR.matcher(v);
        if (!m.matches()) {
            return false;
        }
        return m.group(1) == null || COLOR_NAMES.contains(m.group(1).toLowerCase(Locale.ROOT));
    }

    // ---- languages --------------------------------------------------------------------------------------------------

    private static final Set<String> LANGUAGES = languages();
    private static final Set<String> REGIONS = regions();
    /** ISO 15924 codes that are not Unicode script aliases (so {@code Character.UnicodeScript} does not know them). */
    private static final Set<String> SCRIPT_EXTRAS = Set.of("hans", "hant", "hanb", "jpan", "kore", "jamo", "aran",
            "latf", "latg", "cyrs", "syre", "syrj", "syrn", "zsye", "zsym", "zmth", "zxxx", "zyyy", "zinh", "zzzz");
    private static final Pattern TAG = Pattern.compile(
            "([A-Za-z]{2,3})(?:-([A-Za-z]{4}))?(?:-([A-Za-z]{2}|\\d{3}))?");
    private static final Pattern LCID = Pattern.compile("[0-9A-Fa-f]{4}");

    /**
     * A language tag (ECMA-376 Part 1, {@code ST_Lang}: an RFC 4646/BCP 47 tag or a 4-hex-digit language
     * code). Kept: a language subtag the JDK's ISO 639 and CLDR data know, an optional ISO 15924 script, an optional
     * ISO 3166 or UN M.49 region; or {@code x-none}, the private-use "no language" tag Word writes (RFC 5646
     * private use; only that one). Any other subtag (variants, extensions, private use) can carry arbitrary text and is not kept.
     */
    public static boolean lang(String v) {
        if (LCID.matcher(v).matches() || v.equals("x-none")) {
            return true;
        }
        Matcher m = TAG.matcher(v);
        if (!m.matches() || !LANGUAGES.contains(m.group(1).toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (m.group(2) != null && !script(m.group(2))) {
            return false;
        }
        return m.group(3) == null || REGIONS.contains(m.group(3).toUpperCase(Locale.ROOT))
                || AREAS.contains(m.group(3));
    }

    /**
     * An HTML {@code lang}: a well-formed BCP 47 tag (RFC 5646) of a registered ISO 639-1 or 639-2 language, an
     * optional ISO 15924 script and an optional ISO 3166-1 alpha-2 region or UN M.49 area, from the lists in
     * {@code docsan/lang/} (review M6-1 F3). No LCID form, no variant, extension or private use: HTML takes BCP 47 only,
     * and every other subtag could carry typed text.
     */
    public static boolean bcp47(String v) {
        Matcher m = TAG.matcher(v);
        if (!m.matches() || !ISO639.contains(m.group(1).toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (m.group(2) != null && !script(m.group(2))) {
            return false;
        }
        return m.group(3) == null || ISO3166.contains(m.group(3).toLowerCase(Locale.ROOT));
    }

    private static Set<String> list(String name) {
        try (java.io.InputStream in = Keep.class.getResourceAsStream("/docsan/lang/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing resource docsan/lang/" + name);
            }
            Set<String> out = new HashSet<>();
            for (String l : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if (!l.isBlank() && !l.startsWith("#")) {
                    out.add(l.trim());
                }
            }
            return Set.copyOf(out);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static final Set<String> ISO639 = list("iso639.txt");
    private static final Set<String> ISO3166 = list("regions.txt");
    /** UN M.49 area codes BCP 47 allows as a region (the numeric entries of regions.txt). */
    private static final Set<String> AREAS = Set.copyOf(ISO3166.stream().filter(x -> Character.isDigit(x.charAt(0)))
            .toList());

    private static boolean script(String s) {
        if (SCRIPT_EXTRAS.contains(s.toLowerCase(Locale.ROOT))) {
            return true;
        }
        try {
            Character.UnicodeScript.forName(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Set<String> languages() {
        Set<String> out = new HashSet<>();
        for (String l : Locale.getISOLanguages()) {
            out.add(l);
            try {
                out.add(Locale.of(l).getISO3Language());
            } catch (java.util.MissingResourceException e) {
                // no three-letter form
            }
        }
        for (Locale l : Locale.getAvailableLocales()) {
            if (!l.getLanguage().isEmpty()) {
                out.add(l.getLanguage());
            }
        }
        return Set.copyOf(out);
    }

    private static Set<String> regions() {
        return Set.copyOf(Set.of(Locale.getISOCountries()));
    }

    // ---- fonts ------------------------------------------------------------------------------------------------------

    /**
     * A font name (decision 8, PLAN.md 3i): what selects a font resource by name. D9 lets a real font name survive,
     * a corporate one included (the deny-list is the remedy); it does not let a font slot carry data (review M3-3-a
     * finding 4). So a kept font name
     * <ul>
     *   <li>has at most 31 characters, the length of a face name in a Windows {@code LOGFONT} ({@code LF_FACESIZE}
     *       32 with its terminator), and no leading or trailing space;</li>
     *   <li>is made of words of letters and marks (any script), separated by single spaces or hyphens, with a period
     *       allowed after a word ({@code St. Ryde});</li>
     *   <li>may hold at most two words of digits, each of one or two digits ({@code Wingdings 2},
     *       {@code Frutiger LT 55 Roman}); a word never mixes letters and digits;</li>
     *   <li>or is one of the six theme-font references of DrawingML ({@code +mj-lt}, {@code +mn-ea}, ...).</li>
     * </ul>
     * Anything else (a digit run of three or more, {@code @ / \ : ; % , _}, a mail address, a path) is content.
     */
    private static final Pattern THEME_FONT = Pattern.compile("\\+m[jn]-(lt|ea|cs)");
    private static final Pattern FONT_WORD = Pattern.compile("[\\p{L}\\p{M}]+\\.?|\\d{1,2}");

    public static boolean font(String v) {
        if (THEME_FONT.matcher(v).matches()) {
            return true;
        }
        if (v.isEmpty() || v.length() > 31) {
            return false;
        }
        String[] words = v.split("[ -]", -1);
        int digitWords = 0;
        for (String w : words) {
            if (!FONT_WORD.matcher(w).matches()) {
                return false;
            }
            if (Character.isDigit(w.charAt(0)) && ++digitWords > 2) {
                return false;
            }
        }
        return !Character.isDigit(words[0].charAt(0));
    }

    // ---- enumerations -----------------------------------------------------------------------------------------------

    static boolean enumValue(String v, Set<String> vocab, boolean list) {
        if (!list) {
            return vocab.contains(v);
        }
        String[] items = v.strip().split("[ \t\n\r]+");
        if (v.isBlank()) {
            return false;
        }
        for (String s : items) {
            if (!vocab.contains(s)) {
                return false;
            }
        }
        return true;
    }

    // ---- references -------------------------------------------------------------------------------------------------

    private static final int MAX_COLUMN = 16384;   // column XFD: the SpreadsheetML grid of ECMA-376 Part 1
    private static final int MAX_ROW = 1048576;
    private static final Pattern CELL = Pattern.compile("\\$?([A-Z]{1,3})\\$?(\\d{1,7})");
    private static final Pattern COLUMN = Pattern.compile("\\$?([A-Z]{1,3})");
    private static final Pattern ROW = Pattern.compile("\\$?(\\d{1,7})");
    private static final Pattern INDEX = Pattern.compile("[+-]?(?:0|[1-9]\\d{0,9})");

    /**
     * One A1 reference or range (ECMA-376 Part 1, {@code ST_Ref}, {@code ST_CellRef}): a cell, a
     * cell range, a column range or a row range, inside the grid.
     */
    static boolean cell(String v) {
        int colon = v.indexOf(':');
        if (colon < 0) {
            return oneCell(v);
        }
        String a = v.substring(0, colon);
        String b = v.substring(colon + 1);
        if (oneCell(a) && oneCell(b)) {
            return true;
        }
        Matcher ca = COLUMN.matcher(a);
        Matcher cb = COLUMN.matcher(b);
        if (ca.matches() && cb.matches()) {
            return column(ca.group(1)) && column(cb.group(1));
        }
        Matcher ra = ROW.matcher(a);
        Matcher rb = ROW.matcher(b);
        return ra.matches() && rb.matches() && row(ra.group(1)) && row(rb.group(1));
    }

    /** A whitespace-separated list of {@link #cell} references ({@code ST_Sqref}). */
    static boolean cells(String v) {
        if (v.isBlank()) {
            return false;
        }
        for (String s : v.strip().split("[ \t\n\r]+")) {
            if (!cell(s)) {
                return false;
            }
        }
        return true;
    }

    private static boolean oneCell(String s) {
        Matcher m = CELL.matcher(s);
        return m.matches() && column(m.group(1)) && row(m.group(2));
    }

    private static boolean column(String letters) {
        int n = 0;
        for (int i = 0; i < letters.length(); i++) {
            n = n * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return n <= MAX_COLUMN;
    }

    private static boolean row(String digits) {
        long r = Long.parseLong(digits);
        return r >= 1 && r <= MAX_ROW;
    }

    /** Office's VML shape ids: {@code _x0000_}, a type letter, the shape's number (added in M4-4). */
    private static final Pattern VML_SHAPE_ID = Pattern.compile("_x0000_[sti](0|[1-9][0-9]{0,5})");

    /**
     * A VML shape id as Office writes it (added in M4-4): {@code _x0000_} (the escaped NUL Office prefixes its
     * generated ids with), {@code s} for a shape, {@code t} for a shape type, {@code i} for Word's inline objects, and
     * the shape's number in canonical form, at most six digits (review M4-4-c: Office numbers shapes block * 1024 +
     * n, so six digits cover 976 blocks; a longer run would be kept as a number token). The number is assigned by the application in
     * the blocks of 1024 a drawing's {@code o:idmap} lists ([MS-ODRAW] 2.2.2 OfficeArtFDGG: shape ids by cluster;
     * ECMA-376 Part 4, idmap), and a worksheet's control, OLE object and comment name the shape by it
     * ({@code shapeId}, Part 1, 18.3.1.19, 18.3.1.59): structure, not content (PLAN.md 3i "Internal references").
     * Any other id is scrambled as text.
     */
    public static boolean vmlShapeId(String v) {
        return VML_SHAPE_ID.matcher(v).matches();
    }

    /**
     * An index or id the application assigns: an integer of the schemas' 32-bit types, {@code ST_DecimalNumber}
     * ({@code xsd:int}) and {@code ST_UnsignedDecimalNumber} / {@code xsd:unsignedInt}, so within
     * [-2147483648, 4294967295], in canonical form (no leading zero) (review M3-3-a finding 5). Random 32-bit ids
     * belong under {@code IDENT decimal}.
     */
    static boolean index(String v) {
        if (!INDEX.matcher(v).matches()) {
            return false;
        }
        long n = Long.parseLong(v.startsWith("+") ? v.substring(1) : v);
        return n >= -2147483648L && n <= 4294967295L;
    }

    // ---- namespaces (ECMA-376 Part 3) --------------------------------------------------------------------------------

    private static final Pattern NCNAME = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}._\\-\\p{M}]*");

    /** A namespace URI the specifications define ({@link Namespaces#known}), or the empty string (no namespace). */
    static boolean nsUri(String v) {
        return v.isEmpty() || Namespaces.known(v);
    }

    /**
     * A list of prefixes, each declared where the attribute stands (ECMA-376 Part 3, the {@code Ignorable},
     * {@code MustUnderstand} and {@code Requires} attributes: whitespace-delimited lists of namespace prefixes).
     */
    static boolean prefixes(String v, UnaryOperator<String> scope) {
        if (v.isBlank()) {
            return false;
        }
        for (String p : v.strip().split("[ \t\n\r]+")) {
            if (!NCNAME.matcher(p).matches() || !Prefixes.acceptable(p) || scope.apply(p) == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * A list of qualified names {@code prefix:local} or {@code prefix:*}, each prefix declared and bound to a namespace
     * the specifications define (ECMA-376 Part 3, the {@code ProcessContent}, {@code PreserveElements} and
     * {@code PreserveAttributes} attributes), each prefix {@linkplain Prefixes#acceptable acceptable}, and each local
     * name one {@code names} knows (an element or attribute name of the rule set: review M3-3-a finding 1). With no
     * {@code names}, only {@code prefix:*} entries are kept.
     */
    static boolean qnames(String v, UnaryOperator<String> scope, Predicate<QName> names) {
        if (v.isBlank()) {
            return false;
        }
        for (String q : v.strip().split("[ \t\n\r]+")) {
            int colon = q.indexOf(':');
            if (colon <= 0) {
                return false;
            }
            String p = q.substring(0, colon);
            String local = q.substring(colon + 1);
            if (!NCNAME.matcher(p).matches() || !(local.equals("*") || NCNAME.matcher(local).matches())) {
                return false;
            }
            String uri = scope.apply(p);
            if (uri == null || !Namespaces.known(uri) || !Prefixes.acceptable(p)) {
                return false;
            }
            if (!local.equals("*") && (names == null || !names.test(new QName(uri, local)))) {
                return false;
            }
        }
        return true;
    }
}

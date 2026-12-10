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
        ALNUM,
        /**
         * Added in M3-6 (review M3-6-a finding 3): eight hex digits whose value is 1 to 0x7FFFFFFF, as [MS-DOCX]
         * requires of {@code w14:paraId} and {@code w14:textId}. As {@link #HEX}, with the first digit 0-7 and the
         * value never zero. A value that is not eight hex digits is not of this shape.
         */
        HEX31,
        /**
         * Added in M3-6 (review M3-6-a finding 2): a decimal integer that is a signed 32-bit value (content-control
         * and HTML-division ids, which Word reads as {@code int}). Sign and digit count kept, a leading zero stays,
         * and the result is within -2147483648..2147483647. A value that is not an optional sign and 1 to 10 ASCII
         * digits is not of this shape.
         */
        INT32,
        /**
         * Added in M5-2 (review M5-2-a finding 1): an {@code xsd:unsignedInt} drawn at random by the application
         * (PowerPoint's slide creation ids, {@code pc:ST_CreationId}, which {@code p14:creationId/@val} holds). 1 to 10
         * ASCII digits, no sign (the rule's caller drops a leading {@code +}, which names the same number); digit
         * count kept, a leading zero stays, and the result is within 0..4294967295. Anything else is not of this
         * shape.
         */
        UINT32,
        /**
         * Added in M5-3: a DrawingML diagram model id ({@code dgm:ST_ModelId}, the union of {@code xsd:int} and
         * {@code s:ST_Guid}, ECMA-376 Part 4, dml-diagram.xsd): a value that is a GUID is regenerated as {@link #GUID},
         * one that is a signed 32-bit integer as {@link #INT32}, so the same id maps alike in a diagram's data and
         * drawing parts and stays a value of the type. Never drawn as itself: {@code docsan.rules.ValueRewriter}
         * dispatches to the member shape; anything else is not of this shape.
         */
        MODEL,
        /**
         * Added in H-2: a Windows security descriptor in SDDL ([MS-DTYP] 2.5.1), as a SpreadsheetML protected range
         * names the users who may edit it without its password. Never drawn as itself: {@link Sddl}
         * keeps the grammar's tokens and well-known SIDs and regenerates the rest; a value outside its grammar is not
         * of this shape.
         */
        SDDL
    }

    private static final Pattern HEX31_FORM = Pattern.compile("[0-9A-Fa-f]{8}");
    private static final Pattern INT32_FORM = Pattern.compile("[+-]?[0-9]{1,10}");
    private static final Pattern UINT32_FORM = Pattern.compile("[0-9]{1,10}");
    private static final int[] OCTAL_CPS = "01234567".chars().toArray();
    private static final int[] DIGIT_CPS = "0123456789".chars().toArray();
    private static final int[] NONZERO_CPS = "123456789".chars().toArray();
    private static final int[] ONE_TWO_CPS = "12".chars().toArray();
    private static final int[] ONE_TO_FOUR_CPS = "1234".chars().toArray();

    /** Whether {@code v} has the form of {@code shape} (the bounded shapes only; the others accept any value). */
    public static boolean form(Shape shape, String v) {
        return switch (shape) {
            case HEX31 -> HEX31_FORM.matcher(v).matches();
            case INT32 -> INT32_FORM.matcher(v).matches();
            case UINT32 -> UINT32_FORM.matcher(v).matches() && Long.parseLong(v) <= 0xFFFFFFFFL;
            case MODEL -> GUID.matcher(v).matches() || INT32_FORM.matcher(v).matches() && inBounds(Shape.INT32, v);
            case SDDL -> Sddl.parses(v);
            default -> true;
        };
    }

    /**
     * The shape a value of {@code shape} is drawn in (added in M5-3): the member shape of {@link Shape#MODEL} the value
     * has ({@link Shape#GUID} or {@link Shape#INT32}; call only for a value of the shape's {@link #form}), else the
     * shape itself.
     */
    public static Shape drawn(Shape shape, String v) {
        if (shape == Shape.MODEL) {
            return GUID.matcher(v).matches() ? Shape.GUID : Shape.INT32;
        }
        return shape;
    }

    /** Whether a regenerated {@code v} (case-folded) is within the bounds of {@code shape}. */
    static boolean inBounds(Shape shape, String v) {
        return switch (shape) {
            case HEX31 -> {
                long n = Long.parseLong(v, 16);
                yield n >= 1 && n <= 0x7FFFFFFFL;
            }
            case INT32 -> {
                long n = Long.parseLong(v.startsWith("+") ? v.substring(1) : v);
                yield n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE;
            }
            case UINT32 -> Long.parseLong(v) <= 0xFFFFFFFFL;
            default -> true;
        };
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
        int digits = (int) original.chars().filter(c -> c >= '0' && c <= '9').count();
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
                case HEX31 -> c = k == 0 ? OCTAL_CPS : lower ? LOWER_CPS : UPPER_CPS;
                case INT32 -> {
                    if (cp >= '0' && cp <= '9') {
                        boolean leading = prev < '0' || prev > '9';
                        c = !leading ? DIGIT_CPS : cp == '0' ? null : digits == 10 ? ONE_TWO_CPS : NONZERO_CPS;
                    }
                }
                case UINT32 -> {
                    if (cp >= '0' && cp <= '9') {
                        boolean leading = prev < '0' || prev > '9';
                        c = !leading ? DIGIT_CPS : cp == '0' ? null : digits == 10 ? ONE_TO_FOUR_CPS : NONZERO_CPS;
                    }
                }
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

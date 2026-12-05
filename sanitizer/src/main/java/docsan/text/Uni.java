package docsan.text;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Character classes as CONTRACT 1.7 defines them and as the gate compares them (PLAN.md 3c).
 *
 * <ul>
 *   <li>Category: the two-letter Unicode general category ({@code Lu}, {@code Nd}, ...).</li>
 *   <li>Name word ("script"): the first word of the character's Unicode name ({@code LATIN}, {@code CJK},
 *       {@code FULLWIDTH}). Not {@link Character.UnicodeScript}, which calls fullwidth letters {@code LATIN}.</li>
 *   <li>Block: {@link Character.UnicodeBlock}; the scramble pools are per block (3c).</li>
 *   <li>Digit base: for a decimal digit, the code point of the zero of its block.</li>
 *   <li>Mask: for a letter {@code <category:word>}, for a decimal digit {@code <Nd:HEX>} with the base in upper-case
 *       hex, for anything else the character itself. Scrambling must keep the mask of every position.</li>
 * </ul>
 *
 * Everything works on code points, never on {@code char}: an unpaired surrogate is one code point of category
 * {@code Cs}, so it is "other" and keeps its place.
 *
 * Java 21 carries Unicode 15.0, as the gate's Python 3.12 does. The one known difference is the name word of the
 * Tangut ideographs: Java names them ({@code TANGUT}), Python has no name ({@code UNKNOWN}). Both sides agree as
 * long as a Tangut ideograph becomes another one, which the per-block pools guarantee ({@code gate-issues/009}).
 */
public final class Uni {
    /** Name word of a code point that has no name (unassigned). */
    public static final String NO_NAME = "UNKNOWN";

    /** Scripts tokenized by adjacent pairs instead of by words (CONTRACT 1.7). */
    public static final Set<String> PAIR_SCRIPTS =
            Set.of("CJK", "HIRAGANA", "KATAKANA", "HANGUL", "THAI", "LAO", "KHMER", "MYANMAR");

    /** What a code point is to the tokenizer. */
    public enum Cls {
        /** A letter (L*) whose script is not a pair script. */
        LETTER,
        /** A letter of a pair script. */
        PAIR_LETTER,
        /** A combining mark (M*). */
        MARK,
        /** A decimal digit (Nd). */
        DIGIT,
        /** Anything else: copied unchanged. */
        OTHER;

        public boolean isLetter() {
            return this == LETTER || this == PAIR_LETTER;
        }
    }

    private static final Cls[] CLS = Cls.values();
    /** Lazily filled class per code point; 0 = not computed yet, otherwise ordinal + 1. Benign races only. */
    private static final byte[] CLS_CACHE = new byte[Character.MAX_CODE_POINT + 1];
    private static final ConcurrentHashMap<Integer, String> WORD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, String> MASK_CACHE = new ConcurrentHashMap<>();

    private Uni() {
    }

    /** The two-letter general category, as Python's {@code unicodedata.category} spells it. */
    public static String category(int cp) {
        return categoryCode(Character.getType(cp));
    }

    /** The two-letter code of a {@link Character#getType} value. */
    public static String categoryCode(int javaType) {
        return switch (javaType) {
            case Character.UPPERCASE_LETTER -> "Lu";
            case Character.LOWERCASE_LETTER -> "Ll";
            case Character.TITLECASE_LETTER -> "Lt";
            case Character.MODIFIER_LETTER -> "Lm";
            case Character.OTHER_LETTER -> "Lo";
            case Character.NON_SPACING_MARK -> "Mn";
            case Character.COMBINING_SPACING_MARK -> "Mc";
            case Character.ENCLOSING_MARK -> "Me";
            case Character.DECIMAL_DIGIT_NUMBER -> "Nd";
            case Character.LETTER_NUMBER -> "Nl";
            case Character.OTHER_NUMBER -> "No";
            case Character.SPACE_SEPARATOR -> "Zs";
            case Character.LINE_SEPARATOR -> "Zl";
            case Character.PARAGRAPH_SEPARATOR -> "Zp";
            case Character.CONTROL -> "Cc";
            case Character.FORMAT -> "Cf";
            case Character.PRIVATE_USE -> "Co";
            case Character.SURROGATE -> "Cs";
            case Character.UNASSIGNED -> "Cn";
            case Character.DASH_PUNCTUATION -> "Pd";
            case Character.START_PUNCTUATION -> "Ps";
            case Character.END_PUNCTUATION -> "Pe";
            case Character.CONNECTOR_PUNCTUATION -> "Pc";
            case Character.OTHER_PUNCTUATION -> "Po";
            case Character.INITIAL_QUOTE_PUNCTUATION -> "Pi";
            case Character.FINAL_QUOTE_PUNCTUATION -> "Pf";
            case Character.MATH_SYMBOL -> "Sm";
            case Character.CURRENCY_SYMBOL -> "Sc";
            case Character.MODIFIER_SYMBOL -> "Sk";
            case Character.OTHER_SYMBOL -> "So";
            default -> throw new IllegalArgumentException("unknown character type " + javaType);
        };
    }

    public static boolean isLetter(int cp) {
        int t = Character.getType(cp);
        return t == Character.UPPERCASE_LETTER || t == Character.LOWERCASE_LETTER || t == Character.TITLECASE_LETTER
                || t == Character.MODIFIER_LETTER || t == Character.OTHER_LETTER;
    }

    public static boolean isMark(int cp) {
        int t = Character.getType(cp);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK
                || t == Character.ENCLOSING_MARK;
    }

    public static boolean isDigit(int cp) {
        return Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER;
    }

    /**
     * First word of the Unicode name, up to the first space; {@link #NO_NAME} for a code point without a name.
     * Where the JDK has no name of its own it builds one from the block, whose first word is the script word
     * the Unicode name would start with (CJK, HANGUL, TANGUT).
     */
    public static String nameWord(int cp) {
        if (cp >= 'A' && cp <= 'Z' || cp >= 'a' && cp <= 'z') {
            return "LATIN";
        }
        return WORD_CACHE.computeIfAbsent(cp, Uni::computeNameWord);
    }

    private static String computeNameWord(int cp) {
        String name = Character.getName(cp);
        if (name == null || name.isEmpty()) {
            return NO_NAME;
        }
        int sp = name.indexOf(' ');
        return (sp < 0 ? name : name.substring(0, sp)).intern();
    }

    /** The Unicode block, or null for a code point outside every block. */
    public static Character.UnicodeBlock block(int cp) {
        return Character.UnicodeBlock.of(cp);
    }

    /** For a decimal digit, the code point of the zero of its block; -1 for anything else. */
    public static int digitBase(int cp) {
        if (!isDigit(cp)) {
            return -1;
        }
        int v = Character.digit(cp, 10);
        if (v < 0) {
            throw new IllegalStateException("decimal digit without a value: U+" + Integer.toHexString(cp));
        }
        return cp - v;
    }

    /** The tokenizer's class of a code point. */
    public static Cls cls(int cp) {
        byte b = CLS_CACHE[cp];
        if (b != 0) {
            return CLS[b - 1];
        }
        Cls c = computeCls(cp);
        CLS_CACHE[cp] = (byte) (c.ordinal() + 1);
        return c;
    }

    private static Cls computeCls(int cp) {
        if (isLetter(cp)) {
            return PAIR_SCRIPTS.contains(nameWord(cp)) ? Cls.PAIR_LETTER : Cls.LETTER;
        }
        if (isMark(cp)) {
            return Cls.MARK;
        }
        if (isDigit(cp)) {
            return Cls.DIGIT;
        }
        return Cls.OTHER;
    }

    /** What must stay equal at this position when the text is scrambled. */
    public static String mask(int cp) {
        if (cp < 0x80) {
            if (cp >= 'A' && cp <= 'Z') {
                return "<Lu:LATIN>";
            }
            if (cp >= 'a' && cp <= 'z') {
                return "<Ll:LATIN>";
            }
            if (cp >= '0' && cp <= '9') {
                return "<Nd:30>";
            }
            return String.valueOf((char) cp);
        }
        return MASK_CACHE.computeIfAbsent(cp, Uni::computeMask);
    }

    private static String computeMask(int cp) {
        if (isLetter(cp)) {
            return "<" + category(cp) + ":" + nameWord(cp) + ">";
        }
        if (isDigit(cp)) {
            return "<Nd:" + Integer.toHexString(digitBase(cp)).toUpperCase(Locale.ROOT) + ">";
        }
        return new String(Character.toChars(cp));
    }

    /** The mask of every code point of {@code s}, in order. */
    public static List<String> mask(CharSequence s) {
        List<String> out = new ArrayList<>(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = Character.codePointAt(s, i);
            out.add(mask(cp));
            i += Character.charCount(cp);
        }
        return out;
    }

    /**
     * Token normalization: NFC, then lower case without locale rules (CONTRACT 1.7), as the gate's
     * {@code normalize("NFC", s).lower()} does it.
     *
     * <p>Every code point is lower-cased on its own with the full mappings ({@code İ} becomes {@code i̇}). The one
     * context-dependent mapping, capital sigma, follows the Unicode Final_Sigma condition as Python implements it:
     * {@code ς} when a cased letter precedes it (skipping case-ignorable characters) and none follows it.
     * {@link String#toLowerCase} decides that context differently (after an uncased letter, around supplementary
     * characters), so it is not used on the whole string.
     */
    public static String norm(CharSequence s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFC);
        boolean ascii = true;
        for (int i = 0; i < n.length() && ascii; i++) {
            ascii = n.charAt(i) < 0x80;
        }
        if (ascii) {
            return n.toLowerCase(Locale.ROOT);
        }
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); ) {
            int cp = n.codePointAt(i);
            if (cp == CAPITAL_SIGMA) {
                b.append(finalSigma(n, i) ? 'ς' : 'σ');
            } else if (Character.isBmpCodePoint(cp)) {
                b.append(String.valueOf((char) cp).toLowerCase(Locale.ROOT));
            } else {
                b.append(new String(Character.toChars(cp)).toLowerCase(Locale.ROOT));
            }
            i += Character.charCount(cp);
        }
        return b.toString();
    }

    private static final int CAPITAL_SIGMA = 0x03A3;

    /** Final_Sigma: {@code \p{cased} \p{case-ignorable}* Σ !(\p{case-ignorable}* \p{cased})}. */
    private static boolean finalSigma(String s, int at) {
        int j = at;
        int before = -1;
        while (j > 0) {
            int cp = s.codePointBefore(j);
            j -= Character.charCount(cp);
            if (!caseIgnorable(cp)) {
                before = cp;
                break;
            }
        }
        if (before < 0 || !cased(before)) {
            return false;
        }
        j = at + 1;
        while (j < s.length()) {
            int cp = s.codePointAt(j);
            if (!caseIgnorable(cp)) {
                return !cased(cp);
            }
            j += Character.charCount(cp);
        }
        return true;
    }

    /** Unicode Cased: Lu, Ll, Lt, Other_Uppercase, Other_Lowercase. */
    static boolean cased(int cp) {
        return Character.isLowerCase(cp) || Character.isUpperCase(cp) || Character.isTitleCase(cp);
    }

    /** Unicode Case_Ignorable: Mn, Me, Cf, Lm, Sk, or Word_Break MidLetter, MidNumLet or Single_Quote. */
    static boolean caseIgnorable(int cp) {
        switch (Character.getType(cp)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT, Character.MODIFIER_LETTER,
                    Character.MODIFIER_SYMBOL -> {
                return true;
            }
            default -> {
                return switch (cp) {
                    // Single_Quote, MidNumLet, MidLetter (Unicode 15.0 WordBreakProperty.txt)
                    case 0x0027, 0x002E, 0x2018, 0x2019, 0x2024, 0xFE52, 0xFF07, 0xFF0E,
                         0x003A, 0x00B7, 0x0387, 0x055F, 0x05F4, 0x2027, 0xFE13, 0xFE55, 0xFF1A -> true;
                    default -> false;
                };
            }
        }
    }
}

package docsan.text;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.List;

/** PLAN.md 3c: categories, name words, blocks, digit bases and masks, by code point. */
public class UniTest {
    @Test
    public void everyCodePointHasACategoryAndAClass() {
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            String cat = Uni.category(cp);
            Uni.Cls cls = Uni.cls(cp);
            switch (cat.charAt(0)) {
                case 'L' -> Check.isTrue(cls.isLetter(), "letter class " + Integer.toHexString(cp));
                case 'M' -> Check.eq(Uni.Cls.MARK, cls, "mark class " + Integer.toHexString(cp));
                default -> Check.eq(cat.equals("Nd") ? Uni.Cls.DIGIT : Uni.Cls.OTHER, cls,
                        "class " + Integer.toHexString(cp));
            }
        }
    }

    @Test
    public void nameWords() {
        Check.eq("LATIN", Uni.nameWord('q'), "q");
        Check.eq("LATIN", Uni.nameWord(0xE9), "e acute");
        Check.eq("FULLWIDTH", Uni.nameWord(0xFF21), "fullwidth A");
        Check.eq("MICRO", Uni.nameWord(0xB5), "micro sign");
        Check.eq("FEMININE", Uni.nameWord(0xAA), "feminine ordinal");
        Check.eq("CJK", Uni.nameWord(0x6771), "ideograph");
        Check.eq("CJK", Uni.nameWord(0x20000), "ideograph above U+FFFF");
        Check.eq("HANGUL", Uni.nameWord(0xAC00), "hangul syllable");
        Check.eq("MATHEMATICAL", Uni.nameWord(0x1D400), "math bold A");
        Check.eq("TANGUT", Uni.nameWord(0x17000), "tangut (Python says UNKNOWN; gate-issues/009)");
        Check.eq(Uni.NO_NAME, Uni.nameWord(0x0378), "unassigned");
    }

    @Test
    public void pairScriptsAreClassifiedByNameWord() {
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0x6771), "CJK");
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0x20000), "CJK extension B");
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0x3053), "hiragana");
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0x30AB), "katakana");
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0xAC00), "hangul");
        Check.eq(Uni.Cls.PAIR_LETTER, Uni.cls(0x0E2A), "thai");
        Check.eq(Uni.Cls.MARK, Uni.cls(0x0E31), "thai vowel mark");
        Check.eq(Uni.Cls.LETTER, Uni.cls(0x17000), "tangut is not a pair script");
        Check.eq(Uni.Cls.LETTER, Uni.cls(0xFF41), "fullwidth latin is not a pair script");
        Check.eq(Uni.Cls.LETTER, Uni.cls(0x05E9), "hebrew");
    }

    @Test
    public void digitBases() {
        Check.eq(0x30, Uni.digitBase('7'), "ascii");
        Check.eq(0x660, Uni.digitBase(0x663), "arabic-indic");
        Check.eq(0xFF10, Uni.digitBase(0xFF15), "fullwidth");
        Check.eq(0x1D7CE, Uni.digitBase(0x1D7D7), "math bold nine, above U+FFFF");
        Check.eq(-1, Uni.digitBase('a'), "letter");
        Check.eq(-1, Uni.digitBase(0xB2), "superscript two is No, not Nd");
        Check.eq(Uni.Cls.OTHER, Uni.cls(0xB2), "superscript two class");
    }

    @Test
    public void blocks() {
        Check.eq(Character.UnicodeBlock.BASIC_LATIN, Uni.block('a'), "a");
        Check.eq(Character.UnicodeBlock.LATIN_1_SUPPLEMENT, Uni.block(0xE9), "e acute");
        Check.eq(Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B, Uni.block(0x20000), "ext B");
        Check.eq(null, Uni.block(0x2FFFF), "outside every block");
    }

    @Test
    public void masksAboveTheBmpAreOnePerCodePoint() {
        String s = "𝐀𝟏😀𠀀";   // math bold A, math bold 1, emoji, U+20000
        Check.eq(List.of("<Lu:MATHEMATICAL>", "<Nd:1D7CE>", "😀", "<Lo:CJK>"), Uni.mask(s), "mask");
    }

    @Test
    public void unpairedSurrogatesAreOther() {
        Check.eq("Cs", Uni.category(0xD800), "category");
        Check.eq(Uni.Cls.OTHER, Uni.cls(0xDC00), "class");
        Check.eq(List.of("<Ll:LATIN>", "\uD800", "<Ll:LATIN>", "\uDC00"), Uni.mask("a\uD800b\uDC00"), "mask");
        Check.eq(List.of("\uDC00", "\uD800"), Uni.mask("\uDC00\uD800"), "reversed pair is two surrogates");
    }

    @Test
    public void masksOfOtherCategories() {
        Check.eq("<Lm:MODIFIER>", Uni.mask(0x2C6), "modifier letter");
        Check.eq("<Lo:FEMININE>", Uni.mask(0xAA), "feminine ordinal");
        Check.eq("<Ll:MICRO>", Uni.mask(0xB5), "micro sign");
        Check.eq("́", Uni.mask(0x301), "a mark is itself");
        Check.eq("²", Uni.mask(0xB2), "superscript two is itself");
    }

    @Test
    public void normalization() {
        Check.eq("été", Uni.norm("ÉTÉ"), "NFC then lower case");
        Check.eq("οδος", Uni.norm("ΟΔΟΣ"), "final sigma, as Python lower()");
        Check.eq("i̇de", Uni.norm("İDE"), "dotted capital I, no Turkish rule");
        Check.eq("abcd́", Uni.norm("ABCD́"), "no precomposed form");
    }

    /** Final_Sigma as Python's lower() decides it; String.toLowerCase decides some of these differently. */
    @Test
    public void finalSigma() {
        Check.eq("σ", Uni.norm("Σ"), "alone");
        Check.eq("ας", Uni.norm("ΑΣ"), "after a cased letter");
        Check.eq("ασβ", Uni.norm("ΑΣΒ"), "inside a word");
        Check.eq("σƻσ", Uni.norm("ΣƻΣ"), "after an uncased letter");
        Check.eq("αʰς", Uni.norm("ΑʰΣ"), "modifier letter is case-ignorable");
        Check.eq("ασ'β", Uni.norm("ΑΣ'Β"), "quote skipped, cased letter follows");
        Check.eq("ας'", Uni.norm("ΑΣ'"), "quote skipped, nothing follows");
        Check.eq("σ𐐨ς", Uni.norm("Σ𐐀Σ"), "after a cased letter above U+FFFF");
        Check.eq("σःσ", Uni.norm("ΣःΣ"), "spacing mark is neither cased nor ignorable");
        Check.eq(java.util.Set.of("οδος"), Units.tokens("ΟΔΟΣ"), "token");
    }
}

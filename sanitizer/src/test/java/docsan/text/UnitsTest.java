package docsan.text;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.List;
import java.util.Set;

/** CONTRACT 1.7 units and tokens beyond the vectors: offsets above U+FFFF, surrogates, marks, segments, hex words. */
public class UnitsTest {
    private static Units.Unit word(int a, int b) {
        return new Units.Unit(a, b, Units.Kind.WORD);
    }

    private static Units.Unit digits(int a, int b) {
        return new Units.Unit(a, b, Units.Kind.DIGITS);
    }

    @Test
    public void offsetsAreCharsAcrossSupplementaryCodePoints() {
        String s = "x𝐀y 𝟏𝟐";   // x, math bold A, y, space, math bold 1, 2
        Check.eq(List.of(word(0, 4), digits(5, 9)), Units.units(s), "units");
    }

    @Test
    public void unpairedSurrogatesBreakUnits() {
        Check.eq(List.of(word(0, 2), word(3, 5)), Units.units("ab\uD800cd"), "high surrogate");
        Check.eq(List.of(word(0, 2), word(3, 5)), Units.units("ab\uDC00cd"), "low surrogate");
        Check.eq(Set.of("lab", "tab"), Units.tokens("lab\uD800tab"), "tokens");
    }

    @Test
    public void marksBelongOnlyToALetterBefore() {
        Check.eq(List.of(word(1, 3)), Units.units("́ab"), "leading mark is copied");
        Check.eq(List.of(digits(0, 1)), Units.units("1́"), "mark after a digit is copied");
        Check.eq(List.of(word(0, 3)), Units.units("ée"), "mark inside a word");
    }

    @Test
    public void digitRunsSpanDigitBlocks() {
        Check.eq(List.of(digits(0, 6)), Units.units("12٣456"), "one run");
        Check.eq(Set.of("12٣456"), Units.tokens("12٣456"), "kept as it stands");
        Check.eq(Set.of(), Units.tokens("12345"), "five digits are not a token");
    }

    @Test
    public void pairScriptsGivePairsSkippingMarks() {
        // Thai: SO SUA, WO WAEN, MAI HAN-AKAT (mark), SO SUA, DO DEK, SARA II (mark)
        String thai = "สวัสดี";
        Check.eq(List.of(word(0, 6)), Units.units(thai), "one unit");
        Check.eq(Set.of("สว", "วส", "สด"), Units.tokens(thai), "pairs");
        Check.eq(Set.of(), Units.tokens("東"), "a single ideograph gives nothing");
    }

    @Test
    public void segmentsKeepTheMarkWithTheLetterBefore() {
        Check.eq(Set.of("abcd́", "東京"), Units.tokens("ABCD́東京"), "mixed run");
        Check.eq(Set.of("xyz", "東京"), Units.tokens("xyz東京ab"), "short tail segment");
    }

    @Test
    public void hexWords() {
        Check.eq(Set.of(), Units.tokens("fade BEEF cab"), "short hex words");
        Check.eq(Set.of("beefed"), Units.tokens("BEEFED"), "six hex letters");
        Check.eq(Set.of("äbc"), Units.tokens("ÄBC"), "a non-hex letter makes it a word");
        Check.eq(Set.of("i̇de"), Units.tokens("İDE"), "lower-casing can add a code point");
        Check.isFalse(Units.checkable("abc"), "abc");
        Check.isTrue(Units.checkable("abg"), "abg");
        Check.isTrue(Units.checkable("aaaaaa"), "aaaaaa");
    }

    @Test
    public void wordsNeedThreeLettersNotCountingMarks() {
        Check.eq(Set.of(), Units.tokens("xé"), "two letters and a mark");
        Check.eq(Set.of("xéy"), Units.tokens("XéY"), "normalized");
    }

    @Test
    public void emptyAndNoUnits() {
        Check.eq(List.of(), Units.units(""), "empty");
        Check.eq(List.of(), Units.units(" -\t ™"), "nothing but other");
        Check.eq(Set.of(), Units.tokens(""), "no tokens");
    }

    @Test
    public void unitTextAndLabels() {
        Check.eq("Ab", word(1, 3).text("xAb"), "text");
        Check.eq("word", Units.Kind.WORD.label(), "word");
        Check.eq("digits", Units.Kind.DIGITS.label(), "digits");
    }
}

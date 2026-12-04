package docsan.text;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The detection table of PLAN.md 3f, one invented sample per row, plus the confusable pairs of spike 4. */
public class EncodingDetectorTest {
    static final Charset CP1252 = Charset.forName("windows-1252");
    static final Charset SJIS = Charset.forName("Shift_JIS");

    static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p.length;
        }
        byte[] out = new byte[n];
        int o = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, o, p.length);
            o += p.length;
        }
        return out;
    }

    static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (byte) v[i];
        }
        return out;
    }

    static byte[] s(String text, Charset cs) {
        return text.getBytes(cs);
    }

    private static void step(EncodingDetector.Step expected, TextCodec.Form form, String charset, int bom,
                             TextCodec.Encoding got, String what) {
        Check.eq(expected, got.step(), what + " step");
        Check.eq(form, got.form(), what + " form");
        Check.eq(Charset.forName(charset), got.charset(), what + " charset");
        Check.eq(bom, got.bomLength(), what + " bom");
    }

    // ---- invented samples, one per row --------------------------------------------------------------------------

    static final String LATIN = "Velmora quintessa drobel 4471, Ostrevik.\n";
    static final String ACCENTED = "Brügmann Lévêque naïf garçon Peñalver Ångrid ";
    static final String JAPANESE = "雲海図書かなもじカタカナ。\r\nTorvane plisk\r\n";

    static byte[] utf8Bom() {
        return cat(b(0xEF, 0xBB, 0xBF), s(LATIN + "Кордиана\n", StandardCharsets.UTF_8));
    }

    static byte[] utf16leBom() {
        return cat(b(0xFF, 0xFE), s(LATIN + "Кордиана\n", StandardCharsets.UTF_16LE));
    }

    static byte[] utf16beBom() {
        return cat(b(0xFE, 0xFF), s(LATIN + "Кордиана\n", StandardCharsets.UTF_16BE));
    }

    static byte[] utf16leNoBom() {
        return s(LATIN + "Кордиана\n", StandardCharsets.UTF_16LE);
    }

    static byte[] utf16beNoBom() {
        return s(LATIN + "Кордиана\n", StandardCharsets.UTF_16BE);
    }

    static byte[] utf8() {
        return s(LATIN + ACCENTED + "Кордиана 雲海\n", StandardCharsets.UTF_8);
    }

    static byte[] utf8Damaged() {
        return cat(s(ACCENTED + "Кордиана ", StandardCharsets.UTF_8), b(0xFF), s(" tail\n", StandardCharsets.UTF_8));
    }

    static byte[] shiftJis() {
        return s(JAPANESE, SJIS);
    }

    static byte[] windows1252() {
        return s(ACCENTED + "\r\n“plorvan” – prix 12 €\r\n", CP1252);
    }

    /** ASCII with stray bytes: a lone 0xFF between spaces, a broken pair after a line break, a cut sequence at EOF. */
    static byte[] asciiStray() {
        return cat(s("Morvel tasked quindle ", StandardCharsets.US_ASCII), b(0xFF),
                s(" brask wendle\n", StandardCharsets.US_ASCII), b(0xC3, 0x28),
                s("Pellavine ", StandardCharsets.US_ASCII), b(0xE2, 0x82));
    }

    @Test
    public void byteOrderMarks() {
        step(EncodingDetector.Step.BOM, TextCodec.Form.UTF_8, "UTF-8", 3, EncodingDetector.detect(utf8Bom(), false),
                "utf-8 bom");
        step(EncodingDetector.Step.BOM, TextCodec.Form.UTF_16LE, "UTF-16LE", 2,
                EncodingDetector.detect(utf16leBom(), false), "utf-16le bom");
        step(EncodingDetector.Step.BOM, TextCodec.Form.UTF_16BE, "UTF-16BE", 2,
                EncodingDetector.detect(utf16beBom(), false), "utf-16be bom");
        // A UTF-8 BOM wins over a declaration and over invalid bytes after it.
        byte[] bomThenBad = cat(b(0xEF, 0xBB, 0xBF), s("<meta charset=windows-1252>", CP1252), b(0xE9));
        step(EncodingDetector.Step.BOM, TextCodec.Form.UTF_8, "UTF-8", 3, EncodingDetector.detect(bomThenBad, true),
                "bom over declaration");
    }

    @Test
    public void utf16WithoutBomComesBeforeUtf8() {
        byte[] le = utf16leNoBom();
        Check.isTrue(EncodingDetector.utf8Counts(le)[1] == 0, "the sample is also valid UTF-8 (precondition)");
        step(EncodingDetector.Step.UTF16_WITHOUT_BOM, TextCodec.Form.UTF_16LE, "UTF-16LE", 0,
                EncodingDetector.detect(le, false), "le");
        step(EncodingDetector.Step.UTF16_WITHOUT_BOM, TextCodec.Form.UTF_16BE, "UTF-16BE", 0,
                EncodingDetector.detect(utf16beNoBom(), false), "be");
        byte[] odd = Arrays.copyOf(le, le.length - 1);
        Check.isTrue(EncodingDetector.detect(odd, false).step() != EncodingDetector.Step.UTF16_WITHOUT_BOM,
                "odd length is never UTF-16 without a BOM");
        Check.eq(null, EncodingDetector.utf16WithoutBom(s("plain ascii\n", StandardCharsets.US_ASCII), 12),
                "no zero bytes");
    }

    @Test
    public void strictUtf8Sample() {
        step(EncodingDetector.Step.UTF8, TextCodec.Form.UTF_8, "UTF-8", 0, EncodingDetector.detect(utf8(), false),
                "utf-8");
        step(EncodingDetector.Step.UTF8, TextCodec.Form.UTF_8, "UTF-8", 0, EncodingDetector.detect(new byte[0], false),
                "empty");
        step(EncodingDetector.Step.UTF8, TextCodec.Form.UTF_8, "UTF-8", 0,
                EncodingDetector.detect(s(LATIN, StandardCharsets.US_ASCII), false), "ascii");
    }

    @Test
    public void damagedUtf8Sample() {
        byte[] d = utf8Damaged();
        long[] c = EncodingDetector.utf8Counts(d);
        Check.eq(1L, c[1], "one stray byte");
        step(EncodingDetector.Step.UTF8_DAMAGED, TextCodec.Form.UTF_8, "UTF-8", 0, EncodingDetector.detect(d, false),
                "damaged");
    }

    @Test
    public void utf8CountsRejectWhatAStrictDecoderRejects() {
        // overlong, encoded surrogate, above U+10FFFF, bytes never used, truncated, lone continuation
        int[][] bad = {{0xC0, 0xAF}, {0xC1, 0xBF}, {0xE0, 0x80, 0x80}, {0xED, 0xA0, 0x80}, {0xF0, 0x80, 0x80, 0x80},
                {0xF4, 0x90, 0x80, 0x80}, {0xF5, 0x80, 0x80, 0x80}, {0xFE}, {0xFF}, {0xE2, 0x82}, {0x80}};
        for (int[] v : bad) {
            byte[] d = b(v);
            Check.eq(0L, EncodingDetector.utf8Counts(d)[0], "no valid sequence in " + Arrays.toString(v));
            Check.eq((long) v.length, EncodingDetector.utf8Counts(d)[1], "every byte other in " + Arrays.toString(v));
        }
        int[][] good = {{0xC2, 0x80}, {0xDF, 0xBF}, {0xE0, 0xA0, 0x80}, {0xED, 0x9F, 0xBF}, {0xEE, 0x80, 0x80},
                {0xF0, 0x90, 0x80, 0x80}, {0xF4, 0x8F, 0xBF, 0xBF}};
        for (int[] v : good) {
            Check.eq((long) v.length, EncodingDetector.utf8Counts(b(v))[0], "valid " + Arrays.toString(v));
        }
    }

    @Test
    public void shiftJisWithATwoByteCharacter() {
        byte[] d = shiftJis();
        Check.isTrue(EncodingDetector.utf8Counts(d)[1] > 0, "not strict UTF-8 (precondition)");
        Check.isFalse(EncodingDetector.utf8Counts(d)[0] > EncodingDetector.utf8Counts(d)[1],
                "not damaged UTF-8 (precondition)");
        step(EncodingDetector.Step.SHIFT_JIS, TextCodec.Form.LEGACY, "Shift_JIS", 0, EncodingDetector.detect(d, false),
                "shift_jis");
        // Half-width katakana only: valid Shift_JIS, but no two-byte character, so not taken by step 6.
        byte[] halfOnly = s("Torvane ｶﾀｶﾅ plisk\n", SJIS);
        Check.isTrue(EncodingDetector.detect(halfOnly, false).step() != EncodingDetector.Step.SHIFT_JIS,
                "half-width only");
    }

    @Test
    public void windows1252LettersInsideWords() {
        byte[] d = windows1252();
        step(EncodingDetector.Step.WINDOWS_1252, TextCodec.Form.LEGACY, "windows-1252", 0,
                EncodingDetector.detect(d, false), "windows-1252");
    }

    /** Spike 4: accented Latin in windows-1252 is rejected by strict Shift_JIS, windows-31j and UTF-8. */
    @Test
    public void confusablePairs() {
        byte[] d = s("Müller Résumé naïve façade", CP1252);
        Check.isFalse(EncodingDetector.strictShiftJis(d), "not Shift_JIS");
        Check.isTrue(EncodingDetector.utf8Counts(d)[1] > 0, "not UTF-8");
        Check.isTrue(TextCodec.decode(d, new TextCodec.Encoding(TextCodec.Form.LEGACY, Charset.forName("windows-31j"),
                0, EncodingDetector.Step.DECLARED)).opaqueCount() > 0, "not windows-31j");
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(d, false).step(), "windows-1252");
        // The same kind of file, but the high bytes are damage, not letters: none is inside a word.
        Check.eq(EncodingDetector.Step.ASCII_STRAY_BYTES, EncodingDetector.detect(asciiStray(), false).step(),
                "stray bytes");
        // One letter byte inside a word tips it.
        byte[] tipped = cat(asciiStray(), s(" Gr", StandardCharsets.US_ASCII), b(0xFC), s("n", StandardCharsets.US_ASCII));
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(tipped, false).step(), "tipped");
        // A high byte that is punctuation in windows-1252 is not a letter inside a word (step 7 does not take it);
        // when every high byte is such punctuation, the file is windows-1252 typography (the step before 5).
        byte[] punct = cat(s("abc", StandardCharsets.US_ASCII), b(0x85), s("def", StandardCharsets.US_ASCII));
        Check.isFalse(EncodingDetector.windows1252LetterInWord(punct), "ellipsis is no letter");
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(punct, false).step(), "typographic only");
        byte[] mixed = cat(punct, s(" ", StandardCharsets.US_ASCII), b(0xFF), s(" x", StandardCharsets.US_ASCII));
        Check.eq(EncodingDetector.Step.ASCII_STRAY_BYTES, EncodingDetector.detect(mixed, false).step(),
                "punctuation and a stray byte");
        // English with curly apostrophes only: "’s" (92 73) is a valid Shift_JIS pair, but this is windows-1252.
        byte[] apos = s("It\u2019s approved. We can\u2019t ship until the vendor\u2019s fix lands.\n", CP1252);
        Check.isTrue(EncodingDetector.strictShiftJis(apos), "valid Shift_JIS (precondition)");
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(apos, false).step(), "apostrophes");
    }

    @Test
    public void htmlDeclaration() {
        byte[] page = cat(s("<!DOCTYPE html><html><head><meta charset=\"windows-1252\"></head><body>", CP1252),
                windows1252(), s("</body></html>", CP1252));
        step(EncodingDetector.Step.DECLARED, TextCodec.Form.LEGACY, "windows-1252", 0,
                EncodingDetector.detect(page, true), "declared");
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(page, false).step(), "txt ignores it");

        byte[] latin1 = s("<meta http-equiv=Content-Type content='text/html; CHARSET = ISO-8859-1'>abc", CP1252);
        step(EncodingDetector.Step.DECLARED, TextCodec.Form.LEGACY, "windows-1252", 0,
                EncodingDetector.detect(latin1, true), "iso-8859-1 read as windows-1252");

        byte[] utf8 = s("<meta charset=utf-8><p>Кордиана</p>", StandardCharsets.UTF_8);
        step(EncodingDetector.Step.DECLARED, TextCodec.Form.UTF_8, "UTF-8", 0, EncodingDetector.detect(utf8, true),
                "utf-8 declared");

        byte[] wide = s("<meta charset=utf-16><p>plain</p>", StandardCharsets.US_ASCII);
        Check.eq(EncodingDetector.Step.UTF8, EncodingDetector.detect(wide, true).step(), "utf-16 declared is ignored");
        byte[] unknown = s("<meta charset=x-not-a-charset><p>plain</p>", StandardCharsets.US_ASCII);
        Check.eq(EncodingDetector.Step.UTF8, EncodingDetector.detect(unknown, true).step(), "unknown label");
        byte[] stateful = s("<meta charset=iso-2022-jp><p>plain</p>", StandardCharsets.US_ASCII);
        Check.eq(EncodingDetector.Step.UTF8, EncodingDetector.detect(stateful, true).step(), "stateful is ignored");

        byte[] late = new byte[EncodingDetector.DECLARATION_WINDOW + 40];
        Arrays.fill(late, (byte) ' ');
        byte[] decl = s("<meta charset=windows-1252>", StandardCharsets.US_ASCII);
        System.arraycopy(decl, 0, late, EncodingDetector.DECLARATION_WINDOW, decl.length);
        Check.eq(EncodingDetector.Step.UTF8, EncodingDetector.detect(late, true).step(), "outside the window");
    }

    @Test
    public void labels() {
        Check.eq(Charset.forName("windows-31j"), EncodingDetector.forLabel("Shift_JIS"), "shift_jis");
        Check.eq(Charset.forName("x-windows-949"), EncodingDetector.forLabel("euc-kr"), "euc-kr");
        Check.eq(Charset.forName("GBK"), EncodingDetector.forLabel("gb2312"), "gb2312");
        Check.eq(Charset.forName("windows-1252"), EncodingDetector.forLabel(" US-ASCII "), "ascii");
        Check.eq(Charset.forName("windows-1251"), EncodingDetector.forLabel("windows-1251"), "jdk name");
        Check.eq(Charset.forName("GB18030"), EncodingDetector.forLabel("gb18030"), "gb18030");
        Check.eq(StandardCharsets.UTF_8, EncodingDetector.forLabel("UTF8"), "utf8");
        for (String l : new String[] {"utf-16", "UTF-16LE", "unicode", "utf-32", "utf-7", "iso-2022-kr", "cesu-8",
                "x-JISAutoDetect", "ibm037", "", "?"}) {
            Check.eq(null, EncodingDetector.forLabel(l), "ignored " + l);
        }
    }
}

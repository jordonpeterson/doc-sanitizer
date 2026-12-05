package docsan.text;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static docsan.text.EncodingDetectorTest.b;
import static docsan.text.EncodingDetectorTest.cat;
import static docsan.text.EncodingDetectorTest.s;

/** {@link TextCodec} and {@link ByteText}: exact round trip, opaque items, surrogates, strict legacy encoding. */
public class TextCodecTest {
    private static final Charset CP1252 = EncodingDetectorTest.CP1252;
    private static final Charset SJIS = EncodingDetectorTest.SJIS;

    private static TextCodec.Encoding enc(TextCodec.Form f, Charset cs) {
        return new TextCodec.Encoding(f, cs, 0, EncodingDetector.Step.DECLARED);
    }

    private static List<byte[]> samples() {
        return List.of(EncodingDetectorTest.utf8Bom(), EncodingDetectorTest.utf16leBom(),
                EncodingDetectorTest.utf16beBom(), EncodingDetectorTest.utf16leNoBom(),
                EncodingDetectorTest.utf16beNoBom(), EncodingDetectorTest.utf8(), EncodingDetectorTest.utf8Damaged(),
                EncodingDetectorTest.shiftJis(), EncodingDetectorTest.windows1252(), EncodingDetectorTest.asciiStray(),
                new byte[0], s(" \t\r\n\n  \n\t", StandardCharsets.US_ASCII),
                s("one\r\ntwo\rthree\nfour", StandardCharsets.US_ASCII));
    }

    /** Every code point of the text, opaque positions as {@link ByteText#OPAQUE}; text has no unpaired surrogate. */
    private static void wellFormed(ByteText t, String what) {
        String s = t.text();
        Check.eq((long) t.size(), (long) s.codePointCount(0, s.length()), what + ": one code point per item");
        int i = 0;
        int item = 0;
        while (i < s.length()) {
            int c = s.codePointAt(i);
            Check.isFalse(c <= 0xFFFF && Character.isSurrogate((char) c), what + ": unpaired surrogate in text");
            Check.eq((long) t.codePoint(item), (long) c, what + ": code point " + item);
            i += Character.charCount(c);
            item++;
        }
        int expectStart = t.bomLength();
        for (int k = 0; k < t.size(); k++) {
            Check.eq((long) expectStart, (long) t.byteStart(k), what + ": items cover the bytes");
            expectStart = t.byteEnd(k);
        }
        Check.eq((long) t.bytes().length, (long) expectStart, what + ": items reach the end");
    }

    @Test
    public void untouchedTextRoundTripsExactly() throws Exception {
        for (byte[] d : samples()) {
            for (boolean html : new boolean[] {false, true}) {
                ByteText t = TextCodec.decode(d, html);
                wellFormed(t, t.encoding().step().toString());
                Check.bytesEq(d, TextCodec.encode(t, t.text()), "round trip " + t.encoding().step());
            }
        }
    }

    @Test
    public void randomBytesRoundTripInEveryForm() throws Exception {
        List<TextCodec.Encoding> encs = new ArrayList<>(List.of(
                enc(TextCodec.Form.UTF_8, StandardCharsets.UTF_8),
                enc(TextCodec.Form.UTF_8_HIGH_BYTES_OPAQUE, StandardCharsets.UTF_8),
                enc(TextCodec.Form.UTF_16LE, StandardCharsets.UTF_16LE),
                enc(TextCodec.Form.UTF_16BE, StandardCharsets.UTF_16BE)));
        for (String n : new String[] {"windows-1252", "Shift_JIS", "windows-31j", "GB18030", "Big5", "x-windows-949",
                "EUC-JP", "windows-1251", "ISO-8859-15"}) {
            encs.add(enc(TextCodec.Form.LEGACY, Charset.forName(n)));
        }
        Random r = new Random(31);
        for (int k = 0; k < 400; k++) {
            byte[] d = new byte[r.nextInt(40)];
            for (int i = 0; i < d.length; i++) {
                // Mostly letters, with high bytes, NULs and surrogate-range bytes mixed in.
                int pick = r.nextInt(10);
                d[i] = (byte) (pick < 4 ? 'a' + r.nextInt(26) : pick < 5 ? 0 : pick < 6 ? 0xD8 + r.nextInt(8)
                        : 0x80 + r.nextInt(128));
            }
            for (TextCodec.Encoding e : encs) {
                ByteText t = TextCodec.decode(d, e);
                wellFormed(t, e.charset().name());
                Check.bytesEq(d, TextCodec.encode(t, t.text()), "round trip " + e.charset().name());
            }
        }
    }

    @Test
    public void bomIsKeptAsBytesOutsideTheText() throws Exception {
        ByteText t = TextCodec.decode(EncodingDetectorTest.utf8Bom(), false);
        Check.eq(3L, (long) t.bomLength(), "bom");
        Check.isTrue(t.text().startsWith("Velmora"), "text starts after the BOM");
        Check.eq(3L, (long) t.byteStart(0), "first item after the BOM");
        ByteText w = TextCodec.decode(EncodingDetectorTest.utf16beBom(), false);
        Check.isTrue(w.text().startsWith("Velmora"), "utf-16be text starts after the BOM");
        byte[] out = TextCodec.encode(w, w.text().replace("Velmora", "Qarnubi"));
        Check.eq((long) EncodingDetectorTest.utf16beBom().length, (long) out.length, "same length");
        Check.eq((long) 0xFE, (long) (out[0] & 0xFF), "bom kept");
        Check.eq((long) 0xFF, (long) (out[1] & 0xFF), "bom kept");
    }

    @Test
    public void lineEndingsAreItemsAndKept() throws Exception {
        byte[] d = s("alpha\r\nbeta\rgamma\ndelta", StandardCharsets.US_ASCII);
        ByteText t = TextCodec.decode(d, false);
        Check.eq("alpha\r\nbeta\rgamma\ndelta", t.text(), "text");
        byte[] out = TextCodec.encode(t, "qwxyz\r\nmnop\rrstuv\nhijkl");
        Check.eq("qwxyz\r\nmnop\rrstuv\nhijkl", new String(out, StandardCharsets.US_ASCII), "endings in place");
    }

    @Test
    public void invalidUtf8BytesAreOneOpaqueItemEach() throws Exception {
        byte[] d = cat(s("ab", StandardCharsets.US_ASCII), b(0xFF), s("cd", StandardCharsets.US_ASCII), b(0xC3, 0x28),
                b(0xE0, 0x80, 0x80), b(0xE2, 0x82));
        ByteText t = TextCodec.decode(d, enc(TextCodec.Form.UTF_8, StandardCharsets.UTF_8));
        Check.eq("ab�cd�(�����", t.text(), "text");
        Check.eq(7L, (long) t.opaqueCount(), "opaque items");
        Check.isTrue(t.opaque(2) && t.byteEnd(2) - t.byteStart(2) == 1, "one byte each");
        byte[] out = TextCodec.encode(t, "xy�zw�(�����");
        byte[] expect = cat(s("xy", StandardCharsets.US_ASCII), b(0xFF), s("zw", StandardCharsets.US_ASCII),
                b(0xC3, 0x28), b(0xE0, 0x80, 0x80), b(0xE2, 0x82));
        Check.bytesEq(expect, out, "invalid bytes kept at their place");
    }

    @Test
    public void strayHighBytesAreOpaqueEvenInAValidSequence() {
        byte[] d = cat(s("ab", StandardCharsets.US_ASCII), b(0xC3, 0xA9), b(0xFF));
        ByteText t = TextCodec.decode(d, enc(TextCodec.Form.UTF_8_HIGH_BYTES_OPAQUE, StandardCharsets.UTF_8));
        Check.eq("ab���", t.text(), "every high byte opaque");
    }

    @Test
    public void undefinedWindows1252BytesAreOpaque() throws Exception {
        byte[] d = cat(s("Gr", CP1252), b(0xFC, 0x81, 0x8D, 0x8F, 0x90, 0x9D), s("n", CP1252));
        ByteText t = TextCodec.decode(d, enc(TextCodec.Form.LEGACY, CP1252));
        Check.eq("Grü�����n", t.text(), "text");
        byte[] out = TextCodec.encode(t, "Klä�����s");
        Check.bytesEq(cat(s("Kl", CP1252), b(0xE4, 0x81, 0x8D, 0x8F, 0x90, 0x9D), s("s", CP1252)), out, "kept");
    }

    @Test
    public void shiftJisItemsKeepTheirBytes() throws Exception {
        ByteText t = TextCodec.decode(EncodingDetectorTest.shiftJis(), false);
        Check.eq(EncodingDetectorTest.JAPANESE, t.text(), "decoded");
        Check.eq(0L, (long) t.opaqueCount(), "no opaque item");
        Check.eq(2L, (long) (t.byteEnd(0) - t.byteStart(0)), "a kanji is two bytes");
    }

    // ---- surrogates (M1-1 review: Java pairs adjacent surrogates, the gate's Python does not) ---------------------

    private static byte[] le(int... units) {
        byte[] out = new byte[units.length * 2];
        for (int i = 0; i < units.length; i++) {
            out[2 * i] = (byte) units[i];
            out[2 * i + 1] = (byte) (units[i] >> 8);
        }
        return out;
    }

    @Test
    public void validUtf16PairIsOneCodePoint() {
        ByteText t = TextCodec.decode(le('a', 0xD800, 0xDC00, 'b'), enc(TextCodec.Form.UTF_16LE,
                StandardCharsets.UTF_16LE));
        Check.eq(3L, (long) t.size(), "three items");
        Check.eq((long) 0x10000, (long) t.codePoint(1), "pair joined, as Python's decoder joins it");
    }

    @Test
    public void unpairedUtf16SurrogatesStaySeparateOtherItems() throws Exception {
        TextCodec.Encoding e = enc(TextCodec.Form.UTF_16LE, StandardCharsets.UTF_16LE);
        // lone high before a letter
        ByteText a = TextCodec.decode(le('a', 'b', 0xD800, 'c', 'd'), e);
        Check.eq("ab�cd", a.text(), "lone high");
        Check.eq(2L, (long) (a.byteEnd(2) - a.byteStart(2)), "two bytes");
        // reversed pair: low then high, two items, never joined
        ByteText r = TextCodec.decode(le('a', 'b', 0xDC00, 0xD800, 'c', 'd'), e);
        Check.eq("ab��cd", r.text(), "reversed pair");
        // lone high, then a valid pair
        ByteText h = TextCodec.decode(le('a', 0xD800, 0xD800, 0xDC00, 'b'), e);
        Check.eq("a�𐀀b", h.text(), "lone high then pair");
        Check.eq(4L, (long) h.size(), "items");
        // lone high, then an odd last byte: the case where a lone low placeholder could have joined the high one
        byte[] odd = cat(le('a', 'b', 0xD800), b(0x41));
        ByteText o = TextCodec.decode(odd, e);
        Check.eq("ab��", o.text(), "high surrogate and odd byte stay two items");
        Check.eq(2L, (long) o.opaqueCount(), "two opaque items");
        for (ByteText t : List.of(a, r, h, o)) {
            wellFormed(t, "utf-16");
            Check.bytesEq(t.bytes(), TextCodec.encode(t, t.text()), "round trip");
        }
        // The units the scrambler sees are those of the gate's view, where each unpaired surrogate is one "other"
        // character: letters on either side are separate units, and no letter appears from a joined pair.
        Check.eq(Units.units("ab\uD800cd"), Units.units(a.text()), "units, lone high");
        Check.eq(List.of(new Units.Unit(0, 2, Units.Kind.WORD), new Units.Unit(4, 6, Units.Kind.WORD)),
                Units.units(r.text()), "units, reversed pair");
        Check.eq(Units.tokens("ab\uD800cd"), Units.tokens(a.text()), "tokens");
    }

    /**
     * UTF-8 bytes of a surrogate pair written as two three-byte forms (CESU-8): a strict decoder refuses both, each
     * byte is opaque, and nothing joins them into U+10000 (a Linear B letter, which would merge the two words into
     * one unit in Java).
     */
    @Test
    public void encodedSurrogatesInUtf8AreNeverJoined() throws Exception {
        byte[] d = cat(s("ab", StandardCharsets.US_ASCII), b(0xED, 0xA0, 0x80, 0xED, 0xB0, 0x80),
                s("cd", StandardCharsets.US_ASCII));
        // (Detection would read this short sample as windows-1252: 0xED is a letter there, next to "b".)
        ByteText t = TextCodec.decode(d, enc(TextCodec.Form.UTF_8, StandardCharsets.UTF_8));
        Check.eq(6L, (long) t.opaqueCount(), "six opaque bytes");
        Check.eq(List.of(new Units.Unit(0, 2, Units.Kind.WORD), new Units.Unit(8, 10, Units.Kind.WORD)),
                Units.units(t.text()), "two units, as in the gate's surrogateescape view");
        wellFormed(t, "cesu");
        Check.bytesEq(d, TextCodec.encode(t, t.text()), "round trip");
    }

    // ---- strict legacy encoding ---------------------------------------------------------------------------------

    private static SanitizeException refused(ByteText t, String replaced, LogCode code) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> TextCodec.encode(t, replaced), "refused");
        Check.eq(ExitCode.INTERNAL_ERROR, e.code(), "exit code");
        Check.eq(70L, (long) e.code().code(), "exit 70");
        Check.eq(code, e.reason(), "log code");
        return e;
    }

    @Test
    public void unencodableCharacterIsRefusedNotSubstituted() throws Exception {
        ByteText t = TextCodec.decode(s("Wort Grün", CP1252), enc(TextCodec.Form.LEGACY, CP1252));
        SanitizeException e = refused(t, "WЖrt Grün", LogCode.TEXT_UNENCODABLE);
        Check.eq(1L, e.numbers()[0], "item index, never the character");

        ByteText j = TextCodec.decode(EncodingDetectorTest.shiftJis(), false);
        int notJis = -1;
        java.nio.charset.CharsetEncoder ce = SJIS.newEncoder();
        for (int c = 0x4E00; c < 0x9FFF && notJis < 0; c++) {
            if (!ce.canEncode((char) c)) {
                notJis = c;
            }
        }
        String jt = j.text();
        refused(j, new String(Character.toChars(notJis)) + jt.substring(1), LogCode.TEXT_UNENCODABLE);

        ByteText a = TextCodec.decode(s("plain", StandardCharsets.US_ASCII),
                enc(TextCodec.Form.UTF_8_HIGH_BYTES_OPAQUE, StandardCharsets.UTF_8));
        refused(a, "pléin", LogCode.TEXT_UNENCODABLE);

        ByteText u = TextCodec.decode(s("plain", StandardCharsets.US_ASCII), false);
        refused(u, "pl\uD800in", LogCode.TEXT_UNENCODABLE);
    }

    /** A one-way mapping (Shift_JIS writes U+00A5 as 0x5C, which reads back as a backslash) is refused too. */
    @Test
    public void oneWayMappingIsRefused() throws Exception {
        ByteText j = TextCodec.decode(s("Torvane", SJIS), enc(TextCodec.Form.LEGACY, SJIS));
        refused(j, "T¥rvane", LogCode.TEXT_UNENCODABLE);
    }

    /**
     * An opaque Shift_JIS lead byte before an ASCII letter: replacing the letter by one that completes a valid
     * two-byte character would change what the bytes read as. The re-decode check refuses it.
     */
    @Test
    public void changedReadingAcrossAnOpaqueByteIsRefused() {
        TextCodec.Encoding e = enc(TextCodec.Form.LEGACY, SJIS);
        int lead = -1;
        char bad = 0;
        char good = 0;
        search:
        for (int l = 0x81; l <= 0xEF; l++) {
            for (char x = 'A'; x <= 'Z'; x++) {
                if (TextCodec.decode(b(l, x), e).opaqueCount() == 0) {
                    continue;
                }
                for (char y = 'A'; y <= 'Z'; y++) {
                    if (TextCodec.decode(b(l, y), e).opaqueCount() == 0) {
                        lead = l;
                        bad = x;
                        good = y;
                        break search;
                    }
                }
            }
        }
        Check.isTrue(lead > 0, "such a lead byte exists");
        ByteText t = TextCodec.decode(cat(b(lead, bad), s("zz", SJIS)), e);
        Check.eq("�" + bad + "zz", t.text(), "lead opaque, letter decoded");
        refused(t, "�" + good + "zz", LogCode.TEXT_REDECODE_MISMATCH);
    }

    @Test
    public void replacementMustKeepOpaqueItemsAndLength() {
        ByteText t = TextCodec.decode(cat(s("ab", StandardCharsets.US_ASCII), b(0xFF)),
                enc(TextCodec.Form.UTF_8, StandardCharsets.UTF_8));
        Check.fails(IllegalArgumentException.class, () -> TextCodec.encode(t, "abc"), "opaque replaced");
        Check.fails(IllegalArgumentException.class, () -> TextCodec.encode(t, "ab"), "too short");
        Check.fails(IllegalArgumentException.class, () -> TextCodec.encode(t, "ab�x"), "too long");
    }

    /**
     * PLAN.md 3b, review M1-5-a finding 4: under windows-1252, U+02C6 (a letter, byte 0x88) has no encodable
     * same-class alternative, so it stays as it is (CONTRACT 1.7) and the rest of its unit is drawn as usual. Before,
     * the engine drew from the unfiltered pool and the encoder refused the draw with exit 70.
     */
    @Test
    public void letterWithoutEncodableAlternativeStaysUnderWindows1252() throws Exception {
        byte[] d = cat(s("Morv", CP1252), b(0x88), s("elan tusk ", CP1252), b(0x88), s(" ok", CP1252));
        ByteText t = TextCodec.decode(d, false);
        Check.eq(Charset.forName("windows-1252"), t.encoding().legacy().orElseThrow(), "legacy charset");
        Check.eq(0x02C6L, (long) t.codePoint(4), "U+02C6 decoded as a letter");
        for (int k = 0; k < 20; k++) {
            ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(("seed" + k).getBytes(StandardCharsets.US_ASCII)),
                    AvoidSet.ofText(t.text()));
            eng.restrictTo(Set.of(t.encoding().legacy().orElseThrow()));
            String scrambled = eng.text(t.text());
            byte[] out = TextCodec.encode(t, scrambled);
            Check.eq(scrambled, new String(out, CP1252), "encoded exactly");
            Check.eq((long) d.length, (long) out.length, "same length");
            Check.eq(0x88L, (long) (out[4] & 0xFF), "U+02C6 inside a unit stays");
            Check.eq(0x88L, (long) (out[15] & 0xFF), "a lone U+02C6 stays");
            Check.isFalse(new String(out, CP1252).startsWith("Morv"), "its neighbours change");
        }
    }

    /** With the engine restricted to the charset, an ordinary windows-1252 text scrambles and encodes. */
    @Test
    public void scrambledLegacyTextKeepsShapeAndOpaqueBytes() throws Exception {
        for (byte[] d : samples()) {
            ByteText t = TextCodec.decode(d, false);
            ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(new byte[] {7}), AvoidSet.ofText(t.text()));
            t.encoding().legacy().ifPresent(cs -> eng.restrictTo(Set.of(cs)));
            String scrambled = eng.text(t.text());
            byte[] out = TextCodec.encode(t, scrambled);
            ByteText back = TextCodec.decode(out, t.encoding());
            Check.eq(scrambled, back.text(), "decodes to the scramble " + t.encoding().step());
            Check.eq(Uni.mask(t.text()), Uni.mask(back.text()), "same mask " + t.encoding().step());
            for (int i = 0; i < t.size(); i++) {
                if (t.opaque(i)) {
                    Check.bytesEq(java.util.Arrays.copyOfRange(d, t.byteStart(i), t.byteEnd(i)),
                            java.util.Arrays.copyOfRange(out, back.byteStart(i), back.byteEnd(i)), "opaque kept");
                }
            }
            if (t.encoding().form() == TextCodec.Form.UTF_8 || t.encoding().form() == TextCodec.Form.UTF_16LE
                    || t.encoding().form() == TextCodec.Form.UTF_16BE) {
                Check.eq((long) d.length, (long) out.length, "same byte length " + t.encoding().step());
            }
        }
    }
    // ---- M1-3 review, round 1 ----------------------------------------------------------------------------------

    /**
     * Finding 1. Half-width katakana (here 0xC3..0xC7) before a hiragana lead byte (0x82) forms valid UTF-8 by
     * accident, so valid bytes outnumber the rest. Damaged UTF-8 came first and kept every hiragana trail byte as an
     * opaque item; Shift_JIS is now tried first.
     */
    @Test
    public void shiftJisThatLooksLikeDamagedUtf8IsReadAsShiftJis() throws Exception {
        String ja = "\uFF83\u3042\uFF84\u3044\uFF85\u3046\uFF86\u3048\uFF87\u304A\u3001\u3068\u308D\u306F";
        byte[] d = s(ja, SJIS);
        long[] c = EncodingDetector.utf8Counts(d);
        Check.isTrue(c[1] > 0 && c[0] > c[1], "looks like damaged UTF-8 (the old step 5 took it)");
        ByteText t = TextCodec.decode(d, false);
        Check.eq(EncodingDetector.Step.SHIFT_JIS, t.encoding().step(), "step");
        Check.eq(0L, (long) t.opaqueCount(), "nothing opaque");
        Check.eq(ja, t.text(), "decoded");
        ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(new byte[] {3}), AvoidSet.ofText(t.text()));
        eng.restrictTo(Set.of(SJIS));
        byte[] out = TextCodec.encode(t, eng.text(t.text()));
        Set<String> kept = new java.util.TreeSet<>(Units.tokens(t.text()));
        kept.retainAll(Units.tokens(new String(out, SJIS)));
        Check.eq(Set.of(), kept, "no input pair survives");
    }

    private static void hidden(byte[] d, boolean html, String what) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> TextCodec.decode(d, html), what);
        Check.eq(ExitCode.UNSUPPORTED_TYPE, e.code(), what + ": exit 3");
        Check.eq(LogCode.TYPE_TEXT_HIDDEN_LEGACY_WORDS, e.reason(), what + ": log code");
    }

    /**
     * Finding 2. Under a UTF-8 form, bytes that are not UTF-8 are opaque and copied. A line in a legacy code page
     * pasted into UTF-8 text, or a page that declares UTF-8 and is not, would come out byte for byte: refused.
     */
    @Test
    public void legacyWordsHiddenInUtf8AreRefused() throws Exception {
        byte[] fr = s("Le garçon de Brévannes a noté la réunion du conseil à Lérinval.\n", StandardCharsets.UTF_8);
        byte[] ru = s("Миронова Зоя Петровна, улица Тесовая.\n", Charset.forName("windows-1251"));
        byte[] el = s("Καραλίδου Ελπίδα Νεράιδα\n", Charset.forName("windows-1253"));
        hidden(cat(fr, fr, fr, ru), false, "cyrillic in utf-8");
        hidden(cat(fr, fr, fr, el), false, "greek in utf-8");
        hidden(cat(b(0xEF, 0xBB, 0xBF), fr, ru), false, "after a UTF-8 BOM");
        byte[] head = s("<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body><p>", StandardCharsets.US_ASCII);
        hidden(cat(head, ru), true, "page declaring utf-8, cyrillic body");
        hidden(cat(head, el), true, "page declaring utf-8, greek body");
        // Genuine damage is kept, not refused: stray bytes beside spaces, punctuation, line ends, end of file.
        Check.eq(-1L, (long) TextCodec.hiddenLegacyWord(TextCodec.decode(EncodingDetectorTest.utf8Damaged(), false)),
                "a lone byte between spaces");
        ByteText stray = TextCodec.decode(EncodingDetectorTest.asciiStray(), false);
        Check.eq(4L, (long) stray.opaqueCount(), "stray bytes kept as opaque items");
        byte[] cut = cat(fr, s("fin ", StandardCharsets.UTF_8), b(0xE2, 0x82));
        Check.eq(EncodingDetector.Step.UTF8_DAMAGED, TextCodec.decode(cut, false).encoding().step(),
                "truncated sequence at the end");
    }

    /**
     * Finding 3. windows-31j (the label shift_jis) encodes U+3094 but reads it back as U+30F4: canEncode said yes,
     * the encoder's round trip said no, and hiragana pages were refused. Both now use {@link TextCodec.Strict}.
     */
    @Test
    public void poolsAndEncoderAgreeOnWhatACharsetHolds() throws Exception {
        Charset w31j = Charset.forName("windows-31j");
        Check.isTrue(w31j.newEncoder().canEncode('\u3094'), "canEncode accepts it (precondition)");
        Check.isFalse(new TextCodec.Strict(w31j).canHold(0x3094), "but it does not come back");
        Check.isTrue(new TextCodec.Strict(w31j).canHold(0x3042), "an ordinary hiragana does");
        byte[] page = cat(s("<html><head><meta charset=\"shift_jis\"></head><body><p>", w31j),
                s("\u3055\u308F\u3089\u3073\u306D\u3053\u306E\u3082\u308A\u307E\u3061\u306A\u3046\u3089"
                        + "\u305B\u308C\u306C\u3044\u3086\u3063\u305F\u3058\u3081\u3071\u305E\u3074\u3088"
                        + "\u3093\u308B\u3046", w31j),
                s("</p></body></html>", w31j));
        ByteText t = TextCodec.decode(page, true);
        Check.eq(w31j, t.encoding().legacy().orElseThrow(), "declared shift_jis is windows-31j");
        for (int k = 0; k < 50; k++) {
            ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(("hira" + k).getBytes(StandardCharsets.US_ASCII)),
                    AvoidSet.ofText(t.text()));
            eng.restrictTo(Set.of(w31j));
            String out = eng.text(t.text());
            Check.isFalse(out.indexOf('\u3094') >= 0, "U+3094 never drawn, seed " + k);
            TextCodec.encode(t, out);
        }
    }
    // ---- M1-3 review, round 2 ----------------------------------------------------------------------------------

    private static final String[] PROSE = {
        "Le garçon de Brévannes a noté la réunion du conseil à Lérinval près de l'église.",
        "Тесовая улица ведёт к старому мосту, где Кордиана ждала почтальона.",
        "Quarterly figures, rows 12 to 40, were checked twice."};
    private static final String[][] CONTEXT = {{" ", " "}, {";", ";"}, {"\n", "\n"}, {"(", ")"}, {" \"", "\", "},
        {" \u201C", "\u201D "}, {"\u00A0", "\u00A0"}, {" \u2019", "\u2019 "}};

    private enum Outcome { REFUSED, REFUSED_UNENCODABLE, SCRAMBLED, SKIPPED }

    /**
     * Embeds the bytes of {@code word} (in {@code cs}) in UTF-8 prose and runs decode, scramble and encode. The
     * word's original bytes must not survive: the run is refused with exit 3 (or exit 70, an unencodable draw when
     * the text is read as a legacy charset), or the bytes at the word's place changed. A word whose bytes are themselves valid UTF-8 is UTF-8 text that no rule can tell apart: skipped.
     */
    private static Outcome hiddenWordRun(String word, Charset cs, String prose, String[] ctx, int seed)
            throws Exception {
        return hiddenWordRun(word, cs, prose, ctx, seed, StandardCharsets.UTF_8);
    }

    private static Outcome hiddenWordRun(String word, Charset cs, String prose, String[] ctx, int seed, Charset pc)
            throws Exception {
        byte[] w = word.getBytes(cs);
        Check.isTrue(new String(w, cs).equals(word), "word encodable in " + cs);
        if (EncodingDetector.utf8Counts(w)[1] == 0) {
            return Outcome.SKIPPED;
        }
        byte[] before = (prose + ctx[0]).getBytes(pc);
        byte[] d = cat(before, w, (ctx[1] + prose).getBytes(pc));
        ByteText t;
        try {
            t = TextCodec.decode(d, false);
        } catch (SanitizeException e) {
            Check.eq(ExitCode.UNSUPPORTED_TYPE, e.code(), "refusal is exit 3");
            return Outcome.REFUSED;
        }
        ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(new byte[] {(byte) seed, 9}), AvoidSet.ofText(t.text()));
        t.encoding().legacy().ifPresent(c -> eng.restrictTo(Set.of(c)));
        byte[] out;
        try {
            out = TextCodec.encode(t, eng.text(t.text()));
        } catch (SanitizeException e) {
            // Read as a legacy charset (steps 5, 7), a draw from 3b's unfiltered fallback is refused: no output.
            Check.eq(LogCode.TEXT_UNENCODABLE, e.reason(), "only an unencodable draw ends an encode");
            return Outcome.REFUSED_UNENCODABLE;
        }
        Check.eq((long) d.length, (long) out.length, "same length");
        byte[] at = java.util.Arrays.copyOfRange(out, before.length, before.length + w.length);
        Check.isFalse(java.util.Arrays.equals(w, at), "word copied through (" + cs + ", " + t.encoding().step() + ", "
                + w.length + " bytes)");
        return Outcome.SCRAMBLED;
    }

    /** The words of the round-2 finding: a capital and і/ё/І form valid UTF-8 non-letters the scrambler keeps. */
    @Test
    public void shortCyrillicWordsWithAccidentalUtf8AreNotCopied() throws Exception {
        Charset cp1251 = Charset.forName("windows-1251");
        for (String w : new String[] {"Від", "Він", "Вік", "Віз", "Мёд", "Лёд", "Вёл", "ВІН", "ВіІ"}) {
            for (String[] ctx : CONTEXT) {
                Check.isTrue(hiddenWordRun(w, cp1251, PROSE[0], ctx, 1) != Outcome.SKIPPED, "not skipped: " + w);
            }
        }
        // A CSV field holding three of them, in UTF-8 text: refused.
        byte[] csv = cat(s("id;name;note\n7;Brévannes;", StandardCharsets.UTF_8), s("Мёд Він ВІН", cp1251),
                s("\n8;Lérinval;ok\n", StandardCharsets.UTF_8));
        hidden(csv, false, "csv field in windows-1251");
    }

    /**
     * Every 3- to 6-letter word drawn at random from the high-byte letters of fourteen single-byte code pages
     * (sometimes with an ASCII letter mixed in), in three prose texts (UTF-8, or windows-1252 for a mixed file) and
     * eight contexts (spaces, CSV, line breaks, parentheses, quotes, curly quotes, no-break spaces, apostrophes):
     * never copied through.
     */
    @Test
    public void legacyWordsInUtf8ProseAreNeverCopied() throws Exception {
        String[] names = EncodingDetector.CANDIDATE_CODE_PAGES.toArray(new String[0]);
        Random r = new Random(1403);
        int[] count = new int[Outcome.values().length];
        for (String name : names) {
            Charset cs = Charset.forName(name);
            int[] table = TextCodec.singleByteTable(cs);
            List<Integer> letters = new ArrayList<>();
            for (int b = 0x80; b < 0x100; b++) {
                if (table[b] >= 0 && Uni.isLetter(table[b])) {
                    letters.add(table[b]);
                }
            }
            Check.isTrue(letters.size() >= 3, name + " has high letters");
            for (int len = 3; len <= 6; len++) {
                for (int k = 0; k < 45; k++) {
                    StringBuilder w = new StringBuilder();
                    int ascii = r.nextInt(4) == 0 ? r.nextInt(len) : -1;
                    for (int c = 0; c < len; c++) {
                        w.appendCodePoint(c == ascii ? 'a' + r.nextInt(26) : letters.get(r.nextInt(letters.size())));
                    }
                    // Prose in UTF-8, or (a mixed file) in windows-1252 when it can be written there.
                    String prose = PROSE[r.nextInt(PROSE.length)];
                    String[] ctx = CONTEXT[r.nextInt(CONTEXT.length)];
                    Charset pc = r.nextInt(3) == 0 && CP1252.newEncoder().canEncode(prose + ctx[0] + ctx[1])
                            ? CP1252 : StandardCharsets.UTF_8;
                    Outcome o = hiddenWordRun(w.toString(), cs, prose, ctx, k, pc);
                    count[o.ordinal()]++;
                }
            }
        }
        Check.isTrue(count[Outcome.REFUSED.ordinal()] > 0 && count[Outcome.SCRAMBLED.ordinal()] > 0, "both outcomes");
        Check.isTrue(count[Outcome.SKIPPED.ordinal()] * 50 < names.length * 4 * 45, "few skipped");
        System.out.println("    hidden-word fuzz: " + java.util.Arrays.toString(Outcome.values()) + " "
                + java.util.Arrays.toString(count));
    }

    /** Genuine damage is still kept, not refused: stray single bytes and a two-byte cut beside space or punctuation. */
    @Test
    public void strayDamageIsStillAccepted() throws Exception {
        for (int v : new int[] {0x80, 0xA0, 0xC3, 0xE2, 0xFF}) {
            byte[] d = cat(s("Pellavine morvask, ", StandardCharsets.UTF_8), b(v), s(" quindle.\n", StandardCharsets.UTF_8));
            Check.eq(-1L, (long) TextCodec.hiddenLegacyWord(TextCodec.decode(d, false)), "stray byte " + v);
        }
        Check.eq(EncodingDetector.Step.ASCII_STRAY_BYTES,
                TextCodec.decode(EncodingDetectorTest.asciiStray(), false).encoding().step(), "T04-like");
    }
    // ---- M1-3 review, round 4: ordinary typography is accepted ------------------------------------------------

    private static String resource(String name) throws Exception {
        return java.nio.file.Files.readString(docsan.testkit.TestPaths.resource("docsan/text/" + name),
                StandardCharsets.UTF_8);
    }

    /** Decodes (must not be refused), scrambles, encodes; no input token may survive. Returns the detected step. */
    private static EncodingDetector.Step acceptedAndScrambled(String text, Charset cs, String what) throws Exception {
        byte[] d = text.getBytes(cs);
        ByteText t;
        try {
            t = TextCodec.decode(d, false);
        } catch (SanitizeException e) {
            throw new AssertionError(what + " (" + cs + "): refused " + e.reason().id() + " at item " + e.numbers()[0]);
        }
        ScrambleEngine eng = new ScrambleEngine(RunKey.fromSeed(new byte[] {4, 2}), AvoidSet.ofText(t.text()));
        t.encoding().legacy().ifPresent(c -> eng.restrictTo(Set.of(c)));
        byte[] out = TextCodec.encode(t, eng.text(t.text()));
        Check.eq((long) d.length, (long) out.length, what + ": same length");
        Set<String> kept = new java.util.TreeSet<>(Units.tokens(t.text()));
        kept.retainAll(Units.tokens(TextCodec.decode(out, t.encoding()).text()));
        Check.eq(Set.of(), kept, what + " (" + cs + "): no input token survives");
        return t.encoding().step();
    }

    /**
     * Review round 3: counting bytes refused about 30% of ordinary windows-1252 lines (curly apostrophes beside
     * letters, French elision with a one-letter word, « » with no-break spaces, “…”). Words are now counted in
     * letters, and typographic punctuation is a letter in no candidate code page. Every line, every letter and the
     * whole files are accepted, in windows-1252 and in UTF-8, and nothing leaks.
     */
    @Test
    public void ordinaryTypographyIsAcceptedAndScrambled() throws Exception {
        String lines = resource("typography-lines.txt");
        String letters = resource("typography-letters.txt");
        List<String> samples = new ArrayList<>(List.of(lines.split("\n")));
        samples.addAll(List.of(letters.split("----\n")));
        samples.add(lines);
        samples.add(letters);
        int sjis = 0;
        for (String sample : samples) {
            String what = sample.length() > 30 ? sample.substring(0, 30) : sample;
            // A short line can pair up as valid Shift_JIS ("Qu\u2019\u00E0" is 92 E0): read so, accepted, no leak.
            if (acceptedAndScrambled(sample, CP1252, what) == EncodingDetector.Step.SHIFT_JIS) {
                sjis++;
            }
            acceptedAndScrambled(sample, StandardCharsets.UTF_8, what);
        }
        Check.isTrue(sjis <= 2, "nearly every windows-1252 sample is read as windows-1252: " + sjis);
    }

    /** Review round 3, note 3: curly apostrophes alone pair up as Shift_JIS; the file is windows-1252. */
    @Test
    public void curlyApostrophesAloneAreWindows1252() throws Exception {
        String en = "It\u2019s been approved. \u2026 We can\u2019t ship. Halvard\u2019s team owns it.\n";
        Check.eq(EncodingDetector.Step.WINDOWS_1252, acceptedAndScrambled(en, CP1252, "apostrophes"), "step");
    }

    /**
     * A word next to windows-1252 punctuation in an otherwise UTF-8 file: its last bytes and the punctuation byte
     * form valid UTF-8 (no invalid byte in the word), and that character is glued to the next word. Refused,
     * because an invalid punctuation byte elsewhere shows the file mixes encodings.
     */
    @Test
    public void wordBesideWindows1252PunctuationIsRefused() throws Exception {
        byte[] nbsp = b(0xA0);
        byte[] d = cat(s("Quarterly figures were checked twice.", StandardCharsets.UTF_8), nbsp,
                s("\u03ac\u0389\u03ae", Charset.forName("windows-1253")), nbsp,
                s("Quarterly figures were checked twice.", StandardCharsets.UTF_8));
        hidden(d, false, "greek word between no-break spaces");
    }

    // ---- M1-5: refusals carried over from the M1-3 review, round 4 ---------------------------------------------

    /** Prose that makes a short line read as windows-1252 (accented letters inside words). */
    private static final String ANCHOR_1252 = "La reunión de Brévannes terminó tarde y nadie llamó.\n";

    /**
     * M1-3 review round 4, finding 1. In windows-1252, {@code « » ¿ ¡ × §} are punctuation, but letters in
     * ISO-8859-2 or ISO-8859-5, so they count toward a hidden word; a one-letter ASCII word beside them counted
     * too ({@code «¿Y tú?»}). The engine never maps a lone letter to itself, so such a letter is not kept. Every line
     * and the whole file are accepted and scrambled, and no input token survives.
     */
    @Test
    public void oneLetterWordsBesideQuotesAreAcceptedInWindows1252() throws Exception {
        String text = resource("quotes-one-letter.txt");
        for (String line : text.split("\n")) {
            Check.eq(EncodingDetector.Step.WINDOWS_1252, acceptedAndScrambled(ANCHOR_1252 + line + "\n", CP1252, line),
                    "read as windows-1252: " + line);
        }
        Check.eq(EncodingDetector.Step.WINDOWS_1252, acceptedAndScrambled(text, CP1252, "whole file"), "whole file");
    }

    /**
     * M1-3 review round 4, finding 2. The trail bytes of {@code ： 「 」 （ ） 、 。} are ASCII letters and their
     * lead byte 0x81 is a windows-1251 letter, so one half-width katakana beside them made three counted bytes. A
     * trail byte inside a two-byte punctuation character is not a letter of any other reading's word: not counted.
     */
    @Test
    public void halfWidthKanaBesideFullWidthPunctuationIsAccepted() throws Exception {
        String text = resource("halfwidth-kana.txt");
        for (String line : text.split("\n")) {
            Check.eq(EncodingDetector.Step.SHIFT_JIS, acceptedAndScrambled(line + "\n", SJIS, line), "Shift_JIS: " + line);
        }
        Check.eq(EncodingDetector.Step.SHIFT_JIS, acceptedAndScrambled(text, SJIS, "whole file"), "whole file");
    }

    /**
     * The leak the two changes above must not reopen. Words of the candidate code pages that mix high-byte letters
     * with ASCII letters, among them real Polish words whose windows-1252 reading is a lone ASCII letter between
     * kept punctuation ({@code mąż} reads {@code m¹¿}, {@code żał} reads {@code ¿a³}), in windows-1252 prose and in
     * Shift_JIS prose, each under several keys: refused, or their bytes changed; never copied.
     */
    @Test
    public void wordsWithLoneAsciiLettersAreNeverCopied() throws Exception {
        Charset cp1250 = Charset.forName("windows-1250");
        String[] polish = {"mąż", "żał", "łąż", "ąaż", "Żaś", "żeż"};
        int[] count = new int[Outcome.values().length];
        for (String w : polish) {
            for (int k = 0; k < 40; k++) {
                count[hiddenWordRun(w, cp1250, PROSE[0], CONTEXT[k % CONTEXT.length], k, CP1252).ordinal()]++;
            }
        }
        String jaProse = "来週の会議で資料を確認します。担当者は山田です。";
        Random r = new Random(1505);
        for (String name : EncodingDetector.CANDIDATE_CODE_PAGES) {
            Charset cs = Charset.forName(name);
            int[] table = TextCodec.singleByteTable(cs);
            List<Integer> letters = new ArrayList<>();
            for (int b = 0x80; b < 0x100; b++) {
                if (table[b] >= 0 && Uni.isLetter(table[b])) {
                    letters.add(table[b]);
                }
            }
            for (int k = 0; k < 120; k++) {
                int len = 3 + r.nextInt(3);
                StringBuilder w = new StringBuilder();
                for (int c = 0; c < len; c++) {
                    w.appendCodePoint(r.nextInt(2) == 0 ? 'a' + r.nextInt(26) : letters.get(r.nextInt(letters.size())));
                }
                String[] ctx = CONTEXT[r.nextInt(CONTEXT.length)];
                boolean ja = r.nextBoolean() && SJIS.newEncoder().canEncode(ctx[0] + ctx[1]);
                count[hiddenWordRun(w.toString(), cs, ja ? jaProse : PROSE[0], ctx, k, ja ? SJIS : CP1252).ordinal()]++;
            }
        }
        System.out.println("    lone-ascii fuzz: " + java.util.Arrays.toString(Outcome.values()) + " "
                + java.util.Arrays.toString(count));
    }
}

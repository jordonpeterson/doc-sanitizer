package docsan.text;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bytes to {@link ByteText} and back (PLAN.md 3f, CONTRACT F10).
 *
 * <p><b>Decoding</b> never fails: bytes that do not decode become opaque items. UTF-8 and UTF-16 are decoded here,
 * not by the JDK, so the split into items is exactly the one the gate's Python sees: an invalid UTF-8 byte is one
 * item (Python's {@code surrogateescape} gives one character per byte); an unpaired UTF-16 surrogate is one item of
 * two bytes ({@code surrogatepass}); a high surrogate followed by a low one is always one code point, in both; an odd
 * last byte of UTF-16 is one item. Legacy charsets are decoded by the JDK's decoder with
 * {@link CodingErrorAction#REPORT}, one character at a time; a byte where it reports an error is one opaque item.
 *
 * <p><b>Encoding</b> writes the original bytes of every item whose code point did not change, so a text with
 * nothing scrambled round-trips byte for byte: BOM, line endings and invalid bytes included. A changed code point
 * is encoded strictly: a legacy encoder runs with {@link CodingErrorAction#REPORT}, never the JDK's {@code ?}
 * substitution. A character the target cannot hold ends the run with exit 70 ({@link LogCode#TEXT_UNENCODABLE})
 * and no output; the scramble engine's unfiltered fallback (PLAN.md 3b) can produce one. The result is decoded
 * again with the same encoding and must give the same items, or the run ends with exit 70
 * ({@link LogCode#TEXT_REDECODE_MISMATCH}).
 */
public final class TextCodec {
    /** How the items of a text are decoded. */
    public enum Form {
        /** UTF-8; bytes outside valid sequences are opaque. */
        UTF_8,
        /** ASCII with stray bytes (3f step 8): every byte of 0x80 and above is opaque. */
        UTF_8_HIGH_BYTES_OPAQUE,
        UTF_16LE,
        UTF_16BE,
        /** A JDK charset that is ASCII-compatible and stateless ({@link #usable}). */
        LEGACY
    }

    /**
     * An encoding as {@link EncodingDetector} found it: how to decode, the charset, the length of the byte-order
     * mark at the start (kept as bytes, outside the items), and the step that decided.
     */
    public record Encoding(Form form, Charset charset, int bomLength, EncodingDetector.Step step) {
        public Encoding {
            if (form == null || charset == null || step == null || bomLength < 0) {
                throw new IllegalArgumentException("incomplete encoding");
            }
            if (form == Form.LEGACY && !usable(charset)) {
                throw new IllegalArgumentException("charset not usable item by item");
            }
        }

        /** The charset the scramble engine must be restricted to ({@code ScrambleEngine.restrictTo}), if any. */
        public Optional<Charset> legacy() {
            return form == Form.LEGACY ? Optional.of(charset) : Optional.empty();
        }
    }

    /** Receives decoded items in order. */
    interface ItemSink {
        void item(int cp, int start, int end);

        void opaque(int start, int end);

        /** True to stop decoding early. */
        default boolean stop() {
            return false;
        }
    }

    private static final ConcurrentHashMap<Charset, Boolean> USABLE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Charset, int[]> SINGLE_BYTE = new ConcurrentHashMap<>();

    private TextCodec() {
    }

    // ---- decoding -------------------------------------------------------------------------------------------------

    /**
     * Detects the encoding (3f) and decodes: what a handler calls. A UTF-8 text whose opaque bytes hide words of
     * another encoding ({@link #hiddenLegacyWord}) is refused with exit 3 (PLAN.md risk R4): F10 forbids changing
     * invalid bytes, and keeping them would copy those words through.
     */
    public static ByteText decode(byte[] data, boolean html) throws SanitizeException {
        ByteText t = decode(data, EncodingDetector.detect(data, html));
        int at = hiddenLegacyWord(t);
        if (at >= 0) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_TEXT_HIDDEN_LEGACY_WORDS, at);
        }
        return t;
    }

    /**
     * The index of the first item that may be part of a word of another single-byte code page which the output would
     * copy byte for byte, or -1. Such a word survives when every one of its bytes is in an item nobody scrambles:
     * an opaque item under UTF-8 (F10 keeps invalid bytes), or a non-letter under a guessed legacy reading. Words are
     * counted in <b>letters</b>: a byte counts only if it is a letter in at least one of the candidate code pages
     * ({@link EncodingDetector#LEGACY_LETTER}); typographic punctuation (0x82, 0x84, 0x85, 0x91-0x97, 0xA0) is a
     * letter in none of them, so curly quotes, dashes, ellipses and no-break spaces never count and break a word.
     *
     * <p><b>UTF-8 forms</b> (3f steps 1, 2, 6, 8) of a text with at least one opaque item (a strict UTF-8 text is
     * UTF-8 and is not judged). Trips when
     * <ol>
     *   <li>an opaque candidate letter touches a letter item; or</li>
     *   <li>three or more consecutive candidate-letter high bytes, in any items, include an opaque byte. Letter
     *       pairs form valid UTF-8 by accident, often a non-letter the scrambler keeps (windows-1251 {@code Від} is
     *       {@code C2 B3 ED}: {@code ³} and an opaque byte); every letter of these code pages is a high byte; so a
     *       word of three or more letters with an invalid byte trips 1 or 2; or</li>
     *   <li>the text mixes encodings (an opaque byte is windows-1252 typographic punctuation,
     *       {@link EncodingDetector#typographic}) and a kept stretch, as below with every non-ASCII item kept, counts
     *       three. A sequence begun inside a word can then end in a punctuation byte next to it, so the word holds no
     *       invalid byte at all, and decode as a letter glued to the next word, which may draw itself.</li>
     * </ol>
     *
     * <p><b>Guessed legacy readings.</b> A <b>kept</b> item is one whose bytes the scrambler may leave: under
     * Shift_JIS a non-ASCII item that is neither letter nor digit, and a letter or digit that forms a unit alone (it
     * may map to itself); under windows-1252 also every non-ASCII item ({@code ª} and {@code µ} have no
     * alternative; a letter in a longer unit may draw itself). Trips when three or more consecutive counted bytes (a
     * candidate-letter high byte, or an ASCII letter, inside a kept item) occur: under windows-1252 (step 7, and
     * the typographic-only file) anywhere; under Shift_JIS (step 5) when the stretch holds a one-byte character. A
     * Shift_JIS stretch made only of two-byte characters is let through, because Japanese punctuation pairs
     * ({@code 。」}) are such stretches; that residue is stated in PLAN.md 3f.
     *
     * <p>Not caught: a word whose bytes are themselves valid UTF-8, which is UTF-8 text. History (M1-3 review):
     * round 1 counted opaque windows-1252 letters touching letters; round 2 counted bytes, which refused ordinary
     * windows-1252 typography ({@code n’a}, {@code “…”}, {@code « À}); round 3 counts letters.
     */
    public static int hiddenLegacyWord(ByteText t) {
        TextCodec.Form f = t.encoding().form();
        EncodingDetector.Step step = t.encoding().step();
        Reading r;
        if (f == Form.LEGACY && step == EncodingDetector.Step.WINDOWS_1252) {
            r = Reading.WINDOWS_1252;
        } else if (f == Form.LEGACY && step == EncodingDetector.Step.SHIFT_JIS) {
            r = Reading.SHIFT_JIS;
        } else if ((f == Form.UTF_8 || f == Form.UTF_8_HIGH_BYTES_OPAQUE) && t.opaqueCount() > 0) {
            r = Reading.UTF_8;
        } else {
            return -1;
        }
        byte[] d = t.rawBytes();
        int n = t.size();
        if (r == Reading.UTF_8) {
            boolean mixed = false;
            for (int i = 0; i < n; i++) {
                if (!t.opaque(i)) {
                    continue;
                }
                int b = d[t.byteStart(i)] & 0xFF;
                mixed |= EncodingDetector.typographic(b);
                if (EncodingDetector.LEGACY_LETTER[b]
                        && ((i > 0 && letterItem(t, i - 1)) || (i + 1 < n && letterItem(t, i + 1)))) {
                    return i;
                }
            }
            int at = letterStretchWithOpaque(t, d);
            if (at >= 0 || !mixed) {
                return at;
            }
        }
        int stretch = 0;
        int startItem = -1;
        boolean single = false;
        for (int i = 0; i < n; i++) {
            boolean k = kept(t, i, d, r);
            int s = t.byteStart(i);
            int e = t.byteEnd(i);
            boolean singleHigh = e - s == 1 && (d[s] & 0xFF) >= 0x80;
            // Shift_JIS: the ASCII trail byte of a two-byte punctuation character (：「」（）、。 are 81 46, 81 75, ...)
            // is no letter of a word in another reading: the lead byte 0x81 is a letter only in windows-1251 and
            // windows-1256, whose words hold no ASCII letters (M1-3 review round 4, finding 2).
            boolean punctPair = r == Reading.SHIFT_JIS && e - s == 2 && !t.opaque(i)
                    && !Uni.isLetter(t.codePoint(i)) && !Uni.isDigit(t.codePoint(i));
            for (int p = s; p < e; p++) {
                int b = d[p] & 0xFF;
                boolean counted = k && (b >= 0x80 ? EncodingDetector.LEGACY_LETTER[b] : asciiLetter(b) && !(punctPair && p > s));
                if (!counted) {
                    stretch = 0;
                    continue;
                }
                if (stretch == 0) {
                    startItem = i;
                    single = false;
                }
                stretch++;
                single |= singleHigh;
                if (stretch >= 3 && (r != Reading.SHIFT_JIS || single)) {
                    return startItem;
                }
            }
        }
        return -1;
    }

    /** UTF-8 forms: three or more consecutive candidate-letter high bytes, in any items, one of them opaque. */
    private static int letterStretchWithOpaque(ByteText t, byte[] d) {
        int stretch = 0;
        int firstOpaque = -1;
        for (int i = 0; i < t.size(); i++) {
            boolean op = t.opaque(i);
            for (int p = t.byteStart(i); p < t.byteEnd(i); p++) {
                int b = d[p] & 0xFF;
                if (b < 0x80 || !EncodingDetector.LEGACY_LETTER[b]) {
                    stretch = 0;
                    firstOpaque = -1;
                    continue;
                }
                stretch++;
                if (op && firstOpaque < 0) {
                    firstOpaque = i;
                }
                if (stretch >= 3 && firstOpaque >= 0) {
                    return firstOpaque;
                }
            }
        }
        return -1;
    }

    /** How a text was read, for {@link #hiddenLegacyWord}. */
    private enum Reading { UTF_8, WINDOWS_1252, SHIFT_JIS }

    /** Whether the scrambler may leave item {@code i}'s bytes as they are under reading {@code r}. */
    private static boolean kept(ByteText t, int i, byte[] d, Reading r) {
        if (t.opaque(i)) {
            return true;
        }
        int cp = t.codePoint(i);
        boolean high = (d[t.byteStart(i)] & 0xFF) >= 0x80;
        if (high && r != Reading.SHIFT_JIS) {
            return true;
        }
        if (Uni.isLetter(cp)) {
            if (!high) {
                // An ASCII letter: in a longer unit the unit changes; alone, the engine never maps it to itself
                // (ScrambleEngine's lone-letter rule; every ASCII letter has alternatives in every usable charset).
                return false;
            }
            return (i == 0 || !Uni.isLetter(t.codePoint(i - 1)))
                    && (i + 1 >= t.size() || !(Uni.isLetter(t.codePoint(i + 1)) || Uni.isMark(t.codePoint(i + 1))));
        }
        if (Uni.isDigit(cp)) {
            return (i == 0 || !Uni.isDigit(t.codePoint(i - 1))) && (i + 1 >= t.size() || !Uni.isDigit(t.codePoint(i + 1)));
        }
        return high;
    }

    private static boolean asciiLetter(int b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z');
    }

    private static boolean letterItem(ByteText t, int i) {
        return !t.opaque(i) && Uni.isLetter(t.codePoint(i));
    }

    /** Decodes {@code data} in a given encoding. The array is copied. */
    public static ByteText decode(byte[] data, Encoding enc) {
        byte[] copy = data.clone();
        if (enc.bomLength() > copy.length) {
            throw new IllegalArgumentException("BOM longer than the data");
        }
        ByteText.Builder b = new ByteText.Builder(copy, enc);
        decodeItems(copy, enc, b);
        return b.build();
    }

    static void decodeItems(byte[] d, Encoding enc, ItemSink sink) {
        int from = enc.bomLength();
        switch (enc.form()) {
            case UTF_8 -> decodeUtf8(d, from, false, sink);
            case UTF_8_HIGH_BYTES_OPAQUE -> decodeUtf8(d, from, true, sink);
            case UTF_16LE -> decodeUtf16(d, from, true, sink);
            case UTF_16BE -> decodeUtf16(d, from, false, sink);
            case LEGACY -> decodeLegacy(d, from, enc.charset(), sink);
            default -> throw new IllegalStateException();
        }
    }

    /**
     * Length of the valid UTF-8 sequence starting at {@code i} with a byte of 0x80 or above, or 0 when there is
     * none. The ranges are those of Unicode table 3-7: no overlong forms, no surrogates, nothing above U+10FFFF.
     */
    static int utf8SequenceLength(byte[] d, int i) {
        int b = d[i] & 0xFF;
        int len;
        int lo = 0x80;
        int hi = 0xBF;
        if (b >= 0xC2 && b <= 0xDF) {
            len = 2;
        } else if (b == 0xE0) {
            len = 3;
            lo = 0xA0;
        } else if (b == 0xED) {
            len = 3;
            hi = 0x9F;
        } else if (b >= 0xE1 && b <= 0xEF) {
            len = 3;
        } else if (b == 0xF0) {
            len = 4;
            lo = 0x90;
        } else if (b == 0xF4) {
            len = 4;
            hi = 0x8F;
        } else if (b >= 0xF1 && b <= 0xF3) {
            len = 4;
        } else {
            return 0;
        }
        if (i + len > d.length) {
            return 0;
        }
        int c1 = d[i + 1] & 0xFF;
        if (c1 < lo || c1 > hi) {
            return 0;
        }
        for (int k = 2; k < len; k++) {
            int c = d[i + k] & 0xFF;
            if (c < 0x80 || c > 0xBF) {
                return 0;
            }
        }
        return len;
    }

    private static void decodeUtf8(byte[] d, int from, boolean highOpaque, ItemSink sink) {
        int i = from;
        while (i < d.length && !sink.stop()) {
            int b = d[i] & 0xFF;
            if (b < 0x80) {
                sink.item(b, i, i + 1);
                i++;
                continue;
            }
            int len = highOpaque ? 0 : utf8SequenceLength(d, i);
            if (len == 0) {
                sink.opaque(i, i + 1);
                i++;
                continue;
            }
            int cp = switch (len) {
                case 2 -> (b & 0x1F) << 6 | (d[i + 1] & 0x3F);
                case 3 -> (b & 0x0F) << 12 | (d[i + 1] & 0x3F) << 6 | (d[i + 2] & 0x3F);
                default -> (b & 0x07) << 18 | (d[i + 1] & 0x3F) << 12 | (d[i + 2] & 0x3F) << 6 | (d[i + 3] & 0x3F);
            };
            sink.item(cp, i, i + len);
            i += len;
        }
    }

    private static int unit16(byte[] d, int i, boolean le) {
        return le ? (d[i] & 0xFF) | (d[i + 1] & 0xFF) << 8 : (d[i] & 0xFF) << 8 | (d[i + 1] & 0xFF);
    }

    private static void decodeUtf16(byte[] d, int from, boolean le, ItemSink sink) {
        int i = from;
        while (i + 1 < d.length && !sink.stop()) {
            int u = unit16(d, i, le);
            if (Character.isHighSurrogate((char) u) && i + 3 < d.length) {
                int v = unit16(d, i + 2, le);
                if (Character.isLowSurrogate((char) v)) {
                    sink.item(Character.toCodePoint((char) u, (char) v), i, i + 4);
                    i += 4;
                    continue;
                }
            }
            if (Character.isSurrogate((char) u)) {
                sink.opaque(i, i + 2);
            } else {
                sink.item(u, i, i + 2);
            }
            i += 2;
        }
        if (i < d.length && !sink.stop()) {
            sink.opaque(i, d.length);                   // odd last byte
        }
    }

    /**
     * One character at a time with a fresh strict decoder state: possible because only stateless charsets are
     * {@link #usable}. A byte below 0x80 at a character boundary is ASCII in every usable charset.
     */
    static void decodeLegacy(byte[] d, int from, Charset cs, ItemSink sink) {
        if (!usable(cs)) {
            throw new IllegalArgumentException("charset not usable item by item");
        }
        int[] single = singleByteTableOrNull(cs);
        CharsetDecoder dec = strictDecoder(cs);
        ByteBuffer in = ByteBuffer.wrap(d);
        CharBuffer out = CharBuffer.allocate(2);
        int i = from;
        while (i < d.length && !sink.stop()) {
            int b = d[i] & 0xFF;
            if (b < 0x80) {
                sink.item(b, i, i + 1);
                i++;
                continue;
            }
            if (single != null) {
                if (single[b] >= 0) {
                    sink.item(single[b], i, i + 1);
                } else {
                    sink.opaque(i, i + 1);
                }
                i++;
                continue;
            }
            int cp = -1;
            int end = -1;
            for (int cap = 1; cap <= 2 && cp < 0; cap++) {
                dec.reset();
                in.limit(d.length);
                in.position(i);
                out.clear();
                out.limit(cap);
                CoderResult r = dec.decode(in, out, true);
                if (r.isUnderflow()) {
                    r = dec.flush(out);
                }
                int produced = out.position();
                if (produced == 0) {
                    if (r.isError() || !r.isOverflow()) {
                        break;                          // error at i, or nothing decodable
                    }
                    continue;                           // needs two chars: a supplementary character
                }
                out.flip();
                int c = Character.codePointAt(out, 0);
                if (Character.charCount(c) != produced || (c <= 0xFFFF && Character.isSurrogate((char) c))) {
                    break;
                }
                cp = c;
                end = in.position();
            }
            if (cp < 0 || end <= i) {
                sink.opaque(i, i + 1);
                i++;
            } else {
                sink.item(cp, i, end);
                i = end;
            }
        }
    }

    // ---- encoding -------------------------------------------------------------------------------------------------

    /**
     * The bytes of {@code original} with its text replaced by {@code replaced}, which must have the same code points
     * as {@link ByteText#text()} wherever an item is opaque ({@link ByteText#OPAQUE}) and the same number of code
     * points overall; the scramble engine keeps both. Unchanged items keep their original bytes.
     *
     * @throws SanitizeException exit 70 when a changed character cannot be encoded, or when the result does not
     *                           decode back to the same items
     */
    public static byte[] encode(ByteText original, CharSequence replaced) throws SanitizeException {
        Encoding enc = original.encoding();
        byte[] src = original.rawBytes();
        ByteArrayOutputStream out = new ByteArrayOutputStream(src.length + 16);
        out.write(src, 0, original.bomLength());
        Strict legacy = enc.form() == Form.LEGACY ? new Strict(enc.charset()) : null;
        int n = original.size();
        int p = 0;
        for (int i = 0; i < n; i++) {
            if (p >= replaced.length()) {
                throw new IllegalArgumentException("replacement text has fewer code points");
            }
            int c = Character.codePointAt(replaced, p);
            p += Character.charCount(c);
            if (original.opaque(i)) {
                if (c != ByteText.OPAQUE) {
                    throw new IllegalArgumentException("an opaque item was replaced");
                }
                out.write(src, original.byteStart(i), original.byteEnd(i) - original.byteStart(i));
            } else if (c == original.codePoint(i)) {
                out.write(src, original.byteStart(i), original.byteEnd(i) - original.byteStart(i));
            } else {
                byte[] e = encodeOne(enc, legacy, c);
                if (e == null) {
                    throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.TEXT_UNENCODABLE, i);
                }
                out.write(e, 0, e.length);
            }
        }
        if (p != replaced.length()) {
            throw new IllegalArgumentException("replacement text has more code points");
        }
        byte[] result = out.toByteArray();
        verify(original, result, replaced);
        return result;
    }

    /** The result decodes, in the same encoding, to the same items: opaque where they were, the expected code points. */
    private static void verify(ByteText original, byte[] result, CharSequence replaced) throws SanitizeException {
        // Item by item as the result decodes, without building a second ByteText (review M1-5-a finding 2: memory).
        int n = original.size();
        int[] state = {0, 0, -1};   // item index, position in replaced, first mismatch
        decodeItems(result, original.encoding(), new ItemSink() {
            @Override
            public void item(int cp, int start, int end) {
                check(cp, false);
            }

            @Override
            public void opaque(int start, int end) {
                check(0, true);
            }

            private void check(int cp, boolean op) {
                int i = state[0]++;
                if (i >= n) {
                    state[2] = n;
                    return;
                }
                int c = Character.codePointAt(replaced, state[1]);
                state[1] += Character.charCount(c);
                if (original.opaque(i) != op || (!op && cp != c)) {
                    state[2] = i;
                }
            }

            @Override
            public boolean stop() {
                return state[2] >= 0;
            }
        });
        if (state[2] < 0 && state[0] != n) {
            state[2] = Math.min(n, state[0]);
        }
        if (state[2] >= 0) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.TEXT_REDECODE_MISMATCH, state[2]);
        }
    }

    /** The bytes of one code point, or null when the encoding cannot hold it. */
    private static byte[] encodeOne(Encoding enc, Strict legacy, int cp) {
        if (cp < 0 || cp > Character.MAX_CODE_POINT || (cp >= 0xD800 && cp <= 0xDFFF)) {
            return null;
        }
        return switch (enc.form()) {
            case UTF_8 -> new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
            case UTF_8_HIGH_BYTES_OPAQUE -> cp < 0x80 ? new byte[] {(byte) cp} : null;
            case UTF_16LE -> new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_16LE);
            case UTF_16BE -> new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_16BE);
            case LEGACY -> legacy.encode(cp);
        };
    }

    /**
     * A strict encoder and decoder for one charset: the single definition of "this charset can hold this
     * character", shared by the text encoder and the scramble pools ({@code docsan.scramble.Pools}). A character is
     * held when it encodes with {@link CodingErrorAction#REPORT} and its bytes decode back to the same character; a
     * one-way ("best fit") mapping, such as U+3094 in windows-31j (it reads back as U+30F4), is not. Not thread-safe.
     */
    public static final class Strict {
        private final CharsetEncoder enc;
        private final CharsetDecoder dec;

        public Strict(Charset cs) {
            enc = cs.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            dec = strictDecoder(cs);
        }

        public boolean canHold(int cp) {
            return encode(cp) != null;
        }

        /** The bytes of {@code cp}, or null when the charset cannot hold it. */
        public byte[] encode(int cp) {
            if (cp < 0 || cp > Character.MAX_CODE_POINT || (cp >= 0xD800 && cp <= 0xDFFF)) {
                return null;
            }
            String s = new String(Character.toChars(cp));
            ByteBuffer b;
            try {
                enc.reset();
                b = enc.encode(CharBuffer.wrap(s));
            } catch (CharacterCodingException e) {
                return null;
            }
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            try {
                dec.reset();
                if (bytes.length == 0 || !dec.decode(ByteBuffer.wrap(bytes)).toString().equals(s)) {
                    return null;
                }
            } catch (CharacterCodingException e) {
                return null;
            }
            return bytes;
        }
    }

    // ---- charsets -------------------------------------------------------------------------------------------------

    /**
     * Whether a legacy charset can be decoded and encoded item by item: it can encode; it is not stateful
     * (ISO-2022, UTF-7, compound text) and not a Unicode form (UTF-16 and UTF-32 have their own forms, CESU-8 is
     * not a document encoding); and it is ASCII-compatible, every byte below 0x80 decoding alone to that character
     * and every such character encoding to that byte.
     */
    public static boolean usable(Charset cs) {
        return USABLE.computeIfAbsent(cs, TextCodec::computeUsable);
    }

    private static boolean computeUsable(Charset cs) {
        String name = cs.name().toUpperCase(Locale.ROOT);
        if (!cs.canEncode() || name.contains("2022") || name.contains("UTF") || name.contains("CESU")
                || name.contains("COMPOUND_TEXT") || name.contains("JISAUTODETECT") || name.startsWith("UNICODE")
                || name.contains("UCS") || name.equals("X-UTF-16LE-BOM") || name.equals("X-UTF-32BE-BOM")) {
            return false;
        }
        CharsetDecoder dec = strictDecoder(cs);
        CharsetEncoder enc = cs.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        for (int b = 0; b < 0x80; b++) {
            try {
                dec.reset();
                String s = dec.decode(ByteBuffer.wrap(new byte[] {(byte) b})).toString();
                if (s.length() != 1 || s.charAt(0) != b) {
                    return false;
                }
                enc.reset();
                ByteBuffer e = enc.encode(CharBuffer.wrap(new char[] {(char) b}));
                if (e.remaining() != 1 || e.get(0) != (byte) b) {
                    return false;
                }
            } catch (CharacterCodingException | RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    /**
     * For a single-byte charset (every character encodes to one byte), the code point of each byte, -1 where the
     * byte is undefined. Null for a multi-byte charset.
     */
    static int[] singleByteTableOrNull(Charset cs) {
        int[] t = SINGLE_BYTE.computeIfAbsent(cs, TextCodec::computeSingleByte);
        return t.length == 0 ? null : t;
    }

    /** {@link #singleByteTableOrNull} for a charset known to be single-byte. */
    static int[] singleByteTable(Charset cs) {
        int[] t = singleByteTableOrNull(cs);
        if (t == null) {
            throw new IllegalArgumentException("not a single-byte charset");
        }
        return t;
    }

    private static int[] computeSingleByte(Charset cs) {
        if (cs.newEncoder().maxBytesPerChar() > 1.0f) {
            return new int[0];
        }
        int[] t = new int[256];
        CharsetDecoder dec = strictDecoder(cs);
        for (int b = 0; b < 256; b++) {
            try {
                dec.reset();
                String s = dec.decode(ByteBuffer.wrap(new byte[] {(byte) b})).toString();
                t[b] = s.codePointCount(0, s.length()) == 1 ? s.codePointAt(0) : -1;
            } catch (CharacterCodingException e) {
                t[b] = -1;
            }
        }
        return t;
    }

    private static CharsetDecoder strictDecoder(Charset cs) {
        return cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
    }
}

package docsan.text;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which encoding a text or HTML file is in, without a detection library (PLAN.md 3f). First match wins:
 *
 * <ol>
 *   <li>{@link Step#BOM}: {@code EF BB BF}, {@code FF FE}, {@code FE FF}. The BOM is kept as bytes.</li>
 *   <li>{@link Step#DECLARED}, HTML only: a {@code charset=} declaration in the first {@value #DECLARATION_WINDOW}
 *       bytes, mapped to a JDK charset that {@link TextCodec} can work with item by item. A declared UTF-16, an
 *       unknown label and a stateful charset are ignored.</li>
 *   <li>{@link Step#UTF16_WITHOUT_BOM}: even length, and zero bytes concentrated at odd offsets (little-endian) or
 *       even offsets (big-endian). Before UTF-8, because ASCII in UTF-16 is also valid UTF-8. The same rule as type
 *       detection uses ({@code docsan.detect.TextProbe}), so both always agree.</li>
 *   <li>{@link Step#UTF8}: a strict UTF-8 decode succeeds.</li>
 *   <li>(before step 5, added in the M1-3 review) {@link Step#WINDOWS_1252} when every high byte is typographic
 *       punctuation ({@link #onlyTypographicHighBytes}): English with curly apostrophes was read as Shift_JIS.</li>
 *   <li>{@link Step#SHIFT_JIS}: a strict {@code Shift_JIS} decode accepts the whole file and finds at least one
 *       two-byte character. Before damaged UTF-8 (order changed in the M1-3 review): Shift_JIS pairs often form
 *       valid UTF-8 by accident (a half-width katakana byte before a lead byte, a level-2 kanji before a lead byte),
 *       and read as damaged UTF-8 the rest of the Japanese would be kept as opaque bytes. A wrong guess this way
 *       scrambles, never keeps.</li>
 *   <li>{@link Step#UTF8_DAMAGED}: bytes inside valid multi-byte sequences outnumber the other bytes of 0x80 and
 *       above; the others become opaque items.</li>
 *   <li>{@link Step#WINDOWS_1252}: at least one high byte that is a letter in windows-1252 touches another letter.
 *       The five bytes windows-1252 leaves undefined become opaque items.</li>
 *   <li>{@link Step#ASCII_STRAY_BYTES}: otherwise ASCII with stray bytes; every byte of 0x80 and above is an opaque
 *       item.</li>
 * </ol>
 *
 * Steps 7 and 8 rest on one heuristic ("inside a word"): it errs toward scrambling, never toward keeping. Other
 * single-byte code pages are not told apart from windows-1252 (PLAN.md risk R4). The same test, applied to the
 * opaque items of a UTF-8 text, refuses a text that hides words of another encoding
 * ({@link TextCodec#hiddenLegacyWord}).
 */
public final class EncodingDetector {
    /** HTML: bytes searched for a charset declaration. */
    public static final int DECLARATION_WINDOW = 4096;
    /** Bytes looked at to recognize UTF-16 without a byte-order mark. */
    public static final int UTF16_SAMPLE = 64 * 1024;

    /** The step of the procedure that decided. */
    public enum Step { BOM, DECLARED, UTF16_WITHOUT_BOM, UTF8, SHIFT_JIS, UTF8_DAMAGED, WINDOWS_1252, ASCII_STRAY_BYTES }

    static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    /**
     * The single-byte code pages a word hidden in kept bytes is looked for in (PLAN.md 3f, "Words hidden in kept
     * bytes"), and the unit tests fuzz.
     */
    public static final java.util.List<String> CANDIDATE_CODE_PAGES = java.util.List.of("windows-1250",
            "windows-1251", "windows-1252", "windows-1253", "windows-1254", "windows-1255", "windows-1256",
            "windows-1257", "windows-1258", "KOI8-R", "KOI8-U", "ISO-8859-2", "ISO-8859-5", "ISO-8859-7");

    /** For each byte: a letter in at least one of {@link #CANDIDATE_CODE_PAGES}. ASCII letters included. */
    static final boolean[] LEGACY_LETTER = legacyLetters();
    static final Charset SHIFT_JIS = Charset.forName("Shift_JIS");

    /** The search the gate's own detection uses for a declaration ({@code gate/structure.py _CHARSET}). */
    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*[\"']?\\s*([A-Za-z0-9_.:-]+)",
            Pattern.CASE_INSENSITIVE);

    /**
     * Labels mapped as the WHATWG Encoding Standard maps them, because that is what a browser shows: an
     * {@code iso-8859-1} page is read as windows-1252, so its bytes 0x80-0x9F are letters and punctuation, not
     * controls. Any other label goes to {@link Charset#forName}.
     */
    private static final Map<String, String> LABELS = labels();

    private EncodingDetector() {
    }

    /** Detects the encoding of {@code data}; {@code html} enables the charset declaration (step 2). */
    public static TextCodec.Encoding detect(byte[] data, boolean html) {
        int n = data.length;
        if (n >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_8, StandardCharsets.UTF_8, 3, Step.BOM);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_16LE, StandardCharsets.UTF_16LE, 2, Step.BOM);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_16BE, StandardCharsets.UTF_16BE, 2, Step.BOM);
        }
        if (html) {
            TextCodec.Encoding declared = declared(data);
            if (declared != null) {
                return declared;
            }
        }
        Charset wide = utf16WithoutBom(head(data, UTF16_SAMPLE), n);
        if (wide != null) {
            TextCodec.Form f = wide.equals(StandardCharsets.UTF_16LE) ? TextCodec.Form.UTF_16LE : TextCodec.Form.UTF_16BE;
            return new TextCodec.Encoding(f, wide, 0, Step.UTF16_WITHOUT_BOM);
        }
        long[] counts = utf8Counts(data);
        if (counts[1] == 0) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_8, StandardCharsets.UTF_8, 0, Step.UTF8);
        }
        if (onlyTypographicHighBytes(data)) {
            return new TextCodec.Encoding(TextCodec.Form.LEGACY, WINDOWS_1252, 0, Step.WINDOWS_1252);
        }
        if (strictShiftJis(data)) {
            return new TextCodec.Encoding(TextCodec.Form.LEGACY, SHIFT_JIS, 0, Step.SHIFT_JIS);
        }
        if (counts[0] > counts[1]) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_8, StandardCharsets.UTF_8, 0, Step.UTF8_DAMAGED);
        }
        if (windows1252LetterInWord(data)) {
            return new TextCodec.Encoding(TextCodec.Form.LEGACY, WINDOWS_1252, 0, Step.WINDOWS_1252);
        }
        return new TextCodec.Encoding(TextCodec.Form.UTF_8_HIGH_BYTES_OPAQUE, StandardCharsets.UTF_8, 0,
                Step.ASCII_STRAY_BYTES);
    }

    /**
     * Step 3 on the first {@value #UTF16_SAMPLE} bytes of content {@code totalLength} long: UTF-16LE, UTF-16BE or
     * null. Even length; zero bytes on one side only, and on at least a quarter of that side: the high bytes of
     * Latin text in UTF-16.
     */
    public static Charset utf16WithoutBom(byte[] head, long totalLength) {
        if (totalLength % 2 != 0 || head.length < 2) {
            return null;
        }
        int pairs = head.length / 2;
        int even = 0;
        int odd = 0;
        for (int i = 0; i + 1 < head.length; i += 2) {
            if (head[i] == 0) {
                even++;
            }
            if (head[i + 1] == 0) {
                odd++;
            }
        }
        if (odd * 4 >= pairs && even * 8 <= odd) {
            return StandardCharsets.UTF_16LE;
        }
        if (even * 4 >= pairs && odd * 8 <= even) {
            return StandardCharsets.UTF_16BE;
        }
        return null;
    }

    private static boolean[] legacyLetters() {
        boolean[] l = new boolean[256];
        for (String name : CANDIDATE_CODE_PAGES) {
            int[] table = TextCodec.singleByteTable(Charset.forName(name));
            for (int b = 0; b < 256; b++) {
                l[b] |= table[b] >= 0 && Uni.isLetter(table[b]);
            }
        }
        return l;
    }

    /**
     * A byte of 0x80 and above that is defined in windows-1252 and a letter in none of the candidate code pages:
     * curly quotes and apostrophes, dashes, ellipsis, no-break space and the like.
     */
    static boolean typographic(int b) {
        return b >= 0x80 && !LEGACY_LETTER[b] && TextCodec.singleByteTable(WINDOWS_1252)[b] >= 0;
    }

    /**
     * True when every byte of 0x80 and above is typographic: defined in windows-1252 and a letter in none of the
     * candidate code pages (curly quotes and apostrophes, dashes, ellipsis, no-break space, ...), and there is at
     * least one. Such a file is windows-1252 punctuation in ASCII text, even when its bytes happen to pair up as
     * Shift_JIS ({@code ’s} is {@code 92 73}, a kanji).
     */
    static boolean onlyTypographicHighBytes(byte[] d) {
        boolean any = false;
        for (byte x : d) {
            int b = x & 0xFF;
            if (b >= 0x80) {
                if (!typographic(b)) {
                    return false;
                }
                any = true;
            }
        }
        return any;
    }

    // ---- step 2 ---------------------------------------------------------------------------------------------------

    private static TextCodec.Encoding declared(byte[] data) {
        String window = new String(data, 0, Math.min(data.length, DECLARATION_WINDOW), StandardCharsets.ISO_8859_1);
        Matcher m = CHARSET.matcher(window);
        if (!m.find()) {
            return null;
        }
        Charset cs = forLabel(m.group(1));
        if (cs == null) {
            return null;
        }
        if (cs.equals(StandardCharsets.UTF_8)) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_8, cs, 0, Step.DECLARED);
        }
        return new TextCodec.Encoding(TextCodec.Form.LEGACY, cs, 0, Step.DECLARED);
    }

    /**
     * The charset a declared label names, or null when the label is unknown, names UTF-16 (ignored without a BOM,
     * PLAN.md 3f), or names a charset {@link TextCodec} cannot work with item by item ({@link TextCodec#usable}).
     */
    public static Charset forLabel(String label) {
        String l = label.trim().toLowerCase(Locale.ROOT);
        if (l.startsWith("utf-16") || l.startsWith("utf16") || l.equals("unicode") || l.startsWith("ucs-2")
                || l.equals("unicodefffe") || l.equals("csunicode")) {
            return null;
        }
        if (l.equals("utf-8") || l.equals("utf8") || l.equals("unicode-1-1-utf-8")) {
            return StandardCharsets.UTF_8;
        }
        String mapped = LABELS.getOrDefault(l, l);
        Charset cs;
        try {
            cs = Charset.forName(mapped);
        } catch (IllegalArgumentException e) {      // unknown or illegal name: ignored, the next step decides
            return null;
        }
        if (cs.equals(StandardCharsets.UTF_8)) {
            return cs;
        }
        return TextCodec.usable(cs) ? cs : null;
    }

    private static Map<String, String> labels() {
        Map<String, String> m = new java.util.TreeMap<>();
        for (String l : new String[] {"ascii", "us-ascii", "ansi_x3.4-1968", "iso-8859-1", "iso8859-1", "iso_8859-1",
                "iso88591", "iso_8859-1:1987", "latin1", "l1", "cp819", "ibm819", "iso-ir-100", "csisolatin1",
                "cp1252", "x-cp1252", "windows-1252"}) {
            m.put(l, "windows-1252");
        }
        for (String l : new String[] {"iso-8859-9", "iso8859-9", "iso_8859-9", "iso88599", "iso_8859-9:1989",
                "latin5", "l5", "iso-ir-148", "csisolatin5", "cp1254", "x-cp1254", "windows-1254"}) {
            m.put(l, "windows-1254");
        }
        for (String l : new String[] {"tis-620", "iso-8859-11", "iso8859-11", "iso885911", "dos-874",
                "windows-874"}) {
            m.put(l, "x-windows-874");
        }
        for (String l : new String[] {"gb2312", "gb_2312", "gb_2312-80", "chinese", "csgb2312", "csiso58gb231280",
                "iso-ir-58", "x-gbk", "gbk"}) {
            m.put(l, "GBK");
        }
        for (String l : new String[] {"big5", "big5-hkscs", "cn-big5", "csbig5", "x-x-big5"}) {
            m.put(l, "Big5-HKSCS");
        }
        for (String l : new String[] {"shift_jis", "shift-jis", "sjis", "ms_kanji", "csshiftjis", "windows-31j",
                "x-sjis", "ms932"}) {
            m.put(l, "windows-31j");
        }
        for (String l : new String[] {"euc-kr", "cseuckr", "csksc56011987", "iso-ir-149", "korean", "ks_c_5601-1987",
                "ks_c_5601-1989", "ksc5601", "ksc_5601", "windows-949"}) {
            m.put(l, "x-windows-949");
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    // ---- steps 4 to 7 ---------------------------------------------------------------------------------------------

    /**
     * {@code [bytes inside valid multi-byte UTF-8 sequences, other bytes of 0x80 and above]}. Valid means what a
     * strict decoder accepts: no overlong forms, no surrogates, nothing above U+10FFFF.
     */
    static long[] utf8Counts(byte[] d) {
        long valid = 0;
        long other = 0;
        int i = 0;
        while (i < d.length) {
            int b = d[i] & 0xFF;
            if (b < 0x80) {
                i++;
                continue;
            }
            int len = TextCodec.utf8SequenceLength(d, i);
            if (len > 0) {
                valid += len;
                i += len;
            } else {
                other++;
                i++;
            }
        }
        return new long[] {valid, other};
    }

    /** Step 6: the strict decoder accepts every byte, and at least one character took two bytes. */
    static boolean strictShiftJis(byte[] d) {
        boolean[] twoByte = {false};
        boolean[] bad = {false};
        TextCodec.decodeLegacy(d, 0, SHIFT_JIS, new TextCodec.ItemSink() {
            @Override
            public void item(int cp, int start, int end) {
                if (end - start >= 2) {
                    twoByte[0] = true;
                }
            }

            @Override
            public void opaque(int start, int end) {
                bad[0] = true;
            }

            @Override
            public boolean stop() {
                return bad[0];
            }
        });
        return !bad[0] && twoByte[0];
    }

    /** Step 7: a high byte that is a letter in windows-1252 has a neighbour that is a letter in windows-1252. */
    static boolean windows1252LetterInWord(byte[] d) {
        int[] table = TextCodec.singleByteTable(WINDOWS_1252);
        for (int i = 0; i < d.length; i++) {
            int b = d[i] & 0xFF;
            if (b < 0x80 || !letter(table[b])) {
                continue;
            }
            if ((i > 0 && letter(table[d[i - 1] & 0xFF])) || (i + 1 < d.length && letter(table[d[i + 1] & 0xFF]))) {
                return true;
            }
        }
        return false;
    }

    private static boolean letter(int cp) {
        return cp >= 0 && Uni.isLetter(cp);
    }

    private static byte[] head(byte[] d, int len) {
        return d.length <= len ? d : java.util.Arrays.copyOf(d, len);
    }
}

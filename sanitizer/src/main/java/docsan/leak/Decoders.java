package docsan.leak;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/**
 * The decodings {@link LayerWalker} peels (PLAN.md 3a). Each one is written to see at least what the gate's
 * layer walker sees ({@code gate/layers.py}, read as a description; nothing here calls or copies it): where the
 * gate's Python works on text decoded with {@code surrogateescape}, these work on bytes, which gives the same
 * result because every syntax involved is ASCII and an ASCII byte is never part of a multi-byte UTF-8 sequence.
 * Nothing here ever builds a lone surrogate into a Java string.
 */
final class Decoders {
    private Decoders() {
    }

    // ---- character references -------------------------------------------------------------------------------------

    /** Longest name (characters) the reference syntax reads before giving up, as in Python's {@code html.unescape}. */
    static final int NAME_WINDOW = 32;
    private static final Map<String, String> NAMED = loadNamed();
    /** Names valid without a semicolon (the HTML "legacy" names), longest first. */
    private static final List<String> LEGACY = legacyNames();
    private static final int LONGEST_LEGACY = LEGACY.isEmpty() ? 0 : LEGACY.get(0).length();
    private static final int[] C1 = {0x20AC, 0x81, 0x201A, 0x192, 0x201E, 0x2026, 0x2020, 0x2021, 0x2C6, 0x2030, 0x160,
            0x2039, 0x152, 0x8D, 0x17D, 0x8F, 0x90, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x2DC, 0x2122,
            0x161, 0x203A, 0x153, 0x9D, 0x17E, 0x178};

    /** The WHATWG table, {@code name} (with or without its semicolon) to characters. */
    private static Map<String, String> loadNamed() {
        Pattern entry = Pattern.compile("\"&([A-Za-z0-9]+;?)\"\\s*:\\s*\\{\\s*\"codepoints\"\\s*:\\s*\\[([0-9,\\s]+)\\]");
        Map<String, String> m = new HashMap<>();
        try (InputStream in = Decoders.class.getResourceAsStream("/docsan/html/entities.json")) {
            if (in == null) {
                throw new IllegalStateException("entity table missing");
            }
            Matcher x = entry.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            while (x.find()) {
                StringBuilder b = new StringBuilder(2);
                for (String cp : x.group(2).split(",")) {
                    b.appendCodePoint(Integer.parseInt(cp.trim()));
                }
                m.put(x.group(1), b.toString());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (m.size() < 2000) {
            throw new IllegalStateException("entity table incomplete");
        }
        return Collections.unmodifiableMap(m);
    }

    private static List<String> legacyNames() {
        List<String> l = new ArrayList<>();
        for (String k : NAMED.keySet()) {
            if (!k.endsWith(";")) {
                l.add(k);
            }
        }
        l.sort((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        return List.copyOf(l);
    }

    static int namedCount() {
        return NAMED.size();
    }

    /** A character that ends a reference name: tab, line feed, form feed, space, {@code < & # ;}. */
    static boolean nameEnd(int c) {
        return c == '\t' || c == '\n' || c == '\f' || c == ' ' || c == '<' || c == '&' || c == '#' || c == ';';
    }

    private static boolean hex(int c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static boolean digit(int c) {
        return c >= '0' && c <= '9';
    }

    /**
     * What a numeric reference decodes to: the HTML numeric-reference rules as Python applies them. Windows-1252
     * remapping of 0x80-0x9F, U+FFFD for zero, surrogates and values above U+10FFFF, and the empty string for
     * controls and noncharacters (removed, so the letters on either side join).
     */
    static String numeric(long v) {
        if (v == 0) {
            return "�";
        }
        if (v == 0x0D) {
            return "\r";
        }
        if (v >= 0x80 && v <= 0x9F) {
            return new String(Character.toChars(C1[(int) v - 0x80]));
        }
        if (v > 0x10FFFF || (v >= 0xD800 && v <= 0xDFFF)) {
            return "�";
        }
        int c = (int) v;
        if ((c >= 0x01 && c <= 0x08) || c == 0x0B || (c >= 0x0E && c <= 0x1F) || (c >= 0x7F && c <= 0x9F)
                || (c >= 0xFDD0 && c <= 0xFDEF) || (c & 0xFFFE) == 0xFFFE) {
            return "";
        }
        return new String(Character.toChars(c));
    }

    /** One reference found at an ampersand: how many units it spans and what it decodes to; null for none. */
    private record Ref(int length, String value) {
    }

    /** Units of a text: chars of a string, or bytes. */
    private interface Units {
        int length();

        /** The unit at {@code i} as an unsigned value. */
        int at(int i);
    }

    /**
     * The reference starting at the ampersand at {@code amp}, or null. Mirrors {@code html.unescape}: numeric
     * {@code &#digits;?} and {@code &#xhex;?}; otherwise a name run of up to {@value #NAME_WINDOW} characters
     * (anything but {@link #nameEnd}) and an optional semicolon, looked up whole, then by the longest legacy name
     * that is a prefix of it. A name holds only ASCII letters and digits, so a run with any other character can
     * match only by prefix, and the window then never matters: units can be counted as bytes.
     */
    private static Ref ref(Units s, int amp) {
        int n = s.length();
        int i = amp + 1;
        if (i >= n) {
            return null;
        }
        if (s.at(i) == '#') {
            boolean hx = i + 1 < n && (s.at(i + 1) == 'x' || s.at(i + 1) == 'X');
            int j = hx ? i + 2 : i + 1;
            int start = j;
            long v = 0;
            while (j < n && (hx ? hex(s.at(j)) : digit(s.at(j)))) {
                int d = Character.digit(s.at(j), 16);
                v = v > 0x10FFFF ? v : v * (hx ? 16 : 10) + d;
                j++;
            }
            if (j == start) {
                return null;
            }
            if (j < n && s.at(j) == ';') {
                j++;
            }
            return new Ref(j - amp, numeric(v));
        }
        int j = i;
        boolean ascii = true;
        while (j < n && !nameEnd(s.at(j))) {
            ascii &= s.at(j) < 0x80;
            j++;
        }
        int run = j - i;
        if (run == 0) {
            return null;
        }
        if (ascii && run <= NAME_WINDOW) {
            StringBuilder name = new StringBuilder(run + 1);
            for (int k = i; k < j; k++) {
                name.append((char) s.at(k));
            }
            if (j < n && s.at(j) == ';') {
                String v = NAMED.get(name + ";");
                if (v != null) {
                    return new Ref(run + 2, v);
                }
            }
            String v = NAMED.get(name.toString());
            if (v != null) {
                return new Ref(run + 1, v);
            }
        }
        // Longest legacy name that is a proper prefix of the run (an exact one was looked up above).
        int max = Math.min(run, LONGEST_LEGACY);
        for (String l : LEGACY) {
            if (l.length() > max) {
                continue;
            }
            boolean match = true;
            for (int k = 0; k < l.length() && match; k++) {
                match = s.at(i + k) == l.charAt(k);
            }
            if (match) {
                return new Ref(l.length() + 1, NAMED.get(l));
            }
        }
        return null;
    }

    /** {@code html.unescape} on text; the same object when there is nothing to decode. */
    static CharSequence unescape(CharSequence s) {
        int first = indexOf(s, '&', 0);
        if (first < 0) {
            return s;
        }
        Units u = new Units() {
            @Override
            public int length() {
                return s.length();
            }

            @Override
            public int at(int i) {
                return s.charAt(i);
            }
        };
        StringBuilder out = null;
        int copied = 0;
        for (int i = first; i >= 0 && i < s.length(); ) {
            Ref r = ref(u, i);
            if (r == null) {
                i = indexOf(s, '&', i + 1);
                continue;
            }
            if (out == null) {
                out = new StringBuilder(s.length());
            }
            out.append(s, copied, i).append(r.value());
            i += r.length();
            copied = i;
            i = indexOf(s, '&', i);
        }
        if (out == null) {
            return s;
        }
        return out.append(s, copied, s.length()).toString();
    }

    private static int indexOf(CharSequence s, char c, int from) {
        for (int i = from; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }

    /** The same on bytes read as UTF-8; replacements are written as UTF-8. Null when nothing changes. */
    static byte[] unescape(byte[] d) {
        Units u = new Units() {
            @Override
            public int length() {
                return d.length;
            }

            @Override
            public int at(int i) {
                return d[i] & 0xFF;
            }
        };
        ByteArrayOutputStream out = null;
        int copied = 0;
        for (int i = 0; i < d.length; i++) {
            if (d[i] != '&') {
                continue;
            }
            Ref r = ref(u, i);
            if (r == null) {
                continue;
            }
            byte[] v = r.value().getBytes(StandardCharsets.UTF_8);
            if (r.length() == v.length && java.util.Arrays.equals(d, i, i + v.length, v, 0, v.length)) {
                continue;   // decodes to itself: no change
            }
            if (out == null) {
                out = new ByteArrayOutputStream(d.length);
            }
            out.write(d, copied, i - copied);
            out.writeBytes(v);
            copied = i + r.length();
            i = copied - 1;
        }
        if (out == null) {
            return null;
        }
        out.write(d, copied, d.length - copied);
        return out.toByteArray();
    }

    // ---- base64-looking runs in text ------------------------------------------------------------------------------

    /** Shortest run {@link #blankBlobs} considers. */
    static final int BLOB_MIN_RUN = 40;

    /**
     * Whether {@code run}, a run of base64 characters, is one {@link #blankBlobs} blanks: {@value #BLOB_MIN_RUN} or more
     * characters, at least 15% upper case, 15% lower case and 4% digits (added in review M6-4).
     */
    static boolean blob(CharSequence run) {
        int len = run.length();
        if (len < BLOB_MIN_RUN) {
            return false;
        }
        int upper = 0;
        int lower = 0;
        int digits = 0;
        for (int i = 0; i < len; i++) {
            char c = run.charAt(i);
            if (!blobChar(c)) {
                return false;
            }
            if (c >= 'A' && c <= 'Z') {
                upper++;
            } else if (c >= 'a' && c <= 'z') {
                lower++;
            } else if (c >= '0' && c <= '9') {
                digits++;
            }
        }
        return upper * 100 >= 15 * len && lower * 100 >= 15 * len && digits * 100 >= 4 * len;
    }

    private static boolean blobChar(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/'
                || c == '=' || c == '_' || c == '-';
    }

    /**
     * The text with every run of {@value #BLOB_MIN_RUN} or more base64 characters that mixes cases and digits (at
     * least 15% upper case, 15% lower case and 4% digits) replaced by one space; the same object when there is none.
     * The gate blanks such runs before tokenizing ({@code gate/leak.py}), which cuts the words on either side of a
     * run short: those shorter words are tokens of its view, so they are read here too, beside the unblanked text.
     */
    static CharSequence blankBlobs(CharSequence s) {
        int n = s.length();
        if (n < BLOB_MIN_RUN) {
            return s;
        }
        StringBuilder out = null;
        int copied = 0;
        int i = 0;
        while (i < n) {
            if (!blobChar(s.charAt(i))) {
                i++;
                continue;
            }
            int j = i;
            int upper = 0;
            int lower = 0;
            int digits = 0;
            while (j < n && blobChar(s.charAt(j))) {
                char c = s.charAt(j);
                if (c >= 'A' && c <= 'Z') {
                    upper++;
                } else if (c >= 'a' && c <= 'z') {
                    lower++;
                } else if (c >= '0' && c <= '9') {
                    digits++;
                }
                j++;
            }
            int len = j - i;
            if (len >= BLOB_MIN_RUN && upper * 100 >= 15 * len && lower * 100 >= 15 * len && digits * 100 >= 4 * len) {
                if (out == null) {
                    out = new StringBuilder(n);
                }
                out.append(s, copied, i).append(' ');
                copied = j;
            }
            i = j;
        }
        if (out == null) {
            return s;
        }
        return out.append(s, copied, n).toString();
    }

    // ---- percent and backslash escapes ----------------------------------------------------------------------------

    /** {@code %XX} to the byte XX; anything else copied. Null when nothing changes. */
    static byte[] unpercent(byte[] d) {
        ByteArrayOutputStream out = null;
        int copied = 0;
        for (int i = 0; i + 2 < d.length; i++) {
            if (d[i] == '%' && hex(d[i + 1] & 0xFF) && hex(d[i + 2] & 0xFF)) {
                if (out == null) {
                    out = new ByteArrayOutputStream(d.length);
                }
                out.write(d, copied, i - copied);
                out.write(Character.digit(d[i + 1], 16) * 16 + Character.digit(d[i + 2], 16));
                copied = i + 3;
                i += 2;
            }
        }
        if (out == null) {
            return null;
        }
        out.write(d, copied, d.length - copied);
        return out.toByteArray();
    }

    /**
     * Backslash escapes: {@code \}{@code u} and four hex digits, {@code \}{@code x} and two, or (CSS) one to six hex
     * digits and one optional space, tab, CR or LF. A value that is zero, a surrogate or above U+10FFFF is left as
     * written. Decoded characters are written as UTF-8. Null when nothing changes.
     */
    static byte[] unbackslash(byte[] d) {
        ByteArrayOutputStream out = null;
        int copied = 0;
        int n = d.length;
        for (int i = 0; i + 1 < n; i++) {
            if (d[i] != '\\') {
                continue;
            }
            int c = d[i + 1] & 0xFF;
            int end;
            long v;
            if (c == 'u' && i + 6 <= n && allHex(d, i + 2, 4)) {
                end = i + 6;
                v = parseHex(d, i + 2, end);
            } else if (c == 'x' && i + 4 <= n && allHex(d, i + 2, 2)) {
                end = i + 4;
                v = parseHex(d, i + 2, end);
            } else if (hex(c)) {
                int j = i + 1;
                while (j < n && j < i + 7 && hex(d[j] & 0xFF)) {
                    j++;
                }
                v = parseHex(d, i + 1, j);
                end = j < n && (d[j] == ' ' || d[j] == '\t' || d[j] == '\r' || d[j] == '\n') ? j + 1 : j;
            } else {
                continue;
            }
            if (v > 0 && v < 0x110000 && !(v >= 0xD800 && v <= 0xDFFF)) {
                if (out == null) {
                    out = new ByteArrayOutputStream(n);
                }
                out.write(d, copied, i - copied);
                out.writeBytes(new String(Character.toChars((int) v)).getBytes(StandardCharsets.UTF_8));
                copied = end;
            }
            i = end - 1;
        }
        if (out == null) {
            return null;
        }
        out.write(d, copied, n - copied);
        return out.toByteArray();
    }

    private static boolean allHex(byte[] d, int from, int len) {
        for (int k = from; k < from + len; k++) {
            if (!hex(d[k] & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    private static long parseHex(byte[] d, int from, int to) {
        long v = 0;
        for (int k = from; k < to; k++) {
            v = v * 16 + Character.digit(d[k], 16);
        }
        return v;
    }

    // ---- base64 runs ----------------------------------------------------------------------------------------------

    /** Shortest run of base64 characters that is decoded. */
    static final int BASE64_MIN_RUN = 24;

    /** A decoded run: where it starts and ends in its layer, and its bytes. */
    record Decoded(int start, int end, byte[] data) {
    }

    private static int b64(int c) {
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 26;
        }
        if (c >= '0' && c <= '9') {
            return c - '0' + 52;
        }
        if (c == '+' || c == '-') {
            return 62;
        }
        if (c == '/' || c == '_') {
            return 63;
        }
        return -1;
    }

    /**
     * The first maximal run of {@value #BASE64_MIN_RUN} or more characters of the standard or URL-safe base64
     * alphabet at or after {@code from}, decoded, or null: up to two {@code =} after it are ignored, a last group of a
     * single character is dropped, missing padding is assumed and the unused bits of the last group are ignored.
     * Runs are decoded one at a time, so a layer never holds all of them at once.
     */
    static Decoded nextBase64Run(byte[] d, int from) {
        int n = d.length;
        int i = from;
        while (i < n) {
            if (b64(d[i] & 0xFF) < 0) {
                i++;
                continue;
            }
            int j = i;
            while (j < n && b64(d[j] & 0xFF) >= 0) {
                j++;
            }
            if (j - i >= BASE64_MIN_RUN) {
                return new Decoded(i, j, decodeBase64(d, i, j));
            }
            i = j;
        }
        return null;
    }

    /** Every run {@link #nextBase64Run} finds. */
    static List<Decoded> base64Runs(byte[] d) {
        List<Decoded> out = new ArrayList<>();
        for (Decoded r = nextBase64Run(d, 0); r != null; r = nextBase64Run(d, r.end())) {
            out.add(r);
        }
        return out;
    }

    static byte[] decodeBase64(byte[] d, int from, int to) {
        int len = to - from;
        if (len % 4 == 1) {
            len--;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(len * 3 / 4 + 2);
        int acc = 0;
        int bits = 0;
        for (int k = from; k < from + len; k++) {
            acc = (acc << 6) | b64(d[k] & 0xFF);
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xFF);
                acc &= (1 << bits) - 1;
            }
        }
        return out.toByteArray();
    }

    // ---- UTF-16 ---------------------------------------------------------------------------------------------------

    /**
     * Text that reads as UTF-16 (a byte-order mark, or at least eight bytes, an even count, and a third or more of
     * them zero; the byte order is the side with more zeros) decoded and written as UTF-8. The byte-order mark stays
     * as U+FEFF; a high surrogate followed by a low one is one character; any other surrogate is kept and written as
     * its three-byte form (ED ..), which is not valid UTF-8, so the result is then also read as Latin-1, as the
     * gate's Python does with its {@code surrogatepass} output. Null when the data is not UTF-16 by this test or
     * has an odd length.
     */
    static byte[] utf16(byte[] d) {
        int n = d.length;
        Boolean little = null;
        if (n >= 2 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) {
            little = true;
        } else if (n >= 2 && (d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF) {
            little = false;
        } else if (n >= 8 && n % 2 == 0) {
            int even = 0;
            int odd = 0;
            for (int k = 0; k < n; k++) {
                if (d[k] == 0) {
                    if ((k & 1) == 0) {
                        even++;
                    } else {
                        odd++;
                    }
                }
            }
            if ((long) (even + odd) * 3 >= n) {
                little = odd >= even;
            }
        }
        if (little == null || n % 2 != 0) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(n + n / 2);
        for (int k = 0; k < n; k += 2) {
            int u = little ? (d[k] & 0xFF) | (d[k + 1] & 0xFF) << 8 : (d[k] & 0xFF) << 8 | (d[k + 1] & 0xFF);
            if (u >= 0xD800 && u <= 0xDBFF && k + 3 < n) {
                int w = little ? (d[k + 2] & 0xFF) | (d[k + 3] & 0xFF) << 8 : (d[k + 2] & 0xFF) << 8 | (d[k + 3] & 0xFF);
                if (w >= 0xDC00 && w <= 0xDFFF) {
                    writeUtf8(out, Character.toCodePoint((char) u, (char) w));
                    k += 2;
                    continue;
                }
            }
            writeUtf8(out, u);
        }
        return out.toByteArray();
    }

    /** UTF-8 of a code point, surrogate code points included (three bytes, as {@code surrogatepass} writes them). */
    static void writeUtf8(ByteArrayOutputStream out, int cp) {
        if (cp < 0x80) {
            out.write(cp);
        } else if (cp < 0x800) {
            out.write(0xC0 | cp >> 6);
            out.write(0x80 | cp & 0x3F);
        } else if (cp < 0x10000) {
            out.write(0xE0 | cp >> 12);
            out.write(0x80 | (cp >> 6) & 0x3F);
            out.write(0x80 | cp & 0x3F);
        } else {
            out.write(0xF0 | cp >> 18);
            out.write(0x80 | (cp >> 12) & 0x3F);
            out.write(0x80 | (cp >> 6) & 0x3F);
            out.write(0x80 | cp & 0x3F);
        }
    }

    // ---- compressed streams ---------------------------------------------------------------------------------------

    /** Largest inflated stream read (the gate reads 64 MiB too); a longer one is cut there. */
    static final int MAX_INFLATED = 64 * 1024 * 1024;
    /** Header positions tried per layer. The gate tries 32. */
    static final int MAX_ZLIB_TRIES = 256;

    /**
     * An inflated stream: at most the limit it was read with, whether more output was left, and whether the stream was
     * valid. An invalid stream still reports what it produced before the error, so that the work can be counted.
     */
    record Inflated(byte[] data, boolean more, boolean ok) {
    }

    /** A zlib header ({@code 78 01}, {@code 78 5E}, {@code 78 9C}, {@code 78 DA}) at {@code i}. */
    static boolean zlibHeader(byte[] d, int i) {
        if (i + 1 >= d.length || d[i] != 0x78) {
            return false;
        }
        int b = d[i + 1] & 0xFF;
        return b == 0x01 || b == 0x5E || b == 0x9C || b == 0xDA;
    }

    /** Output collected in blocks, so that holding it never takes more than about twice its size. */
    private static final class Blocks {
        private static final int BLOCK = 1 << 20;
        private final List<byte[]> full = new ArrayList<>();
        private byte[] cur = new byte[16384];
        private int used;
        private long size;

        void write(byte[] b, int off, int len) {
            while (len > 0) {
                if (used == cur.length) {
                    if (cur.length < BLOCK) {
                        cur = java.util.Arrays.copyOf(cur, Math.min(BLOCK, cur.length * 2));
                    } else {
                        full.add(cur);
                        cur = new byte[BLOCK];
                        used = 0;
                    }
                }
                int k = Math.min(len, cur.length - used);
                System.arraycopy(b, off, cur, used, k);
                used += k;
                off += k;
                len -= k;
                size += k;
            }
        }

        long size() {
            return size;
        }

        byte[] bytes() {
            byte[] out = new byte[(int) size];
            int p = 0;
            for (byte[] f : full) {
                System.arraycopy(f, 0, out, p, f.length);
                p += f.length;
            }
            System.arraycopy(cur, 0, out, p, used);
            return out;
        }
    }

    /**
     * The zlib stream at {@code from}, inflated to at most {@code limit} bytes; never holds more than that. A
     * truncated stream keeps what it gave.
     */
    static Inflated inflate(byte[] d, int from, int limit) {
        Inflater inf = new Inflater();
        Blocks out = new Blocks();
        try {
            inf.setInput(d, from, d.length - from);
            byte[] buf = new byte[16384];
            while (!inf.finished()) {
                if (out.size() >= limit) {
                    int extra = inf.finished() ? 0 : inf.inflate(buf, 0, 1);
                    return new Inflated(out.bytes(), extra > 0, true);
                }
                int k = inf.inflate(buf, 0, (int) Math.min(buf.length, limit - out.size()));
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) {
                    break;
                }
                out.write(buf, 0, k);
            }
            return new Inflated(out.bytes(), false, true);
        } catch (DataFormatException e) {
            return new Inflated(out.bytes(), false, false);
        } finally {
            inf.end();
        }
    }

    /**
     * A gzip stream at the start of the data, inflated to at most {@code limit} bytes; null when the data does not
     * start like one.
     */
    static Inflated gunzip(byte[] d, int limit) {
        if (d.length < 2 || (d[0] & 0xFF) != 0x1F || (d[1] & 0xFF) != 0x8B) {
            return null;
        }
        Blocks out = new Blocks();
        boolean more = false;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(d))) {
            byte[] buf = new byte[16384];
            while (true) {
                if (out.size() >= limit) {
                    more = in.read() >= 0;
                    break;
                }
                int k = in.read(buf, 0, (int) Math.min(buf.length, limit - out.size()));
                if (k < 0) {
                    break;
                }
                out.write(buf, 0, k);
            }
        } catch (IOException e) {
            return new Inflated(out.bytes(), false, out.size() > 0);
        }
        return new Inflated(out.bytes(), more, true);
    }
}

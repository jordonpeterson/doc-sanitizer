package docsan.detect;

import docsan.core.Blob;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Text or not, and which kind (PLAN.md 2.4, last two rows; CONTRACT 1.2 "HTML vs txt"). This is detection only:
 * the encoding a handler decodes with is {@code EncodingDetector}'s business (M1-3). Here a byte-order mark, or
 * UTF-16 recognized by where its zero bytes sit (3f step 3), selects UTF-16; everything else is read as an
 * ASCII-compatible encoding, which is all the markup tests below need.
 */
final class TextProbe {
    /** Bytes looked at for the HTML, MIME and XML prefixes. */
    static final int HEAD = 4096;
    /** Bytes looked at to recognize UTF-16 without a byte-order mark. */
    static final int UTF16_SAMPLE = 64 * 1024;

    enum Family { UTF8_BOM, UTF16LE_BOM, UTF16BE_BOM, UTF16LE, UTF16BE, ASCII }

    private TextProbe() {
    }

    static Family family(Blob b) throws IOException {
        byte[] h = b.read(0, UTF16_SAMPLE);
        if (h.length >= 3 && (h[0] & 0xFF) == 0xEF && (h[1] & 0xFF) == 0xBB && (h[2] & 0xFF) == 0xBF) {
            return Family.UTF8_BOM;
        }
        if (h.length >= 2 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xFE) {
            return Family.UTF16LE_BOM;
        }
        if (h.length >= 2 && (h[0] & 0xFF) == 0xFE && (h[1] & 0xFF) == 0xFF) {
            return Family.UTF16BE_BOM;
        }
        if (b.length() % 2 == 0 && h.length >= 2) {
            int pairs = h.length / 2;
            int even = 0;
            int odd = 0;
            for (int i = 0; i + 1 < h.length; i += 2) {
                if (h[i] == 0) {
                    even++;
                }
                if (h[i + 1] == 0) {
                    odd++;
                }
            }
            // Zero bytes on one side only, and on a good share of it: the high bytes of Latin text in UTF-16.
            if (odd * 4 >= pairs && even * 8 <= odd) {
                return Family.UTF16LE;
            }
            if (even * 4 >= pairs && odd * 8 <= even) {
                return Family.UTF16BE;
            }
        }
        return Family.ASCII;
    }

    /**
     * True when the content reads as text: any byte-order mark; otherwise no more than one unit in twenty is a
     * control character other than tab, line feed, vertical tab, form feed and carriage return (the gate's own
     * measure, {@code gate/layers.py looks_binary}, applied to the whole content).
     */
    static boolean isText(Blob b, Family f) throws IOException {
        switch (f) {
            case UTF8_BOM, UTF16LE_BOM, UTF16BE_BOM -> {
                return true;
            }
            default -> {
                // measured below
            }
        }
        boolean wide = f == Family.UTF16LE || f == Family.UTF16BE;
        long units = 0;
        long controls = 0;
        try (InputStream in = b.open()) {
            byte[] buf = new byte[65536];
            int carry = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    int v = buf[i] & 0xFF;
                    if (!wide) {
                        units++;
                        if (control(v)) {
                            controls++;
                        }
                    } else if (carry < 0) {
                        carry = v;
                    } else {
                        int u = f == Family.UTF16LE ? (v << 8 | carry) : (carry << 8 | v);
                        carry = -1;
                        units++;
                        if (control(u)) {
                            controls++;
                        }
                    }
                }
            }
        }
        return controls * 20 <= units;
    }

    private static boolean control(int c) {
        return c < 9 || (c > 13 && c < 32);
    }

    /** The first characters of the content, byte-order mark removed; non-ASCII bytes of the ASCII family as U+FFFD. */
    static String head(Blob b, Family f) throws IOException {
        byte[] h = b.read(0, HEAD);
        Charset cs;
        int skip = 0;
        switch (f) {
            case UTF8_BOM -> {
                cs = StandardCharsets.UTF_8;
                skip = 3;
            }
            case UTF16LE_BOM -> {
                cs = StandardCharsets.UTF_16LE;
                skip = 2;
            }
            case UTF16BE_BOM -> {
                cs = StandardCharsets.UTF_16BE;
                skip = 2;
            }
            case UTF16LE -> cs = StandardCharsets.UTF_16LE;
            case UTF16BE -> cs = StandardCharsets.UTF_16BE;
            default -> cs = StandardCharsets.US_ASCII;
        }
        return new String(h, skip, Math.max(0, h.length - skip), cs);
    }

    /**
     * CONTRACT 1.2: the text, after whitespace, starts with {@code <!doctype} or {@code <html}, case ignored, or with
     * an Office HTML preamble: XML declarations and comments ahead of either.
     */
    static boolean looksLikeHtml(String head) {
        int i = skipSpace(head, 0);
        while (true) {
            if (head.startsWith("<?xml", i)) {
                int e = head.indexOf("?>", i);
                if (e < 0) {
                    return false;
                }
                i = skipSpace(head, e + 2);
            } else if (head.startsWith("<!--", i)) {
                int e = head.indexOf("-->", i + 4);
                if (e < 0) {
                    return false;
                }
                i = skipSpace(head, e + 3);
            } else {
                break;
            }
        }
        String rest = head.substring(i).toLowerCase(Locale.ROOT);
        if (rest.startsWith("<!doctype")) {
            return true;
        }
        if (rest.startsWith("<html")) {
            if (rest.length() == 5) {
                return true;
            }
            char c = rest.charAt(5);
            return c == '>' || c == '/' || Character.isWhitespace(c);
        }
        return false;
    }

    /**
     * A MIME message whose body is multipart (MHTML, a saved web archive, a mail with parts): the text opens with a
     * header block, and a header in it says {@code Content-Type: multipart/...}.
     */
    static boolean looksLikeMultipart(String head) {
        String[] lines = head.split("\r\n|\n|\r", -1);
        if (lines.length == 0 || !lines[0].matches("[A-Za-z0-9-]+:.*")) {
            return false;
        }
        for (String line : lines) {
            if (line.isEmpty()) {
                return false;
            }
            String l = line.toLowerCase(Locale.ROOT);
            if (l.startsWith("content-type:") && l.substring(13).trim().startsWith("multipart/")) {
                return true;
            }
            if (!(line.matches("[A-Za-z0-9-]+:.*") || line.startsWith(" ") || line.startsWith("\t"))) {
                return false;
            }
        }
        return false;
    }

    /** Starts, after whitespace, with markup: the candidate for the member-only XML test. */
    static boolean startsWithMarkup(String head) {
        int i = skipSpace(head, 0);
        return i < head.length() && head.charAt(i) == '<';
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == '﻿')) {
            i++;
        }
        return i;
    }
}

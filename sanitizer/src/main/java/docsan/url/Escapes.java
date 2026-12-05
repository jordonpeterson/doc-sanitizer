package docsan.url;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Percent escapes kept in place while the text around and inside them is scrambled (PLAN.md 3i; review M3-2-a): a
 * value is decoded ({@link #decode}), the decoded text is scrambled (the engine keeps the number of code points),
 * and the result is escaped again at the same positions ({@link #encode}), so {@code %20} stays {@code %20} and an
 * escaped letter becomes an escaped letter. A run of escapes that is not UTF-8, and a {@code %} not followed by two
 * hex digits, are literal text.
 */
public final class Escapes {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private Escapes() {
    }

    /** Decoded text, and for each of its code points whether it was escaped. */
    public record Decoded(String text, boolean[] escaped) {
        public boolean any() {
            for (boolean b : escaped) {
                if (b) {
                    return true;
                }
            }
            return false;
        }
    }

    public static Decoded decode(String s) {
        List<Integer> cps = new ArrayList<>();
        List<Boolean> esc = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '%') {
                ByteArrayOutputStream run = new ByteArrayOutputStream();
                int j = i;
                while (j + 2 < s.length() && s.charAt(j) == '%' && hex(s.charAt(j + 1)) >= 0
                        && hex(s.charAt(j + 2)) >= 0) {
                    run.write(hex(s.charAt(j + 1)) << 4 | hex(s.charAt(j + 2)));
                    j += 3;
                }
                if (j > i) {
                    String text = utf8(run.toByteArray());
                    if (text != null) {
                        text.codePoints().forEach(cp -> {
                            cps.add(cp);
                            esc.add(true);
                        });
                        i = j;
                        continue;
                    }
                }
            }
            int cp = s.codePointAt(i);
            cps.add(cp);
            esc.add(false);
            i += Character.charCount(cp);
        }
        StringBuilder t = new StringBuilder();
        boolean[] e = new boolean[esc.size()];
        for (int k = 0; k < cps.size(); k++) {
            t.appendCodePoint(cps.get(k));
            e[k] = esc.get(k);
        }
        return new Decoded(t.toString(), e);
    }

    /**
     * {@code out} with the code points at the positions {@code escaped} marks percent-escaped as UTF-8 (only when
     * {@code out} has as many code points), and every code point {@code mustEscape} accepts escaped too.
     */
    public static String encode(String out, boolean[] escaped, IntPredicate mustEscape) {
        boolean aligned = out.codePointCount(0, out.length()) == escaped.length;
        StringBuilder b = new StringBuilder(out.length() + 8);
        int k = 0;
        for (int i = 0; i < out.length(); k++) {
            int cp = out.codePointAt(i);
            i += Character.charCount(cp);
            if ((aligned && escaped[k]) || mustEscape.test(cp)) {
                escape(cp, b);
            } else {
                b.appendCodePoint(cp);
            }
        }
        return b.toString();
    }

    static void escape(int cp, StringBuilder out) {
        for (byte x : new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8)) {
            out.append('%').append(HEX[(x >> 4) & 0xF]).append(HEX[x & 0xF]);
        }
    }

    private static String utf8(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static int hex(char c) {
        return c < 0x80 ? Character.digit(c, 16) : -1;
    }
}

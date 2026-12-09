package docsan.html;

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

/**
 * HTML character references (PLAN.md 3d "Character references", D11). A reference is recognized exactly as Python's
 * {@code html.unescape} does, because the gate compares text nodes decoded that way (S-04) and reads the references
 * of every layer the same way (L-01, {@code |unentity}): numeric {@code &#digits;?} and {@code &#xhex;?} with the
 * Windows-1252 remapping of 0x80-0x9F, U+FFFD for zero, surrogates and values above U+10FFFF, and the empty string
 * for controls and noncharacters; otherwise a run of up to {@value #NAME_WINDOW} characters that are not tab, line
 * feed, form feed, space, {@code < & # ;} and an optional semicolon, looked up whole in the WHATWG table, then by the
 * longest legacy name (one valid without a semicolon) that is a prefix of the run. A name that is in no table is not a
 * reference: it is text.
 *
 * <p>In an attribute value the WHATWG attribute rule applies on top: a reference that ended without a semicolon, and
 * whose next character is {@code =} or an ASCII letter or digit, is text (HTML Living Standard, 13.2.5.72).
 *
 * <p>The table is {@code docsan/html/entities.json}, the WHATWG file unchanged (NOTICE).
 */
public final class CharRefs {
    /** Longest name (characters) the reference syntax reads before giving up, as in Python's {@code html.unescape}. */
    public static final int NAME_WINDOW = 32;

    private static final Map<String, String> NAMED = loadNamed();
    /** Names valid without a semicolon, longest first. */
    private static final List<String> LEGACY = legacyNames();
    private static final int LONGEST_LEGACY = LEGACY.isEmpty() ? 0 : LEGACY.get(0).length();
    private static final int[] C1 = {0x20AC, 0x81, 0x201A, 0x192, 0x201E, 0x2026, 0x2020, 0x2021, 0x2C6, 0x2030, 0x160,
        0x2039, 0x152, 0x8D, 0x17D, 0x8F, 0x90, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x2DC, 0x2122,
        0x161, 0x203A, 0x153, 0x9D, 0x17E, 0x178};

    private CharRefs() {
    }

    /** How a reference is written. */
    public enum Form {
        NAMED, DECIMAL, HEX_LOWER, HEX_UPPER;

        public boolean numeric() {
            return this != NAMED;
        }
    }

    /**
     * One reference: {@code length} characters from its ampersand, the characters it decodes to ({@code value}, empty
     * for a removed control) and how it was written.
     */
    public record Ref(int length, String value, Form form) {
    }

    /** One piece of a value: a literal character or a reference. {@code ref} is null for a literal. */
    public record Piece(int start, int end, Ref ref) {
    }

    private static Map<String, String> loadNamed() {
        Pattern entry = Pattern.compile("\"&([A-Za-z0-9]+;?)\"\\s*:\\s*\\{\\s*\"codepoints\"\\s*:\\s*\\[([0-9,\\s]+)\\]");
        Map<String, String> m = new HashMap<>();
        try (InputStream in = CharRefs.class.getResourceAsStream("/docsan/html/entities.json")) {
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

    /** How many names the table holds, with and without their semicolons. */
    public static int tableSize() {
        return NAMED.size();
    }

    private static boolean nameEnd(char c) {
        return c == '\t' || c == '\n' || c == '\f' || c == ' ' || c == '<' || c == '&' || c == '#' || c == ';';
    }

    private static boolean hex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean alnum(char c) {
        return digit(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    /**
     * What a numeric reference decodes to: the Windows-1252 remapping of 0x80-0x9F, U+FFFD for zero, surrogates and
     * values above U+10FFFF, the empty string for controls and noncharacters (so the letters on either side join).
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

    /**
     * The reference that starts at the ampersand at {@code amp} in {@code s}, or null when the text there is not one.
     * {@code attribute} adds the attribute rule (class comment).
     */
    public static Ref at(CharSequence s, int amp, boolean attribute) {
        return at(s, amp, s.length(), attribute);
    }

    /** The same, reading no further than {@code limit} (exclusive). */
    public static Ref at(CharSequence s, int amp, int limit, boolean attribute) {
        int n = limit;
        int i = amp + 1;
        if (i >= n) {
            return null;
        }
        if (s.charAt(i) == '#') {
            boolean hx = i + 1 < n && (s.charAt(i + 1) == 'x' || s.charAt(i + 1) == 'X');
            int j = hx ? i + 2 : i + 1;
            int start = j;
            long v = 0;
            while (j < n && (hx ? hex(s.charAt(j)) : digit(s.charAt(j)))) {
                int d = Character.digit(s.charAt(j), 16);
                v = v > 0x10FFFF ? v : v * (hx ? 16 : 10) + d;
                j++;
            }
            if (j == start) {
                return null;
            }
            if (j < n && s.charAt(j) == ';') {
                j++;
            }
            Form f = !hx ? Form.DECIMAL : s.charAt(i + 1) == 'x' ? Form.HEX_LOWER : Form.HEX_UPPER;
            return new Ref(j - amp, numeric(v), f);
        }
        int j = i;
        boolean ascii = true;
        while (j < n && !nameEnd(s.charAt(j))) {
            ascii &= s.charAt(j) < 0x80;
            j++;
        }
        int run = j - i;
        if (run == 0) {
            return null;
        }
        if (ascii && run <= NAME_WINDOW) {
            String name = s.subSequence(i, j).toString();
            if (j < n && s.charAt(j) == ';') {
                String v = NAMED.get(name + ";");
                if (v != null) {
                    return new Ref(run + 2, v, Form.NAMED);
                }
            }
            String v = NAMED.get(name);
            if (v != null) {
                return attributeText(s, amp, run + 1, n, attribute) ? null : new Ref(run + 1, v, Form.NAMED);
            }
        }
        // The longest legacy name that is a proper prefix of the run (an exact one was looked up above).
        int max = Math.min(run, LONGEST_LEGACY);
        for (String l : LEGACY) {
            if (l.length() > max) {
                continue;
            }
            boolean match = true;
            for (int k = 0; k < l.length() && match; k++) {
                match = s.charAt(i + k) == l.charAt(k);
            }
            if (match) {
                int len = l.length() + 1;
                return attributeText(s, amp, len, n, attribute) ? null : new Ref(len, NAMED.get(l), Form.NAMED);
            }
        }
        return null;
    }

    /** The attribute rule: a name that ended without a semicolon before {@code =} or an alphanumeric is text. */
    private static boolean attributeText(CharSequence s, int amp, int length, int limit, boolean attribute) {
        if (!attribute) {
            return false;
        }
        int after = amp + length;
        return after < limit && (s.charAt(after) == '=' || (s.charAt(after) < 0x80 && alnum(s.charAt(after))));
    }

    /** {@code s[from, to)} cut into literal characters and references, in order. */
    public static List<Piece> pieces(CharSequence s, int from, int to, boolean attribute) {
        List<Piece> out = new ArrayList<>();
        int i = from;
        while (i < to) {
            char c = s.charAt(i);
            if (c == '&') {
                Ref r = at(s, i, to, attribute);
                if (r != null) {
                    out.add(new Piece(i, i + r.length(), r));
                    i += r.length();
                    continue;
                }
            }
            int len = Character.isHighSurrogate(c) && i + 1 < to && Character.isLowSurrogate(s.charAt(i + 1)) ? 2 : 1;
            out.add(new Piece(i, i + len, null));
            i += len;
        }
        return out;
    }

    /** {@code s[from, to)} with every reference replaced by what it decodes to. */
    public static String decode(CharSequence s, int from, int to, boolean attribute) {
        StringBuilder b = new StringBuilder(to - from);
        for (Piece p : pieces(s, from, to, attribute)) {
            if (p.ref() == null) {
                b.append(s, p.start(), p.end());
            } else {
                b.append(p.ref().value());
            }
        }
        return b.toString();
    }

    /** The numeric reference of {@code cp} in the radix and case of {@code like}; a named one is written in decimal. */
    public static String numericRef(int cp, Form like) {
        return switch (like) {
            case HEX_LOWER -> "&#x" + Integer.toHexString(cp) + ";";
            case HEX_UPPER -> "&#X" + Integer.toHexString(cp).toUpperCase(java.util.Locale.ROOT) + ";";
            default -> "&#" + cp + ";";
        };
    }
}

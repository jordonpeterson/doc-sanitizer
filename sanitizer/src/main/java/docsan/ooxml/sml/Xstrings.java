package docsan.ooxml.sml;

import docsan.core.SanitizeException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The escapes of {@code s:ST_Xstring} (ECMA-376 Part 1, 22.9.2.19): a string stores a UTF-16 code unit XML cannot
 * hold, or one the writer chose to escape, as {@code _xHHHH_} (Excel writes {@code _x000D_} for every carriage return
 * in a cell, and {@code _x005F_} for an underscore that would otherwise start an escape). Taken out of
 * {@link SmlVisitor} in M4-5 (no change of behaviour), so the chart parts' visitor, whose cached strings are
 * {@code s:ST_Xstring} copies of cells, reads them the same way.
 */
public final class Xstrings {
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9A-Fa-f]{4})_");

    /** A rewrite of a decoded value that keeps its length. */
    @FunctionalInterface
    public interface Rewrite {
        String apply(String decoded) throws SanitizeException;
    }

    private Xstrings() {
    }

    /**
     * {@code value} with its escapes decoded, rewritten by {@code plain} (which must keep the length), and every
     * escaped position written back as an escape in the input's hexadecimal case. A value without escapes goes to
     * {@code plain} as it is.
     */
    public static String rewrite(String value, Rewrite plain) throws SanitizeException {
        if (value.indexOf("_x") < 0) {
            return plain.apply(value);
        }
        Matcher m = ESCAPE.matcher(value);
        StringBuilder decoded = new StringBuilder(value.length());
        // per decoded UTF-16 unit: 0 written as is, 1 escaped in upper-case hex, 2 in lower-case hex
        StringBuilder form = new StringBuilder(value.length());
        int last = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            decoded.append(value, last, m.start());
            form.append("\0".repeat(m.start() - last));
            decoded.append((char) Integer.parseInt(m.group(1), 16));
            form.append(m.group(1).chars().anyMatch(c -> c >= 'a' && c <= 'f') ? '\2' : '\1');
            last = m.end();
        }
        if (!any) {
            return plain.apply(value);
        }
        decoded.append(value, last, value.length());
        form.append("\0".repeat(value.length() - last));
        String out = plain.apply(decoded.toString());
        if (out.length() != decoded.length()) {
            throw new IllegalStateException("a scrambled string changed length");
        }
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < out.length(); i++) {
            char f = form.charAt(i);
            if (f == '\0') {
                b.append(out.charAt(i));
            } else {
                String hex = String.format(java.util.Locale.ROOT, f == '\2' ? "%04x" : "%04X", (int) out.charAt(i));
                b.append("_x").append(hex).append('_');
            }
        }
        return b.toString();
    }
}

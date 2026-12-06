package docsan.leak;

/**
 * Pass 3's raw reading of a markup line (review M4-1-a and M4-1-a2): the line as written, except that each
 * well-formed character reference ending in {@code ;} inside element text or an attribute value is replaced by what
 * it encodes. That is where the gate decodes references ({@code gate/layers.py extract_strings} unescapes the text
 * between markup and every attribute value), so the spelling of a reference copied with a kept value
 * ({@code &#xFF2D;} spells {@code xff}, {@code &#80;AGE} spells {@code age}) is no survivor, while the character it
 * encodes still is checked in place.
 *
 * <p>Everything else stays raw, as the gate reads it: a line without markup (plain text), comments, CDATA sections,
 * processing instructions and declarations, a reference without its {@code ;}, a name no table knows, and anything
 * before the first tag of a line, whose context (inside a comment begun on an earlier line, say) is unknown. So this
 * reading can only miss the spelling of a reference where the gate reads its value, never a word the gate reads raw.
 * Pass 1 is not affected: it collects every raw spelling.
 */
final class MarkupReading {
    private MarkupReading() {
    }

    private enum State { UNKNOWN, TEXT, TAG, VALUE, COMMENT, CDATA, PI, DECL }

    /** {@code line} with references in element text and attribute values decoded; {@code line} itself if none is. */
    static CharSequence of(CharSequence line) {
        String s = line.toString();
        if (s.indexOf('<') < 0 || s.indexOf('&') < 0) {
            return line;
        }
        StringBuilder out = null;
        State st = State.UNKNOWN;
        char quote = 0;
        int n = s.length();
        int copied = 0;
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            switch (st) {
                case UNKNOWN, TEXT -> {
                    if (c == '<') {
                        if (s.startsWith("<!--", i)) {
                            st = State.COMMENT;
                            i += 4;
                        } else if (s.startsWith("<![CDATA[", i)) {
                            st = State.CDATA;
                            i += 9;
                        } else if (s.startsWith("<?", i)) {
                            st = State.PI;
                            i += 2;
                        } else if (s.startsWith("<!", i)) {
                            st = State.DECL;
                            i += 2;
                        } else if (i + 1 < n && (s.charAt(i + 1) == '/' || nameStart(s.charAt(i + 1)))) {
                            st = State.TAG;
                            i++;
                        } else {
                            i++;
                        }
                        continue;
                    }
                    if (c == '&' && st == State.TEXT) {
                        int end = reference(s, i);
                        if (end > 0) {
                            out = decode(s, i, end, out, copied);
                            copied = end;
                            i = end;
                            continue;
                        }
                    }
                    i++;
                }
                case TAG -> {
                    if (c == '"' || c == '\'') {
                        quote = c;
                        st = State.VALUE;
                    } else if (c == '>') {
                        st = State.TEXT;
                    }
                    i++;
                }
                case VALUE -> {
                    if (c == quote) {
                        st = State.TAG;
                        i++;
                    } else if (c == '&' && reference(s, i) > 0) {
                        int end = reference(s, i);
                        out = decode(s, i, end, out, copied);
                        copied = end;
                        i = end;
                    } else {
                        i++;
                    }
                }
                case COMMENT, CDATA, PI, DECL -> {
                    String end = switch (st) {
                        case COMMENT -> "-->";
                        case CDATA -> "]]>";
                        case PI -> "?>";
                        default -> ">";
                    };
                    int k = s.indexOf(end, i);
                    i = k < 0 ? -1 : k + end.length();
                    st = State.TEXT;
                }
            }
            if (i < 0) {
                break;
            }
        }
        if (out == null) {
            return line;
        }
        out.append(s, copied, n);
        return out;
    }

    /**
     * The end (after {@code ;}) of a well-formed reference at {@code i}: {@code &#digits;}, {@code &#xhex;} or
     * {@code &name;} with a name the reference tables decode; 0 when there is none.
     */
    private static int reference(String s, int i) {
        int n = s.length();
        int j = i + 1;
        if (j < n && s.charAt(j) == '#') {
            j++;
            boolean hex = j < n && (s.charAt(j) == 'x' || s.charAt(j) == 'X');
            if (hex) {
                j++;
            }
            int digits = j;
            while (j < n && (hex ? Character.digit(s.charAt(j), 16) >= 0 : s.charAt(j) >= '0' && s.charAt(j) <= '9')) {
                j++;
            }
            return j > digits && j < n && s.charAt(j) == ';' ? j + 1 : 0;
        }
        int name = j;
        while (j < n && (Character.isLetterOrDigit(s.charAt(j)) && s.charAt(j) < 0x80)) {
            j++;
        }
        if (j == name || j >= n || s.charAt(j) != ';') {
            return 0;
        }
        String ref = s.substring(i, j + 1);
        return Decoders.unescape(ref).toString().equals(ref) ? 0 : j + 1;
    }

    private static StringBuilder decode(String s, int from, int to, StringBuilder out, int copied) {
        StringBuilder b = out != null ? out : new StringBuilder(s.length());
        b.append(s, copied, from).append(Decoders.unescape(s.substring(from, to)));
        return b;
    }

    private static boolean nameStart(char c) {
        return Character.isLetter(c) || c == '_' || c == ':';
    }
}

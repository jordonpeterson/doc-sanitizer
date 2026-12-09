package docsan.css;

import java.util.Arrays;
import java.util.function.IntPredicate;

/**
 * A lossless tokenizer for CSS (CSS Syntax Module Level 3, section 4; PLAN.md 3d "Style"; work item M6-3). It reports
 * every token with its span and never changes a character: concatenating the spans of all tokens gives the text back.
 * The decoded value of a token (an identifier with its escapes resolved, the content of a string, the target of a
 * {@code url()}) is asked for separately ({@link #decode}, {@link #stringValue}, {@link #urlValue}).
 *
 * <p>Differences from the specification, all on the side of reading more as text: the preprocessing step is not
 * applied (CR, FF and CR LF stay as they are; the tokenizer treats each as a newline), a NULL is an ordinary character,
 * and comments, strings and URLs that do not close run to the end of the text, as the specification says they do.
 * Everything else follows the algorithm: a number may be followed by a unit or {@code %}, an identifier by {@code (},
 * {@code url(} with an unquoted argument is one token, {@code <!--} and {@code -->} are tokens of their own, and
 * {@code U+0-7F} style ranges are one token.
 */
public final class CssTokenizer {
    private CssTokenizer() {
    }

    /** The kinds of token. */
    public enum Type {
        WS, COMMENT, IDENT, FUNCTION, AT_KEYWORD, HASH, STRING, BAD_STRING, URL, BAD_URL, DELIM, NUMBER, PERCENTAGE,
        DIMENSION, UNICODE_RANGE, CDO, CDC, COLON, SEMICOLON, COMMA, LBRACKET, RBRACKET, LPAREN, RPAREN, LBRACE, RBRACE,
        EOF
    }

    private static final Type[] TYPES = Type.values();

    /** The tokens of one text. Compact: three ints per token. */
    public static final class Tokens {
        private final CharSequence s;
        private int n;
        private byte[] type = new byte[64];
        private int[] start = new int[64];
        private int[] end = new int[64];
        private int[] aux = new int[64];

        Tokens(CharSequence s) {
            this.s = s;
        }

        private void add(Type t, int from, int to, int a) {
            if (n == type.length) {
                int m = n * 2;
                type = Arrays.copyOf(type, m);
                start = Arrays.copyOf(start, m);
                end = Arrays.copyOf(end, m);
                aux = Arrays.copyOf(aux, m);
            }
            type[n] = (byte) t.ordinal();
            start[n] = from;
            end[n] = to;
            aux[n] = a;
            n++;
        }

        public CharSequence text() {
            return s;
        }

        public int size() {
            return n;
        }

        public Type type(int i) {
            return i < n ? TYPES[type[i]] : Type.EOF;
        }

        public int start(int i) {
            return start[i];
        }

        public int end(int i) {
            return end[i];
        }

        /**
         * For NUMBER, PERCENTAGE and DIMENSION: where the number ends (the unit starts). For HASH: 1 when the name is an
         * identifier (an "id" hash), else 0. For URL and BAD_URL: 1 when a closing parenthesis ends it (not the end of
         * the text). Otherwise 0.
         */
        public int aux(int i) {
            return aux[i];
        }

        public String raw(int i) {
            return s.subSequence(start[i], end[i]).toString();
        }

        /** Whether token {@code i} is the delimiter {@code c}. */
        public boolean isDelim(int i, char c) {
            return type(i) == Type.DELIM && s.charAt(start[i]) == c;
        }
    }

    /** Tokenizes {@code s}. */
    public static Tokens tokenize(CharSequence s) {
        Tokens t = new Tokens(s);
        int n = s.length();
        int i = 0;
        while (i < n) {
            i = next(s, i, n, t);
        }
        return t;
    }

    // ---- character classes ---------------------------------------------------------------------------------------------

    static boolean isNewline(int c) {
        return c == '\n' || c == '\r' || c == '\f';
    }

    static boolean isWhite(int c) {
        return c == ' ' || c == '\t' || isNewline(c);
    }

    static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    static boolean isHex(int c) {
        return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    static boolean isIdentStart(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c >= 0x80;
    }

    static boolean isIdent(int c) {
        return isIdentStart(c) || isDigit(c) || c == '-';
    }

    private static int at(CharSequence s, int i, int n) {
        return i >= 0 && i < n ? s.charAt(i) : -1;
    }

    /** Two characters that start an escape: a backslash and something that is not a newline. */
    private static boolean validEscape(CharSequence s, int i, int n) {
        return at(s, i, n) == '\\' && i + 1 < n && !isNewline(s.charAt(i + 1));
    }

    /** Whether the three characters at {@code i} start an identifier. */
    private static boolean startsIdent(CharSequence s, int i, int n) {
        int a = at(s, i, n);
        if (a == '-') {
            int b = at(s, i + 1, n);
            return b == '-' || isIdentStart(b) || validEscape(s, i + 1, n);
        }
        return isIdentStart(a) || validEscape(s, i, n);
    }

    /** Whether the three characters at {@code i} start a number. */
    private static boolean startsNumber(CharSequence s, int i, int n) {
        int a = at(s, i, n);
        if (a == '+' || a == '-') {
            int b = at(s, i + 1, n);
            return isDigit(b) || (b == '.' && isDigit(at(s, i + 2, n)));
        }
        if (a == '.') {
            return isDigit(at(s, i + 1, n));
        }
        return isDigit(a);
    }

    // ---- one token -----------------------------------------------------------------------------------------------------

    private static int next(CharSequence s, int i, int n, Tokens t) {
        char c = s.charAt(i);
        if (isWhite(c)) {
            int j = i + 1;
            while (j < n && isWhite(s.charAt(j))) {
                j++;
            }
            t.add(Type.WS, i, j, 0);
            return j;
        }
        switch (c) {
            case '/':
                if (at(s, i + 1, n) == '*') {
                    int j = i + 2;
                    while (j < n && !(s.charAt(j) == '*' && at(s, j + 1, n) == '/')) {
                        j++;
                    }
                    j = j < n ? j + 2 : n;
                    t.add(Type.COMMENT, i, j, 0);
                    return j;
                }
                t.add(Type.DELIM, i, i + 1, 0);
                return i + 1;
            case '"':
            case '\'':
                return string(s, i, n, t);
            case '#':
                if (isIdent(at(s, i + 1, n)) || validEscape(s, i + 1, n)) {
                    int j = name(s, i + 1, n);
                    t.add(Type.HASH, i, j, startsIdent(s, i + 1, n) ? 1 : 0);
                    return j;
                }
                t.add(Type.DELIM, i, i + 1, 0);
                return i + 1;
            case '(':
                return single(t, Type.LPAREN, i);
            case ')':
                return single(t, Type.RPAREN, i);
            case ',':
                return single(t, Type.COMMA, i);
            case ':':
                return single(t, Type.COLON, i);
            case ';':
                return single(t, Type.SEMICOLON, i);
            case '[':
                return single(t, Type.LBRACKET, i);
            case ']':
                return single(t, Type.RBRACKET, i);
            case '{':
                return single(t, Type.LBRACE, i);
            case '}':
                return single(t, Type.RBRACE, i);
            case '+':
            case '.':
                if (startsNumber(s, i, n)) {
                    return numeric(s, i, n, t);
                }
                return single(t, Type.DELIM, i);
            case '-':
                if (startsNumber(s, i, n)) {
                    return numeric(s, i, n, t);
                }
                if (at(s, i + 1, n) == '-' && at(s, i + 2, n) == '>') {
                    t.add(Type.CDC, i, i + 3, 0);
                    return i + 3;
                }
                if (startsIdent(s, i, n)) {
                    return identLike(s, i, n, t);
                }
                return single(t, Type.DELIM, i);
            case '<':
                if (at(s, i + 1, n) == '!' && at(s, i + 2, n) == '-' && at(s, i + 3, n) == '-') {
                    t.add(Type.CDO, i, i + 4, 0);
                    return i + 4;
                }
                return single(t, Type.DELIM, i);
            case '@':
                if (startsIdent(s, i + 1, n)) {
                    int j = name(s, i + 1, n);
                    t.add(Type.AT_KEYWORD, i, j, 0);
                    return j;
                }
                return single(t, Type.DELIM, i);
            case '\\':
                if (validEscape(s, i, n)) {
                    return identLike(s, i, n, t);
                }
                return single(t, Type.DELIM, i);
            default:
                break;
        }
        if (isDigit(c)) {
            return numeric(s, i, n, t);
        }
        if ((c == 'u' || c == 'U') && at(s, i + 1, n) == '+' && (isHex(at(s, i + 2, n)) || at(s, i + 2, n) == '?')) {
            return unicodeRange(s, i, n, t);
        }
        if (isIdentStart(c)) {
            return identLike(s, i, n, t);
        }
        return single(t, Type.DELIM, i);
    }

    private static int single(Tokens t, Type type, int i) {
        t.add(type, i, i + 1, 0);
        return i + 1;
    }

    /** Consumes the characters of a name (identifier code points and escapes) from {@code i}. */
    private static int name(CharSequence s, int i, int n) {
        int j = i;
        while (j < n) {
            int c = s.charAt(j);
            if (isIdent(c)) {
                j++;
            } else if (validEscape(s, j, n)) {
                j = escape(s, j, n);
            } else {
                break;
            }
        }
        return j;
    }

    /** Consumes an escape that starts at the backslash {@code i}; returns the index after it. */
    private static int escape(CharSequence s, int i, int n) {
        int j = i + 1;
        if (j >= n) {
            return j;
        }
        if (isHex(s.charAt(j))) {
            int k = 0;
            while (j < n && k < 6 && isHex(s.charAt(j))) {
                j++;
                k++;
            }
            if (j < n && isWhite(s.charAt(j))) {
                j += s.charAt(j) == '\r' && at(s, j + 1, n) == '\n' ? 2 : 1;
            }
            return j;
        }
        return j + (Character.isHighSurrogate(s.charAt(j)) && j + 1 < n ? 2 : 1);
    }

    private static int string(CharSequence s, int i, int n, Tokens t) {
        char quote = s.charAt(i);
        int j = i + 1;
        while (j < n) {
            char c = s.charAt(j);
            if (c == quote) {
                t.add(Type.STRING, i, j + 1, 0);
                return j + 1;
            }
            if (isNewline(c)) {
                t.add(Type.BAD_STRING, i, j, 0);
                return j;
            }
            if (c == '\\') {
                if (j + 1 >= n) {
                    j++;
                } else if (isNewline(s.charAt(j + 1))) {
                    j += s.charAt(j + 1) == '\r' && at(s, j + 2, n) == '\n' ? 3 : 2;
                } else {
                    j = escape(s, j, n);
                }
            } else {
                j++;
            }
        }
        t.add(Type.STRING, i, n, 0);                                // runs to the end of the text
        return n;
    }

    private static int numeric(CharSequence s, int i, int n, Tokens t) {
        int j = i;
        int c = at(s, j, n);
        if (c == '+' || c == '-') {
            j++;
        }
        while (isDigit(at(s, j, n))) {
            j++;
        }
        if (at(s, j, n) == '.' && isDigit(at(s, j + 1, n))) {
            j++;
            while (isDigit(at(s, j, n))) {
                j++;
            }
        }
        int e = at(s, j, n);
        if (e == 'e' || e == 'E') {
            int k = j + 1;
            int sign = at(s, k, n);
            if (sign == '+' || sign == '-') {
                k++;
            }
            if (isDigit(at(s, k, n))) {
                while (isDigit(at(s, k, n))) {
                    k++;
                }
                j = k;
            }
        }
        int numEnd = j;
        if (startsIdent(s, j, n)) {
            int k = name(s, j, n);
            t.add(Type.DIMENSION, i, k, numEnd);
            return k;
        }
        if (at(s, j, n) == '%') {
            t.add(Type.PERCENTAGE, i, j + 1, numEnd);
            return j + 1;
        }
        t.add(Type.NUMBER, i, j, numEnd);
        return j;
    }

    private static int unicodeRange(CharSequence s, int i, int n, Tokens t) {
        int j = i + 2;
        int k = 0;
        while (j < n && k < 6 && isHex(s.charAt(j))) {
            j++;
            k++;
        }
        while (j < n && k < 6 && s.charAt(j) == '?') {
            j++;
            k++;
        }
        if (at(s, j, n) == '-' && isHex(at(s, j + 1, n))) {
            j++;
            k = 0;
            while (j < n && k < 6 && isHex(s.charAt(j))) {
                j++;
                k++;
            }
        }
        t.add(Type.UNICODE_RANGE, i, j, 0);
        return j;
    }

    private static int identLike(CharSequence s, int i, int n, Tokens t) {
        int j = name(s, i, n);
        if (at(s, j, n) != '(') {
            t.add(Type.IDENT, i, j, 0);
            return j;
        }
        if (decode(s, i, j).equalsIgnoreCase("url")) {
            int k = j + 1;
            int w = k;
            while (w < n && isWhite(s.charAt(w))) {
                w++;
            }
            int q = at(s, w, n);
            if (q == '"' || q == '\'') {
                t.add(Type.FUNCTION, i, j + 1, 0);
                return j + 1;
            }
            return urlToken(s, i, k, n, t);
        }
        t.add(Type.FUNCTION, i, j + 1, 0);
        return j + 1;
    }

    /** An unquoted {@code url(}: {@code from} is the start of the token, {@code k} the index after the parenthesis. */
    private static int urlToken(CharSequence s, int from, int k, int n, Tokens t) {
        int j = k;
        while (j < n && isWhite(s.charAt(j))) {
            j++;
        }
        while (j < n) {
            char c = s.charAt(j);
            if (c == ')') {
                t.add(Type.URL, from, j + 1, 1);
                return j + 1;
            }
            if (isWhite(c)) {
                int w = j;
                while (w < n && isWhite(s.charAt(w))) {
                    w++;
                }
                if (w >= n) {
                    t.add(Type.URL, from, n, 0);
                    return n;
                }
                if (s.charAt(w) == ')') {
                    t.add(Type.URL, from, w + 1, 1);
                    return w + 1;
                }
                return badUrl(s, from, w, n, t);
            }
            if (c == '"' || c == '\'' || c == '(' || c < 0x20 && c != '\t' || c == 0x7F) {
                return badUrl(s, from, j, n, t);
            }
            if (c == '\\') {
                if (validEscape(s, j, n)) {
                    j = escape(s, j, n);
                    continue;
                }
                return badUrl(s, from, j, n, t);
            }
            j++;
        }
        t.add(Type.URL, from, n, 0);
        return n;
    }

    /** Consumes what remains of a bad URL (to the closing parenthesis, escapes honoured). */
    private static int badUrl(CharSequence s, int from, int j, int n, Tokens t) {
        int closed = 0;
        while (j < n) {
            char c = s.charAt(j);
            if (c == ')') {
                j++;
                closed = 1;
                break;
            }
            j = validEscape(s, j, n) ? escape(s, j, n) : j + 1;
        }
        t.add(Type.BAD_URL, from, j, closed);
        return j;
    }

    // ---- decoded values ------------------------------------------------------------------------------------------------

    /** The characters of {@code s[from, to)} with CSS escapes resolved (a name: identifier, hash, at-keyword, unit). */
    public static String decode(CharSequence s, int from, int to) {
        int i = from;
        while (i < to && s.charAt(i) != '\\') {
            i++;
        }
        if (i == to) {
            return s.subSequence(from, to).toString();
        }
        StringBuilder b = new StringBuilder(to - from);
        b.append(s, from, i);
        while (i < to) {
            char c = s.charAt(i);
            if (c != '\\') {
                b.append(c);
                i++;
                continue;
            }
            i = unescape(s, i, to, b);
        }
        return b.toString();
    }

    /** Appends the character the escape at the backslash {@code i} stands for; returns the index after it. */
    private static int unescape(CharSequence s, int i, int to, StringBuilder b) {
        int j = i + 1;
        if (j >= to) {
            b.append('�');
            return j;
        }
        char c = s.charAt(j);
        if (isHex(c)) {
            int v = 0;
            int k = 0;
            while (j < to && k < 6 && isHex(s.charAt(j))) {
                v = v * 16 + Character.digit(s.charAt(j), 16);
                j++;
                k++;
            }
            if (j < to && isWhite(s.charAt(j))) {
                j += s.charAt(j) == '\r' && j + 1 < to && s.charAt(j + 1) == '\n' ? 2 : 1;
            }
            if (v == 0 || v > 0x10FFFF || (v >= 0xD800 && v <= 0xDFFF)) {
                b.append('�');
            } else {
                b.appendCodePoint(v);
            }
            return j;
        }
        int cp = s.charAt(j);
        if (Character.isHighSurrogate((char) cp) && j + 1 < to) {
            b.append((char) cp).append(s.charAt(j + 1));
            return j + 2;
        }
        b.append(c);
        return j + 1;
    }

    /** Whether the string token {@code s[from, to)} ends with its closing quote (else it ran to a newline or the end). */
    public static boolean closed(CharSequence s, int from, int to) {
        if (to - from < 2 || s.charAt(to - 1) != s.charAt(from)) {
            return false;
        }
        int k = 0;
        for (int i = to - 2; i > from && s.charAt(i) == '\\'; i--) {
            k++;
        }
        return (k & 1) == 0;                                        // an odd run of backslashes escapes the last quote
    }

    /** The content of the string token {@code s[from, to)} (quotes removed, escapes resolved, line continuations gone). */
    public static String stringValue(CharSequence s, int from, int to) {
        int end = closed(s, from, to) ? to - 1 : to;
        StringBuilder b = new StringBuilder(end - from);
        int i = from + 1;
        while (i < end) {
            char c = s.charAt(i);
            if (c != '\\') {
                b.append(c);
                i++;
            } else if (i + 1 < end && isNewline(s.charAt(i + 1))) {
                i += s.charAt(i + 1) == '\r' && i + 2 < end && s.charAt(i + 2) == '\n' ? 3 : 2;
            } else {
                i = unescape(s, i, end, b);
            }
        }
        return b.toString();
    }

    /** The target of the URL token {@code s[from, to)} ({@code url(} and {@code )} removed, ends trimmed, escapes resolved). */
    public static String urlValue(CharSequence s, int from, int to) {
        int a = from;
        while (a < to && s.charAt(a) != '(') {
            a++;                                                    // the name may be written with escapes
        }
        a++;
        int b = to;
        if (b > a && s.charAt(b - 1) == ')') {
            b--;
        }
        while (a < b && isWhite(s.charAt(a))) {
            a++;
        }
        while (b > a && isWhite(s.charAt(b - 1)) && !(b - 2 >= a && s.charAt(b - 2) == '\\')) {
            b--;
        }
        return decode(s, a, b);
    }

    // ---- encoding ------------------------------------------------------------------------------------------------------

    /**
     * Characters never written raw from a decoded value (review M6-3-b F1): where a style sheet is read as markup (an
     * SVG or MathML {@code style}, a CDATA section) or as an HTML raw-text body, they could start a tag, a reference,
     * a comment or end a CDATA section the input did not have. They are written as hexadecimal escapes.
     */
    private static boolean markup(int cp) {
        return cp == '<' || cp == '>' || cp == '&' || cp == ']' || cp == '"' || cp == '\'' || cp == '\\';
    }

    private static void hexEscape(StringBuilder b, int cp) {
        b.append('\\').append(Integer.toHexString(cp)).append(' ');
    }

    /** {@link #encodeName(String, boolean, IntPredicate)} where every character can be written raw. */
    public static String encodeName(String decoded, boolean name) {
        return encodeName(decoded, name, cp -> true);
    }

    /**
     * {@code decoded} written as an identifier: every character that cannot stand where it is is escaped, with a
     * backslash and the character when that is ASCII punctuation other than the {@link #markup} characters, else as a
     * hexadecimal escape with its terminating space. {@code name} is true for a name that may start with any identifier
     * character (a hash). A character {@code raw} refuses (one the output encoding cannot hold, review M6-3-a F3) is a
     * hexadecimal escape too.
     */
    public static String encodeName(String decoded, boolean name, IntPredicate raw) {
        StringBuilder b = new StringBuilder(decoded.length() + 4);
        int i = 0;
        int count = 0;
        while (i < decoded.length()) {
            int cp = decoded.codePointAt(i);
            i += Character.charCount(cp);
            boolean ok;
            if (cp >= 0x80 || cp == '_' || (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z')) {
                ok = true;
            } else if (cp == '-') {
                ok = name || decoded.length() > 1;                   // a lone "-" is a delimiter
            } else if (isDigit(cp)) {
                ok = name || count > 0 && !(count == 1 && decoded.charAt(0) == '-');
            } else {
                ok = false;
            }
            if (cp == 0xFFFD || (cp >= 0x80 && (Character.getType(cp) == Character.CONTROL
                    || Character.getType(cp) == Character.UNASSIGNED || Character.getType(cp) == Character.SURROGATE))) {
                ok = false;
            }
            if (ok && raw.test(cp)) {
                b.appendCodePoint(cp);
            } else if (cp >= 0x21 && cp < 0x7F && !isHex(cp) && !isDigit(cp) && !markup(cp)) {
                b.append('\\').appendCodePoint(cp);
            } else {
                hexEscape(b, cp);
            }
            count++;
        }
        return b.toString();
    }

    /** {@link #encodeString(String, char, IntPredicate)} where every character can be written raw. */
    public static String encodeString(String decoded, char quote) {
        return encodeString(decoded, quote, cp -> true);
    }

    /**
     * {@code decoded} written as the content of a string quoted with {@code quote}: the quotes, the backslash, the
     * {@link #markup} characters, controls and every character {@code raw} refuses as hexadecimal escapes with their
     * terminating space.
     */
    public static String encodeString(String decoded, char quote, IntPredicate raw) {
        StringBuilder b = new StringBuilder(decoded.length() + 4);
        for (int i = 0; i < decoded.length(); ) {
            int cp = decoded.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == quote || markup(cp) || cp < 0x20 || cp == 0x7F || !raw.test(cp)) {
                hexEscape(b, cp);
            } else {
                b.appendCodePoint(cp);
            }
        }
        return b.toString();
    }

    /** Whether {@code decoded} can stand as the target of an unquoted {@code url()}. */
    public static boolean plainUrl(String decoded) {
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c <= 0x20 || c == 0x7F || c == '"' || c == '\'' || c == '(' || c == ')' || c == '\\') {
                return false;
            }
        }
        return true;
    }
}

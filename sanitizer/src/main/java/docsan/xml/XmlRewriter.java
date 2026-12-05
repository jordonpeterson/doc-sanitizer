package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Rewrites the values of an XML part and nothing else (D10). The part is checked first ({@link XmlOracle#check}:
 * scanner, then StAX, counts compared), then scanned again while an {@link XmlVisitor} asks for edits; every
 * character outside an edited value span is copied, so untouched bytes stay byte-identical. The output is encoded
 * in the input's encoding behind the input's byte-order mark, parsed by StAX again, and must count the same
 * elements, attributes and declarations as the input (exit 70 otherwise: that is this tool's fault).
 *
 * <p>Inside an edited value, each character equal to the input's at the same position is written exactly as the
 * input wrote it (a reference stays a reference, a CR LF stays a CR LF); a changed character is escaped as its
 * place needs (text: {@code & < >} and CR; attribute: {@code & < > "}, the quote, tab, LF and CR). Whatever is
 * written is decoded again and must give exactly the value the visitor asked for.
 *
 * <p>Memory (review M3-1-a): the output is built in one buffer, edited values are written into it and checked in
 * place, and the bytes are encoded straight from it; a value the visitor asks for is bounded by
 * {@link XmlScanner#MAX_VALUE_CHARS} like the input's (exit 8).
 */
public final class XmlRewriter {
    private XmlRewriter() {
    }

    /** The result of {@link #rewrite}: the bytes, and whether any value changed. */
    public record Result(byte[] bytes, boolean changed, XmlScanner.Counts counts) {
    }

    /** Rewrites {@code part} with {@code visitor}. Unchanged, the bytes returned equal the input's. */
    public static Result rewrite(byte[] part, XmlVisitor visitor, Budget budget) throws SanitizeException {
        XmlScanner.Source s = XmlScanner.decode(part);
        XmlScanner.Counts counts = XmlOracle.check(part, s, budget);
        Run run = new Run(s, visitor, budget);
        StringBuilder out = run.run();
        if (!run.changed) {
            if (out.length() != s.text().length() || !s.text().contentEquals(out)) {
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.XML_OUTPUT_CHECK);
            }
            return new Result(part.clone(), false, counts);
        }
        s = null;
        byte[] bytes = encode(part, run.form, run.bom, out);
        out = null;
        run = null;
        XmlScanner.Counts after;
        try {
            after = XmlOracle.count(bytes, budget);
        } catch (SanitizeException e) {
            if (e.code() == ExitCode.RESOURCE_LIMIT) {
                throw e;
            }
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.XML_OUTPUT_CHECK);
        }
        if (!after.equals(counts)) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.XML_OUTPUT_CHECK);
        }
        return new Result(bytes, true, counts);
    }

    /** The BOM of the input, then {@code text} encoded strictly, into an array of exactly the right size. */
    private static byte[] encode(byte[] part, XmlScanner.Form form, int bom, CharSequence text) throws SanitizeException {
        long size = bom;
        if (form == XmlScanner.Form.UTF8) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                size += c < 0x80 ? 1 : c < 0x800 ? 2 : Character.isSurrogate(c) ? 2 : 3;
            }
        } else {
            size += 2L * text.length();
        }
        if (size > Integer.MAX_VALUE - 16) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_PART);
        }
        byte[] out = new byte[(int) size];
        System.arraycopy(part, 0, out, 0, bom);
        CharsetEncoder e = form.charset().newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer bb = ByteBuffer.wrap(out, bom, out.length - bom);
        CoderResult r = e.encode(CharBuffer.wrap(text), bb, true);
        if (!r.isError() && !r.isOverflow()) {
            r = e.flush(bb);
        }
        if (r.isError() || r.isOverflow() || bb.hasRemaining()) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE);
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------

    /** Where a value sits, which decides how it is decoded and escaped. */
    enum Mode { TEXT, ATTR, CDATA, COMMENT, PI }

    /** A value that cannot be written where it was asked to go; the caller may try another place. */
    private static final class Unwritable extends Exception {
        private static final long serialVersionUID = 1L;

        Unwritable() {
            super(null, null, false, false);
        }
    }

    private static final class Run {
        private final String t;
        private final XmlScanner.Form form;
        private final int bom;
        private final XmlVisitor visitor;
        private final XmlScanner.Cursor cursor;
        private final StringBuilder out;
        private int copied;
        private boolean changed;

        Run(XmlScanner.Source s, XmlVisitor visitor, Budget budget) throws SanitizeException {
            this.t = s.text();
            this.form = s.form();
            this.bom = s.bomLength();
            this.visitor = visitor;
            this.cursor = XmlScanner.cursor(s, budget);
            this.out = new StringBuilder(t.length() + 64);
        }

        StringBuilder run() throws SanitizeException {
            List<XmlToken> texts = new ArrayList<>();
            ElementPath path = cursor.path();
            for (XmlToken tok; (tok = cursor.next()) != null; ) {
                if (tok instanceof XmlToken.Text || tok instanceof XmlToken.CData) {
                    if (path.depth() > 0) {
                        texts.add(tok);
                        if (!cursor.textFollows()) {
                            flush(texts, path);   // before the next token moves the path
                        }
                    }
                    continue;
                }
                switch (tok) {
                    case XmlToken.Start e -> start(e, path);
                    case XmlToken.End e -> visitor.end(e, path);
                    case XmlToken.Comment c -> comment(c, path);
                    case XmlToken.Pi p -> pi(p, path);
                    default -> {
                    }
                }
            }
            out.append(t, copied, t.length());
            return out;
        }

        /** Replaces {@code t[from, to)} (value {@code oldValue}) by the raw form of {@code newValue}. */
        private void emit(int from, int to, String oldValue, String newValue, Mode m, char quote, String prefix)
                throws Unwritable {
            out.append(t, copied, from).append(prefix);
            encode(t, from, to, oldValue, newValue, m, quote, out);
            copied = to;
            changed = true;
        }

        private static void bounded(String v) throws SanitizeException {
            if (v.length() > XmlScanner.MAX_VALUE_CHARS) {
                throw XmlScanner.tooLong();
            }
        }

        private static SanitizeException unwritable() {
            return new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.XML_UNWRITABLE);
        }

        private void start(XmlToken.Start e, ElementPath path) throws SanitizeException {
            Edit edit = new Edit(true, e.attributes().size());
            visitor.start(e, path, edit);
            for (Map.Entry<Integer, String> m : edit.attrs.entrySet()) {
                XmlToken.Attr a = e.attributes().get(m.getKey());
                bounded(m.getValue());
                if (!m.getValue().equals(a.value())) {
                    try {
                        emit(a.valueStart(), a.valueEnd(), a.value(), m.getValue(), Mode.ATTR, a.quote(), "");
                    } catch (Unwritable u) {
                        throw unwritable();
                    }
                }
            }
        }

        /** One text node: adjacent character data and CDATA sections, offered as one value. */
        private void flush(List<XmlToken> texts, ElementPath path) throws SanitizeException {
            if (texts.isEmpty()) {
                return;
            }
            int n = texts.size();
            int[] from = new int[n];
            int[] to = new int[n];
            String[] values = new String[n];
            Mode[] modes = new Mode[n];
            int firstText = -1;
            for (int i = 0; i < n; i++) {
                XmlToken tok = texts.get(i);
                if (tok instanceof XmlToken.CData c) {
                    from[i] = c.start() + 9;
                    to[i] = c.end() - 3;
                    values[i] = c.value();
                    modes[i] = Mode.CDATA;
                } else {
                    XmlToken.Text x = (XmlToken.Text) tok;
                    from[i] = x.start();
                    to[i] = x.end();
                    values[i] = x.value();
                    modes[i] = Mode.TEXT;
                    if (firstText < 0) {
                        firstText = i;
                    }
                }
            }
            texts.clear();
            String value;
            if (n == 1) {
                value = values[0];
            } else {
                StringBuilder all = new StringBuilder();
                for (String v : values) {
                    all.append(v);
                }
                value = all.toString();
            }
            Edit edit = new Edit(false, 0);
            visitor.text(new XmlToken.Text(from[0] - (modes[0] == Mode.CDATA ? 9 : 0),
                    to[n - 1] + (modes[n - 1] == Mode.CDATA ? 3 : 0), value), path, edit);
            String nv = edit.text;
            value = null;
            if (nv == null) {
                return;
            }
            bounded(nv);
            int total = 0;
            for (String v : values) {
                total += v.length();
            }
            if (nv.length() == total && sameAsBefore(nv, values)) {
                return;
            }
            int markOut = out.length();
            int markCopied = copied;
            boolean markChanged = changed;
            // 1. Same length: each piece keeps its share, so sections and references stay where they were.
            if (nv.length() == total) {
                try {
                    int d = 0;
                    for (int i = 0; i < n; i++) {
                        int end = d + values[i].length();
                        String part = nv.substring(d, end);
                        if (!part.equals(values[i])) {
                            emit(from[i], to[i], values[i], part, modes[i], '\0', "");
                        }
                        d = end;
                    }
                    return;
                } catch (Unwritable u) {
                    out.setLength(markOut);
                    copied = markCopied;
                    changed = markChanged;
                }
            }
            // 2. A node of sections only: the first section takes the value, if it can hold it.
            if (firstText < 0) {
                try {
                    for (int i = 0; i < n; i++) {
                        emit(from[i], to[i], values[i], i == 0 ? nv : "", Mode.CDATA, '\0', "");
                    }
                    return;
                } catch (Unwritable u) {
                    out.setLength(markOut);
                    copied = markCopied;
                    changed = markChanged;
                }
            }
            // 3. Character data can hold any value: the first character data takes it (or, in a node of sections
            //    only, an empty one after the last section, inside the same text node); the sections are emptied.
            try {
                for (int i = 0; i < n; i++) {
                    emit(from[i], to[i], values[i], i == firstText ? nv : "", modes[i], '\0', "");
                }
                if (firstText < 0) {
                    emit(to[n - 1] + 3, to[n - 1] + 3, "", nv, Mode.TEXT, '\0', "");
                }
            } catch (Unwritable u) {
                throw unwritable();
            }
        }

        private static boolean sameAsBefore(String nv, String[] values) {
            int d = 0;
            for (String v : values) {
                if (!nv.regionMatches(d, v, 0, v.length())) {
                    return false;
                }
                d += v.length();
            }
            return true;
        }

        private void comment(XmlToken.Comment c, ElementPath path) throws SanitizeException {
            Edit edit = new Edit(false, 0);
            visitor.comment(c, path, edit);
            if (edit.text != null && !edit.text.equals(c.value())) {
                bounded(edit.text);
                try {
                    emit(c.start() + 4, c.end() - 3, c.value(), edit.text, Mode.COMMENT, '\0', "");
                } catch (Unwritable u) {
                    throw unwritable();
                }
            }
        }

        private void pi(XmlToken.Pi p, ElementPath path) throws SanitizeException {
            Edit edit = new Edit(false, 0);
            visitor.pi(p, path, edit);
            if (edit.text == null || edit.text.equals(p.value())) {
                return;
            }
            String nv = edit.text;
            bounded(nv);
            if (!nv.isEmpty() && XmlChars.isSpace(nv.charAt(0))) {
                throw unwritable();
            }
            int afterTarget = p.start() + 2 + p.target().length();
            int to = p.end() - 2;
            int from = afterTarget;
            while (from < to && XmlChars.isSpace(t.charAt(from))) {
                from++;
            }
            // the instruction had no data, so nothing separated it from the target
            String prefix = from == afterTarget && !nv.isEmpty() ? " " : "";
            try {
                emit(from, to, p.value(), nv, Mode.PI, '\0', prefix);
            } catch (Unwritable u) {
                throw unwritable();
            }
        }
    }

    private static final class Edit implements XmlEdit {
        private final boolean start;
        private final int attrCount;
        final TreeMap<Integer, String> attrs = new TreeMap<>();
        String text;

        Edit(boolean start, int attrCount) {
            this.start = start;
            this.attrCount = attrCount;
        }

        @Override
        public void replaceAttr(int attrIndex, String decodedValue) {
            if (!start) {
                throw new IllegalStateException("replaceAttr outside a start tag");
            }
            if (attrIndex < 0 || attrIndex >= attrCount || decodedValue == null) {
                throw new IllegalArgumentException("no such attribute");
            }
            attrs.put(attrIndex, decodedValue);
        }

        @Override
        public void replaceText(String decodedValue) {
            if (start) {
                throw new IllegalStateException("replaceText on a start tag");
            }
            if (decodedValue == null) {
                throw new IllegalArgumentException("null value");
            }
            text = decodedValue;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Values

    /**
     * Appends to {@code out} the raw form of {@code newValue} for the value span {@code src[from, to)}, whose value
     * was {@code oldValue}: unchanged characters as written, changed ones escaped. If that does not read back as
     * {@code newValue}, the whole value escaped instead; if even that does not, {@link Unwritable} with {@code out}
     * as it was.
     */
    static void encode(CharSequence src, int from, int to, String oldValue, String newValue, Mode m, char quote,
                       StringBuilder out) throws Unwritable {
        int mark = out.length();
        if (oldValue.length() == newValue.length()) {
            StringBuilder scratch = new StringBuilder(2);
            int d = 0;
            boolean ok = true;
            for (int i = from; i < to && ok; ) {
                int e = pieceEnd(src, i, to, m);
                scratch.setLength(0);
                decodePiece(src, i, e, m, scratch);
                int dl = scratch.length();
                if (d + dl > newValue.length()) {
                    ok = false;
                } else if (newValue.regionMatches(d, oldValue, d, dl)) {
                    out.append(src, i, e);
                } else if ((m == Mode.TEXT || m == Mode.ATTR) && XmlChars.startsWith(src, i, "&#")
                        && newValue.codePointCount(d, d + dl) == 1) {
                    numericReference(src, i, newValue.codePointAt(d), out);
                } else {
                    escape(newValue, d, d + dl, m, quote, out);
                }
                i = e;
                d += dl;
            }
            if (ok && d == newValue.length() && reads(out, mark, out.length(), m, quote, newValue)) {
                return;
            }
            out.setLength(mark);
        }
        escape(newValue, 0, newValue.length(), m, quote, out);
        if (!reads(out, mark, out.length(), m, quote, newValue)) {
            out.setLength(mark);
            throw new Unwritable();
        }
    }

    /**
     * A changed character where the input had a numeric reference: written as a reference again, in the same radix
     * (and the same case of hex digits), so the value keeps its form. A character XML does not allow is caught by
     * the check that follows.
     */
    private static void numericReference(CharSequence raw, int i, int cp, StringBuilder b) {
        boolean hex = XmlChars.startsWith(raw, i, "&#x");
        if (!hex) {
            b.append("&#").append(cp).append(';');
            return;
        }
        boolean lower = false;
        for (int k = i + 3; k < raw.length() && raw.charAt(k) != ';'; k++) {
            lower |= raw.charAt(k) >= 'a' && raw.charAt(k) <= 'f';
        }
        String h = Integer.toHexString(cp);
        b.append("&#x").append(lower ? h : h.toUpperCase(java.util.Locale.ROOT)).append(';');
    }

    /** End of the piece of raw value starting at {@code i}: one reference, one CR LF, or one code point. */
    private static int pieceEnd(CharSequence raw, int i, int to, Mode m) {
        char c = raw.charAt(i);
        if (c == '&' && (m == Mode.TEXT || m == Mode.ATTR)) {
            int k = i;
            while (k < to && raw.charAt(k) != ';') {
                k++;
            }
            return k < to ? k + 1 : to;
        }
        if (c == '\r' && i + 1 < to && raw.charAt(i + 1) == '\n') {
            return i + 2;
        }
        if (Character.isHighSurrogate(c) && i + 1 < to && Character.isLowSurrogate(raw.charAt(i + 1))) {
            return i + 2;
        }
        return i + 1;
    }

    private static void decodePiece(CharSequence raw, int i, int e, Mode m, StringBuilder v) {
        char c = raw.charAt(i);
        if (c == '&' && (m == Mode.TEXT || m == Mode.ATTR)) {
            XmlChars.reference(raw.subSequence(i, e), 0, v);
        } else if (c == '\r') {
            v.append(m == Mode.ATTR ? ' ' : '\n');
        } else if (m == Mode.ATTR && (c == '\n' || c == '\t')) {
            v.append(' ');
        } else {
            v.append(raw, i, e);
        }
    }

    private static void escape(String v, int from, int to, Mode m, char quote, StringBuilder b) {
        for (int i = from; i < to; i++) {
            char c = v.charAt(i);
            switch (m) {
                case TEXT -> {
                    switch (c) {
                        case '&' -> b.append("&amp;");
                        case '<' -> b.append("&lt;");
                        case '>' -> b.append("&gt;");
                        case '\r' -> b.append("&#13;");
                        default -> b.append(c);
                    }
                }
                case ATTR -> {
                    switch (c) {
                        case '&' -> b.append("&amp;");
                        case '<' -> b.append("&lt;");
                        case '>' -> b.append("&gt;");
                        case '"' -> b.append("&quot;");
                        case '\'' -> b.append(quote == '\'' ? "&apos;" : "'");
                        case '\t' -> b.append("&#9;");
                        case '\n' -> b.append("&#10;");
                        case '\r' -> b.append("&#13;");
                        default -> b.append(c);
                    }
                }
                default -> b.append(c);
            }
        }
    }

    /**
     * Whether raw value {@code s[from, to)} in mode {@code m} reads as exactly {@code expected}: it must not end or
     * start markup there, hold a character XML forbids, or a reference that is not well-formed. Compares as it goes,
     * so no copy of the value is made.
     */
    static boolean reads(CharSequence s, int from, int to, Mode m, char quote, String expected) {
        StringBuilder ref = new StringBuilder(2);
        int k = 0;
        int n = expected.length();
        for (int i = from; i < to; ) {
            char c = s.charAt(i);
            int cp = c;
            if (Character.isHighSurrogate(c) && i + 1 < to && Character.isLowSurrogate(s.charAt(i + 1))) {
                cp = Character.toCodePoint(c, s.charAt(i + 1));
            }
            if (!XmlChars.isChar(cp)) {
                return false;
            }
            switch (m) {
                case TEXT, ATTR -> {
                    if (c == '<' || (m == Mode.ATTR && c == quote)) {
                        return false;
                    }
                    if (m == Mode.TEXT && c == '>' && i - from >= 2 && s.charAt(i - 1) == ']' && s.charAt(i - 2) == ']') {
                        return false;
                    }
                    if (c == '&') {
                        ref.setLength(0);
                        int semi = i;
                        while (semi < to && s.charAt(semi) != ';') {
                            semi++;
                        }
                        int e = XmlChars.reference(s.subSequence(i, Math.min(to, semi + 1)), 0, ref);
                        if (e < 0 || k + ref.length() > n || !expected.regionMatches(k, ref.toString(), 0, ref.length())) {
                            return false;
                        }
                        k += ref.length();
                        i += e;
                        continue;
                    }
                }
                case CDATA -> {
                    if (c == '>' && i - from >= 2 && s.charAt(i - 1) == ']' && s.charAt(i - 2) == ']') {
                        return false;
                    }
                }
                case COMMENT -> {
                    if (c == '-' && (i + 1 == to || s.charAt(i + 1) == '-')) {
                        return false;
                    }
                }
                case PI -> {
                    if (c == '>' && i > from && s.charAt(i - 1) == '?') {
                        return false;
                    }
                }
            }
            if (c == '\r') {
                if (k >= n || expected.charAt(k) != (m == Mode.ATTR ? ' ' : '\n')) {
                    return false;
                }
                k++;
                i += i + 1 < to && s.charAt(i + 1) == '\n' ? 2 : 1;
                continue;
            }
            if (m == Mode.ATTR && (c == '\n' || c == '\t')) {
                if (k >= n || expected.charAt(k) != ' ') {
                    return false;
                }
                k++;
                i++;
                continue;
            }
            int len = Character.charCount(cp);
            if (k + len > n || expected.charAt(k) != c || (len == 2 && expected.charAt(k + 1) != s.charAt(i + 1))) {
                return false;
            }
            k += len;
            i += len;
        }
        // A section may end with "]" and an instruction with "?": the first "]]>" or "?>" ends it, so they stay data.
        return k == n;
    }
}

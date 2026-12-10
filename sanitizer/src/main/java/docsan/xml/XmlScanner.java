package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The lossless XML scanner of D10: splits a decoded part into {@link XmlToken}s whose spans cover every character,
 * checking well-formedness under XML 1.0 and Namespaces in XML as it goes. It never builds a tree and never changes
 * a character; {@link XmlRewriter} edits value spans and copies everything else.
 *
 * <p>Refusals: a document type declaration is exit 5 ({@link LogCode#XML_DOCTYPE}), never read further; anything
 * not well-formed is exit 5; an encoding other than UTF-8 or UTF-16, or a version other than 1.0, is exit 3. Bounds
 * (exit 8): {@link #MAX_PART_BYTES}, {@link #MAX_VALUE_CHARS}, {@link #MAX_DEPTH}, {@link #MAX_ATTRIBUTES},
 * {@link #MAX_NAME}. Every check is linear in the part, so hostile input ends fast with bounded memory: there is no
 * DTD, so nothing expands.
 */
public final class XmlScanner {
    /**
     * Largest part rewritten, in bytes; beyond it, exit 8. While a part is rewritten the heap holds its bytes, its
     * text and the rewritten text (two bytes per char once one character is outside Latin-1), the output bytes, and
     * a few copies of the one value being edited, which {@link #MAX_VALUE_CHARS} bounds. A part at this bound, all
     * of it non-Latin-1, rewrites in 256 MiB (tested at 320 MiB by {@code XmlMemoryTest}), which leaves the rest of
     * the launcher's 1 GiB to detection, pass 1, the engine and pass 3 (review M3-1-a).
     */
    public static final int MAX_PART_BYTES = 32 * 1024 * 1024;
    /**
     * Longest single value, in chars: a text node (character data and CDATA sections together), an attribute value,
     * a comment, an instruction's data. Beyond it, exit 8 (review M3-1-a).
     */
    public static final int MAX_VALUE_CHARS = 8 * 1024 * 1024;
    /** Deepest element nesting. Office documents nest a few dozen levels; tables in tables stay far below this. */
    public static final int MAX_DEPTH = 2048;
    /** Most attributes on one element, namespace declarations included. */
    public static final int MAX_ATTRIBUTES = 4096;
    /** Longest name, in chars: element, attribute, processing-instruction target. */
    public static final int MAX_NAME = 1024;

    private static final int TICK_CHARS = 64 * 1024;

    private XmlScanner() {
    }

    /** The encodings an XML part may have here (XML 1.0, 4.3.3; ECMA-376 Part 2, 8.1.4). */
    public enum Form {
        UTF8(StandardCharsets.UTF_8),
        UTF16LE(StandardCharsets.UTF_16LE),
        UTF16BE(StandardCharsets.UTF_16BE);

        private final Charset charset;

        Form(Charset charset) {
            this.charset = charset;
        }

        /** The charset of the text after the byte-order mark. */
        public Charset charset() {
            return charset;
        }
    }

    /**
     * A decoded part: its encoding, the length of its byte-order mark in bytes, and its text after the mark. Token
     * spans index {@code text}.
     */
    public record Source(Form form, int bomLength, String text) {
    }

    /** Elements, attributes other than namespace declarations, and namespace declarations, over a whole part. */
    public record Counts(long elements, long attributes, long declarations) {
    }

    /** Every token of {@code part}, in order (PLAN.md 2.2). For small parts and tests; rewriting streams. */
    public static List<XmlToken> scan(byte[] part) throws SanitizeException {
        Cursor c = new Cursor(decode(part), Budget.unlimited());
        List<XmlToken> out = new ArrayList<>();
        for (XmlToken t; (t = c.next()) != null; ) {
            out.add(t);
        }
        return out;
    }

    /** Scans the whole of {@code s}, checking it, and counts what the StAX oracle counts. */
    public static Counts check(Source s, Budget budget) throws SanitizeException {
        Cursor c = new Cursor(s, budget);
        while (c.next() != null) {
            // the cursor checks as it goes
        }
        return c.counts();
    }

    /** A cursor over {@code s}, for code that edits as it scans ({@link XmlRewriter}). */
    public static Cursor cursor(Source s, Budget budget) throws SanitizeException {
        return new Cursor(s, budget);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Decoding

    /**
     * Decodes {@code part} strictly: the encoding from the byte-order mark or the first bytes (XML 1.0, Appendix F),
     * which the declaration's encoding name must agree with; every character must be one XML 1.0 allows.
     */
    public static Source decode(byte[] part) throws SanitizeException {
        if (part.length > MAX_PART_BYTES) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_PART);
        }
        int n = part.length;
        int b0 = n > 0 ? part[0] & 0xFF : -1;
        int b1 = n > 1 ? part[1] & 0xFF : -1;
        int b2 = n > 2 ? part[2] & 0xFF : -1;
        int b3 = n > 3 ? part[3] & 0xFF : -1;
        boolean ucs4 = (b0 == 0 && b1 == 0 && (b2 == 0xFE && b3 == 0xFF || b2 == 0 && b3 == 0x3C || b2 == 0x3C && b3 == 0))
                || (b0 == 0xFF && b1 == 0xFE && b2 == 0 && b3 == 0)
                || (b0 == 0x3C && b1 == 0 && b2 == 0 && b3 == 0)
                || (b0 == 0 && b1 == 0x3C && b2 == 0 && b3 == 0)
                || (b0 == 0xFE && b1 == 0xFF && b2 == 0 && b3 == 0);
        boolean ebcdic = b0 == 0x4C && b1 == 0x6F && b2 == 0xA7 && b3 == 0x94;
        if (ucs4 || ebcdic) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_ENCODING_UNSUPPORTED);
        }
        Form form;
        int bom;
        if (b0 == 0xEF && b1 == 0xBB && b2 == 0xBF) {
            form = Form.UTF8;
            bom = 3;
        } else if (b0 == 0xFE && b1 == 0xFF) {
            form = Form.UTF16BE;
            bom = 2;
        } else if (b0 == 0xFF && b1 == 0xFE) {
            form = Form.UTF16LE;
            bom = 2;
        } else if (b0 == 0x3C && b1 == 0 && b2 == 0x3F && b3 == 0) {
            form = Form.UTF16LE;
            bom = 0;
        } else if (b0 == 0 && b1 == 0x3C && b2 == 0 && b3 == 0x3F) {
            form = Form.UTF16BE;
            bom = 0;
        } else {
            form = Form.UTF8;
            bom = 0;
        }
        checkLabel(form, bom, declaration(head(part, bom, form)));
        String text = strictDecode(part, bom, form.charset());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!XmlChars.isChar(cp)) {
                throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES);
            }
            i += Character.charCount(cp);
        }
        checkLabel(form, bom, declaration(text));
        return new Source(form, bom, text);
    }

    /**
     * The start of the part up to the end of a declaration, decoded leniently, so the declared encoding is judged
     * before strict decoding judges the bytes: an ISO-8859-1 part is an unsupported encoding (exit 3), not bad bytes.
     */
    private static String head(byte[] part, int bom, Form form) {
        int n = Math.min(part.length - bom, 4096);
        String h = new String(part, bom, n, form.charset());
        int end = h.indexOf("?>");
        return end < 0 ? "" : h.substring(0, end + 2);
    }

    private static void checkLabel(Form form, int bom, XmlToken.Decl decl) throws SanitizeException {
        String label = decl == null ? null : decl.encoding();
        if (form == Form.UTF8) {
            if (label != null && !label.equalsIgnoreCase("UTF-8")) {
                throw utf16Label(label) ? mismatch() : unsupportedEncoding();
            }
        } else {
            if (label == null) {
                if (bom == 0) {
                    throw mismatch();   // UTF-16 without a byte-order mark must say so (XML 1.0, 4.3.3)
                }
            } else if (label.equalsIgnoreCase("UTF-16LE") ? form != Form.UTF16LE
                    : label.equalsIgnoreCase("UTF-16BE") ? form != Form.UTF16BE
                    : !label.equalsIgnoreCase("UTF-16")) {
                throw utf16Label(label) || label.equalsIgnoreCase("UTF-8") ? mismatch() : unsupportedEncoding();
            }
        }
    }

    private static boolean utf16Label(String label) {
        String l = label.toUpperCase(Locale.ROOT);
        return l.equals("UTF-16") || l.equals("UTF-16LE") || l.equals("UTF-16BE");
    }

    private static SanitizeException mismatch() {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_ENCODING_MISMATCH);
    }

    private static SanitizeException unsupportedEncoding() {
        return new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_ENCODING_UNSUPPORTED);
    }

    private static String strictDecode(byte[] part, int from, Charset cs) throws SanitizeException {
        CharsetDecoder d = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(part, from, part.length - from);
        CharBuffer out = CharBuffer.allocate(part.length - from + 1);
        CoderResult r = d.decode(in, out, true);
        if (!r.isError()) {
            r = d.flush(out);
        }
        if (r.isError() || r.isOverflow()) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_BAD_BYTES);
        }
        out.flip();
        return out.toString();
    }

    // ---------------------------------------------------------------------------------------------------------
    // The XML declaration (XML 1.0, 2.8)

    /** The declaration at the start of {@code t}, or null when there is none. */
    static XmlToken.Decl declaration(String t) throws SanitizeException {
        if (!(t.startsWith("<?xml") && t.length() > 5 && XmlChars.isSpace(t.charAt(5)))) {
            return null;
        }
        int[] p = {5};
        skipSpace(t, p);
        expectWord(t, p, "version");
        String version = declValue(t, p);
        if (!version.matches("1\\.[0-9]+")) {
            throw malformed();
        }
        if (!version.equals("1.0")) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.XML_VERSION_UNSUPPORTED);
        }
        String encoding = null;
        String standalone = null;
        boolean space = skipSpace(t, p);
        if (space && t.startsWith("encoding", p[0])) {
            expectWord(t, p, "encoding");
            encoding = declValue(t, p);
            if (!encoding.matches("[A-Za-z][A-Za-z0-9._-]*")) {
                throw malformed();
            }
            space = skipSpace(t, p);
        }
        if (space && t.startsWith("standalone", p[0])) {
            expectWord(t, p, "standalone");
            standalone = declValue(t, p);
            if (!standalone.equals("yes") && !standalone.equals("no")) {
                throw malformed();
            }
            skipSpace(t, p);
        }
        if (!t.startsWith("?>", p[0])) {
            throw malformed();
        }
        return new XmlToken.Decl(0, p[0] + 2, version, encoding, standalone);
    }

    private static boolean skipSpace(String t, int[] p) {
        int s = p[0];
        while (p[0] < t.length() && XmlChars.isSpace(t.charAt(p[0]))) {
            p[0]++;
        }
        return p[0] > s;
    }

    private static void expectWord(String t, int[] p, String w) throws SanitizeException {
        if (!t.startsWith(w, p[0])) {
            throw malformed();
        }
        p[0] += w.length();
        skipSpace(t, p);
        if (p[0] >= t.length() || t.charAt(p[0]) != '=') {
            throw malformed();
        }
        p[0]++;
        skipSpace(t, p);
    }

    private static String declValue(String t, int[] p) throws SanitizeException {
        if (p[0] >= t.length()) {
            throw malformed();
        }
        char q = t.charAt(p[0]);
        if (q != '"' && q != '\'') {
            throw malformed();
        }
        int end = t.indexOf(q, p[0] + 1);
        int gt = t.indexOf("?>", p[0] + 1);
        if (end < 0 || (gt >= 0 && gt < end)) {
            throw malformed();
        }
        String v = t.substring(p[0] + 1, end);
        p[0] = end + 1;
        return v;
    }

    static SanitizeException tooLong() {
        return new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE);
    }

    static SanitizeException malformed() {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_MALFORMED);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Scanning

    /**
     * Pulls tokens one at a time. {@link #path()} is the state after the token last returned: it ends with the
     * element of a {@link XmlToken.Start}, and still ends with the element an {@link XmlToken.End} closes until the
     * next call.
     */
    public static final class Cursor {
        private static final int PROLOG = 0;
        private static final int CONTENT = 1;
        private static final int EPILOG = 2;

        private final String t;
        private final int len;
        private final Budget budget;
        private final Namespaces ns = new Namespaces();
        private final ElementPath path = new ElementPath(ns);
        private final ArrayDeque<String> open = new ArrayDeque<>();
        private XmlToken first;
        private XmlToken.End pendingEnd;
        private boolean popPending;
        private int pos;
        private int state = PROLOG;
        private int lastTick;
        private long elements;
        private long attributes;
        private long declarations;
        private int runChars;

        private Cursor(Source s, Budget budget) throws SanitizeException {
            this.t = s.text();
            this.len = t.length();
            this.budget = budget;
            XmlToken.Decl d = declaration(t);
            if (d != null) {
                first = d;
                pos = d.end();
            }
        }

        public ElementPath path() {
            return path;
        }

        /** The counts so far; complete once {@link #next()} has returned null. */
        public Counts counts() {
            return new Counts(elements, attributes, declarations);
        }

        /**
         * Whether the next token is character data or a CDATA section, so that a caller can end a text node while
         * {@link #path()} still holds its element.
         */
        public boolean textFollows() {
            return first == null && pendingEnd == null && pos < len
                    && (t.charAt(pos) != '<' || t.startsWith("<![CDATA[", pos));
        }

        /** The next token, or null at the end of a well-formed part. */
        public XmlToken next() throws SanitizeException {
            XmlToken tok = next0();
            if (tok instanceof XmlToken.Text x && state == CONTENT) {
                runChars += x.value().length();
            } else if (tok instanceof XmlToken.CData x) {
                runChars += x.value().length();
            } else {
                runChars = 0;
            }
            if (runChars > MAX_VALUE_CHARS) {
                throw tooLong();
            }
            return tok;
        }

        private XmlToken next0() throws SanitizeException {
            if (popPending) {
                popPending = false;
                open.pop();
                path.pop();
                ns.pop();
                if (open.isEmpty()) {
                    state = EPILOG;
                }
            }
            if (first != null) {
                XmlToken f = first;
                first = null;
                return f;
            }
            if (pendingEnd != null) {
                XmlToken.End e = pendingEnd;
                pendingEnd = null;
                popPending = true;
                return e;
            }
            if (pos - lastTick >= TICK_CHARS) {
                budget.tick();
                lastTick = pos;
            }
            if (pos >= len) {
                if (state != EPILOG) {
                    throw malformed();
                }
                return null;
            }
            if (t.charAt(pos) != '<') {
                return charData();
            }
            if (t.startsWith("</", pos)) {
                return endTag();
            }
            if (t.startsWith("<!--", pos)) {
                return comment();
            }
            if (t.startsWith("<![CDATA[", pos)) {
                if (state != CONTENT) {
                    throw malformed();
                }
                return cdata();
            }
            if (t.startsWith("<!DOCTYPE", pos) && state == PROLOG) {
                throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE);
            }
            if (t.startsWith("<!", pos)) {
                throw malformed();
            }
            if (t.startsWith("<?", pos)) {
                return pi();
            }
            return startTag();
        }

        private XmlToken.Text charData() throws SanitizeException {
            int start = pos;
            StringBuilder v = new StringBuilder();
            boolean blank = true;
            int room = MAX_VALUE_CHARS - (state == CONTENT ? runChars : 0);
            while (pos < len) {
                if (v.length() > room) {
                    throw tooLong();
                }
                char c = t.charAt(pos);
                if (c == '<') {
                    break;
                }
                if (c == '&') {
                    if (state != CONTENT) {
                        throw malformed();
                    }
                    pos = reference(v, pos);
                    blank = false;
                    continue;
                }
                if (c == '\r') {
                    v.append('\n');
                    pos += pos + 1 < len && t.charAt(pos + 1) == '\n' ? 2 : 1;
                    continue;
                }
                if (c == '>' && pos - start >= 2 && t.charAt(pos - 1) == ']' && t.charAt(pos - 2) == ']') {
                    throw malformed();
                }
                if (!XmlChars.isSpace(c)) {
                    blank = false;
                }
                v.append(c);
                pos++;
            }
            if (state != CONTENT && !blank) {
                throw malformed();
            }
            return new XmlToken.Text(start, pos, v.toString());
        }

        /** Decodes the reference at {@code at} into {@code v}; returns the position after it. */
        private int reference(StringBuilder v, int at) throws SanitizeException {
            int p = XmlChars.reference(t, at, v);
            if (p < 0) {
                throw malformed();
            }
            return p;
        }

        /** Reads a Name at {@code pos}. */
        private String name() throws SanitizeException {
            int s = pos;
            int chars = 0;
            while (pos < len) {
                int cp = t.codePointAt(pos);
                if (!(pos == s ? XmlChars.isNameStart(cp) : XmlChars.isNameChar(cp))) {
                    break;
                }
                pos += Character.charCount(cp);
                if (++chars > MAX_NAME) {
                    throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_NAME);
                }
            }
            if (pos == s) {
                throw malformed();
            }
            return t.substring(s, pos);
        }

        private boolean skipSpace() {
            int s = pos;
            while (pos < len && XmlChars.isSpace(t.charAt(pos))) {
                pos++;
            }
            return pos > s;
        }

        private void expect(char c) throws SanitizeException {
            if (pos >= len || t.charAt(pos) != c) {
                throw malformed();
            }
            pos++;
        }

        private XmlToken.Start startTag() throws SanitizeException {
            if (state == EPILOG) {
                throw malformed();
            }
            int start = pos;
            pos++;
            String raw = name();
            List<String> rawNames = new ArrayList<>();
            List<int[]> spans = new ArrayList<>();   // nameStart, valueStart, valueEnd, quote
            List<String> values = new ArrayList<>();
            boolean empty;
            while (true) {
                boolean space = skipSpace();
                if (pos >= len) {
                    throw malformed();
                }
                char c = t.charAt(pos);
                if (c == '>') {
                    pos++;
                    empty = false;
                    break;
                }
                if (c == '/') {
                    pos++;
                    expect('>');
                    empty = true;
                    break;
                }
                if (!space) {
                    throw malformed();
                }
                if (rawNames.size() >= MAX_ATTRIBUTES) {
                    throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_ATTRIBUTES);
                }
                int nameStart = pos;
                String an = name();
                skipSpace();
                expect('=');
                skipSpace();
                if (pos >= len || (t.charAt(pos) != '"' && t.charAt(pos) != '\'')) {
                    throw malformed();
                }
                char q = t.charAt(pos++);
                int vs = pos;
                StringBuilder v = new StringBuilder();
                while (true) {
                    if (pos >= len) {
                        throw malformed();
                    }
                    if (v.length() > MAX_VALUE_CHARS) {
                        throw tooLong();
                    }
                    char d = t.charAt(pos);
                    if (d == q) {
                        break;
                    }
                    if (d == '<') {
                        throw malformed();
                    }
                    if (d == '&') {
                        pos = reference(v, pos);
                    } else if (d == '\r') {
                        v.append(' ');
                        pos += pos + 1 < len && t.charAt(pos + 1) == '\n' ? 2 : 1;
                    } else {
                        v.append(d == '\n' || d == '\t' ? ' ' : d);
                        pos++;
                    }
                }
                rawNames.add(an);
                spans.add(new int[] {nameStart, vs, pos, q});
                values.add(v.toString());
                pos++;
            }
            if (path.depth() >= MAX_DEPTH) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_DEPTH);
            }
            state = CONTENT;

            // Namespaces in XML 1.0: declarations first, then names.
            Set<String> seen = new HashSet<>();
            ns.push();
            for (int i = 0; i < rawNames.size(); i++) {
                String an = rawNames.get(i);
                if (!seen.add(an)) {
                    throw malformed();   // WFC: Unique Att Spec
                }
                String uri = values.get(i);
                if (an.equals("xmlns")) {
                    if (uri.equals(XMLConstants.XML_NS_URI) || uri.equals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI)) {
                        throw malformed();
                    }
                    ns.declare("", uri);
                } else if (an.startsWith("xmlns:")) {
                    String prefix = an.substring(6);
                    if (!XmlChars.isNcName(prefix) || prefix.equals("xmlns") || uri.isEmpty()
                            || prefix.equals("xml") != uri.equals(XMLConstants.XML_NS_URI)
                            || uri.equals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI)) {
                        throw malformed();
                    }
                    ns.declare(prefix, uri);
                }
            }
            if (path.depth() == 0) {
                ns.decideStrict();   // H-3c: a root that declares a strict namespace makes a strict part
            }
            QName qn = resolve(raw, true);
            List<XmlToken.Attr> attrs = new ArrayList<>(rawNames.size());
            Set<String> expanded = new HashSet<>();
            for (int i = 0; i < rawNames.size(); i++) {
                String an = rawNames.get(i);
                int[] sp = spans.get(i);
                boolean decl = an.equals("xmlns") || an.startsWith("xmlns:");
                QName aq;
                if (decl) {
                    aq = new QName(XMLConstants.XMLNS_ATTRIBUTE_NS_URI,
                            an.equals("xmlns") ? "xmlns" : an.substring(6), "xmlns");
                    if (!an.equals("xmlns:xml")) {
                        declarations++;   // StAX does not report the fixed binding of "xml" as a declaration
                    }
                } else {
                    aq = resolve(an, false);
                    if (!expanded.add(aq.getNamespaceURI() + '\u0000' + aq.getLocalPart())) {
                        throw malformed();   // NSC: Attributes Unique
                    }
                    attributes++;
                }
                attrs.add(new XmlToken.Attr(an, aq, sp[0], sp[1], sp[2], (char) sp[3], values.get(i), decl));
            }
            elements++;
            path.push(qn);
            open.push(raw);
            if (empty) {
                pendingEnd = new XmlToken.End(pos, pos, raw, qn);
            }
            return new XmlToken.Start(start, pos, raw, qn, attrs, empty);
        }

        private QName resolve(String raw, boolean element) throws SanitizeException {
            int colon = raw.indexOf(':');
            if (colon < 0) {
                return new QName(element ? ns.uri("") : "", raw, "");
            }
            String prefix = raw.substring(0, colon);
            String local = raw.substring(colon + 1);
            if (!XmlChars.isNcName(prefix) || !XmlChars.isNcName(local) || (element && prefix.equals("xmlns"))) {
                throw malformed();
            }
            String uri = ns.uri(prefix);
            if (uri == null) {
                throw malformed();   // NSC: Prefix Declared
            }
            return new QName(uri, local, prefix);
        }

        private XmlToken.End endTag() throws SanitizeException {
            int start = pos;
            pos += 2;
            String raw = name();
            skipSpace();
            expect('>');
            if (state != CONTENT || open.isEmpty() || !raw.equals(open.peek())) {
                throw malformed();   // WFC: Element Type Match
            }
            popPending = true;
            return new XmlToken.End(start, pos, raw, path.last());
        }

        private XmlToken.Comment comment() throws SanitizeException {
            int start = pos;
            int body = pos + 4;
            int dd = t.indexOf("--", body);
            if (dd < 0 || dd + 2 >= len || t.charAt(dd + 2) != '>') {
                throw malformed();
            }
            pos = dd + 3;
            return new XmlToken.Comment(start, pos, normalized(body, dd));
        }

        private XmlToken.CData cdata() throws SanitizeException {
            int start = pos;
            int body = pos + 9;
            int end = t.indexOf("]]>", body);
            if (end < 0) {
                throw malformed();
            }
            pos = end + 3;
            return new XmlToken.CData(start, pos, normalized(body, end));
        }

        private XmlToken.Pi pi() throws SanitizeException {
            int start = pos;
            pos += 2;
            String target = name();
            if (target.equalsIgnoreCase("xml")) {
                throw malformed();   // the declaration is only allowed at the very start
            }
            if (t.startsWith("?>", pos)) {
                pos += 2;
                return new XmlToken.Pi(start, pos, target, "");
            }
            if (!skipSpace()) {
                throw malformed();
            }
            int data = pos;
            int end = t.indexOf("?>", data);
            if (end < 0) {
                throw malformed();
            }
            pos = end + 2;
            return new XmlToken.Pi(start, pos, target, normalized(data, end));
        }

        /** {@code t[from, to)} with line ends normalized (XML 1.0, 2.11). */
        private String normalized(int from, int to) throws SanitizeException {
            if (to - from > MAX_VALUE_CHARS) {
                throw tooLong();   // checked before CR LF pairs shorten it: may refuse slightly early, never late
            }
            int cr = from;
            while (cr < to && t.charAt(cr) != '\r') {
                cr++;
            }
            if (cr == to) {
                return t.substring(from, to);
            }
            StringBuilder b = new StringBuilder(to - from);
            for (int i = from; i < to; i++) {
                char c = t.charAt(i);
                if (c == '\r') {
                    b.append('\n');
                    if (i + 1 < to && t.charAt(i + 1) == '\n') {
                        i++;
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }
    }
}

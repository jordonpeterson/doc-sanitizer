package docsan.html;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A lossless HTML tokenizer (PLAN.md 3d): the WHATWG tokenizer states reduced to what finding spans needs. It never
 * builds a tree and never changes a character; it reports where each construct and each <em>value</em> (text,
 * attribute value, comment body, raw-text body) lies in the text, in order, so a handler can replace values and leave
 * every markup character as it was.
 *
 * <p>Anything that does not close before the end of the text ends as text, never as markup: an unterminated tag is
 * text (a browser drops it; here every letter in it is scrambled, which is the safe reading). A comment or bogus
 * comment that does not close runs to the end.
 *
 * <p>Handled: tags (double-quoted, single-quoted, unquoted and valueless attributes, self-closing flag), RCDATA
 * ({@code title}, {@code textarea}), raw text ({@code style}, {@code xmp}, {@code iframe}, {@code noembed},
 * {@code noframes}), script data with its escaped and double-escaped states, {@code plaintext}, comments in all end
 * forms ({@code -->}, {@code --!>}, {@code <!-->}, {@code <!--->}), bogus comments ({@code <! ... >}, {@code <? ... >},
 * {@code </ ... >}) and the document type declaration. Foreign content (M6-3; review M6-3-a F1): {@link ForeignTree}
 * decides the namespace of every tag as the tree builder does, a {@code <![CDATA[} section is reported as such when the
 * adjusted current node is foreign, and the bodies of a foreign {@code style} or {@code script} are read in the data
 * state; a tag whose effect cannot be resolved ends the run ({@link Sink#unresolved}).
 */
public final class HtmlTokenizer {
    private HtmlTokenizer() {
    }

    /** One attribute. Spans are character offsets; {@code valueFrom} is -1 when the attribute has no value. */
    public record Attr(int nameFrom, int nameTo, int valueFrom, int valueTo, char quote) {
        public boolean hasValue() {
            return valueFrom >= 0;
        }
    }

    /** A start or end tag: {@code [start, end)} is the whole tag, with its brackets. */
    public record Tag(int start, int end, int nameFrom, int nameTo, List<Attr> attrs, boolean selfClosing,
                      boolean endTag, Ns ns) {
        /** The tag name, lower case (ASCII). */
        public String name(CharSequence s) {
            return s.subSequence(nameFrom, nameTo).toString().toLowerCase(Locale.ROOT);
        }

        Tag in(Ns where) {
            return new Tag(start, end, nameFrom, nameTo, attrs, selfClosing, endTag, where);
        }
    }

    /** The namespace of the element a tag belongs to (M6-3): HTML, or foreign content under {@code svg} or {@code math}. */
    public enum Ns {
        HTML, SVG, MATH
    }

    /** What the tokenizer reports. Spans are in the text given to {@link #run}. */
    public interface Sink {
        /** Character data in the data state. */
        void text(int from, int to) throws SanitizeException;

        /** The body of {@code title} or {@code textarea}: text with character references. */
        void rcdata(int from, int to, String element) throws SanitizeException;

        /** The body of a raw-text element or {@code script}, or the rest of the text after {@code plaintext}: no references. */
        void rawText(int from, int to, String element) throws SanitizeException;

        void startTag(Tag t) throws SanitizeException;

        void endTag(Tag t) throws SanitizeException;

        /** A comment; {@code [from, to)} is its body, without the opening and closing marks. */
        void comment(int from, int to) throws SanitizeException;

        /** {@code <!DOCTYPE ...>}: {@code [from, to)} is what follows {@code <!}, without the closing {@code >}. */
        void doctype(int from, int to) throws SanitizeException;

        /**
         * A bogus comment: {@code [from, to)} is its data without the opening ({@code <!}, {@code </} or {@code <}) and
         * the closing {@code >}; {@code opening} is how it began ({@code "<!"}, {@code "</"} or {@code "<"}, the last for {@code <?}).
         */
        void bogus(int from, int to, String opening) throws SanitizeException;

        /** {@code </>}: markup that a browser drops. Nothing to rewrite. */
        void ignored(int from, int to) throws SanitizeException;

        /**
         * A CDATA section in foreign content ({@code svg}, {@code math}): {@code [from, to)} is its text, without
         * {@code <![CDATA[} and {@code ]]>}. In HTML content it is a bogus comment, as the HTML Standard says.
         */
        default void cdata(int from, int to) throws SanitizeException {
            text(from, to);
        }

        /**
         * The body of a {@code style} or {@code script} element of foreign content (review M6-3-a F5, M6-3-b F1): a
         * browser reads it in the data state, so text, character references, CDATA sections and tags are what they are
         * anywhere else. {@code [from, to)} runs to the element's end tag outside CDATA sections ({@link #foreignParts}).
         */
        default void foreignBody(int from, int to, String element) throws SanitizeException {
            rawText(from, to, element);
        }

        /**
         * A tag whose effect on foreign content depends on the part of the HTML tree the tool does not track
         * ({@link ForeignTree}): the run ends with exit 6. {@code at} is where the tag starts.
         */
        default void unresolved(int at) throws SanitizeException {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_NO_RULE, 0, UNRESOLVED);
        }
    }

    /** The number {@code MARKUP_NO_RULE} logs for a tag whose effect on foreign content cannot be resolved. */
    public static final int UNRESOLVED = 8;

    private static final Set<String> RCDATA = Set.of("title", "textarea");
    private static final Set<String> RAWTEXT = Set.of("style", "xmp", "iframe", "noembed", "noframes");
    /** Tokenizes {@code s[from, to)} from the data state. */
    public static void run(CharSequence s, int from, int to, Sink sink) throws SanitizeException {
        int i = from;
        int textStart = from;
        ForeignTree tree = new ForeignTree();
        while (i < to) {
            if (s.charAt(i) != '<') {
                i++;
                continue;
            }
            int n = i + 1 < to ? s.charAt(i + 1) : -1;
            if (isAlpha(n)) {
                Tag t = tag(s, i, to, false);
                if (t == null) {
                    break;                                          // never closed: the rest is text
                }
                flush(sink, textStart, i);
                String name = t.name(s);
                Ns ns;
                try {
                    ns = tree.start(name, t.selfClosing(),
                            name.equals("font") && hasAnyAttr(s, t, "color", "face", "size"),
                            name.equals("annotation-xml") && htmlEncoding(s, t));
                } catch (ForeignTree.Unresolved u) {
                    sink.unresolved(i);
                    throw new IllegalStateException("unresolved foreign content was not refused");
                }
                t = t.in(ns);
                sink.startTag(t);
                i = t.end();
                textStart = i;
                boolean html = ns == Ns.HTML;
                if (!html) {
                    // Foreign content: no RCDATA and no raw text. A style or script element's body is read as a browser
                    // reads it (the data state), to its end tag outside CDATA sections; a self-closing one has none.
                    if ((name.equals("style") || name.equals("script")) && !t.selfClosing()) {
                        int end = foreignBodyEnd(s, i, to, name);
                        if (end > i) {
                            sink.foreignBody(i, end, name);
                        }
                        i = end;
                        textStart = i;
                    }
                } else if (RCDATA.contains(name) || RAWTEXT.contains(name) || name.equals("script")) {
                    int end = bodyEnd(s, i, to, name);
                    if (end > i) {
                        if (RCDATA.contains(name)) {
                            sink.rcdata(i, end, name);
                        } else {
                            sink.rawText(i, end, name);
                        }
                    }
                    i = end;
                    textStart = i;
                } else if (name.equals("plaintext")) {
                    if (to > i) {
                        sink.rawText(i, to, name);
                    }
                    i = to;
                    textStart = i;
                }
            } else if (n == '/') {
                int m = i + 2 < to ? s.charAt(i + 2) : -1;
                if (isAlpha(m)) {
                    Tag t = tag(s, i, to, true);
                    if (t == null) {
                        break;
                    }
                    flush(sink, textStart, i);
                    try {
                        t = t.in(tree.end(t.name(s)));
                    } catch (ForeignTree.Unresolved u) {
                        sink.unresolved(i);
                        throw new IllegalStateException("unresolved foreign content was not refused");
                    }
                    sink.endTag(t);
                    i = t.end();
                    textStart = i;
                } else if (m == '>') {
                    flush(sink, textStart, i);
                    sink.ignored(i, i + 3);
                    i += 3;
                    textStart = i;
                } else if (m == -1) {
                    break;                                          // "</" at the end: text
                } else {
                    i = bogus(s, sink, textStart, i, i + 2, to, "</");
                    textStart = i;
                }
            } else if (n == '!') {
                if (starts(s, i + 2, to, "--")) {
                    flush(sink, textStart, i);
                    i = comment(s, sink, i, to);
                    textStart = i;
                } else if (startsIgnoreCase(s, i + 2, to, "doctype")) {
                    flush(sink, textStart, i);
                    int gt = indexOf(s, '>', i + 2, to);
                    int end = gt < 0 ? to : gt;
                    sink.doctype(i + 2, end);
                    i = gt < 0 ? to : gt + 1;
                    textStart = i;
                } else if (tree.cdataAllowed() && starts(s, i + 2, to, "[CDATA[")) {
                    flush(sink, textStart, i);
                    int close = indexOf(s, "]]>", i + 9, to);
                    sink.cdata(i + 9, close < 0 ? to : close);
                    i = close < 0 ? to : close + 3;
                    textStart = i;
                } else {
                    i = bogus(s, sink, textStart, i, i + 2, to, "<!");
                    textStart = i;
                }
            } else if (n == '?') {
                i = bogus(s, sink, textStart, i, i + 1, to, "<");
                textStart = i;
            } else {
                i++;                                                // a '<' that starts nothing is text
            }
        }
        flush(sink, textStart, to);
    }

    private static boolean hasAnyAttr(CharSequence s, Tag t, String... names) {
        for (Attr a : t.attrs()) {
            String n = s.subSequence(a.nameFrom(), a.nameTo()).toString().toLowerCase(Locale.ROOT);
            for (String w : names) {
                if (n.equals(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@code annotation-xml} whose {@code encoding} says HTML: its children are HTML ([WHATWG] 13.2.6.5). */
    private static boolean htmlEncoding(CharSequence s, Tag t) {
        for (Attr a : t.attrs()) {
            String n = s.subSequence(a.nameFrom(), a.nameTo()).toString().toLowerCase(Locale.ROOT);
            if (n.equals("encoding") && a.hasValue()) {
                String v = s.subSequence(a.valueFrom(), a.valueTo()).toString().strip().toLowerCase(Locale.ROOT);
                return v.equals("text/html") || v.equals("application/xhtml+xml");
            }
        }
        return false;
    }

    private static void flush(Sink sink, int from, int to) throws SanitizeException {
        if (to > from) {
            sink.text(from, to);
        }
    }

    private static int bogus(CharSequence s, Sink sink, int textStart, int at, int bodyFrom, int to, String opening)
            throws SanitizeException {
        flush(sink, textStart, at);
        int gt = indexOf(s, '>', bodyFrom, to);
        sink.bogus(bodyFrom, gt < 0 ? to : gt, opening);
        return gt < 0 ? to : gt + 1;
    }

    /** A comment starting at {@code <!--} at {@code at}; returns the index after it. */
    private static int comment(CharSequence s, Sink sink, int at, int to) throws SanitizeException {
        int j = at + 4;
        if (j < to && s.charAt(j) == '>') {                         // <!-->
            sink.comment(j, j);
            return j + 1;
        }
        if (starts(s, j, to, "->")) {                               // <!--->
            sink.comment(j, j);
            return j + 2;
        }
        for (int k = j; k + 2 < to + 0; k++) {
            if (s.charAt(k) == '-' && s.charAt(k + 1) == '-') {
                if (s.charAt(k + 2) == '>') {
                    sink.comment(j, k);
                    return k + 3;
                }
                if (k + 3 < to && s.charAt(k + 2) == '!' && s.charAt(k + 3) == '>') {
                    sink.comment(j, k);
                    return k + 4;
                }
            }
        }
        sink.comment(j, to);                                        // never closed: runs to the end
        return to;
    }

    /**
     * Parses a tag at {@code start} ({@code <} or {@code </}); null when the text ends inside it. Attribute names run
     * to white space, {@code /}, {@code >} or {@code =} (a first {@code =} belongs to the name); values are quoted or
     * run to white space or {@code >}.
     */
    static Tag tag(CharSequence s, int start, int to, boolean end) {
        int j = start + (end ? 2 : 1);
        int nameFrom = j;
        while (j < to && !nameEnd(s.charAt(j))) {
            j++;
        }
        int nameTo = j;
        List<Attr> attrs = new ArrayList<>();
        boolean selfClosing = false;
        while (true) {
            while (j < to && (isSpace(s.charAt(j)) || (s.charAt(j) == '/' && !(j + 1 < to && s.charAt(j + 1) == '>')))) {
                j++;
            }
            if (j >= to) {
                return null;
            }
            char c = s.charAt(j);
            if (c == '>') {
                return new Tag(start, j + 1, nameFrom, nameTo, attrs, selfClosing, end, Ns.HTML);
            }
            if (c == '/') {                                         // "/>"
                selfClosing = true;
                j++;
                continue;
            }
            int an = j;
            j++;                                                    // the first character is part of the name, even "="
            while (j < to && !isSpace(s.charAt(j)) && s.charAt(j) != '/' && s.charAt(j) != '>' && s.charAt(j) != '=') {
                j++;
            }
            int anTo = j;
            int k = j;
            while (k < to && isSpace(s.charAt(k))) {
                k++;
            }
            if (k < to && s.charAt(k) == '=') {
                k++;
                while (k < to && isSpace(s.charAt(k))) {
                    k++;
                }
                if (k >= to) {
                    return null;
                }
                char q = s.charAt(k);
                if (q == '"' || q == '\'') {
                    int close = indexOf(s, q, k + 1, to);
                    if (close < 0) {
                        return null;
                    }
                    attrs.add(new Attr(an, anTo, k + 1, close, q));
                    j = close + 1;
                } else {
                    int v = k;
                    while (v < to && !isSpace(s.charAt(v)) && s.charAt(v) != '>') {
                        v++;
                    }
                    attrs.add(new Attr(an, anTo, k, v, '\0'));
                    j = v;
                }
            } else {
                attrs.add(new Attr(an, anTo, -1, -1, '\0'));
                j = anTo;
            }
        }
    }

    /**
     * Where the body of element {@code name} that starts at {@code from} ends: the start of its appropriate end tag, or
     * the end of the text. For {@code script} the escaped and double-escaped states decide.
     */
    static int bodyEnd(CharSequence s, int from, int to, String name) {
        if (!name.equals("script")) {
            for (int i = from; i + 1 < to; i++) {
                if (s.charAt(i) == '<' && s.charAt(i + 1) == '/' && endTagAt(s, i, to, name)) {
                    return i;
                }
            }
            return to;
        }
        int mode = 0;                                               // 0 script data, 1 escaped, 2 double escaped
        int i = from;
        while (i < to) {
            char c = s.charAt(i);
            if (c == '<') {
                if (mode == 0 && starts(s, i, to, "<!--")) {
                    mode = 1;
                    i += 4;
                    while (i < to && s.charAt(i) == '-') {
                        i++;
                    }
                    if (i < to && s.charAt(i) == '>') {
                        mode = 0;
                        i++;
                    }
                    continue;
                }
                if (i + 1 < to && s.charAt(i + 1) == '/') {
                    if (endTagAt(s, i, to, "script")) {
                        if (mode == 2) {
                            mode = 1;
                            i += 8;
                            continue;
                        }
                        return i;
                    }
                } else if (mode == 1 && startsIgnoreCase(s, i + 1, to, "script") && delimiter(s, i + 7, to)) {
                    mode = 2;
                    i += 7;
                    continue;
                }
                i++;
            } else if (c == '-' && mode != 0 && starts(s, i, to, "-->")) {
                mode = 0;
                i += 3;
            } else {
                i++;
            }
        }
        return to;
    }

    /**
     * Where the body of foreign element {@code name} ({@code style} or {@code script}) that starts at {@code from} ends,
     * as a browser reads it: the first {@code </name} outside a CDATA section, or the end of the text.
     */
    static int foreignBodyEnd(CharSequence s, int from, int to, String name) {
        int i = from;
        while (i + 1 < to) {
            if (s.charAt(i) == '<') {
                if (starts(s, i, to, "<![CDATA[")) {
                    int close = indexOf(s, "]]>", i + 9, to);
                    if (close < 0) {
                        return to;
                    }
                    i = close + 3;
                    continue;
                }
                if (s.charAt(i + 1) == '/' && endTagAt(s, i, to, name)) {
                    return i;
                }
            }
            i++;
        }
        return to;
    }

    /** One part of a foreign body: text (character references are decoded by a browser) or a CDATA section's text. */
    public record Part(int from, int to, boolean cdata) {
    }

    /**
     * The parts of the foreign body {@code s[from, to)} ({@link Sink#foreignBody}), or null when it holds markup a
     * browser would read as such (a tag, an end tag, a comment, a bogus comment, a processing instruction): only text
     * and CDATA sections are accepted there. A CDATA section's part is its text, without {@code <![CDATA[} and
     * {@code ]]>}.
     */
    public static List<Part> foreignParts(CharSequence s, int from, int to) {
        List<Part> parts = new ArrayList<>();
        int textStart = from;
        int i = from;
        while (i < to) {
            char c = s.charAt(i);
            if (c == '<' && i + 1 < to) {
                if (starts(s, i, to, "<![CDATA[")) {
                    if (i > textStart) {
                        parts.add(new Part(textStart, i, false));
                    }
                    int close = indexOf(s, "]]>", i + 9, to);
                    int end = close < 0 ? to : close;
                    parts.add(new Part(i + 9, end, true));
                    i = close < 0 ? to : close + 3;
                    textStart = i;
                    continue;
                }
                char n = s.charAt(i + 1);
                if (isAlpha(n) || n == '/' || n == '!' || n == '?') {
                    return null;
                }
            }
            i++;
        }
        if (to > textStart) {
            parts.add(new Part(textStart, to, false));
        }
        return parts;
    }

    /**
     * What a browser sees in the foreign body {@code s[from, to)} besides text, for the output check: {@code K} for a
     * CDATA section, {@code T} for markup (a tag, an end tag, a comment, a declaration or instruction), {@code &} for a
     * character reference that could be one ({@code &} followed by a letter, a digit or {@code #}) outside CDATA.
     */
    public static String foreignSkeleton(CharSequence s, int from, int to) {
        StringBuilder b = new StringBuilder();
        int i = from;
        while (i < to) {
            char c = s.charAt(i);
            if (c == '<' && starts(s, i, to, "<![CDATA[")) {
                int close = indexOf(s, "]]>", i + 9, to);
                b.append(close < 0 ? "K" : "Kk");
                i = close < 0 ? to : close + 3;
                continue;
            }
            if (c == '<' && i + 1 < to) {
                char n = s.charAt(i + 1);
                if (isAlpha(n) || n == '/' || n == '!' || n == '?') {
                    b.append('T');
                }
            } else if (c == '&' && i + 1 < to) {
                char n = s.charAt(i + 1);
                if (isAlpha(n) || (n >= '0' && n <= '9') || n == '#') {
                    b.append('&');
                }
            }
            i++;
        }
        return b.toString();
    }

    /** {@code </name} followed by white space, {@code /} or {@code >}, in any case, at {@code at}. */
    private static boolean endTagAt(CharSequence s, int at, int to, String name) {
        int e = at + 2 + name.length();
        if (e > to || !startsIgnoreCase(s, at + 2, to, name)) {
            return false;
        }
        return delimiter(s, e, to);
    }

    private static boolean delimiter(CharSequence s, int at, int to) {
        return at < to && (isSpace(s.charAt(at)) || s.charAt(at) == '/' || s.charAt(at) == '>');
    }

    static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r';
    }

    private static boolean nameEnd(char c) {
        return isSpace(c) || c == '/' || c == '>';
    }

    private static boolean isAlpha(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean starts(CharSequence s, int at, int to, String what) {
        if (at < 0 || at + what.length() > to) {
            return false;
        }
        for (int k = 0; k < what.length(); k++) {
            if (s.charAt(at + k) != what.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsIgnoreCase(CharSequence s, int at, int to, String what) {
        if (at < 0 || at + what.length() > to) {
            return false;
        }
        for (int k = 0; k < what.length(); k++) {
            char c = s.charAt(at + k);
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + 32);
            }
            if (c != what.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(CharSequence s, String what, int from, int to) {
        for (int i = from; i + what.length() <= to; i++) {
            if (starts(s, i, to, what)) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOf(CharSequence s, char c, int from, int to) {
        for (int i = from; i < to; i++) {
            if (s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }
}

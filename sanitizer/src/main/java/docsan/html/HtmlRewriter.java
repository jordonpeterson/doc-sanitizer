package docsan.html;

import docsan.container.HandlerContext;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.rules.RuleVisitor;
import docsan.scramble.ScrambleEngine;
import docsan.text.ByteText;
import docsan.text.TextCodec;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rewrites one HTML document (PLAN.md 3d; work item M6-1): the lossless tokenizer finds the spans, and only value
 * spans change. Text nodes, the bodies of {@code title} and {@code textarea}, raw-text bodies other than script and
 * style, comment bodies and the values of {@code TEXT}-class attributes are scrambled unit by unit by the run's one
 * engine; character references in text and attribute values are decoded first, so a word written partly as references
 * is one unit, and a reference that decodes to a letter or digit is written back as a numeric reference of the same
 * radix. Markup, white space, quoting, kept values, references to anything else and the bytes of invalid items stay as
 * they were, so any parser sees the same structure in input and output.
 *
 * <p>M6-2 adds what the value of an attribute can be besides text ({@link HtmlUrls}, {@link AttrPolicy}): URLs,
 * {@code srcset}, {@code meta refresh} and {@code base} go to the shared {@link docsan.url.UrlRewriter}; names
 * ({@code id}, {@code class}, {@code name}, {@code for}, ...) are scrambled by the one engine, so a fragment, a label,
 * a script string and a selector that name the same thing still do; script bodies, JSON-LD and {@code on*} handlers are
 * scrambled as text, keywords included (PLAN.md 3d); a {@code srcdoc} is decoded, sanitized as a document of its own
 * (depth at most {@link #MAX_SRCDOC_DEPTH}) and written back as an attribute value; token lists keep the tokens of a
 * closed vocabulary.
 *
 * <p>Default-deny. An element or attribute name that {@link AttrPolicy} does not list cannot be rewritten and ends the
 * run with exit 6; a construct of a later item (style bodies and attributes, namespace declarations, {@code data:} URLs)
 * ends it with exit 70, never with a stopgap scramble. A text that is not markup but looks like it (a tag inside a
 * raw-text or RCDATA body, which a parser that does not know the element reads as markup) is refused with exit 6.
 *
 * <p>Two checks run before the output is returned: it decodes, in the input's encoding, to exactly the text that was
 * written, and its markup (tags with their attribute values removed, and the kind and order of everything else)
 * hashes to the input's. A failure is exit 70 and no output.
 */
final class HtmlRewriter {
    /** What a log number says the refused thing is ({@code MARKUP_NO_RULE}, {@code MARKUP_FOREIGN_NAME}). */
    static final int ELEMENT = 1;
    static final int ATTRIBUTE = 2;
    static final int MARKUP_IN_BODY = 7;

    private static final int MAX_CONDITIONAL_DEPTH = 8;
    /** How many documents may sit inside each other's {@code srcdoc} (PLAN.md 3d); one more is exit 8. */
    static final int MAX_SRCDOC_DEPTH = 8;

    private final HandlerContext ctx;
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final AttrPolicy policy = AttrPolicy.standard();
    private final HtmlUrls urls;
    private final int partIndex;
    private final Set<String> names = new HashSet<>();

    HtmlRewriter(HandlerContext ctx) {
        this.ctx = ctx;
        this.engine = ctx.engine();
        this.kept = ctx.kept();
        this.urls = new HtmlUrls(ctx.engine(), ctx.kept());
        this.partIndex = RuleVisitor.policy(ctx).partIndex();
    }

    /** The sanitized bytes of {@code data}, a document in HTML. */
    byte[] rewrite(byte[] data) throws SanitizeException {
        ByteText t = HtmlEncoding.decode(data);
        String s = t.text();
        engine.revokeAllowlistWithinDenied(s);
        Writer w = new Writer(t, s);
        Pass pass = new Pass(s, w, 0);
        HtmlTokenizer.run(s, 0, s.length(), pass);
        w.finish();
        byte[] result = w.toByteArray();
        String expected = w.expected();

        TextCodec.Encoding enc = t.encoding();
        ByteText back = TextCodec.decode(result, enc);
        if (!back.text().equals(expected) || back.bomLength() != t.bomLength()) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 1);
        }
        Pass again = new Pass(expected, null, 0);
        HtmlTokenizer.run(expected, 0, expected.length(), again);
        if (!java.util.Arrays.equals(pass.digest(), again.digest())) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 2);
        }
        return result;
    }

    // ---- the output ------------------------------------------------------------------------------------------------

    /**
     * Builds the output: the original bytes of every character that was not replaced, the encoding of every replacement.
     * Characters are positions in the text; each is one item of the {@link ByteText}, so the bytes of a stretch are
     * found by counting code points.
     */
    private final class Writer {
        private final ByteText t;
        private final String s;
        private final byte[] raw;
        private final ByteArrayOutputStream bytes;
        private final StringBuilder expected;
        private final TextCodec.Strict strict;
        private int copied;
        private int cursorChar;
        private int cursorItem;

        /** A writer that builds a text and no bytes: the document inside a {@code srcdoc}. */
        Writer(String s) {
            this.t = null;
            this.s = s;
            this.raw = null;
            this.bytes = null;
            this.expected = new StringBuilder(s.length() + 64);
            this.strict = null;
        }

        Writer(ByteText t, String s) {
            this.t = t;
            this.s = s;
            this.raw = t.bytes();
            this.bytes = new ByteArrayOutputStream(raw.length + 64);
            this.expected = new StringBuilder(s.length() + 64);
            this.strict = t.encoding().form() == TextCodec.Form.LEGACY ? new TextCodec.Strict(t.encoding().charset()) : null;
            bytes.write(raw, 0, t.bomLength());
        }

        /** Replaces {@code s[from, to)} by {@code text}; calls come in order and do not overlap. */
        void replace(int from, int to, CharSequence text) throws SanitizeException {
            copyUntil(from);
            expected.append(text);
            if (t != null) {
                encode(text);
            }
            copied = to;
            if (t != null) {
                skipTo(to);
            }
        }

        private void skipTo(int pos) {
            cursorItem += s.codePointCount(cursorChar, pos);
            cursorChar = pos;
        }

        private void copyUntil(int pos) {
            if (pos <= copied) {
                return;
            }
            if (t != null) {
                int a = cursorItem + s.codePointCount(cursorChar, copied);
                int b = a + s.codePointCount(copied, pos);
                if (b > a) {
                    int from = t.byteStart(a);
                    bytes.write(raw, from, t.byteEnd(b - 1) - from);
                }
                cursorItem = b;
                cursorChar = pos;
            }
            expected.append(s, copied, pos);
            copied = pos;
        }

        void finish() {
            copyUntil(s.length());
        }

        private void encode(CharSequence text) throws SanitizeException {
            switch (t.encoding().form()) {
                case UTF_8, UTF_8_HIGH_BYTES_OPAQUE -> bytes.writeBytes(text.toString().getBytes(StandardCharsets.UTF_8));
                case UTF_16LE -> bytes.writeBytes(text.toString().getBytes(StandardCharsets.UTF_16LE));
                case UTF_16BE -> bytes.writeBytes(text.toString().getBytes(StandardCharsets.UTF_16BE));
                case LEGACY -> {
                    for (int i = 0; i < text.length(); ) {
                        int cp = Character.codePointAt(text, i);
                        i += Character.charCount(cp);
                        byte[] b = strict.encode(cp);
                        if (b == null) {
                            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.TEXT_UNENCODABLE, cp);
                        }
                        bytes.writeBytes(b);
                    }
                }
                default -> throw new IllegalStateException();
            }
        }

        byte[] toByteArray() {
            return bytes.toByteArray();
        }

        String expected() {
            return expected.toString();
        }
    }

    // ---- the pass --------------------------------------------------------------------------------------------------

    /**
     * One walk over a text. With a writer it rewrites; without one it only measures the markup (the output check).
     * Both walks hash the same events, so the hashes are equal exactly when the markup is.
     */
    private final class Pass implements HtmlTokenizer.Sink {
        private final String s;
        private final Writer w;
        private final MessageDigest md;
        private final int level;
        private int depth;
        private int events;

        /** {@code level}: 0 for the page, 1 for a document inside a {@code srcdoc}, 2 for one inside that, ... */
        Pass(String s, Writer w, int level) {
            this.s = s;
            this.w = w;
            this.level = level;
            try {
                this.md = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 missing", e);
            }
        }

        byte[] digest() {
            return md.digest();
        }

        private void mark(String what) throws SanitizeException {
            md.update(what.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            if ((++events & 0x3FF) == 0) {
                ctx.budget().tick();
            }
        }

        @Override
        public void text(int from, int to) throws SanitizeException {
            mark("x");
            if (w != null) {
                value(from, to, true, false, depth > 0);
            }
        }

        @Override
        public void rcdata(int from, int to, String element) throws SanitizeException {
            mark("r" + element);
            if (w != null) {
                markupFree(from, to);
                value(from, to, true, false, depth > 0);
            }
        }

        @Override
        public void rawText(int from, int to, String element) throws SanitizeException {
            mark("w" + element);
            if (w == null) {
                return;
            }
            if (element.equals("script")) {
                // PLAN.md 3d: the whole body is scrambled as text, keywords included (CONTRACT C7); JSON-LD, import maps
                // and any other data block the same. Script data has no character references. A scramble that made the
                // body end earlier or later would change the markup: the output check ends the run with exit 70.
                value(from, to, false, false);
                return;
            }
            if (element.equals("style")) {
                if (!blank(from, to)) {
                    throw notBuilt(AttrPolicy.Cls.STYLE);
                }
                return;
            }
            markupFree(from, to);
            value(from, to, false, false);
        }

        @Override
        public void startTag(HtmlTokenizer.Tag t) throws SanitizeException {
            tag(t);
        }

        @Override
        public void endTag(HtmlTokenizer.Tag t) throws SanitizeException {
            tag(t);
        }

        private void tag(HtmlTokenizer.Tag t) throws SanitizeException {
            mark((t.endTag() ? "E" : "S") + masked(t));
            if (w == null) {
                return;
            }
            String name = t.name(s);
            if (!policy.element(name) && !(depth > 0 && policy.office(name))) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_FOREIGN_NAME, partIndex, ELEMENT);
            }
            note(name);
            for (HtmlTokenizer.Attr a : t.attrs()) {
                attribute(name, t, a);
            }
        }

        /** The tag's text without its attribute values: what the output check compares. */
        private String masked(HtmlTokenizer.Tag t) {
            StringBuilder b = new StringBuilder(t.end() - t.start());
            int at = t.start();
            for (HtmlTokenizer.Attr a : t.attrs()) {
                if (a.hasValue()) {
                    b.append(s, at, a.valueFrom());
                    at = a.valueTo();
                }
            }
            return b.append(s, at, t.end()).toString();
        }

        private void note(String name) {
            if (names.add(name)) {
                kept.keep(name);
            }
        }

        private void attribute(String element, HtmlTokenizer.Tag t, HtmlTokenizer.Attr a) throws SanitizeException {
            String name = s.substring(a.nameFrom(), a.nameTo()).toLowerCase(Locale.ROOT);
            AttrPolicy.Rule r = policy.rule(element, name);
            if (r == null) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_FOREIGN_NAME, partIndex, ATTRIBUTE);
            }
            note(name);
            if (!a.hasValue() || a.valueTo() == a.valueFrom()) {
                return;
            }
            if (!r.cls().built()) {
                throw notBuilt(r.cls());
            }
            boolean respell = a.quote() == '\0' || depth > 0;
            String decoded = CharRefs.decode(s, a.valueFrom(), a.valueTo(), true);
            switch (r.cls()) {
                case TEXT, NAME, SCRIPT -> value(a.valueFrom(), a.valueTo(), true, true, respell);
                case META_CONTENT -> {
                    String equiv = element.equals("meta") ? httpEquiv(t) : null;
                    if ("content-type".equals(equiv) && AttrPolicy.contentType(decoded)) {
                        kept(a, decoded, "html.META_CONTENT");
                    } else if ("refresh".equals(equiv)) {
                        rewritten(a, decoded, urls.refresh(decoded), respell);
                    } else {
                        value(a.valueFrom(), a.valueTo(), true, true, respell);
                    }
                }
                case URL -> rewritten(a, decoded, urls.url(decoded), respell);
                case URLS -> rewritten(a, decoded, urls.urls(decoded), respell);
                case SRCSET -> rewritten(a, decoded, urls.srcset(decoded), respell);
                case ENUMS -> rewritten(a, decoded, tokens(r, decoded), respell);
                case DOCUMENT -> rewritten(a, decoded, fragment(decoded, level + 1), respell);
                default -> {
                    if (policy.keeps(r, name, decoded)) {
                        kept(a, decoded, "html." + r.cls());
                    } else {
                        value(a.valueFrom(), a.valueTo(), true, true, respell);
                    }
                }
            }
        }

        /** A value kept as it is: written as the characters it decodes to when it was spelled with references. */
        private void kept(HtmlTokenizer.Attr a, String decoded, String kind) throws SanitizeException {
            kept.keep(decoded, kind);
            if (hasAmp(a.valueFrom(), a.valueTo())) {
                w.replace(a.valueFrom(), a.valueTo(), encodeAttribute(decoded, a.quote()));
            }
        }

        /**
         * Writes {@code out}, the new decoded value of attribute {@code a} whose decoded value was {@code decoded}, as the
         * attribute's value; null means "scramble it as text". A value whose source holds an invalid byte (shown as U+FFFD; a
         * reference that decodes to it does not count: it is written as {@code &#65533;}) is
         * scrambled in place as text instead: the bytes must come back as they were, and a rewritten URL cannot promise
         * that.
         */
        private void rewritten(HtmlTokenizer.Attr a, String decoded, String out, boolean respell)
                throws SanitizeException {
            int opaque = s.indexOf('\uFFFD', a.valueFrom());
            if (out == null || (opaque >= 0 && opaque < a.valueTo())) {
                value(a.valueFrom(), a.valueTo(), true, true, respell);
            } else if (!out.equals(decoded) || hasAmp(a.valueFrom(), a.valueTo())) {
                // A value with a reference in it is written whole, so no reference keeps the spelling it had.
                w.replace(a.valueFrom(), a.valueTo(), encodeAttribute(out, a.quote()));
            }
        }

        /** A list of tokens: each on the attribute's vocabulary is kept, every other one is scrambled as text. */
        private String tokens(AttrPolicy.Rule r, String v) {
            StringBuilder b = new StringBuilder(v.length());
            int i = 0;
            while (i < v.length()) {
                int j = i;
                while (j < v.length() && HtmlTokenizer.isSpace(v.charAt(j))) {
                    j++;
                }
                b.append(v, i, j);
                int k = j;
                while (k < v.length() && !HtmlTokenizer.isSpace(v.charAt(k))) {
                    k++;
                }
                if (k > j) {
                    String tok = v.substring(j, k);
                    if (policy.inVocabulary(r, tok)) {
                        kept.keep(tok, "html.ENUMS");
                        b.append(tok);
                    } else {
                        b.append(engine.text(tok));
                    }
                }
                i = k;
            }
            return b.toString();
        }

        private HtmlTokenizer.Tag equivTag;
        private String equiv;

        /** {@code http-equiv} of {@code t}, looked up once per tag (a tag with many {@code content} attributes). */
        private String httpEquiv(HtmlTokenizer.Tag t) {
            if (equivTag != t) {
                equivTag = t;
                equiv = sibling(t, "http-equiv");
            }
            return equiv;
        }

        /** The decoded, lower-case value of attribute {@code name} of {@code t}, or null. */
        private String sibling(HtmlTokenizer.Tag t, String name) {
            for (HtmlTokenizer.Attr a : t.attrs()) {
                if (a.hasValue() && s.substring(a.nameFrom(), a.nameTo()).equalsIgnoreCase(name)) {
                    return CharRefs.decode(s, a.valueFrom(), a.valueTo(), true).strip().toLowerCase(Locale.ROOT);
                }
            }
            return null;
        }

        @Override
        public void comment(int from, int to) throws SanitizeException {
            Conditional.Split sp = depth < MAX_CONDITIONAL_DEPTH ? Conditional.split(s, from, to) : null;
            if (sp == null) {
                mark("c");
                if (w != null) {
                    value(from, to, false, false);
                }
                return;
            }
            mark("C");
            if (w != null) {
                kept.keep(s.substring(from, sp.innerFrom()));
                kept.keep(s.substring(sp.innerTo(), to));
            }
            depth++;
            HtmlTokenizer.run(s, sp.innerFrom(), sp.innerTo(), this);
            depth--;
            mark("c");
        }

        @Override
        public void doctype(int from, int to) throws SanitizeException {
            mark("d");
            if (w == null) {
                return;
            }
            String body = s.substring(from, to);
            if (Conditional.knownDoctype(body)) {
                kept.keep(body);
            } else {
                kept.keep(body.substring(0, "doctype".length()));
                value(from + "doctype".length(), to, false, false);
            }
        }

        @Override
        public void bogus(int from, int to, String opening) throws SanitizeException {
            mark("b" + opening);
            if (w == null) {
                return;
            }
            String body = s.substring(from, to);
            if ((opening.equals("<!") && Conditional.downlevel(body))
                    || (opening.equals("<") && Conditional.xmlDeclaration(body))) {
                kept.keep(body);
                return;
            }
            value(from, to, false, false);
        }

        @Override
        public void ignored(int from, int to) throws SanitizeException {
            mark("i");
        }

        // ---- values --------------------------------------------------------------------------------------------------

        private boolean blank(int from, int to) {
            for (int i = from; i < to; i++) {
                if (!HtmlTokenizer.isSpace(s.charAt(i))) {
                    return false;
                }
            }
            return true;
        }

        /** A raw-text or RCDATA body that a parser unaware of the element would read as markup is refused. */
        private void markupFree(int from, int to) throws SanitizeException {
            for (int i = from; i + 1 < to; i++) {
                if (s.charAt(i) == '<') {
                    char n = s.charAt(i + 1);
                    if ((n >= 'a' && n <= 'z') || (n >= 'A' && n <= 'Z') || n == '/' || n == '!' || n == '?') {
                        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_NO_RULE, partIndex,
                                MARKUP_IN_BODY);
                    }
                }
            }
        }

        /**
         * Scrambles the value {@code s[from, to)}. With {@code refs}, character references are decoded first and written
         * back as numeric references where a letter or digit they stand for changed ({@code attribute}: the attribute
         * rule applies). A literal ampersand is written as {@code &amp;} where the scrambled text next to it would
         * otherwise read as a reference it did not read as before.
         */
        private void value(int from, int to, boolean refs, boolean attribute) throws SanitizeException {
            value(from, to, refs, attribute, false);
        }

        /**
         * {@code respell}: the value is read raw somewhere (an unquoted attribute value, markup inside a conditional
         * comment), so a reference kept as it was would leave its name in the output as a word of the input: every
         * reference is written as a numeric one.
         */
        private void value(int from, int to, boolean refs, boolean attribute, boolean respellHere)
                throws SanitizeException {
            if (to <= from || !candidate(from, to)) {
                return;
            }
            // Inside a srcdoc the whole text is written once more as an attribute value: no reference may keep its name.
            boolean respell = respellHere || level > 0;
            if (!refs || !hasAmp(from, to)) {
                plain(from, to);
                return;
            }
            List<CharRefs.Piece> pieces = CharRefs.pieces(s, from, to, attribute);
            StringBuilder dec = new StringBuilder(to - from);
            for (CharRefs.Piece p : pieces) {
                if (p.ref() == null) {
                    dec.append(s, p.start(), p.end());
                } else {
                    dec.append(p.ref().value());
                }
            }
            String d = dec.toString();
            String sc = engine.text(d);
            int[] before = d.codePoints().toArray();
            int[] after = sc.codePoints().toArray();
            if (before.length != after.length) {
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 3);
            }
            List<Edit> edits = new ArrayList<>();
            int pos = 0;
            for (CharRefs.Piece p : pieces) {
                if (p.ref() == null) {
                    if (before[pos] != after[pos]) {
                        edits.add(new Edit(p.start(), p.end(), new String(Character.toChars(after[pos]))));
                    }
                    pos++;
                } else {
                    int n = p.ref().value().codePointCount(0, p.ref().value().length());
                    boolean changed = false;
                    for (int k = 0; k < n; k++) {
                        changed |= before[pos + k] != after[pos + k];
                    }
                    boolean semicolon = s.charAt(p.end() - 1) == ';';
                    String canonical = !changed && p.ref().form().numeric() ? canonical(p, before, pos, n) : null;
                    if (canonical != null) {
                        // Review M6-2-a F1: the digits of an impossible, remapped or zero-padded reference are the
                        // author's; the character it stands for is written in its one spelling.
                        edits.add(new Edit(p.start(), p.end(), canonical));
                    } else if (changed) {
                        StringBuilder b = new StringBuilder();
                        for (int k = 0; k < n; k++) {
                            b.append(CharRefs.numericRef(after[pos + k], p.ref().form()));
                        }
                        edits.add(new Edit(p.start(), p.end(), b.toString()));
                    } else if (!semicolon || respell || rawLine(p.start()) || !p.ref().form().numeric()) {
                        // A named reference is always written numerically (review M6-2-b 1): any reading of the raw
                        // text (a percent-decoding layer, say, as soon as a %XX stands anywhere in the output) sees
                        // its name as a word of the input.
                        // A reference that is read raw (no semicolon, an unquoted value, a comment, text before the
                        // first tag of a line) would leave its spelling in the output as a word of the input.
                        StringBuilder b = new StringBuilder();
                        if (n == 0) {
                            b.append(s, p.start(), p.end()).append(semicolon ? "" : ";");
                        } else if (!semicolon && !respell && p.ref().form().numeric()) {
                            b.append(s, p.start(), p.end()).append(';');
                        } else {
                            CharRefs.Form form = p.ref().form();
                            if (semicolon && form.numeric()) {
                                form = form == CharRefs.Form.DECIMAL ? CharRefs.Form.HEX_LOWER : CharRefs.Form.DECIMAL;
                            }
                            for (int k = 0; k < n; k++) {
                                b.append(CharRefs.numericRef(after[pos + k], form));
                            }
                        }
                        edits.add(new Edit(p.start(), p.end(), b.toString()));
                    }
                    pos += n;
                }
            }
            if (!reads(from, to, edits, sc, attribute)) {
                // A literal ampersand now starts a reference: write every unchanged one as a reference to itself.
                Set<Integer> changedAt = new HashSet<>();
                for (Edit e : edits) {
                    changedAt.add(e.start);
                }
                for (CharRefs.Piece p : pieces) {
                    if (p.ref() == null && s.charAt(p.start()) == '&' && !changedAt.contains(p.start())) {
                        edits.add(new Edit(p.start(), p.end(), "&amp;"));
                    }
                }
                edits.sort((x, y) -> Integer.compare(x.start, y.start));
                if (!reads(from, to, edits, sc, attribute)) {
                    throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 4);
                }
            }
            for (Edit e : edits) {
                w.replace(e.start, e.end, e.text);
            }
        }

        /**
         * The one spelling of the numeric reference {@code p} (decoded characters {@code before[pos..pos+n)}), or null
         * when it is written that way already: {@code &#N;} or {@code &#xN;} with no leading zero, the case of its own
         * form, for a code point it decodes to as written. A value that is no scalar value (above U+10FFFF, a
         * surrogate, zero), a Windows-1252 remap (C1) or a removed control is written in decimal as what it decodes to
         * ({@code &#65533;} for the impossible ones), or as its own number for a removed control, so the digits of the
         * author's spelling never stay.
         */
        private String canonical(CharRefs.Piece p, int[] before, int pos, int n) {
            long v = 0;
            int i = p.start() + 2;
            boolean hex = s.charAt(i) == 'x' || s.charAt(i) == 'X';
            for (i += hex ? 1 : 0; i < p.end() && s.charAt(i) != ';'; i++) {
                v = v > 0x10FFFF ? v : v * (hex ? 16 : 10) + Character.digit(s.charAt(i), 16);
            }
            boolean plain = n == 1 && v >= 1 && v <= 0x10FFFF && before[pos] == v && !(v >= 0x80 && v <= 0x9F);
            if (plain) {
                String c = CharRefs.numericRef((int) v, p.ref().form());
                return c.equals(s.substring(p.start(), p.end())) ? null : c;
            }
            if (n == 0) {
                return "&#" + v + ";";
            }
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < n; k++) {
                b.append("&#").append(before[pos + k]).append(';');
            }
            return b.toString();
        }

        private int scanned;
        private boolean lineHasTag;

        /**
         * Whether the self-check and the gate read position {@code at} raw: no {@code <} came before it on its line
         * (review M6-1 item 4). {@link docsan.leak.MarkupReading} decodes references only after the first tag of a
         * line, so text that starts a line, or a value on the continuation line of a tag, keeps its reference
         * spellings as words. The positions come in document order; one forward scan serves the whole page.
         */
        private boolean rawLine(int at) {
            if (at < scanned) {
                scanned = 0;
                lineHasTag = false;
            }
            for (; scanned < at; scanned++) {
                char c = s.charAt(scanned);
                if (c == '\n' || c == '\r') {
                    lineHasTag = false;
                } else if (c == '<') {
                    lineHasTag = true;
                }
            }
            return !lineHasTag;
        }

        /** Whether the value as it would be written reads, decoded, as {@code expected}. */
        private boolean reads(int from, int to, List<Edit> edits, String expected, boolean attribute) {
            StringBuilder b = new StringBuilder(to - from + 16);
            int at = from;
            for (Edit e : edits) {
                b.append(s, at, e.start).append(e.text);
                at = e.end;
            }
            b.append(s, at, to);
            return CharRefs.decode(b, 0, b.length(), attribute).equals(expected);
        }

        /** Whether {@code s[from, to)} holds an ampersand; never reads past {@code to} (review M6-1 item 5). */
        private boolean hasAmp(int from, int to) {
            for (int i = from; i < to; i++) {
                if (s.charAt(i) == '&') {
                    return true;
                }
            }
            return false;
        }

        /** No reference in the value: scramble it and write only the stretches that changed. */
        private void plain(int from, int to) throws SanitizeException {
            String d = s.substring(from, to);
            String sc = engine.text(d);
            int i = 0;
            int j = 0;
            while (i < d.length()) {
                if (j >= sc.length()) {
                    throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 3);
                }
                int a = d.codePointAt(i);
                int b = sc.codePointAt(j);
                if (a == b) {
                    i += Character.charCount(a);
                    j += Character.charCount(b);
                    continue;
                }
                int is = i;
                int js = j;
                while (i < d.length() && j < sc.length() && d.codePointAt(i) != sc.codePointAt(j)) {
                    i += Character.charCount(d.codePointAt(i));
                    j += Character.charCount(sc.codePointAt(j));
                }
                w.replace(from + is, from + i, sc.substring(js, j));
            }
            if (j != sc.length()) {
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 3);
            }
        }

        /** Whether a value can hold a unit at all: a letter or digit, or a character outside ASCII, or a reference. */
        private boolean candidate(int from, int to) {
            for (int i = from; i < to; i++) {
                char c = s.charAt(i);
                if (c >= 0x80 || Character.isLetterOrDigit(c) || c == '&') {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The attribute value {@code v} written for a value quoted with {@code quote} ({@code \0}: unquoted): the characters
     * that would end it or start a reference, and the angle brackets, as numeric references. Numeric, never named: a name
     * such as {@code amp} read raw would be a word of the input.
     */
    static String encodeAttribute(String v, char quote) {
        StringBuilder b = new StringBuilder(v.length() + 16);
        for (int i = 0; i < v.length(); ) {
            int cp = v.codePointAt(i);
            i += Character.charCount(cp);
            boolean escape = cp == '&' || cp == '<' || cp == '>' || cp == 0xFFFD || (quote != '\0' && cp == quote)
                    || (quote == '\0' && (cp == '"' || cp == '\'' || cp == '=' || cp == '`' || cp <= ' '));
            if (escape) {
                b.append("&#").append(cp).append(';');
            } else {
                b.appendCodePoint(cp);
            }
        }
        return b.toString();
    }

    /**
     * The document inside a {@code srcdoc} attribute (PLAN.md 3d, {@code html/H18}): sanitized as an HTML document of its
     * own, with the same rules and the same engine, so its words map as the page's do. {@code level} counts the documents
     * inside each other, the page being 0; more than {@link #MAX_SRCDOC_DEPTH} is exit 8.
     */
    private String fragment(String html, int level) throws SanitizeException {
        if (level > MAX_SRCDOC_DEPTH) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_NESTING, level);
        }
        engine.revokeAllowlistWithinDenied(html);
        Writer w = new Writer(html);
        Pass pass = new Pass(html, w, level);
        HtmlTokenizer.run(html, 0, html.length(), pass);
        w.finish();
        String out = w.expected();
        Pass again = new Pass(out, null, level);
        HtmlTokenizer.run(out, 0, out.length(), again);
        if (!Arrays.equals(pass.digest(), again.digest())) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.HTML_OUTPUT_CHECK, 5);
        }
        return out;
    }

    private record Edit(int start, int end, String text) {
    }

    private static SanitizeException notBuilt(AttrPolicy.Cls c) {
        return new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.RULE_KIND_NOT_BUILT, 100 + c.ordinal());
    }
}

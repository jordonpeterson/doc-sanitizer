package docsan.url;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.image.ImageFormat;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.ScrambleEngine;
import docsan.text.ByteText;
import docsan.text.EncodingDetector;
import docsan.text.TextCodec;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A {@code data:} URL (RFC 2397; WHATWG Fetch, "data: URL processor"; PLAN.md 3h; work item M6-4): always decoded,
 * sanitized by its media type, and encoded again in the form it had. Nothing of the original payload is copied.
 *
 * <p><b>Reading.</b> The value is read as a browser reads it: ASCII tab and newlines removed, the ends stripped, the
 * fragment (after the first {@code #}) set apart. The header (up to the first comma) is the media type with an optional
 * {@code ;base64} marker at its end; the body is percent-decoded to bytes, then, with the marker, base64-decoded
 * (ASCII white space inside it ignored). A body with a {@code %} not followed by two hexadecimal digits, base64 that is
 * not valid, or a URL with no comma is exit 5 ({@link LogCode#DATA_URI_INVALID}); nothing is salvaged.
 *
 * <p><b>Media type.</b> Only a closed list of types is accepted ({@link #TYPES}, from the IANA media-type registry and
 * the names Windows and Office write for the same formats); the type is written as it was spelled. Any other
 * {@code text/} subtype is text, with its subtype scrambled. Every other type, or a media type that does not parse, is
 * exit 6 ({@link LogCode#DATA_URI_UNSUPPORTED}). Parameters: a {@code charset} whose value is a known encoding label is
 * kept; any other value of any parameter is scrambled as text; a parameter name is kept only when it is
 * {@code charset}, {@code name} or {@code filename} (RFC 2045, RFC 2183), otherwise it is scrambled too. With no media
 * type the payload is {@code text/plain}; with no charset it must be ASCII or UTF-8 (the US-ASCII default of RFC 2397
 * cannot hold anything else, and the tool does not guess).
 *
 * <p><b>Payload by kind.</b> Text ({@code text/*}, JSON, JavaScript) is decoded in its charset strictly (an invalid
 * byte is exit 5), scrambled by the run's one engine and written back in the same charset (a character the charset
 * cannot hold is exit 6); a style sheet is rewritten by the caller's CSS rewriter; HTML, XML, images and archives go to
 * the caller ({@link Payloads}): the HTML and XML handlers read the encoding from the bytes, so a declared charset that
 * disagrees with them is exit 3 ({@link LogCode#TYPE_HTML_ENCODING_CONFLICT}). Each payload is one nesting level
 * ({@link Budget#enter}) and its decoded size is counted ({@link Budget#decoded}); a {@code data:} URL inside a payload
 * is handled by the same code one level down.
 *
 * <p><b>Writing.</b> Percent form: a byte is escaped when bytes of its class were escaped in the input (ASCII letters
 * are one class, digits another, every other ASCII character its own class, every byte from 0x80 one class), when it
 * cannot stand in a URL ({@code %}, {@code #}, controls, a final space), or when it is from 0x80 and the input did not
 * write such characters raw in UTF-8; the input's hexadecimal case is kept. Base64 form: the input's alphabet
 * (standard or URL-safe), padding and line wrapping (the first run of white space after the first line's length,
 * repeated), with the percent rule above applied to the base64 characters. The scheme and the marker keep their
 * spelling; a fragment is scrambled as text.
 */
public final class DataUri {
    /** What a payload is handled as. */
    public enum Kind { TEXT, CSS, HTML, XML, IMAGE, ARCHIVE }

    /** What the caller sanitizes: everything but plain text. */
    public interface Payloads {
        /** A style sheet, decoded; {@code encodable}: what the payload's charset can hold raw. */
        String css(String sheet, IntPredicate encodable) throws SanitizeException;

        /** An HTML document: its bytes in, its sanitized bytes out, in the encoding it was read in. */
        byte[] html(byte[] payload) throws SanitizeException;

        /** An XML document, as an archive's XML member is sanitized. */
        byte[] xml(byte[] payload) throws SanitizeException;

        /** An image whose type names {@code format}: a placeholder (PLAN.md 3g). */
        byte[] image(byte[] payload, ImageFormat format) throws SanitizeException;

        /** A zip: sanitized by the container handler. */
        byte[] archive(byte[] payload) throws SanitizeException;
    }

    /** Payloads of no kind but text: every other kind is exit 6. For callers with no document around them (tests). */
    public static final Payloads TEXT_ONLY = new Payloads() {
        @Override
        public String css(String sheet, IntPredicate encodable) throws SanitizeException {
            throw unsupported(1);
        }

        @Override
        public byte[] html(byte[] payload) throws SanitizeException {
            throw unsupported(1);
        }

        @Override
        public byte[] xml(byte[] payload) throws SanitizeException {
            throw unsupported(1);
        }

        @Override
        public byte[] image(byte[] payload, ImageFormat format) throws SanitizeException {
            throw unsupported(1);
        }

        @Override
        public byte[] archive(byte[] payload) throws SanitizeException {
            throw unsupported(1);
        }
    };

    /**
     * The media types accepted, lower case, with their kind. Sources: the IANA media-type registry (text/plain,
     * text/csv, text/tab-separated-values, text/markdown, text/javascript, text/css, text/html, text/xml,
     * application/xml, application/json, application/ld+json, image/png, image/jpeg, image/gif, image/bmp, image/tiff,
     * image/emf, image/wmf, image/svg+xml, application/zip); RFC 9239 names application/javascript obsolete but in use;
     * image/x-emf, image/x-wmf and application/x-zip-compressed are the names Office and Windows write for the same
     * formats. An image type names the one format whose placeholder it gets.
     */
    static final Map<String, Kind> TYPES = Map.ofEntries(
            Map.entry("text/plain", Kind.TEXT),
            Map.entry("text/csv", Kind.TEXT),
            Map.entry("text/tab-separated-values", Kind.TEXT),
            Map.entry("text/markdown", Kind.TEXT),
            Map.entry("text/javascript", Kind.TEXT),
            Map.entry("application/javascript", Kind.TEXT),
            Map.entry("application/json", Kind.TEXT),
            Map.entry("application/ld+json", Kind.TEXT),
            Map.entry("text/css", Kind.CSS),
            Map.entry("text/html", Kind.HTML),
            Map.entry("text/xml", Kind.XML),
            Map.entry("application/xml", Kind.XML),
            Map.entry("image/png", Kind.IMAGE),
            Map.entry("image/jpeg", Kind.IMAGE),
            Map.entry("image/gif", Kind.IMAGE),
            Map.entry("image/bmp", Kind.IMAGE),
            Map.entry("image/tiff", Kind.IMAGE),
            Map.entry("image/emf", Kind.IMAGE),
            Map.entry("image/x-emf", Kind.IMAGE),
            Map.entry("image/wmf", Kind.IMAGE),
            Map.entry("image/x-wmf", Kind.IMAGE),
            Map.entry("image/svg+xml", Kind.IMAGE),
            Map.entry("application/zip", Kind.ARCHIVE),
            Map.entry("application/x-zip-compressed", Kind.ARCHIVE));

    private static final Map<String, ImageFormat> IMAGES = Map.of(
            "image/png", ImageFormat.PNG, "image/jpeg", ImageFormat.JPEG, "image/gif", ImageFormat.GIF,
            "image/bmp", ImageFormat.BMP, "image/tiff", ImageFormat.TIFF, "image/emf", ImageFormat.EMF,
            "image/x-emf", ImageFormat.EMF, "image/wmf", ImageFormat.WMF, "image/x-wmf", ImageFormat.WMF,
            "image/svg+xml", ImageFormat.SVG);

    /** JSON media types (RFC 8259, JSON-LD 1.1): their three literal names are structure (review M6-4-b F3c). */
    static final Set<String> JSON = Set.of("application/json", "application/ld+json");
    /** RFC 8259 section 3: the literal names, and nothing else, that a JSON text spells with letters. */
    static final Set<String> JSON_LITERALS = Set.of("true", "false", "null");

    /** Parameter names kept as written: RFC 2045 5.1 ({@code charset}), RFC 2183 / RFC 2045 ({@code name}, {@code filename}). */
    static final Set<String> PARAMETERS = Set.of("charset", "name", "filename");

    /** WHATWG Fetch, data: URL processor step 11: {@code ;}, spaces, {@code base64}, at the end of the header. */
    private static final Pattern MARKER = Pattern.compile(";[ ]*base64[\\t\\n\\f\\r ]*$", Pattern.CASE_INSENSITIVE);
    /** RFC 9110 5.6.2 {@code token}. */
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    /** Percent classes: ASCII by identity, then letters, digits, everything from 0x80. */
    private static final int LETTERS = 128;
    private static final int DIGITS = 129;
    private static final int HIGH = 130;

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final Budget budget;
    private final UrlRewriter urls;
    private final Payloads payloads;

    public DataUri(ScrambleEngine engine, KeptTokens kept, Budget budget, UrlRewriter urls, Payloads payloads) {
        this.engine = engine;
        this.kept = kept;
        this.budget = budget;
        this.urls = urls;
        this.payloads = payloads;
    }

    /** Whether {@code browserForm} (tabs and newlines removed, ends stripped) is a {@code data:} URL. */
    public static boolean is(String browserForm) {
        return browserForm.regionMatches(true, 0, "data:", 0, 5);
    }

    static SanitizeException invalid(int what) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.DATA_URI_INVALID, what);
    }

    static SanitizeException unsupported(int what) {
        return new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.DATA_URI_UNSUPPORTED, what);
    }

    /** The rewritten URL for the decoded attribute or CSS value {@code value}, which {@link #is} a data URL. */
    public String rewrite(String value) throws SanitizeException {
        String raw = ends(value);
        String t = withoutTabsAndNewlines(raw);
        if (!is(t)) {
            throw new IllegalArgumentException("not a data URL");
        }
        kept.keep("data");
        String rest = t.substring(5);
        int comma = rest.indexOf(',');
        int hash = rest.indexOf('#');
        if (comma < 0 || (hash >= 0 && hash < comma)) {
            throw invalid(1);
        }
        String header = rest.substring(0, comma);
        String body = hash >= 0 ? rest.substring(comma + 1, hash) : rest.substring(comma + 1);
        String fragment = hash >= 0 ? rest.substring(hash + 1) : null;

        Matcher mk = MARKER.matcher(header);
        boolean base64 = mk.find();
        String marker = base64 ? header.substring(mk.start()) : "";
        StringBuilder out = new StringBuilder(t.length() + 16);
        out.append(t, 0, 5);
        Media media = media(base64 ? header.substring(0, mk.start()) : header, out);
        if (base64) {
            kept.keep(marker);
        }
        out.append(marker).append(',');

        Percent pct = Percent.decode(body);
        byte[] payload;
        Base64Form form = null;
        if (base64) {
            form = Base64Form.decode(pct.bytes, wrapping(raw));
            payload = form.payload;
        } else {
            payload = pct.bytes;
        }
        budget.decoded(payload.length);
        budget.tick();
        byte[] clean;
        budget.enter();
        try {
            clean = sanitize(media, payload);
        } finally {
            budget.leave();
        }
        budget.tick();
        if (base64) {
            int from = out.length();
            form.write(clean, pct, out);
            // The runs written are encodings of a sanitized payload; the long, mixed ones are recorded so pass 3 can
            // blank them where they stand, as a leak checker does (KeptTokens#encoded, #place).
            for (int i = from; i < out.length(); ) {
                if (!base64Char(out.charAt(i))) {
                    i++;
                    continue;
                }
                int j = i;
                while (j < out.length() && base64Char(out.charAt(j))) {
                    j++;
                }
                kept.encoded(out.subSequence(i, j));
                i = j;
            }
        } else {
            pct.write(clean, media.utf8Raw(), out);
        }
        if (fragment != null) {
            out.append('#').append(urls.fragment(fragment));
        }
        return out.toString();
    }

    // ---- media type -------------------------------------------------------------------------------------------------

    /** What the header says the payload is. {@code charset}: the declared label, lower case, when it is known. */
    record Media(Kind kind, ImageFormat image, String charset, boolean json) {
        /** Whether bytes from 0x80 may be written raw: only when the payload is UTF-8, as a URL parser encodes them. */
        boolean utf8Raw() {
            return charset == null || "utf-8".equals(charset) || "utf8".equals(charset);
        }
    }

    /** Parses the media type {@code m} and appends what it becomes to {@code out}. */
    private Media media(String m, StringBuilder out) throws SanitizeException {
        int n = m.length();
        int i = 0;
        while (i < n && space(m.charAt(i))) {
            out.append(m.charAt(i++));
        }
        Kind kind = Kind.TEXT;
        ImageFormat image = null;
        boolean json = false;
        if (i < n && m.charAt(i) != ';') {
            int j = m.indexOf(';', i);
            if (j < 0) {
                j = n;
            }
            int e = j;
            while (e > i && space(m.charAt(e - 1))) {
                e--;
            }
            String essence = m.substring(i, e);
            int slash = essence.indexOf('/');
            if (slash <= 0 || !TOKEN.matcher(essence.substring(0, slash)).matches()
                    || !TOKEN.matcher(essence.substring(slash + 1)).matches()) {
                throw unsupported(2);
            }
            String lower = essence.toLowerCase(Locale.ROOT);
            Kind k = TYPES.get(lower);
            if (k != null) {
                kept.keep(essence, "url.DATA_TYPE");
                out.append(essence);
                kind = k;
                image = IMAGES.get(lower);
                json = JSON.contains(lower);
            } else if (lower.startsWith("text/")) {
                String type = essence.substring(0, slash);
                kept.keep(type, "url.DATA_TYPE");
                out.append(type).append('/').append(engine.text(essence.substring(slash + 1)));
            } else {
                throw unsupported(1);
            }
            out.append(m, e, j);
            i = j;
        }
        String charset = null;
        while (i < n) {
            out.append(';');                                // m.charAt(i) == ';'
            i++;
            while (i < n && space(m.charAt(i))) {
                out.append(m.charAt(i++));
            }
            int j = i;
            while (j < n && m.charAt(j) != '=' && m.charAt(j) != ';') {
                j++;
            }
            String name = m.substring(i, j);
            if (j >= n || m.charAt(j) == ';') {
                out.append(engine.text(name));             // a parameter without a value: text
                i = j;
                continue;
            }
            String lname = name.toLowerCase(Locale.ROOT);
            if (PARAMETERS.contains(lname)) {
                kept.keep(name, "url.DATA_PARAMETER");
                out.append(name);
            } else {
                out.append(engine.text(name));
            }
            out.append('=');
            i = j + 1;
            int end = m.indexOf(';', i);
            if (i < n && m.charAt(i) == '"') {
                int k = i + 1;
                while (k < n && m.charAt(k) != '"') {
                    k += m.charAt(k) == '\\' ? 2 : 1;
                }
                end = k < n ? m.indexOf(';', k) : -1;
            }
            if (end < 0) {
                end = n;
            }
            String v = m.substring(i, end);
            String label = unquote(v).strip();
            if (lname.equals("charset") && knownLabel(label)) {
                kept.keep(v, "url.DATA_CHARSET");
                out.append(v);
                if (charset == null) {
                    charset = label.toLowerCase(Locale.ROOT);
                }
            } else {
                out.append(engine.text(v));
            }
            i = end;
        }
        return new Media(kind, image, charset, json);
    }

    private static String unquote(String v) {
        String s = v.strip();
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"') {
            StringBuilder b = new StringBuilder();
            for (int k = 1; k < s.length() - 1; k++) {
                char c = s.charAt(k);
                if (c == '\\' && k + 1 < s.length() - 1) {
                    c = s.charAt(++k);
                }
                b.append(c);
            }
            return b.toString();
        }
        return s;
    }

    /** Whether {@code label} names an encoding the tool reads: a UTF-16 name or a label the detector resolves. */
    static boolean knownLabel(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        return !l.isEmpty() && (utf16(l) || EncodingDetector.forLabel(l) != null);
    }

    /**
     * The labels of UTF-16 (WHATWG Encoding, "Legacy multi-byte ... UTF-16BE/LE"), exactly: a label is kept as written,
     * so a prefix match would keep whatever follows it.
     */
    static final Set<String> UTF16_LABELS = Set.of("utf-16", "utf-16le", "utf-16be", "unicode", "unicodefeff",
            "unicodefffe", "ucs-2", "csunicode", "iso-10646-ucs-2");

    private static boolean utf16(String l) {
        return UTF16_LABELS.contains(l);
    }

    // ---- payloads ---------------------------------------------------------------------------------------------------

    private byte[] sanitize(Media media, byte[] p) throws SanitizeException {
        return switch (media.kind()) {
            case TEXT -> text(p, media.charset(), media.json());
            case CSS -> css(p, media.charset());
            case HTML -> {
                agrees(media.charset(), p, true);
                yield payloads.html(p);
            }
            case XML -> {
                agrees(media.charset(), p, false);
                yield payloads.xml(p);
            }
            case IMAGE -> payloads.image(p, media.image());
            case ARCHIVE -> payloads.archive(p);
        };
    }

    private byte[] text(byte[] p, String label, boolean json) throws SanitizeException {
        ByteText t = TextCodec.decode(p, encoding(label, p));
        if (t.opaqueCount() > 0) {
            throw invalid(4);
        }
        String s = t.text();
        engine.revokeAllowlistWithinDenied(s);
        String out = json ? json(s) : engine.text(s);
        try {
            return TextCodec.encode(t, out);
        } catch (SanitizeException e) {
            if (e.reason() == LogCode.TEXT_UNENCODABLE) {
                throw unsupported(3);
            }
            throw e;
        }
    }

    /** JSON text: {@code true}, {@code false} and {@code null}, exactly as written, are kept; every other unit scrambled. */
    private String json(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int[] last = {0};
        docsan.text.Units.scan(s, (start, end, unitKind) -> {
            out.append(s, last[0], start);
            String u = s.substring(start, end);
            if (JSON_LITERALS.contains(u)) {
                kept.keep(u, "url.JSON");
                out.append(u);
            } else {
                out.append(engine.unit(u, unitKind));
            }
            last[0] = end;
        });
        return out.append(s, last[0], s.length()).toString();
    }

    private byte[] css(byte[] p, String label) throws SanitizeException {
        TextCodec.Encoding enc = encoding(label, p);
        ByteText t = TextCodec.decode(p, enc);
        if (t.opaqueCount() > 0) {
            throw invalid(4);
        }
        TextCodec.Strict strict = enc.form() == TextCodec.Form.LEGACY ? new TextCodec.Strict(enc.charset()) : null;
        int mark = kept.mark();
        String sheet = payloads.css(t.text(), cp -> strict == null || strict.canHold(cp));
        ByteArrayOutputStream b = new ByteArrayOutputStream(p.length + 64);
        b.write(p, 0, enc.bomLength());
        for (int i = 0; i < sheet.length(); ) {
            int cp = sheet.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0xD800 && cp <= 0xDFFF) {
                throw unsupported(3);
            }
            byte[] x = strict != null ? strict.encode(cp)
                    : new String(Character.toChars(cp)).getBytes(enc.charset());
            if (x == null) {
                throw unsupported(3);
            }
            b.writeBytes(x);
        }
        byte[] result = b.toByteArray();
        // The data: URLs inside the sheet wrote their runs into these bytes: pass 3 meets them by this payload.
        boolean wide = enc.form() == TextCodec.Form.UTF_16LE || enc.form() == TextCodec.Form.UTF_16BE;
        kept.place(result, mark, wide ? 2 : 1, enc.form() == TextCodec.Form.UTF_16LE);
        return result;
    }

    /**
     * The encoding a text payload is read and written in: its declared charset, else ASCII or UTF-8 (anything else
     * is exit 6). A charset the tool cannot work with character by character is exit 6.
     */
    static TextCodec.Encoding encoding(String label, byte[] p) throws SanitizeException {
        if (label == null) {
            if (ascii(p) || strictUtf8(p)) {
                return utf8(p);
            }
            throw unsupported(6);
        }
        String l = label.toLowerCase(Locale.ROOT);
        if (utf16(l)) {
            boolean le = p.length >= 2 && (p[0] & 0xFF) == 0xFF && (p[1] & 0xFF) == 0xFE;
            boolean be = p.length >= 2 && (p[0] & 0xFF) == 0xFE && (p[1] & 0xFF) == 0xFF;
            boolean little = l.equals("utf-16le") ? true : l.equals("utf-16be") || l.equals("unicodefffe") ? false : !be;
            int bom = little ? (le ? 2 : 0) : (be ? 2 : 0);
            if (p.length % 2 != 0) {
                throw invalid(4);
            }
            return little
                    ? new TextCodec.Encoding(TextCodec.Form.UTF_16LE, StandardCharsets.UTF_16LE, bom, EncodingDetector.Step.DECLARED)
                    : new TextCodec.Encoding(TextCodec.Form.UTF_16BE, StandardCharsets.UTF_16BE, bom, EncodingDetector.Step.DECLARED);
        }
        Charset cs = EncodingDetector.forLabel(l);
        if (cs == null || cs.equals(StandardCharsets.UTF_8)) {
            if (cs != null || ascii(p)) {
                return utf8(p);
            }
            throw unsupported(3);
        }
        if (!TextCodec.usable(cs)) {
            throw unsupported(3);
        }
        return new TextCodec.Encoding(TextCodec.Form.LEGACY, cs, 0, EncodingDetector.Step.DECLARED);
    }

    private static TextCodec.Encoding utf8(byte[] p) {
        int bom = p.length >= 3 && (p[0] & 0xFF) == 0xEF && (p[1] & 0xFF) == 0xBB && (p[2] & 0xFF) == 0xBF ? 3 : 0;
        return new TextCodec.Encoding(TextCodec.Form.UTF_8, StandardCharsets.UTF_8, bom, EncodingDetector.Step.DECLARED);
    }

    /**
     * A document whose handler reads the encoding from its bytes (HTML, XML): when the payload is more than ASCII, the
     * encoding the bytes are read in must be the declared one, or the two readings of the payload differ (exit 3, as
     * for a page whose declarations conflict).
     */
    private static void agrees(String label, byte[] p, boolean html) throws SanitizeException {
        if (label == null) {
            return;
        }
        boolean plain = true;
        for (byte b : p) {
            if (b <= 0) {
                plain = false;
                break;
            }
        }
        if (plain) {
            return;
        }
        TextCodec.Encoding want = encoding(label, p);
        TextCodec.Encoding found = EncodingDetector.detect(p, html);
        boolean same = want.form() == found.form() && want.bomLength() == found.bomLength()
                && (want.form() != TextCodec.Form.LEGACY || want.charset().equals(found.charset()));
        if (!same) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_HTML_ENCODING_CONFLICT);
        }
    }

    private static boolean ascii(byte[] p) {
        for (byte b : p) {
            if (b < 0) {
                return false;
            }
        }
        return true;
    }

    static boolean strictUtf8(byte[] p) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(p));
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    // ---- the body ---------------------------------------------------------------------------------------------------

    /** The value with leading and trailing C0 controls and spaces removed (WHATWG URL parsing). */
    private static String ends(String v) {
        int from = 0;
        int to = v.length();
        while (from < to && v.charAt(from) <= ' ') {
            from++;
        }
        while (to > from && v.charAt(to - 1) <= ' ') {
            to--;
        }
        return v.substring(from, to);
    }

    private static String withoutTabsAndNewlines(String v) {
        StringBuilder b = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c != '\t' && c != '\n' && c != '\r') {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static boolean space(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r';
    }

    /**
     * How the base64 body of {@code raw} (the value with its ends stripped) is wrapped: the first run of white space
     * inside it, and how many base64 characters stand before it (an escape counts as one). Null when it is not wrapped.
     */
    private static Wrap wrapping(String raw) {
        int comma = raw.indexOf(',');
        int hash = raw.indexOf('#', comma + 1);
        String body = raw.substring(comma + 1, hash < 0 ? raw.length() : hash);
        int count = 0;
        int i = 0;
        while (i < body.length() && space(body.charAt(i))) {
            i++;
        }
        while (i < body.length()) {
            char c = body.charAt(i);
            if (space(c)) {
                int j = i;
                while (j < body.length() && space(body.charAt(j))) {
                    j++;
                }
                return j < body.length() && count > 0 ? new Wrap(count, body.substring(i, j)) : null;
            }
            i += c == '%' && i + 2 < body.length() ? 3 : 1;
            count++;
        }
        return null;
    }

    private record Wrap(int width, String separator) {
    }

    /** A character of a base64 run as a leak checker cuts runs: both alphabets and the padding. */
    private static boolean base64Char(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/'
                || c == '=' || c == '_' || c == '-';
    }

    private static int percentClass(int b) {
        if (b >= 0x80) {
            return HIGH;
        }
        if ((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z')) {
            return LETTERS;
        }
        if (b >= '0' && b <= '9') {
            return DIGITS;
        }
        return b;
    }

    private static int hex(char c) {
        return c < 0x80 ? Character.digit(c, 16) : -1;
    }

    /** The body percent-decoded, and which classes of bytes were escaped there. */
    private static final class Percent {
        final byte[] bytes;
        final boolean[] escaped = new boolean[HIGH + 1];
        final boolean[] literal = new boolean[HIGH + 1];
        boolean lower;

        private Percent(byte[] bytes) {
            this.bytes = bytes;
        }

        static Percent decode(String body) throws SanitizeException {
            ByteArrayOutputStream b = new ByteArrayOutputStream(body.length());
            boolean[] esc = new boolean[HIGH + 1];
            boolean[] lit = new boolean[HIGH + 1];
            boolean sawLower = false;
            boolean sawUpper = false;
            int i = 0;
            while (i < body.length()) {
                char c = body.charAt(i);
                if (c == '%') {
                    if (i + 2 >= body.length() || hex(body.charAt(i + 1)) < 0 || hex(body.charAt(i + 2)) < 0) {
                        throw invalid(2);
                    }
                    for (int k = 1; k <= 2; k++) {
                        char h = body.charAt(i + k);
                        sawLower |= h >= 'a' && h <= 'f';
                        sawUpper |= h >= 'A' && h <= 'F';
                    }
                    int x = hex(body.charAt(i + 1)) << 4 | hex(body.charAt(i + 2));
                    b.write(x);
                    esc[percentClass(x)] = true;
                    i += 3;
                    continue;
                }
                int cp = body.codePointAt(i);
                if (cp >= 0xD800 && cp <= 0xDFFF) {
                    throw invalid(5);
                }
                i += Character.charCount(cp);
                if (cp < 0x80) {
                    b.write(cp);
                    lit[percentClass(cp)] = true;
                } else {
                    b.writeBytes(new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8));
                    lit[HIGH] = true;
                }
            }
            Percent p = new Percent(b.toByteArray());
            System.arraycopy(esc, 0, p.escaped, 0, esc.length);
            System.arraycopy(lit, 0, p.literal, 0, lit.length);
            p.lower = sawLower && !sawUpper;
            return p;
        }

        /** Appends byte {@code x} escaped. */
        void escape(int x, StringBuilder out) {
            String digits = lower ? "0123456789abcdef" : "0123456789ABCDEF";
            out.append('%').append(digits.charAt((x >> 4) & 0xF)).append(digits.charAt(x & 0xF));
        }

        /** Whether an ASCII byte {@code x} is written escaped ({@code last}: it ends the body). */
        boolean escapes(int x, boolean last) {
            return escaped[percentClass(x)] || x == '%' || x == '#' || x < 0x20 || x == 0x7F || (x == ' ' && last);
        }

        /**
         * Appends the percent form of {@code clean}; {@code utf8}: the payload is UTF-8, so raw characters may stand.
         * A run of raw letters (or digits) right after an escape whose last hexadecimal digit is a letter (or a digit)
         * is escaped too: read raw, the two would make one word ({@code %3Atext} reads {@code Atext}) that is no word of
         * the payload, and a kept word would stand there glued as it was in the input.
         */
        void write(byte[] clean, boolean utf8, StringBuilder out) {
            boolean raw = utf8 && literal[HIGH] && !escaped[HIGH];
            int glue = -1;      // the class a raw character would join after the last escape: LETTERS, DIGITS or -1
            int forced = -1;    // the class of the run being escaped because it would have joined
            int i = 0;
            while (i < clean.length) {
                int x = clean[i] & 0xFF;
                int len = x < 0x80 ? 1 : raw ? utf8Length(clean, i) : 0;
                int cls;
                boolean must;
                if (len == 1) {
                    cls = percentClass(x);
                    must = escapes(x, i == clean.length - 1);
                } else if (len > 1) {
                    int cp = new String(clean, i, len, StandardCharsets.UTF_8).codePointAt(0);
                    cls = Character.isLetter(cp) ? LETTERS : Character.isDigit(cp) ? DIGITS : HIGH;
                    must = Character.isSpaceChar(cp) || Character.isISOControl(cp)
                            || Character.getType(cp) == Character.FORMAT;
                } else {
                    cls = HIGH;
                    must = true;
                    len = 1;
                }
                boolean joins = cls == forced || cls == glue;
                if (must || joins) {
                    for (int k = 0; k < len; k++) {
                        escape(clean[i + k] & 0xFF, out);
                    }
                    forced = joins ? cls : -1;
                    char last = out.charAt(out.length() - 1);
                    glue = (last >= '0' && last <= '9') ? DIGITS : LETTERS;
                } else {
                    out.append(new String(clean, i, len, len == 1 ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8));
                    forced = -1;
                    glue = -1;
                }
                i += len;
            }
        }

        /** The length of the valid UTF-8 sequence at {@code i}, or 0. */
        private static int utf8Length(byte[] b, int i) {
            int x = b[i] & 0xFF;
            int len = x >= 0xF0 && x <= 0xF4 ? 4 : x >= 0xE0 ? 3 : x >= 0xC2 && x < 0xE0 ? 2 : 0;
            if (len == 0 || i + len > b.length) {
                return 0;
            }
            return strictUtf8(java.util.Arrays.copyOfRange(b, i, i + len)) ? len : 0;
        }
    }

    /** A base64 body: the payload and the form it was written in. */
    private static final class Base64Form {
        final byte[] payload;
        final boolean url;
        final boolean padded;
        final Wrap wrap;

        private Base64Form(byte[] payload, boolean url, boolean padded, Wrap wrap) {
            this.payload = payload;
            this.url = url;
            this.padded = padded;
            this.wrap = wrap;
        }

        static Base64Form decode(byte[] text, Wrap wrap) throws SanitizeException {
            StringBuilder b = new StringBuilder(text.length);
            boolean std = false;
            boolean url = false;
            int pad = 0;
            for (byte x : text) {
                int c = x & 0xFF;
                if (c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r') {
                    continue;
                }
                if (c == '=') {
                    pad++;
                    continue;
                }
                if (pad > 0) {
                    throw invalid(3);                       // padding inside the data
                }
                boolean alnum = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
                if (c == '+' || c == '/') {
                    std = true;
                } else if (c == '-' || c == '_') {
                    url = true;
                } else if (!alnum) {
                    throw invalid(3);
                }
                b.append((char) c);
            }
            int n = b.length();
            if ((std && url) || pad > 2 || n % 4 == 1 || (pad > 0 && (n + pad) % 4 != 0)) {
                throw invalid(3);
            }
            byte[] payload;
            try {
                payload = (url ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(b.toString());
            } catch (IllegalArgumentException e) {
                throw invalid(3);
            }
            return new Base64Form(payload, url, pad > 0 || n % 4 == 0, wrap);
        }

        void write(byte[] clean, Percent pct, StringBuilder out) {
            Base64.Encoder e = url ? Base64.getUrlEncoder() : Base64.getEncoder();
            String s = (padded ? e : e.withoutPadding()).encodeToString(clean);
            // As in the percent form (review M6-4-a F4 ii): a run of letters (digits) right after an escape whose last
            // hexadecimal digit is a letter (digit) is escaped too, or read raw the two would be one word (%2FPz4: "FPz").
            int glue = -1;
            int forced = -1;
            for (int k = 0; k < s.length(); k++) {
                if (wrap != null && k > 0 && k % wrap.width() == 0) {
                    out.append(wrap.separator());
                    glue = -1;
                    forced = -1;
                }
                char c = s.charAt(k);
                int cls = percentClass(c);
                boolean joins = cls == forced || cls == glue;
                if (pct.escapes(c, false) || joins) {
                    pct.escape(c, out);
                    forced = joins ? cls : -1;
                    char last = out.charAt(out.length() - 1);
                    glue = (last >= '0' && last <= '9') ? DIGITS : LETTERS;
                } else {
                    out.append(c);
                    glue = -1;
                    forced = -1;
                }
            }
        }
    }
}

package docsan.leak;

import docsan.text.EncodingDetector;
import docsan.text.TextCodec;
import docsan.text.Units;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code data:} URLs of a layer, decoded as the handler decodes them (review M6-4-a F1, F2): the whole body, with
 * the white space of a wrapped body and the escapes of a percent body removed, so every word of the payload joins
 * pass 1's tokens, and pass 3 reads the payload the tool wrote. Lenient: what does not decode is skipped (the handler
 * refuses it). Pass 1 also learns where a wrapped base64 body's lines start and end in the payload, the way a leak
 * checker decodes each line of 24 or more characters on its own (gate {@code _B64_RUN}): a word that straddles such a
 * break is read as two pieces, which the scramble must keep clear of input tokens ({@link LayerSink#cut}).
 *
 * <p>The rules are those of {@code docsan.url.DataUri} (WHATWG Fetch, data: URL processor), kept here separately so
 * the leak checker does not share the handler's code.
 */
final class DataUrls {
    /** One {@code data:} URL found in a layer. */
    record Found(int bodyStart, int end, byte[] payload, boolean base64, boolean archive, Charset charset,
                 boolean wide, boolean little, TreeSet<Integer> breaks, boolean[] visible) {
    }

    /**
     * Review M6-4-c F1, pass 1: the spans of {@code d} (the layer {@code found} was found in) that are base64 runs of a
     * {@code data:} body decoded whole and that a leak checker blanks ({@link Decoders#blob}): they are not read as words
     * beside their blanked reading, exactly as pass 3 treats the runs the tool writes. A photo's or screenshot's base64
     * is such a run, so the header words of its encoding (which the placeholder repeats, C6) are no input words; its
     * decoded layer is what counts. A run too short or plain to be blanked is read as words on both sides, as a leak
     * checker reads it.
     */
    static List<KeptTokens.Span> encodings(byte[] d, List<Found> found) {
        List<KeptTokens.Span> out = new ArrayList<>();
        for (Found f : found) {
            if (!f.base64()) {
                continue;
            }
            int k = f.bodyStart();
            while (k < f.end()) {
                if (!KeptTokens.blobChar((char) (d[k] & 0xFF))) {
                    k++;
                    continue;
                }
                int j = k;
                while (j < f.end() && KeptTokens.blobChar((char) (d[j] & 0xFF))) {
                    j++;
                }
                if (Decoders.blob(new String(d, k, j - k, StandardCharsets.ISO_8859_1))) {
                    out.add(new KeptTokens.Span(k, j - k, 1, true));
                }
                k = j;
            }
        }
        return out;
    }

    private static final Pattern MARKER = Pattern.compile(";[ ]*base64[\\t\\n\\f\\r ]*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARSET = Pattern.compile("(?i)(?:^|;)[\\t\\n\\f\\r ]*charset[\\t\\n\\f\\r ]*=[\\t\\n\\f\\r ]*\"?([^\";\\t\\n\\f\\r ]+)");
    private static final Set<String> UTF16_LABELS = Set.of("utf-16", "utf-16le", "utf-16be", "unicode", "unicodefeff",
            "unicodefffe", "ucs-2", "csunicode", "iso-10646-ucs-2");
    private static final Set<String> ARCHIVES = Set.of("application/zip", "application/x-zip-compressed");
    /** Shortest base64 run a leak checker decodes (gate {@code _B64_RUN}; {@link Decoders#BASE64_MIN_RUN}). */
    private static final int RUN = Decoders.BASE64_MIN_RUN;
    private static final int MAX_HEADER = 1024;

    private DataUrls() {
    }

    /** Every {@code data:} URL in {@code d} (bytes of an ASCII-compatible reading), in order. */
    static List<Found> find(byte[] d) {
        List<Found> out = new ArrayList<>();
        int i = 0;
        while ((i = next(d, i)) >= 0) {
            int closer = i > 0 ? d[i - 1] & 0xFF : 0;
            if (closer != '"' && closer != '\'') {
                closer = closer == '(' ? ')' : 0;
            }
            int end = i + 5;
            while (end < d.length && !ends(d[end] & 0xFF, closer)) {
                end++;
            }
            Found f = decode(d, i, end);
            if (f == null && closer != 0) {
                int ws = i + 5;
                while (ws < end && !space(d[ws] & 0xFF)) {
                    ws++;
                }
                if (ws < end) {
                    f = decode(d, i, ws);
                }
            }
            if (f != null) {
                out.add(f);
            }
            i = end;
        }
        return out;
    }

    private static boolean ends(int c, int closer) {
        if (closer == '"' || closer == '\'') {
            return c == closer;
        }
        if (closer == ')') {
            return c == ')' || c == '"' || c == '\'';
        }
        return space(c) || c == '>' || c == '"' || c == '\'' || c == ')' || c == '<';
    }

    /** The next {@code data:} (any case) at or after {@code from} that starts a URL; -1 if none. */
    private static int next(byte[] d, int from) {
        for (int i = from; i + 5 <= d.length; i++) {
            if ((d[i] | 0x20) == 'd' && (d[i + 1] | 0x20) == 'a' && (d[i + 2] | 0x20) == 't'
                    && (d[i + 3] | 0x20) == 'a' && d[i + 4] == ':') {
                int p = i > 0 ? d[i - 1] & 0xFF : ' ';
                boolean scheme = (p >= 'a' && p <= 'z') || (p >= 'A' && p <= 'Z') || (p >= '0' && p <= '9')
                        || p == '+' || p == '-' || p == '.';
                if (!scheme) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean space(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static int hex(int c) {
        return c < 0x80 ? Character.digit(c, 16) : -1;
    }

    private static boolean b64(int c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/'
                || c == '-' || c == '_';
    }

    /** The URL {@code d[start, end)}, decoded; null when it does not decode. */
    private static Found decode(byte[] d, int start, int end) {
        int comma = -1;
        for (int k = start + 5; k < end; k++) {
            if (d[k] == ',') {
                comma = k;
                break;
            }
            if (d[k] == '#' || d[k] == '<' || d[k] == '>' || k - start > MAX_HEADER) {
                return null;
            }
        }
        if (comma < 0) {
            return null;
        }
        StringBuilder h = new StringBuilder();
        for (int k = start + 5; k < comma; k++) {
            int c = d[k] & 0xFF;
            if (c != '\t' && c != '\n' && c != '\r') {
                h.append((char) c);
            }
        }
        String header = h.toString();
        Matcher mk = MARKER.matcher(header);
        boolean base64 = mk.find();
        String type = (base64 ? header.substring(0, mk.start()) : header).strip();
        int semi = type.indexOf(';');
        String essence = (semi < 0 ? type : type.substring(0, semi)).strip().toLowerCase(Locale.ROOT);
        Matcher cm = CHARSET.matcher(semi < 0 ? "" : type.substring(semi));
        String label = cm.find() ? cm.group(1).toLowerCase(Locale.ROOT) : null;
        int bodyEnd = end;
        for (int k = comma + 1; k < end; k++) {
            if (d[k] == '#') {
                bodyEnd = k;
                break;
            }
        }
        // The body as a URL parser leaves it (tab and newlines removed), percent-decoded; a broken escape stays.
        java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream(bodyEnd - comma);
        for (int k = comma + 1; k < bodyEnd; k++) {
            int c = d[k] & 0xFF;
            if (c == '\t' || c == '\n' || c == '\r') {
                continue;
            }
            if (c == '%' && k + 2 < bodyEnd && hex(d[k + 1] & 0xFF) >= 0 && hex(d[k + 2] & 0xFF) >= 0) {
                raw.write(hex(d[k + 1] & 0xFF) << 4 | hex(d[k + 2] & 0xFF));
                k += 2;
                continue;
            }
            raw.write(c);
        }
        byte[] body = raw.toByteArray();
        byte[] payload = body;
        TreeSet<Integer> breaks = new TreeSet<>();
        boolean[] visible = null;
        if (base64) {
            StringBuilder b = new StringBuilder(body.length);
            boolean std = false;
            boolean url = false;
            for (byte x : body) {
                int c = x & 0xFF;
                if (space(c) || c == '=') {
                    continue;
                }
                if (!b64(c)) {
                    return null;
                }
                std |= c == '+' || c == '/';
                url |= c == '-' || c == '_';
                b.append((char) c);
            }
            if ((std && url) || b.length() % 4 == 1) {
                return null;
            }
            try {
                payload = (url ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(b.toString());
            } catch (IllegalArgumentException e) {
                return null;
            }
            lines(d, comma + 1, bodyEnd, payload.length, breaks);
            visible = visible(d, comma + 1, bodyEnd, payload.length);
        }
        Charset cs = null;
        boolean wide = false;
        boolean little = true;
        if (label != null) {
            if (UTF16_LABELS.contains(label)) {
                wide = true;
                boolean be = payload.length >= 2 && (payload[0] & 0xFF) == 0xFE && (payload[1] & 0xFF) == 0xFF;
                little = label.equals("utf-16le") || !(label.equals("utf-16be") || label.equals("unicodefffe") || be);
            } else {
                cs = EncodingDetector.forLabel(label);
            }
        }
        return new Found(comma + 1, bodyEnd, payload, base64, ARCHIVES.contains(essence), cs, wide, little, breaks, visible);
    }

    /**
     * The payload byte offsets at which a leak checker's line-by-line decoding of the base64 body {@code d[from, to)}
     * starts or ends a piece: each maximal run of base64 characters written as they are, of {@value #RUN} or more, that
     * starts at a multiple of four characters of the joined body decodes to a whole stretch of the payload.
     */
    private static void lines(byte[] d, int from, int to, int length, TreeSet<Integer> breaks) {
        long c = 0;
        int k = from;
        while (k < to) {
            int x = d[k] & 0xFF;
            if (b64(x)) {
                int j = k;
                while (j < to && b64(d[j] & 0xFF)) {
                    j++;
                }
                int n = j - k;
                if (n >= RUN && c % 4 == 0) {
                    long s = c / 4 * 3;
                    long e = s + (n / 4) * 3L + (n % 4 == 2 ? 1 : n % 4 == 3 ? 2 : 0);
                    if (s > 0 && s < length) {
                        breaks.add((int) s);
                    }
                    if (e > 0 && e < length) {
                        breaks.add((int) e);
                    }
                }
                c += n;
                k = j;
                continue;
            }
            if (x == '%' && k + 2 < to && hex(d[k + 1] & 0xFF) >= 0 && hex(d[k + 2] & 0xFF) >= 0) {
                if (b64(hex(d[k + 1] & 0xFF) << 4 | hex(d[k + 2] & 0xFF))) {
                    c++;
                }
                k += 3;
                continue;
            }
            k++;
        }
    }

    /**
     * Added in H-4a: the payload bytes (a flag per byte) that a base64 body writes in a run a leak checker reads as
     * words: a maximal run of base64 characters written as they are ({@link KeptTokens#blobChar}, the run the gate's
     * blanking looks at) that {@link Decoders#blob} would not blank. Character {@code c} of the joined body stands for
     * bits {@code 6c} to {@code 6c+5} of the payload, so it touches bytes {@code 6c/8} to {@code (6c+5)/8}. Null when
     * no run is read as words.
     */
    private static boolean[] visible(byte[] d, int from, int to, int length) {
        boolean[] out = null;
        long c = 0;
        int k = from;
        while (k < to) {
            int x = d[k] & 0xFF;
            if (KeptTokens.blobChar((char) x)) {
                int j = k;
                while (j < to && KeptTokens.blobChar((char) (d[j] & 0xFF))) {
                    j++;
                }
                boolean words = !Decoders.blob(new String(d, k, j - k, StandardCharsets.ISO_8859_1));
                long first = c;
                for (int q = k; q < j; q++) {
                    if (b64(d[q] & 0xFF)) {
                        c++;
                    }
                }
                if (words && c > first) {
                    long lo = 6 * first / 8;
                    long hi = Math.min((6 * (c - 1) + 5) / 8, length - 1L);
                    for (long b = lo; b <= hi; b++) {
                        if (out == null) {
                            out = new boolean[length];
                        }
                        out[(int) b] = true;
                    }
                }
                k = j;
                continue;
            }
            if (x == '%' && k + 2 < to && hex(d[k + 1] & 0xFF) >= 0 && hex(d[k + 2] & 0xFF) >= 0) {
                if (b64(hex(d[k + 1] & 0xFF) << 4 | hex(d[k + 2] & 0xFF))) {
                    c++;
                }
                k += 3;
                continue;
            }
            k++;
        }
        return out;
    }

    /**
     * Tells {@code sink} where each unit of the payload {@code f} is cut by a line break of its body. Only a payload
     * read in UTF-8 or a single-byte charset has its breaks at characters it can name; any other is skipped.
     */
    static void cuts(Found f, LayerSink sink) {
        if (f.breaks().isEmpty() || f.wide()) {
            return;
        }
        View v = view(f);
        if (v == null) {
            return;
        }
        String text = v.text();
        int[] charAt = v.charAt();
        List<Integer> at = new ArrayList<>();
        for (int b : f.breaks()) {
            if (charAt[b] >= 0) {
                at.add(charAt[b]);
            }
        }
        if (at.isEmpty()) {
            return;
        }
        int[] next = {0};
        Units.scan(text, (start, end, kind) -> {
            while (next[0] < at.size() && at.get(next[0]) <= start) {
                next[0]++;
            }
            for (int q = next[0]; q < at.size() && at.get(q) < end; q++) {
                sink.cut(text.substring(start, end), text.codePointCount(start, at.get(q)));
            }
        });
    }

    /**
     * Added in H-4a: tells {@code sink} which characters of the units of the payload {@code f} would be written back
     * as the same base64 characters if the scramble left them as they are: those whose bytes lie in a run of the
     * body that a leak checker reads as words ({@link #visible}). Where a character and the bytes around it are
     * unchanged, the three-byte groups they make encode to the very characters of the input, and a word those
     * characters spell (the {@code NiJ} of {@code 6"}}) is an input word in the output. A character that changes
     * cannot leave its group unchanged, so the scramble keeps each of these characters different from the input's
     * ({@code ScrambleEngine#differs}). Read like {@link #cuts}: only a payload in UTF-8 or a single-byte charset.
     */
    static void differs(Found f, LayerSink sink) {
        if (f.visible() == null || f.wide()) {
            return;
        }
        View v = view(f);
        if (v == null) {
            return;
        }
        String text = v.text();
        boolean[] seen = f.visible();
        int[] from = v.from();
        int[] to = v.to();
        Units.scan(text, (start, end, kind) -> {
            String unit = null;
            int q = 0;
            for (int i = start; i < end; ) {
                int cp = text.codePointAt(i);
                boolean hit = false;
                for (int b = from[i]; b < to[i] && b < seen.length; b++) {
                    hit |= seen[b];
                }
                if (hit) {
                    sink.differ(unit == null ? (unit = text.substring(start, end)) : unit, q);
                }
                q++;
                i += Character.charCount(cp);
            }
        });
    }

    /** A payload read as text: the text, the char index of every byte offset (-1 inside a character), the bytes of every char. */
    private record View(String text, int[] charAt, int[] from, int[] to) {
    }

    /** The payload of {@code f} as text when it is UTF-8 or a single-byte charset; null otherwise. */
    private static View view(Found f) {
        byte[] p = f.payload();
        Charset cs = f.charset() == null ? StandardCharsets.UTF_8 : f.charset();
        boolean single = !cs.equals(StandardCharsets.UTF_8) && TextCodec.usable(cs) && cs.newEncoder().maxBytesPerChar() == 1;
        String text;
        int[] charAt = new int[p.length + 1];
        java.util.Arrays.fill(charAt, -1);
        int[] from;
        int[] to;
        if (single) {
            text = new String(p, cs);
            if (text.length() != p.length) {
                return null;
            }
            from = new int[p.length];
            to = new int[p.length];
            for (int i = 0; i <= p.length; i++) {
                charAt[i] = i;
                if (i < p.length) {
                    from[i] = i;
                    to[i] = i + 1;
                }
            }
        } else if (cs.equals(StandardCharsets.UTF_8) && Bytes.strictUtf8(p, 0, p.length)) {
            text = new String(p, StandardCharsets.UTF_8);
            from = new int[text.length()];
            to = new int[text.length()];
            int b = 0;
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                charAt[b] = i;
                int n = cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
                for (int k = 0; k < Character.charCount(cp); k++) {
                    from[i + k] = b;
                    to[i + k] = b + n;
                }
                b += n;
                i += Character.charCount(cp);
            }
            charAt[p.length] = text.length();
        } else {
            return null;
        }
        return new View(text, charAt, from, to);
    }

    /** The payload as UTF-8 when it is text in another charset the run knows (a legacy one, or UTF-16); else null. */
    static byte[] asUtf8(Found f) {
        if (f.wide()) {
            byte[] p = f.payload();
            int bom = p.length >= 2 && ((p[0] & 0xFF) == 0xFF && (p[1] & 0xFF) == 0xFE
                    || (p[0] & 0xFF) == 0xFE && (p[1] & 0xFF) == 0xFF) ? 2 : 0;
            return new String(p, bom, p.length - bom, f.little() ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE)
                    .getBytes(StandardCharsets.UTF_8);
        }
        if (f.charset() != null && !f.charset().equals(StandardCharsets.UTF_8)) {
            return new String(f.payload(), f.charset()).getBytes(StandardCharsets.UTF_8);
        }
        return null;
    }
}

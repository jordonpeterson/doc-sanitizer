package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.ByteText;
import docsan.text.EncodingDetector;
import docsan.text.TextCodec;
import docsan.text.Uni;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Walks a part as layers, the way a leak checker would, and hands every piece of text it can decode to a
 * {@link LayerSink} (PLAN.md 2.2, 2.3 steps 5 and 7, 3a). The same walk serves pass 1 ({@link OriginalTokens}, the
 * avoid set) and pass 3 ({@link SelfLeakCheck}), so the two sides are always read alike. Built for a single file
 * (M1-4); zip members, names, comments and extra fields are M2-1's.
 *
 * <p>The walk is built to see at least what the gate's L-01 sees ({@code gate/layers.py}, {@code gate/leak.py}:
 * read as a description, not called or copied): every layer the gate tokenizes is walked here too, in the readings
 * the gate applies to it, so the self-check is at least as strict as the gate's view. Where the gate reads less (it
 * does not decode layers above 8 MiB, stops at 4000 layers and depth 6, tries 32 zlib headers), this walk reads more.
 *
 * <p><b>Layers.</b> The part's bytes are the first layer. From each layer up to {@value #MAX_DERIVE} bytes and
 * depth {@value #MAX_DEPTH}: UTF-16 decoded (when that succeeds, nothing else is derived from that layer); zlib
 * streams and a gzip stream inflated; character references, percent escapes and backslash escapes decoded; base64
 * runs of 24 characters or more decoded (see {@link Decoders}). A layer already walked with as much reading is not
 * walked again.
 *
 * <p><b>Readings</b> of a layer:
 * <ul>
 *   <li>The detected encoding ({@link EncodingDetector}, {@link TextCodec}), undecodable bytes shown as U+FFFD. For
 *       the part itself this is the encoding a text handler will write; a legacy charset is reported with
 *       {@link LayerSink#legacy} and becomes the part's <b>codec</b>.</li>
 *   <li>The codec, for every layer decoded from the part but through base64: the gate reads a legacy fixture, and
 *       everything decoded from it, in its declared encoding.</li>
 *   <li>Strict UTF-8, when the layer is that and the detected encoding is something else.</li>
 *   <li>Latin-1, and windows-1252 when a byte is in 0x80-0x9F, when the layer is not strict UTF-8, has no byte-order
 *       mark, and the part has no codec: the gate reads such a layer as Latin-1, so its token set holds the mojibake
 *       words of that reading, and so must this one. A part read in a legacy charset is not also read as Latin-1:
 *       the gate reads it in its charset, and the extra reading only finds accidental words in kept bytes.</li>
 *   <li>Printable runs ({@link LayerKind#BINARY_RUNS}) when the layer looks binary ({@link Bytes#looksBinary}).</li>
 * </ul>
 * Each piece of a reading is also given with its character references decoded ({@link LayerKind#ENTITY}: in a layer
 * that is not UTF-8 the gate decodes references in its Latin-1 or legacy reading, which no byte-level decoding
 * reproduces), and each of those with base64-looking runs blanked ({@link Decoders#blankBlobs}).
 *
 * <p>Which readings apply depends on where a layer came from. The part itself, and what character references,
 * percent and backslash escapes and UTF-16 decoding make of it, get every reading, binary-looking or not (the gate
 * reads a legacy-encoded text in its encoding whatever it looks like). Base64 and zlib layers and everything derived
 * from them are read only when they are strict UTF-8 and do not look binary: decoded noise spells words by accident
 * on both sides, and the gate skips it too. A gzip layer gets the readings when it is text and printable runs when it
 * is binary.
 *
 * <p><b>Pieces</b> are lines, a long line cut at a space, tab or form feed after about {@value #PIECE} bytes: never
 * inside a unit, a token or a character reference. A line with none of those within {@value #MAX_PIECE} bytes is cut
 * at a whole decoded character (never inside one, in any encoding: the piece ends before every character that starts
 * within {@value #CUT_SLACK} bytes of the limit), preferably between characters that split no non-pair word or digit
 * run, and the next piece starts {@value #OVERLAP} characters earlier (moved forward by at most half of that to such a
 * boundary). Any token of fewer than {@value #OVERLAP} / 2 characters that crosses a cut is therefore whole in one
 * piece; a longer one (a single word or digit run of over 4096 characters) is the residue, tokenized in parts. Tokens
 * are sets on both sides, so the overlap counts nothing twice. A line already given in this walk (in any layer or
 * reading) is not given again; lines are remembered by a 128-bit hash. A piece read straight from the part's bytes
 * carries the byte offset of its line; any other piece the offset where its layer's source starts.
 *
 * <p><b>Bounds.</b> Layers larger than {@value #MAX_DERIVE} bytes are read but not decoded further. Two bounds per
 * part, both ending the run with exit 8 ({@link LogCode#LIMIT_LAYERS}) rather than reading less: the distinct decoded
 * layers walked may hold at most {@value #DERIVED_FACTOR} times the part or {@value #DERIVED_FLOOR} bytes, whichever
 * is more (room for a page with a few screenshots, whose pixels inflate to 8 MiB each); and all decoding work, every
 * decoded or inflated byte whether or not it turns out to be a duplicate, at most {@value #WORK_FACTOR} times that.
 * A stream is inflated only into what is left under both (at most {@link Decoders#MAX_INFLATED}, where the gate stops
 * too) and is held in 1 MiB blocks; base64 runs are decoded one at a time. Fewer than {@value #MAX_LAYERS} layers. A
 * zip signature inside a layer ends the run with exit 70 until M2-1 walks members
 * ({@link LogCode#WALK_CONTAINER_NOT_BUILT}). {@link Budget#tick} is called per layer and per piece. The options
 * {@code --max-total-bytes} and {@code --max-ratio} are M2-1's budget for members and do not apply here yet.
 *
 * <p><b>Pass 3</b> reads the part itself in the encoding pass 1 found ({@link #pinnedTo}), not in one detected on
 * the output.
 *
 * <p>Deterministic: layers and pieces come in input order. Not thread-safe; one walk at a time.
 */
public final class LayerWalker {
    /** Layers this many decodings deep are read but not decoded further (the gate stops at 6). */
    public static final int MAX_DEPTH = 8;
    /** Layers above this size are read but not decoded further (the gate stops at 8 MiB). */
    public static final int MAX_DERIVE = 32 * 1024 * 1024;
    static final int DERIVED_FACTOR = 16;
    static final long DERIVED_FLOOR = 48L * 1024 * 1024;
    /** Decoding work (every decoded byte, duplicates included) is bounded at this many times the decoded-bytes bound. */
    static final int WORK_FACTOR = 4;
    static final int MAX_LAYERS = 1 << 20;
    /** Target piece size: a piece ends at the first break at or after this many bytes. */
    static final int PIECE = 64 * 1024;
    /** Longest piece: a line with no break is cut here. */
    static final int MAX_PIECE = 1024 * 1024;
    /** Characters by which pieces overlap at a cut inside a line; tokens of up to half of it cross a cut safely. */
    static final int OVERLAP = 8192;
    /** Bytes before a cut in which a character may be incomplete. */
    static final int CUT_SLACK = 4;

    /** How a layer is read; stronger modes read everything weaker ones do. */
    enum Mode {
        /** Base64 or zlib content: strict UTF-8 text only. */
        ENCODED,
        /** Text readings when it is text, printable runs when it looks binary. */
        PLAIN,
        /** Every reading, plus printable runs when it looks binary. */
        TEXT
    }

    private final boolean html;
    private final long derivedFloor;
    /** The part's encoding as pass 1 found it, for pass 3; null to detect. */
    private final TextCodec.Encoding pinned;

    /**
     * @param html whether the part is HTML: its detected encoding then honours a {@code charset} declaration
     *             (PLAN.md 3f step 2), as the HTML handler will
     */
    public LayerWalker(boolean html) {
        this(html, DERIVED_FLOOR, null);
    }

    /** With another floor for the decoded-bytes bound, for tests. */
    LayerWalker(boolean html, long derivedFloor) {
        this(html, derivedFloor, null);
    }

    private LayerWalker(boolean html, long derivedFloor, TextCodec.Encoding pinned) {
        this.html = html;
        this.derivedFloor = derivedFloor;
        this.pinned = pinned;
    }

    /**
     * The same walker, but reading the part itself in {@code enc} instead of detecting its encoding: pass 3 reads the
     * output in the encoding pass 1 found for the input, which is the one the handler wrote (the gate, too, reads both
     * in one declared encoding). Detection still applies when the output does not start with {@code enc}'s
     * byte-order mark. Null gives a walker that detects.
     */
    public LayerWalker pinnedTo(TextCodec.Encoding enc) {
        return new LayerWalker(html, derivedFloor, enc);
    }

    /** The encoding the part itself is read in: what {@link LayerSink#legacy} and pass 3 go by. */
    public TextCodec.Encoding encodingOf(Blob b) throws IOException {
        return topEncoding(b.bytes());
    }

    private TextCodec.Encoding topEncoding(byte[] d) {
        if (pinned != null) {
            TextCodec.Encoding found = EncodingDetector.detect(d, html);
            boolean bomAgrees = pinned.bomLength() == 0 ? Bytes.bom(d) == 0
                    : found.bomLength() == pinned.bomLength() && found.form() == pinned.form();
            if (bomAgrees) {
                return pinned;
            }
            return found;
        }
        return EncodingDetector.detect(d, html);
    }

    /** Walks a single file: part 0, read as text. */
    public void walk(Blob b, LayerSink sink, Budget budget) throws SanitizeException, IOException {
        walk(b.bytes(), 0, sink, budget);
    }

    /** Walks one part's bytes, read as text. */
    void walk(byte[] data, int partIndex, LayerSink sink, Budget budget) throws SanitizeException {
        new Walk(partIndex, sink, budget, data.length).layer(data, LayerKind.RAW, Mode.TEXT, false, 0, 0, true);
    }

    /** One walk over one part. */
    private final class Walk {
        private final int part;
        private final LayerSink sink;
        private final Budget budget;
        private final long derivedCap;
        private final Map<String, Mode> seen = new HashMap<>();
        private final MessageDigest sha;
        private long derivedBytes;
        private final long workCap;
        private long work;
        private int layers;
        /** The part's own legacy encoding, if any: also applied to every layer decoded from it but base64. */
        private TextCodec.Encoding codec;
        private final Set<LineHash> lineHashes = new HashSet<>();

        Walk(int part, LayerSink sink, Budget budget, long partLength) {
            this.part = part;
            this.sink = sink;
            this.budget = budget;
            this.derivedCap = Math.max(derivedFloor, DERIVED_FACTOR * partLength);
            this.workCap = WORK_FACTOR * derivedCap;
            try {
                this.sha = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 missing", e);
            }
        }

        /**
         * @param aligned whether byte positions in {@code d} are positions in the part (only the part itself)
         */
        void layer(byte[] d, LayerKind kind, Mode mode, boolean viaBase64, int depth, long origin, boolean aligned)
                throws SanitizeException {
            String key = java.util.HexFormat.of().formatHex(sha.digest(d)) + (viaBase64 ? "b" : "");
            Mode before = seen.get(key);
            if (before != null && before.compareTo(mode) >= 0) {
                return;
            }
            seen.put(key, mode);
            if (++layers > MAX_LAYERS) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_LAYERS, part, layers);
            }
            if (depth > 0) {
                derivedBytes += d.length;
                if (derivedBytes > derivedCap) {
                    throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_LAYERS, part, layers);
                }
            }
            if (Bytes.zipSignature(d)) {
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.WALK_CONTAINER_NOT_BUILT, part);
            }
            budget.tick();
            read(d, kind, mode, viaBase64, depth == 0, origin, aligned);
            if (depth >= MAX_DEPTH || d.length > MAX_DERIVE) {
                return;
            }
            int next = depth + 1;
            byte[] wide = Decoders.utf16(d);
            if (wide != null) {
                child(wide, LayerKind.UTF16, mode, viaBase64, next, origin);
                return;
            }
            Mode encoded = Mode.ENCODED;
            int tries = 0;
            for (int i = 0; i + 1 < d.length && tries < Decoders.MAX_ZLIB_TRIES; i++) {
                if (Decoders.zlibHeader(d, i)) {
                    tries++;
                    Decoders.Inflated z = inflated(Decoders.inflate(d, i, inflateLimit()));
                    if (z.ok() && z.data().length >= 8) {
                        child(z.data(), LayerKind.INFLATED, encoded, viaBase64, next, aligned ? i : origin);
                    }
                }
            }
            Decoders.Inflated gz = inflated(Decoders.gunzip(d, inflateLimit()));
            if (gz != null && gz.ok()) {
                child(gz.data(), LayerKind.INFLATED, mode == Mode.ENCODED ? Mode.ENCODED : Mode.PLAIN, viaBase64, next,
                        origin);
            }
            byte[] ent = Decoders.unescape(d);
            if (ent != null) {
                child(ent, LayerKind.ENTITY, mode, viaBase64, next, origin);
            }
            byte[] pct = Decoders.unpercent(d);
            if (pct != null) {
                child(pct, LayerKind.PERCENT, mode, viaBase64, next, origin);
            }
            byte[] bsl = Decoders.unbackslash(d);
            if (bsl != null) {
                child(bsl, LayerKind.BACKSLASH, mode, viaBase64, next, origin);
            }
            for (Decoders.Decoded r = Decoders.nextBase64Run(d, 0); r != null; r = Decoders.nextBase64Run(d, r.end())) {
                child(r.data(), LayerKind.BASE64, encoded, true, next, aligned ? r.start() : origin);
            }
        }

        /** A decoded layer: its bytes are charged to the work bound whether or not it turns out to be new. */
        private void child(byte[] d, LayerKind kind, Mode mode, boolean viaBase64, int depth, long origin)
                throws SanitizeException {
            if (kind != LayerKind.INFLATED) {
                charge(d.length);
            }
            layer(d, kind, mode, viaBase64, depth, origin, false);
        }

        private void charge(long n) throws SanitizeException {
            work += n;
            if (work > workCap) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_LAYERS, part, layers);
            }
        }

        /** Room under both bounds. */
        private long room() {
            return Math.min(derivedCap - derivedBytes, workCap - work);
        }

        /**
         * How much a stream may inflate to: what is left under both bounds, at most {@link Decoders#MAX_INFLATED}.
         * Inflation stops there, so a bomb never takes more memory or time than the bounds.
         */
        private int inflateLimit() {
            return (int) Math.max(0, Math.min(Decoders.MAX_INFLATED, room()));
        }

        /**
         * Charges what a stream produced (valid or not, new or a duplicate). When a bound cut the stream, the run ends
         * with exit 8; when only {@link Decoders#MAX_INFLATED} did (the gate reads no more either), what was read
         * stands.
         */
        private Decoders.Inflated inflated(Decoders.Inflated z) throws SanitizeException {
            if (z == null) {
                return null;
            }
            boolean bounded = room() <= Decoders.MAX_INFLATED;
            charge(z.data().length);
            if (z.more() && bounded) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_LAYERS, part, layers);
            }
            return z;
        }

        /** Gives the sink every reading of one layer that its mode calls for. */
        private void read(byte[] d, LayerKind kind, Mode mode, boolean viaBase64, boolean top, long origin,
                boolean aligned) throws SanitizeException {
            boolean binary = Bytes.looksBinary(d);
            int bom = Bytes.bom(d);
            boolean bomUtf8 = bom == 3;
            boolean utf8 = (bom == 0 || bomUtf8) && Bytes.strictUtf8(d, bom, d.length);
            if (mode == Mode.ENCODED) {
                if (!binary && utf8) {
                    pieces(d, utf8Encoding(bom), kind, origin, aligned);
                    if (codec != null && !viaBase64) {
                        pieces(d, codec, kind, origin, aligned);
                    }
                }
                return;
            }
            if (mode == Mode.TEXT || !binary) {
                TextCodec.Encoding enc = top ? topEncoding(d) : EncodingDetector.detect(d, html);
                if (top && enc.legacy().isPresent()) {
                    sink.legacy(enc.charset());
                    codec = new TextCodec.Encoding(enc.form(), enc.charset(), 0, enc.step());
                }
                pieces(d, enc, kind, origin, aligned);
                if (codec != null && !top && !viaBase64 && !codec.charset().equals(enc.charset())) {
                    pieces(d, codec, kind, origin, aligned);
                }
                if (utf8 && !(enc.form() == TextCodec.Form.UTF_8 && enc.bomLength() == bom)) {
                    pieces(d, utf8Encoding(bom), kind, origin, aligned);
                }
                if (!utf8 && bom == 0 && (codec == null || viaBase64)) {
                    single(d, StandardCharsets.ISO_8859_1, kind, origin, aligned);
                    if (c1(d)) {
                        single(d, WINDOWS_1252, kind, origin, aligned);
                    }
                }
            } else if (codec != null && !viaBase64) {
                pieces(d, codec, kind, origin, aligned);
            }
            if (binary) {
                runs(d, origin, aligned);
            }
        }

        private TextCodec.Encoding utf8Encoding(int bom) {
            return new TextCodec.Encoding(TextCodec.Form.UTF_8, StandardCharsets.UTF_8, bom, EncodingDetector.Step.UTF8);
        }

        /**
         * One reading, decoded piece by piece. A line with no break within {@value #MAX_PIECE} bytes is cut at a
         * character: the piece is decoded up to the hard limit and ends at the last character that starts at least
         * {@value #CUT_SLACK} bytes before it, so no character is split whatever the encoding (a character cut by the
         * limit is never part of the piece). The next piece then starts {@value #OVERLAP} characters earlier, so any
         * token shorter than that which crosses the cut lies whole in the next piece ({@link #overlapStart}).
         */
        private void pieces(byte[] d, TextCodec.Encoding enc, LayerKind kind, long origin, boolean aligned)
                throws SanitizeException {
            boolean wide = enc.form() == TextCodec.Form.UTF_16LE || enc.form() == TextCodec.Form.UTF_16BE;
            boolean little = enc.form() == TextCodec.Form.UTF_16LE;
            TextCodec.Encoding rest = new TextCodec.Encoding(enc.form(), enc.charset(), 0, enc.step());
            int start = 0;
            while (start < d.length) {
                int end = wide ? wideBreak(d, start, enc.bomLength(), little) : narrowBreak(d, start);
                boolean hard = end < 0;
                end = Math.abs(end);
                ByteText t = TextCodec.decode(java.util.Arrays.copyOfRange(d, start, end), start == 0 ? enc : rest);
                budget.tick();
                int pos = start == 0 ? enc.bomLength() : start;
                int k = hard ? whole(t, end - start) : -1;
                if (k <= OVERLAP) {
                    lines(t.text(), d, pos, wide ? 2 : 1, little, kind, origin, aligned);
                    start = end;
                    continue;
                }
                int e = pieceEnd(t, k);
                lines(prefix(t, e), d, pos, wide ? 2 : 1, little, kind, origin, aligned);
                start += t.byteStart(overlapStart(t, e));
            }
        }

        /** A single-byte reading; an undefined byte reads as U+FFFD. */
        private void single(byte[] d, Charset cs, LayerKind kind, long origin, boolean aligned) throws SanitizeException {
            pieces(d, new TextCodec.Encoding(TextCodec.Form.LEGACY, cs, 0, EncodingDetector.Step.WINDOWS_1252), kind,
                    origin, aligned);
        }

        /**
         * Gives the sink the lines of a decoded piece that this walk has not given yet (a decoding leaves most lines
         * of a layer as they were). {@code pos} is the byte position of the piece's first character in {@code d};
         * every line feed in the text is one line-feed unit of {@code unit} bytes in {@code d}, so the position of
         * each line is known exactly.
         */
        private void lines(String text, byte[] d, int pos, int unit, boolean little, LayerKind kind, long origin,
                boolean aligned) {
            int from = 0;
            int n = text.length();
            while (from < n) {
                int nl = text.indexOf('\n', from);
                int to = nl < 0 ? n : nl + 1;
                String line = text.substring(from, to);
                if (fresh(line)) {
                    emit(line, kind, aligned ? origin + pos : origin);
                }
                if (nl >= 0) {
                    pos = afterLineFeed(d, pos, unit, little);
                }
                from = to;
            }
        }

        /** Whether a line is new to this walk; remembered by a 128-bit hash, not by its text. */
        private boolean fresh(String line) {
            long a = 0x9E3779B97F4A7C15L;
            long b = 0xC2B2AE3D27D4EB4FL ^ line.length();
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                a = (a ^ c) * 0x100000001B3L;
                a ^= a >>> 29;
                b = (b + c) * 0xFF51AFD7ED558CCDL;
                b ^= b >>> 32;
            }
            return lineHashes.add(new LineHash(a, b));
        }

        /** A piece, the piece with its references decoded, and each of them with base64-looking runs blanked. */
        private void emit(String text, LayerKind kind, long offset) {
            give(text, kind, offset);
            CharSequence un = Decoders.unescape(text);
            if (un != text) {
                give(un, LayerKind.ENTITY, offset);
            }
        }

        private void give(CharSequence text, LayerKind kind, long offset) {
            sink.text(text, kind, part, offset);
            CharSequence blank = Decoders.blankBlobs(text);
            if (blank != text) {
                sink.text(blank, kind, part, offset);
            }
        }

        /**
         * Printable ASCII runs and UTF-16LE ASCII runs of six characters or more ({@link #run}).
         */
        private void runs(byte[] d, long origin, boolean aligned) throws SanitizeException {
            int n = d.length;
            int i = 0;
            while (i < n) {
                if (!printable(d[i])) {
                    i++;
                    continue;
                }
                int j = i;
                while (j < n && printable(d[j])) {
                    j++;
                }
                run(d, i, j - i, 1, origin, aligned);
                i = j;
            }
            for (int phase = 0; phase < 2; phase++) {
                int k = phase;
                while (k + 1 < n) {
                    if (!(printable(d[k]) && d[k + 1] == 0)) {
                        k += 2;
                        continue;
                    }
                    int a = k;
                    while (k + 1 < n && printable(d[k]) && d[k + 1] == 0) {
                        k += 2;
                    }
                    run(d, a, (k - a) / 2, 2, origin, aligned);
                }
            }
        }

        /**
         * One run of {@code len} characters, one every {@code stride} bytes from {@code a}, in pieces of at most
         * {@value #MAX_PIECE} that overlap by {@value #OVERLAP} characters, as text pieces do.
         */
        private void run(byte[] d, int a, int len, int stride, long origin, boolean aligned) throws SanitizeException {
            if (len < 6) {
                return;
            }
            int k = 0;
            while (k < len) {
                int end = Math.min(len, k + MAX_PIECE);
                char[] cs = new char[end - k];
                for (int c = k; c < end; c++) {
                    cs[c - k] = (char) d[a + c * stride];
                }
                budget.tick();
                give(new String(cs), LayerKind.BINARY_RUNS, aligned ? origin + a + (long) k * stride : origin);
                if (end == len) {
                    break;
                }
                int next = end - OVERLAP;
                for (int c = next; c < end - OVERLAP / 2; c++) {
                    if (!Character.isLetterOrDigit(d[a + (c - 1) * stride])
                            || !Character.isLetterOrDigit(d[a + c * stride])) {
                        next = c;
                        break;
                    }
                }
                k = next;
            }
        }
    }

    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    private record LineHash(long a, long b) {
    }

    /** Position just after the next line-feed unit at or after {@code pos}. */
    static int afterLineFeed(byte[] d, int pos, int unit, boolean little) {
        for (int i = pos; i + unit <= d.length; i += unit) {
            int u = unit == 1 ? d[i] & 0xFF : little ? (d[i] & 0xFF) | (d[i + 1] & 0xFF) << 8 : (d[i] & 0xFF) << 8 | (d[i + 1] & 0xFF);
            if (u == '\n') {
                return i + unit;
            }
        }
        return d.length;
    }

    /** Whether any byte is in 0x80-0x9F, the only range where windows-1252 and Latin-1 differ. */
    private static boolean c1(byte[] d) {
        for (byte b : d) {
            int v = b & 0xFF;
            if (v >= 0x80 && v <= 0x9F) {
                return true;
            }
        }
        return false;
    }

    private static boolean printable(byte b) {
        return b >= 0x20 && b <= 0x7E;
    }

    /** Bytes that end a piece: they end every unit, token and reference, and stand alone in every usable charset. */
    private static boolean pieceBreak(int b) {
        return b == '\n' || b == ' ' || b == '\t' || b == '\f';
    }

    /**
     * End of the piece starting at {@code start} in a byte-oriented encoding: just after the first break byte at or
     * after {@value #PIECE} bytes. When a line has none within {@value #MAX_PIECE} bytes, minus the position
     * {@value #MAX_PIECE} bytes on: the caller then cuts at a character ({@code pieces}).
     */
    static int narrowBreak(byte[] d, int start) {
        int hard = (int) Math.min(d.length, (long) start + MAX_PIECE);
        for (int i = Math.min(d.length, start + PIECE); i < hard; i++) {
            if (pieceBreak(d[i] & 0xFF)) {
                return i + 1;
            }
        }
        return hard == d.length ? d.length : -hard;
    }

    /** The same in UTF-16, at an even distance from the end of the byte-order mark. */
    static int wideBreak(byte[] d, int start, int bom, boolean little) {
        int from = Math.max(start + PIECE, bom);
        if (((from - bom) & 1) != 0) {
            from++;
        }
        long hardL = (long) start + MAX_PIECE;
        if (((hardL - bom) & 1) != 0) {
            hardL++;
        }
        int hard = (int) Math.min(d.length, hardL);
        for (int i = from; i + 1 < hard; i += 2) {
            if (pieceBreak(unit(d, i, little))) {
                return i + 2;
            }
        }
        return hard + 1 >= d.length ? d.length : -hard;
    }

    /**
     * Number of leading items of a piece cut at {@code len} bytes that are whole characters: those that start at
     * least {@value #CUT_SLACK} bytes before the cut (the longest character of any supported encoding is 4 bytes,
     * and decoding from a character boundary never resynchronises later than that).
     */
    static int whole(ByteText t, int len) {
        int k = t.size();
        while (k > 0 && t.byteStart(k - 1) > len - CUT_SLACK) {
            k--;
        }
        return k;
    }

    /**
     * Where the piece after a cut at item {@code k} starts: {@value #OVERLAP} items before it, moved forward (by at
     * most half of that) to an item that does not continue a non-pair word or a digit run, so the overlap adds no
     * truncated word of its own. Any token of fewer than {@value #OVERLAP} / 2 characters that crosses the cut is
     * thus whole in the next piece; a longer one is tokenized in parts (the stated residue).
     */
    static int overlapStart(ByteText t, int k) {
        int s = k - OVERLAP;
        for (int i = s; i < k - OVERLAP / 2; i++) {
            if (safeStart(Uni.cls(t.codePoint(i - 1)), Uni.cls(t.codePoint(i)))) {
                return i;
            }
        }
        return s;
    }

    /**
     * Where a piece cut at item {@code k} ends: at the last item boundary within {@value #OVERLAP} / 4 items before
     * it that splits no non-pair word or digit run, so the piece adds no truncated word of its own; {@code k} when
     * there is none.
     */
    static int pieceEnd(ByteText t, int k) {
        for (int i = Math.min(k, t.size() - 1); i > k - OVERLAP / 4; i--) {
            if (safeStart(Uni.cls(t.codePoint(i - 1)), Uni.cls(t.codePoint(i)))) {
                return i;
            }
        }
        return k;
    }

    /** Whether a piece may start between characters of these classes without cutting a word or digit run short. */
    static boolean safeStart(Uni.Cls before, Uni.Cls at) {
        if (at == Uni.Cls.DIGIT) {
            return before != Uni.Cls.DIGIT;
        }
        if (at == Uni.Cls.LETTER || at == Uni.Cls.MARK) {
            return before != Uni.Cls.LETTER && before != Uni.Cls.MARK;
        }
        return true;
    }

    /** The text of the first {@code count} items. */
    static String prefix(ByteText t, int count) {
        StringBuilder b = new StringBuilder(count + 16);
        for (int i = 0; i < count; i++) {
            b.appendCodePoint(t.codePoint(i));
        }
        return b.toString();
    }

    private static int unit(byte[] d, int i, boolean little) {
        return little ? (d[i] & 0xFF) | (d[i + 1] & 0xFF) << 8 : (d[i] & 0xFF) << 8 | (d[i + 1] & 0xFF);
    }

}

package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.MemberPath;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.ByteText;
import docsan.text.EncodingDetector;
import docsan.text.TextCodec;
import docsan.text.Uni;
import docsan.zip.ZipDirectory;
import docsan.zip.ZipMember;
import docsan.zip.ZipReader;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walks a part as layers, the way a leak checker would, and hands every piece of text it can decode to a
 * {@link LayerSink} (PLAN.md 2.2, 2.3 steps 5 and 7, 3a). The same walk serves pass 1 ({@link OriginalTokens}, the
 * avoid set) and pass 3 ({@link SelfLeakCheck}), so the two sides are always read alike. Built for a single file
 * (M1-4) and extended to archives (M2-1): an archive input, and any layer that is an archive (a member, a decoded
 * base64 run), is walked member by member with {@link ZipReader}, so every refusal of PLAN.md 2.5 and every limit of
 * the run's {@link Budget} applies at every depth; see {@link #archive}. Local headers inside a layer that is not an
 * archive are read leniently, as a leak checker scans for them.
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
 * too) and is held in 1 MiB blocks; base64 runs are decoded one at a time. Fewer than {@value #MAX_LAYERS} layers.
 * These bounds are the walker's own, per part, to keep its memory and time in check. The run's limits are the
 * {@link Budget}'s: every byte a zlib or gzip stream inflates counts against {@code --max-total-bytes}
 * ({@link Budget#decoded}; no ratio, which is an archive member's); archive members count against
 * {@code --max-members}, {@code --max-total-bytes} and {@code --max-ratio} as they inflate; every archive below the
 * input is a nesting level; {@link Budget#tick} is called per layer, per piece and per member. A member larger than
 * {@link #MAX_MEMBER_BYTES} is exit 8.
 *
 * <p><b>Pass 3</b> reads the part itself in the encoding pass 1 found ({@link #pinnedTo}), not in one detected on
 * the output; an archive's members likewise, each in the encoding pass 1 found for the input member it came from
 * ({@link #recordingTo}, {@link #pinningMembers}; M2-2).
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
    /** Told about each archive member before it is read; null to read members by name alone. */
    private final Members members;
    /** Pass 1: told how each archive member was read, by its path in the input; null to tell no one. */
    private final ReadingSink recorder;
    /** Pass 3: how to read each archive member, by its path in the output; null to detect. */
    private final Readings pins;
    /** Digests of generated binary placeholders ({@link #withGenerated}); null: none. */
    private final java.util.function.Predicate<String> generated;
    /** Pass 3: the base64 runs the tool wrote, by the digest of the layer they stand in ({@link #withBlanks}). */
    private final java.util.function.Function<String, List<KeptTokens.Span>> blanks;
    /**
     * Most bytes of leniently read local entries (strays, headers inside other data) one walk reads, over all its
     * archives and layers; exit 8 beyond. The gate reads no layer above 64 MiB either.
     */
    static final long MAX_LENIENT = 64L * 1024 * 1024;
    /**
     * Most leniently read local entries one walk reads, over all its archives and layers; exit 8 beyond. Ordinary
     * archives have none; thousands of overlapping headers are a bomb (the gate stops at 4000 layers in all).
     */
    static final int MAX_LENIENT_ENTRIES = 4096;
    /** Lenient bytes and entries read in the current walk; reset by {@link #walk(Blob, LayerSink, Budget)}. */
    private long lenientBytes;
    private int lenientEntries;

    /**
     * Largest archive member walked (exit 8 beyond, {@link LogCode#LIMIT_MEMBER_SIZE}): a member is read whole into
     * one array, as a single file is. The gate reads no layer above 64 MiB at all.
     */
    public static final long MAX_MEMBER_BYTES = 256L * 1024 * 1024;

    /**
     * An archive member about to be walked.
     *
     * @param path where it lies, from the input down; null for a member of an archive found inside a member's
     *             decoded content (base64, say), which no handler writes as an archive
     */
    public record Member(int index, String name, boolean packagePart, Blob content, MemberPath path) {
    }

    /** How a member's content is walked. */
    public enum Treatment {
        /** As text, its encoding detected. */
        TEXT,
        /** As HTML: a {@code charset} declaration counts. */
        HTML,
        /**
         * Left out of the output (M2-2, D14): still walked as text, so its words join the avoid set, but a finding
         * of the kind that left it out (exit 3, 4, 5 or 6 inside it) does not end the run.
         */
        OMITTED
    }

    /**
     * Told about each member of each archive, at any depth, before its content is walked (PLAN.md 2.7: pass 1
     * classifies every member before anything is transformed). May end the run by throwing.
     */
    @FunctionalInterface
    public interface Members {
        /** @return how to walk the member's content */
        Treatment member(Member m) throws SanitizeException, IOException;

        /**
         * A member whose data cannot be read: encrypted (exit 4), an unknown method (exit 3), a local header or data
         * that disagrees with the directory (exit 5). Returns to leave the member out of the walk; throws to end
         * the run. By default the finding ends the run.
         *
         * @param path as in {@link Member#path()}
         */
        default void unreadable(int index, MemberPath path, SanitizeException e) throws SanitizeException {
            throw e;
        }
    }

    /** Pass 1's record of how each member was read ({@link #recordingTo}). */
    @FunctionalInterface
    public interface ReadingSink {
        void reading(MemberPath inputPath, MemberReading r);
    }

    /** Pass 3's source of how to read each member ({@link #pinningMembers}). */
    @FunctionalInterface
    public interface Readings {
        /** @return how pass 1 read the input member that became this output member; null to detect */
        MemberReading reading(MemberPath outputPath);
    }

    /** Exit codes a member's own data can end with (see {@link Members#unreadable}). */
    static boolean memberFinding(ExitCode c) {
        return c == ExitCode.UNSUPPORTED_TYPE || c == ExitCode.ENCRYPTED_OR_PROTECTED || c == ExitCode.CORRUPT_INPUT;
    }

    /** Exit codes that do not end the run while an omitted member is walked. */
    static boolean omittedFinding(ExitCode c) {
        return memberFinding(c) || c == ExitCode.POLICY_VIOLATION;
    }

    /**
     * @param html whether the part is HTML: its detected encoding then honours a {@code charset} declaration
     *             (PLAN.md 3f step 2), as the HTML handler will
     */
    public LayerWalker(boolean html) {
        this(html, DERIVED_FLOOR, null, null, null, null, null, null);
    }

    /** With another floor for the decoded-bytes bound, for tests. */
    LayerWalker(boolean html, long derivedFloor) {
        this(html, derivedFloor, null, null, null, null, null, null);
    }

    private LayerWalker(boolean html, long derivedFloor, TextCodec.Encoding pinned, Members members,
                        ReadingSink recorder, Readings pins, java.util.function.Predicate<String> generated,
                        java.util.function.Function<String, List<KeptTokens.Span>> blanks) {
        this.generated = generated;
        this.blanks = blanks;
        this.html = html;
        this.derivedFloor = derivedFloor;
        this.pinned = pinned;
        this.members = members;
        this.recorder = recorder;
        this.pins = pins;
    }

    /**
     * Added in review M6-4 (pass 3): the same walker, reading the layer whose bytes' SHA-256 is {@code d} with the
     * byte spans {@code byDigest.apply(d)} blanked for its token readings: the base64 runs the tool wrote there as
     * the encoding of a sanitized payload, each long and mixed enough that a leak checker blanks it too
     * ({@link KeptTokens#encoded}). What the runs encode is still decoded from the unblanked bytes.
     */
    public LayerWalker withBlanks(java.util.function.Function<String, List<KeptTokens.Span>> byDigest) {
        return new LayerWalker(html, derivedFloor, pinned, members, recorder, pins, generated, byDigest);
    }

    /**
     * The same walker, reading a part or member whose bytes' SHA-256 (lower-case hex) {@code digests} accepts as
     * {@link LayerKind#GENERATED}: a binary placeholder the tool generated (pass 3, M3-4).
     */
    public LayerWalker withGenerated(java.util.function.Predicate<String> digests) {
        return new LayerWalker(html, derivedFloor, pinned, members, recorder, pins, digests, blanks);
    }

    /** The same walker, telling {@code m} about every archive member before it is read. */
    public LayerWalker withMembers(Members m) {
        return new LayerWalker(html, derivedFloor, pinned, m, recorder, pins, generated, blanks);
    }

    /**
     * The same walker, telling {@code r} how it read each archive member that lies on a chain of archives from the
     * input down (pass 1, M2-2): HTML or not, and the encoding it detected.
     */
    public LayerWalker recordingTo(ReadingSink r) {
        return new LayerWalker(html, derivedFloor, pinned, members, r, pins, generated, blanks);
    }

    /**
     * The same walker, reading each archive member of the output as {@code r} says pass 1 read the input member it
     * came from (pass 3, M2-2), as {@link #pinnedTo} does for a single file. A member {@code r} knows nothing about
     * is read as before: HTML by its name, its encoding detected.
     */
    public LayerWalker pinningMembers(Readings r) {
        return new LayerWalker(html, derivedFloor, pinned, members, recorder, r, generated, blanks);
    }

    /**
     * The same walker, but reading the part itself in {@code enc} instead of detecting its encoding: pass 3 reads the
     * output in the encoding pass 1 found for the input, which is the one the handler wrote (the gate, too, reads both
     * in one declared encoding). Detection still applies when the output does not start with {@code enc}'s
     * byte-order mark. Null gives a walker that detects.
     */
    public LayerWalker pinnedTo(TextCodec.Encoding enc) {
        return new LayerWalker(html, derivedFloor, enc, members, recorder, pins, generated, blanks);
    }

    /**
     * The encoding the part itself is read in: what {@link LayerSink#legacy} and pass 3 go by. Null for an archive,
     * whose members are each read in their own.
     */
    public TextCodec.Encoding encodingOf(Blob b) throws IOException {
        if (ZipReader.container(b.read(0, 4))) {
            return null;
        }
        return encoding(b.bytes(), html, pinned);
    }

    private static TextCodec.Encoding encoding(byte[] d, boolean html, TextCodec.Encoding pinned) {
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

    /**
     * Walks the input: a single file is part 0, read as text; an archive (a zip or an OPC package) is walked member
     * by member, each member its own part ({@link #archive}). The input itself is depth 0 and is never
     * {@linkplain Budget#enter entered}.
     */
    public void walk(Blob b, LayerSink sink, Budget budget) throws SanitizeException, IOException {
        lenientBytes = 0;
        lenientEntries = 0;
        if (ZipReader.container(b.read(0, 4))) {
            archive(b, -1, sink, budget, false, MemberPath.ROOT);
            return;
        }
        walk(b.bytes(), 0, sink, budget);
    }

    /** Walks one part's bytes, read as text. */
    void walk(byte[] data, int partIndex, LayerSink sink, Budget budget) throws SanitizeException {
        new Walk(partIndex, sink, budget, data.length, html, pinned, null)
                .layer(data, LayerKind.RAW, Mode.TEXT, false, 0, 0, true);
    }

    /**
     * Walks an archive (PLAN.md 3a): read with {@link ZipReader}, so every refusal of PLAN.md 2.5 applies at any
     * depth; then, as a leak checker reads one (the raw container bytes themselves are not tokenized), every
     * member name, the archive comment, each member's comment and central and local extra fields
     * ({@link LayerKind#NAME}, {@link LayerKind#META}), each member's content as a part of its own, recursively, and
     * the local entries the directory does not list ({@link ZipReader#strays}), so their words join the avoid set.
     *
     * @param part  -1 for the input itself, whose members are parts 0, 1, ...; otherwise the part this archive lies
     *              in, which its members are reported under too
     * @param enter whether this archive is below the input and counts as a nesting level
     * @param path  where this archive lies ({@link MemberPath#ROOT} for the input); null for one found in a member's
     *              decoded content, whose members are neither recorded nor pinned
     */
    private void archive(Blob zip, int part, LayerSink sink, Budget budget, boolean enter, MemberPath path)
            throws SanitizeException, IOException {
        if (enter) {
            budget.enter();
        }
        try {
            Joined joined = new Joined();
            byte[] archiveComment = ZipDirectory.locate(zip).comment();
            joined.add(archiveComment);
            ZipReader z = ZipReader.open(zip, budget, e -> {
                int p = part < 0 ? e.index() : part;
                names(e.rawName(), p, sink);
                byte[] up = ZipReader.unicodeNameBytes(e.extra());
                if (up != null && up.length > 5) {
                    names(java.util.Arrays.copyOfRange(up, 5, up.length), p, sink);
                }
                meta(e.extra(), p, sink, budget);
                meta(e.comment(), p, sink, budget);
                joined.add(e.comment());
                joined.add(e.extra());
                return false;
            });
            int top = Math.max(part, 0);
            meta(archiveComment, top, sink, budget);
            ZipReader.localExtras(zip, budget, Joined.MAX_HEADERS, joined::add);
            joined.walk(top, sink, budget);
            for (ZipMember m : z.members()) {
                budget.tick();
                int p = part < 0 ? m.index() : part;
                MemberPath mp = path == null ? null : path.child(m.index());
                byte[] data;
                try {
                    meta(z.local(m).extra(), p, sink, budget);
                    if (m.directory()) {
                        continue;
                    }
                    Exact out = new Exact(m.size(), m.index());
                    z.content(m, budget, out, MAX_MEMBER_BYTES, LogCode.LIMIT_MEMBER_SIZE);
                    data = out.data();
                } catch (SanitizeException e) {
                    // The member's own data, not the archive, is at fault: the listener decides (omit or end).
                    if (members == null || !memberFinding(e.code())) {
                        throw e;
                    }
                    members.unreadable(m.index(), mp, e);
                    unreadable(zip, m, p, sink, budget);
                    continue;
                }
                String name = z.name(m);
                Treatment t = members != null
                        ? members.member(new Member(m.index(), name, z.opc(), Blob.of(data), mp))
                        : htmlName(name) ? Treatment.HTML : Treatment.TEXT;
                boolean memberHtml = t == Treatment.HTML;
                TextCodec.Encoding pin = null;
                MemberReading known = pins == null || mp == null ? null : pins.reading(mp);
                if (known != null) {
                    memberHtml = known.html();
                    pin = known.encoding();
                }
                Walk w = new Walk(p, sink, budget, data.length, memberHtml, pin, mp);
                if (t != Treatment.OMITTED) {
                    w.layer(data, LayerKind.RAW, Mode.TEXT, false, 0, 0, true);
                    continue;
                }
                try {
                    w.layer(data, LayerKind.RAW, Mode.TEXT, false, 0, 0, true);
                } catch (SanitizeException e) {
                    // Nothing of an omitted member reaches the output, so what made it omittable (a broken archive
                    // inside, say) does not end the run; but its words must still reach the avoid set (review
                    // M2-2-a): it is read again flat, its local entries leniently, as a leak checker reads it.
                    if (!omittedFinding(e.code())) {
                        throw e;
                    }
                    new Walk(p, sink, budget, data.length, memberHtml, pin, null).flat()
                            .layer(data, LayerKind.RAW, Mode.TEXT, false, 0, 0, true);
                }
            }
            // One walk, so one set of bounds, for all strays of this archive: a few kilobytes of overlapping headers
            // must not buy a fresh bound per header. Repeated bodies are walked once.
            Walk strays = new Walk(top, sink, budget, zip.length(), false, null, null);
            z.strays(budget, strays::lenientRoom, st -> {
                names(st.rawName(), top, sink);
                meta(st.extra(), top, sink, budget);
                strays.lenient(st, false, 1, 0);
            });
        } finally {
            if (enter) {
                budget.leave();
            }
        }
    }

    /**
     * A member whose data the reader refused (exit 3, 4 or 5) but which the listener left out rather than ending the
     * run (review M2-2-a): its words still join the avoid set, read as a leak checker reads a damaged entry. Its local
     * entry is read leniently (stored bytes by the local compressed size, deflate inflated as far as it goes, as
     * {@link ZipReader#strays} reads), and its raw data bytes are read as a layer of their own (text readings when
     * text, printable runs when binary). Neither reading opens an archive, so nothing in it can end the run but a
     * limit.
     */
    private void unreadable(Blob zip, ZipMember m, int part, LayerSink sink, Budget budget)
            throws SanitizeException, IOException {
        byte[] h = zip.read(m.localOffset(), ZipDirectory.LOCAL_SIZE);
        if (h.length < ZipDirectory.LOCAL_SIZE) {
            return;
        }
        long start = m.localOffset() + ZipDirectory.LOCAL_SIZE + ZipDirectory.u16(h, 26) + ZipDirectory.u16(h, 28);
        long end = Math.min(Math.min(start + m.compressedSize(), m.nextStart()), zip.length());
        long n = Math.min(Math.max(0, end - start), MAX_MEMBER_BYTES);
        Walk w = new Walk(part, sink, budget, Math.max(n, m.size() > MAX_MEMBER_BYTES ? 0 : m.size()), false, null,
                null).flat();
        ZipReader.localEntries(zip, m.localOffset(), m.localOffset() + 4, budget, w::lenientRoom,
                st -> w.lenient(st, false, 1, 0));
        if (n > 0) {
            byte[] raw = zip.read(start, (int) n);
            budget.decoded(raw.length);
            w.layer(raw, LayerKind.RAW, Mode.PLAIN, false, 1, 0, false);
        }
    }

    /** A member name, read as a leak checker reads one: UTF-8 (damage as U+FFFD) and code page 437. */
    private static void names(byte[] raw, int part, LayerSink sink) {
        if (raw.length == 0) {
            return;
        }
        String utf8 = new String(raw, StandardCharsets.UTF_8);
        String cp437 = new String(raw, ZipReader.CP437);
        sink.text(utf8, LayerKind.NAME, part, 0);
        if (!cp437.equals(utf8)) {
            sink.text(cp437, LayerKind.NAME, part, 0);
        }
    }

    /**
     * A comment or extra field on its own: every text reading, and printable runs when it looks binary. Text
     * readings even of a binary-looking field, because a leak checker may read it as text inside the joined layer
     * ({@link Joined}) when that is too large to build here.
     */
    private void meta(byte[] d, int part, LayerSink sink, Budget budget) throws SanitizeException {
        if (d.length == 0) {
            return;
        }
        new Walk(part, sink, budget, d.length, false, null, null).layer(d, LayerKind.META, Mode.TEXT, false, 1, 0, false);
    }

    /**
     * The archive's comments and extra fields as one layer, the way the gate's walker builds it: the archive comment,
     * then each directory entry's comment and extra field, then the extra field of every local header found in the
     * file, joined by line feeds (empty ones left out). Whether that layer is text is decided by its head, so a text
     * comment makes the short words of a binary extra field count. Built up to {@value #MAX_BYTES} bytes; beyond
     * that the per-field readings ({@link #meta}) stand alone, and the residue is a joined layer that a leak checker
     * would read as Latin-1 or UTF-16 as a whole.
     */
    private final class Joined {
        static final int MAX_BYTES = 16 * 1024 * 1024;
        static final int MAX_HEADERS = 65536;
        private final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        private boolean overflow;

        void add(byte[] field) {
            if (field.length == 0 || overflow) {
                return;
            }
            if (out.size() + 1L + field.length > MAX_BYTES) {
                overflow = true;
                return;
            }
            if (out.size() > 0) {
                out.write('\n');
            }
            out.writeBytes(field);
        }

        void walk(int part, LayerSink sink, Budget budget) throws SanitizeException {
            if (overflow || out.size() == 0) {
                return;
            }
            byte[] d = out.toByteArray();
            new Walk(part, sink, budget, d.length, false, null, null).layer(d, LayerKind.META, Mode.TEXT, false, 1, 0, false);
        }
    }

    /** Without a {@link Members} listener: a member is HTML when its extension says so. */
    private static boolean htmlName(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".htm") || n.endsWith(".html") || n.endsWith(".xhtml");
    }

    /** An output stream into an array of exactly the size a member's directory entry claims (the reader checks it). */
    private static final class Exact extends java.io.OutputStream {
        private final byte[] buf;
        private int n;

        Exact(long size, int index) throws SanitizeException {
            if (size > MAX_MEMBER_BYTES) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_MEMBER_SIZE, index);
            }
            buf = new byte[(int) size];
        }

        @Override
        public void write(int b) {
            buf[n++] = (byte) b;
        }

        @Override
        public void write(byte[] b, int off, int len) {
            System.arraycopy(b, off, buf, n, len);
            n += len;
        }

        byte[] data() {
            return n == buf.length ? buf : java.util.Arrays.copyOf(buf, n);
        }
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
        /** Whether this part is HTML, and the encoding pass 1 found for it (pass 3 only). */
        private final boolean partHtml;
        private final TextCodec.Encoding partPinned;
        /** The archive member this walk reads, when it lies on a chain of archives from the input down. */
        private final MemberPath memberPath;
        /** Never open an archive: read its local entries leniently instead (a member left out, review M2-2-a). */
        private boolean flat;
        /** Whether this part's own bytes are a generated placeholder ({@link #withGenerated}). */
        private boolean generatedPart;

        Walk(int part, LayerSink sink, Budget budget, long partLength, boolean partHtml, TextCodec.Encoding partPinned,
             MemberPath memberPath) {
            this.partHtml = partHtml;
            this.partPinned = partPinned;
            this.memberPath = memberPath;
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

        /** This walk, reading archives flat ({@link #flat}). */
        Walk flat() {
            flat = true;
            return this;
        }

        /**
         * @param aligned whether byte positions in {@code d} are positions in the part (only the part itself)
         */
        void layer(byte[] d, LayerKind kind, Mode mode, boolean viaBase64, int depth, long origin, boolean aligned)
                throws SanitizeException {
            boolean noContainer = noContainerNext;
            noContainerNext = false;
            String hex = java.util.HexFormat.of().formatHex(sha.digest(d));
            String key = hex + (viaBase64 ? "b" : "");
            if (depth == 0 && generated != null && generated.test(hex)) {
                generatedPart = true;
            }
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
            budget.tick();
            if (!flat && !noContainer && ZipReader.container(d)) {
                // A container's content is its members; its own bytes are compressed noise plus their names.
                try {
                    archive(Blob.of(d), part, sink, budget, true, depth == 0 ? memberPath : null);
                } catch (IOException e) {
                    throw new IllegalStateException("memory blob", e);
                }
                return;
            }
            // Pass 3 (review M6-4): the base64 runs the tool wrote in this layer are blanked for the token readings and
            // what is derived from them by unescaping; decodings (base64, data: URLs, streams) use the bytes as they are.
            // Pass 1 (review M6-4-c F1) mirrors it: the base64 of an image payload, and any other run a leak checker
            // blanks, of a data: body decoded whole is not read as words; its decoded layer is what counts.
            List<DataUrls.Found> urls = DataUrls.find(d);
            List<KeptTokens.Span> bl = blanks == null ? DataUrls.encodings(d, urls) : blanks.apply(hex);
            byte[] t = bl == null || bl.isEmpty() ? d : KeptTokens.blank(d, bl);
            read(t, kind, mode, viaBase64, depth == 0, origin, aligned);
            if (depth >= MAX_DEPTH || d.length > MAX_DERIVE) {
                return;
            }
            int next = depth + 1;
            boolean locals = Bytes.localHeader(d);
            if (flat && locals) {
                // An archive read flat is its local entries, as a leak checker falls back to reading a broken one;
                // read before the UTF-16 test, which compressed bytes can pass and which ends the derivations.
                localEntries(d, viaBase64, next, origin);
                locals = false;
            }
            // From the bytes as they are (review M6-4-c F2): the UTF-8 layer is a document of its own, blanked by its own
            // spans and searched for data: URLs, which in UTF-16 bytes cannot be found.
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
            byte[] ent = Decoders.unescape(t);
            if (ent != null) {
                child(ent, LayerKind.ENTITY, mode, viaBase64, next, origin);
            }
            byte[] pct = Decoders.unpercent(t);
            if (pct != null) {
                child(pct, LayerKind.PERCENT, mode, viaBase64, next, origin);
            }
            byte[] bsl = Decoders.unbackslash(t);
            if (bsl != null) {
                child(bsl, LayerKind.BACKSLASH, mode, viaBase64, next, origin);
            }
            if (locals) {
                // Local entries of an archive embedded at some offset (or a stray header): read leniently, as a leak
                // checker scans for them. They only add words to the avoid set.
                localEntries(d, viaBase64, next, origin);
            }
            // data: URLs (review M6-4-a F1, F2): each body decoded whole, as the handler decodes it, its payload read with
            // the real sink (an archive opened, a declared charset honoured), the line breaks of a wrapped base64 body
            // reported as cuts. A line of such a body is still read as a base64 run, as a leak checker reads it, but is
            // never opened as an archive: alone it is a piece of one.
            for (DataUrls.Found f : urls) {
                if (f.charset() != null && !f.charset().equals(java.nio.charset.StandardCharsets.UTF_8)
                        && TextCodec.usable(f.charset())) {
                    sink.legacy(f.charset());
                }
                DataUrls.cuts(f, sink);
                DataUrls.differs(f, sink);
                noContainerNext = !f.archive();
                child(f.payload(), f.base64() ? LayerKind.BASE64 : LayerKind.PERCENT, encoded, f.base64(), next, origin);
                noContainerNext = false;
                byte[] utf8 = DataUrls.asUtf8(f);
                if (utf8 != null) {
                    child(utf8, f.base64() ? LayerKind.BASE64 : LayerKind.PERCENT, encoded, f.base64(), next, origin);
                }
            }
            int u = 0;
            for (Decoders.Decoded r = Decoders.nextBase64Run(d, 0); r != null; r = Decoders.nextBase64Run(d, r.end())) {
                while (u < urls.size() && urls.get(u).end() <= r.start()) {
                    u++;
                }
                noContainerNext = u < urls.size() && r.start() >= urls.get(u).bodyStart();
                child(r.data(), LayerKind.BASE64, encoded, true, next, aligned ? r.start() : origin);
                noContainerNext = false;
            }
        }

        /** Set right before a child that must not be opened as an archive; read and cleared by {@link #layer}. */
        private boolean noContainerNext;


        /** Every local entry in {@code d}, read leniently with its name and extra field. */
        private void localEntries(byte[] d, boolean viaBase64, int next, long origin) throws SanitizeException {
            try {
                ZipReader.localEntries(Blob.of(d), 0, d.length, budget, this::lenientRoom, st -> {
                    names(st.rawName(), part, sink);
                    meta(st.extra(), part, sink, budget);
                    lenient(st, viaBase64, next, origin);
                });
            } catch (IOException e) {
                throw new IllegalStateException("memory blob", e);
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

        /** How much one more leniently read local entry's body may hold: this walk's room and the run's. */
        long lenientRoom() {
            return Math.max(0, Math.min(room(), MAX_LENIENT - lenientBytes));
        }

        /**
         * A leniently read local entry's body: charged to this walk's work and to the run's lenient bytes, then read
         * as a layer. A body cut short by either bound, the run's lenient bytes past {@link #MAX_LENIENT} or its
         * lenient entries past {@link #MAX_LENIENT_ENTRIES} end the run with exit 8 rather than reading less.
         */
        void lenient(ZipReader.Stray st, boolean viaBase64, int depth, long origin) throws SanitizeException {
            int n = st.body().length;
            lenientBytes += n;
            charge(n);
            if (st.cut() || lenientBytes > MAX_LENIENT || ++lenientEntries > MAX_LENIENT_ENTRIES) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_LAYERS, part, layers);
            }
            layer(st.body(), LayerKind.INFLATED, Mode.PLAIN, viaBase64, depth, origin, false);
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
            budget.decoded(z.data().length);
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
                TextCodec.Encoding enc = top ? encoding(d, partHtml, partPinned) : EncodingDetector.detect(d, partHtml);
                if (top && recorder != null && memberPath != null) {
                    recorder.reading(memberPath, new MemberReading(partHtml, enc));
                }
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

        private void give(CharSequence text, LayerKind kind0, long offset) {
            LayerKind kind = generatedPart ? LayerKind.GENERATED : kind0;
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

package docsan.zip;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.Uni;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The archive reader (PLAN.md 2.5), driven by the central directory only. {@link #open} reads the whole directory
 * and refuses, before any member is read:
 * <ul>
 *   <li>a damaged structure (exit 5, {@link ZipDirectory});</li>
 *   <li>a name that is empty, absolute, has a {@code ..} segment, a backslash, a drive letter or a NUL; two names
 *       equal after NFC and case folding (a trailing {@code /} ignored); a symbolic link or another non-regular file
 *       in the Unix mode bits (exit 6, CONTRACT 1.3);</li>
 *   <li>more members than {@code --max-members} across the run, and members whose data overlap (exit 8).</li>
 * </ul>
 * Reading a member ({@link #content}) checks its local header, refuses encryption (exit 4) and unknown methods
 * (exit 3), and meters every inflated byte through the run's {@link Budget} ({@code --max-total-bytes},
 * {@code --max-ratio}).
 *
 * <p>Bytes before the first entry, between entries and after the end record are never read as members. Entries on
 * disk that the directory does not list ({@link #strays}) are offered to pass 1 only, so their words join the avoid
 * set; they never reach an output.
 *
 * <p>Memory: a fixed record per entry and a 128-bit hash per name; names, extra fields and comments are read again
 * from the archive when asked for. Not thread-safe.
 */
public final class ZipReader {
    /** The charset of names without flag bit 11 (APPNOTE 4.4.4, appendix D). */
    public static final Charset CP437 = Charset.forName("IBM437");
    /** Unix file-type bits in the high half of the external attributes. */
    private static final long S_IFMT = 0170000;
    private static final long S_IFREG = 0100000;
    private static final long S_IFDIR = 0040000;
    /** Most bytes a stray entry's body is read to (the gate stops at the same size). */
    public static final int MAX_STRAY_BYTES = 64 * 1024 * 1024;
    /** Most stray entries read per archive; the scan stops there (the gate reads at most 4000 layers in all). */
    public static final int MAX_STRAYS = 4096;

    private final Blob blob;
    private final ZipDirectory dir;
    private final List<ZipMember> members;
    private final boolean opc;

    private ZipReader(Blob blob, ZipDirectory dir, List<ZipMember> members, boolean opc) {
        this.blob = blob;
        this.dir = dir;
        this.members = members;
        this.opc = opc;
    }

    /** Whether {@code head} starts like an archive this reader opens. */
    public static boolean container(byte[] head) {
        return ZipDirectory.container(head);
    }

    /** Reads and checks the directory; every entry counts as a member against {@code budget}. */
    public static ZipReader open(Blob blob, Budget budget) throws SanitizeException, IOException {
        return open(blob, budget, null);
    }

    /**
     * The same, also showing each entry (with its name, extra field and comment) to {@code peek} as the directory
     * streams past, after it passed the checks. Pass 1 tokenizes them there.
     */
    public static ZipReader open(Blob blob, Budget budget, ZipDirectory.Visitor peek)
            throws SanitizeException, IOException {
        ZipDirectory dir = ZipDirectory.locate(blob);
        List<ZipMember> list = new ArrayList<>((int) Math.min(dir.count(), 4096));
        Set<NameKey> names = new HashSet<>();
        MessageDigest sha = sha256();
        boolean[] opc = {false};
        dir.entries(blob, e -> {
            budget.member();
            budget.tick();
            int i = e.index();
            String name = decodeName(e.rawName(), e.utf8(), i);
            checkName(name, i);
            long type = (e.external() >>> 16) & S_IFMT;
            if (type != 0 && type != S_IFREG && type != S_IFDIR) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.ZIP_LINK, i);
            }
            // A Unicode Path field (0x7075) is the name many readers use instead: it gets the same checks.
            String unicode = unicodeName(e.extra(), i);
            if (unicode != null) {
                checkName(unicode, i);
            }
            NameKey k1 = key(sha, name);
            NameKey k2 = unicode == null ? k1 : key(sha, unicode);
            if (names.contains(k1) || names.contains(k2)) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME, i);
            }
            names.add(k1);
            names.add(k2);
            boolean folder = name.endsWith("/");
            if (folder && e.size() != 0) {
                throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
            }
            if (name.equalsIgnoreCase("[Content_Types].xml")) {
                opc[0] = true;
            }
            list.add(new ZipMember(i, e.entryOffset(), e.madeBy(), e.flags(), e.method(), e.crc(), e.compressedSize(),
                    e.size(), e.localOffset(), e.external(), e.aes(), e.rawName().length, e.extra().length,
                    e.comment().length, folder, -1));
            if (peek != null) {
                peek.visit(e);
            }
            return false;
        });
        return new ZipReader(blob, dir, withNextStarts(list, dir.offset()), opc[0]);
    }

    /**
     * Each member's {@code nextStart}: the next local header by position, or the directory. Two members at one
     * offset, or a member whose header, name and data cannot fit before the next one, overlap (exit 8).
     */
    private static List<ZipMember> withNextStarts(List<ZipMember> list, long dirOffset) throws SanitizeException {
        Integer[] order = new Integer[list.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Long.compare(list.get(a).localOffset(), list.get(b).localOffset()));
        ZipMember[] out = new ZipMember[list.size()];
        for (int k = 0; k < order.length; k++) {
            ZipMember m = list.get(order[k]);
            long next = k + 1 < order.length ? list.get(order[k + 1]).localOffset() : dirOffset;
            long minEnd = m.localOffset() + ZipDirectory.LOCAL_SIZE + m.nameLength() + m.compressedSize();
            if (next <= m.localOffset() || minEnd > next) {
                if (minEnd > dirOffset) {
                    throw ZipDirectory.corrupt(LogCode.ZIP_BOUNDS, m.index());
                }
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OVERLAP, m.index());
            }
            out[order[k]] = new ZipMember(m.index(), m.entryOffset(), m.madeBy(), m.flags(), m.method(), m.crc(),
                    m.compressedSize(), m.size(), m.localOffset(), m.external(), m.aes(), m.nameLength(),
                    m.extraLength(), m.commentLength(), m.directory(), next);
        }
        return Collections.unmodifiableList(Arrays.asList(out));
    }

    private static NameKey key(MessageDigest sha, String name) {
        String key = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        byte[] h = sha.digest(Uni.norm(key).getBytes(StandardCharsets.UTF_8));
        return new NameKey(ZipDirectory.u64(h, 0), ZipDirectory.u64(h, 8));
    }

    /** Extra-field id of the Info-ZIP Unicode Path field. */
    static final int EXTRA_UNICODE_PATH = 0x7075;

    /**
     * The name in a central extra field's Unicode Path field (version 1), or null when there is none. A field too
     * short for its version and CRC, or a version 1 name that is not UTF-8, is exit 5 (Python's reader refuses both).
     * The CRC of the raw name is not required to match: whichever name a reader takes, it is checked.
     */
    static String unicodeName(byte[] extra, int index) throws SanitizeException {
        byte[] raw = unicodeNameBytes(extra);
        if (raw == null) {
            return null;
        }
        if (raw.length < 5) {
            throw ZipDirectory.corrupt(LogCode.ZIP_DIRECTORY_ENTRY, index);
        }
        if (raw[0] != 1) {
            return null;
        }
        String n = decodeName(Arrays.copyOfRange(raw, 5, raw.length), true, index);
        return n.isEmpty() ? null : n;
    }

    /**
     * The whole data of the first Unicode Path field (0x7075) in an extra field: version, name CRC, then the name.
     * Null when there is none. Lenient: for reading names as a leak checker does.
     */
    public static byte[] unicodeNameBytes(byte[] extra) {
        for (int p = 0; p + 4 <= extra.length; ) {
            int id = ZipDirectory.u16(extra, p);
            int sz = ZipDirectory.u16(extra, p + 2);
            if (id == EXTRA_UNICODE_PATH) {
                return Arrays.copyOfRange(extra, p + 4, Math.min(extra.length, p + 4 + sz));
            }
            p += 4 + sz;
        }
        return null;
    }

    /** Name as written: UTF-8 when flag bit 11 says so (invalid UTF-8 is exit 5), otherwise code page 437. */
    static String decodeName(byte[] raw, boolean utf8, int index) throws SanitizeException {
        if (!utf8) {
            return new String(raw, CP437);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            throw ZipDirectory.corrupt(LogCode.ZIP_DIRECTORY_ENTRY, index);
        }
    }

    /** CONTRACT 1.3 "unsafe paths", for one decoded name. */
    static void checkName(String name, int index) throws SanitizeException {
        boolean unsafe = name.isEmpty()
                || name.indexOf('\0') >= 0
                || name.indexOf('\\') >= 0
                || name.charAt(0) == '/'
                || (name.length() >= 2 && name.charAt(1) == ':' && asciiLetter(name.charAt(0)));
        if (!unsafe) {
            for (String seg : name.split("/", -1)) {
                if (seg.equals("..")) {
                    unsafe = true;
                    break;
                }
            }
        }
        if (unsafe) {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.ZIP_UNSAFE_NAME, index);
        }
    }

    private static boolean asciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private record NameKey(long a, long b) {
    }

    /** The members in directory order. */
    public List<ZipMember> members() {
        return members;
    }

    public int size() {
        return members.size();
    }

    /** Whether a member is named {@code [Content_Types].xml}: an OPC package, whose members are parts. */
    public boolean opc() {
        return opc;
    }

    /** The archive comment. */
    public byte[] comment() {
        return dir.comment();
    }

    /** The member's name as the directory stores it. */
    public byte[] rawName(ZipMember m) throws IOException {
        return blob.read(m.entryOffset() + ZipDirectory.CENTRAL_SIZE, m.nameLength());
    }

    /** The member's name, decoded as {@link #open} checked it. */
    public String name(ZipMember m) throws IOException, SanitizeException {
        return decodeName(rawName(m), m.utf8(), m.index());
    }

    /** The member's central extra field. */
    public byte[] extra(ZipMember m) throws IOException {
        return blob.read(m.entryOffset() + ZipDirectory.CENTRAL_SIZE + m.nameLength(), m.extraLength());
    }

    /** The member's comment. */
    public byte[] comment(ZipMember m) throws IOException {
        return blob.read(m.entryOffset() + ZipDirectory.CENTRAL_SIZE + m.nameLength() + m.extraLength(),
                m.commentLength());
    }

    private ZipDirectory.Entry entry(ZipMember m) throws IOException {
        return new ZipDirectory.Entry(m.index(), m.entryOffset(), m.madeBy(), m.flags(), m.method(), m.crc(),
                m.compressedSize(), m.size(), m.localOffset(), m.external(), m.aes(), rawName(m), new byte[0],
                new byte[0]);
    }

    /** The member's checked local header (exit 5, 4 or 3 as {@link ZipData#local} says). */
    public ZipData.Local local(ZipMember m) throws SanitizeException, IOException {
        return ZipData.local(blob, entry(m), dir.offset());
    }

    /**
     * Writes the member's data to {@code out}, metered by {@code budget}. A member whose directory entry claims more
     * than {@code cap} bytes is exit 8 with {@code capCode}.
     */
    public long content(ZipMember m, Budget budget, OutputStream out, long cap, LogCode capCode)
            throws SanitizeException, IOException {
        ZipDirectory.Entry e = entry(m);
        ZipData.Local local = ZipData.local(blob, e, dir.offset());
        try {
            return ZipData.read(blob, e, local, m.nextStart(), budget::inflated, out, cap, false, capCode);
        } catch (SanitizeException x) {
            if (x.reason() == LogCode.LIMIT_RATIO && x.numbers().length == 0) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_RATIO, m.index());
            }
            throw x;
        }
    }

    /**
     * A local entry the directory does not list, read leniently. {@code cut} is set when the body was stopped by the
     * caller's room rather than by its own end or {@link #MAX_STRAY_BYTES}.
     */
    public record Stray(long offset, byte[] rawName, byte[] extra, byte[] body, boolean cut) {
    }

    /** Receives strays. */
    @FunctionalInterface
    public interface StrayVisitor {
        void stray(Stray s) throws SanitizeException, IOException;
    }

    /**
     * Local headers found outside every listed member's header and data (before the first, between members, in or
     * after the directory), the way a leak checker scans for them (zip/Z05). Read leniently: a damaged one gives what
     * could be read, never an error. Each body is read to at most {@code room} bytes, asked before each stray, and is
     * charged to {@code budget} as decoded bytes. For pass 1 only.
     */
    public void strays(Budget budget, LongSupplier room, StrayVisitor v) throws SanitizeException, IOException {
        List<long[]> taken = new ArrayList<>();
        for (ZipMember m : members) {
            long end = m.localOffset() + ZipDirectory.LOCAL_SIZE + m.nameLength() + m.compressedSize();
            byte[] h = blob.read(m.localOffset(), ZipDirectory.LOCAL_SIZE);
            if (h.length == ZipDirectory.LOCAL_SIZE) {
                end += ZipDirectory.u16(h, 28);
            }
            taken.add(new long[] {m.localOffset(), Math.min(end, m.nextStart())});
        }
        taken.sort((a, b) -> Long.compare(a[0], b[0]));
        long from = 0;
        List<Long> found = new ArrayList<>();
        for (long[] t : taken) {
            scan(blob, from, t[0], budget, found, MAX_STRAYS);
            from = Math.max(from, t[1]);
        }
        scan(blob, from, blob.length(), budget, found, MAX_STRAYS);
        visit(blob, found, budget, room, v);
    }

    /**
     * Every local header starting in {@code [from, to)} of {@code blob}, read leniently as {@link #strays} reads
     * them: for data that is not an archive this reader opens but holds local headers (an archive with bytes before
     * it, say).
     */
    public static void localEntries(Blob blob, long from, long to, Budget budget, LongSupplier room, StrayVisitor v)
            throws SanitizeException, IOException {
        List<Long> found = new ArrayList<>();
        scan(blob, from, to, budget, found, MAX_STRAYS);
        visit(blob, found, budget, room, v);
    }

    /** Receives the extra field of a local header. */
    @FunctionalInterface
    public interface ExtraVisitor {
        void extra(byte[] extra) throws SanitizeException;
    }

    /**
     * The extra field of every local header anywhere in {@code blob} (listed or not, inside member data too), in
     * file order, as a leak checker's local scan collects them; at most {@code max} headers. Nothing else is read.
     */
    public static void localExtras(Blob blob, Budget budget, int max, ExtraVisitor v) throws SanitizeException, IOException {
        List<Long> found = new ArrayList<>();
        scan(blob, 0, blob.length(), budget, found, max);
        for (long at : found) {
            byte[] h = blob.read(at, ZipDirectory.LOCAL_SIZE);
            if (h.length < ZipDirectory.LOCAL_SIZE) {
                continue;
            }
            int nameLen = ZipDirectory.u16(h, 26);
            int extraLen = ZipDirectory.u16(h, 28);
            byte[] extra = blob.read(at + ZipDirectory.LOCAL_SIZE + nameLen, extraLen);
            if (extra.length > 0) {
                v.extra(extra);
            }
        }
    }

    private static void visit(Blob blob, List<Long> found, Budget budget, LongSupplier room, StrayVisitor v)
            throws SanitizeException, IOException {
        for (long at : found) {
            Stray s = readStray(blob, at, budget, Math.max(0, Math.min(MAX_STRAY_BYTES, room.getAsLong())));
            if (s != null) {
                v.stray(s);
            }
        }
    }

    /** Signatures of local headers starting in {@code [from, to)}, until {@code found} holds {@code max}. */
    private static void scan(Blob blob, long from, long to, Budget budget, List<Long> found, int max)
            throws SanitizeException, IOException {
        if (to - from < 4 || found.size() >= max) {
            return;
        }
        try (InputStream in = blob.open()) {
            in.skipNBytes(from);
            byte[] buf = new byte[65536];
            long pos = from;
            int carry = 0;
            while (pos + carry < to) {
                int want = (int) Math.min(buf.length - carry, to - pos - carry);
                int n = in.readNBytes(buf, carry, want);
                if (n <= 0) {
                    break;
                }
                int len = carry + n;
                for (int i = 0; i + 3 < len; i++) {
                    if (buf[i] == 'P' && buf[i + 1] == 'K' && buf[i + 2] == 3 && buf[i + 3] == 4) {
                        found.add(pos + i);
                        if (found.size() >= max) {
                            return;
                        }
                    }
                }
                int keep = Math.min(3, len);
                System.arraycopy(buf, len - keep, buf, 0, keep);
                pos += len - keep;
                carry = keep;
                budget.tick();
            }
        }
    }

    private static Stray readStray(Blob blob, long at, Budget budget, long limit) throws SanitizeException, IOException {
        byte[] h = blob.read(at, ZipDirectory.LOCAL_SIZE);
        if (h.length < ZipDirectory.LOCAL_SIZE) {
            return null;
        }
        int method = ZipDirectory.u16(h, 8);
        long csize = ZipDirectory.u32(h, 18) & 0xFFFFFFFFL;
        int nameLen = ZipDirectory.u16(h, 26);
        int extraLen = ZipDirectory.u16(h, 28);
        byte[] name = blob.read(at + ZipDirectory.LOCAL_SIZE, nameLen);
        byte[] extra = blob.read(at + ZipDirectory.LOCAL_SIZE + nameLen, extraLen);
        long start = at + ZipDirectory.LOCAL_SIZE + nameLen + extraLen;
        byte[] body = new byte[0];
        boolean cut = false;
        if (start <= blob.length()) {
            long avail = blob.length() - start;
            if (method == 0) {
                long n = Math.min(MAX_STRAY_BYTES, Math.min(csize, avail));
                cut = n > limit;
                body = blob.read(start, (int) Math.min(n, limit));
            } else if (method == 8) {
                boolean[] more = {false};
                body = inflateLeniently(blob, start, csize == 0 ? avail : Math.min(csize, avail), limit, budget, more);
                cut = more[0] && limit < MAX_STRAY_BYTES;
            }
        }
        budget.decoded(body.length);
        return new Stray(at, name, extra, body, cut);
    }

    /**
     * Raw deflate from {@code start}, at most {@code csize} input bytes and {@code limit} output; {@code more[0]} is
     * set when output remained past {@code limit}.
     */
    private static byte[] inflateLeniently(Blob blob, long start, long csize, long limit, Budget budget, boolean[] more)
            throws SanitizeException, IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Inflater inf = new Inflater(true);
        try (InputStream in = blob.open()) {
            in.skipNBytes(start);
            byte[] buf = new byte[8192];
            byte[] ob = new byte[16384];
            long left = csize;
            while (!inf.finished()) {
                if (inf.needsInput()) {
                    if (left <= 0) {
                        break;
                    }
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n <= 0) {
                        break;
                    }
                    left -= n;
                    inf.setInput(buf, 0, n);
                }
                if (out.size() >= limit) {
                    more[0] = inf.inflate(ob, 0, 1) > 0;
                    if (more[0] || !inf.needsInput()) {
                        break;
                    }
                    continue;
                }
                int n = inf.inflate(ob, 0, (int) Math.min(ob.length, limit - out.size()));
                if (n == 0 && (inf.needsDictionary() || (inf.needsInput() && left <= 0))) {
                    break;
                }
                out.write(ob, 0, n);
                budget.tick();
            }
        } catch (DataFormatException e) {
            // keep what inflated before the damage
        } finally {
            inf.end();
        }
        return out.toByteArray();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }
}

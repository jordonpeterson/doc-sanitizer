package docsan.detect;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Just enough of a zip reader to tell what a {@code PK} file is (PLAN.md 2.4): the central directory, and the
 * content of the few members detection needs. Driven by the central directory; checks each read member's local
 * header against it, its size and CRC, and the run's limits while inflating. It does not judge names, duplicates or
 * any member it does not read: that is the archive reader's job (M2-1), which replaces this class.
 *
 * <p>Failures are {@link SanitizeException}s: exit 5 for a damaged structure, 4 for an encrypted member that had to
 * be read, 3 for an unknown compression method (D13 item 4), 8 for a limit.
 */
final class ZipPeek {
    static final int SIG_LOCAL = 0x04034b50;
    static final int SIG_CENTRAL = 0x02014b50;
    static final int SIG_END = 0x06054b50;
    static final int SIG_END64 = 0x06064b50;
    static final int SIG_END64_LOCATOR = 0x07064b50;
    private static final int END_SIZE = 22;
    private static final int MAX_COMMENT = 0xFFFF;
    /** D13 item 1: the ratio is tested once a member has inflated past this. */
    static final long RATIO_FLOOR = 1024 * 1024;
    /**
     * Most bytes detection inflates from one member (exit 8 beyond). A package's root parts are far smaller: a
     * content-types part listing 10000 parts is under 2 MiB.
     */
    static final long READ_CAP = 16L * 1024 * 1024;

    /** Names, lower case, that {@link #entries} keeps; every other entry there has a null name. */
    static final java.util.Set<String> KEPT_NAMES = java.util.Set.of("[content_types].xml", "_rels/.rels", "mimetype");

    /**
     * A central-directory entry. {@code name} is decoded for matching only (UTF-8 when flagged, else Latin-1);
     * {@code name} and {@code rawName} are null in {@link #entries} unless the name is one of {@link #KEPT_NAMES}.
     */
    record Entry(int index, String name, byte[] rawName, int flags, int method, long crc, long compressedSize,
                 long size, long localOffset, boolean aes) {
        Entry withoutName() {
            return new Entry(index, null, null, flags, method, crc, compressedSize, size, localOffset, aes);
        }

        boolean encrypted() {
            return (flags & 0x0001) != 0 || (flags & 0x0040) != 0 || aes;
        }
    }

    private final Blob blob;
    private final Limits limits;
    /** The first directory entry, its name kept only when it is one of {@link #KEPT_NAMES}. */
    private Entry first;
    /** The first entry of each of {@link #KEPT_NAMES} present, by lower-cased name. Nothing else is kept. */
    private final java.util.Map<String, Entry> kept = new java.util.LinkedHashMap<>();
    private final long directoryOffset;
    private final long directorySize;
    private final long entryCount;
    private long inflated;

    private ZipPeek(Blob blob, Limits limits, long directoryOffset, long directorySize, long entryCount) {
        this.blob = blob;
        this.limits = limits;
        this.directoryOffset = directoryOffset;
        this.directorySize = directorySize;
        this.entryCount = entryCount;
    }

    static boolean signature(byte[] head) {
        return head.length >= 4 && head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 3 && head[3] == 4) || (head[2] == 5 && head[3] == 6) || (head[2] == 7 && head[3] == 8));
    }

    /** Entries in the directory. */
    long count() {
        return entryCount;
    }

    /** Entries held with their names: at most one per name of {@link #KEPT_NAMES}. */
    int retained() {
        return kept.size();
    }

    /** The first entry, or null for an empty archive. Its name is null unless it is one of {@link #KEPT_NAMES}. */
    Entry first() {
        return first;
    }

    /** The first entry whose name equals {@code name} ignoring ASCII case, or null. Other names cost a rescan. */
    Entry find(String name) throws SanitizeException, IOException {
        String key = name.toLowerCase(java.util.Locale.ROOT);
        if (KEPT_NAMES.contains(key)) {
            return kept.get(key);
        }
        Entry[] found = new Entry[1];
        walk(e -> {
            if (e.name().equalsIgnoreCase(name)) {
                found[0] = e;
                return true;
            }
            return false;
        });
        return found[0];
    }

    static ZipPeek open(Blob blob, Limits limits) throws SanitizeException, IOException {
        long len = blob.length();
        if (len < END_SIZE) {
            throw corrupt(LogCode.ZIP_NO_END_RECORD);
        }
        int tailLen = (int) Math.min(len, END_SIZE + MAX_COMMENT + 20L);
        long tailStart = len - tailLen;
        byte[] tail = blob.read(tailStart, tailLen);
        int at = -1;
        for (int i = tail.length - END_SIZE; i >= 0; i--) {
            if (u32(tail, i) == SIG_END && i + END_SIZE + u16(tail, i + 20) <= tail.length) {
                at = i;
                break;
            }
        }
        if (at < 0) {
            throw corrupt(LogCode.ZIP_NO_END_RECORD);
        }
        long endPos = tailStart + at;
        int disk = u16(tail, at + 4);
        int cdDisk = u16(tail, at + 6);
        long count = u16(tail, at + 10);
        long cdSize = u32(tail, at + 12) & 0xFFFFFFFFL;
        long cdOffset = u32(tail, at + 16) & 0xFFFFFFFFL;
        long cdEnd = endPos;
        if (count == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            int loc = at - 20;
            if (loc >= 0 && u32(tail, loc) == SIG_END64_LOCATOR) {
                long z64 = u64(tail, loc + 8);
                if (z64 < 0 || z64 + 56 > endPos - 20) {
                    throw corrupt(LogCode.ZIP_BOUNDS);
                }
                byte[] r = blob.read(z64, 56);
                if (r.length < 56 || u32(r, 0) != SIG_END64) {
                    throw corrupt(LogCode.ZIP_NO_END_RECORD);
                }
                disk = u32(r, 16);
                cdDisk = u32(r, 20);
                count = u64(r, 32);
                cdSize = u64(r, 40);
                cdOffset = u64(r, 48);
                cdEnd = z64;
            }
        }
        if (disk != 0 || cdDisk != 0) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        if (count < 0 || cdSize < 0 || cdOffset < 0 || cdOffset > cdEnd || cdSize > cdEnd - cdOffset) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        if (count > limits.maxMembers()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_MEMBERS, count);
        }
        if (count > cdSize / 46) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        ZipPeek zip = new ZipPeek(blob, limits, cdOffset, cdSize, count);
        // A fixed number of entries is kept, whatever the directory holds: the first, and the first of each name
        // detection looks up. A directory may hold 10000 names of 64 KiB each.
        zip.walk(e -> {
            String key = e.name().toLowerCase(java.util.Locale.ROOT);
            boolean wanted = KEPT_NAMES.contains(key);
            if (e.index() == 0) {
                zip.first = wanted ? e : e.withoutName();
            }
            if (wanted) {
                zip.kept.putIfAbsent(key, e);
            }
            return false;
        });
        return zip;
    }

    /** Called for each directory entry, name included; returns true to stop. */
    @FunctionalInterface
    interface Visitor {
        boolean visit(Entry e) throws SanitizeException, IOException;
    }

    /** Streams the central directory from the start, checking each entry as it goes. */
    private void walk(Visitor v) throws SanitizeException, IOException {
        long count = entryCount;
        try (InputStream in = blob.open()) {
            in.skipNBytes(directoryOffset);
            long consumed = 0;
            for (int i = 0; i < count; i++) {
                byte[] h = readFully(in, 46, i);
                consumed += 46;
                if (u32(h, 0) != SIG_CENTRAL) {
                    throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                }
                int flags = u16(h, 8);
                int method = u16(h, 10);
                long crc = u32(h, 16) & 0xFFFFFFFFL;
                long csize = u32(h, 20) & 0xFFFFFFFFL;
                long usize = u32(h, 24) & 0xFFFFFFFFL;
                int nameLen = u16(h, 28);
                int extraLen = u16(h, 30);
                int commentLen = u16(h, 32);
                long local = u32(h, 42) & 0xFFFFFFFFL;
                consumed += (long) nameLen + extraLen + commentLen;
                if (consumed > directorySize) {
                    throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                }
                byte[] rawName = readFully(in, nameLen, i);
                byte[] extra = readFully(in, extraLen, i);
                in.skipNBytes(commentLen);
                boolean aes = false;
                int p = 0;
                while (p + 4 <= extra.length) {
                    int id = u16(extra, p);
                    int size = u16(extra, p + 2);
                    if (p + 4 + size > extra.length) {
                        throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                    }
                    if (id == 0x0001) {
                        int q = p + 4;
                        if (usize == 0xFFFFFFFFL) {
                            usize = need64(extra, q, p + 4 + size, i);
                            q += 8;
                        }
                        if (csize == 0xFFFFFFFFL) {
                            csize = need64(extra, q, p + 4 + size, i);
                            q += 8;
                        }
                        if (local == 0xFFFFFFFFL) {
                            local = need64(extra, q, p + 4 + size, i);
                        }
                    } else if (id == 0x9901) {
                        aes = true;
                    }
                    p += 4 + size;
                }
                String name = (flags & 0x0800) != 0
                        ? new String(rawName, StandardCharsets.UTF_8)
                        : new String(rawName, StandardCharsets.ISO_8859_1);
                if (usize < 0 || csize < 0 || local < 0 || local >= directoryOffset) {
                    throw corrupt(LogCode.ZIP_BOUNDS, i);
                }
                if (v.visit(new Entry(i, name, rawName, flags, method, crc, csize, usize, local, aes))) {
                    return;
                }
            }
        } catch (EOFException e) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
    }

    /**
     * The first entry whose name, percent escapes decoded as OPC reads them, satisfies {@code test}; found by reading
     * the directory again, so no name but the match is kept. Null when none does.
     */
    Entry findDecoded(java.util.function.Predicate<String> test) throws SanitizeException, IOException {
        Entry[] found = new Entry[1];
        walk(e -> {
            String n = OpcProbe.decode(e.name());
            if (n != null && test.test(n)) {
                found[0] = e;
                return true;
            }
            return false;
        });
        return found[0];
    }

    /**
     * The inflated content of {@code e}, of at most {@code cap} bytes: a larger member is read only up to
     * {@code cap} when {@code truncate} is set, and is a limit otherwise.
     */
    byte[] content(Entry e, long cap, boolean truncate) throws SanitizeException, IOException {
        if (e.rawName() == null) {
            throw new IllegalArgumentException("entry without its name: find it by name first");
        }
        int i = e.index();
        byte[] h = blob.read(e.localOffset(), 30);
        if (h.length < 30 || u32(h, 0) != SIG_LOCAL) {
            throw corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        int lflags = u16(h, 6);
        int lmethod = u16(h, 8);
        int nameLen = u16(h, 26);
        int extraLen = u16(h, 28);
        byte[] lname = blob.read(e.localOffset() + 30, nameLen);
        if (lmethod != e.method() || ((lflags ^ e.flags()) & 0x0001) != 0 || !Arrays.equals(lname, e.rawName())) {
            throw corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        if (e.encrypted()) {
            throw new SanitizeException(ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER, i);
        }
        if (e.method() != 0 && e.method() != 8) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_ZIP_METHOD, i);
        }
        long dataStart = e.localOffset() + 30 + nameLen + extraLen;
        if (dataStart > directoryOffset || e.compressedSize() > directoryOffset - dataStart) {
            throw corrupt(LogCode.ZIP_BOUNDS, i);
        }
        if (e.method() == 0 && e.compressedSize() != e.size()) {
            throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
        }
        if (e.size() > cap && !truncate) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES, i);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(Math.min(e.size(), cap), 1 << 20));
        CRC32 crc = new CRC32();
        long produced = 0;
        try (InputStream in = blob.open()) {
            in.skipNBytes(dataStart);
            byte[] buf = new byte[8192];
            byte[] ob = new byte[16384];
            long left = e.compressedSize();
            if (e.method() == 0) {
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) {
                        throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
                    }
                    left -= n;
                    produced = account(produced, n, e.compressedSize() - left, e, i);
                    crc.update(buf, 0, n);
                    out.write(buf, 0, n);
                    if (truncate && produced >= cap) {
                        return Arrays.copyOf(out.toByteArray(), (int) cap);
                    }
                }
            } else {
                Inflater inf = new Inflater(true);
                try {
                    while (!inf.finished()) {
                        if (inf.needsInput()) {
                            if (left == 0) {
                                throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
                            }
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) {
                                throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
                            }
                            left -= n;
                            inf.setInput(buf, 0, n);
                        }
                        int n = inf.inflate(ob);
                        if (n == 0 && inf.needsDictionary()) {
                            throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
                        }
                        if (n > 0) {
                            produced = account(produced, n, e.compressedSize() - left, e, i);
                            crc.update(ob, 0, n);
                            out.write(ob, 0, n);
                            if (truncate && produced >= cap) {
                                return Arrays.copyOf(out.toByteArray(), (int) cap);
                            }
                        }
                    }
                } catch (DataFormatException x) {
                    throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
                } finally {
                    inf.end();
                }
            }
        } catch (EOFException x) {
            throw corrupt(LogCode.ZIP_BOUNDS, i);
        }
        if (produced != e.size() || crc.getValue() != e.crc()) {
            throw corrupt(LogCode.ZIP_MEMBER_DATA, i);
        }
        return out.toByteArray();
    }

    /** Counts {@code n} more inflated bytes against the total and the member's ratio (D13 item 1). */
    private long account(long producedSoFar, int n, long compressedSoFar, Entry e, int index)
            throws SanitizeException {
        long produced = producedSoFar + n;
        if (produced > e.size()) {
            throw corrupt(LogCode.ZIP_MEMBER_DATA, index);
        }
        inflated += n;
        if (inflated > limits.maxTotalBytes()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES, index);
        }
        if (produced > RATIO_FLOOR) {
            BigDecimal ratio = BigDecimal.valueOf(produced);
            BigDecimal allowed = limits.maxRatio().multiply(BigDecimal.valueOf(Math.max(1, compressedSoFar)));
            if (ratio.compareTo(allowed) > 0) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_RATIO, index);
            }
        }
        return produced;
    }

    private static long need64(byte[] b, int at, int end, int index) throws SanitizeException {
        if (at + 8 > end) {
            throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, index);
        }
        return u64(b, at);
    }

    private static byte[] readFully(InputStream in, int n, int index) throws IOException, SanitizeException {
        byte[] b = in.readNBytes(n);
        if (b.length != n) {
            throw corrupt(LogCode.ZIP_BOUNDS, index);
        }
        return b;
    }

    private static SanitizeException corrupt(LogCode code, long... numbers) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, code, numbers);
    }

    static int u16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    static int u32(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | (b[at + 3] & 0xFF) << 24;
    }

    /** Unsigned 64-bit value; negative when it does not fit a signed long, which callers treat as out of bounds. */
    static long u64(byte[] b, int at) {
        return (u32(b, at) & 0xFFFFFFFFL) | ((long) u32(b, at + 4)) << 32;
    }
}

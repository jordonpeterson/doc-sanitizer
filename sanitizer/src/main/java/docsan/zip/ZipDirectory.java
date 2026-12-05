package docsan.zip;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * The end record and the central directory of a zip archive, read as PLAN.md 2.5 says: the end record is found by
 * scanning backwards, zip64 is accepted, and every entry is parsed and bounds-checked as it streams past. Nothing is
 * read from local headers here and no entry is kept: a {@link Visitor} sees each one. Shared by the archive reader
 * ({@link ZipReader}) and detection ({@code docsan.detect.ZipPeek}), so both read the same structure the same way.
 *
 * <p>Every structural fault is exit 5 ({@link ExitCode#CORRUPT_INPUT}).
 */
public final class ZipDirectory {
    public static final int SIG_LOCAL = 0x04034b50;
    public static final int SIG_CENTRAL = 0x02014b50;
    public static final int SIG_END = 0x06054b50;
    public static final int SIG_END64 = 0x06064b50;
    public static final int SIG_END64_LOCATOR = 0x07064b50;
    static final int END_SIZE = 22;
    static final int CENTRAL_SIZE = 46;
    public static final int LOCAL_SIZE = 30;
    private static final int MAX_COMMENT = 0xFFFF;
    /** Extra-field ids: zip64 sizes, WinZip AES encryption. */
    static final int EXTRA_ZIP64 = 0x0001;
    static final int EXTRA_AES = 0x9901;

    /** Where the directory starts, how long it is, how many entries it claims. */
    private final long offset;
    private final long size;
    private final long count;
    /** Where the end record (or the zip64 end record) starts: nothing of the directory lies at or after it. */
    private final long end;
    private final byte[] comment;

    private ZipDirectory(long offset, long size, long count, long end, byte[] comment) {
        this.offset = offset;
        this.size = size;
        this.count = count;
        this.end = end;
        this.comment = comment;
    }

    public long offset() {
        return offset;
    }

    public long size() {
        return size;
    }

    public long count() {
        return count;
    }

    /** The archive comment (at most 64 KiB). */
    public byte[] comment() {
        return comment.clone();
    }

    /** Whether {@code head} starts with a local-header, end-record or spanning-marker signature. */
    public static boolean signature(byte[] head) {
        return head.length >= 4 && head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 3 && head[3] == 4) || (head[2] == 5 && head[3] == 6) || (head[2] == 7 && head[3] == 8));
    }

    /** Whether {@code head} starts like a zip archive the reader opens: a local header or an end record. */
    public static boolean container(byte[] head) {
        return head.length >= 4 && head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 3 && head[3] == 4) || (head[2] == 5 && head[3] == 6));
    }

    /** Finds the end record and checks that the directory it describes lies inside the file. */
    public static ZipDirectory locate(Blob blob) throws SanitizeException, IOException {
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
        long onDisk = u16(tail, at + 8);
        long count = u16(tail, at + 10);
        long cdSize = u32(tail, at + 12) & 0xFFFFFFFFL;
        long cdOffset = u32(tail, at + 16) & 0xFFFFFFFFL;
        int commentLen = u16(tail, at + 20);
        byte[] comment = java.util.Arrays.copyOfRange(tail, at + END_SIZE, at + END_SIZE + commentLen);
        long cdEnd = endPos;
        if (count == 0xFFFF || onDisk == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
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
                onDisk = u64(r, 24);
                count = u64(r, 32);
                cdSize = u64(r, 40);
                cdOffset = u64(r, 48);
                cdEnd = z64;
            }
        }
        if (disk != 0 || cdDisk != 0 || onDisk != count) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        if (count < 0 || cdSize < 0 || cdOffset < 0 || cdOffset > cdEnd || cdSize > cdEnd - cdOffset) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        if (count > cdSize / CENTRAL_SIZE) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
        return new ZipDirectory(cdOffset, cdSize, count, cdEnd, comment);
    }

    /**
     * One central-directory entry as it streams past. The arrays are this entry's own; a visitor that keeps them
     * keeps memory, so it should keep only what it needs.
     *
     * @param entryOffset  where the entry's 46-byte header starts in the archive
     * @param madeBy       the "version made by" field; its high byte is the host system
     * @param external     the external file attributes
     * @param aes          whether the extra field holds a WinZip AES record
     */
    public record Entry(int index, long entryOffset, int madeBy, int flags, int method, long crc,
                        long compressedSize, long size, long localOffset, long external, boolean aes,
                        byte[] rawName, byte[] extra, byte[] comment) {
        /** Flag bit 0 (encrypted), bit 6 (strong encryption), or an AES record. */
        public boolean encrypted() {
            return (flags & 0x0001) != 0 || (flags & 0x0040) != 0 || aes;
        }

        /** Flag bit 11: the name is UTF-8. */
        public boolean utf8() {
            return (flags & 0x0800) != 0;
        }
    }

    /** Called for each entry in directory order; returns true to stop. */
    @FunctionalInterface
    public interface Visitor {
        boolean visit(Entry e) throws SanitizeException, IOException;
    }

    /** Streams the directory from its start, checking each entry's bounds as it goes. */
    public void entries(Blob blob, Visitor v) throws SanitizeException, IOException {
        try (InputStream in = blob.open()) {
            in.skipNBytes(offset);
            long consumed = 0;
            for (int i = 0; i < count; i++) {
                byte[] h = readFully(in, CENTRAL_SIZE, i);
                consumed += CENTRAL_SIZE;
                if (u32(h, 0) != SIG_CENTRAL) {
                    throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                }
                int madeBy = u16(h, 4);
                int flags = u16(h, 8);
                int method = u16(h, 10);
                long crc = u32(h, 16) & 0xFFFFFFFFL;
                long csize = u32(h, 20) & 0xFFFFFFFFL;
                long usize = u32(h, 24) & 0xFFFFFFFFL;
                int nameLen = u16(h, 28);
                int extraLen = u16(h, 30);
                int commentLen = u16(h, 32);
                int diskStart = u16(h, 34);
                long external = u32(h, 38) & 0xFFFFFFFFL;
                long local = u32(h, 42) & 0xFFFFFFFFL;
                consumed += (long) nameLen + extraLen + commentLen;
                if (consumed > size) {
                    throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                }
                byte[] rawName = readFully(in, nameLen, i);
                byte[] extra = readFully(in, extraLen, i);
                byte[] comment = readFully(in, commentLen, i);
                boolean aes = false;
                int p = 0;
                while (p + 4 <= extra.length) {
                    int id = u16(extra, p);
                    int sz = u16(extra, p + 2);
                    if (p + 4 + sz > extra.length) {
                        throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                    }
                    if (id == EXTRA_ZIP64) {
                        int q = p + 4;
                        int stop = p + 4 + sz;
                        if (usize == 0xFFFFFFFFL) {
                            usize = need64(extra, q, stop, i);
                            q += 8;
                        }
                        if (csize == 0xFFFFFFFFL) {
                            csize = need64(extra, q, stop, i);
                            q += 8;
                        }
                        if (local == 0xFFFFFFFFL) {
                            local = need64(extra, q, stop, i);
                            q += 8;
                        }
                        if (diskStart == 0xFFFF) {
                            if (q + 4 > stop) {
                                throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                            }
                            diskStart = u32(extra, q);
                        }
                    } else if (id == EXTRA_AES) {
                        aes = true;
                    }
                    p += 4 + sz;
                }
                if (diskStart != 0) {
                    throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, i);
                }
                if (usize < 0 || csize < 0 || local < 0 || local >= offset) {
                    throw corrupt(LogCode.ZIP_BOUNDS, i);
                }
                if (v.visit(new Entry(i, offset + consumed - CENTRAL_SIZE - nameLen - extraLen - commentLen,
                        madeBy, flags, method, crc, csize, usize, local, external, aes, rawName, extra, comment))) {
                    return;
                }
            }
        } catch (EOFException e) {
            throw corrupt(LogCode.ZIP_BOUNDS);
        }
    }

    private static long need64(byte[] b, int at, int end, int index) throws SanitizeException {
        if (at + 8 > end) {
            throw corrupt(LogCode.ZIP_DIRECTORY_ENTRY, index);
        }
        long v = u64(b, at);
        if (v < 0) {
            throw corrupt(LogCode.ZIP_BOUNDS, index);
        }
        return v;
    }

    private static byte[] readFully(InputStream in, int n, int index) throws IOException, SanitizeException {
        byte[] b = in.readNBytes(n);
        if (b.length != n) {
            throw corrupt(LogCode.ZIP_BOUNDS, index);
        }
        return b;
    }

    static SanitizeException corrupt(LogCode code, long... numbers) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, code, numbers);
    }

    public static int u16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    public static int u32(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | (b[at + 3] & 0xFF) << 24;
    }

    /** Unsigned 64-bit value; negative when it does not fit a signed long, which callers treat as out of bounds. */
    public static long u64(byte[] b, int at) {
        return (u32(b, at) & 0xFFFFFFFFL) | ((long) u32(b, at + 4)) << 32;
    }
}

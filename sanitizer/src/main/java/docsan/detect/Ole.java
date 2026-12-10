package docsan.detect;

import docsan.core.Blob;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/**
 * Just enough of an OLE compound file (MS-CFB) to tell an encrypted Office package from a legacy document: the
 * directory, read through the FAT, and the names and types of the root storage's children. An encrypted package
 * (MS-OFFCRYPTO 2.3.4.1, also IRM) has the streams {@code EncryptionInfo} and {@code EncryptedPackage} at the root.
 * A file whose directory cannot be read is not evidence of anything: the answer is then "not encrypted", and the
 * caller refuses it as an unsupported legacy file.
 *
 * <p>Memory is bounded whatever the file says: sector numbers of at most {@link #MAX_DIRECTORY_SECTORS} directory
 * sectors and {@link #MAX_DIFAT_SECTORS} DIFAT sectors are kept, and directory entries are read one at a time.
 * Anything larger is unreadable.
 */
public final class Ole {
    private static final int FREE = -1;
    private static final int END_OF_CHAIN = -2;
    private static final int NO_STREAM = -1;
    private static final int TYPE_STREAM = 2;
    private static final int HEADER_DIFAT = 109;
    /** Longest directory chain read: 2 MiB with 512-byte sectors, 16 MiB with 4 KiB ones. */
    static final int MAX_DIRECTORY_SECTORS = 4096;
    /** Longest DIFAT chain followed: FAT for about 34 GB with 512-byte sectors. */
    static final int MAX_DIFAT_SECTORS = 4096;

    private final Blob b;
    private final int ss;
    private final long sectors;
    private final long fatCount;
    private final byte[] header;
    private final int[] difat;

    private Ole(Blob b, byte[] header, int ss, long sectors, long fatCount, int[] difat) {
        this.b = b;
        this.header = header;
        this.ss = ss;
        this.sectors = sectors;
        this.fatCount = fatCount;
        this.difat = difat;
    }

    /**
     * True when the root storage has both an {@code EncryptionInfo} and an {@code EncryptedPackage} stream. Public since
     * review H-1d: an embedded object part is refused on the same test ({@code docsan.ooxml.common.EmbeddedObjects}).
     */
    public static boolean encryptedPackage(Blob b) throws IOException {
        Set<String> streams = rootStreams(b);
        return streams.contains("encryptedpackage") && streams.contains("encryptioninfo");
    }

    /** Lower-cased names of the root's stream children; empty when the structure is unreadable. */
    static Set<String> rootStreams(Blob b) throws IOException {
        Ole ole = open(b);
        return ole == null ? Set.of() : ole.children();
    }

    private static Ole open(Blob b) throws IOException {
        byte[] h = b.read(0, 512);
        if (h.length < 512 || ZipPeek.u16(h, 0x1C) != 0xFFFE) {
            return null;
        }
        int shift = ZipPeek.u16(h, 0x1E);
        if (shift != 9 && shift != 12) {
            return null;
        }
        int ss = 1 << shift;
        long sectors = (b.length() - ss) / ss;     // sectors after the header (the header fills one sector)
        long fatCount = ZipPeek.u32(h, 0x2C) & 0xFFFFFFFFL;
        if (sectors <= 0 || fatCount > sectors) {
            return null;
        }
        // DIFAT sector numbers, only as many as the FAT count needs, at most MAX_DIFAT_SECTORS.
        int perDifat = ss / 4 - 1;
        long needed = Math.max(0, (fatCount - HEADER_DIFAT + perDifat - 1) / perDifat);
        if (needed > MAX_DIFAT_SECTORS) {
            return null;
        }
        int[] difat = new int[(int) needed];
        int d = ZipPeek.u32(h, 0x44);
        for (int i = 0; i < needed; i++) {
            if (d < 0 || d >= sectors) {
                return null;
            }
            difat[i] = d;
            byte[] last = b.read((long) (d + 1) * ss + ss - 4, 4);
            if (last.length < 4) {
                return null;
            }
            d = ZipPeek.u32(last, 0);
        }
        return new Ole(b, h, ss, sectors, fatCount, difat);
    }

    /** The sector holding FAT sector number {@code k}, or -1. */
    private int fatSector(long k) throws IOException {
        if (k < 0 || k >= fatCount) {
            return -1;
        }
        if (k < HEADER_DIFAT) {
            return ZipPeek.u32(header, 0x4C + 4 * (int) k);
        }
        int perDifat = ss / 4 - 1;
        long j = k - HEADER_DIFAT;
        byte[] v = b.read((long) (difat[(int) (j / perDifat)] + 1) * ss + 4 * (j % perDifat), 4);
        return v.length < 4 ? -1 : ZipPeek.u32(v, 0);
    }

    /** The sector after {@code s} in its chain, or {@code FREE} when the FAT cannot say. */
    private int next(int s) throws IOException {
        int perFat = ss / 4;
        int fs = fatSector(s / perFat);
        if (fs < 0 || fs >= sectors) {
            return FREE;
        }
        byte[] v = b.read((long) (fs + 1) * ss + 4L * (s % perFat), 4);
        return v.length < 4 ? FREE : ZipPeek.u32(v, 0);
    }

    private Set<String> children() throws IOException {
        // The directory chain's sector numbers, each sector once, at most MAX_DIRECTORY_SECTORS.
        int[] dir = new int[16];
        int n = 0;
        Set<Integer> seen = new HashSet<>();
        int s = ZipPeek.u32(header, 0x30);
        while (s != END_OF_CHAIN) {
            if (s < 0 || s >= sectors || !seen.add(s) || n == MAX_DIRECTORY_SECTORS) {
                return Set.of();
            }
            if (n == dir.length) {
                dir = java.util.Arrays.copyOf(dir, Math.min(dir.length * 2, MAX_DIRECTORY_SECTORS));
            }
            dir[n++] = s;
            s = next(s);
            if (s == FREE) {
                return Set.of();
            }
        }
        int perSector = ss / 128;
        long entries = (long) n * perSector;
        if (entries == 0) {
            return Set.of();
        }

        // The root's children: a tree of left and right siblings under the root's child, read entry by entry.
        Set<String> out = new HashSet<>();
        Deque<Integer> todo = new ArrayDeque<>();
        BitSet visited = new BitSet();
        byte[] root = entry(dir, 0);
        if (root == null) {
            return Set.of();
        }
        todo.push(ZipPeek.u32(root, 0x4C));
        while (!todo.isEmpty()) {
            int id = todo.pop();
            if (id == NO_STREAM) {
                continue;
            }
            if (id <= 0 || id >= entries || visited.get(id)) {
                return Set.of();
            }
            visited.set(id);
            byte[] e = entry(dir, id);
            if (e == null) {
                return Set.of();
            }
            int nameLen = ZipPeek.u16(e, 0x40);
            int type = e[0x42] & 0xFF;
            if (nameLen >= 2 && nameLen <= 64 && nameLen % 2 == 0 && type == TYPE_STREAM) {
                out.add(new String(e, 0, nameLen - 2, StandardCharsets.UTF_16LE).toLowerCase(java.util.Locale.ROOT));
            }
            todo.push(ZipPeek.u32(e, 0x44));
            todo.push(ZipPeek.u32(e, 0x48));
        }
        return out;
    }

    /** Directory entry {@code id} (128 bytes), or null when the file is short. */
    private byte[] entry(int[] dir, int id) throws IOException {
        int perSector = ss / 128;
        byte[] e = b.read((long) (dir[id / perSector] + 1) * ss + 128L * (id % perSector), 128);
        return e.length < 128 ? null : e;
    }
}

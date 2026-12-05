package docsan.zip;

import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * The archive writer (PLAN.md 3j, CONTRACT 1.3, 1.8), written here because {@code ZipOutputStream} cannot store
 * 1980-01-01 00:00:00 without an extra field (gate-issues/001) and adds data descriptors. The same writer makes plain
 * archives and, later, Office packages.
 * <ul>
 *   <li>Members in the order added: local header, data; then the central directory and one end record. Nothing
 *       else: no data descriptor (each member is finished before it is written, so sizes and CRC are known), no
 *       zip64, no extra field, no comment, nothing before the first header or after the end record.</li>
 *   <li>DOS time {@code 0x0000} and date {@code 0x0021} (1980-01-01 00:00:00) as constants, whatever the time
 *       zone.</li>
 *   <li>Stored or deflated as asked (the input member's method); deflate through {@code Deflater(DEFAULT, nowrap)},
 *       which gives the same bytes for the same input.</li>
 *   <li>Flag bit 11 exactly when the name is not ASCII; version needed 20, made by 20 (FAT); attributes 0.</li>
 * </ul>
 * An archive that needs zip64 (a member or offset of 4 GiB or more, more than 65535 members) is not written: exit 8.
 *
 * <p>Writes to the stream it is given and never closes it. Not thread-safe.
 */
public final class ZipWriter {
    /** DOS time 00:00:00. */
    public static final int DOS_TIME = 0x0000;
    /** DOS date 1980-01-01: day 1, month 1, year 0 since 1980. */
    public static final int DOS_DATE = 0x0021;
    public static final int VERSION = 20;
    static final int FLAG_UTF8 = 0x0800;
    static final long MAX_32 = 0xFFFFFFFEL;
    static final int MAX_ENTRIES = 0xFFFF;

    /** Where a deflated member is compressed before its header can be written. */
    @FunctionalInterface
    public interface Scratch {
        BlobSink sink() throws IOException;
    }

    private record Entry(byte[] name, int flags, int method, long crc, long compressed, long size, long offset) {
    }

    private final OutputStream out;
    private final Scratch scratch;
    private final List<Entry> entries = new ArrayList<>();
    private long position;
    private boolean finished;

    public ZipWriter(OutputStream out, Scratch scratch) {
        this.out = out;
        this.scratch = scratch;
    }

    /** A folder entry: {@code name} ends with {@code /}; stored, no data. */
    public void folder(String name) throws IOException, SanitizeException {
        if (!name.endsWith("/")) {
            throw new IllegalArgumentException("a folder name ends with a slash");
        }
        add(name, Blob.of(new byte[0]), false);
    }

    /** A member with {@code data}, deflated or stored. */
    public void add(String name, Blob data, boolean deflate) throws IOException, SanitizeException {
        if (finished) {
            throw new IllegalStateException("archive finished");
        }
        if (entries.size() >= MAX_ENTRIES) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OUTPUT_ARCHIVE, entries.size());
        }
        byte[] rawName = name.getBytes(StandardCharsets.UTF_8);
        if (rawName.length > 0xFFFF) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OUTPUT_ARCHIVE, entries.size());
        }
        int flags = ascii(name) ? 0 : FLAG_UTF8;
        long size = data.length();
        CRC32 crc = new CRC32();
        try (InputStream in = data.open()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                crc.update(buf, 0, n);
            }
        }
        Blob body = data;
        int method = 0;
        if (deflate) {
            BlobSink s = scratch.sink();
            Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
            try (DeflaterOutputStream z = new DeflaterOutputStream(s, d, 65536); InputStream in = data.open()) {
                in.transferTo(z);
            } finally {
                d.end();
            }
            body = s.blob();
            method = 8;
        }
        long compressed = body.length();
        if (size > MAX_32 || compressed > MAX_32 || position > MAX_32) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OUTPUT_ARCHIVE, entries.size());
        }
        Entry e = new Entry(rawName, flags, method, crc.getValue(), compressed, size, position);
        byte[] h = new byte[30 + rawName.length];
        le32(h, 0, 0x04034b50L);
        le16(h, 4, VERSION);
        le16(h, 6, flags);
        le16(h, 8, method);
        le16(h, 10, DOS_TIME);
        le16(h, 12, DOS_DATE);
        le32(h, 14, e.crc());
        le32(h, 18, compressed);
        le32(h, 22, size);
        le16(h, 26, rawName.length);
        le16(h, 28, 0);
        System.arraycopy(rawName, 0, h, 30, rawName.length);
        write(h);
        try (InputStream in = body.open()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                write(buf, n);
            }
        }
        entries.add(e);
    }

    /** Writes the central directory and the end record. Nothing may be added afterwards. */
    public void finish() throws IOException, SanitizeException {
        if (finished) {
            return;
        }
        finished = true;
        long dirStart = position;
        for (Entry e : entries) {
            byte[] c = new byte[46 + e.name().length];
            le32(c, 0, 0x02014b50L);
            le16(c, 4, VERSION);
            le16(c, 6, VERSION);
            le16(c, 8, e.flags());
            le16(c, 10, e.method());
            le16(c, 12, DOS_TIME);
            le16(c, 14, DOS_DATE);
            le32(c, 16, e.crc());
            le32(c, 20, e.compressed());
            le32(c, 24, e.size());
            le16(c, 28, e.name().length);
            le16(c, 30, 0);
            le16(c, 32, 0);
            le16(c, 34, 0);
            le16(c, 36, 0);
            le32(c, 38, 0);
            le32(c, 42, e.offset());
            System.arraycopy(e.name(), 0, c, 46, e.name().length);
            write(c);
        }
        long dirSize = position - dirStart;
        if (dirStart > MAX_32 || dirSize > MAX_32) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OUTPUT_ARCHIVE, entries.size());
        }
        byte[] end = new byte[22];
        le32(end, 0, 0x06054b50L);
        le16(end, 4, 0);
        le16(end, 6, 0);
        le16(end, 8, entries.size());
        le16(end, 10, entries.size());
        le32(end, 12, dirSize);
        le32(end, 16, dirStart);
        le16(end, 20, 0);
        write(end);
        out.flush();
    }

    /** Members added so far. */
    public int size() {
        return entries.size();
    }

    private void write(byte[] b) throws IOException {
        write(b, b.length);
    }

    private void write(byte[] b, int n) throws IOException {
        out.write(b, 0, n);
        position += n;
    }

    private static boolean ascii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }

    private static void le16(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >>> 8);
    }

    private static void le32(byte[] b, int at, long v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >>> 8);
        b[at + 2] = (byte) (v >>> 16);
        b[at + 3] = (byte) (v >>> 24);
    }
}

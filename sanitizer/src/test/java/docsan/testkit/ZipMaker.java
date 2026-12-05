package docsan.testkit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Builds zip archives byte by byte for tests, so that every field can be set, including wrong ones. Entries are
 * written in the order added; {@link #bytes} returns the prefix, local headers and data (with any stray entries
 * after the member they follow), then the central directory, the zip64 records if asked for, the end record and
 * the suffix.
 */
public final class ZipMaker {
    /** One member. Fields left at -1 are computed. */
    public static final class Member {
        final byte[] name;
        final byte[] data;
        int method = 8;
        int flags = 0x0800;
        int localFlags = -1;
        long crcOverride = -1;
        long sizeOverride = -1;
        byte[] extra = new byte[0];
        byte[] localExtra = new byte[0];
        byte[] comment = new byte[0];
        byte[] localName;
        long external;
        int madeBy = 20;
        int sameOffsetAs = -1;
        final List<byte[]> after = new ArrayList<>();
        long[] localFields;
        int descriptor;

        Member(byte[] name, byte[] data) {
            this.name = name;
            this.data = data;
        }

        public Member stored() {
            method = 0;
            return this;
        }

        public Member method(int m) {
            method = m;
            return this;
        }

        public Member flags(int f) {
            flags = f;
            return this;
        }

        /** Flags of the local header only; by default the same as the directory's. */
        public Member localFlags(int f) {
            localFlags = f;
            return this;
        }

        public Member crc(long c) {
            crcOverride = c;
            return this;
        }

        public Member size(long s) {
            sizeOverride = s;
            return this;
        }

        /** The central extra field. */
        public Member extra(byte[] e) {
            extra = e.clone();
            return this;
        }

        public Member localExtra(byte[] e) {
            localExtra = e.clone();
            return this;
        }

        public Member comment(String c) {
            comment = c.getBytes(StandardCharsets.UTF_8);
            return this;
        }

        /** A different name in the local header than in the directory. */
        public Member localName(String n) {
            localName = n.getBytes(StandardCharsets.UTF_8);
            return this;
        }

        /** External attributes; for a Unix mode, {@code mode << 16}. */
        public Member external(long e) {
            external = e;
            return this;
        }

        public Member madeBy(int m) {
            madeBy = m;
            return this;
        }

        /** The directory entry points at the local header of member {@code index} instead of its own. */
        public Member sameOffsetAs(int index) {
            sameOffsetAs = index;
            return this;
        }

        /** CRC, compressed and uncompressed size written in the local header instead of the real ones. */
        public Member localFields(long crc, long csize, long usize) {
            localFields = new long[] {crc, csize, usize};
            return this;
        }

        /**
         * Flag bit 3 in both headers, zeros in the local header's CRC and sizes, and a data descriptor after the data:
         * with its signature when {@code signature}, and {@code crcDelta} added to the CRC it holds.
         */
        public Member descriptor(boolean signature, long crcDelta) {
            flags |= 0x0008;
            localFields = new long[] {0, 0, 0};
            descriptor = signature ? 1 : 2;
            descriptorCrcDelta = crcDelta;
            return this;
        }

        long descriptorCrcDelta;

        /** Raw bytes written right after this member's data: a local entry the directory does not list, say. */
        public Member then(byte[] raw) {
            after.add(raw.clone());
            return this;
        }
    }

    private final List<Member> members = new ArrayList<>();
    private byte[] prefix = new byte[0];
    private byte[] suffix = new byte[0];
    private byte[] comment = new byte[0];
    private boolean zip64;

    public Member add(String name, byte[] data) {
        return add(name.getBytes(StandardCharsets.UTF_8), data);
    }

    public Member add(byte[] rawName, byte[] data) {
        Member m = new Member(rawName.clone(), data);
        members.add(m);
        return m;
    }

    public Member add(String name, String utf8) {
        return add(name, utf8.getBytes(StandardCharsets.UTF_8));
    }

    /** Bytes before the first local header; directory offsets account for them. */
    public ZipMaker prefix(byte[] p) {
        prefix = p.clone();
        return this;
    }

    /** Bytes after the end record. */
    public ZipMaker suffix(byte[] s) {
        suffix = s.clone();
        return this;
    }

    public ZipMaker comment(String c) {
        comment = c.getBytes(StandardCharsets.UTF_8);
        return this;
    }

    /** Sizes and offsets in zip64 extra fields, with a zip64 end record and locator. */
    public ZipMaker zip64() {
        zip64 = true;
        return this;
    }

    /** A local header and data, as {@link #bytes} writes them, for use as a stray entry. */
    public static byte[] localEntry(String name, byte[] data, boolean deflate) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] n = name.getBytes(StandardCharsets.UTF_8);
        byte[] body = deflate ? deflate(data) : data;
        CRC32 c = new CRC32();
        c.update(data);
        u32(out, 0x04034b50);
        u16(out, 20);
        u16(out, 0x0800);
        u16(out, deflate ? 8 : 0);
        u16(out, 0);
        u16(out, 0x21);
        u32(out, (int) c.getValue());
        u32(out, body.length);
        u32(out, data.length);
        u16(out, n.length);
        u16(out, 0);
        out.writeBytes(n);
        out.writeBytes(body);
        return out.toByteArray();
    }

    public byte[] bytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        out.writeBytes(prefix);
        List<Integer> offsets = new ArrayList<>();
        for (Member m : members) {
            byte[] name = m.name;
            byte[] lname = m.localName != null ? m.localName : name;
            byte[] body = m.method == 8 ? deflate(m.data) : m.data;
            CRC32 c = new CRC32();
            c.update(m.data);
            long crc = m.crcOverride >= 0 ? m.crcOverride : c.getValue();
            long usize = m.sizeOverride >= 0 ? m.sizeOverride : m.data.length;
            int offset = out.size();
            offsets.add(offset);
            u32(out, 0x04034b50);
            u16(out, 20);
            u16(out, m.localFlags >= 0 ? m.localFlags : m.flags);
            u16(out, m.method);
            u16(out, 0);
            u16(out, 0x21);
            u32(out, (int) (m.localFields != null ? m.localFields[0] : crc));
            u32(out, (int) (m.localFields != null ? m.localFields[1] : body.length));
            u32(out, (int) (m.localFields != null ? m.localFields[2] : usize));
            u16(out, lname.length);
            u16(out, m.localExtra.length);
            out.writeBytes(lname);
            out.writeBytes(m.localExtra);
            out.writeBytes(body);
            if (m.descriptor != 0) {
                if (m.descriptor == 1) {
                    u32(out, 0x08074b50);
                }
                u32(out, (int) (crc + m.descriptorCrcDelta));
                u32(out, body.length);
                u32(out, (int) usize);
            }
            for (byte[] raw : m.after) {
                out.writeBytes(raw);
            }

            int dirOffset = m.sameOffsetAs >= 0 ? offsets.get(m.sameOffsetAs) : offset;
            byte[] extra = m.extra;
            if (zip64) {
                ByteArrayOutputStream z = new ByteArrayOutputStream();
                u16(z, 0x0001);
                u16(z, 24);
                u64(z, usize);
                u64(z, body.length);
                u64(z, dirOffset);
                z.writeBytes(m.extra);
                extra = z.toByteArray();
            }
            u32(cd, 0x02014b50);
            u16(cd, m.madeBy);
            u16(cd, 20);
            u16(cd, m.flags);
            u16(cd, m.method);
            u16(cd, 0);
            u16(cd, 0x21);
            u32(cd, (int) crc);
            u32(cd, zip64 ? -1 : body.length);
            u32(cd, zip64 ? -1 : (int) usize);
            u16(cd, name.length);
            u16(cd, extra.length);
            u16(cd, m.comment.length);
            u16(cd, 0);
            u16(cd, 0);
            u32(cd, (int) m.external);
            u32(cd, zip64 ? -1 : dirOffset);
            cd.writeBytes(name);
            cd.writeBytes(extra);
            cd.writeBytes(m.comment);
        }
        int cdOffset = out.size();
        out.writeBytes(cd.toByteArray());
        if (zip64) {
            int z64 = out.size();
            u32(out, 0x06064b50);
            u64(out, 44);
            u16(out, 45);
            u16(out, 45);
            u32(out, 0);
            u32(out, 0);
            u64(out, members.size());
            u64(out, members.size());
            u64(out, cd.size());
            u64(out, cdOffset);
            u32(out, 0x07064b50);
            u32(out, 0);
            u64(out, z64);
            u32(out, 1);
        }
        u32(out, 0x06054b50);
        u16(out, 0);
        u16(out, 0);
        u16(out, zip64 ? 0xFFFF : members.size());
        u16(out, zip64 ? 0xFFFF : members.size());
        u32(out, zip64 ? -1 : cd.size());
        u32(out, zip64 ? -1 : cdOffset);
        u16(out, comment.length);
        out.writeBytes(comment);
        out.writeBytes(suffix);
        return out.toByteArray();
    }

    public static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (!d.finished()) {
            int n = d.deflate(buf);
            out.write(buf, 0, n);
        }
        d.end();
        return out.toByteArray();
    }

    private static void u16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    private static void u32(ByteArrayOutputStream o, int v) {
        u16(o, v & 0xFFFF);
        u16(o, (v >>> 16) & 0xFFFF);
    }

    private static void u64(ByteArrayOutputStream o, long v) {
        u32(o, (int) v);
        u32(o, (int) (v >>> 32));
    }
}

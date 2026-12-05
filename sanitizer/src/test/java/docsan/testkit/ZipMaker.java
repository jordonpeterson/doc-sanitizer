package docsan.testkit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Builds zip archives byte by byte for tests, so that every field can be set, including wrong ones. Entries are
 * written in the order added; {@link #bytes} returns local headers and data, then the central directory, then
 * the end record.
 */
public final class ZipMaker {
    /** One member. Fields left at -1 are computed. */
    public static final class Member {
        final String name;
        final byte[] data;
        int method = 8;
        int flags = 0x0800;
        long crcOverride = -1;
        long sizeOverride = -1;
        byte[] extra = new byte[0];

        Member(String name, byte[] data) {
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

        public Member crc(long c) {
            crcOverride = c;
            return this;
        }

        public Member size(long s) {
            sizeOverride = s;
            return this;
        }

        public Member extra(byte[] e) {
            extra = e.clone();
            return this;
        }
    }

    private final List<Member> members = new ArrayList<>();

    public Member add(String name, byte[] data) {
        Member m = new Member(name, data);
        members.add(m);
        return m;
    }

    public Member add(String name, String utf8) {
        return add(name, utf8.getBytes(StandardCharsets.UTF_8));
    }

    public byte[] bytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        for (Member m : members) {
            byte[] name = m.name.getBytes(StandardCharsets.UTF_8);
            byte[] body = m.method == 8 ? deflate(m.data) : m.data;
            CRC32 c = new CRC32();
            c.update(m.data);
            long crc = m.crcOverride >= 0 ? m.crcOverride : c.getValue();
            long usize = m.sizeOverride >= 0 ? m.sizeOverride : m.data.length;
            int offset = out.size();
            u32(out, 0x04034b50);
            u16(out, 20);
            u16(out, m.flags);
            u16(out, m.method);
            u16(out, 0);
            u16(out, 0x21);
            u32(out, (int) crc);
            u32(out, body.length);
            u32(out, (int) usize);
            u16(out, name.length);
            u16(out, 0);
            out.writeBytes(name);
            out.writeBytes(body);

            u32(cd, 0x02014b50);
            u16(cd, 20);
            u16(cd, 20);
            u16(cd, m.flags);
            u16(cd, m.method);
            u16(cd, 0);
            u16(cd, 0x21);
            u32(cd, (int) crc);
            u32(cd, body.length);
            u32(cd, (int) usize);
            u16(cd, name.length);
            u16(cd, m.extra.length);
            u16(cd, 0);
            u16(cd, 0);
            u16(cd, 0);
            u32(cd, 0);
            u32(cd, offset);
            cd.writeBytes(name);
            cd.writeBytes(m.extra);
        }
        int cdOffset = out.size();
        out.writeBytes(cd.toByteArray());
        u32(out, 0x06054b50);
        u16(out, 0);
        u16(out, 0);
        u16(out, members.size());
        u16(out, members.size());
        u32(out, cd.size());
        u32(out, cdOffset);
        u16(out, 0);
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
}

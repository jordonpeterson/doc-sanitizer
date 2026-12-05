package docsan.zip;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.RunContext;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * {@link ZipWriter} (PLAN.md 3j): read back with the JDK's {@code ZipFile} and field by field from the raw bytes,
 * compared with the constants of CONTRACT 1.8. Also holds the raw parser other tests use on outputs.
 */
public class ZipWriterTest {
    /** One central-directory entry and its local header, as written. */
    public record Raw(String name, int flags, int method, int time, int date, int localExtra, int centralExtra,
                      int comment, int versionNeeded, int madeBy, long external, long crc, long compressed, long size) {
    }

    private static int u16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static long u32(byte[] b, int at) {
        return u16(b, at) | (long) u16(b, at + 2) << 16;
    }

    /**
     * Parses an archive as {@link ZipWriter} writes it: entries from the central directory, each checked against its
     * local header; nothing may follow the end record and the archive comment must be empty.
     */
    public static List<Raw> parse(byte[] z) {
        int end = z.length - 22;
        Check.isTrue(end >= 0 && u32(z, end) == 0x06054b50L, "end record last, no comment");
        Check.eq(0, u16(z, end + 20), "archive comment length");
        int count = u16(z, end + 10);
        int at = (int) u32(z, end + 16);
        Check.eq((long) end - at, u32(z, end + 12), "directory size");
        List<Raw> out = new ArrayList<>();
        long expectLocal = 0;
        for (int i = 0; i < count; i++) {
            Check.eq(0x02014b50L, u32(z, at), "central signature");
            int nameLen = u16(z, at + 28);
            int extra = u16(z, at + 30);
            int comment = u16(z, at + 32);
            long local = u32(z, at + 42);
            Check.eq(expectLocal, local, "members back to back from the start");
            String name = new String(z, at + 46, nameLen, StandardCharsets.UTF_8);
            int l = (int) local;
            Check.eq(0x04034b50L, u32(z, l), "local signature");
            Check.eq(u16(z, at + 8), u16(z, l + 6), "local flags");
            Check.eq(u16(z, at + 10), u16(z, l + 8), "local method");
            Check.eq(u16(z, at + 12), u16(z, l + 10), "local time");
            Check.eq(u16(z, at + 14), u16(z, l + 12), "local date");
            Check.eq(u32(z, at + 16), u32(z, l + 14), "local crc");
            Check.eq(u32(z, at + 20), u32(z, l + 18), "local compressed size");
            Check.eq(u32(z, at + 24), u32(z, l + 22), "local size");
            int localExtra = u16(z, l + 28);
            expectLocal = l + 30L + u16(z, l + 26) + localExtra + u32(z, at + 20);
            out.add(new Raw(name, u16(z, at + 8), u16(z, at + 10), u16(z, at + 12), u16(z, at + 14), localExtra,
                    extra, comment, u16(z, at + 6), u16(z, at + 4), u32(z, at + 38), u32(z, at + 16), u32(z, at + 20),
                    u32(z, at + 24)));
            at += 46 + nameLen + extra + comment;
        }
        Check.eq(expectLocal, u32(z, end + 16), "directory right after the last member");
        for (Raw r : out) {
            Check.eq(ZipWriter.DOS_TIME, r.time(), "time");
            Check.eq(ZipWriter.DOS_DATE, r.date(), "date");
            Check.eq(0, r.localExtra() + r.centralExtra() + r.comment(), "no extra field or comment");
            Check.eq(0, r.flags() & ~ZipWriter.FLAG_UTF8, "no flag but UTF-8 (no data descriptor)");
            boolean ascii = r.name().chars().allMatch(c -> c < 0x80);
            Check.eq(ascii ? 0 : ZipWriter.FLAG_UTF8, r.flags(), "UTF-8 flag exactly for non-ASCII names");
            Check.eq(20, r.versionNeeded(), "version needed");
            Check.eq(20, r.madeBy(), "made by");
            Check.eq(0L, r.external(), "attributes");
        }
        return out;
    }

    /** The data of member {@code index}. */
    public static byte[] member(byte[] zip, int index) throws Exception {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            int i = 0;
            for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry(), i++) {
                if (i == index) {
                    return z.readAllBytes();
                }
            }
        }
        throw new AssertionError("no member " + index);
    }

    private static byte[] write(RunContext ctx, Object... members) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipWriter w = new ZipWriter(out, ctx::sink);
        for (int i = 0; i < members.length; i += 3) {
            String name = (String) members[i];
            if (name.endsWith("/")) {
                w.folder(name);
            } else {
                w.add(name, Blob.of((byte[]) members[i + 1]), (Boolean) members[i + 2]);
            }
        }
        w.finish();
        return out.toByteArray();
    }

    @Test
    public void writesConstantMetadataInOrderAndReadsBack() throws Exception {
        Path dir = TestPaths.tempDir();
        try (RunContext ctx = RunContext.create(dir)) {
            byte[] big = new byte[200_000];
            new Random(7).nextBytes(big);
            byte[] text = "quillborne vantreck ".repeat(500).getBytes(StandardCharsets.UTF_8);
            byte[] z = write(ctx, "b-folder/", null, null, "b-folder/z.txt", text, true, "a.bin", big, false,
                    "ünï.txt", new byte[0], true, "empty.txt", new byte[0], false);
            List<Raw> raw = parse(z);
            List<String> names = new ArrayList<>();
            raw.forEach(r -> names.add(r.name()));
            Check.eq(List.of("b-folder/", "b-folder/z.txt", "a.bin", "ünï.txt", "empty.txt"), names, "order kept");
            Check.eq(List.of(0, 8, 0, 8, 0), raw.stream().map(Raw::method).toList(), "methods as asked");
            Check.isTrue(raw.get(1).compressed() < text.length, "deflated");

            Path f = dir.resolve("w.zip");
            java.nio.file.Files.write(f, z);
            try (ZipFile zf = new ZipFile(f.toFile(), StandardCharsets.UTF_8)) {
                List<String> read = new ArrayList<>();
                Collections.list(zf.entries()).forEach(e -> read.add(e.getName()));
                Check.eq(names, read, "JDK reads the same names");
                Check.isTrue(java.util.Arrays.equals(text, zf.getInputStream(zf.getEntry("b-folder/z.txt")).readAllBytes()),
                        "deflated content");
                Check.isTrue(java.util.Arrays.equals(big, zf.getInputStream(zf.getEntry("a.bin")).readAllBytes()),
                        "stored content");
                Check.isTrue(zf.getEntry("b-folder/").isDirectory(), "folder");
                Check.isTrue(zf.getComment() == null, "no comment");
            }
            // Our own reader accepts it and finds the same data.
            ZipReader r = ZipReader.open(Blob.of(z), Budget.unlimited());
            Check.eq(5, r.size(), "reader");
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            r.content(r.members().get(1), Budget.unlimited(), got, Long.MAX_VALUE, LogCode.LIMIT_MEMBER_SIZE);
            Check.isTrue(java.util.Arrays.equals(text, got.toByteArray()), "reader content");

            // Deterministic.
            byte[] again = write(ctx, "b-folder/", null, null, "b-folder/z.txt", text, true, "a.bin", big, false,
                    "ünï.txt", new byte[0], true, "empty.txt", new byte[0], false);
            Check.isTrue(java.util.Arrays.equals(z, again), "same bytes");
        } finally {
            TestPaths.deleteTree(dir);
        }
    }

    @Test
    public void anEmptyArchiveIsJustTheEndRecord() throws Exception {
        Path dir = TestPaths.tempDir();
        try (RunContext ctx = RunContext.create(dir)) {
            byte[] z = write(ctx);
            Check.eq(22, z.length, "end record only");
            Check.eq(0, parse(z).size(), "no members");
        } finally {
            TestPaths.deleteTree(dir);
        }
    }

    @Test
    public void aFolderNeedsASlashAndNothingFollowsFinish() throws Exception {
        Path dir = TestPaths.tempDir();
        try (RunContext ctx = RunContext.create(dir)) {
            ZipWriter w = new ZipWriter(new ByteArrayOutputStream(), ctx::sink);
            Check.fails(IllegalArgumentException.class, () -> w.folder("x"), "folder without slash");
            w.finish();
            Check.fails(IllegalStateException.class, () -> w.add("a.txt", Blob.of(new byte[1]), true), "after finish");
        } finally {
            TestPaths.deleteTree(dir);
        }
    }
}

package docsan.core;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** PLAN.md 2.2 (Blob) and 2.3 step 10 (the run's temporary directory). */
public class RunContextTest {

    @Test
    public void filesLiveInThePrivateRunDirectoryAndCloseDeletesThem() throws Exception {
        Path root = TestPaths.tempDir();
        try {
            RunContext ctx = RunContext.create(root);
            Path dir = ctx.directory();
            Check.eq(root, dir.getParent(), "under the temp root");
            Check.isTrue(dir.getFileName().toString().startsWith("docsan-"), "named by the tool");
            Path f = ctx.newFile();
            Check.eq(dir, f.getParent(), "in the run directory");
            Check.isTrue(f.getFileName().toString().matches("f[0-9]{6}\\.tmp"), "counter name");
            Files.createDirectories(dir.resolve("sub/deeper"));
            Files.writeString(dir.resolve("sub/deeper/x"), "y");
            Path outside = Files.writeString(root.resolve("outside"), "kept");
            Files.createSymbolicLink(dir.resolve("link"), outside);
            if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
                Check.eq("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(dir)), "owner only");
            }
            ctx.close();
            Check.isFalse(Files.exists(dir), "deleted");
            Check.isTrue(Files.exists(outside), "a link's target is not followed");
            Check.isTrue(ctx.isClosed(), "closed");
            Check.fails(java.io.IOException.class, ctx::newFile, "no files after close");
            ctx.close();
            Check.eq(List.of("outside"), TestPaths.listing(root), "only the unrelated file remains");
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    @Test
    public void smallBlobsStayInMemory() throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext ctx = RunContext.create(root)) {
            byte[] data = "wheel and axle".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            Blob b = ctx.copy(new ByteArrayInputStream(data));
            Check.eq(data.length, b.length(), "length");
            Check.bytesEq(data, b.bytes(), "bytes");
            Check.bytesEq("and".getBytes(java.nio.charset.StandardCharsets.US_ASCII), b.read(6, 3), "read");
            Check.eq(0, b.read(100, 3).length, "read past the end");
            Check.eq(List.of(), TestPaths.listing(ctx.directory()), "no file");
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    @Test
    public void largeBlobsSpillToAFileOfTheRun() throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext ctx = RunContext.create(root)) {
            long n = RunContext.MEMORY_LIMIT + 5;
            BlobSink s = ctx.sink();
            byte[] chunk = new byte[1 << 20];
            for (int i = 0; i < chunk.length; i++) {
                chunk[i] = (byte) (i * 31);
            }
            long left = n;
            while (left > 0) {
                int k = (int) Math.min(chunk.length, left);
                s.write(chunk, 0, k);
                left -= k;
            }
            Check.fails(IllegalStateException.class, s::blob, "blob before close");
            s.close();
            Blob b = s.blob();
            Check.eq(n, b.length(), "length");
            Check.eq(1, TestPaths.listing(ctx.directory()).size(), "one spill file");
            Check.bytesEq(java.util.Arrays.copyOfRange(chunk, 10, 20), b.read(10, 10), "read");
            byte[] tail = b.read(n - 3, 10);
            Check.eq(3, tail.length, "short read at the end");
            Check.eq(chunk[(int) ((n - 1) % chunk.length)], tail[2], "last byte");
            try (InputStream in = b.open()) {
                Check.eq(n, in.transferTo(java.io.OutputStream.nullOutputStream()), "stream length");
            }
        } finally {
            TestPaths.deleteTree(root);
        }
    }
}

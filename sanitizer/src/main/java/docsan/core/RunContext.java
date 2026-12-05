package docsan.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A run's temporary directory (PLAN.md 2.3 step 10, CONTRACT 1.1 "Environment"). Every file the tool creates
 * during a run is created here, under {@code $TMPDIR}, with a name made from a counter: never a name taken from
 * the input. {@link #close} deletes the directory; a shutdown hook does the same if the process is stopped first.
 */
public final class RunContext implements AutoCloseable {
    /** Blobs larger than this live in a file (PLAN.md 2.2). */
    public static final long MEMORY_LIMIT = 32L * 1024 * 1024;

    private final Path dir;
    private final AtomicLong counter = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread hook;

    private RunContext(Path dir) {
        this.dir = dir;
        this.hook = new Thread(this::deleteQuietly, "docsan-cleanup");
    }

    /**
     * Creates the run's directory inside {@code tmpRoot} (owner-only permissions where the filesystem has them)
     * and registers the shutdown hook.
     */
    public static RunContext create(Path tmpRoot) throws IOException {
        Path d;
        try {
            d = Files.createTempDirectory(tmpRoot, "docsan-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            d = Files.createTempDirectory(tmpRoot, "docsan-");
        }
        RunContext ctx = new RunContext(d);
        try {
            Runtime.getRuntime().addShutdownHook(ctx.hook);
        } catch (IllegalStateException e) {
            ctx.deleteQuietly();
            throw new IOException("shutting down", e);
        }
        return ctx;
    }

    public Path directory() {
        return dir;
    }

    /**
     * Creates a new empty file in the run's directory and returns its path. The file gets the process's default
     * permissions, so that a finished output moved out of here has them too; the directory itself is private.
     */
    public Path newFile() throws IOException {
        if (closed.get()) {
            throw new IOException("run context closed");
        }
        return Files.createFile(dir.resolve(String.format(java.util.Locale.ROOT, "f%06d.tmp", counter.incrementAndGet())));
    }

    /** A sink whose content becomes a {@link Blob}: in memory up to {@link #MEMORY_LIMIT}, then a file here. */
    public BlobSink sink() {
        return new BlobSink(this);
    }

    /** Copies {@code in} to a new blob; {@code in} is read to its end but not closed. */
    public Blob copy(InputStream in) throws IOException {
        BlobSink s = sink();
        try (s) {
            in.transferTo(s);
        }
        return s.blob();
    }

    /** Writes {@code b} to a new file of this run and returns its path: a top-level result, ready to be placed. */
    public Path newFileWith(Blob b) throws IOException {
        Path f = newFile();
        try (InputStream in = b.open(); OutputStream out = openForWrite(f)) {
            in.transferTo(out);
        }
        return f;
    }

    /** A blob over a file this context created. The file must not change afterwards. */
    public Blob fileBlob(Path file) throws IOException {
        if (!file.startsWith(dir)) {
            throw new IllegalArgumentException("not a file of this run");
        }
        long n = Files.size(file);
        return new Blob() {
            @Override
            public long length() {
                return n;
            }

            @Override
            public InputStream open() throws IOException {
                return Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            }

            @Override
            public byte[] bytes() throws IOException {
                if (n > Integer.MAX_VALUE - 16) {
                    throw new IOException("content too large for one array");
                }
                return Files.readAllBytes(file);
            }

            @Override
            public byte[] read(long pos, int len) throws IOException {
                if (pos < 0 || len < 0) {
                    throw new IllegalArgumentException("negative position or length");
                }
                if (pos >= n) {
                    return new byte[0];
                }
                try (var ch = Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                    ch.position(pos);
                    java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate((int) Math.min(len, n - pos));
                    while (b.hasRemaining() && ch.read(b) >= 0) {
                        // keep reading
                    }
                    return java.util.Arrays.copyOf(b.array(), b.position());
                }
            }
        };
    }

    /** Opens a file of this run for writing. */
    OutputStream openForWrite(Path file) throws IOException {
        return Files.newOutputStream(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                LinkOption.NOFOLLOW_LINKS);
    }

    /** True once {@link #close} has run. */
    public boolean isClosed() {
        return closed.get();
    }

    /** Deletes the run's directory and everything in it, and removes the shutdown hook. Never throws. */
    @Override
    public void close() {
        try {
            Runtime.getRuntime().removeShutdownHook(hook);
        } catch (IllegalStateException e) {
            // already shutting down: the hook runs, or has run, the same deletion
        }
        deleteQuietly();
    }

    private void deleteQuietly() {
        closed.set(true);
        deleteTree(dir);
    }

    /** Deletes {@code p} and, if it is a directory (not a link to one), its content first. */
    private static void deleteTree(Path p) {
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(p)) {
                for (Path c : ds) {
                    deleteTree(c);
                }
            } catch (IOException | SecurityException e) {
                // fall through to the delete, which then fails quietly too
            }
        }
        try {
            Files.deleteIfExists(p);
        } catch (IOException | SecurityException e) {
            // nothing more can be done; the directory is under $TMPDIR
        }
    }
}

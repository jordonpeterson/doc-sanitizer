package docsan.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;

/**
 * Collects bytes into a {@link Blob}: in memory up to {@link RunContext#MEMORY_LIMIT}, then in a file of the run's
 * temporary directory. {@link #blob} may be called once, after {@link #close}.
 */
public final class BlobSink extends OutputStream {
    private final RunContext ctx;
    private ByteArrayOutputStream memory = new ByteArrayOutputStream();
    private Path file;
    private OutputStream fileOut;
    private long count;
    private boolean closed;
    private Blob result;

    BlobSink(RunContext ctx) {
        this.ctx = ctx;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (closed) {
            throw new IOException("sink closed");
        }
        java.util.Objects.checkFromIndexSize(off, len, b.length);
        if (fileOut == null && count + len > RunContext.MEMORY_LIMIT) {
            file = ctx.newFile();
            fileOut = ctx.openForWrite(file);
            memory.writeTo(fileOut);
            memory = null;
        }
        if (fileOut != null) {
            fileOut.write(b, off, len);
        } else {
            memory.write(b, off, len);
        }
        count += len;
    }

    @Override
    public void flush() throws IOException {
        if (fileOut != null) {
            fileOut.flush();
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        if (fileOut != null) {
            fileOut.close();
        }
    }

    public long count() {
        return count;
    }

    /** The collected bytes. The sink must be closed. */
    public Blob blob() throws IOException {
        if (!closed) {
            throw new IllegalStateException("close the sink first");
        }
        if (result == null) {
            result = file != null ? ctx.fileBlob(file) : Blob.of(memory.toByteArray());
            memory = null;
        }
        return result;
    }
}

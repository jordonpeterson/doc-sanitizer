package docsan.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Bytes a run works on: the input, a member, a handler's result (PLAN.md 2.2). Held in memory up to
 * {@link RunContext#MEMORY_LIMIT}; above that, a file in the run's temporary directory that {@link RunContext}
 * owns and deletes. Immutable once made.
 */
public interface Blob {
    long length();

    /** A fresh stream over the whole content. The caller closes it. */
    InputStream open() throws IOException;

    /** The whole content as a new array. Fails for content too large for one array. */
    byte[] bytes() throws IOException;

    /** Reads up to {@code len} bytes starting at {@code pos}; fewer only at the end of the content. */
    default byte[] read(long pos, int len) throws IOException {
        if (pos < 0 || len < 0) {
            throw new IllegalArgumentException("negative position or length");
        }
        if (pos >= length()) {
            return new byte[0];
        }
        try (InputStream in = open()) {
            in.skipNBytes(pos);
            return in.readNBytes((int) Math.min(len, length() - pos));
        }
    }

    /** A blob over {@code data}, which the caller must not change afterwards. */
    static Blob of(byte[] data) {
        return new Memory(data);
    }

    /** In-memory content. */
    final class Memory implements Blob {
        private final byte[] data;

        Memory(byte[] data) {
            if (data == null) {
                throw new IllegalArgumentException("null data");
            }
            this.data = data;
        }

        @Override
        public long length() {
            return data.length;
        }

        @Override
        public InputStream open() {
            return new ByteArrayInputStream(data);
        }

        @Override
        public byte[] bytes() {
            return data.clone();
        }

        @Override
        public byte[] read(long pos, int len) {
            if (pos < 0 || len < 0) {
                throw new IllegalArgumentException("negative position or length");
            }
            if (pos >= data.length) {
                return new byte[0];
            }
            int from = (int) pos;
            return java.util.Arrays.copyOfRange(data, from, (int) Math.min((long) from + len, data.length));
        }
    }
}

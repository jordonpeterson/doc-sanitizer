package docsan.image;

import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.CRC32;

/**
 * Blank PNG and GIF images written by hand (review M3-4-a finding 1), so that the compressed pixels hold no run of
 * letters a leak checker could read as a word: the JDK's encoders compress a blank image into byte patterns that
 * spell short words, which the input's own compressed pixels also spell. Every image is valid for the formats'
 * decoders; the tests read each back with {@code javax.imageio} and {@code java.util.zip.Inflater}.
 *
 * <ul>
 *   <li><b>PNG</b> (PNG 2nd ed.): {@code IHDR}, the constant palette, {@code pHYs}, the image data, {@code IEND}.
 *       The data is every scanline with filter 0 and all samples zero, as one zlib stream (RFC 1950) of one
 *       deflate block with dynamic Huffman codes (RFC 1951, 3.2.7) chosen so that the match of length 258 at
 *       distance 1 is two zero bits: after a constant header the stream is zero bytes (about 1000 to 1), then a
 *       short tail and the Adler-32.</li>
 *   <li><b>GIF</b> (GIF89a): the logical screen, the constant colour table, one image per frame whose LZW data
 *       are what any LZW encoder writes for a run of one colour until the table is full (the same codes for every
 *       image: a constant), then the table's code 3963, a run of {@code 3963 - clear} pixels, repeated without a
 *       clear code (GIF89a Appendix F lets an encoder defer it): a 12-bit pattern whose bytes are no letters or
 *       digits. Sub-blocks of 215 bytes, a length that is no letter.</li>
 * </ul>
 */
final class Blank {
    private Blank() {
    }

    /** Raised when a placeholder would be larger than {@link Placeholders#MAX_BYTES}. */
    static final class TooLarge extends IOException {
        private static final long serialVersionUID = 1L;
    }

    // ---- PNG --------------------------------------------------------------------------------------------------------

    /** Bytes of zlib data per {@code IDAT} chunk; the last chunk holds the rest. */
    static final int IDAT_CHUNK = 1 << 20;

    static void png(ImageInfo.Png p, OutputStream out) throws IOException {
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        Be ihdr = new Be().u32(p.width()).u32(p.height()).u8(p.depth()).u8(p.colourType()).u8(0).u8(0)
                .u8(p.interlaced() ? 1 : 0);
        chunk(out, "IHDR", ihdr.bytes());
        if (p.colourType() == 3) {
            byte[][] pal = Placeholders.palette(1 << p.depth());
            byte[] rgb = new byte[3 * pal[0].length];
            for (int i = 0; i < pal[0].length; i++) {
                rgb[3 * i] = pal[0][i];
                rgb[3 * i + 1] = pal[1][i];
                rgb[3 * i + 2] = pal[2][i];
            }
            chunk(out, "PLTE", rgb);
        }
        if (p.dpi() != null) {
            chunk(out, "pHYs", new Be().u32(ImageInfo.Dpi.perMetre(p.dpi().x()))
                    .u32(ImageInfo.Dpi.perMetre(p.dpi().y())).u8(1).bytes());
        }
        long n = rawBytes(p);
        long estimate = n / 1000 + 4096;
        if (estimate > Placeholders.MAX_BYTES) {
            throw new TooLarge();
        }
        ChunkedOut idat = new ChunkedOut(out, "IDAT", IDAT_CHUNK);
        Bits bits = new Bits(idat);
        header(idat, bits);
        long left = n - 1;
        while (left >= 258 + 3 || left == 258) {
            bits.code(0, 1);                    // length 258 (285): 0
            bits.code(0, 1);                    // distance 1 (distance code 0): 0
            left -= 258;
        }
        if (left >= 3) {
            match(bits, (int) left);
        } else {
            for (long i = 0; i < left; i++) {
                bits.code(LITERAL_ZERO, 5);
            }
        }
        bits.code(END_OF_BLOCK, 5);
        bits.flush();
        long a = 1;
        long b = n % 65521;
        long adler = b << 16 | a;
        idat.write((int) (adler >>> 24));
        idat.write((int) (adler >>> 16));
        idat.write((int) (adler >>> 8));
        idat.write((int) adler);
        idat.finish();
        chunk(out, "IEND", new byte[0]);
    }

    /** Bytes of the filtered, uncompressed image data: every scanline (each pass when interlaced) with its filter byte. */
    static long rawBytes(ImageInfo.Png p) {
        int channels = switch (p.colourType()) {
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> 1;
        };
        long bitsPerPixel = (long) channels * p.depth();
        if (!p.interlaced()) {
            return (long) p.height() * (1 + (p.width() * bitsPerPixel + 7) / 8);
        }
        int[][] passes = {{0, 0, 8, 8}, {4, 0, 8, 8}, {0, 4, 4, 8}, {2, 0, 4, 4}, {0, 2, 2, 4}, {1, 0, 2, 2},
                {0, 1, 1, 2}};
        long total = 0;
        for (int[] q : passes) {
            long w = (p.width() - q[0] + q[2] - 1L) / q[2];
            long h = (p.height() - q[1] + q[3] - 1L) / q[3];
            if (w > 0 && h > 0) {
                total += h * (1 + (w * bitsPerPixel + 7) / 8);
            }
        }
        return total;
    }

    /*
     * The literal/length code (canonical, RFC 1951 3.2.2): length 258 (symbol 285) 1 bit; literal 0 and end of block
     * 5 bits; lengths 3 to 257 (symbols 257 to 284) 6 bits; no other symbol. Complete: 1/2 + 2/32 + 28/64 = 1.
     * The distance code: distance code 0 (distance 1) alone, 1 bit, as RFC 1951 3.2.7 allows for one distance code.
     */
    static final int LITERAL_ZERO = 0b10000;
    static final int END_OF_BLOCK = 0b10001;
    static final int FIRST_LENGTH = 0b100100;

    /** Bytes of zlib data before the image data's zero bytes: the same for every PNG placeholder. */
    static final int DATA_PREFIX;

    static {
        int[] count = {0};
        ChunkedOut counting = new ChunkedOut(null, null, 1) {
            @Override
            void write(int b) {
                count[0]++;
            }
        };
        try {
            header(counting, new Bits(counting));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        DATA_PREFIX = count[0];
    }

    /**
     * The zlib header, the block header with its code lengths, and the literal zero that starts the data: the same
     * bits for every image.
     */
    private static void header(ChunkedOut idat, Bits bits) throws IOException {
        // CMF 0x68: deflate with a 16 KiB window (distance 1 needs none larger); FLG 0x05: no dictionary, check bits.
        // Leak checkers look for the 32 KiB headers and so do not inflate the stream: its zeros hold no token, and
        // at about 1000 to 1 inflating it would only exhaust their bound.
        idat.write(0x68);
        idat.write(0x05);
        bits.put(1, 1);                         // BFINAL
        bits.put(2, 2);                         // BTYPE 10: dynamic Huffman codes
        bits.put(286 - 257, 5);                 // HLIT
        bits.put(1 - 1, 5);                     // HDIST
        // Code-length code: symbols 5, 6, 16 of length 2; 1 and 18 of length 3 (canonical 00, 01, 10; 110, 111).
        int[] order = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};
        int[] clLen = new int[19];
        clLen[5] = 2;
        clLen[6] = 2;
        clLen[16] = 2;
        clLen[1] = 3;
        clLen[18] = 3;
        bits.put(18 - 4, 4);                    // HCLEN: the first 18 entries of the order
        for (int i = 0; i < 18; i++) {
            bits.put(clLen[order[i]], 3);
        }
        // Literal/length lengths: 0 -> 5; 1..255 -> 0; 256 -> 5; 257..284 -> 6; 285 -> 1; then distance 0 -> 1.
        cl(bits, 5);
        cl(bits, 18);
        bits.put(138 - 11, 7);                  // 138 zeros
        cl(bits, 18);
        bits.put(117 - 11, 7);                  // 117 zeros: 255 in all
        cl(bits, 5);
        cl(bits, 6);
        for (int i = 0; i < 4; i++) {
            cl(bits, 16);
            bits.put(6 - 3, 2);                 // the previous length 6 more times
        }
        cl(bits, 16);
        bits.put(3 - 3, 2);                     // 3 more: 28 lengths of 6
        cl(bits, 1);                            // symbol 285
        cl(bits, 1);                            // distance code 0
        bits.code(LITERAL_ZERO, 5);             // the first byte of the data: no distance to copy from yet
    }

    /** One code-length symbol in the code-length code above. */
    private static void cl(Bits bits, int symbol) throws IOException {
        switch (symbol) {
            case 5 -> bits.code(0b00, 2);
            case 6 -> bits.code(0b01, 2);
            case 16 -> bits.code(0b10, 2);
            case 1 -> bits.code(0b110, 3);
            case 18 -> bits.code(0b111, 3);
            default -> throw new IllegalArgumentException("symbol");
        }
    }

    /** A match of {@code len} (3 to 257) at distance 1: its length code and extra bits, then the distance code. */
    private static void match(Bits bits, int len) throws IOException {
        int[] base = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163,
            195, 227};
        int[] extra = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5};
        int i = base.length - 1;
        while (base[i] > len) {
            i--;
        }
        bits.code(FIRST_LENGTH + i, 6);
        bits.put(len - base[i], extra[i]);
        bits.code(0, 1);                        // distance code 0: distance 1
    }

    private static void chunk(OutputStream out, String type, byte[] data) throws IOException {
        CRC32 crc = new CRC32();
        byte[] t = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        crc.update(t);
        crc.update(data);
        out.write(new Be().u32(data.length).bytes());
        out.write(t);
        out.write(data);
        out.write(new Be().u32(crc.getValue()).bytes());
    }

    /**
     * Writes chunks of one type, each of at most {@code size} data bytes. A full chunk is written only once
     * {@value #KEEP_BACK} more bytes follow it, so the last chunk starts that far before the end of the stream: never
     * inside its varying tail (the last block bits and the Adler-32), which would follow the chunk name.
     */
    private static class ChunkedOut {
        static final int KEEP_BACK = 0x40;
        private final OutputStream out;
        private final String type;
        private final int size;
        private final byte[] buf;
        private int n;

        ChunkedOut(OutputStream out, String type, int size) {
            this.out = out;
            this.type = type;
            this.size = size;
            this.buf = new byte[size + KEEP_BACK];
        }

        void write(int b) throws IOException {
            if (n == buf.length) {
                chunk(out, type, java.util.Arrays.copyOf(buf, size));
                System.arraycopy(buf, size, buf, 0, KEEP_BACK);
                n = KEEP_BACK;
            }
            buf[n++] = (byte) b;
        }

        /**
         * The last chunk, split so that no chunk length ends in a letter byte: the length's last byte stands right
         * before the chunk name and would join it into a word (for example {@code eIDAT}).
         */
        void finish() throws IOException {
            int pos = 0;
            int left = n;
            while (left > 0) {
                int len = (left & 0xFF) <= 0x40 ? left : left > 0x100 ? left & ~0xFF : 0x40;
                chunk(out, type, java.util.Arrays.copyOfRange(buf, pos, pos + len));
                pos += len;
                left -= len;
            }
        }
    }

    /** Deflate's bit order: values least significant bit first, Huffman codes most significant bit first. */
    private static final class Bits {
        private final ChunkedOut out;
        private int acc;
        private int count;

        Bits(ChunkedOut out) {
            this.out = out;
        }

        void put(int value, int n) throws IOException {
            for (int i = 0; i < n; i++) {
                bit(value >>> i & 1);
            }
        }

        void code(int code, int n) throws IOException {
            for (int i = n - 1; i >= 0; i--) {
                bit(code >>> i & 1);
            }
        }

        private void bit(int b) throws IOException {
            acc |= b << count;
            if (++count == 8) {
                out.write(acc);
                acc = 0;
                count = 0;
            }
        }

        void flush() throws IOException {
            if (count > 0) {
                out.write(acc);
                acc = 0;
                count = 0;
            }
        }
    }

    // ---- GIF --------------------------------------------------------------------------------------------------------

    /** Sub-block length: 215 (0xD7, the multiplication sign in Latin-1), no letter in any single-byte reading. */
    static final int SUB_BLOCK = 0xD7;

    /** The steady code: its 12 bits, repeated, form no letter or digit byte at either alignment. */
    static final int STEADY = 3963;

    static void gif(ImageInfo.Gif g, OutputStream out) throws IOException {
        int bits = g.colourBits();
        int min = Math.max(2, bits);
        long perFrame = (long) g.width() * g.height();
        out.write("GIF89a".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(new Le().u16(g.width()).u16(g.height()).u8(0x80 | (bits - 1) << 4 | (bits - 1)).u8(0).u8(0)
                .bytes());
        byte[][] pal = Placeholders.palette(1 << bits);
        for (int i = 0; i < pal[0].length; i++) {
            out.write(pal[0][i]);
            out.write(pal[1][i]);
            out.write(pal[2][i]);
        }
        for (int f = 0; f < g.frames(); f++) {
            out.write(new Le().u8(0x2C).u16(0).u16(0).u16(g.width()).u16(g.height())
                    .u8(g.interlaced() ? 0x40 : 0).u8(min).bytes());
            SubBlocks sb = new SubBlocks(out);
            lzw(new LzwBits(sb), min, perFrame);
            sb.finish();
        }
        out.write(0x3B);
    }

    /**
     * The LZW data of {@code pixels} pixels of colour 0 (GIF89a Appendix F), written to {@code w}, or only counted
     * when {@code w} is null. Returns the bits of the constant part: the clear code, the first pixel and every code
     * of the growing run that was written whole.
     */
    static long lzw(LzwBits w, int min, long pixels) throws IOException {
        int clear = 1 << min;
        Lzw s = new Lzw(w, min);
        s.code(clear, false);
        s.code(0, false);
        long left = pixels - 1;
        int run = 1;
        // The growing run: each code is the entry the decoder is about to add (string = previous + its first).
        while (s.next <= 4095 && left >= run + 1) {
            run++;
            s.code(s.next, true);
            left -= run;
        }
        long constant = s.bits;
        if (s.next > 4095) {
            int steady = STEADY - clear;
            while (left >= steady) {
                s.code(STEADY, true);
                left -= steady;
            }
        }
        if (left >= 2) {
            s.code(clear + (int) left, true);
        } else if (left == 1) {
            s.code(0, true);
        }
        s.code(clear + 1, false);              // end of information
        if (w != null) {
            w.flush();
        }
        return constant;
    }

    /** The decoder's state as the encoder writes: the next table entry and the code size. */
    private static final class Lzw {
        private final LzwBits w;
        int size;
        int next;
        long bits;

        Lzw(LzwBits w, int min) {
            this.w = w;
            this.size = min + 1;
            this.next = (1 << min) + 2;
        }

        /** Writes {@code code}; {@code adds}: the decoder adds a table entry after it, while the table has room. */
        void code(int code, boolean adds) throws IOException {
            if (w != null) {
                w.put(code, size);
            }
            bits += size;
            if (adds && next <= 4095) {
                next++;
                if (next == 1 << size && size < 12) {
                    size++;
                }
            }
        }
    }

    private static final class SubBlocks {
        private final OutputStream out;
        private final byte[] buf = new byte[SUB_BLOCK];
        private int n;

        SubBlocks(OutputStream out) {
            this.out = out;
        }

        void write(int b) throws IOException {
            buf[n++] = (byte) b;
            if (n == buf.length) {
                out.write(n);
                out.write(buf, 0, n);
                n = 0;
            }
        }

        void finish() throws IOException {
            if (n > 0) {
                out.write(n);
                out.write(buf, 0, n);
            }
            out.write(0);
        }
    }

    /** GIF's LZW bit order: codes least significant bit first. */
    static final class LzwBits {
        private final SubBlocks out;
        private int acc;
        private int count;

        LzwBits(SubBlocks out) {
            this.out = out;
        }

        void put(int value, int n) throws IOException {
            for (int i = 0; i < n; i++) {
                acc |= (value >>> i & 1) << count;
                if (++count == 8) {
                    out.write(acc);
                    acc = 0;
                    count = 0;
                }
            }
        }

        void flush() throws IOException {
            if (count > 0) {
                out.write(acc);
                acc = 0;
                count = 0;
            }
        }
    }

    // ---- bytes ------------------------------------------------------------------------------------------------------

    private static final class Be {
        private final java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();

        Be u8(int v) {
            b.write(v);
            return this;
        }

        Be u32(long v) {
            b.write((int) (v >>> 24));
            b.write((int) (v >>> 16));
            b.write((int) (v >>> 8));
            b.write((int) v);
            return this;
        }

        byte[] bytes() {
            return b.toByteArray();
        }
    }

    private static final class Le {
        private final java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();

        Le u8(int v) {
            b.write(v);
            return this;
        }

        Le u16(int v) {
            b.write(v);
            b.write(v >>> 8);
            return this;
        }

        byte[] bytes() {
            return b.toByteArray();
        }
    }
}

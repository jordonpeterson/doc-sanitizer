package docsan.image;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Hand-made images for tests: each carries invented words where real files carry metadata (text chunks, comments,
 * descriptions, text records). Every word is invented.
 */
public final class ImageKit {
    /** Words planted in metadata; none may reach a placeholder. */
    public static final List<String> WORDS = List.of("Quillborne", "Vantreck", "Marrowpins", "Tessaly", "Brindlemoor");

    private ImageKit() {
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    // ---- PNG --------------------------------------------------------------------------------------------------------

    static byte[] chunk(String type, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(12 + data.length);
        b.putInt(data.length).put(ascii(type)).put(data);
        CRC32 crc = new CRC32();
        crc.update(ascii(type));
        crc.update(data);
        b.putInt((int) crc.getValue());
        return b.array();
    }

    /** A PNG with the given header facts, a text chunk, an ICC-profile chunk and a time chunk; pHYs if given. */
    public static byte[] png(int w, int h, int depth, int colourType, boolean interlace, long[] phys) {
        return png(w, h, depth, colourType, interlace, phys, true);
    }

    /** The same; {@code complete} false: the image data is a token stream of a few bytes (a truncated image). */
    public static byte[] png(int w, int h, int depth, int colourType, boolean interlace, long[] phys,
                             boolean complete) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        o.writeBytes(chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) depth)
                .put((byte) colourType).put((byte) 0).put((byte) 0).put((byte) (interlace ? 1 : 0)).array()));
        o.writeBytes(chunk("iCCP", ascii("Quillborne display\0\0junkprofilebytes")));
        if (colourType == 3) {
            o.writeBytes(chunk("PLTE", ascii("VantreckTessalyX")));        // 5 entries and a stray byte: content
        }
        if (phys != null) {
            o.writeBytes(chunk("pHYs", ByteBuffer.allocate(9).putInt((int) phys[0]).putInt((int) phys[1])
                    .put((byte) phys[2]).array()));
        }
        o.writeBytes(chunk("tEXt", ascii("Author\0Marrowpins Brindlemoor")));
        o.writeBytes(chunk("tIME", new byte[] {0x07, (byte) 0xE6, 1, 2, 3, 4, 5}));
        o.writeBytes(chunk("IDAT", complete ? deflateZeros(rawBytes(w, h, depth, colourType, interlace))
                : deflate(ascii("Quillborne pixels"))));
        o.writeBytes(chunk("IEND", new byte[0]));
        return o.toByteArray();
    }

    static byte[] deflate(byte[] d) {
        Deflater def = new Deflater();
        def.setInput(d);
        def.finish();
        byte[] buf = new byte[d.length + 64];
        int n = def.deflate(buf);
        def.end();
        return java.util.Arrays.copyOf(buf, n);
    }

    /** Bytes of filtered image data a PNG of these facts holds (PNG 7.2, 8.2), every scanline with its filter byte. */
    static long rawBytes(int w, int h, int depth, int ct, boolean interlace) {
        int channels = ct == 2 ? 3 : ct == 4 ? 2 : ct == 6 ? 4 : 1;
        long bpp = (long) channels * depth;
        if (!interlace) {
            return (long) h * (1 + (w * bpp + 7) / 8);
        }
        int[][] passes = {{0, 0, 8, 8}, {4, 0, 8, 8}, {0, 4, 4, 8}, {2, 0, 4, 4}, {0, 2, 2, 4}, {1, 0, 2, 2},
            {0, 1, 1, 2}};
        long total = 0;
        for (int[] q : passes) {
            long pw = (w - q[0] + q[2] - 1L) / q[2];
            long ph = (h - q[1] + q[3] - 1L) / q[3];
            if (pw > 0 && ph > 0) {
                total += ph * (1 + (pw * bpp + 7) / 8);
            }
        }
        return total;
    }

    /** A zlib stream of {@code n} zero bytes. */
    static byte[] deflateZeros(long n) {
        Deflater def = new Deflater(1);
        byte[] zeros = new byte[1 << 16];
        byte[] buf = new byte[1 << 16];
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        long left = n;
        while (left > 0) {
            int k = (int) Math.min(left, zeros.length);
            def.setInput(zeros, 0, k);
            left -= k;
            while (!def.needsInput()) {
                o.write(buf, 0, def.deflate(buf));
            }
        }
        def.finish();
        while (!def.finished()) {
            o.write(buf, 0, def.deflate(buf));
        }
        def.end();
        return o.toByteArray();
    }

    /** The chunk types of a PNG, in order. */
    public static List<String> pngChunks(byte[] d) {
        List<String> out = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(d);
        int pos = 8;
        while (pos + 8 <= d.length) {
            int len = b.getInt(pos);
            out.add(new String(d, pos + 4, 4, StandardCharsets.ISO_8859_1));
            pos += 12 + len;
        }
        return out;
    }

    // ---- JPEG -------------------------------------------------------------------------------------------------------

    /**
     * A JPEG with a JFIF segment of the given density (null: no JFIF segment), then a comment and an Exif segment
     * holding words, then the frame of a small image the JDK wrote.
     */
    public static byte[] jpeg(int w, int h, boolean colour, int[] density) throws IOException {
        BufferedImage img = new BufferedImage(w, h, colour ? BufferedImage.TYPE_3BYTE_BGR
                : BufferedImage.TYPE_BYTE_GRAY);
        ByteArrayOutputStream jo = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", jo);
        byte[] base = jo.toByteArray();
        int app0Len = ((base[4] & 0xFF) << 8) | (base[5] & 0xFF);
        int rest = 4 + app0Len;                          // after SOI and the JDK's own APP0
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        if (density != null) {
            o.writeBytes(segment(0xE0, ByteBuffer.allocate(14).put(ascii("JFIF\0")).put((byte) 1).put((byte) 2)
                    .put((byte) density[0]).putShort((short) density[1]).putShort((short) density[2])
                    .put((byte) 0).put((byte) 0).array()));
        }
        o.writeBytes(segment(0xFE, ascii("Quillborne Vantreck camera notes")));
        o.writeBytes(segment(0xE1, ascii("Exif\0\0MM Marrowpins Tessaly serial 4417829")));
        o.write(base, rest, base.length - rest);
        return o.toByteArray();
    }

    /** A JPEG that stops after a frame header of the given precision and component count. */
    public static byte[] jpegFrame(int precision, int components) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        ByteBuffer f = ByteBuffer.allocate(6 + 3 * components).put((byte) precision).putShort((short) 8)
                .putShort((short) 8).put((byte) components);
        for (int i = 0; i < components; i++) {
            f.put((byte) (i + 1)).put((byte) 0x11).put((byte) 0);
        }
        o.writeBytes(segment(0xC0, f.array()));
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return o.toByteArray();
    }

    static byte[] segment(int marker, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(4 + data.length);
        b.put((byte) 0xFF).put((byte) marker).putShort((short) (data.length + 2)).put(data);
        return b.array();
    }

    /** The markers of a JPEG up to the start of scan. */
    public static List<Integer> jpegMarkers(byte[] d) {
        List<Integer> out = new ArrayList<>();
        int pos = 2;
        while (pos + 4 <= d.length && (d[pos] & 0xFF) == 0xFF) {
            int m = d[pos + 1] & 0xFF;
            out.add(m);
            if (m == 0xDA) {
                break;
            }
            pos += 2 + (((d[pos + 2] & 0xFF) << 8) | (d[pos + 3] & 0xFF));
        }
        return out;
    }

    // ---- GIF --------------------------------------------------------------------------------------------------------

    /** A GIF with a global table of 2^bits entries, a comment, an application extension and {@code frames} frames. */
    public static byte[] gif(int w, int h, int bits, boolean interlaced, int frames) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(ascii("GIF89a"));
        o.writeBytes(le16(w));
        o.writeBytes(le16(h));
        o.write(0x80 | 0x70 | (bits - 1));
        o.write(0);
        o.write(0);
        for (int i = 0; i < 3 << bits; i++) {
            o.write("Tessaly".charAt(i % 7));
        }
        o.write(0x21);
        o.write(0xFE);
        subBlocks(o, ascii("Quillborne Vantreck comment"));
        o.write(0x21);
        o.write(0xFF);
        subBlocks(o, ascii("MARROWPINS1.0 Brindlemoor"));
        for (int f = 0; f < frames; f++) {
            o.write(0x21);
            o.write(0xF9);
            subBlocks(o, new byte[] {0, 10, 0, 0});
            o.write(0x2C);
            o.writeBytes(le16(0));
            o.writeBytes(le16(0));
            o.writeBytes(le16(w));
            o.writeBytes(le16(h));
            o.write(interlaced ? 0x40 : 0);
            o.write(2);
            subBlocks(o, ascii("Marrowpins pixel data"));
        }
        o.write(0x3B);
        return o.toByteArray();
    }

    static void subBlocks(ByteArrayOutputStream o, byte[] d) {
        o.write(d.length);
        o.writeBytes(d);
        o.write(0);
    }

    /** The block introducers of a GIF after its colour table: 0x2C frames, 0x21 extensions with their label. */
    public static List<Integer> gifBlocks(byte[] d) {
        List<Integer> out = new ArrayList<>();
        int packed = d[10] & 0xFF;
        int pos = 13 + ((packed & 0x80) != 0 ? 3 << ((packed & 7) + 1) : 0);
        while (pos < d.length) {
            int b = d[pos] & 0xFF;
            if (b == 0x3B) {
                out.add(b);
                break;
            }
            if (b == 0x21) {
                out.add(0x2100 | (d[pos + 1] & 0xFF));
                pos += 2;
            } else {
                out.add(b);
                int ip = d[pos + 9] & 0xFF;
                pos += 10 + ((ip & 0x80) != 0 ? 3 << ((ip & 7) + 1) : 0) + 1;
            }
            while (d[pos] != 0) {
                pos += 1 + (d[pos] & 0xFF);
            }
            pos++;
        }
        return out;
    }

    static byte[] le16(int v) {
        return new byte[] {(byte) v, (byte) (v >>> 8)};
    }

    static byte[] le32(long v) {
        return new byte[] {(byte) v, (byte) (v >>> 8), (byte) (v >>> 16), (byte) (v >>> 24)};
    }

    // ---- BMP --------------------------------------------------------------------------------------------------------

    /** A BMP with a BITMAPV5HEADER (holding words where its profile data go) and a palette of words. */
    public static byte[] bmp(int w, int h, int bits, int compression, int ppmX, int ppmY) {
        int entries = bits <= 8 ? 1 << bits : 0;
        int pixels = compression == 1 ? 2 : (bits * w + 31) / 32 * 4 * Math.abs(h);
        ByteBuffer b = ByteBuffer.allocate(14 + 124 + 4 * entries + pixels).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(b.capacity()).putInt(0).putInt(14 + 124 + 4 * entries);
        b.putInt(124).putInt(w).putInt(h).putShort((short) 1).putShort((short) bits).putInt(compression)
                .putInt(0).putInt(ppmX).putInt(ppmY).putInt(0).putInt(0);
        b.putInt(0x7C00).putInt(0x03E0).putInt(0x001F).putInt(0);   // masks (used for bit fields)
        byte[] rest = ascii("Quillborne profile Vantreck ");
        for (int i = 0; i < 124 - 56; i++) {
            b.put(rest[i % rest.length]);
        }
        byte[] pal = ascii("Marrowpins");
        for (int i = 0; i < 4 * entries; i++) {
            b.put(pal[i % pal.length]);
        }
        if (compression == 1) {
            b.put((byte) 0).put((byte) 1);                          // RLE8: end of bitmap
        }
        return b.array();
    }

    /** An OS/2 1.x bitmap (BITMAPCOREHEADER). */
    public static byte[] bmpCore(int w, int h, int bits) {
        int pal = bits <= 8 ? 3 << bits : 0;
        ByteBuffer b = ByteBuffer.allocate(14 + 12 + pal + (bits * w + 31) / 32 * 4 * h + 32)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(b.capacity()).putInt(0).putInt(26 + pal);
        b.putInt(12).putShort((short) w).putShort((short) h).putShort((short) 1).putShort((short) bits);
        b.put(ascii("Tessaly Brindlemoor pixels here!"));
        return b.array();
    }

    // ---- TIFF -------------------------------------------------------------------------------------------------------

    /** One page of {@link #tiff}: width, height, photometric, bits, samples, extra samples (-1 none), resolution. */
    public record Page(int w, int h, int photometric, int bits, int samples, int extra, long[] res) {
    }

    /** A little-endian TIFF with the given pages; each page also has a description and an artist of words. */
    public static byte[] tiff(Page... pages) {
        int total = 4096;
        for (Page pg : pages) {
            total += 512 + (pg.w() * pg.samples() * pg.bits() + 7) / 8 * pg.h();
        }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        int pos = 8;
        for (int p = 0; p < pages.length; p++) {
            Page pg = pages[p];
            List<int[]> e = new ArrayList<>();
            int data = pos + 2 + 12 * 16 + 4;                // after the directory
            b.position(data);
            int desc = b.position();
            b.put(ascii("Quillborne Vantreck scan\0"));
            int artist = b.position();
            b.put(ascii("Marrowpins\0"));
            int bps = b.position();
            for (int i = 0; i < pg.samples(); i++) {
                b.putShort((short) pg.bits());
            }
            int res = b.position();
            if (pg.res() != null) {
                b.putInt((int) pg.res()[0]).putInt((int) pg.res()[1]).putInt((int) pg.res()[2])
                        .putInt((int) pg.res()[3]);
            }
            int strip = b.position();
            int stripBytes = (pg.w() * pg.samples() * pg.bits() + 7) / 8 * pg.h();
            byte[] px = new byte[stripBytes];
            byte[] word = ascii("Tessaly pixels");
            System.arraycopy(word, 0, px, 0, Math.min(word.length, px.length));
            b.put(px);
            int end = b.position();
            e.add(new int[] {256, 3, 1, pg.w()});
            e.add(new int[] {257, 3, 1, pg.h()});
            e.add(pg.samples() <= 2 ? new int[] {258, 3, pg.samples(), pg.bits() | (pg.samples() == 2
                    ? pg.bits() << 16 : 0)} : new int[] {258, 3, pg.samples(), bps});
            e.add(new int[] {259, 3, 1, 1});
            e.add(new int[] {262, 3, 1, pg.photometric()});
            e.add(new int[] {270, 2, 25, desc});
            e.add(new int[] {273, 4, 1, strip});
            e.add(new int[] {277, 3, 1, pg.samples()});
            e.add(new int[] {278, 3, 1, pg.h()});
            e.add(new int[] {279, 4, 1, stripBytes});
            if (pg.res() != null) {
                e.add(new int[] {282, 5, 1, res});
                e.add(new int[] {283, 5, 1, res + 8});
                e.add(new int[] {296, 3, 1, (int) pg.res()[4]});
            }
            e.add(new int[] {315, 2, 11, artist});
            if (pg.extra() >= 0) {
                e.add(new int[] {338, 3, 1, pg.extra()});
            }
            b.position(pos);
            b.putShort((short) e.size());
            for (int[] x : e) {
                b.putShort((short) x[0]).putShort((short) x[1]).putInt(x[2]).putInt(x[3]);
            }
            int next = p + 1 < pages.length ? end : 0;
            b.putInt(next);
            pos = end;
        }
        return java.util.Arrays.copyOf(b.array(), pos);
    }

    /** Every tag number of every directory of a TIFF the JDK wrote (either byte order). */
    public static List<Integer> tiffTags(byte[] d) {
        ByteBuffer b = ByteBuffer.wrap(d).order(d[0] == 'M' ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
        List<Integer> out = new ArrayList<>();
        long ifd = b.getInt(4) & 0xFFFFFFFFL;
        while (ifd != 0) {
            int n = b.getShort((int) ifd) & 0xFFFF;
            for (int i = 0; i < n; i++) {
                out.add(b.getShort((int) ifd + 2 + 12 * i) & 0xFFFF);
            }
            ifd = b.getInt((int) ifd + 2 + 12 * n) & 0xFFFFFFFFL;
        }
        return out;
    }

    // ---- EMF and WMF ------------------------------------------------------------------------------------------------

    /** An EMF with a description string, a text record of words and an EOF record. */
    public static byte[] emf(boolean extension2) {
        byte[] desc = "Quillborne\0Vantreck\0\0\0".getBytes(StandardCharsets.UTF_16LE);
        int size = extension2 ? 108 : 88;
        ByteBuffer b = ByteBuffer.allocate(size + desc.length + 60 + 20).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1).putInt(size + desc.length);
        b.putInt(0).putInt(0).putInt(639).putInt(479);               // bounds
        b.putInt(0).putInt(0).putInt(16933).putInt(12700);           // frame, 0.01 mm
        b.putInt(0x464D4520).putInt(0x10000).putInt(b.capacity()).putInt(3).putShort((short) 1).putShort((short) 0)
                .putInt(desc.length / 2).putInt(size).putInt(0);
        b.putInt(1920).putInt(1080).putInt(508).putInt(286);
        if (extension2) {
            b.putInt(0).putInt(0).putInt(0).putInt(508000).putInt(285750);
        }
        b.put(desc);
        byte[] text = "Marrowpins Tessaly line".getBytes(StandardCharsets.UTF_16LE);
        b.putInt(84).putInt(60);                                      // a record of 60 bytes holding text
        b.put(java.util.Arrays.copyOf(text, 52));
        b.putInt(14).putInt(20).putInt(0).putInt(16).putInt(20);
        return b.array();
    }

    /** A WMF (placeable or not) with window origin and extent, a text record of words and an EOF record. */
    public static byte[] wmf(boolean placeable) {
        ByteBuffer b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN);
        if (placeable) {
            b.putInt(0x9AC6CDD7).putShort((short) 0).putShort((short) -10).putShort((short) 0).putShort((short) 1440)
                    .putShort((short) 960).putShort((short) 1440).putInt(0).putShort((short) 0x1234);
        }
        int headerAt = b.position();
        b.putShort((short) 1).putShort((short) 9).putShort((short) 0x0300).putInt(0).putShort((short) 0)
                .putInt(16).putShort((short) 0);
        b.putInt(5).putShort((short) 0x020B).putShort((short) -10).putShort((short) 0);
        b.putInt(5).putShort((short) 0x020C).putShort((short) 960).putShort((short) 1450);
        byte[] text = ascii("Brindlemoor Quillborne");
        b.putInt(3 + 1 + text.length / 2 + 2).putShort((short) 0x0521).putShort((short) text.length).put(text)
                .putShort((short) 0).putShort((short) 0);
        b.putInt(3).putShort((short) 0);
        int end = b.position();
        b.putInt(headerAt + 6, (end - headerAt) / 2);
        return java.util.Arrays.copyOf(b.array(), end);
    }
}

package docsan.image;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.plugins.tiff.BaselineTIFFTagSet;
import javax.imageio.plugins.tiff.TIFFDirectory;
import javax.imageio.plugins.tiff.TIFFField;
import javax.imageio.plugins.tiff.TIFFTag;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Point;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.awt.image.MultiPixelPackedSampleModel;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.Raster;
import java.awt.image.SampleModel;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

/**
 * Writes a blank image with the canonical facts {@link ImageProbe} derived and nothing else (PLAN.md 3g, CONTRACT C4,
 * C6): no text chunk, comment, EXIF, XMP, ICC profile, palette, mask or record of the input, and no header field
 * copied from it (review M3-4-a finding 1). The output depends only on the {@link ImageInfo}, so equal facts give
 * equal bytes (O1).
 *
 * <ul>
 *   <li><b>PNG, GIF</b> by hand ({@link Blank}): pixel data that reads as no word.</li>
 *   <li><b>JPEG, TIFF</b> through {@code javax.imageio}, the image backed by a {@link ZeroBuffer} that stores
 *       nothing, so a large placeholder costs no raster memory. JPEG keeps components and the density in whole dots
 *       per inch, mid-grey pixels and tables scaled so no table byte is a letter or digit; TIFF keeps every page's
 *       size, sample layout and resolution, PackBits-compressed.</li>
 *   <li><b>BMP</b> by hand: a 40-byte BITMAPINFOHEADER with the bit count, row order, standard masks and
 *       resolution, the constant palette, zero rows, zero padding so the size byte after {@code BM} is no letter.</li>
 *   <li><b>EMF, WMF</b> by hand: a header-only metafile whose every number is computed from the size ([MS-EMF]
 *       header with a constant reference device, then EOF; [MS-WMF] placeable header in 0.1 mm, header, window
 *       origin 0, 0 and extent, EOF).</li>
 *   <li><b>SVG</b>: an empty {@code svg} element with the original's validated {@code width}, {@code height} and
 *       {@code viewBox}.</li>
 * </ul>
 * Palettes come from {@link #SAFE} bytes. Limits (exit 8): at most {@link #MAX_FRAMES} frames or pages,
 * {@link #MAX_PIXELS} pixels in all, and a placeholder of at most {@link #MAX_BYTES} bytes.
 */
public final class Placeholders {
    /** Frames of a GIF, pages of a TIFF. */
    public static final int MAX_FRAMES = 1024;
    /** Pixels of a placeholder, every frame counted: 2^28, about 16384 x 16384. */
    public static final long MAX_PIXELS = 1L << 28;
    /** An uncompressed BMP placeholder: the size of the largest member the tool reads. */
    public static final long MAX_BYTES = 256L * 1024 * 1024;

    private Placeholders() {
    }

    /** Writes the placeholder of {@code info} to {@code out}. */
    public static void write(ImageInfo info, OutputStream out) throws SanitizeException, IOException {
        if (info.pixels() > MAX_PIXELS) {
            throw ImageProbe.tooLarge(info.format());
        }
        try {
            switch (info) {
                case ImageInfo.Png p -> png(p, out);
                case ImageInfo.Jpeg j -> jpeg(j, out);
                case ImageInfo.Gif g -> gif(g, out);
                case ImageInfo.Bmp b -> bmp(b, out);
                case ImageInfo.Tiff t -> tiff(t, out);
                case ImageInfo.Emf e -> emf(e, out);
                case ImageInfo.Wmf w -> wmf(w, out);
                case ImageInfo.Svg s -> out.write(svg(s).getBytes(StandardCharsets.UTF_8));
            }
        } catch (RuntimeException e) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.IMAGE_WRITE_FAILED, info.format().ordinal());
        }
    }

    /** The placeholder of {@code info} as bytes. */
    public static byte[] bytes(ImageInfo info) throws SanitizeException, IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(info, out);
        return out.toByteArray();
    }

    // ---- constant bytes ---------------------------------------------------------------------------------------------

    /**
     * {@code placeholder} with every byte the facts decide set to zero: what is left is what the tool writes as a
     * constant for the format (review M3-4-a finding 1), each piece justified by its specification:
     * <ul>
     *   <li>PNG (PNG 5.2, 11; RFC 1950): the signature, the chunk names, the zlib and block header, the constant
     *       palette chunk and the {@code IEND} chunk;</li>
     *   <li>JPEG (ITU T.81 B.2, Annex K; JFIF 1.02): the markers, the {@code JFIF} identifier and version, and the
     *       quantization tables, Huffman tables and scan header the JDK writes;</li>
     *   <li>GIF (GIF89a): the signature, the constant colour table, the image separators, the trailer;</li>
     *   <li>BMP: the file type {@code BM}, the header size, the standard masks, the constant palette;</li>
     *   <li>TIFF (6.0, 2): the byte-order header;</li>
     *   <li>EMF ([MS-EMF] 2.3.4.2): the record types and sizes, the signature and version, the constant reference
     *       device, the EOF record;</li>
     *   <li>WMF ([MS-WMF] 2.3.2): the placeable key, the header's type, size and version, the record functions.</li>
     * </ul>
     * The image handler keeps only the tokens a leak checker reads in this, at the same offsets, so a token that
     * involves a size, a resolution or compressed pixels must pass pass 3 like any output (which reads a placeholder
     * as the gate reads any binary layer: {@code LayerKind.GENERATED}). Palettes are drawn from bytes that are no
     * letter or digit ({@link #SAFE}), and PNG and GIF pixels are written letter-free ({@link Blank}), so in practice
     * only the JPEG tables are kept. Not for SVG (text, kept by its markup).
     */
    public static byte[] constants(ImageInfo info, byte[] placeholder) {
        byte[] c = new byte[placeholder.length];
        switch (info) {
            case ImageInfo.Png p -> {
                copy(placeholder, c, 0, 8);
                int pos = 8;
                boolean first = true;
                while (pos + 12 <= placeholder.length) {
                    int len = be32(placeholder, pos);
                    String type = new String(placeholder, pos + 4, 4, StandardCharsets.ISO_8859_1);
                    copy(placeholder, c, pos + 4, 4);
                    if (type.equals("IDAT") && first) {
                        copy(placeholder, c, pos + 8, Math.min(len, Blank.DATA_PREFIX));   // zlib, block header
                        first = false;
                    } else if (type.equals("PLTE") || type.equals("IEND")) {
                        copy(placeholder, c, pos, 12 + len);
                    }
                    pos += 12 + len;
                }
            }
            case ImageInfo.Jpeg j -> {
                copy(placeholder, c, 0, 2);
                int pos = 2;
                while (pos + 4 <= placeholder.length) {
                    int m = placeholder[pos + 1] & 0xFF;
                    int len = (placeholder[pos + 2] & 0xFF) << 8 | (placeholder[pos + 3] & 0xFF);
                    switch (m) {
                        case 0xE0 -> copy(placeholder, c, pos, Math.min(2 + len, 4 + 7));   // marker, length, JFIF\0, version
                        case 0xDB, 0xC4, 0xDA -> copy(placeholder, c, pos, 2 + len);
                        default -> copy(placeholder, c, pos, 2);
                    }
                    pos += 2 + len;
                    if (m == 0xDA) {
                        copy(placeholder, c, placeholder.length - 2, 2);          // EOI
                        break;
                    }
                }
            }
            case ImageInfo.Gif g -> {
                copy(placeholder, c, 0, 6);
                copy(placeholder, c, 13, 3 << g.colourBits());
                long constantBytes;
                try {
                    constantBytes = Blank.lzw(null, Math.max(2, g.colourBits()), (long) g.width() * g.height()) / 8;
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                int pos = 13 + (3 << g.colourBits());
                while (pos < placeholder.length) {
                    c[pos] = placeholder[pos];
                    if ((placeholder[pos] & 0xFF) == 0x3B) {
                        break;
                    }
                    pos += 11;                                                    // image descriptor, code size
                    long data = 0;
                    while (pos < placeholder.length && placeholder[pos] != 0) {
                        int len = placeholder[pos] & 0xFF;
                        int take = (int) Math.max(0, Math.min(len, constantBytes - data));
                        copy(placeholder, c, pos + 1, take);                      // the run's constant codes
                        data += len;
                        pos += 1 + len;
                    }
                    pos++;
                }
            }
            case ImageInfo.Bmp b -> {
                copy(placeholder, c, 0, 2);
                copy(placeholder, c, 14, 4);
                int masks = b.masks() != ImageInfo.BmpMasks.NONE ? 12 : 0;
                int entries = b.bitCount() <= 8 ? 1 << b.bitCount() : 0;
                copy(placeholder, c, 54, masks + 4 * entries);
            }
            case ImageInfo.Tiff t -> {
                copy(placeholder, c, 0, 4);
                tiffColorMaps(placeholder, c);
            }
            case ImageInfo.Emf e -> {
                copy(placeholder, c, 0, 8);
                copy(placeholder, c, 40, 8);
                copy(placeholder, c, 52, 20);
                copy(placeholder, c, 72, 16);
                copy(placeholder, c, 88, 20);
                copy(placeholder, c, placeholder.length - 20, 20);
            }
            case ImageInfo.Wmf w -> {
                int h = w.placeable() ? 22 : 0;
                copy(placeholder, c, 0, w.placeable() ? 6 : 0);
                copy(placeholder, c, h, 6);
                copy(placeholder, c, placeholder.length - 6, 6);
            }
            case ImageInfo.Svg s -> {
            }
        }
        return c;
    }

    /** Copies the values of every ColorMap entry (tag 320, the constant palette) of every directory. */
    private static void tiffColorMaps(byte[] d, byte[] c) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(d).order(d[0] == 'M' ? java.nio.ByteOrder.BIG_ENDIAN
                : java.nio.ByteOrder.LITTLE_ENDIAN);
        long ifd = b.getInt(4) & 0xFFFFFFFFL;
        int guard = 0;
        while (ifd > 0 && ifd + 2 <= d.length && guard++ < MAX_FRAMES) {
            int n = b.getShort((int) ifd) & 0xFFFF;
            for (int i = 0; i < n && ifd + 14 + 12L * i <= d.length; i++) {
                int e = (int) ifd + 2 + 12 * i;
                if ((b.getShort(e) & 0xFFFF) == 320) {
                    long count = b.getInt(e + 4) & 0xFFFFFFFFL;
                    long at = b.getInt(e + 8) & 0xFFFFFFFFL;
                    if (at + 2 * count <= d.length) {
                        copy(d, c, (int) at, (int) (2 * count));
                    }
                }
            }
            long next = ifd + 2 + 12L * n;
            ifd = next + 4 <= d.length ? b.getInt((int) next) & 0xFFFFFFFFL : 0;
        }
    }

    /** The constant markup of an SVG placeholder: element, namespace, attribute names. */
    public static final String SVG_MARKUP = "<svg xmlns=\"" + ImageProbe.SVG_NS + "\" width=\"\" height=\"\" viewBox=\"\"/>";

    private static void copy(byte[] from, byte[] to, int pos, int len) {
        int end = Math.min(from.length, pos + len);
        for (int i = Math.max(0, pos); i < end; i++) {
            to[i] = from[i];
        }
    }

    private static int be32(byte[] d, int pos) {
        return (d[pos] & 0xFF) << 24 | (d[pos + 1] & 0xFF) << 16 | (d[pos + 2] & 0xFF) << 8 | (d[pos + 3] & 0xFF);
    }

    private static int subBlocks(byte[] d, int pos) {
        int p = pos;
        while (p < d.length && d[p] != 0) {
            p += 1 + (d[p] & 0xFF);
        }
        return p + 1;
    }

    // ---- rasters ----------------------------------------------------------------------------------------------------

    /** A data buffer that stores nothing: every element reads as one constant (zero by default), writes are dropped. */
    static final class ZeroBuffer extends DataBuffer {
        private final int value;

        ZeroBuffer(int type, int size) {
            this(type, size, 0);
        }

        ZeroBuffer(int type, int size, int value) {
            super(type, size);
            this.value = value;
        }

        @Override
        public int getElem(int bank, int i) {
            return value;
        }

        @Override
        public void setElem(int bank, int i, int val) {
        }
    }

    /**
     * The constant palette of indexed placeholders: entry 0 is the blank colour; the entries are not a grey ramp, so
     * the PNG writer keeps the palette colour type (PLAN.md 3g).
     */
    static byte[][] palette(int n) {
        byte[] r = new byte[n];
        byte[] g = new byte[n];
        byte[] b = new byte[n];
        int k = SAFE.length;
        for (int i = 0; i < n; i++) {
            r[i] = SAFE[(k - 1 - i % k + k) % k];
            g[i] = SAFE[(k - 1 - i * 7 % k + k) % k];
            b[i] = SAFE[(k - 1 - i * 13 % k + k) % k];
        }
        if (n > 1) {
            g[1] = 0;                                   // entry 1 is not grey, even for a two-entry palette
        }
        return new byte[][] {r, g, b};
    }

    /**
     * The byte values a palette is drawn from: none is a letter or a digit in ASCII, Latin-1 or windows-1252, so a
     * palette reads as no word in any single-byte reading (review M3-4-a finding 1).
     */
    static final byte[] SAFE = safeBytes();

    private static byte[] safeBytes() {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        String c1Letters = "\u0083\u008A\u008C\u008E\u009A\u009C\u009E\u009F";
        for (int v = 0; v < 256; v++) {
            boolean letter = Character.isLetterOrDigit(v) || v == 0xAA || v == 0xB5 || v == 0xBA
                    || c1Letters.indexOf(v) >= 0
                    || v >= 0x80 && v <= 0x9F && Character.isLetter(new String(new byte[] {(byte) v},
                    java.nio.charset.Charset.forName("windows-1252")).charAt(0));
            if (!letter && v != 0) {
                o.write(v);
            }
        }
        return o.toByteArray();
    }

    private static byte[][] greyRamp(int n) {
        byte[] v = new byte[n];
        for (int i = 0; i < n; i++) {
            v[i] = (byte) (i * 255 / (n - 1));
        }
        return new byte[][] {v, v, v};
    }

    private static BufferedImage indexed(int w, int h, int bits, byte[][] pal) {
        int n = 1 << bits;
        IndexColorModel cm = new IndexColorModel(bits == 1 || bits == 2 || bits == 4 ? bits : 8, n, pal[0], pal[1],
                pal[2]);
        SampleModel sm;
        long size;
        if (bits == 1 || bits == 2 || bits == 4) {
            MultiPixelPackedSampleModel m = new MultiPixelPackedSampleModel(DataBuffer.TYPE_BYTE, w, h, bits);
            sm = m;
            size = (long) m.getScanlineStride() * h;
        } else {
            sm = new PixelInterleavedSampleModel(DataBuffer.TYPE_BYTE, w, h, 1, w, new int[] {0});
            size = (long) w * h;
        }
        return image(cm, sm, DataBuffer.TYPE_BYTE, size);
    }

    /** Grey or RGB, with or without alpha, 8 or 16 bits per sample, interleaved; every sample zero. */
    private static BufferedImage component(int w, int h, boolean colour, boolean alpha, int bits) {
        return component(w, h, colour, alpha, bits, 0);
    }

    private static BufferedImage component(int w, int h, boolean colour, boolean alpha, int bits, int sample) {
        int type = bits == 16 ? DataBuffer.TYPE_USHORT : DataBuffer.TYPE_BYTE;
        ColorSpace cs = ColorSpace.getInstance(colour ? ColorSpace.CS_sRGB : ColorSpace.CS_GRAY);
        ColorModel cm = new ComponentColorModel(cs, alpha, false, alpha ? Transparency.TRANSLUCENT
                : Transparency.OPAQUE, type);
        int bands = (colour ? 3 : 1) + (alpha ? 1 : 0);
        int[] offsets = new int[bands];
        for (int i = 0; i < bands; i++) {
            offsets[i] = i;
        }
        if ((long) w * bands > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("row too long");
        }
        SampleModel sm = new PixelInterleavedSampleModel(type, w, h, bands, w * bands, offsets);
        return image(cm, sm, type, (long) w * h * bands, sample);
    }

    private static BufferedImage image(ColorModel cm, SampleModel sm, int type, long size) {
        return image(cm, sm, type, size, 0);
    }

    private static BufferedImage image(ColorModel cm, SampleModel sm, int type, long size, int sample) {
        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("raster too large");
        }
        WritableRaster r = Raster.createWritableRaster(sm, new ZeroBuffer(type, (int) size, sample),
                new Point(0, 0));
        return new BufferedImage(cm, r, false, null);
    }

    private static ImageWriter writer(String format) {
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName(format);
        if (!it.hasNext()) {
            throw new IllegalStateException("no writer");
        }
        return it.next();
    }

    // ---- PNG --------------------------------------------------------------------------------------------------------

    private static void png(ImageInfo.Png p, OutputStream out) throws SanitizeException, IOException {
        try {
            Blank.png(p, out);
        } catch (Blank.TooLarge e) {
            throw ImageProbe.tooLarge(ImageFormat.PNG);
        }
    }

    private static void write(ImageWriter w, OutputStream out, IIOImage image, ImageWriteParam param)
            throws IOException {
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            w.setOutput(ios);
            w.write(null, image, param);
        }
    }

    // ---- JPEG -------------------------------------------------------------------------------------------------------

    private static void jpeg(ImageInfo.Jpeg j, OutputStream out) throws IOException {
        // Mid-grey: every block's DC difference and AC coefficients are zero, so the scan is one short bit pattern
        // repeated, with no run of letters a leak checker could read in it.
        BufferedImage img = component(j.width(), j.height(), j.components() == 3, false, 8, 128);
        ImageWriter w = writer("jpeg");
        try {
            ImageWriteParam param = w.getDefaultWriteParam();
            // Quality 0.835 scales the Annex K quantization tables by 0.33: every entry is below 48, so no table byte
            // is a letter or digit (at the default 0.75 the chrominance table is a run of fifty '2's).
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.835f);
            IIOMetadata meta = w.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), param);
            if (j.dpi() != null) {
                String f = "javax_imageio_jpeg_image_1.0";
                IIOMetadataNode tree = (IIOMetadataNode) meta.getAsTree(f);
                IIOMetadataNode jfif = (IIOMetadataNode) tree.getElementsByTagName("app0JFIF").item(0);
                if (jfif == null) {
                    throw new IllegalStateException("no JFIF segment");
                }
                jfif.setAttribute("resUnits", "1");
                jfif.setAttribute("Xdensity", Integer.toString(j.dpi().x()));
                jfif.setAttribute("Ydensity", Integer.toString(j.dpi().y()));
                meta.setFromTree(f, tree);
            }
            write(w, out, new IIOImage(img, null, meta), param);
        } finally {
            w.dispose();
        }
    }

    // ---- GIF --------------------------------------------------------------------------------------------------------

    private static void gif(ImageInfo.Gif g, OutputStream out) throws SanitizeException, IOException {
        try {
            Blank.gif(g, out);
        } catch (Blank.TooLarge e) {
            throw ImageProbe.tooLarge(ImageFormat.GIF);
        }
    }

    // ---- TIFF -------------------------------------------------------------------------------------------------------

    private static void tiff(ImageInfo.Tiff t, OutputStream out) throws IOException {
        ImageWriter w = writer("tiff");
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            w.setOutput(ios);
            w.prepareWriteSequence(null);
            BaselineTIFFTagSet base = BaselineTIFFTagSet.getInstance();
            for (ImageInfo.TiffPage p : t.pages()) {
                BufferedImage img = switch (p.kind()) {
                    case GREY -> p.bits() < 8 ? indexed(p.width(), p.height(), p.bits(), greyRamp(1 << p.bits()))
                            : component(p.width(), p.height(), false, p.alpha(), p.bits());
                    case RGB -> component(p.width(), p.height(), true, p.alpha(), p.bits());
                    case PALETTE -> indexed(p.width(), p.height(), p.bits(), palette(1 << p.bits()));
                };
                ImageWriteParam param = w.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionType("PackBits");
                IIOMetadata meta = w.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), param);
                TIFFDirectory dir = TIFFDirectory.createFromMetadata(meta);
                ImageInfo.Dpi r = p.dpi();
                if (r != null) {
                    dir.addTIFFField(new TIFFField(base.getTag(BaselineTIFFTagSet.TAG_X_RESOLUTION),
                            TIFFTag.TIFF_RATIONAL, 1, new long[][] {{r.x(), 1}}));
                    dir.addTIFFField(new TIFFField(base.getTag(BaselineTIFFTagSet.TAG_Y_RESOLUTION),
                            TIFFTag.TIFF_RATIONAL, 1, new long[][] {{r.y(), 1}}));
                    dir.addTIFFField(new TIFFField(base.getTag(BaselineTIFFTagSet.TAG_RESOLUTION_UNIT),
                            BaselineTIFFTagSet.RESOLUTION_UNIT_INCH));
                }
                w.writeToSequence(new IIOImage(img, null, dir.getAsMetadata()), param);
            }
            w.endWriteSequence();
        } finally {
            w.dispose();
        }
    }

    // ---- BMP --------------------------------------------------------------------------------------------------------

    private static void bmp(ImageInfo.Bmp b, OutputStream out) throws SanitizeException, IOException {
        long row = ((long) b.bitCount() * b.width() + 31) / 32 * 4;
        // An RLE bitmap stays RLE (review M3-4-a2), and its pixels are the end-of-bitmap code alone: every pixel
        // left at index 0, the way an RLE bitmap that ends early is read. Its size does not grow with the image.
        long image = b.rle() ? 2 : row * b.pixelHeight();
        int entries = b.bitCount() <= 8 ? 1 << b.bitCount() : 0;
        boolean fields = b.masks() != ImageInfo.BmpMasks.NONE;
        int offBits = 14 + 40 + (fields ? 12 : 0) + 4 * entries;
        // Trailing zero bytes so that the size's low byte, written right after "BM", is no letter in any
        // single-byte reading: "BM" and a size byte would spell a word the input's own bitmap spells too.
        long pad = 0;
        while (((offBits + image + pad) & 0xFF) > 0x40) {
            pad++;
        }
        long size = offBits + image + pad;
        if (size > MAX_BYTES) {
            throw ImageProbe.tooLarge(ImageFormat.BMP);
        }
        Le h = new Le();
        h.u8('B').u8('M').u32(size).u32(0).u32(offBits);
        h.u32(40).u32(b.width()).u32(b.signedHeight()).u16(1).u16(b.bitCount())
                .u32(fields ? 3 : b.rle() ? (b.bitCount() == 8 ? 1 : 2) : 0).u32(image)
                .u32(b.dpi() == null ? 0 : ImageInfo.Dpi.perMetre(b.dpi().x()))
                .u32(b.dpi() == null ? 0 : ImageInfo.Dpi.perMetre(b.dpi().y())).u32(0).u32(0);
        switch (b.masks()) {
            case RGB555 -> h.u32(0x7C00).u32(0x03E0).u32(0x001F);
            case RGB565 -> h.u32(0xF800).u32(0x07E0).u32(0x001F);
            case RGB888 -> h.u32(0xFF0000).u32(0x00FF00).u32(0x0000FF);
            case NONE -> {
            }
        }
        byte[][] pal = palette(entries);
        for (int i = 0; i < entries; i++) {
            h.u8(pal[2][i]).u8(pal[1][i]).u8(pal[0][i]).u8(0);
        }
        out.write(h.bytes());
        if (b.rle()) {
            out.write(new byte[] {0, 1});               // end of bitmap
            out.write(new byte[(int) pad]);
            return;
        }
        byte[] zeros = new byte[64 * 1024];
        for (long left = image + pad; left > 0; ) {
            int n = (int) Math.min(left, zeros.length);
            out.write(zeros, 0, n);
            left -= n;
        }
    }

    // ---- EMF and WMF ------------------------------------------------------------------------------------------------

    /** The reference device of every EMF placeholder: 1024 x 768 pixels on 320 x 240 mm (0.3125 mm a pixel). */
    static final int DEVICE_X = 1024;
    static final int DEVICE_Y = 768;
    static final int DEVICE_MM_X = 320;
    static final int DEVICE_MM_Y = 240;

    /**
     * [MS-EMF] 2.3.4.2: a 108-byte header (both extensions) whose frame is the size in 0.01 mm, whose bounds are that
     * size in pixels of the constant reference device, then EMR_EOF. Every number is computed from the size.
     */
    private static void emf(ImageInfo.Emf e, OutputStream out) throws IOException {
        long fw = e.widthMm() * 100L;
        long fh = e.heightMm() * 100L;
        long bw = Math.round(e.widthMm() * (double) DEVICE_X / DEVICE_MM_X);
        long bh = Math.round(e.heightMm() * (double) DEVICE_Y / DEVICE_MM_Y);
        Le h = new Le();
        h.u32(1).u32(108).u32(0).u32(0).u32(bw).u32(bh).u32(0).u32(0).u32(fw).u32(fh)
                .u32(0x464D4520L).u32(0x00010000L).u32(128).u32(2).u16(1).u16(0).u32(0).u32(0).u32(0)
                .u32(DEVICE_X).u32(DEVICE_Y).u32(DEVICE_MM_X).u32(DEVICE_MM_Y)
                .u32(0).u32(0).u32(0).u32(DEVICE_MM_X * 1000L).u32(DEVICE_MM_Y * 1000L);
        h.u32(14).u32(20).u32(0).u32(16).u32(20);        // EMR_EOF: no palette
        out.write(h.bytes());
    }

    /**
     * [MS-WMF]: with a placeable header (bounding box 0, 0, width, height in units of 0.1 mm: 254 to the inch, a
     * computed checksum) or without, a memory-metafile header, the window origin 0, 0 and extent when there is a
     * size, and META_EOF. Every number is computed from the size.
     */
    private static void wmf(ImageInfo.Wmf w, OutputStream out) throws IOException {
        boolean extent = w.width() > 0 || w.height() > 0;
        int records = extent ? 2 : 0;
        long words = 9 + 5L * records + 3;
        Le h = new Le();
        if (w.placeable()) {
            Le k = new Le();
            k.u32(0x9AC6CDD7L).u16(0).u16(0).u16(0).u16(w.width()).u16(w.height()).u16(254).u32(0);
            byte[] kb = k.bytes();
            int sum = 0;
            for (int i = 0; i < 20; i += 2) {
                sum ^= (kb[i] & 0xFF) | (kb[i + 1] & 0xFF) << 8;
            }
            h.raw(kb).u16(sum);
        }
        h.u16(1).u16(9).u16(0x0300).u32(words).u16(0).u32(records > 0 ? 5 : 3).u16(0);
        if (extent) {
            h.u32(5).u16(0x020B).u16(0).u16(0);
            h.u32(5).u16(0x020C).u16(w.height()).u16(w.width());
        }
        h.u32(3).u16(0);                                 // META_EOF
        out.write(h.bytes());
    }

    // ---- SVG --------------------------------------------------------------------------------------------------------

    /** An empty SVG document with the validated size attributes (values hold only digits, '.', '+', '-' and units). */
    static String svg(ImageInfo.Svg s) {
        StringBuilder b = new StringBuilder("<svg xmlns=\"").append(ImageProbe.SVG_NS).append('"');
        if (s.width() != null) {
            b.append(" width=\"").append(s.width()).append('"');
        }
        if (s.height() != null) {
            b.append(" height=\"").append(s.height()).append('"');
        }
        if (s.viewBox() != null) {
            b.append(" viewBox=\"").append(s.viewBox()).append('"');
        }
        return b.append("/>\n").toString();
    }

    /** Little-endian bytes. */
    private static final class Le {
        private final ByteArrayOutputStream b = new ByteArrayOutputStream();

        Le u8(int v) {
            b.write(v);
            return this;
        }

        Le u16(int v) {
            b.write(v);
            b.write(v >>> 8);
            return this;
        }

        Le u32(long v) {
            u16((int) (v & 0xFFFF));
            return u16((int) (v >>> 16 & 0xFFFF));
        }

        Le raw(byte[] d) {
            b.writeBytes(d);
            return this;
        }

        byte[] bytes() {
            return b.toByteArray();
        }
    }
}

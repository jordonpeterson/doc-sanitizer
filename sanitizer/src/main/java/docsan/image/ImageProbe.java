package docsan.image;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.xml.XmlOracle;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the header facts of an image (PLAN.md 3g): format, size, depth, colour mode, interlace, resolution, frames.
 * Only structure is read, never pixels, text, metadata, profiles or comments, and no decoder of the JDK ever sees
 * the input's bytes. Every read is bounds-checked: a header that is truncated or inconsistent is exit 5
 * ({@link LogCode#IMAGE_CORRUPT}); a valid image the tool cannot write a placeholder for is exit 6
 * ({@link LogCode#IMAGE_UNSUPPORTED}); more frames than {@link Placeholders#MAX_FRAMES} is exit 8.
 *
 * <p>The specifications each probe follows: PNG (W3C, 2nd ed.) 5.3 and 11; JPEG ITU T.81 B.1-B.2 and JFIF 1.02;
 * GIF89a; the Windows bitmap file and its BITMAPCOREHEADER and BITMAPINFOHEADER family; TIFF 6.0 part 1; [MS-EMF]
 * 2.3.4.2; [MS-WMF] 2.3.2; SVG 1.1 (7.2 the {@code svg} element, 7.7 {@code viewBox}, 4.2 lengths).
 */
public final class ImageProbe {
    /** The SVG namespace (SVG 1.1, 1.2). */
    public static final String SVG_NS = "http://www.w3.org/2000/svg";

    /** The number logged for content that is no image format the tool knows. */
    static final int UNKNOWN_FORMAT = 8;

    private ImageProbe() {
    }

    /**
     * The facts of the image {@code d}. A raster or metafile format is recognized by its signature; content with no
     * signature is read as SVG when {@code svg} says the container declares it so (a package part of type
     * {@code image/svg+xml}), and is otherwise exit 6.
     */
    public static ImageInfo probe(byte[] d, boolean svg, Budget budget) throws SanitizeException {
        ImageFormat f = ImageFormat.sniff(d.length <= 64 ? d : java.util.Arrays.copyOf(d, 64));
        if (f == null) {
            if (svg) {
                return svg(d, budget);
            }
            throw unsupported(UNKNOWN_FORMAT, 0);
        }
        return switch (f) {
            case PNG -> png(new Bytes(d, f, true), budget);
            case JPEG -> jpeg(new Bytes(d, f, true), budget);
            case GIF -> gif(new Bytes(d, f, false), budget);
            case BMP -> bmp(new Bytes(d, f, false), budget);
            case TIFF -> tiff(d, budget);
            case EMF -> emf(new Bytes(d, f, false), budget);
            case WMF -> wmf(new Bytes(d, f, false), budget);
            case SVG -> throw new IllegalStateException("SVG has no signature");
        };
    }

    /**
     * Whether {@code placeholder} has the facts of {@code original} (C6, S-08). Facts are canonical, so this is
     * equality: a JPEG writer's default 1:1 aspect and a TIFF writer's default 1/1 resolution read as no resolution,
     * as an original without one does.
     */
    public static boolean same(ImageInfo original, ImageInfo placeholder) {
        return original.equals(placeholder);
    }

    // ---- PNG --------------------------------------------------------------------------------------------------------

    private static ImageInfo png(Bytes b, Budget budget) throws SanitizeException {
        // 5.3: the first chunk is IHDR, of 13 bytes (11.2.2).
        if (b.u32(8) != 13 || !b.ascii(12, "IHDR")) {
            throw corrupt(ImageFormat.PNG, 1);
        }
        long w = b.u32(16);
        long h = b.u32(20);
        int depth = b.u8(24);
        int ct = b.u8(25);
        if (w == 0 || h == 0 || w > Integer.MAX_VALUE || h > Integer.MAX_VALUE || b.u8(26) != 0 || b.u8(27) != 0
                || b.u8(28) > 1 || !pngDepth(ct, depth)) {
            throw corrupt(ImageFormat.PNG, 2);
        }
        if (w * h > Placeholders.MAX_PIXELS) {
            throw tooLarge(ImageFormat.PNG);
        }
        // Review M3-4-a2: every chunk's CRC must be right, the IDAT chunks consecutive, and their zlib data must
        // inflate to exactly the image's scanlines before IEND (no salvage of a truncated file).
        ImageInfo.Dpi dpi = null;
        java.util.zip.Inflater inf = new java.util.zip.Inflater();
        long expected = Blank.rawBytes(new ImageInfo.Png((int) w, (int) h, depth, ct, b.u8(28) == 1, null));
        long inflated = 0;
        int idat = 0;                                   // 0 none yet, 1 in the run, 2 run over
        byte[] sink = new byte[1 << 16];
        long pos = 8;
        try {
        while (true) {
            long len = b.u32(pos);
            if (len > Integer.MAX_VALUE || pos + 12 + len > b.length()) {
                throw corrupt(ImageFormat.PNG, 3);
            }
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(b.d, (int) pos + 4, (int) len + 4);
            if (crc.getValue() != b.u32(pos + 8 + len)) {
                throw corrupt(ImageFormat.PNG, 5);
            }
            if (b.ascii(pos + 4, "IDAT")) {
                if (idat == 2) {
                    throw corrupt(ImageFormat.PNG, 6);
                }
                idat = 1;
                inf.setInput(b.d, (int) pos + 8, (int) len);
                try {
                    while (!inf.needsInput() && !inf.finished()) {
                        int n = inf.inflate(sink);
                        inflated += n;
                        if (inflated > expected) {
                            throw corrupt(ImageFormat.PNG, 7);
                        }
                        if (n == 0 && inf.needsDictionary()) {
                            throw corrupt(ImageFormat.PNG, 7);
                        }
                        budget.tick();
                    }
                } catch (java.util.zip.DataFormatException e) {
                    throw corrupt(ImageFormat.PNG, 7);
                }
            } else if (idat == 1) {
                idat = 2;
            }
            if (b.ascii(pos + 4, "pHYs")) {
                // 11.3.5.3: two four-byte unsigned integers and a unit specifier, 0 or 1.
                if (len != 9 || b.u8(pos + 16) > 1) {
                    throw corrupt(ImageFormat.PNG, 4);
                }
                // unit 1: pixels per metre, kept as whole dots per inch; unit 0: an aspect ratio only, not kept.
                dpi = b.u8(pos + 16) == 1 ? ImageInfo.Dpi.fromPerMetre(b.u32(pos + 8), b.u32(pos + 12)) : null;
            }
            if (b.ascii(pos + 4, "IEND")) {
                break;
            }
            pos += 12 + len;
        }
        if (idat == 0 || !inf.finished() || inflated != expected) {
            throw corrupt(ImageFormat.PNG, 8);
        }
        } finally {
            inf.end();
        }
        return new ImageInfo.Png((int) w, (int) h, depth, ct, b.u8(28) == 1, dpi);
    }

    /** PNG 11.2.2, table 11.1: the bit depths each colour type allows. */
    private static boolean pngDepth(int ct, int depth) {
        return switch (ct) {
            case 0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
            case 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
            case 2, 4, 6 -> depth == 8 || depth == 16;
            default -> false;
        };
    }

    /** The JDK's JPEG writer (libjpeg's {@code JPEG_MAX_DIMENSION}) writes no side longer than this. */
    static final int MAX_JPEG_SIDE = 65500;

    // ---- JPEG -------------------------------------------------------------------------------------------------------

    private static ImageInfo jpeg(Bytes b, Budget budget) throws SanitizeException {
        ImageInfo.Dpi density = null;
        boolean jfif = false;
        long pos = 2;
        while (true) {
            if (b.u8(pos) != 0xFF) {
                throw corrupt(ImageFormat.JPEG, 1);
            }
            while (b.u8(pos + 1) == 0xFF) {
                pos++;                                  // B.1.1.2: fill bytes
            }
            int marker = b.u8(pos + 1);
            pos += 2;
            if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD7) {
                continue;                               // TEM, RSTn: no length
            }
            if (marker == 0xD8 || marker == 0xD9 || marker == 0xDA || marker == 0x00) {
                throw corrupt(ImageFormat.JPEG, 2);     // SOI again, EOI or SOS before a frame header
            }
            int len = b.u16(pos);
            if (len < 2 || pos + len > b.length()) {
                throw corrupt(ImageFormat.JPEG, 3);
            }
            long seg = pos + 2;
            if (marker == 0xE0 && !jfif && len >= 16 && b.ascii(seg, "JFIF") && b.u8(seg + 4) == 0) {
                // JFIF units: 1 dots per inch, 2 dots per centimetre; 0 an aspect ratio only, not kept.
                jfif = true;
                int units = b.u8(seg + 7);
                double f = units == 1 ? 1 : units == 2 ? 2.54 : 0;
                density = f == 0 ? null : ImageInfo.Dpi.of(b.u16(seg + 8) * f, b.u16(seg + 10) * f);
            }
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
                if (len < 8) {
                    throw corrupt(ImageFormat.JPEG, 4);
                }
                int precision = b.u8(seg);
                int h = b.u16(seg + 1);
                int w = b.u16(seg + 3);
                int nf = b.u8(seg + 5);
                if (w == 0) {
                    throw corrupt(ImageFormat.JPEG, 5);
                }
                if (precision != 8) {
                    throw unsupported(ImageFormat.JPEG.ordinal(), 1);   // 12-bit: the JDK writes 8 bits only
                }
                if (nf != 1 && nf != 3) {
                    throw unsupported(ImageFormat.JPEG.ordinal(), 2);   // CMYK, YCCK: no writer
                }
                if (h == 0) {
                    throw unsupported(ImageFormat.JPEG.ordinal(), 3);   // height given by a DNL segment
                }
                if (w > MAX_JPEG_SIDE || h > MAX_JPEG_SIDE) {
                    throw unsupported(ImageFormat.JPEG.ordinal(), 5);   // beyond what the JDK's writer writes
                }
                jpegScans(b, pos + len, budget);
                return new ImageInfo.Jpeg(w, h, nf, density);
            }
            if (marker >= 0xC3 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                throw unsupported(ImageFormat.JPEG.ordinal(), 4);       // lossless, hierarchical, arithmetic
            }
            pos += len;
        }
    }

    /**
     * Review M3-4-a2: after the frame header, at least one scan (SOS and entropy-coded data) and then EOI must be
     * there (ITU T.81 B.2.1): a JPEG cut short is refused, not salvaged.
     */
    private static void jpegScans(Bytes b, long from, Budget budget) throws SanitizeException {
        long pos = from;
        int scans = 0;
        long n = 0;
        while (true) {
            if (b.u8(pos) != 0xFF) {
                throw corrupt(ImageFormat.JPEG, 6);
            }
            while (b.u8(pos + 1) == 0xFF) {
                pos++;
            }
            int marker = b.u8(pos + 1);
            pos += 2;
            if (marker == 0xD9) {
                if (scans == 0) {
                    throw corrupt(ImageFormat.JPEG, 7);
                }
                return;
            }
            if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD7) {
                continue;
            }
            int len = b.u16(pos);
            if (len < 2 || pos + len > b.length()) {
                throw corrupt(ImageFormat.JPEG, 8);
            }
            pos += len;
            if (marker == 0xDA) {
                // Entropy-coded data: up to the next marker that is neither a stuffed 0xFF00 nor a restart.
                long start = pos;
                while (true) {
                    if (b.u8(pos) == 0xFF) {
                        int next = b.u8(pos + 1);
                        if (next != 0x00 && (next < 0xD0 || next > 0xD7)) {
                            break;
                        }
                        pos += 2;
                    } else {
                        pos++;
                    }
                    if (++n % (1 << 20) == 0) {
                        budget.tick();
                    }
                }
                if (pos == start) {
                    throw corrupt(ImageFormat.JPEG, 9);
                }
                scans++;
            }
        }
    }

    // ---- GIF --------------------------------------------------------------------------------------------------------

    private static ImageInfo gif(Bytes b, Budget budget) throws SanitizeException {
        int w = b.u16le(6);
        int h = b.u16le(8);
        int packed = b.u8(10);
        if (w == 0 || h == 0) {
            throw corrupt(ImageFormat.GIF, 1);
        }
        int globalBits = (packed & 0x80) != 0 ? (packed & 7) + 1 : 0;
        long pos = 13 + (globalBits > 0 ? 3L << globalBits : 0);
        int frames = 0;
        int localBits = 0;
        boolean interlaced = false;
        while (true) {
            if (pos >= b.length() && frames > 0) {
                break;                                  // no trailer, but every block complete
            }
            int block = b.u8(pos);
            if (block == 0x3B) {
                break;
            }
            if (block == 0x21) {
                b.u8(pos + 1);
                pos = skipSubBlocks(b, pos + 2, budget);
            } else if (block == 0x2C) {
                int ip = b.u8(pos + 9);
                int lct = (ip & 0x80) != 0 ? (ip & 7) + 1 : 0;
                if (frames == 0) {
                    interlaced = (ip & 0x40) != 0;
                    localBits = lct;
                }
                pos += 10 + (lct > 0 ? 3L << lct : 0);
                b.u8(pos);                              // LZW minimum code size
                if (b.u8(pos + 1) == 0) {
                    throw corrupt(ImageFormat.GIF, 4);  // a frame without image data
                }
                pos = skipSubBlocks(b, pos + 1, budget);
                frames++;
                if (frames > Placeholders.MAX_FRAMES) {
                    throw tooLarge(ImageFormat.GIF);
                }
            } else {
                throw corrupt(ImageFormat.GIF, 2);
            }
        }
        if (frames == 0) {
            throw corrupt(ImageFormat.GIF, 3);
        }
        int bits = globalBits > 0 ? globalBits : localBits > 0 ? localBits : 8;
        return new ImageInfo.Gif(w, h, bits, interlaced, frames);
    }

    private static long skipSubBlocks(Bytes b, long pos, Budget budget) throws SanitizeException {
        long p = pos;
        int n = 0;
        while (true) {
            int size = b.u8(p);
            p++;
            if (size == 0) {
                return p;
            }
            p += size;
            if (++n % 4096 == 0) {
                budget.tick();
            }
        }
    }

    // ---- BMP --------------------------------------------------------------------------------------------------------

    private static ImageInfo bmp(Bytes b, Budget budget) throws SanitizeException {
        long dib = b.u32le(14);
        long offBits = b.u32le(10);
        if (dib == 12) {
            // BITMAPCOREHEADER: 16-bit width and height, planes, bits per pixel; no compression, no resolution.
            int w = b.u16le(18);
            int h = b.u16le(20);
            int bits = b.u16le(24);
            if (w == 0 || h == 0 || b.u16le(22) != 1 || bits != 1 && bits != 4 && bits != 8 && bits != 24) {
                throw corrupt(ImageFormat.BMP, 1);
            }
            bmpPixels(b, offBits, 26, w, h, bits, 0, budget);
            return new ImageInfo.Bmp(w, h, bits, ImageInfo.BmpMasks.NONE, null, false);
        }
        b.u8(14 + 39);                                   // the BITMAPINFOHEADER fields are all there
        int w = b.s32le(18);
        int h = b.s32le(22);
        int bits = b.u16le(28);
        long compression = b.u32le(30);
        if (w <= 0 || h == 0 || h == Integer.MIN_VALUE || b.u16le(26) != 1) {
            throw corrupt(ImageFormat.BMP, 2);
        }
        if (bits != 1 && bits != 4 && bits != 8 && bits != 16 && bits != 24 && bits != 32) {
            throw unsupported(ImageFormat.BMP.ordinal(), 1);    // 0: embedded JPEG or PNG; 2: Windows CE
        }
        ImageInfo.BmpMasks masks = ImageInfo.BmpMasks.NONE;
        if (compression == 3 || compression == 6) {
            // BI_BITFIELDS, BI_ALPHABITFIELDS: the colour masks follow the 40-byte header (or are its next fields).
            // Only the layout is kept, as the standard masks for it: 16 bits are 5-6-5 when green has six bits,
            // else 5-5-5; 32 bits are 8-8-8.
            if (bits != 16 && bits != 32) {
                throw corrupt(ImageFormat.BMP, 3);
            }
            masks = bits == 32 ? ImageInfo.BmpMasks.RGB888
                    : Long.bitCount(b.u32le(58)) == 6 ? ImageInfo.BmpMasks.RGB565 : ImageInfo.BmpMasks.RGB555;
        } else if (compression == 1 && bits != 8 || compression == 2 && bits != 4
                || (compression == 1 || compression == 2) && h < 0) {
            throw corrupt(ImageFormat.BMP, 4);
        } else if (compression != 0 && compression != 1 && compression != 2) {
            throw unsupported(ImageFormat.BMP.ordinal(), 2);    // BI_JPEG, BI_PNG, CMYK forms
        }
        bmpPixels(b, offBits, 14 + dib, w, Math.abs((long) h), bits, (int) compression, budget);
        int ppmX = b.s32le(38);
        int ppmY = b.s32le(42);
        return new ImageInfo.Bmp(w, h, bits, masks, ppmX > 0 && ppmY > 0 ? ImageInfo.Dpi.fromPerMetre(ppmX, ppmY)
                : null, compression == 1 || compression == 2);
    }

    /**
     * Review M3-4-a2: the pixel array the header promises must be in the file: every row for an uncompressed
     * bitmap; for RLE, records up to the end-of-bitmap marker, every one inside the file.
     */
    private static void bmpPixels(Bytes b, long offBits, long headerEnd, long w, long h, int bits, int compression,
                                  Budget budget) throws SanitizeException {
        if (offBits < headerEnd || offBits >= b.length()) {
            throw corrupt(ImageFormat.BMP, 5);
        }
        if (compression != 1 && compression != 2) {
            long row = (bits * w + 31) / 32 * 4;
            if (offBits + row * h > b.length()) {
                throw corrupt(ImageFormat.BMP, 6);
            }
            return;
        }
        long pos = offBits;
        long n = 0;
        while (true) {
            int count = b.u8(pos);
            int code = b.u8(pos + 1);
            pos += 2;
            if (count == 0) {
                if (code == 1) {
                    return;                             // end of bitmap
                } else if (code == 2) {
                    pos += 2;                           // delta
                } else if (code >= 3) {
                    long bytes = compression == 1 ? code : (code + 1) / 2;
                    pos += bytes + (bytes & 1);         // absolute run, padded to a word
                }
            }
            if (++n % (1 << 20) == 0) {
                budget.tick();
            }
        }
    }

    // ---- TIFF -------------------------------------------------------------------------------------------------------

    private static final int[] TYPE_SIZE = {0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8};

    private static ImageInfo tiff(byte[] d, Budget budget) throws SanitizeException {
        boolean big = d[0] == 'M';
        Bytes b = new Bytes(d, ImageFormat.TIFF, big);
        List<ImageInfo.TiffPage> pages = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        long ifd = b.u32(4);
        while (ifd != 0) {
            if (pages.size() >= Placeholders.MAX_FRAMES) {
                throw tooLarge(ImageFormat.TIFF);
            }
            if (ifd < 8 || !seen.add(ifd)) {
                throw corrupt(ImageFormat.TIFF, 1);
            }
            int n = b.u16(ifd);
            long next = ifd + 2 + 12L * n;
            b.u8(next + 3);
            pages.add(tiffPage(b, ifd + 2, n));
            ifd = b.u32(next);
            budget.tick();
        }
        if (pages.isEmpty()) {
            throw corrupt(ImageFormat.TIFF, 2);
        }
        return new ImageInfo.Tiff(pages);
    }

    private static ImageInfo.TiffPage tiffPage(Bytes b, long entries, int n) throws SanitizeException {
        long width = -1;
        long height = -1;
        long[] bps = {1};
        long photometric = -1;
        long spp = 1;
        long[] extra = {};
        long[] sampleFormat = {1};
        long[] xres = null;
        long[] offsets = null;
        long[] counts = null;
        long[] yres = null;
        long unit = 2;
        for (int i = 0; i < n; i++) {
            long e = entries + 12L * i;
            int tag = b.u16(e);
            switch (tag) {
                case 256 -> width = single(b, e);
                case 257 -> height = single(b, e);
                case 258 -> bps = values(b, e);
                case 262 -> photometric = single(b, e);
                case 277 -> spp = single(b, e);
                case 282 -> xres = rational(b, e);
                case 283 -> yres = rational(b, e);
                case 296 -> unit = single(b, e);
                case 338 -> extra = values(b, e);
                case 273, 324 -> offsets = array(b, e);
                case 279, 325 -> counts = array(b, e);
                case 339 -> sampleFormat = values(b, e);
                default -> {
                }
            }
        }
        if (width <= 0 || height <= 0 || width > Integer.MAX_VALUE || height > Integer.MAX_VALUE || photometric < 0
                || spp < 1 || bps.length == 0 || unit < 1 || unit > 3) {
            throw corrupt(ImageFormat.TIFF, 3);
        }
        // Review M3-4-a2: the strips or tiles the directory names must be in the file (TIFF 6.0, StripOffsets,
        // StripByteCounts, TileOffsets, TileByteCounts).
        if (offsets == null || counts == null || offsets.length != counts.length) {
            throw corrupt(ImageFormat.TIFF, 9);
        }
        for (int i = 0; i < offsets.length; i++) {
            if (counts[i] == 0 || offsets[i] + counts[i] > b.length()) {
                throw corrupt(ImageFormat.TIFF, 10);
            }
        }
        long bits = bps[0];
        for (long v : bps) {
            if (v != bits) {
                throw unsupported(ImageFormat.TIFF.ordinal(), 1);
            }
        }
        for (long v : sampleFormat) {
            if (v != 1) {
                throw unsupported(ImageFormat.TIFF.ordinal(), 2);   // signed, floating point
            }
        }
        boolean alpha = extra.length == 1 && (extra[0] == 1 || extra[0] == 2);
        if (extra.length > 1 || extra.length == 1 && !alpha) {
            throw unsupported(ImageFormat.TIFF.ordinal(), 3);
        }
        int colour = (int) spp - (alpha ? 1 : 0);
        ImageInfo.TiffKind kind;
        if ((photometric == 0 || photometric == 1) && colour == 1
                && (bits == 1 || bits == 2 || bits == 4 || bits == 8 || bits == 16) && (!alpha || bits >= 8)) {
            kind = ImageInfo.TiffKind.GREY;
        } else if ((photometric == 2 || photometric == 6) && colour == 3 && (bits == 8 || bits == 16)) {
            kind = ImageInfo.TiffKind.RGB;              // YCbCr is colour as RGB is: written as RGB
        } else if (photometric == 3 && colour == 1 && !alpha && (bits == 1 || bits == 2 || bits == 4 || bits == 8)) {
            kind = ImageInfo.TiffKind.PALETTE;
        } else {
            throw unsupported(ImageFormat.TIFF.ordinal(), 4);       // CMYK, CIELab, odd sample layouts
        }
        // ResolutionUnit 2 inch, 3 centimetre; 1 (none) is an aspect ratio only, not kept.
        ImageInfo.Dpi dpi = null;
        if (xres != null && yres != null && xres[1] != 0 && yres[1] != 0 && unit != 1) {
            double f = unit == 3 ? 2.54 : 1;
            dpi = ImageInfo.Dpi.of((double) xres[0] / xres[1] * f, (double) yres[0] / yres[1] * f);
        }
        return new ImageInfo.TiffPage((int) width, (int) height, kind, (int) bits, alpha, dpi);
    }

    /** Where an entry's values are: inside the entry when they fit in four bytes, else at its offset. */
    private static long valuesAt(Bytes b, long e, int type, long count) throws SanitizeException {
        if (type < 1 || type >= TYPE_SIZE.length || count < 1) {
            throw corrupt(ImageFormat.TIFF, 4);
        }
        long size = TYPE_SIZE[type] * count;
        if (size > b.length()) {
            throw corrupt(ImageFormat.TIFF, 5);
        }
        long at = size <= 4 ? e + 8 : b.u32(e + 8);
        b.u8(at + size - 1);
        return at;
    }

    /** The SHORT or LONG values of an entry. */
    private static long[] values(Bytes b, long e) throws SanitizeException {
        int type = b.u16(e + 2);
        long count = b.u32(e + 4);
        if (type != 3 && type != 4 || count > 64) {
            throw corrupt(ImageFormat.TIFF, 6);
        }
        long at = valuesAt(b, e, type, count);
        long[] out = new long[(int) count];
        for (int i = 0; i < count; i++) {
            out[i] = type == 3 ? b.u16(at + 2L * i) : b.u32(at + 4L * i);
        }
        return out;
    }

    /** The SHORT or LONG values of a strip or tile array: at most one per row of the largest image (2^20). */
    private static long[] array(Bytes b, long e) throws SanitizeException {
        int type = b.u16(e + 2);
        long count = b.u32(e + 4);
        if (type != 3 && type != 4 || count > 1 << 20) {
            throw corrupt(ImageFormat.TIFF, 11);
        }
        long at = valuesAt(b, e, type, count);
        long[] out = new long[(int) count];
        for (int i = 0; i < count; i++) {
            out[i] = type == 3 ? b.u16(at + 2L * i) : b.u32(at + 4L * i);
        }
        return out;
    }

    private static long single(Bytes b, long e) throws SanitizeException {
        long[] v = values(b, e);
        if (v.length != 1) {
            throw corrupt(ImageFormat.TIFF, 7);
        }
        return v[0];
    }

    private static long[] rational(Bytes b, long e) throws SanitizeException {
        if (b.u16(e + 2) != 5 || b.u32(e + 4) != 1) {
            throw corrupt(ImageFormat.TIFF, 8);
        }
        long at = valuesAt(b, e, 5, 1);
        return new long[] {b.u32(at), b.u32(at + 4)};
    }

    // ---- EMF and WMF ------------------------------------------------------------------------------------------------

    /** [MS-EMF] 2.3.4.2 EMR_HEADER, 2.2.9 Header object and its extensions. */
    private static ImageInfo emf(Bytes b, Budget budget) throws SanitizeException {
        long size = b.u32le(4);
        if (size < 88 || size > b.length() || size % 4 != 0) {
            throw corrupt(ImageFormat.EMF, 1);
        }
        // Review M3-4-a2: every record inside the file, up to EMR_EOF (2.3.4.1).
        long pos = size;
        long n = 0;
        while (true) {
            long type = b.u32le(pos);
            long rs = b.u32le(pos + 4);
            if (rs < 8 || rs % 4 != 0 || pos + rs > b.length()) {
                throw corrupt(ImageFormat.EMF, 4);
            }
            if (type == 14) {
                break;
            }
            pos += rs;
            if (++n % 4096 == 0) {
                budget.tick();
            }
        }
        // 2.2.9: the frame, in 0.01 mm, gives the picture's size; kept in whole millimetres.
        long w = Math.abs((long) b.s32le(32) - b.s32le(24));
        long h = Math.abs((long) b.s32le(36) - b.s32le(28));
        return new ImageInfo.Emf(mm(w), mm(h));
    }

    private static int mm(long hundredths) {
        return (int) Math.max(1, Math.min(ImageInfo.Emf.MAX_MM, Math.round(hundredths / 100.0)));
    }

    /** [MS-WMF] 2.3.2.3 META_PLACEABLE, 2.3.2.2 META_HEADER, 2.3.5.30-31 META_SETWINDOWORG and META_SETWINDOWEXT. */
    private static ImageInfo wmf(Bytes b, Budget budget) throws SanitizeException {
        long pos = 0;
        long[] placeable = null;
        if (b.u32le(0) == 0x9AC6CDD7L) {
            // The bounding box in logical units and the units per inch: the size, kept in tenths of a millimetre.
            int inch = b.u16le(14);
            if (inch == 0) {
                throw corrupt(ImageFormat.WMF, 4);
            }
            long w = Math.abs((long) b.s16le(10) - b.s16le(6));
            long h = Math.abs((long) b.s16le(12) - b.s16le(8));
            placeable = new long[] {Math.round(w * 254.0 / inch), Math.round(h * 254.0 / inch)};
            pos = 22;
        }
        int type = b.u16le(pos);
        int headerWords = b.u16le(pos + 2);
        int version = b.u16le(pos + 4);
        if (type != 1 && type != 2 || headerWords != 9 || version != 0x0100 && version != 0x0300) {
            throw corrupt(ImageFormat.WMF, 1);
        }
        long declared = b.u32le(pos + 6);
        if (declared < 12 || pos + 2 * declared > b.length()) {
            throw corrupt(ImageFormat.WMF, 3);        // the size the header gives, in 16-bit words
        }
        pos += 18;
        long[] ext = null;
        int n = 0;
        while (true) {
            long words = b.u32le(pos);
            int function = b.u16le(pos + 4);
            if (words < 3 || pos + 2 * words > b.length()) {
                throw corrupt(ImageFormat.WMF, 2);
            }
            if (function == 0x0000) {
                break;                                  // META_EOF
            }
            if (words >= 5 && function == 0x020C && ext == null) {
                ext = new long[] {Math.abs((long) b.s16le(pos + 8)), Math.abs((long) b.s16le(pos + 6))};   // y, x
            }
            pos += 2 * words;
            if (++n % 4096 == 0) {
                budget.tick();
            }
        }
        long[] size = placeable != null ? placeable : ext != null ? ext : new long[] {0, 0};
        long max = Math.max(size[0], size[1]);
        if (max > ImageInfo.Wmf.MAX_EXTENT) {
            double f = (double) ImageInfo.Wmf.MAX_EXTENT / max;
            size = new long[] {Math.max(1, Math.round(size[0] * f)), Math.max(1, Math.round(size[1] * f))};
        }
        return new ImageInfo.Wmf(placeable != null, (int) size[0], (int) size[1]);
    }

    // ---- SVG --------------------------------------------------------------------------------------------------------

    /** SVG 1.1, 4.2: a length is a number with an optional unit; bounded to 5 integer and 4 fraction digits. */
    private static final Pattern LENGTH =
            Pattern.compile("\\+?(?:\\d{1,5}(?:\\.\\d{1,4})?|\\.\\d{1,4})(?:px|pt|pc|mm|cm|in|em|ex|%)?");
    private static final String NUMBER = "-?(?:\\d{1,5}(?:\\.\\d{1,4})?|\\.\\d{1,4})";
    /** SVG 1.1, 7.7: four numbers separated by whitespace and/or a comma. */
    private static final Pattern VIEW_BOX = Pattern.compile(NUMBER + "(?:(?:[ \\t\\r\\n]+,?[ \\t\\r\\n]*|,[ \\t\\r\\n]*)"
            + NUMBER + "){3}");

    /**
     * The root's size attributes. The whole document is checked first by the scanner and the StAX oracle
     * ({@link XmlOracle}: no DTD, nothing fetched), then only the root start tag is read.
     */
    private static ImageInfo svg(byte[] d, Budget budget) throws SanitizeException {
        XmlOracle.check(d, budget);
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(d), budget);
        XmlToken.Start root = null;
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s) {
                root = s;
                break;
            }
        }
        if (root == null || !root.name().equals(new QName(SVG_NS, "svg"))) {
            throw corrupt(ImageFormat.SVG, 1);
        }
        String width = null;
        String height = null;
        String viewBox = null;
        for (XmlToken.Attr a : root.attributes()) {
            if (a.declaration() || !a.name().getNamespaceURI().isEmpty()) {
                continue;
            }
            String v = a.value().strip();
            switch (a.name().getLocalPart()) {
                case "width" -> width = LENGTH.matcher(v).matches() ? v : null;
                case "height" -> height = LENGTH.matcher(v).matches() ? v : null;
                case "viewBox" -> viewBox = VIEW_BOX.matcher(v).matches()
                        ? String.join(" ", v.split("[ \\t\\r\\n]*,[ \\t\\r\\n]*|[ \\t\\r\\n]+")) : null;
                default -> {
                }
            }
        }
        return new ImageInfo.Svg(width, height, viewBox);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    static SanitizeException corrupt(ImageFormat f, int where) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.IMAGE_CORRUPT, f.ordinal(), where);
    }

    static SanitizeException unsupported(int format, int variant) {
        return new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.IMAGE_UNSUPPORTED, format, variant);
    }

    static SanitizeException tooLarge(ImageFormat f) {
        return new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_IMAGE_SIZE, f.ordinal());
    }

    /** Bounds-checked reads: any read past the end is exit 5 for the format being read. */
    private static final class Bytes {
        final byte[] d;
        private final ImageFormat f;
        private final boolean bigEndian;

        Bytes(byte[] d, ImageFormat f, boolean bigEndian) {
            this.d = d;
            this.f = f;
            this.bigEndian = bigEndian;
        }

        long length() {
            return d.length;
        }

        int u8(long pos) throws SanitizeException {
            if (pos < 0 || pos >= d.length) {
                throw corrupt(f, 0);
            }
            return d[(int) pos] & 0xFF;
        }

        int u16(long pos) throws SanitizeException {
            return bigEndian ? u8(pos) << 8 | u8(pos + 1) : u16le(pos);
        }

        long u32(long pos) throws SanitizeException {
            return bigEndian ? (long) u8(pos) << 24 | u8(pos + 1) << 16 | u8(pos + 2) << 8 | u8(pos + 3) : u32le(pos);
        }

        int u16le(long pos) throws SanitizeException {
            return u8(pos) | u8(pos + 1) << 8;
        }

        int s16le(long pos) throws SanitizeException {
            return (short) u16le(pos);
        }

        long u32le(long pos) throws SanitizeException {
            return u8(pos) | (long) u8(pos + 1) << 8 | (long) u8(pos + 2) << 16 | (long) u8(pos + 3) << 24;
        }

        int s32le(long pos) throws SanitizeException {
            return (int) u32le(pos);
        }

        boolean ascii(long pos, String s) throws SanitizeException {
            for (int i = 0; i < s.length(); i++) {
                if (u8(pos + i) != s.charAt(i)) {
                    return false;
                }
            }
            return true;
        }
    }
}

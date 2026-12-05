package docsan.image;

import java.util.List;

/**
 * The facts a placeholder keeps (PLAN.md 3g, CONTRACT C6): pixel size, format, depth and colour mode, interlace,
 * frame count, and the resolution as whole dots per inch. Every fact is canonical (review M3-4-a finding 1): a value
 * {@link ImageProbe} derives from the input's header, never a header field copied as it is, so no run of input bytes
 * can reach a placeholder. Nothing else of the input is kept: no text, metadata, profile, comment, palette entry,
 * mask, device size or bound.
 */
public sealed interface ImageInfo {
    ImageFormat format();

    /** Width and height in pixels for a raster format, for the report; -1 for a metafile or SVG. */
    long pixelWidth();

    long pixelHeight();

    /** Pixels the placeholder holds across every frame (0 for a metafile or SVG), for the limit. */
    long pixels();

    /**
     * A resolution in whole dots per inch, 1 to {@value #MAX_DPI} on each axis: what every format's resolution field
     * becomes ({@link #fromPerMetre}, {@link #perMetre}). Written back in the format's own unit, each value fits in
     * 17 bits, so no resolution field holds more than two printable bytes in a row.
     */
    record Dpi(int x, int y) {
        /** The largest resolution kept; anything above is no resolution. */
        public static final int MAX_DPI = 2400;

        /** The resolution of {@code x}, {@code y} dots per inch rounded, or null outside 1 to {@link #MAX_DPI}. */
        public static Dpi of(double x, double y) {
            long rx = Math.round(x);
            long ry = Math.round(y);
            if (rx < 1 || ry < 1 || rx > MAX_DPI || ry > MAX_DPI || Double.isNaN(x) || Double.isNaN(y)) {
                return null;
            }
            return new Dpi((int) rx, (int) ry);
        }

        /** From pixels per metre (PNG {@code pHYs}, BMP). */
        public static Dpi fromPerMetre(long x, long y) {
            return of(x * 0.0254, y * 0.0254);
        }

        /** Pixels per metre of {@code dpi}, rounded: 96 dpi is 3780. */
        public static long perMetre(int dpi) {
            return Math.round(dpi / 0.0254);
        }
    }

    /** PNG: {@code IHDR} facts and the {@code pHYs} resolution (null: no chunk, or an aspect ratio only). */
    record Png(int width, int height, int depth, int colourType, boolean interlaced, Dpi dpi) implements ImageInfo {
        public ImageFormat format() {
            return ImageFormat.PNG;
        }

        public long pixelWidth() {
            return width;
        }

        public long pixelHeight() {
            return height;
        }

        public long pixels() {
            return (long) width * height;
        }
    }

    /**
     * JPEG: the frame header (ITU T.81, B.2.2) and the JFIF density (null: no JFIF segment, or an aspect ratio only).
     *
     * @param components 1 (grey) or 3 (colour)
     */
    record Jpeg(int width, int height, int components, Dpi dpi) implements ImageInfo {
        public ImageFormat format() {
            return ImageFormat.JPEG;
        }

        public long pixelWidth() {
            return width;
        }

        public long pixelHeight() {
            return height;
        }

        public long pixels() {
            return (long) width * height;
        }
    }

    /**
     * GIF (GIF89a): the logical screen, the colour table size of the global table or else the first frame's (bits
     * per entry, 1 to 8), the first frame's interlace flag, the number of frames.
     */
    record Gif(int width, int height, int colourBits, boolean interlaced, int frames) implements ImageInfo {
        public ImageFormat format() {
            return ImageFormat.GIF;
        }

        public long pixelWidth() {
            return width;
        }

        public long pixelHeight() {
            return height;
        }

        public long pixels() {
            return (long) width * height * frames;
        }
    }

    /** The channel layout of a 16- or 32-bit BMP: one of the standard masks, never the input's own values. */
    enum BmpMasks {
        /** {@code BI_RGB}: no masks (16-bit is 5-5-5, 32-bit 8-8-8). */
        NONE,
        /** {@code BI_BITFIELDS} 5-5-5. */
        RGB555,
        /** {@code BI_BITFIELDS} 5-6-5. */
        RGB565,
        /** {@code BI_BITFIELDS} 8-8-8. */
        RGB888
    }

    /**
     * BMP (BITMAPINFOHEADER): width, height with its sign (negative: rows top-down), bits per pixel, the standard
     * masks closest to the input's, the resolution, and whether the pixels are run-length encoded (RLE8, RLE4).
     */
    record Bmp(int width, int signedHeight, int bitCount, BmpMasks masks, Dpi dpi, boolean rle) implements ImageInfo {
        public ImageFormat format() {
            return ImageFormat.BMP;
        }

        public long pixelWidth() {
            return width;
        }

        public long pixelHeight() {
            return Math.abs((long) signedHeight);
        }

        public long pixels() {
            return pixelWidth() * pixelHeight();
        }
    }

    /** What a TIFF page's samples mean (TIFF 6.0, PhotometricInterpretation). */
    enum TiffKind { GREY, RGB, PALETTE }

    /** One TIFF page (image file directory); {@code dpi} null when it has no absolute resolution. */
    record TiffPage(int width, int height, TiffKind kind, int bits, boolean alpha, Dpi dpi) {
    }

    /** TIFF 6.0: every page, in order. */
    record Tiff(List<TiffPage> pages) implements ImageInfo {
        public Tiff {
            pages = List.copyOf(pages);
        }

        public ImageFormat format() {
            return ImageFormat.TIFF;
        }

        public long pixelWidth() {
            return pages.get(0).width();
        }

        public long pixelHeight() {
            return pages.get(0).height();
        }

        public long pixels() {
            long n = 0;
            for (TiffPage p : pages) {
                n += (long) p.width() * p.height();
            }
            return n;
        }
    }

    /**
     * EMF: the picture's size in whole millimetres (from the header's frame, 1 to {@link #MAX_MM}). Bounds, frame and
     * reference device of the placeholder are computed from it ({@link Placeholders}).
     */
    record Emf(int widthMm, int heightMm) implements ImageInfo {
        /** Ten metres. */
        public static final int MAX_MM = 10000;

        public ImageFormat format() {
            return ImageFormat.EMF;
        }

        public long pixelWidth() {
            return -1;
        }

        public long pixelHeight() {
            return -1;
        }

        public long pixels() {
            return 0;
        }
    }

    /**
     * WMF: with a placeable header, the picture's size in tenths of a millimetre; without one, the extent of the
     * first window-extent record in logical units, or 0 x 0 when there is none. Either way 0 to {@link #MAX_EXTENT},
     * scaled down with its aspect ratio when larger, so every 16-bit field of the placeholder has a high byte below
     * 0x20.
     */
    record Wmf(boolean placeable, int width, int height) implements ImageInfo {
        public static final int MAX_EXTENT = 8191;

        public ImageFormat format() {
            return ImageFormat.WMF;
        }

        public long pixelWidth() {
            return -1;
        }

        public long pixelHeight() {
            return -1;
        }

        public long pixels() {
            return 0;
        }
    }

    /**
     * SVG: the root element's {@code width}, {@code height} and {@code viewBox}, each null when absent or not of the
     * shape SVG gives it (validated by {@link ImageProbe}; nothing else of the document is read).
     */
    record Svg(String width, String height, String viewBox) implements ImageInfo {
        public ImageFormat format() {
            return ImageFormat.SVG;
        }

        public long pixelWidth() {
            return -1;
        }

        public long pixelHeight() {
            return -1;
        }

        public long pixels() {
            return 0;
        }
    }
}

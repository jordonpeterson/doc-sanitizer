package docsan.image;

import java.util.List;
import java.util.Locale;

/**
 * The image formats the tool makes placeholders for (PLAN.md 3g, D3): how each is recognized by content, and the
 * file extensions that name it (gate-issues/019, acceptance item of M2-2: an image member's extension follows the
 * same strict/standard rule as any other member's, so it needs a list).
 *
 * <p>Extensions, compared without regard to case, each from the format's media-type registration or specification:
 * <ul>
 *   <li>PNG {@code .png}: PNG (W3C, 2nd ed.), 15.1, and the IANA {@code image/png} registration.</li>
 *   <li>JPEG {@code .jpg .jpeg .jpe .jfif}: the IANA {@code image/jpeg} registration ({@code jpeg jpg jpe}) and the
 *       JFIF 1.02 file format ({@code jfif}); ECMA-376 packages use the same ({@code docsan/opc/content-types.rules}).</li>
 *   <li>GIF {@code .gif}: the IANA {@code image/gif} registration (RFC 2046).</li>
 *   <li>BMP {@code .bmp .dib}: the IANA {@code image/bmp} registration (device-independent bitmap).</li>
 *   <li>TIFF {@code .tif .tiff}: RFC 3302 ({@code image/tiff}).</li>
 *   <li>EMF {@code .emf}, WMF {@code .wmf}: RFC 7903 ({@code image/emf}, {@code image/wmf}).</li>
 *   <li>SVG {@code .svg}: SVG 1.1, Appendix P (media type registration).</li>
 * </ul>
 */
public enum ImageFormat {
    PNG(".png"),
    JPEG(".jpg", ".jpeg", ".jpe", ".jfif"),
    GIF(".gif"),
    BMP(".bmp", ".dib"),
    TIFF(".tif", ".tiff"),
    EMF(".emf"),
    WMF(".wmf"),
    SVG(".svg");

    private final List<String> extensions;

    ImageFormat(String... extensions) {
        this.extensions = List.of(extensions);
    }

    /** The extensions of this format, lower case with the dot. */
    public List<String> extensions() {
        return extensions;
    }

    /**
     * Whether a file named with {@code extension} (Python's {@code Path.suffix}: with the dot, or empty) holding an
     * image of this format is an extension mismatch (CONTRACT 1.2, D6). No extension never mismatches.
     */
    public boolean mismatches(String extension) {
        if (extension == null || extension.isEmpty()) {
            return false;
        }
        return !extensions.contains(extension.toLowerCase(Locale.ROOT));
    }

    /**
     * The raster or metafile format {@code h} starts with, or null (SVG is XML and has no signature). Signatures of
     * two bytes (BMP) or of bytes text can begin with (WMF) are confirmed by header fields, so that text is not taken
     * for an image (PLAN.md 2.4).
     *
     * @param h the first 64 bytes of the content, or fewer
     */
    public static ImageFormat sniff(byte[] h) {
        if (at(h, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return PNG;
        }
        if (at(h, 0, 0xFF, 0xD8, 0xFF)) {
            return JPEG;
        }
        if (at(h, 0, 'G', 'I', 'F', '8', '7', 'a') || at(h, 0, 'G', 'I', 'F', '8', '9', 'a')) {
            return GIF;
        }
        if (bmp(h)) {
            return BMP;
        }
        if (at(h, 0, 'I', 'I', 42, 0) || at(h, 0, 'M', 'M', 0, 42)) {
            return TIFF;
        }
        if (h.length >= 44 && u32(h, 0) == 1 && at(h, 40, ' ', 'E', 'M', 'F')) {
            return EMF;
        }
        if (wmf(h)) {
            return WMF;
        }
        return null;
    }

    /** "BM", reserved fields zero, and a known DIB header size. */
    private static boolean bmp(byte[] h) {
        if (h.length < 18 || !at(h, 0, 'B', 'M') || !at(h, 6, 0, 0, 0, 0)) {
            return false;
        }
        long dib = u32(h, 14);
        return dib == 12 || dib == 40 || dib == 52 || dib == 56 || dib == 64 || dib == 108 || dib == 124;
    }

    /** Placeable WMF key, or a standard WMF header: type 1 or 2, header size 9 words, version 1.0 or 3.0. */
    private static boolean wmf(byte[] h) {
        if (at(h, 0, 0xD7, 0xCD, 0xC6, 0x9A)) {
            return true;
        }
        if (h.length < 6) {
            return false;
        }
        int type = u16(h, 0);
        int size = u16(h, 2);
        int version = u16(h, 4);
        return (type == 1 || type == 2) && size == 9 && (version == 0x0100 || version == 0x0300);
    }

    static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | (b[off + 1] & 0xFF) << 8;
    }

    static long u32(byte[] b, int off) {
        return (b[off] & 0xFFL) | (b[off + 1] & 0xFFL) << 8 | (b[off + 2] & 0xFFL) << 16 | (b[off + 3] & 0xFFL) << 24;
    }

    private static boolean at(byte[] h, int off, int... bytes) {
        if (h.length < off + bytes.length) {
            return false;
        }
        for (int i = 0; i < bytes.length; i++) {
            if ((h[off + i] & 0xFF) != bytes[i]) {
                return false;
            }
        }
        return true;
    }
}

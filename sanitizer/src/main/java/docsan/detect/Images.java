package docsan.detect;

import docsan.image.ImageFormat;

/**
 * Image signatures (PLAN.md 2.4): PNG, JPEG, GIF, BMP, TIFF, EMF, WMF. The signatures live with the placeholders
 * that replace these images ({@link ImageFormat#sniff}, M3-4), so detection and the image handler agree on what an
 * image is.
 */
final class Images {
    private Images() {
    }

    /** @param h the first 64 bytes of the content, or fewer */
    static boolean recognize(byte[] h) {
        return ImageFormat.sniff(h) != null;
    }
}

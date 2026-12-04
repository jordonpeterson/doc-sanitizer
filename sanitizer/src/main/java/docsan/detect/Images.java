package docsan.detect;

/**
 * Image signatures (PLAN.md 2.4): PNG, JPEG, GIF, BMP, TIFF, EMF, WMF. Signatures of two bytes (BMP) or of bytes that
 * text can begin with are confirmed by header fields, so that text is not taken for an image.
 */
final class Images {
    private Images() {
    }

    /** @param h the first 64 bytes of the content, or fewer */
    static boolean recognize(byte[] h) {
        return png(h) || jpeg(h) || gif(h) || bmp(h) || tiff(h) || emf(h) || wmf(h);
    }

    private static boolean png(byte[] h) {
        return at(h, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
    }

    private static boolean jpeg(byte[] h) {
        return at(h, 0, 0xFF, 0xD8, 0xFF);
    }

    private static boolean gif(byte[] h) {
        return at(h, 0, 'G', 'I', 'F', '8', '7', 'a') || at(h, 0, 'G', 'I', 'F', '8', '9', 'a');
    }

    /** "BM", reserved fields zero, and a known DIB header size. */
    private static boolean bmp(byte[] h) {
        if (h.length < 18 || !at(h, 0, 'B', 'M') || !at(h, 6, 0, 0, 0, 0)) {
            return false;
        }
        int dib = ZipPeek.u32(h, 14);
        return dib == 12 || dib == 40 || dib == 52 || dib == 56 || dib == 64 || dib == 108 || dib == 124;
    }

    private static boolean tiff(byte[] h) {
        return at(h, 0, 'I', 'I', 42, 0) || at(h, 0, 'M', 'M', 0, 42);
    }

    /** EMR_HEADER record (type 1) with the " EMF" signature at offset 40. */
    private static boolean emf(byte[] h) {
        return h.length >= 44 && ZipPeek.u32(h, 0) == 1 && at(h, 40, ' ', 'E', 'M', 'F');
    }

    /** Placeable WMF key, or a standard WMF header: type 1 or 2, header size 9 words, version 1.0 or 3.0. */
    private static boolean wmf(byte[] h) {
        if (at(h, 0, 0xD7, 0xCD, 0xC6, 0x9A)) {
            return true;
        }
        if (h.length < 6) {
            return false;
        }
        int type = ZipPeek.u16(h, 0);
        int size = ZipPeek.u16(h, 2);
        int version = ZipPeek.u16(h, 4);
        return (type == 1 || type == 2) && size == 9 && (version == 0x0100 || version == 0x0300);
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

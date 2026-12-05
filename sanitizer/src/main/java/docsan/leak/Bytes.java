package docsan.leak;

/** Byte-level tests {@link LayerWalker} decides with. */
final class Bytes {
    private Bytes() {
    }

    /** Sample length {@link #looksBinary} judges by. */
    static final int SAMPLE = 4096;

    private static final byte[][] MAGIC = {
        {(byte) 0x89, 'P', 'N', 'G'}, {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, {'G', 'I', 'F', '8'}, {'%', 'P', 'D', 'F'},
        {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0}, {0x1F, (byte) 0x8B}, {'B', 'M'}, {'I', 'I', '*', 0}, {'M', 'M', 0, '*'},
    };

    static boolean startsWith(byte[] d, byte[] p) {
        if (d.length < p.length) {
            return false;
        }
        for (int i = 0; i < p.length; i++) {
            if (d[i] != p[i]) {
                return false;
            }
        }
        return true;
    }

    /** A byte-order mark: UTF-8 (3), UTF-16LE or UTF-16BE (2), or 0. */
    static int bom(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF) {
            return 3;
        }
        if (d.length >= 2 && (((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) || ((d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF))) {
            return 2;
        }
        return 0;
    }

    /**
     * Whether a layer is binary rather than text, by the gate's definition ({@code gate/layers.py}
     * {@code looks_binary}), so the two sides tokenize the same layers the same way. On the first
     * {@value #SAMPLE} bytes: a UTF-16 byte-order mark is text; a known file signature is binary; so is a sample
     * in which more than one byte in twenty is a control other than tab, LF, VT, FF, CR; or one in which more than
     * a third of the bytes are 0x80 or above and that is not UTF-8 (a sequence cut off at the end of the sample
     * does not count).
     */
    static boolean looksBinary(byte[] d) {
        int n = Math.min(d.length, SAMPLE);
        if (n == 0) {
            return false;
        }
        if (n >= 2 && (((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) || ((d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF))) {
            return false;
        }
        for (byte[] m : MAGIC) {
            if (startsWith(d, m)) {
                return true;
            }
        }
        int ctrl = 0;
        int high = 0;
        for (int i = 0; i < n; i++) {
            int b = d[i] & 0xFF;
            if (b < 9 || (b > 13 && b < 32)) {
                ctrl++;
            } else if (b >= 0x80) {
                high++;
            }
        }
        if (ctrl * 20 > n) {
            return true;
        }
        return high * 3 > n && utf8Error(d, 0, n, true);
    }

    /** Whether {@code d[from, to)} is strict UTF-8 (Unicode table 3-7: no overlong form, surrogate or value above U+10FFFF). */
    static boolean strictUtf8(byte[] d, int from, int to) {
        return !utf8Error(d, from, to, false);
    }

    /** Whether there is an invalid sequence; with {@code prefixOk} a valid but incomplete one at the end is fine. */
    private static boolean utf8Error(byte[] d, int from, int to, boolean prefixOk) {
        int i = from;
        while (i < to) {
            int b = d[i] & 0xFF;
            if (b < 0x80) {
                i++;
                continue;
            }
            int len;
            int lo = 0x80;
            int hi = 0xBF;
            if (b >= 0xC2 && b <= 0xDF) {
                len = 2;
            } else if (b == 0xE0) {
                len = 3;
                lo = 0xA0;
            } else if (b == 0xED) {
                len = 3;
                hi = 0x9F;
            } else if (b >= 0xE1 && b <= 0xEF) {
                len = 3;
            } else if (b == 0xF0) {
                len = 4;
                lo = 0x90;
            } else if (b == 0xF4) {
                len = 4;
                hi = 0x8F;
            } else if (b >= 0xF1 && b <= 0xF3) {
                len = 4;
            } else {
                return true;
            }
            for (int k = 1; k < len; k++) {
                if (i + k >= to) {
                    return !prefixOk;
                }
                int c = d[i + k] & 0xFF;
                if (c < (k == 1 ? lo : 0x80) || c > (k == 1 ? hi : 0xBF)) {
                    return true;
                }
            }
            i += len;
        }
        return false;
    }

    /** A zip local header or end-of-central-directory signature anywhere in the data. */
    static boolean zipSignature(byte[] d) {
        for (int i = 0; i + 3 < d.length; i++) {
            if (d[i] == 'P' && d[i + 1] == 'K' && ((d[i + 2] == 3 && d[i + 3] == 4) || (d[i + 2] == 5 && d[i + 3] == 6))) {
                return true;
            }
        }
        return false;
    }
}

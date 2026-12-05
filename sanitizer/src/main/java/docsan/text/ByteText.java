package docsan.text;

import java.util.Arrays;

/**
 * The decoded form every text handler works on (PLAN.md 3f): a byte-order mark kept as bytes, then a sequence of
 * items, each either a code point with the bytes it came from, or an <b>opaque item</b> holding bytes that did not
 * decode. Opaque items are class "other": never scrambled, written back unchanged ({@link TextCodec#encode}).
 *
 * <p>{@link #text()} is what the tokenizer and the scramble engine see: one code point per item, and
 * {@link #OPAQUE} (U+FFFD, a symbol, so "other") for each opaque item. No item is ever shown as a lone surrogate, so
 * two items can never be joined into one code point by Java's {@code char} pairing: an unpaired UTF-16 surrogate
 * followed by an opaque byte stays two "other" positions, as in the gate's Python. Line endings are code points like
 * any other and are never interpreted.
 *
 * <p>Immutable.
 */
public final class ByteText {
    /** The character {@link #text()} shows for an opaque item. */
    public static final int OPAQUE = 0xFFFD;
    private static final int OPAQUE_ITEM = -1;

    private final byte[] data;
    private final TextCodec.Encoding encoding;
    private final int[] cps;
    private final int[] starts;
    private final int size;
    private final int opaqueCount;
    private String text;

    private ByteText(byte[] data, TextCodec.Encoding encoding, int[] cps, int[] starts, int size, int opaqueCount) {
        this.data = data;
        this.encoding = encoding;
        this.cps = cps;
        this.starts = starts;
        this.size = size;
        this.opaqueCount = opaqueCount;
    }

    public TextCodec.Encoding encoding() {
        return encoding;
    }

    /** Length of the byte-order mark at the start of {@link #bytes()}; 0 when there is none. */
    public int bomLength() {
        return encoding.bomLength();
    }

    /** Number of items. */
    public int size() {
        return size;
    }

    /** Number of opaque items. */
    public int opaqueCount() {
        return opaqueCount;
    }

    public boolean opaque(int i) {
        check(i);
        return cps[i] == OPAQUE_ITEM;
    }

    /** The code point of item {@code i}, or {@link #OPAQUE} for an opaque item. */
    public int codePoint(int i) {
        check(i);
        return cps[i] == OPAQUE_ITEM ? OPAQUE : cps[i];
    }

    /** Offset of item {@code i}'s first byte in {@link #bytes()}. */
    public int byteStart(int i) {
        check(i);
        return starts[i];
    }

    /** Offset after item {@code i}'s last byte in {@link #bytes()}. */
    public int byteEnd(int i) {
        check(i);
        return i + 1 < size ? starts[i + 1] : data.length;
    }

    /** The original bytes, byte-order mark included (a copy). */
    public byte[] bytes() {
        return data.clone();
    }

    byte[] rawBytes() {
        return data;
    }

    /** The text, BOM excluded: one code point per item, {@link #OPAQUE} for an opaque item. */
    public String text() {
        String t = text;
        if (t == null) {
            StringBuilder sb = new StringBuilder(size + 16);
            for (int i = 0; i < size; i++) {
                sb.appendCodePoint(cps[i] == OPAQUE_ITEM ? OPAQUE : cps[i]);
            }
            t = sb.toString();
            text = t;
        }
        return t;
    }

    private void check(int i) {
        if (i < 0 || i >= size) {
            throw new IndexOutOfBoundsException(i);
        }
    }

    /** Collects items from a decoder; items must arrive in order and cover the data after the BOM without gaps. */
    static final class Builder implements TextCodec.ItemSink {
        private final byte[] data;
        private final TextCodec.Encoding encoding;
        private int[] cps;
        private int[] starts;
        private int size;
        private int opaque;
        private int next;

        Builder(byte[] data, TextCodec.Encoding encoding) {
            this.data = data;
            this.encoding = encoding;
            this.next = encoding.bomLength();
            // Items never outnumber the bytes (half of them in UTF-16): sized once, never copied while growing
            // (review M1-5-a finding 2: the growth copies held up to 12 bytes per input byte at once).
            int items = Math.max(16, data.length - next);
            if (encoding.form() == TextCodec.Form.UTF_16LE || encoding.form() == TextCodec.Form.UTF_16BE) {
                items = Math.max(16, (data.length - next + 1) / 2);
            }
            cps = new int[items];
            starts = new int[items];
        }

        @Override
        public void item(int cp, int start, int end) {
            add(cp, start, end);
        }

        @Override
        public void opaque(int start, int end) {
            add(OPAQUE_ITEM, start, end);
            opaque++;
        }

        private void add(int cp, int start, int end) {
            if (start != next || end <= start || end > data.length) {
                throw new IllegalStateException("items out of order");
            }
            if (size == cps.length) {
                int cap = Math.max(16, size + (size >> 1));
                cps = Arrays.copyOf(cps, cap);
                starts = Arrays.copyOf(starts, cap);
            }
            cps[size] = cp;
            starts[size] = start;
            size++;
            next = end;
        }

        ByteText build() {
            if (next != data.length) {
                throw new IllegalStateException("items do not cover the data");
            }
            return new ByteText(data, encoding, cps, starts, size, opaque);
        }
    }
}

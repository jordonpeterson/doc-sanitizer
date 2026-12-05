package docsan.leak;

/**
 * Where a piece of text handed to a {@link LayerSink} came from: the last step that produced it (PLAN.md 3a).
 * Every kind but {@link #BINARY_RUNS} is tokenized in full.
 */
public enum LayerKind {
    /** A part's own bytes, in one of the readings {@link LayerWalker} applies. */
    RAW,
    /** UTF-16 decoded and written as UTF-8, unpaired surrogates kept as three-byte sequences. */
    UTF16,
    /** HTML character references decoded, the way Python's {@code html.unescape} does. */
    ENTITY,
    /** {@code %XX} escapes decoded to bytes. */
    PERCENT,
    /** {@code \}{@code uXXXX}, {@code \}{@code xXX} and CSS {@code \}{@code X..} escapes decoded. */
    BACKSLASH,
    /** A run of 24 or more base64 characters decoded. */
    BASE64,
    /** A zlib or gzip stream inflated. */
    INFLATED,
    /**
     * Printable ASCII runs and UTF-16LE ASCII runs of six or more characters in a layer that looks binary. Random
     * bytes spell short words by accident on both sides, so only tokens of {@value #BINARY_MIN_TOKEN} or more code
     * points count.
     */
    BINARY_RUNS;

    /** Shortest token, in code points, that counts in a {@link #BINARY_RUNS} piece. */
    public static final int BINARY_MIN_TOKEN = 6;

    /** Shortest token, in code points, that counts in a piece of this kind (0: every token). */
    public int minTokenLength() {
        return this == BINARY_RUNS ? BINARY_MIN_TOKEN : 0;
    }
}

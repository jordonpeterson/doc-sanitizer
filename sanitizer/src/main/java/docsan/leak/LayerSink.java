package docsan.leak;

import java.nio.charset.Charset;

/** Receives what {@link LayerWalker} decodes (PLAN.md 2.2). Frozen interface. */
public interface LayerSink {
    /**
     * A piece of decoded text. Pieces end only at characters that end every unit and every token (line feeds, and
     * spaces, tabs or form feeds in long lines), so tokenizing piece by piece gives the tokens of the whole layer.
     * The text holds no lone surrogate: an undecodable item is U+FFFD, so Java can never join two of them into one
     * code point.
     *
     * @param partIndex the part (0 for a single file)
     * @param offset    a byte offset in the part: the piece's line when the piece is read straight from the
     *                  part's bytes, otherwise where the decoded layer's source starts (a base64 run, a stream), or
     *                  the enclosing layer's offset when a whole layer was decoded
     */
    void text(CharSequence decoded, LayerKind kind, int partIndex, long offset);

    /** A legacy charset a part is read in, so the scramble engine can be restricted to it (PLAN.md 3b). */
    void legacy(Charset cs);

    /**
     * Added in review M6-4 (additive): the unit {@code unit} of a decoded payload is cut at code point {@code offset}
     * where the output will be read in two pieces (a base64 body wrapped into lines that are decoded one by one), so
     * neither piece of its scramble may be an input token ({@code ScrambleEngine#cuts}). Pass 3 ignores it.
     */
    default void cut(String unit, int offset) {
    }

    /**
     * Added in H-4a (additive): the character at code point {@code offset} of the unit {@code unit}, in a decoded text
     * payload whose base64 body a leak checker reads as words, would be written back as the same base64 characters if
     * the scramble kept it, so its scramble must differ from it ({@code ScrambleEngine#differs}). Pass 3 ignores it.
     */
    default void differ(String unit, int offset) {
    }
}

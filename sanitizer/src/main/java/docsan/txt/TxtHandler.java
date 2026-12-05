package docsan.txt;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;
import docsan.text.ByteText;
import docsan.text.TextCodec;
import docsan.text.Uni;

import java.io.IOException;

/**
 * Plain text (PLAN.md section 4 "txt", CONTRACT 1.7, F5, F10). The whole file is one text: decoded by
 * {@link TextCodec#decode(byte[], boolean)} (which may refuse it with exit 3), scrambled unit by unit by the run's
 * engine, and encoded back in the same encoding. Everything that is not a unit (white space, punctuation, line
 * endings, controls, invalid bytes, the byte-order mark) keeps its bytes. URLs, base64, hex and CSV or JSON syntax
 * get no special treatment: their letters and digits are units like any other (CONTRACT 1.8, PLAN.md 3h).
 *
 * <p>An unencodable replacement in a legacy charset is exit 70 ({@link TextCodec#encode}); an injective unit with no
 * free output is exit 70 ({@link ScrambleFailure}). Either way nothing is written.
 */
public final class TxtHandler implements Handler {
    /** A word of the report schema ({@code ReportVocabulary}). */
    public static final String ID = "text";
    /** {@code Budget.tick()} is called at least this often, in characters (PLAN.md 2.3). */
    static final int TICK_CHARS = 64 * 1024;
    /**
     * The largest plain text handled (review M1-5-a finding 2); larger is exit 8 before pass 1. Text is held whole
     * (about 12 bytes of heap per input byte) and every distinct word costs a token, a memo entry and a used entry.
     * Measured at the launcher's -Xmx1g: 16 MiB passes for repeated vocabulary, 8-letter random words (all distinct,
     * the worst case, 12 s), random CJK lines (28 s); 24 MiB of distinct words runs out of memory. Streaming is not
     * built; see gate-issues/017.
     */
    public static final long MAX_BYTES = 16L * 1024 * 1024;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        checkSize(in.length());
        ByteText t = TextCodec.decode(in.bytes(), false);
        String text = t.text();
        StringBuilder out = new StringBuilder(text.length());
        ScrambleEngine engine = ctx.engine();
        engine.revokeAllowlistWithinDenied(text);
        try {
            int from = 0;
            while (from < text.length()) {
                int to = cut(text, from);
                out.append(engine.text(text.subSequence(from, to)));
                ctx.budget().tick();
                from = to;
            }
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
        return Blob.of(TextCodec.encode(t, out));
    }

    /** Exit 8 for a text above {@link #MAX_BYTES}: checked before pass 1 for a top-level file, and here again. */
    public static void checkSize(long bytes) throws SanitizeException {
        if (bytes > MAX_BYTES) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TEXT_SIZE);
        }
    }

    /**
     * The end of the piece that starts at {@code from}: at least {@link #TICK_CHARS} characters on, before the first
     * code point that is neither letter, mark nor digit, which no unit spans; the end of the text if there is none.
     * Scrambling piece by piece therefore gives exactly what scrambling the whole text gives.
     */
    static int cut(String text, int from) {
        int i = Math.min(text.length(), from + TICK_CHARS);
        if (i < text.length() && Character.isLowSurrogate(text.charAt(i)) && i > from
                && Character.isHighSurrogate(text.charAt(i - 1))) {
            i++;
        }
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (!Uni.isLetter(cp) && !Uni.isMark(cp) && !Uni.isDigit(cp)) {
                return i;
            }
            i += Character.charCount(cp);
        }
        return text.length();
    }
}

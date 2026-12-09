package docsan.html;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.scramble.ScrambleFailure;
import docsan.txt.TxtHandler;

import java.io.IOException;

/**
 * An HTML document (PLAN.md 3d, 3f; CONTRACT F4, F5, F10; work item M6-1): a whole file or a package part. The text,
 * the title, the comments, the conditional comments that hold markup and the values of text attributes are scrambled
 * by the run's one engine, in the encoding the page was read in ({@link HtmlEncoding}); every markup byte stays. URLs,
 * names, scripts and {@code srcdoc} are M6-2's ({@link HtmlRewriter}, {@link HtmlUrls}); style, namespaces, Office HTML
 * and SVG M6-3's; {@code data:} URLs M6-4's. What no item builds ends the run with exit 70 or 6; nothing is passed
 * through.
 *
 * <p>The size ceiling is the plain-text one ({@link TxtHandler#MAX_BYTES}): the page is held whole, with its decoded
 * items, like a text.
 */
public final class HtmlHandler implements Handler {
    /** A word of the report schema ({@code ReportVocabulary}). */
    public static final String ID = "text";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return rewrite(in, ctx);
    }

    /** What the single-file handler and the package part handler both do. */
    static Blob rewrite(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        TxtHandler.checkSize(in.length());
        try {
            return Blob.of(new HtmlRewriter(ctx).rewrite(in.bytes()));
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
    }
}

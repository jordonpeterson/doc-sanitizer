package docsan.container;

import docsan.core.Blob;
import docsan.core.SanitizeException;

import java.io.IOException;

/**
 * Sanitizes one document or member of one type (PLAN.md 2.2). A handler only transforms: pass 1 has already
 * collected the input's tokens (3a), and pass 3 checks the result (2.8). It reports through
 * {@link HandlerContext#record()} and ends a run only by throwing {@link SanitizeException}.
 */
public interface Handler {
    /** The report's {@code parts[].handler}: words of {@code ReportVocabulary} only. */
    String id();

    /** The sanitized bytes of {@code in}, a document of this handler's type. */
    Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException;
}

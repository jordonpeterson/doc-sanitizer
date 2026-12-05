package docsan.container;

import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.report.PartRecord;

import java.io.IOException;

/**
 * Sanitizes one document or member of one type (PLAN.md 2.2). A handler only transforms: pass 1 has already
 * collected the input's tokens (3a), and pass 3 checks the result (2.8). It reports through
 * {@link HandlerContext#record()} and ends a run only by throwing {@link SanitizeException}.
 */
public interface Handler {
    /** The report's {@code parts[].handler}: words of {@code ReportVocabulary} only. */
    String id();

    /**
     * The report action of a member this handler transforms (added in M3-4, so that an image member of an archive
     * is reported {@code replaced}). {@code PartHandler} declared the same for package parts in M3-2.
     */
    default PartRecord.Action action() {
        return PartRecord.Action.SCRAMBLED;
    }

    /** The sanitized bytes of {@code in}, a document of this handler's type. */
    Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException;
}

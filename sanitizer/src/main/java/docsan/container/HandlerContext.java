package docsan.container;

import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.leak.KeptTokens;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleEngine;

/**
 * What a handler gets from the run (PLAN.md 2.2). One engine, one budget and one set of kept tokens for the whole
 * run, at every nesting level; a record and a sibling map per part.
 */
public interface HandlerContext {
    /** The run's one scramble engine (F7: the same unit maps to the same output in every part). */
    ScrambleEngine engine();

    /** The run's limits, counted across every level. */
    Budget budget();

    Options options();

    /** This part's report entry. */
    PartRecord record();

    /** Names of the members of the enclosing archive, original to output; empty at the top level. */
    RenameMap siblings();

    /**
     * The handler for nested content of {@code type} (default-deny, PLAN.md 2.7): exit 70 for a type whose handler
     * is not built yet, exit 6 for a type no handler claims.
     */
    Handler handlerFor(DetectedType type) throws SanitizeException;

    /** A context for a nested part: same engine, budget and kept tokens. */
    HandlerContext child(PartRecord r, RenameMap siblings);

    /** Every value a rule or the user's allowlist kept on purpose: what the self-check lets survive. */
    KeptTokens kept();

    /**
     * A sink for a handler's result, under the run's temporary directory (in memory up to 32 MiB). Added in M1-5:
     * {@code transform} returns a {@code Blob}, and a large result must not be held in memory.
     */
    BlobSink sink();
}

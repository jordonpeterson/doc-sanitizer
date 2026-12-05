package docsan.opc;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.report.PartRecord;

import java.io.IOException;

/**
 * A handler for parts of an OPC package (PLAN.md 2.2, 2.6; frozen after M3-2). {@link PartRegistry} offers each
 * part to its handlers in order; the first that claims it takes it. A part no handler claims fails the run with exit
 * 6 (C2): there is no fallback and no passthrough.
 *
 * <p>The package handler calls {@link #transform(Blob, HandlerContext, PackagePlan, PartName)}, so a handler sees the
 * package's plan (renames, removals, relationship ids) and never needs to know names itself. Its default calls
 * {@link Handler#transform(Blob, HandlerContext)}.
 */
public interface PartHandler extends Handler {
    /**
     * Whether this handler takes a part of {@code contentType} that a relationship of {@code relationshipType}
     * points at ({@code null}: no relationship points at it), named {@code name}.
     */
    boolean claims(String contentType, String relationshipType, PartName name);

    /** Whether a part this handler claims is removed from the output (CONTRACT 1.8) rather than transformed. */
    default boolean removes() {
        return false;
    }

    /**
     * Added in M3-7: called once for every part this handler claims, while the package is planned and before any part
     * is transformed or removed. A handler for parts the tool must refuse (embedded fonts, D4) throws here, so the
     * refusal does not depend on where the part stands in the package. {@code index} is the part's index in its
     * package. The default accepts.
     */
    default void accept(PartName name, int index) throws SanitizeException {
    }

    /** The report action of a part this handler transforms. */
    default PartRecord.Action action() {
        return PartRecord.Action.SCRAMBLED;
    }

    /** Transforms part {@code part} of the package {@code plan} describes. */
    default Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        return transform(in, ctx);
    }
}

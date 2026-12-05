package docsan.container;

import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.MemberPath;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.leak.KeptTokens;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleEngine;

/**
 * What a handler gets from the run (PLAN.md 2.2, frozen after M2-2). One engine, one budget, one set of kept tokens
 * and one {@link ArchivePlan} for the whole run, at every nesting level; a record, a sibling map and a path per part.
 */
public interface HandlerContext {
    /** The run's one scramble engine (F7: the same unit maps to the same output in every part). */
    ScrambleEngine engine();

    /** The run's limits, counted across every level. */
    Budget budget();

    Options options();

    /**
     * This part's report entry. Null for the context of an archive input itself, which has no entry of its own:
     * its members are the report's top-level parts ({@link #report}).
     */
    PartRecord record();

    /** Names of the members of the enclosing archive, original to output; empty at the top level. */
    RenameMap siblings();

    /**
     * The handler for nested content of {@code type} (default-deny, PLAN.md 2.7): exit 70 for a type whose handler
     * is not built yet, exit 6 for a type no handler claims.
     */
    Handler handlerFor(DetectedType type) throws SanitizeException;

    /** A context for a nested part that is not an archive member (a package part): same path, engine, budget. */
    HandlerContext child(PartRecord r, RenameMap siblings);

    /** Every value a rule or the user's allowlist kept on purpose: what the self-check lets survive. */
    KeptTokens kept();

    /**
     * A sink for a handler's result, under the run's temporary directory (in memory up to 32 MiB). Added in M1-5:
     * {@code transform} returns a {@code Blob}, and a large result must not be held in memory.
     */
    BlobSink sink();

    /**
     * Where this part lies in the input (M2-2): {@link MemberPath#ROOT} for the input itself, the member's path for
     * an archive member. What pass 1 found about a member is looked up by it in {@link #archives()}.
     */
    MemberPath path();

    /** What pass 1 decided about the run's archive members, and where pass 2 placed them (M2-2). */
    ArchivePlan archives();

    /**
     * Adds the report entry of a member of the archive this part is (M2-2): a top-level part when this context is
     * the archive input's (the controller makes no entry for an archive input), otherwise a child of
     * {@link #record()}. Entries are added in the order of the members' indexes.
     */
    void report(PartRecord member);

    /** A context for member {@code index} of the archive this part is: its path is this path plus the index. */
    HandlerContext member(int index, PartRecord r, RenameMap siblings);
}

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
 * A context for a container that is already one nesting level (review M6-4-b F3b): the payload of a {@code data:} URL,
 * whose level {@code docsan.url.DataUri} entered. PLAN.md 3h: each decoded container is one nesting level, as an
 * archive member is. A container handler enters a level for the archive it opens when that archive lies below the
 * input ({@link ArchiveHandler}, the package handler); here that level is the payload's, so the first {@code enter} of
 * this context's budget, and its {@code leave}, count nothing. Everything below (members, nested packages) counts as
 * usual: their contexts are made from the real budget.
 */
public final class LevelContext {
    private LevelContext() {
    }

    /** {@code ctx}, with its budget's first level absorbed. */
    public static HandlerContext sameLevel(HandlerContext ctx) {
        Budget real = ctx.budget();
        Budget absorbing = new Budget() {
            private int depth;

            @Override
            public void member() throws SanitizeException {
                real.member();
            }

            @Override
            public void inflated(long delta, long producedSoFar, long compressedSoFar) throws SanitizeException {
                real.inflated(delta, producedSoFar, compressedSoFar);
            }

            @Override
            public void decoded(long delta) throws SanitizeException {
                real.decoded(delta);
            }

            @Override
            public void enter() throws SanitizeException {
                if (depth++ > 0) {
                    real.enter();
                }
            }

            @Override
            public void leave() {
                if (--depth > 0) {
                    real.leave();
                }
            }

            @Override
            public void tick() throws SanitizeException {
                real.tick();
            }
        };
        return new HandlerContext() {
            @Override
            public ScrambleEngine engine() {
                return ctx.engine();
            }

            @Override
            public Budget budget() {
                return absorbing;
            }

            @Override
            public Options options() {
                return ctx.options();
            }

            @Override
            public PartRecord record() {
                return ctx.record();
            }

            @Override
            public RenameMap siblings() {
                return ctx.siblings();
            }

            @Override
            public Handler handlerFor(DetectedType type) throws SanitizeException {
                return ctx.handlerFor(type);
            }

            @Override
            public HandlerContext child(PartRecord r, RenameMap siblings) {
                return ctx.child(r, siblings);
            }

            @Override
            public KeptTokens kept() {
                return ctx.kept();
            }

            @Override
            public BlobSink sink() {
                return ctx.sink();
            }

            @Override
            public MemberPath path() {
                return ctx.path();
            }

            @Override
            public ArchivePlan archives() {
                return ctx.archives();
            }

            @Override
            public void report(PartRecord member) {
                ctx.report(member);
            }

            @Override
            public HandlerContext member(int index, PartRecord r, RenameMap siblings) {
                return ctx.member(index, r, siblings);
            }
        };
    }
}

package docsan.container;

import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.MemberPath;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.LayerWalker;
import docsan.log.Log;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleFailure;
import docsan.zip.ZipMember;
import docsan.zip.ZipReader;
import docsan.zip.ZipWriter;

import java.io.IOException;
import java.util.List;

/**
 * A plain archive (CONTRACT 1.3, PLAN.md 2.7, section 4 "zip"): zip in, zip out, each member sanitized by the
 * handler for its type and kept in its format.
 * <ul>
 *   <li><b>Order and names.</b> Members are written in input order with {@link ZipWriter} (constant timestamps, no
 *       comments or extra fields, nothing outside the structure). Every name is scrambled by {@link MemberNames},
 *       one mapping for the archive, handed to each member as its siblings ({@link RenameMap}) so links can
 *       follow.</li>
 *   <li><b>Decisions are pass 1's.</b> Which members are left out was fixed by {@link MemberClassifier} and is
 *       looked up in the run's {@link ArchivePlan}; this handler carries it out. A member pass 1 did not decide on
 *       is decided here by the same rule.</li>
 *   <li><b>Left out</b> ({@code --unknown-members omit}, {@code --on-member-failure omit}): no byte, name or
 *       placeholder of the member reaches the output; its report entry has action {@code omitted}, a null path and
 *       a reason, and the run ends with exit 10. Under {@code --on-member-failure omit} a member whose handler
 *       fails with exit 3, 4, 5 or 6 is left out too. Limits, a leak and internal errors always end the run.</li>
 *   <li><b>Report.</b> One entry per input member, by index, in order: a top-level part for the archive input,
 *       a child of the nested archive's entry otherwise. Folder entries are parts too (handler {@code directory}).</li>
 *   <li><b>Limits.</b> Pass 1 read the same bytes under the run's {@link Budget}, so here the archive is re-read
 *       without counting members or bytes again; the timeout still ticks, and an archive below the input is a
 *       nesting level (D2).</li>
 * </ul>
 */
public final class ArchiveHandler implements Handler {
    /** A word of the report schema. */
    public static final String ID = "archive";
    /** The handler id of a folder entry: a word of the report schema. */
    public static final String FOLDER = "directory";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        boolean nested = !ctx.path().isRoot();
        if (nested) {
            ctx.budget().enter();
        }
        try {
            return write(in, ctx);
        } catch (ScrambleFailure f) {
            throw f.reason();
        } finally {
            if (nested) {
                ctx.budget().leave();
            }
        }
    }

    private Blob write(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        Budget reread = new Rereading(ctx.budget());
        Options options = ctx.options();
        ArchivePlan plan = ctx.archives();
        ZipReader z = ZipReader.open(in, reread);
        List<ZipMember> members = z.members();
        int n = members.size();

        // Names first, in input order, for every member that will be written: the whole mapping is known before
        // any member is transformed, so a member can link to one that comes after it.
        ArchivePlan.Decision[] decisions = new ArchivePlan.Decision[n];
        String[] originals = new String[n];
        String[] outputs = new String[n];
        MemberNames names = new MemberNames(ctx.engine(), ctx.kept());
        for (int i = 0; i < n; i++) {
            ZipMember m = members.get(i);
            reread.tick();
            originals[i] = z.name(m);
            if (!m.directory()) {
                decisions[i] = plan.decision(ctx.path().child(m.index()));
                if (decisions[i] != null && decisions[i].omitted()) {
                    continue;
                }
            }
            outputs[i] = names.name(originals[i]);
        }
        RenameMap siblings = names.renames();

        BlobSink sink = ctx.sink();
        ZipWriter w = new ZipWriter(sink, ctx::sink);
        int written = 0;
        for (int i = 0; i < n; i++) {
            ZipMember m = members.get(i);
            int index = m.index();
            reread.tick();
            MemberPath mp = ctx.path().child(index);
            ArchivePlan.Decision d = decisions[i];
            if (m.directory()) {
                plan.placed(mp, written++);
                w.folder(outputs[i]);
                ctx.report(entry(index, outputs[i], originals[i], FOLDER, plan));
                continue;
            }
            if (d != null && d.omitted()) {
                omit(ctx, index, d.omission());
                continue;
            }
            Blob content;
            try {
                BlobSink cs = ctx.sink();
                z.content(m, reread, cs, LayerWalker.MAX_MEMBER_BYTES, LogCode.LIMIT_MEMBER_SIZE);
                cs.close();
                content = cs.blob();
            } catch (SanitizeException e) {
                if (ArchivePlan.Omission.forFailure(e.code()) == null || e.code() == ExitCode.POLICY_VIOLATION) {
                    throw e;
                }
                omit(ctx, index, MemberClassifier.failure(e, options));
                continue;
            }
            if (d == null) {
                d = MemberClassifier.decide(content, originals[i], index, options);
                if (d.omitted()) {
                    omit(ctx, index, d.omission());
                    continue;
                }
            }
            Handler h = ctx.handlerFor(d.type());
            PartRecord rec = entry(index, outputs[i], originals[i], h.id(), plan);
            plan.placed(mp, written);
            Blob result;
            try {
                result = h.transform(content, ctx.member(index, rec, siblings));
            } catch (SanitizeException e) {
                ArchivePlan.Omission o = MemberClassifier.failure(e, options);
                plan.displaced(mp);
                omit(ctx, index, o);
                continue;
            }
            w.add(outputs[i], result, !m.stored());
            if (d.mismatch()) {
                plan.mismatch(mp);
            }
            ctx.report(rec);
            written++;
        }
        w.finish();
        sink.close();
        return sink.blob();
    }

    /** A written member's report entry; counts a renamed name. */
    private static PartRecord entry(int index, String output, String original, String handler, ArchivePlan plan) {
        boolean renamed = !output.equals(original);
        if (renamed) {
            plan.renamedMember();
        }
        return new PartRecord(index, output, handler, PartRecord.Action.SCRAMBLED).renamed(renamed);
    }

    private static void omit(HandlerContext ctx, int index, ArchivePlan.Omission o) {
        ctx.archives().omitted();
        Log.event(LogCode.MEMBER_OMITTED, index, o.exitCode().code());
        ctx.report(new PartRecord(index, null, ID, PartRecord.Action.OMITTED).reason(o.reason()));
    }

    /**
     * The run's budget for re-reading an archive pass 1 has already read and counted: members and bytes are not
     * counted again (they would count twice against {@code --max-members} and {@code --max-total-bytes}); the
     * timeout and nesting are the run's.
     */
    private record Rereading(Budget run) implements Budget {
        @Override
        public void member() {
        }

        @Override
        public void inflated(long delta, long producedSoFar, long compressedSoFar) {
        }

        @Override
        public void decoded(long delta) {
        }

        @Override
        public void enter() throws SanitizeException {
            run.enter();
        }

        @Override
        public void leave() {
            run.leave();
        }

        @Override
        public void tick() throws SanitizeException {
            run.tick();
        }
    }
}

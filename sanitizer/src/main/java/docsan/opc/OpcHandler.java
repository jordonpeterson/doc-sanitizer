package docsan.opc;

import docsan.container.ArchiveHandler;
import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.container.RenameMap;
import docsan.container.Rereading;
import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.LayerWalker;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleFailure;
import docsan.zip.ZipMember;
import docsan.zip.ZipReader;
import docsan.zip.ZipWriter;

import java.io.IOException;
import java.util.List;

/**
 * An OPC package: docx, xlsx, pptx and their macro-enabled and template forms (PLAN.md 2.6, CONTRACT 1.2, 1.8). Zip
 * in, zip out, as the archive handler does, but a package's members are parts, and everything about them is decided
 * before anything is written:
 * <ol>
 *   <li>{@link OpcPackage#read}: the package is read and checked; every XML part goes through the StAX oracle
 *       (exit 5 when it is not well-formed).</li>
 *   <li>{@link PackagePlan#make}: every part is claimed by a {@link PartHandler} or the run ends with exit 6 (C2,
 *       default-deny; a part inside an Office package is never left out on its own, D14 point e); removals, renames,
 *       relationship targets and ids are fixed.</li>
 *   <li>Execution, in input order: {@code [Content_Types].xml} and every relationships part are regenerated from the
 *       model (CONTRACT 1.8), removed parts are dropped, every other part goes to its handler with the plan and a
 *       context of its own (its report entry, the package's renames as siblings). Members are written with
 *       {@link ZipWriter}: constant timestamps, no comments or extra fields, each part stored or deflated as it
 *       was.</li>
 * </ol>
 * Report: one entry per member, by index, in order; a top-level part when the package is the input, a child of the
 * package's entry when it is nested. A package below the input (in an archive, or embedded in another package) is a
 * nesting level (D2). Pass 1 already read the same bytes under the run's budget, so they are re-read without being
 * counted again ({@link Rereading}).
 */
public final class OpcHandler implements Handler {
    /** A word of the report schema. */
    public static final String ID = "archive";
    /** Handler id of {@code [Content_Types].xml}: words of the report schema. */
    public static final String CONTENT_TYPES_ID = "archive.type";
    /** Handler id of a relationships part: words of the report schema. */
    public static final String RELATIONSHIPS_ID = "archive.path";

    private final PartRegistry registry;

    public OpcHandler() {
        this(PartRegistry.standard());
    }

    public OpcHandler(PartRegistry registry) {
        this.registry = registry;
    }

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
        ZipReader z = ZipReader.open(in, reread);
        OpcPackage pkg = OpcPackage.read(z, reread);
        PackagePlan plan = PackagePlan.make(pkg, registry, ctx.engine(), ctx.kept());
        RenameMap siblings = plan.renames();
        List<ZipMember> zms = z.members();
        List<OpcPackage.Member> members = pkg.members();
        java.util.Map<Integer, ZipMember> byIndex = new java.util.HashMap<>();
        for (int i = 0; i < members.size(); i++) {
            byIndex.put(members.get(i).index(), zms.get(i));
        }
        plan.reader(part -> {
            BlobSink ps = ctx.sink();
            z.content(byIndex.get(part.index()), reread, ps, LayerWalker.MAX_MEMBER_BYTES, LogCode.LIMIT_MEMBER_SIZE);
            ps.close();
            return ps.blob();
        });

        BlobSink sink = ctx.sink();
        ZipWriter w = new ZipWriter(sink, ctx::sink);
        int[] renamed = {0};
        for (int i = 0; i < members.size(); i++) {
            OpcPackage.Member m = members.get(i);
            ZipMember zm = zms.get(i);
            int index = m.index();
            reread.tick();
            if (plan.removed(index)) {
                ctx.report(new PartRecord(index, null, RemovalHandler.ID, PartRecord.Action.REMOVED)
                        .reason(RemovalHandler.REASON));
                continue;
            }
            String out = plan.output(index);
            switch (m.kind()) {
                case FOLDER -> {
                    w.folder(out);
                    ctx.report(entry(renamed, index, out, m.member(), ArchiveHandler.FOLDER,
                            PartRecord.Action.SCRAMBLED));
                }
                case CONTENT_TYPES -> {
                    byte[] b = pkg.contentTypes().write(plan.writtenParts());
                    w.add(out, Blob.of(b), !m.stored());
                    ctx.report(entry(renamed, index, out, m.member(), CONTENT_TYPES_ID,
                            PartRecord.Action.REGENERATED));
                }
                case RELATIONSHIPS -> {
                    byte[] b = pkg.relationshipsAt(index).write(pos -> plan.written(index, pos));
                    w.add(out, Blob.of(b), !m.stored());
                    ctx.report(entry(renamed, index, out, m.member(), RELATIONSHIPS_ID,
                            PartRecord.Action.REGENERATED));
                }
                case PART -> {
                    PartHandler h = plan.handler(index);
                    BlobSink cs = ctx.sink();
                    z.content(zm, reread, cs, LayerWalker.MAX_MEMBER_BYTES, LogCode.LIMIT_MEMBER_SIZE);
                    cs.close();
                    PartRecord rec = entry(renamed, index, out, m.member(), h.id(), h.action());
                    Blob result = h.transform(cs.blob(), ctx.member(index, rec, siblings), plan, m.name());
                    w.add(out, result, !m.stored());
                    ctx.report(rec);
                }
            }
        }
        w.finish();
        sink.close();
        for (int i = 0; i < renamed[0]; i++) {
            ctx.archives().renamedMember();
        }
        return sink.blob();
    }

    /** A written member's report entry; counts a renamed name (into the run's count once the package is done). */
    private static PartRecord entry(int[] count, int index, String output, String original, String handler,
                                    PartRecord.Action action) {
        boolean renamed = !output.equals(original);
        if (renamed) {
            count[0]++;
        }
        return new PartRecord(index, output, handler, action).renamed(renamed);
    }
}

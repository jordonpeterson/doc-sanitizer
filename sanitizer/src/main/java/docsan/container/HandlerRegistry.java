package docsan.container;

import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.MemberPath;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.image.ImageHandler;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.opc.OpcHandler;
import docsan.report.PartRecord;
import docsan.report.ReportBuilder;
import docsan.scramble.ScrambleEngine;
import docsan.txt.TxtHandler;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Which handler takes which detected type (PLAN.md 2.7). Default-deny: a type with no handler is never passed
 * through. A type whose handler is planned but not built yet ends the run with exit 70 ({@link
 * LogCode#NOT_IMPLEMENTED}, step 6), so its fixtures stay in the baseline; a type no handler will ever claim (a
 * refusal) ends it with exit 6 (C2).
 */
public final class HandlerRegistry {
    /** PLAN.md 2.3 step 6, logged with {@link LogCode#NOT_IMPLEMENTED}. */
    public static final int STEP_TRANSFORM = 6;

    private final Map<DetectedType, Handler> handlers;

    private HandlerRegistry(Map<DetectedType, Handler> handlers) {
        this.handlers = handlers;
    }

    /** The handlers built so far. */
    public static HandlerRegistry standard() {
        Map<DetectedType, Handler> m = new EnumMap<>(DetectedType.class);
        m.put(DetectedType.TXT, new TxtHandler());
        // M6-1: a whole HTML document; a package part (altChunk) is claimed by docsan.html.HtmlPart.
        m.put(DetectedType.HTML, new docsan.html.HtmlHandler());
        m.put(DetectedType.ZIP, new ArchiveHandler());
        // M3-4: an image member of an archive gets a placeholder (D3).
        m.put(DetectedType.IMAGE, new ImageHandler());
        // M6-4: a well-formed XML member, every value scrambled (D3 b).
        m.put(DetectedType.XML, new XmlMemberHandler());
        // M3-2: every Office package type goes to the package handler; its parts are claimed by part handlers.
        OpcHandler opc = new OpcHandler();
        for (DetectedType t : DetectedType.values()) {
            if (t.office()) {
                m.put(t, opc);
            }
        }
        return new HandlerRegistry(m);
    }

    /** The handler for {@code type}; see the class comment for the refusals. */
    public Handler handlerFor(DetectedType type) throws SanitizeException {
        Handler h = handlers.get(type);
        if (h != null) {
            return h;
        }
        if (type.supported() || type == DetectedType.IMAGE || type == DetectedType.XML) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.NOT_IMPLEMENTED, STEP_TRANSFORM);
        }
        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.POLICY_UNCLAIMED);
    }

    /** The context of a single-file input: its one part, no siblings, no archives. */
    public HandlerContext root(ScrambleEngine engine, Budget budget, Options options, PartRecord record,
                               KeptTokens kept, RunContext files) {
        return new Context(this, engine, budget, options, record, RenameMap.EMPTY, kept, files, MemberPath.ROOT,
                new ArchivePlan(), record::child);
    }

    /**
     * The context of an archive input (M2-2): no record of its own; each member's entry is a top-level part of
     * {@code report}. {@code plan} is the one pass 1 filled.
     */
    public HandlerContext rootArchive(ScrambleEngine engine, Budget budget, Options options, ReportBuilder report,
                                      KeptTokens kept, RunContext files, ArchivePlan plan) {
        return new Context(this, engine, budget, options, null, RenameMap.EMPTY, kept, files, MemberPath.ROOT, plan,
                report::part);
    }

    private record Context(HandlerRegistry registry, ScrambleEngine engine, Budget budget, Options options,
                           PartRecord record, RenameMap siblings, KeptTokens kept, RunContext files,
                           MemberPath path, ArchivePlan archives, Consumer<PartRecord> parts)
            implements HandlerContext {
        @Override
        public Handler handlerFor(DetectedType type) throws SanitizeException {
            return registry.handlerFor(type);
        }

        @Override
        public HandlerContext child(PartRecord r, RenameMap s) {
            return new Context(registry, engine, budget, options, r, s, kept, files, path, archives, r::child);
        }

        @Override
        public HandlerContext member(int index, PartRecord r, RenameMap s) {
            return new Context(registry, engine, budget, options, r, s, kept, files, path.child(index), archives,
                    r::child);
        }

        @Override
        public void report(PartRecord member) {
            parts.accept(member);
        }

        @Override
        public BlobSink sink() {
            return files.sink();
        }
    }
}

package docsan.container;

import docsan.core.BlobSink;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleEngine;
import docsan.txt.TxtHandler;

import java.util.EnumMap;
import java.util.Map;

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

    /** The context of the top-level part: no siblings. */
    public HandlerContext root(ScrambleEngine engine, Budget budget, Options options, PartRecord record,
                               KeptTokens kept, RunContext files) {
        return new Context(this, engine, budget, options, record, RenameMap.EMPTY, kept, files);
    }

    private record Context(HandlerRegistry registry, ScrambleEngine engine, Budget budget, Options options,
                           PartRecord record, RenameMap siblings, KeptTokens kept, RunContext files)
            implements HandlerContext {
        @Override
        public Handler handlerFor(DetectedType type) throws SanitizeException {
            return registry.handlerFor(type);
        }

        @Override
        public HandlerContext child(PartRecord r, RenameMap s) {
            return new Context(registry, engine, budget, options, r, s, kept, files);
        }

        @Override
        public BlobSink sink() {
            return files.sink();
        }
    }
}

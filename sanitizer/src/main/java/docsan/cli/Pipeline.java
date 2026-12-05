package docsan.cli;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;
import docsan.scramble.UserLists;
import docsan.txt.TxtHandler;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * Steps 5 to 7 of PLAN.md 2.3 for a single-file input: pass 1 collects the input's tokens (3a), pass 2 transforms
 * with the handler the registry picks (2.7), pass 3 checks the result (2.8). The handler is looked up first, so a type
 * that is not built or not claimed stops before any work.
 */
final class Pipeline implements RunController.Stages {
    private final HandlerRegistry registry;

    Pipeline(HandlerRegistry registry) {
        this.registry = registry;
    }

    @Override
    public RunController.Produced run(RunController.Run run) throws SanitizeException, IOException {
        Handler handler = registry.handlerFor(run.type());
        // The input's own bytes count against --max-total-bytes; a plain text has its own ceiling (review M1-5-a).
        if (run.input().length() > run.options().limits().maxTotalBytes()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES);
        }
        if (run.type() == DetectedType.TXT) {
            TxtHandler.checkSize(run.input().length());
        }
        UserLists lists = run.lists();
        Budget budget = Budget.unlimited();   // M2-1 builds the budget with every limit
        LayerWalker walker = new LayerWalker(run.type() == DetectedType.HTML);

        // Step 5, pass 1: every token of every layer of the input, and the legacy charsets it is read in.
        OriginalTokens original = OriginalTokens.collect(run.input(), walker, budget);
        ScrambleEngine engine = new ScrambleEngine(run.key(), original.avoidSet(), lists,
                run.options().numbers(), run.options().dates());
        engine.restrictTo(original.legacyCharsets());

        // Step 6, pass 2. A single file is part 0, its path the output's name (CONTRACT 1.6).
        PartRecord record = run.report().part(0, run.options().outputName(), handler.id(), PartRecord.Action.SCRAMBLED);
        KeptTokens kept = new KeptTokens();
        HandlerContext ctx = registry.root(engine, budget, run.options(), record, kept, run.context());
        Blob result;
        try {
            result = handler.transform(run.input(), ctx);
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
        Path file = run.context().newFileWith(result);

        // Allowlist entries the engine used are kept on purpose: reported, and allowed through the check.
        for (Map.Entry<String, Long> e : engine.allowlistSurvivors().entrySet()) {
            kept.keep(e.getKey());
            run.report().allowlistedSurvivor(e.getKey(), e.getValue());
        }

        // Step 7, pass 3: the finished file, read in the encoding pass 1 found. Survivors end the run with exit 7.
        new SelfLeakCheck(original, kept, lists, run.key())
                .check(run.context().fileBlob(file), walker, budget, engine.exhausted())
                .applyTo(run.report());
        return new RunController.Produced(file, ExitCode.OK);
    }
}

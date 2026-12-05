package docsan.cli;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.container.MemberClassifier;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.RunBudget;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.report.PartRecord;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;
import docsan.scramble.UserLists;
import docsan.txt.TxtHandler;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * Steps 5 to 7 of PLAN.md 2.3: pass 1 collects the input's tokens (3a), pass 2 transforms with the handler the
 * registry picks (2.7), pass 3 checks the result (2.8). For a single file the handler is looked up first, so a type
 * that is not built or not claimed stops before any work; an archive is walked first, so its refusals (2.5) and
 * the classification of its members (2.7) are pass 1's. Every limit is counted by the run's {@link RunBudget}.
 */
final class Pipeline implements RunController.Stages {
    private final HandlerRegistry registry;

    Pipeline(HandlerRegistry registry) {
        this.registry = registry;
    }

    @Override
    public RunController.Produced run(RunController.Run run) throws SanitizeException, IOException {
        // An archive is walked first: its refusals (unsafe names, bombs, unknown members) are pass 1's findings and
        // come before anything is built or transformed. Any other type is looked up first (exit 70 if not built).
        boolean archive = run.type() == DetectedType.ZIP;
        Handler handler = archive ? null : registry.handlerFor(run.type());
        RunBudget budget = run.budget();
        if (!archive) {
            // A single file's own bytes are its uncompressed bytes; an archive's count as its members inflate.
            budget.decoded(run.input().length());
        }
        if (run.type() == DetectedType.TXT) {
            TxtHandler.checkSize(run.input().length());
        }
        UserLists lists = run.lists();
        LayerWalker walker = new LayerWalker(run.type() == DetectedType.HTML)
                .withMembers(new MemberClassifier(run.options()));

        // Step 5, pass 1: every token of every layer of the input, and the legacy charsets it is read in. Every
        // archive member is read, checked and classified here.
        OriginalTokens original = OriginalTokens.collect(run.input(), walker, budget);
        if (archive) {
            handler = registry.handlerFor(run.type());
        }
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
                .check(run.context().fileBlob(file), walker, budget.forOutput(), engine.exhausted())
                .applyTo(run.report());
        return new RunController.Produced(file, ExitCode.OK);
    }
}

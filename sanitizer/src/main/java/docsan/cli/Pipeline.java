package docsan.cli;

import docsan.container.ArchivePlan;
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
import docsan.report.WarningCode;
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
        // An Office package is an archive of parts too (M3-2): one report part per member, and its bytes count as
        // its members inflate. Its handler is looked up first, like a single file's.
        boolean office = run.type().office();
        Handler handler = archive ? null : registry.handlerFor(run.type());
        RunBudget budget = run.budget();
        if (!archive && !office) {
            // A single file's own bytes are its uncompressed bytes; an archive's count as its members inflate.
            budget.decoded(run.input().length());
        }
        if (run.type() == DetectedType.TXT || run.type() == DetectedType.HTML) {
            TxtHandler.checkSize(run.input().length());
        }
        UserLists lists = run.lists();
        // What pass 1 decides about archive members (left out or not) and how it reads each, for passes 2 and 3.
        ArchivePlan plan = new ArchivePlan();
        LayerWalker walker = new LayerWalker(run.type() == DetectedType.HTML)
                .withMembers(new MemberClassifier(run.options(), plan))
                .recordingTo(plan);

        // Step 5, pass 1: every token of every layer of the input, and the legacy charsets it is read in. Every
        // archive member is read, checked and classified here.
        OriginalTokens original = OriginalTokens.collect(run.input(), walker, budget);
        if (archive) {
            handler = registry.handlerFor(run.type());
        }
        ScrambleEngine engine = new ScrambleEngine(run.key(), original.avoidSet(), lists,
                run.options().numbers(), run.options().dates());
        engine.restrictTo(original.legacyCharsets());
        engine.cuts(original.cuts());
        engine.differs(original.differs());

        // Step 6, pass 2. A single file is part 0, its path the output's name (CONTRACT 1.6); an archive's or a
        // package's members are the parts, one per central-directory entry, added by its handler.
        KeptTokens kept = new KeptTokens();
        HandlerContext ctx;
        if (archive || office) {
            ctx = registry.rootArchive(engine, budget, run.options(), run.report(), kept, run.context(), plan);
        } else {
            PartRecord record = run.report().part(0, run.options().outputName(), handler.id(),
                    PartRecord.Action.SCRAMBLED);
            ctx = registry.root(engine, budget, run.options(), record, kept, run.context());
        }
        Blob result;
        try {
            result = handler.transform(run.input(), ctx);
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
        Path file = run.context().newFileWith(result);
        if (archive || office) {
            run.report().rename("members", plan.renamedMembers());
            for (int part : plan.mismatches()) {
                run.report().warning(WarningCode.EXTENSION_MISMATCH, part);
            }
        }
        for (ArchivePlan.Warning w : plan.warnings()) {
            run.report().warning(w.code(), w.partIndex());
        }

        // Allowlist entries the engine used are kept on purpose: reported, and allowed through the check.
        for (Map.Entry<String, Long> e : engine.allowlistSurvivors().entrySet()) {
            kept.keep(e.getKey());
            run.report().allowlistedSurvivor(e.getKey(), e.getValue());
        }

        // Step 7, pass 3: the finished file, read in the encoding pass 1 found (each archive member in the one pass 1
        // found for the member it came from). Survivors end the run with exit 7.
        LayerWalker check = archive ? new LayerWalker(false).pinningMembers(plan) : walker;
        new SelfLeakCheck(original, kept, lists, run.key())
                .check(run.context().fileBlob(file), check, budget.forOutput(), engine.exhausted())
                .applyTo(run.report());
        return new RunController.Produced(file, plan.omissions() > 0 ? ExitCode.OK_WITH_OMISSIONS : ExitCode.OK);
    }
}

package docsan.cli;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** M1-4: the exit-7 path end to end (PLAN.md section 6: "self-check exits 7 when a handler is replaced by a copy"). */
public class SelfLeakRunTest {

    /** Steps 5 to 7 with a "handler" that copies its input: pass 1, the copy, pass 3. */
    private static final RunController.Stages COPY = run -> {
        LayerWalker walker = new LayerWalker(false);
        OriginalTokens orig = OriginalTokens.collect(run.input(), walker, Budget.unlimited());
        Path out = run.context().newFile();
        Files.write(out, run.input().bytes());
        SelfLeakCheck.Result r = new SelfLeakCheck(orig, t -> false, UserLists.NONE, run.key())
                .check(Blob.of(Files.readAllBytes(out)), walker, Budget.unlimited(), 0);
        r.applyTo(run.report());
        return new RunController.Produced(out, ExitCode.OK);
    };

    @Test
    public void aCopyingHandlerEndsWithExitSevenAndNoOutput() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(COPY, s.args());
            Check.eq(7, r.exit(), "exit");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq("SELF_LEAK_CHECK_FAILED", m.get("status"), "status");
            Check.isTrue(m.containsKey("output") && m.get("output") == null, "output null");
            Map<?, ?> slc = (Map<?, ?>) m.get("self_leak_check");
            Check.isTrue(((Number) slc.get("survivors")).longValue() > 0, "survivors");
            Check.isTrue(((Number) slc.get("original_tokens")).longValue() > 0, "original tokens");
            Check.isTrue(!((List<?>) slc.get("locations")).isEmpty(), "locations");
            Check.isTrue(r.stderr().startsWith("docsan: E0701"), "logged: " + r.stderr());
            Check.eq("", r.stdout(), "stdout");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "stray writes");
            String all = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
            for (String w : Sandbox.INPUT_WORDS) {
                Check.isFalse(all.contains(w), "report or log carries " + w);
            }
        }
    }
}

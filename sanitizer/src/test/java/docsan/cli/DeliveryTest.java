package docsan.cli;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.RunKey;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * M0-2: PLAN.md 2.3 steps 8 to 10 with a stand-in for steps 5 to 7. The output appears only by the final move,
 * never replaces anything, and the run's temporary directory is gone on every path.
 */
public class DeliveryTest {
    static final byte[] RESULT = "Plain stand-in output\n".getBytes(StandardCharsets.US_ASCII);

    /** A stand-in that writes {@link #RESULT} to a run file and fills the report as a handler would. */
    static RunController.Produced produce(RunController.Run run, ExitCode code) throws java.io.IOException {
        Path f = run.context().newFile();
        Files.write(f, RESULT);
        run.report().part(0, run.options().outputName(), "text", PartRecord.Action.SCRAMBLED);
        run.report().selfLeakCheck(3, 0);
        return new RunController.Produced(f, code);
    }

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    @Test
    public void successMovesTheOutputAndReportsItsHash() throws Exception {
        for (ExitCode code : new ExitCode[] {ExitCode.OK, ExitCode.OK_WITH_OMISSIONS}) {
            try (Sandbox s = new Sandbox("Notes.TXT")) {
                List<DetectedType> seen = new ArrayList<>();
                Sandbox.Result r = s.run(run -> {
                    seen.add(run.type());
                    Check.bytesEq(Files.readAllBytes(s.input), run.input().bytes(), "input blob");
                    return produce(run, code);
                }, s.args());
                Check.eq(code.code(), r.exit(), "exit");
                Check.eq(List.of(DetectedType.TXT), seen, "detected type handed on");
                Check.eq(List.of("out.TXT"), TestPaths.listing(s.out), "one output, extension as given");
                Check.bytesEq(RESULT, Files.readAllBytes(s.out.resolve("out.TXT")), "output bytes");
                Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
                Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
                Map<?, ?> out = (Map<?, ?>) m.get("output");
                Check.eq(sha(RESULT), out.get("sha256"), "output hash");
                Check.eq((long) RESULT.length, ((Number) out.get("bytes")).longValue(), "output bytes");
                Check.eq("out.TXT", out.get("relative_path"), "relative path");
                Check.eq(code.status(), m.get("status"), "status");
                Check.eq(List.of(), s.strays(), "temp directory removed");
                Check.eq("", r.stderr(), "nothing logged");
            }
        }
    }

    @Test
    public void anOutputThatAppearsDuringTheRunIsNeverReplaced() throws Exception {
        try (Sandbox s = new Sandbox()) {
            byte[] racer = "someone else's file".getBytes(StandardCharsets.US_ASCII);
            Sandbox.Result r = s.run(run -> {
                RunController.Produced p = produce(run, ExitCode.OK);
                Files.write(s.out.resolve("out.txt"), racer);
                return p;
            }, s.args());
            Check.eq(70, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E7007"), "logged");
            Check.bytesEq(racer, Files.readAllBytes(s.out.resolve("out.txt")), "left alone");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq("INTERNAL_ERROR", m.get("status"), "report rewritten");
            Check.isTrue(m.get("output") == null, "no output in the report");
            Check.eq(List.of(), s.strays(), "temp directory removed");
        }
    }

    @Test
    public void noOutputWhenTheReportCannotBeWritten() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(run -> {
                RunController.Produced p = produce(run, ExitCode.OK);
                Files.createDirectory(s.report);
                return p;
            }, s.args());
            Check.eq(70, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E7002"), "logged");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Files.delete(s.report);
            Check.eq(List.of(), s.strays(), "temp directory removed");
        }
    }

    @Test
    public void failuresLeaveNothingBehind() throws Exception {
        List<RunController.Stages> failing = List.of(
                run -> {
                    produce(run, ExitCode.OK);
                    run.context().newFile();
                    throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.IO_ERROR);
                },
                run -> {
                    produce(run, ExitCode.OK);
                    throw new IllegalStateException("Quillborne");
                },
                run -> {
                    produce(run, ExitCode.OK);
                    Path elsewhere = run.options().outputDir().resolveSibling("home").resolve("made.txt");
                    Files.write(elsewhere, RESULT);
                    return new RunController.Produced(elsewhere, ExitCode.OK);
                });
        int[] exits = {6, 70, 70};
        for (int i = 0; i < failing.size(); i++) {
            try (Sandbox s = new Sandbox()) {
                Sandbox.Result r = s.run(failing.get(i), s.args());
                Check.eq(exits[i], r.exit(), "exit " + i);
                Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty " + i);
                Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema " + i);
                Check.isFalse(r.stderr().contains("Quillborne"), "no exception text " + i);
                Check.eq(List.of(), TestPaths.listing(s.tmp), "temp directory removed " + i);
            }
        }
    }

    @Test
    public void theKeyFollowsTheSeedFile() throws Exception {
        List<RunKey> keys = new ArrayList<>();
        RunController.Stages capture = run -> {
            keys.add(run.key());
            return produce(run, ExitCode.OK);
        };
        try (Sandbox a = new Sandbox(); Sandbox b = new Sandbox(); Sandbox c = new Sandbox()) {
            a.run(capture, a.args());
            b.run(capture, b.args());
            c.run(capture, "--input", c.input.toString(), "--output-dir", c.out.toString(), "--report",
                    c.report.toString());
        }
        Check.isTrue(keys.get(0).seeded() && keys.get(1).seeded(), "seeded");
        Check.isTrue(keys.get(0).sameKey(keys.get(1)), "same seed, same key");
        Check.isFalse(keys.get(2).seeded(), "unseeded");
        Check.isFalse(keys.get(2).sameKey(keys.get(0)), "random key differs");
    }

    /** Review M0-2 finding 3: when a hard link cannot be made, nothing is renamed into place (a rename replaces). */
    @Test
    public void withoutAHardLinkNothingIsPlaced() throws Exception {
        Path root = TestPaths.tempDir();
        try {
            Path file = Files.write(root.resolve("made.tmp"), RESULT);
            Path target = root.resolve("out.txt");
            SanitizeException e = Check.fails(SanitizeException.class, () -> RunController.place(file, target,
                    (t, f) -> {
                        throw new java.io.IOException("no links here");
                    }), "fails");
            Check.eq(ExitCode.INTERNAL_ERROR, e.code(), "exit 70");
            Check.eq(LogCode.MOVE_FAILED, e.reason(), "reason");
            Check.isFalse(Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS), "nothing placed");
            Check.isTrue(Files.exists(file), "the run's file untouched");
        } finally {
            TestPaths.deleteTree(root);
        }
    }
}

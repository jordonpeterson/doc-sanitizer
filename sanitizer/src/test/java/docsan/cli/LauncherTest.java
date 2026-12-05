package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * {@code bin/sanitize} run as the gate runs it: a scrubbed environment, an empty working directory, and
 * {@code HOME} and {@code TMPDIR} pointing at scratch directories. Needs the jar ({@code test} depends on it).
 */
public class LauncherTest {

    record Proc(int exit, String stdout, String stderr) {
    }

    private static Proc launch(Path launcher, Sandbox s, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(launcher.toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(s.cwd.toFile());
        Map<String, String> env = pb.environment();
        env.clear();
        env.put("PATH", "/usr/bin:/bin");
        env.put("HOME", s.home.toString());
        env.put("TMPDIR", s.tmp.toString());
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("TZ", "UTC");
        env.put("JAVA_HOME", System.getProperty("java.home"));
        Path outFile = Files.createTempFile("docsan-launch-", ".out");
        Path errFile = Files.createTempFile("docsan-launch-", ".err");
        try {
            pb.redirectOutput(outFile.toFile()).redirectError(errFile.toFile()).redirectInput(ProcessBuilder.Redirect.PIPE);
            Process p = pb.start();
            p.getOutputStream().close();
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new AssertionError("launcher timed out");
            }
            return new Proc(p.exitValue(), Files.readString(outFile, StandardCharsets.UTF_8),
                    Files.readString(errFile, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(outFile);
            Files.deleteIfExists(errFile);
        }
    }

    private static Path launcher() {
        Path l = TestPaths.sanitizer().resolve("bin/sanitize");
        Check.isTrue(Files.isExecutable(l), "bin/sanitize is executable");
        Check.isTrue(Files.isRegularFile(TestPaths.sanitizer().resolve("build/libs/docsan.jar")), "jar built");
        return l;
    }

    @Test
    public void runsLikeTheGateRunsIt() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Proc p = launch(launcher(), s, s.args());
            Check.eq(0, p.exit(), "exit");
            Check.eq("", p.stdout(), "stdout");
            Check.eq("", p.stderr(), "stderr: nothing logged");
            byte[] report = Files.readAllBytes(s.report);
            Check.eq(List.of(), SchemaCheck.report().validate(report), "schema");
            Check.eq("OK", ((Map<?, ?>) MiniJson.parse(report)).get("status"), "status");
            Check.eq(List.of("out.txt"), TestPaths.listing(s.out), "one output");
            Check.eq(List.of(), s.strays(), "no writes to cwd, home, tmp or beside the input");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
        }
    }

    @Test
    public void misuseExitsTwo() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Proc p = launch(launcher(), s, s.args("--unknown-members", "passthrough"));
            Check.eq(2, p.exit(), "exit");
            Check.eq("", p.stdout(), "stdout");
            Check.eq(List.of(), SchemaCheck.report().validate(Files.readAllBytes(s.report)), "schema");
            Check.eq(List.of(), s.strays(), "strays");
        }
    }

    @Test
    public void worksThroughASymlinkFromAnyDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path link = Files.createSymbolicLink(s.root.resolve("link-to-sanitize"), launcher());
            Proc p = launch(link, s, "--input", "../in/sample.txt", "--output-dir", "../out",
                    "--report", "../report.json");
            Check.eq(0, p.exit(), "exit");
            Check.eq(List.of("out.txt"), TestPaths.listing(s.out), "one output");
            Check.eq(List.of(), SchemaCheck.report().validate(Files.readAllBytes(s.report)), "schema");
            Files.delete(link);
        }
    }
}

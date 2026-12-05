package docsan.cli;

import docsan.log.Log;
import docsan.testkit.TestPaths;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A run directory laid out like the gate's harness: in/, out/, tmp/, home/, cwd/, a seed and a report path. */
final class Sandbox implements AutoCloseable {
    /** Words of the sample input; none may appear in a report or a log. */
    static final List<String> INPUT_WORDS = List.of("quillborne", "vantreck", "marrowpins", "ostrelline", "brannoway",
            "4471902");

    final Path root;
    final Path in;
    final Path out;
    final Path tmp;
    final Path home;
    final Path cwd;
    final Path input;
    final Path seed;
    final Path report;
    private final byte[] inputBytes;

    Sandbox(String inputName) throws IOException {
        this(inputName, Files.readAllBytes(TestPaths.resource("docsan/cli/plain.txt")));
    }

    /** A sandbox whose input is {@code bytes}, hand-made by the test. */
    Sandbox(String inputName, byte[] bytes) throws IOException {
        root = TestPaths.tempDir();
        in = Files.createDirectory(root.resolve("in"));
        out = Files.createDirectory(root.resolve("out"));
        tmp = Files.createDirectory(root.resolve("tmp"));
        home = Files.createDirectory(root.resolve("home"));
        cwd = Files.createDirectory(root.resolve("cwd"));
        input = in.resolve(inputName);
        inputBytes = bytes.clone();
        Files.write(input, inputBytes);
        seed = Files.write(root.resolve("seed.bin"), "any seed bytes".getBytes(StandardCharsets.US_ASCII));
        report = root.resolve("report.json");
    }

    Sandbox() throws IOException {
        this("sample.txt");
    }

    /** The four arguments the gate passes, then {@code extra}. */
    String[] args(String... extra) {
        List<String> a = new ArrayList<>(List.of("--input", input.toString(), "--output-dir", out.toString(),
                "--report", report.toString(), "--seed-file", seed.toString()));
        a.addAll(Arrays.asList(extra));
        return a.toArray(new String[0]);
    }

    record Result(int exit, String stdout, String stderr, byte[] report) {
    }

    /** Runs the controller in this process, capturing stdout and the log. */
    Result run(String... argv) throws IOException {
        return run(null, argv);
    }

    /** The same with {@code stages} standing in for steps 5 to 7; null for the built ones. */
    Result run(RunController.Stages stages, String... argv) throws IOException {
        return run(stages, null, argv);
    }

    /**
     * The same with {@code halt} standing in for {@link Runtime#halt} when the watchdog ends an overrun run; null for
     * the real one.
     */
    Result run(RunController.Stages stages, java.util.function.IntConsumer halt, String... argv) throws IOException {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        PrintStream oldOut = System.out;
        PrintStream oldLog = Log.redirect(new PrintStream(err, true, StandardCharsets.UTF_8));
        int code;
        try {
            System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
            RunController c;
            if (halt != null) {
                c = new RunController(cwd, tmp, stages == null ? new Pipeline(docsan.container.HandlerRegistry.standard())
                        : stages, halt);
            } else {
                c = stages == null ? new RunController(cwd, tmp) : new RunController(cwd, tmp, stages);
            }
            code = c.run(argv);
        } finally {
            System.setOut(oldOut);
            Log.redirect(oldLog);
        }
        byte[] rep = Files.isRegularFile(report) ? Files.readAllBytes(report) : null;
        return new Result(code, stdout.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8), rep);
    }

    /** Everything written where the contract forbids writes: cwd, home, tmp (after the run), beside the run. */
    List<String> strays() throws IOException {
        List<String> s = new ArrayList<>();
        for (String p : TestPaths.listing(cwd)) {
            s.add("cwd/" + p);
        }
        for (String p : TestPaths.listing(home)) {
            s.add("home/" + p);
        }
        for (String p : TestPaths.listing(tmp)) {
            s.add("tmp/" + p);
        }
        for (String p : TestPaths.listing(in)) {
            if (!p.equals(input.getFileName().toString())) {
                s.add("in/" + p);
            }
        }
        try (var st = Files.list(root)) {
            st.map(p -> p.getFileName().toString())
                    .filter(n -> !List.of("in", "out", "tmp", "home", "cwd", "seed.bin", "report.json").contains(n))
                    .forEach(n -> s.add(n));
        }
        return s;
    }

    boolean inputUnchanged() throws IOException {
        return Arrays.equals(inputBytes, Files.readAllBytes(input));
    }

    @Override
    public void close() throws IOException {
        TestPaths.deleteTree(root);
    }
}

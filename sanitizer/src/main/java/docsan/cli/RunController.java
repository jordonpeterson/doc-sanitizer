package docsan.cli;

import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.RunBudget;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.detect.Detection;
import docsan.detect.TypeDetector;
import docsan.log.Log;
import docsan.log.LogCode;
import docsan.report.ReportBuilder;
import docsan.report.WarningCode;
import docsan.scramble.RunKey;
import docsan.scramble.UserLists;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * One run, from arguments to the move (PLAN.md 2.3): step 1 (arguments, and the user's lists), 2 (key), 3 (hash the
 * input into a blob), 4 (detection and the extension check), 5 to 7 ({@link Stages}: {@link Pipeline} collects,
 * transforms and self-checks), 8 (report, on every path), 9 (the atomic move) and 10 (the run's temporary directory
 * deleted on every path). A supported type whose handler is not built yet ends with exit 70 at step 6.
 *
 * <p>{@code --timeout} counts from the start of the run: every stage ticks the run's {@link RunBudget}, and a
 * {@link Watchdog} ends a run that overruns without ticking. The controller claims the end of the run before it
 * writes the report or places the output, so a run is either killed or delivered, never both.
 */
public final class RunController {
    /** {@code detected_type} until detection has answered (a limit can stop it first). A word of the schema. */
    static final String UNDETECTED = "unknown";
    /** What the report schema accepts as {@code output.relative_path}. */
    private static final Pattern EXPRESSIBLE = Pattern.compile("out(\\.[A-Za-z0-9]+)?");

    /** Everything steps 5 to 7 get. */
    record Run(Options options, RunContext context, RunKey key, Blob input, DetectedType type, ReportBuilder report,
               UserLists lists, RunBudget budget) {
    }

    /**
     * The finished output of steps 5 to 7: a file in the run's temporary directory, complete and closed, and the
     * code it comes with ({@link ExitCode#OK} or {@link ExitCode#OK_WITH_OMISSIONS}). The stages have also filled
     * the report's parts and self-leak check.
     */
    record Produced(Path file, ExitCode code) {
        Produced {
            if (file == null || code == null || !code.producesOutput()) {
                throw new IllegalArgumentException("a produced output needs a file and a success code");
            }
        }
    }

    /** Steps 5 to 7 of PLAN.md 2.3: collect, transform, self-check. */
    @FunctionalInterface
    interface Stages {
        Produced run(Run run) throws SanitizeException, IOException;
    }

    private final Path cwd;
    private final Path tmpDir;
    private final Stages stages;
    /** What the watchdog calls to end an overrun process: {@link Runtime#halt} in the tool. */
    private final IntConsumer halt;

    public RunController(Path cwd, Path tmpDir) {
        this(cwd, tmpDir, new Pipeline(HandlerRegistry.standard()));
    }

    RunController(Path cwd, Path tmpDir, Stages stages) {
        this(cwd, tmpDir, stages, status -> Runtime.getRuntime().halt(status));
    }

    RunController(Path cwd, Path tmpDir, Stages stages, IntConsumer halt) {
        this.cwd = cwd;
        this.tmpDir = tmpDir;
        this.stages = stages;
        this.halt = halt;
    }

    /** Runs to the end and returns the process exit status. Writes nothing to stdout. */
    public int run(String[] argv) {
        long start = System.nanoTime();
        Options options;
        try {
            options = Args.parse(argv, cwd, tmpDir);
        } catch (SanitizeException e) {
            Log.event(e.reason(), e.numbers());
            return usageReport(argv);
        } catch (RuntimeException | Error e) {
            Log.crash(e);
            return usageFallback(argv);
        }

        ReportBuilder report = new ReportBuilder();
        ExitCode code;
        RunContext ctx = null;
        RunBudget budget = RunBudget.start(options.limits(), start);
        AtomicReference<RunContext> live = new AtomicReference<>();
        Options opts = options;
        Watchdog dog = Watchdog.start(budget, Watchdog.grace(options.limits().timeoutMillis()),
                () -> overrun(opts, report, live.get(), start), halt);
        try {
            report.config(options);
            try {
                ctx = RunContext.create(options.tmpDir());
                live.set(ctx);
            } catch (IOException e) {
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.TEMP_DIR_FAILED);
            }
            Produced produced = execute(options, ctx, report, budget);
            if (!dog.claim()) {
                return dog.awaitHalt();
            }
            return deliver(options, report, produced, start);
        } catch (SanitizeException e) {
            Log.event(e.reason(), e.numbers());
            code = e.code();
        } catch (IOException e) {
            Log.event(LogCode.IO_ERROR);
            code = ExitCode.INTERNAL_ERROR;
        } catch (OutOfMemoryError e) {
            // Too big for the heap: a resource limit, not a defect (review M1-5-a). The run's large arrays were
            // local to the stages and are unreachable now, so the report below can be built.
            Log.event(LogCode.LIMIT_MEMORY);
            code = ExitCode.RESOURCE_LIMIT;
        } catch (RuntimeException | Error e) {
            Log.crash(e);
            code = ExitCode.INTERNAL_ERROR;
        } finally {
            // Step 10. Nothing in the output directory came from here unless step 9 completed. A run the watchdog
            // killed is not cleaned here: the watchdog does it, and owns the report.
            if (dog.claim()) {
                dog.close();
                if (ctx != null) {
                    ctx.close();
                }
            }
        }
        if (!dog.claim()) {
            return dog.awaitHalt();
        }
        return finish(options, report, code, start);
    }

    /**
     * The watchdog's end of a run that overran its timeout without ticking: the exit-8 report (from whatever the
     * report holds; the minimal one if that cannot be built), then the temporary directory. The process halts next.
     */
    private static void overrun(Options options, ReportBuilder report, RunContext ctx, long start) {
        Thread.interrupted();
        Log.event(LogCode.LIMIT_TIMEOUT);
        byte[] bytes;
        try {
            bytes = report.render(ExitCode.RESOURCE_LIMIT, (System.nanoTime() - start) / 1_000_000L);
        } catch (RuntimeException e) {
            bytes = ReportBuilder.minimal(ExitCode.RESOURCE_LIMIT);
        }
        try {
            ReportBuilder.write(options.report(), bytes);
        } catch (IOException | RuntimeException e) {
            Log.event(LogCode.REPORT_WRITE_FAILED);
        }
        if (ctx != null) {
            ctx.close();
        }
    }

    /** Steps 2 to 7. */
    private Produced execute(Options options, RunContext ctx, ReportBuilder report, RunBudget budget)
            throws SanitizeException, IOException {
        // Step 1, continued: the user's lists (D7). A file that is not a valid list is misuse.
        UserLists lists;
        try {
            lists = UserLists.load(options.allowlist(), options.denyList());
        } catch (IOException e) {
            throw new SanitizeException(ExitCode.USAGE_ERROR, LogCode.USAGE_LIST_FILE, 0);
        }
        report.userLists(lists.allowEntries(), lists.denyEntries());

        // Step 2: the key.
        RunKey key = options.seeded() ? RunKey.fromSeed(readSeed(options.seedFile())) : RunKey.random();

        // Step 3: read the input once, read-only, hashing it on the way into a blob.
        MessageDigest sha = sha256();
        Blob input;
        try (InputStream in = new DigestInputStream(Files.newInputStream(options.input(), StandardOpenOption.READ), sha)) {
            input = ctx.copy(in);
        }
        String inputSha = HexFormat.of().formatHex(sha.digest());
        report.input(inputSha, input.length(), UNDETECTED, false);

        // Step 4: detection by content; the extension is advisory.
        Path fileName = options.input().getFileName();
        String name = fileName == null ? "" : fileName.toString();
        Detection d = TypeDetector.detect(input, name, TypeDetector.Level.TOP, options.limits());
        DetectedType type = d.type();
        boolean mismatch = type.supported() && type.mismatches(TypeDetector.extension(name));
        report.input(inputSha, input.length(), type.wire(), mismatch);
        if (type.refused()) {
            throw new SanitizeException(type.exitCode(), d.reason(), d.numbers());
        }
        if (!type.supported()) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_UNKNOWN_CONTENT);
        }
        if (mismatch) {
            report.warning(WarningCode.EXTENSION_MISMATCH, null);
            if (options.strictness() == Options.Strictness.STRICT) {
                throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_EXTENSION_MISMATCH);
            }
        }
        if (!EXPRESSIBLE.matcher(options.outputName()).matches()) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_EXTENSION_UNEXPRESSIBLE);
        }

        // Steps 5 to 7.
        budget.tick();
        Produced p = stages.run(new Run(options, ctx, key, input, type, report, lists, budget));
        if (p == null || !p.file().startsWith(ctx.directory()) || !Files.isRegularFile(p.file(), LinkOption.NOFOLLOW_LINKS)) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.IO_ERROR);
        }
        return p;
    }

    /**
     * Steps 8 and 9 for a run that produced an output: hash the finished file, write the report, then move the
     * file into the output directory. The report is written first, so a run whose report cannot be written leaves
     * no output. If the move fails, nothing in the output directory is touched and the report is rewritten as exit 70.
     */
    private int deliver(Options options, ReportBuilder report, Produced p, long start) throws IOException {
        MessageDigest sha = sha256();
        long size = 0;
        try (InputStream in = Files.newInputStream(p.file(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                sha.update(buf, 0, n);
                size += n;
            }
        }
        report.output(HexFormat.of().formatHex(sha.digest()), size, options.outputName());
        int written = finish(options, report, p.code(), start);
        if (written != p.code().code()) {
            return written;
        }
        try {
            place(p.file(), options.outputDir().resolve(options.outputName()));
        } catch (SanitizeException e) {
            Log.event(e.reason(), e.numbers());
            return finish(options, report, ExitCode.INTERNAL_ERROR, start);
        }
        return p.code().code();
    }

    /** Makes a hard link {@code target} to {@code file}; fails if {@code target} exists. */
    @FunctionalInterface
    interface Linker {
        void link(Path target, Path file) throws IOException;
    }

    /**
     * Step 9: puts {@code file} at {@code target} atomically, never replacing anything there. A hard link does both
     * in one call. There is no fallback: a rename would replace a file that appeared after any check, so a
     * filesystem without hard links ends the run with exit 70 and nothing placed.
     */
    static void place(Path file, Path target) throws SanitizeException {
        place(file, target, (t, f) -> Files.createLink(t, f));
    }

    static void place(Path file, Path target, Linker linker) throws SanitizeException {
        try {
            linker.link(target, file);
        } catch (FileAlreadyExistsException e) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.MOVE_TARGET_EXISTS);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.MOVE_FAILED);
        }
    }

    /** Seed bytes (CONTRACT 1.1: 1 byte to 1 MiB). Args checked the size; a file changed since is misuse too. */
    private static byte[] readSeed(Path seed) throws SanitizeException {
        try (InputStream in = Files.newInputStream(seed, StandardOpenOption.READ)) {
            byte[] b = in.readNBytes((int) Args.MAX_SEED_BYTES + 1);
            if (b.length < 1 || b.length > Args.MAX_SEED_BYTES) {
                throw new SanitizeException(ExitCode.USAGE_ERROR, LogCode.USAGE_SEED_FILE);
            }
            return b;
        } catch (IOException e) {
            throw new SanitizeException(ExitCode.USAGE_ERROR, LogCode.USAGE_SEED_FILE);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }

    /** Step 8: write the report; if it cannot be built for {@code code}, write the minimal one with exit 70. */
    private int finish(Options options, ReportBuilder report, ExitCode code, long start) {
        long ms = (System.nanoTime() - start) / 1_000_000L;
        byte[] bytes;
        try {
            bytes = report.render(code, ms);
        } catch (RuntimeException e) {
            Log.event(LogCode.REPORT_BUILD_FAILED, code.code());
            code = ExitCode.INTERNAL_ERROR;
            bytes = ReportBuilder.minimal(code);
        }
        try {
            ReportBuilder.write(options.report(), bytes);
        } catch (IOException | RuntimeException e) {
            Log.event(LogCode.REPORT_WRITE_FAILED);
            return ExitCode.INTERNAL_ERROR.code();
        }
        return code.code();
    }

    private int usageReport(String[] argv) {
        Path target = Args.usageReportTarget(argv, cwd);
        if (target == null) {
            Log.event(LogCode.USAGE_REPORT_SKIPPED);
            return ExitCode.USAGE_ERROR.code();
        }
        try {
            ReportBuilder.write(target, ReportBuilder.minimal(ExitCode.USAGE_ERROR));
        } catch (IOException | RuntimeException e) {
            Log.event(LogCode.REPORT_WRITE_FAILED);
        }
        return ExitCode.USAGE_ERROR.code();
    }

    /** An unexpected failure while reading the arguments: report exit 70 where a usage report could go. */
    private int usageFallback(String[] argv) {
        Path target = Args.usageReportTarget(argv, cwd);
        if (target != null) {
            try {
                ReportBuilder.write(target, ReportBuilder.minimal(ExitCode.INTERNAL_ERROR));
            } catch (IOException | RuntimeException e) {
                Log.event(LogCode.REPORT_WRITE_FAILED);
            }
        }
        return ExitCode.INTERNAL_ERROR.code();
    }
}

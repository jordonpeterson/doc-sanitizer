package docsan.cli;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.Log;
import docsan.log.LogCode;
import docsan.report.ReportBuilder;

import java.io.IOException;
import java.nio.file.Path;

/**
 * One run, from arguments to the report (PLAN.md 2.3). M0-1 builds step 1 (arguments) and step 8 (the report,
 * written on every path); every valid invocation then ends with exit 70 because detection and the handlers
 * do not exist yet.
 */
public final class RunController {
    /** PLAN.md 2.3 step numbers, logged with {@link LogCode#NOT_IMPLEMENTED}. */
    static final int STEP_KEY = 2;

    private final Path cwd;
    private final Path tmpDir;

    public RunController(Path cwd, Path tmpDir) {
        this.cwd = cwd;
        this.tmpDir = tmpDir;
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
        try {
            report.config(options);
            code = execute(options, report);
        } catch (SanitizeException e) {
            Log.event(e.reason(), e.numbers());
            code = e.code();
        } catch (RuntimeException | Error e) {
            Log.crash(e);
            code = ExitCode.INTERNAL_ERROR;
        }
        return finish(options, report, code, start);
    }

    /** Steps 2 to 7 and 9. Not built yet. */
    private ExitCode execute(Options options, ReportBuilder report) throws SanitizeException {
        throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.NOT_IMPLEMENTED, STEP_KEY);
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

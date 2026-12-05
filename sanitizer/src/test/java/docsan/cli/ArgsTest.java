package docsan.cli;

import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every option of CONTRACT 1.1, and every misuse ends with exit 2 and a specific log code. */
public class ArgsTest {

    private static Options parse(Sandbox s, String... argv) throws SanitizeException {
        return Args.parse(argv, s.cwd, s.tmp);
    }

    private static void misuse(Sandbox s, LogCode expected, String... argv) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> parse(s, argv),
                "misuse " + String.join(" ", argv));
        Check.eq(ExitCode.USAGE_ERROR, e.code(), "exit code for " + expected);
        Check.eq(expected, e.reason(), "log code for " + String.join(" ", argv));
    }

    @Test
    public void defaultsAreTheContracts() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Options o = parse(s, s.args());
            Check.eq(s.input, o.input(), "input");
            Check.eq(s.out, o.outputDir(), "output dir");
            Check.eq(s.report, o.report(), "report");
            Check.eq(s.seed, o.seedFile(), "seed");
            Check.isTrue(o.seeded(), "seeded");
            Check.eq(Options.MemberPolicy.FAIL, o.unknownMembers(), "unknown members");
            Check.eq(Options.MemberPolicy.FAIL, o.onMemberFailure(), "on member failure");
            Check.eq(Options.Numbers.SCRAMBLE_DIGITS, o.numbers(), "numbers");
            Check.eq(Options.Dates.SHIFT_PER_RUN, o.dates(), "dates");
            Check.eq(Options.Strictness.STRICT, o.strictness(), "strictness");
            Check.eq(Limits.DEFAULTS, o.limits(), "limits");
            Check.eq(2, o.limits().maxNesting(), "nesting");
            Check.eq(2L << 30, o.limits().maxTotalBytes(), "total bytes");
            Check.eq(new BigDecimal(100), o.limits().maxRatio(), "ratio");
            Check.eq(10_000L, o.limits().maxMembers(), "members");
            Check.eq(300_000L, o.limits().timeoutMillis(), "timeout");
            Check.eq("out.txt", o.outputName(), "output name");
            Check.isTrue(o.allowlist() == null && o.denyList() == null, "no lists");
        }
    }

    @Test
    public void seedFileIsOptional() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Options o = parse(s, "--input", s.input.toString(), "--output-dir", s.out.toString(),
                    "--report", s.report.toString());
            Check.isFalse(o.seeded(), "unseeded");
        }
    }

    @Test
    public void everyOptionIsAcceptedInBothSpellings() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path allow = Files.writeString(s.root.resolve("allow.txt"), "# list\nAlpha\n");
            Path deny = Files.writeString(s.root.resolve("deny.txt"), "Beta\n");
            Options o = parse(s, s.args("--allowlist", allow.toString(), "--deny-list=" + deny,
                    "--unknown-members", "omit", "--on-member-failure=omit", "--max-nesting", "0",
                    "--max-total-bytes=512MiB", "--max-ratio", "12.50", "--max-members", "5", "--timeout=90s",
                    "--numbers", "keep", "--dates", "randomize", "--strictness", "standard"));
            Check.eq(allow, o.allowlist(), "allowlist");
            Check.eq(deny, o.denyList(), "deny-list");
            Check.eq(sha(Files.readAllBytes(allow)), o.allowlistSha256(), "allowlist digest");
            Check.eq(sha(Files.readAllBytes(deny)), o.denyListSha256(), "deny-list digest");
            Check.eq(Options.MemberPolicy.OMIT, o.unknownMembers(), "unknown members");
            Check.eq(Options.MemberPolicy.OMIT, o.onMemberFailure(), "on member failure");
            Check.eq(0, o.limits().maxNesting(), "nesting");
            Check.eq(512L << 20, o.limits().maxTotalBytes(), "bytes");
            Check.eq(new BigDecimal("12.5"), o.limits().maxRatio(), "ratio");
            Check.eq(5L, o.limits().maxMembers(), "members");
            Check.eq(90_000L, o.limits().timeoutMillis(), "timeout");
            Check.eq(Options.Numbers.KEEP, o.numbers(), "numbers");
            Check.eq(Options.Dates.RANDOMIZE, o.dates(), "dates");
            Check.eq(Options.Strictness.STANDARD, o.strictness(), "strictness");
            Check.eq(Options.Dates.KEEP, parse(s, s.args("--dates", "keep")).dates(), "dates keep");
            Check.eq(Options.Dates.SHIFT_PER_RUN, parse(s, s.args("--dates", "shift-per-run")).dates(), "shift");
            Check.eq(Options.Strictness.STRICT, parse(s, s.args("--strictness=strict")).strictness(), "strict");
            Check.eq(Options.Numbers.SCRAMBLE_DIGITS,
                    parse(s, s.args("--numbers", "scramble-digits")).numbers(), "scramble");
        }
    }

    @Test
    public void sizesAndDurationsHaveUnits() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Map<String, Long> sizes = new LinkedHashMap<>();
            sizes.put("100", 100L);
            sizes.put("100B", 100L);
            sizes.put("2GiB", 2L << 30);
            sizes.put("2gib", 2L << 30);
            sizes.put("3KiB", 3L << 10);
            sizes.put("1TiB", 1L << 40);
            sizes.put("2GB", 2_000_000_000L);
            sizes.put("7kb", 7_000L);
            for (Map.Entry<String, Long> e : sizes.entrySet()) {
                Check.eq((long) e.getValue(), parse(s, s.args("--max-total-bytes", e.getKey())).limits().maxTotalBytes(),
                        "size " + e.getKey());
            }
            Map<String, Long> durations = new LinkedHashMap<>();
            durations.put("45", 45_000L);
            durations.put("300s", 300_000L);
            durations.put("1500ms", 1_500L);
            durations.put("2m", 120_000L);
            durations.put("1h", 3_600_000L);
            for (Map.Entry<String, Long> e : durations.entrySet()) {
                Check.eq((long) e.getValue(), parse(s, s.args("--timeout", e.getKey())).limits().timeoutMillis(),
                        "duration " + e.getKey());
            }
            Check.eq(new BigDecimal("1.5"), parse(s, s.args("--max-ratio", "1.5")).limits().maxRatio(), "ratio");
        }
    }

    @Test
    public void syntaxErrorsAreUsageErrors() throws Exception {
        try (Sandbox s = new Sandbox()) {
            misuse(s, LogCode.USAGE_UNKNOWN_OPTION, s.args("--verbose", "x"));
            misuse(s, LogCode.USAGE_POSITIONAL, s.args("-v"));
            misuse(s, LogCode.USAGE_POSITIONAL, s.args("extra"));
            misuse(s, LogCode.USAGE_MISSING_VALUE, s.args("--strictness"));
            misuse(s, LogCode.USAGE_MISSING_VALUE, s.args("--strictness", "--numbers", "keep"));
            misuse(s, LogCode.USAGE_DUPLICATE_OPTION, s.args("--numbers", "keep", "--numbers", "keep"));
            misuse(s, LogCode.USAGE_DUPLICATE_OPTION, s.args("--input", s.input.toString()));
            misuse(s, LogCode.USAGE_BAD_VALUE, s.args("--numbers="));
            misuse(s, LogCode.USAGE_BAD_VALUE, "--input", "", "--output-dir", s.out.toString(),
                    "--report", s.report.toString());
        }
    }

    @Test
    public void badValuesAreUsageErrors() throws Exception {
        String[][] bad = {
            {"--numbers", "random"}, {"--dates", "later"}, {"--strictness", "lax"},
            {"--unknown-members", "passthrough"}, {"--on-member-failure", "skip"}, {"--numbers", "KEEP"},
            {"--max-nesting", "-1"}, {"--max-nesting", "x"}, {"--max-nesting", "99999999999"},
            {"--max-members", "0"}, {"--max-members", "1.5"},
            {"--max-total-bytes", "0"}, {"--max-total-bytes", "2XB"}, {"--max-total-bytes", "9999999999TiB"},
            {"--max-total-bytes", "-5"}, {"--max-total-bytes", "1 GiB"},
            {"--max-ratio", "0"}, {"--max-ratio", "1e3"}, {"--max-ratio", "-2"}, {"--max-ratio", ".5"},
            {"--timeout", "0s"}, {"--timeout", "5d"}, {"--timeout", "-5"}, {"--timeout", "1.5s"},
            {"--timeout", "999999999999999h"},
        };
        try (Sandbox s = new Sandbox()) {
            for (String[] b : bad) {
                misuse(s, LogCode.USAGE_BAD_VALUE, s.args(b));
            }
        }
    }

    @Test
    public void requiredOptionsMustBeGiven() throws Exception {
        try (Sandbox s = new Sandbox()) {
            String[] all = {"--input", s.input.toString(), "--output-dir", s.out.toString(),
                "--report", s.report.toString()};
            for (int drop = 0; drop < 3; drop++) {
                List<String> a = new ArrayList<>();
                for (int k = 0; k < 3; k++) {
                    if (k != drop) {
                        a.add(all[2 * k]);
                        a.add(all[2 * k + 1]);
                    }
                }
                SanitizeException e = Check.fails(SanitizeException.class,
                        () -> parse(s, a.toArray(new String[0])), "missing " + all[2 * drop]);
                Check.eq(LogCode.USAGE_MISSING_REQUIRED, e.reason(), "code");
                Check.eq((long) drop, e.numbers()[0], "which option");
            }
            misuse(s, LogCode.USAGE_MISSING_REQUIRED);
        }
    }

    @Test
    public void filesystemMisuseIsAUsageError() throws Exception {
        try (Sandbox s = new Sandbox()) {
            String in = s.input.toString();
            String out = s.out.toString();
            String rep = s.report.toString();
            misuse(s, LogCode.USAGE_INPUT_NOT_REGULAR, "--input", s.in.resolve("missing.txt").toString(),
                    "--output-dir", out, "--report", rep);
            misuse(s, LogCode.USAGE_INPUT_NOT_REGULAR, "--input", s.in.toString(), "--output-dir", out,
                    "--report", rep);
            misuse(s, LogCode.USAGE_OUTPUT_DIR_NOT_DIRECTORY, "--input", in, "--output-dir",
                    s.root.resolve("nowhere").toString(), "--report", rep);
            misuse(s, LogCode.USAGE_OUTPUT_DIR_NOT_DIRECTORY, "--input", in, "--output-dir", in, "--report", rep);
            misuse(s, LogCode.USAGE_REPORT_PARENT_MISSING, "--input", in, "--output-dir", out, "--report",
                    s.root.resolve("no/such/report.json").toString());
            misuse(s, LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, "--input", in, "--output-dir", out, "--report",
                    s.out.resolve("report.json").toString());
            misuse(s, LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, "--input", in, "--output-dir", out, "--report",
                    s.out.resolve("../out/./r.json").toString());
            misuse(s, LogCode.USAGE_REPORT_NOT_FILE, "--input", in, "--output-dir", out, "--report",
                    s.home.toString());
            misuse(s, LogCode.USAGE_REPORT_COLLIDES, "--input", in, "--output-dir", out, "--report", in);
            misuse(s, LogCode.USAGE_REPORT_COLLIDES, "--input", in, "--output-dir", out, "--report",
                    s.seed.toString(), "--seed-file", s.seed.toString());

            Files.write(s.root.resolve("empty.seed"), new byte[0]);
            misuse(s, LogCode.USAGE_SEED_FILE, "--input", in, "--output-dir", out, "--report", rep,
                    "--seed-file", s.root.resolve("empty.seed").toString());
            Files.write(s.root.resolve("big.seed"), new byte[(int) Args.MAX_SEED_BYTES + 1]);
            misuse(s, LogCode.USAGE_SEED_FILE, "--input", in, "--output-dir", out, "--report", rep,
                    "--seed-file", s.root.resolve("big.seed").toString());
            misuse(s, LogCode.USAGE_SEED_FILE, "--input", in, "--output-dir", out, "--report", rep,
                    "--seed-file", s.root.resolve("none.seed").toString());
            Files.write(s.root.resolve("max.seed"), new byte[(int) Args.MAX_SEED_BYTES]);
            parse(s, "--input", in, "--output-dir", out, "--report", rep, "--seed-file",
                    s.root.resolve("max.seed").toString());
            Files.write(s.root.resolve("one.seed"), new byte[] {7});
            parse(s, "--input", in, "--output-dir", out, "--report", rep, "--seed-file",
                    s.root.resolve("one.seed").toString());

            misuse(s, LogCode.USAGE_LIST_FILE, s.args("--allowlist", s.root.resolve("none.txt").toString()));
            misuse(s, LogCode.USAGE_LIST_FILE, s.args("--deny-list", s.home.toString()));

            Files.write(s.out.resolve("out.txt"), new byte[] {1});
            misuse(s, LogCode.USAGE_OUTPUT_EXISTS, s.args());
            Files.delete(s.out.resolve("out.txt"));
        }
    }

    @Test
    public void temporaryDirectoryMustExistOutsideTheOutputAndShareItsFileStore() throws Exception {
        try (Sandbox s = new Sandbox()) {
            SanitizeException e = Check.fails(SanitizeException.class,
                    () -> Args.parse(s.args(), s.cwd, s.root.resolve("gone")), "missing tmp");
            Check.eq(LogCode.USAGE_TMPDIR, e.reason(), "missing tmp");
            Path inner = Files.createDirectory(s.out.resolve("t"));
            e = Check.fails(SanitizeException.class, () -> Args.parse(s.args(), s.cwd, inner), "tmp in out");
            Check.eq(LogCode.USAGE_TMPDIR_INSIDE_OUTPUT_DIR, e.reason(), "tmp in out");
            Files.delete(inner);
            Path shm = Path.of("/dev/shm");
            if (Files.isDirectory(shm) && Files.isWritable(shm)
                    && !Files.getFileStore(shm).equals(Files.getFileStore(s.out))) {
                e = Check.fails(SanitizeException.class, () -> Args.parse(s.args(), s.cwd, shm), "other store");
                Check.eq(LogCode.USAGE_TMPDIR_FILESTORE, e.reason(), "D8");
            }
        }
    }

    @Test
    public void relativePathsResolveAgainstTheWorkingDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Options o = parse(s, "--input", "../in/sample.txt", "--output-dir", "../out", "--report", "../r.json");
            Check.eq(s.input.toRealPath(), o.input().toRealPath(), "input");
            Check.eq(s.root.resolve("r.json").normalize(), o.report().normalize(), "report");
        }
    }

    @Test
    public void outputNameKeepsTheExtensionAsPythonReadsIt() throws Exception {
        String[][] table = {
            {"a.txt", ".txt"}, {"a", ""}, {".txt", ""}, {"a.", ""}, {"a.b.c", ".c"}, {"a..txt", ".txt"},
            {"Report.DOCX", ".DOCX"}, {"a. b", ". b"}, {"..x", ".x"},
        };
        for (String[] row : table) {
            Check.eq(row[1], Args.suffix(row[0]), "suffix of " + row[0]);
        }
        try (Sandbox s = new Sandbox("Report.DOCX")) {
            Check.eq("out.DOCX", parse(s, s.args()).outputName(), "upper-case extension kept");
        }
        try (Sandbox s = new Sandbox("README")) {
            Check.eq("out", parse(s, s.args()).outputName(), "no extension");
        }
    }

    @Test
    public void usageReportGoesOnlyWhereItIsSafe() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Check.eq(s.report, Args.usageReportTarget(s.args("--bogus"), s.cwd), "normal");
            Check.eq(s.report, Args.usageReportTarget(new String[] {"--report=" + s.report}, s.cwd), "= form");
            Check.isTrue(Args.usageReportTarget(new String[] {"--input", "x"}, s.cwd) == null, "no report option");
            Check.isTrue(Args.usageReportTarget(s.args("--report", s.root.resolve("b.json").toString()), s.cwd)
                    == null, "two report options");
            Check.isTrue(Args.usageReportTarget(new String[] {"--output-dir", s.out.toString(), "--report",
                s.out.resolve("r.json").toString()}, s.cwd) == null, "inside output dir");
            Check.isTrue(Args.usageReportTarget(new String[] {"--input", s.input.toString(), "--report",
                s.input.toString()}, s.cwd) == null, "the input");
            Check.isTrue(Args.usageReportTarget(new String[] {"--report", s.home.toString()}, s.cwd) == null,
                    "a directory");
            Check.isTrue(Args.usageReportTarget(new String[] {"--report", s.root.resolve("x/y.json").toString()},
                    s.cwd) == null, "missing parent");
            Check.isTrue(Args.usageReportTarget(new String[] {"--report", "a\0b"}, s.cwd) == null, "bad path");
        }
    }

    /** Review M0-1-a finding 1: a missing value must not turn the next flag into a report path. */
    @Test
    public void usageReportTargetTakesNoFlagAsAValue() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Check.isTrue(Args.usageReportTarget(new String[] {"--input", s.input.toString(), "--output-dir",
                s.out.toString(), "--report", "--max-ratio", "5"}, s.cwd) == null, "flag taken as report");
            Check.isTrue(Args.usageReportTarget(new String[] {"--output-dir", "--report",
                s.out.resolve("r.json").toString()}, s.cwd) == null, "flag taken as output dir");
        }
    }

    /** Review M0-1-a finding 2: a symlinked report path could land inside the output directory. */
    @Test
    public void symlinkedReportPathIsRefused() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path dangling = Files.createSymbolicLink(s.root.resolve("rep.json"), s.out.resolve("sneaky.json"));
            misuse(s, LogCode.USAGE_REPORT_NOT_FILE, "--input", s.input.toString(), "--output-dir",
                    s.out.toString(), "--report", dangling.toString());
            Check.isTrue(Args.usageReportTarget(new String[] {"--report", dangling.toString()}, s.cwd) == null,
                    "usage target");
            Path elsewhere = Files.createSymbolicLink(s.root.resolve("rep2.json"), s.home.resolve("r.json"));
            misuse(s, LogCode.USAGE_REPORT_NOT_FILE, "--input", s.input.toString(), "--output-dir",
                    s.out.toString(), "--report", elsewhere.toString());
            Path linkDir = Files.createSymbolicLink(s.root.resolve("linkdir"), s.out);
            misuse(s, LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, "--input", s.input.toString(), "--output-dir",
                    s.out.toString(), "--report", linkDir.resolve("r.json").toString());
            Check.isTrue(Args.usageReportTarget(new String[] {"--output-dir", s.out.toString(), "--report",
                linkDir.resolve("r.json").toString()}, s.cwd) == null, "usage target through linked dir");
        }
    }

    /** Review M0-1-a2 finding 1: the kernel follows a link before "..", so paths are checked as it reads them. */
    @Test
    public void dotDotAfterASymlinkCannotReachTheOutputDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path sub = Files.createDirectory(s.out.resolve("sub"));
            Path x = Files.createDirectory(s.root.resolve("x"));
            Files.createSymbolicLink(x.resolve("link"), sub);
            String in = s.input.toString();
            String out = s.out.toString();
            String viaLink = x + "/link/../rep.json";          // lands in out/rep.json
            misuse(s, LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, "--input", in, "--output-dir", out, "--report", viaLink);
            Check.isTrue(Args.usageReportTarget(new String[] {"--output-dir", out, "--report", viaLink}, s.cwd) == null,
                    "usage target via link/..");
            misuse(s, LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, "--input", in, "--output-dir", x + "/link/..",
                    "--report", s.out.resolve("rep.json").toString());
            Check.isTrue(Args.usageReportTarget(new String[] {"--output-dir", x + "/link/..", "--report",
                s.out.resolve("rep.json").toString()}, s.cwd) == null, "usage target, output dir via link/..");
            Files.createDirectory(sub.resolve("t"));
            Path tmp = Path.of(x + "/link/t/../../sub/t");    // lands in out/sub/t
            SanitizeException e = Check.fails(SanitizeException.class, () -> Args.parse(s.args(), s.cwd, tmp), "tmp");
            Check.eq(LogCode.USAGE_TMPDIR_INSIDE_OUTPUT_DIR, e.reason(), "tmp via link/..");
            misuse(s, LogCode.USAGE_REPORT_NOT_FILE, "--input", in, "--output-dir", out, "--report", x + "/..");
            misuse(s, LogCode.USAGE_REPORT_NOT_FILE, "--input", in, "--output-dir", out, "--report", x + "/.");
            Check.isTrue(Args.usageReportTarget(new String[] {"--report", x + "/.."}, s.cwd) == null, "name ..");
        }
    }

    /** The checked paths are the ones used: canonical, links resolved. */
    @Test
    public void optionsCarryCanonicalPaths() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path home = Files.createSymbolicLink(s.root.resolve("homelink"), s.home);
            Path outLink = Files.createSymbolicLink(s.root.resolve("outlink"), s.out);
            Path tmpLink = Files.createSymbolicLink(s.root.resolve("tmplink"), s.tmp);
            Options o = Args.parse(new String[] {"--input", s.input.toString(), "--output-dir", outLink.toString(),
                "--report", home + "/../home/r.json"}, s.cwd, tmpLink);
            Check.eq(s.out.toRealPath(), o.outputDir(), "output dir");
            Check.eq(s.tmp.toRealPath(), o.tmpDir(), "tmp dir");
            Check.eq(s.home.toRealPath().resolve("r.json"), o.report(), "report");
            Check.eq(s.home.toRealPath().resolve("r.json"),
                    Args.usageReportTarget(new String[] {"--report", home + "/../home/r.json"}, s.cwd), "usage target");
        }
    }

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }
}

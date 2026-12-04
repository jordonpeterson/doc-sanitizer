package docsan.cli;

import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Command-line arguments of CONTRACT 1.1 and the checks of PLAN.md 2.3 step 1. Every misuse is a
 * {@link SanitizeException} with {@link ExitCode#USAGE_ERROR}; the log carries the argument's position,
 * never its text.
 *
 * <p>Both {@code --name value} and {@code --name=value} are accepted. Each option may be given once.
 */
public final class Args {

    /** Largest seed file (CONTRACT 1.1: 1 byte to 1 MiB). */
    public static final long MAX_SEED_BYTES = 1024 * 1024;
    /** Largest allowlist or deny-list file. Not in the contract; a list is a few thousand lines. */
    public static final long MAX_LIST_BYTES = 16L * 1024 * 1024;

    public enum Opt {
        INPUT("--input", true),
        OUTPUT_DIR("--output-dir", true),
        REPORT("--report", true),
        SEED_FILE("--seed-file", false),
        ALLOWLIST("--allowlist", false),
        DENY_LIST("--deny-list", false),
        UNKNOWN_MEMBERS("--unknown-members", false),
        ON_MEMBER_FAILURE("--on-member-failure", false),
        MAX_NESTING("--max-nesting", false),
        MAX_TOTAL_BYTES("--max-total-bytes", false),
        MAX_RATIO("--max-ratio", false),
        MAX_MEMBERS("--max-members", false),
        TIMEOUT("--timeout", false),
        NUMBERS("--numbers", false),
        DATES("--dates", false),
        STRICTNESS("--strictness", false);

        final String flag;
        final boolean required;

        Opt(String flag, boolean required) {
            this.flag = flag;
            this.required = required;
        }

        public String flag() {
            return flag;
        }

        static Opt byFlag(String flag) {
            for (Opt o : values()) {
                if (o.flag.equals(flag)) {
                    return o;
                }
            }
            return null;
        }
    }

    /** A value and the argv position it came from. */
    record Given(String value, int position) {
    }

    private Args() {
    }

    /**
     * Parses and validates {@code argv}.
     *
     * @param cwd    the directory relative paths are resolved against
     * @param tmpDir the run's temporary root
     */
    public static Options parse(String[] argv, Path cwd, Path tmpDir) throws SanitizeException {
        Map<Opt, Given> g = scan(argv);
        for (Opt o : Opt.values()) {
            if (o.required && !g.containsKey(o)) {
                throw usage(LogCode.USAGE_MISSING_REQUIRED, o.ordinal());
            }
        }
        Path input = path(g.get(Opt.INPUT), cwd);
        Path outputDir = path(g.get(Opt.OUTPUT_DIR), cwd);
        Path report = path(g.get(Opt.REPORT), cwd);
        Path seed = path(g.get(Opt.SEED_FILE), cwd);
        Path allow = path(g.get(Opt.ALLOWLIST), cwd);
        Path deny = path(g.get(Opt.DENY_LIST), cwd);

        Options.MemberPolicy unknown = choice(g.get(Opt.UNKNOWN_MEMBERS), Options.MemberPolicy.values(),
                Options.DEFAULT_UNKNOWN_MEMBERS);
        Options.MemberPolicy onFailure = choice(g.get(Opt.ON_MEMBER_FAILURE), Options.MemberPolicy.values(),
                Options.DEFAULT_ON_MEMBER_FAILURE);
        Options.Numbers numbers = choice(g.get(Opt.NUMBERS), Options.Numbers.values(), Options.DEFAULT_NUMBERS);
        Options.Dates dates = choice(g.get(Opt.DATES), Options.Dates.values(), Options.DEFAULT_DATES);
        Options.Strictness strictness = choice(g.get(Opt.STRICTNESS), Options.Strictness.values(),
                Options.DEFAULT_STRICTNESS);

        Limits limits = Limits.DEFAULTS;
        if (g.containsKey(Opt.MAX_NESTING)) {
            long v = integer(g.get(Opt.MAX_NESTING), 0, Integer.MAX_VALUE);
            limits = limits.withMaxNesting((int) v);
        }
        if (g.containsKey(Opt.MAX_TOTAL_BYTES)) {
            limits = limits.withMaxTotalBytes(size(g.get(Opt.MAX_TOTAL_BYTES)));
        }
        if (g.containsKey(Opt.MAX_RATIO)) {
            limits = limits.withMaxRatio(ratio(g.get(Opt.MAX_RATIO)));
        }
        if (g.containsKey(Opt.MAX_MEMBERS)) {
            limits = limits.withMaxMembers(integer(g.get(Opt.MAX_MEMBERS), 1, Long.MAX_VALUE));
        }
        if (g.containsKey(Opt.TIMEOUT)) {
            limits = limits.withTimeoutMillis(duration(g.get(Opt.TIMEOUT)));
        }

        String outputName = "out" + suffix(input.getFileName() == null ? "" : input.getFileName().toString());

        // Filesystem checks (PLAN.md 2.3 step 1). Directories and the report are canonicalized once, the way the
        // kernel reads them (links followed before ".."), and those same paths are checked and used.
        tmpDir = realDir(tmpDir);
        if (tmpDir == null) {
            throw usage(LogCode.USAGE_TMPDIR);
        }
        if (!Files.isRegularFile(input)) {
            throw usage(LogCode.USAGE_INPUT_NOT_REGULAR, g.get(Opt.INPUT).position());
        }
        if (!Files.isReadable(input)) {
            throw usage(LogCode.USAGE_INPUT_NOT_READABLE, g.get(Opt.INPUT).position());
        }
        outputDir = realDir(outputDir);
        if (outputDir == null) {
            throw usage(LogCode.USAGE_OUTPUT_DIR_NOT_DIRECTORY, g.get(Opt.OUTPUT_DIR).position());
        }
        if (!Files.isWritable(outputDir)) {
            throw usage(LogCode.USAGE_OUTPUT_DIR_NOT_WRITABLE, g.get(Opt.OUTPUT_DIR).position());
        }
        if (Files.exists(outputDir.resolve(outputName), LinkOption.NOFOLLOW_LINKS)) {
            throw usage(LogCode.USAGE_OUTPUT_EXISTS, g.get(Opt.OUTPUT_DIR).position());
        }
        if (tmpDir.startsWith(outputDir)) {
            throw usage(LogCode.USAGE_TMPDIR_INSIDE_OUTPUT_DIR);
        }
        int rp = g.get(Opt.REPORT).position();
        if (!plainName(report)) {
            throw usage(LogCode.USAGE_REPORT_NOT_FILE, rp);
        }
        report = canonicalFile(report);
        if (report == null) {
            throw usage(LogCode.USAGE_REPORT_PARENT_MISSING, rp);
        }
        if (report.startsWith(outputDir)) {
            throw usage(LogCode.USAGE_REPORT_INSIDE_OUTPUT_DIR, rp);
        }
        // A link's target could lie anywhere, the output directory included: refuse it outright.
        if (Files.isSymbolicLink(report) || Files.isDirectory(report) || (Files.exists(report) && !Files.isRegularFile(report))) {
            throw usage(LogCode.USAGE_REPORT_NOT_FILE, rp);
        }
        for (Path other : new Path[] {input, seed, allow, deny}) {
            if (other != null && sameFile(report, other)) {
                throw usage(LogCode.USAGE_REPORT_COLLIDES, rp);
            }
        }
        if (seed != null) {
            long n = sizeOf(seed);
            if (n < 1 || n > MAX_SEED_BYTES || !Files.isReadable(seed)) {
                throw usage(LogCode.USAGE_SEED_FILE, g.get(Opt.SEED_FILE).position());
            }
        }
        String allowSha = allow == null ? null : listDigest(allow, g.get(Opt.ALLOWLIST).position());
        String denySha = deny == null ? null : listDigest(deny, g.get(Opt.DENY_LIST).position());
        if (!sameFileStore(tmpDir, outputDir)) {
            throw usage(LogCode.USAGE_TMPDIR_FILESTORE, g.get(Opt.OUTPUT_DIR).position());
        }

        return new Options(input, outputDir, report, seed, allow, deny, allowSha, denySha, unknown, onFailure,
                limits, numbers, dates, strictness, tmpDir, outputName);
    }

    /**
     * Where a usage-error report may be written, or null when there is no safe place: the report option must be
     * given exactly once and no known option may lack its value; its directory must exist; and, canonicalized, it
     * must not lie inside an output directory or be a directory, a symbolic link or a file named by another
     * option. Returns the canonical path. Never throws.
     */
    public static Path usageReportTarget(String[] argv, Path cwd) {
        try {
            Map<Opt, List<String>> all = collect(argv);
            if (all == null) {
                return null;
            }
            List<String> reports = all.get(Opt.REPORT);
            if (reports.size() != 1) {
                return null;
            }
            Path given = cwd.resolve(reports.get(0));
            Path report = reports.get(0).isEmpty() || !plainName(given) ? null : canonicalFile(given);
            if (report == null || Files.isSymbolicLink(report) || Files.isDirectory(report) || (Files.exists(report) && !Files.isRegularFile(report))) {
                return null;
            }
            for (String d : all.get(Opt.OUTPUT_DIR)) {
                Path dir = realDir(cwd.resolve(d));
                if (dir != null && report.startsWith(dir)) {
                    return null;
                }
            }
            for (Opt o : new Opt[] {Opt.INPUT, Opt.SEED_FILE, Opt.ALLOWLIST, Opt.DENY_LIST}) {
                for (String v : all.get(o)) {
                    Path p = cwd.resolve(v);
                    if (p.equals(report) || sameFile(report, p)) {
                        return null;
                    }
                }
            }
            return report;
        } catch (InvalidPathException | SecurityException e) {
            return null;
        }
    }

    /** Python's {@code PurePath(name).suffix}: from the last dot, empty when that dot is first or last. */
    public static String suffix(String name) {
        int i = name.lastIndexOf('.');
        return (i > 0 && i < name.length() - 1) ? name.substring(i) : "";
    }

    // ---------------------------------------------------------------------------------------------------

    static Map<Opt, Given> scan(String[] argv) throws SanitizeException {
        Map<Opt, Given> out = new EnumMap<>(Opt.class);
        for (int i = 0; i < argv.length; i++) {
            String a = argv[i];
            if (!a.startsWith("--")) {
                throw usage(LogCode.USAGE_POSITIONAL, i);
            }
            String flag = a;
            String value = null;
            int eq = a.indexOf('=');
            if (eq >= 0) {
                flag = a.substring(0, eq);
                value = a.substring(eq + 1);
            }
            Opt o = Opt.byFlag(flag);
            if (o == null) {
                throw usage(LogCode.USAGE_UNKNOWN_OPTION, i);
            }
            int position = i;
            if (value == null) {
                if (i + 1 >= argv.length || argv[i + 1].startsWith("--")) {
                    throw usage(LogCode.USAGE_MISSING_VALUE, i);
                }
                value = argv[++i];
            }
            if (out.containsKey(o)) {
                throw usage(LogCode.USAGE_DUPLICATE_OPTION, position);
            }
            if (value.isEmpty()) {
                throw usage(LogCode.USAGE_BAD_VALUE, position);
            }
            out.put(o, new Given(value, position));
        }
        return out;
    }

    /**
     * Every value given for every known option, without judging anything else; null when a known option has no
     * value (it is last, or followed by another flag), because the intended paths are then unclear.
     */
    private static Map<Opt, List<String>> collect(String[] argv) {
        Map<Opt, List<String>> out = new EnumMap<>(Opt.class);
        for (Opt o : Opt.values()) {
            out.put(o, new ArrayList<>());
        }
        for (int i = 0; i < argv.length; i++) {
            String a = argv[i];
            int eq = a.indexOf('=');
            Opt o = Opt.byFlag(eq >= 0 ? a.substring(0, eq) : a);
            if (o == null) {
                continue;
            }
            if (eq >= 0) {
                out.get(o).add(a.substring(eq + 1));
            } else if (i + 1 < argv.length && !argv[i + 1].startsWith("--")) {
                out.get(o).add(argv[++i]);
            } else {
                return null;
            }
        }
        return out;
    }

    private static Path path(Given g, Path cwd) throws SanitizeException {
        if (g == null) {
            return null;
        }
        try {
            return cwd.resolve(g.value()).toAbsolutePath();
        } catch (InvalidPathException e) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
    }

    private static <E extends Enum<E> & Options.Wire> E choice(Given g, E[] values, E dflt) throws SanitizeException {
        if (g == null) {
            return dflt;
        }
        for (E e : values) {
            if (e.wire().equals(g.value())) {
                return e;
            }
        }
        throw usage(LogCode.USAGE_BAD_VALUE, g.position());
    }

    private static final Pattern INTEGER = Pattern.compile("[0-9]{1,18}");
    private static final Pattern SIZE = Pattern.compile("([0-9]{1,19})(B|KiB|MiB|GiB|TiB|KB|MB|GB|TB)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern RATIO = Pattern.compile("[0-9]{1,12}(\\.[0-9]{1,9})?");
    private static final Pattern DURATION = Pattern.compile("([0-9]{1,15})(ms|s|m|h)?");

    static long integer(Given g, long min, long max) throws SanitizeException {
        if (!INTEGER.matcher(g.value()).matches()) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        long v = Long.parseLong(g.value());
        if (v < min || v > max) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        return v;
    }

    /** Bytes: a plain integer, or one with B, KiB, MiB, GiB, TiB (powers of 1024) or KB, MB, GB, TB (of 1000). */
    static long size(Given g) throws SanitizeException {
        Matcher m = SIZE.matcher(g.value());
        if (!m.matches()) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        String unit = m.group(2) == null ? "b" : m.group(2).toLowerCase(Locale.ROOT);
        long mult = switch (unit) {
            case "b" -> 1L;
            case "kib" -> 1L << 10;
            case "mib" -> 1L << 20;
            case "gib" -> 1L << 30;
            case "tib" -> 1L << 40;
            case "kb" -> 1_000L;
            case "mb" -> 1_000_000L;
            case "gb" -> 1_000_000_000L;
            case "tb" -> 1_000_000_000_000L;
            default -> throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        };
        try {
            long v = Math.multiplyExact(Long.parseLong(m.group(1)), mult);
            if (v <= 0) {
                throw usage(LogCode.USAGE_BAD_VALUE, g.position());
            }
            return v;
        } catch (ArithmeticException | NumberFormatException e) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
    }

    static BigDecimal ratio(Given g) throws SanitizeException {
        if (!RATIO.matcher(g.value()).matches()) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        BigDecimal v = new BigDecimal(g.value());
        if (v.signum() <= 0) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        return v;
    }

    /** Milliseconds: an integer with {@code ms}, {@code s}, {@code m} or {@code h}; a bare integer is seconds. */
    static long duration(Given g) throws SanitizeException {
        Matcher m = DURATION.matcher(g.value());
        if (!m.matches()) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
        long mult = switch (m.group(2) == null ? "s" : m.group(2)) {
            case "ms" -> 1L;
            case "s" -> 1_000L;
            case "m" -> 60_000L;
            default -> 3_600_000L;
        };
        try {
            long v = Math.multiplyExact(Long.parseLong(m.group(1)), mult);
            if (v <= 0) {
                throw usage(LogCode.USAGE_BAD_VALUE, g.position());
            }
            return v;
        } catch (ArithmeticException e) {
            throw usage(LogCode.USAGE_BAD_VALUE, g.position());
        }
    }

    private static String listDigest(Path p, int position) throws SanitizeException {
        if (!Files.isRegularFile(p) || !Files.isReadable(p) || sizeOf(p) > MAX_LIST_BYTES) {
            throw usage(LogCode.USAGE_LIST_FILE, position);
        }
        try (InputStream in = new DigestInputStream(Files.newInputStream(p), MessageDigest.getInstance("SHA-256"))) {
            byte[] buf = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_LIST_BYTES) {
                    throw usage(LogCode.USAGE_LIST_FILE, position);
                }
            }
            return HexFormat.of().formatHex(((DigestInputStream) in).getMessageDigest().digest());
        } catch (IOException e) {
            throw usage(LogCode.USAGE_LIST_FILE, position);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long sizeOf(Path p) {
        try {
            return Files.isRegularFile(p) ? Files.size(p) : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    /** The directory's real path (links resolved by the kernel, no textual normalization), or null. */
    static Path realDir(Path dir) {
        try {
            Path r = dir.toRealPath();
            return Files.isDirectory(r) ? r : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    /** False when the last name of {@code p} is missing, "." or "..": such a path names a directory, not a file. */
    static boolean plainName(Path p) {
        Path n = p.getFileName();
        return n != null && !n.toString().equals(".") && !n.toString().equals("..");
    }

    /**
     * Where a write to {@code file} lands: the real path of its parent plus its own name, or null when the parent
     * is not a directory. The name itself is not resolved: a link there is refused by the callers.
     */
    static Path canonicalFile(Path file) {
        Path parent = file.toAbsolutePath().getParent();
        if (parent == null || !plainName(file)) {
            return null;
        }
        Path dir = realDir(parent);
        return dir == null ? null : dir.resolve(file.getFileName().toString());
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static boolean sameFileStore(Path a, Path b) {
        try {
            FileStore fa = Files.getFileStore(a);
            FileStore fb = Files.getFileStore(b);
            return fa.equals(fb);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static SanitizeException usage(LogCode code, long... numbers) {
        return new SanitizeException(ExitCode.USAGE_ERROR, code, numbers);
    }
}

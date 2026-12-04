package docsan.core;

import java.nio.file.Path;
import java.util.Objects;

/**
 * A run's validated configuration (CONTRACT 1.1). Built only by {@code docsan.cli.Args}.
 *
 * @param input           the input document, absolute
 * @param outputDir       the output directory, absolute
 * @param report          the report path, absolute
 * @param seedFile        key material, or null for a fresh random key
 * @param allowlist       user allowlist file, or null
 * @param denyList        user deny-list file, or null
 * @param allowlistSha256 SHA-256 (hex) of the allowlist file's bytes, or null
 * @param denyListSha256  SHA-256 (hex) of the deny-list file's bytes, or null
 * @param tmpDir          the run's temporary root ({@code java.io.tmpdir}, set from {@code $TMPDIR} by the launcher)
 * @param outputName      {@code out} plus the input's extension, as Python's {@code Path.suffix} reads it
 */
public record Options(Path input, Path outputDir, Path report, Path seedFile, Path allowlist, Path denyList,
                      String allowlistSha256, String denyListSha256,
                      MemberPolicy unknownMembers, MemberPolicy onMemberFailure, Limits limits,
                      Numbers numbers, Dates dates, Strictness strictness, Path tmpDir, String outputName) {

    /** D14: the owner decided {@code omit}; the contract still says {@code fail}. The one place to change it. */
    public static final MemberPolicy DEFAULT_UNKNOWN_MEMBERS = MemberPolicy.FAIL;
    public static final MemberPolicy DEFAULT_ON_MEMBER_FAILURE = MemberPolicy.FAIL;
    public static final Numbers DEFAULT_NUMBERS = Numbers.SCRAMBLE_DIGITS;
    public static final Dates DEFAULT_DATES = Dates.SHIFT_PER_RUN;
    public static final Strictness DEFAULT_STRICTNESS = Strictness.STRICT;

    public Options {
        Objects.requireNonNull(input);
        Objects.requireNonNull(outputDir);
        Objects.requireNonNull(report);
        Objects.requireNonNull(unknownMembers);
        Objects.requireNonNull(onMemberFailure);
        Objects.requireNonNull(limits);
        Objects.requireNonNull(numbers);
        Objects.requireNonNull(dates);
        Objects.requireNonNull(strictness);
        Objects.requireNonNull(tmpDir);
        Objects.requireNonNull(outputName);
        if ((allowlist == null) != (allowlistSha256 == null) || (denyList == null) != (denyListSha256 == null)) {
            throw new IllegalArgumentException("list file and digest go together");
        }
    }

    public boolean seeded() {
        return seedFile != null;
    }

    /**
     * The text hashed into {@code config.hash}: every setting that can change the output, in a fixed order.
     * No path, no key material: two runs with the same settings on different machines hash the same.
     */
    public String canonical() {
        StringBuilder sb = new StringBuilder();
        sb.append("docsan-config 1\n");
        sb.append("seeded=").append(seeded()).append('\n');
        sb.append("unknown_members=").append(unknownMembers.wire()).append('\n');
        sb.append("on_member_failure=").append(onMemberFailure.wire()).append('\n');
        sb.append("strictness=").append(strictness.wire()).append('\n');
        sb.append("numbers=").append(numbers.wire()).append('\n');
        sb.append("dates=").append(dates.wire()).append('\n');
        sb.append("max_nesting=").append(limits.maxNesting()).append('\n');
        sb.append("max_total_bytes=").append(limits.maxTotalBytes()).append('\n');
        sb.append("max_ratio=").append(limits.maxRatio().toPlainString()).append('\n');
        sb.append("max_members=").append(limits.maxMembers()).append('\n');
        sb.append("timeout_ms=").append(limits.timeoutMillis()).append('\n');
        sb.append("allowlist=").append(allowlistSha256 == null ? "none" : "sha256:" + allowlistSha256).append('\n');
        sb.append("deny_list=").append(denyListSha256 == null ? "none" : "sha256:" + denyListSha256).append('\n');
        return sb.toString();
    }

    /** A value spelled on the command line and in the report. */
    public interface Wire {
        String wire();
    }

    public enum MemberPolicy implements Wire {
        FAIL("fail"), OMIT("omit");

        private final String wire;

        MemberPolicy(String wire) {
            this.wire = wire;
        }

        @Override
        public String wire() {
            return wire;
        }
    }

    public enum Numbers implements Wire {
        SCRAMBLE_DIGITS("scramble-digits"), KEEP("keep");

        private final String wire;

        Numbers(String wire) {
            this.wire = wire;
        }

        @Override
        public String wire() {
            return wire;
        }
    }

    public enum Dates implements Wire {
        SHIFT_PER_RUN("shift-per-run"), RANDOMIZE("randomize"), KEEP("keep");

        private final String wire;

        Dates(String wire) {
            this.wire = wire;
        }

        @Override
        public String wire() {
            return wire;
        }
    }

    public enum Strictness implements Wire {
        STRICT("strict"), STANDARD("standard");

        private final String wire;

        Strictness(String wire) {
            this.wire = wire;
        }

        @Override
        public String wire() {
            return wire;
        }
    }
}

package docsan.core;

import java.math.BigDecimal;

/**
 * Resource limits of CONTRACT 1.1, in base units.
 *
 * @param maxNesting     containers allowed inside the input (D2: the input itself is depth 0)
 * @param maxTotalBytes  bytes inflated over the whole run
 * @param maxRatio       per-member inflation ratio (D13: tested once a member passes 1 MiB)
 * @param maxMembers     members over the whole run, all levels
 * @param timeoutMillis  wall-clock budget for the run
 */
public record Limits(int maxNesting, long maxTotalBytes, BigDecimal maxRatio, long maxMembers, long timeoutMillis) {

    public static final Limits DEFAULTS =
            new Limits(2, 2L * 1024 * 1024 * 1024, BigDecimal.valueOf(100), 10_000, 300_000);

    public Limits {
        if (maxNesting < 0 || maxTotalBytes <= 0 || maxRatio == null || maxRatio.signum() <= 0
                || maxMembers <= 0 || timeoutMillis <= 0) {
            throw new IllegalArgumentException("limit out of range");
        }
        maxRatio = canonical(maxRatio);
    }

    private static BigDecimal canonical(BigDecimal d) {
        BigDecimal s = d.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    public Limits withMaxNesting(int v) {
        return new Limits(v, maxTotalBytes, maxRatio, maxMembers, timeoutMillis);
    }

    public Limits withMaxTotalBytes(long v) {
        return new Limits(maxNesting, v, maxRatio, maxMembers, timeoutMillis);
    }

    public Limits withMaxRatio(BigDecimal v) {
        return new Limits(maxNesting, maxTotalBytes, v, maxMembers, timeoutMillis);
    }

    public Limits withMaxMembers(long v) {
        return new Limits(maxNesting, maxTotalBytes, maxRatio, v, timeoutMillis);
    }

    public Limits withTimeoutMillis(long v) {
        return new Limits(maxNesting, maxTotalBytes, maxRatio, maxMembers, v);
    }
}

package docsan.core;

import docsan.log.LogCode;

import java.math.BigDecimal;
import java.util.function.LongSupplier;

/**
 * The run's {@link Budget}: the four limits of CONTRACT 1.1 and the timeout, counted in one place (PLAN.md 2.2, 2.3).
 * Pass 1 and pass 2 share one; pass 3 gets {@link #forOutput()}, fresh counters under the same deadline, so walking
 * the output does not count the input's bytes twice.
 *
 * <p>The timeout is checked against a monotonic clock on every {@link #tick}; the watchdog in the run controller is
 * the backstop for code that does not tick. Not thread-safe except {@link #expired()}, which the watchdog reads.
 */
public final class RunBudget implements Budget {
    /** D13 item 1: a member's ratio is tested once it has produced more than this. */
    public static final long RATIO_FLOOR = 1024 * 1024;

    private final Limits limits;
    private final LongSupplier clock;
    private final long deadline;
    private long members;
    private long total;
    private int depth;

    private RunBudget(Limits limits, LongSupplier clock, long deadline) {
        this.limits = limits;
        this.clock = clock;
        this.deadline = deadline;
    }

    /** A budget whose timeout counts from {@code startNanos} on {@link System#nanoTime()}. */
    public static RunBudget start(Limits limits, long startNanos) {
        return start(limits, startNanos, System::nanoTime);
    }

    /** With another clock (nanoseconds), for tests. */
    public static RunBudget start(Limits limits, long startNanos, LongSupplier clock) {
        long ms = limits.timeoutMillis();
        long span = ms >= Long.MAX_VALUE / 1_000_000L ? Long.MAX_VALUE / 2 : ms * 1_000_000L;
        return new RunBudget(limits, clock, startNanos + span);
    }

    /** Fresh counters for pass 3, under the same deadline. */
    public RunBudget forOutput() {
        return new RunBudget(limits, clock, deadline);
    }

    public Limits limits() {
        return limits;
    }

    /** Whether the timeout has passed. Safe from any thread. */
    public boolean expired() {
        return clock.getAsLong() - deadline > 0;
    }

    /** Nanoseconds until the deadline on this budget's clock; negative once it has passed. */
    public long remainingNanos() {
        return deadline - clock.getAsLong();
    }

    @Override
    public void member() throws SanitizeException {
        members++;
        if (members > limits.maxMembers()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_MEMBERS, members);
        }
    }

    @Override
    public void inflated(long delta, long producedSoFar, long compressedSoFar) throws SanitizeException {
        decoded(delta);
        if (producedSoFar > RATIO_FLOOR) {
            BigDecimal allowed = limits.maxRatio().multiply(BigDecimal.valueOf(Math.max(1, compressedSoFar)));
            if (BigDecimal.valueOf(producedSoFar).compareTo(allowed) > 0) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_RATIO);
            }
        }
    }

    @Override
    public void decoded(long delta) throws SanitizeException {
        if (delta < 0) {
            throw new IllegalArgumentException("negative byte count");
        }
        total = delta > Long.MAX_VALUE - total ? Long.MAX_VALUE : total + delta;
        if (total > limits.maxTotalBytes()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES);
        }
    }

    @Override
    public void enter() throws SanitizeException {
        if (depth + 1 > limits.maxNesting()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_NESTING, depth + 1L);
        }
        depth++;
    }

    @Override
    public void leave() {
        if (depth == 0) {
            throw new IllegalStateException("leave without enter");
        }
        depth--;
    }

    @Override
    public void tick() throws SanitizeException {
        if (expired()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TIMEOUT);
        }
    }

    /** Containers entered and not left. */
    public int depth() {
        return depth;
    }

    /** Bytes counted against {@code --max-total-bytes} so far. */
    public long total() {
        return total;
    }
}

package docsan.core;

import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.math.BigDecimal;

/** M2-1: the run's budget counts every limit of CONTRACT 1.1, and nothing else does. */
public class RunBudgetTest {
    private static final long MIB = 1024 * 1024;

    private static void limit(Check.Body b, LogCode reason) {
        SanitizeException e = Check.fails(SanitizeException.class, b, reason.name());
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(reason, e.reason(), "reason");
    }

    @Test
    public void membersAreCountedAcrossTheRun() throws Exception {
        RunBudget b = RunBudget.start(Limits.DEFAULTS.withMaxMembers(3), 0, () -> 0);
        b.member();
        b.member();
        b.member();
        limit(b::member, LogCode.LIMIT_MEMBERS);
    }

    @Test
    public void totalBytesCountMembersAndDecodedBytesTogether() throws Exception {
        RunBudget b = RunBudget.start(Limits.DEFAULTS.withMaxTotalBytes(100), 0, () -> 0);
        b.decoded(40);
        b.inflated(40, 40, 40);
        b.decoded(20);
        Check.eq(100L, b.total(), "counted");
        limit(() -> b.decoded(1), LogCode.LIMIT_TOTAL_BYTES);
    }

    @Test
    public void ratioCountsOnlyAboveTheFloor() throws Exception {
        RunBudget b = RunBudget.start(Limits.DEFAULTS, 0, () -> 0);
        b.inflated(MIB, MIB, 1);                       // 1 MiB from 1 byte: at the floor, not above it
        limit(() -> b.inflated(1, MIB + 1, 1), LogCode.LIMIT_RATIO);
        RunBudget c = RunBudget.start(Limits.DEFAULTS.withMaxRatio(new BigDecimal("2.5")), 0, () -> 0);
        c.inflated(5 * MIB, 5 * MIB, 2 * MIB);         // exactly 2.5
        limit(() -> c.inflated(1, 5 * MIB + 1, 2 * MIB), LogCode.LIMIT_RATIO);
        RunBudget d = RunBudget.start(Limits.DEFAULTS, 0, () -> 0);
        d.decoded(500 * MIB);                          // decoded bytes have no ratio
    }

    @Test
    public void nestingCountsContainersBelowTheInput() throws Exception {
        RunBudget b = RunBudget.start(Limits.DEFAULTS, 0, () -> 0);   // --max-nesting 2
        b.enter();
        b.enter();
        limit(b::enter, LogCode.LIMIT_NESTING);
        Check.eq(2, b.depth(), "a refused enter does not count");
        b.leave();
        b.enter();
        b.leave();
        b.leave();
        Check.fails(IllegalStateException.class, b::leave, "unmatched leave");
        RunBudget none = RunBudget.start(Limits.DEFAULTS.withMaxNesting(0), 0, () -> 0);
        limit(none::enter, LogCode.LIMIT_NESTING);
    }

    @Test
    public void tickEndsTheRunAfterTheTimeout() throws Exception {
        long[] now = {1_000};
        RunBudget b = RunBudget.start(Limits.DEFAULTS.withTimeoutMillis(5), 1_000, () -> now[0]);
        b.tick();
        now[0] += 5_000_000;
        b.tick();
        Check.isFalse(b.expired(), "at the deadline");
        now[0] += 1;
        Check.isTrue(b.expired(), "past it");
        limit(b::tick, LogCode.LIMIT_TIMEOUT);
    }

    @Test
    public void outputBudgetHasFreshCountersAndTheSameDeadline() throws Exception {
        long[] now = {0};
        RunBudget b = RunBudget.start(Limits.DEFAULTS.withMaxTotalBytes(10).withMaxMembers(1).withTimeoutMillis(1),
                0, () -> now[0]);
        b.decoded(10);
        b.member();
        RunBudget out = b.forOutput();
        out.decoded(10);
        out.member();
        now[0] = 2_000_000;
        limit(out::tick, LogCode.LIMIT_TIMEOUT);
    }
}

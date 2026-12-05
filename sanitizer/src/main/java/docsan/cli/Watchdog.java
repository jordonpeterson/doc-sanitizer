package docsan.cli;

import docsan.core.ExitCode;
import docsan.core.RunBudget;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

/**
 * The backstop for {@code --timeout} (PLAN.md 2.3, D13 item 2). Every loop of the tool calls {@link RunBudget#tick},
 * which ends the run with exit 8 once the deadline has passed. If the run is still going a grace period later (code
 * that did not tick), this thread ends it: it writes the exit-8 report, deletes the run's temporary directory and
 * halts the process with status 8.
 *
 * <p>The run's last writes (the report, the output's placement) and the kill exclude each other: the run controller
 * {@linkplain #claim claims} the end of the run before writing anything, and the watchdog kills only a run nobody
 * has claimed. So a run that is being delivered is never killed, and a killed run never delivers.
 */
final class Watchdog implements AutoCloseable {
    private enum State { RUNNING, FINISHING, KILLED }

    /** What the watchdog does to a run that overran: report, clean up. Must not throw. */
    @FunctionalInterface
    interface Kill {
        void kill();
    }

    private final AtomicReference<State> state = new AtomicReference<>(State.RUNNING);
    private final CountDownLatch halted = new CountDownLatch(1);
    private final Thread thread;
    private volatile boolean closed;

    private Watchdog(RunBudget budget, long graceNanos, Kill kill, IntConsumer halt) {
        this.thread = new Thread(() -> watch(budget, graceNanos, kill, halt), "docsan-watchdog");
        this.thread.setDaemon(true);
    }

    /** The grace period after the deadline: a tenth of the timeout, between 1 and 10 seconds. */
    static long grace(long timeoutMillis) {
        long ms = Math.max(1000, Math.min(10_000, timeoutMillis / 10));
        return TimeUnit.MILLISECONDS.toNanos(ms);
    }

    static Watchdog start(RunBudget budget, long graceNanos, Kill kill, IntConsumer halt) {
        Watchdog w = new Watchdog(budget, graceNanos, kill, halt);
        w.thread.start();
        return w;
    }

    private void watch(RunBudget budget, long graceNanos, Kill kill, IntConsumer halt) {
        while (!closed) {
            long wait = budget.remainingNanos() + graceNanos;
            if (wait > 0) {
                try {
                    TimeUnit.NANOSECONDS.sleep(Math.min(wait, TimeUnit.SECONDS.toNanos(1)));
                } catch (InterruptedException e) {
                    return;
                }
                continue;
            }
            if (state.compareAndSet(State.RUNNING, State.KILLED)) {
                try {
                    kill.kill();
                } finally {
                    halt.accept(ExitCode.RESOURCE_LIMIT.code());
                    halted.countDown();
                }
            }
            return;
        }
    }

    /** Claims the end of the run for the controller. False once the watchdog has killed it. */
    boolean claim() {
        return state.compareAndSet(State.RUNNING, State.FINISHING) || state.get() == State.FINISHING;
    }

    /**
     * For a controller whose claim failed: waits for the halt. In the tool the process ends before this returns; in
     * tests, whose halt does not end the process, it returns the status the watchdog halted with.
     */
    int awaitHalt() {
        while (true) {
            try {
                halted.await();
                return ExitCode.RESOURCE_LIMIT.code();
            } catch (InterruptedException e) {
                // keep waiting: the watchdog is writing the report and cleaning up
            }
        }
    }

    /** Stops watching. The run has ended through the controller. */
    @Override
    public void close() {
        closed = true;
        if (state.get() != State.KILLED) {
            thread.interrupt();
        }
    }
}

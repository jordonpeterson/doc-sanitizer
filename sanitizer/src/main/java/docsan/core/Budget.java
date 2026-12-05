package docsan.core;

/**
 * One per run, shared by every level (PLAN.md 2.2, frozen at M2-1): the limits of CONTRACT 1.1 counted across the
 * whole run, so a bomb stops in pass 1 before anything is transformed. {@link RunBudget} is the implementation; every
 * limit is counted here and nowhere else. Every refusal is exit 8 ({@link ExitCode#RESOURCE_LIMIT}).
 */
public interface Budget {
    /** One more archive member, at any level ({@code --max-members}). Called for each directory entry. */
    void member() throws SanitizeException;

    /**
     * {@code delta} more bytes produced by reading one archive member's data. {@code producedSoFar} and
     * {@code compressedSoFar} are that member's totals so far (compressed bytes consumed, not merely read). Counts
     * against {@code --max-total-bytes} for the run, and against {@code --max-ratio} for the member once it has
     * produced more than {@link RunBudget#RATIO_FLOOR} bytes (D13 item 1).
     */
    void inflated(long delta, long producedSoFar, long compressedSoFar) throws SanitizeException;

    /**
     * {@code delta} more bytes that are not an archive member's data: a single-file input's own bytes, a stream the
     * layer walker inflates. Counts against {@code --max-total-bytes} only; the ratio is a member's.
     */
    void decoded(long delta) throws SanitizeException;

    /**
     * Entering a container below the input ({@code --max-nesting}; D2: the input itself is depth 0, so the input is
     * never entered). Every {@code enter} that returns is matched by a {@link #leave}.
     */
    void enter() throws SanitizeException;

    void leave();

    /** Called per member, per layer and per 64 KiB of text; ends the run once {@code --timeout} has passed. */
    void tick() throws SanitizeException;

    /** A budget that never refuses. For tests only: a run always counts with {@link RunBudget}. */
    static Budget unlimited() {
        return Unlimited.INSTANCE;
    }

    /** See {@link #unlimited()}. */
    enum Unlimited implements Budget {
        INSTANCE;

        @Override
        public void member() {
        }

        @Override
        public void inflated(long delta, long producedSoFar, long compressedSoFar) {
        }

        @Override
        public void decoded(long delta) {
        }

        @Override
        public void enter() {
        }

        @Override
        public void leave() {
        }

        @Override
        public void tick() {
        }
    }
}

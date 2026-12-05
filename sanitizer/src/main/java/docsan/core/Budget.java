package docsan.core;

/**
 * One per run, shared by every level (PLAN.md 2.2): the limits of CONTRACT 1.1 counted across the whole run, so a
 * bomb stops in pass 1 before anything is transformed. The implementation with all four limits and the timeout is
 * M2-1's; until then {@link #unlimited()} stands in.
 */
public interface Budget {
    /** One more member, at any level ({@code --max-members}). */
    void member() throws SanitizeException;

    /** {@code delta} more inflated bytes ({@code --max-total-bytes}); {@code compressedSoFar} for {@code --max-ratio}. */
    void inflated(long delta, long compressedSoFar) throws SanitizeException;

    /** Entering a container ({@code --max-nesting}); every {@code enter} is matched by a {@link #leave}. */
    void enter() throws SanitizeException;

    void leave();

    /** Called per member and per 64 KiB of text; ends the run when {@code --timeout} has passed. */
    void tick() throws SanitizeException;

    /** A budget that never refuses. For tests, and for the steps that run before M2-1 builds the real one. */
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
        public void inflated(long delta, long compressedSoFar) {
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

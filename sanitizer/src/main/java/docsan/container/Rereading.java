package docsan.container;

import docsan.core.Budget;
import docsan.core.SanitizeException;

/**
 * The run's budget for re-reading in pass 2 a container that pass 1 has already read and counted (an archive, an
 * OPC package): members and bytes are not counted again, since they would count twice against {@code --max-members}
 * and {@code --max-total-bytes}; the timeout and nesting are the run's. Shared by {@link ArchiveHandler} and the
 * package handler (M3-2).
 */
public record Rereading(Budget run) implements Budget {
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
    public void enter() throws SanitizeException {
        run.enter();
    }

    @Override
    public void leave() {
        run.leave();
    }

    @Override
    public void tick() throws SanitizeException {
        run.tick();
    }
}

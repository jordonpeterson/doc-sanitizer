package docsan.scramble;

import docsan.core.SanitizeException;

/**
 * Unchecked carrier of a {@link SanitizeException} out of the engine, whose methods (PLAN.md 2.2) declare no
 * checked exception. Carries no text: no message, and the cause names only an exit code and a log code. A caller
 * that does not unwrap it still ends the run with exit 70 (uncaught runtime exception).
 */
public final class ScrambleFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final SanitizeException reason;

    ScrambleFailure(SanitizeException reason) {
        super(null, reason, false, true);
        this.reason = reason;
    }

    public SanitizeException reason() {
        return reason;
    }

    @Override
    public String toString() {
        return "ScrambleFailure " + reason;
    }
}

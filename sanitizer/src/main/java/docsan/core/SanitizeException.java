package docsan.core;

import docsan.log.LogCode;

/**
 * The only way a handler ends a run. It carries an exit code, a log code and numbers, never text:
 * there is no constructor with a {@code String} parameter, on purpose (PLAN.md 2.9).
 */
public final class SanitizeException extends Exception {
    private static final long serialVersionUID = 1L;

    private final ExitCode code;
    private final LogCode reason;
    private final long[] numbers;

    public SanitizeException(ExitCode code, LogCode reason, long... numbers) {
        super(null, null, false, true);
        if (code == null || reason == null) {
            throw new IllegalArgumentException("code and reason are required");
        }
        if (code == ExitCode.OK || code == ExitCode.OK_WITH_OMISSIONS) {
            throw new IllegalArgumentException("a success code does not end a run by exception");
        }
        this.code = code;
        this.reason = reason;
        this.numbers = numbers == null ? new long[0] : numbers.clone();
    }

    public ExitCode code() {
        return code;
    }

    public LogCode reason() {
        return reason;
    }

    public long[] numbers() {
        return numbers.clone();
    }

    /** Never the input's text: the class name and the log code only. */
    @Override
    public String toString() {
        return "SanitizeException " + code.status() + " " + reason.id();
    }
}

package docsan.log;

/**
 * Every event the tool can log. A line on stderr is {@code docsan: E<id> [numbers...]}; the names below
 * are for readers of the source and are never printed, so stderr carries no word that could also occur
 * in an input (L-08). Numbers are indexes and counts, never content.
 */
public enum LogCode {
    /** Printed by {@code bin/sanitize} itself when the jar is missing (exit 70, no report). */
    NOT_BUILT(1),

    // 2xx: misuse, exit 2. The number, where there is one, is the argument's position in argv.
    USAGE_UNKNOWN_OPTION(201),
    USAGE_MISSING_VALUE(202),
    USAGE_DUPLICATE_OPTION(203),
    USAGE_BAD_VALUE(204),
    /** Number: ordinal of the missing option in {@code Args.Opt}. */
    USAGE_MISSING_REQUIRED(205),
    USAGE_POSITIONAL(206),
    USAGE_INPUT_NOT_REGULAR(207),
    USAGE_INPUT_NOT_READABLE(208),
    USAGE_OUTPUT_DIR_NOT_DIRECTORY(209),
    USAGE_OUTPUT_DIR_NOT_WRITABLE(210),
    USAGE_OUTPUT_EXISTS(211),
    USAGE_REPORT_PARENT_MISSING(212),
    USAGE_REPORT_INSIDE_OUTPUT_DIR(213),
    USAGE_REPORT_NOT_FILE(214),
    USAGE_REPORT_COLLIDES(215),
    USAGE_SEED_FILE(216),
    USAGE_LIST_FILE(217),
    USAGE_TMPDIR(218),
    USAGE_TMPDIR_FILESTORE(219),
    USAGE_TMPDIR_INSIDE_OUTPUT_DIR(220),
    /** The usage report was not written because no safe report path was given. */
    USAGE_REPORT_SKIPPED(221),

    // 70xx: internal, exit 70.
    /** Number: the run step (PLAN.md 2.3) that is not built yet. */
    NOT_IMPLEMENTED(7001),
    REPORT_WRITE_FAILED(7002),
    REPORT_BUILD_FAILED(7003),
    UNCAUGHT(7004),
    IO_ERROR(7005);

    private final int number;

    LogCode(int number) {
        this.number = number;
    }

    public int number() {
        return number;
    }

    /** The printed identifier, e.g. {@code E0201}. */
    public String id() {
        return String.format(java.util.Locale.ROOT, "E%04d", number);
    }
}

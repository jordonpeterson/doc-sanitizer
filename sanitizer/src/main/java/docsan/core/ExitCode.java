package docsan.core;

/** Exit codes of CONTRACT 1.5. The constant names are the report's {@code status} values. */
public enum ExitCode {
    OK(0),
    USAGE_ERROR(2),
    UNSUPPORTED_TYPE(3),
    ENCRYPTED_OR_PROTECTED(4),
    CORRUPT_INPUT(5),
    POLICY_VIOLATION(6),
    SELF_LEAK_CHECK_FAILED(7),
    RESOURCE_LIMIT(8),
    OK_WITH_OMISSIONS(10),
    INTERNAL_ERROR(70);

    private final int code;

    ExitCode(int code) {
        this.code = code;
    }

    /** The process exit status. */
    public int code() {
        return code;
    }

    /** The report's {@code status} string. */
    public String status() {
        return name();
    }

    /** True for the two codes that come with an output document. */
    public boolean producesOutput() {
        return this == OK || this == OK_WITH_OMISSIONS;
    }

    /** True for the codes whose report must carry {@code input} and a null {@code output} (schema allOf). */
    public boolean isRefusal() {
        return code >= 3 && code <= 8;
    }

    public static ExitCode of(int code) {
        for (ExitCode c : values()) {
            if (c.code == code) {
                return c;
            }
        }
        throw new IllegalArgumentException("no such exit code");
    }
}

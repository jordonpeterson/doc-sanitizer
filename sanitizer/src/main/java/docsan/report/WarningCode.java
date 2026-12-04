package docsan.report;

/** Warning-class events (D6). Each has a fixed code and a fixed message; neither is ever built from input. */
public enum WarningCode {
    EXTENSION_MISMATCH("Input extension and detected type mismatch.");

    private final String message;

    WarningCode(String message) {
        this.message = message;
    }

    /** The report's {@code warnings[].code}. */
    public String code() {
        return name();
    }

    public String message() {
        return message;
    }
}

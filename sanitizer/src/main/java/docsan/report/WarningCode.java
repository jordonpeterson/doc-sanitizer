package docsan.report;

/** Warning-class events (D6). Each has a fixed code and a fixed message; neither is ever built from input. */
public enum WarningCode {
    EXTENSION_MISMATCH("Input extension and detected type mismatch."),
    /**
     * D6, under {@code --strictness standard}: a markup-compatibility list entry naming a prefix not declared or a
     * name the rules do not know; the entry was removed from the list.
     */
    UNKNOWN_NAME("Unknown name in part list was removed."),
    /**
     * D6, under {@code --strictness standard}: a known element or attribute name where no rule expects it; its values
     * were scrambled as text. (A name the rules do not know at all is refused in every strictness.)
     */
    UNKNOWN_POSITION("Name in unknown position in part: value was scrambled as text."),
    /** D6, under {@code --strictness standard}: a text node where no rule expects text; it was scrambled. */
    UNKNOWN_TEXT("Unknown text in part was scrambled.");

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

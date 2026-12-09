package docsan.detect;

import docsan.core.ExitCode;

import java.util.List;
import java.util.Locale;

/**
 * What detection found (PLAN.md 2.4). The twelve supported types carry the names CONTRACT 1.6 uses for
 * {@code detected_type}. {@link #IMAGE} and {@link #XML} occur only for archive and package members (D3); at the
 * top level they are refused. The last three are refusals; their names are words of the report schema, so a
 * refusal report names no type the input could have suggested.
 */
public enum DetectedType {
    DOCX("docx", ".docx"),
    DOCM("docm", ".docm"),
    DOTX("dotx", ".dotx"),
    XLSX("xlsx", ".xlsx"),
    XLSM("xlsm", ".xlsm"),
    XLTX("xltx", ".xltx"),
    PPTX("pptx", ".pptx"),
    PPTM("pptm", ".pptm"),
    POTX("potx", ".potx"),
    HTML("html", ".html", ".htm", ".xhtml"),
    /** D6: the extensions that match plain text. A missing extension matches every type. */
    TXT("txt", ".txt", ".csv", ".tsv", ".log", ".md", ".json"),
    ZIP("zip", ".zip"),

    /** Member only: PNG, JPEG, GIF, BMP, TIFF, EMF or WMF. */
    IMAGE("image"),
    /**
     * Member only: well-formed XML without a document type declaration. Its extension (M6-4, the acceptance item of
     * M2-2): {@code .xml}, the one RFC 7303 registers for {@code application/xml} and {@code text/xml}.
     */
    XML("xml", ".xml"),

    /** Exit 3. */
    UNSUPPORTED("unsupported"),
    /** Exit 4. */
    ENCRYPTED("encrypted"),
    /** Exit 5. */
    CORRUPT("corrupt");

    private final String wire;
    private final List<String> extensions;

    DetectedType(String wire, String... extensions) {
        this.wire = wire;
        this.extensions = List.of(extensions);
    }

    /** The report's {@code detected_type}. */
    public String wire() {
        return wire;
    }

    /** True for the twelve types of CONTRACT 1.6. */
    public boolean supported() {
        return ordinal() <= ZIP.ordinal();
    }

    /** True for the OOXML package types. */
    public boolean office() {
        return ordinal() <= POTX.ordinal();
    }

    /** True for the three refusals. */
    public boolean refused() {
        return this == UNSUPPORTED || this == ENCRYPTED || this == CORRUPT;
    }

    /** The exit code of a refusal; {@link ExitCode#OK} for every other type. */
    public ExitCode exitCode() {
        return switch (this) {
            case UNSUPPORTED -> ExitCode.UNSUPPORTED_TYPE;
            case ENCRYPTED -> ExitCode.ENCRYPTED_OR_PROTECTED;
            case CORRUPT -> ExitCode.CORRUPT_INPUT;
            default -> ExitCode.OK;
        };
    }

    /** The extensions, lower case with the dot, that match this type. Empty for refusals and images (see ImageFormat). */
    public List<String> extensions() {
        return extensions;
    }

    /**
     * Whether a file named with {@code extension} (Python's {@code Path.suffix}: with the dot, or empty) and
     * detected as this type is an extension mismatch (CONTRACT 1.2). No extension never mismatches. An extension
     * this type does not list mismatches, including one that names no type at all.
     */
    public boolean mismatches(String extension) {
        if (extension == null || extension.isEmpty()) {
            return false;
        }
        return !extensions.contains(extension.toLowerCase(Locale.ROOT));
    }
}

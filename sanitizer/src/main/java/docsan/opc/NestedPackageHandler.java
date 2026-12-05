package docsan.opc;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.detect.Detection;
import docsan.detect.TypeDetector;
import docsan.log.LogCode;

import java.io.IOException;
import java.util.Set;

/**
 * An embedded package ({@code docx/D14}, {@code pptx/P13}; PLAN.md 2.6 "Nested packages", CONTRACT C7): a part an
 * embedded-package relationship points at, with the content type of an Office package. Its bytes are detected by
 * content, and an Office type is handed to the run's handler for that type, which sanitizes it as a package of its
 * own one nesting level down (D2: the package handler enters the level). Anything else fails the run: an encrypted,
 * corrupt or unsupported embedding with its own exit code, an embedding of another supported type with exit 6. It is
 * never copied through.
 */
public final class NestedPackageHandler implements PartHandler {
    /** A word of the report schema. */
    public static final String ID = "archive";

    /** Content types of embedded Office packages, lower case without parameters: the package types of
     * CONTRACT 1.2 as embedded-package parts carry them (ECMA-376 Part 1, 15.2, Embedded Package Part). */
    static final Set<String> PACKAGE_TYPES = Set.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/vnd.ms-word.document.macroenabled.12",
            "application/vnd.ms-word.template.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.ms-excel.sheet.macroenabled.12",
            "application/vnd.ms-excel.template.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
            "application/vnd.ms-powerpoint.presentation.macroenabled.12",
            "application/vnd.ms-powerpoint.template.macroenabled.12");

    static final Set<String> RELATIONSHIP_TYPES = Set.of(
            PartNames.TRANSITIONAL + "package", PartNames.STRICT + "package");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return relationshipType != null && RELATIONSHIP_TYPES.contains(relationshipType)
                && PACKAGE_TYPES.contains(ContentTypes.mediaType(contentType));
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return transform(in, ctx, null, null);
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        Detection d = TypeDetector.detect(in, part == null ? "" : part.fileName(), TypeDetector.Level.MEMBER,
                ctx.options().limits());
        if (d.type().refused()) {
            throw new SanitizeException(d.type().exitCode(), d.reason(), d.numbers());
        }
        if (!d.type().office()) {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.OPC_EMBEDDED_UNSUPPORTED);
        }
        return ctx.handlerFor(d.type()).transform(in, ctx);
    }
}

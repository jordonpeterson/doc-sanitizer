package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.image.ImageHandler;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.report.PartRecord;

import java.io.IOException;
import java.util.Set;

/**
 * Image parts of a package, the document thumbnail included (ECMA-376 Part 1, 15.2.14 Image Part; Part 2, 11.4
 * thumbnail; CONTRACT C4, C6, PLAN.md 3g): claimed by content type, whatever relationship points at them, and
 * replaced by a placeholder of the same format, size, colour mode and resolution ({@link ImageHandler#replace}). The
 * format is the one the bytes have; a part of type {@code image/svg+xml} without a raster signature is read as SVG.
 * The part's name is the package plan's business (C5, PLAN.md 2.6).
 *
 * <p>{@code image/jpg} (H-1d) is not a registered type but a label some producers write for JPEG parts; it is
 * listed in {@code content-types.rules} as an alias and claimed like {@code image/jpeg}: the placeholder's format is
 * the one the bytes have, and the label is written back as the input had it.
 *
 * <p>Claimed: the image types of {@code docsan/opc/content-types.rules} the tool writes placeholders for. Any other
 * image type there ({@code image/vnd.ms-photo}, {@code image/x-icon}) stays unclaimed, so a package holding one is
 * exit 6 (C2).
 */
public final class ImagePart implements PartHandler {
    static final String SVG = "image/svg+xml";
    static final Set<String> TYPES = Set.of("image/png", "image/jpeg", "image/jpg", "image/gif", "image/bmp", "image/tiff",
            "image/x-emf", "image/x-wmf", SVG);

    @Override
    public String id() {
        return ImageHandler.ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return TYPES.contains(ContentTypes.mediaType(contentType));
    }

    @Override
    public PartRecord.Action action() {
        return PartRecord.Action.REPLACED;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return ImageHandler.replace(in, ctx, false);
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        String type = plan.pkg().part(part).contentType();
        return ImageHandler.replace(in, ctx, SVG.equals(ContentTypes.mediaType(type)));
    }
}

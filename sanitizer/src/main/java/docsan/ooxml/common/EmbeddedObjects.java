package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.image.ImageHandler;
import docsan.log.LogCode;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.report.PartRecord;

import java.io.IOException;
import java.util.Set;

/**
 * Embedded objects that are not Office packages (work item H-1d, owner decision of 2026-12-09, replacing D4's exit 6
 * for them; gate-issues/025): an OLE object ({@code oleObject*.bin} behind the OLE object relationship of a Word
 * {@code w:object}, a PowerPoint {@code p:oleObj} or a worksheet {@code oleObject}), a legacy Word, Excel or PowerPoint
 * file embedded the same way (a compound file too), and a PDF (behind an OLE object or embedded-package relationship,
 * or behind an image relationship, as Office for Mac places a PDF as a picture). Each is replaced, like an image
 * (PLAN.md 3g) and like printer settings (M4-4), by a content-free placeholder of the same kind: the part stays, its
 * name, relationships and content type stay, none of its content does (CONTRACT 1.8 removes nothing else; C7).
 *
 * <ul>
 *   <li>A compound file ([MS-CFB] signature) becomes {@link OlePlaceholder}: {@code \1Ole} and {@code \1CompObj} only,
 *       naming the object's class when its root CLSID is one of {@link OlePlaceholder#CLASSES}, else the Package
 *       class. Nothing of the input is read beyond the signature, that CLSID and the root's stream names; it is never
 *       decrypted. A compound file holding an encrypted Office package ({@code EncryptionInfo} and
 *       {@code EncryptedPackage} at the root, {@code docsan.detect.Ole#encryptedPackage}) is exit 4
 *       ({@link LogCode#ENCRYPTED_OLE}), as it is as the input or behind an embedded-package relationship.</li>
 *   <li>A PDF ({@code %PDF-} at offset 0) becomes {@link PdfPlaceholder}, one blank page.</li>
 *   <li>Anything else, or bytes that are not the kind the content type names, is exit 6
 *       ({@link LogCode#EMBEDDED_OBJECT_UNSUPPORTED}).</li>
 * </ul>
 *
 * <p>Claimed only for the content types of {@link #OBJECT_TYPES} (OLE object and embedded-package relationships) and
 * {@code application/pdf} (image relationships); each is listed in {@code docsan/opc/content-types.rules} with its
 * source. Embedded Office packages are {@code NestedPackageHandler}'s (registered before this one), media
 * {@link EmbeddedMedia}'s, preview pictures {@link ImagePart}'s. A member of a plain zip is never offered here: it is not
 * an embedded object (D3).
 *
 * <p>Every byte of a placeholder is a constant; it is recorded as a generated member whose tokens are kept only inside
 * it (as image placeholders, {@link ImageHandler#keepGenerated}). Report: handler {@code file}, action
 * {@code replaced}.
 */
public final class EmbeddedObjects implements PartHandler {
    static final String PDF = "application/pdf";
    /** Lower case, as {@link ContentTypes#mediaType} gives types. */
    static final String OLE_OBJECT = "application/vnd.openxmlformats-officedocument.oleobject";
    static final String OCTET_STREAM = "application/octet-stream";

    /** Types whose bytes must be a compound file: ECMA-376 Part 1, 15.2, Embedded Object Part, and the IANA legacy
     * Office types (RFC 2046's {@code application/octet-stream} may also hold a PDF). */
    static final Set<String> COMPOUND_TYPES = Set.of(OLE_OBJECT, "application/msword", "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint", OCTET_STREAM);

    /** Every content type claimed behind an OLE object or embedded-package relationship. */
    static final Set<String> OBJECT_TYPES = Set.of(OLE_OBJECT, "application/msword", "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint", OCTET_STREAM, PDF);

    /** ECMA-376 Part 1, 15.2, Embedded Object Part (transitional and strict). */
    static final Set<String> OLE_RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/oleObject",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/oleObject");
    /** ECMA-376 Part 1, 15.2, Embedded Package Part. */
    static final Set<String> PACKAGE_RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/package",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/package");
    /** ECMA-376 Part 1, 15.2, Image Part. */
    static final Set<String> IMAGE_RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/image");

    /** The kind kept placeholder tokens are counted under. */
    static final String KEPT_KIND = "OBJECT";

    @Override
    public String id() {
        return ImageHandler.ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        if (relationshipType == null) {
            return false;
        }
        String t = ContentTypes.mediaType(contentType);
        if (OLE_RELATIONSHIPS.contains(relationshipType) || PACKAGE_RELATIONSHIPS.contains(relationshipType)) {
            return OBJECT_TYPES.contains(t);
        }
        return IMAGE_RELATIONSHIPS.contains(relationshipType) && PDF.equals(t);
    }

    @Override
    public PartRecord.Action action() {
        return PartRecord.Action.REPLACED;
    }

    /** Without the plan the content type is unknown: only a compound file or a PDF is accepted, as for octet-stream. */
    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return replace(in, ctx, OCTET_STREAM);
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        return replace(in, ctx, ContentTypes.mediaType(plan.pkg().part(part).contentType()));
    }

    static Blob replace(Blob in, HandlerContext ctx, String type) throws SanitizeException, IOException {
        ctx.budget().tick();
        byte[] head = in.read(0, 8);
        byte[] out;
        if (OlePlaceholder.isCompoundFile(head)) {
            if (!COMPOUND_TYPES.contains(type)) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_OBJECT_UNSUPPORTED, 2);
            }
            // Review H-1d: an encrypted Office package (MS-OFFCRYPTO 2.3.4.1) is refused as it is as the input or behind
            // an embedded-package relationship (CONTRACT 1.2, exit 4); only directory names are read, never decrypted.
            if (docsan.detect.Ole.encryptedPackage(in)) {
                throw new SanitizeException(ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_OLE);
            }
            out = OlePlaceholder.write(OlePlaceholder.classOf(in));
        } else if (PdfPlaceholder.isPdf(head)) {
            if (!PDF.equals(type) && !OCTET_STREAM.equals(type)) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_OBJECT_UNSUPPORTED, 2);
            }
            out = PdfPlaceholder.bytes();
        } else {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_OBJECT_UNSUPPORTED, 1);
        }
        BlobSink sink = ctx.sink();
        try (sink) {
            sink.write(out, 0, out.length);
        }
        Blob placed = sink.blob();
        ImageHandler.keepGenerated(ctx, out, placed, KEPT_KIND);
        ctx.budget().tick();
        return placed;
    }
}

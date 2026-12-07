package docsan.html;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.ooxml.common.DocumentProperties;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;

import java.io.IOException;

/**
 * The HTML part of a package (PLAN.md 2.6, 3d; work item M6-1): the chunk of a Word document that
 * {@code w:altChunk} imports (ECMA-376 Part 1, 17.17.2.1 "altChunk"; relationship type {@code .../aFChunk}), with the
 * content type {@code text/html}. Claimed by content type and relationship type together, so an HTML part that no
 * altChunk points at stays unclaimed (exit 6). Handler id {@code file.text}.
 *
 * <p>Only what the document handler ({@link HtmlHandler}) builds is accepted. Word's own chunks carry Office
 * namespaces and {@code mso-*} styles, which are M6-3's: they end the run with exit 6 or 70 until then. The part's
 * relationships (images it refers to) are the package's: a URL attribute is a later item (M6-2), so a chunk that
 * links anything ends the run.
 */
public final class HtmlPart implements PartHandler {
    private static final String TYPE = "text/html";
    private static final String TRANSITIONAL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/aFChunk";
    private static final String STRICT = "http://purl.oclc.org/ooxml/officeDocument/relationships/aFChunk";

    @Override
    public String id() {
        return DocumentProperties.ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return TYPE.equals(ContentTypes.mediaType(contentType))
                && (TRANSITIONAL.equals(relationshipType) || STRICT.equals(relationshipType));
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) {
        throw new IllegalStateException("the package handler calls the plan-aware form");
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        return HtmlHandler.rewrite(in, ctx);
    }
}

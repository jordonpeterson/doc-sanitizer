package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.SanitizeException;
import docsan.image.ImageHandler;
import docsan.opc.ContentTypes;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.report.PartRecord;

import java.io.IOException;
import java.util.Set;

/**
 * Printer settings parts (ECMA-376 Part 1, 15.2.15 Printer Settings Part; work item M4-4; CONTRACT C4 "printer
 * settings removed or zeroed"; PLAN.md 2.6 "Why replace instead of remove"). The part holds the printer driver's
 * binary {@code DEVMODE} structure: the device name in UTF-16 from its first byte, the form name, and a driver block
 * of the vendor's own layout, so device, server and user names can sit anywhere in it. Nothing of it is read or
 * kept: the output part is the same number of zero bytes.
 *
 * <p>The part is replaced rather than removed (both are allowed by CONTRACT 1.8): a worksheet's or section's page
 * setup points at it by relationship id ({@code pageSetup/@r:id}, {@code w:sectPr}'s printer settings, a slide
 * show's), and an attribute that names a removed relationship would dangle (S-02 keeps the attribute names of every
 * element). An all-zero part is the {@code DEVMODE} of no device: readers fall back to their default printer (opened
 * by LibreOffice, PLAN.md spike 6; Excel unverified, risk R9).
 *
 * <p>Claimed by content type, in the three forms the package formats name (SpreadsheetML, WordprocessingML,
 * PresentationML), whatever relationship points at the part. Report handler id {@code file}, action
 * {@code replaced}.
 */
public final class PrinterSettings implements PartHandler {
    private static final String PREFIX = "application/vnd.openxmlformats-officedocument.";
    static final Set<String> TYPES = Set.of(PREFIX + "spreadsheetml.printersettings",
            PREFIX + "wordprocessingml.printersettings", PREFIX + "presentationml.printersettings");
    private static final int BLOCK = 64 * 1024;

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

    /** As many zero bytes as the part had; nothing of the input is read but its length. */
    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        byte[] zeros = new byte[BLOCK];
        long left = in.length();
        BlobSink sink = ctx.sink();
        try (sink) {
            while (left > 0) {
                ctx.budget().tick();
                int n = (int) Math.min(left, zeros.length);
                sink.write(zeros, 0, n);
                left -= n;
            }
        }
        return sink.blob();
    }
}

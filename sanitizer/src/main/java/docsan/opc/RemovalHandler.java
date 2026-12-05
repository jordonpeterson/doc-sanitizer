package docsan.opc;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

/**
 * The parts the tool removes (CONTRACT 1.8, PLAN.md 2.6 "Removals", D1): VBA projects with their signatures and
 * data ({@code *}{@code /vbaProject.bin}, {@code *}{@code /vbaProjectSignature.bin}, {@code *}{@code /vbaData.xml}) and
 * custom XML ({@code customXml/*}). Matched by name exactly as CONTRACT 1.8 writes the patterns ({@code *} matches
 * any characters, {@code /} included; case counts), so nothing outside the list is ever removed. The other removable
 * parts are kept on purpose: printer settings are zeroed and thumbnails replaced by their handlers (C4), and
 * {@code calcChain.xml} holds cell references only.
 *
 * <p>A removed part's relationships part is removed with it, and relationships that point at it are dropped
 * ({@link PackagePlan}).
 */
public final class RemovalHandler implements PartHandler {
    /** A word of the report schema. */
    public static final String ID = "policy";
    /** The report's {@code parts[].reason} of a removed part: a word of the report schema. */
    public static final String REASON = "policy";

    private static final String[] SUFFIXES = {"/vbaProject.bin", "/vbaProjectSignature.bin", "/vbaData.xml"};
    private static final String CUSTOM_XML = "customXml/";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return removable(name.name());
    }

    /** Whether the member {@code name} matches a pattern this handler removes. */
    public static boolean removable(String name) {
        if (name.startsWith(CUSTOM_XML) && name.length() > CUSTOM_XML.length()) {
            return true;
        }
        for (String s : SUFFIXES) {
            if (name.endsWith(s) && name.length() > s.length()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean removes() {
        return true;
    }

    /** Never called: a removed part is not transformed. */
    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException {
        throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.NOT_IMPLEMENTED, 6);
    }
}

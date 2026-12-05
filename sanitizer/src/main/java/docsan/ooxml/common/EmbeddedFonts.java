package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.ContentTypes;
import docsan.opc.PartHandler;
import docsan.opc.PartName;

import java.util.Set;

/**
 * Embedded fonts (work item M3-7, decision D4, gate-issues/004): Word's obfuscated fonts ({@code word/fonts/*.odttf},
 * ECMA-376 Part 1, 17.8 and the font part of 15.2), PowerPoint's embedded font data ({@code ppt/fonts/*.fntdata}) and plain
 * TrueType parts. A font file cannot be scrambled: its name table holds family, vendor, copyright and URL strings in
 * readable bytes. CONTRACT 1.8 does not let the tool remove it, and keeping it would copy those strings. So the
 * document is refused with exit 6 ({@link LogCode#EMBEDDED_FONT}), never passed through and never salvaged.
 *
 * <p>Claimed by content type (the font types of ECMA-376 Part 1, 15.2, as listed in
 * {@code docsan/opc/content-types.rules}) or by the font relationship type, whatever the content type: a part a font
 * relationship points at is a font. Refused while the package is planned ({@link #accept}), before any part is
 * transformed, so the exit code does not depend on where the font stands in the package. The font table itself is a
 * WordprocessingML part ({@code docsan.ooxml.wml.WmlParts}).
 */
public final class EmbeddedFonts implements PartHandler {
    /** Content types of font parts (lower case, as {@link ContentTypes#mediaType} gives them). */
    static final Set<String> TYPES = Set.of("application/vnd.openxmlformats-officedocument.obfuscatedfont",
            "application/x-fontdata", "application/x-font-ttf");
    /** The font relationship type, transitional and strict (ECMA-376 Part 1, 15.2, the font part). */
    static final Set<String> RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/font",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/font");

    @Override
    public String id() {
        return "file";
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return TYPES.contains(ContentTypes.mediaType(contentType))
                || relationshipType != null && RELATIONSHIPS.contains(relationshipType);
    }

    @Override
    public void accept(PartName name, int index) throws SanitizeException {
        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_FONT, index);
    }

    /** Never reached: every part this handler claims is refused while the package is planned. */
    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException {
        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_FONT);
    }
}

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
 * Embedded audio and video (work item M5-3, decision D4, gate-issues/004): the media parts of a presentation (ECMA-376
 * Part 1, 15.2 Audio Part and Video Part; [MS-PPTX] the media part PowerPoint 2010 points at from a slide), or of any
 * package. CONTRACT C6 asks for "blank media or removed", but 1.8 lets the tool remove nothing outside its list, and the
 * JDK can write no blank MP3, MP4, WMA or WMV. Keeping the bytes would copy whatever the recording, its tags and its
 * container metadata hold. So, as D4 decides until the contract changes, the document is refused with exit 6
 * ({@link LogCode#EMBEDDED_MEDIA}): never passed through, never salvaged, never replaced.
 *
 * <p>Claimed by content type (every {@code audio/} and {@code video/} type {@code docsan/opc/content-types.rules}
 * lists; an unlisted one is refused before this, exit 6 {@code E0609}) or by the audio, video or media relationship
 * type (transitional, strict and [MS-PPTX]), whatever the content type: a part such a relationship points at is
 * media. Refused while the package is planned ({@link #accept}), before any part is transformed. Media linked from
 * outside the package (an external relationship) is not a part: its target goes to the placeholder host as any external
 * target does, and the poster frame of a video is an image part ({@link ImagePart}).
 */
public final class EmbeddedMedia implements PartHandler {
    /** The audio, video and media relationship types (ECMA-376 Part 1, 15.2; [MS-PPTX] 2.1, the media part). */
    static final Set<String> RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/audio",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/video",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/audio",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/video",
            "http://schemas.microsoft.com/office/2007/relationships/media");

    @Override
    public String id() {
        return "file";
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        String t = ContentTypes.mediaType(contentType);
        return t.startsWith("audio/") || t.startsWith("video/")
                || relationshipType != null && RELATIONSHIPS.contains(relationshipType);
    }

    @Override
    public void accept(PartName name, int index) throws SanitizeException {
        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_MEDIA, index);
    }

    /** Never reached: every part this handler claims is refused while the package is planned. */
    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException {
        throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.EMBEDDED_MEDIA);
    }
}

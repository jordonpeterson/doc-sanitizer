package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.report.PartRecord;
import docsan.rules.RuleLoader;
import docsan.rules.RuleVisitor;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The document-property parts (CONTRACT C4 "document properties generic", 1.8 "regenerable parts"; PLAN.md 2.6):
 * <ul>
 *   <li>{@link Core}: core properties (ECMA-376 Part 2, 11) are regenerated as a constant part: every Dublin Core
 *       and OPC property Office writes, empty, and the creation and modification dates set to {@link #DATE}.</li>
 *   <li>{@link App}: extended properties (ECMA-376 Part 1, 22.2) are regenerated as a constant part with the
 *       author-entered string properties empty (template, manager, company, hyperlink base); statistics, the
 *       application's name and version, and titles of parts are dropped.</li>
 *   <li>{@link Custom}: custom properties (ECMA-376 Part 1, 22.3 and 22.4) keep their structure and go through the
 *       rule engine ({@code docsan/rules/props.rules}): names and values scrambled, numbers and dates by their kind.</li>
 * </ul>
 * A regenerated part carries nothing of the input but the fact that it existed. Its fixed text is made of names and
 * namespace URIs the specifications define, recorded as kept. Each part's root must be the element its schema
 * defines (else exit 6, {@link LogCode#PROPERTIES_UNKNOWN_ROOT}). The rule tables know the transitional namespaces;
 * a strict part (H-3c, {@code Namespaces.strict()}) is read through them, and the regenerated extended properties of
 * a strict part are written in the strict namespaces.
 */
public final class DocumentProperties {
    /** A word of the report schema. */
    public static final String ID = "file.text";
    /** The date a regenerated part holds: the constant of the zip timestamps (CONTRACT 1.8), in W3CDTF. */
    public static final String DATE = "1980-01-01T00:00:00Z";

    static final String CORE_TYPE = "application/vnd.openxmlformats-package.core-properties+xml";
    static final String APP_TYPE = "application/vnd.openxmlformats-officedocument.extended-properties+xml";
    static final String CUSTOM_TYPE = "application/vnd.openxmlformats-officedocument.custom-properties+xml";

    static final String CP = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties";
    static final String APP = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties";
    static final String VT = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";

    /** ECMA-376 Part 2, 11 and Annex E (the core-properties schema; created and modified are {@code W3CDTF}). */
    static final String CORE_PART = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<cp:coreProperties xmlns:cp=\"" + CP + "\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
            + " xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\""
            + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
            + "<dc:title></dc:title><dc:subject></dc:subject><dc:creator></dc:creator><cp:keywords></cp:keywords>"
            + "<dc:description></dc:description><cp:lastModifiedBy></cp:lastModifiedBy>"
            + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + DATE + "</dcterms:created>"
            + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">" + DATE + "</dcterms:modified>"
            + "</cp:coreProperties>";

    /** ECMA-376 Part 1, 22.2 (shared-documentPropertiesExtended.xsd): string properties, empty. */
    static final String APP_PART = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<Properties xmlns=\"" + APP + "\" xmlns:vt=\"" + VT + "\">"
            + "<Template></Template><Manager></Manager><Company></Company><HyperlinkBase></HyperlinkBase>"
            + "</Properties>";

    /** The same part in the namespaces of ISO/IEC 29500-1:2016 strict (H-3c), for a strict extended-properties part. */
    static final String APP_PART_STRICT = APP_PART
            .replace(APP, "http://purl.oclc.org/ooxml/officeDocument/extendedProperties")
            .replace(VT, "http://purl.oclc.org/ooxml/officeDocument/docPropsVTypes");

    private DocumentProperties() {
    }

    /** Whether the root of {@code part} declares a strict namespace (H-3c). */
    static boolean strict(byte[] part, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start) {
                return c.path().namespaces().strict();
            }
        }
        return false;
    }

    /** The root element of {@code part}, read with the lossless scanner (the package already checked the part). */
    static QName root(byte[] part, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s) {
                return s.name();
            }
        }
        return null;
    }

    static void requireRoot(Blob in, HandlerContext ctx, QName expected) throws SanitizeException, IOException {
        if (!expected.equals(root(in.bytes(), ctx.budget()))) {
            int index = ctx.path().isRoot() ? 0 : ctx.path().last();
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.PROPERTIES_UNKNOWN_ROOT, index);
        }
    }

    static Blob constant(HandlerContext ctx, String part) {
        ctx.kept().keep(part);
        return Blob.of(part.getBytes(StandardCharsets.UTF_8));
    }

    /** Core properties: regenerated. */
    public static final class Core implements PartHandler {
        @Override
        public String id() {
            return ID;
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return CORE_TYPE.equals(ContentTypes.mediaType(contentType));
        }

        @Override
        public PartRecord.Action action() {
            return PartRecord.Action.REGENERATED;
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
            requireRoot(in, ctx, new QName(CP, "coreProperties"));
            return constant(ctx, CORE_PART);
        }
    }

    /** Extended (application) properties: regenerated. */
    public static final class App implements PartHandler {
        @Override
        public String id() {
            return ID;
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return APP_TYPE.equals(ContentTypes.mediaType(contentType));
        }

        @Override
        public PartRecord.Action action() {
            return PartRecord.Action.REGENERATED;
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
            requireRoot(in, ctx, new QName(APP, "Properties"));
            return constant(ctx, strict(in.bytes(), ctx.budget()) ? APP_PART_STRICT : APP_PART);
        }
    }

    /** Custom properties: by the rules of {@code props.rules}. */
    public static final class Custom implements PartHandler {
        @Override
        public String id() {
            return ID;
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return CUSTOM_TYPE.equals(ContentTypes.mediaType(contentType));
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) {
            throw new IllegalStateException("the package handler calls the plan-aware form");
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
                throws SanitizeException, IOException {
            return RuleVisitor.rewritePart(in, ctx, plan, part, RuleLoader.load("props"));
        }
    }
}

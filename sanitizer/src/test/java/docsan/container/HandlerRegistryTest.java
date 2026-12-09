package docsan.container;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.log.LogCode;
import docsan.report.ReportVocabulary;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.txt.TxtHandler;

/** M1-5: default-deny dispatch (PLAN.md 2.7). */
public class HandlerRegistryTest {

    @Test
    public void textHasItsHandler() throws Exception {
        Handler h = HandlerRegistry.standard().handlerFor(DetectedType.TXT);
        Check.isTrue(h instanceof TxtHandler, "txt handler");
        Check.eq("text", h.id(), "id");
        Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(h.id()), "id is a report word");
    }

    @Test
    public void archivesHaveTheirHandler() throws Exception {
        Handler h = HandlerRegistry.standard().handlerFor(DetectedType.ZIP);
        Check.isTrue(h instanceof ArchiveHandler, "archive handler");
        Check.eq("archive", h.id(), "id");
        for (String w : new String[] {h.id(), ArchiveHandler.FOLDER}) {
            Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(w), "a report word: " + w);
        }
        for (ArchivePlan.Omission o : ArchivePlan.Omission.values()) {
            Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(o.reason()), "reason words: " + o);
            Check.isTrue(o.reason().matches("[a-z0-9_:=.-]+"), "reason pattern: " + o);
        }
    }

    @Test
    public void typesNotBuiltYetAreInternalErrorsAtStepSix() {
        for (DetectedType t : DetectedType.values()) {
            if (t == DetectedType.TXT || t == DetectedType.HTML || t == DetectedType.ZIP || t == DetectedType.IMAGE
                    || t == DetectedType.XML || t.office() || t.refused()) {
                continue;
            }
            SanitizeException e = Check.fails(SanitizeException.class, () -> HandlerRegistry.standard().handlerFor(t),
                    t.name());
            Check.eq(ExitCode.INTERNAL_ERROR, e.code(), t + ": exit 70, never a stand-in handler");
            Check.eq(LogCode.NOT_IMPLEMENTED, e.reason(), t + ": reason");
            Check.eq(6L, e.numbers()[0], t + ": step 6");
        }
    }

    /** M6-1: HTML has its handler, and its id is a word of the report vocabulary. */
    @Test
    public void htmlHasItsHandler() throws Exception {
        Handler h = HandlerRegistry.standard().handlerFor(DetectedType.HTML);
        Check.isTrue(h instanceof docsan.html.HtmlHandler, "html handler");
        Check.eq("text", h.id(), "id");
        Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(h.id()), "id is a report word");
    }

    /** M6-4: an XML member goes to the generic XML handler (D3 b), reported with words of the schema. */
    @Test
    public void xmlGoesToTheXmlMemberHandler() throws Exception {
        Handler h = HandlerRegistry.standard().handlerFor(DetectedType.XML);
        Check.isTrue(h instanceof XmlMemberHandler, "xml member handler");
        Check.eq(docsan.report.PartRecord.Action.SCRAMBLED, h.action(), "reported scrambled");
        Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(h.id()), "a report word: " + h.id());
    }

    /** M3-4: an image member goes to the image handler, reported with words of the schema. */
    @Test
    public void imagesGoToTheImageHandler() throws Exception {
        Handler h = HandlerRegistry.standard().handlerFor(DetectedType.IMAGE);
        Check.isTrue(h instanceof docsan.image.ImageHandler, "image handler");
        Check.eq(docsan.report.PartRecord.Action.REPLACED, h.action(), "reported replaced");
        for (String w : new String[] {h.id(), docsan.ooxml.common.DocumentProperties.ID}) {
            Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(w), "a report word: " + w);
        }
    }

    /** M3-2: every Office package type goes to the package handler. */
    @Test
    public void officeTypesGoToThePackageHandler() throws Exception {
        for (DetectedType t : DetectedType.values()) {
            if (t.office()) {
                Check.isTrue(HandlerRegistry.standard().handlerFor(t) instanceof docsan.opc.OpcHandler, t.name());
            }
        }
        for (String w : new String[] {docsan.opc.OpcHandler.ID, docsan.opc.OpcHandler.CONTENT_TYPES_ID,
            docsan.opc.OpcHandler.RELATIONSHIPS_ID, docsan.opc.RemovalHandler.ID, docsan.opc.RemovalHandler.REASON,
            docsan.opc.NestedPackageHandler.ID}) {
            Check.eq(java.util.Set.of(), ReportVocabulary.unknownWords(w), "a report word: " + w);
        }
    }

    @Test
    public void refusedTypesAreNeverClaimed() {
        for (DetectedType t : new DetectedType[] {DetectedType.UNSUPPORTED, DetectedType.ENCRYPTED, DetectedType.CORRUPT}) {
            SanitizeException e = Check.fails(SanitizeException.class, () -> HandlerRegistry.standard().handlerFor(t),
                    t.name());
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), t + ": exit 6");
            Check.eq(LogCode.POLICY_UNCLAIMED, e.reason(), t + ": reason");
        }
    }
}

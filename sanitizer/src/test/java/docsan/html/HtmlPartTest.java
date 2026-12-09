package docsan.html;

import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.ReportVocabulary;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.List;
import java.util.Set;

/** M6-1: the HTML part handler claims an altChunk page by content type and relationship type together. */
public class HtmlPartTest {
    private static final String TRANSITIONAL =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/aFChunk";
    private static final String STRICT = "http://purl.oclc.org/ooxml/officeDocument/relationships/aFChunk";
    private static final String HYPERLINK =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink";

    private static PartName name(String n) throws Exception {
        return PartName.ofMember(n, 0);
    }

    @Test
    public void claimsAnAltChunkPage() throws Exception {
        HtmlPart h = new HtmlPart();
        Check.isTrue(h.claims("text/html", TRANSITIONAL, name("word/afchunk.html")), "transitional");
        Check.isTrue(h.claims("text/html", STRICT, name("word/afchunk.htm")), "strict");
        Check.isTrue(h.claims("text/html; charset=utf-8", TRANSITIONAL, name("word/a.html")), "media type parameters");
    }

    @Test
    public void doesNotClaimAnythingElse() throws Exception {
        HtmlPart h = new HtmlPart();
        Check.isFalse(h.claims("text/html", null, name("word/stray.html")), "no relationship points at it");
        Check.isFalse(h.claims("text/html", HYPERLINK, name("word/a.html")), "another relationship type");
        Check.isFalse(h.claims("text/plain", TRANSITIONAL, name("word/a.txt")), "another content type");
        Check.isFalse(h.claims("application/xhtml+xml", TRANSITIONAL, name("word/a.xhtml")), "xhtml is not claimed");
        Check.isFalse(h.claims("application/xml", TRANSITIONAL, name("word/a.html")), "the name does not decide");
    }

    @Test
    public void theStandardRegistryRoutesAnAltChunkPageToIt() throws Exception {
        Object h = PartRegistry.standard().handlerFor("text/html", List.of(TRANSITIONAL), name("word/afchunk.html"));
        Check.isTrue(h instanceof HtmlPart, "claimed");
        Check.isTrue(PartRegistry.standard().handlerFor("text/html", List.of(HYPERLINK), name("word/a.html")) == null,
                "an unrelated HTML part stays unclaimed (exit 6)");
        Check.isTrue(PartRegistry.standard().handlerFor("text/html", List.of(), name("word/a.html")) == null,
                "so does an unreferenced one");
    }

    @Test
    public void theIdIsAWordOfTheReport() {
        Check.eq(Set.of(), ReportVocabulary.unknownWords(new HtmlPart().id()), "report word");
        Check.eq(Set.of(), ReportVocabulary.unknownWords(HtmlHandler.ID), "report word");
    }
}

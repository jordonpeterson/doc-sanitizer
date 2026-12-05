package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M3-2 end to end: an Office package reaches the package handler, which refuses malformed XML in a well-formed zip
 * with exit 5 (CONTRACT 1.2, the case {@code t3/corrupt-invalid-xml.docx} means to test, gate-issues/013) and a part
 * no part handler claims with exit 6 (C2); a package inside an archive fails as a unit, and only the whole package
 * can be left out. Invented words.
 */
public class OpcRunTest {
    /** A WordprocessingML main part the M3-6 handler takes. */
    private static final String WML_DOCUMENT = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml"
            + "/2006/main\"><w:body><w:p><w:r><w:t>Quillborne</w:t></w:r></w:p></w:body></w:document>";

    @Test
    public void aMainPartInAForeignNamespaceIsAPolicyViolation() throws Exception {
        refused("a.docx", docx("<w:document xmlns:w=\"urn:x\">Quillborne</w:document>"), 6, "E0611 2");
    }

    private static byte[] docx(String document) {
        return docx(document, false);
    }

    /**
     * A package whose main part is {@code document}; with {@code unclaimed}, also a part at index 3 of a content type
     * no part handler claims (the main part itself is claimed since M3-6).
     */
    private static byte[] docx(String document, boolean unclaimed) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument"
                + ".wordprocessingml.document.main+xml\"/>"
                + (unclaimed ? "<Override PartName=\"/word/quillborne.xml\" ContentType=\"application/x-vantreck+xml\"/>" : "")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
                + "officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        z.add("word/document.xml", document);
        if (unclaimed) {
            z.add("word/quillborne.xml", "<vantreck>Quillborne</vantreck>");
        }
        return z.bytes();
    }

    private static Map<?, ?> refused(String name, byte[] bytes, int exit, String log, String... extra)
            throws Exception {
        try (Sandbox s = new Sandbox(name, bytes)) {
            Sandbox.Result r = s.run(s.args(extra));
            Check.eq(exit, r.exit(), "exit; log " + r.stderr());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.isTrue(r.stderr().startsWith("docsan: " + log), "log " + r.stderr());
            Check.isFalse(r.stderr().contains("Fatal") || r.stderr().contains("Error"), "no parser message");
            Check.eq("", r.stdout(), "stdout");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "strays, temp directory included");
            String all = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
            for (String w : List.of("quillborne", "vantreck", "oops")) {
                Check.isFalse(all.contains(w), "input word in report or log: " + w);
            }
            return (Map<?, ?>) MiniJson.parse(r.report());
        }
    }

    @Test
    public void malformedXmlInAWellFormedPackageIsCorrupt() throws Exception {
        Map<?, ?> m = refused("a.docx", docx("<w:document xmlns:w=\"urn:x\"><w:body>Quillborne</w:body><w:oops>"
                + "</w:document>"), 5, "E0512");
        Check.eq("docx", ((Map<?, ?>) m.get("input")).get("detected_type"), "detected as a docx first");
        Check.eq(null, m.get("output"), "no output");
        refused("b.docx", docx("<a>\u0001vantreck</a>"), 5, "E0514");
        refused("c.docx", docx("<?xml version=\"1.0\" encoding=\"UTF-8\"?><!DOCTYPE a><a/>"), 5, "E0513");
    }

    @Test
    public void aPackageWithAnUnclaimedPartIsAPolicyViolation() throws Exception {
        refused("a.docx", docx(WML_DOCUMENT, true), 6, "E0601 3");
    }

    @Test
    public void aPackageInAnArchiveFailsAsAUnit() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes.txt", "the quillborne and vantreck words\n");
        z.add("inner/report.docx", docx(WML_DOCUMENT, true));
        refused("bundle.zip", z.bytes(), 6, "E0601 3");
        try (Sandbox s = new Sandbox("bundle.zip", z.bytes())) {
            Sandbox.Result r = s.run(s.args("--on-member-failure", "omit"));
            Check.eq(10, r.exit(), "the whole package is left out; log " + r.stderr());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            List<?> parts = (List<?>) m.get("parts");
            Map<?, ?> pkg = (Map<?, ?>) parts.get(1);
            Check.eq("omitted", pkg.get("action"), "omitted");
            Check.eq("failure:policy", pkg.get("reason"), "reason");
            Check.isFalse(pkg.containsKey("children"), "none of its parts listed");
            Check.eq(List.of("out.zip"), TestPaths.listing(s.out), "the rest delivered");
        }
    }
}

package docsan.opc;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.rules.RuleLoader;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** A rule-driven part handler inside a real package: r:id through the plan, names unique per package, pass 3. */
public class RulesPackageTest {
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** Claims the main document part and rewrites it by the test rules. */
    static final class RulesHandler implements PartHandler {
        private final RuleSet rules;

        RulesHandler(RuleSet rules) {
            this.rules = rules;
        }

        @Override
        public String id() {
            return "text";
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return OpcKit.MAIN.equals(contentType);
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) {
            throw new IllegalStateException("the package handler calls the plan-aware form");
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
                throws SanitizeException, IOException {
            return RuleVisitor.rewritePart(in, ctx, plan, part, rules);
        }
    }

    static byte[] pkg(String body) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", OpcKit.types(OpcKit.def("rels", OpcKit.RELS_TYPE),
                OpcKit.def("xml", "application/xml"), OpcKit.over("/word/document.xml", OpcKit.MAIN)));
        z.add("_rels/.rels", OpcKit.rels(OpcKit.rel("rId1", OpcKit.T + "officeDocument", "word/document.xml")));
        z.add("word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<w:document xmlns:w=\"" + W + "\" xmlns:r=\"" + R + "\"><w:body><w:p>" + body
                + "</w:p></w:body></w:document>");
        z.add("word/_rels/document.xml.rels", OpcKit.rels(
                OpcKit.ext("rId5", OpcKit.T + "hyperlink", "https://quillborne.example.com/vantreck"),
                OpcKit.ext("rId9", OpcKit.T + "hyperlink", "https://quillborne.example.com/halvering")));
        return z.bytes();
    }

    record Run(Map<String, byte[]> members, SelfLeakCheck.Result check) {
    }

    static Run run(byte[] pkg) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            RuleSet rules = RuleLoader.withBase("sample",
                    Files.readString(TestPaths.resource("docsan/rules/sample.rules"), StandardCharsets.UTF_8));
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("rules package".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.docx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), OpcKit.options(root),
                    record, kept, files);
            OpcHandler handler = new OpcHandler(new PartRegistry(List.of(new RemovalHandler(),
                    new RulesHandler(rules))));
            byte[] out = handler.transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            return new Run(OpcKit.members(out), check);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    @Test
    public void relationshipIdsFollowThePlan() throws Exception {
        String body = "<w:hyperlink r:id=\"rId9\" w:anchor=\"Quarterly_Brisket\"><w:r><w:t>Vantreck ledger</w:t>"
                + "</w:r></w:hyperlink><w:bookmarkStart w:id=\"0\" w:name=\"Quarterly_Brisket\"/>"
                + "<w:r><w:rPr><w:rFonts w:ascii=\"Garamondish\"/><w:lang w:val=\"en-GB\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">Halvering 4417829 </w:t></w:r>";
        Run r = run(pkg(body));
        String doc = OpcKit.utf8(r.members().get("word/document.xml"));
        String rels = OpcKit.utf8(r.members().get("word/_rels/document.xml.rels"));
        Check.isTrue(rels.contains("Id=\"rId2\"") && !rels.contains("rId9"), "ids renumbered: " + rels);
        Check.isTrue(doc.contains("r:id=\"rId2\""), "the markup's r:id follows: " + doc);
        Check.isTrue(doc.contains("w:ascii=\"Garamondish\"") && doc.contains("w:val=\"en-GB\""), "kept values");
        for (String w : List.of("Vantreck", "Halvering", "Brisket", "4417829", "quillborne")) {
            Check.isFalse(doc.contains(w), "scrambled: " + w);
        }
        Check.isTrue(r.check().passed(), "pass 3 passes: kept names and values recorded, nothing else survives");
    }

    @Test
    public void strictRefusesMarkupWithNoRule() {
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> run(pkg("<w:alias w:val=\"Quillborne\"/>")), "strict");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "a known name where no rule expects it");
        SanitizeException y = Check.fails(SanitizeException.class,
                () -> run(pkg("<w:smartTag w:element=\"Quillborne\"/>")), "unknown name");
        Check.eq(ExitCode.POLICY_VIOLATION, y.code(), "exit 6");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, y.reason(), "a name the rules do not know");
    }
}

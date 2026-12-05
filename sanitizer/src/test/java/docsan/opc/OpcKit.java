package docsan.opc;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.report.PartRecord;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Hand-made packages and a package handler run as the pipeline sets it up. Every word is invented. */
final class OpcKit {
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    static final String RELS_TYPE = "application/vnd.openxmlformats-package.relationships+xml";
    static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private OpcKit() {
    }

    static String types(String... entries) {
        return "<Types xmlns=\"" + CT_NS + "\">" + String.join("", entries) + "</Types>";
    }

    static String def(String ext, String type) {
        return "<Default Extension=\"" + ext + "\" ContentType=\"" + type + "\"/>";
    }

    static String over(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    static String rels(String... rels) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<Relationships xmlns=\"" + REL_NS + "\">"
                + String.join("", rels) + "</Relationships>";
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\"/>";
    }

    static String ext(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target
                + "\" TargetMode=\"External\"/>";
    }

    /** A minimal valid document package: content types, package relationships, main part. */
    static ZipMaker minimal(String extraTypes) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", types(def("rels", RELS_TYPE), def("xml", "application/xml"),
                over("/word/document.xml", MAIN), extraTypes));
        z.add("_rels/.rels", rels(rel("rId1", T + "officeDocument", "word/document.xml")));
        z.add("word/document.xml", "<w:document xmlns:w=\"urn:x\"><w:t>Quillborne vantreck</w:t></w:document>");
        return z;
    }

    /** A part handler for tests: claims every part and copies it, so the package plumbing can be seen end to end. */
    static class Copy implements PartHandler {
        @Override
        public String id() {
            return "text";
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return true;
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) {
            return in;
        }
    }

    /** The removal handler, then {@link Copy}. */
    static PartRegistry copying() {
        return new PartRegistry(List.of(new RemovalHandler(), new Copy()));
    }

    record Run(byte[] output, PartRecord record, KeptTokens kept) {
    }

    /** Runs {@code handler} on {@code pkg} with an engine over the package's own tokens, seeded with {@code seed}. */
    static Run run(OpcHandler handler, byte[] pkg, String seed, Budget budget) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII)),
                    orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.docx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            HandlerContext ctx = HandlerRegistry.standard().root(engine, budget, options(root), record, kept, files);
            byte[] out = handler.transform(Blob.of(pkg), ctx).bytes();
            return new Run(out, record, kept);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Run run(OpcHandler handler, byte[] pkg) throws Exception {
        return run(handler, pkg, "opc seed", Budget.unlimited());
    }

    /** The exception a run of the standard package handler ends with. */
    static SanitizeException refusal(byte[] pkg) {
        return docsan.testkit.Check.fails(SanitizeException.class, () -> run(new OpcHandler(), pkg), "refused");
    }

    static Options options(Path root) {
        return new Options(root.resolve("a.docx"), root, root.resolve("r.json"), null, null, null, null, null,
                Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, Options.Strictness.STRICT, root,
                "out.docx");
    }

    /** The members of a zip, in order, name to bytes. */
    static Map<String, byte[]> members(byte[] zip) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                m.put(e.getName(), in.readAllBytes());
            }
        }
        return m;
    }

    static String utf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}

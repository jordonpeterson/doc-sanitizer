package docsan.cli;

import docsan.testkit.CfbMaker;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** M0-2: PLAN.md 2.3 steps 3 and 4 end to end. Refusals exit 3, 4 or 5 with an input block and no output. */
public class DetectionRunTest {

    static byte[] docx() {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument"
                + ".wordprocessingml.document.main+xml\"/></Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"r\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
                + "officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        z.add("word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>Quillborne vantreck</w:t></w:r></w:p></w:body></w:document>");
        return z.bytes();
    }

    /** Runs {@code argv} extras on {@code bytes} named {@code name}; checks what holds for every refusal. */
    private static Map<?, ?> refusal(String name, byte[] bytes, int exit, String type, boolean mismatch,
                                     String logPrefix, String... extra) throws Exception {
        try (Sandbox s = new Sandbox(name, bytes)) {
            Sandbox.Result r = s.run(s.args(extra));
            Check.eq(exit, r.exit(), "exit for " + name);
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema for " + name);
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Map<?, ?> in = (Map<?, ?>) m.get("input");
            Check.eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), in.get("sha256"),
                    "input hash");
            Check.eq((long) bytes.length, ((Number) in.get("bytes")).longValue(), "input bytes");
            Check.eq(type, in.get("detected_type"), "detected type of " + name);
            Check.eq(mismatch, in.get("extension_mismatch"), "mismatch of " + name);
            Check.isTrue(m.containsKey("output") && m.get("output") == null, "output null");
            Check.isTrue(r.stderr().startsWith("docsan: " + logPrefix), "log " + r.stderr());
            Check.eq("", r.stdout(), "stdout");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "strays, temp directory included");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
            String all = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(java.util.Locale.ROOT);
            for (String w : List.of("quillborne", "vantreck", "plover")) {
                Check.isFalse(all.contains(w), "input word in report or log");
            }
            return m;
        }
    }

    @Test
    public void unsupportedTypesExitThree() throws Exception {
        refusal("a.pdf", "%PDF-1.4\n%plover\n".getBytes(StandardCharsets.US_ASCII), 3, "unsupported", false, "E0303");
        refusal("a.rtf", "{\\rtf1 plover}".getBytes(StandardCharsets.US_ASCII), 3, "unsupported", false, "E0304");
        byte[] ole = new byte[600];
        System.arraycopy(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A,
            (byte) 0xE1}, 0, ole, 0, 8);
        refusal("a.doc", ole, 3, "unsupported", false, "E0302");
        refusal("a.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0}, 3, "unsupported",
                false, "E0307");
    }

    @Test
    public void encryptedExitsFour() throws Exception {
        refusal("a.docx", new CfbMaker().stream("EncryptionInfo").stream("EncryptedPackage").bytes(), 4,
                "encrypted", false, "E0401");
        byte[] word = "EncryptedPackage".getBytes(StandardCharsets.UTF_16LE);
        refusal("b.doc", new CfbMaker().stream("WordDocument").data(word).bytes(), 3, "unsupported", false, "E0302");
    }

    @Test
    public void emptyNonTextExitsFive() throws Exception {
        refusal("a.docx", new byte[0], 5, "corrupt", false, "E0501");
        byte[] cut = docx();
        refusal("b.docx", java.util.Arrays.copyOf(cut, cut.length / 2), 5, "corrupt", false, "E0502");
    }

    @Test
    public void extensionMismatchIsRefusedUnderStrict() throws Exception {
        Map<?, ?> m = refusal("notes.txt", docx(), 3, "docx", true, "E0311");
        List<?> w = (List<?>) m.get("warnings");
        Check.eq(1, w.size(), "one warning");
        Check.eq("EXTENSION_MISMATCH", ((Map<?, ?>) w.get(0)).get("code"), "warning code");
    }

    @Test
    public void extensionMismatchOnlyWarnsUnderStandard() throws Exception {
        try (Sandbox s = new Sandbox("notes.txt", docx())) {
            Sandbox.Result r = s.run(s.args("--strictness", "standard"));
            Check.eq(0, r.exit(), "goes on to the package handler (M3-2), which sanitizes the document (M3-6); log "
                    + r.stderr());
            Check.eq("", r.stderr(), "nothing logged");
            Check.eq(List.of("out.txt"), TestPaths.listing(s.out), "output named after the input's extension");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.eq("docx", ((Map<?, ?>) m.get("input")).get("detected_type"), "type");
            Check.eq(Boolean.TRUE, ((Map<?, ?>) m.get("input")).get("extension_mismatch"), "mismatch");
            Check.eq(1, ((List<?>) m.get("warnings")).size(), "warning listed");
            Check.eq(List.of(), s.strays(), "strays");
        }
    }

    /**
     * Text succeeds (M1-5); a package reaches the package handler (M3-2), whose part handlers sanitize a minimal
     * document (M3-6); the other supported types stop at step 6 until their handlers exist.
     */
    @Test
    public void supportedTypesReachTheirHandler() throws Exception {
        String[][] cases = {{"a.docx", null, "0"}, {"a.txt", "plain words\n", "0"},
            {"a.html", "<!doctype html><p>x", "70"}, {"a", "no extension at all\n", "0"}, {"empty.txt", "", "0"}};
        for (String[] c : cases) {
            byte[] bytes = c[1] == null ? docx() : c[1].getBytes(StandardCharsets.UTF_8);
            try (Sandbox s = new Sandbox(c[0], bytes)) {
                Sandbox.Result r = s.run(s.args());
                Check.eq(Integer.parseInt(c[2]), r.exit(), "exit " + c[0]);
                if (r.exit() == 70) {
                    Check.isTrue(r.stderr().startsWith("docsan: E7001 6"), "stopped at step 6: " + c[0]);
                } else if (r.exit() == 6) {
                    Check.isTrue(r.stderr().startsWith("docsan: E0601 2"), "unclaimed part 2: " + c[0]);
                } else {
                    Check.eq("", r.stderr(), "nothing logged: " + c[0]);
                }
                Map<?, ?> in = (Map<?, ?>) ((Map<?, ?>) MiniJson.parse(r.report())).get("input");
                Check.eq(Boolean.FALSE, in.get("extension_mismatch"), "no mismatch " + c[0]);
                Check.eq(List.of(), s.strays(), "strays " + c[0]);
            }
        }
    }

    /** gate-issues/006 item 3: an extension the report cannot express is refused in both modes. */
    @Test
    public void unexpressibleExtensionExitsThree() throws Exception {
        byte[] text = "plain words\n".getBytes(StandardCharsets.UTF_8);
        refusal("notes.txt~", text, 3, "txt", true, "E0312", "--strictness", "standard");
    }
}

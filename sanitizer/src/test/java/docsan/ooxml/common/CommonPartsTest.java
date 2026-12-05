package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.image.ImageFormat;
import docsan.image.ImageInfo;
import docsan.image.ImageKit;
import docsan.image.ImageProbe;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.opc.NestedPackageHandler;
import docsan.opc.OpcHandler;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.opc.RemovalHandler;
import docsan.report.PartRecord;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * M3-4 inside a package: images and the thumbnail replaced by placeholders, core and extended properties
 * regenerated, custom properties rewritten by their rules; relationships and content types follow; pass 3 passes.
 * Every word is invented.
 */
public class CommonPartsTest {
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String P = "http://schemas.openxmlformats.org/package/2006/relationships/metadata/";
    static final String MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "tessaly", "brindlemoor",
            "halvering", "orchardine", "4417829", "corvallin");

    /** The main part for these tests: written as a constant, recorded as kept; holds no word of the input. */
    static final class Main implements PartHandler {
        static final String DOC = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<document/>";

        @Override
        public String id() {
            return "text";
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return MAIN.equals(contentType);
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) {
            ctx.kept().keep(DOC);
            return Blob.of(DOC.getBytes(StandardCharsets.UTF_8));
        }
    }

    static PartRegistry registry() {
        return new PartRegistry(List.of(new RemovalHandler(), new NestedPackageHandler(), new ImagePart(),
                new DocumentProperties.Core(), new DocumentProperties.App(), new DocumentProperties.Custom(), new Main()));
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\"/>";
    }

    static final String CORE = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
            + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
            + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>Quillborne ledger</dc:title>"
            + "<dc:creator>Vantreck Halvering</dc:creator><cp:revision>4417829</cp:revision>"
            + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">2021-03-04T05:06:07Z</dcterms:created></cp:coreProperties>";
    static final String APP = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\""
            + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"
            + "<Template>Marrowpins.dotm</Template><Company>Tessaly Orchardine</Company>"
            + "<TitlesOfParts><vt:vector size=\"1\" baseType=\"lpstr\"><vt:lpstr>Brindlemoor</vt:lpstr></vt:vector>"
            + "</TitlesOfParts><HyperlinkBase>https://corvallin.example.com/</HyperlinkBase></Properties>";

    static String custom(String values) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\""
                + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">" + values
                + "</Properties>";
    }

    static final String FMTID = "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}";
    static final String CUSTOM_VALUES = "<property fmtid=\"" + FMTID + "\" pid=\"2\" name=\"Quillborne Owner\">"
            + "<vt:lpwstr>Vantreck Halvering</vt:lpwstr></property>"
            + "<property fmtid=\"" + FMTID + "\" pid=\"3\" name=\"Orchardine\"><vt:i4>4417829</vt:i4></property>"
            + "<property fmtid=\"" + FMTID + "\" pid=\"4\" name=\"Tessaly\"><vt:bool>true</vt:bool></property>"
            + "<property fmtid=\"" + FMTID + "\" pid=\"5\" name=\"Brindlemoor\">"
            + "<vt:filetime>2021-03-04T05:06:07Z</vt:filetime></property>"
            + "<property fmtid=\"" + FMTID + "\" pid=\"6\" name=\"Corvallin\"><vt:vector size=\"2\""
            + " baseType=\"lpwstr\"><vt:lpwstr>Marrowpins</vt:lpwstr><vt:lpwstr>Quillborne</vt:lpwstr></vt:vector>"
            + "</property>";

    /** A document package with properties, a thumbnail and one image; {@code customValues} null: no custom part. */
    static byte[] pkg(String customValues, String app, byte[] thumbnail, byte[] image) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"" + MAIN + "\"/>"
                + "<Override PartName=\"/docProps/core.xml\""
                + " ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\""
                + " ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
                + (customValues == null ? "" : "<Override PartName=\"/docProps/custom.xml\""
                + " ContentType=\"application/vnd.openxmlformats-officedocument.custom-properties+xml\"/>")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", T + "officeDocument", "word/document.xml")
                + rel("rId2", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties",
                "docProps/core.xml")
                + rel("rId3", T + "extended-properties", "docProps/app.xml")
                + rel("rId4", P + "thumbnail", "docProps/thumbnail.jpeg")
                + (customValues == null ? "" : rel("rId5", T + "custom-properties", "docProps/custom.xml"))
                + "</Relationships>");
        z.add("docProps/core.xml", CORE);
        z.add("docProps/app.xml", app);
        if (customValues != null) {
            z.add("docProps/custom.xml", custom(customValues));
        }
        z.add("docProps/thumbnail.jpeg", thumbnail).stored();
        z.add("word/document.xml", "<document/>");
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId7", T + "image", "media/quillborne.png") + "</Relationships>");
        z.add("word/media/quillborne.png", image);
        return z.bytes();
    }

    static byte[] standard() throws IOException {
        return pkg(CUSTOM_VALUES, APP, ImageKit.jpeg(32, 24, false, new int[] {1, 96, 96}),
                ImageKit.png(64, 48, 8, 2, false, new long[] {3780, 3780, 1}));
    }

    record Run(Map<String, byte[]> members, PartRecord record, SelfLeakCheck.Result check, KeptTokens kept) {
        String text(String name) {
            return new String(members.get(name), StandardCharsets.UTF_8);
        }
    }

    static Run run(byte[] pkg) throws Exception {
        return run(pkg, Options.Strictness.STRICT);
    }

    static Run run(byte[] pkg, Options.Strictness strictness) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("common parts".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.docx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a.docx"), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, strictness, root, "out.docx");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            byte[] out = new OpcHandler(registry()).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            return new Run(members(out), record, check, kept);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Map<String, byte[]> members(byte[] zip) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                m.put(e.getName(), in.readAllBytes());
            }
        }
        return m;
    }

    static void noWords(Run r) {
        for (Map.Entry<String, byte[]> e : r.members().entrySet()) {
            String latin = (e.getKey() + new String(e.getValue(), StandardCharsets.ISO_8859_1))
                    .toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(latin.contains(w), "word in " + e.getKey() + ": " + w);
            }
        }
    }

    @Test
    public void propertiesAndImagesEndToEnd() throws Exception {
        Run r = run(standard());
        Check.isTrue(r.check().passed(), "pass 3 passes: placeholders and regenerated parts kept, nothing else");
        noWords(r);
        Check.eq(DocumentProperties.CORE_PART, r.text("docProps/core.xml"), "core regenerated as the constant part");
        Check.eq(DocumentProperties.APP_PART, r.text("docProps/app.xml"), "app regenerated as the constant part");
        Check.isTrue(r.text("docProps/core.xml").contains(DocumentProperties.DATE), "constant date");

        String custom = r.text("docProps/custom.xml");
        Check.isTrue(custom.contains("fmtid=\"" + FMTID + "\"") && custom.contains("pid=\"6\""),
                "spec values kept: " + custom);
        Check.isTrue(custom.contains("<vt:bool>true</vt:bool>") && custom.contains("baseType=\"lpwstr\"")
                && custom.contains("size=\"2\""), "booleans and vector shape kept");
        Check.eq(count(custom(CUSTOM_VALUES), "<"), count(custom, "<"), "custom keeps its structure");
        Check.eq(custom(CUSTOM_VALUES).length(), custom.length(), "values keep their length");
        Check.isTrue(custom.matches("(?s).*<vt:i4>\\d{7}</vt:i4>.*"), "a number stays a number of 7 digits");

        String media = null;
        for (String n : r.members().keySet()) {
            if (n.startsWith("word/media/")) {
                media = n;
            }
        }
        Check.isTrue(media != null && media.endsWith(".png") && media.length() == "word/media/quillborne.png".length(),
                "an author's name scrambled by the plan, extension kept: " + r.members().keySet());
        ImageInfo png = ImageProbe.probe(r.members().get(media), false, Budget.unlimited());
        Check.eq(new ImageInfo.Png(64, 48, 8, 2, false, new ImageInfo.Dpi(96, 96)), png, "png placeholder");
        ImageInfo jpeg = ImageProbe.probe(r.members().get("docProps/thumbnail.jpeg"), false, Budget.unlimited());
        Check.eq(ImageFormat.JPEG, jpeg.format(), "thumbnail replaced in its format");
        Check.eq(32L, jpeg.pixelWidth(), "thumbnail size");
        Check.isTrue(r.text("word/_rels/document.xml.rels").contains("Target=\"" + media.substring(5) + "\""),
                "the relationship follows the rename");

        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        Check.isTrue(actions.contains("docProps/core.xml regenerated") && actions.contains("docProps/app.xml regenerated")
                && actions.contains("docProps/custom.xml scrambled") && actions.contains("docProps/thumbnail.jpeg replaced")
                && actions.contains(media + " replaced"), "report actions: " + actions);
        Check.isTrue(r.kept().count("IMAGE") == 2, "both placeholders' tokens recorded as kept");
    }

    @Test
    public void aSeededRunIsRepeatable() throws Exception {
        byte[] in = standard();
        Run a = run(in);
        Run b = run(in);
        Check.eq(a.members().keySet(), b.members().keySet(), "names");
        for (String n : a.members().keySet()) {
            Check.isTrue(java.util.Arrays.equals(a.members().get(n), b.members().get(n)), "bytes of " + n);
        }
    }

    @Test
    public void imageMetadataDecodedAsTextIsKeptOutOfTheOutput() throws Exception {
        // A JPEG the JDK writes shares its standard tables with the placeholder: pass 3 must not call those leaks,
        // and the planted comment and Exif words must still be gone.
        byte[] in = pkg(null, APP, ImageKit.jpeg(48, 32, true, null), ImageKit.png(5, 5, 4, 3, true, null));
        Run r = run(in);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        noWords(r);
    }

    @Test
    public void unsupportedCustomValuesAreRefusedNotGuessed() throws Exception {
        String error = "<property fmtid=\"" + FMTID + "\" pid=\"2\" name=\"Quillborne\"><vt:error>0x80004005"
                + "</vt:error></property>";
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> run(pkg(error, APP, ImageKit.jpeg(8, 8, false, null), ImageKit.png(2, 2, 8, 0, false, null))),
                "error value");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "an element with no rule: exit 6");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "reason");

        String blob = "<property fmtid=\"" + FMTID + "\" pid=\"2\" name=\"Quillborne\"><vt:blob>UXVpbGxib3JuZQ=="
                + "</vt:blob></property>";
        x = Check.fails(SanitizeException.class,
                () -> run(pkg(blob, APP, ImageKit.jpeg(8, 8, false, null), ImageKit.png(2, 2, 8, 0, false, null))),
                "base64 value");
        Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "BASE64 is not built: exit 70, never scrambled as text");
        Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "reason");

        String odd = "<property fmtid=\"{01234567-89AB-CDEF-0123-456789ABCDEF}\" pid=\"4417829\" name=\"Q\">"
                + "<vt:lpwstr>Vantreck</vt:lpwstr></property>";
        Run r = run(pkg(odd, APP, ImageKit.jpeg(8, 8, false, null), ImageKit.png(2, 2, 8, 0, false, null)));
        String c = r.text("docProps/custom.xml");
        Check.isFalse(c.contains("01234567-89AB") || c.contains("4417829"), "values outside their keep rule are"
                + " scrambled: " + c);
        Check.isTrue(r.check().passed(), "pass 3 passes");
    }

    @Test
    public void propertyPartsWithAnotherRootAreRefused() {
        String wrong = "<?xml version=\"1.0\"?><Properties xmlns=\"urn:quillborne\"><Company>Vantreck</Company>"
                + "</Properties>";
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> run(pkg(null, wrong, ImageKit.jpeg(8, 8, false, null), ImageKit.png(2, 2, 8, 0, false, null))),
                "app root");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        Check.eq(LogCode.PROPERTIES_UNKNOWN_ROOT, x.reason(), "reason");
    }

    @Test
    public void imagesThatCannotBeReplacedFailTheDocument() {
        SanitizeException x = Check.fails(SanitizeException.class, () -> run(pkg(null, APP,
                ImageKit.jpegFrame(8, 4), ImageKit.png(2, 2, 8, 0, false, null))), "cmyk thumbnail");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        byte[] png = ImageKit.png(2, 2, 8, 0, false, null);
        x = Check.fails(SanitizeException.class, () -> run(pkg(null, APP, ImageKit.jpeg(8, 8, false, null),
                java.util.Arrays.copyOf(png, png.length - 5))), "cut image");
        Check.eq(ExitCode.CORRUPT_INPUT, x.code(), "exit 5");
    }

    @Test
    public void theStandardRegistryClaimsTheseParts() throws Exception {
        PartRegistry r = PartRegistry.standard();
        PartName n = PartName.ofMember("word/media/a.bin", 0);
        Check.isTrue(r.handlerFor("image/png", List.of(T + "image"), n) instanceof ImagePart, "png");
        Check.isTrue(r.handlerFor("image/svg+xml", List.of(), n) instanceof ImagePart, "svg");
        Check.isTrue(r.handlerFor("image/jpeg", List.of(P + "thumbnail"), n) instanceof ImagePart, "thumbnail");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-package.core-properties+xml", List.of(), n)
                instanceof DocumentProperties.Core, "core");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.extended-properties+xml", List.of(),
                n) instanceof DocumentProperties.App, "app");
        Check.isTrue(r.handlerFor("application/vnd.openxmlformats-officedocument.custom-properties+xml", List.of(),
                n) instanceof DocumentProperties.Custom, "custom");
        Check.eq(null, r.handlerFor("image/vnd.ms-photo", List.of(T + "image"), n), "no placeholder: unclaimed");
    }

    static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) {
            n++;
        }
        return n;
    }
}

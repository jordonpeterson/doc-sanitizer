package docsan.opc;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;
import docsan.text.Units;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static docsan.opc.OpcKit.T;
import static docsan.opc.OpcKit.def;
import static docsan.opc.OpcKit.over;
import static docsan.opc.OpcKit.rel;
import static docsan.opc.OpcKit.rels;
import static docsan.opc.OpcKit.types;
import static docsan.opc.OpcKit.utf8;

/**
 * Review M3-2-a: names are matched and written as readers match them (textually), the package layer keeps nothing
 * that can carry content (extensions, digit runs, unlisted types), and everything it writes itself is kept on purpose
 * so a clean package passes the self-check. Invented words.
 */
public class OpcPlumbingTest {
    private static final String PNG = "\u0089PNG\r\n\u001a\n";

    private static ZipMaker withImage(String member, String target, String extraTypes) {
        ZipMaker z = OpcKit.minimal(def("png", "image/png") + extraTypes);
        z.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "image", target)));
        z.add(member, PNG + "pixels").stored();
        return z;
    }

    private static Map<String, byte[]> run(ZipMaker z) throws Exception {
        return OpcKit.members(OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()).output());
    }

    /** The Target of each relationship of {@code xml}. */
    private static List<String> targets(byte[] xml) throws SanitizeException {
        List<String> l = new ArrayList<>();
        for (XmlToken t : XmlScanner.scan(xml)) {
            if (t instanceof XmlToken.Start s && s.name().getLocalPart().equals("Relationship")) {
                for (XmlToken.Attr a : s.attributes()) {
                    if (a.name().getLocalPart().equals("Target")) {
                        l.add(a.value());
                    }
                }
            }
        }
        return l;
    }

    private static String media(Map<String, byte[]> out) {
        for (String n : out.keySet()) {
            if (n.startsWith("word/media/")) {
                return n;
            }
        }
        throw new AssertionError("no media member: " + out.keySet());
    }

    // ---- 1. names are matched and written textually ------------------------------------------------------------

    @Test
    public void escapedMemberNamesKeepTheirEscapesAndTargetsMatchThemTextually() throws Exception {
        Map<String, byte[]> out = run(withImage("word/media/Quillborne%20vantreck.png",
                "media/Quillborne%20vantreck.png", over("/word/media/Quillborne%20vantreck.png", "image/png")));
        String m = media(out);
        Check.isTrue(m.matches("word/media/[A-Z][a-z]{9}%20[a-z]{8}\\.png"), "escape kept as a triple: " + m);
        Check.eq(List.of(m.substring("word/".length())), targets(out.get("word/_rels/document.xml.rels")),
                "the target is the member name, character for character");
        Check.isTrue(utf8(out.get("[Content_Types].xml")).contains("PartName=\"/" + m + "\""),
                "the override is the member name, character for character");
    }

    @Test
    public void literalSpacesStayLiteralInMembersTargetsAndOverrides() throws Exception {
        Map<String, byte[]> out = run(withImage("word/media/Quillborne vantreck.png",
                "media/Quillborne vantreck.png", over("/word/media/Quillborne vantreck.png", "image/png")));
        String m = media(out);
        Check.isTrue(m.matches("word/media/[A-Z][a-z]{9} [a-z]{8}\\.png"), "space kept: " + m);
        Check.eq(List.of(m.substring("word/".length())), targets(out.get("word/_rels/document.xml.rels")),
                "target written as the member name");
        Check.isTrue(utf8(out.get("[Content_Types].xml")).contains("PartName=\"/" + m + "\""), "override as written");
    }

    @Test
    public void anEscapedTargetFindsALiteralMemberOnlyAsAFallbackAndIsWrittenLiterally() throws Exception {
        Map<String, byte[]> out = run(withImage("word/media/Quillborne vantreck.png",
                "media/Quillborne%20vantreck.png", ""));
        String m = media(out);
        Check.eq(List.of(m.substring("word/".length())), targets(out.get("word/_rels/document.xml.rels")),
                "repaired to the member's own characters");
    }

    @Test
    public void aPercentSignIsNotAnEscapeUnlessItIsOne() throws Exception {
        Map<String, byte[]> out = run(withImage("word/media/Quill%born.png", "media/Quill%born.png", ""));
        String m = media(out);
        Check.isTrue(m.matches("word/media/[A-Z][a-z]{4}%[a-z]{4}\\.png"), "literal percent kept: " + m);
        Check.eq(List.of(m.substring("word/".length())), targets(out.get("word/_rels/document.xml.rels")), "target");
    }

    // ---- 2a. extensions --------------------------------------------------------------------------------------------

    @Test
    public void anExtensionNotListedForTheContentTypeIsReplacedAndTheTypesFollow() throws Exception {
        ZipMaker z = OpcKit.minimal(def("Quintessa", "image/png"));
        z.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "image", "media/image1.Quintessa")));
        z.add("word/media/image1.Quintessa", PNG + "pixels").stored();
        Map<String, byte[]> out = run(z);
        Check.eq("word/media/image1.png", media(out), "the conventional extension of image/png");
        String ct = utf8(out.get("[Content_Types].xml"));
        Check.isTrue(ct.contains("<Default Extension=\"png\" ContentType=\"image/png\"/>"), "a default for it: " + ct);
        for (byte[] b : out.values()) {
            Check.isFalse(utf8(b).toLowerCase(Locale.ROOT).contains("quintessa"), "extension gone everywhere");
        }
        for (String n : out.keySet()) {
            Check.isFalse(n.toLowerCase(Locale.ROOT).contains("quintessa"), "gone from names");
        }
    }

    @Test
    public void aReplacedExtensionThatClashesWithADefaultGetsAnOverride() throws Exception {
        String styles = "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml";
        ZipMaker z = OpcKit.minimal(def("Quintessa", styles));
        z.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "styles", "styles.Quintessa"),
                rel("rId2", T + "customXml", "notes.xml")));
        z.add("word/styles.Quintessa", "<s/>");
        z.add("word/notes.xml", "<n/>");
        Map<String, byte[]> out = run(z);
        Check.isTrue(out.containsKey("word/styles.xml"), "conventional extension: " + out.keySet());
        String ct = utf8(out.get("[Content_Types].xml"));
        Check.isTrue(ct.contains("<Default Extension=\"xml\" ContentType=\"application/xml\"/>"), "the input default");
        Check.isTrue(ct.contains("<Override PartName=\"/word/styles.xml\" ContentType=\"" + styles + "\"/>"),
                "an override keeps the part's type: " + ct);
        Check.isFalse(ct.contains("Quintessa"), "unused default dropped");
    }

    @Test
    public void everyListedTypeHasAConventionalExtensionAndUnlistedTypesAreRefused() throws Exception {
        ZipMaker z = OpcKit.minimal(def("Quintessa", "application/vnd.openxmlformats-officedocument.oleObject"));
        z.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "oleObject", "embeddings/oleObject1.Quintessa")));
        z.add("word/embeddings/oleObject1.Quintessa", "ole");
        Check.isTrue(run(z).containsKey("word/embeddings/oleObject1.bin"), "bin for an OLE object");
        ZipMaker y = OpcKit.minimal(def("Quintessa", "audio/x-quintessa"));
        y.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "audio", "media/a.Quintessa")));
        y.add("word/media/a.Quintessa", "sound");
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> OpcKit.run(new OpcHandler(OpcKit.copying()), y.bytes()), "refused");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6");
        Check.eq(LogCode.OPC_CONTENT_TYPE_UNKNOWN, e.reason(), "an unlisted type");
        Check.eq(4L, e.numbers()[0], "its index");
    }

    // ---- 2b. digit runs ------------------------------------------------------------------------------------------

    @Test
    public void relationshipIdsAndOrdinalsAreRenumbered() throws Exception {
        ZipMaker z = OpcKit.minimal(def("png", "image/png"));
        z.add("word/_rels/document.xml.rels", rels(rel("rId555123456", T + "image", "media/image20251231987.png"),
                rel("rId7", T + "image", "media/image3.png"), rel("Quintessa9", T + "styles", "styles.xml")));
        z.add("word/media/image20251231987.png", PNG).stored();
        z.add("word/media/image3.png", PNG).stored();
        z.add("word/styles.xml", "<s/>");
        OpcKit.Run r = OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes());
        Map<String, byte[]> out = OpcKit.members(r.output());
        Check.isTrue(out.containsKey("word/media/image1.png") && out.containsKey("word/media/image2.png"),
                "ordinals sequential per stem: " + out.keySet());
        String rs = utf8(out.get("word/_rels/document.xml.rels"));
        Check.isTrue(rs.contains("Id=\"rId1\"") && rs.contains("Id=\"rId2\"") && rs.contains("Id=\"rId3\""),
                "ids sequential: " + rs);
        for (Map.Entry<String, byte[]> e : out.entrySet()) {
            Check.isFalse(Pattern.compile("[0-9]{6,}").matcher(e.getKey() + utf8(e.getValue())).find(),
                    "no 6+ digit run left in " + e.getKey());
        }
    }

    @Test
    public void partHandlersMapRelationshipIdsThroughThePlan() throws Exception {
        ZipMaker z = OpcKit.minimal("");
        z.add("word/_rels/document.xml.rels", rels(rel("rId555123456", T + "styles", "styles.xml"),
                rel("Quintessa", T + "customXml", "../customXml/item1.xml"), rel("rId9", T + "settings", "s.xml")));
        z.add("word/styles.xml", "<s/>");
        z.add("word/s.xml", "<s/>");
        z.add("customXml/item1.xml", "<c/>");
        String[] seen = new String[3];
        PartHandler probe = new OpcKit.Copy() {
            @Override
            public docsan.core.Blob transform(docsan.core.Blob in, docsan.container.HandlerContext ctx,
                                              PackagePlan plan, PartName part) {
                if (part.name().equals("word/document.xml")) {
                    PartName doc = PartName.trusted("word/document.xml");
                    seen[0] = plan.relationshipId(doc, "rId555123456");
                    seen[1] = plan.relationshipId(doc, "Quintessa");
                    seen[2] = plan.relationshipId(doc, "rId9");
                }
                return in;
            }
        };
        OpcKit.run(new OpcHandler(new PartRegistry(List.of(new RemovalHandler(), probe))), z.bytes());
        Check.eq("rId1", seen[0], "renumbered");
        Check.eq(null, seen[1], "dropped with the removed part");
        Check.eq("rId2", seen[2], "numbered among those that stay");
    }

    // ---- 3. exact lists, and the plumbing is kept on purpose ---------------------------------------------------------

    @Test
    public void relationshipTypesMustBeListedExactly() {
        ZipMaker z = OpcKit.minimal("");
        z.add("word/_rels/document.xml.rels", rels(OpcKit.ext("rId1",
                "http://schemas.microsoft.com/office/QuintessaMarlowbrook/Fennimore", "https://x.example/")));
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()), "refused");
        Check.eq(LogCode.OPC_RELATIONSHIP_TYPE_UNKNOWN, e.reason(), "a type under a known host is not enough");
        Check.isFalse(PartNames.knownType("http://schemas.microsoft.com/office/2099/relationships/later"),
                "no prefix match");
        Check.isTrue(PartNames.knownType(T + "styles"), "a listed type");
    }

    /** Review M3-2-a2: the core-properties type of ECMA-376 1st edition, which LibreOffice writes, is accepted. */
    @Test
    public void firstEditionCorePropertiesTypeIsAccepted() throws Exception {
        String first = "http://schemas.openxmlformats.org/officedocument/2006/relationships/metadata/core-properties";
        Check.isTrue(PartNames.knownType(first), "listed");
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", types(def("rels", OpcKit.RELS_TYPE), def("xml", "application/xml"),
                over("/word/document.xml", OpcKit.MAIN),
                over("/docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml")));
        z.add("_rels/.rels", rels(rel("rId1", T + "officeDocument", "word/document.xml"),
                rel("rId2", first, "docProps/core.xml")));
        z.add("word/document.xml", "<w:document xmlns:w=\"urn:x\"/>");
        z.add("docProps/core.xml", "<cp:coreProperties xmlns:cp=\"urn:c\"/>");
        Map<String, byte[]> out = run(z);
        Check.isTrue(out.containsKey("docProps/core.xml"), "conventional name kept: " + out.keySet());
        Check.isTrue(utf8(out.get("_rels/.rels")).contains(first), "type written as it is");
    }

    @Test
    public void contentTypesMustBeListedExactlyWithoutParameters() {
        for (String type : new String[] {"image/png; name=QuintessaMarlowbrook", "image/x-quintessa",
            "application/vnd.openxmlformats-officedocument.quintessa"}) {
            ZipMaker z = withImage("word/media/image1.png", "media/image1.png", over("/word/media/image1.png", type));
            SanitizeException e = Check.fails(SanitizeException.class,
                    () -> OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()), type);
            Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6: " + type);
            Check.eq(LogCode.OPC_CONTENT_TYPE_UNKNOWN, e.reason(), "reason: " + type);
        }
    }

    @Test
    public void everythingThePackageLayerWritesIsKeptOnPurpose() throws Exception {
        ZipMaker z = OpcKit.minimal(def("png", "image/png"));
        z.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "image", "media/image1.png"),
                OpcKit.ext("rId2", T + "hyperlink", "https://quillborne.example/vantreck")));
        z.add("word/media/image1.png", PNG).stored();
        OpcKit.Run r = OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes());
        Map<String, byte[]> out = OpcKit.members(r.output());
        java.util.Set<String> input = new java.util.HashSet<>();
        for (Map.Entry<String, byte[]> e : OpcKit.members(z.bytes()).entrySet()) {
            input.addAll(Units.tokens(e.getKey() + " " + utf8(e.getValue())));
        }
        int checked = 0;
        for (String n : List.of("[Content_Types].xml", "_rels/.rels", "word/_rels/document.xml.rels")) {
            for (String t : Units.tokens(n + " " + utf8(out.get(n)))) {
                if (input.contains(t)) {
                    checked++;
                    Check.isTrue(r.kept().test(t), "input token the package layer wrote is kept: " + t + " in " + n);
                }
            }
        }
        for (String n : out.keySet()) {
            for (String t : Units.tokens(n)) {
                Check.isTrue(r.kept().test(t) || !input.contains(t), "name token kept or new: " + t);
            }
        }
        Check.isTrue(checked > 20, "the plumbing was checked: " + checked);
        Check.isFalse(r.kept().test("quillborne") || r.kept().test("vantreck"), "content never kept");
    }
}

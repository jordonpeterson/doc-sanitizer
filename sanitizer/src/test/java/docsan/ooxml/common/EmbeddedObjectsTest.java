package docsan.ooxml.common;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.testkit.CfbMaker;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Placeholders for embedded objects that are not Office packages (H-1d): the compound file the tool writes is a valid
 * [MS-CFB] version 3 file holding exactly {@code \1Ole} and {@code \1CompObj} as [MS-OLEDS] defines them, naming a
 * class from the closed table or the Package class; the PDF is a valid one-page file; a hand-made presentation with an
 * OLE object, a legacy document, a PDF behind an embedded-package relationship and a PDF picture goes through the
 * standard registry in strict mode with every planted word gone, every part kept under its relationship and content
 * type, and pass 3 passing. Every word is invented.
 */
public class EmbeddedObjectsTest {
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String OLE_TYPE = "application/vnd.openxmlformats-officedocument.oleObject";
    static final List<String> WORDS = List.of("quorrelby", "vantage", "lindqvarn", "tessmoor", "harrowfield",
            "brimsley", "ostergaard", "plumtree", "4815162342");

    // ---- a reader for what the tests check, written from [MS-CFB] separately from the writer -------------------------

    /** The streams of a version 3 compound file, by name, read through the FAT and the mini FAT. */
    static Map<String, byte[]> streams(byte[] f) {
        ByteBuffer b = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);
        Check.eq(0x3E, (int) b.getShort(0x18), "minor version");
        Check.eq(3, (int) b.getShort(0x1A), "major version");
        Check.eq((short) 0xFFFE, b.getShort(0x1C), "byte order");
        Check.eq(9, (int) b.getShort(0x1E), "512-byte sectors");
        Check.eq(6, (int) b.getShort(0x20), "64-byte mini sectors");
        Check.eq(0, b.getInt(0x28), "no directory sector count in version 3");
        Check.eq(0x1000, b.getInt(0x38), "cutoff");
        Check.eq(0, (f.length - 512) % 512, "whole sectors");
        int nFat = b.getInt(0x2C);
        List<Integer> fat = new ArrayList<>();
        for (int i = 0; i < nFat; i++) {
            int s = b.getInt(0x4C + 4 * i);
            for (int k = 0; k < 128; k++) {
                fat.add(b.getInt((s + 1) * 512 + 4 * k));
            }
        }
        for (int i = nFat; i < 109; i++) {
            Check.eq(-1, b.getInt(0x4C + 4 * i), "unused DIFAT entry");
        }
        byte[] dir = chain(f, fat, b.getInt(0x30));
        byte[] miniFatBytes = chain(f, fat, b.getInt(0x3C));
        ByteBuffer mf = ByteBuffer.wrap(miniFatBytes).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
        Check.eq(5, (int) dir[0x42], "root entry first");
        byte[] mini = chain(f, fat, d.getInt(0x74));
        Map<String, byte[]> out = new LinkedHashMap<>();
        out.put("", Arrays.copyOfRange(dir, 0x50, 0x60));                 // the root's CLSID
        // walk the tree from the root's child
        List<Integer> todo = new ArrayList<>(List.of(d.getInt(0x4C)));
        while (!todo.isEmpty()) {
            int id = todo.remove(todo.size() - 1);
            if (id == -1) {
                continue;
            }
            int at = id * 128;
            int nl = d.getShort(at + 0x40);
            String name = new String(dir, at, nl - 2, StandardCharsets.UTF_16LE);
            Check.eq(2, (int) dir[at + 0x42], "a stream: " + name);
            int size = d.getInt(at + 0x78);
            Check.isTrue(size < 0x1000, "in the mini stream");
            byte[] data = new byte[size];
            int s = d.getInt(at + 0x74);
            for (int got = 0; got < size; got += 64) {
                Check.isTrue(s >= 0, "chain long enough for " + name);
                System.arraycopy(mini, s * 64, data, got, Math.min(64, size - got));
                s = mf.getInt(4 * s);
            }
            Check.eq(-2, s, "chain ends where the stream does: " + name);
            Check.isTrue(out.put(name, data) == null, "unique " + name);
            todo.add(d.getInt(at + 0x44));
            todo.add(d.getInt(at + 0x48));
            Check.eq(-1, d.getInt(at + 0x4C), "a stream has no child");
        }
        return out;
    }

    private static byte[] chain(byte[] f, List<Integer> fat, int s) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int n = 0; s >= 0; n++) {
            Check.isTrue(n < 64, "chain too long");
            o.write(f, (s + 1) * 512, 512);
            s = fat.get(s);
        }
        Check.eq(-2, s, "end of chain");
        return o.toByteArray();
    }

    // ---- the compound file -----------------------------------------------------------------------------------------

    @Test
    public void theCompoundFileHoldsOnlyTheTwoObjectStreams() {
        for (OlePlaceholder.Clazz c : OlePlaceholder.CLASSES) {
            byte[] f = OlePlaceholder.write(c);
            Check.eq(2560, f.length, "five sectors");
            Check.isTrue(OlePlaceholder.isCompoundFile(f), "signature");
            Map<String, byte[]> s = streams(f);
            Check.eq(List.of("", "\u0001CompObj", "\u0001Ole"), new ArrayList<>(s.keySet()), "streams");
            Check.eq(HexFormat.of().formatHex(c.clsidBytes()), HexFormat.of().formatHex(s.get("")), "root CLSID");
            Check.eq("0100000200000000000000000000000000000000", HexFormat.of().formatHex(s.get("\u0001Ole")),
                    "OLEStream of an embedded object");
            byte[] co = s.get("\u0001CompObj");
            Check.eq("0100feff030a0000ffffffff", HexFormat.of().formatHex(co, 0, 12), "CompObjHeader");
            Check.eq(HexFormat.of().formatHex(c.clsidBytes()), HexFormat.of().formatHex(co, 12, 28), "its CLSID");
            ByteBuffer b = ByteBuffer.wrap(co).order(ByteOrder.LITTLE_ENDIAN);
            int n = b.getInt(28);
            Check.eq(c.progId() + "\u0000", new String(co, 32, n, StandardCharsets.US_ASCII), "AnsiUserType");
            Check.eq(0, b.getInt(32 + n), "no clipboard format");
            Check.eq(n, b.getInt(36 + n), "Reserved1 length");
            Check.eq(c.progId() + "\u0000", new String(co, 40 + n, n, StandardCharsets.US_ASCII), "the ProgID");
            Check.eq(0x71B239F4, b.getInt(40 + 2 * n), "Unicode marker");
            Check.eq(co.length, 56 + 2 * n, "three empty Unicode fields end it");
            Check.isTrue(Arrays.equals(f, OlePlaceholder.write(c)), "deterministic");
        }
        Check.eq("0c00030000000000c000000000000046", HexFormat.of().formatHex(OlePlaceholder.PACKAGE.clsidBytes()),
                "the GUID packet's byte order");
    }

    /** {@code vocab ole.progid} of vml.rules, read here independently of the rule loader. */
    static List<String> progIds() throws IOException {
        try (InputStream in = EmbeddedObjectsTest.class.getResourceAsStream("/docsan/rules/vml.rules")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("vocab ole.progid ")) {
                    return List.of(line.substring("vocab ole.progid ".length()).strip().split("\\s+"));
                }
            }
        }
        throw new AssertionError("no ole.progid");
    }

    @Test
    public void everyNamedClassIsOnTheProgIdList() throws IOException {
        List<String> list = progIds();
        java.util.Set<String> clsids = new java.util.HashSet<>();
        for (OlePlaceholder.Clazz c : OlePlaceholder.CLASSES) {
            Check.isTrue(list.contains(c.progId()), "on ole.progid: " + c.progId());
            Check.isTrue(clsids.add(c.clsid()), "one class per CLSID: " + c.clsid());
        }
        Check.isTrue(OlePlaceholder.CLASSES.contains(OlePlaceholder.PACKAGE), "Package is one of them");
    }

    /** A compound file whose root entry carries {@code clsid} (as stored), with invented words in its data. */
    static byte[] object(byte[] clsid) {
        byte[] f = new CfbMaker().stream("\u0001CompObj").stream("Quorrelby Native")
                .data("Lindqvarn Tessmoor 4815162342 harrowfield".getBytes(StandardCharsets.US_ASCII)).bytes();
        System.arraycopy(clsid, 0, f, (1 + 1) * 512 + 0x50, 16);   // CfbMaker: one FAT sector, then the directory
        return f;
    }

    @Test
    public void theClassIsReadFromTheRootEntryOnly() throws IOException {
        for (OlePlaceholder.Clazz c : OlePlaceholder.CLASSES) {
            Check.eq(c, OlePlaceholder.classOf(Blob.of(object(c.clsidBytes()))), "class " + c.progId());
        }
        Check.eq(OlePlaceholder.PACKAGE, OlePlaceholder.classOf(Blob.of(object(new byte[16]))), "a null CLSID");
        byte[] other = HexFormat.of().parseHex("0123456789abcdef0123456789abcdef");
        Check.eq(OlePlaceholder.PACKAGE, OlePlaceholder.classOf(Blob.of(object(other))), "an unlisted class");
        byte[] broken = object(OlePlaceholder.CLASSES.get(1).clsidBytes());
        broken[0x30] = 99;                                           // the directory beyond the file
        Check.eq(OlePlaceholder.PACKAGE, OlePlaceholder.classOf(Blob.of(broken)), "an unreadable directory");
        byte[] notRoot = object(OlePlaceholder.CLASSES.get(1).clsidBytes());
        notRoot[2 * 512 + 0x42] = 1;
        Check.eq(OlePlaceholder.PACKAGE, OlePlaceholder.classOf(Blob.of(notRoot)), "no root entry");
        Check.eq(OlePlaceholder.PACKAGE, OlePlaceholder.classOf(Blob.of(Arrays.copyOf(object(new byte[16]), 300))),
                "a short file");
    }

    // ---- the PDF ---------------------------------------------------------------------------------------------------

    @Test
    public void thePdfIsOneBlankPageWithAValidCrossReferenceTable() {
        byte[] p = PdfPlaceholder.bytes();
        String s = new String(p, StandardCharsets.US_ASCII);
        Check.isTrue(PdfPlaceholder.isPdf(p) && s.startsWith("%PDF-1.4\n"), "header");
        Check.isTrue(s.endsWith("%%EOF\n"), "end");
        int xref = Integer.parseInt(s.substring(s.indexOf("startxref\n") + 10, s.indexOf("\n%%EOF")));
        Check.isTrue(s.startsWith("xref\n0 4\n", xref), "startxref points at the table");
        String table = s.substring(xref + 9, s.indexOf("trailer"));
        Check.eq(80, table.length(), "four entries of 20 bytes");
        Check.eq("0000000000 65535 f \n", table.substring(0, 20), "the free head");
        for (int i = 1; i < 4; i++) {
            int off = Integer.parseInt(table.substring(20 * i, 20 * i + 10));
            Check.isTrue(s.startsWith(i + " 0 obj\n", off), "object " + i + " at its offset");
        }
        Check.isTrue(s.contains("/Count 1") && s.contains("/Type/Page/") && !s.contains("/Contents"), "a blank page");
        Check.isTrue(Arrays.equals(p, PdfPlaceholder.bytes()), "constant");
    }

    // ---- claims ----------------------------------------------------------------------------------------------------

    @Test
    public void claimsOnlyListedTypesBehindObjectRelationships() throws Exception {
        EmbeddedObjects h = new EmbeddedObjects();
        PartName n = PartName.ofMember("ppt/embeddings/a.bin", 0);
        for (String t : List.of(OLE_TYPE, "application/msword", "application/vnd.ms-excel",
                "application/vnd.ms-powerpoint", "application/octet-stream", "application/pdf")) {
            Check.isTrue(h.claims(t, T + "oleObject", n), "OLE object: " + t);
            Check.isTrue(h.claims(t, T + "package", n), "embedded package: " + t);
            Check.isTrue(h.claims(t, "http://purl.oclc.org/ooxml/officeDocument/relationships/oleObject", n),
                    "strict: " + t);
            Check.isFalse(h.claims(t, null, n), "no relationship: " + t);
            Check.isFalse(h.claims(t, T + "control", n), "another relationship: " + t);
        }
        Check.isTrue(h.claims("application/pdf", T + "image", n), "a PDF picture");
        Check.isFalse(h.claims("application/octet-stream", T + "image", n), "only a PDF behind an image relationship");
        Check.isFalse(h.claims("application/zip", T + "oleObject", n), "an unlisted type");
        Check.isFalse(h.claims("application/vnd.ms-office.activeX", T + "oleObject", n), "ActiveX");
        Check.isFalse(h.claims("application/x-msdownload", T + "package", n), "an executable");
        Check.eq(PartRecord.Action.REPLACED, h.action(), "replaced");
        Check.eq("file", h.id(), "handler id");
        // The registry asks the nested-package handler first: an Office package stays recursive.
        Check.isFalse(PartRegistry.standard().handlerFor(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", List.of(T + "package"), n)
                instanceof EmbeddedObjects, "Office packages are not placeholders");
        Check.isTrue(PartRegistry.standard().handlerFor("image/jpg", List.of(T + "image"), n) instanceof ImagePart,
                "image/jpg is an image");
    }

    // ---- a presentation --------------------------------------------------------------------------------------------

        static final String A = ChartPartsTest.A;

    static String oleFrame(int id, String rid, String progId) {
        return "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"" + id + "\" name=\"Object " + id + "\"/>"
                + "<p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x=\"0\" y=\"0\"/>"
                + "<a:ext cx=\"914400\" cy=\"457200\"/></p:xfrm><a:graphic><a:graphicData "
                + "uri=\"http://schemas.openxmlformats.org/presentationml/2006/ole\"><p:oleObj name=\"Brimsley\" "
                + "r:id=\"" + rid + "\" imgW=\"914400\" imgH=\"457200\" progId=\"" + progId + "\"><p:embed/></p:oleObj>"
                + "</a:graphicData></a:graphic></p:graphicFrame>";
    }

    static final String PDF_PIC = "<p:pic><p:nvPicPr><p:cNvPr id=\"9\" name=\"Picture 9\"/><p:cNvPicPr/><p:nvPr/>"
            + "</p:nvPicPr><p:blipFill><a:blip r:embed=\"rId8\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>"
            + "<p:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"914400\" cy=\"914400\"/></a:xfrm>"
            + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>";

    static byte[] pdf(String words) {
        return ("%PDF-1.7\n1 0 obj\n<</Type/Catalog/Pages 2 0 R/Author(" + words + ")>>\nendobj\n%%EOF\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] deck(byte[] ole, byte[] doc, byte[] pdfObject, byte[] pdfPicture) {
        String rels = ChartPartsTest.rel("rId3", "oleObject", "../embeddings/oleObject1.bin")
                + ChartPartsTest.rel("rId4", "oleObject", "../embeddings/Vantage_Ostergaard1.doc")
                + ChartPartsTest.rel("rId5", "package", "../embeddings/Plumtree.pdf")
                + ChartPartsTest.rel("rId8", "image", "../media/image1.pdf");
        String types = "<Default Extension=\"bin\" ContentType=\"" + OLE_TYPE + "\"/>"
                + "<Default Extension=\"doc\" ContentType=\"application/msword\"/>"
                + "<Default Extension=\"pdf\" ContentType=\"application/pdf\"/>";
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("ppt/embeddings/oleObject1.bin", ole);
        m.put("ppt/embeddings/Vantage_Ostergaard1.doc", doc);
        m.put("ppt/embeddings/Plumtree.pdf", pdfObject);
        m.put("ppt/media/image1.pdf", pdfPicture);
        return PresentationGraphicsTest.deck(oleFrame(5, "rId3", "Excel.Sheet.8") + oleFrame(6, "rId4", "Word.Document.8")
                + oleFrame(7, "rId5", "AcroExch.Document.7") + PDF_PIC, rels, "", "", types, m);
    }

    static byte[] standardDeck() {
        return deck(object(OlePlaceholder.CLASSES.get(1).clsidBytes()),
                object(HexFormat.of().parseHex("0123456789abcdef0123456789abcdef")),
                pdf("Quorrelby Vantage"), pdf("Brimsley Plumtree 4815162342"));
    }

    @Test
    public void aPresentationKeepsEveryObjectPartAndNoneOfItsContent() throws Exception {
        byte[] in = standardDeck();
        ChartPartsTest.Run r = ChartPartsTest.run(in, "pptx");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, byte[]> e : r.members().entrySet()) {
            String s = new String(e.getValue(), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(s.contains(w), "planted word in " + e.getKey() + ": " + w);
            }
        }
        Map<String, byte[]> out = r.members();
        Check.isTrue(Arrays.equals(OlePlaceholder.write(OlePlaceholder.CLASSES.get(1)),
                out.get("ppt/embeddings/oleObject1.bin")), "an Excel 97-2003 object keeps its class");
        String doc = null;
        String pdfObject = null;
        for (String k : out.keySet()) {
            if (k.startsWith("ppt/embeddings/") && k.endsWith(".doc")) {
                doc = k;
            }
            if (k.startsWith("ppt/embeddings/") && k.endsWith(".pdf")) {
                pdfObject = k;
            }
        }
        Check.isTrue(doc != null && !doc.contains("Vantage"), "the legacy document keeps its extension, not its name: "
                + out.keySet());
        Check.isTrue(Arrays.equals(OlePlaceholder.write(OlePlaceholder.PACKAGE), out.get(doc)),
                "an unlisted class becomes a Package");
        Check.isTrue(pdfObject != null, "the PDF object keeps its extension");
        Check.isTrue(Arrays.equals(PdfPlaceholder.bytes(), out.get(pdfObject)), "a blank PDF");
        Check.isTrue(Arrays.equals(PdfPlaceholder.bytes(), out.get("ppt/media/image1.pdf")), "the PDF picture too");
        String types = r.part("[Content_Types].xml");
        for (String t : List.of(OLE_TYPE, "application/msword", "application/pdf")) {
            Check.isTrue(types.contains(t), "content type kept: " + t);
        }
        String rels = r.part("ppt/slides/_rels/slide1.xml.rels");
        Check.isTrue(rels.contains(T + "oleObject") && rels.contains(T + "package") && rels.contains(T + "image"),
                "relationships kept: " + rels);
        String slide = r.part("ppt/slides/slide1.xml");
        Check.isTrue(slide.contains("progId=\"Excel.Sheet.8\"") && slide.contains("progId=\"Word.Document.8\""),
                "listed ProgIDs kept");
        Check.isFalse(slide.contains("AcroExch"), "an unlisted ProgID scrambled (its rule is unchanged)");
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            if (c.path() != null && (c.path().contains("embeddings/") || c.path().endsWith(".pdf"))) {
                actions.add(c.action().wire());
            }
        }
        Check.eq(List.of("replaced", "replaced", "replaced", "replaced"), actions, "report");
        Check.isTrue(Arrays.equals(out.get("ppt/embeddings/oleObject1.bin"),
                ChartPartsTest.run(in, "pptx").members().get("ppt/embeddings/oleObject1.bin")), "deterministic");
    }

    static byte[] zipOf() {
        docsan.testkit.ZipMaker z = new docsan.testkit.ZipMaker();
        z.add("a.txt", "Quorrelby");
        return z.bytes();
    }

    @Test
    public void bytesOfAnotherKindAreRefused() {
        byte[] cfb = object(new byte[16]);
        byte[] pdf = pdf("Quorrelby");
        byte[] zip = zipOf();
        Object[][] cases = {
            // OLE object, legacy document, PDF object, PDF picture; expected number
            {zip, cfb, pdf, pdf, 1L},                                   // a zip is no OLE object
            {"Quorrelby plain".getBytes(StandardCharsets.US_ASCII), cfb, pdf, pdf, 1L},
            {pdf, cfb, pdf, pdf, 2L},                                   // a PDF is no OLE object type
            {cfb, pdf, pdf, pdf, 2L},                                   // application/msword holding a PDF
            {cfb, cfb, cfb, pdf, 2L},                                   // application/pdf holding a compound file
            {cfb, cfb, pdf, cfb, 2L},                                   // the picture likewise
        };
        for (Object[] c : cases) {
            SanitizeException x = PresentationGraphicsTest.refused(deck((byte[]) c[0], (byte[]) c[1], (byte[]) c[2],
                    (byte[]) c[3]));
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
            Check.eq(LogCode.EMBEDDED_OBJECT_UNSUPPORTED, x.reason(), "E0617");
            Check.eq(c[4], x.numbers()[0], "which");
        }
        Check.eq(617, LogCode.EMBEDDED_OBJECT_UNSUPPORTED.number(), "E0617");
    }

    /**
     * Review H-1d: an encrypted Office package in a compound file (MS-OFFCRYPTO 2.3.4.1: {@code EncryptionInfo} and
     * {@code EncryptedPackage} at the root) is refused with exit 4 behind an OLE object relationship too, as it is as
     * the input or behind an embedded-package relationship (CONTRACT 1.2). Only directory names are read.
     */
    @Test
    public void anEncryptedPackageEmbeddedAsAnObjectIsRefused() throws Exception {
        byte[] enc = new CfbMaker().stream("EncryptionInfo").stream("EncryptedPackage")
                .data("Quorrelby Vantage".getBytes(StandardCharsets.US_ASCII)).bytes();
        byte[] cfb = object(new byte[16]);
        byte[] pdf = pdf("Quorrelby");
        for (byte[][] c : new byte[][][] {{enc, cfb}, {cfb, enc}}) {        // as oleObject.bin, as a legacy .doc
            SanitizeException x = PresentationGraphicsTest.refused(deck(c[0], c[1], pdf, pdf));
            Check.eq(ExitCode.ENCRYPTED_OR_PROTECTED, x.code(), "exit 4");
            Check.eq(LogCode.ENCRYPTED_OLE, x.reason(), "E0401");
        }
        // a compound file with only one of the two streams is not an encrypted package: a placeholder
        byte[] half = new CfbMaker().stream("EncryptedPackage").bytes();
        Check.isTrue(Arrays.equals(OlePlaceholder.write(OlePlaceholder.PACKAGE), ChartPartsTest.run(
                deck(half, cfb, pdf, pdf), "pptx").members().get("ppt/embeddings/oleObject1.bin")), "not refused");
    }

    @Test
    public void anUnlistedTypeBehindAnObjectRelationshipIsStillRefused() {
        byte[] d = PresentationGraphicsTest.deck(oleFrame(5, "rId3", "Package"),
                ChartPartsTest.rel("rId3", "oleObject", "../embeddings/a.zip"), "", "",
                "<Default Extension=\"zip\" ContentType=\"application/zip\"/>",
                Map.of("ppt/embeddings/a.zip", zipOf()));
        SanitizeException x = PresentationGraphicsTest.refused(d);
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6: " + x.reason());
    }
}

package docsan.detect;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.CfbMaker;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;
import docsan.xml.XmlScanner;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** PLAN.md 2.4, one hand-made sample per row, and the OPC main-part lookup. */
public class TypeDetectorTest {
    static final String WORD_MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    static final String REL_MAIN = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";

    private static Detection top(byte[] b, String name) throws Exception {
        return TypeDetector.detect(Blob.of(b), name, TypeDetector.Level.TOP, Limits.DEFAULTS);
    }

    private static Detection member(byte[] b, String name) throws Exception {
        return TypeDetector.detect(Blob.of(b), name, TypeDetector.Level.MEMBER, Limits.DEFAULTS);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static void is(DetectedType t, Detection d, String what) {
        Check.eq(t, d.type(), what);
    }

    private static void refused(DetectedType t, LogCode reason, Detection d, String what) {
        Check.eq(t, d.type(), what);
        Check.eq(reason, d.reason(), what + " reason");
    }

    static String contentTypes(String... entries) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + String.join("", entries) + "</Types>";
    }

    static String override(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    static String rels(String... rels) {
        return "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + String.join("", rels) + "</Relationships>";
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\"/>";
    }

    /** A package with a main part {@code main} of content type {@code type}. */
    static byte[] pkg(String main, String type) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", contentTypes(override("/" + main, type)));
        z.add("_rels/.rels", rels(rel("rId1", REL_MAIN, main)));
        z.add(main, "<root>plain words</root>");
        return z.bytes();
    }

    // --- single-file rows ---------------------------------------------------------------------------

    @Test
    public void emptyIsTextOnlyForTxtOrNoExtension() throws Exception {
        is(DetectedType.TXT, top(new byte[0], "notes.txt"), "txt");
        is(DetectedType.TXT, top(new byte[0], "notes.TXT"), "TXT");
        is(DetectedType.TXT, top(new byte[0], "notes"), "none");
        refused(DetectedType.CORRUPT, LogCode.CORRUPT_EMPTY, top(new byte[0], "notes.docx"), "docx");
        refused(DetectedType.CORRUPT, LogCode.CORRUPT_EMPTY, top(new byte[0], "notes.html"), "html");
        Check.eq(ExitCode.CORRUPT_INPUT, DetectedType.CORRUPT.exitCode(), "exit 5");
    }

    @Test
    public void oleIsUnsupportedUnlessItsDirectoryHoldsAnEncryptedPackage() throws Exception {
        byte[] word = "EncryptedPackage".getBytes(StandardCharsets.UTF_16LE);
        byte[] legacy = new CfbMaker().stream("WordDocument").stream("1Table").data(word).bytes();
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE, top(legacy, "a.doc"),
                "a legacy file whose text holds the stream's name");

        byte[] headerOnly = new byte[900];
        System.arraycopy(legacy, 0, headerOnly, 0, 8);
        System.arraycopy(word, 0, headerOnly, 700, word.length);
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE, top(headerOnly, "a.docx"),
                "an unreadable directory is not evidence of encryption");

        byte[] enc = new CfbMaker().stream("EncryptionInfo").stream("EncryptedPackage").storage("\u0006DataSpaces").bytes();
        refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_OLE, top(enc, "a.docx"), "encrypted package");
        Check.eq(ExitCode.ENCRYPTED_OR_PROTECTED, DetectedType.ENCRYPTED.exitCode(), "exit 4");

        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE,
                top(new CfbMaker().stream("EncryptedPackage").bytes(), "a.docx"), "no EncryptionInfo");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE,
                top(new CfbMaker().stream("EncryptionInfo").storage("EncryptedPackage").bytes(), "a.docx"),
                "EncryptedPackage as a storage, not a stream");
    }

    @Test
    public void pdfRtfAndMultipartAreUnsupported() throws Exception {
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_PDF, top(ascii("%PDF-1.7\nfoo"), "a.pdf"), "pdf");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_RTF, top(ascii("{\\rtf1 hello}"), "a.txt"), "rtf");
        String mht = "From: <Saved by a browser>\r\nSubject: Plover\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: multipart/related;\r\n\tboundary=\"x\"\r\n\r\n--x\r\n";
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_MIME, top(ascii(mht), "a.mht"), "mhtml");
        String mail = "From: someone\nSubject: Plover\nContent-Type: text/plain\n\nbody\n";
        is(DetectedType.TXT, top(ascii(mail), "a.txt"), "single-part mail is text");
        is(DetectedType.TXT, top(ascii("Note: multipart/ things\n"), "a.txt"), "header-like line alone");
    }

    @Test
    public void imagesAreRefusedAtTopLevelAndImagesAsMembers() throws Exception {
        byte[][] images = {
            {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13},
            {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16},
            ascii("GIF89a\u0001\u0000"),
            bmp(),
            {'I', 'I', 42, 0, 8, 0, 0, 0},
            {'M', 'M', 0, 42, 0, 0, 0, 8},
            emf(),
            {(byte) 0xD7, (byte) 0xCD, (byte) 0xC6, (byte) 0x9A, 0, 0},
            {1, 0, 9, 0, 0, 3, 0, 0},
        };
        for (int i = 0; i < images.length; i++) {
            refused(DetectedType.UNSUPPORTED, LogCode.TYPE_IMAGE, top(images[i], "a.bin"), "image " + i);
            is(DetectedType.IMAGE, member(images[i], "a.bin"), "member image " + i);
        }
        is(DetectedType.TXT, top(ascii("BMW and Bristol ran the circuit.\n"), "a.txt"), "BM text");
        is(DetectedType.TXT, top(ascii("II* shows a list\n"), "a.txt"), "II text");
    }

    private static byte[] bmp() {
        byte[] b = new byte[54];
        b[0] = 'B';
        b[1] = 'M';
        b[2] = 54;
        b[14] = 40;
        return b;
    }

    private static byte[] emf() {
        byte[] b = new byte[88];
        b[0] = 1;
        b[40] = ' ';
        b[41] = 'E';
        b[42] = 'M';
        b[43] = 'F';
        return b;
    }

    @Test
    public void binaryIsUnsupported() throws Exception {
        byte[] b = new byte[2000];
        long x = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < b.length; i++) {
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            b[i] = (byte) x;
        }
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_UNKNOWN_CONTENT, top(b, "a.txt"), "random bytes");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_UNKNOWN_CONTENT, member(b, "a.dat"), "member");
    }

    @Test
    public void textInItsEncodings() throws Exception {
        is(DetectedType.TXT, top(ascii("Marrowpins ostrelline, 4471902.\n"), "a.txt"), "ascii");
        is(DetectedType.TXT, top(ascii("tab\tvt\u000bff\fcr\r\n"), "a.txt"), "whitespace controls");
        is(DetectedType.TXT, top(ascii("Земля été\n"), "a.txt"), "utf-8");
        is(DetectedType.TXT, top(new byte[] {'M', (byte) 0xFC, 'l', 'l', 'e', 'r', '\n'}, "a.txt"), "windows-1252");
        byte[] le = "Brannoway quay\n".getBytes(StandardCharsets.UTF_16LE);
        is(DetectedType.TXT, top(le, "a.txt"), "utf-16le without bom");
        is(DetectedType.TXT, top("Brannoway quay\n".getBytes(StandardCharsets.UTF_16BE), "a.txt"), "utf-16be");
        byte[] bom = new byte[le.length + 2];
        bom[0] = (byte) 0xFF;
        bom[1] = (byte) 0xFE;
        System.arraycopy(le, 0, bom, 2, le.length);
        is(DetectedType.TXT, top(bom, "a.txt"), "utf-16le bom");
        byte[] some = ascii("a few words\u0001\u0002 then more words and more words and more\n");
        is(DetectedType.TXT, top(some, "a.txt"), "a stray control or two");
    }

    @Test
    public void htmlByExtensionOrPrefix() throws Exception {
        is(DetectedType.HTML, top(ascii("just words"), "page.HTM"), "extension");
        is(DetectedType.HTML, top(ascii("just words"), "page.xhtml"), "xhtml");
        is(DetectedType.HTML, top(ascii("  \n<!DOCTYPE html><p>x"), "page.txt"), "doctype");
        is(DetectedType.HTML, top(ascii("<HTML lang=en><p>x"), "page"), "html tag");
        is(DetectedType.HTML, top(ascii("<html>"), "page"), "bare html tag");
        is(DetectedType.HTML, top(ascii("<?xml version=\"1.0\"?>\n<!-- saved -->\n<html xmlns:o=\"urn:x\">"), "p"),
                "office preamble");
        byte[] le = "﻿<!doctype html>".getBytes(StandardCharsets.UTF_16LE);
        is(DetectedType.HTML, top(le, "p"), "utf-16 bom");
        is(DetectedType.TXT, top(ascii("<htmlish>text"), "p.txt"), "not an html tag");
        is(DetectedType.TXT, top(ascii("some <html> later"), "p.txt"), "not at the start");
    }

    @Test
    public void xmlOnlyAsAMember() throws Exception {
        byte[] xml = ascii("<?xml version=\"1.0\"?><a b=\"c\">d &amp; e</a>");
        is(DetectedType.XML, member(xml, "x/y.xml"), "member");
        is(DetectedType.TXT, top(xml, "y.txt"), "top level is text");
        is(DetectedType.TXT, member(ascii("<a><b></a>"), "y.xml"), "malformed member is text");
        is(DetectedType.TXT, member(ascii("<?pi x?><!DOCTYPE a [<!ENTITY e \"x\">]><a>&e;</a>"), "y.xml"),
                "a DTD is never read");
        is(DetectedType.HTML, member(ascii("<!DOCTYPE a><a/>"), "y.xml"), "CONTRACT 1.2: any doctype first is html");
        is(DetectedType.HTML, member(ascii("<html><body/></html>"), "y.xml"), "html wins");
    }

    // --- zip and OPC ---------------------------------------------------------------------------------

    @Test
    public void plainZipIsZip() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes/a.txt", "words");
        z.add("b.txt", "more words").stored();
        is(DetectedType.ZIP, top(z.bytes(), "a.zip"), "zip");
        ZipMaker empty = new ZipMaker();
        is(DetectedType.ZIP, top(empty.bytes(), "a.zip"), "empty zip");
    }

    @Test
    public void allNineOfficeTypes() throws Exception {
        String[][] cases = {
            {"word/document.xml", WORD_MAIN, "DOCX"},
            {"word/document.xml", "application/vnd.ms-word.document.macroEnabled.main+xml", "DOCM"},
            {"word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.template.main+xml", "DOTX"},
            {"xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml", "XLSX"},
            {"xl/workbook.xml", "application/vnd.ms-excel.sheet.macroEnabled.main+xml", "XLSM"},
            {"xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml", "XLTX"},
            {"ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml", "PPTX"},
            {"ppt/presentation.xml", "application/vnd.ms-powerpoint.presentation.macroEnabled.main+xml", "PPTM"},
            {"ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.template.main+xml", "POTX"},
        };
        for (String[] c : cases) {
            DetectedType want = DetectedType.valueOf(c[2]);
            is(want, top(pkg(c[0], c[1]), "x" + want.extensions().get(0)), c[2]);
            Check.isFalse(want.mismatches(want.extensions().get(0)), "own extension " + c[2]);
        }
    }

    @Test
    public void otherPackageTypesAreUnsupported() throws Exception {
        String[] others = {
            "application/vnd.ms-word.template.macroEnabledTemplate.main+xml",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow.main+xml",
            "application/vnd.ms-excel.addin.macroEnabled.main+xml",
            "application/xml",
        };
        for (String t : others) {
            refused(DetectedType.UNSUPPORTED, LogCode.TYPE_OPC_MAIN_UNSUPPORTED, top(pkg("main/part.xml", t), "x.docx"), t);
        }
        ZipMaker noRels = new ZipMaker();
        noRels.add("[Content_Types].xml", contentTypes());
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_OPC_NO_MAIN, top(noRels.bytes(), "x.docx"), "no rels");
        ZipMaker xps = new ZipMaker();
        xps.add("[Content_Types].xml", contentTypes());
        xps.add("_rels/.rels", rels(rel("R1", "http://schemas.microsoft.com/xps/2005/06/fixedrepresentation", "F.fdseq")));
        xps.add("F.fdseq", "<x/>");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_OPC_NO_MAIN, top(xps.bytes(), "x.xps"), "no main relationship");
    }

    @Test
    public void mainPartLookupFollowsOpc() throws Exception {
        // Default by extension, a leading slash, ASCII case, a percent escape, the strict relationship type.
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", contentTypes("<Default Extension=\"MAINX\" ContentType=\"" + WORD_MAIN + "\"/>"));
        z.add("_rels/.rels", rels(rel("a", "http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument",
                "/Word/Doc%20Main.mainx")));
        z.add("word/doc main.mainx", "<r/>");
        is(DetectedType.DOCX, top(z.bytes(), "x.docx"), "default, slash, case, escape, strict");

        ZipMaker ext = new ZipMaker();
        ext.add("[Content_Types].xml", contentTypes(override("/word/document.xml", WORD_MAIN)));
        ext.add("_rels/.rels", rels(
                "<Relationship Id=\"e\" Type=\"" + REL_MAIN + "\" Target=\"http://example.invalid/x\" TargetMode=\"External\"/>",
                rel("i", REL_MAIN, "./word/../word/document.xml")));
        ext.add("word/document.xml", "<r/>");
        is(DetectedType.DOCX, top(ext.bytes(), "x.docx"), "external ignored, dot segments");
    }

    @Test
    public void brokenPackagesAreCorrupt() throws Exception {
        ZipMaker two = new ZipMaker();
        two.add("[Content_Types].xml", contentTypes(override("/a.xml", WORD_MAIN), override("/b.xml", WORD_MAIN)));
        two.add("_rels/.rels", rels(rel("1", REL_MAIN, "a.xml"), rel("2", REL_MAIN, "b.xml")));
        two.add("a.xml", "<r/>");
        two.add("b.xml", "<r/>");
        refused(DetectedType.CORRUPT, LogCode.OPC_MAIN_AMBIGUOUS, top(two.bytes(), "x.docx"), "two mains");

        ZipMaker untyped = new ZipMaker();
        untyped.add("[Content_Types].xml", contentTypes());
        untyped.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/document.bin")));
        untyped.add("word/document.bin", "<r/>");
        refused(DetectedType.CORRUPT, LogCode.OPC_MAIN_UNTYPED, top(untyped.bytes(), "x.docx"), "untyped");

        ZipMaker missing = new ZipMaker();
        missing.add("[Content_Types].xml", contentTypes(override("/word/document.xml", WORD_MAIN)));
        missing.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/document.xml")));
        refused(DetectedType.CORRUPT, LogCode.OPC_PART_MISSING, top(missing.bytes(), "x.docx"), "missing part");

        ZipMaker escape = new ZipMaker();
        escape.add("[Content_Types].xml", contentTypes(override("/word/document.xml", WORD_MAIN)));
        escape.add("_rels/.rels", rels(rel("1", REL_MAIN, "../word/document.xml")));
        escape.add("word/document.xml", "<r/>");
        refused(DetectedType.CORRUPT, LogCode.OPC_PART_MISSING, top(escape.bytes(), "x.docx"), "outside the package");

        ZipMaker bad = new ZipMaker();
        bad.add("[Content_Types].xml", contentTypes(override("/word/document.xml", WORD_MAIN)));
        bad.add("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        refused(DetectedType.CORRUPT, LogCode.OPC_XML, top(bad.bytes(), "x.docx"), "malformed rels");

        ZipMaker wrongRoot = new ZipMaker();
        wrongRoot.add("[Content_Types].xml", "<Types/>");
        wrongRoot.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/document.xml")));
        wrongRoot.add("word/document.xml", "<r/>");
        refused(DetectedType.CORRUPT, LogCode.OPC_XML, top(wrongRoot.bytes(), "x.docx"), "root without namespace");

        ZipMaker dtd = new ZipMaker();
        dtd.add("[Content_Types].xml", "<!DOCTYPE Types [<!ENTITY x SYSTEM \"file:///etc/hostname\">]>"
                + contentTypes(override("/word/document.xml", WORD_MAIN)).replaceFirst("<\\?xml[^>]*>", ""));
        dtd.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/document.xml")));
        dtd.add("word/document.xml", "<r/>");
        refused(DetectedType.CORRUPT, LogCode.OPC_DOCTYPE, top(dtd.bytes(), "x.docx"), "doctype refused");
    }

    @Test
    public void odfIsUnsupported() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("mimetype", "application/vnd.oasis.opendocument.text").stored();
        z.add("content.xml", "<r/>");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_ODF, top(z.bytes(), "a.odt"), "odt");
        ZipMaker epub = new ZipMaker();
        epub.add("mimetype", "application/epub+zip").stored();
        is(DetectedType.ZIP, top(epub.bytes(), "a.zip"), "other mimetype is a zip");
    }

    // --- zip structure -------------------------------------------------------------------------------

    private static byte[] docx(java.util.function.Consumer<ZipMaker.Member> tweakRels) {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", contentTypes(override("/word/document.xml", WORD_MAIN)));
        tweakRels.accept(z.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/document.xml"))));
        z.add("word/document.xml", "<r/>");
        return z.bytes();
    }

    @Test
    public void zipStructureFaults() throws Exception {
        byte[] good = docx(m -> { });
        is(DetectedType.DOCX, top(good, "x.docx"), "baseline");
        refused(DetectedType.CORRUPT, LogCode.ZIP_NO_END_RECORD,
                top(Arrays.copyOf(good, good.length * 6 / 10), "x.docx"), "truncated");
        refused(DetectedType.CORRUPT, LogCode.ZIP_NO_END_RECORD, top(ascii("PK\u0003\u0004 short"), "x.zip"), "tiny");
        refused(DetectedType.CORRUPT, LogCode.ZIP_MEMBER_DATA, top(docx(m -> m.crc(12345)), "x.docx"), "crc");
        refused(DetectedType.CORRUPT, LogCode.ZIP_MEMBER_DATA, top(docx(m -> m.size(3)), "x.docx"), "size");
        refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_MEMBER, top(docx(m -> m.flags(0x0801)), "x.docx"),
                "encryption flag");
        refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_MEMBER,
                top(docx(m -> m.extra(new byte[] {0x01, (byte) 0x99, 0, 0})), "x.docx"), "aes extra field");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_ZIP_METHOD, top(docx(m -> m.method(12)), "x.docx"),
                "bzip2 method");

        // Directory offset shifted: bytes inserted inside a stored member.
        byte[] shifted = new byte[good.length + 8];
        System.arraycopy(good, 0, shifted, 0, 40);
        System.arraycopy(good, 40, shifted, 48, good.length - 40);
        Check.eq(DetectedType.CORRUPT, top(shifted, "x.docx").type(), "shifted directory");

        // Trailing bytes after the end record are ignored (they are never read).
        byte[] trailing = Arrays.copyOf(good, good.length + 10);
        is(DetectedType.DOCX, top(trailing, "x.docx"), "trailing bytes");
    }

    @Test
    public void limitsStopDetection() throws Exception {
        ZipMaker many = new ZipMaker();
        for (int i = 0; i < 5; i++) {
            many.add("m" + i + ".txt", "w");
        }
        SanitizeException e = Check.fails(SanitizeException.class, () -> TypeDetector.detect(Blob.of(many.bytes()),
                "a.zip", TypeDetector.Level.TOP, Limits.DEFAULTS.withMaxMembers(4)), "members");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(LogCode.LIMIT_MEMBERS, e.reason(), "members reason");

        byte[] zeros = new byte[3 * 1024 * 1024];
        ZipMaker bomb = new ZipMaker();
        bomb.add("[Content_Types].xml", contentTypes());
        bomb.add("_rels/.rels", zeros);
        e = Check.fails(SanitizeException.class, () -> TypeDetector.detect(Blob.of(bomb.bytes()), "a.docx",
                TypeDetector.Level.TOP, Limits.DEFAULTS), "ratio");
        Check.eq(LogCode.LIMIT_RATIO, e.reason(), "ratio reason");

        ZipMaker big = new ZipMaker();
        big.add("[Content_Types].xml", contentTypes(override("/w.xml", WORD_MAIN)));
        big.add("_rels/.rels", rels(rel("1", REL_MAIN, "w.xml")));
        big.add("w.xml", "<r/>");
        e = Check.fails(SanitizeException.class, () -> TypeDetector.detect(Blob.of(big.bytes()), "a.docx",
                TypeDetector.Level.TOP, Limits.DEFAULTS.withMaxTotalBytes(100)), "total bytes");
        Check.eq(LogCode.LIMIT_TOTAL_BYTES, e.reason(), "total reason");
    }

    // --- extensions ----------------------------------------------------------------------------------

    @Test
    public void extensionsAndMismatch() {
        Check.eq(".txt", TypeDetector.extension("a.b.txt"), "last dot");
        Check.eq("", TypeDetector.extension(".profile"), "leading dot");
        Check.eq("", TypeDetector.extension("name."), "trailing dot");
        Check.eq(".DOCX", TypeDetector.extension("dir.v2/Report.DOCX"), "case kept, last segment");
        Check.eq("", TypeDetector.extension("dir.v2/README"), "dot in a folder only");

        Check.isTrue(DetectedType.DOCX.mismatches(".txt"), "docx named txt");
        Check.isFalse(DetectedType.DOCX.mismatches(".DOCX"), "case ignored");
        Check.isFalse(DetectedType.DOCX.mismatches(""), "no extension");
        Check.isTrue(DetectedType.DOCX.mismatches(".docm"), "docx named docm");
        for (String e : new String[] {".txt", ".csv", ".tsv", ".log", ".md", ".json"}) {
            Check.isFalse(DetectedType.TXT.mismatches(e), "text " + e);
        }
        Check.isTrue(DetectedType.TXT.mismatches(".dat"), "unknown extension");
        Check.isFalse(DetectedType.HTML.mismatches(".htm"), "htm");
        Check.isTrue(DetectedType.HTML.mismatches(".txt"), "html named txt");
        Check.isTrue(DetectedType.ZIP.mismatches(".docx"), "zip named docx");
        for (DetectedType t : DetectedType.values()) {
            Check.isTrue(t.wire().matches("[a-z0-9]+"), "report pattern " + t);
            Check.eq(t.refused(), t.exitCode() != ExitCode.OK, "exit code of " + t);
        }
    }

    /** Review M0-2 finding 1: names of members detection does not need are not kept. */
    @Test
    public void directoryNamesAreNotRetained() throws Exception {
        ZipMaker z = new ZipMaker();
        String pad = "n".repeat(3000);
        for (int i = 0; i < 50; i++) {
            z.add("fill/" + i + pad + ".txt", "w");
        }
        z.add("[Content_Types].xml", contentTypes(override("/word/" + pad + ".xml", WORD_MAIN)));
        z.add("_rels/.rels", rels(rel("1", REL_MAIN, "word/" + pad + ".xml")));
        z.add("word/" + pad + ".xml", "<r/>");
        byte[] bytes = z.bytes();
        ZipPeek zip = ZipPeek.open(Blob.of(bytes), Limits.DEFAULTS);
        Check.eq(2, zip.retained(), "the content types and root relationships parts");
        Check.isTrue(zip.find(OpcProbe.CONTENT_TYPES).rawName().length < 64, "short, needed names only");
        Check.eq(51, zip.find(OpcProbe.ROOT_RELS).index(), "found by name");
        Check.eq(52, zip.findDecoded(n -> n.equalsIgnoreCase("word/" + pad + ".xml")).index(), "found by rescanning");
        is(DetectedType.DOCX, top(bytes, "x.docx"), "detection still finds the long-named main part");
    }

    /** Review M0-2 round 2: a directory longer than the cap is unreadable (exit 3), not held in memory. */
    @Test
    public void oleDirectoryIsBounded() throws Exception {
        CfbMaker enc = new CfbMaker().stream("EncryptionInfo").stream("EncryptedPackage");
        refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_OLE, top(enc.directorySectors(300).bytes(), "a.docx"),
                "a long directory over several FAT sectors is still read");
        refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_OLE,
                top(enc.directorySectors(Ole.MAX_DIRECTORY_SECTORS).bytes(), "a.docx"), "at the cap");
        refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE,
                top(enc.directorySectors(Ole.MAX_DIRECTORY_SECTORS + 1).bytes(), "a.docx"), "past the cap");
    }

    /** Review M0-2 round 2: a package part larger than the read cap is a limit, not memory. */
    @Test
    public void packagePartsAreReadUpToTheCap() throws Exception {
        String head = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">";
        byte[] big = (head + " ".repeat((int) ZipPeek.READ_CAP) + "</Relationships>").getBytes(StandardCharsets.UTF_8);
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", contentTypes());
        z.add("_rels/.rels", big).stored();
        SanitizeException e = Check.fails(SanitizeException.class, () -> top(z.bytes(), "a.docx"), "over the cap");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(LogCode.LIMIT_TOTAL_BYTES, e.reason(), "reason");
    }

    /**
     * Review M0-2 round 2, changed in M3-2: the XML probe is the lossless scanner with the StAX oracle, so it holds no
     * more than the scanner's bounds allow; content past them is not probed further and stays text.
     */
    @Test
    public void xmlProbeIsBoundedByTheScanner() throws Exception {
        int n = XmlScanner.MAX_VALUE_CHARS + 1024;
        byte[] attr = ("<a b=\"" + "v".repeat(n) + "\"/>").getBytes(StandardCharsets.US_ASCII);
        is(DetectedType.TXT, member(attr, "x.xml"), "an attribute past the bound is not probed further");
        byte[] text = ("<a>" + "w ".repeat(n) + "</a>").getBytes(StandardCharsets.US_ASCII);
        is(DetectedType.TXT, member(text, "x.xml"), "a text node past the bound is not probed further");
        byte[] pieces = ("<a>" + "<b>w w</b>".repeat(1 << 16) + "</a>").getBytes(StandardCharsets.US_ASCII);
        is(DetectedType.XML, member(pieces, "x.xml"), "many small values are fine");
        byte[] big = new byte[XmlScanner.MAX_PART_BYTES + 1];
        java.util.Arrays.fill(big, (byte) ' ');
        byte[] open = "<a>".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(open, 0, big, 0, open.length);
        is(DetectedType.TXT, member(big, "x.xml"), "a part past the bound is not probed");
    }

    /** M3-2: the probe prints nothing, not even for bytes that are not UTF-8 (the JDK's parser would). */
    @Test
    public void xmlProbePrintsNothing() throws Exception {
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        java.io.PrintStream old = System.err;
        try {
            System.setErr(new java.io.PrintStream(err, true, StandardCharsets.UTF_8));
            byte[] bad = {'<', 'a', '>', (byte) 0xC3, (byte) 0x28, '<', '/', 'a', '>'};
            is(DetectedType.TXT, member(bad, "x.xml"), "bad UTF-8 is no XML");
        } finally {
            System.setErr(old);
        }
        Check.eq("", err.toString(StandardCharsets.UTF_8), "nothing printed");
    }

    /** Review M0-2 round 2: the zip reader keeps a fixed number of entries, whatever the directory holds. */
    @Test
    public void zipReaderKeepsAFixedNumberOfEntries() throws Exception {
        ZipMaker z = new ZipMaker();
        for (int i = 0; i < 300; i++) {
            z.add("m" + i + ".txt", "w");
            z.add("_rels/.rels", "<x/>");
        }
        ZipPeek zip = ZipPeek.open(Blob.of(z.bytes()), Limits.DEFAULTS);
        Check.eq(600L, zip.count(), "all counted");
        Check.isTrue(zip.retained() <= ZipPeek.KEPT_NAMES.size() + 1, "a fixed number kept: " + zip.retained());
        Check.eq(1, zip.find("_rels/.rels").index(), "the first of a duplicated name");
        Check.eq(0, zip.first().index(), "the first entry");
    }
}

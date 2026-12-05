package docsan.opc;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static docsan.opc.OpcKit.T;
import static docsan.opc.OpcKit.def;
import static docsan.opc.OpcKit.ext;
import static docsan.opc.OpcKit.over;
import static docsan.opc.OpcKit.rel;
import static docsan.opc.OpcKit.rels;
import static docsan.opc.OpcKit.types;
import static docsan.opc.OpcKit.utf8;

/**
 * M3-2: the package model, plan and execution (PLAN.md 2.6, section 6 "opc"). Renames and removals keep every
 * relationship resolving and every part typed; the plumbing is regenerated; a part with no handler is exit 6; every
 * XML part is checked up front (exit 5). Packages are hand-made with invented words.
 */
public class OpcHandlerTest {
    /** Words of the sample package that must not survive anywhere in the output. */
    private static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "ostrelline",
            "brannoway", "intranet", "plovercorp", "templates");
    /** The external-target forms the gate accepts (gate's _OK_TARGET, written here from CONTRACT 1.8). */
    private static final Pattern OK_TARGET = Pattern.compile(
            "(?i)^(?:https?://example\\.invalid(?:[/?#].*)?|mailto:[^@]*@example\\.invalid)$");

    private static final String PNG = "\u0089PNG\r\n\u001a\n";

    /** A document with media, a hyperlink, a template, custom XML, VBA, odd ids and a folder entry. */
    private static byte[] sample() {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", types(def("rels", OpcKit.RELS_TYPE), def("xml", "application/xml"),
                def("png", "image/png"), def("bin", "application/vnd.ms-office.vbaProject"),
                over("/word/document.xml", OpcKit.MAIN),
                over("/word/styles.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"),
                over("/customXml/itemProps1.xml", "application/vnd.openxmlformats-officedocument.customXmlProperties+xml"),
                over("/word/vbaData.xml", "application/vnd.ms-word.vbaData+xml"),
                over("/word/Ostrelline%20notes.xml", "application/xml"),
                over("/docProps/gone.xml", "application/xml")));
        z.add("_rels/.rels", rels(rel("rId1", T + "officeDocument", "word/document.xml")));
        z.add("word/", new byte[0]);
        z.add("word/document.xml", "<w:document xmlns:w=\"urn:x\"><w:t>Quillborne vantreck</w:t></w:document>");
        z.add("word/_rels/document.xml.rels", rels(
                rel("rId1", T + "styles", "styles.xml"),
                rel("rId2", T + "image", "media/Quillborne-photo.png"),
                ext("rId3", T + "hyperlink", "https://intranet.plovercorp.com/a/Marrowpins%20plan.docx?q=brannoway#top"),
                rel("rId4", T + "customXml", "../customXml/item1.xml"),
                ext("Ostrelline7", T + "attachedTemplate", "file:///C:/Users/brannoway/Templates/Normal.dotm"),
                ext("R1a2b3c4d5e6f7a8b", T + "hyperlink", "mailto:quillborne@plovercorp.com?subject=vantreck"),
                ext("rId7", T + "hyperlink", "\\\\plovercorp\\share\\Marrowpins.xlsx"),
                rel("rId8", "http://schemas.microsoft.com/office/2006/relationships/vbaProject", "vbaProject.bin"),
                rel("rId9", T + "customXml", "Ostrelline%20notes.xml")));
        z.add("word/styles.xml", "<w:styles xmlns:w=\"urn:x\"/>");
        z.add("word/media/Quillborne-photo.png", PNG + "pixels").stored();
        z.add("word/vbaProject.bin", "binary macro bytes");
        z.add("word/_rels/vbaProject.bin.rels", rels(
                rel("rId1", "http://schemas.microsoft.com/office/2006/relationships/wordVbaData", "vbaData.xml")));
        z.add("word/vbaData.xml", "<wne:vbaSuppData xmlns:wne=\"urn:y\"/>");
        z.add("word/Ostrelline notes.xml", "<note>marrowpins</note>");
        z.add("customXml/item1.xml", "<b:Sources xmlns:b=\"urn:quillborne\">brannoway</b:Sources>");
        z.add("customXml/itemProps1.xml", "<ds:datastoreItem xmlns:ds=\"urn:z\"/>");
        z.add("customXml/_rels/item1.xml.rels", rels(
                rel("rId1", T + "customXmlProps", "itemProps1.xml")));
        return z.bytes();
    }

    @Test
    public void renamesAndRemovalsKeepThePackageConsistent() throws Exception {
        OpcKit.Run r = OpcKit.run(new OpcHandler(OpcKit.copying()), sample());
        Map<String, byte[]> out = OpcKit.members(r.output());
        List<String> names = new ArrayList<>(out.keySet());

        // Plumbing and conventional names stay; VBA and custom XML are gone; the order is the input's.
        Check.eq("[Content_Types].xml", names.get(0), "content types first");
        Check.eq("_rels/.rels", names.get(1), "package relationships");
        Check.eq("word/", names.get(2), "folder entry");
        Check.eq("word/document.xml", names.get(3), "main part");
        Check.eq("word/_rels/document.xml.rels", names.get(4), "its relationships");
        Check.eq("word/styles.xml", names.get(5), "styles");
        Check.eq(8, names.size(), "removed: vbaProject, its rels, vbaData, three custom XML parts: " + names);
        String media = names.get(6);
        Check.isTrue(media.startsWith("word/media/") && media.endsWith(".png"), "media folder and extension kept");
        Check.isTrue(Pattern.matches("word/media/[A-Za-z]{10}-[a-z]{5}\\.png", media), "shape kept: " + media);
        String notes = names.get(7);
        Check.isTrue(Pattern.matches("word/[A-Z][a-z]{9} [a-z]{5}\\.xml", notes), "scrambled, space kept: " + notes);
        for (String n : names) {
            for (String w : WORDS) {
                Check.isFalse(n.toLowerCase(Locale.ROOT).contains(w), "name keeps a word: " + n);
            }
        }

        // Every relationship resolves to a member and every member is typed.
        Map<String, String> typed = contentTypes(out.get("[Content_Types].xml"));
        for (String n : names) {
            if (n.equals("[Content_Types].xml") || n.endsWith("/")) {
                continue;
            }
            Check.isTrue(typed.containsKey("/" + n.toLowerCase(Locale.ROOT)) || typed.containsKey(extOf(n)),
                    "typed: " + n);
        }
        Check.isFalse(utf8(out.get("[Content_Types].xml")).contains("customXml"), "removed overrides dropped");
        Check.isFalse(utf8(out.get("[Content_Types].xml")).contains("gone.xml"), "override of no part dropped");
        Check.isFalse(utf8(out.get("[Content_Types].xml")).contains("vbaProject"), "unused default dropped");
        Check.isTrue(utf8(out.get("[Content_Types].xml")).contains("PartName=\"/" + notes + "\""),
                "override follows the rename, written as the member is named");

        List<String[]> docRels = relationships(out.get("word/_rels/document.xml.rels"));
        Set<String> ids = new HashSet<>();
        for (String[] rr : docRels) {
            ids.add(rr[0]);
            if ("External".equals(rr[3])) {
                Check.isTrue(OK_TARGET.matcher(rr[2]).matches(), "external target on the placeholder: " + rr[2]);
                for (String w : WORDS) {
                    Check.isFalse(rr[2].toLowerCase(Locale.ROOT).contains(w), "target keeps a word: " + rr[2]);
                }
                continue;
            }
            String resolved = PartName.resolve("word", rr[2]);
            Check.isTrue(resolved != null && out.containsKey(resolved), "internal target resolves: " + rr[2]);
        }
        Check.eq(7, docRels.size(), "relationships to removed parts dropped");
        Check.eq(Set.of("rId1", "rId2", "rId3", "rId4", "rId5", "rId6", "rId7"), ids,
                "ids renumbered among those that stay");
        String img = docRels.get(1)[2];
        Check.eq(media.substring("word/".length()), img, "image target follows the rename");

        // The part handler got the bytes; the report lists every member once, removed ones without a path.
        Check.bytesEq("<w:styles xmlns:w=\"urn:x\"/>".getBytes(StandardCharsets.UTF_8), out.get("word/styles.xml"),
                "part content as its handler wrote it");
        List<PartRecord> parts = r.record().children();
        Check.eq(14, parts.size(), "one entry per input member");
        for (int i = 0; i < parts.size(); i++) {
            Check.eq(i, parts.get(i).index(), "in order");
        }
        int removed = 0;
        for (PartRecord p : parts) {
            if (p.action() == PartRecord.Action.REMOVED) {
                removed++;
                Check.eq(null, p.path(), "no path");
            } else {
                Check.isTrue(out.containsKey(p.path()), "path is an output member: " + p.path());
            }
        }
        Check.eq(6, removed, "removed entries");
        Check.isTrue(r.kept().test("document"), "conventional names are kept on purpose");
        Check.isTrue(r.kept().test("example"), "placeholder words are kept on purpose");
        Check.isFalse(r.kept().test("quillborne"), "content is never kept");
    }

    @Test
    public void seededRunsAreIdentical() throws Exception {
        byte[] a = OpcKit.run(new OpcHandler(OpcKit.copying()), sample()).output();
        byte[] b = OpcKit.run(new OpcHandler(OpcKit.copying()), sample()).output();
        Check.bytesEq(a, b, "same seed, same bytes");
        byte[] c = OpcKit.run(new OpcHandler(OpcKit.copying()), sample(), "other seed", Budget.unlimited()).output();
        Check.isFalse(java.util.Arrays.equals(a, c), "another seed, another mapping");
    }

    @Test
    public void regeneratedPlumbingIsWellFormedAndPlain() throws Exception {
        Map<String, byte[]> out = OpcKit.members(OpcKit.run(new OpcHandler(OpcKit.copying()), sample()).output());
        for (String n : List.of("[Content_Types].xml", "_rels/.rels", "word/_rels/document.xml.rels")) {
            XmlScanner.Counts c = docsan.xml.XmlOracle.check(out.get(n), Budget.unlimited());
            Check.isTrue(c.elements() > 1, "parses: " + n);
            String s = utf8(out.get(n));
            Check.isFalse(s.contains("<!--") || s.contains("<?xml-stylesheet"), "nothing but plumbing: " + n);
        }
    }

    @Test
    public void aPartWithNoHandlerIsAPolicyViolation() {
        // the main part is claimed since M3-6, so a part of a content type no handler claims is added at index 3
        ZipMaker z = OpcKit.minimal(OpcKit.over("/word/quillborne.xml", "application/x-vantreck+xml"));
        z.add("word/quillborne.xml", "<vantreck>Quillborne</vantreck>");
        SanitizeException e = OpcKit.refusal(z.bytes());
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6");
        Check.eq(LogCode.POLICY_UNCLAIMED, e.reason(), "unclaimed");
        Check.eq(3L, e.numbers()[0], "the unclaimed part's index");
    }

    @Test
    public void malformedXmlIsRefusedBeforeClaims() {
        ZipMaker z = OpcKit.minimal("");
        z.add("word/settings.xml", "<w:settings xmlns:w=\"urn:x\"><w:oops></w:settings>");
        SanitizeException e = OpcKit.refusal(z.bytes());
        Check.eq(ExitCode.CORRUPT_INPUT, e.code(), "exit 5, not the unclaimed main part's 6");
        Check.eq(LogCode.XML_MALFORMED, e.reason(), "found by the scanner");

        ZipMaker d = OpcKit.minimal("");
        d.add("word/x.xml", "<!DOCTYPE a [<!ENTITY e \"quillborne\">]><a>&e;</a>");
        Check.eq(LogCode.XML_DOCTYPE, OpcKit.refusal(d.bytes()).reason(), "doctype refused");

        ZipMaker bad = OpcKit.minimal("");
        bad.add("word/y.xml", new byte[] {'<', 'a', '>', (byte) 0xC3, '(', '<', '/', 'a', '>'});
        Check.eq(ExitCode.CORRUPT_INPUT, OpcKit.refusal(bad.bytes()).code(), "bad bytes");

        ZipMaker rel = OpcKit.minimal("");
        rel.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + OpcKit.REL_NS + "\">");
        Check.eq(ExitCode.CORRUPT_INPUT, OpcKit.refusal(rel.bytes()).code(), "malformed relationships");
    }

    @Test
    public void nonXmlPartsAreNotParsed() {
        ZipMaker z = OpcKit.minimal(def("bin", "application/octet-stream"));
        z.add("word/blob.bin", "<not xml at all");
        SanitizeException e = OpcKit.refusal(z.bytes());
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "only unclaimed");
    }

    @Test
    public void packageRuleBreachesAreCorrupt() {
        ZipMaker untyped = OpcKit.minimal("");
        untyped.add("word/thing.dat", "x");
        refusedWith(untyped, LogCode.OPC_PART_UNTYPED, 3);

        ZipMaker orphan = OpcKit.minimal("");
        orphan.add("word/_rels/missing.xml.rels", rels());
        refusedWith(orphan, LogCode.OPC_RELATIONSHIPS_ORPHAN, 3);

        ZipMaker relsOfRels = OpcKit.minimal("");
        relsOfRels.add("_rels/_rels/.rels.rels", rels());
        refusedWith(relsOfRels, LogCode.OPC_RELATIONSHIPS_ORPHAN, 3);

        ZipMaker dupId = OpcKit.minimal("");
        dupId.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "styles", "a.xml"),
                rel("rId1", T + "styles", "b.xml")));
        refusedWith(dupId, LogCode.OPC_RELATIONSHIPS_INVALID, 3);

        ZipMaker mode = OpcKit.minimal("");
        mode.add("word/_rels/document.xml.rels", rels("<Relationship Id=\"a\" Type=\"" + T
                + "styles\" Target=\"a.xml\" TargetMode=\"Elsewhere\"/>"));
        refusedWith(mode, LogCode.OPC_RELATIONSHIPS_INVALID, 3);

        ZipMaker missing = OpcKit.minimal("");
        missing.add("word/_rels/document.xml.rels", rels("<Relationship Id=\"a\" Target=\"a.xml\"/>"));
        refusedWith(missing, LogCode.OPC_RELATIONSHIPS_INVALID, 3);

        ZipMaker relsType = OpcKit.minimal(over("/word/_rels/document.xml.rels", "application/xml"));
        relsType.add("word/_rels/document.xml.rels", rels());
        refusedWith(relsType, LogCode.OPC_RELATIONSHIPS_INVALID, 3);

        ZipMaker prefix = OpcKit.minimal("");
        prefix.add("word/document.xml/inner.xml", "<a/>");
        refusedWith(prefix, LogCode.OPC_PART_NAME_INVALID, 3);

        ZipMaker dot = OpcKit.minimal("");
        dot.add("word/name.", "x");
        refusedWith(dot, LogCode.OPC_PART_NAME_INVALID, 3);

        ZipMaker noRoot = new ZipMaker();
        noRoot.add("[Content_Types].xml", types(def("xml", "application/xml")));
        noRoot.add("word/document.xml", "<a/>");
        Check.eq(LogCode.OPC_NO_ROOT_RELATIONSHIPS, OpcKit.refusal(noRoot.bytes()).reason(), "no package relationships");

        ZipMaker noTypes = new ZipMaker();
        noTypes.add("word/document.xml", "<a/>");
        Check.eq(LogCode.OPC_NO_CONTENT_TYPES, OpcKit.refusal(noTypes.bytes()).reason(), "no content types");

        for (String bad : new String[] {
            types(def("xml", "application/xml"), def("XML", "text/xml")),
            types(over("/a.xml", "application/xml"), over("/A.xml", "application/xml")),
            types(over("a.xml", "application/xml")),
            types("<Default Extension=\"xml\"/>"),
            "<Types xmlns=\"urn:other\"/>"}) {
            ZipMaker z = new ZipMaker();
            z.add("[Content_Types].xml", bad);
            z.add("_rels/.rels", rels());
            Check.eq(LogCode.OPC_CONTENT_TYPES_INVALID, OpcKit.refusal(z.bytes()).reason(), "content types: " + bad);
        }
    }

    private static void refusedWith(ZipMaker z, LogCode reason, long index) {
        SanitizeException e = OpcKit.refusal(z.bytes());
        Check.eq(ExitCode.CORRUPT_INPUT, e.code(), "exit 5 for " + reason);
        Check.eq(reason, e.reason(), "reason");
        Check.eq(index, e.numbers()[0], "index for " + reason);
    }

    @Test
    public void unknownRelationshipTypesArePolicyViolations() throws Exception {
        ZipMaker z = OpcKit.minimal("");
        z.add("word/_rels/document.xml.rels", rels(OpcKit.ext("rId1", "http://plovercorp.com/rel/secret",
                "https://plovercorp.com/x")));
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()), "refused");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6");
        Check.eq(LogCode.OPC_RELATIONSHIP_TYPE_UNKNOWN, e.reason(), "reason");
        Check.eq(3L, e.numbers()[0], "the relationships part");
        Check.isFalse(PartNames.knownType("http://schemas.microsoft.com/office/"), "a base alone is no type");
    }

    @Test
    public void danglingInternalTargetsAreScrambled() throws Exception {
        ZipMaker z = OpcKit.minimal("");
        z.add("word/_rels/document.xml.rels", rels(
                rel("rId1", T + "image", "media/Quillborne.png"),
                rel("rId2", T + "image", "NULL"),
                rel("rId3", T + "image", "https://plovercorp.com/vantreck.png")));
        Map<String, byte[]> out = OpcKit.members(OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()).output());
        List<String[]> rs = relationships(out.get("word/_rels/document.xml.rels"));
        Check.isTrue(rs.get(0)[2].matches("[a-z]{5}/[A-Z][a-z]{9}\\.png"), "relative, scrambled: " + rs.get(0)[2]);
        Check.isTrue(rs.get(1)[2].matches("[A-Z]{4}"), "a word target scrambled: " + rs.get(1)[2]);
        Check.isTrue(OK_TARGET.matcher(rs.get(2)[2]).matches(), "absolute-looking target to the placeholder");
    }

    @Test
    public void nestedPackagesGoToTheirOwnHandlerOneLevelDown() throws Exception {
        ZipMaker inner = new ZipMaker();
        inner.add("[Content_Types].xml", types(def("rels", OpcKit.RELS_TYPE),
                over("/xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"),
                over("/xl/quillborne.xml", "application/x-vantreck+xml")));
        inner.add("_rels/.rels", rels(rel("rId1", T + "officeDocument", "xl/workbook.xml")));
        // M4-1 claims the workbook part: a part of an invented content type, at the index the workbook had, is the
        // unclaimed part now (the property tested is unchanged: the inner package's own handler runs and refuses)
        inner.add("xl/quillborne.xml", "<q xmlns=\"urn:s\"/>");
        inner.add("xl/workbook.xml", "<workbook xmlns=\"urn:s\"/>");
        ZipMaker outer = OpcKit.minimal(def("xlsx", OpcKit.XLSX_TYPE));
        outer.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "package", "embeddings/Vantreck.xlsx")));
        outer.add("word/embeddings/Vantreck.xlsx", inner.bytes());
        int[] depth = {0, 0};
        Budget counting = new Budget() {
            @Override
            public void member() {
            }

            @Override
            public void inflated(long d, long p, long c) {
            }

            @Override
            public void decoded(long d) {
            }

            @Override
            public void enter() {
                depth[0]++;
                depth[1] = Math.max(depth[1], depth[0]);
            }

            @Override
            public void leave() {
                depth[0]--;
            }

            @Override
            public void tick() {
            }
        };
        PartRegistry nestedOnly = new PartRegistry(List.of(new RemovalHandler(), new NestedPackageHandler(),
                new OpcKit.Copy()));
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> OpcKit.run(new OpcHandler(nestedOnly), outer.bytes(), "s", counting), "inner refused");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "the inner package's own handler ran");
        Check.eq(LogCode.POLICY_UNCLAIMED, e.reason(), "its unclaimed part");
        Check.eq(2L, e.numbers()[0], "inner index");
        Check.eq(1, depth[1], "one nesting level entered");
        Check.eq(0, depth[0], "and left");

        ZipMaker notPkg = OpcKit.minimal(def("xlsx", OpcKit.XLSX_TYPE));
        notPkg.add("word/_rels/document.xml.rels", rels(rel("rId1", T + "package", "embeddings/a.xlsx")));
        notPkg.add("word/embeddings/a.xlsx", "plain quillborne text");
        SanitizeException f = Check.fails(SanitizeException.class,
                () -> OpcKit.run(new OpcHandler(nestedOnly), notPkg.bytes()), "not a package");
        Check.eq(ExitCode.POLICY_VIOLATION, f.code(), "exit 6");
        Check.eq(LogCode.OPC_EMBEDDED_UNSUPPORTED, f.reason(), "reason");

        Check.isFalse(new NestedPackageHandler().claims(OpcKit.XLSX_TYPE, T + "oleObject", PartName.trusted("a.bin")),
                "an OLE object is not claimed (C7: the run fails)");
        Check.isFalse(new NestedPackageHandler().claims("application/zip", T + "package", PartName.trusted("a.zip")),
                "only Office package types");
    }

    @Test
    public void removablePatternsAreTheContractsOnly() {
        for (String n : List.of("word/vbaProject.bin", "xl/vbaProjectSignature.bin", "word/vbaData.xml",
                "customXml/item1.xml", "customXml/_rels/item1.xml.rels", "a/b/vbaProject.bin")) {
            Check.isTrue(RemovalHandler.removable(n), "removable: " + n);
        }
        for (String n : List.of("vbaProject.bin", "word/VBAProject.bin", "CustomXml/item1.xml", "xl/calcChain.xml",
                "docProps/thumbnail.jpeg", "xl/printerSettings/printerSettings1.bin", "word/myvbaProject.bin.x",
                "customXml/")) {
            Check.isFalse(RemovalHandler.removable(n), "kept or claimed elsewhere: " + n);
        }
    }

    @Test
    public void partNamesFollowTheModel() throws Exception {
        PartName p = PartName.ofMember("word/_rels/document.xml.rels", 0);
        Check.isTrue(p.isRelationships(), "relationships part");
        Check.eq("word/document.xml", p.sourceName(), "its source");
        Check.eq("rels", p.extension(), "extension");
        PartName root = PartName.ofMember("_rels/.rels", 0);
        Check.isTrue(root.isPackageRelationships() && root.sourceName() == null, "package relationships");
        Check.eq("rels", root.extension(), "OPC reads the extension after the first-character dot");
        Check.eq("word/_rels/document.xml.rels", PartName.relationshipsOf("word/document.xml"), "rels of a part");
        Check.eq("_rels/a.xml.rels", PartName.relationshipsOf("a.xml"), "rels of a root part");
        Check.eq("word/media/a%20b.png", PartName.resolve("word", "media/a%20b.png"), "escapes kept: matched as text");
        Check.eq("customXml/item1.xml", PartName.resolve("word", "../customXml/item1.xml"), "dot segments");
        Check.eq("word/x.xml", PartName.resolve("ppt/slides", "/word/x.xml"), "absolute");
        Check.eq(null, PartName.resolve("", "../x.xml"), "outside the package");
        Check.eq(null, PartName.resolve("", "http://x.example/a"), "a URL");
        Check.eq(null, PartName.resolve("", "a.xml#frag"), "a fragment");
        Check.eq("a%2Fb.xml", PartName.resolve("", "a%2Fb.xml"), "an escaped slash is text too");
        Check.eq(PartName.trusted("a b.png").decodedKey(), PartName.trusted("A%20b.png").decodedKey(),
                "the fallback key decodes");
        Check.eq("../media/x.png", PackagePlan.relative("word/sub", "word/media/x.png"), "relative up");
        Check.eq("x.xml", PackagePlan.relative("", "x.xml"), "from the root");
        Check.eq("word/x.xml", PackagePlan.relative("", "word/x.xml"), "into a folder");
        Check.eq("../../a.xml", PackagePlan.relative("p/q", "a.xml"), "to the root");
        Check.isTrue(PartNames.conventionalStem(List.of(T + "header"), "header12"), "ordinal");
        Check.isTrue(PartNames.conventionalStem(List.of(PartNames.STRICT + "header"), "Header"), "strict, case");
        Check.isFalse(PartNames.conventionalStem(List.of(T + "header"), "header1a"), "not an ordinal");
        Check.isFalse(PartNames.conventionalStem(List.of(T + "image"), "header1"), "another type's stem");
        Check.isFalse(PartNames.conventionalStem(List.of(T + "package"), "Microsoft_Excel_Worksheet"),
                "embedded packages have no conventional stem");
        Check.isFalse(PartNames.conventionalStem(List.of(), "document"), "nothing points at it");
    }

    @Test
    public void renamedNamesStayUniqueWithoutRegardToCase() throws Exception {
        ZipMaker z = OpcKit.minimal(def("png", "image/png"));
        StringBuilder rs = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            String n = "media/q" + (char) ('a' + i % 26) + (i / 26) + ".png";
            rs.append(rel("rId" + (i + 1), T + "image", n));
            z.add("word/" + n, PNG + i).stored();
        }
        z.add("word/_rels/document.xml.rels", rels(rs.toString()));
        Map<String, byte[]> out = OpcKit.members(OpcKit.run(new OpcHandler(OpcKit.copying()), z.bytes()).output());
        Set<String> seen = new HashSet<>();
        for (String n : out.keySet()) {
            Check.isTrue(seen.add(n.toLowerCase(Locale.ROOT)), "unique: " + n);
        }
        for (String[] r : relationships(out.get("word/_rels/document.xml.rels"))) {
            Check.isTrue(out.containsKey(PartName.resolve("word", r[2])), "resolves: " + r[2]);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    /** Content types by lower-cased override part name and by lower-cased extension. */
    private static Map<String, String> contentTypes(byte[] xml) throws SanitizeException {
        Map<String, String> m = new HashMap<>();
        for (XmlToken t : XmlScanner.scan(xml)) {
            if (t instanceof XmlToken.Start s) {
                String part = attr(s, "PartName");
                String ext = attr(s, "Extension");
                if (part != null) {
                    m.put(PartName.unescape(part).toLowerCase(Locale.ROOT), attr(s, "ContentType"));
                }
                if (ext != null) {
                    m.put(ext.toLowerCase(Locale.ROOT), attr(s, "ContentType"));
                }
            }
        }
        return m;
    }

    /** Each relationship as {Id, Type, Target, TargetMode}. */
    private static List<String[]> relationships(byte[] xml) throws SanitizeException {
        List<String[]> l = new ArrayList<>();
        for (XmlToken t : XmlScanner.scan(xml)) {
            if (t instanceof XmlToken.Start s && s.name().getLocalPart().equals("Relationship")) {
                l.add(new String[] {attr(s, "Id"), attr(s, "Type"), attr(s, "Target"), attr(s, "TargetMode")});
            }
        }
        return l;
    }

    private static String attr(XmlToken.Start s, String name) {
        for (XmlToken.Attr a : s.attributes()) {
            if (a.name().getLocalPart().equals(name) && a.name().getNamespaceURI().isEmpty()) {
                return a.value();
            }
        }
        return null;
    }

    private static String extOf(String n) {
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}

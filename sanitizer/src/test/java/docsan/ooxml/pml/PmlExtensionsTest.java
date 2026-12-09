package docsan.ooxml.pml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.image.ImageKit;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.ooxml.common.DrawingRules;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.Idents;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static docsan.ooxml.pml.PmlPartsTest.attrs;
import static docsan.ooxml.pml.PmlPartsTest.over;
import static docsan.ooxml.pml.PmlPartsTest.rel;
import static docsan.ooxml.pml.PmlPartsTest.rels;
import static docsan.ooxml.pml.PmlPartsTest.skeleton;

/**
 * The PowerPoint 2010 to 365 extension markup (work item H-1a): the p14, p15 and p1510 extensions of [MS-PPTX] and
 * the a14 and a16 extensions of [MS-ODRAWXML] that PowerPoint writes on presentations, slides, shapes, tables,
 * presentation properties and legacy comments, the Revision Information part, and the declarations PowerPoint writes
 * on its VML drawings. A hand-made presentation with every admitted extension goes through the standard registry in
 * strict mode: every planted word and every original id is gone, the published extension URIs and the flags,
 * resolutions and guide positions within their bounds are kept, pass 3 passes, the markup is unchanged, and a slide's
 * regenerated creation id is the one its modern comments anchor by. Extension names no rule admits are still refused.
 * Every word, number and GUID is invented; nothing here comes from a fixture or a corpus.
 */
public class PmlExtensionsTest {
    static final String P = PmlPartsTest.P;
    static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    static final String P15 = "http://schemas.microsoft.com/office/powerpoint/2012/main";
    static final String P1510 = "http://schemas.microsoft.com/office/powerpoint/2015/10/main";
    static final String A14 = "http://schemas.microsoft.com/office/drawing/2010/main";
    static final String A16 = "http://schemas.microsoft.com/office/drawing/2014/main";
    static final String PML = PmlPartsTest.PML;

    /** Every invented word planted in the sample, in any place. */
    static final List<String> WORDS = List.of("fallowcrest", "merrowdale", "quintonbrae", "selkirkhame",
            "ravensholt", "pemberleaf", "wickerstane", "thrushleigh", "hollinsgate", "orrisdown", "caddenmoor");

    /** The original random ids, GUID pieces and out-of-range numbers: none may survive. */
    static final List<String> IDS = List.of("3141592653", "2718281828", "1123581321", "1618033988", "1732050807",
            "2236067977", "4C2E9A71", "3E7A1C55", "71D5E2B9F4A0", "123456");

    /** The URIs [MS-PPTX] 2.2 publishes for the extensions pml.rules admits (sections, comments and H-1a). */
    static final Set<String> PML_URIS = Set.of("{521415D9-36F7-43E2-AB2F-B90AF26B5E84}",
            "{6950BFC3-D8DA-4A85-94F7-54DA5524770B}", "{DAA4B4D4-6D71-4841-9C94-3DE7FCFB9230}",
            "{2FDB2607-1784-4EEB-B798-7EB5836EED8A}", "{EC167BDD-8182-4AB7-AECC-EB403E3ABB37}",
            "{E76CE94A-603C-4142-B9EB-6D1370010A27}", "{D31A062A-798A-4329-ABDD-BBA856620510}",
            "{D42A27DB-BD31-4B8C-83A1-F6EECF244321}", "{BB962C8B-B14F-4D97-AF65-F5344CB8AC3E}",
            "{19B8F6BF-5375-455C-9EA6-DF929625EA0E}", "{C676402C-5697-4E1C-873F-D02D1690AC5C}",
            "{EFAFB233-063F-42B5-8137-9DF3F51BA10A}", "{2D200454-40CA-4A62-9FC3-DE9A4176ACB9}",
            "{DCECCB84-F9BA-43D5-87BE-67443E8EF086}", "{27BBF7A9-308A-43DC-89C8-2F10F3537804}",
            "{56416CCD-93CA-4268-BC5B-53C4BB910035}", "{620B2872-D7B9-4A21-9093-7833F8D536E1}",
            "{FD5EFAAD-0ECE-453E-9831-46B23BE46B34}");

    static QName q(String ns, String local) {
        return new QName(ns, local);
    }

    static QName a(String local) {
        return new QName("", local);
    }

    static String resource(String name) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/pml/" + name), StandardCharsets.UTF_8);
    }

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void eachExtensionIsAdmittedUnderAnExtensionOnly() {
        RuleSet r = PmlParts.rules();
        QName ext = q(P, "ext");
        for (QName n : List.of(q(P14, "creationId"), q(P14, "modId"), q(P14, "defaultImageDpi"),
                q(P14, "discardImageEditData"), q(P14, "showMediaCtrls"), q(P14, "laserClr"), q(P14, "media"),
                q(P15, "chartTrackingRefBased"), q(P15, "sldGuideLst"), q(P15, "notesGuideLst"),
                q(P15, "presenceInfo"), q(P15, "threadingInfo"))) {
            Check.isTrue(r.knows(ext, n), n + " inside p:ext");
            Check.isFalse(r.knows(q(P, "cSld"), n), n + " not outside an extension");
        }
        Check.isTrue(r.knows(q(P15, "sldGuideLst"), q(P15, "guide")) && r.knows(q(P15, "guide"), q(P15, "clr")),
                "guides and their colours");
        Check.isTrue(r.knows(q(P14, "media"), q(P14, "trim")) && r.knows(q(P14, "bmkLst"), q(P14, "bmk")),
                "media trims and bookmarks");
        Check.isTrue(r.knows(null, q(P1510, "revInfo")) && r.knows(q(P1510, "revLst"), q(P1510, "client")),
                "the Revision Information part");
        for (QName n : List.of(q(A14, "hiddenEffects"), q(A14, "hiddenScene3d"), q(A14, "hiddenSp3d"),
                q(A14, "shadowObscured"), q(A16, "rowId"), q(A16, "colId"))) {
            Check.isTrue(r.knowsName(n), n + " (DrawingML extension)");
        }
        // what H-1a does not admit stays unknown, so it is refused (exit 6)
        for (QName n : List.of(q(P14, "laserTraceLst"), q(P14, "browseMode"), q(P14, "showEvtLst"),
                q(P14, "vortex"), q(P14, "nvContentPartPr"), q(P15, "prstTrans"), q(P15, "isNarration"),
                q(A14, "imgProps"), q(A14, "imgLayer"), q(A16, "cxnDERefs"),
                q("http://schemas.microsoft.com/office/powerpoint/2015/main", "designElem"))) {
            Check.isFalse(r.knowsName(n), n + " is not admitted");
        }
    }

    @Test
    public void kindsFollowTheSchemaAndTheBounds() {
        RuleSet r = PmlParts.rules();
        QName ext = q(P, "ext");
        QName none = null;
        for (String id : List.of("creationId", "modId")) {
            Rule v = r.attrRule(ext, q(P14, id), a("val"));
            Check.isTrue(v.kind() == Kind.IDENT && v.shape() == Idents.Shape.UINT32, "p14:" + id + ": IDENT uint32");
        }
        for (String id : List.of("rowId", "colId")) {
            Rule v = r.attrRule(none, q(A16, id), a("val"));
            Check.isTrue(v.kind() == Kind.IDENT && v.shape() == Idents.Shape.UINT32, "a16:" + id + ": IDENT uint32");
        }
        Rule dpi = r.attrRule(ext, q(P14, "defaultImageDpi"), a("val"));
        Check.isTrue(dpi.kind() == Kind.KEEP_INT && dpi.min() == 0 && dpi.max() == 99999, "dpi: five digits");
        Rule pos = r.attrRule(q(P15, "sldGuideLst"), q(P15, "guide"), a("pos"));
        Check.isTrue(pos.kind() == Kind.KEEP_INT && pos.min() == -99999 && pos.max() == 99999, "guide position");
        Check.eq(Kind.TEXT, r.attrRule(q(P15, "notesGuideLst"), q(P15, "guide"), a("name")).kind(), "guide names");
        for (String flag : List.of("discardImageEditData", "showMediaCtrls")) {
            Check.eq(Kind.KEEP_BOOL, r.attrRule(ext, q(P14, flag), a("val")).kind(), flag);
        }
        Check.eq(Kind.KEEP_BOOL, r.attrRule(ext, q(P15, "chartTrackingRefBased"), a("val")).kind(), "chart tracking");
        Check.eq(Kind.KEEP_BOOL, r.attrRule(none, q(A14, "shadowObscured"), a("val")).kind(), "obscured shadow");
        Check.eq("author", r.attrRule(ext, q(P15, "presenceInfo"), a("userId")).scope(),
                "a legacy author's user id maps as the author's name");
        Check.eq(Rule.Ref.REL, r.attrRule(ext, q(P14, "media"),
                q("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "link")).ref(), "media links");
        Check.eq(Kind.TEXT, r.attrRule(q(P14, "media"), q(P14, "trim"), a("st")).kind(), "time offsets: no kind");
        Check.eq(Kind.DATE, r.attrRule(q(P1510, "revLst"), q(P1510, "client"), a("dt")).kind(), "revision dates");
        Check.eq(Idents.Shape.GUID, r.attrRule(q(P1510, "revLst"), q(P1510, "client"), a("id")).shape(),
                "client ids: GUIDs");
        Rule pml = r.attrRule(none, ext, a("uri"));
        Check.eq(PML_URIS, pml.vocabulary(), "exactly the published URIs of the admitted PowerPoint extensions");
        Rule dml = r.attrRule(none, q("http://schemas.openxmlformats.org/drawingml/2006/main", "ext"), a("uri"));
        for (String u : List.of("{53640926-AAD7-44d8-BBD7-CCE9431645EC}", "{0D108BD9-81ED-4DB2-BD59-A6C34878D82A}",
                "{9D8B030D-6E8A-4147-A177-3AD203B41FA5}")) {
            Check.isTrue(dml.vocabulary().contains(u), "DrawingML extension URI " + u);
        }
        Check.isFalse(dml.vocabulary().stream().anyMatch(u -> u.toUpperCase(Locale.ROOT).startsWith("{AF507438")),
                "no URI that was not found published");
        Check.isTrue(DrawingRules.load().knowsName(q(A16, "rowId")), "the DrawingML table, in every format");
    }

    @Test
    public void boundedNumbersAreKeptOnlyWithinTheirBounds() throws Exception {
        RuleSet r = PmlParts.rules();
        QName ext = q(P, "ext");
        ValueRewriter v = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {7}),
                AvoidSet.ofText("Fallowcrest")), new KeptTokens());
        Rule dpi = r.attrRule(ext, q(P14, "defaultImageDpi"), a("val"));
        for (String kept : List.of("0", "220", "32767")) {
            Check.eq(kept, v.rewrite(dpi, kept, null), "a resolution PowerPoint writes: " + kept);
        }
        String big = v.rewrite(dpi, "4294967", null);
        Check.isTrue(!big.equals("4294967") && big.matches("\\d{7}"), "beyond five digits: digits scrambled: " + big);
        Rule pos = r.attrRule(q(P15, "sldGuideLst"), q(P15, "guide"), a("pos"));
        Check.eq("-2160", v.rewrite(pos, "-2160", null), "a guide position");
        Check.isFalse(v.rewrite(pos, "-123456", null).contains("123456"), "six digits are not kept");
        Rule id = r.attrRule(ext, q(P14, "creationId"), a("val"));
        String drawn = v.rewrite(id, "3141592653", null);
        Check.isTrue(drawn.matches("\\d{10}") && Long.parseLong(drawn) <= 4294967295L && !drawn.equals("3141592653"),
                "a creation id is regenerated in its digit count within xsd:unsignedInt: " + drawn);
        Check.eq(drawn, v.rewrite(id, "+3141592653", null), "the same original, the same output");
        Rule bias = r.attrRule(ext, q(P15, "threadingInfo"), a("timeZoneBias"));
        Check.eq("-300", v.rewrite(bias, "-300", null), "a time zone bias in minutes");
        Rule tz = r.attrRule(q(P15, "threadingInfo"), q(P15, "parentCm"), a("idx"));
        Check.eq("3", v.rewrite(tz, "3", null), "a parent comment's index, as p:cm/@idx");
    }

    // ---- a presentation through the standard registry ---------------------------------------------------------------

    static final String MS = "http://schemas.microsoft.com/office/";

    /** The sample presentation; {@code replace} maps a resource name to other content for it. */
    static byte[] sample(Map<String, String> replace) throws IOException {
        return sample(replace, false);
    }

    /**
     * The sample presentation; with {@code comments} (review H-1a) also a second slide, the legacy comment authors
     * and one legacy comments part on each slide.
     */
    static byte[] sample(Map<String, String> replace, boolean comments) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + PmlPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + "<Default Extension=\"vml\" ContentType=\"application/vnd.openxmlformats-officedocument.vmlDrawing\"/>"
                + over("/ppt/presentation.xml", PML + "presentation.main+xml")
                + over("/ppt/slideMasters/slideMaster1.xml", PML + "slideMaster+xml")
                + over("/ppt/slideLayouts/slideLayout1.xml", PML + "slideLayout+xml")
                + over("/ppt/slides/slide1.xml", PML + "slide+xml")
                + over("/ppt/presProps.xml", PML + "presProps+xml")
                + over("/ppt/revisionInfo.xml", "application/vnd.ms-powerpoint.revisioninfo+xml")
                + over("/ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml")
                + (comments ? over("/ppt/slides/slide2.xml", PML + "slide+xml")
                        + over("/ppt/commentAuthors.xml", PML + "commentAuthors+xml")
                        + over("/ppt/comments/comment1.xml", PML + "comments+xml")
                        + over("/ppt/comments/comment2.xml", PML + "comments+xml") : "")
                + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "ppt/presentation.xml")));
        z.add("ppt/presentation.xml", comments ? part(replace, "ext-presentation.xml").replace(
                "<p:sldId id=\"256\" r:id=\"rId2\"/>", "<p:sldId id=\"256\" r:id=\"rId2\"/><p:sldId id=\"257\" "
                        + "r:id=\"rId6\"/>") : part(replace, "ext-presentation.xml"));
        z.add("ppt/_rels/presentation.xml.rels", rels(rel("rId1", "slideMaster", "slideMasters/slideMaster1.xml"),
                rel("rId2", "slide", "slides/slide1.xml"), rel("rId3", "presProps", "presProps.xml"),
                rel("rId4", "theme", "theme/theme1.xml"),
                "<Relationship Id=\"rId5\" Type=\"" + MS + "2015/10/relationships/revisionInfo\" "
                        + "Target=\"revisionInfo.xml\"/>",
                comments ? rel("rId6", "slide", "slides/slide2.xml")
                        + rel("rId7", "commentAuthors", "commentAuthors.xml") : ""));
        z.add("ppt/slideMasters/slideMaster1.xml", resource("slideMaster1.xml"));
        z.add("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels(
                rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "theme", "../theme/theme1.xml")));
        z.add("ppt/slideLayouts/slideLayout1.xml", resource("slideLayout1.xml"));
        z.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels(
                rel("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")));
        z.add("ppt/slides/slide1.xml", part(replace, "ext-slide.xml"));
        z.add("ppt/slides/_rels/slide1.xml.rels", rels(
                rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "vmlDrawing", "../drawings/vmlDrawing1.vml"),
                "<Relationship Id=\"rId3\" Type=\"" + PmlPartsTest.T + "video\" Target=\"file:///C:/Users/Thrushleigh/"
                        + "Wickerstane.mp4\" TargetMode=\"External\"/>",
                rel("rId4", "image", "../media/image1.png"),
                comments ? rel("rId5", "comments", "../comments/comment1.xml") : ""));
        if (comments) {
            z.add("ppt/slides/slide2.xml", resource("slide2.xml"));
            z.add("ppt/slides/_rels/slide2.xml.rels", rels(rel("rId1", "slideLayout",
                    "../slideLayouts/slideLayout1.xml"), rel("rId2", "comments", "../comments/comment2.xml")));
            z.add("ppt/commentAuthors.xml", part(replace, "ext-commentAuthors.xml"));
            z.add("ppt/comments/comment1.xml", part(replace, "ext-comment1.xml"));
            z.add("ppt/comments/comment2.xml", part(replace, "ext-comment2.xml"));
        }
        z.add("ppt/drawings/vmlDrawing1.vml", part(replace, "ext-vmlDrawing.vml"));
        z.add("ppt/presProps.xml", part(replace, "ext-presProps.xml"));
        z.add("ppt/revisionInfo.xml", part(replace, "revisionInfo.xml"));
        z.add("ppt/theme/theme1.xml", Files.readString(TestPaths.resource("docsan/ooxml/common/theme.xml"),
                StandardCharsets.UTF_8));
        z.add("ppt/media/image1.png", ImageKit.png(32, 24, 8, 2, false, null));
        return z.bytes();
    }

    static String part(Map<String, String> replace, String name) throws IOException {
        return replace.containsKey(name) ? replace.get(name) : resource(name);
    }

    static PmlPartsTest.Run strict() throws Exception {
        return PmlPartsTest.run(sample(Map.of()), Options.Strictness.STRICT);
    }

    @Test
    public void everyPlantedWordAndIdIsGoneAndPassThreePasses() throws Exception {
        PmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            for (String id : IDS) {
                Check.isFalse(e.getValue().toUpperCase(Locale.ROOT).contains(id), "original in " + e.getKey() + ": " + id);
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : List.of("ppt/revisionInfo.xml", "ppt/presProps.xml", "ppt/drawings/vmlDrawing1.vml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void markupAndPublishedConstantsAreKept() throws Exception {
        PmlPartsTest.Run r = strict();
        Map<String, String> parts = Map.of("ppt/presentation.xml", "ext-presentation.xml",
                "ppt/slides/slide1.xml", "ext-slide.xml", "ppt/presProps.xml", "ext-presProps.xml",
                "ppt/revisionInfo.xml", "revisionInfo.xml", "ppt/drawings/vmlDrawing1.vml", "ext-vmlDrawing.vml");
        for (Map.Entry<String, String> e : parts.entrySet()) {
            Check.eq(skeleton(resource(e.getValue())), skeleton(r.part(e.getKey())), "skeleton of " + e.getKey());
        }
        String props = r.part("ppt/presProps.xml");
        Check.eq(List.of("0"), attrs(props, "p14:discardImageEditData", "val"), "flags kept");
        Check.eq(List.of("220"), attrs(props, "p14:defaultImageDpi", "val"), "a resolution kept");
        Check.eq(List.of("1"), attrs(props, "p14:showMediaCtrls", "val"), "media controls kept");
        Check.eq(List.of("1"), attrs(props, "p15:chartTrackingRefBased", "val"), "chart tracking kept");
        Check.eq(List.of("FF0000"), attrs(props, "a:srgbClr", "val"), "the laser colour kept");
        List<String> uris = new ArrayList<>();
        for (String part : List.of(props, r.part("ppt/presentation.xml"), r.part("ppt/slides/slide1.xml"))) {
            uris.addAll(attrs(part, "p:ext", "uri"));
        }
        Check.isTrue(PML_URIS.containsAll(uris) && uris.size() == 11, "every published URI kept: " + uris);
        String pres = r.part("ppt/presentation.xml");
        Check.eq(List.of("2160", "2880"), List.of(attrs(pres, "p15:guide", "pos").get(0),
                attrs(pres, "p15:guide", "pos").get(2)), "guide positions within five digits kept");
        Check.eq(List.of("1", "2", "1"), attrs(pres, "p15:guide", "id"), "guide numbers kept");
        Check.eq(List.of("horz", "horz"), attrs(pres, "p15:guide", "orient"), "orientations kept");
        String slide = r.part("ppt/slides/slide1.xml");
        Check.eq(List.of("{909E8E84-426E-40DD-AFC4-6F175D3DCCD1}", "{53640926-AAD7-44D8-BBD7-CCE9431645EC}"),
                attrs(slide, "a:ext", "uri").stream().filter(u -> u.startsWith("{909E") || u.startsWith("{5364"))
                        .toList(), "published DrawingML URIs kept");
        Check.isFalse(slide.contains("AF507438"), "an unpublished URI is regenerated");
        Check.eq(List.of("1"), attrs(slide, "a14:shadowObscured", "val"), "an obscured shadow kept");
        Check.eq(List.of("1250"), attrs(slide, "p:transition", "p14:dur"), "p14:dur in the Choice branch");
        Check.isTrue(slide.contains("<mc:Choice Requires=\"p14\">") && slide.contains("mc:Ignorable=\"p14 a14 a16\""),
                "the compatibility block and its prefixes");
        List<String> ids = new ArrayList<>(attrs(slide, "p14:creationId", "val"));
        ids.addAll(attrs(slide, "p14:modId", "val"));
        ids.addAll(attrs(slide, "a16:rowId", "val"));
        ids.addAll(attrs(slide, "a16:colId", "val"));
        Check.eq(6, ids.size(), "six random ids");
        for (String id : ids) {
            Check.isTrue(id.matches("\\d{10}") && Long.parseLong(id) <= 4294967295L, "regenerated in shape: " + id);
        }
        String rev = r.part("ppt/revisionInfo.xml");
        Check.eq(List.of("12", "4"), attrs(rev, "p1510:client", "v"), "revision counters kept");
        Check.isTrue(attrs(rev, "p1510:client", "id").get(0).matches("\\{[0-9A-F-]{36}}"), "a GUID stays a GUID");
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), PmlPartsTest.run(sample(Map.of()), Options.Strictness.STANDARD).members(),
                "no warning-class event in the sample");
    }

    /** A slide's regenerated creation id is the one a modern comment's slide moniker names (M5-2's cId). */
    @Test
    public void creationIdsStillMatchTheirCommentAnchors() throws Exception {
        String slide = PmlAnnotationsTest.resource("annotated-slide.xml").replace("</p:custDataLst></p:cSld>",
                "</p:custDataLst><p:extLst><p:ext uri=\"{BB962C8B-B14F-4D97-AF65-F5344CB8AC3E}\"><p14:creationId "
                        + "xmlns:p14=\"" + P14 + "\" val=\"1840937265\"/></p:ext></p:extLst></p:cSld>");
        Check.isTrue(slide.contains("p14:creationId"), "the sample slide takes the extension");
        String authors = PmlAnnotationsTest.resource("commentAuthors.xml").replace("clrIdx=\"1\"/>",
                "clrIdx=\"1\"><p:extLst><p:ext uri=\"{19B8F6BF-5375-455C-9EA6-DF929625EA0E}\"><p15:presenceInfo "
                        + "xmlns:p15=\"" + P15 + "\" userId=\"Wexmoor Danby\" providerId=\"None\"/></p:ext></p:extLst>"
                        + "</p:cmAuthor>");
        String comments = PmlAnnotationsTest.resource("comment1.xml").replace("</p:text>", "</p:text><p:extLst>"
                + "<p:ext uri=\"{C676402C-5697-4E1C-873F-D02D1690AC5C}\"><p15:threadingInfo xmlns:p15=\"" + P15
                + "\" timeZoneBias=\"-60\"><p15:parentCm authorId=\"1\" idx=\"1\"/></p15:threadingInfo></p:ext>"
                + "</p:extLst>");
        PmlPartsTest.Run r = PmlPartsTest.run(PmlAnnotationsTest.sample(Map.of("annotated-slide.xml", slide,
                "commentAuthors.xml", authors, "comment1.xml", comments)), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : PmlAnnotationsTest.WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
        }
        String created = attrs(r.part("ppt/slides/slide1.xml"), "p14:creationId", "val").get(0);
        Check.eq(attrs(PmlAnnotationsTest.modern(r), "pc:sldMk", "cId").get(0), created,
                "the comment anchor names the slide's regenerated creation id");
        String out = r.part("ppt/commentAuthors.xml");
        Check.eq(attrs(out, "p:cmAuthor", "name").get(1), attrs(out, "p15:presenceInfo", "userId").get(0),
                "a user id equal to the name maps as the name");
        Check.eq(List.of("None"), attrs(out, "p15:presenceInfo", "providerId"), "the provider kept");
        String cm = r.part("ppt/comments/comment1.xml");
        Check.eq(List.of("-60"), attrs(cm, "p15:threadingInfo", "timeZoneBias"), "the time zone bias kept");
        Check.eq(List.of("1"), attrs(cm, "p15:parentCm", "authorId"), "the parent comment's author kept");
    }

    /**
     * Review H-1a: the five legacy comment numbers that link authors, comments and replies (p:cmAuthor/@id and
     * @lastIdx, p:cm/@authorId and @idx, p15:parentCm/@authorId and @idx) keep a value within five digits; a longer
     * one is regenerated, the same original to the same output in every part, so replies keep their parent and
     * authors keep their comments.
     */
    @Test
    public void legacyCommentNumbersKeepFiveDigitsAndTheirLinks() throws Exception {
        PmlPartsTest.Run r = PmlPartsTest.run(sample(Map.of(), true), Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            for (String n : List.of("192837465", "918273645", "564738291", "caddenmoor", "ashlingrove", "brindleshaw")) {
                Check.isFalse(e.getValue().toLowerCase(Locale.ROOT).contains(n), "original in " + e.getKey() + ": " + n);
            }
        }
        String authors = r.part("ppt/commentAuthors.xml");
        String c1 = r.part("ppt/comments/comment1.xml");
        String c2 = r.part("ppt/comments/comment2.xml");
        List<String> ids = attrs(authors, "p:cmAuthor", "id");
        List<String> last = attrs(authors, "p:cmAuthor", "lastIdx");
        Check.eq("3", ids.get(1), "a small author id kept");
        Check.eq("2", last.get(1), "a small last index kept");
        String big = ids.get(0);
        String bigIdx = last.get(0);
        String other = attrs(c2, "p:cm", "idx").get(1);
        for (String v : List.of(big, bigIdx, other)) {
            Check.isTrue(v.matches("[1-9]\\d{8}"), "regenerated in its digit count, beyond five digits: " + v);
        }
        Check.isTrue(!big.equals(bigIdx) && !bigIdx.equals(other) && !big.equals(other), "distinct originals stay distinct");
        Check.eq(List.of(big, "3"), attrs(c1, "p:cm", "authorId"), "comments keep their authors (part 1)");
        Check.eq(List.of(bigIdx, "1"), attrs(c1, "p:cm", "idx"), "and their indexes");
        Check.eq(List.of("3", big), attrs(c2, "p:cm", "authorId"), "comments keep their authors (part 2)");
        Check.eq(List.of("2", other), attrs(c2, "p:cm", "idx"), "and their indexes");
        Check.eq(List.of(big, "3"), attrs(c2, "p15:parentCm", "authorId"), "replies keep their parent's author");
        Check.eq(List.of(bigIdx, "1"), attrs(c2, "p15:parentCm", "idx"), "and their parent's index, across parts");
        Check.eq(r.members(), PmlPartsTest.run(sample(Map.of(), true), Options.Strictness.STANDARD).members(),
                "standard gives the same output");
    }

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> PmlPartsTest.run(sample(Map.of(part, content)),
                Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void extensionMarkupNoRuleAdmitsIsStillRefused() throws Exception {
        String slide = resource("ext-slide.xml");
        SanitizeException e = refused("ext-slide.xml", slide.replace("<p14:creationId val=\"3141592653\"/>",
                "<p14:creationId val=\"3141592653\"/><p14:laserTraceLst/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "laser traces are not admitted");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a foreign name");
        e = refused("ext-slide.xml", slide.replace("<a14:shadowObscured val=\"1\"/>",
                "<a14:shadowObscured val=\"1\"/><a14:imgProps/>"));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "picture effects are not admitted");
        e = refused("ext-presentation.xml", resource("ext-presentation.xml").replace("userDrawn=\"1\"",
                "userDrawn=\"1\" locked=\"1\""));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an attribute the schema does not give a guide");
        e = refused("ext-slide.xml", slide.replace("<p:extLst><p:ext uri=\"{BB962C8B-B14F-4D97-AF65-F5344CB8AC3E}\">"
                + "<p14:creationId val=\"3141592653\"/></p:ext></p:extLst>", "<p14:creationId val=\"3141592653\"/>"));
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "a creation id outside an extension: no rule expects it there");
        e = refused("revisionInfo.xml", resource("revisionInfo.xml").replace("</p1510:revLst>",
                "</p1510:revLst><p1510:note/>"));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a name the revision schema does not have");
        e = refused("ext-vmlDrawing.vml", resource("ext-vmlDrawing.vml").replace("xmlns:oa=",
                "xmlns:qq=\"urn:schemas-microsoft-com:office:activation\" xmlns:oa="));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an unconventional prefix is still refused");
    }
}

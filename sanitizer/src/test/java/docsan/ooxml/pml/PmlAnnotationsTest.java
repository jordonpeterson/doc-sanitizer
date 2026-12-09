package docsan.ooxml.pml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.image.ImageKit;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.text.Uni;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static docsan.ooxml.pml.PmlPartsTest.attrs;
import static docsan.ooxml.pml.PmlPartsTest.over;
import static docsan.ooxml.pml.PmlPartsTest.rel;
import static docsan.ooxml.pml.PmlPartsTest.rels;
import static docsan.ooxml.pml.PmlPartsTest.skeleton;

/**
 * Comments, sections, tags, media, links and actions (M5-2): a hand-made presentation with a custom show, two
 * sections, hyperlink actions with and without parameters, a linked video with its poster frame, slide tags, legacy
 * comment authors and comments, and modern comments with their authors (every anchor kind, a reply, a task) goes
 * through the standard registry in strict mode. Every planted word is gone, pass 3 passes, the markup is unchanged,
 * the links between parts still hold (authors, comment anchors, sections, custom shows) and the extension markup no
 * rule admits is refused. Every word is invented; nothing here comes from a fixture.
 */
public class PmlAnnotationsTest {
    static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    static final String P188 = "http://schemas.microsoft.com/office/powerpoint/2018/8/main";
    static final String PC = "http://schemas.microsoft.com/office/powerpoint/2013/main/command";
    static final String AC = "http://schemas.microsoft.com/office/drawing/2013/main/command";
    static final String PML = PmlPartsTest.PML;
    static final String MS = "http://schemas.microsoft.com/office/2018/10/relationships/";

    /** Every invented word planted in the sample, in any place. */
    static final List<String> WORDS = List.of("quillmarsh", "saltercombe", "fernhallow", "gildersleeve", "tamberlyn",
            "oakhurst", "pellingham", "thornbury", "quillbarrowverb", "wraybrook", "ellerdine", "hollowbeck", "fennick",
            "wexmoor", "danby", "drummlow", "kestrelford", "ashvale", "corrowmere", "larkspurne", "mistlecombe",
            "pennard", "kettlemoor", "quellmoor", "brackenholt", "marrowdene", "lindmere", "thistlebury", "haverlund",
            "oswaldby", "4417", "wendlebury", "1840937265", "2633453893");

    /** The original GUIDs: none may survive. */
    static final List<String> GUIDS = List.of("7D1C2A3B", "2B3C4D5E", "5A6B7C8D", "6B7C8D9E", "7C8D9E0F", "8D9E0F1A",
            "9E0F1A2B", "A1B2C3D4", "3F2A6C1D", "0C9D8E7F", "0A1B2C3D", "1B2C3D4E");

    static final Pattern GUID = Pattern.compile("\\{[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}}");

    static String resource(String name) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/pml/" + name), StandardCharsets.UTF_8);
    }

    static String part(Map<String, String> replace, String name) throws IOException {
        return replace.containsKey(name) ? replace.get(name) : resource(name);
    }

    /** The sample presentation; {@code replace} maps a resource name to other content for it. */
    static byte[] sample(Map<String, String> replace) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + PmlPartsTest.CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + over("/ppt/presentation.xml", PML + "presentation.main+xml")
                + over("/ppt/slideMasters/slideMaster1.xml", PML + "slideMaster+xml")
                + over("/ppt/slideLayouts/slideLayout1.xml", PML + "slideLayout+xml")
                + over("/ppt/slides/slide1.xml", PML + "slide+xml")
                + over("/ppt/slides/slide2.xml", PML + "slide+xml")
                + over("/ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml")
                + over("/ppt/commentAuthors.xml", PML + "commentAuthors+xml")
                + over("/ppt/comments/comment1.xml", PML + "comments+xml")
                + over("/ppt/tags/tag1.xml", PML + "tags+xml")
                + over("/ppt/authors.xml", "application/vnd.ms-powerpoint.authors+xml")
                + over("/ppt/comments/modernComment_100_5A6B7C8D.xml", "application/vnd.ms-powerpoint.comments+xml")
                + over("/ppt/comments/modernComment_101_0A1B2C3D.xml", "application/vnd.ms-powerpoint.comments+xml")
                + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "ppt/presentation.xml")));
        z.add("ppt/presentation.xml", part(replace, "annotated-presentation.xml"));
        z.add("ppt/_rels/presentation.xml.rels", rels(rel("rId1", "slideMaster", "slideMasters/slideMaster1.xml"),
                rel("rId2", "slide", "slides/slide1.xml"), rel("rId3", "slide", "slides/slide2.xml"),
                rel("rId4", "theme", "theme/theme1.xml"), rel("rId5", "commentAuthors", "commentAuthors.xml"),
                "<Relationship Id=\"rId6\" Type=\"" + MS + "authors\" Target=\"authors.xml\"/>"));
        z.add("ppt/slideMasters/slideMaster1.xml", resource("slideMaster1.xml"));
        z.add("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels(
                rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "theme", "../theme/theme1.xml")));
        z.add("ppt/slideLayouts/slideLayout1.xml", resource("slideLayout1.xml"));
        z.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels(
                rel("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")));
        z.add("ppt/slides/slide1.xml", part(replace, "annotated-slide.xml"));
        z.add("ppt/slides/_rels/slide1.xml.rels", rels(
                rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                "<Relationship Id=\"rId4\" Type=\"" + PmlPartsTest.T + "hyperlink\" Target=\"file:///\\\\oswaldby\\"
                        + "decks\\Saltercombe.pptx\" TargetMode=\"External\"/>",
                "<Relationship Id=\"rId5\" Type=\"" + PmlPartsTest.T + "video\" Target=\"file:///C:/Users/Oswaldby/"
                        + "Wraybrook.mp4\" TargetMode=\"External\"/>",
                rel("rId6", "image", "../media/image1.png"),
                rel("rId7", "tags", "../tags/tag1.xml"),
                "<Relationship Id=\"rId8\" Type=\"" + MS + "comments\" "
                        + "Target=\"../comments/modernComment_100_5A6B7C8D.xml\"/>"));
        z.add("ppt/slides/slide2.xml", resource("slide2.xml").replace("</p:sld>", "<p:extLst><p:ext uri=\"{6950BFC3-"
                + "D8DA-4A85-94F7-54DA5524770B}\"><p188:commentRel xmlns:p188=\"" + P188 + "\" r:id=\"rId3\"/></p:ext>"
                + "</p:extLst></p:sld>"));
        z.add("ppt/slides/_rels/slide2.xml.rels", rels(rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "comments", "../comments/comment1.xml"),
                "<Relationship Id=\"rId3\" Type=\"" + MS + "comments\" "
                        + "Target=\"../comments/modernComment_101_0A1B2C3D.xml\"/>"));
        z.add("ppt/theme/theme1.xml", Files.readString(TestPaths.resource("docsan/ooxml/common/theme.xml"),
                StandardCharsets.UTF_8));
        z.add("ppt/commentAuthors.xml", part(replace, "commentAuthors.xml"));
        z.add("ppt/comments/comment1.xml", part(replace, "comment1.xml"));
        z.add("ppt/tags/tag1.xml", part(replace, "tag1.xml"));
        z.add("ppt/authors.xml", part(replace, "authors.xml"));
        z.add("ppt/comments/modernComment_100_5A6B7C8D.xml", part(replace, "modernComment.xml"));
        z.add("ppt/comments/modernComment_101_0A1B2C3D.xml", part(replace, "modernComment2.xml"));
        z.add("ppt/media/image1.png", ImageKit.png(32, 24, 8, 2, false, null));
        return z.bytes();
    }

    static PmlPartsTest.Run strict() throws Exception {
        return PmlPartsTest.run(sample(Map.of()), Options.Strictness.STRICT);
    }

    /** The first modern comments part (its name is not conventional, so it is found by content). */
    static String modern(PmlPartsTest.Run r) {
        return modernParts(r).get(0);
    }

    /** The modern comments parts, in member order: the one of slide 1 first. */
    static List<String> modernParts(PmlPartsTest.Run r) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            if (e.getKey().startsWith("ppt/comments/") && e.getValue().contains("<p188:cmLst")) {
                out.add(e.getValue());
            }
        }
        Check.eq(2, out.size(), "two modern comments parts");
        return out;
    }

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void extensionMarkupIsAdmittedOnlyWhereTheSchemaPutsIt() {
        RuleSet r = PmlParts.rules();
        QName ext = new QName(PmlPartsTest.P, "ext");
        Check.isTrue(r.knows(ext, new QName(P14, "sectionLst")), "p14:sectionLst inside p:ext");
        Check.isFalse(r.knows(new QName(PmlPartsTest.P, "presentation"), new QName(P14, "sectionLst")),
                "and nowhere else");
        Check.isTrue(r.knows(ext, new QName(P188, "commentRel")), "p188:commentRel inside p:ext");
        Check.isTrue(r.knows(null, new QName(P188, "cmLst")) && r.knows(null, new QName(P188, "authorLst")),
                "the two part roots");
        Check.isFalse(r.knows(new QName(P188, "cmLst"), new QName(P188, "author")), "an author is not a comment");
        Check.isTrue(r.knows(new QName(AC, "txMkLst"), new QName(AC, "txMk")), "a text range in its list");
        Check.isFalse(r.knows(new QName(AC, "deMkLst"), new QName(AC, "txMk")), "not in a drawing-element list");
        Check.isFalse(r.knowsName(new QName(AC, "tcMk")), "table-cell monikers are not admitted");
        // H-1a admitted p14:creationId and p15:threadingInfo (PmlExtensionsTest); the names it does not admit:
        Check.isFalse(r.knowsName(new QName(P14, "laserTraceLst")), "other p14 markup is still not covered");
        Check.isFalse(r.knowsName(new QName("http://schemas.microsoft.com/office/powerpoint/2012/main",
                "prstTrans")), "p15 markup H-1a does not admit");
        QName none = null;
        Rule uri = r.attrRule(none, ext, new QName("", "uri"));
        Check.isTrue(uri.kind() == Kind.IDENT && uri.vocabulary().contains("{521415D9-36F7-43E2-AB2F-B90AF26B5E84}")
                && uri.vocabulary().contains("{6950BFC3-D8DA-4A85-94F7-54DA5524770B}")
                && uri.vocabulary().equals(PmlExtensionsTest.PML_URIS),
                "exactly the extension URIs whose content is covered (H-1a added its own)");
        Rule assigned = r.attrRule(new QName(P188, "cmLst"), new QName(P188, "cm"), new QName("", "assignedTo"));
        Check.isTrue(assigned.kind() == Kind.IDENT && assigned.list(), "assignedTo: a list of GUIDs");
        Check.eq("author", r.attrRule(new QName(P188, "authorLst"), new QName(P188, "author"),
                new QName("", "name")).scope(), "modern authors share the legacy authors' scope");
        Check.eq(Kind.TEXT, r.attrRule(none, new QName(PmlPartsTest.P, "tag"), new QName("", "name")).kind(),
                "tag names are customer data");
        Rule action = r.attrRule(none, new QName("http://schemas.openxmlformats.org/drawingml/2006/main",
                "hlinkClick"), new QName("", "action"));
        Check.isTrue(action.kind() == Kind.URL && action.args().equals(List.of("ppaction")), "hyperlink actions");
    }

    /** The output id of the relationship of type {@code type} (the last segment) in the relationships part. */
    static String relId(String rels, String type) {
        Matcher m = Pattern.compile("Id=\"(rId\\d+)\" Type=\"[^\"]*/" + type + "\"").matcher(rels);
        Check.isTrue(m.find(), "relationship " + type);
        return m.group(1);
    }

    // ---- a presentation through the standard registry ---------------------------------------------------------------

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        PmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            for (String g : GUIDS) {
                Check.isFalse(e.getValue().contains(g), "original GUID in " + e.getKey() + ": " + g);
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : List.of("ppt/commentAuthors.xml", "ppt/comments/comment1.xml", "ppt/tags/tag1.xml",
                "ppt/authors.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
        Check.isTrue(actions.contains("ppt/media/image1.png replaced"), "the poster frame is replaced: " + actions);
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        PmlPartsTest.Run r = strict();
        Map<String, String> parts = Map.of("ppt/presentation.xml", "annotated-presentation.xml",
                "ppt/slides/slide1.xml", "annotated-slide.xml", "ppt/commentAuthors.xml", "commentAuthors.xml",
                "ppt/comments/comment1.xml", "comment1.xml", "ppt/tags/tag1.xml", "tag1.xml",
                "ppt/authors.xml", "authors.xml");
        for (Map.Entry<String, String> e : parts.entrySet()) {
            Check.eq(skeleton(resource(e.getValue())), skeleton(r.part(e.getKey())), "skeleton of " + e.getKey());
        }
        Check.eq(skeleton(resource("modernComment.xml")), skeleton(modern(r)), "skeleton of the modern comments");
        Check.eq(skeleton(resource("modernComment2.xml")), skeleton(modernParts(r).get(1)), "and of the second part");
    }

    @Test
    public void sectionsAndCustomShows() throws Exception {
        String pres = strict().part("ppt/presentation.xml");
        Check.eq(List.of("{521415D9-36F7-43E2-AB2F-B90AF26B5E84}"), attrs(pres, "p:ext", "uri"),
                "the section extension's URI is kept");
        List<String> names = attrs(pres, "p14:section", "name");
        Check.isTrue(names.get(0).matches("[A-Z][a-z]{9} [A-Z][a-z]{6}") && names.get(1).matches("[A-Z][a-z]{11}"),
                "section names scrambled in shape: " + names);
        List<String> ids = attrs(pres, "p14:section", "id");
        Check.isTrue(ids.stream().allMatch(i -> GUID.matcher(i).matches()), "section ids are GUIDs: " + ids);
        Check.isFalse(ids.get(0).equals(ids.get(1)), "distinct sections keep distinct ids");
        Check.eq(List.of("256", "257"), attrs(pres, "p14:sldId", "id"), "the slides a section lists");
        List<String> shows = attrs(pres, "p:custShow", "name");
        Check.isTrue(shows.get(0).matches("[A-Z][a-z]{9} [A-Z][a-z]{5}"), "custom show name: " + shows);
        Check.eq(List.of("0", "1"), attrs(pres, "p:custShow", "id"), "custom show ids");
        Check.eq(List.of("rId3", "rId2", "rId2"), attrs(pres, "p:sld", "r:id"), "custom show slides mapped");
    }

    @Test
    public void hyperlinkActionsKeepTheirVerbsAndScrambleTheirParameters() throws Exception {
        PmlPartsTest.Run r = strict();
        String s1 = r.part("ppt/slides/slide1.xml");
        List<String> actions = attrs(s1, "a:hlinkClick", "action");
        Check.eq("ppaction://customshow?id=1&amp;return=true", actions.get(0),
                "custom show: verb, names, the show's id (as custShow/@id) and 'true' kept");
        Check.isTrue(actions.get(1).matches("ppaction://macro\\?name=[A-Z][a-z]{8}"), "macro name: " + actions.get(1));
        Check.eq("ppaction://hlinkshowjump?jump=nextslide", actions.get(2), "a listed jump is kept");
        Check.isTrue(actions.get(3).matches("ppaction://hlinkshowjump\\?jump=\\d{4}"), "slide number: " + actions.get(3));
        Check.isTrue(actions.get(4).matches("ppaction://hlinkpres\\?slideindex=\\d"), "slide index: " + actions.get(4));
        Check.isFalse(actions.get(5).startsWith("ppaction://"), "an unknown verb is scrambled whole: " + actions.get(5));
        Check.eq("ppaction://ole?verb=" + actions.get(6).substring(actions.get(6).length() - 1), actions.get(6),
                "an OLE verb's number");
        Check.isTrue(actions.get(7).matches("ppaction://hlinkshowjump\\?jump=[A-Z][a-z]{8}"),
                "a jump that is not a listed word: " + actions.get(7));
        String hover = attrs(s1, "a:hlinkHover", "action").get(0);
        Check.isTrue(hover.matches("ppaction://hlinkshowjump\\?jump=nextslide&amp;[A-Z][a-z]{9}=\\d"),
                "a parameter the verb does not have is scrambled: " + hover);
        String rels = r.part("ppt/slides/_rels/slide1.xml.rels");
        Matcher video = Pattern.compile("Type=\"[^\"]*/video\" Target=\"([^\"]*)\"").matcher(rels);
        Check.isTrue(video.find() && video.group(1).startsWith("https://example.invalid/"),
                "the linked video goes to the placeholder host (C3)");
    }

    @Test
    public void legacyCommentsAndTags() throws Exception {
        PmlPartsTest.Run r = strict();
        String authors = r.part("ppt/commentAuthors.xml");
        List<String> names = attrs(authors, "p:cmAuthor", "name");
        Check.isTrue(names.get(0).matches("[A-Z][a-z]{9} [A-Z][a-z]{6}"), "author scrambled in shape: " + names);
        Check.eq(List.of("0", "1"), attrs(authors, "p:cmAuthor", "id"), "author ids");
        Check.eq(List.of("1", "0"), attrs(authors, "p:cmAuthor", "lastIdx"), "last indexes");
        String comments = r.part("ppt/comments/comment1.xml");
        Check.eq(List.of("0"), attrs(comments, "p:cm", "authorId"), "a comment names its author");
        String dt = attrs(comments, "p:cm", "dt").get(0);
        Check.isTrue(!dt.equals("2031-12-05T09:14:27.512") && Uni.mask(dt).equals(Uni.mask("2031-12-05T09:14:27.512")),
                "the date moved and kept its shape: " + dt);
        Matcher text = Pattern.compile("<p:text>([^<]*)</p:text>").matcher(comments);
        Check.isTrue(text.find() && Uni.mask(text.group(1)).equals(Uni.mask(
                "Drummlow should check the Kestrelford figures")), "comment text scrambled in shape");
        String tags = r.part("ppt/tags/tag1.xml");
        List<String> tagNames = attrs(tags, "p:tag", "name");
        Check.isTrue(tagNames.get(0).matches("[A-Z]{7}_[A-Z]{5}") && tagNames.get(1).matches("[A-Z]{6}"),
                "tag names are scrambled, even a name an application might use: " + tagNames);
        Check.isTrue(attrs(tags, "p:tag", "val").get(0).matches("[A-Z][a-z]{9} [a-z]{7}"), "tag values");
        String s1 = r.part("ppt/slides/slide1.xml");
        Check.eq(List.of(relId(r.part("ppt/slides/_rels/slide1.xml.rels"), "tags")), attrs(s1, "p:tags", "r:id"),
                "the slide still points at its tags");
    }

    @Test
    public void modernCommentsKeepTheirLinks() throws Exception {
        PmlPartsTest.Run r = strict();
        String legacy = r.part("ppt/commentAuthors.xml");
        String authors = r.part("ppt/authors.xml");
        String cm = modern(r);
        String s1 = r.part("ppt/slides/slide1.xml");
        List<String> authorIds = attrs(authors, "p188:author", "id");
        Check.isTrue(authorIds.stream().allMatch(i -> GUID.matcher(i).matches()), "author ids are GUIDs");
        List<String> names = attrs(authors, "p188:author", "name");
        Check.eq(attrs(legacy, "p:cmAuthor", "name").get(0), names.get(0), "one person, one name, legacy or modern");
        Check.eq(names.get(0), attrs(authors, "p188:author", "userId").get(0), "a None user id equals the name");
        String adUser = attrs(authors, "p188:author", "userId").get(1);
        Check.isTrue(adUser.contains("::") && adUser.contains("@") && Uni.mask(adUser).equals(Uni.mask(
                "S::mistlecombe@kettlemoor.example::4c1e9a2b-7d3f-4e5a-8b6c-9d0e1f2a3b4c")), "AD user id: " + adUser);
        Check.eq(List.of("None", "AD"), attrs(authors, "p188:author", "providerId"), "providers kept");
        List<String> commentAuthors = attrs(cm, "p188:cm", "authorId");
        Check.eq(List.of(authorIds.get(0), authorIds.get(1), authorIds.get(0), authorIds.get(1)), commentAuthors,
                "each comment still names its author");
        Check.eq(List.of(authorIds.get(1)), attrs(cm, "p188:reply", "authorId"), "and each reply");
        Check.eq(authorIds.get(1) + " " + authorIds.get(0), attrs(cm, "p188:cm", "assignedTo").get(0),
                "a task's assignees, item by item");
        List<String> ids = attrs(cm, "p188:cm", "id");
        Check.isTrue(ids.stream().allMatch(i -> GUID.matcher(i).matches()) && ids.stream().distinct().count() == 4,
                "comment ids regenerated, distinct: " + ids);
        Check.eq(List.of("active", "closed"), attrs(cm, "p188:cm", "status"), "status kept");
        Check.eq(List.of("resolved"), attrs(cm, "p188:reply", "status"), "a reply's status kept");
        Check.eq(List.of("50%"), attrs(cm, "p188:cm", "complete"), "completion kept");
        String title = attrs(cm, "p188:cm", "title").get(0);
        Check.isTrue(!title.equals("Quellmoor follow-up") && Uni.mask(title).equals(Uni.mask("Quellmoor follow-up")),
                "a task's title: " + title);
        Check.eq(List.of("1234"), attrs(cm, "p188:pos", "x"), "position kept");
        List<String> cIds = attrs(cm, "pc:sldMk", "cId");
        Check.isTrue(cIds.stream().distinct().count() == 1 && cIds.get(0).matches("[1-4]\\d{9}")
                && Long.parseLong(cIds.get(0)) <= 4294967295L, "a slide's creation id regenerated alike: " + cIds);
        Check.eq(List.of("256", "256", "256"), attrs(cm, "pc:sldMk", "sldId"), "slide ids");
        Check.eq(List.of("2", "2"), attrs(cm, "ac:spMk", "id"), "shape ids");
        String creation = attrs(s1, "a16:creationId", "id").get(0);
        Check.eq(List.of(creation, creation), attrs(cm, "ac:spMk", "creationId"),
                "the moniker still names the shape's regenerated creation id");
        Check.eq(List.of("0"), attrs(cm, "ac:txMk", "cp"), "text range start");
        Check.eq(List.of("8"), attrs(cm, "ac:txMk", "len"), "text range length");
        Check.eq(List.of("15"), attrs(cm, "ac:context", "len"), "context length");
        String hash = attrs(cm, "ac:context", "hash").get(0);
        Check.isTrue(!hash.equals("3735928559") && hash.matches("[1-9]\\d{9}") && Long.parseLong(hash) <= 4294967295L,
                "the context hash is regenerated: " + hash);
        Check.eq(List.of("{6950BFC3-D8DA-4A85-94F7-54DA5524770B}"), attrs(s1, "p:ext", "uri"),
                "the comment extension's URI is kept");
        Check.eq(List.of(relId(r.part("ppt/slides/_rels/slide1.xml.rels"), "comments")),
                attrs(s1, "p188:commentRel", "r:id"), "the slide still points at its comments");
        List<String> created = attrs(cm, "p188:cm", "created");
        Check.isTrue(!created.get(0).equals("2031-12-05T09:20:11.042")
                && Uni.mask(created.get(0)).equals(Uni.mask("2031-12-05T09:20:11.042")), "dates moved: " + created);
        for (String text : List.of("Brackenholt agrees", "Marrowdene numbers look wrong", "Lindmere slide",
                "Thistlebury typo", "Haverlund elsewhere")) {
            Check.isFalse(cm.contains(text), "comment text scrambled: " + text);
        }
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), PmlPartsTest.run(sample(Map.of()), Options.Strictness.STANDARD).members(),
                "no warning-class event in the sample");
    }

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> PmlPartsTest.run(sample(Map.of(part, content)),
                Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void markupNoRuleAdmitsIsRefused() throws Exception {
        // H-1a admitted p15:threadingInfo; a p15 name it does not admit stands in its place
        String threaded = resource("comment1.xml").replace("</p:text>", "</p:text><p:extLst><p:ext uri=\"{C676402C-"
                + "5697-4E1C-873F-D02D1690AC5C}\"><p15:prstTrans xmlns:p15=\"http://schemas.microsoft.com/office/"
                + "powerpoint/2012/main\" prst=\"fallOver\"/></p:ext></p:extLst>");
        SanitizeException e = refused("comment1.xml", threaded);
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "p15 markup H-1a does not admit");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a foreign name");
        String loose = resource("annotated-presentation.xml").replace("<p:extLst><p:ext uri=\"{521415D9-36F7-43E2-"
                + "AB2F-B90AF26B5E84}\">", "").replace("</p:ext></p:extLst>", "");
        e = refused("annotated-presentation.xml", loose);
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a section list outside its extension");
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "a known name where no rule expects it");
        e = refused("modernComment.xml", resource("modernComment.xml").replace("complete=\"50%\"",
                "complete=\"50%\" priority=\"high\""));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an attribute the schema does not give a comment");
        e = refused("modernComment.xml", resource("modernComment.xml").replace("<ac:txMk cp=\"0\" len=\"8\">",
                "<ac:tcMk rowId=\"1\" colId=\"2\"/><ac:txMk cp=\"0\" len=\"8\">"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a moniker no rule admits");
        e = refused("authors.xml", resource("authors.xml").replace("providerId=\"None\"/>",
                "providerId=\"None\"><p188:extLst><p:ext uri=\"{19B8F6BF-5375-455C-9EA6-DF929625EA0E}\"><p15:isNarration"
                        + " xmlns:p15=\"http://schemas.microsoft.com/office/powerpoint/2012/main\" val=\"1\"/>"
                        + "</p:ext></p188:extLst></p188:author>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "extension content no rule admits, inside an admitted list");
    }

    /** Review M5-2-a finding 1: a slide's creation id never survives, and maps alike in every comments part. */
    @Test
    public void slideCreationIdsAreRegeneratedAlikeAcrossParts() throws Exception {
        PmlPartsTest.Run r = strict();
        List<String> parts = modernParts(r);
        List<String> first = attrs(parts.get(0), "pc:sldMk", "cId");
        List<String> second = attrs(parts.get(1), "pc:sldMk", "cId");
        for (String parsed : List.of(first.get(0), second.get(0), second.get(1))) {
            Check.isTrue(parsed.matches("[1-4]\\d{9}") && Long.parseLong(parsed) <= 4294967295L,
                    "ten digits, unsigned 32-bit, no sign: " + parsed);
        }
        Check.isFalse(first.get(0).equals("1840937265") || second.get(0).equals("2633453893"), "not kept");
        Check.eq(first.get(0), second.get(1), "'+1840937265' in the other part maps as 1840937265 does");
        Check.isFalse(first.get(0).equals(second.get(0)), "two slides keep two creation ids");
        Check.eq(List.of("256"), attrs(parts.get(0), "pc:sldMk", "sldId").subList(0, 1), "slide ids kept");
        Check.eq(List.of("257", "256"), attrs(parts.get(1), "pc:sldMk", "sldId"), "in both parts");
    }
}

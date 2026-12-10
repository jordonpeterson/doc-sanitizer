package docsan.ooxml.pml;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.leak.SelfLeakCheck;
import docsan.log.LogCode;
import docsan.opc.OpcHandler;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.text.Uni;

import javax.xml.namespace.QName;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Slides, layouts, masters and notes (M5-1): the PresentationML rule table cites its sources and uses the kinds it
 * may; a hand-made presentation with a planted word in every place the item covers (slide text split across runs,
 * fields, white and tiny text, alternative text and titles, shape and group names, a table, a group, both branches of
 * a markup-compatibility block, a hidden slide, a layout's name and matching name, master, notes, notes master and
 * handout master text, the HTML publish target) goes through the standard registry in strict mode: every planted
 * word is gone, pass 3 passes, the markup is unchanged, and structure (ids, placeholders, relationship ids, fonts,
 * animation vocabulary) is kept. Every word is invented.
 */
public class PmlPartsTest {
    static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String PML = "application/vnd.openxmlformats-officedocument.presentationml.";

    /** Every invented word planted in the sample presentation, in any place. */
    static final List<String> WORDS = List.of("glimmerholt", "brackwater", "sallowmere", "quill", "barrow",
            "tidings", "ravelstock", "whitewash", "4417", "tinyhollow", "ledgerwick", "pellucidane", "4829137",
            "harrowgate", "tarnwick", "oswaldene", "hollowbrine", "fennimore", "crathie", "wexcombe", "drummondale",
            "ashgrove", "corrowdale", "mistlethwaite", "pennyroyce", "brindlemoor", "kettlebrook", "quellserver",
            "marrowfen", "lindqvane", "12/05/2031");

    /** The PresentationML parts of the sample, by output member name. */
    static final List<String> PARTS = List.of("ppt/presentation.xml", "ppt/slideMasters/slideMaster1.xml",
            "ppt/slideLayouts/slideLayout1.xml", "ppt/slides/slide1.xml", "ppt/slides/slide2.xml",
            "ppt/notesSlides/notesSlide1.xml", "ppt/notesMasters/notesMaster1.xml",
            "ppt/handoutMasters/handoutMaster1.xml", "ppt/presProps.xml", "ppt/viewProps.xml",
            "ppt/tableStyles.xml");

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void everyRuleCitesItsSource() throws Exception {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/rules/pml.rules"), StandardCharsets.UTF_8);
        String previous = "";
        int rules = 0;
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith("element ") || s.startsWith("attr ") || s.startsWith("vocab ")) {
                rules++;
                Check.isTrue(s.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                        && !s.startsWith("vocab ") || previous.startsWith("vocab ") && s.startsWith("vocab ")
                        && s.split(" ")[1].equals(previous.split(" ")[1]), "no source for: " + s);
                if (s.startsWith("attr ")) {
                    Check.isTrue(s.contains("#"), "an attribute rule names its type: " + s);
                }
            }
            if (!s.isEmpty()) {
                previous = s;
            }
        }
        Check.isTrue(rules > 600, "pml: " + rules + " statements");
    }

    @Test
    public void everyRuleUsesAKindWithItsArguments() {
        RuleSet rules = PmlParts.rules();
        Check.eq(List.of("xml", "mc", "dml", "vml", "graphic", "pml"), rules.files(), "load order");
        for (Rule r : rules.rules()) {
            switch (r.kind()) {
                case PATH -> Check.eq(List.of(), r.args(), r.kind() + " without arguments here");
                // H-2: a write-protection hash or salt is regenerated by docsan.rules.Protection ("verifier");
                // other base64 data stays exit 70
                case BASE64 -> Check.isTrue(r.args().isEmpty() || r.args().equals(List.of("verifier")),
                        "BASE64 without arguments, or a verifier: " + r.args());
                // the shared tables' kinds: shape guides and VML styles are plugged by DrawingRules; spreadsheet
                // formulas of VML and spreadsheet drawings and VML field codes stay exit 70 outside their packages
                case FORMULA, VML_STYLE, FIELD -> {
                }
                default -> Check.isTrue(r.kind().built(), "built kind: " + r.kind());
            }
        }
        // the table loads alone too (its vocabularies are its own), and uses no kind the plugs do not cover
        for (Rule r : docsan.rules.RuleLoader.load("pml").rules()) {
            Check.isTrue(r.kind().built() || r.kind() == Kind.PATH || r.kind() == Kind.BASE64,
                    "pml.rules kind: " + r.kind());
        }
    }

    @Test
    public void kindsFollowTheSchemaAndTheClauses() {
        RuleSet r = PmlParts.rules();
        QName none = null;
        Check.eq("dml-shape", r.attrRule(none, p("cNvPr"), a("name")).scope(), "shape names share a:cNvPr's scope");
        Check.eq(Kind.TEXT, r.attrRule(none, p("cNvPr"), a("descr")).kind(), "alternative text");
        Check.eq(Kind.TEXT, r.attrRule(none, p("cNvPr"), a("title")).kind(), "alternative title");
        Check.eq(Rule.Ref.INDEX, r.attrRule(none, p("cNvPr"), a("id")).ref(), "shape ids are structure");
        Check.eq(Kind.TEXT, r.attrRule(none, p("cSld"), a("name")).kind(), "slide and layout names are content");
        Check.eq(Kind.TEXT, r.attrRule(none, p("sldLayout"), a("matchingName")).kind(), "matching names too");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, p("ph"), a("type")).kind(), "placeholder types");
        Check.eq(Kind.KEEP_INT, r.attrRule(none, p("ph"), a("idx")).kind(), "placeholder indexes");
        Rule slideId = r.attrRule(none, p("sldId"), a("id"));
        Check.isTrue(slideId.kind() == Kind.KEEP_INT && slideId.min() == 256 && slideId.max() == 2147483647L,
                "p:ST_SlideId");
        Rule time = r.attrRule(none, p("cTn"), a("dur"));
        Check.isTrue(time.kind() == Kind.KEEP_INT && time.vocabulary().equals(java.util.Set.of("indefinite")),
                "p:ST_TLTime: a number or 'indefinite'");
        Check.eq("pml.progid", r.attrRule(none, p("oleObj"), a("progId")).args().get(0), "ProgIDs (DrawingRulesTest: as vml.rules)");
        Check.eq(Rule.Ref.SPID, r.attrRule(none, p("oleObj"), a("spid")).ref(), "an OLE object's VML shape id");
        Check.eq(Rule.Ref.SPID, r.attrRule(none, p("control"), a("spid")).ref(), "a control's VML shape id");
        Check.eq(Kind.KEEP_ENUM, r.textRule(p("attrNameLst"), p("attrName")).kind(), "animated attribute names");
        Check.eq("author", r.attrRule(none, p("cmAuthor"), a("name")).scope(), "comment authors (M5-2)");
        Check.eq(Kind.BASE64, r.attrRule(none, p("modifyVerifier"), a("hashValue")).kind(), "hashes: BASE64");
        Check.eq(Kind.PATH, r.attrRule(none, p("htmlPubPr"), a("target")).kind(), "the HTML publish target");
        // M5-3: an embedded font's name is content (the font part itself is refused, D4); it was KEEP_FONT before
        Check.eq(Kind.TEXT, r.attrRule(none, p("font"), a("typeface")).kind(), "embedded font names");
        Check.eq(Kind.KEEP_INT, r.attrRule(none, p("transition"), new QName(P14, "dur")).kind(),
                "p14:dur on a transition");
        // H-1a admitted p14:creationId (PmlExtensionsTest); p14 names it does not admit are still not covered
        Check.isFalse(r.knowsName(new QName(P14, "laserTraceLst")), "other p14 markup is not covered");
    }

    @Test
    public void valuesOfTheClosedListsAndUnions() throws Exception {
        RuleSet r = PmlParts.rules();
        QName none = null;
        docsan.rules.ValueRewriter v = new docsan.rules.ValueRewriter(new ScrambleEngine(
                RunKey.fromSeed(new byte[] {9}), docsan.scramble.AvoidSet.ofText("Quillbarrow")), new KeptTokens());
        Rule spid = r.attrRule(none, p("oleObj"), a("spid"));
        Check.eq("_x0000_s1026", v.rewrite(spid, "_x0000_s1026", null), "Office's VML shape id kept");
        Check.isFalse(v.rewrite(spid, "Quillbarrow", null).contains("Quillbarrow"), "anything else scrambled");
        Rule dur = r.attrRule(none, p("cTn"), a("dur"));
        Check.eq("indefinite", v.rewrite(dur, "indefinite", null), "the union's word");
        Check.eq("4294967295", v.rewrite(dur, "4294967295", null), "the largest unsigned int");
        Check.isFalse(v.rewrite(dur, "4294967296", null).equals("4294967296"), "beyond the range: scrambled");
        Rule tm = r.attrRule(none, p("tav"), a("tm"));
        Check.eq("100000", v.rewrite(tm, "100000", null), "a time in thousandths of a percent");
        Check.isFalse(v.rewrite(tm, "100001", null).equals("100001"), "beyond 100%: scrambled");
        Rule attr = r.textRule(p("attrNameLst"), p("attrName"));
        Check.eq("ppt_x", v.rewrite(attr, "ppt_x", null), "an animated attribute of the list");
        Check.isFalse(v.rewrite(attr, "Quillbarrow", null).equals("Quillbarrow"), "any other text scrambled");
        Rule inkTarget = r.attrRule(none, p("inkTgt"), a("spid"));
        Check.eq("12", v.rewrite(inkTarget, "12", null), "a shape id held as a token");
        Check.isFalse(v.rewrite(inkTarget, "Quill12", null).equals("Quill12"), "not an id: scrambled");
    }

    static QName p(String local) {
        return new QName(P, local);
    }

    static QName a(String local) {
        return new QName("", local);
    }

    // ---- a presentation through the standard registry ---------------------------------------------------------------

    static String resource(String name) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/pml/" + name), StandardCharsets.UTF_8);
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + T + type + "\" Target=\"" + target + "\"/>";
    }

    static String rels(String... rels) {
        return "<Relationships xmlns=\"" + REL_NS + "\">" + String.join("", rels) + "</Relationships>";
    }

    static String over(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    /** The sample presentation; {@code replace} maps a resource name to other content for it. */
    static byte[] sample(Map<String, String> replace) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/ppt/presentation.xml", PML + "presentation.main+xml")
                + over("/ppt/slideMasters/slideMaster1.xml", PML + "slideMaster+xml")
                + over("/ppt/slideLayouts/slideLayout1.xml", PML + "slideLayout+xml")
                + over("/ppt/slides/slide1.xml", PML + "slide+xml")
                + over("/ppt/slides/slide2.xml", PML + "slide+xml")
                + over("/ppt/notesSlides/notesSlide1.xml", PML + "notesSlide+xml")
                + over("/ppt/notesMasters/notesMaster1.xml", PML + "notesMaster+xml")
                + over("/ppt/handoutMasters/handoutMaster1.xml", PML + "handoutMaster+xml")
                + over("/ppt/presProps.xml", PML + "presProps+xml")
                + over("/ppt/viewProps.xml", PML + "viewProps+xml")
                + over("/ppt/tableStyles.xml", PML + "tableStyles+xml")
                + over("/ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml")
                + "</Types>");
        z.add("_rels/.rels", rels(rel("rId1", "officeDocument", "ppt/presentation.xml")));
        z.add("ppt/presentation.xml", part(replace, "presentation.xml"));
        z.add("ppt/_rels/presentation.xml.rels", rels(rel("rId1", "slideMaster", "slideMasters/slideMaster1.xml"),
                rel("rId2", "slide", "slides/slide1.xml"), rel("rId3", "slide", "slides/slide2.xml"),
                rel("rId4", "notesMaster", "notesMasters/notesMaster1.xml"),
                rel("rId5", "handoutMaster", "handoutMasters/handoutMaster1.xml"),
                rel("rId6", "presProps", "presProps.xml"), rel("rId7", "viewProps", "viewProps.xml"),
                rel("rId8", "theme", "theme/theme1.xml"), rel("rId9", "tableStyles", "tableStyles.xml")));
        z.add("ppt/slideMasters/slideMaster1.xml", part(replace, "slideMaster1.xml"));
        z.add("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels(
                rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "theme", "../theme/theme1.xml")));
        z.add("ppt/slideLayouts/slideLayout1.xml", part(replace, "slideLayout1.xml"));
        z.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels(
                rel("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")));
        z.add("ppt/slides/slide1.xml", part(replace, "slide1.xml"));
        z.add("ppt/slides/_rels/slide1.xml.rels", rels(rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"),
                rel("rId2", "notesSlide", "../notesSlides/notesSlide1.xml")));
        z.add("ppt/slides/slide2.xml", part(replace, "slide2.xml"));
        z.add("ppt/slides/_rels/slide2.xml.rels", rels(rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml")));
        z.add("ppt/notesSlides/notesSlide1.xml", part(replace, "notesSlide1.xml"));
        z.add("ppt/notesSlides/_rels/notesSlide1.xml.rels", rels(
                rel("rId1", "notesMaster", "../notesMasters/notesMaster1.xml"), rel("rId2", "slide", "../slides/slide1.xml")));
        z.add("ppt/notesMasters/notesMaster1.xml", part(replace, "notesMaster1.xml"));
        z.add("ppt/notesMasters/_rels/notesMaster1.xml.rels", rels(rel("rId1", "theme", "../theme/theme1.xml")));
        z.add("ppt/handoutMasters/handoutMaster1.xml", part(replace, "handoutMaster1.xml"));
        z.add("ppt/handoutMasters/_rels/handoutMaster1.xml.rels", rels(rel("rId1", "theme", "../theme/theme1.xml")));
        z.add("ppt/presProps.xml", part(replace, "presProps.xml"));
        z.add("ppt/viewProps.xml", part(replace, "viewProps.xml"));
        z.add("ppt/tableStyles.xml", part(replace, "tableStyles.xml"));
        z.add("ppt/theme/theme1.xml", Files.readString(TestPaths.resource("docsan/ooxml/common/theme.xml"),
                StandardCharsets.UTF_8));
        return z.bytes();
    }

    private static String part(Map<String, String> replace, String name) throws IOException {
        return replace.containsKey(name) ? replace.get(name) : resource(name);
    }

    record Run(Map<String, String> members, PartRecord record, SelfLeakCheck.Result check) {
        String part(String name) {
            String s = members.get(name);
            Check.isTrue(s != null, "member " + name);
            return s;
        }
    }

    static Run run(byte[] pkg, Options.Strictness strictness) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(pkg), new LayerWalker(false), Budget.unlimited());
            RunKey key = RunKey.fromSeed("slides and masters".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.pptx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a.pptx"), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, strictness, root, "out.pptx");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            byte[] out = new OpcHandler(PartRegistry.standard()).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            return new Run(members(out), record, check);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Map<String, String> members(byte[] zip) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                m.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    static Run strict() throws Exception {
        return run(sample(Map.of()), Options.Strictness.STRICT);
    }

    static List<String> attrs(String xml, String element, String attr) {
        Matcher m = Pattern.compile("<" + Pattern.quote(element) + "\\b[^>]*?\\s" + Pattern.quote(attr)
                + "=\"([^\"]*)\"").matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    static List<String> texts(String xml) {
        Matcher m = Pattern.compile("<a:t>([^<]*)</a:t>").matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** The part's markup with every attribute value, text node and comment blanked: what must not change. */
    static String skeleton(String xml) {
        return xml.replaceAll("<!--.*?-->", "<!---->").replaceAll("=\"[^\"]*\"", "=\"\"")
                .replaceAll(">[^<]+<", "><");
    }

    static String member(String resource) {
        for (String p : PARTS) {
            if (p.endsWith("/" + resource)) {
                return p;
            }
        }
        throw new IllegalArgumentException(resource);
    }

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.eq("file.text", new PmlParts().id(), "handler id: words of the report vocabulary");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
        }
        List<String> actions = new ArrayList<>();
        for (PartRecord c : r.record().children()) {
            actions.add(c.path() + " " + c.action().wire());
        }
        for (String p : PARTS) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        Run r = strict();
        for (String p : PARTS) {
            String name = p.substring(p.lastIndexOf('/') + 1);
            Check.eq(skeleton(resource(name)), skeleton(r.part(p)), "skeleton of " + p);
        }
        Check.eq(resource("viewProps.xml").replaceAll("<!--.*?-->", ""),
                r.part("ppt/viewProps.xml").replaceAll("<!--.*?-->", ""), "view properties hold structure only");
    }

    @Test
    public void textIsScrambledWhereItStandsWhateverTheSlide() throws Exception {
        Run r = strict();
        String s1 = r.part("ppt/slides/slide1.xml");
        List<String> in = texts(resource("slide1.xml"));
        List<String> out = texts(s1);
        Check.eq(in.size(), out.size(), "same text nodes");
        for (int i = 0; i < in.size(); i++) {
            Check.eq(Uni.mask(in.get(i)), Uni.mask(out.get(i)), "length and classes kept: " + out.get(i));
            Check.isFalse(in.get(i).equals(out.get(i)), "changed: " + out.get(i));
        }
        Check.isTrue(out.get(0).matches("[A-Z][a-z]{4}") && out.get(1).matches("[a-z]{6} [a-z]{7}"),
                "a word split across runs is scrambled piece by piece: " + out.subList(0, 2));
        Check.isTrue(out.get(3).matches("[1-9]\\d{3}"), "a field's cached text keeps its digits: " + out.get(3));
        Check.isTrue(out.get(6).matches("[1-9]\\d{6}"), "a table cell's number: " + out.get(6));
        String hidden = texts(r.part("ppt/slides/slide2.xml")).get(0);
        Check.isTrue(hidden.matches("[A-Z][a-z]{8} [A-Z][a-z]{6}"), "a hidden slide's text: " + hidden);
        Check.eq(List.of("0"), attrs(r.part("ppt/slides/slide2.xml"), "p:sld", "show"), "the slide stays hidden");
        for (String p : List.of("ppt/notesSlides/notesSlide1.xml", "ppt/notesMasters/notesMaster1.xml",
                "ppt/handoutMasters/handoutMaster1.xml", "ppt/slideMasters/slideMaster1.xml",
                "ppt/slideLayouts/slideLayout1.xml")) {
            List<String> before = texts(resource(p.substring(p.lastIndexOf('/') + 1)));
            List<String> after = texts(r.part(p));
            Check.eq(before.size(), after.size(), "text nodes of " + p);
            for (int i = 0; i < before.size(); i++) {
                Check.eq(Uni.mask(before.get(i)), Uni.mask(after.get(i)), "shape kept in " + p);
            }
        }
    }

    @Test
    public void bothBranchesOfACompatibilityBlockAreRewritten() throws Exception {
        String s1 = strict().part("ppt/slides/slide1.xml");
        Matcher choice = Pattern.compile("<mc:Choice Requires=\"p14\"><p:sp>.*?<a:t>([^<]*)</a:t>").matcher(s1);
        Matcher fallback = Pattern.compile("<mc:Fallback><p:sp>.*?<a:t>([^<]*)</a:t>").matcher(s1);
        Check.isTrue(choice.find() && fallback.find(), "both branches present");
        Check.isTrue(choice.group(1).matches("[A-Z][a-z]{10} [a-z]{6}"), "choice: " + choice.group(1));
        Check.isTrue(fallback.group(1).matches("[A-Z][a-z]{10} [a-z]{8}"), "fallback: " + fallback.group(1));
        Check.eq(choice.group(1).substring(0, 11), fallback.group(1).substring(0, 11), "one word, one output (F7)");
        Check.eq(List.of("2000"), attrs(s1, "p:transition", "p14:dur"), "p14:dur kept");
        Check.eq(List.of("p14", "p14"), attrs(s1, "mc:Choice", "Requires"), "Requires keeps declared prefixes");
    }

    @Test
    public void namesMapAlikeAcrossParts() throws Exception {
        Run r = strict();
        String s1 = r.part("ppt/slides/slide1.xml");
        String layout = r.part("ppt/slideLayouts/slideLayout1.xml");
        List<String> names = attrs(s1, "p:cNvPr", "name");
        Check.eq("", names.get(0), "the empty group name stays empty");
        Check.eq(names.get(1), attrs(layout, "p:cNvPr", "name").get(1), "'Title 1' maps alike on layout and slide");
        Check.eq(names.get(1), attrs(r.part("ppt/slides/slide2.xml"), "p:cNvPr", "name").get(1), "and on slide 2");
        Check.isFalse(names.get(1).equals("Title 1"), "shape names are scrambled");
        Check.isTrue(names.get(1).matches("[A-Z][a-z]{4} \\d"), "in shape: " + names.get(1));
        String layoutName = attrs(layout, "p:cSld", "name").get(0);
        Check.isTrue(layoutName.matches("[A-Z][a-z]{10} [A-Z][a-z]{5}"), "layout name scrambled: " + layoutName);
        Check.eq(layoutName, attrs(layout, "p:sldLayout", "matchingName").get(0), "matchingName follows it");
        Check.isTrue(attrs(s1, "p:cNvPr", "descr").stream().noneMatch(d -> d.contains("Brackwater")), "alt text");
        Check.isTrue(attrs(s1, "p:cNvPr", "title").get(0).matches("[A-Z][a-z]{9} [a-z]{7}"), "alt title");
    }

    @Test
    public void structureIsKept() throws Exception {
        Run r = strict();
        String pres = r.part("ppt/presentation.xml");
        Check.eq(List.of("256", "257"), attrs(pres, "p:sldId", "id"), "slide ids");
        Check.eq(List.of("rId2", "rId3"), attrs(pres, "p:sldId", "r:id"), "relationship ids mapped");
        Check.eq(List.of("2147483648"), attrs(pres, "p:sldMasterId", "id"), "master ids");
        Check.eq(List.of("12192000"), attrs(pres, "p:sldSz", "cx"), "slide size");
        Check.eq(List.of("+mn-lt"), attrs(pres, "a:latin", "typeface"), "theme font references");
        String master = r.part("ppt/slideMasters/slideMaster1.xml");
        Check.eq(List.of("title", "body"), attrs(master, "p:ph", "type"), "placeholder types");
        Check.eq(List.of("Arial"), attrs(master, "a:buFont", "typeface"), "fonts kept (decision 8)");
        Check.eq(List.of("2147483649"), attrs(master, "p:sldLayoutId", "id"), "layout ids");
        Check.isFalse(attrs(master, "p:cSld", "name").get(0).contains("Corrowdale"), "a master's name is content");
        String s1 = r.part("ppt/slides/slide1.xml");
        Check.eq(List.of("1", "2", "3", "4", "7", "5", "6", "8", "8"), attrs(s1, "p:cNvPr", "id"), "shape ids");
        Check.eq(List.of("slidenum"), attrs(s1, "a:fld", "type"), "field types kept");
        String fieldId = attrs(s1, "a:fld", "id").get(0);
        Check.isTrue(fieldId.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-[0-9A-F]{4}-[0-9A-F]{12}}")
                && !fieldId.startsWith("{B6F15528"), "field ids regenerated as GUIDs: " + fieldId);
        Check.eq(List.of("FFFFFF"), attrs(s1, "a:srgbClr", "val"), "white text is still white, and scrambled");
        Check.eq(List.of("1"), attrs(s1, "p:cNvPr", "hidden"), "a hidden shape stays hidden");
        // the animation: its vocabulary, times and targets are structure
        Check.isTrue(s1.contains("<p:attrName>style.visibility</p:attrName>"), "animated attribute kept");
        Check.eq(List.of("visible"), attrs(s1, "p:strVal", "val"), "visibility value kept");
        Check.eq(List.of("wipe(down)"), attrs(s1, "p:animEffect", "filter"), "effect filter kept");
        Check.eq(List.of("indefinite", "indefinite", "1", "500"), attrs(s1, "p:cTn", "dur"), "durations kept");
        Check.eq(List.of("3", "3"), attrs(s1, "p:spTgt", "spid"), "animation targets kept");
        Check.eq(List.of("3"), attrs(s1, "p:bldP", "spid"), "build targets kept");
        String presProps = r.part("ppt/presProps.xml");
        String target = attrs(presProps, "p:htmlPubPr", "target").get(0);
        Check.isTrue(target.startsWith("https://example.invalid/") && target.endsWith(".htm"),
                "the HTML publish target goes to the placeholder host (C3): " + target);
        Check.eq(List.of("1F497D"), attrs(presProps, "a:srgbClr", "val"), "recent colours kept");
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), run(sample(Map.of()), Options.Strictness.STANDARD).members(),
                "no warning-class event in the sample");
    }

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> run(sample(Map.of(part, content)),
                Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void extensionsNotCoveredAreRefused() throws Exception {
        // H-1a admitted p14:creationId; a p14 extension it does not admit (laser traces, [MS-PPTX] 2.2.6) stands in
        String slide = resource("slide2.xml").replace("</p:sld>", "<p:extLst><p:ext uri=\"{3A86A75C-4F4B-4683-9AE1-"
                + "C65F6400EC91}\"><p14:laserTraceLst xmlns:p14=\"" + P14 + "\"/></p:ext></p:extLst></p:sld>");
        SanitizeException e = refused("slide2.xml", slide);
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "PowerPoint extension markup H-1a does not admit");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "foreign name");
        String protectedPres = resource("presentation.xml").replace("</p:presentation>",
                "<p:modifyVerifier cryptProviderType=\"rsaAES\" cryptAlgorithmClass=\"hash\" cryptAlgorithmType="
                        + "\"typeAny\" cryptAlgorithmSid=\"14\" spinCount=\"100000\" saltData=\"AAECAwQFBgcICQoLDA0ODw==\""
                        + " hashData=\"AAECAwQFBgcICQoLDA0ODxAREhM=\"/></p:presentation>");
        // H-2: a write-protection verifier is regenerated now (PmlProtectionTest), no longer exit 70
        Check.isTrue(run(sample(Map.of("presentation.xml", protectedPres)), Options.Strictness.STRICT).check()
                .passed(), "a write-protection verifier is sanitized");
        e = refused("slide2.xml", resource("slide2.xml").replace("</p:cSld>", "</p:cSld><p:quillbarrow/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "a name PresentationML does not have: exit 6");
    }
}

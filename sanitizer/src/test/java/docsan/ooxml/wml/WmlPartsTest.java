package docsan.ooxml.wml;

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
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.text.Units;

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
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The WordprocessingML stories (M3-6): the rule table cites its sources and uses the kinds it may; a hand-made Word
 * package with a planted word in every place the item covers (body, table, header, footer, footnote, endnote, text
 * boxes in all three forms, tracked changes, hidden text, a word split across runs, glossary, numbering, custom
 * styles, document variables, rsids) goes through the standard registry in strict mode: every planted word is gone,
 * pass 3 passes, the markup is unchanged, and references (style IDs, rsids, relationship ids, building-block names)
 * still match. Every word is invented.
 */
public class WmlPartsTest {
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String WML = "application/vnd.openxmlformats-officedocument.wordprocessingml.";

    /** Every invented word planted in the sample package, in any place. */
    static final List<String> WORDS = List.of("morrowfen", "glaskettle", "tindlebury", "ostravane", "cindermoss",
            "velloway", "4829137", "prunewick", "saltmarrow", "hollisfern", "drevenhall", "quorvath", "lindenmire",
            "ashcombe", "brackenholt", "corvelline", "dunmar", "rowick", "elderquay", "fenwhistle", "gallowmere",
            "harkenvale", "ivorstead", "quillmarsh", "juniperwold", "kestrelmoor", "larkspur", "nettlecombe",
            "jessamine", "wrenfallow", "kilnharrow", "lattimore", "quaysend", "mistlecombe", "norrowdale",
            "oakenshaw", "pelliquist", "rookhaven", "sorrelbank", "thornwick", "00a1b2c3", "00d4e5f6", "1a2b3c4d",
            "5e6f7a8b", "1c2d3e4f", "77aa88bb", "5b6c7d8e", "2024-05-06", "-1234567", "umberleigh", "vexmoor", "calderbrook", "secret");

    static String resource(String name) throws IOException {
        return Files.readString(TestPaths.resource("docsan/ooxml/wml/" + name), StandardCharsets.UTF_8);
    }

    static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + T + type + "\" Target=\"" + target + "\"/>";
    }

    static String over(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + type + "\"/>";
    }

    /** The sample package; {@code document} replaces the main part when not null. */
    static byte[] sample(String document) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/word/document.xml", WML + "document.main+xml")
                + over("/word/styles.xml", WML + "styles+xml")
                + over("/word/numbering.xml", WML + "numbering+xml")
                + over("/word/settings.xml", WML + "settings+xml")
                + over("/word/header1.xml", WML + "header+xml")
                + over("/word/footer1.xml", WML + "footer+xml")
                + over("/word/footnotes.xml", WML + "footnotes+xml")
                + over("/word/endnotes.xml", WML + "endnotes+xml")
                + over("/word/glossary/document.xml", WML + "document.glossary+xml")
                + over("/word/glossary/styles.xml", WML + "styles+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "word/document.xml") + "</Relationships>");
        z.add("word/document.xml", document != null ? document : resource("document.xml"));
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId11", "styles", "styles.xml") + rel("rId12", "numbering", "numbering.xml")
                + rel("rId13", "settings", "settings.xml") + rel("rId14", "header", "header1.xml")
                + rel("rId15", "footer", "footer1.xml") + rel("rId16", "footnotes", "footnotes.xml")
                + rel("rId17", "endnotes", "endnotes.xml") + rel("rId18", "glossaryDocument", "glossary/document.xml")
                + "</Relationships>");
        z.add("word/header1.xml", resource("header1.xml"));
        z.add("word/footer1.xml", resource("footer1.xml"));
        z.add("word/footnotes.xml", resource("footnotes.xml"));
        z.add("word/endnotes.xml", resource("endnotes.xml"));
        z.add("word/numbering.xml", resource("numbering.xml"));
        z.add("word/settings.xml", resource("settings.xml"));
        z.add("word/glossary/document.xml", resource("glossary.xml"));
        z.add("word/glossary/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId3", "styles", "styles.xml") + "</Relationships>");
        z.add("word/glossary/styles.xml", resource("glossary-styles.xml"));
        z.add("word/styles.xml", resource("styles.xml"));   // after the parts that use its IDs, as Word may write it
        return z.bytes();
    }

    record Run(Map<String, String> members, PartRecord record, SelfLeakCheck.Result check, KeptTokens kept) {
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
            RunKey key = RunKey.fromSeed("word stories".getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine engine = new ScrambleEngine(key, orig.avoidSet());
            PartRecord record = new PartRecord(0, "out.docx", OpcHandler.ID, PartRecord.Action.SCRAMBLED);
            KeptTokens kept = new KeptTokens();
            Options options = new Options(root.resolve("a.docx"), root, root.resolve("r.json"), null, null, null,
                    null, null, Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, strictness, root, "out.docx");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), options, record, kept,
                    files);
            byte[] out = new OpcHandler(PartRegistry.standard()).transform(Blob.of(pkg), ctx).bytes();
            SelfLeakCheck.Result check = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                    .check(Blob.of(out), new LayerWalker(false), Budget.unlimited(), engine.exhausted());
            Map<String, String> m = new LinkedHashMap<>();
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(out))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    m.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            return new Run(m, record, check, kept);
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    static Run strict() throws Exception {
        return run(sample(null), Options.Strictness.STRICT);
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

    static String attr(String xml, String element, String attr) {
        List<String> all = attrs(xml, element, attr);
        Check.isTrue(!all.isEmpty(), "found " + element + "/@" + attr);
        return all.get(0);
    }

    /** The part's markup with every attribute value and text node blanked: what must not change. */
    static String skeleton(String xml) {
        return xml.replaceAll("=\"[^\"]*\"", "=\"\"").replaceAll(">[^<]+<", "><");
    }

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void everyRuleCitesItsSource() throws Exception {
        for (String f : WmlParts.RULES) {
            citations(f);
        }
    }

    static void citations(String f) throws IOException {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/rules/" + f + ".rules"), StandardCharsets.UTF_8);
        String previous = "";
        int rules = 0;
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith("element ") || s.startsWith("attr ") || s.startsWith("vocab ")) {
                rules++;
                Check.isTrue(s.contains("#") || previous.startsWith("#") || previous.startsWith("element ")
                        && !s.startsWith("vocab "), "no source for: " + s);
                if (s.startsWith("attr ")) {
                    Check.isTrue(s.contains("#"), "an attribute rule names its type: " + s);
                }
            }
            if (!s.isEmpty()) {
                previous = s;
            }
        }
        Check.isTrue(rules > (f.equals("wml") ? 1500 : 150), f + ": " + rules + " statements");
    }

    @Test
    public void everyRuleUsesAKindWithItsArguments() {
        RuleSet rules = WmlParts.rules();
        Check.eq(List.of("xml", "mc", "dml", "vml", "graphic", "math", "wml"), rules.files(), "load order");
        int styles = 0;
        for (Rule r : rules.rules()) {
            switch (r.kind()) {
                case STYLE_ID -> {
                    styles++;
                    Check.isTrue(r.args().size() == 1 && StyleIds.ARGUMENTS.contains(r.args().get(0)),
                            "STYLE_ID " + r.args());
                }
                case NUMFMT -> Check.eq(List.of(LevelText.ARGUMENT), r.args(), "NUMFMT only for level text here");
                case FIELD -> Check.isTrue(r.args().isEmpty() || r.args().equals(List.of("picture")),
                        "FIELD " + r.args());
                case FORMULA, VML_STYLE, BASE64, XPATH, PREFIX_MAP -> {
                }
                case PATH, HEADER_FOOTER -> Check.isTrue(false, "kind not expected: " + r.kind());
                default -> Check.isTrue(r.kind().built(), "built kind: " + r.kind());
            }
        }
        Check.isTrue(styles >= 12, "style rules: " + styles);
    }

    @Test
    public void kindsFollowTheSchemaAndTheClauses() {
        RuleSet r = WmlParts.rules();
        QName none = null;
        Check.eq(Kind.TEXT, r.textRule(none, w("t")).kind(), "w:t");
        Check.eq(Kind.TEXT, r.textRule(none, w("delText")).kind(), "w:delText");
        Check.eq(Kind.FIELD, r.textRule(none, w("instrText")).kind(), "w:instrText (M3-8)");
        Check.eq("author", r.attrRule(none, w("ins"), w("author")).scope(), "authors are names");
        Check.eq(Kind.DATE, r.attrRule(none, w("del"), w("date")).kind(), "w:ST_DateTime");
        Check.eq(Kind.IDENT, r.attrRule(none, w("p"), w("rsidR")).kind(), "rsids");
        Check.eq(Kind.IDENT, r.attrRule(none, w("rsid"), w("val")).kind(), "settings rsids");
        Check.eq(Rule.Ref.INDEX, r.attrRule(none, w("bookmarkStart"), w("id")).ref(), "annotation ids");
        Check.eq(Rule.Ref.INDEX, r.attrRule(none, w("numId"), w("val")).ref(), "numbering ids");
        Check.eq(Rule.Ref.REL, r.attrRule(none, w("headerReference"), new QName(T.replace("relationships/",
                "relationships"), "id")).ref(), "r:id");
        Check.eq("docvar", r.attrRule(none, w("docVar"), w("name")).scope(), "document variable names");
        Check.eq(Kind.TEXT, r.attrRule(none, w("docVar"), w("val")).kind(), "document variable values");
        Check.eq("docpart", r.attrRule(w("docPartPr"), w("name"), w("val")).scope(), "building-block names");
        Check.eq("docpart", r.attrRule(none, w("docPart"), w("val")).scope(), "placeholders name them too");
        Check.eq(List.of("name"), r.attrRule(w("style"), w("name"), w("val")).args(), "style names");
        Check.eq(List.of("id"), r.attrRule(w("styles"), w("style"), w("styleId")).args(), "style IDs");
        Check.eq(List.of("id"), r.attrRule(none, w("pStyle"), w("val")).args(), "style references");
        Check.eq(Kind.KEEP_FONT, r.attrRule(none, w("rFonts"), w("ascii")).kind(), "fonts");
        Check.eq(Kind.KEEP_COLOR, r.attrRule(none, w("color"), w("val")).kind(), "w:ST_HexColor");
        Check.eq(Kind.KEEP_MEASURE, r.attrRule(none, w("ind"), w("left")).kind(), "w:ST_SignedTwipsMeasure");
        Check.eq(Kind.KEEP_LANG, r.attrRule(none, w("lang"), w("val")).kind(), "s:ST_Lang");
        Check.eq(Kind.XPATH, r.attrRule(none, w("dataBinding"), w("xpath")).kind(), "XPath (M3-8)");
        Check.isTrue(r.attrRule(none, w("shd"), w("themeFillTint")).vocabulary().containsAll(Set.of("00", "FF",
                "bf")), "one byte: its whole value space");
        Check.isTrue(r.attrRule(none, w("tblLook"), w("val")).vocabulary().containsAll(Set.of("04A0", "0000",
                "07E0")), "tblLook: every combination of its flags");
        Check.isFalse(r.attrRule(none, w("tblLook"), w("val")).vocabulary().contains("0001"), "not a flag");
    }

    static QName w(String local) {
        return new QName(W, local);
    }

    // ---- a Word package through the standard registry ---------------------------------------------------------------

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.eq("file.text", new WmlParts().id(), "handler id: words of the report vocabulary");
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
        for (String p : List.of("word/document.xml", "word/styles.xml", "word/numbering.xml", "word/settings.xml",
                "word/header1.xml", "word/footer1.xml", "word/footnotes.xml", "word/endnotes.xml",
                "word/glossary/document.xml", "word/glossary/styles.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        byte[] in = sample(null);
        Run r = strict();
        Map<String, String> before = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(in))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                before.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        for (String p : List.of("word/document.xml", "word/styles.xml", "word/numbering.xml", "word/settings.xml",
                "word/header1.xml", "word/footnotes.xml", "word/glossary/document.xml")) {
            Check.eq(skeleton(before.get(p)), skeleton(r.part(p)), "skeleton of " + p);
        }
    }

    @Test
    public void storiesAreScrambledNodeByNodeWithTheirShape() throws Exception {
        Run r = strict();
        String doc = r.part("word/document.xml");
        Matcher t = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>").matcher(doc);
        List<String> texts = new ArrayList<>();
        while (t.find()) {
            texts.add(t.group(1));
        }
        Check.eq(List.of(20, 11, 16, 10, 10, 8, 11, 10, 6, 6, 9, 9, 10, 9, 1, 11), texts.stream().map(String::length)
                .toList(), "every text node keeps its length: " + texts);
        Check.isTrue(texts.get(0).charAt(0) != 'M' && Character.isUpperCase(texts.get(0).charAt(0))
                && texts.get(0).charAt(9) == ' ', "same classes, spaces kept: " + texts.get(0));
        Check.isTrue(texts.get(2).matches("[A-Za-z]{8} \\d{7}"), "a number stays a number: " + texts.get(2));
        String del = doc.replaceAll("(?s).*<w:delText>([^<]*)</w:delText>.*", "$1");
        Check.isTrue(del.length() == 10 && !del.equalsIgnoreCase("hollisfern"), "deleted text scrambled");
        Check.eq(texts.get(10), texts.get(11), "the same text-box words in both branches map alike");
    }

    @Test
    public void trackedChangesAuthorsDatesAndIds() throws Exception {
        Run r = strict();
        String doc = r.part("word/document.xml");
        List<String> authors = attrs(doc, "w:del", "w:author");
        authors.addAll(attrs(doc, "w:ins", "w:author"));
        Check.eq(2, authors.size(), "two authors");
        Check.eq(authors.get(0), authors.get(1), "the same author maps the same");
        Check.isTrue(authors.get(0).matches("[A-Z][a-z]{8} [A-Z][a-z]{9}"), "a name of the same shape: " + authors);
        String date = attr(doc, "w:ins", "w:date");
        Check.isTrue(date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z") && !date.startsWith("2024-05-06"),
                "a shifted ISO date: " + date);
        Check.eq(date, attr(doc, "w:rPrChange", "w:date"), "one offset per run");
        Check.eq("3", attr(doc, "w:del", "w:id"), "revision ids kept");
        Check.eq("1", attr(doc, "w:footnoteReference", "w:id"), "note references kept");
    }

    @Test
    public void rsidsAndDrawnIdsAreRegeneratedConsistently() throws Exception {
        Run r = strict();
        String doc = r.part("word/document.xml");
        String settings = r.part("word/settings.xml");
        String root = attr(settings, "w:rsidRoot", "w:val");
        Check.isTrue(root.matches("[0-9A-F]{8}") && !root.equals("00A1B2C3"), "rsidRoot regenerated: " + root);
        Check.eq(root, attr(doc, "w:p", "w:rsidR"), "the same rsid in document and settings");
        Check.eq(attrs(settings, "w:rsid", "w:val").get(1), attr(doc, "w:r", "w:rsidRPr"), "and the other");
        Check.eq(attr(doc, "w:p", "w:rsidP"), attr(r.part("word/styles.xml"), "w:rsid", "w:val"),
                "and in a style");
        Check.isTrue(attr(doc, "w:p", "w14:paraId").matches("[0-9A-F]{8}"), "paraId in shape");
        Check.isTrue(attr(r.part("word/numbering.xml"), "w:nsid", "w:val").matches("[0-9A-F]{8}"), "nsid");
        Check.isTrue(attr(settings, "w15:docId", "w15:val").matches("\\{[0-9A-F-]{36}}"), "w15:docId a GUID");
        String id = attr(doc, "w:id", "w:val");
        Check.isTrue(id.matches("-\\d{7}") && !id.equals("-1234567"), "content-control id regenerated: " + id);
    }

    @Test
    public void customStylesAreScrambledEverywhereBuiltInOnesKept() throws Exception {
        Run r = strict();
        String doc = r.part("word/document.xml");
        String styles = r.part("word/styles.xml");
        String numbering = r.part("word/numbering.xml");
        String header = r.part("word/header1.xml");
        String glossary = r.part("word/glossary/document.xml");
        String glossaryStyles = r.part("word/glossary/styles.xml");
        List<String> ids = attrs(styles, "w:style", "w:styleId");
        Check.eq(List.of("Normal", "Heading1"), ids.subList(0, 2), "built-in IDs kept");
        Check.isTrue(styles.contains("<w:name w:val=\"heading 1\"/>") && styles.contains("<w:name w:val=\"Normal\"/>"),
                "built-in names kept");
        String custom = ids.get(4);
        Check.isTrue(custom.length() == "Tindlebury".length() && !custom.equals("Tindlebury"), "custom ID: " + custom);
        List<String> paragraphStyles = attrs(doc, "w:pStyle", "w:val");
        Check.eq(List.of("Heading1", custom), paragraphStyles.subList(0, 2), "document references");
        Check.eq(custom, attr(header, "w:pStyle", "w:val"), "header reference");
        Check.eq(custom, attr(numbering, "w:pStyle", "w:val"), "numbering level's style");
        Check.eq(custom, attr(glossary, "w:pStyle", "w:val"), "glossary reference");
        Check.eq(custom, attrs(glossaryStyles, "w:style", "w:styleId").get(1), "glossary's styles part");
        Check.eq(custom, attrs(styles, "w:next", "w:val").get(1), "w:next");
        String charStyle = ids.get(5);
        Check.eq(charStyle, attr(doc, "w:rStyle", "w:val"), "character style reference");
        Check.eq(charStyle, attrs(styles, "w:link", "w:val").get(2), "linked style");
        Check.eq(ids.get(6), attr(numbering, "w:styleLink", "w:val"), "numbering style link");
        Check.isFalse(ids.get(2).equals("Heading1Char"), "a custom linked style is scrambled");
        Check.eq(ids.get(2), attrs(styles, "w:link", "w:val").get(0), "and its reference");
        Check.isFalse(ids.get(3).equals("TableGrid"), "custom in one styles part: scrambled in all");
        Check.eq(ids.get(3), attr(doc, "w:tblStyle", "w:val"), "and its reference");
        Check.eq(ids.get(3), attrs(glossaryStyles, "w:style", "w:styleId").get(2), "and the other definition");
        Check.isFalse(ids.get(7).equals("Heading100"), "a three-digit run is not a built-in shape");
        Check.isTrue(styles.contains("w:val=\"TableNormal\""), "a reference on the built-in table is kept");
        Check.isFalse(r.part("word/document.xml").contains("Quillmarsh"), "a reference to any other is not");
        List<String> names = attrs(styles, "w:name", "w:val");
        String customName = names.get(4);
        Check.eq(customName, attr(glossary, "w:style", "w:val"), "a building block's style name maps alike");
        Check.isTrue(customName.matches("[A-Z][a-z]{9} [A-Z][a-z]{7}"), "custom name scrambled in shape");
        List<String> latent = attrs(styles, "w:lsdException", "w:name");
        Check.eq(List.of("Normal", "heading 1"), latent.subList(0, 2), "latent names on the built-in table");
        Check.isFalse(latent.get(2).startsWith("Kestrelmoor"), "a latent name not on the table: scrambled");
        Check.eq("Light Grid Accent 1", latent.get(3), "a latent built-in name no style defines is kept");
        Check.isTrue(r.kept().test("normal") && r.kept().test("heading"), "kept IDs and names recorded");
    }

    /**
     * Review M3-6-a/b finding 1: LibreOffice writes user styles without customStyle, so "not custom" alone is not
     * "built-in". Only IDs and names on the fixed table of application built-in styles are kept.
     */
    @Test
    public void unflaggedUserStylesAreScrambledToo() throws Exception {
        Run r = strict();
        String styles = r.part("word/styles.xml");
        String doc = r.part("word/document.xml");
        List<String> ids = attrs(styles, "w:style", "w:styleId");
        List<String> names = attrs(styles, "w:name", "w:val");
        Check.isFalse(styles.contains("Secret") || styles.contains("Vexmoor") || styles.contains("Calderbrook"),
                "user styles without customStyle are scrambled: " + ids.subList(8, 10));
        Check.eq(ids.get(9), attrs(doc, "w:pStyle", "w:val").get(2), "the scrambled ID maps alike in the document");
        Check.eq(ids.get(8), attrs(doc, "w:rStyle", "w:val").get(1), "and in a run style");
        Check.eq("Heading2", ids.get(10), "a LibreOffice built-in ID is kept");
        Check.eq("Heading 2", names.get(names.size() - 1), "and LibreOffice's capitalised name");
        Check.isTrue(names.get(names.size() - 3).length() == "heading 1 Calderbrook".length(), "name length kept");
    }

    @Test
    public void theBuiltInTableHasASourcePerEntry() throws Exception {
        List<String> lines = Files.readAllLines(TestPaths.sanitizer()
                .resolve("src/main/resources/docsan/ooxml/wml/builtin-styles.txt"), StandardCharsets.UTF_8);
        int names = 0;
        int ids = 0;
        for (String l : lines) {
            if (l.startsWith("#")) {
                continue;
            }
            String[] f = l.split("\t", -1);
            Check.eq(3, f.length, "KIND VALUE SOURCE: " + l);
            Check.isTrue(Set.of("name", "id").contains(f[0]), "kind: " + l);
            Check.isTrue(Set.of("oe376", "word", "word-rule", "libreoffice").contains(f[2]), "source: " + l);
            Check.isTrue(!f[1].isBlank() && f[1].equals(f[1].strip()), "value: " + l);
            names += f[0].equals("name") ? 1 : 0;
            ids += f[0].equals("id") ? 1 : 0;
        }
        Check.isTrue(names >= 267 && ids >= 267, names + " names, " + ids + " ids");
        Check.isTrue(StyleIds.builtIn("name", "heading 1") && StyleIds.builtIn("id", "TOC1")
                && StyleIds.builtIn("id", "CommentText") && StyleIds.builtIn("name", "Table Contents"), "lookups");
        Check.isFalse(StyleIds.builtIn("name", "Heading1") || StyleIds.builtIn("id", "heading 1")
                || StyleIds.builtIn("name", "HEADING 1"), "kind and case count");
    }

    /** Review M3-6-a finding 2: content-control and division ids stay signed 32-bit integers. */
    @Test
    public void int32IdentifiersStayInRange() {
        StringBuilder all = new StringBuilder();
        List<String> in = new ArrayList<>();
        java.util.Random rnd = new java.util.Random(5);
        for (int i = 0; i < 300; i++) {
            long v = rnd.nextBoolean() ? -(1_000_000_000L + rnd.nextInt(1_147_483_648))
                    : 1_000_000_000L + rnd.nextInt(1_147_483_647);
            in.add(Long.toString(v));
            all.append(v).append(' ');
        }
        in.addAll(List.of("2147483647", "-2147483648", "7", "-42", "0", "4080680863"));
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(new byte[] {3}), AvoidSet.ofText(all.toString()));
        Set<String> outs = new java.util.HashSet<>();
        for (String v : in) {
            String o = e.ident(docsan.scramble.Idents.Shape.INT32, v);
            long n = Long.parseLong(o);
            Check.isTrue(n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE, "in range: " + v + " -> " + o);
            Check.eq(v.startsWith("-"), o.startsWith("-"), "sign kept: " + o);
            Check.eq(v.length(), o.length(), "digit count kept: " + o);
            Check.isTrue(outs.add(o), "injective: " + o);
            Check.eq(o, e.ident(docsan.scramble.Idents.Shape.INT32, v), "the same every time");
        }
    }

    /** Review M3-6-a finding 3: w14:paraId and textId stay in 1..0x7FFFFFFF ([MS-DOCX]). */
    @Test
    public void paragraphIdsStayBelowTwoToTheThirtyOne() throws Exception {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(new byte[] {4}), AvoidSet.ofText(""));
        Set<String> outs = new java.util.HashSet<>();
        java.util.Random rnd = new java.util.Random(6);
        for (int i = 0; i < 400; i++) {
            String v = String.format("%08X", 1 + rnd.nextInt(Integer.MAX_VALUE));
            String o = e.ident(docsan.scramble.Idents.Shape.HEX31, v);
            long n = Long.parseLong(o, 16);
            Check.isTrue(o.matches("[0-9A-F]{8}") && n >= 1 && n <= 0x7FFFFFFFL, "in range: " + o);
            Check.isTrue(outs.add(o), "injective");
        }
        Check.eq(List.of("hex31"), WmlParts.rules().attrRule(null, w("p"),
                new QName("http://schemas.microsoft.com/office/word/2010/wordml", "paraId")).args(), "rule");
        Check.eq(List.of("int32"), WmlParts.rules().attrRule(null, w("id"), w("val")).args(), "sdt id rule");
        Check.eq(List.of("int32"), WmlParts.rules().attrRule(null, w("div"), w("id")).args(), "div id rule");
        Run r = strict();
        long p = Long.parseLong(attr(r.part("word/document.xml"), "w:p", "w14:paraId"), 16);
        Check.isTrue(p >= 1 && p <= 0x7FFFFFFFL, "paraId in range");
    }

    @Test
    public void levelTextKeepsItsPlaceholders() throws Exception {
        Run r = strict();
        String lvl = attr(r.part("word/numbering.xml"), "w:lvlText", "w:val");
        Check.isTrue(lvl.matches("[A-Z][a-z]{8} %1\\.%2\\)"), "placeholders kept, text scrambled: " + lvl);
        LevelText t = new LevelText(new ScrambleEngine(RunKey.fromSeed(new byte[] {1}), AvoidSet.ofText("")));
        Check.eq("%1.%2.%3", t.rewrite("%1.%2.%3"), "placeholders only");
        Check.eq("•", t.rewrite("•"), "a symbol bullet stays");
        String pct = t.rewrite("Abcd%0x%");
        Check.isTrue(pct.matches("[A-Z][a-z]{3}%\\d[a-z]%"), "% without a level digit is punctuation: " + pct);
    }

    @Test
    public void settingsVariablesAndCompatibility() throws Exception {
        Run r = strict();
        String s = r.part("word/settings.xml");
        String name = attr(s, "w:docVar", "w:name");
        Check.isTrue(name.length() == 10 && !name.equals("Kilnharrow"), "variable name scrambled");
        Check.isTrue(attr(s, "w:docVar", "w:val").matches("[A-Z][a-z]{8} [A-Z][a-z]{7}"), "value scrambled");
        List<String> compat = attrs(s, "w:compatSetting", "w:name");
        Check.eq("compatibilityMode", compat.get(0), "a setting Word defines is kept");
        Check.isFalse(compat.get(1).equals("Wrenfallow"), "any other name is scrambled");
        Check.eq("15", attrs(s, "w:compatSetting", "w:val").get(0), "its value kept");
        Check.isTrue(s.contains("<w:decimalSymbol w:val=\".\"/>"), "punctuation stays");
        Check.isTrue(s.contains("<m:mathFont m:val=\"Cambria Math\"/>") && s.contains("<m:brkBinSub m:val=\"--\"/>")
                && s.contains("<m:defJc m:val=\"centerGroup\"/>"), "equation defaults kept (math.rules)");
        Matcher m = Pattern.compile("<m:t>([^<]*)</m:t>").matcher(r.part("word/document.xml"));
        Check.isTrue(m.find(), "equation text");
        String eq = m.group(1);
        Check.isTrue(eq.length() == 10 && !eq.equals("Umberleigh"), "equation text scrambled: " + eq);
    }

    @Test
    public void referencesStillMatch() throws Exception {
        Run r = strict();
        String rels = r.part("word/_rels/document.xml.rels");
        Matcher header = Pattern.compile("<Relationship Id=\"([^\"]+)\" Type=\"[^\"]*/header\"").matcher(rels);
        Check.isTrue(header.find(), "header relationship");
        Check.eq(header.group(1), attr(r.part("word/document.xml"), "w:headerReference", "r:id"),
                "r:id follows the renumbered relationship");
        Check.eq(attr(r.part("word/glossary/document.xml"), "w:name", "w:val"),
                attr(r.part("word/document.xml"), "w:docPart", "w:val"), "placeholder names its building block");
        Check.isTrue(r.part("word/footnotes.xml").contains("<w:footnote w:type=\"separator\" w:id=\"-1\">"),
                "separators kept");
        String shape = attr(r.part("word/document.xml"), "v:shape", "id");
        Check.isTrue(shape.length() == 10 && !shape.equals("Fenwhistle"), "VML shape id scrambled (M3-5)");
    }

    @Test
    public void sameSeedSameBytes() throws Exception {
        Check.eq(strict().members(), strict().members(), "a seeded run is repeatable");
    }

    // ---- what is not built or not known -----------------------------------------------------------------------------

    static String document(String body) {
        return "<w:document xmlns:w=\"" + W + "\" xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                + "math\"><w:body>" + body + "</w:body></w:document>";
    }

    static SanitizeException refused(String body) {
        return Check.fails(SanitizeException.class, () -> run(sample(document(body)), Options.Strictness.STRICT),
                "refused");
    }

    @Test
    public void fieldsAndBindingsAreBuiltHereAndNowhereElse() throws Exception {
        // M3-8 built FIELD, XPATH and PREFIX_MAP for Word parts: what M3-6 refused with exit 70 now goes through
        for (String body : List.of("<w:p><w:r><w:instrText> PAGE </w:instrText></w:r></w:p>",
                "<w:p><w:fldSimple w:instr=\" PAGE \"><w:r><w:t>1</w:t></w:r></w:fldSimple></w:p>",
                "<w:sdt><w:sdtPr><w:dataBinding w:xpath=\"/a[1]\" w:storeItemID=\"{0B1C2D3E-4F5A-4B6C-8D7E-"
                        + "9F0A1B2C3D4E}\"/></w:sdtPr><w:sdtContent><w:p/></w:sdtContent></w:sdt>")) {
            Check.isTrue(run(sample(document(body)), Options.Strictness.STRICT).check().passed(), "built: " + body);
        }
        // a rule set used without WmlParts' plugs still ends with exit 70: the kinds stay "not built" (PLAN.md 2.2)
        ValueRewriter plain = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {1}),
                AvoidSet.EMPTY), new KeptTokens());
        RuleSet rules = WmlParts.rules();
        QName none = null;
        for (Rule rule : List.of(rules.textRule(none, w("instrText")),
                rules.attrRule(none, w("dateFormat"), w("val")),
                rules.attrRule(none, w("dataBinding"), w("xpath")),
                rules.attrRule(none, w("dataBinding"), w("prefixMappings")))) {
            SanitizeException x = Check.fails(SanitizeException.class, () -> plain.rewrite(rule, "PAGE", null),
                    "not plugged: " + rule.kind());
            Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
            Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "not built");
        }
    }

    @Test
    public void markupWithNoRuleIsRefused() {
        SanitizeException x = refused("<w:p><m:oMath><m:quillmarsh/></m:oMath></w:p>");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "a name Office Math does not have: exit 6");
        x = refused("<w:p><w:quillmarsh/></w:p>");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "a name WordprocessingML does not have");
        x = refused("<w:p><w:r><w:t>a</w:t><w:style w:styleId=\"Normal\"/></w:r></w:p>");
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "a style definition outside the styles part (strict)");
    }

    @Test
    public void theStandardRegistryClaimsWordParts() throws Exception {
        PartRegistry r = PartRegistry.standard();
        PartName n = PartName.ofMember("word/a.xml", 0);
        for (String type : List.of(WML + "document.main+xml", WML + "template.main+xml",
                "application/vnd.ms-word.document.macroEnabled.main+xml",
                "application/vnd.ms-word.template.macroEnabledTemplate.main+xml", WML + "document.glossary+xml",
                WML + "header+xml", WML + "footer+xml", WML + "footnotes+xml", WML + "endnotes+xml",
                WML + "styles+xml", "application/vnd.ms-word.stylesWithEffects+xml", WML + "numbering+xml",
                WML + "settings+xml", WML + "webSettings+xml",
                // M3-7: comments and their companions, people, the font table.
                WML + "comments+xml", WML + "commentsExtended+xml", WML + "commentsIds+xml",
                WML + "commentsExtensible+xml", WML + "people+xml", WML + "fontTable+xml")) {
            Check.isTrue(r.handlerFor(type, List.of(), n) instanceof WmlParts, "claimed: " + type);
        }
        Check.eq(null, r.handlerFor(WML + "mailMergeRecipientData+xml", List.of(), n),
                "recipient data is not claimed (its unique tags are base64)");
    }

    // ---- style IDs alone --------------------------------------------------------------------------------------------

    @Test
    public void styleIdsAloneFromOneStylesPart() throws Exception {
        String styles = "<w:styles xmlns:w=\"" + W + "\"><w:style w:type=\"paragraph\" w:styleId=\"Normal\">"
                + "<w:name w:val=\"Normal\"/></w:style><w:style w:type=\"paragraph\" w:customStyle=\"true\" "
                + "w:styleId=\"Wexmoor\"><w:name w:val=\"Wexmoor Brief\"/></w:style><w:style w:type=\"paragraph\" "
                + "w:customStyle=\"0\" w:styleId=\"Title\"><w:name w:val=\"Title\"/></w:style><w:style "
                + "w:type=\"paragraph\" w:styleId=\"Yarrowdene\"><w:name w:val=\"Yarrowdene\"/></w:style><w:style "
                + "w:type=\"paragraph\" w:customStyle=\"1\" w:styleId=\"Quote\"><w:name w:val=\"Quote\"/></w:style>"
                + "</w:styles>";
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed(new byte[] {7}), AvoidSet.ofText(styles));
        KeptTokens kept = new KeptTokens();
        docsan.rules.ValueRewriter values = new docsan.rules.ValueRewriter(engine, kept);
        StyleIds none = new StyleIds();
        Check.eq("Normal", none.rewrite("id", "Normal", values, kept),
                "no styles part read: a value on the built-in table that nothing marks custom is kept");
        Check.isFalse(none.rewrite("id", "Yarrowdene", values, kept).equals("Yarrowdene"), "anything else is not");
        StyleIds s = new StyleIds();
        s.scan(styles.getBytes(StandardCharsets.UTF_8), Budget.unlimited());
        Check.eq("Normal", s.rewrite("id", "Normal", values, kept), "built-in ID");
        Check.eq("Normal", s.rewrite("name", "Normal", values, kept), "built-in name");
        Check.eq("Title", s.rewrite("id", "Title", values, kept), "customStyle=0 and on the table");
        Check.isFalse(s.rewrite("id", "Yarrowdene", values, kept).equals("Yarrowdene"),
                "no customStyle but not on the table: scrambled (review M3-6-a finding 1)");
        Check.isFalse(s.rewrite("name", "Quote", values, kept).equals("Quote"),
                "on the table but marked custom here: scrambled");
        String custom = s.rewrite("id", "Wexmoor", values, kept);
        Check.isFalse(custom.equals("Wexmoor"), "customStyle=true: scrambled");
        Check.eq(custom, s.rewrite("id", "Wexmoor", values, kept), "the same every time");
        Check.isFalse(s.rewrite("name", "Wexmoor Brief", values, kept).contains("Wexmoor"), "custom name");
        Check.isTrue(kept.test("normal") && kept.test("title"), "kept values recorded");
        ScrambleEngine denying = new ScrambleEngine(RunKey.fromSeed(new byte[] {7}), AvoidSet.ofText(styles),
                UserLists.parse(null, "Title\n".getBytes(StandardCharsets.UTF_8)), Options.DEFAULT_NUMBERS,
                Options.DEFAULT_DATES);
        Check.isFalse(s.rewrite("id", "Title", new docsan.rules.ValueRewriter(denying, kept), kept)
                .equals("Title"), "a deny-list entry is never kept");
    }
}

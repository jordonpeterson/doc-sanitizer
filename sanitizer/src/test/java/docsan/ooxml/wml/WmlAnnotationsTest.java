package docsan.ooxml.wml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.ooxml.common.EmbeddedFonts;
import docsan.opc.PartName;
import docsan.opc.PartRegistry;
import docsan.report.PartRecord;
import docsan.rules.Kind;
import docsan.rules.RuleSet;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import javax.xml.namespace.QName;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static docsan.ooxml.wml.WmlPartsTest.CT_NS;
import static docsan.ooxml.wml.WmlPartsTest.REL_NS;
import static docsan.ooxml.wml.WmlPartsTest.WML;
import static docsan.ooxml.wml.WmlPartsTest.attr;
import static docsan.ooxml.wml.WmlPartsTest.attrs;
import static docsan.ooxml.wml.WmlPartsTest.over;
import static docsan.ooxml.wml.WmlPartsTest.rel;
import static docsan.ooxml.wml.WmlPartsTest.resource;
import static docsan.ooxml.wml.WmlPartsTest.skeleton;

/**
 * Word annotations, links and removals (M3-7): a hand-made Word package written the way Word 2019 and later write
 * one (comments with the people, extended comments, comment ids and extensible comments parts; a font table;
 * hyperlinks; an attached template and a mail-merge data source with their external relationships) goes through the
 * standard registry in strict mode. Every planted word is gone, pass 3 passes, the markup is unchanged, and the links
 * between the parts (paragraph ids, durable ids, authors, relationship ids) still match. Embedded fonts are refused
 * (D4). Every word is invented.
 */
public class WmlAnnotationsTest {
    static final String MS = "http://schemas.microsoft.com/office/";

    /** Every invented word planted in the package. */
    static final List<String> WORDS = List.of("pellandor", "marsh", "grisewood", "fennick", "ledger", "corrowby",
            "tarnholt", "quellbrook", "ambersleigh", "wardens", "gorsemouth", "ysolde", "brackwater", "orrin",
            "thistledown", "tamsin", "woolgather", "wexcombe", "tally", "marrowgate", "fenmoor", "trading",
            "harrowgate", "tollbridge", "brindlecote", "saddleworth", "hollyhock", "pinmarket", "4417293856120044",
            "5f3c9a1e");

    /** The package; {@code fontParts} adds an embedded font to the font table. */
    static byte[] annotated(boolean fontParts) throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"odttf\" ContentType=\"application/vnd.openxmlformats-officedocument.obfuscatedFont\"/>"
                + over("/word/document.xml", WML + "document.main+xml")
                + over("/word/comments.xml", WML + "comments+xml")
                + over("/word/commentsExtended.xml", WML + "commentsExtended+xml")
                + over("/word/commentsIds.xml", WML + "commentsIds+xml")
                + over("/word/commentsExtensible.xml", WML + "commentsExtensible+xml")
                + over("/word/people.xml", WML + "people+xml")
                + over("/word/fontTable.xml", WML + "fontTable+xml")
                + over("/word/settings.xml", WML + "settings+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "word/document.xml") + "</Relationships>");
        z.add("word/document.xml", resource("annotated-document.xml"));
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "comments", "comments.xml")
                + "<Relationship Id=\"rId2\" Type=\"" + MS + "2011/relationships/commentsExtended\" "
                + "Target=\"commentsExtended.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + MS + "2016/09/relationships/commentsIds\" "
                + "Target=\"commentsIds.xml\"/>"
                + "<Relationship Id=\"rId4\" Type=\"" + MS + "2018/08/relationships/commentsExtensible\" "
                + "Target=\"commentsExtensible.xml\"/>"
                + "<Relationship Id=\"rId5\" Type=\"" + MS + "2011/relationships/people\" Target=\"people.xml\"/>"
                + rel("rId6", "fontTable", "fontTable.xml") + rel("rId7", "settings", "settings.xml")
                + "<Relationship Id=\"rId8\" Type=\"" + WmlPartsTest.T + "hyperlink\" "
                + "Target=\"https://intranet.fenmoor-trading.example/ledger/Hollyhock%20Pinmarket.aspx?row=4417\" "
                + "TargetMode=\"External\"/>"
                + "<Relationship Id=\"rId9\" Type=\"" + WmlPartsTest.T + "hyperlink\" "
                + "Target=\"mailto:wardens@fenmoor-trading.example\" TargetMode=\"External\"/>"
                + "</Relationships>");
        z.add("word/comments.xml", resource("comments.xml"));
        z.add("word/commentsExtended.xml", resource("comments-extended.xml"));
        z.add("word/commentsIds.xml", resource("comments-ids.xml"));
        z.add("word/commentsExtensible.xml", resource("comments-extensible.xml"));
        z.add("word/people.xml", resource("people.xml"));
        String fonts = resource("font-table.xml");
        if (fontParts) {
            fonts = fonts.replace("<w:font w:name=\"Liberation Serif\">", "<w:font w:name=\"Liberation Serif\">"
                    + "<w:embedRegular r:id=\"rId1\" w:fontKey=\"{0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D}\"/>");
        }
        z.add("word/fontTable.xml", fonts);
        if (fontParts) {
            z.add("word/_rels/fontTable.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                    + rel("rId1", "font", "fonts/font1.odttf") + "</Relationships>");
            z.add("word/fonts/font1.odttf", "not a real font: Hollyhock Pinmarket Regular");
        }
        z.add("word/settings.xml", resource("merge-settings.xml"));
        z.add("word/_rels/settings.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + WmlPartsTest.T + "attachedTemplate\" "
                + "Target=\"file:///C:/Users/ysolde/AppData/Roaming/Microsoft/Templates/Fenmoor%20Letter.dotm\" "
                + "TargetMode=\"External\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + WmlPartsTest.T + "mailMergeSource\" "
                + "Target=\"file:///C:\\Users\\ysolde\\Documents\\Harrowgate%20list.xlsx\" TargetMode=\"External\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + WmlPartsTest.T + "mailMergeSource\" "
                + "Target=\"\\\\pinmarket-fs01\\shared\\Harrowgate list.xlsx\" TargetMode=\"External\"/>"
                + "</Relationships>");
        return z.bytes();
    }

    static WmlPartsTest.Run strict() throws Exception {
        return WmlPartsTest.run(annotated(false), Options.Strictness.STRICT);
    }

    @Test
    public void everyPlantedWordIsGoneAndPassThreePasses() throws Exception {
        WmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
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
        for (String p : List.of("word/comments.xml", "word/commentsExtended.xml", "word/commentsIds.xml",
                "word/commentsExtensible.xml", "word/people.xml", "word/fontTable.xml", "word/settings.xml")) {
            Check.isTrue(actions.contains(p + " scrambled"), "report: " + p + " in " + actions);
        }
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        Map<String, String> before = members(annotated(false));
        WmlPartsTest.Run r = strict();
        for (String p : List.of("word/document.xml", "word/comments.xml", "word/commentsExtended.xml",
                "word/commentsIds.xml", "word/commentsExtensible.xml", "word/people.xml", "word/fontTable.xml",
                "word/settings.xml")) {
            Check.eq(skeleton(before.get(p)), skeleton(r.part(p)), "skeleton of " + p);
        }
    }

    @Test
    public void commentsAndTheirCompanionsStayLinked() throws Exception {
        WmlPartsTest.Run r = strict();
        String comments = r.part("word/comments.xml");
        String extended = r.part("word/commentsExtended.xml");
        String ids = r.part("word/commentsIds.xml");
        String extensible = r.part("word/commentsExtensible.xml");
        List<String> paraIds = attrs(comments, "w:p", "w14:paraId");
        Check.eq(2, paraIds.size(), "two comment paragraphs");
        for (String p : paraIds) {
            long n = Long.parseLong(p, 16);
            Check.isTrue(p.matches("[0-9A-F]{8}") && n >= 1 && n <= 0x7FFFFFFFL, "paraId in shape: " + p);
        }
        Check.isFalse(paraIds.contains("1C2D3E4F") || paraIds.contains("2D3E4F50"), "paraIds regenerated");
        Check.eq(paraIds, attrs(extended, "w15:commentEx", "w15:paraId"), "extended comments follow the paraIds");
        Check.eq(paraIds.get(0), attr(extended, "w15:commentEx", "w15:paraIdParent"), "the reply's parent");
        Check.eq(List.of("0", "1"), attrs(extended, "w15:commentEx", "w15:done"), "done flags kept");
        Check.eq(paraIds, attrs(ids, "w16cid:commentId", "w16cid:paraId"), "comment ids follow the paraIds");
        List<String> durable = attrs(ids, "w16cid:commentId", "w16cid:durableId");
        Check.isFalse(durable.contains("3A4B5C6D") || durable.contains("4B5C6D7E"), "durable ids regenerated");
        for (String d : durable) {
            long n = Long.parseLong(d, 16);
            Check.isTrue(d.matches("[0-9A-F]{8}") && n >= 1 && n <= 0x7FFFFFFFL, "durableId in shape: " + d);
        }
        Check.eq(durable, attrs(extensible, "w16cex:commentExtensible", "w16cex:durableId"),
                "extensible comments follow the durable ids");
        Check.eq("0", attr(extensible, "w16cex:commentExtensible", "w16cex:intelligentPlaceholder"), "flag kept");
        Check.eq(List.of("0", "1"), attrs(comments, "w:comment", "w:id"), "comment ids kept");
        Check.eq(List.of("0", "1"), attrs(r.part("word/document.xml"), "w:commentReference", "w:id"),
                "and their references");
        List<String> text = new ArrayList<>();
        java.util.regex.Matcher t = java.util.regex.Pattern.compile("<w:t>([^<]*)</w:t>").matcher(comments);
        while (t.find()) {
            text.add(t.group(1));
        }
        Check.eq(2, text.size(), "comment text");
        Check.isTrue(text.get(0).matches("[A-Z][a-z]{7} [a-z]{5} [a-z]{2} [a-z]{5}"), "shape kept: " + text);
    }

    @Test
    public void authorsMapAlikeInCommentsRevisionsAndPeople() throws Exception {
        WmlPartsTest.Run r = strict();
        String comments = r.part("word/comments.xml");
        String people = r.part("word/people.xml");
        String doc = r.part("word/document.xml");
        List<String> authors = attrs(comments, "w:comment", "w:author");
        Check.isTrue(authors.get(0).matches("[A-Z][a-z]{5} [A-Z][a-z]{9}"), "a name in shape: " + authors);
        Check.eq(authors.get(0), attr(doc, "w:ins", "w:author"), "the comment author is the revision author");
        List<String> persons = attrs(people, "w15:person", "w15:author");
        Check.eq(authors, persons.subList(0, 2), "people name the same authors");
        List<String> providers = attrs(people, "w15:presenceInfo", "w15:providerId");
        Check.eq(List.of("AD", "None"), providers.subList(0, 2), "providers [MS-DOCX] lists are kept");
        Check.isFalse(providers.get(2).equals("Windows Live"), "a two-word provider is scrambled as text");
        Check.eq(providers.get(2).length(), "Windows Live".length(), "in shape");
        List<String> users = attrs(people, "w15:presenceInfo", "w15:userId");
        Check.eq(persons.get(1), users.get(1), "under provider None the user id is the author's name, still");
        Check.isTrue(users.get(0).matches("[A-Z]::[a-z]{6}\\.[a-z]{10}@[a-z]{7}-[a-z]{7}\\.[a-z]{7}::"
                + "[0-9a-z]{8}-[0-9a-z]{4}-[0-9a-z]{4}-[0-9a-z]{4}-[0-9a-z]{12}"), "account id in shape: " + users);
        String date = attr(comments, "w:comment", "w:date");
        Check.isTrue(date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")
                && !date.equals("2024-05-06T10:00:00Z"), "comment date shifted: " + date);
        Check.eq(date, attr(doc, "w:ins", "w:date"), "one offset per run");
        String utc = attr(r.part("word/commentsExtensible.xml"), "w16cex:commentExtensible", "w16cex:dateUtc");
        Check.eq(java.time.Duration.ofHours(7), java.time.Duration.between(java.time.Instant.parse(date),
                java.time.Instant.parse(utc)), "the UTC date shifted by the same offset");
        Check.eq(utc, attr(doc, "w:ins", "w16du:dateUtc"), "and w16du:dateUtc");
    }

    @Test
    public void hyperlinksTemplateAndMailMerge() throws Exception {
        WmlPartsTest.Run r = strict();
        String rels = r.part("word/_rels/document.xml.rels");
        String doc = r.part("word/document.xml");
        java.util.regex.Matcher h = java.util.regex.Pattern.compile("<Relationship Id=\"([^\"]+)\" Type=\"[^\"]*"
                + "/hyperlink\" Target=\"([^\"]+)\" TargetMode=\"External\"/>").matcher(rels);
        List<String> ids = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        while (h.find()) {
            ids.add(h.group(1));
            targets.add(h.group(2));
        }
        Check.eq(2, targets.size(), "two hyperlinks: " + rels);
        Check.isTrue(targets.get(0).startsWith("https://example.invalid/"), "to the placeholder host: " + targets);
        Check.isTrue(targets.get(1).matches("mailto:[a-z]{7}@example\\.invalid"), "mail link: " + targets);
        List<String> linkIds = attrs(doc, "w:hyperlink", "r:id");
        Check.eq(ids, linkIds, "r:id follows the renumbered relationships");
        String tooltip = attr(doc, "w:hyperlink", "w:tooltip");
        Check.isTrue(tooltip.matches("[A-Z][a-z]{6} [a-z]{6}"), "tooltip scrambled in shape: " + tooltip);
        Check.isFalse(attr(doc, "w:hyperlink", "w:anchor").equals("Tarnholt"), "anchor scrambled");

        String settings = r.part("word/settings.xml");
        String srels = r.part("word/_rels/settings.xml.rels");
        List<String> st = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Target=\"([^\"]+)\"").matcher(srels);
        while (m.find()) {
            st.add(m.group(1));
        }
        Check.eq(3, st.size(), "template and two data sources");
        for (String t : st) {
            Check.isTrue(t.startsWith("https://example.invalid/"), "no file: or UNC target: " + t);
        }
        Check.isTrue(srels.contains("TargetMode=\"External\""), "still external");
        Check.eq(attr(settings, "w:attachedTemplate", "r:id"),
                srels.replaceAll("(?s).*<Relationship Id=\"([^\"]+)\" Type=\"[^\"]*/attachedTemplate\".*", "$1"),
                "template r:id maps");
        Check.eq(attr(settings, "w:dataSource", "r:id"), attrs(srels, "Relationship", "Id").get(1),
                "data source r:id maps");
        String connect = attr(settings, "w:connectString", "w:val");
        Check.eq(("Provider=Microsoft.ACE.OLEDB.12.0;User ID=Admin;Data Source=C:\\Users\\ysolde\\Documents\\"
                + "Harrowgate list.xlsx;Mode=Read").length(), connect.length(), "connection string keeps its length");
        Check.isTrue(connect.indexOf(';') == "Provider=Microsoft.ACE.OLEDB.12.0".length(), "punctuation kept");
        Check.isFalse(connect.contains("Provider"), "connection string scrambled");
        Check.isFalse(attr(settings, "w:query", "w:val").contains("SELECT"), "query scrambled");
        Check.eq("formLetters", attr(settings, "w:mainDocumentType", "w:val"), "enumerations kept");
        Check.eq("native", attr(settings, "w:dataType", "w:val"), "mail-merge data type kept (closed list)");
        Check.eq("letter", attr(settings, "w:documentType", "w:val"), "document type kept (closed list)");
        RuleSet rules = WmlParts.rules();
        for (String e : List.of("dataType", "documentType")) {
            docsan.rules.Rule rule = rules.attrRule(null, WmlPartsTest.w(e), WmlPartsTest.w("val"));
            Check.eq(Kind.KEEP_ENUM, rule.kind(), e + ": a closed list");
            Check.isFalse(rule.vocabulary().contains("Hollyhock"), e + ": anything else is scrambled");
        }
        Check.eq("dbColumn", attrs(settings, "w:type", "w:val").get(1), "field map type kept");
        Check.isFalse(attr(settings, "w:mappedName", "w:val").equals("First Name"), "mapped names scrambled");
    }

    @Test
    public void fontTableKeepsNamesAndRegeneratesNumbers() throws Exception {
        WmlPartsTest.Run r = strict();
        String f = r.part("word/fontTable.xml");
        Check.eq(List.of("Calibri", "ＭＳ 明朝", "Liberation Serif", "Calibri Light"), attrs(f, "w:font", "w:name"),
                "font names kept (D9, KEEP_FONT)");
        Check.eq(List.of("MS Mincho", "Times New Roman"), attrs(f, "w:altName", "w:val"), "alternative names kept");
        List<String> panose = attrs(f, "w:panose1", "w:val");
        Check.isTrue(panose.get(0).matches("[0-9A-F]{20}") && !panose.get(0).equals("020F0502020204030204"),
                "PANOSE regenerated in shape (s:ST_Panose): " + panose);
        Check.isTrue(panose.get(1).matches("[0-9A-F]{20}"), "every PANOSE");
        Check.isTrue(panose.get(2).matches("[A-Z][a-z]{10}"), "a value that is not hex is scrambled as text");
        List<String> usb0 = attrs(f, "w:sig", "w:usb0");
        Check.isTrue(usb0.get(0).matches("[0-9A-F]{8}") && !usb0.get(0).equals("E4002EFF"),
                "signature regenerated in shape (w:ST_LongHexNumber): " + usb0);
        Check.isTrue(usb0.get(1).matches("[A-Z][a-z]{10}"), "a signature that is not hex is scrambled as text");
        Check.eq(attr(f, "w:sig", "w:usb3"), attr(f, "w:sig", "w:csb1"), "the same value maps alike");
        Check.eq(List.of("00", "80", "00", "00"), attrs(f, "w:charset", "w:val"), "character sets kept");
        Check.eq(List.of("swiss", "roman", "roman", "swiss"), attrs(f, "w:family", "w:val"), "families kept");
        Check.isTrue(r.kept().test("calibri") && r.kept().test("liberation"), "kept names recorded");
    }

    // ---- embedded fonts (D4) ------------------------------------------------------------------------------------------

    @Test
    public void embeddedFontsAreRefused() throws Exception {
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> WmlPartsTest.run(annotated(true), Options.Strictness.STRICT), "refused");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        Check.eq(LogCode.EMBEDDED_FONT, x.reason(), "an embedded font");
        Check.eq(614, LogCode.EMBEDDED_FONT.number(), "E0614");
    }

    @Test
    public void embeddedFontsAreRefusedBeforeAnyPartIsTransformed() throws Exception {
        // A field in the main part would end the run with exit 70 (M3-8) if parts were transformed first.
        byte[] in = annotated(true);
        byte[] field = replaceMember(in, "word/document.xml", resource("annotated-document.xml")
                .replace("<w:t>Gorsemouth</w:t>", "<w:instrText> PAGE </w:instrText>"));
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> WmlPartsTest.run(field, Options.Strictness.STRICT), "refused");
        Check.eq(LogCode.EMBEDDED_FONT, x.reason(), "refused while planning, whatever comes first");
    }

    @Test
    public void theRegistryRefusesFontsByTypeOrRelationship() throws Exception {
        PartRegistry reg = PartRegistry.standard();
        PartName n = PartName.ofMember("word/fonts/a.bin", 0);
        for (String type : List.of("application/vnd.openxmlformats-officedocument.obfuscatedFont",
                "application/x-fontdata", "application/x-font-ttf")) {
            Check.isTrue(reg.handlerFor(type, List.of(), n) instanceof EmbeddedFonts, "by type: " + type);
        }
        Check.isTrue(reg.handlerFor("application/octet-stream",
                List.of("http://schemas.openxmlformats.org/officeDocument/2006/relationships/font"), n)
                instanceof EmbeddedFonts, "by relationship, whatever the type");
        Check.isTrue(reg.handlerFor("application/octet-stream",
                List.of("http://purl.oclc.org/ooxml/officeDocument/relationships/font"), n)
                instanceof EmbeddedFonts, "strict relationship");
        SanitizeException x = Check.fails(SanitizeException.class, () -> new EmbeddedFonts().accept(n, 7), "accept");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        Check.eq(LogCode.EMBEDDED_FONT, x.reason(), "reason");
    }

    // ---- the table ----------------------------------------------------------------------------------------------------

    @Test
    public void extensionRulesFollowTheClauses() {
        RuleSet r = WmlParts.rules();
        String w15 = MS + "word/2012/wordml";
        String cid = MS + "word/2016/wordml/cid";
        String cex = MS + "word/2018/wordml/cex";
        QName none = null;
        Check.eq("author", r.attrRule(none, new QName(w15, "person"), new QName(w15, "author")).scope(),
                "people authors are authors");
        Check.eq("author", r.attrRule(none, new QName(w15, "presenceInfo"), new QName(w15, "userId")).scope(),
                "user ids are names in the author scope");
        Check.eq(Kind.KEEP_ENUM, r.attrRule(none, new QName(w15, "presenceInfo"), new QName(w15, "providerId"))
                .kind(), "providers");
        for (QName[] a : List.of(new QName[] {new QName(w15, "commentEx"), new QName(w15, "paraId")},
                new QName[] {new QName(w15, "commentEx"), new QName(w15, "paraIdParent")},
                new QName[] {new QName(cid, "commentId"), new QName(cid, "paraId")},
                new QName[] {new QName(cid, "commentId"), new QName(cid, "durableId")},
                new QName[] {new QName(cex, "commentExtensible"), new QName(cex, "durableId")})) {
            Check.eq(List.of("hex31"), r.attrRule(none, a[0], a[1]).args(), "IDENT hex31: " + a[1]);
        }
        Check.eq(Kind.DATE, r.attrRule(none, new QName(cex, "commentExtensible"), new QName(cex, "dateUtc"))
                .kind(), "dateUtc");
        Check.eq(Kind.DATE, r.attrRule(none, WmlPartsTest.w("comment"),
                new QName(MS + "word/2023/wordml/word16du", "dateUtc")).kind(), "w16du:dateUtc anywhere");
        Check.eq(Kind.KEEP_FONT, r.attrRule(none, WmlPartsTest.w("font"), WmlPartsTest.w("name")).kind(), "font");
        Check.eq(Kind.IDENT, r.attrRule(none, WmlPartsTest.w("panose1"), WmlPartsTest.w("val")).kind(), "PANOSE");
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    static Map<String, String> members(byte[] zip) throws Exception {
        Map<String, String> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                m.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    static byte[] replaceMember(byte[] zip, String name, String content) throws Exception {
        ZipMaker z = new ZipMaker();
        for (Map.Entry<String, String> e : members(zip).entrySet()) {
            z.add(e.getKey(), e.getKey().equals(name) ? content : e.getValue());
        }
        return z.bytes();
    }
}

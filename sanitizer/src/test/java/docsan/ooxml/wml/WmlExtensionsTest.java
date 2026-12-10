package docsan.ooxml.wml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.ooxml.common.DrawingRules;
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
import docsan.testkit.ZipMaker;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
 * The Word 2010 to 365 extension markup (work item H-1b): the w14 text effects and OpenType features of run
 * properties, the w14 and w15 settings, paragraph, section, content-control and numbering extensions, w16cid's
 * numbering durable id, and the w14/wp14 drawing ids of [MS-DOCX] and [MS-ODRAWXML]. A hand-made document with every
 * admitted extension goes through the standard registry in strict mode: every planted word and every original id is
 * gone, flags, enumerations and in-range effect numbers are kept, out-of-range numbers are scrambled, ids are
 * regenerated within the bounds the specifications require, pass 3 passes and the markup is unchanged. Extension
 * names no rule admits are still refused. Every word, number and GUID is invented; nothing here comes from a fixture
 * or a corpus.
 */
public class WmlExtensionsTest {
    static final String MS = "http://schemas.microsoft.com/office/";
    static final String W14 = MS + "word/2010/wordml";
    static final String W15 = MS + "word/2012/wordml";
    static final String W16CID = MS + "word/2016/wordml/cid";
    static final String WP14 = MS + "word/2010/wordprocessingDrawing";
    static final String V = "urn:schemas-microsoft-com:vml";

    /** Every invented word planted in the sample. */
    static final List<String> WORDS = List.of("brindlecote", "sallowmere", "tarnhollow", "wexcombe", "mossgarth");

    /** The original ids, GUID pieces and out-of-range numbers: none may survive. */
    static final List<String> IDS = List.of("1F2E3D4C", "2B3C4D5E", "3C4D5E6F", "4D5E6F70", "5E6F7081", "9A708192",
            "6A7B8C9D", "7C6B5A49", "3E7A1C55", "71D5E2B9F4A0", "1234567890", "98765432", "4294967", "123456",
            "1357924", "2A3B4C5D");

    static QName q(String ns, String local) {
        return new QName(ns, local);
    }

    static QName w(String local) {
        return WmlPartsTest.w(local);
    }

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void theExtensionsAreAdmittedAndOthersAreNot() {
        RuleSet r = WmlParts.rules();
        for (String n : List.of("glow", "shadow", "reflection", "textOutline", "textFill", "scene3d", "props3d",
                "ligatures", "numForm", "numSpacing", "stylisticSets", "styleSet", "cntxtAlts", "srgbClr",
                "schemeClr", "gradFill", "gsLst", "gs", "lin", "path", "fillToRect", "prstDash", "miter", "camera",
                "lightRig", "rot", "bevelT", "bevelB", "extrusionClr", "contourClr", "conflictMode",
                "discardImageEditingData", "entityPicker", "lumMod", "hueMod")) {
            Check.isTrue(r.knowsName(q(W14, n)), "w14:" + n);
        }
        for (String n : List.of("footnoteColumns", "collapsed")) {
            Check.isTrue(r.knowsName(q(W15, n)), "w15:" + n);
        }
        QName none = null;
        Check.eq(Kind.KEEP_BOOL, r.attrRule(none, w("abstractNum"), q(W15, "restartNumberingAfterBreak")).kind(),
                "restart numbering after a break");
        Check.eq(Kind.KEEP_BOOL, r.attrRule(none, w("p"), q(W14, "noSpellErr")).kind(), "no spelling errors");
        // what H-1b does not admit stays unknown, so it is refused (exit 6)
        for (QName n : List.of(q(W14, "conflictIns"), q(W14, "conflictDel"), q(W14, "customXmlConflictInsRangeStart"),
                q(MS + "word/2015/wordml/symex", "symEx"), q(MS + "word/2020/wordml/sdtdatahash", "storeItemChecksum"),
                q(W15, "quillmarsh"))) {
            Check.isFalse(r.knowsName(n), n + " is not admitted");
        }
    }

    @Test
    public void kindsFollowTheSchemaAndTheBounds() {
        RuleSet r = WmlParts.rules();
        QName none = null;
        for (QName[] a : List.of(new QName[] {w("object"), q(W14, "anchorId")},
                new QName[] {w("pict"), q(W14, "anchorId")}, new QName[] {q(V, "rect"), q(W14, "anchorId")},
                new QName[] {q(V, "shapetype"), q(W14, "anchorId")}, new QName[] {q(W14, "docId"), q(W14, "val")})) {
            Rule rule = r.attrRule(none, a[0], a[1]);
            Check.isTrue(rule.kind() == Kind.IDENT && rule.shape() == Idents.Shape.HEX31, a[0] + "/@" + a[1]);
        }
        for (String holder : List.of("anchor", "inline")) {
            for (String id : List.of("anchorId", "editId")) {
                Rule rule = r.attrRule(none, q("http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing",
                        holder), q(WP14, id));
                Check.isTrue(rule.kind() == Kind.IDENT && rule.shape() == Idents.Shape.HEX31,
                        "wp14:" + id + " on wp:" + holder + ": below 0x80000000 ([MS-ODRAWXML] 2.18.2)");
            }
        }
        Rule durable = r.attrRule(none, w("num"), q(W16CID, "durableId"));
        Check.isTrue(durable.kind() == Kind.IDENT && durable.shape() == Idents.Shape.INT32, "a list's durable id");
        Rule dpi = r.attrRule(none, q(W14, "defaultImageDpi"), q(W14, "val"));
        Check.isTrue(dpi.kind() == Kind.KEEP_INT && dpi.min() == 0 && dpi.max() == 99999, "dpi: five digits");
        QName rPr = w("rPr");
        Rule set = r.attrRule(q(W14, "stylisticSets"), q(W14, "styleSet"), q(W14, "id"));
        Check.isTrue(set.kind() == Kind.KEEP_INT && set.max() == 99999, "stylistic set: five digits");
        Rule dir = r.attrRule(rPr, q(W14, "shadow"), q(W14, "dir"));
        Check.isTrue(dir.kind() == Kind.KEEP_INT && dir.min() == 0 && dir.max() == 21599999
                && dir.args().contains("sig5"), "an angle within ST_PositiveFixedAngle, five significant digits");
        Rule blur = r.attrRule(rPr, q(W14, "shadow"), q(W14, "blurRad"));
        Check.isTrue(blur.kind() == Kind.KEEP_INT && blur.min() == 0 && blur.args().contains("sig5"),
                "a coordinate: an integer, five significant digits");
        Rule alpha = r.attrRule(q(W14, "srgbClr"), q(W14, "alpha"), q(W14, "val"));
        Check.isTrue(alpha.kind() == Kind.KEEP_INT && alpha.min() == 0 && alpha.max() == 100000,
                "ST_PositiveFixedPercentage: 0..100000");
        Rule srgb = r.attrRule(q(W14, "shadow"), q(W14, "srgbClr"), q(W14, "val"));
        Rule dml = r.attrRule(null, q("http://schemas.openxmlformats.org/drawingml/2006/main", "srgbClr"),
                new QName("", "val"));
        Check.eq(dml.kind(), srgb.kind(), "an RGB colour is kept as DrawingML's a:srgbClr is (gate-issues/026)");
        Rule algn = r.attrRule(rPr, q(W14, "shadow"), q(W14, "algn"));
        Check.isTrue(algn.vocabulary().contains("none") && algn.vocabulary().size() == 10,
                "w14:ST_RectAlignment: DrawingML's values and none");
        Check.eq(16, r.attrRule(rPr, q(W14, "ligatures"), q(W14, "val")).vocabulary().size(), "ST_Ligatures");
        for (String n : List.of("glow", "shadow", "ligatures", "textFill", "props3d")) {
            Check.isTrue(r.knows(rPr, q(W14, n)), "w14:" + n + " in w:rPr");
            Check.isFalse(r.knows(w("pPr"), q(W14, n)), "w14:" + n + " not in w:pPr");
        }
        Check.isFalse(r.knows(rPr, q(W14, "srgbClr")), "a colour only inside an effect");
        Check.isTrue(r.knows(w("settings"), w("uiCompat97To2003")), "the Word 97-2003 interface flag in settings");
        Check.isFalse(DrawingRules.load().knowsName(q(W14, "ligatures")), "the w14 table is Word's only");
    }

    @Test
    public void boundedNumbersAreKeptOnlyWithinTheirBounds() throws Exception {
        RuleSet r = WmlParts.rules();
        QName none = null;
        ValueRewriter v = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {9}),
                AvoidSet.ofText("Brindlecote")), new KeptTokens());
        Rule dpi = r.attrRule(none, q(W14, "defaultImageDpi"), q(W14, "val"));
        for (String kept : List.of("96", "220", "32767")) {
            Check.eq(kept, v.rewrite(dpi, kept, null), "a resolution Word writes: " + kept);
        }
        String big = v.rewrite(dpi, "4294967", null);
        Check.isTrue(!big.equals("4294967") && big.matches("\\d{7}"), "beyond five digits: scrambled: " + big);
        Rule edit = r.attrRule(none, q("http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing",
                "inline"), q(WP14, "editId"));
        for (String id : List.of("9A708192", "FFFFFFFF", "00000001")) {
            String o = v.rewrite(edit, id, null);
            long n = Long.parseLong(o, 16);
            Check.isTrue(o.matches("[0-9A-F]{8}") && n >= 1 && n <= 0x7FFFFFFFL && !o.equals(id),
                    "an edit id is regenerated below 0x80000000: " + id + " -> " + o);
        }
        Rule durable = r.attrRule(none, w("num"), q(W16CID, "durableId"));
        String d = v.rewrite(durable, "1234567890", null);
        Check.isTrue(d.matches("\\d{10}") && Long.parseLong(d) <= Integer.MAX_VALUE && !d.equals("1234567890"),
                "a durable id regenerated within the signed 32-bit range: " + d);
        for (String wide : List.of("12345678901234", "-98765432109876", "9999999999")) {
            String o = v.rewrite(durable, wide, null);
            long n = Long.parseLong(o);
            Check.isTrue(n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE && !o.contains(wide.replace("-", "")),
                    "an out-of-range durable id comes out within the signed 32-bit range: " + wide + " -> " + o);
            Check.eq(o, v.rewrite(durable, wide, null), "the same original, the same output");
        }
        QName rPr = w("rPr");
        Rule dir = r.attrRule(rPr, q(W14, "shadow"), q(W14, "dir"));
        for (String kept : List.of("0", "2700000", "5400000", "21540000", "12345")) {
            Check.eq(kept, v.rewrite(dir, kept, null), "an angle of at most five significant digits: " + kept);
        }
        for (String not : List.of("19840512", "21600000", "123456", "-2700000", "2700000f", "918273645")) {
            Check.isFalse(v.rewrite(dir, not, null).equals(not), "scrambled: " + not);
        }
        Rule alpha = r.attrRule(q(W14, "srgbClr"), q(W14, "alpha"), q(W14, "val"));
        Check.eq("100000", v.rewrite(alpha, "100000", null), "a full percentage kept");
        Check.eq("60000", v.rewrite(alpha, "60000", null), "a percentage kept");
        for (String not : List.of("100001", "918273645", "-60000", "918273645emu", "60000fd")) {
            Check.isFalse(v.rewrite(alpha, not, null).equals(not), "scrambled: " + not);
        }
        Rule satMod = r.attrRule(q(W14, "schemeClr"), q(W14, "satMod"), q(W14, "val"));
        Check.eq("175000", v.rewrite(satMod, "175000", null), "a percentage modulation kept");
        Check.isFalse(v.rewrite(satMod, "175001", null).equals("175001"), "six significant digits scrambled");
        Rule kx = r.attrRule(rPr, q(W14, "shadow"), q(W14, "kx"));
        Check.eq("-1200000", v.rewrite(kx, "-1200000", null), "a skew angle kept");
        Check.isFalse(v.rewrite(kx, "5400000", null).equals("5400000"), "a skew beyond ST_FixedAngle scrambled");
        Rule rad = r.attrRule(rPr, q(W14, "glow"), q(W14, "rad"));
        Check.eq("63500", v.rewrite(rad, "63500", null), "a coordinate kept");
        Check.isFalse(v.rewrite(rad, "27273042316900", null).equals("27273042316900"), "a long coordinate");
        Rule width = r.attrRule(rPr, q(W14, "textOutline"), q(W14, "w"));
        Check.eq("9525", v.rewrite(width, "9525", null), "a line width kept");
        Check.isFalse(v.rewrite(width, "19840512", null).equals("19840512"), "eight significant digits scrambled");
    }

    /** Review H-1b-a F1: a nine-digit number, plain or with a unit suffix or sign, in every numeric effect slot. */
    @Test
    public void nineDigitNumbersInEveryEffectSlotAreScrambled() throws Exception {
        String doc = resource("ext-document.xml");
        java.util.regex.Matcher el = java.util.regex.Pattern.compile("<w14:[A-Za-z0-9]+[^>]*>").matcher(doc);
        List<String> variants = List.of("918273645", "-918273645", "918273645f", "918273645emu", "918273645fd");
        StringBuilder out = new StringBuilder();
        int slots = 0;
        while (el.find()) {
            java.util.regex.Matcher a = java.util.regex.Pattern.compile("(w14:[A-Za-z0-9]+=\")-?\\d+(\")")
                    .matcher(el.group());
            StringBuilder tag = new StringBuilder();
            while (a.find()) {
                a.appendReplacement(tag, a.group(1) + variants.get(slots++ % variants.size()) + a.group(2));
            }
            a.appendTail(tag);
            el.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(tag.toString()));
        }
        el.appendTail(out);
        Check.isTrue(slots >= 40, "every numeric slot planted: " + slots);
        WmlPartsTest.Run r = WmlPartsTest.run(sample(Map.of("ext-document.xml", out.toString())),
                Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        Check.isFalse(r.part("word/document.xml").contains("918273645"), "no planted number survives");
    }

    /** Coordinator round 1: the run-property extensions only where the schema puts them. */
    @Test
    public void effectsOutsideTheirParentsAreRefused() throws Exception {
        String doc = resource("ext-document.xml");
        SanitizeException e = refused("ext-document.xml", doc.replace("<w15:collapsed/>",
                "<w15:collapsed/><w14:glow w14:rad=\"63500\"/>"));
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "a text effect in paragraph properties");
        e = refused("ext-document.xml", doc.replace("<w14:cntxtAlts/>", "<w14:cntxtAlts/><w14:srgbClr w14:val=\"000000\"/>"));
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "a colour directly in run properties");
        e = refused("ext-document.xml", doc.replace("<w14:round/>", "<w14:round/><w14:camera w14:prst=\"orthographicFront\"/>"));
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "a camera in a text outline");
    }

    /** Coordinator round 1: ECMA-376 1st edition's Word 97-2003 interface flag in settings is kept. */
    @Test
    public void theWord97InterfaceFlagIsKept() throws Exception {
        String settings = resource("ext-settings.xml").replace("<w:zoom ", "<w:uiCompat97To2003 w:val=\"0\"/><w:zoom ");
        WmlPartsTest.Run r = WmlPartsTest.run(sample(Map.of("ext-settings.xml", settings)), Options.Strictness.STRICT);
        Check.eq(List.of("0"), attrs(r.part("word/settings.xml"), "w:uiCompat97To2003", "w:val"), "the flag kept");
    }

    // ---- a document through the standard registry -------------------------------------------------------------------

    static byte[] sample(Map<String, String> replace) throws IOException {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", "<Types xmlns=\"" + CT_NS + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + over("/word/document.xml", WML + "document.main+xml")
                + over("/word/settings.xml", WML + "settings+xml")
                + over("/word/numbering.xml", WML + "numbering+xml")
                + "</Types>");
        z.add("_rels/.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "officeDocument", "word/document.xml") + "</Relationships>");
        z.add("word/document.xml", part(replace, "ext-document.xml"));
        z.add("word/_rels/document.xml.rels", "<Relationships xmlns=\"" + REL_NS + "\">"
                + rel("rId1", "settings", "settings.xml") + rel("rId2", "numbering", "numbering.xml")
                + "</Relationships>");
        z.add("word/settings.xml", part(replace, "ext-settings.xml"));
        z.add("word/numbering.xml", part(replace, "ext-numbering.xml"));
        return z.bytes();
    }

    static String part(Map<String, String> replace, String name) throws IOException {
        return replace.containsKey(name) ? replace.get(name) : resource(name);
    }

    static WmlPartsTest.Run strict() throws Exception {
        return WmlPartsTest.run(sample(Map.of()), Options.Strictness.STRICT);
    }

    @Test
    public void everyPlantedWordAndIdIsGoneAndPassThreePasses() throws Exception {
        WmlPartsTest.Run r = strict();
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
    }

    @Test
    public void markupFlagsAndInRangeNumbersAreKept() throws Exception {
        WmlPartsTest.Run r = strict();
        for (Map.Entry<String, String> e : Map.of("word/document.xml", "ext-document.xml", "word/settings.xml",
                "ext-settings.xml", "word/numbering.xml", "ext-numbering.xml").entrySet()) {
            Check.eq(skeleton(resource(e.getValue())), skeleton(r.part(e.getKey())), "skeleton of " + e.getKey());
        }
        String doc = r.part("word/document.xml");
        Check.eq(List.of("50800", "38100", "2700000", "tl"), List.of(attr(doc, "w14:shadow", "w14:blurRad"),
                attr(doc, "w14:shadow", "w14:dist"), attr(doc, "w14:shadow", "w14:dir"),
                attr(doc, "w14:shadow", "w14:algn")), "shadow geometry kept, as DrawingML's");
        Check.eq(List.of("000000", "4472C4", "ED7D31"), attrs(doc, "w14:srgbClr", "w14:val"), "colours kept");
        Check.eq(List.of("accent1", "accent2", "accent2"), attrs(doc, "w14:schemeClr", "w14:val"), "scheme colours");
        Check.eq("standardContextual", attr(doc, "w14:ligatures", "w14:val"), "ligatures kept");
        Check.eq("oldStyle", attr(doc, "w14:numForm", "w14:val"), "number form kept");
        Check.eq("warmMatte", attr(doc, "w14:props3d", "w14:prstMaterial"), "material kept");
        Check.eq("orthographicFront", attr(doc, "w14:camera", "w14:prst"), "camera kept");
        Check.eq("2", attrs(doc, "w14:styleSet", "w14:id").get(0), "a stylistic set number kept");
        Check.eq(List.of("1"), attrs(doc, "w14:styleSet", "w14:val"), "a stylistic set's flag kept");
        String sixDigits = attrs(doc, "w14:styleSet", "w14:id").get(1);
        Check.isTrue(sixDigits.matches("\\d{6}") && !sixDigits.equals("123456"), "six digits scrambled: " + sixDigits);
        String dir = attr(doc, "w14:reflection", "w14:dir");
        Check.isTrue(dir.matches("\\d{8}") && !dir.equals("98765432"), "an angle beyond its range scrambled: " + dir);
        Check.eq("5400000", attr(doc, "w14:reflection", "w14:fadeDir"), "an angle in range kept");
        Check.eq("1", attr(doc, "w:p", "w14:noSpellErr"), "the spelling flag kept");
        Check.eq("2", attr(doc, "w15:footnoteColumns", "w:val"), "footnote columns kept");
        List<String> ids = new ArrayList<>();
        ids.add(attr(doc, "w:pict", "w14:anchorId"));
        ids.add(attr(doc, "v:rect", "w14:anchorId"));
        ids.add(attr(doc, "w:object", "w14:anchorId"));
        ids.add(attr(doc, "wp:inline", "wp14:anchorId"));
        ids.add(attr(doc, "wp:inline", "wp14:editId"));
        ids.addAll(attrs(doc, "w:p", "w14:paraId"));
        String settings = r.part("word/settings.xml");
        ids.add(attr(settings, "w14:docId", "w14:val"));
        Check.eq(8, ids.size(), "eight drawn hex ids");
        for (String id : ids) {
            long n = Long.parseLong(id, 16);
            Check.isTrue(id.matches("[0-9A-F]{8}") && n >= 1 && n <= 0x7FFFFFFFL, "regenerated in its bounds: " + id);
        }
        Check.eq(List.of("0"), attrs(settings, "w14:conflictMode", "w14:val"), "co-authoring flag kept");
        Check.eq(List.of("1"), attrs(settings, "w14:discardImageEditingData", "w14:val"), "image flag kept");
        Check.isTrue(attr(settings, "w15:docId", "w15:val").matches("\\{[0-9A-F-]{36}}"), "a GUID stays a GUID");
        String numbering = r.part("word/numbering.xml");
        Check.eq("0", attr(numbering, "w:abstractNum", "w15:restartNumberingAfterBreak"), "restart flag kept");
        String durable = attr(numbering, "w:num", "w16cid:durableId");
        Check.isTrue(durable.matches("\\d{10}") && Long.parseLong(durable) <= Integer.MAX_VALUE,
                "a durable id in its range: " + durable);
        Check.isTrue(doc.contains("mc:Ignorable=\"w14 w15 w16se w16cid w16 w16cex w16sdtdh w16du wp14\""),
                "the ignorable prefixes Word writes");
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), WmlPartsTest.run(sample(Map.of()), Options.Strictness.STANDARD).members(),
                "no warning-class event in the sample");
    }

    static SanitizeException refused(String part, String content) {
        return Check.fails(SanitizeException.class, () -> WmlPartsTest.run(sample(Map.of(part, content)),
                Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void extensionMarkupNoRuleAdmitsIsStillRefused() throws Exception {
        String doc = resource("ext-document.xml");
        SanitizeException e = refused("ext-document.xml", doc.replace("<w14:cntxtAlts/>",
                "<w14:cntxtAlts/><w14:conflictIns w:id=\"1\" w:author=\"Mossgarth\"/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "conflict markup is not admitted");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a foreign name");
        e = refused("ext-document.xml", doc.replace("<w:t>Brindlecote sallowmere</w:t>",
                "<w16se:symEx w16se:font=\"Segoe UI Emoji\" w16se:char=\"1F600\"/>"));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "symbol extensions are not admitted");
        e = refused("ext-document.xml", doc.replace("<w14:ligatures w14:val=\"standardContextual\"/>",
                "<w14:ligatures w14:val=\"standardContextual\" w14:quillmarsh=\"1\"/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an attribute the w14 schema does not have");
        e = refused("ext-document.xml", doc.replace("<w:r><w:object ", "<w:r w14:anchorId=\"0A1B2C3D\"><w:object "));
        Check.eq(LogCode.MARKUP_NO_RULE, e.reason(), "an anchor id where neither [MS-DOCX] nor Word puts one");
        e = refused("ext-numbering.xml", resource("ext-numbering.xml").replace("w:numId=\"1\"",
                "w:numId=\"1\" w16cid:quillmarsh=\"1\""));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a name the cid schema does not have");
    }
}

package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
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

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static docsan.ooxml.sml.SmlPartsTest.attrs;
import static docsan.ooxml.sml.SmlPartsTest.resource;
import static docsan.ooxml.sml.SmlPartsTest.skeleton;

/**
 * The Excel 2010 to 365 extension markup (work item H-1c): the x14ac, x15ac, xr, xr2, xr3, xr6, xr9, xr10, x14, x15
 * and xcalcf extensions of [MS-XLSX] that Excel writes on workbooks, worksheets and styles, and LibreOffice's
 * calculation settings. A hand-made workbook with every admitted extension goes through the standard registry in
 * strict mode: every planted word, the absolute path and every original revision GUID are gone, the same GUID maps to
 * the same output in every part, the published extension URIs, flags, feature names and in-range numbers are kept,
 * out-of-range numbers are scrambled, pass 3 passes and the markup is unchanged. Extension names no rule admits are
 * still refused. Every word, number and GUID is invented; nothing here comes from a fixture or a corpus.
 */
public class SmlExtensionsTest {
    static final String X = SmlPartsTest.X;
    static final String MS = "http://schemas.microsoft.com/office/spreadsheetml/";
    static final String X14 = MS + "2009/9/main";
    static final String X14AC = MS + "2009/9/ac";
    static final String X15 = MS + "2010/11/main";
    static final String X15AC = MS + "2010/11/ac";
    static final String XR = MS + "2014/revision";
    static final String XR2 = MS + "2015/revision2";
    static final String XR3 = MS + "2016/revision3";
    static final String XR6 = MS + "2016/revision6";
    static final String XR9 = MS + "2016/revision9";
    static final String XR10 = MS + "2016/revision10";
    static final String XCALCF = MS + "2018/calcfeatures";
    static final String LOEXT = "http://schemas.libreoffice.org/";
    static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String XM = "http://schemas.microsoft.com/office/excel/2006/main";

    /** Every invented word planted in the extension markup (beside SmlPartsTest's words in the base sample). */
    static final List<String> WORDS = List.of("fallowcrest", "merrowdale", "pemberleaf", "quintonbrae", "users",
            "documents", "accounts", "ravensholt", "hollinsgate", "orrisdown", "caddenmoor", "thrushleigh");

    /** The original revision GUIDs, document id pieces and out-of-range numbers: none may survive. */
    static final List<String> IDS = List.of("4C2E9A71", "5B3D", "2D7B6E0F3A95", "3E7A1C55", "71D5E2B9F4A0",
            "9F1B2C3D", "94A5B6C7D8E9", "1123581A", "1618033988AB", "2236067A", "3E7A1C55B9D0", "123456",
            "55000000000000004", "71D5E2B9-F4A0", "6E5D4C3B", "0F1E2D3C", "9A8B7C6D", "5A4B3C2D", "7C6B5A49");

    /** The URIs H-1c adds to sml.ext-uri: three from [MS-XLSX] 2.2.4.11 and LibreOffice's. */
    static final Set<String> NEW_URIS = Set.of("{79F54976-1DA5-4618-B147-4CDE4B953A38}",
            "{140A7094-0E35-4892-8432-C4D2E57EDEB5}", "{B58B0392-4F1F-4190-BB64-5DF3571DCE5F}",
            "{7626C862-2A13-11E5-B345-FEFF819CDC9F}");

    static QName q(String ns, String local) {
        return new QName(ns, local);
    }

    static QName a(String local) {
        return new QName("", local);
    }

    /** Every first group of {@code regex} in {@code xml}, in order. */
    static List<String> all(String xml, String regex) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    // ---- the table --------------------------------------------------------------------------------------------------

    @Test
    public void eachExtensionIsAdmittedWhereTheSpecificationPutsIt() {
        RuleSet r = SmlParts.rules();
        QName ext = q(X, "ext");
        for (QName n : List.of(q(X14, "workbookPr"), q(X15, "workbookPr"), q(XCALCF, "calcFeatures"),
                q(LOEXT, "extCalcPr"))) {
            Check.isTrue(r.knows(ext, n), n + " inside x:ext");
            Check.isFalse(r.knows(q(X, "workbook"), n), n + " not outside an extension");
        }
        Check.isTrue(r.knows(q(X, "workbook"), q(XR, "revisionPtr")), "the revision pointer in the workbook");
        Check.isFalse(r.knows(q(X, "worksheet"), q(XR, "revisionPtr")), "and nowhere else");
        Check.isTrue(r.knows(q(MC, "Choice"), q(X15AC, "absPath")), "the absolute path in a Choice");
        Check.isFalse(r.knows(q(X, "workbook"), q(X15AC, "absPath")), "not outside one");
        Check.isTrue(r.knows(q(XCALCF, "calcFeatures"), q(XCALCF, "feature")), "calculation features");
        // what H-1c does not admit stays unknown, so it is refused (exit 6)
        for (QName n : List.of(q(X14, "conditionalFormattings"), q(X14, "dataValidations"),
                q(X14, "sparklineGroups"), q(X14, "pivotTableDefinition"), q(X14, "table"),
                q("http://schemas.microsoft.com/office/spreadsheetml/2016/pivotdefaultlayout", "pivotTableDefinition16"))) {
            Check.isTrue(r.knows(ext, n), n + " inside x:ext");
            Check.isFalse(r.knows(q(X, "worksheet"), n), n + " not outside an extension");
        }
        Check.isTrue(r.knows(q(X14, "cfRule"), q(XM, "f")) && r.knows(q(X14, "dataValidation"), q(XM, "sqref"))
                && r.knows(q(X14, "sparkline"), q(XM, "f")) && r.knows(q(X14, "cfRule"), q(X14, "dxf")),
                "formulas, ranges and formats inside the x14 twins");
        // x14:protectedRanges left this list in H-2, which admits it (SmlProtectionTest)
        for (QName n : List.of(q(X14, "ignoredErrors"), q(X14, "pivotEdits"),
                q(X14, "pivotChanges"), q(X14, "iconFilter"), q(X15, "dataModel"),
                q("http://schemas.microsoft.com/office/mac/excel/2008/main", "Foo"),   // H-3a admits ArchID and PLV
                q(MS + "2017/revision16", "uid"), q(LOEXT, "extCalcPrX"))) {
            Check.isFalse(r.knowsName(n), n + " is not admitted");
        }
    }

    @Test
    public void kindsFollowTheSchemaAndTheBounds() {
        RuleSet r = SmlParts.rules();
        QName none = null;
        QName ext = q(X, "ext");
        for (String ns : List.of(XR, XR2, XR3, XR6, XR9, XR10)) {
            for (QName on : List.of(q(X, "worksheet"), q(X, "table"), q(X, "tableColumn"), q(X, "workbookView"))) {
                Rule u = r.attrRule(none, on, q(ns, "uid"));
                Check.isTrue(u.kind() == Kind.IDENT && u.shape() == Idents.Shape.GUID, ns + " uid on " + on);
            }
        }
        QName ptr = q(XR, "revisionPtr");
        QName wb = q(X, "workbook");
        Check.eq(Idents.Shape.GUID, r.attrRule(wb, ptr, q(XR10, "uidLastSave")).shape(), "uidLastSave: a GUID");
        for (QName n : List.of(a("revIDLastSave"), q(XR6, "coauthVersionLast"), q(XR6, "coauthVersionMax"))) {
            Rule k = r.attrRule(wb, ptr, n);
            Check.isTrue(k.kind() == Kind.KEEP_INT && k.min() == 0 && k.max() == 99999, n + ": five digits");
        }
        Check.eq(Kind.TEXT, r.attrRule(wb, ptr, a("documentId")).kind(), "the document id is text");
        Check.eq(Kind.PATH, r.attrRule(q(MC, "Choice"), q(X15AC, "absPath"), a("url")).kind(), "a path");
        Check.eq(Kind.KEEP_MEASURE, r.attrRule(none, q(X, "row"), q(X14AC, "dyDescent")).kind(), "descent");
        Check.eq(Kind.KEEP_MEASURE, r.attrRule(none, q(X, "sheetFormatPr"), q(X14AC, "dyDescent")).kind(),
                "default descent");
        Check.eq(Kind.KEEP_BOOL, r.attrRule(none, q(X, "fonts"), q(X14AC, "knownFonts")).kind(), "known fonts");
        Check.eq(Kind.KEEP_BOOL, r.attrRule(ext, q(X15, "workbookPr"), a("chartTrackingRefBase")).kind(),
                "chart tracking");
        Rule dpi = r.attrRule(ext, q(X14, "workbookPr"), a("defaultImageDpi"));
        Check.isTrue(dpi.kind() == Kind.KEEP_INT && dpi.max() == 99999, "image resolution: five digits");
        Check.eq(Set.of("microsoft.com:RD", "microsoft.com:FV", "microsoft.com:Single", "Microsoft.com:LET_WF"),
                r.attrRule(q(XCALCF, "calcFeatures"), q(XCALCF, "feature"), a("name")).vocabulary(),
                "exactly the feature names [MS-XLSX] 2.6.199 lists");
        Check.eq(Set.of("CalcA1", "ExcelA1", "ExcelR1C1", "Unspecified"),
                r.attrRule(ext, q(LOEXT, "extCalcPr"), a("stringRefSyntax")).vocabulary(), "LibreOffice's four");
        Check.eq(Kind.FORMULA, r.textRule(q(X14, "formula1"), q(XM, "f")).kind(), "xm:f: x:ST_Formula");
        Check.eq(Rule.Ref.CELLS, r.textRule(q(X14, "conditionalFormatting"), q(XM, "sqref")).ref(), "xm:sqref");
        Check.eq(Idents.Shape.GUID, r.textRule(ext, q(X14, "id")).shape(), "a rule's id: a GUID");
        Check.eq(Idents.Shape.GUID, r.attrRule(q(X14, "conditionalFormatting"), q(X14, "cfRule"), a("id")).shape(),
                "and where the rule is defined");
        Check.eq(Kind.NUMBER_DATA, r.attrRule(q(X14, "sparklineGroups"), q(X14, "sparklineGroup"), a("manualMax"))
                .kind(), "a sparkline bound is data");
        Check.eq(Kind.TEXT, r.attrRule(q(X14, "dataValidations"), q(X14, "dataValidation"), a("prompt")).kind(),
                "validation messages");
        Rule legacy = r.attrRule(none, q("http://schemas.openxmlformats.org/drawingml/2006/main", "srgbClr"),
                q("http://schemas.microsoft.com/office/drawing/2010/main", "legacySpreadsheetColorIndex"));
        Check.isTrue(legacy.kind() == Kind.KEEP_INT && legacy.max() == 99999, "a legacy colour index ([MS-ODRAWXML])");
        Set<String> uris = r.attrRule(none, ext, a("uri")).vocabulary();
        Check.isTrue(uris.containsAll(NEW_URIS), "the published workbook extension URIs");
        Check.isTrue(uris.contains("{504A1905-F514-4F6F-8877-14C23A59335A}")
                && uris.contains("{504A1906-F514-4F6F-8877-14C23A59335A}"),
                "the table extension URI Excel writes and the one [MS-XLSX] 2.2.4.10 prints");
        // H-3a: Office for Mac's two extension URIs and the mx namespace URI are the only others (MacExcelExtensionsTest)
        Check.isTrue(uris.containsAll(Set.of("{7523E5D3-25F3-A5E0-1632-64F254C22452}",
                "{64002731-A6B0-56B0-2670-7721B7C09600}", "http://schemas.microsoft.com/office/mac/excel/2008/main")),
                "the URIs of the two Office for Mac elements");
        Check.isFalse(uris.stream().anyMatch(u -> u.toUpperCase(Locale.ROOT).startsWith("{7523E5D4")),
                "and not a neighbour of one");
    }

    @Test
    public void boundedNumbersAreKeptOnlyWithinTheirBounds() throws Exception {
        RuleSet r = SmlParts.rules();
        ValueRewriter v = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {9}),
                AvoidSet.ofText("Fallowcrest")), new KeptTokens());
        Rule descent = r.attrRule(null, q(X, "row"), q(X14AC, "dyDescent"));
        for (String kept : List.of("0.25", "0.2", "0", "0.35")) {
            Check.eq(kept, v.rewrite(descent, kept, null), "a descent Excel writes: " + kept);
        }
        String odd = v.rewrite(descent, "0.55000000000000004", null);
        Check.isTrue(!odd.equals("0.55000000000000004") && odd.matches("\\d\\.\\d{17}"),
                "a long descent is scrambled in shape: " + odd);
        Rule version = r.attrRule(q(X, "workbook"), q(XR, "revisionPtr"), q(XR6, "coauthVersionMax"));
        Check.eq("47", v.rewrite(version, "47", null), "a co-authoring version");
        Check.isFalse(v.rewrite(version, "123456", null).contains("123456"), "six digits are not kept");
        Rule feature = r.attrRule(q(XCALCF, "calcFeatures"), q(XCALCF, "feature"), a("name"));
        Check.eq("microsoft.com:RD", v.rewrite(feature, "microsoft.com:RD", null), "a published feature");
        Check.isFalse(v.rewrite(feature, "pemberleaf.example:QUINTONBRAE", null).toLowerCase(Locale.ROOT)
                .contains("pemberleaf"), "any other name is scrambled");
        Rule uid = r.attrRule(null, q(X, "worksheet"), q(XR, "uid"));
        String drawn = v.rewrite(uid, "{1123581A-3213-4455-8914-1618033988AB}", null);
        Check.isTrue(drawn.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}}")
                && !drawn.contains("1123581A"), "a uid is regenerated in shape: " + drawn);
        Check.eq(drawn, v.rewrite(r.attrRule(null, q(X, "cellStyle"), q(XR, "uid")),
                "{1123581A-3213-4455-8914-1618033988AB}", null), "the same GUID, the same output");
    }

    /**
     * Review H-1c round 1 (1, 4): the descent, a sparkline's line weight and the x14 colour slots keep only what Excel
     * writes: a descent or weight of at most two integer and four fraction digits; an indexed colour 0 to 65, a theme
     * colour 0 to 11, a tint from -1 to 1 with at most five significant digits. Anything else is scrambled digit by
     * digit, so no run of six digits or more survives.
     */
    @Test
    public void layoutNumbersAndX14ColoursAreBounded() throws Exception {
        RuleSet r = SmlParts.rules();
        ValueRewriter v = new ValueRewriter(new ScrambleEngine(RunKey.fromSeed(new byte[] {11}),
                AvoidSet.ofText("Fallowcrest")), new KeptTokens());
        List<Rule> layout = List.of(r.attrRule(null, q(X, "row"), q(X14AC, "dyDescent")),
                r.attrRule(null, q(X, "sheetFormatPr"), q(X14AC, "dyDescent")),
                r.attrRule(q(X14, "sparklineGroups"), q(X14, "sparklineGroup"), a("lineWeight")));
        for (Rule k : layout) {
            for (String kept : List.of("0.25", "0.2", "0", "1.25", "12.5", "0.75")) {
                Check.eq(kept, v.rewrite(k, kept, null), "a layout number Excel writes: " + kept);
            }
            for (String big : List.of("918273", "0.918273", "-918273", "123456789", "0.123456789", "12.34567",
                    "123.5")) {
                String out = v.rewrite(k, big, null);
                Check.isFalse(out.equals(big), "beyond two integer and four fraction digits: " + big);
                Check.eq(big.length(), out.length(), "scrambled in shape: " + big + " -> " + out);
            }
        }
        QName indexed = a("indexed");
        QName theme = a("theme");
        QName tint = a("tint");
        for (QName[] slot : new QName[][] {{q(X14, "colorScale"), q(X14, "color")},
                {q(X14, "dataBar"), q(X14, "fillColor")}, {q(X14, "dataBar"), q(X14, "axisColor")},
                {q(X14, "sparklineGroup"), q(X14, "colorSeries")}, {q(X14, "sparklineGroup"), q(X14, "colorLow")}}) {
            Rule ix = r.attrRule(slot[0], slot[1], indexed);
            Check.isTrue(ix.kind() == Kind.KEEP_INT && ix.min() == 0 && ix.max() == 65, slot[1] + " indexed 0..65");
            Rule th = r.attrRule(slot[0], slot[1], theme);
            Check.isTrue(th.kind() == Kind.KEEP_INT && th.min() == 0 && th.max() == 11, slot[1] + " theme 0..11");
            Rule ti = r.attrRule(slot[0], slot[1], tint);
            for (String kept : List.of("0", "-0.5", "0.39998", "1", "-1", "-0.24998")) {
                Check.eq(kept, v.rewrite(ti, kept, null), "a tint within -1 to 1, five significant digits: " + kept);
            }
            for (String big : List.of("0.39997558519241921", "-0.249977", "1.5", "918273", "0.918273")) {
                Check.isFalse(v.rewrite(ti, big, null).equals(big), "a tint beyond the bounds is scrambled: " + big);
            }
        }
        Check.eq(Long.valueOf(4294967295L), r.attrRule(null, q(X, "color"), indexed).max(),
                "the main namespace's x:color keeps its schema range (gate-issues/020)");
    }

    // ---- a workbook through the standard registry -------------------------------------------------------------------

    static Map<String, String> parts() throws Exception {
        Map<String, String> m = new HashMap<>();
        m.put("workbook.xml", resource("ext-workbook.xml"));
        m.put("sheet1.xml", resource("ext-sheet1.xml"));
        m.put("styles.xml", resource("ext-styles.xml"));
        return m;
    }

    static SmlPartsTest.Run run(Map<String, String> parts, Options.Strictness strictness) throws Exception {
        return SmlPartsTest.run(SmlPartsTest.sample(parts), strictness);
    }

    static SmlPartsTest.Run strict() throws Exception {
        return run(parts(), Options.Strictness.STRICT);
    }

    @Test
    public void everyPlantedWordPathAndIdIsGoneAndPassThreePasses() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            String s = e.getValue().toLowerCase(Locale.ROOT);
            for (String word : WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            for (String word : SmlPartsTest.WORDS) {
                Check.isFalse(s.contains(word), "planted word in " + e.getKey() + ": " + word);
            }
            for (String id : IDS) {
                Check.isFalse(e.getValue().toUpperCase(Locale.ROOT).contains(id), "original in " + e.getKey() + ": "
                        + id);
            }
        }
        String book = r.part("xl/workbook.xml");
        String url = attrs(book, "x15ac:absPath", "url").get(0);
        Check.isFalse(url.contains("C:") || url.contains("\\"), "no drive and no backslash path: " + url);
    }

    @Test
    public void markupAndPublishedConstantsAreKept() throws Exception {
        SmlPartsTest.Run r = strict();
        Map<String, String> in = Map.of("xl/workbook.xml", "ext-workbook.xml", "xl/worksheets/sheet1.xml",
                "ext-sheet1.xml", "xl/styles.xml", "ext-styles.xml");
        for (Map.Entry<String, String> e : in.entrySet()) {
            Check.eq(skeleton(resource(e.getValue())), skeleton(r.part(e.getKey())), "skeleton of " + e.getKey());
        }
        String book = r.part("xl/workbook.xml");
        Check.eq(List.of("12"), attrs(book, "xr:revisionPtr", "revIDLastSave"), "a revision counter kept");
        Check.eq(List.of("47"), attrs(book, "xr:revisionPtr", "xr6:coauthVersionLast"), "a version kept");
        Check.isTrue(attrs(book, "xr:revisionPtr", "xr6:coauthVersionMax").get(0).matches("[1-9]\\d{5}"),
                "a six-digit version scrambled in shape");
        Check.eq(List.of("32767"), attrs(book, "x14:workbookPr", "defaultImageDpi"), "the image resolution kept");
        Check.eq(List.of("1"), attrs(book, "x14:workbookPr", "discardImageEditData"), "a flag kept");
        Check.eq(List.of("1", "0"), attrs(book, "x15:workbookPr", "chartTrackingRefBase"), "chart tracking kept");
        List<String> features = attrs(book, "xcalcf:feature", "name");
        Check.eq(List.of("microsoft.com:RD", "microsoft.com:Single", "microsoft.com:FV", "Microsoft.com:LET_WF"),
                features.subList(0, 4), "published feature names kept");
        Check.isFalse(features.get(4).contains("example"), "an unpublished name scrambled: " + features.get(4));
        Check.eq(List.of("ExcelA1"), attrs(book, "loext:extCalcPr", "stringRefSyntax"), "LibreOffice's syntax kept");
        List<String> uris = attrs(book, "ext", "uri");
        Check.eq(new ArrayList<>(List.of("{79F54976-1DA5-4618-B147-4CDE4B953A38}",
                "{140A7094-0E35-4892-8432-C4D2E57EDEB5}", "{B58B0392-4F1F-4190-BB64-5DF3571DCE5F}",
                "{7626C862-2A13-11E5-B345-FEFF819CDC9F}")), new ArrayList<>(uris.subList(0, 4)),
                "published URIs kept");
        Check.isTrue(uris.get(4).matches("\\{[0-9A-F-]{36}}") && !uris.get(4).startsWith("{71D5E2B9"),
                "an unpublished URI regenerated: " + uris.get(4));
        Check.isTrue(book.contains("mc:Ignorable=\"x15 xr xr6 xr10 xr2\"")
                && book.contains("<mc:Choice Requires=\"x15\">"), "the compatibility attributes and their prefixes");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        Check.eq(List.of("0.25"), attrs(sheet, "sheetFormatPr", "x14ac:dyDescent"), "the default descent kept");
        List<String> rows = attrs(sheet, "row", "x14ac:dyDescent");
        Check.eq("0.25", rows.get(0), "a row's descent kept");
        Check.isTrue(rows.get(1).matches("0\\.\\d{17}") && !rows.get(1).equals("0.55000000000000004"),
                "a long descent scrambled in shape: " + rows.get(1));
        // the x14 twins (conditional formats, validations, sparklines)
        String ruleId = attrs(sheet, "x14:cfRule", "id").get(0);
        Check.isTrue(sheet.contains("<x14:id>" + ruleId + "</x14:id>"), "the worksheet's rule names its x14 twin");
        Check.eq(3L, attrs(sheet, "x14:cfRule", "id").stream().distinct().count(), "three rule ids");
        List<String> f = all(sheet, "<xm:f>([^<]*)</xm:f>");
        for (int i : List.of(0, 1, 3)) {
            java.math.BigDecimal p = new java.math.BigDecimal(f.get(i));
            Check.isTrue(p.signum() >= 0 && p.compareTo(java.math.BigDecimal.valueOf(100)) <= 0,
                    "a percent threshold stays within 0 to 100: " + f.get(i));
        }
        String sheet2 = attrs(book, "sheet", "name").get(1);
        String sheet3 = attrs(book, "sheet", "name").get(2);
        Check.eq("'" + sheet2 + "'!$B$1", f.get(2), "a threshold names the sheet as the workbook does");
        Check.isTrue(f.get(4).startsWith((sheet3.matches("[A-Za-z]+") ? sheet3 : "'" + sheet3 + "'") + "!$A$1=\""),
                "an expression names the sheet: " + f.get(4));
        Check.eq("'" + sheet2 + "'!$A$1:$A$9", f.get(5), "a list validation names the sheet");
        Check.eq(SmlPartsTest.cell(sheet, "D2"), f.get(6), "a date bound shifts as the date cell does");
        Check.isFalse(f.get(7).equals("45200"), "both date bounds shift");
        Check.eq("'" + sheet2 + "'!A1:B1", f.get(8), "a sparkline's data names the sheet");
        Check.eq(List.of("B2:C2 E2", "B3", "D2", "F2"), all(sheet, "<xm:sqref>([^<]*)</xm:sqref>"),
                "ranges kept");
        Check.eq(List.of("FF638EC6"), attrs(sheet, "x14:borderColor", "rgb"), "colours kept");
        Check.eq(List.of("3Flags", "NoIcons", "3Stars"), attrs(sheet, "x14:cfIcon", "iconSet"), "icon sets kept");
        String max = attrs(sheet, "x14:sparklineGroup", "manualMax").get(0);
        Check.isTrue(max.matches("[1-9]\\d{6}") && !max.equals("4829137"), "a sparkline bound scrambled: " + max);
        String styles = r.part("xl/styles.xml");
        Check.eq(List.of("1"), attrs(styles, "fonts", "x14ac:knownFonts"), "known fonts kept");
        String sheetUid = attrs(sheet, "worksheet", "xr:uid").get(0);
        Check.eq(sheetUid, attrs(styles, "cellStyle", "xr:uid").get(0),
                "the same original GUID in two parts, the same regenerated GUID");
        List<String> guids = new ArrayList<>(List.of(sheetUid, attrs(sheet, "autoFilter", "xr:uid").get(0),
                attrs(book, "workbookView", "xr2:uid").get(0), attrs(book, "xr:revisionPtr", "xr10:uidLastSave").get(0)));
        guids.add(attrs(sheet, "x14:dataValidation", "xr:uid").get(0));
        guids.add(attrs(sheet, "x14:sparklineGroup", "xr2:uid").get(0));
        for (String g : guids) {
            Check.isTrue(g.matches("\\{[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}}"), "regenerated in shape: " + g);
        }
        Check.eq(6L, guids.stream().distinct().count(), "distinct originals stay distinct");
    }

    @Test
    public void standardModeGivesTheSameOutput() throws Exception {
        Check.eq(strict().members(), run(parts(), Options.Strictness.STANDARD).members(),
                "no warning-class event in the sample");
    }

    /**
     * Review H-1c round 1 (2): each extension element is admitted only in the part and under the path [MS-XLSX] gives
     * it; the same element in another part or under another parent is refused (exit 6).
     */
    @Test
    public void extensionsOutOfPlaceAreRefused() throws Exception {
        String cf = "<ext uri=\"{78C0D931-6437-407D-A8EE-F0AAD7539E65}\" xmlns:x14=\"" + X14 + "\"><x14:"
                + "conditionalFormattings/></ext>";
        String book = resource("ext-workbook.xml");
        String sheet = resource("ext-sheet1.xml");
        String styles = resource("ext-styles.xml");
        Map<String, String> wrong = new java.util.LinkedHashMap<>();
        wrong.put("workbook.xml", book.replace("</extLst></workbook>", cf + "</extLst></workbook>"));
        wrong.put("styles.xml", styles.replace("</extLst></styleSheet>", "<ext uri=\"{CCE6A557-97BC-4B89-ADB6-"
                + "D9C93CAAB3DF}\" xmlns:x14=\"" + X14 + "\"><x14:dataValidations count=\"0\"/></ext></extLst>"
                + "</styleSheet>"));
        wrong.put("sheet1.xml", sheet.replace("<extLst><ext uri=\"{78C0D931", "<extLst><ext uri=\"{B025F937-C7B1-"
                + "47D3-B67F-A62EFF666E3E}\" xmlns:x14=\"" + X14 + "\"><x14:id>{6E5D4C3B-2A19-4F08-8E7D-"
                + "6C5B4A392817}</x14:id></ext><ext uri=\"{78C0D931"));
        for (Map.Entry<String, String> e : wrong.entrySet()) {
            Check.isFalse(e.getValue().equals(resource("ext-" + e.getKey())), "the sample changed: " + e.getKey());
            SanitizeException x = refused(e.getKey(), e.getValue());
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "out of place in " + e.getKey());
        }
        String path = "<mc:AlternateContent xmlns:mc=\"" + MC + "\"><mc:Choice Requires=\"x15\"><x15ac:absPath "
                + "url=\"C:\\Merrowdale\\\" xmlns:x15ac=\"" + X15AC + "\"/></mc:Choice></mc:AlternateContent>";
        SanitizeException x = refused("sheet1.xml", sheet.replace("<dimension ref=\"A1:F4\"/>",
                "<dimension ref=\"A1:F4\"/>" + path));
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "the workbook's path in a worksheet");
        x = refused("sheet1.xml", sheet.replace("<x14:dataValidation type=\"date\" operator=\"between\">", "<x14:dataValidation "
                + "type=\"date\" operator=\"between\"><x14:cfvo type=\"num\"/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "a threshold outside a colour scale, data bar or icon set");
    }

    static SanitizeException refused(String part, String content) throws Exception {
        Map<String, String> p = parts();
        p.put(part, content);
        return Check.fails(SanitizeException.class, () -> run(p, Options.Strictness.STRICT), "refused: " + part);
    }

    @Test
    public void extensionMarkupNoRuleAdmitsIsStillRefused() throws Exception {
        String book = resource("ext-workbook.xml");
        SanitizeException e = refused("workbook.xml", book.replace("</extLst>", "<ext uri=\"{FCE2AD5D-F65C-4FA6-"
                + "A056-5C36A1767C68}\"><x15:dataModel/></ext></extLst>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "the data model is not admitted");
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a foreign name");
        e = refused("workbook.xml", book.replace("</extLst>", "<ext uri=\"{7523E5D3-25F3-A5E0-1632-"
                + "64F254C22452}\" xmlns:mx=\"http://schemas.microsoft.com/office/mac/excel/2008/main\">"
                + "<mx:Unlisted Flags=\"2\"/></ext></extLst>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(),
                "Office for Mac's other markup is not admitted (H-3a admits mx:ArchID and mx:PLV only)");
        e = refused("workbook.xml", book.replace("chartTrackingRefBase=\"1\"",
                "chartTrackingRefBase=\"1\" thrushleigh=\"1\""));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an attribute the schema does not give x15:workbookPr");
        e = refused("workbook.xml", book.replace("<calcPr calcId=\"191029\"/>", "<calcPr calcId=\"191029\"/>"
                + "<x15:workbookPr chartTrackingRefBase=\"1\"/>"));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(),
                "an extension element outside an extension: refused as misplaced (review H-1c round 1)");
        e = refused("sheet1.xml", resource("ext-sheet1.xml").replace("<dimension ref=\"A1:F4\"/>",
                "<dimension ref=\"A1:F4\" xr16:uid=\"{0B9D4F26-8C41-4E71-A5D5-E2B9F4A03E7A}\" xmlns:xr16=\""
                        + MS + "2017/revision16\"/>"));
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "an unpublished revision namespace");
        e = refused("styles.xml", resource("ext-styles.xml").replace("x14ac:knownFonts=\"1\"",
                "x14ac:knownFonts=\"1\" x14ac:caddenmoor=\"1\""));
        Check.eq(LogCode.MARKUP_FOREIGN_NAME, e.reason(), "a name the x14ac schema does not have");
    }
}

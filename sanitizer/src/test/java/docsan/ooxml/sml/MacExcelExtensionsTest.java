package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.rules.RuleSet;
import docsan.testkit.Check;
import docsan.testkit.Test;

import javax.xml.namespace.QName;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static docsan.ooxml.sml.SmlPartsTest.attrs;
import static docsan.ooxml.sml.SmlPartsTest.resource;
import static docsan.ooxml.sml.SmlPartsTest.skeleton;

/**
 * Office for Mac's Excel markup (work item H-3a; manager decision, owner approved 2026-12-10): exactly two empty
 * elements, {@code mx:ArchID} in the workbook's extension list and {@code mx:PLV} in a worksheet's, each only under the
 * {@code x:ext/@uri} Excel writes for it, with attributes bounded to small integers. Not in any published
 * specification; the evidence is Excel-written files. Every other mx name, attribute or ext uri, and either element at
 * another parent, is refused (exit 6). Workbooks and values here are hand-made and invented.
 */
public class MacExcelExtensionsTest {
    static final String MX = "http://schemas.microsoft.com/office/mac/excel/2008/main";
    static final String X = SmlPartsTest.X;
    static final String ARCH_URI = "{7523E5D3-25F3-A5E0-1632-64F254C22452}";
    static final String PLV_URI = "{64002731-A6B0-56B0-2670-7721B7C09600}";

    static String book(String extensions) throws Exception {
        return resource("workbook.xml").replace("</workbook>", "<extLst>" + extensions + "</extLst></workbook>");
    }

    static String sheet(String extensions) throws Exception {
        return resource("sheet1.xml").replace("</worksheet>", "<extLst>" + extensions + "</extLst></worksheet>");
    }

    static String arch(String uri, String attrs) {
        return "<ext uri=\"" + uri + "\" xmlns:mx=\"" + MX + "\"><mx:ArchID " + attrs + "/></ext>";
    }

    static String plv(String uri, String attrs) {
        return "<ext uri=\"" + uri + "\" xmlns:mx=\"" + MX + "\"><mx:PLV " + attrs + "/></ext>";
    }

    static Map<String, String> parts(String workbookExt, String sheetExt) throws Exception {
        Map<String, String> m = new HashMap<>();
        if (workbookExt != null) {
            m.put("workbook.xml", book(workbookExt));
        }
        if (sheetExt != null) {
            m.put("sheet1.xml", sheet(sheetExt));
        }
        return m;
    }

    static SmlPartsTest.Run run(Map<String, String> parts, Options.Strictness s) throws Exception {
        return SmlPartsTest.run(SmlPartsTest.sample(parts), s);
    }

    static SanitizeException refused(Map<String, String> parts, String what) {
        return Check.fails(SanitizeException.class, () -> run(parts, Options.Strictness.STRICT), what);
    }

    static void refusedPolicy(Map<String, String> parts, String what) {
        Check.eq(ExitCode.POLICY_VIOLATION, refused(parts, what).code(), what);
    }

    @Test
    public void onlyTheTwoElementsAreAdmittedAndOnlyInsideAnExtension() {
        RuleSet r = SmlParts.rules();
        QName ext = new QName(X, "ext");
        Check.isTrue(r.knows(ext, new QName(MX, "ArchID")), "ArchID inside x:ext");
        Check.isTrue(r.knows(ext, new QName(MX, "PLV")), "PLV inside x:ext");
        Check.isFalse(r.knows(new QName(X, "workbook"), new QName(MX, "ArchID")), "ArchID not outside an extension");
        Check.isFalse(r.knows(new QName(X, "worksheet"), new QName(MX, "PLV")), "PLV not outside an extension");
        for (String other : List.of("Foo", "ArchId", "plv", "PageLayoutView", "Flags", "WScale")) {
            Check.isFalse(r.knowsName(new QName(MX, other)), "mx:" + other + " is not admitted");
        }
    }

    @Test
    public void bothElementsPassUnderTheirUrisAndKeepTheirSmallNumbers() throws Exception {
        for (Options.Strictness s : Options.Strictness.values()) {
            for (String arch : List.of(MX, ARCH_URI)) {
                for (String plv : List.of(MX, PLV_URI)) {
                    Map<String, String> in = parts(arch(arch, "Flags=\"2\""),
                            plv(plv, "Mode=\"1\" OnePage=\"1\" WScale=\"0\""));
                    SmlPartsTest.Run r = run(in, s);
                    Check.isTrue(r.check().passed(), "pass 3 passes: " + arch + " " + plv);
                    String book = r.part("xl/workbook.xml");
                    String sheet = r.part("xl/worksheets/sheet1.xml");
                    Check.eq(List.of("2"), attrs(book, "mx:ArchID", "Flags"), "the flag is kept");
                    Check.eq(List.of("1"), attrs(sheet, "mx:PLV", "Mode"), "the mode is kept");
                    Check.eq(List.of("1"), attrs(sheet, "mx:PLV", "OnePage"), "the one-page flag is kept");
                    Check.eq(List.of("0"), attrs(sheet, "mx:PLV", "WScale"), "the scale is kept");
                    Check.eq(List.of(arch), attrs(book, "ext", "uri"), "the workbook's uri is kept");
                    Check.eq(List.of(plv), attrs(sheet, "ext", "uri"), "the sheet's uri is kept");
                    Check.eq(skeleton(in.get("workbook.xml")), skeleton(book), "the workbook's markup is unchanged");
                    Check.eq(skeleton(in.get("sheet1.xml")), skeleton(sheet), "the sheet's markup is unchanged");
                }
            }
        }
    }

    @Test
    public void aNumberOutsideItsBoundIsScrambledNotKept() throws Exception {
        Map<String, String> in = parts(arch(MX, "Flags=\"4815162342\""),
                plv(MX, "Mode=\"73\" OnePage=\"918273\" WScale=\"4086\""));
        SmlPartsTest.Run r = run(in, Options.Strictness.STRICT);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String book = r.part("xl/workbook.xml");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        Check.isFalse(book.contains("4815162342"), "an author number of ten digits does not survive");
        Check.isFalse(sheet.contains("918273") || sheet.contains("\"73\"") || sheet.contains("4086"),
                "nor do the others");
        Check.isTrue(attrs(book, "mx:ArchID", "Flags").get(0).matches("[0-9]{10}"), "scrambled in shape");
        Check.isTrue(attrs(sheet, "mx:PLV", "WScale").get(0).matches("[0-9]{4}"), "scrambled in shape");
        // a value of the right shape but over the bound: 401 is not a scale the bound admits
        r = run(parts(null, plv(MX, "Mode=\"0\" OnePage=\"0\" WScale=\"401\"")), Options.Strictness.STRICT);
        Check.isFalse(r.part("xl/worksheets/sheet1.xml").contains("WScale=\"401\""), "401 is over the bound");
        r = run(parts(null, plv(MX, "Mode=\"0\" OnePage=\"0\" WScale=\"400\"")), Options.Strictness.STRICT);
        Check.isTrue(r.part("xl/worksheets/sheet1.xml").contains("WScale=\"400\""), "400 is within it");
        r = run(parts(null, plv(MX, "Mode=\"0\" OnePage=\"0\" WScale=\"-1\"")), Options.Strictness.STRICT);
        Check.isFalse(r.part("xl/worksheets/sheet1.xml").contains("WScale=\"-1\""), "a negative scale is not kept");
    }

    @Test
    public void anElementUnderAnotherUriIsRefused() throws Exception {
        refusedPolicy(parts(arch(PLV_URI, "Flags=\"2\""), null), "ArchID under the PLV uri");
        refusedPolicy(parts(null, plv(ARCH_URI, "Mode=\"0\" OnePage=\"0\" WScale=\"0\"")), "PLV under the ArchID uri");
        refusedPolicy(parts(arch("{11111111-2222-3333-4444-555555555555}", "Flags=\"2\""), null),
                "ArchID under an unlisted uri");
        refusedPolicy(parts(null, plv("{11111111-2222-3333-4444-555555555555}", "Mode=\"0\" OnePage=\"0\" WScale=\"0\"")),
                "PLV under an unlisted uri");
        refusedPolicy(parts(arch("http://example.invalid/mx", "Flags=\"2\""), null), "ArchID under a URL");
        refusedPolicy(parts("<ext xmlns:mx=\"" + MX + "\"><mx:ArchID Flags=\"2\"/></ext>", null),
                "ArchID in an extension without a uri");
        refusedPolicy(parts(arch(ARCH_URI.toLowerCase(java.util.Locale.ROOT), "Flags=\"2\""), null),
                "the uri is compared as written");
    }

    @Test
    public void anElementAtAnotherParentIsRefused() throws Exception {
        String mxDecl = " xmlns:mx=\"" + MX + "\"";
        refusedPolicy(parts(null, arch(ARCH_URI, "Flags=\"2\"")), "ArchID in a worksheet");
        refusedPolicy(parts(plv(PLV_URI, "Mode=\"0\" OnePage=\"0\" WScale=\"0\""), null), "PLV in the workbook");
        Map<String, String> m = new HashMap<>();
        m.put("workbook.xml", resource("workbook.xml").replace("<calcPr calcId=\"191029\"/>",
                "<calcPr calcId=\"191029\"/><mx:ArchID" + mxDecl + " Flags=\"2\"/>"));
        refusedPolicy(m, "ArchID directly in the workbook, outside an extension");
        m = new HashMap<>();
        m.put("sheet1.xml", resource("sheet1.xml").replace("<dimension ref=\"A1:F4\"/>",
                "<dimension ref=\"A1:F4\"/><mx:PLV" + mxDecl + " Mode=\"0\" OnePage=\"0\" WScale=\"0\"/>"));
        refusedPolicy(m, "PLV directly in the worksheet, outside an extension");
        // an extension list that is not the worksheet's own: the sheet view's
        m = new HashMap<>();
        m.put("sheet1.xml", resource("sheet1.xml").replace("</sheetView>", "<extLst>"
                + plv(PLV_URI, "Mode=\"0\" OnePage=\"0\" WScale=\"0\"") + "</extLst></sheetView>"));
        refusedPolicy(m, "PLV in a sheet view's extension list");
        m = new HashMap<>();
        m.put("sheet1.xml", resource("sheet1.xml").replace("</worksheet>", "<extLst><ext uri=\"" + PLV_URI + "\">"
                + "<ext uri=\"" + PLV_URI + "\"" + mxDecl + "><mx:PLV Mode=\"0\" OnePage=\"0\" WScale=\"0\"/></ext>"
                + "</ext></extLst></worksheet>"));
        refusedPolicy(m, "PLV in an extension nested in an extension");
    }

    @Test
    public void everyOtherMxNameAttributeOrChildIsRefused() throws Exception {
        String d = " xmlns:mx=\"" + MX + "\"";
        refusedPolicy(parts("<ext uri=\"" + MX + "\"" + d + "><mx:Foo Flags=\"2\"/></ext>", null),
                "an unknown mx element in the workbook");
        refusedPolicy(parts(null, "<ext uri=\"" + MX + "\"" + d + "><mx:PageLayout Mode=\"0\"/></ext>"),
                "an unknown mx element in a worksheet");
        refusedPolicy(parts(arch(MX, "Flags=\"2\" Caddenmoor=\"1\""), null), "an unknown attribute on ArchID");
        refusedPolicy(parts(arch(MX, "Flags=\"2\" mx:Flags=\"2\""), null), "an mx-qualified attribute on ArchID");
        refusedPolicy(parts(null, plv(MX, "Mode=\"0\" OnePage=\"0\" WScale=\"0\" Zoom=\"1\"")),
                "an unknown attribute on PLV");
        refusedPolicy(parts(null, plv(MX, "Mode=\"0\" OnePage=\"0\" WScale=\"0\" mx:Mode=\"1\"")),
                "an mx-qualified attribute on PLV");
        refusedPolicy(parts("<ext uri=\"" + MX + "\"" + d + "><mx:ArchID Flags=\"2\"><mx:Foo/></mx:ArchID></ext>", null),
                "a child inside ArchID");
        refusedPolicy(parts(null, "<ext uri=\"" + MX + "\"" + d + "><mx:PLV Mode=\"0\">merrowdale</mx:PLV></ext>"),
                "text inside PLV");
        refusedPolicy(parts("<ext uri=\"" + MX + "\"" + d + " mx:Flags=\"2\"><mx:ArchID Flags=\"2\"/></ext>", null),
                "an mx attribute on the extension");
    }
}

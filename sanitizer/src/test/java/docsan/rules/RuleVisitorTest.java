package docsan.rules;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.report.WarningCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.text.Units;
import docsan.xml.XmlRewriter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RuleVisitorTest {
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String HEAD = "<w:document xmlns:w=\"" + W + "\" xmlns:mc=\""
            + "http://schemas.openxmlformats.org/markup-compatibility/2006\">";

    record Out(String xml, KeptTokens kept, List<WarningCode> warnings) {
    }

    static RuleSet sample() throws Exception {
        return RuleLoader.withBase("sample", RuleLoaderTest.sampleRules());
    }

    static Out run(String xml, Options.Strictness s, UnaryOperator<String> rels) throws Exception {
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("visitor".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(xml));
        KeptTokens kept = new KeptTokens();
        java.util.LinkedHashSet<WarningCode> warnings = new java.util.LinkedHashSet<>();
        RuleVisitor v = new RuleVisitor(sample(), new ValueRewriter(engine, kept), kept,
                new RuleVisitor.Policy(s, 3, warnings::add), rels);
        byte[] out = XmlRewriter.rewrite(xml.getBytes(StandardCharsets.UTF_8), v, Budget.unlimited()).bytes();
        return new Out(new String(out, StandardCharsets.UTF_8), kept, List.copyOf(warnings));
    }

    static SanitizeException refused(String xml, Options.Strictness s) {
        return Check.fails(SanitizeException.class, () -> run(xml, s, null), "refused");
    }

    /** What pass 3 would find: output tokens that are input tokens and were not kept on purpose. */
    static Set<String> survivors(String in, Out out) {
        Set<String> s = new TreeSet<>(Units.tokens(out.xml()));
        s.retainAll(Units.tokens(in));
        s.removeIf(out.kept());
        return s;
    }

    static String attr(String xml, String element, String attr) {
        Matcher m = Pattern.compile("<" + Pattern.quote(element) + "\\b[^>]*?\\s" + Pattern.quote(attr)
                + "=\"([^\"]*)\"").matcher(xml);
        Check.isTrue(m.find(), "found " + element + "/@" + attr);
        return m.group(1);
    }

    /** The hand-made sample is fully covered by its rules in strict mode, and nothing survives unkept. */
    @Test
    public void sampleDocument() throws Exception {
        String in = Files.readString(TestPaths.resource("docsan/rules/sample-document.xml"), StandardCharsets.UTF_8);
        Out out = run(in, Options.Strictness.STRICT, id -> id.equals("rId7") ? "rId1" : null);
        String o = out.xml();
        Check.eq(Set.of(), survivors(in, out), "no unkept input token in the output");
        Check.eq(List.of(), out.warnings(), "no warnings");
        for (String word : List.of("Ormsby", "Quelland", "Vintrapolis", "Thrandle", "Pexworth", "Choicewords",
                "Halvering", "Fallbackish", "Morrowind", "Ledgerton", "Tallowmere", "Brisket", "quellandcorp",
                "4417829", "123456")) {
            Check.isFalse(o.contains(word), "scrambled: " + word);
        }
        Check.eq("center", attr(o, "w:jc", "w:val"), "enum kept");
        Check.eq("24", attr(o, "w:sz", "w:val"), "int kept");
        Check.eq("1F497D", attr(o, "w:color", "w:val"), "colour kept");
        Check.eq("en-US", attr(o, "w:lang", "w:val"), "language kept");
        Check.eq("Garamondish", attr(o, "w:rFonts", "w:ascii"), "font kept");
        Check.eq("preserve", attr(o, "w:t", "xml:space"), "xml:space kept");
        Check.eq("w14", attr(o, "w:document", "mc:Ignorable"), "Ignorable kept: w14 is declared");
        Check.eq("w14", attr(o, "mc:Choice", "Requires"), "Requires kept");
        Check.eq("rId1", attr(o, "w:hyperlink", "r:id"), "r:id mapped through the plan");
        Check.eq("7", attr(o, "w:ins", "w:id"), "index kept");
        Check.eq(W, attr(o, "w:document", "xmlns:w"), "known namespace kept");
        Check.isFalse(attr(o, "w:document", "xmlns:ns1").contains("example"), "unknown namespace scrambled");
        String rsid = attr(o, "w:p", "w:rsidR");
        Check.isTrue(rsid.matches("[0-9A-F]{8}") && !rsid.equals("00A1B2C3"), "rsid regenerated: " + rsid);
        Check.eq(attr(o, "w:bookmarkStart", "w:name"), attr(o, "w:hyperlink", "w:anchor"),
                "a bookmark and its anchor map to the same name");
        String date = attr(o, "w:ins", "w:date");
        Check.isTrue(date.matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ") && !date.startsWith("2021-04-05"),
                "date shifted: " + date);
        Check.isTrue(attr(o, "w:docVar", "w:val").matches("-[1-9]\\d{5}\\.\\d\\d"), "number data");
        Check.isTrue(o.contains("<?mso-application progid=\"Word.Document\"?>"), "instruction kept by its rule");
        Check.isTrue(o.contains("<![CDATA["), "CDATA section kept");
        Check.isTrue(o.contains("&amp;"), "reference kept");
        Check.eq(in.length(), o.length(), "every value kept its length here");
        Check.isTrue(out.kept().count("KEEP_FONT") == 1 && out.kept().count("KEEP_NS") >= 4, "kept by kind");
    }

    static void foreign(String xml, long what) {
        for (Options.Strictness s : Options.Strictness.values()) {
            SanitizeException x = refused(xml, s);
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 under " + s);
            Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "a name that cannot be kept, under " + s);
            Check.eq(what, x.numbers()[1], "what, under " + s);
        }
    }

    /** A name the rules do not know cannot be kept and cannot be changed (review M3-3-a finding 3). */
    @Test
    public void unknownNamesAreRefusedInEveryMode() throws Exception {
        foreign(HEAD + "<w:body><w:frobnicate>Quillborne text</w:frobnicate></w:body></w:document>",
                RuleVisitor.ELEMENT);
        foreign(HEAD + "<w:body><w:HenriettaBlackwood078051120/></w:body></w:document>", RuleVisitor.ELEMENT);
        foreign(HEAD + "<w:body><xml:HenriettaSecret/></w:body></w:document>", RuleVisitor.ELEMENT);
        foreign(HEAD + "<w:body><w:p w:Henrietta4111111111111111=\"x\"/></w:body></w:document>",
                RuleVisitor.ATTRIBUTE);
        foreign(HEAD + "<w:body><w:p secret=\"Quillborne\"/></w:body></w:document>", RuleVisitor.ATTRIBUTE);
    }

    /** A known name where no rule expects it: strict refuses; standard scrambles the value and warns (D6). */
    @Test
    public void knownNameInUnknownPosition() throws Exception {
        String xml = HEAD + "<w:body><w:alias w:val=\"Quillborne\">Vantreck</w:alias></w:body></w:document>";
        SanitizeException x = refused(xml, Options.Strictness.STRICT);
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "strict: exit 6");
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "reason");
        Check.eq(3L, x.numbers()[0], "part index");
        Check.eq((long) RuleVisitor.ELEMENT, x.numbers()[1], "an element");
        Out out = run(xml, Options.Strictness.STANDARD, null);
        Check.isFalse(out.xml().contains("Quillborne") || out.xml().contains("Vantreck"), "values scrambled");
        Check.isTrue(out.xml().contains("<w:alias w:val="), "the known names stay");
        Check.eq(List.of(WarningCode.UNKNOWN_POSITION, WarningCode.UNKNOWN_TEXT), out.warnings(), "warned");
        Check.eq(Set.of(), survivors(xml, out), "nothing unkept survives");
    }

    @Test
    public void knownAttributeInUnknownPosition() throws Exception {
        String xml = HEAD + "<w:body><w:p w:val=\"Quillborne\" w:rsidR=\"00AB12CD\"/></w:body></w:document>";
        SanitizeException x = refused(xml, Options.Strictness.STRICT);
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "strict refuses");
        Check.eq((long) RuleVisitor.ATTRIBUTE, x.numbers()[1], "an attribute");
        Out out = run(xml, Options.Strictness.STANDARD, null);
        Check.isFalse(out.xml().contains("Quillborne"), "value scrambled");
        Check.eq(List.of(WarningCode.UNKNOWN_POSITION), out.warnings(), "one warning");
    }

    /** Prefixes are written into every name: only conventional or machine-form ones (review M3-3-a finding 2). */
    @Test
    public void prefixesMustBeConventional() throws Exception {
        String mc = "http://schemas.openxmlformats.org/markup-compatibility/2006";
        foreign("<henriettablackwood:document xmlns:henriettablackwood=\"" + W + "\"><henriettablackwood:body/>"
                + "</henriettablackwood:document>", RuleVisitor.PREFIX);
        foreign("<w:document xmlns:w=\"" + W + "\" xmlns:henrietta=\"urn:acme:secret\"/>", RuleVisitor.PREFIX);
        foreign("<w:document xmlns:w=\"" + W + "\" xmlns:mc=\"" + mc + "\" xmlns:ns1=\"urn:acme:secret\""
                + " mc:Ignorable=\"ns1 quillsecret\"/>", RuleVisitor.PREFIX);
        foreign(HEAD + "<mc:AlternateContent><mc:Choice Requires=\"quillsecret\"/></mc:AlternateContent>"
                + "</w:document>", RuleVisitor.PREFIX);
        // a machine-form prefix on an unknown namespace is fine: the URI is scrambled, the prefix carries nothing
        Out out = run("<w:document xmlns:w=\"" + W + "\" xmlns:mc=\"" + mc + "\" xmlns:ns1=\"urn:acme:secret\""
                + " mc:Ignorable=\"ns1\"/>", Options.Strictness.STRICT, null);
        Check.eq("ns1", attr(out.xml(), "w:document", "mc:Ignorable"), "declared machine-form prefix kept");
        Check.isFalse(out.xml().contains("acme"), "unknown URI scrambled");
    }

    static final String MC_URI = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String SML = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static final String R_URI = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** Root elements of other formats, for the declaration tests: test rules only. */
    static final String ROOT_RULES = "format 1\n"
            + "ns x " + SML + "\n"
            + "ns a http://schemas.openxmlformats.org/drawingml/2006/main\n"
            + "ns xr http://schemas.microsoft.com/office/spreadsheetml/2014/revision\n"
            + "ns thm15 http://schemas.microsoft.com/office/thememl/2012/main\n"
            + "vocab test-ext-uri {05A4C25C-085E-4340-85A3-A5531E510DB2}\n"
            + "element x:workbook\nelement x:worksheet\nattr x:worksheet xr:uid IDENT guid\n"
            + "element x:sheetData\nelement a:theme\nattr a:theme name TEXT\nelement a:extLst\n"
            + "element a:ext\nattr a:ext uri KEEP_ENUM test-ext-uri\nelement thm15:themeFamily\n"
            + "attr thm15:themeFamily name TEXT\nattr thm15:themeFamily id IDENT guid\n"
            + "attr thm15:themeFamily vid IDENT guid\n";

    static Out runRoots(String xml, Options.Strictness s) throws Exception {
        RuleSet rules = RuleLoader.withBase("sample", RuleLoaderTest.sampleRules(), "roots", ROOT_RULES);
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("roots".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(xml));
        KeptTokens kept = new KeptTokens();
        java.util.LinkedHashSet<WarningCode> warnings = new java.util.LinkedHashSet<>();
        RuleVisitor v = new RuleVisitor(rules, new ValueRewriter(engine, kept), kept,
                new RuleVisitor.Policy(s, 3, warnings::add), null);
        byte[] out = XmlRewriter.rewrite(xml.getBytes(StandardCharsets.UTF_8), v, Budget.unlimited()).bytes();
        return new Out(new String(out, StandardCharsets.UTF_8), kept, List.copyOf(warnings));
    }

    /** Declared on every part root by the applications, used or not: accepted in both modes (review M3-3-a2). */
    static void rootAccepted(String what, String xml) throws Exception {
        for (Options.Strictness s : Options.Strictness.values()) {
            Out out = runRoots(xml, s);
            Check.eq(List.of(), out.warnings(), what + ": no warning under " + s);
            Check.eq(Set.of(), survivors(xml, out), what + ": nothing unkept under " + s);
            for (Matcher m = Pattern.compile("xmlns:(\\w+)=\"([^\"]*)\"").matcher(xml); m.find(); ) {
                Check.isTrue(out.xml().contains(m.group(0)), what + ": declaration kept for " + m.group(1));
            }
        }
    }

    @Test
    public void word365Root() throws Exception {
        String[][] decls = {
                {"wpc", "http://schemas.microsoft.com/office/word/2010/wordprocessingCanvas"},
                {"cx", "http://schemas.microsoft.com/office/drawing/2014/chartex"},
                {"cx1", "http://schemas.microsoft.com/office/drawing/2015/9/8/chartex"},
                {"cx2", "http://schemas.microsoft.com/office/drawing/2015/10/21/chartex"},
                {"cx3", "http://schemas.microsoft.com/office/drawing/2016/5/9/chartex"},
                {"cx4", "http://schemas.microsoft.com/office/drawing/2016/5/10/chartex"},
                {"cx5", "http://schemas.microsoft.com/office/drawing/2016/5/11/chartex"},
                {"cx6", "http://schemas.microsoft.com/office/drawing/2016/5/12/chartex"},
                {"cx7", "http://schemas.microsoft.com/office/drawing/2016/5/13/chartex"},
                {"cx8", "http://schemas.microsoft.com/office/drawing/2016/5/14/chartex"},
                {"mc", MC_URI},
                {"aink", "http://schemas.microsoft.com/office/drawing/2016/ink"},
                {"am3d", "http://schemas.microsoft.com/office/drawing/2017/model3d"},
                {"o", "urn:schemas-microsoft-com:office:office"},
                {"oel", "http://schemas.microsoft.com/office/2019/extlst"},
                {"r", R_URI},
                {"m", "http://schemas.openxmlformats.org/officeDocument/2006/math"},
                {"v", "urn:schemas-microsoft-com:vml"},
                {"wp14", "http://schemas.microsoft.com/office/word/2010/wordprocessingDrawing"},
                {"wp", "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"},
                {"w10", "urn:schemas-microsoft-com:office:word"},
                {"w", W},
                {"w14", "http://schemas.microsoft.com/office/word/2010/wordml"},
                {"w15", "http://schemas.microsoft.com/office/word/2012/wordml"},
                {"w16cex", "http://schemas.microsoft.com/office/word/2018/wordml/cex"},
                {"w16cid", "http://schemas.microsoft.com/office/word/2016/wordml/cid"},
                {"w16", "http://schemas.microsoft.com/office/word/2018/wordml"},
                {"w16du", "http://schemas.microsoft.com/office/word/2023/wordml/word16du"},
                {"w16sdtdh", "http://schemas.microsoft.com/office/word/2020/wordml/sdtdatahash"},
                {"w16sdtfl", "http://schemas.microsoft.com/office/word/2024/wordml/sdtformatlock"},
                {"w16se", "http://schemas.microsoft.com/office/word/2015/wordml/symex"},
                {"wpg", "http://schemas.microsoft.com/office/word/2010/wordprocessingGroup"},
                {"wpi", "http://schemas.microsoft.com/office/word/2010/wordprocessingInk"},
                {"wne", "http://schemas.microsoft.com/office/word/2006/wordml"},
                {"wps", "http://schemas.microsoft.com/office/word/2010/wordprocessingShape"}};
        StringBuilder root = new StringBuilder("<w:document");
        for (String[] d : decls) {
            root.append(" xmlns:").append(d[0]).append("=\"").append(d[1]).append('"');
        }
        root.append(" mc:Ignorable=\"w14 w15 w16se w16cid w16 w16cex w16sdtdh w16sdtfl w16du wp14\">"
                + "<w:body><w:p/></w:body></w:document>");
        rootAccepted("Word 365 root", root.toString());
    }

    @Test
    public void excelRoots() throws Exception {
        String rev = " xmlns:xr=\"http://schemas.microsoft.com/office/spreadsheetml/2014/revision\""
                + " xmlns:xr2=\"http://schemas.microsoft.com/office/spreadsheetml/2015/revision2\""
                + " xmlns:xr6=\"http://schemas.microsoft.com/office/spreadsheetml/2016/revision6\""
                + " xmlns:xr10=\"http://schemas.microsoft.com/office/spreadsheetml/2016/revision10\"";
        rootAccepted("Excel workbook root", "<x:workbook xmlns:x=\"" + SML + "\" xmlns:r=\"" + R_URI
                + "\" xmlns:mc=\"" + MC_URI + "\" mc:Ignorable=\"x15 xr xr6 xr10 xr2\""
                + " xmlns:x15=\"http://schemas.microsoft.com/office/spreadsheetml/2010/11/main\"" + rev
                + " xmlns:x16r2=\"http://schemas.microsoft.com/office/spreadsheetml/2015/02/main\""
                + " xmlns:xcalcf=\"http://schemas.microsoft.com/office/spreadsheetml/2018/calcfeatures\"/>");
        rootAccepted("Excel sheet root", "<x:worksheet xmlns:x=\"" + SML + "\" xmlns:r=\"" + R_URI
                + "\" xmlns:mc=\"" + MC_URI + "\" mc:Ignorable=\"x14ac xr xr2 xr3\""
                + " xmlns:x14ac=\"http://schemas.microsoft.com/office/spreadsheetml/2009/9/ac\"" + rev
                + " xmlns:xr3=\"http://schemas.microsoft.com/office/spreadsheetml/2016/revision3\""
                + " xr:uid=\"{00000000-0001-0000-0000-000000000000}\"><x:sheetData/></x:worksheet>");
    }

    @Test
    public void themeRoot() throws Exception {
        rootAccepted("theme root", "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " name=\"Quillborne Theme\"><a:extLst><a:ext uri=\"{05A4C25C-085E-4340-85A3-A5531E510DB2}\">"
                + "<thm15:themeFamily xmlns:thm15=\"http://schemas.microsoft.com/office/thememl/2012/main\""
                + " name=\"Quillborne Theme\" id=\"{62F939B6-93AF-4DB8-9C6B-D6C7DFDC589F}\""
                + " vid=\"{4A3C46E8-61CC-4603-A589-7422A47A8E4A}\"/></a:ext></a:extLst></a:theme>");
    }

    @Test
    public void pythonDocxRoot() throws Exception {
        rootAccepted("python-docx root", "<w:document"
                + " xmlns:mo=\"http://schemas.microsoft.com/office/mac/office/2008/main\""
                + " xmlns:ve=\"" + MC_URI + "\""
                + " xmlns:mv=\"urn:schemas-microsoft-com:mac:vml\""
                + " xmlns:o=\"urn:schemas-microsoft-com:office:office\" xmlns:r=\"" + R_URI + "\""
                + " xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\""
                + " xmlns:v=\"urn:schemas-microsoft-com:vml\""
                + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                + " xmlns:w10=\"urn:schemas-microsoft-com:office:word\" xmlns:w=\"" + W + "\""
                + " xmlns:wne=\"http://schemas.microsoft.com/office/word/2006/wordml\""
                + " xmlns:mc=\"" + MC_URI + "\" mc:Ignorable=\"mv\"><w:body><w:p/></w:body></w:document>");
        rootAccepted("LibreOffice workbook root", "<x:workbook xmlns:x=\"" + SML + "\""
                + " xmlns:loext=\"http://schemas.libreoffice.org/\"/>");
    }

    /** A conventional prefix bound to another namespace is refused (review M3-3-a2). */
    @Test
    public void conventionalPrefixBoundElsewhere() throws Exception {
        foreign("<w:document xmlns:w=\"" + W + "\" xmlns:w14=\"urn:example:other\"/>", RuleVisitor.PREFIX);
        foreign("<w:document xmlns:w=\"" + W + "\" xmlns:a=\"" + W + "\"/>", RuleVisitor.PREFIX);
        foreign("<w:document xmlns:w=\"http://schemas.microsoft.com/office/word/2010/wordml\"/>",
                RuleVisitor.PREFIX);
        foreign("<w:document xmlns:w=\"" + W + "\" xmlns:loext=\"urn:example:other\"/>", RuleVisitor.PREFIX);
    }

    /** ProcessContent and Preserve* keep only names the rules know (review M3-3-a finding 1). */
    @Test
    public void markupCompatibilityNames() throws Exception {
        String xml = "<w:document xmlns:w=\"" + W + "\" xmlns:mc=\"http://schemas.openxmlformats.org/"
                + "markup-compatibility/2006\" mc:ProcessContent=\"w:HenriettaBlackwood w:body\""
                + " mc:PreserveAttributes=\"w:Quillborne\" mc:PreserveElements=\"w:*\"/>";
        SanitizeException x = refused(xml, Options.Strictness.STRICT);
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "strict refuses an unknown name in a list");
        Check.eq((long) RuleVisitor.LIST_ENTRY, x.numbers()[1], "a list entry");
        Out out = run(xml, Options.Strictness.STANDARD, null);
        Check.eq("w:body", attr(out.xml(), "w:document", "mc:ProcessContent"), "unknown entry dropped");
        Check.eq("", attr(out.xml(), "w:document", "mc:PreserveAttributes"), "every entry dropped");
        Check.eq("w:*", attr(out.xml(), "w:document", "mc:PreserveElements"), "wildcard kept");
        Check.isFalse(out.xml().contains("Henrietta") || out.xml().contains("Quillborne"), "gone");
        Check.eq(List.of(WarningCode.UNKNOWN_NAME), out.warnings(), "warned once");
        Check.eq(Set.of(), survivors(xml, out), "nothing unkept");
    }

    @Test
    public void textWhereNoRuleExpectsIt() throws Exception {
        String xml = HEAD + "<w:body><w:p>Quillborne</w:p></w:body></w:document>";
        SanitizeException x = refused(xml, Options.Strictness.STRICT);
        Check.eq((long) RuleVisitor.TEXT, x.numbers()[1], "text");
        Out out = run(xml, Options.Strictness.STANDARD, null);
        Check.isFalse(out.xml().contains("Quillborne"), "scrambled");
        Check.eq(List.of(WarningCode.UNKNOWN_TEXT), out.warnings(), "warned");
        // whitespace between elements needs no rule
        String ws = HEAD + "\n  <w:body>\n\t<w:p>  </w:p>\r\n</w:body>\n</w:document>";
        Check.eq(List.of(), run(ws, Options.Strictness.STRICT, null).warnings(), "whitespace is fine");
    }

    @Test
    public void foreignNamesAreRefusedInEveryMode() throws Exception {
        String el = HEAD + "<w:body><q:ledger xmlns:q=\"urn:example:quillborne\">x</q:ledger></w:body></w:document>";
        String at = HEAD + "<w:body><w:p xmlns:q=\"urn:example:quillborne\" q:ledger=\"x\"/></w:body></w:document>";
        String none = HEAD + "<w:body><ledger xmlns=\"\">x</ledger></w:body></w:document>";
        String pi = HEAD + "<?quillborne data?></w:document>";
        for (Options.Strictness s : Options.Strictness.values()) {
            for (String xml : List.of(el, at, none, pi)) {
                SanitizeException x = refused(xml, s);
                Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 under " + s);
                Check.eq(LogCode.MARKUP_FOREIGN_NAME, x.reason(), "foreign name under " + s);
            }
        }
    }

    @Test
    public void markupCompatibility() throws Exception {
        String w14 = "http://schemas.microsoft.com/office/word/2010/wordml";
        String xml = "<w:document xmlns:w=\"" + W + "\" xmlns:mc=\"http://schemas.openxmlformats.org/"
                + "markup-compatibility/2006\" xmlns:w14=\"" + w14 + "\" mc:Ignorable=\"w14 w15\""
                + " mc:ProcessContent=\"w14:*\"><w:body>"
                + "<mc:AlternateContent><mc:Choice Requires=\"w14\"><w:p><w:r><w:t>Quillborne</w:t></w:r></w:p>"
                + "</mc:Choice><mc:Fallback><w:p><w:r><w:t>Vantreck</w:t></w:r></w:p></mc:Fallback>"
                + "</mc:AlternateContent></w:body></w:document>";
        SanitizeException x = refused(xml, Options.Strictness.STRICT);
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "an undeclared prefix in Ignorable: strict refuses");
        Out out = run(xml, Options.Strictness.STANDARD, null);
        Check.isFalse(out.xml().contains("Quillborne") || out.xml().contains("Vantreck"), "both branches scrambled");
        Check.eq("w14", attr(out.xml(), "w:document", "mc:Ignorable"), "standard: the undeclared entry dropped");
        Check.eq(List.of(WarningCode.UNKNOWN_NAME), out.warnings(), "warned");
        Check.eq("w14:*", attr(out.xml(), "w:document", "mc:ProcessContent"), "ProcessContent kept");
        Check.eq("w14", attr(out.xml(), "mc:Choice", "Requires"), "Requires kept");
        Check.eq(Set.of(), survivors(xml, out), "nothing unkept");
    }

    @Test
    public void commentsAreContent() throws Exception {
        String xml = "<!-- Quillborne before -->" + HEAD + "<!-- Vantreck inside --></w:document><!-- Halvering -->";
        Out out = run(xml, Options.Strictness.STRICT, null);
        for (String w : List.of("Quillborne", "Vantreck", "Halvering", "before", "inside")) {
            Check.isFalse(out.xml().contains(w), "comment scrambled: " + w);
        }
        Check.eq(xml.length(), out.xml().length(), "shape kept");
    }

    @Test
    public void kindNotBuiltEndsTheRun() throws Exception {
        String xml = HEAD + "<w:body><w:p><w:fldSimple w:instr=\"PAGE\"/><w:pPr><w:pStyle w:val=\"Heading1\"/>"
                + "</w:pPr></w:p></w:body></w:document>";
        SanitizeException x = refused(xml, Options.Strictness.STANDARD);
        Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70, never TEXT");
        Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "reason");
        Check.eq((long) Kind.FIELD.ordinal(), x.numbers()[0], "the kind");
    }
}

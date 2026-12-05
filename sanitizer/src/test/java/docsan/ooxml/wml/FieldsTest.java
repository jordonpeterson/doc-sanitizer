package docsan.ooxml.wml;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.Options;
import docsan.leak.KeptTokens;
import docsan.leak.LayerWalker;
import docsan.leak.OriginalTokens;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fields and bindings (M3-8): field instructions keep their field type and switches and have every argument scrambled
 * with its length and classes kept; names in instructions map as their definitions do; pictures keep their codes only
 * when valid; data bindings stay consistent. Then a hand-made Word package with complex fields split across runs,
 * nested fields, deleted instructions, simple fields, form fields and content controls (date picker, data binding,
 * check box) goes through the standard registry in strict mode. Every word is invented.
 */
public class FieldsTest {
    static final String W = WmlPartsTest.W;

    /** Every invented word the samples plant. */
    static final List<String> WORDS = List.of("brackenholt", "corvelline", "dunmarrow", "elderquay", "fenwhistle",
            "gallowmere", "harkenvale", "ivorstead", "juniperwold", "kestrelmoor", "larkspurry", "nettlecombe",
            "orrinvale", "pellinore", "quillmarsh", "rookhaven", "sorrelbank", "thornwick", "umberleigh", "vexmoor",
            "wrenfallow", "yarrowdene", "zennorfield", "ashcombe", "brindlewood", "tamsinquell", "marrowgate",
            "oakenvale", "velloway", "brightwater");

    private static Fixture fixture() {
        StringBuilder all = new StringBuilder();
        for (String w : WORDS) {
            all.append(w).append(' ');
        }
        try {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(all.toString().getBytes(StandardCharsets.UTF_8)),
                    new LayerWalker(false), Budget.unlimited());
            ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("fields".getBytes(StandardCharsets.US_ASCII)),
                    orig.avoidSet());
            KeptTokens kept = new KeptTokens();
            ValueRewriter values = new ValueRewriter(engine, kept);
            return new Fixture(values, kept, new FieldCodes(values, kept, new StyleIds()),
                    new DataBinding(values, kept));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    record Fixture(ValueRewriter values, KeptTokens kept, FieldCodes codes, DataBinding binding) {
        String field(String instr) {
            String out = codes.rewrite(instr);
            Check.eq(instr.length(), out.length(), "length of " + instr);
            int[] a = instr.codePoints().toArray();
            int[] b = out.codePoints().toArray();
            Check.eq(a.length, b.length, "code points of " + instr);
            for (int i = 0; i < a.length; i++) {
                Check.isTrue(a[i] == b[i] || Uni.mask(a[i]).equals(Uni.mask(b[i])), "class kept at " + i + " in " + out);
            }
            return out;
        }
    }

    private static void noPlanted(String out) {
        String s = out.toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(s.contains(w), "planted word left: " + w + " in " + out);
        }
    }

    // ---- instructions ----------------------------------------------------------------------------------------------

    @Test
    public void fieldTypeAndSwitchesKeptArgumentsScrambled() {
        Fixture f = fixture();
        String out = f.field(" REF brackenholt \\h \\* MERGEFORMAT ");
        Check.isTrue(out.startsWith(" REF ") && out.endsWith(" \\h \\* MERGEFORMAT "), out);
        Check.eq(f.values().name("bookmark", "brackenholt"), out.substring(5, 16), "a bookmark maps as its definition");
        Check.isTrue(f.kept().test("ref") && f.kept().test("mergeformat"), "kept words recorded");
        String lower = f.field(" pageref brackenholt \\h ");
        Check.isTrue(lower.startsWith(" pageref ") && lower.contains(out.substring(5, 16)), "field types without case");
        String bogus = f.field(" PAGE \\* Corvelline ");
        Check.isTrue(bogus.startsWith(" PAGE \\* ") && !bogus.contains("Corvelline"), "not a general format: " + bogus);
        noPlanted(bogus);
    }

    @Test
    public void quotedArgumentsUrlsAndPathsAreTextOfTheSameShape() {
        Fixture f = fixture();
        String in = " HYPERLINK \"https://dunmarrow.example/elderquay/x.html?q=fenwhistle\" \\l \"gallowmere\" "
                + "\\o \"harkenvale tip\" \\t \"_blank\" ";
        String out = f.field(in);
        noPlanted(out);
        Check.isTrue(out.startsWith(" HYPERLINK \"") && out.contains(" \\l \"") && out.contains("\\t \"_blank\""),
                out);
        Check.isFalse(out.matches("(?s).*\\b(https?|ftp|file|mailto)://.*"), "the scheme is scrambled too: " + out);
        Check.eq(f.values().name("bookmark", "gallowmere"), out.substring(out.indexOf("\\l \"") + 4,
                out.indexOf("\\l \"") + 14), "HYPERLINK \\l is a bookmark");
        String include = f.field(" INCLUDETEXT \"\\\\\\\\ivorstead\\\\share\\\\juniperwold.docx\" kestrelmoor ");
        noPlanted(include);
        Check.isTrue(include.contains("\\\\\\\\") && include.endsWith(" " + f.values().name("bookmark",
                "kestrelmoor") + " "), "escapes stay, INCLUDETEXT's second argument is a bookmark: " + include);
    }

    @Test
    public void onlyAnAsciiLetterOrAGeneralSwitchCharacterMakesASwitch() {
        Fixture f = fixture();
        for (String arg : List.of("\\\u5f35\u5049", "\\\u00d1ame", "\\57", "\\\ud835\udc00\ud835\udc01", "\\\u00e9t\u00e9")) {
            String in = " PAGE " + arg + " ";
            String out = f.field(in);
            Check.eq(" PAGE \\" + f.values().engine().text(arg.substring(1)) + " ", out,
                    "not a switch: the backslash stays, the rest is scrambled as one argument: " + arg);
        }
        Check.eq(" PAGE \\* \\# \\@ \\! \\h \\Z ", f.field(" PAGE \\* \\# \\@ \\! \\h \\Z "), "switches kept");
    }

    @Test
    public void unknownFieldTypeIsReadAsABookmark() {
        Fixture f = fixture();
        String out = f.field(" larkspurry \\h ");
        Check.eq(" " + f.values().name("bookmark", "larkspurry") + " \\h ", out, "Word reads it as REF");
    }

    @Test
    public void namesMapAsTheirDefinitionsDo() {
        Fixture f = fixture();
        Check.eq(" DOCPROPERTY Company ", f.field(" DOCPROPERTY Company "), "a built-in property name is kept");
        String custom = f.field(" DOCPROPERTY \"nettlecombe\" ");
        Check.isTrue(custom.contains("\"" + f.values().name("custom-property", "nettlecombe") + "\""), custom);
        String docvar = f.field(" DOCVARIABLE orrinvale ");
        Check.isTrue(docvar.contains(f.values().name("docvar", "orrinvale")), docvar);
        String style = f.field(" STYLEREF \"heading 1\" \\l ");
        Check.eq(" STYLEREF \"heading 1\" \\l ", style, "a built-in style name is kept");
        String toc = f.field(" TOC \\o \"1-3\" \\h \\z \\t \"heading 1,1,Pellinore Title,2\" ");
        Check.isTrue(toc.startsWith(" TOC \\o \"1-3\" \\h \\z \\t \"heading 1,1,") && toc.endsWith(",2\" "),
                "levels and built-in names kept: " + toc);
        noPlanted(toc);
        Check.eq(" STYLEREF 1 ", f.field(" STYLEREF 1 "), "an outline level");
    }

    @Test
    public void picturesKeepOnlyValidCodes() {
        Fixture f = fixture();
        String date = f.field(" DATE \\@ \"dddd, MMMM d, yyyy 'quillmarsh' h:mm am/pm\" ");
        Check.isTrue(date.startsWith(" DATE \\@ \"dddd, MMMM d, yyyy '") && date.endsWith("' h:mm am/pm\" "), date);
        noPlanted(date);
        Check.isTrue(f.kept().test("mmmm") && f.kept().test("yyyy"), "codes recorded");
        String bad = f.field(" DATE \\@ \"rookhaven\" ");
        Check.isFalse(bad.contains("rookhaven"), "not a picture: scrambled " + bad);
        String lo = f.field(" DATE \\@\"dd\\.MM\\.yyyy\" ");
        Check.eq(" DATE \\@\"dd\\.MM\\.yyyy\" ", lo, "LibreOffice's form, no space after the switch");
        String num = f.field(" = SUM(ABOVE) \\# \"#,##0.00 'sorrelbank'\" ");
        Check.isTrue(num.startsWith(" = SUM(ABOVE) \\# \"#,##0.00 '"), "formula words and codes kept: " + num);
        noPlanted(num);
        String expr = f.field(" =thornwick*2 ");
        Check.isFalse(expr.contains("thornwick"), "a bookmark in a formula is scrambled: " + expr);
        FieldPictures p = f.codes().pictures();
        Check.eq("Uppercase", p.place("Uppercase"), "a text form-field format");
        Check.eq("dd/MM/yyyy", p.place("dd/MM/yyyy"), "a date format");
        Check.eq("0.00%", p.place("0.00%"), "a numeric format");
        Check.isFalse(p.place("Umberleigh").equals("Umberleigh"), "anything else scrambled");
        Check.isFalse(p.place("dddddd").equals("dddddd"), "a code longer than the clause defines");
    }

    @Test
    public void nestedFieldMarksStay() {
        Fixture f = fixture();
        String n = String.valueOf(FieldCodes.NESTED);
        String in = " IF " + n + " = \"vexmoor\" \"Dear " + n + "\" \"wrenfallow\" ";
        String out = f.field(in);
        noPlanted(out);
        Check.eq(in.indexOf(n), out.indexOf(n), "first mark in place");
        Check.eq(in.lastIndexOf(n), out.lastIndexOf(n), "second mark in place");
        Check.isTrue(out.startsWith(" IF " + n + " = \"") && !out.contains("Dear"), "quoted text scrambled: " + out);
        Check.eq(2L, out.chars().filter(c -> c == FieldCodes.NESTED).count(), "both marks");
        Check.eq(" \\s ", f.field(" \\s "), "an object's field switches");
    }

    @Test
    public void anyInstructionKeepsItsLengthClassesAndMarks() {
        Fixture f = fixture();
        String[] pieces = {" ", "  ", "\"", "\\", "\\h", "\\*", "\\@", "\\#", "MERGEFORMAT", "REF", "TOC", "=",
                "SUM(", ")", "dd", "MMMM", "'", "yyyy", "#,##0", "0.00", "x", "Quorvath", "lindenmire", "12345678",
                "\u00e9t\u00e9", "\u4e2d\u6587\u5b57", "\u0410\u0431\u0432", "_Toc123", "1-3", ",", ";",
                "https://", "\u00a0", "\t", String.valueOf(FieldCodes.NESTED), "DOCPROPERTY", "HYPERLINK", "\\l",
                "\\t", "_blank", "STYLEREF", "heading 1", "SYMBOL", "\\f", "Arial"};
        java.util.Random random = new java.util.Random(38);
        for (int round = 0; round < 3000; round++) {
            StringBuilder b = new StringBuilder();
            int n = 1 + random.nextInt(12);
            for (int i = 0; i < n; i++) {
                b.append(pieces[random.nextInt(pieces.length)]);
            }
            String in = b.toString();
            String out = f.field(in);
            for (int i = 0; i < in.length(); i++) {
                Check.eq(in.charAt(i) == FieldCodes.NESTED, out.charAt(i) == FieldCodes.NESTED, "marks: " + in);
            }
            String x = f.binding().xpath(in);
            Check.eq(in.length(), x.length(), "an XPath keeps its length: " + in);
            String p = f.binding().prefixMappings(in);
            Check.eq(in.length(), p.length(), "prefix mappings keep their length: " + in);
            String q = f.codes().pictures().place(in);
            Check.eq(in.length(), q.length(), "a picture keeps its length: " + in);
        }
    }

    // ---- data bindings ---------------------------------------------------------------------------------------------

    @Test
    public void dataBindingsStayConsistent() {
        Fixture f = fixture();
        String map = f.binding().prefixMappings(
                "xmlns:ns0='urn:yarrowdene:zennorfield' xmlns:quill=\"http://purl.org/dc/elements/1.1/\"");
        noPlanted(map);
        Check.isTrue(map.startsWith("xmlns:ns0='") && map.endsWith("=\"http://purl.org/dc/elements/1.1/\""),
                "machine prefix and a known namespace kept: " + map);
        String prefix = map.substring(map.indexOf(" xmlns:") + 7, map.indexOf("=\""));
        Check.isFalse(prefix.equals("quill"), "an author's prefix is scrambled");
        String xp = f.binding().xpath("/ns0:ashcombe[1]/quill:brindlewood[ @tamsinquell = 'marrowgate' ]/text()");
        noPlanted(xp);
        Check.isTrue(xp.startsWith("/ns0:") && xp.contains("[1]/" + prefix + ":") && xp.endsWith("/text()"),
                "syntax, positions, functions kept; prefixes consistent: " + xp);
        String core = f.binding().xpath("/ns1:coreProperties[1]/ns0:title[1]");
        Check.isTrue(core.matches("/ns1:[A-Za-z]{14}\\[1]/ns0:[a-z]{5}\\[1]"), core);
        Check.eq(f.binding().xpath("/ns0:ashcombe[1]"), xp.substring(0, "/ns0:ashcombe[1]".length()),
                "one name, one output");
        String fn = f.binding().xpath("count(/ns0:oakenvale) > 1 and not(ancestor::ns0:velloway)");
        Check.isTrue(fn.startsWith("count(/ns0:") && fn.contains(") > ") && fn.contains(" and not(ancestor::ns0:"),
                fn);
        noPlanted(fn);
        String broken = f.binding().xpath("/ns0:brightwater[\"unclosed");
        noPlanted(broken);
        Check.eq("/ns0:brightwater[\"unclosed".length(), broken.length(), "scrambled whole as text");
        String junk = f.binding().prefixMappings("brightwater=velloway");
        noPlanted(junk);
    }

    // ---- a Word package ---------------------------------------------------------------------------------------------

    static final String DOC = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<w:document xmlns:w=\"" + W + "\" xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\""
            + " xmlns:w15=\"http://schemas.microsoft.com/office/word/2012/wordml\""
            + " xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" mc:Ignorable=\"w14 w15\">"
            + "<w:body>"
            // a bookmark and a complex field whose type and argument are cut across three runs
            + "<w:p><w:bookmarkStart w:id=\"0\" w:name=\"brackenholt\"/><w:r><w:t>corvelline</w:t></w:r>"
            + "<w:bookmarkEnd w:id=\"0\"/></w:p>"
            + "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
            + "<w:r><w:instrText xml:space=\"preserve\"> PAGE</w:instrText></w:r>"
            + "<w:r><w:instrText>REF brack</w:instrText></w:r><w:r><w:instrText xml:space=\"preserve\">enholt \\h </w:instrText></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>dunmarrow</w:t></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>"
            // a nested field: IF with a MERGEFIELD inside, and a deleted piece of instruction
            + "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> IF </w:instrText></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
            + "<w:r><w:instrText xml:space=\"preserve\"> MERGEFIELD elderquay </w:instrText></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>fenwhistle</w:t></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
            + "<w:r><w:instrText xml:space=\"preserve\"> = \"gallowmere\" \"harkenvale\" </w:instrText></w:r>"
            + "<w:del w:id=\"5\" w:author=\"Ivorstead Juniperwold\" w:date=\"2024-01-02T03:04:05Z\"><w:r>"
            + "<w:delInstrText xml:space=\"preserve\">\"kestrelmoor\" </w:delInstrText></w:r></w:del>"
            + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>larkspurry</w:t></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>"
            // simple fields, a date picture, a hyperlink field
            + "<w:p><w:fldSimple w:instr=\" DATE \\@ &quot;d MMMM yyyy 'nettlecombe'&quot; \"><w:r><w:t>orrinvale</w:t>"
            + "</w:r></w:fldSimple><w:fldSimple w:instr=\" HYPERLINK &quot;https://pellinore.example/quillmarsh&quot; \">"
            + "<w:r><w:t>rookhaven</w:t></w:r></w:fldSimple></w:p>"
            // a text form field with a name, help text and a format
            + "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"><w:ffData><w:name w:val=\"sorrelbank\"/><w:enabled/>"
            + "<w:helpText w:type=\"text\" w:val=\"thornwick help\"/><w:textInput><w:type w:val=\"date\"/>"
            + "<w:default w:val=\"umberleigh\"/><w:format w:val=\"dd/MM/yyyy\"/></w:textInput></w:ffData></w:fldChar>"
            + "</w:r><w:r><w:instrText xml:space=\"preserve\"> FORMTEXT </w:instrText></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>vexmoor</w:t></w:r>"
            + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>"
            // content controls: a date picker with a binding, a check box with Word 2013 properties
            + "<w:sdt><w:sdtPr><w:alias w:val=\"wrenfallow\"/><w:tag w:val=\"yarrowdene\"/><w:id w:val=\"-1234567\"/>"
            + "<w:dataBinding w:prefixMappings=\"xmlns:ns0='urn:zennorfield'\" w:xpath=\"/ns0:ashcombe[1]/ns0:brindlewood[1]\""
            + " w:storeItemID=\"{1A2B3C4D-1A2B-1A2B-1A2B-1A2B3C4D5E6F}\"/>"
            + "<w15:color w:val=\"FF0000\"/><w15:appearance w15:val=\"tags\"/>"
            + "<w:date w:fullDate=\"2024-01-02T00:00:00Z\"><w:dateFormat w:val=\"dddd 'tamsinquell' d\"/>"
            + "<w:lid w:val=\"en-GB\"/><w:storeMappedDataAs w:val=\"dateTime\"/><w:calendar w:val=\"gregorian\"/></w:date>"
            + "</w:sdtPr><w:sdtContent><w:p><w:r><w:t>marrowgate</w:t></w:r></w:p></w:sdtContent></w:sdt>"
            + "<w:sdt><w:sdtPr><w:alias w:val=\"oakenvale\"/><w14:checkbox><w14:checked w14:val=\"1\"/>"
            + "<w14:checkedState w14:val=\"2612\" w14:font=\"MS Gothic\"/><w14:uncheckedState w14:val=\"2610\" w14:font=\"MS Gothic\"/>"
            + "</w14:checkbox></w:sdtPr><w:sdtContent><w:p><w:r><w:t>velloway</w:t></w:r></w:p></w:sdtContent></w:sdt>"
            + "<w:p><w:hyperlink w:anchor=\"brackenholt\"><w:r><w:t>brightwater</w:t></w:r></w:hyperlink></w:p>"
            + "<w:sectPr/></w:body></w:document>";

    static List<String> texts(String xml, String element) {
        Matcher m = Pattern.compile("<" + element + "(?: [^>]*)?>([^<]*)</" + element + ">").matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    public void aWordPackageWithFieldsAndContentControls() throws Exception {
        WmlPartsTest.Run r = WmlPartsTest.run(WmlPartsTest.sample(DOC), Options.Strictness.STRICT);
        String doc = r.part("word/document.xml");
        Check.isTrue(r.check().passed(), "pass 3 passes");
        noPlanted(doc);
        Check.eq(WmlPartsTest.skeleton(DOC), WmlPartsTest.skeleton(doc), "markup unchanged");
        List<String> before = texts(DOC, "w:instrText");
        List<String> after = texts(doc, "w:instrText");
        Check.eq(before.size(), after.size(), "instruction pieces");
        for (int i = 0; i < before.size(); i++) {
            Check.eq(before.get(i).length(), after.get(i).length(), "piece " + i + " keeps its length: " + after);
        }
        String bookmark = WmlPartsTest.attr(doc, "w:bookmarkStart", "w:name");
        Check.isFalse(bookmark.equals("brackenholt"), "bookmark scrambled");
        Check.eq(" PAGEREF " + bookmark + " \\h ", after.get(0) + after.get(1) + after.get(2),
                "a field type and a bookmark cut across runs are read whole and kept or mapped whole");
        Check.eq(bookmark, WmlPartsTest.attr(doc, "w:hyperlink", "w:anchor"), "the anchor maps alike");
        Check.isTrue(after.get(3).equals(" IF ") && after.get(4).startsWith(" MERGEFIELD "), "nested: " + after);
        String del = texts(doc, "w:delInstrText").get(0);
        Check.isTrue(del.length() == "\"kestrelmoor\" ".length() && del.startsWith("\""), "deleted piece: " + del);
        List<String> simple = WmlPartsTest.attrs(doc, "w:fldSimple", "w:instr");
        Check.isTrue(simple.get(0).startsWith(" DATE \\@ &quot;d MMMM yyyy '"), "simple field: " + simple);
        Check.eq(WmlPartsTest.attr(doc, "w:ffData><w:name", "w:val").length(), "sorrelbank".length(), "form name");
        Check.eq("dd/MM/yyyy", WmlPartsTest.attr(doc, "w:format", "w:val"), "a form field's date format");
        String dateFormat = WmlPartsTest.attr(doc, "w:dateFormat", "w:val");
        Check.isTrue(dateFormat.startsWith("dddd '") && dateFormat.endsWith("' d"), "date picker: " + dateFormat);
        Check.isTrue(WmlPartsTest.attr(doc, "w:dataBinding", "w:xpath").startsWith("/ns0:"), "binding");
        Check.eq("tags", WmlPartsTest.attr(doc, "w15:appearance", "w15:val"), "w15 appearance kept");
        Check.eq("MS Gothic", WmlPartsTest.attr(doc, "w14:checkedState", "w14:font"), "check-box font kept");
        Check.eq("1", WmlPartsTest.attr(doc, "w14:checked", "w14:val"), "check state kept");
        Check.eq("2612", WmlPartsTest.attr(doc, "w14:checkedState", "w14:val"), "checked symbol code kept");
        Check.eq("2610", WmlPartsTest.attr(doc, "w14:uncheckedState", "w14:val"), "unchecked symbol code kept");
    }

    @Test
    public void tableUsesTheBuiltKindsWithTheirArguments() {
        RuleSet rules = WmlParts.rules();
        QName none = null;
        Check.eq(List.of(), rules.textRule(none, new QName(W, "instrText")).args(), "instructions: no argument");
        Rule picture = rules.attrRule(none, new QName(W, "dateFormat"), new QName(W, "val"));
        Check.eq(Kind.FIELD, picture.kind(), "date format");
        Check.eq(List.of(FieldPictures.ARGUMENT), picture.args(), "picture argument");
        QName w15binding = new QName("http://schemas.microsoft.com/office/word/2012/wordml", "dataBinding");
        Check.eq(Kind.XPATH, rules.attrRule(none, w15binding, new QName(W, "xpath")).kind(), "w15 binding");
    }
}

package docsan.rules;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.xml.Namespaces;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class RuleLoaderTest {
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String XML = "http://www.w3.org/XML/1998/namespace";

    static String sampleRules() throws Exception {
        return Files.readString(TestPaths.resource("docsan/rules/sample.rules"), StandardCharsets.UTF_8);
    }

    /** Every rule file the tool ships parses, alone and together, and names only namespaces it keeps. */
    @Test
    public void everyRuleFileParses() throws Exception {
        Path dir = TestPaths.sanitizer().resolve("src/main/resources/docsan/rules");
        List<String> names = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".rules")).sorted()
                    .forEach(n -> names.add(n.substring(0, n.length() - ".rules".length())));
        }
        Check.isTrue(names.containsAll(RuleLoader.BASE), "base files present");
        for (String n : names) {
            RuleSet r = RuleLoader.load(n);
            for (String uri : r.namespaces()) {
                Check.isTrue(Namespaces.known(uri), "rule namespace is a known namespace: " + uri + " in " + n);
            }
            for (Rule rule : r.rules()) {
                Check.isTrue(rule.kind() != null, "kind");
            }
            Check.eq(RuleLoader.BASE.get(0), r.files().get(0), "xml.rules first");
        }
        RuleSet all = RuleLoader.load(names.toArray(new String[0]));
        Check.isTrue(all.files().containsAll(names), "all together");
        RuleSet sample = RuleLoader.withBase("sample", sampleRules());
        for (String uri : sample.namespaces()) {
            Check.isTrue(Namespaces.known(uri), "sample rule namespace known: " + uri);
        }
    }

    @Test
    public void baseRules() {
        RuleSet r = RuleLoader.load();
        QName any = new QName(W, "p");
        Check.eq(Kind.KEEP_ENUM, r.attr(any, new QName(XML, "space")), "xml:space everywhere");
        Check.eq(Kind.KEEP_LANG, r.attr(any, new QName(XML, "lang")), "xml:lang");
        Check.eq(Kind.KEEP_NS, r.attr(any, new QName(MC, "Ignorable")), "mc:Ignorable");
        Check.eq(Rule.Ns.QNAMES, r.attrRule(null, any, new QName(MC, "ProcessContent")).ns(), "qnames");
        Check.isTrue(r.knows(new QName(MC, "AlternateContent")), "AlternateContent");
        Check.isTrue(r.knows(new QName(MC, "Choice")), "Choice");
        Check.isTrue(r.knows(new QName(MC, "Fallback")), "Fallback");
        Check.eq(Rule.Ns.PREFIXES, r.attrRule(null, new QName(MC, "Choice"), new QName("", "Requires")).ns(),
                "Requires");
        Check.isFalse(r.knows(any), "w:p not in the base");
        Check.eq(null, r.textRule(null, new QName(MC, "Choice")), "no text in Choice");
        Check.isTrue(RuleLoader.load() == RuleLoader.load("xml", "mc"), "cached");
    }

    @Test
    public void lookups() throws Exception {
        RuleSet r = RuleLoader.parse("sample", sampleRules());
        QName t = new QName(W, "t");
        QName alias = new QName(W, "alias");
        QName sdtPr = new QName(W, "sdtPr");
        QName val = new QName(W, "val");
        Check.eq(Kind.TEXT, r.text(t), "w:t text");
        Check.eq(Kind.TEXT, r.text(new QName(W, "p")), "frozen default is TEXT");
        Check.eq(null, r.textRule(null, new QName(W, "p")), "but there is no rule");
        Check.eq(Kind.TEXT, r.attr(new QName(W, "p"), new QName(W, "nothing")), "frozen attr default");
        Check.eq(null, r.attrRule(null, new QName(W, "p"), new QName(W, "nothing")), "no attr rule");
        Check.isTrue(r.knows(alias), "known somewhere");
        Check.isFalse(r.knows(null, alias), "not on its own");
        Check.isFalse(r.knows(new QName(W, "body"), alias), "not under another parent");
        Check.isTrue(r.knows(sdtPr, alias), "under its parent");
        Check.eq(Kind.TEXT, r.attrRule(sdtPr, alias, val).kind(), "qualified attr");
        Check.eq(null, r.attrRule(null, alias, val), "no plain attr");
        Rule sz = r.attrRule(null, new QName(W, "sz"), val);
        Check.eq(Long.valueOf(1), sz.min(), "min");
        Check.eq(Long.valueOf(3276), sz.max(), "max");
        Rule id = r.attrRule(null, new QName(W, "p"), new QName(W, "rsidR"));
        Check.eq(docsan.scramble.Idents.Shape.HEX, id.shape(), "shape");
        Rule field = r.attrRule(null, new QName(W, "fldSimple"), new QName(W, "instr"));
        Check.eq(Kind.FIELD, field.kind(), "not-built kinds parse");
        Check.isFalse(field.kind().built(), "not built");
        Check.eq(Kind.KEEP_ENUM, r.instruction("mso-application").kind(), "pi rule");
        Check.eq(null, r.instruction("other"), "no pi rule");
        Rule name = r.attrRule(null, new QName(W, "ins"), new QName(W, "author"));
        Check.eq("author", name.scope(), "scope");
    }

    @Test
    public void kindsBuiltOrNot() {
        List<Kind> notBuilt = List.of(Kind.PATH, Kind.FORMULA, Kind.FIELD, Kind.NUMFMT, Kind.HEADER_FOOTER,
                Kind.BASE64, Kind.XPATH, Kind.PREFIX_MAP, Kind.STYLE_ID, Kind.VML_STYLE);
        for (Kind k : Kind.values()) {
            Check.eq(!notBuilt.contains(k), k.built(), "built: " + k);
            Check.eq(k.name().startsWith("KEEP_"), k.keeps(), "keeps: " + k);
        }
        Check.eq(25, Kind.values().length, "the frozen list of PLAN.md 2.2");
    }

    @Test
    public void errors() {
        String head = "format 1\nns w " + W + "\n";
        String[] bad = {
                "",                                              // empty
                "ns w " + W + "\n",                               // no format line
                "format 2\n",                                     // other version
                head + "element w:p\nelement w:p\n",              // declared twice
                head + "attr w:p w:val TEXT\n",                   // element not declared
                head + "element x:p\n",                           // prefix not bound
                head + "element w:p\nattr w:p w:val SOMETHING\n", // unknown kind
                head + "element w:p\nattr w:p w:val TEXT extra\n",
                head + "element w:p\nattr w:p w:val KEEP_ENUM nope\n",
                head + "element w:p\nattr w:p w:val IDENT octal\n",
                head + "element w:p\nattr w:p w:val IDENT\n",
                head + "element w:p\nattr w:p w:val KEEP_INT 5..1\n",
                head + "element w:p\nattr w:p w:val KEEP_INT ..\n",
                head + "element w:p\nattr w:p w:val KEEP_INT\n",      // the range is mandatory
                head + "element w:p\nattr w:p w:val KEEP_INT 0..\n",
                head + "element w:p\nattr w:p w:val KEEP_INT ..5\n",
                head + "element w:p\nattr w:p w:val KEEP_INT 0..5 nope\n",   // M5-1: a vocabulary must exist
                head + "vocab v x\nelement w:p\nattr w:p w:val KEEP_INT 0..5 v hex4\n",
                head + "element w:p\nattr w:p w:val KEEP_INT 0..5 list list\n",   // M5-3
                head + "element w:p\nattr w:p w:val KEEP_MEASURE nope\n",         // M5-3: a vocabulary must exist
                head + "vocab v x\nelement w:p\nattr w:p w:val KEEP_MEASURE v chars\n",
                head + "element w:p\nattr w:p w:val KEEP_MEASURE short chars\n",   // M5-3: short takes a vocabulary only
                head + "element w:p\nattr w:p w:val KEEP_MEASURE short nope\n",
                head + "vocab v x\nelement w:p\nattr w:p w:val KEEP_MEASURE v short\n",
                head + "element w:p\nattr w:p w:val IDENT Model\n",
                head + "element w:p\nattr w:p w:val IDENT hex 0..9\n",        // review H-1a: a range for uint32 only
                head + "element w:p\nattr w:p w:val IDENT uint32 9..0\n",
                head + "element w:p\nattr w:p w:val IDENT uint32 -1..9\n",
                head + "element w:p\nattr w:p w:val IDENT uint32 0..\n",
                head + "element w:p\nattr w:p w:val KEEP_REF row\n",
                head + "element w:p\nattr w:p w:val KEEP_NS urls\n",
                head + "element w:p\nattr w:p w:val DATE serial2000\n",
                head + "element w:p\nattr w:p w:val TEXT\nattr w:p w:val TEXT\n",
                head + "element w:a/w:b/w:c\n",
                head + "frobnicate w:p\n",
                head + "vocab v a a\n",
                head + "element 1p\n",
                head + "ns w urn:other\n",
                head + "pi 9x TEXT\n",
                head + "pi t TEXT\npi t TEXT\n",
        };
        for (String text : bad) {
            Check.fails(RuleLoader.RuleFileException.class, () -> RuleLoader.parse("bad", text),
                    "refused: " + text.replace('\n', '|'));
        }
        // a vocabulary is not extended by another file
        Check.fails(RuleLoader.RuleFileException.class,
                () -> RuleLoader.parse("a", "format 1\nvocab v x\n", "b", "format 1\nvocab v y\n"), "vocab owner");
        // a duplicate across files is refused too
        Check.fails(RuleLoader.RuleFileException.class,
                () -> RuleLoader.parse("a", head + "element w:p\n", "b", head + "element w:p\n"), "across files");
        // a vocabulary is visible to files loaded after it
        RuleSet ok = RuleLoader.parse("a", "format 1\nvocab v x y\n",
                "b", head + "element w:p\nattr w:p w:val KEEP_ENUM v list\n# comment\n\n");
        Rule r = ok.attrRule(null, new QName(W, "p"), new QName(W, "val"));
        Check.isTrue(r.list() && r.vocabulary().contains("y"), "vocabulary across files");
        Check.fails(RuleLoader.RuleFileException.class, () -> RuleLoader.load("no-such-file"), "missing file");
        // review H-1a: IDENT uint32 MIN..MAX carries its range
        Rule bounded = RuleLoader.parse("c", head + "element w:p\nattr w:p w:val IDENT uint32 0..99999\n")
                .attrRule(null, new QName(W, "p"), new QName(W, "val"));
        Check.isTrue(bounded.kind() == Kind.IDENT && bounded.min() == 0 && bounded.max() == 99999, "a bounded uint32");
    }
}

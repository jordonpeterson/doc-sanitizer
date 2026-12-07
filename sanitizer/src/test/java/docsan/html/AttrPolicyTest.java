package docsan.html;

import docsan.testkit.Check;
import docsan.testkit.Test;

/** M6-1: the attribute table and the validators of the kept classes. */
public class AttrPolicyTest {
    private static final AttrPolicy P = AttrPolicy.standard();

    private static boolean keeps(String element, String name, String value) {
        AttrPolicy.Rule r = P.rule(element, name);
        Check.isTrue(r != null, "a rule for " + element + " " + name);
        return P.keeps(r, name, value);
    }

    @Test
    public void theTableLoadsAndKnowsTheElements() {
        for (String e : new String[] {"html", "p", "table", "td", "title", "textarea", "script", "style", "img", "xml",
            "center", "font", "marquee"}) {
            Check.isTrue(P.element(e), e);
        }
        for (String e : new String[] {"svg", "math", "quillborne", "o:p", "x-widget"}) {
            Check.isFalse(P.element(e), e);
        }
    }

    @Test
    public void officeNamesAreNotHtmlElements() {
        for (String e : new String[] {"o:documentproperties", "o:author", "o:company"}) {
            Check.isTrue(P.office(e), e);
            Check.isFalse(P.element(e), e + " is not an HTML element");
        }
        Check.isFalse(P.office("o:quillborne"), "an unlisted Office name");
    }

    @Test
    public void laterItemsClassesAreNeverText() {
        String[][] later = {{"class", "NAME"}, {"id", "NAME"}, {"style", "STYLE"}, {"onclick", "SCRIPT"},
            {"onload", "SCRIPT"}, {"href", "URL"}, {"src", "URL"}, {"srcset", "URL"}, {"action", "URL"},
            {"background", "URL"}, {"srcdoc", "DOCUMENT"}, {"name", "NAME"}, {"for", "NAME"}};
        for (String[] a : later) {
            AttrPolicy.Rule r = P.rule("div", a[0]);
            Check.isTrue(r != null, a[0] + " has a rule");
            Check.eq(a[1], r.cls().name(), a[0] + " class");
            Check.isFalse(r.cls().built(), a[0] + " is not built");
            Check.isFalse(P.keeps(r, a[0], "x"), a[0] + " is never kept");
        }
    }

    @Test
    public void unlistedAttributesHaveNoRule() {
        Check.isTrue(P.rule("p", "quillborne") == null, "unknown");
        Check.isTrue(P.rule("p", "value") == null, "value is left to M6-2");
        Check.isTrue(P.rule("p", "xmlns") != null && !P.rule("p", "xmlns").cls().built(), "namespaces are later");
    }

    @Test
    public void prefixRulesMatchByPrefix() {
        Check.eq("TEXT", P.rule("div", "data-anything").cls().name(), "data-*");
        Check.eq("ENUM", P.rule("div", "aria-hidden").cls().name(), "aria-*");
        Check.eq("SCRIPT", P.rule("div", "onmouseover").cls().name(), "on*");
    }

    @Test
    public void textClassNeverKeeps() {
        Check.isFalse(keeps("img", "alt", "Kestrelmoor"), "alt");
        Check.isFalse(keeps("p", "title", "x"), "title");
        Check.isFalse(keeps("p", "data-note", "x"), "data-*");
    }

    @Test
    public void enumsKeepOnlyTheirVocabulary() {
        Check.isTrue(keeps("p", "dir", "rtl"), "dir rtl");
        Check.isTrue(keeps("p", "dir", "RTL"), "case");
        Check.isFalse(keeps("p", "dir", "Quillborne"), "dir other");
        Check.isTrue(keeps("td", "valign", "top"), "valign");
        Check.isFalse(keeps("td", "valign", "Quillborne"), "valign other");
        Check.isTrue(keeps("div", "aria-hidden", "true"), "aria state");
        Check.isFalse(keeps("div", "aria-hidden", "Quillborne"), "aria other");
        Check.isTrue(keeps("meta", "http-equiv", "content-type"), "http-equiv");
        Check.isFalse(keeps("meta", "http-equiv", "Quillborne"), "http-equiv other");
    }

    @Test
    public void numbersKeepOnlyTheirShape() {
        Check.isTrue(keeps("td", "colspan", "3"), "colspan");
        Check.isFalse(keeps("td", "colspan", "0"), "below range");
        Check.isFalse(keeps("td", "colspan", "1001"), "above range");
        Check.isFalse(keeps("td", "colspan", "+3"), "sign");
        Check.isFalse(keeps("td", "colspan", "3x"), "trailing text");
        Check.isFalse(keeps("td", "colspan", "4417-2"), "a code that looks like a number");
        Check.isTrue(keeps("td", "width", "50%"), "measure");
        Check.isTrue(keeps("td", "width", "640px"), "measure px");
        Check.isFalse(keeps("td", "width", "123456"), "too long to be a size");
        Check.isFalse(keeps("td", "width", "10em"), "other unit");
    }

    @Test
    public void languageTagsAndCharsets() {
        Check.isTrue(keeps("html", "lang", "en"), "en");
        Check.isTrue(keeps("html", "lang", "pt-BR"), "pt-BR");
        Check.isFalse(keeps("html", "lang", "Quillborne"), "a word");
        Check.isTrue(keeps("meta", "charset", "utf-8"), "known label");
        Check.isFalse(keeps("meta", "charset", "quillborne-9"), "unknown label");
    }

    @Test
    public void langIsBcp47OfRegisteredCodes() {
        for (String v : new String[] {"en", "en-US", "pt-BR", "zh-Hans-CN", "es-419", "fra", "ger", "fil", "en-001"}) {
            Check.isTrue(keeps("p", "lang", v), v);
            Check.isTrue(keeps("p", "xml:lang", v), v);
        }
        for (String v : new String[] {"cafe", "beef", "1234", "en-999", "xx", "en-ZZ", "en-US-x-secret", "x-none",
            "en_US", "", "Quillborne", "zz-Latn"}) {
            Check.isFalse(keeps("p", "lang", v), "<" + v + ">");
        }
        Check.isFalse(docsan.rules.Keep.lang("en-999"), "Word's lang has the same region rule");
        Check.isTrue(docsan.rules.Keep.lang("es-419"), "an M.49 area stays valid");
    }

    @Test
    public void ariaNamesAreTheWaiAriaList() {
        for (String n : new String[] {"aria-hidden", "aria-label", "aria-labelledby", "aria-expanded", "aria-live",
            "aria-valuenow", "aria-braillelabel"}) {
            Check.isTrue(P.rule("div", n) != null, n);
        }
        for (String n : new String[] {"aria-zorplesecret", "aria-", "aria-custom"}) {
            Check.isTrue(P.rule("div", n) == null, n);
        }
    }

    @Test
    public void numbersAreAtMostFourDigits() {
        Check.isTrue(keeps("td", "width", "9999"), "4 digits");
        Check.isFalse(keeps("td", "width", "12345"), "5 digits");
        Check.isTrue(keeps("p", "tabindex", "9999"), "tabindex 4 digits");
        Check.isFalse(keeps("p", "tabindex", "12345"), "tabindex 5 digits");
        Check.isFalse(keeps("td", "rowspan", "12345"), "rowspan 5 digits");
        Check.isFalse(keeps("table", "cellpadding", "12345"), "cellpadding 5 digits");
    }

    @Test
    public void contentTypeMeta() {
        Check.isTrue(AttrPolicy.contentType("text/html; charset=utf-8"), "plain");
        Check.isTrue(AttrPolicy.contentType("text/html;charset=windows-1252"), "no space");
        Check.isFalse(AttrPolicy.contentType("text/html; charset=utf-8; note=x"), "extra parameter");
        Check.isFalse(AttrPolicy.contentType("text/html; charset=quillborne-9"), "unknown label");
        Check.isFalse(AttrPolicy.contentType("5; url=http://example.invalid/x"), "refresh");
    }

    @Test
    public void everyKeptClassIsBuiltAndNothingElse() {
        for (AttrPolicy.Cls c : AttrPolicy.Cls.values()) {
            boolean built = switch (c) {
                case TEXT, ENUM, BOOL, INT, MEASURE, LANG, CHARSET, META_CONTENT -> true;
                default -> false;
            };
            Check.eq(built, c.built(), c.name());
        }
    }
}

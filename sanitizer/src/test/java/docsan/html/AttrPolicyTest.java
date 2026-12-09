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
        // M6-3 built these classes; they are still never kept as written by the plain-value rule.
        String[][] later = {{"style", "STYLE"}, {"xmlns", "NAMESPACE"}, {"xmlns:o", "NAMESPACE"}};
        for (String[] a : later) {
            AttrPolicy.Rule r = P.rule("div", a[0]);
            Check.isTrue(r != null, a[0] + " has a rule");
            Check.eq(a[1], r.cls().name(), a[0] + " class");
            Check.isTrue(r.cls().built(), a[0] + " is built");
            Check.isFalse(P.keeps(r, a[0], "x"), a[0] + " is never kept");
        }
    }

    @Test
    public void unlistedAttributesHaveNoRule() {
        Check.isTrue(P.rule("p", "quillborne") == null, "unknown");
        Check.isTrue(P.rule("p", "onquillborne") == null, "an event handler that is not one");
        Check.isTrue(P.rule("p", "value") != null && P.rule("p", "value").cls() == AttrPolicy.Cls.TEXT, "value is text");
        Check.isTrue(P.rule("p", "xmlns") != null && P.rule("p", "xmlns").cls() == AttrPolicy.Cls.NAMESPACE, "namespaces");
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
                case TEXT, ENUM, BOOL, INT, MEASURE, LANG, CHARSET, META_CONTENT, URL, NAME, SCRIPT, DOCUMENT, ENUMS,
                        URLS, SRCSET, NUMLIST, STYLE, NAMESPACE, CSSVALUE, PATH, NUMBERS, TRANSFORM -> true;
                default -> false;
            };
            Check.eq(built, c.built(), c.name());
        }
    }

    // ---- M6-2 ------------------------------------------------------------------------------------------------------

    @Test
    public void eventHandlersAreAClosedList() {
        for (String n : new String[] {"onclick", "onerror", "onload", "onmouseover", "onpointerdown", "ontouchstart",
            "onanimationend", "onbeforeunload", "onfinish"}) {
            AttrPolicy.Rule r = P.rule("div", n);
            Check.isTrue(r != null && r.cls() == AttrPolicy.Cls.SCRIPT, n);
        }
        for (String n : new String[] {"onquillborne", "on", "once", "onZQcanary", "online"}) {
            Check.isTrue(P.rule("div", n.toLowerCase(java.util.Locale.ROOT)) == null,
                    "an attribute that merely starts with on is no handler (its name would stay): " + n);
        }
    }

    @Test
    public void referencesToNamesAreNames() {
        for (String n : new String[] {"id", "class", "slot", "itemref", "aria-labelledby", "aria-describedby",
            "aria-controls", "aria-owns", "aria-activedescendant", "aria-flowto", "aria-details", "aria-errormessage"}) {
            Check.eq("NAME", P.rule("div", n).cls().name(), n);
        }
        Check.eq("NAME", P.rule("label", "for").cls().name(), "label for");
        Check.eq("NAME", P.rule("output", "for").cls().name(), "output for");
        Check.eq("NAME", P.rule("input", "form").cls().name(), "form");
        Check.eq("NAME", P.rule("input", "list").cls().name(), "list");
        Check.eq("NAME", P.rule("td", "headers").cls().name(), "headers");
        Check.eq("NAME", P.rule("img", "usemap").cls().name(), "usemap");
        Check.eq("NAME", P.rule("map", "name").cls().name(), "map name");
        Check.eq("NAME", P.rule("a", "name").cls().name(), "a name");
        Check.eq("NAME", P.rule("input", "name").cls().name(), "input name");
        Check.eq("ENUM", P.rule("meta", "name").cls().name(), "meta name is a closed list");
        Check.isTrue(P.rule("div", "name") == null, "name belongs to elements that have one");
        Check.isFalse(keeps("div", "id", "main"), "an id is never kept");
        Check.isFalse(keeps("div", "class", "container"), "a class is never kept");
    }

    @Test
    public void urlAttributesAreUrls() {
        String[][] urls = {{"a", "href", "URL"}, {"img", "src", "URL"}, {"img", "srcset", "SRCSET"},
            {"link", "imagesrcset", "SRCSET"}, {"form", "action", "URL"}, {"button", "formaction", "URL"},
            {"video", "poster", "URL"}, {"blockquote", "cite", "URL"}, {"table", "background", "URL"},
            {"object", "data", "URL"}, {"a", "ping", "URLS"}, {"div", "itemtype", "URLS"}, {"div", "itemid", "URL"},
            {"html", "manifest", "URL"}, {"base", "href", "URL"}, {"iframe", "srcdoc", "DOCUMENT"},
            {"img", "longdesc", "URL"}, {"object", "classid", "URL"}, {"object", "archive", "URLS"}};
        for (String[] u : urls) {
            AttrPolicy.Rule r = P.rule(u[0], u[1]);
            Check.isTrue(r != null, u[0] + " " + u[1]);
            Check.eq(u[2], r.cls().name(), u[0] + " " + u[1]);
            Check.isTrue(r.cls().built(), u[1] + " is built");
            Check.isFalse(P.keeps(r, u[1], "http://example.invalid/x"), u[1] + " is never kept as written");
        }
    }

    @Test
    public void formAttributesAreTextOrClosedLists() {
        for (String n : new String[] {"value", "placeholder", "pattern", "min", "max", "step", "maxlength", "minlength",
            "size", "accept", "label", "download", "dirname", "alt", "title", "summary", "datetime", "abbr", "axis"}) {
            AttrPolicy.Rule r = P.rule("input", n);
            if (r == null) {
                r = P.rule("td", n);
            }
            Check.isTrue(r != null && r.cls() == AttrPolicy.Cls.TEXT, n + " is text");
            Check.isFalse(P.keeps(r, n, "5"), n + " keeps nothing, not even a number");
        }
        Check.isTrue(keeps("input", "type", "checkbox") && keeps("input", "type", "DATETIME-LOCAL"), "input types");
        Check.isFalse(keeps("input", "type", "quillborne"), "an input type outside the list");
        Check.isTrue(keeps("form", "method", "post") && keeps("form", "enctype", "multipart/form-data"), "form");
        Check.isFalse(keeps("form", "enctype", "application/x-quillborne"), "enctype outside the list");
        Check.isTrue(keeps("a", "target", "_blank") && keeps("form", "target", "_self"), "target keywords");
        Check.isFalse(keeps("a", "target", "quillborne"), "a frame name is a name");
        Check.isTrue(keeps("input", "required", "required") && !keeps("input", "required", "yes"), "boolean");
        Check.isTrue(keeps("script", "type", "application/ld+json") && keeps("script", "type", "module"), "script types");
        Check.isFalse(keeps("script", "type", "text/x-quillborne-template"), "a template type is author text");
        Check.isTrue(keeps("meta", "name", "viewport") && !keeps("meta", "name", "quillborne"), "meta names");
        Check.isTrue(keeps("a", "type", "application/pdf") && !keeps("a", "type", "application/x-quillborne"), "mime");
    }

    @Test
    public void tokenListsKeepOnlyTokensOfTheirVocabulary() {
        AttrPolicy.Rule rel = P.rule("a", "rel");
        Check.eq("ENUMS", rel.cls().name(), "rel");
        Check.isTrue(P.inVocabulary(rel, "noopener") && P.inVocabulary(rel, "NoReferrer"), "link types");
        Check.isFalse(P.inVocabulary(rel, "quillborne") && P.inVocabulary(rel, "x-secret"), "other tokens");
        AttrPolicy.Rule ac = P.rule("input", "autocomplete");
        Check.isTrue(P.inVocabulary(ac, "email") && P.inVocabulary(ac, "cc-number") && !P.inVocabulary(ac, "section-quillborne"),
                "autofill tokens; a section token is author text");
        Check.isTrue(P.inVocabulary(P.rule("div", "role"), "button") && !P.inVocabulary(P.rule("div", "role"), "quillborne"),
                "roles");
        Check.isTrue(P.inVocabulary(P.rule("iframe", "sandbox"), "allow-scripts"), "sandbox");
    }

    @Test
    public void coordinateListsAreShortAndSmall() {
        Check.isTrue(keeps("area", "coords", "0,0,50,50") && keeps("area", "coords", "10, 20 30,40.5"), "coordinates");
        Check.isFalse(keeps("area", "coords", "0,0,50,50,12345"), "a 5-digit number");
        Check.isFalse(keeps("area", "coords", "1,2,x"), "a word");
        Check.isFalse(keeps("area", "coords", "1.234"), "three decimals");
        Check.isFalse(keeps("area", "coords", ("1,").repeat(40) + "1"), "more than 32 numbers");
        Check.isFalse(keeps("area", "coords", ""), "nothing");
    }

    @Test
    public void colourAttributesKeepOnlyColourKeywords() {
        Check.isTrue(keeps("td", "bgcolor", "red") && keeps("body", "text", "BLACK"), "keywords");
        Check.isFalse(keeps("td", "bgcolor", "#ff0000") || keeps("td", "bgcolor", "#abcdef"), "a hexadecimal colour can carry free digits");
        Check.isFalse(keeps("td", "bgcolor", "quillborne"), "a word");
    }
}

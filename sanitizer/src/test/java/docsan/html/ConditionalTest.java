package docsan.html;

import docsan.testkit.Check;
import docsan.testkit.Test;

/** M6-1: the closed grammar of conditional comments and the known document type declarations. */
public class ConditionalTest {
    /** The condition is what follows {@code [if}: it starts with a space or an operator. */
    @Test
    public void validConditions() {
        for (String c : new String[] {" gte mso 9", " !IE", " IE 6", " lt IE 9", "(gt IE 5)&(lt IE 7)", " mso", " vml",
            " supportFields", " !supportLists", "(mso 9)|(mso 10)", " gte mso 11"}) {
            Check.isTrue(Conditional.validCondition(c), "<" + c + ">");
        }
    }

    @Test
    public void everythingElseIsNotACondition() {
        for (String c : new String[] {"", " ", "if", " Quillborne", " gte mso 9 secret", "iffy", " mso 9; drop",
            " \"x\"", " gte mso 9 <b>", "9", " mso 12345", " " + "mso ".repeat(100)}) {
            Check.isFalse(Conditional.validCondition(c), "<" + c + ">");
        }
    }

    private static Conditional.Split split(String s) {
        return Conditional.split(s, 0, s.length());
    }

    @Test
    public void splitFindsTheInnerMarkup() {
        String s = "[if gte mso 9]><b>x</b><![endif]";
        Conditional.Split sp = split(s);
        Check.isTrue(sp != null, "valid");
        Check.eq("<b>x</b>", s.substring(sp.innerFrom(), sp.innerTo()), "inner");
        Check.isTrue(split("[if gte mso 9]><b>x</b>") == null, "no [endif]");
        Check.isTrue(split("[if Bogus]><b>x</b><![endif]") == null, "invalid condition");
        Check.isTrue(split("just a comment") == null, "plain comment");
        Check.isTrue(split("[if gte mso 9]><![endif]") != null, "empty inner markup");
    }

    @Test
    public void downlevelRevealedForms() {
        Check.isTrue(Conditional.downlevel("[if !IE]"), "opening");
        Check.isTrue(Conditional.downlevel("[if gte mso 9]"), "opening with a version");
        Check.isTrue(Conditional.downlevel("[endif]"), "close");
        Check.isTrue(Conditional.downlevel("[ENDIF]"), "close, any case");
        Check.isFalse(Conditional.downlevel("[if Quillborne]"), "an unknown word is plain text");
        Check.isFalse(Conditional.downlevel("a note"), "a note");
    }

    @Test
    public void xmlDeclarationsAndDoctypes() {
        Check.isTrue(Conditional.xmlDeclaration("?xml version=\"1.0\" encoding=\"utf-8\"?"), "xml declaration");
        Check.isFalse(Conditional.xmlDeclaration("?xml version=\"1.0\" secret=\"x\"?"), "extra pseudo-attribute");
        Check.isFalse(Conditional.xmlDeclaration("?xml version=\"1.0\" encoding=\"Quillborne-7731\"?"),
                "an encoding that is no encoding is typed text");
        Check.isTrue(Conditional.xmlDeclaration("?xml version='1.0' encoding='windows-1252'?"), "known label");
        Check.isTrue(Conditional.knownDoctype("DOCTYPE html"), "html");
        Check.isTrue(Conditional.knownDoctype("doctype HTML"), "case");
        Check.isTrue(Conditional.knownDoctype("DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Strict//EN\" "
                + "\"http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd\""), "xhtml strict");
        Check.isFalse(Conditional.knownDoctype("DOCTYPE html PUBLIC \"-//Quillborne//DTD Custom//EN\""), "unknown public id");
        Check.isFalse(Conditional.knownDoctype("DOCTYPE quillborne"), "unknown root");
    }
}

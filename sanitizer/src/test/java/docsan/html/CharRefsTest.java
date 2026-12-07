package docsan.html;

import docsan.testkit.Check;
import docsan.testkit.Test;

/** M6-1: character references (WHATWG HTML 13.2.5.72 and the entity table), hand-made strings. */
public class CharRefsTest {
    private static String text(String s) {
        return CharRefs.decode(s, 0, s.length(), false);
    }

    private static String attr(String s) {
        return CharRefs.decode(s, 0, s.length(), true);
    }

    @Test
    public void theTableIsComplete() {
        Check.isTrue(CharRefs.tableSize() >= 2000, "the WHATWG table has over two thousand entries, got " + CharRefs.tableSize());
    }

    @Test
    public void namedAndNumericReferencesDecode() {
        Check.eq("a&b", text("a&amp;b"), "amp");
        Check.eq("é", text("&eacute;"), "eacute");
        Check.eq("é", text("&#233;"), "decimal");
        Check.eq("é", text("&#xE9;"), "hex upper");
        Check.eq("é", text("&#Xe9;"), "hex lower, capital X");
        Check.eq(" ", text("&nbsp;"), "nbsp");
        Check.eq("≤⃒", text("&nvle;"), "a reference of two code points");
        Check.eq("𝔄", text("&Afr;"), "an astral reference");
    }

    @Test
    public void numericEdgeCases() {
        Check.eq("�", text("&#0;"), "zero");
        Check.eq("�", text("&#xD800;"), "surrogate");
        Check.eq("�", text("&#x110000;"), "beyond Unicode");
        Check.eq("€", text("&#x80;"), "C1 range maps through windows-1252");
        Check.eq("é", text("&#233"), "no semicolon");
        Check.eq("&#;", text("&#;"), "no digits");
        Check.eq("&#x;", text("&#x;"), "no hex digits");
        Check.eq("�", text("&#99999999999999999999;"), "overflow");
    }

    @Test
    public void legacyNamesWorkWithoutASemicolonInTextOnly() {
        Check.eq("&b", text("&ampb"), "legacy prefix in text decodes");
        Check.eq("a©b", text("a&copyb"), "copy in text");
        Check.eq("&ampb", attr("&ampb"), "followed by a letter in an attribute value: text");
        Check.eq("&amp=", attr("&amp="), "followed by = in an attribute value: text");
        Check.eq("&-", attr("&amp-"), "followed by punctuation in an attribute value: decoded");
        Check.eq("&;", text("&;"), "no name");
        Check.eq("&zzname;", text("&zzname;"), "unknown name with semicolon stays");
        Check.eq("¬it;", text("&notit;"), "not + it;: the legacy prefix not is taken");
    }

    @Test
    public void piecesCoverTheInput() {
        String s = "x&amp;y&#65;&zzz;&copy z";
        StringBuilder rebuilt = new StringBuilder();
        int at = 0;
        for (CharRefs.Piece p : CharRefs.pieces(s, 0, s.length(), false)) {
            Check.eq(at, p.start(), "contiguous at " + at);
            Check.isTrue(p.end() > p.start(), "non-empty");
            rebuilt.append(s, p.start(), p.end());
            at = p.end();
        }
        Check.eq(s.length(), at, "ends at the end");
        Check.eq(s, rebuilt.toString(), "pieces rebuild the input");
    }

    @Test
    public void numericRefSpellsInTheRequestedRadix() {
        Check.eq("&#233;", CharRefs.numericRef(0xE9, CharRefs.Form.DECIMAL), "decimal");
        Check.eq("&#xe9;", CharRefs.numericRef(0xE9, CharRefs.Form.HEX_LOWER), "hex lower");
        Check.eq("&#XE9;", CharRefs.numericRef(0xE9, CharRefs.Form.HEX_UPPER), "hex upper: capital X, capital digits");
        Check.eq("&#233;", CharRefs.numericRef(0xE9, CharRefs.Form.NAMED), "a named one is rewritten in decimal");
        Check.eq("é", text(CharRefs.numericRef(0xE9, CharRefs.Form.HEX_LOWER)), "and reads back");
    }
}

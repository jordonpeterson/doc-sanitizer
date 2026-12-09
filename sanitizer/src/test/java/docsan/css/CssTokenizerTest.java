package docsan.css;

import docsan.css.CssTokenizer.Tokens;
import docsan.css.CssTokenizer.Type;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.ArrayList;
import java.util.List;

/** M6-3: the CSS Syntax 3 tokenizer. Hand-made inputs with invented words. */
public class CssTokenizerTest {
    private static List<String> kinds(String css) {
        Tokens t = CssTokenizer.tokenize(css);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < t.size(); i++) {
            out.add(t.type(i).name());
        }
        return out;
    }

    private static void lossless(String css) {
        Tokens t = CssTokenizer.tokenize(css);
        StringBuilder b = new StringBuilder();
        int at = 0;
        for (int i = 0; i < t.size(); i++) {
            Check.eq(at, t.start(i), "tokens are adjacent in " + css);
            b.append(css, t.start(i), t.end(i));
            at = t.end(i);
        }
        Check.eq(css.length(), at, "tokens cover " + css);
        Check.eq(css, b.toString(), "tokens concatenate to the input");
    }

    @Test
    public void everyTextIsCoveredByItsTokens() {
        for (String css : new String[] {"", "p { color: red }", "a{b:c;d:e}", "/* open", "\"open", "url(open", "url( 'a b' )",
            "\\", "p\\", "@media screen and (min-width:10px){p{x:y}}", "<!-- a { } -->", "U+0-7F, u+4??", "#a1 #1a 12px 1.5e3 -.5%",
            "a\u0000b", "\"a\\\nb\"", "url(a b)", "url(a\"b)", "--x: 1", "é中", "😀 x", "\r\n\f \t"}) {
            lossless(css);
        }
    }

    @Test
    public void tokenKinds() {
        Check.eq(List.of("IDENT", "COLON", "WS", "IDENT", "SEMICOLON"), kinds("a: b;"), "declaration");
        Check.eq(List.of("AT_KEYWORD", "WS", "STRING", "SEMICOLON"), kinds("@charset \"x\";"), "at rule");
        Check.eq(List.of("FUNCTION", "NUMBER", "COMMA", "DIMENSION", "RPAREN"), kinds("f(1,2px)"), "function");
        Check.eq(List.of("URL"), kinds("url( a.png )"), "an unquoted url");
        Check.eq(List.of("FUNCTION", "STRING", "RPAREN"), kinds("url(\"a.png\")"), "a quoted url is a function");
        Check.eq(List.of("BAD_URL"), kinds("url(a b)"), "a bad url");
        Check.eq(List.of("CDO", "WS", "CDC"), kinds("<!-- -->"), "html comment tokens");
        Check.eq(List.of("HASH"), kinds("#abc"), "hash");
        Check.eq(List.of("PERCENTAGE"), kinds("50%"), "percentage");
        Check.eq(List.of("UNICODE_RANGE"), kinds("U+4??"), "unicode range");
        Check.eq(List.of("COMMENT", "IDENT"), kinds("/* x */a"), "comment");
        Check.eq(List.of("BAD_STRING"), kinds("\"a\nb").subList(0, 1), "a string cut by a newline");
    }

    @Test
    public void escapesAreResolved() {
        Check.eq("\u72ED", CssTokenizer.decode("\\72ed", 0, 5), "a hex escape takes every hex digit up to six");
        Check.eq("red", CssTokenizer.decode("\\72 ed", 0, 6), "a space ends it");
                Check.eq("red", CssTokenizer.decode("r\\65 d", 0, 6), "inside a name");
        Check.eq("a.b", CssTokenizer.decode("a\\.b", 0, 4), "a quoted character");
        Check.eq("�", CssTokenizer.decode("\\0 ", 0, 3), "zero is the replacement character");
        Check.eq("�", CssTokenizer.decode("\\110000 ", 0, 8), "beyond the range");
        Check.eq("�", CssTokenizer.decode("\\d800 ", 0, 6), "a surrogate");
        Check.eq("😀", CssTokenizer.decode("\\1f600 ", 0, 7), "a code point beyond the BMP");
    }

    @Test
    public void aUrlTargetIsFoundWhateverTheNameLooksLike() {
        for (String css : new String[] {"url(a.png)", "url( a.png )", "URL(a.png)", "\\75rl(a.png)", "u\\72 l(a.png)"}) {
            Tokens t = CssTokenizer.tokenize(css);
            Check.eq(1, t.size(), "one token: " + css);
            Check.eq(Type.URL, t.type(0), "a url token: " + css);
            Check.eq("a.png", CssTokenizer.urlValue(css, t.start(0), t.end(0)), "target of " + css);
        }
        Check.eq("a b", CssTokenizer.urlValue("url(a\\ b)", 0, 9), "an escaped space stays in the target");
    }

    @Test
    public void namesAreWrittenBackSoTheyReadTheSame() {
        for (String name : new String[] {"abc", "a-b", "-x", "--x", "1a", "a1", "-1", "a b", "a\"b", "a(b)", "a\\b", "été",
            "中", "a\nb", "a\u0000b", "-", "9", "a/*b*/c", "x😀"}) {
            for (boolean hash : new boolean[] {false, true}) {
                String written = CssTokenizer.encodeName(name, hash);
                String css = (hash ? "#" : "") + written;
                Tokens t = CssTokenizer.tokenize(css);
                Check.eq(1, t.size(), "one token for " + name + " written as " + written);
                String back = CssTokenizer.decode(css, t.start(0) + (hash ? 1 : 0), t.end(0));
                Check.eq(name.replace("\u0000", "�"), back, "round trip of " + name);
            }
        }
    }

    @Test
    public void everyHexEscapeCarriesItsTerminatingSpace() {
        String w = CssTokenizer.encodeName("a\nb", false);
        Check.isTrue(w.contains("\\a "), "a newline is escaped with a space after it: " + w);
        String n = CssTokenizer.encodeName("9a", false);
        Check.isTrue(n.startsWith("\\39 "), "a leading digit is escaped with a space after it: " + n);
        // review M6-3-b F1: quotes too are hexadecimal escapes, so no decoded quote is written raw
        Check.eq("\"a\\22 b\"", "\"" + CssTokenizer.encodeString("a\"b", '"') + "\"", "a quote in a string");
        Check.isTrue(CssTokenizer.encodeString("a\nb", '"').contains("\\a "), "a newline in a string");
    }

    @Test
    public void closedStrings() {
        Check.isTrue(CssTokenizer.closed("\"a\"", 0, 3), "closed");
        Check.isFalse(CssTokenizer.closed("\"a", 0, 2), "open");
        Check.isFalse(CssTokenizer.closed("\"a\\\"", 0, 4), "the last quote is escaped");
        Check.isTrue(CssTokenizer.closed("\"a\\\\\"", 0, 5), "an escaped backslash does not escape the quote");
    }
}

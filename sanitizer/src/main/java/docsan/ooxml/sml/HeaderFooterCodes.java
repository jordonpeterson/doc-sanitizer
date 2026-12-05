package docsan.ooxml.sml;

import docsan.leak.KeptTokens;
import docsan.rules.Keep;
import docsan.rules.Rule;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Header and footer text ({@code HEADER_FOOTER} without arguments; PLAN.md 3e "Other tokenizers", 3i "Format codes";
 * work item M4-3): {@code oddHeader}, {@code oddFooter}, {@code evenHeader}, {@code evenFooter}, {@code firstHeader},
 * {@code firstFooter}. The formatting codes of ECMA-376 Part 1, 18.3.1.46 (headerFooter, the table of codes) are
 * kept; everything else is literal text and scrambled as text. The value keeps its length and every character's
 * class.
 *
 * <table>
 *   <tr><th>Code</th><th>Meaning</th><th>Output</th></tr>
 *   <tr><td>{@code &&}</td><td>an ampersand</td><td>kept</td></tr>
 *   <tr><td>{@code &L &C &R}</td><td>left, centre, right section</td><td>kept</td></tr>
 *   <tr><td>{@code &P &N &D &T &F &A &Z &G}</td><td>page, pages, date, time, file name, sheet name, path,
 *       picture</td><td>kept</td></tr>
 *   <tr><td>{@code &B &I &U &E &S &X &Y &O &H}</td><td>bold, italic, underline, double underline, strikethrough,
 *       superscript, subscript, outline, shadow</td><td>kept</td></tr>
 *   <tr><td>{@code &nn}</td><td>font size: one to three digits</td><td>kept</td></tr>
 *   <tr><td>{@code &KRRGGBB}, {@code &KTTSNN}</td><td>font colour: RGB in hex, or a theme colour with a tint
 *       ({@code TT} two digits, {@code S} {@code +} or {@code -}, {@code NN} two digits)</td><td>kept when it has
 *       one of those shapes; otherwise {@code &K} is kept and what follows is text</td></tr>
 *   <tr><td>{@code &"font,style"}</td><td>font name and style</td><td>quotes and comma kept; the font name kept when
 *       {@link Keep#font} accepts it or it is {@code -} (the current font; decision 8); the style kept when it is
 *       one Excel writes ({@code Regular Bold Italic}, {@code Bold Italic}, {@code -}); otherwise each scrambled as
 *       text</td></tr>
 *   <tr><td>{@code &} before anything else</td><td>no code</td><td>the ampersand copied, the rest read as
 *       text</td></tr>
 * </table>
 * Letter codes are read in either case. A code consumes one letter: {@code &Bold} is {@code &B} and the text
 * {@code old}, as Excel reads it. Every kept piece is recorded in {@link KeptTokens} with the kind
 * {@code HEADER_FOOTER}; a kept font or style holding a deny-list entry is scrambled instead.
 */
public final class HeaderFooterCodes implements ValueRewriter.KindRewriter {
    static final String KIND = "HEADER_FOOTER";

    private static final String LETTER_CODES = "LCRPNDTFAZGBIUESXYOH";
    private static final Set<String> STYLES = Set.of("Regular", "Bold", "Italic", "Bold Italic", "-");
    private static final Pattern SIZE = Pattern.compile("[0-9]{1,3}");
    private static final Pattern COLOUR = Pattern.compile("[0-9A-Fa-f]{6}|[0-9]{2}[+-][0-9]{2}");

    private final ScrambleEngine engine;
    private final KeptTokens kept;

    public HeaderFooterCodes(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    @Override
    public String rewrite(Rule rule, String value, ValueRewriter.Scope scope) {
        return text(value);
    }

    /** The output of one header or footer. */
    public String text(String s) {
        StringBuilder out = new StringBuilder(s.length());
        StringBuilder literal = new StringBuilder();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c != '&' || i + 1 >= n) {
                literal.append(c);
                i++;
                continue;
            }
            char d = s.charAt(i + 1);
            int end;
            String code;
            if (d == '&' || LETTER_CODES.indexOf(Character.toUpperCase(d)) >= 0 && d < 0x80) {
                end = i + 2;
                code = s.substring(i, end);
            } else if (d == 'K' || d == 'k') {
                Matcher m = COLOUR.matcher(s).region(i + 2, n);
                end = m.lookingAt() ? m.end() : i + 2;
                code = s.substring(i, end);
            } else if (d >= '0' && d <= '9') {
                Matcher m = SIZE.matcher(s).region(i + 1, n);
                m.lookingAt();
                end = m.end();
                code = s.substring(i, end);
            } else if (d == '"') {
                flush(literal, out);
                i = font(s, i, out);
                continue;
            } else {
                literal.append(c);   // an ampersand that starts no code
                i++;
                continue;
            }
            flush(literal, out);
            kept.keep(code, KIND);
            out.append(code);
            i = end;
        }
        flush(literal, out);
        return out.toString();
    }

    private void flush(StringBuilder literal, StringBuilder out) {
        if (literal.length() > 0) {
            out.append(engine.text(literal));
            literal.setLength(0);
        }
    }

    /** {@code &"font,style"} from {@code i}; returns the end. An unterminated quote leaves the rest as text. */
    private int font(String s, int i, StringBuilder out) {
        int close = s.indexOf('"', i + 2);
        if (close < 0) {
            out.append("&\"").append(engine.text(s.substring(i + 2)));
            return s.length();
        }
        String inside = s.substring(i + 2, close);
        int comma = inside.indexOf(',');
        String font = comma < 0 ? inside : inside.substring(0, comma);
        out.append("&\"").append(font.equals("-") || Keep.font(font) ? keep(font) : engine.text(font));
        if (comma >= 0) {
            String style = inside.substring(comma + 1);
            out.append(',').append(STYLES.contains(style) ? keep(style) : engine.text(style));
        }
        out.append('"');
        return close + 1;
    }

    private String keep(String piece) {
        if (piece.isEmpty()) {
            return piece;
        }
        if (engine.denied(piece)) {
            return engine.text(piece);
        }
        kept.keep(piece, KIND);
        return piece;
    }
}

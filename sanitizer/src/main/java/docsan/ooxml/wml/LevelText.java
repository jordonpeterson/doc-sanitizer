package docsan.ooxml.wml;

import docsan.scramble.ScrambleEngine;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The level text of a numbering level ({@code w:lvlText/@w:val}, ECMA-376 Part 1, the clause on lvlText): the text
 * shown in place of the number, in which {@code %1} to {@code %9} stand for the current number of levels 1 to 9.
 * Those placeholders are syntax and are kept; everything between them is text the author typed (a prefix such as
 * "Article", a bullet character) and is scrambled unit by unit, piece by piece, as any text is. A {@code %} not
 * followed by 1-9 is text. Plugged for {@code NUMFMT wml-level} only, so a spreadsheet number format (M4) never
 * reaches it.
 */
public final class LevelText {
    /** The rule argument this rewriter is plugged for. */
    public static final String ARGUMENT = "wml-level";
    private static final Pattern PLACEHOLDER = Pattern.compile("%[1-9]");

    private final ScrambleEngine engine;

    public LevelText(ScrambleEngine engine) {
        this.engine = engine;
    }

    /** {@code value} with its placeholders kept and every other piece scrambled. */
    public String rewrite(String value) {
        StringBuilder out = new StringBuilder(value.length());
        Matcher m = PLACEHOLDER.matcher(value);
        int last = 0;
        while (m.find()) {
            out.append(engine.text(value.substring(last, m.start())));
            out.append(m.group());
            last = m.end();
        }
        out.append(engine.text(value.substring(last)));
        return out.toString();
    }
}

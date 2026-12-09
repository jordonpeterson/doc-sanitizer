package docsan.html;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The class names Microsoft Office writes into HTML ("Save as Web Page"), the one list of class names the tool keeps.
 *
 * <p>Word writes {@code Mso} followed by the built-in style's style ID ({@code MsoNormal}, {@code MsoHeading1},
 * {@code MsoToc2}, {@code MsoTableGrid}): the IDs are those of {@code docsan/ooxml/wml/builtin-styles.txt}, the closed
 * list of Word's built-in style IDs (MS-OE376), read from there so the two lists cannot drift. Word also writes the
 * default-paragraph classes below, {@code WordSection} and a number for each section, and Excel {@code xl} and a number
 * for each cell format and {@code style} and a number for each cell style. A name is kept when it is on the list,
 * written exactly (case included), and every other class name is scrambled. Numbers are bounded so that a digit run is
 * never a payload.
 */
final class MsoClasses {
    private static final Set<String> EXTRA = Set.of("MsoNormal", "MsoChpDefault", "MsoPapDefault", "MsoNormalTable",
            "MsoTableGrid", "MsoCommentText", "MsoCommentReference", "MsoCommentSubject", "MsoListParagraphCxSpFirst",
            "MsoListParagraphCxSpMiddle", "MsoListParagraphCxSpLast", "MsoPlainText", "MsoHyperlink",
            "MsoHyperlinkFollowed", "MsoEndnoteText", "MsoEndnoteReference", "MsoFootnoteText",
            "MsoFootnoteReference", "MsoPlaceholderText", "MsoTableGridLight");
    private static final Pattern NUMBERED = Pattern.compile("(?:WordSection|xl|style)[0-9]{1,4}");
    private static final Set<String> IDS = ids();

    private MsoClasses() {
    }

    /** Whether the class name {@code token} is one of Office's own. */
    static boolean known(String token) {
        if (token.length() > 64) {
            return false;
        }
        if (EXTRA.contains(token) || NUMBERED.matcher(token).matches()) {
            return true;
        }
        return token.startsWith("Mso") && IDS.contains(token.substring(3));
    }

    private static Set<String> ids() {
        Set<String> ids = new HashSet<>();
        try (InputStream in = MsoClasses.class.getResourceAsStream("/docsan/ooxml/wml/builtin-styles.txt")) {
            if (in == null) {
                throw new IllegalStateException("builtin-styles.txt missing");
            }
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t");
                if (f.length >= 2 && f[0].equals("id") && f[1].matches("[A-Za-z][A-Za-z0-9]{0,40}")) {
                    ids.add(f[1]);
                    if (f[1].matches("[A-Z]{2,}[0-9]*")) {
                        // Word writes the style IDs TOC1 and TOA1 as the classes MsoToc1 and MsoToa1.
                        ids.add(f[1].charAt(0) + f[1].substring(1).toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ids;
    }
}

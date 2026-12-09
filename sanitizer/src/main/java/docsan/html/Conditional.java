package docsan.html;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The few markup forms of an HTML document that carry no content and whose bytes are kept: conditional comments
 * ({@code <!--[if gte mso 9]> ... <![endif]-->}), their downlevel-revealed forms ({@code <![if !vml]>},
 * {@code <![endif]>}), the XML declaration and the document type declaration. Each is kept only when it matches a
 * closed vocabulary; anything else is scrambled as the text it is (PLAN.md 3d).
 */
final class Conditional {
    private Conditional() {
    }

    /**
     * Words of a conditional expression: the operators and feature names of Internet Explorer's conditional comments
     * (MSDN "About Conditional Comments") and the features Word's HTML export tests ({@code supportLists},
     * {@code supportFields}, ...; from Word's own output, not from a specification: an unlisted feature makes the
     * comment plain text, which is scrambled).
     */
    private static final Set<String> WORDS = Set.of("if", "gt", "gte", "lt", "lte", "ie", "mso", "vml",
            "supportlists", "supportfields", "supportlinebreaknewline", "supportmisalignedcolumns",
            "supportemptyparas", "supportannotations", "supportfootnotes");
    private static final Pattern EXPRESSION = Pattern.compile("[A-Za-z0-9 !&|().]+");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z]+|[0-9.]+");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3})?");
    private static final Pattern XML_DECLARATION = Pattern.compile(
            "\\?xml\\s+version\\s*=\\s*(?:\"1\\.[0-9]\"|'1\\.[0-9]')"
                    + "(?:\\s+encoding\\s*=\\s*(?:\"([A-Za-z0-9._-]{1,40})\"|'([A-Za-z0-9._-]{1,40})'))?"
                    + "(?:\\s+standalone\\s*=\\s*(?:\"(?:yes|no)\"|'(?:yes|no)'))?\\s*\\?");
    private static final Pattern DOCTYPE = Pattern.compile(
            "(?i)doctype\\s+(\\S+)(?:\\s+(public|system)\\s+(?:\"([^\"]*)\"|'([^']*)')"
                    + "(?:\\s+(?:\"([^\"]*)\"|'([^']*)'))?)?\\s*");

    /** [W3C] DTD identifiers and the system identifiers they come with, from the HTML and XHTML recommendations. */
    private static final Map<String, String> PUBLIC = Map.ofEntries(
            Map.entry("-//W3C//DTD HTML 4.01//EN", "http://www.w3.org/TR/html4/strict.dtd"),
            Map.entry("-//W3C//DTD HTML 4.01 Transitional//EN", "http://www.w3.org/TR/html4/loose.dtd"),
            Map.entry("-//W3C//DTD HTML 4.01 Frameset//EN", "http://www.w3.org/TR/html4/frameset.dtd"),
            Map.entry("-//W3C//DTD HTML 4.0//EN", "http://www.w3.org/TR/REC-html40/strict.dtd"),
            Map.entry("-//W3C//DTD HTML 4.0 Transitional//EN", "http://www.w3.org/TR/REC-html40/loose.dtd"),
            Map.entry("-//W3C//DTD HTML 4.0 Frameset//EN", "http://www.w3.org/TR/REC-html40/frameset.dtd"),
            Map.entry("-//W3C//DTD HTML 3.2 Final//EN", ""),
            Map.entry("-//W3C//DTD HTML 3.2//EN", ""),
            Map.entry("-//IETF//DTD HTML//EN", ""),
            Map.entry("-//IETF//DTD HTML 2.0//EN", ""),
            Map.entry("-//W3C//DTD XHTML 1.0 Strict//EN", "http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd"),
            Map.entry("-//W3C//DTD XHTML 1.0 Transitional//EN",
                    "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd"),
            Map.entry("-//W3C//DTD XHTML 1.0 Frameset//EN", "http://www.w3.org/TR/xhtml1/DTD/xhtml1-frameset.dtd"),
            Map.entry("-//W3C//DTD XHTML 1.1//EN", "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd"));

    /** A conditional comment's body: {@code [if EXPR]>}, the markup to read as HTML, {@code <![endif]}. */
    record Split(int innerFrom, int innerTo) {
    }

    /**
     * The parts of the comment body {@code s[from, to)} when it is a conditional comment with a condition this tool
     * keeps: it starts with {@code [if}, the first {@code ]>} ends a valid condition, and it ends with
     * {@code <![endif]}. Null otherwise.
     */
    static Split split(CharSequence s, int from, int to) {
        if (!starts(s, from, to, "[if")) {
            return null;
        }
        int close = -1;
        for (int i = from + 3; i + 1 < to; i++) {
            if (s.charAt(i) == ']' && s.charAt(i + 1) == '>') {
                close = i;
                break;
            }
        }
        if (close < 0 || !validCondition(s.subSequence(from + 3, close).toString())) {
            return null;
        }
        int tail = to - "<![endif]".length();
        if (tail < close + 2 || !starts(s, tail, to, "<![endif]")) {
            return null;
        }
        return new Split(close + 2, tail);
    }

    /** {@code [if EXPR]} or {@code [endif]}, the body of a downlevel-revealed conditional ({@code <![if !vml]>}). */
    static boolean downlevel(String body) {
        if (body.equalsIgnoreCase("[endif]")) {
            return true;
        }
        return body.length() > 4 && body.regionMatches(true, 0, "[if", 0, 3) && body.endsWith("]")
                && validCondition(body.substring(3, body.length() - 1));
    }

    /** A condition: known words, version numbers and the operators {@code ! & | ( )}, at least one word. */
    static boolean validCondition(String c) {
        if (c.isEmpty() || c.length() > 200 || !EXPRESSION.matcher(c).matches() || Character.isLetterOrDigit(c.charAt(0))) {
            return false;
        }
        boolean word = false;
        Matcher m = TOKEN.matcher(c);
        while (m.find()) {
            String t = m.group();
            if (Character.isLetter(t.charAt(0))) {
                if (!WORDS.contains(t.toLowerCase(Locale.ROOT))) {
                    return false;
                }
                word = true;
            } else if (!NUMBER.matcher(t).matches()) {
                return false;
            }
        }
        return word;
    }

    /** The XML declaration as a bogus comment holds it ({@code ?xml version="1.0" encoding="UTF-8"?}); its encoding must be
     * a label of an encoding the tool reads, or the declaration is text and is scrambled. */
    static boolean xmlDeclaration(String body) {
        Matcher m = XML_DECLARATION.matcher(body);
        if (!m.matches()) {
            return false;
        }
        String label = m.group(1) != null ? m.group(1) : m.group(2);
        return label == null || HtmlEncoding.knownLabel(label);        // review M6-1 F1: any other label is typed text
    }

    /** A document type declaration of the forms HTML and XHTML define; {@code body} follows {@code <!}. */
    static boolean knownDoctype(String body) {
        Matcher m = DOCTYPE.matcher(body);
        if (!m.matches() || !m.group(1).equalsIgnoreCase("html")) {
            return false;
        }
        String kind = m.group(2);
        String id = m.group(3) != null ? m.group(3) : m.group(4);
        String system = m.group(5) != null ? m.group(5) : m.group(6);
        if (kind == null) {
            return true;
        }
        if (kind.equalsIgnoreCase("system")) {
            return system == null && "about:legacy-compat".equals(id);
        }
        String expected = PUBLIC.get(id);
        return expected != null && (system == null || (!expected.isEmpty() && expected.equals(system)));
    }

    private static boolean starts(CharSequence s, int at, int to, String what) {
        if (at < 0 || at + what.length() > to) {
            return false;
        }
        for (int k = 0; k < what.length(); k++) {
            char c = Character.toLowerCase(s.charAt(at + k));
            if (c != what.charAt(k)) {
                return false;
            }
        }
        return true;
    }
}

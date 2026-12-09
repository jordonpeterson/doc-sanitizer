package docsan.css;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The closed lists of CSS words the rewriter keeps (PLAN.md 3d "Style"; {@code docsan/css/vocabulary.txt}, which cites
 * its sources). A word that is not on the list is scrambled, whatever it looks like. Every lookup is on the lower-cased,
 * escape-decoded word.
 *
 * <p>A vendor prefix ({@code -webkit-}, {@code -moz-}, {@code -ms-}, {@code -o-}, {@code -khtml-}) is removed once before
 * the lookup, so a prefixed form of a listed word is a listed word; a word that contains one of the names of
 * script-capable CSS ({@code behavior}, {@code binding}, {@code expression}) is never kept, whatever a list says.
 */
public final class CssVocabulary {
    private static final String[] VENDOR = {"-webkit-", "-moz-", "-ms-", "-o-", "-khtml-"};
    private static final String[] DENIED = {"behavior", "binding", "expression"};

    private static volatile CssVocabulary standard;

    private final Map<String, Set<String>> sections = new HashMap<>();

    private CssVocabulary() {
    }

    /** The vocabulary of {@code docsan/css/vocabulary.txt}, read once. */
    public static CssVocabulary standard() {
        CssVocabulary v = standard;
        if (v == null) {
            synchronized (CssVocabulary.class) {
                v = standard;
                if (v == null) {
                    v = read();
                    standard = v;
                }
            }
        }
        return v;
    }

    private static CssVocabulary read() {
        CssVocabulary v = new CssVocabulary();
        try (InputStream in = CssVocabulary.class.getResourceAsStream("/docsan/css/vocabulary.txt")) {
            if (in == null) {
                throw new IllegalStateException("vocabulary.txt missing");
            }
            boolean format = false;
            for (String raw : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] w = line.split("[ \t]+");
                if (w[0].equals("format")) {
                    format = w.length == 2 && w[1].equals("1");
                    continue;
                }
                Set<String> set = v.sections.computeIfAbsent(w[0], k -> new HashSet<>());
                for (int i = 1; i < w.length; i++) {
                    String word = w[i].toLowerCase(Locale.ROOT);
                    if (!denied(word)) {
                        set.add(word);
                    }
                }
            }
            if (!format) {
                throw new IllegalStateException("vocabulary.txt: no format line");
            }
            for (String s : new String[] {"property", "word", "function", "unit", "pseudo", "atrule", "mediafeature",
                "generic", "cssglobal", "fontformat", "fonttech"}) {
                if (!v.sections.containsKey(s)) {
                    throw new IllegalStateException("vocabulary.txt: no section " + s);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return v;
    }

    /** Whether {@code lower} holds a name of script-capable CSS. */
    static boolean denied(String lower) {
        for (String d : DENIED) {
            if (lower.contains(d)) {
                return true;
            }
        }
        return false;
    }

    private boolean has(String section, String lower) {
        if (denied(lower)) {
            return false;
        }
        Set<String> set = sections.get(section);
        if (set.contains(lower)) {
            return true;
        }
        for (String p : VENDOR) {
            if (lower.startsWith(p) && lower.length() > p.length()) {
                return set.contains(lower.substring(p.length()));
            }
        }
        return false;
    }

    /** A property or descriptor name (also a media feature name, which may stand in a value). */
    public boolean property(String lower) {
        return has("property", lower) || mediaFeature(lower);
    }

    /** A value keyword, also a property name (as in {@code transition: color 1s}), media type or counter style. */
    public boolean word(String lower) {
        return has("word", lower) || has("property", lower);
    }

    public boolean function(String lower) {
        return has("function", lower);
    }

    public boolean unit(String lower) {
        return has("unit", lower);
    }

    /** A pseudo-class or pseudo-element name, without the colons. */
    public boolean pseudo(String lower) {
        return has("pseudo", lower);
    }

    /** An at-rule name, without the {@code @}. */
    public boolean atRule(String lower) {
        return has("atrule", lower);
    }

    /** A media or container feature, with or without {@code min-} or {@code max-}. */
    public boolean mediaFeature(String lower) {
        if (has("mediafeature", lower)) {
            return true;
        }
        return (lower.startsWith("min-") || lower.startsWith("max-")) && has("mediafeature", lower.substring(4));
    }

    public boolean generic(String lower) {
        return has("generic", lower) || lower.equals("-apple-system");
    }

    public boolean cssGlobal(String lower) {
        return sections.get("cssglobal").contains(lower);
    }

    public boolean fontFormat(String lower) {
        return sections.get("fontformat").contains(lower);
    }

    public boolean fontTech(String lower) {
        return sections.get("fonttech").contains(lower);
    }
}

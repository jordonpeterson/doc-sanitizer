package docsan.rules;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The namespace prefixes a part may use (review M3-3-a finding 2). A prefix is written into every element and
 * attribute name that uses it and into its declaration, and names are never rewritten (F4); a prefix is no part of
 * any schema, so an author could choose one to carry text. A prefix is kept only when it is
 * <ul>
 *   <li>empty (the default namespace),</li>
 *   <li>listed in {@code docsan/rules/prefixes.txt}: the prefixes the specifications, Office and LibreOffice use for
 *       each namespace the tool knows, each with its source; a declaration must bind it to a URI it is listed with
 *       (review M3-3-a2), or</li>
 *   <li>a generic machine form: {@code ns} and one to three digits (what XML serializers such as .NET's
 *       {@code XmlSerializer}, JAXB and lxml generate), or one lower-case ASCII letter and up to three digits. Neither
 *       can hold a checkable token (CONTRACT 1.7: three letters, six digits).</li>
 * </ul>
 * Any other prefix ends the run with exit 6 in every strictness ({@code RuleVisitor}).
 */
public final class Prefixes {
    /** prefix to the namespace URIs it is conventional for */
    private static final Map<String, Set<String>> TABLE = load();
    private static final Pattern MACHINE = Pattern.compile("ns\\d{1,3}|[a-z]\\d{0,3}");

    private Prefixes() {
    }

    /**
     * Whether {@code prefix} may stand in a name or a markup-compatibility list (see the class comment). Its binding
     * was checked where it was declared ({@link #acceptable(String, String)}).
     */
    public static boolean acceptable(String prefix) {
        return prefix.isEmpty() || TABLE.containsKey(prefix) || MACHINE.matcher(prefix).matches();
    }

    /**
     * Whether a declaration may bind {@code prefix} to {@code uri} (review M3-3-a2): a listed prefix only to a URI it
     * is listed with, whether or not the part uses it; an unlisted prefix only in a machine form, to any URI (an
     * unknown URI is scrambled by its own rule). The empty prefix (the default namespace) always.
     */
    public static boolean acceptable(String prefix, String uri) {
        if (prefix.isEmpty()) {
            return true;
        }
        Set<String> uris = TABLE.get(prefix);
        return uris != null ? uris.contains(uri) : MACHINE.matcher(prefix).matches();
    }

    /** The listed prefixes (for tests). */
    static Set<String> table() {
        return TABLE.keySet();
    }

    private static Map<String, Set<String>> load() {
        Map<String, Set<String>> out = new HashMap<>();
        try (InputStream in = Prefixes.class.getResourceAsStream("/docsan/rules/prefixes.txt")) {
            if (in == null) {
                throw new IllegalStateException("prefixes.txt missing");
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                String s = line.strip();
                if (s.isEmpty() || s.startsWith("#")) {
                    continue;
                }
                String[] w = s.split("[ \t]+");
                if (w.length < 2) {
                    throw new IllegalStateException("prefixes.txt: a URI and its prefixes per line");
                }
                for (int i = 1; i < w.length; i++) {
                    out.computeIfAbsent(w[i], k -> new HashSet<>()).add(w[0]);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, Set<String>> frozen = new HashMap<>();
        out.forEach((k, v) -> frozen.put(k, Set.copyOf(v)));
        return Map.copyOf(frozen);
    }
}

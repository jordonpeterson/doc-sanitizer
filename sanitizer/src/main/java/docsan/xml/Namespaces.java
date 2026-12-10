package docsan.xml;

import javax.xml.XMLConstants;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Namespace scopes of an XML part (Namespaces in XML 1.0), and the namespace URIs the tool keeps as structure
 * (PLAN.md 3i, {@code docsan/xml/namespaces.txt}).
 *
 * <p>The scope is kept by {@link XmlScanner}: one frame per open element, each prefix's bindings on its own stack,
 * so a lookup costs the same at any depth. Visitors read it through {@link ElementPath#namespaces()}.
 */
public final class Namespaces {
    private static final Set<String> KNOWN = load();
    /** Strict namespace URI to the transitional one of the same schema (H-3c, {@code strict-namespaces.txt}). */
    private static final Map<String, String> STRICT = loadStrict();
    private static final Set<String> TRANSITIONAL = Set.copyOf(STRICT.values());

    /** Whether the part being scanned is a strict part (H-3c): its root declares a namespace of {@link #STRICT}. */
    private boolean strict;

    private final Map<String, ArrayDeque<String>> bindings = new HashMap<>();
    private final ArrayDeque<List<String>> frames = new ArrayDeque<>();

    Namespaces() {
        declareFixed(XMLConstants.XML_NS_PREFIX, XMLConstants.XML_NS_URI);
        declareFixed(XMLConstants.XMLNS_ATTRIBUTE, XMLConstants.XMLNS_ATTRIBUTE_NS_URI);
    }

    private void declareFixed(String prefix, String uri) {
        bindings.computeIfAbsent(prefix, k -> new ArrayDeque<>()).push(uri);
    }

    /**
     * The namespace URI bound to {@code prefix} here, or null when the prefix is not declared. The empty prefix gives
     * the default namespace, which is the empty string when none is in scope (or {@code xmlns=""} undeclared it).
     */
    public String uri(String prefix) {
        ArrayDeque<String> d = bindings.get(prefix);
        if (d == null || d.isEmpty()) {
            return prefix.isEmpty() ? "" : null;
        }
        String uri = d.peek();
        return strict ? STRICT.getOrDefault(uri, uri) : uri;
    }

    /**
     * Whether this part is a strict part (H-3c, ISO/IEC 29500 Strict): its root element declared a namespace of
     * {@code strict-namespaces.txt}'s first column. Then {@link #uri} (and so every expanded name a visitor sees)
     * gives the transitional namespace of the same schema, while declarations and prefixes stay as written.
     */
    public boolean strict() {
        return strict;
    }

    /**
     * Whether declaring {@code uri} here mixes the conformance classes: a transitional namespace of the table in a
     * strict part, or a strict one in any other part. Such a part is refused by the rule driver.
     */
    public boolean crosses(String uri) {
        return strict ? TRANSITIONAL.contains(uri) : STRICT.containsKey(uri);
    }

    /** Whether {@code uri} is a strict namespace the table maps. */
    public static boolean isStrict(String uri) {
        return STRICT.containsKey(uri);
    }

    /** The strict namespace URIs of the table, for tests. */
    public static Map<String, String> strictTable() {
        return STRICT;
    }

    /** Called by the scanner once the root's declarations are in: the part is strict when one is a strict URI. */
    void decideStrict() {
        for (String p : frames.peek()) {
            if (STRICT.containsKey(bindings.get(p).peek())) {
                strict = true;
                return;
            }
        }
    }

    /** Whether {@code uri} is one the format specifications define (PLAN.md 3i); anything else is content. */
    public static boolean known(String uri) {
        return KNOWN.contains(uri);
    }

    /** The URIs of {@link #known}, sorted. */
    public static Set<String> knownUris() {
        return java.util.Collections.unmodifiableSet(KNOWN);
    }

    void push() {
        frames.push(new ArrayList<>(2));
    }

    /** Binds {@code prefix} ("" for the default namespace) in the innermost frame. */
    void declare(String prefix, String uri) {
        bindings.computeIfAbsent(prefix, k -> new ArrayDeque<>()).push(uri);
        frames.peek().add(prefix);
    }

    void pop() {
        for (String p : frames.pop()) {
            bindings.get(p).pop();
        }
    }

    private static Map<String, String> loadStrict() {
        Map<String, String> out = new java.util.TreeMap<>();
        try (InputStream in = Namespaces.class.getResourceAsStream("/docsan/xml/strict-namespaces.txt")) {
            if (in == null) {
                throw new IllegalStateException("strict-namespaces.txt missing");
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                String s = line.strip();
                if (s.isEmpty() || s.startsWith("#")) {
                    continue;
                }
                String[] w = s.split("[ \t]+");
                if (w.length != 2 || out.put(w[0], w[1]) != null) {
                    throw new IllegalStateException("strict-namespaces.txt: two URIs per line, each strict URI once");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.copyOf(out);
    }

    private static Set<String> load() {
        Set<String> out = new TreeSet<>();
        try (InputStream in = Namespaces.class.getResourceAsStream("/docsan/xml/namespaces.txt")) {
            if (in == null) {
                throw new IllegalStateException("namespaces.txt missing");
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                String s = line.strip();
                if (!s.isEmpty() && !s.startsWith("#")) {
                    out.add(s);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}

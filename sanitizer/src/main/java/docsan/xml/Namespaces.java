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
        return d.peek();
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

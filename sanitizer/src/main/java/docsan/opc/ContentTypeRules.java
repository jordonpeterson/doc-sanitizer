package docsan.opc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The content types a part may have and the extensions it may keep ({@code docsan/opc/content-types.rules}, review
 * M3-2-a). A content type is written as it is, so only an exact listed one is accepted: no parameters, no
 * surrounding space, compared without regard to case. A part's extension is kept only when it is listed for the
 * part's own content type; otherwise the first listed extension is written instead, so no extension an author chose
 * reaches the output.
 */
public final class ContentTypeRules {
    private static final Map<String, List<String>> TYPES = load();

    private ContentTypeRules() {
    }

    /** Whether {@code contentType} is listed exactly (case aside). */
    public static boolean known(String contentType) {
        return TYPES.containsKey(contentType.toLowerCase(Locale.ROOT));
    }

    /** Whether a part of {@code contentType} may keep the extension {@code ext} (without the dot). */
    public static boolean keeps(String contentType, String ext) {
        List<String> l = TYPES.get(contentType.toLowerCase(Locale.ROOT));
        return l != null && l.contains(ext.toLowerCase(Locale.ROOT));
    }

    /** The extension written for a part of {@code contentType} whose own extension is not kept; null if unlisted. */
    public static String conventional(String contentType) {
        List<String> l = TYPES.get(contentType.toLowerCase(Locale.ROOT));
        return l == null ? null : l.get(0);
    }

    private static Map<String, List<String>> load() {
        Map<String, List<String>> m = new HashMap<>();
        try (InputStream in = ContentTypeRules.class.getResourceAsStream("/docsan/opc/content-types.rules")) {
            if (in == null) {
                throw new IllegalStateException("content-type rules missing");
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = br.readLine()) != null; ) {
                String l = line.startsWith("#") ? "" : line.strip();
                if (l.isEmpty()) {
                    continue;
                }
                String[] f = l.split("\\s+");
                List<String> exts = new ArrayList<>();
                for (int i = 1; i < f.length; i++) {
                    exts.add(f[i].toLowerCase(Locale.ROOT));
                }
                if (exts.isEmpty()) {
                    if (!ContentTypes.xml(f[0])) {
                        throw new IllegalStateException("content-type rule without an extension");
                    }
                    exts.add("xml");
                }
                if (m.put(f[0].toLowerCase(Locale.ROOT), List.copyOf(exts)) != null) {
                    throw new IllegalStateException("content-type rule given twice");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return m;
    }
}

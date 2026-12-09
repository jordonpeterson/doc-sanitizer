package docsan.container;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Member names of an archive, original to output (PLAN.md 3i, C5): links between members follow renames. Filled by
 * the archive handler (M2-2); a single-file input has none ({@link #EMPTY}). Only looked up, never iterated, so its
 * order cannot reach an output.
 *
 * <p>Added in M6-4 (additive): {@link #at} gives the map as seen from one member, so a link written in that member
 * (an HTML {@code src}, a {@code filelist.xml} {@code HRef}) can be resolved against the member's own folder and
 * rewritten to the output name of what it points at ({@code docsan.url.UrlRewriter#member}).
 */
public final class RenameMap {
    public static final RenameMap EMPTY = new RenameMap(Map.of(), Map.of(), null);

    private final Map<String, String> names;
    /** Names with ASCII letters lower-cased, to the output name of the one original they fold from; "" when several. */
    private final Map<String, String> folded;
    /** The original name of the member this map is seen from; null when there is none. */
    private final String self;

    private RenameMap(Map<String, String> names, Map<String, String> folded, String self) {
        this.names = names;
        this.folded = folded;
        this.self = self;
    }

    /** A map over a copy of {@code originalToOutput}. */
    public static RenameMap of(Map<String, String> originalToOutput) {
        Map<String, String> folded = new HashMap<>();
        for (Map.Entry<String, String> e : originalToOutput.entrySet()) {
            folded.merge(fold(e.getKey()), e.getValue(), (a, b) -> a.equals(b) ? a : "");
        }
        return new RenameMap(Collections.unmodifiableMap(new HashMap<>(originalToOutput)),
                Collections.unmodifiableMap(folded), null);
    }

    private static String fold(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        }
        return b.toString();
    }

    /**
     * Added in review M6-4 (b F3a): the output name of the member called {@code original}, or, when no member has
     * that exact name, of the one member whose name differs from it only in the case of ASCII letters (a link on a
     * case-insensitive file system); null when there is none or several.
     */
    public String outputNameFolding(String original) {
        String exact = names.get(original);
        if (exact != null) {
            return exact;
        }
        String f = folded.get(fold(original));
        return f == null || f.isEmpty() ? null : f;
    }

    /** The output name of the member called {@code original}, or null when there is none. */
    public String outputName(String original) {
        return names.get(original);
    }

    public boolean isEmpty() {
        return names.isEmpty();
    }

    /** The same names, seen from the member originally called {@code member} (M6-4). */
    public RenameMap at(String member) {
        return new RenameMap(names, folded, member);
    }

    /**
     * The original name of the member this map is seen from, or null when it is seen from no member (a single-file
     * input, a package part, a document inside a {@code data:} URL): then no link is resolved through it.
     */
    public String self() {
        return names.isEmpty() ? null : self;
    }
}

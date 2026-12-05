package docsan.container;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Member names of an archive, original to output (PLAN.md 3i, C5): links between members follow renames. Filled by
 * the archive handler (M2-2); a single-file input has none ({@link #EMPTY}). Only looked up, never iterated, so its
 * order cannot reach an output.
 */
public final class RenameMap {
    public static final RenameMap EMPTY = new RenameMap(Map.of());

    private final Map<String, String> names;

    private RenameMap(Map<String, String> names) {
        this.names = names;
    }

    /** A map over a copy of {@code originalToOutput}. */
    public static RenameMap of(Map<String, String> originalToOutput) {
        return new RenameMap(Collections.unmodifiableMap(new HashMap<>(originalToOutput)));
    }

    /** The output name of the member called {@code original}, or null when there is none. */
    public String outputName(String original) {
        return names.get(original);
    }

    public boolean isEmpty() {
        return names.isEmpty();
    }
}

package docsan.report;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The closed list of words that may appear in report strings the tool chooses itself: handler ids,
 * reasons, warning codes and messages, rename keys (PLAN.md 2.9). L-08 fails a run whose report or logs
 * carry a token of the input, unless the token is in the report schema's own vocabulary; so every word here
 * is a word of {@code contract/report.schema.json}, or is listed in {@link #EXTRA} with its justification.
 * A unit test checks both.
 *
 * <p>A "word" is a maximal run of ASCII letters, lower-cased; runs shorter than three letters are ignored,
 * as the gate's tokenizer ignores them.
 */
public final class ReportVocabulary {

    /** Words of the report schema in use today. Add only words that the schema contains. */
    public static final Set<String> SCHEMA_WORDS = Set.of(
            "input", "extension", "and", "detected", "type", "mismatch", "text",
            // M2-2: archive handler ids, omission reasons, the members rename key
            "archive", "directory", "policy", "unknown", "member", "members", "failure", "unsupported",
            "encrypted", "corrupt",
            // M3-2: package handler ids (archive.type, archive.path) and removed parts (policy)
            "path",
            // M3-3: warnings for markup with no rule (D6)
            "name", "part", "value", "was", "scrambled", "list", "removed", "position",
            // M3-4: image and document-property part handlers (file, file.text)
            "file",
            // H-2: the warning for a password verifier of an algorithm not computed (UNKNOWN_HASH_TYPE)
            "hash", "regenerated");

    /** Words outside the schema's vocabulary, each with a reason. Empty so far. */
    public static final Set<String> EXTRA = Set.of();

    private ReportVocabulary() {
    }

    public static boolean contains(String word) {
        return SCHEMA_WORDS.contains(word) || EXTRA.contains(word);
    }

    /** The words of {@code s} that the vocabulary does not hold. Non-ASCII characters count as unknown words. */
    public static Set<String> unknownWords(String s) {
        Set<String> out = new TreeSet<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c > 0x7F) {
                out.add(s.substring(i, i + 1));
                i++;
            } else if (isAsciiLetter(c)) {
                int j = i;
                while (j < s.length() && isAsciiLetter(s.charAt(j))) {
                    j++;
                }
                String w = s.substring(i, j).toLowerCase(Locale.ROOT);
                if (w.length() >= 3 && !contains(w)) {
                    out.add(w);
                }
                i = j;
            } else {
                i++;
            }
        }
        return out;
    }

    /** Throws if {@code s} has a word outside the vocabulary. */
    public static String require(String s) {
        if (s == null || !unknownWords(s).isEmpty()) {
            throw new IllegalArgumentException("report string outside the vocabulary");
        }
        return s;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }
}

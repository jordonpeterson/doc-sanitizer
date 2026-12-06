package docsan.url;

import docsan.leak.KeptTokens;
import docsan.scramble.ScrambleEngine;

import java.util.Map;
import java.util.Set;

/**
 * A PresentationML hyperlink action: the {@code action} attribute of {@code a:hlinkClick}, {@code a:hlinkHover} and
 * {@code a:hlinkMouseOver} (ECMA-376 Part 1, 21.1.2.3.5; rule {@code URL ppaction}, work item M5-2).
 *
 * <p>The attribute is an unrestricted string; [MS-OI29500] 2.1.1395, note (a) on that clause, lists the values
 * PowerPoint reserves, each a {@code ppaction://} verb, some with query parameters:
 * <pre>
 * customshow?id=SHOW_ID[&amp;return=true]   hlinkfile    hlinkpres?slideindex=SLIDE_NUM
 * hlinkshowjump?jump=endshow|firstslide|lastslide|lastslideviewed|nextslide|previousslide|SLIDE_NUM
 * hlinksldjump   macro?name=MACRO_NAME   program   noaction   media   ole?verb=OLE_VERB_INDEX
 * </pre>
 * Kept: {@code ppaction://} and a verb of that list, a parameter name the list gives that verb, a parameter
 * value that the list writes out as a constant ({@code jump}'s six words, {@code return=true}; {@code return} takes
 * no other value there), and (review M5-2-a) a custom show's {@code id}: the list says it is the {@code id} of a
 * {@code p:custShow}, a small index the application assigns, which {@code pml.rules} keeps as it keeps
 * {@code custShow/@id} ({@code xsd:unsignedInt}), so it is kept on the same terms (ASCII digits only, at most 10, at
 * most 4294967295) and the link still finds its show. Scrambled as text: every other parameter value (a slide number,
 * a macro's name, an OLE verb's number: the author's or the document's, so a jump to a numbered slide or an OLE verb
 * may point elsewhere afterwards; a custom show id outside that form), a parameter the list does not give the verb, and the whole value when it is not {@code ppaction://} with a listed
 * verb (an unknown verb is never kept). A kept piece that holds a deny-list entry is scrambled too. What is kept is
 * recorded in {@link KeptTokens} with the kind {@code URL}.
 */
public final class PpAction {
    /** The scheme and authority separator every reserved value starts with. */
    public static final String SCHEME = "ppaction://";

    private static final Set<String> JUMPS = Set.of("endshow", "firstslide", "lastslide", "lastslideviewed",
            "nextslide", "previousslide");

    /** The parameter whose value is kept as {@code custShow/@id} is: {@code customshow}'s {@code id}. */
    private static final String SHOW_ID = "id";
    private static final java.util.regex.Pattern UNSIGNED_INT = java.util.regex.Pattern.compile("[0-9]{1,10}");

    /** Verb to its parameter names to the values kept as constants (empty: every value is scrambled). */
    private static final Map<String, Map<String, Set<String>>> VERBS = Map.of(
            "customshow", Map.of(SHOW_ID, Set.of(), "return", Set.of("true")),
            "hlinkfile", Map.of(),
            "hlinkpres", Map.of("slideindex", Set.of()),
            "hlinkshowjump", Map.of("jump", JUMPS),
            "hlinksldjump", Map.of(),
            "macro", Map.of("name", Set.of()),
            "program", Map.of(),
            "noaction", Map.of(),
            "media", Map.of(),
            "ole", Map.of("verb", Set.of()));

    private static final String KIND = "URL";

    private PpAction() {
    }

    /** Whether {@code verb} is one [MS-OI29500] lists. */
    public static boolean verb(String verb) {
        return VERBS.containsKey(verb);
    }

    /** The action {@code value} becomes (see the class comment). */
    public static String rewrite(String value, ScrambleEngine engine, KeptTokens kept) {
        if (!value.startsWith(SCHEME)) {
            return engine.text(value);
        }
        String rest = value.substring(SCHEME.length());
        int q = rest.indexOf('?');
        String verb = q < 0 ? rest : rest.substring(0, q);
        Map<String, Set<String>> params = VERBS.get(verb);
        if (params == null || engine.denied(SCHEME + verb)) {
            return engine.text(value);
        }
        kept.keep(SCHEME + verb, KIND);
        StringBuilder out = new StringBuilder(value.length()).append(SCHEME).append(verb);
        if (q < 0) {
            return out.toString();
        }
        out.append('?');
        String[] pieces = rest.substring(q + 1).split("&", -1);
        for (int i = 0; i < pieces.length; i++) {
            if (i > 0) {
                out.append('&');
            }
            String piece = pieces[i];
            int eq = piece.indexOf('=');
            Set<String> constants = eq < 0 ? null : params.get(piece.substring(0, eq));
            if (constants == null || engine.denied(piece.substring(0, eq))) {
                out.append(engine.text(piece));
                continue;
            }
            String name = piece.substring(0, eq);
            String v = piece.substring(eq + 1);
            kept.keep(name, KIND);
            out.append(name).append('=');
            boolean showId = verb.equals("customshow") && name.equals(SHOW_ID) && UNSIGNED_INT.matcher(v).matches()
                    && Long.parseLong(v) <= 0xFFFFFFFFL;
            if ((constants.contains(v) || showId) && !engine.denied(v)) {
                kept.keep(v, KIND);
                out.append(v);
            } else {
                out.append(engine.text(v));
            }
        }
        return out.toString();
    }
}

package docsan.ooxml.sml.formula;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The spreadsheet function names a formula keeps ({@code docsan/sml/functions.txt}; PLAN.md 3e, 3i "Formula
 * vocabulary"; work item M4-2): the predefined functions of ECMA-376 Part 1, 18.17.7 and the future functions of
 * [MS-XLSX] 2.2.2, with the arguments that select by an integer or take a keyword. Names are compared without regard
 * to case and without their {@link #PREFIXES}; a future function is known with or without its prefix.
 */
public final class Functions {
    /** The prefixes [MS-XLSX] 2.2.2 writes before future functions; kept wherever they stand. */
    public static final List<String> PREFIXES = List.of("_xlfn.", "_xlws.");

    /** What one function's arguments may keep. */
    record Arguments(Set<Integer> select, int selectFrom, Map<Integer, Set<String>> keywords) {
        boolean selects(int arg) {
            return select.contains(arg) || selectFrom > 0 && arg >= selectFrom;
        }
    }

    private static final Functions STANDARD = load();

    /** upper-case name without prefixes to its arguments */
    private final Map<String, Arguments> known;

    private Functions(Map<String, Arguments> known) {
        this.known = Map.copyOf(known);
    }

    /** The table of {@code docsan/sml/functions.txt}. */
    public static Functions standard() {
        return STANDARD;
    }

    /** {@code name} (a function name as written) without its leading future-function prefixes. */
    public static String bare(String name) {
        String n = name;
        boolean again = true;
        while (again) {
            again = false;
            for (String p : PREFIXES) {
                if (n.regionMatches(true, 0, p, 0, p.length())) {
                    n = n.substring(p.length());
                    again = true;
                }
            }
        }
        return n;
    }

    /** Whether {@code name}, prefixes stripped, is a function of the table (case ignored). */
    public boolean known(String name) {
        return known.containsKey(bare(name).toUpperCase(Locale.ROOT));
    }

    /** Whether argument {@code arg} (1-based) of the known function {@code name} selects by an integer. */
    public boolean selects(String name, int arg) {
        Arguments a = known.get(bare(name).toUpperCase(Locale.ROOT));
        return a != null && a.selects(arg);
    }

    /** Whether {@code literal} is a keyword argument {@code arg} (1-based) of the known function {@code name} takes. */
    public boolean keyword(String name, int arg, String literal) {
        Arguments a = known.get(bare(name).toUpperCase(Locale.ROOT));
        Set<String> k = a == null ? null : a.keywords().get(arg);
        return k != null && k.contains(literal.toUpperCase(Locale.ROOT));
    }

    /** The names of the table, upper case, without prefixes. For tests. */
    Set<String> names() {
        return new TreeSet<>(known.keySet());
    }

    static Functions parse(InputStream in) throws IOException {
        Map<String, Arguments> m = new HashMap<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        int line = 0;
        for (String s; (s = r.readLine()) != null; ) {
            line++;
            int hash = s.indexOf('#');
            String body = (hash >= 0 ? s.substring(0, hash) : s).strip();
            if (body.isEmpty()) {
                continue;
            }
            String[] w = body.split("\\s+");
            String name = bare(w[0]).toUpperCase(Locale.ROOT);
            if (!w[0].equals(w[0].toUpperCase(Locale.ROOT).replace("_XLFN.", "_xlfn.").replace("_XLWS.", "_xlws."))
                    || name.isEmpty() || m.containsKey(name)) {
                throw new IllegalStateException("functions.txt line " + line);
            }
            Set<Integer> select = new TreeSet<>();
            int from = 0;
            Map<Integer, Set<String>> keywords = new HashMap<>();
            int i = 1;
            while (i < w.length) {
                if (w[i].equals("select")) {
                    i++;
                    for (; i < w.length && w[i].matches("[1-9]\\+?"); i++) {
                        int n = w[i].charAt(0) - '0';
                        if (w[i].endsWith("+")) {
                            from = n;
                        } else {
                            select.add(n);
                        }
                    }
                } else if (w[i].equals("keyword") && i + 2 < w.length && w[i + 1].matches("[1-9]")) {
                    int arg = w[i + 1].charAt(0) - '0';
                    Set<String> values = new TreeSet<>();
                    for (i += 2; i < w.length && !w[i].equals("select") && !w[i].equals("keyword"); i++) {
                        values.add(w[i].toUpperCase(Locale.ROOT));
                    }
                    keywords.put(arg, Set.copyOf(values));
                } else {
                    throw new IllegalStateException("functions.txt line " + line);
                }
            }
            m.put(name, new Arguments(Set.copyOf(select), from, Map.copyOf(keywords)));
        }
        return new Functions(m);
    }

    private static Functions load() {
        try (InputStream in = Functions.class.getResourceAsStream("/docsan/sml/functions.txt")) {
            if (in == null) {
                throw new IllegalStateException("docsan/sml/functions.txt missing");
            }
            return parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

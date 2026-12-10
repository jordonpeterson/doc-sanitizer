package docsan.rules;

import docsan.scramble.DateShift;
import docsan.scramble.Idents;

import javax.xml.namespace.QName;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Reads rule files into a {@link RuleSet} (PLAN.md 2.2, 3i). Rule files live in {@code docsan/rules/<name>.rules};
 * every set starts with {@code xml.rules} (the XML namespace) and {@code mc.rules} (markup compatibility, ECMA-376
 * Part 3), then the files asked for, in order.
 *
 * <h2>The rule-file format, version 1 (frozen before M3-5)</h2>
 *
 * UTF-8, one statement per line, words separated by spaces or tabs. {@code #} starts a comment that runs to the end of
 * the line; blank lines are ignored. Every rule must cite the specification that gives the value its shape, in a
 * comment above it or above its group.
 *
 * <pre>
 * format 1                              first statement of every file
 * ns PREFIX URI                         binds PREFIX for the rest of this file only; never matched against the
 *                                       prefixes a document uses (rules match expanded names)
 * vocab NAME VALUE...                   a vocabulary for KEEP_ENUM; more lines with the same NAME in the same file
 *                                       add values; a vocabulary is visible to the files loaded after it
 * element ELEMENT [KIND ARG...]         declares ELEMENT known; KIND, if given, is the kind of its text. Without a
 *                                       KIND, text that is not whitespace is markup with no rule (D6)
 * attr ELEMENT|* ATTRIBUTE KIND ARG...  the kind of ATTRIBUTE on ELEMENT, or on every element ('*'); ELEMENT must
 *                                       be declared by an earlier 'element' line
 * pi TARGET KIND ARG...                 the kind of the data of processing instructions with TARGET
 * </pre>
 *
 * ELEMENT is {@code p:local}, {@code local} (no namespace), or {@code PARENT/CHILD} with both parts in that form: the
 * declaration holds only for CHILD directly inside PARENT and wins over a plain declaration of CHILD. ATTRIBUTE is
 * {@code p:local}, or {@code local} for an attribute in no namespace (unprefixed attributes, as XML has it).
 *
 * <p>Kinds and their arguments:
 * <pre>
 * TEXT, NUMBER_DATA                        none
 * URL [ppaction]                           ppaction (added in M5-2): a PresentationML hyperlink action, a
 *                                          ppaction:// URI whose verb and parameter names are kept when [MS-OI29500]
 *                                          lists them and whose parameter values are scrambled (docsan.url.PpAction)
 * NAME [SCOPE]                             names of one scope are unique per document; default scope 'name'
 * DATE [iso|serial1900|serial1904]         default iso
 * IDENT hex|guid|decimal|alnum|hex31|int32|uint32|model [VOCAB|list|MIN..MAX]
 *                                          the identifier's shape (hex31, int32: added in M3-6, bounded; uint32:
 *                                          added in M5-2, an unsigned 32-bit random id, a leading '+' dropped;
 *                                          model: added in M5-3, a diagram model id, a GUID or an int32); VOCAB
 *                                          (added in review M4-5-a): values kept as they are, compared without
 *                                          case (the extension URIs Office wires extensions by); any other value
 *                                          is regenerated in the shape; list (added in M5-2; a word, never a
 *                                          vocabulary's name): a whitespace-separated list of such identifiers,
 *                                          each regenerated alike, the whitespace kept; MIN..MAX (added in
 *                                          review H-1a, uint32 only): a number within the range is kept (its
 *                                          leading '+' and zeros dropped first), any other is regenerated as
 *                                          uint32, so small counters stay and long ones map alike everywhere
 * KEEP_ENUM VOCAB [list|fragment]         'list': a whitespace-separated list of values; 'fragment' (added in
 *                                          M4-1): '#' followed by a value (a vocabulary cannot hold '#')
 * KEEP_INT MIN..MAX [hex4|list|sig5|VOCAB] both bounds required: the range of the schema's type (review M3-3-a);
 *                                          hex4 (added in M3-8): the value is written as exactly four hexadecimal
 *                                          digits (w:ST_ShortHexNumber), its number within the range; VOCAB (added
 *                                          in M5-1): a vocabulary of the words a union of an integer type and an
 *                                          enumeration admits beside its numbers (p:ST_TLTime's 'indefinite'),
 *                                          kept when the value is exactly one of them; list (added in M5-3; a
 *                                          word, never a vocabulary's name): a whitespace-separated list of
 *                                          integers, each within the range (dgm:ST_Ints, dgm:ST_UnsignedInts);
 *                                          sig5 (added in review H-1b round 1; a word, never a vocabulary's name):
 *                                          an integer within the range with at most five significant digits
 *                                          (Keep.significant), for a slot of a wide numeric type whose values the
 *                                          application writes as a few digits and zeros (angles in 60000ths of a
 *                                          degree, EMU, percentages in 1000ths); a longer one is scrambled
 * KEEP_MEASURE [chars|inches|small|tint|VOCAB]
 *                                          small, tint (added in review H-1c round 1): a small layout number (at
 *                                          most 2 integer and 4 fraction digits, Keep.smallNumber), a colour tint
 *                                          (-1 to 1, at most 5 significant digits, Keep.tint);
 *                                          chars (added in M4-1): a SpreadsheetML column width, 0 to 255 with up
 *                                          to ten decimals (Keep.columnWidth); inches (added in review M4-5-a): a
 *                                          page margin in inches, below 100 with up to 17 decimals
 *                                          (Keep.inches; LibreOffice writes 14); VOCAB (added in M5-3): words a
 *                                          union of a number type and an enumeration admits beside its numbers
 *                                          (dgm:ST_ParameterVal; xsd:double's NaN, INF, -INF), kept when the value
 *                                          is exactly one of them; short (added in M5-3, review M5-3-a F1), before a
 *                                          VOCAB or alone: only a short number (Keep.shortNumber: at most 6 integer,
 *                                          6 fraction and 6 significant digits), for a layout number of an
 *                                          unbounded type; a longer one is scrambled
 * KEEP_BOOL, KEEP_COLOR,                   none
 * KEEP_LANG, KEEP_FONT
 * KEEP_REF rel|cell|cells|index|spid    spid (added in M4-4): a VML shape id in Office's form (Keep.vmlShapeId)
 * KEEP_NS uri|prefixes|qnames
 * PATH, FORMULA, FIELD, NUMFMT,            any words: kept in Rule.args for the item that builds the kind; until
 * HEADER_FOOTER, BASE64, XPATH,            then a value of the kind ends the run with exit 70. Arguments in use:
 * PREFIX_MAP, STYLE_ID, VML_STYLE          FORMULA dml-guide name|formula|coordinate|angle (DrawingML shape guides,
 *                                          built by docsan.ooxml.common.ShapeGuides, M3-5); VML_STYLE
 *                                          style|numbers|path|formula (built by docsan.ooxml.common.VmlStyle, M3-5);
 *                                          STYLE_ID id|name (built by docsan.ooxml.wml.StyleIds, M3-6) and
 *                                          STYLE_ID cell-style|table-style (SpreadsheetML style names, built by
 *                                          docsan.ooxml.sml.StyleNames, M4-1); NUMFMT
 *                                          wml-level (built by docsan.ooxml.wml.LevelText, M3-6); FIELD without an
 *                                          argument (field instructions) and FIELD picture (date and numeric
 *                                          pictures), XPATH and PREFIX_MAP without arguments (built in
 *                                          docsan.ooxml.wml, M3-8). Without arguments in sml.rules (M4-1, not
 *                                          built yet): FORMULA (M4-2), NUMFMT and HEADER_FOOTER (M4-3), and PATH,
 *                                          XPATH, PREFIX_MAP, BASE64 (plugged for Word parts only, or not built).
 *                                          A rewriter is plugged per kind and first argument (ValueRewriter.plug)
 * </pre>
 *
 * A duplicate declaration or rule (across all files of a set), an unknown kind or argument, an undeclared prefix or
 * vocabulary is an error: {@link RuleFileException}, which ends a run with exit 70. Unit tests load every rule file.
 */
public final class RuleLoader {
    /** The files every set starts with. */
    public static final List<String> BASE = List.of("xml", "mc");

    private static final String FORMAT = "1";
    private static final Pattern NCNAME = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}._\\-\\p{M}]*");
    private static final Pattern RANGE = Pattern.compile("(-?\\d{1,18})?\\.\\.(-?\\d{1,18})?");
    private static final Map<List<String>, RuleSet> CACHE = new ConcurrentHashMap<>();

    /** A rule file that does not follow the format: names the file and line, never input. */
    public static final class RuleFileException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        RuleFileException(String file, int line, String what) {
            super(file + ":" + line + ": " + what);
        }
    }

    private RuleLoader() {
    }

    /** The rule set of {@link #BASE} plus {@code names} (resources {@code docsan/rules/<name>.rules}), cached. */
    public static RuleSet load(String... names) {
        List<String> all = new ArrayList<>(BASE);
        for (String n : names) {
            if (!all.contains(n)) {
                all.add(n);
            }
        }
        return CACHE.computeIfAbsent(List.copyOf(all), RuleLoader::loadResources);
    }

    private static RuleSet loadResources(List<String> names) {
        Builder b = new Builder();
        for (String n : names) {
            String path = "/docsan/rules/" + n + ".rules";
            try (InputStream in = RuleLoader.class.getResourceAsStream(path)) {
                if (in == null) {
                    throw new RuleFileException(n, 0, "no such rule file");
                }
                b.read(n, new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return b.build();
    }

    /** A rule set from rule texts given as (name, text) pairs, in order, without the base files (for tests). */
    public static RuleSet parse(String... nameAndText) {
        if (nameAndText.length % 2 != 0) {
            throw new IllegalArgumentException("name and text pairs");
        }
        Builder b = new Builder();
        for (int i = 0; i < nameAndText.length; i += 2) {
            try {
                b.read(nameAndText[i], new StringReader(nameAndText[i + 1]));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return b.build();
    }

    /** The base files plus rule texts given as (name, text) pairs (for tests of rules over real namespaces). */
    public static RuleSet withBase(String... nameAndText) {
        Builder b = new Builder();
        try {
            for (String n : BASE) {
                try (InputStream in = RuleLoader.class.getResourceAsStream("/docsan/rules/" + n + ".rules")) {
                    b.read(n, new InputStreamReader(in, StandardCharsets.UTF_8));
                }
            }
            for (int i = 0; i < nameAndText.length; i += 2) {
                b.read(nameAndText[i], new StringReader(nameAndText[i + 1]));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return b.build();
    }

    private static final class Builder {
        private final Map<QName, RuleSet.Element> elements = new HashMap<>();
        private final Map<RuleSet.Pair, RuleSet.Element> qualified = new HashMap<>();
        private final Map<QName, Rule> global = new HashMap<>();
        private final Map<String, Rule> instructions = new HashMap<>();
        private final Map<String, Set<String>> vocabs = new HashMap<>();
        private final Map<String, String> vocabFile = new HashMap<>();
        private final List<String> files = new ArrayList<>();

        void read(String file, Reader reader) throws IOException {
            files.add(file);
            Map<String, String> prefixes = new HashMap<>();
            BufferedReader r = new BufferedReader(reader);
            int no = 0;
            boolean formatSeen = false;
            for (String line; (line = r.readLine()) != null; ) {
                no++;
                int hash = line.indexOf('#');
                String s = (hash >= 0 ? line.substring(0, hash) : line).strip();
                if (s.isEmpty()) {
                    continue;
                }
                String[] w = s.split("[ \t]+");
                if (!formatSeen) {
                    if (w.length != 2 || !w[0].equals("format") || !w[1].equals(FORMAT)) {
                        throw new RuleFileException(file, no, "first statement must be 'format " + FORMAT + "'");
                    }
                    formatSeen = true;
                    continue;
                }
                switch (w[0]) {
                    case "ns" -> {
                        if (w.length != 3 || !NCNAME.matcher(w[1]).matches() || w[1].contains(".")) {
                            throw new RuleFileException(file, no, "ns PREFIX URI");
                        }
                        if (prefixes.putIfAbsent(w[1], w[2]) != null) {
                            throw new RuleFileException(file, no, "prefix bound twice");
                        }
                    }
                    case "vocab" -> {
                        if (w.length < 3) {
                            throw new RuleFileException(file, no, "vocab NAME VALUE...");
                        }
                        String owner = vocabFile.putIfAbsent(w[1], file);
                        if (owner != null && !owner.equals(file)) {
                            throw new RuleFileException(file, no, "vocabulary defined in another file");
                        }
                        Set<String> v = vocabs.computeIfAbsent(w[1], k -> new LinkedHashSet<>());
                        for (int i = 2; i < w.length; i++) {
                            if (!v.add(w[i])) {
                                throw new RuleFileException(file, no, "value listed twice");
                            }
                        }
                    }
                    case "element" -> {
                        RuleSet.Element e = new RuleSet.Element();
                        if (w.length > 2) {
                            e.text = rule(file, no, Arrays.copyOfRange(w, 2, w.length));
                        } else if (w.length != 2) {
                            throw new RuleFileException(file, no, "element ELEMENT [KIND ARG...]");
                        }
                        String[] parts = w[1].split("/", -1);
                        if (parts.length == 1) {
                            if (elements.putIfAbsent(qname(file, no, parts[0], prefixes), e) != null) {
                                throw new RuleFileException(file, no, "element declared twice");
                            }
                        } else if (parts.length == 2) {
                            RuleSet.Pair p = new RuleSet.Pair(qname(file, no, parts[0], prefixes),
                                    qname(file, no, parts[1], prefixes));
                            if (qualified.putIfAbsent(p, e) != null) {
                                throw new RuleFileException(file, no, "element declared twice");
                            }
                        } else {
                            throw new RuleFileException(file, no, "at most one parent");
                        }
                    }
                    case "attr" -> {
                        if (w.length < 4) {
                            throw new RuleFileException(file, no, "attr ELEMENT|* ATTRIBUTE KIND ARG...");
                        }
                        QName attr = qname(file, no, w[2], prefixes);
                        Rule rule = rule(file, no, Arrays.copyOfRange(w, 3, w.length));
                        Map<QName, Rule> target;
                        if (w[1].equals("*")) {
                            target = global;
                        } else {
                            String[] parts = w[1].split("/", -1);
                            RuleSet.Element e;
                            if (parts.length == 1) {
                                e = elements.get(qname(file, no, parts[0], prefixes));
                            } else if (parts.length == 2) {
                                e = qualified.get(new RuleSet.Pair(qname(file, no, parts[0], prefixes),
                                        qname(file, no, parts[1], prefixes)));
                            } else {
                                throw new RuleFileException(file, no, "at most one parent");
                            }
                            if (e == null) {
                                throw new RuleFileException(file, no, "element not declared before its attributes");
                            }
                            target = e.attrs;
                        }
                        if (target.putIfAbsent(attr, rule) != null) {
                            throw new RuleFileException(file, no, "attribute rule given twice");
                        }
                    }
                    case "pi" -> {
                        if (w.length < 3 || !NCNAME.matcher(w[1]).matches()) {
                            throw new RuleFileException(file, no, "pi TARGET KIND ARG...");
                        }
                        Rule rule = rule(file, no, Arrays.copyOfRange(w, 2, w.length));
                        if (instructions.putIfAbsent(w[1], rule) != null) {
                            throw new RuleFileException(file, no, "instruction rule given twice");
                        }
                    }
                    default -> throw new RuleFileException(file, no, "unknown statement");
                }
            }
            if (!formatSeen) {
                throw new RuleFileException(file, no, "empty rule file");
            }
        }

        private static QName qname(String file, int no, String s, Map<String, String> prefixes) {
            int colon = s.indexOf(':');
            String prefix = colon < 0 ? "" : s.substring(0, colon);
            String local = s.substring(colon + 1);
            if (!NCNAME.matcher(local).matches() || colon >= 0 && !NCNAME.matcher(prefix).matches()) {
                throw new RuleFileException(file, no, "not a name");
            }
            if (prefix.isEmpty()) {
                return new QName("", local);
            }
            String uri = prefixes.get(prefix);
            if (uri == null) {
                throw new RuleFileException(file, no, "prefix not bound in this file");
            }
            return new QName(uri, local);
        }

        private Rule rule(String file, int no, String[] w) {
            Kind kind;
            try {
                kind = Kind.valueOf(w[0]);
            } catch (IllegalArgumentException e) {
                throw new RuleFileException(file, no, "unknown kind");
            }
            List<String> args = List.of(Arrays.copyOfRange(w, 1, w.length));
            if (!kind.built()) {
                return new Rule(kind, null, false, null, null, null, null, null, null, null, args);
            }
            Set<String> vocab = null;
            boolean list = false;
            Long min = null;
            Long max = null;
            Idents.Shape shape = null;
            DateShift.Form form = null;
            String scope = null;
            Rule.Ref ref = null;
            Rule.Ns ns = null;
            switch (kind) {
                case TEXT, NUMBER_DATA, KEEP_BOOL, KEEP_COLOR, KEEP_LANG, KEEP_FONT ->
                        arity(file, no, args, 0, 0);
                case URL -> {
                    arity(file, no, args, 0, 1);   // added in M5-2: URL ppaction
                    if (args.size() == 1 && !args.get(0).equals("ppaction")) {
                        throw new RuleFileException(file, no, "URL [ppaction]");
                    }
                }
                case KEEP_MEASURE -> {
                    arity(file, no, args, 0, 2);
                    // added in M5-3 (review M5-3-a F1): 'short' first keeps only short numbers
                    boolean isShort = !args.isEmpty() && args.get(0).equals("short");
                    int rest = isShort ? 1 : 0;
                    String usage = "KEEP_MEASURE [chars|inches|small|tint|[short] [VOCAB]]";
                    if (args.size() - rest > 1) {
                        throw new RuleFileException(file, no, usage);
                    }
                    if (args.size() - rest == 1) {
                        String a = args.get(rest);
                        if (a.equals("chars") || a.equals("inches") || a.equals("small") || a.equals("tint")) {
                            if (isShort) {
                                throw new RuleFileException(file, no, usage);
                            }
                        } else {
                            vocab = vocabs.get(a);   // added in M5-3: words a union type admits beside numbers
                            if (vocab == null) {
                                throw new RuleFileException(file, no, usage);
                            }
                        }
                    }
                }
                case NAME -> {
                    arity(file, no, args, 0, 1);
                    scope = args.isEmpty() ? "name" : args.get(0);
                }
                case DATE -> {
                    arity(file, no, args, 0, 1);
                    String f = args.isEmpty() ? "iso" : args.get(0);
                    form = switch (f) {
                        case "iso" -> DateShift.Form.ISO;
                        case "serial1900" -> DateShift.Form.SERIAL_1900;
                        case "serial1904" -> DateShift.Form.SERIAL_1904;
                        default -> throw new RuleFileException(file, no, "DATE iso|serial1900|serial1904");
                    };
                }
                case IDENT -> {
                    arity(file, no, args, 1, 2);
                    var bounds = args.size() == 2 ? RANGE.matcher(args.get(1)) : null;
                    if (args.size() == 2 && args.get(1).equals("list")) {
                        list = true;   // added in M5-2: a whitespace-separated list of identifiers
                    } else if (bounds != null && bounds.matches()) {
                        // added in review H-1a: IDENT uint32 MIN..MAX keeps a canonical integer within the range
                        if (!args.get(0).equals("uint32") || bounds.group(1) == null || bounds.group(2) == null
                                || Long.parseLong(bounds.group(1)) < 0
                                || Long.parseLong(bounds.group(1)) > Long.parseLong(bounds.group(2))) {
                            throw new RuleFileException(file, no, "IDENT uint32 MIN..MAX (both bounds, 0 or more)");
                        }
                        min = Long.valueOf(bounds.group(1));
                        max = Long.valueOf(bounds.group(2));
                    } else if (args.size() == 2) {
                        vocab = vocabs.get(args.get(1));
                        if (vocab == null) {
                            throw new RuleFileException(file, no, "vocabulary not defined before its use");
                        }
                    }
                    try {
                        shape = Idents.Shape.valueOf(args.get(0).toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        throw new RuleFileException(file, no, "IDENT hex|guid|decimal|alnum|hex31|int32|uint32|model");
                    }
                    if (!args.get(0).equals(args.get(0).toLowerCase(Locale.ROOT))) {
                        throw new RuleFileException(file, no, "IDENT hex|guid|decimal|alnum|hex31|int32|uint32|model");
                    }
                }
                case KEEP_ENUM -> {
                    arity(file, no, args, 1, 2);
                    vocab = vocabs.get(args.get(0));
                    if (vocab == null) {
                        throw new RuleFileException(file, no, "vocabulary not defined before its use");
                    }
                    if (args.size() == 2) {
                        if (!args.get(1).equals("list") && !args.get(1).equals("fragment")) {
                            throw new RuleFileException(file, no, "KEEP_ENUM VOCAB [list|fragment]");
                        }
                        list = args.get(1).equals("list");
                    }
                }
                case KEEP_INT -> {
                    arity(file, no, args, 1, 2);
                    if (args.size() == 2 && args.get(1).equals("list")) {
                        list = true;   // added in M5-3: a whitespace-separated list of integers
                    } else if (args.size() == 2 && !args.get(1).equals("hex4") && !args.get(1).equals("sig5")) {
                        vocab = vocabs.get(args.get(1));   // added in M5-1: words a union type admits beside numbers
                        if (vocab == null) {
                            throw new RuleFileException(file, no, "KEEP_INT MIN..MAX [hex4|list|sig5|VOCAB]");
                        }
                    }
                    var m = RANGE.matcher(args.get(0));
                    if (!m.matches() || m.group(1) == null || m.group(2) == null) {
                        throw new RuleFileException(file, no, "KEEP_INT MIN..MAX (both bounds, from the schema)");
                    }
                    min = Long.valueOf(m.group(1));
                    max = Long.valueOf(m.group(2));
                    if (min > max) {
                        throw new RuleFileException(file, no, "empty range");
                    }
                }
                case KEEP_REF -> {
                    arity(file, no, args, 1, 1);
                    ref = switch (args.get(0)) {
                        case "rel" -> Rule.Ref.REL;
                        case "cell" -> Rule.Ref.CELL;
                        case "cells" -> Rule.Ref.CELLS;
                        case "index" -> Rule.Ref.INDEX;
                        case "spid" -> Rule.Ref.SPID;
                        default -> throw new RuleFileException(file, no, "KEEP_REF rel|cell|cells|index|spid");
                    };
                }
                case KEEP_NS -> {
                    arity(file, no, args, 1, 1);
                    ns = switch (args.get(0)) {
                        case "uri" -> Rule.Ns.URI;
                        case "prefixes" -> Rule.Ns.PREFIXES;
                        case "qnames" -> Rule.Ns.QNAMES;
                        default -> throw new RuleFileException(file, no, "KEEP_NS uri|prefixes|qnames");
                    };
                }
                default -> throw new RuleFileException(file, no, "kind without a parser");
            }
            return new Rule(kind, vocab, list, min, max, shape, form, scope, ref, ns, args);
        }

        private static void arity(String file, int no, List<String> args, int min, int max) {
            if (args.size() < min || args.size() > max) {
                throw new RuleFileException(file, no, "wrong number of arguments");
            }
        }

        RuleSet build() {
            return new RuleSet(elements, qualified, global, instructions, files);
        }
    }
}

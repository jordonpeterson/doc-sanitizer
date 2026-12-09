package docsan.html;

import docsan.rules.Keep;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which HTML elements and attributes the tool accepts and what an attribute's value is (PLAN.md 3d "Attributes";
 * work item M6-1). A table, read from {@code docsan/html/attrs.rules}, keyed by element and attribute name.
 *
 * <p>Default-deny: an element or attribute name the table does not list cannot be rewritten (F4 keeps names) and is
 * refused by the caller with exit 6; an attribute value of no class is never kept. The kept classes ({@code ENUM},
 * {@code BOOL}, {@code INT}, {@code MEASURE}, {@code LANG}, {@code CHARSET}, {@code NUMLIST}) keep a value only when it
 * passes the class's own validator; anything else is scrambled as text. {@code TEXT} and {@code NAME} scramble. The
 * classes of M6-2 ({@code URL}, {@code URLS}, {@code SRCSET}, {@code SCRIPT}, {@code DOCUMENT}, {@code ENUMS}) have
 * their own rewriting in {@link HtmlRewriter} and {@link HtmlUrls}. The classes of later items ({@link Cls#built}
 * false) are never mapped to {@code TEXT}: the caller ends the run with exit 70.
 */
public final class AttrPolicy {
    /** The class of an attribute's value. */
    public enum Cls {
        TEXT(true), ENUM(true), BOOL(true), INT(true), MEASURE(true), LANG(true), CHARSET(true), META_CONTENT(true),
        /** M6-2: built. */
        URL(true), NAME(true),
        /** M6-3: a declaration list, rewritten by {@link docsan.css.CssRewriter#declarations}. */
        STYLE(true),
        /** M6-2: built. */
        SCRIPT(true), DOCUMENT(true),
        /** M6-3: a namespace URI: kept when it is one of the closed list, else a URL placeholder. */
        NAMESPACE(true),
        /** M6-2: a list of tokens, each kept when in the vocabulary. */
        ENUMS(true),
        /** M6-2: URLs separated by white space. */
        URLS(true),
        /** M6-2: an image candidate list. */
        SRCSET(true),
        /** M6-2: numbers separated by commas or white space (image-map coordinates). */
        NUMLIST(true),
        /** M6-3: the value of a CSS property (an SVG or MathML presentation attribute), by {@link docsan.css.CssRewriter#value}. */
        CSSVALUE(true),
        /** M6-3: SVG path data ({@code d}): commands kept, numbers by the CSS number rule. */
        PATH(true),
        /** M6-3: a list of numbers ({@code points}, {@code values}, {@code keyTimes}, ...). */
        NUMBERS(true),
        /** Not an attribute class: what a {@code data:} URL ends the run with until M6-4 builds it. */
        DATA_URI(false),
        /** VML base64 data ({@code o:gfxdata}, {@code o:ink/@i}; review M6-3-a F2): not built, exit 70. */
        BASE64(false),
        /** The text of a spreadsheet formula element in VML client data ({@code x:Fmla*}): not built in HTML, exit 70. */
        FORMULA(false),
        /** The text of {@code o:FieldCodes}: not built in HTML, exit 70. */
        FIELD(false),
        /** Review M6-3-b F4: an SVG transform list ({@code transform}, {@code gradientTransform}, {@code patternTransform}). */
        TRANSFORM(true);

        private final boolean built;

        Cls(boolean built) {
            this.built = built;
        }

        /** False for the classes the later items (M6-3, M6-4) build. */
        public boolean built() {
            return built;
        }
    }

    /** What the table says about one attribute. {@code vocab} is for ENUM; {@code min..max} for INT. */
    public record Rule(Cls cls, String vocab, long min, long max) {
    }

    private static final Pattern MEASURE = Pattern.compile("(?:0|[1-9][0-9]{0,3})(?:px|%)?");
    private static final Pattern CONTENT_TYPE = Pattern.compile("text/html;\\s*charset=([A-Za-z0-9_.:-]+)",
            Pattern.CASE_INSENSITIVE);

    private static volatile AttrPolicy standard;

    private final Set<String> elements = new HashSet<>();
    private final Set<String> office = new HashSet<>();
    /** Office elements accepted anywhere ({@code o:p}, the {@code officebody} lines), lower case with the prefix. */
    private final Set<String> officeBody = new HashSet<>();
    /**
     * The elements of {@code docsan/rules/vml.rules} (VML and the Office, Excel, Word and PowerPoint extensions), accepted
     * only inside a conditional comment, where Office writes them (review M6-3-b, judgement 7).
     */
    private final Set<String> vml = new HashSet<>();
    /** VML elements whose text is a kind HTML does not build ({@code x:Fmla*}: FORMULA, {@code o:FieldCodes}: FIELD). */
    private final Map<String, Cls> officeContent = new HashMap<>();
    /** Attribute name (lower case, with prefix) to class, for the attributes of every Office element. */
    private final Map<String, Cls> officeAttrs = new HashMap<>();
    /** Every attribute name some table knows, for attribute selectors in CSS. */
    private final Set<String> known = new HashSet<>();
    private final Map<String, Set<String>> vocabs = new HashMap<>();
    /** Exact rules by "element|name"; element {@code *} for any. */
    private final Map<String, Rule> exact = new HashMap<>();
    /** Prefix rules ("data-", "on", ...) by element, then in file order. */
    private final List<Prefix> prefixes = new ArrayList<>();

    private record Prefix(String element, String prefix, Rule rule) {
    }

    private AttrPolicy() {
    }

    /** The table of {@code docsan/html/attrs.rules}, read once. */
    public static AttrPolicy standard() {
        AttrPolicy p = standard;
        if (p == null) {
            synchronized (AttrPolicy.class) {
                p = standard;
                if (p == null) {
                    p = read();
                    standard = p;
                }
            }
        }
        return p;
    }

    private static AttrPolicy read() {
        AttrPolicy p = new AttrPolicy();
        try (InputStream in = AttrPolicy.class.getResourceAsStream("/docsan/html/attrs.rules")) {
            if (in == null) {
                throw new IllegalStateException("attrs.rules missing");
            }
            String[] lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            boolean format = false;
            for (String raw : lines) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] w = line.split("[ \t]+");
                switch (w[0]) {
                    case "format" -> format = w.length == 2 && w[1].equals("1");
                    case "element" -> {
                        for (int i = 1; i < w.length; i++) {
                            p.elements.add(key(w[i].toLowerCase(Locale.ROOT)));
                        }
                    }
                    case "office" -> {
                        for (int i = 1; i < w.length; i++) {
                            p.office.add(w[i].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "officebody" -> {
                        for (int i = 1; i < w.length; i++) {
                            p.officeBody.add(w[i].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "officeattr" -> {
                        for (int i = 2; i < w.length; i++) {
                            p.officeAttrs.merge(w[i].toLowerCase(Locale.ROOT), Cls.valueOf(w[1]), AttrPolicy::stronger);
                        }
                    }
                    case "vocab" -> {
                        Set<String> v = p.vocabs.computeIfAbsent(w[1], k -> new HashSet<>());
                        for (int i = 2; i < w.length; i++) {
                            v.add(w[i].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "attr" -> p.attr(w);
                    case "names" -> {
                        for (int i = 2; i < w.length; i++) {
                            p.attr(new String[] {"attr", "*", w[i], w[1]});
                        }
                    }
                    default -> throw new IllegalStateException("attrs.rules: unknown line " + w[0]);
                }
            }
            if (!format) {
                throw new IllegalStateException("attrs.rules: no format line");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        p.readVml();
        return p;
    }

    /**
     * The elements and attribute names of the shared VML rule file ({@code docsan/rules/vml.rules}: ISO/IEC 29500-4
     * VML and the Office drawing extensions): every element is accepted anywhere, and an attribute name is a text
     * attribute, except {@code style} (a declaration list) and the URL-valued ones.
     */
    private void readVml() {
        try (InputStream in = AttrPolicy.class.getResourceAsStream("/docsan/rules/vml.rules")) {
            if (in == null) {
                throw new IllegalStateException("vml.rules missing");
            }
            for (String raw : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String line = raw.strip();
                int hash = line.indexOf('#');
                if (hash >= 0) {
                    line = line.substring(0, hash).strip();
                }
                String[] w = line.split("[ \t]+");
                if (w.length >= 2 && w[0].equals("element") && w[1].indexOf(':') > 0) {
                    String el = w[1].toLowerCase(Locale.ROOT);
                    vml.add(el);
                    if (w.length >= 3 && (w[2].equals("FORMULA") || w[2].equals("FIELD"))) {
                        officeContent.put(el, Cls.valueOf(w[2]));
                    }
                } else if (w.length >= 4 && w[0].equals("attr") && w[1].indexOf(':') > 0) {
                    Cls c = w[3].equals("VML_STYLE") && w.length > 4 && w[4].equals("style") ? Cls.STYLE
                            : w[3].equals("URL") ? Cls.URL : w[3].equals("BASE64") ? Cls.BASE64 : Cls.TEXT;
                    officeAttrs.merge(w[2].toLowerCase(Locale.ROOT), c, AttrPolicy::stronger);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Of two classes one attribute name has on different VML elements, the one that keeps less: not built, style, URL, text. */
    private static Cls stronger(Cls a, Cls b) {
        int ra = !a.built() ? 3 : a == Cls.STYLE ? 2 : a == Cls.URL ? 1 : 0;
        int rb = !b.built() ? 3 : b == Cls.STYLE ? 2 : b == Cls.URL ? 1 : 0;
        return ra >= rb ? a : b;
    }

    /** The internal key of an element named in a table: foreign names carry their namespace, which no tag name can. */
    private static String key(String el) {
        if (el.startsWith("svg:")) {
            return "svg\u0000" + el.substring(4);
        }
        if (el.startsWith("math:")) {
            return "math\u0000" + el.substring(5);
        }
        return el;
    }

    private void attr(String[] w) {
        if (w.length < 4) {
            throw new IllegalStateException("attrs.rules: short attr line");
        }
        Cls cls = Cls.valueOf(w[3]);
        String vocab = null;
        long min = 0;
        long max = 0;
        switch (cls) {
            case ENUM, ENUMS -> {
                vocab = w[4];
                if (!vocabs.containsKey(vocab)) {
                    throw new IllegalStateException("attrs.rules: no vocabulary " + vocab);
                }
            }
            case INT -> {
                String[] r = w[4].split("\\.\\.");
                min = Long.parseLong(r[0]);
                max = Long.parseLong(r[1]);
            }
            default -> {
            }
        }
        Rule rule = new Rule(cls, vocab, min, max);
        String name = w[2].toLowerCase(Locale.ROOT);
        for (String e : w[1].split(",")) {
            String el = key(e.toLowerCase(Locale.ROOT));
            if (!name.endsWith("*")) {
                known.add(name);
            }
            if (name.endsWith("*")) {
                prefixes.add(new Prefix(el, name.substring(0, name.length() - 1), rule));
            } else if (exact.put(el + "|" + name, rule) != null) {
                throw new IllegalStateException("attrs.rules: duplicate " + el + " " + name);
            }
        }
    }

    /** Whether {@code lowerName} is an HTML element the tool accepts. */
    public boolean element(String lowerName) {
        return lowerName.indexOf('\0') < 0 && elements.contains(lowerName);
    }

    /** Whether {@code lowerName} is an element of foreign content in namespace {@code ns} (HTML: {@link #element}). */
    public boolean element(HtmlTokenizer.Ns ns, String lowerName) {
        return switch (ns) {
            case HTML -> element(lowerName);
            case SVG -> elements.contains("svg\u0000" + lowerName);
            case MATH -> elements.contains("math\u0000" + lowerName);
        };
    }

    /**
     * Whether {@code lowerName} is an Office element admitted here: {@code o:p} anywhere (Word writes it in every
     * paragraph of the body); with {@code inComment} (inside a conditional comment), the document-property and settings
     * islands and the VML and Office drawing elements, which Word, Excel and PowerPoint write only inside
     * {@code <!--[if gte mso 9]>} and {@code <!--[if gte vml 1]>}.
     */
    public boolean officeElement(String lowerName, boolean inComment) {
        return officeBody.contains(lowerName) || inComment && (office.contains(lowerName) || vml.contains(lowerName));
    }

    /** The kind of the text of Office element {@code lowerName} when it is one HTML does not build, else null. */
    public Cls officeContent(String lowerName) {
        return officeContent.get(lowerName);
    }

    /** The class of attribute {@code lowerName} of an Office element, or null when no table lists it. */
    public Cls officeRule(String lowerName) {
        Cls c = officeAttrs.get(lowerName);
        if (c != null) {
            return c;
        }
        if (lowerName.equals("id") || lowerName.equals("class")) {
            return Cls.NAME;
        }
        if (lowerName.equals("style")) {
            return Cls.STYLE;
        }
        if (lowerName.equals("xmlns") || lowerName.startsWith("xmlns:")) {
            return Cls.NAMESPACE;
        }
        return null;
    }

    /** Whether some table lists an attribute of this name (not {@code data-*}): CSS attribute selectors keep these. */
    public boolean attributeKnown(String lowerName) {
        return known.contains(lowerName) || officeAttrs.containsKey(lowerName);
    }

    /** Whether {@code lowerName} is an element of any namespace the tables list: type selectors keep these. */
    public boolean elementKnown(String lowerName) {
        return element(lowerName) || elements.contains("svg\u0000" + lowerName)
                || elements.contains("math\u0000" + lowerName);
    }

    /** The rule of attribute {@code lowerName} of element {@code element} in foreign content {@code ns}. */
    public Rule rule(HtmlTokenizer.Ns ns, String element, String lowerName) {
        if (ns == HtmlTokenizer.Ns.HTML) {
            return rule(element, lowerName);
        }
        String p = ns == HtmlTokenizer.Ns.SVG ? "svg\u0000" : "math\u0000";
        Rule r = exact.get(p + element + "|" + lowerName);
        if (r == null) {
            r = exact.get(p + "*|" + lowerName);
        }
        if (r != null) {
            return r;
        }
        for (String el : new String[] {p + element, p + "*"}) {
            for (Prefix pr : prefixes) {
                if (pr.element().equals(el) && lowerName.startsWith(pr.prefix())) {
                    return pr.rule();
                }
            }
        }
        // The attributes SVG and MathML share with HTML: ids, classes, styles, languages, roles, ARIA, data-*, namespace
        // declarations and the event handlers (all four standards use the same global handlers).
        Rule h = rule("\u0000", lowerName);
        if (h == null) {
            return null;
        }
        boolean shared = switch (lowerName) {
            case "id", "class", "style", "lang", "xml:lang", "role", "tabindex", "nonce", "autofocus", "xmlns" -> true;
            default -> lowerName.startsWith("aria-") || lowerName.startsWith("data-") || lowerName.startsWith("xmlns:")
                    || h.cls() == Cls.SCRIPT;
        };
        return shared ? h : null;
    }

    /** Whether {@code uri} is a namespace URI the {@code vocab xmlns} list names (compared in lower case). */
    public boolean xmlnsKnown(String uri) {
        Set<String> v = vocabs.get("xmlns");
        return v != null && v.contains(uri.toLowerCase(Locale.ROOT));
    }

    /** Whether {@code lowerName} is an Office element accepted inside a conditional comment. */
    public boolean office(String lowerName) {
        return office.contains(lowerName);
    }

    /** The rule of attribute {@code lowerName} of element {@code element} (lower case), or null when none lists it. */
    public Rule rule(String element, String lowerName) {
        Rule r = exact.get(element + "|" + lowerName);
        if (r != null) {
            return r;
        }
        r = exact.get("*|" + lowerName);
        if (r != null) {
            return r;
        }
        for (String el : new String[] {element, "*"}) {
            for (Prefix p : prefixes) {
                if (p.element().equals(el) && lowerName.startsWith(p.prefix())) {
                    return p.rule();
                }
            }
        }
        return null;
    }

    /**
     * Whether a value of a kept class passes the class's validator (so it is kept as written), for attribute
     * {@code name} (lower case). Always false for {@code TEXT} and the classes of later items.
     */
    public boolean keeps(Rule r, String name, String value) {
        return switch (r.cls()) {
            case ENUM -> vocabs.get(r.vocab()).contains(value.toLowerCase(Locale.ROOT));
            case NUMLIST -> numbers(value);
            case BOOL -> value.equalsIgnoreCase(name);
            case INT -> !value.startsWith("+") && !value.startsWith("-") && Keep.integer(value, r.min(), r.max());
            case MEASURE -> MEASURE.matcher(value).matches();
            case LANG -> Keep.bcp47(value);
            case CHARSET -> HtmlEncoding.knownLabel(value);
            default -> false;
        };
    }

    /** Whether {@code token} is in the vocabulary of {@code r} (an ENUMS rule), compared in lower case. */
    public boolean inVocabulary(Rule r, String token) {
        return vocabs.get(r.vocab()).contains(token.toLowerCase(Locale.ROOT));
    }

    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,4}(?:\\.[0-9]{1,2})?");

    /** Numbers of at most 4 digits (2 after a point) separated by commas or white space, at most 32 of them (16 points of a polygon). */
    private static boolean numbers(String value) {
        String[] items = value.strip().split("[,\\s]+");
        if (items.length > 32) {
            return false;
        }
        for (String i : items) {
            if (!NUMBER.matcher(i).matches()) {
                return false;
            }
        }
        return items.length > 0;
    }

    /** The content of {@code meta http-equiv=content-type}: kept when it is {@code text/html; charset=LABEL}. */
    public static boolean contentType(String value) {
        java.util.regex.Matcher m = CONTENT_TYPE.matcher(value);
        return m.matches() && HtmlEncoding.knownLabel(m.group(1));
    }
}

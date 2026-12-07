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
        /** M6-3. */
        STYLE(false),
        /** M6-2: built. */
        SCRIPT(true), DOCUMENT(true),
        /** M6-3. */
        NAMESPACE(false),
        /** M6-2: a list of tokens, each kept when in the vocabulary. */
        ENUMS(true),
        /** M6-2: URLs separated by white space. */
        URLS(true),
        /** M6-2: an image candidate list. */
        SRCSET(true),
        /** M6-2: numbers separated by commas or white space (image-map coordinates). */
        NUMLIST(true),
        /** Not an attribute class: what a {@code data:} URL ends the run with until M6-4 builds it. */
        DATA_URI(false);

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
                            p.elements.add(w[i].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "office" -> {
                        for (int i = 1; i < w.length; i++) {
                            p.office.add(w[i].toLowerCase(Locale.ROOT));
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
        return p;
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
            String el = e.toLowerCase(Locale.ROOT);
            if (name.endsWith("*")) {
                prefixes.add(new Prefix(el, name.substring(0, name.length() - 1), rule));
            } else if (exact.put(el + "|" + name, rule) != null) {
                throw new IllegalStateException("attrs.rules: duplicate " + el + " " + name);
            }
        }
    }

    /** Whether {@code lowerName} is an HTML element the tool accepts. */
    public boolean element(String lowerName) {
        return elements.contains(lowerName);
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

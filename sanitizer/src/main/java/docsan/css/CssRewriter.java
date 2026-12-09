package docsan.css;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.css.CssTokenizer.Type;
import docsan.css.CssTokenizer.Tokens;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.rules.Keep;
import docsan.scramble.Idents;
import docsan.scramble.ScrambleEngine;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rewrites CSS (PLAN.md 3d "Style"; work item M6-3): a style sheet ({@link #stylesheet}), a declaration list such as the
 * value of a {@code style} attribute ({@link #declarations}), or the value of one property ({@link #value}). The text
 * is tokenized losslessly ({@link CssTokenizer}); whitespace, punctuation, braces, the order of everything and the
 * spelling of every kept word stay as written, and every other token is replaced by the one engine's scramble.
 *
 * <p><b>What is kept</b> is a closed list ({@link CssVocabulary}) or a bounded digit count: property and descriptor
 * names, at-rule names, value keywords and named colours, function names, units, pseudo-class and pseudo-element names,
 * media features, the generic font families, the {@code format()} strings of {@code @font-face}, numbers of at most four
 * integer and four fraction digits, and {@code !important}. A CSS escape is decoded <em>before</em> a token is judged,
 * so {@code \72ed} is the word {@code red}; a kept word is written as its decoded spelling when it had an escape.
 *
 * <p><b>What is scrambled</b> is everything else: unknown properties, keywords and functions (so {@code expression()},
 * {@code behavior} and {@code -moz-binding} never survive); class names, ids, type selectors, attribute names and
 * values in selectors (a class or id maps exactly as the same text does in an HTML attribute, so selectors keep
 * matching); strings, comments, URLs ({@code url()}, {@code @import}, {@code @namespace}, through {@link Env#url}); font
 * family names other than the generic families; custom property names and every identifier in their values; counter,
 * keyframe, layer and grid line names; hexadecimal colours; numbers beyond the bound; units that are not on the list.
 * A scrambled identifier is written with an escape only where its characters could not stand in an identifier, and a
 * hexadecimal escape always carries its terminating space.
 *
 * <p>Nesting deeper than {@value #MAX_DEPTH}, or a text longer than {@value #MAX_CHARS} characters, ends the run with
 * exit 8.
 */
public final class CssRewriter {
    /** What the caller (the HTML rewriter) knows. */
    public interface Env {
        /** A URL written in the CSS ({@code url()}, {@code @import}, {@code @namespace}): decoded in, decoded out. */
        String url(String decoded) throws SanitizeException;

        /** A class name or page name ({@code .name}, {@code [class~=name]}): decoded in, decoded out. */
        String className(String decoded);

        /** Whether {@code lower} is an element name a type selector may keep. */
        boolean element(String lower);

        /** Whether {@code lower} is an attribute name an attribute selector may keep. */
        boolean attribute(String lower);

        /** Whether {@code label} is a character encoding label ({@code @charset}). */
        boolean charset(String label);

        /**
         * Whether code point {@code cp} can be written raw in the output (review M6-3-a F3: a legacy charset cannot
         * hold every character an escape decodes to); one that cannot is written as a hexadecimal escape.
         */
        default boolean encodable(int cp) {
            return true;
        }

        /**
         * Whether an element of the document has an attribute of this name (lower case): a {@code data-*} or
         * {@code xmlns:*} name in a selector or {@code attr()} is kept only then (review M6-3-c F1).
         */
        default boolean attributeInDocument(String lower) {
            return false;
        }
    }

    public static final int MAX_DEPTH = 256;
    public static final int MAX_CHARS = 8 << 20;

    private enum Mode { VALUE, CUSTOM, FONT, NAMES, COUNTER, PAGE, LANG, TECH, SYNTAX }

    private enum Strings { TEXT, URL, FORMAT, CHARSET }

    private enum Stop { DECL, PAREN, BRACKET, BRACE, PRELUDE }

    private enum Kind { TOP, MIXED, KEYFRAMES, DECLS }

    private static final Pattern WORD_SECTION = Pattern.compile("WordSection[0-9]{1,3}");
    private static final Pattern NTH_IDENT = Pattern.compile("-?n(?:-[0-9]{1,4})?");
    private static final Pattern NTH_UNIT = Pattern.compile("n(?:-[0-9]{1,4})?");
    private static final Pattern HEX_COLOR = Pattern.compile("[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8}");
    private static final Set<String> NAME_ATTRIBUTES = Set.of("id", "name", "for", "list", "form", "headers", "usemap",
            "slot", "part", "itemref", "popovertarget", "class");
    private static final Set<String> PREFIX_WORDS = Set.of("-webkit-", "-moz-", "-ms-", "-o-", "-khtml-");
    private static final Set<String> SELECTOR_ARGS = Set.of("not", "is", "where", "has", "matches", "any", "host",
            "host-context", "slotted", "cue", "cue-region", "current", "past", "future", "global", "scope");
    private static final Set<String> NTH = Set.of("nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type",
            "nth-col", "nth-last-col");
    private static final Set<String> URL_FUNCTIONS = Set.of("url", "src", "image", "image-set");

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final CssVocabulary vocab;
    private final Env env;
    private final Budget budget;
    private final Set<String> noted = new HashSet<>();

    private CharSequence s;
    private Tokens t;
    private int pos;
    private StringBuilder out;
    private int depth;
    private int ticks;
    private Strings strings = Strings.TEXT;
    /** 0: none; 1: the next identifier is a counter name; 2: it is an attribute name. */
    private int firstIdent;

    public CssRewriter(ScrambleEngine engine, KeptTokens kept, CssVocabulary vocab, Env env, Budget budget) {
        this.engine = engine;
        this.kept = kept;
        this.vocab = vocab;
        this.env = env;
        this.budget = budget;
    }

    // ---- entry points -------------------------------------------------------------------------------------------------

    /** The sanitized text of the style sheet {@code css}. */
    public String stylesheet(CharSequence css) throws SanitizeException {
        begin(css);
        rules(Kind.TOP);
        return finish();
    }

    /** The sanitized text of the declaration list {@code css} (the value of a {@code style} attribute). */
    public String declarations(CharSequence css) throws SanitizeException {
        begin(css);
        rules(Kind.DECLS);
        while (pos < t.size()) {
            copy(pos);                                              // a stray closing brace
            pos++;
            rules(Kind.DECLS);
        }
        return finish();
    }

    /**
     * The sanitized text of {@code css}, the value of the property {@code property} (lower case), as an SVG
     * presentation attribute holds it.
     */
    public String value(CharSequence css, String property) throws SanitizeException {
        begin(css);
        Mode m = modeFor(property);
        values(m, Stop.DECL);
        while (pos < t.size()) {
            copy(pos);                                              // a stray closer or semicolon
            pos++;
            values(m, Stop.DECL);
        }
        return finish();
    }

    private void begin(CharSequence css) throws SanitizeException {
        if (css.length() > MAX_CHARS) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TEXT_SIZE, css.length());
        }
        this.s = css;
        this.t = CssTokenizer.tokenize(css);
        this.pos = 0;
        this.out = new StringBuilder(css.length() + 16);
        this.depth = 0;
        this.strings = Strings.TEXT;
        this.firstIdent = 0;
    }

    /** {@code decoded} written as an identifier ({@link CssTokenizer#encodeName}), in what the output can hold. */
    private String name(String decoded, boolean hash) {
        return CssTokenizer.encodeName(decoded, hash, env::encodable);
    }

    /** {@code decoded} written as the content of a string ({@link CssTokenizer#encodeString}). */
    private String str(String decoded, char quote) {
        return CssTokenizer.encodeString(decoded, quote, env::encodable);
    }

    private String finish() {
        neverMarkup();
        String r = out.toString();
        this.s = null;
        this.t = null;
        this.out = null;
        return r;
    }

    /**
     * The last guard of review M6-3-b F1: an ASCII letter right after a raw {@code <} or {@code &} (a tag or a reference
     * to a reader of markup) is written as a hexadecimal escape. Such a pair can only come from a scrambled or decoded
     * token next to a delimiter the input had raw; the escape reads as the same letter wherever it stands (the start of
     * an identifier, a URL, a comment).
     */
    private void neverMarkup() {
        for (int i = 0; i + 1 < out.length(); i++) {
            char c = out.charAt(i);
            char n = out.charAt(i + 1);
            if ((c == '<' || c == '&') && ((n >= 'a' && n <= 'z') || (n >= 'A' && n <= 'Z'))) {
                out.replace(i + 1, i + 2, "\\" + Integer.toHexString(n) + " ");
            }
        }
    }

    // ---- structure -----------------------------------------------------------------------------------------------------

    private void tick() throws SanitizeException {
        if ((++ticks & 0x3FF) == 0) {
            budget.tick();
        }
    }

    private void enter() throws SanitizeException {
        if (++depth > MAX_DEPTH) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_NESTING, depth);
        }
    }

    private void copy(int i) {
        out.append(s, t.start(i), t.end(i));
    }

    private Type type() {
        return t.type(pos);
    }

    /** A list of rules (and, in a mixed block, declarations) up to an unmatched closing brace or the end. */
    private void rules(Kind kind) throws SanitizeException {
        while (pos < t.size()) {
            tick();
            Type ty = type();
            if (ty == Type.RBRACE) {
                if (kind == Kind.TOP) {
                    copy(pos);
                    pos++;
                    continue;
                }
                return;
            }
            if (ty == Type.WS || ty == Type.CDO || ty == Type.CDC || ty == Type.SEMICOLON) {
                copy(pos);
                pos++;
            } else if (ty == Type.COMMENT) {
                comment(pos);
                pos++;
            } else if (ty == Type.AT_KEYWORD) {
                atRule();
            } else if (kind == Kind.DECLS || (kind == Kind.MIXED && !looksLikeRule(pos))) {
                declaration();
            } else {
                qualifiedRule(kind);
            }
        }
    }

    /** Whether the item that starts at token {@code from} of a mixed block is a nested rule (a block comes first). */
    private boolean looksLikeRule(int from) {
        int i = from;
        if (t.type(i) == Type.IDENT && decode(i).startsWith("--")) {
            int j = i + 1;
            while (t.type(j) == Type.WS || t.type(j) == Type.COMMENT) {
                j++;
            }
            if (t.type(j) == Type.COLON) {
                return false;                                       // a custom property may hold braces
            }
        }
        int paren = 0;
        for (; i < t.size(); i++) {
            switch (t.type(i)) {
                case LPAREN, LBRACKET, FUNCTION -> paren++;
                case RPAREN, RBRACKET -> paren = Math.max(0, paren - 1);
                case LBRACE -> {
                    if (paren == 0) {
                        return true;
                    }
                }
                case SEMICOLON, RBRACE -> {
                    if (paren == 0) {
                        return false;
                    }
                }
                default -> {
                }
            }
        }
        return false;
    }

    /** The index of the first token from {@code from} that ends a prelude: an unnested {@code {}, or an unmatched closer. */
    private int preludeEnd(int from) {
        int paren = 0;
        int i = from;
        for (; i < t.size(); i++) {
            switch (t.type(i)) {
                case LPAREN, LBRACKET, FUNCTION -> paren++;
                case RPAREN, RBRACKET -> paren = Math.max(0, paren - 1);
                case LBRACE -> {
                    if (paren == 0) {
                        return i;
                    }
                }
                case RBRACE -> {
                    if (paren == 0) {
                        return i;
                    }
                }
                default -> {
                }
            }
        }
        return i;
    }

    private void qualifiedRule(Kind kind) throws SanitizeException {
        if (kind == Kind.KEYFRAMES) {
            values(Mode.VALUE, Stop.PRELUDE);                       // no scan ahead: review M6-3-b 5a
        } else {
            int end = preludeEnd(pos);
            enter();
            selectors(pos, end);
            depth--;
            pos = end;
        }
        if (type() == Type.LBRACE) {
            copy(pos);
            pos++;
            enter();
            rules(kind == Kind.KEYFRAMES ? Kind.DECLS : Kind.MIXED);
            depth--;
            if (type() == Type.RBRACE) {
                copy(pos);
                pos++;
            }
        }
    }

    private void atRule() throws SanitizeException {
        String name = decodeAt(pos);
        String lower = name.toLowerCase(Locale.ROOT);
        String base = stripVendor(lower);
        out.append('@');
        if (vocab.atRule(lower)) {
            word(pos, 1, name, "css.atrule");
        } else {
            out.append(name(engine.text(name), false));
        }
        pos++;
        enter();
        switch (base) {
            case "charset" -> {
                strings = Strings.CHARSET;
                values(Mode.VALUE, Stop.PRELUDE);
                strings = Strings.TEXT;
            }
            case "import" -> {
                strings = Strings.URL;
                firstSignificantUrl();
                strings = Strings.TEXT;
                values(Mode.VALUE, Stop.PRELUDE);
            }
            case "namespace" -> {
                skipSpace();
                if (type() == Type.IDENT) {
                    identScrambled(pos);
                    pos++;
                }
                strings = Strings.URL;
                values(Mode.VALUE, Stop.PRELUDE);
                strings = Strings.TEXT;
            }
            case "page" -> values(Mode.PAGE, Stop.PRELUDE);
            case "keyframes", "counter-style", "font-feature-values", "layer", "position-try", "view-transition",
                "font-palette-values" -> values(Mode.NAMES, Stop.PRELUDE);
            case "container" -> {
                skipSpace();
                if (type() == Type.IDENT && !decode(pos).equalsIgnoreCase("not")) {
                    identScrambled(pos);
                    pos++;
                }
                values(Mode.VALUE, Stop.PRELUDE);
            }
            default -> values(Mode.VALUE, Stop.PRELUDE);
        }
        if (type() == Type.LBRACE) {
            copy(pos);
            pos++;
            rules(base.equals("keyframes") ? Kind.KEYFRAMES : Kind.MIXED);
            if (type() == Type.RBRACE) {
                copy(pos);
                pos++;
            }
        } else if (type() == Type.SEMICOLON) {
            copy(pos);
            pos++;
        }
        depth--;
    }

    /** Copies space and comments up to the next significant token. */
    private void skipSpace() throws SanitizeException {
        while (pos < t.size() && (type() == Type.WS || type() == Type.COMMENT)) {
            if (type() == Type.COMMENT) {
                comment(pos);
            } else {
                copy(pos);
            }
            pos++;
        }
    }

    /** The first token of an {@code @import} prelude is its URL: a string, a {@code url()} or a {@code url(} call. */
    private void firstSignificantUrl() throws SanitizeException {
        skipSpace();
        switch (type()) {
            case STRING, BAD_STRING -> {
                string(pos);
                pos++;
            }
            case URL -> {
                urlToken(pos);
                pos++;
            }
            case FUNCTION -> {
                function(Mode.VALUE);
            }
            default -> {
            }
        }
    }

    private void declaration() throws SanitizeException {
        Mode mode = Mode.VALUE;
        int i = pos;
        if (type() == Type.IDENT) {
            int j = i + 1;
            while (t.type(j) == Type.WS || t.type(j) == Type.COMMENT) {
                j++;
            }
            if (t.type(j) == Type.COLON) {
                String name = decode(i);
                String lower = name.toLowerCase(Locale.ROOT);
                if (name.startsWith("--")) {
                    out.append(name(customName(name), false));
                    mode = Mode.CUSTOM;
                } else if (vocab.property(lower)) {
                    word(i, 0, name, "css.property");
                    mode = modeFor(stripVendor(lower));
                } else {
                    out.append(name(engine.text(name), false));
                }
                pos++;
                while (pos < j) {
                    if (type() == Type.COMMENT) {
                        comment(pos);
                    } else {
                        copy(pos);
                    }
                    pos++;
                }
                copy(pos);                                          // the colon
                pos++;
            }
        }
        values(mode, Stop.DECL);
        if (type() == Type.SEMICOLON) {
            copy(pos);
            pos++;
        }
    }

    private static Mode modeFor(String property) {
        return switch (property) {
            case "font-family" -> Mode.FONT;
            case "counter-reset", "counter-increment", "counter-set" -> Mode.COUNTER;
            case "page" -> Mode.PAGE;
            case "syntax" -> Mode.SYNTAX;
            case "mso-ansi-language", "mso-fareast-language", "mso-bidi-language", "mso-lang" -> Mode.LANG;
            default -> property.startsWith("--") ? Mode.CUSTOM : Mode.VALUE;
        };
    }

    // ---- selectors ----------------------------------------------------------------------------------------------------

    /** Writes the selector list in tokens {@code [from, to)}; leaves {@code pos} at the end of what it wrote. */
    private void selectors(int from, int to) throws SanitizeException {
        int i = from;
        while (i < to) {
            tick();
            Type ty = t.type(i);
            switch (ty) {
                case COMMENT -> {
                    comment(i);
                    i++;
                }
                case HASH -> {
                    out.append('#').append(name(engine.text(hashName(i)), true));
                    i++;
                }
                case DELIM -> {
                    if (t.isDelim(i, '.') && t.type(i + 1) == Type.IDENT && i + 1 < to) {
                        out.append('.');
                        String d = decode(i + 1);
                        out.append(name(env.className(d), false));
                        i += 2;
                    } else {
                        copy(i);
                        i++;
                    }
                }
                case IDENT -> {
                    String d = decode(i);
                    String lower = d.toLowerCase(Locale.ROOT);
                    if (env.element(lower)) {
                        word(i, 0, d, "css.element");
                    } else {
                        out.append(name(engine.text(d), false));
                    }
                    i++;
                }
                case COLON -> i = pseudo(i, to);
                case LBRACKET -> {
                    int close = matching(i, to, Type.RBRACKET);
                    out.append('[');
                    attributeSelector(i + 1, close);
                    if (close < to) {
                        out.append(']');
                    }
                    i = Math.min(to, close + 1);
                }
                case LPAREN -> {
                    int close = matching(i, to, Type.RPAREN);
                    out.append('(');
                    enter();
                    selectors(i + 1, close);
                    depth--;
                    if (close < to) {
                        out.append(')');
                    }
                    i = Math.min(to, close + 1);
                }
                case FUNCTION -> {
                    int close = matching(i, to, Type.RPAREN);
                    functionName(i, false);
                    out.append('(');
                    enter();
                    selectors(i + 1, close);
                    depth--;
                    if (close < to) {
                        out.append(')');
                    }
                    i = Math.min(to, close + 1);
                }
                case STRING, BAD_STRING -> {
                    string(i);
                    i++;
                }
                case NUMBER, PERCENTAGE, DIMENSION -> {
                    numeric(i, Mode.VALUE);
                    i++;
                }
                case URL, BAD_URL, AT_KEYWORD, UNICODE_RANGE -> {
                    framed(i);
                    i++;
                }
                default -> {
                    copy(i);
                    i++;
                }
            }
        }
        pos = to;
    }

    /** The index of the token that closes the bracket or parenthesis opened at {@code open}, or {@code to}. */
    private int matching(int open, int to, Type closer) {
        int level = 0;
        for (int i = open; i < to; i++) {
            Type ty = t.type(i);
            if (ty == Type.LPAREN || ty == Type.FUNCTION || ty == Type.LBRACKET) {
                level++;
            } else if (ty == Type.RPAREN || ty == Type.RBRACKET) {
                level--;
                if (level == 0) {
                    return ty == closer ? i : to;
                }
            }
        }
        return to;
    }

    /** A pseudo-class or pseudo-element at the colon {@code i}; returns the index after it. */
    private int pseudo(int i, int to) throws SanitizeException {
        copy(i);
        i++;
        if (i < to && t.type(i) == Type.COLON) {
            copy(i);
            i++;
        }
        if (i >= to) {
            return i;
        }
        if (t.type(i) == Type.IDENT) {
            String d = decode(i);
            String lower = d.toLowerCase(Locale.ROOT);
            if (vocab.pseudo(lower)) {
                word(i, 0, d, "css.pseudo");
            } else {
                out.append(name(engine.text(d), false));
            }
            return i + 1;
        }
        if (t.type(i) == Type.FUNCTION) {
            int close = matching(i, to, Type.RPAREN);
            String d = decodeFunction(i);
            String lower = d.toLowerCase(Locale.ROOT);
            String base = stripVendor(lower);
            boolean known = vocab.pseudo(lower) || vocab.function(lower);
            functionName(i, known);
            out.append('(');
            enter();
            if (known && NTH.contains(base)) {
                nth(i + 1, close);
            } else if (known && base.equals("lang")) {
                languages(i + 1, close);
            } else if (known && SELECTOR_ARGS.contains(base)) {
                selectors(i + 1, close);
            } else if (!known) {
                selectors(i + 1, close);
            } else {
                int save = pos;
                pos = i + 1;
                Mode m = base.equals("dir") ? Mode.VALUE : Mode.NAMES;
                values(m, Stop.PAREN);
                pos = save;
            }
            depth--;
            if (close < to) {
                out.append(')');
            }
            return Math.min(to, close + 1);
        }
        return i;
    }

    /** The argument of {@code :nth-child()} and its relatives: An+B, then an optional {@code of} and a selector list. */
    private void nth(int from, int to) throws SanitizeException {
        int i = from;
        while (i < to) {
            Type ty = t.type(i);
            if (ty == Type.IDENT) {
                String d = decode(i);
                String lower = d.toLowerCase(Locale.ROOT);
                if (lower.equals("of")) {
                    word(i, 0, d, "css.keyword");
                    i++;
                    selectors(i, to);
                    return;
                }
                if (lower.equals("odd") || lower.equals("even") || NTH_IDENT.matcher(lower).matches()) {
                    word(i, 0, d, "css.keyword");
                } else {
                    out.append(name(engine.text(d), false));
                }
                i++;
            } else if (ty == Type.DIMENSION) {
                int ne = t.aux(i);
                String unit = CssTokenizer.decode(s, ne, t.end(i));
                out.append(number(s.subSequence(t.start(i), ne).toString()));
                String ul = unit.toLowerCase(Locale.ROOT);
                if (NTH_UNIT.matcher(ul).matches()) {
                    kept.keep(ul, "css.keyword");
                    out.append(unit);
                } else {
                    out.append(name(engine.text(unit), false));
                }
                i++;
            } else if (ty == Type.NUMBER || ty == Type.PERCENTAGE) {
                numeric(i, Mode.VALUE);
                i++;
            } else if (ty == Type.COMMENT) {
                comment(i);
                i++;
            } else {
                copy(i);
                i++;
            }
        }
        pos = to;
    }

    /** The arguments of {@code :lang()}: language tags are kept when they are one, anything else is scrambled. */
    private void languages(int from, int to) throws SanitizeException {
        for (int i = from; i < to; i++) {
            Type ty = t.type(i);
            if (ty == Type.IDENT) {
                String d = decode(i);
                if (Keep.bcp47(d)) {
                    kept.keep(d, "css.lang");
                    out.append(name(d, false));
                } else {
                    out.append(name(engine.text(d), false));
                }
            } else if (ty == Type.STRING || ty == Type.BAD_STRING) {
                string(i);
            } else if (ty == Type.COMMENT) {
                comment(i);
            } else {
                copy(i);
            }
        }
        pos = to;
    }

    /** The inside of {@code [ ]}: name, operator, value, flag. */
    private void attributeSelector(int from, int to) throws SanitizeException {
        int phase = 0;
        String attribute = "";
        for (int i = from; i < to; i++) {
            Type ty = t.type(i);
            if (ty == Type.WS) {
                copy(i);
            } else if (ty == Type.COMMENT) {
                comment(i);
            } else if (phase == 0 && ty == Type.IDENT) {
                String d = decode(i);
                boolean prefix = t.isDelim(i + 1, '|') && i + 2 < to && !t.isDelim(i + 2, '=');
                if (prefix) {
                    out.append(name(engine.text(d), false));
                } else {
                    attribute = d.toLowerCase(Locale.ROOT);
                    attributeName(i, d);
                    phase = 1;
                }
            } else if (phase == 1 && ty == Type.DELIM && t.isDelim(i, '=')) {
                copy(i);
                phase = 2;
            } else if (phase == 2 && ty == Type.IDENT) {
                out.append(name(selectorValue(attribute, decode(i)), false));
                phase = 3;
            } else if (phase == 2 && (ty == Type.STRING || ty == Type.BAD_STRING)) {
                String raw = s.subSequence(t.start(i), t.end(i)).toString();
                char quote = raw.charAt(0);
                boolean closed = ty == Type.STRING && CssTokenizer.closed(s, t.start(i), t.end(i));
                String v = CssTokenizer.stringValue(s, t.start(i), t.end(i));
                out.append(quote).append(str(selectorValue(attribute, v), quote));
                if (closed) {
                    out.append(quote);
                }
                phase = 3;
            } else if (phase == 3 && ty == Type.IDENT) {
                String d = decode(i);
                String lower = d.toLowerCase(Locale.ROOT);
                if (lower.equals("i") || lower.equals("s")) {
                    word(i, 0, d, "css.keyword");
                } else {
                    out.append(name(engine.text(d), false));
                }
            } else if (ty == Type.DELIM || ty == Type.COLON) {
                copy(i);
            } else {
                framed(i);
            }
        }
        pos = to;
    }

    /** The value an attribute selector compares with: a name when the attribute holds names, else text. */
    private String selectorValue(String attribute, String value) {
        if (attribute.equals("class")) {
            return className(value);
        }
        return engine.text(value);
    }

    private String className(String value) {
        StringBuilder b = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            int j = i;
            while (j < value.length() && CssTokenizer.isWhite(value.charAt(j))) {
                j++;
            }
            b.append(value, i, j);
            int k = j;
            while (k < value.length() && !CssTokenizer.isWhite(value.charAt(k))) {
                k++;
            }
            if (k > j) {
                b.append(env.className(value.substring(j, k)));
            }
            i = k;
        }
        return b.toString();
    }

    /**
     * An attribute name in a selector or {@code attr()}: kept when the page vocabulary knows it, or when it is a
     * {@code data-*} or {@code xmlns:*} name (kept in HTML too), else scrambled.
     */
    private void attributeName(int i, String d) {
        String lower = d.toLowerCase(Locale.ROOT);
        int prefix = lower.startsWith("data-") ? 5 : lower.startsWith("xmlns:") ? 6 : 0;
        if (prefix > 0 && lower.length() > prefix) {
            // The names HTML keeps as the author wrote them (M6-2's accepted residual) are kept here the same way, so the
            // selector still matches (review M6-3-a F4, M6-3-b F3), but only a name an element of the document has, spelled
            // without escapes, and shaped as an HTML attribute name (review M6-3-c F1): otherwise CSS escapes would let
            // a selector carry free text. Any other such name keeps its prefix and has the rest scrambled as a name.
            if (!escaped(i) && htmlAttributeName(d) && env.attributeInDocument(lower)) {
                word(i, 0, d, "css.attribute");
            } else {
                if (noted.add("a:" + lower.substring(0, prefix))) {
                    kept.keep(lower.substring(0, prefix), "css.attribute");
                }
                out.append(name(d.substring(0, prefix) + engine.text(d.substring(prefix)), false));
            }
        } else if (env.attribute(lower)) {
            word(i, 0, d, "css.attribute");
        } else {
            out.append(name(engine.text(d), false));
        }
    }

    // ---- values -------------------------------------------------------------------------------------------------------

    private boolean stops(Type ty, Stop stop) {
        return switch (stop) {
            case DECL -> ty == Type.SEMICOLON || ty == Type.RBRACE;
            case PAREN -> ty == Type.RPAREN;
            case BRACKET -> ty == Type.RBRACKET;
            case BRACE -> ty == Type.RBRACE;
            case PRELUDE -> ty == Type.LBRACE || ty == Type.SEMICOLON || ty == Type.RBRACE;
        };
    }

    /** Component values from {@code pos} up to (not including) the token that {@code stop} names, at this level. */
    private void values(Mode mode, Stop stop) throws SanitizeException {
        enter();
        while (pos < t.size()) {
            tick();
            Type ty = type();
            if (stops(ty, stop)) {
                break;
            }
            switch (ty) {
                case COMMENT -> {
                    comment(pos);
                    pos++;
                }
                case IDENT -> {
                    ident(pos, mode);
                    pos++;
                }
                case FUNCTION -> function(mode);
                case STRING, BAD_STRING -> {
                    if (mode == Mode.SYNTAX) {
                        syntaxString(pos);
                    } else {
                        string(pos);
                    }
                    pos++;
                }
                case URL -> {
                    urlToken(pos);
                    pos++;
                }
                case BAD_URL, UNICODE_RANGE, AT_KEYWORD -> {
                    framed(pos);
                    pos++;
                }
                case HASH -> {
                    hash(pos);
                    pos++;
                }
                case NUMBER, PERCENTAGE, DIMENSION -> {
                    numeric(pos, mode);
                    pos++;
                }
                case LPAREN -> block(mode, Stop.PAREN, Type.RPAREN, mode);
                case LBRACKET -> block(mode, Stop.BRACKET, Type.RBRACKET, mode == Mode.VALUE ? Mode.NAMES : mode);
                case LBRACE -> block(mode, Stop.BRACE, Type.RBRACE, mode);
                case DELIM -> {
                    copy(pos);
                    boolean bang = t.isDelim(pos, '!');
                    pos++;
                    if (bang) {
                        important();
                    }
                }
                default -> {
                    copy(pos);
                    pos++;
                }
            }
        }
        depth--;
    }

    private void block(Mode outer, Stop stop, Type closer, Mode inner) throws SanitizeException {
        copy(pos);
        pos++;
        values(inner, stop);
        if (type() == closer) {
            copy(pos);
            pos++;
        }
    }

    /** After {@code !}: the word {@code important} is kept. */
    private void important() throws SanitizeException {
        skipSpace();
        if (type() == Type.IDENT) {
            String d = decode(pos);
            if (d.equalsIgnoreCase("important")) {
                word(pos, 0, d, "css.keyword");
                pos++;
            }
        }
    }

    private void ident(int i, Mode mode) {
        String d = decode(i);
        String lower = d.toLowerCase(Locale.ROOT);
        if (firstIdent != 0) {
            int what = firstIdent;
            firstIdent = 0;
            if (what == 2) {
                attributeName(i, d);
            } else {
                out.append(name(engine.text(d), false));
            }
            return;
        }
        if (d.startsWith("--")) {
            out.append(name(customName(d), false));
            return;
        }
        boolean keep = switch (mode) {
            case CUSTOM, NAMES -> false;
            case FONT -> vocab.generic(lower) || vocab.cssGlobal(lower);
            case COUNTER -> lower.equals("none") || vocab.cssGlobal(lower);
            case PAGE -> WORD_SECTION.matcher(d).matches() || vocab.word(lower);
            case LANG -> false;
            case TECH -> vocab.fontTech(lower);
            case VALUE, SYNTAX -> vocab.word(lower);
        };
        if (mode == Mode.LANG && Keep.bcp47(d)) {
            kept.keep(d, "css.lang");
            out.append(name(d, false));
        } else if (keep) {
            word(i, 0, d, "css.keyword");
        } else {
            out.append(name(engine.text(d), false));
        }
    }

    /** Writes the identifier at token {@code i} scrambled, whatever it is. */
    private void identScrambled(int i) {
        out.append(name(engine.text(decode(i)), false));
    }

    private String customName(String decoded) {
        return decoded.length() <= 2 ? decoded : "--" + engine.text(decoded.substring(2));
    }

    private void function(Mode mode) throws SanitizeException {
        int i = pos;
        String d = decodeFunction(i);
        String lower = d.toLowerCase(Locale.ROOT);
        String base = stripVendor(lower);
        boolean known = vocab.function(lower);
        functionName(i, known);
        out.append('(');
        pos++;
        Strings saveStrings = strings;
        int saveFirst = firstIdent;
        Mode inner = mode;
        Strings innerStrings = Strings.TEXT;
        if (known && URL_FUNCTIONS.contains(base)) {
            innerStrings = Strings.URL;
        } else if (known && base.equals("format")) {
            innerStrings = Strings.FORMAT;
        } else if (known && base.equals("tech")) {
            inner = Mode.TECH;
        } else if (known && base.equals("local")) {
            inner = Mode.FONT;
        } else if (known && base.equals("layer")) {
            inner = Mode.NAMES;
        } else if (known && (base.equals("counter") || base.equals("counters"))) {
            firstIdent = 1;
        } else if (known && base.equals("attr")) {
            firstIdent = 2;
        }
        strings = innerStrings;
        values(inner, Stop.PAREN);
        if (type() == Type.RPAREN) {
            copy(pos);
            pos++;
        }
        strings = saveStrings;
        firstIdent = saveFirst;
    }

    /** The name of the function token {@code i} (without the parenthesis, which the caller writes). */
    private void functionName(int i, boolean known) {
        String d = decodeFunction(i);
        if (known) {
            word(i, 0, d, "css.function");
        } else {
            out.append(name(engine.text(d), false));
        }
    }

    /**
     * A token that is a frame around content (review M6-3-b F2): the frame stays and only the content changes, so the
     * token stays the token it was. A unicode range beyond the bound keeps {@code U+} and has its hexadecimal digits
     * replaced by hexadecimal digits; an at-keyword keeps {@code @}; a bad URL keeps its name, its parenthesis and (when
     * it had one) its closing parenthesis, and its content is scrambled as text, which keeps every character that made
     * it bad (quotes, parentheses, white space, controls, backslashes); a URL is rewritten as a URL.
     */
    private void framed(int i) throws SanitizeException {
        switch (t.type(i)) {
            case UNICODE_RANGE -> unicodeRange(i);
            case AT_KEYWORD -> out.append('@').append(name(engine.text(decodeAt(i)), false));
            case URL -> urlToken(i);
            case BAD_URL -> {
                if (noted.add("f:url")) {
                    kept.keep("url", "css.function");
                }
                int a = t.start(i);
                int b = t.end(i);
                int open = a;
                while (s.charAt(open) != '(') {
                    open++;
                }
                int close = t.aux(i) == 1 ? b - 1 : b;
                out.append(s, a, open + 1).append(engine.text(s.subSequence(open + 1, close)));
                if (t.aux(i) == 1) {
                    out.append(')');
                }
            }
            default -> scrambleRaw(i);
        }
    }

    private void unicodeRange(int i) {
        String r = t.raw(i);
        String rest = r.substring(2);
        // kept only when every run of hexadecimal digits has at most four characters of which at most two are letters
        boolean bounded = true;
        int run = 0;
        int letters = 0;
        for (int k = 0; k <= rest.length(); k++) {
            char c = k < rest.length() ? rest.charAt(k) : '-';
            if (CssTokenizer.isHex(c) || c == '?') {
                run++;
                if (Character.isLetter(c)) {
                    letters++;
                }
            } else {
                bounded &= run <= 4 && letters <= 2;
                run = 0;
                letters = 0;
            }
        }
        out.append(r, 0, 2);
        if (bounded) {
            out.append(rest);
            return;
        }
        int k = 0;
        while (k < rest.length()) {
            int e = k;
            while (e < rest.length() && CssTokenizer.isHex(rest.charAt(e))) {
                e++;
            }
            if (e > k) {
                out.append(engine.ident(Idents.Shape.HEX, rest.substring(k, e)));
                k = e;
            } else {
                out.append(rest.charAt(k));
                k++;
            }
        }
    }

    /** A token that is scrambled as the text it is, spelling and all. */
    private void scrambleRaw(int i) {
        out.append(engine.text(t.raw(i)));
    }

    private void hash(int i) {
        String d = hashName(i);
        String r = HEX_COLOR.matcher(d).matches() ? engine.ident(Idents.Shape.HEX, d) : engine.text(d);
        out.append('#').append(name(r, true));
    }

    private String hashName(int i) {
        return CssTokenizer.decode(s, t.start(i) + 1, t.end(i));
    }

    // ---- numbers ------------------------------------------------------------------------------------------------------

    private void numeric(int i, Mode mode) {
        int ne = t.aux(i);
        out.append(number(s.subSequence(t.start(i), ne).toString()));
        Type ty = t.type(i);
        if (ty == Type.PERCENTAGE) {
            out.append('%');
        } else if (ty == Type.DIMENSION) {
            String unit = CssTokenizer.decode(s, ne, t.end(i));
            String lower = unit.toLowerCase(Locale.ROOT);
            if (vocab.unit(lower)) {
                if (noted.add("u:" + lower)) {
                    kept.keep(lower, "css.unit");
                }
                out.append(unit);
            } else {
                out.append(name(engine.text(unit), false));
            }
        }
    }

    /**
     * A CSS number: kept when it has at most four digits before the point, four after it and, if it has an exponent, at
     * most two digits there; otherwise its digits are scrambled and its sign, point and exponent mark stay.
     */
    public String number(String lexeme) {
        int e = -1;
        for (int k = 0; k < lexeme.length(); k++) {
            char c = lexeme.charAt(k);
            if (c == 'e' || c == 'E') {
                e = k;
                break;
            }
        }
        String mantissa = e < 0 ? lexeme : lexeme.substring(0, e);
        String exponent = e < 0 ? "" : lexeme.substring(e + 1);
        int dot = mantissa.indexOf('.');
        int intDigits = 0;
        int fracDigits = 0;
        for (int k = 0; k < mantissa.length(); k++) {
            char c = mantissa.charAt(k);
            if (c >= '0' && c <= '9') {
                if (dot >= 0 && k > dot) {
                    fracDigits++;
                } else {
                    intDigits++;
                }
            }
        }
        int expDigits = 0;
        for (int k = 0; k < exponent.length(); k++) {
            if (Character.isDigit(exponent.charAt(k))) {
                expDigits++;
            }
        }
        if (intDigits <= 4 && fracDigits <= 4 && expDigits <= 2) {
            return lexeme;
        }
        StringBuilder b = new StringBuilder(lexeme.length());
        b.append(engine.number(mantissa));
        if (e >= 0) {
            b.append(lexeme.charAt(e));
            int d0 = 0;
            while (d0 < exponent.length() && !Character.isDigit(exponent.charAt(d0))) {
                d0++;
            }
            b.append(exponent, 0, d0);
            b.append(expDigits <= 2 ? exponent.substring(d0) : engine.number(exponent.substring(d0)));
        }
        return b.toString();
    }

    // ---- strings, URLs, comments, words --------------------------------------------------------------------------------

    private void string(int i) throws SanitizeException {
        String raw = t.raw(i);
        char quote = raw.charAt(0);
        boolean closed = t.type(i) == Type.STRING && CssTokenizer.closed(s, t.start(i), t.end(i));
        String v = CssTokenizer.stringValue(s, t.start(i), t.end(i));
        String r;
        switch (strings) {
            case URL -> r = url(v);
            case FORMAT -> {
                String lower = v.toLowerCase(Locale.ROOT);
                if (vocab.fontFormat(lower)) {
                    if (noted.add("f:" + lower)) {
                        kept.keep(lower, "css.format");
                    }
                    r = v;
                } else {
                    r = engine.text(v);
                }
            }
            case CHARSET -> {
                if (env.charset(v)) {
                    kept.keep(v, "css.charset");
                    r = v;
                } else {
                    r = engine.text(v);
                }
            }
            default -> r = engine.text(v);
        }
        out.append(quote).append(str(r, quote));
        if (closed) {
            out.append(quote);
        }
    }

    /** The data type names of CSS Properties and Values API Level 1, section 5.1 ("Supported names"). */
    private static final Set<String> SYNTAX_NAMES = Set.of("angle", "color", "custom-ident", "image", "integer", "length",
            "length-percentage", "number", "percentage", "resolution", "string", "time", "transform-function",
            "transform-list", "url");
    private static final Pattern SYNTAX_COMPONENT = Pattern.compile("(\\s*)<([a-z-]+)>([+#]?)(\\s*)");

    /**
     * The {@code syntax} descriptor of {@code @property} (review M6-3-b F7): a closed grammar (CSS Properties and Values
     * API 1, 5.1), {@code *} or components separated by {@code |}, each a data type name in angle brackets or an
     * identifier, with an optional multiplier {@code +} or {@code #}. A listed name keeps its brackets and multiplier;
     * an identifier is the author's word and is scrambled; anything else (an unknown name, a component that does not
     * parse) is scrambled as text. The brackets are written as escapes like every markup character.
     */
    private void syntaxString(int i) {
        char quote = t.raw(i).charAt(0);
        boolean closed = t.type(i) == Type.STRING && CssTokenizer.closed(s, t.start(i), t.end(i));
        String v = CssTokenizer.stringValue(s, t.start(i), t.end(i));
        StringBuilder r = new StringBuilder(v.length());
        if (v.strip().equals("*")) {
            r.append(v);
        } else {
            String[] parts = v.split("\\|", -1);
            for (int k = 0; k < parts.length; k++) {
                if (k > 0) {
                    r.append('|');
                }
                java.util.regex.Matcher m = SYNTAX_COMPONENT.matcher(parts[k]);
                if (m.matches() && SYNTAX_NAMES.contains(m.group(2))) {
                    if (noted.add("syntax:" + m.group(2))) {
                        kept.keep(m.group(2), "css.syntax");
                    }
                    r.append(parts[k]);
                } else {
                    r.append(engine.text(parts[k]));
                }
            }
        }
        out.append(quote).append(str(r.toString(), quote));
        if (closed) {
            out.append(quote);
        }
    }

    /** What a URL written in CSS becomes: the host's rewriting (a {@code data:} URL is decoded and sanitized there, M6-4). */
    private String url(String decoded) throws SanitizeException {
        if (decoded.isBlank()) {
            return decoded;
        }
        return env.url(decoded);
    }

    private void urlToken(int i) throws SanitizeException {
        if (noted.add("f:url")) {
            kept.keep("url", "css.function");                       // the name of the token is a word of the input too
        }
        String v = CssTokenizer.urlValue(s, t.start(i), t.end(i));
        if (v.isEmpty()) {
            copy(i);
            return;
        }
        String r = url(v);
        out.append("url(");
        if (CssTokenizer.plainUrl(r) && raw(r)) {
            out.append(r);
        } else {
            out.append('"').append(str(r, '"')).append('"');
        }
        if (t.aux(i) == 1) {
            out.append(')');                                        // an unterminated url( stays so (review M6-3-b F7)
        }
    }

    /** Whether every character of {@code v} can be written raw: no markup character and nothing the output cannot hold. */
    private boolean raw(String v) {
        for (int k = 0; k < v.length(); ) {
            int cp = v.codePointAt(k);
            k += Character.charCount(cp);
            if (cp == '<' || cp == '>' || cp == '&' || cp == ']' || !env.encodable(cp)) {
                return false;
            }
        }
        return true;
    }

    private void comment(int i) {
        int a = t.start(i);
        int b = t.end(i);
        boolean closed = b - a >= 4 && s.charAt(b - 2) == '*' && s.charAt(b - 1) == '/';
        int bodyEnd = closed ? b - 2 : b;
        out.append("/*").append(engine.text(s.subSequence(a + 2, bodyEnd)));
        if (closed) {
            out.append("*/");
        }
    }

    /** Whether token {@code i} is spelled with a CSS escape. */
    private boolean escaped(int i) {
        for (int k = t.start(i); k < t.end(i); k++) {
            if (s.charAt(k) == '\\') {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code d} can be an HTML attribute name as the tokenizer reads one: no white space, quotes, {@code / > = <}, controls. */
    private static boolean htmlAttributeName(String d) {
        for (int k = 0; k < d.length(); k++) {
            char c = d.charAt(k);
            if (c <= 0x20 || c == 0x7F || c == '"' || c == '\'' || c == '/' || c == '>' || c == '=' || c == '<'
                    || Character.isISOControl(c)) {
                return false;
            }
        }
        return true;
    }

    /** Writes a kept word: its spelling when the token had no escape, else the decoded word; records it. */
    private void word(int i, int skip, String decoded, String kind) {
        if (noted.add(kind + ":" + decoded.toLowerCase(Locale.ROOT))) {
            kept.keep(decoded.toLowerCase(Locale.ROOT), kind);
        }
        Type ty = t.type(i);
        int from = t.start(i) + skip;
        int to = ty == Type.FUNCTION ? t.end(i) - 1 : t.end(i);
        boolean escaped = false;
        for (int k = from; k < to; k++) {
            if (s.charAt(k) == '\\') {
                escaped = true;
                break;
            }
        }
        if (escaped) {
            out.append(name(decoded, false));
        } else {
            out.append(s, from, to);
        }
    }

    private String decode(int i) {
        return CssTokenizer.decode(s, t.start(i), t.end(i));
    }

    private String decodeFunction(int i) {
        return CssTokenizer.decode(s, t.start(i), t.end(i) - 1);
    }

    private String decodeAt(int i) {
        return CssTokenizer.decode(s, t.start(i) + 1, t.end(i));
    }

    private static String stripVendor(String lower) {
        for (String p : PREFIX_WORDS) {
            if (lower.startsWith(p) && lower.length() > p.length()) {
                return lower.substring(p.length());
            }
        }
        return lower;
    }
}

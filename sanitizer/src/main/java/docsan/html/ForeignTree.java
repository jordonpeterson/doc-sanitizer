package docsan.html;

import docsan.html.HtmlTokenizer.Ns;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;

/**
 * The part of the HTML tree builder that decides which namespace a tag belongs to (WHATWG HTML 13.2.6, "tree
 * construction dispatcher" and 13.2.6.5 "the rules for parsing tokens in foreign content"; review M6-3-a F1). The
 * tokenizer needs it for three things: whether a {@code title}, {@code style}, {@code textarea} or {@code script} body is
 * RCDATA, raw text or markup, whether {@code <![CDATA[} opens a CDATA section, and which element table names a tag.
 *
 * <p>It keeps the open foreign elements ({@link Frame}) and, above each HTML integration point ({@code foreignObject},
 * {@code desc} and {@code title} of SVG, {@code annotation-xml} of an HTML encoding) and MathML text integration point
 * ({@code mi}, {@code mo}, {@code mn}, {@code ms}, {@code mtext}), the HTML elements opened there. The HTML elements of
 * the page outside foreign content are not tracked: nothing the tool does depends on them, except where a token in
 * foreign content would be processed by the HTML rules of the current insertion mode with an effect on the open
 * foreign elements that depends on that untracked part (an end tag that names no open foreign element, a table tag, a
 * template, a form) or where the HTML rules would reparent or reconstruct elements (the adoption agency algorithm, a
 * formatting element closed implicitly). There the tool cannot know what a browser builds, and {@link Unresolved} is
 * thrown: the run ends with exit 6 rather than guess.
 *
 * <p>Inside an integration point the rules of the "in body" insertion mode that matter are followed: an integration
 * point is a scope boundary and a special element, so an HTML end tag can only close HTML elements opened above it;
 * implied end tags; "close a {@code p} element"; {@code li}, {@code dd}, {@code dt}; headings. Void elements are not
 * pushed. Cost: every operation is constant time or pops what it walks over.
 */
final class ForeignTree {
    /** The tree cannot be resolved without the untracked HTML stack or insertion mode: exit 6. */
    static final class Unresolved extends Exception {
        private static final long serialVersionUID = 1L;

        Unresolved() {
            super(null, null, false, false);
        }
    }

    private enum Kind { FOREIGN, HTML_IP, MATH_TEXT_IP, ANNOTATION_XML }

    /** An open foreign element and the HTML elements opened directly above it (only for an integration point). */
    private static final class Frame {
        final String name;
        final Ns ns;
        final Kind kind;
        Html html;

        Frame(String name, Ns ns, Kind kind) {
            this.name = name;
            this.ns = ns;
            this.kind = kind;
        }

        boolean ip() {
            return kind == Kind.HTML_IP || kind == Kind.MATH_TEXT_IP;
        }

        boolean hasHtml() {
            return html != null && !html.names.isEmpty();
        }
    }

    /** [WHATWG] 13.2.6.5: start tags that leave foreign content ({@code font} only with color, face or size). */
    static final Set<String> BREAKOUT = Set.of("b", "big", "blockquote", "body", "br", "center", "code", "dd", "div", "dl",
            "dt", "em", "embed", "h1", "h2", "h3", "h4", "h5", "h6", "head", "hr", "i", "img", "li", "listing", "menu", "meta",
            "nobr", "ol", "p", "pre", "ruby", "s", "small", "span", "strong", "strike", "sub", "sup", "table", "tt", "u",
            "ul", "var");
    private static final Set<String> VOID = Set.of("area", "base", "basefont", "bgsound", "br", "col", "embed", "frame",
            "hr", "image", "img", "input", "keygen", "link", "meta", "param", "source", "track", "wbr");
    /** Start tags whose effect depends on the insertion mode, the form pointer or the template stack. */
    private static final Set<String> UNRESOLVED_START = Set.of("caption", "col", "colgroup", "table", "tbody", "td", "tfoot",
            "th", "thead", "tr", "template", "frameset", "form", "select", "option", "optgroup");
    private static final Set<String> UNRESOLVED_END = Set.of("caption", "col", "colgroup", "table", "tbody", "td", "tfoot",
            "th", "thead", "tr", "template", "frameset", "select", "option", "optgroup");
    /** Start tags that close a {@code p} element in button scope first. */
    private static final Set<String> CLOSES_P = Set.of("address", "article", "aside", "blockquote", "center", "details",
            "dialog", "dir", "div", "dl", "fieldset", "figcaption", "figure", "footer", "header", "hgroup", "main", "menu",
            "nav", "ol", "p", "search", "section", "summary", "ul", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "listing",
            "plaintext", "xmp", "hr", "li", "dd", "dt");
    private static final Set<String> HEADINGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6");
    /** End tags processed by "has an element in scope; generate implied end tags; pop until it" ([WHATWG] in body). */
    private static final Set<String> BLOCK_END = Set.of("address", "article", "aside", "blockquote", "button", "center",
            "details", "dialog", "dir", "div", "dl", "fieldset", "figcaption", "figure", "footer", "header", "hgroup",
            "listing", "main", "menu", "nav", "ol", "pre", "search", "section", "summary", "ul", "li", "dd", "dt", "applet",
            "marquee", "object");
    private static final Set<String> FORMATTING = Set.of("a", "b", "big", "code", "em", "font", "i", "nobr", "s", "small",
            "strike", "strong", "tt", "u");
    /** The elements "generate implied end tags" pops. */
    private static final Set<String> IMPLIED = Set.of("dd", "dt", "li", "optgroup", "option", "p", "rb", "rp", "rt", "rtc");
    /** Scope boundaries among HTML elements that can be open here (the table ones are unresolved before). */
    private static final Set<String> SCOPE = Set.of("applet", "marquee", "object");
    /** The special category of HTML elements ([WHATWG] 13.2.4.3), without address, div and p. */
    private static final Set<String> SPECIAL = Set.of("applet", "area", "article", "aside", "base", "basefont", "bgsound",
            "blockquote", "body", "br", "button", "caption", "center", "col", "colgroup", "dd", "details", "dir", "dl", "dt",
            "embed", "fieldset", "figcaption", "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5",
            "h6", "head", "header", "hgroup", "hr", "html", "iframe", "img", "input", "keygen", "li", "link", "listing",
            "main", "marquee", "menu", "meta", "nav", "noembed", "noframes", "noscript", "object", "ol", "param",
            "plaintext", "pre", "script", "search", "section", "select", "source", "style", "summary", "table", "tbody",
            "td", "template", "textarea", "tfoot", "th", "thead", "title", "tr", "track", "ul", "wbr", "xmp");
    private static final Set<String> ADP = Set.of("address", "div", "p");

    /**
     * The HTML elements open above one integration point, with the indexes of the categories the rules ask about, so
     * that no rule scans the stack.
     */
    private static final class Html {
        final ArrayList<String> names = new ArrayList<>();
        final HashMap<String, ArrayDeque<Integer>> at = new HashMap<>();
        final ArrayDeque<Integer> fmt = new ArrayDeque<>();
        final ArrayDeque<Integer> scope = new ArrayDeque<>();
        final ArrayDeque<Integer> special = new ArrayDeque<>();
        final ArrayDeque<Integer> adp = new ArrayDeque<>();
        final ArrayDeque<Integer> headings = new ArrayDeque<>();
        final ArrayDeque<Integer> listScope = new ArrayDeque<>();

        int top() {
            return names.size() - 1;
        }

        String topName() {
            return names.isEmpty() ? null : names.get(names.size() - 1);
        }

        int last(String name) {
            ArrayDeque<Integer> d = at.get(name);
            return d == null || d.isEmpty() ? -1 : d.peek();
        }

        static int last(ArrayDeque<Integer> d) {
            return d.isEmpty() ? -1 : d.peek();
        }

        void push(String name) {
            int i = names.size();
            names.add(name);
            at.computeIfAbsent(name, k -> new ArrayDeque<>()).push(i);
            if (FORMATTING.contains(name)) {
                fmt.push(i);
            }
            if (SCOPE.contains(name)) {
                scope.push(i);
            }
            if (SPECIAL.contains(name)) {
                special.push(i);
            }
            if (ADP.contains(name)) {
                adp.push(i);
            }
            if (HEADINGS.contains(name)) {
                headings.push(i);
            }
            if (name.equals("ol") || name.equals("ul")) {
                listScope.push(i);
            }
        }

        void pop() {
            int i = names.size() - 1;
            String name = names.remove(i);
            at.get(name).pop();
            for (ArrayDeque<Integer> d : java.util.List.of(fmt, scope, special, adp, headings, listScope)) {
                if (!d.isEmpty() && d.peek() == i) {
                    d.pop();
                }
            }
        }

        /** Pops elements until the one at index {@code i} has been popped. */
        void popTo(int i) {
            while (names.size() > i) {
                pop();
            }
        }

        /** "close a p element" when a p is in button scope; unresolved when a formatting element would be popped. */
        void closeP() throws Unresolved {
            int p = last("p");
            if (p < 0 || Math.max(last(scope), last("button")) > p) {
                return;                                             // no p in button scope
            }
            if (last(fmt) > p) {
                throw new Unresolved();                             // it would be reconstructed later
            }
            popTo(p);
        }

        /** Pops through {@code target} (an index) when only non-formatting elements are above it. */
        void popThrough(int target) throws Unresolved {
            if (last(fmt) > target) {
                throw new Unresolved();
            }
            popTo(target);
        }
    }

    private final ArrayList<Frame> frames = new ArrayList<>();

    /** Whether the adjusted current node is a foreign element: {@code <![CDATA[} opens a CDATA section. */
    boolean cdataAllowed() {
        return !frames.isEmpty() && !top().hasHtml();
    }

    private Frame top() {
        return frames.get(frames.size() - 1);
    }

    /** The namespace of the element that the start tag {@code name} opens. */
    Ns start(String name, boolean selfClosing, boolean breakoutFont, boolean htmlEncoding) throws Unresolved {
        if (frames.isEmpty()) {
            return foreignRoot(name, selfClosing);
        }
        Frame f = top();
        if (f.hasHtml()) {
            return htmlStart(f, name, selfClosing);
        }
        // the adjusted current node is the foreign element f
        if (f.kind == Kind.HTML_IP || f.kind == Kind.MATH_TEXT_IP && !name.equals("mglyph") && !name.equals("malignmark")) {
            return htmlStart(f, name, selfClosing);
        }
        if (f.kind == Kind.ANNOTATION_XML && name.equals("svg")) {
            return foreignRoot(name, selfClosing);
        }
        if (BREAKOUT.contains(name) || name.equals("font") && breakoutFont) {
            popForeign();
            return frames.isEmpty() ? foreignRoot(name, selfClosing) : htmlStart(top(), name, selfClosing);
        }
        Ns ns = f.ns;
        if (!selfClosing) {
            frames.add(new Frame(name, ns, kind(ns, name, htmlEncoding)));
        }
        return ns;
    }

    /** The namespace of the element that the end tag {@code name} closes (HTML when it closes none). */
    Ns end(String name) throws Unresolved {
        if (frames.isEmpty()) {
            return Ns.HTML;
        }
        Frame f = top();
        if (f.hasHtml()) {
            htmlEnd(f.html, name);
            return Ns.HTML;
        }
        if (name.equals("p") || name.equals("br")) {
            popForeign();
            if (!frames.isEmpty() && top().hasHtml() && name.equals("p")) {
                top().html.closeP();
            }
            return Ns.HTML;
        }
        // "any other end tag": walk down the open foreign elements to one of that name; meeting an HTML element first
        // hands the token to the HTML rules of the insertion mode, which this does not track.
        for (int k = frames.size() - 1; k >= 0; k--) {
            Frame g = frames.get(k);
            if (g.name.equals(name)) {
                while (frames.size() > k) {
                    frames.remove(frames.size() - 1);
                }
                return g.ns;
            }
            if (k == 0 || frames.get(k - 1).hasHtml()) {
                throw new Unresolved();
            }
        }
        throw new Unresolved();
    }

    /** Pops foreign elements until the current node is an integration point or an HTML element. */
    private void popForeign() {
        while (!frames.isEmpty() && !top().ip() && !top().hasHtml()) {
            frames.remove(frames.size() - 1);
        }
    }

    private Ns foreignRoot(String name, boolean selfClosing) {
        Ns ns = name.equals("svg") ? Ns.SVG : name.equals("math") ? Ns.MATH : Ns.HTML;
        if (ns != Ns.HTML && !selfClosing) {
            frames.add(new Frame(name, ns, Kind.FOREIGN));
        }
        return ns;
    }

    private static Kind kind(Ns ns, String name, boolean htmlEncoding) {
        if (ns == Ns.SVG && (name.equals("foreignobject") || name.equals("desc") || name.equals("title"))) {
            return Kind.HTML_IP;
        }
        if (ns == Ns.MATH) {
            switch (name) {
                case "mi", "mo", "mn", "ms", "mtext" -> {
                    return Kind.MATH_TEXT_IP;
                }
                case "annotation-xml" -> {
                    return htmlEncoding ? Kind.HTML_IP : Kind.ANNOTATION_XML;
                }
                default -> {
                }
            }
        }
        return Kind.FOREIGN;
    }

    /** A start tag processed by the "in body" rules above integration point {@code f}. */
    private Ns htmlStart(Frame f, String name, boolean selfClosing) throws Unresolved {
        if (name.equals("svg") || name.equals("math")) {
            return foreignRoot(name, selfClosing);
        }
        if (f.html == null) {
            f.html = new Html();
        }
        Html h = f.html;
        if (UNRESOLVED_START.contains(name)) {
            throw new Unresolved();
        }
        switch (name) {
            case "html", "body", "head" -> {
                return Ns.HTML;                                     // attributes merged or ignored: nothing is opened
            }
            case "a", "nobr", "button" -> {
                if (h.last(name) >= 0) {
                    throw new Unresolved();                         // the adoption agency or an implied close
                }
            }
            case "rb", "rp", "rt", "rtc" -> {
                if (h.last("ruby") >= 0) {
                    throw new Unresolved();
                }
            }
            case "li" -> listItem(h, h.last("li"));
            case "dd", "dt" -> listItem(h, Math.max(h.last("dd"), h.last("dt")));
            default -> {
            }
        }
        if (CLOSES_P.contains(name)) {
            h.closeP();
        }
        String top = h.topName();                                   // null: nothing open above the integration point
        if (HEADINGS.contains(name) && top != null && HEADINGS.contains(top)) {
            h.pop();
        }
        if (!VOID.contains(name)) {
            h.push(name);
        }
        return Ns.HTML;
    }

    /** The loop of the {@code li}, {@code dd} and {@code dt} start tags: close the nearest one unless a special element is above it. */
    private static void listItem(Html h, int target) throws Unresolved {
        if (target < 0 || Html.last(h.special) > target) {
            return;                                                 // the loop meets a special element first
        }
        // every element above the target is address, div, p or not special: the loop pops them all
        h.popThrough(target);
    }

    /** An end tag processed by the "in body" rules above integration point frame's HTML elements {@code h}. */
    private static void htmlEnd(Html h, String name) throws Unresolved {
        if (UNRESOLVED_END.contains(name)) {
            throw new Unresolved();
        }
        switch (name) {
            case "br", "body", "html", "form" -> {
                return;                                             // nothing open above the integration point closes
            }
            case "p" -> {
                h.closeP();
                return;
            }
            default -> {
            }
        }
        if (HEADINGS.contains(name)) {
            int i = Html.last(h.headings);
            if (i >= 0 && Html.last(h.scope) < i) {
                h.popThrough(i);
            }
            return;
        }
        int i = h.last(name);
        if (i < 0) {
            return;                                                 // not in scope: the integration point stops the walk
        }
        if (i == h.top()) {
            h.pop();
            return;
        }
        if (FORMATTING.contains(name)) {
            throw new Unresolved();                                 // the adoption agency algorithm
        }
        if (BLOCK_END.contains(name)) {
            int block = Html.last(h.scope);
            if (name.equals("li")) {
                block = Math.max(block, Html.last(h.listScope));
            }
            if (block > i) {
                return;                                             // not in scope
            }
            h.popThrough(i);
            return;
        }
        // any other end tag: the walk from the current node stops at a special element
        if (Math.max(Html.last(h.special), Html.last(h.adp)) > i) {
            return;
        }
        h.popThrough(i);
    }
}

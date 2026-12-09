package docsan.html;

import docsan.container.RenameMap;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.scramble.ScrambleEngine;
import docsan.url.DataUri;
import docsan.url.UrlRewriter;

import java.util.regex.Pattern;

/**
 * What a URL-bearing HTML attribute value becomes (PLAN.md 3d "Attributes", 3i "URLs"; work item M6-2). Every function
 * takes the decoded value (character references already resolved) and returns the new decoded value; the caller writes
 * it back.
 *
 * <ul>
 *   <li>{@link #url}: one URL as the browser reads it (tabs and line feeds removed, the ends stripped). A value with a
 *       scheme, a protocol-relative one, a UNC or drive path goes to the placeholder host, {@code mailto:} to the
 *       placeholder mailbox ({@link UrlRewriter#external}, which keeps a trailing slash here so a {@code base} that
 *       names a folder still does); a relative reference stays relative with every name scrambled, so it still resolves
 *       against a rewritten {@code base} the way the original resolved against the original. A fragment is scrambled
 *       as text, so it still names the element whose {@code id} is the same text. {@code javascript:} keeps its scheme
 *       word (a fixed keyword) and the body is scrambled as text, like an {@code on*} handler. {@code data:} is decoded,
 *       sanitized by its media type and encoded again ({@link DataUri}, M6-4). Any other scheme (tel, ftp, file, ...)
 *       is not a fetchable original location either way and goes to the placeholder host with its scheme dropped (3i).
 *       In an archive member (M6-4), a relative reference that leads to another member is rewritten to that member's
 *       output name ({@link UrlRewriter#member}), so links between members still resolve.</li>
 *   <li>{@link #urls}: URLs separated by white space ({@code ping}, {@code itemtype}, {@code archive}).</li>
 *   <li>{@link #srcset}: the image candidate list ("parse a srcset attribute", HTML Standard 4.8.4) parsed as a browser parses it; the
 *       descriptor grammar ({@code 2x}, {@code 100w}) is kept for values of at most 4 digits (2.2 for {@code x}), any
 *       other descriptor is scrambled, URLs as {@link #url}.</li>
 *   <li>{@link #refresh}: {@code meta http-equiv=refresh} content, {@code "<delay>[;,] [url=]<url>"} (4.2.5.3): the delay
 *       when of at most 4 digits, the separators and the {@code url=} keyword are kept, the URL as {@link #url}.</li>
 * </ul>
 */
final class HtmlUrls {
    private static final Pattern DESCRIPTOR = Pattern.compile("[0-9]{1,4}[wh]|[0-9]{1,2}(?:\\.[0-9]{1,2})?x");
    private static final Pattern DELAY = Pattern.compile("[0-9]{1,4}(?:\\.[0-9]{1,2})?");

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final UrlRewriter urls;
    private final DataUri data;
    /** The archive's names seen from this document's member; null: links are not resolved to members. */
    private final RenameMap links;

    /** URLs of a document with no archive around it whose {@code data:} URLs may hold text only (tests). */
    HtmlUrls(ScrambleEngine engine, KeptTokens kept) {
        this(engine, kept, Budget.unlimited(), DataUri.TEXT_ONLY, null);
    }

    /**
     * @param payloads what sanitizes the payload of a {@code data:} URL by its kind (M6-4)
     * @param links    the archive's member names seen from this document (null or a map with no {@code self}: none)
     */
    HtmlUrls(ScrambleEngine engine, KeptTokens kept, Budget budget, DataUri.Payloads payloads, RenameMap links) {
        this.engine = engine;
        this.kept = kept;
        this.urls = new UrlRewriter(engine, kept);
        this.data = new DataUri(engine, kept, budget, urls, payloads);
        this.links = links == null || links.self() == null ? null : links;
    }

    /** One URL (see the class comment). White space only is returned as it is. */
    String url(String value) throws SanitizeException {
        String t = browserForm(value);
        if (t.isEmpty()) {
            return value;
        }
        String scheme = UrlRewriter.scheme(t);
        if ("javascript".equals(scheme)) {
            kept.keep("javascript");
            return "javascript:" + engine.text(t.substring(t.indexOf(':') + 1));
        }
        if ("data".equals(scheme)) {
            return data.rewrite(value);
        }
        if (UrlRewriter.absolute(t)) {
            return urls.external(t, true);
        }
        if (links != null) {
            String m = urls.member(t, links.self(), links::outputNameFolding);
            if (m != null) {
                return m;
            }
        }
        return urls.relative(t);
    }

    /** The URL as a browser reads it: ASCII tab and newlines removed, leading and trailing controls and spaces cut. */
    static String browserForm(String value) {
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\t' && c != '\n' && c != '\r') {
                b.append(c);
            }
        }
        int from = 0;
        int to = b.length();
        while (from < to && b.charAt(from) <= ' ') {
            from++;
        }
        while (to > from && b.charAt(to - 1) <= ' ') {
            to--;
        }
        return b.substring(from, to);
    }

    /** URLs separated by ASCII white space; the white space stays. */
    String urls(String value) throws SanitizeException {
        StringBuilder out = new StringBuilder(value.length() + 32);
        int i = 0;
        int n = value.length();
        while (i < n) {
            int j = i;
            while (j < n && isSpace(value.charAt(j))) {
                j++;
            }
            out.append(value, i, j);
            int k = j;
            while (k < n && !isSpace(value.charAt(k))) {
                k++;
            }
            if (k > j) {
                out.append(url(value.substring(j, k)));
            }
            i = k;
        }
        return out.toString();
    }

    /** An image candidate list (see the class comment). */
    String srcset(String v) throws SanitizeException {
        StringBuilder out = new StringBuilder(v.length() + 32);
        int n = v.length();
        int i = 0;
        while (i < n) {
            int j = i;
            while (j < n && (isSpace(v.charAt(j)) || v.charAt(j) == ',')) {
                j++;
            }
            out.append(v, i, j);
            if (j >= n) {
                break;
            }
            int k = j;
            while (k < n && !isSpace(v.charAt(k))) {
                k++;
            }
            int e = k;
            while (e > j && v.charAt(e - 1) == ',') {
                e--;
            }
            out.append(url(v.substring(j, e)));
            out.append(v, e, k);
            i = k;
            if (e == k) {
                int d = i;
                int paren = 0;
                while (d < n && !(v.charAt(d) == ',' && paren == 0)) {
                    char c = v.charAt(d);
                    if (c == '(') {
                        paren++;
                    } else if (c == ')' && paren > 0) {
                        paren--;
                    }
                    d++;
                }
                out.append(descriptors(v.substring(i, d)));
                i = d;
            }
        }
        return out.toString();
    }

    private String descriptors(String d) {
        StringBuilder out = new StringBuilder(d.length());
        int i = 0;
        int n = d.length();
        while (i < n) {
            int j = i;
            while (j < n && isSpace(d.charAt(j))) {
                j++;
            }
            out.append(d, i, j);
            int k = j;
            while (k < n && !isSpace(d.charAt(k))) {
                k++;
            }
            if (k > j) {
                String tok = d.substring(j, k);
                if (DESCRIPTOR.matcher(tok).matches()) {
                    kept.keep(tok);
                    out.append(tok);
                } else {
                    out.append(engine.text(tok));
                }
            }
            i = k;
        }
        return out.toString();
    }

    /**
     * The content of a refresh {@code meta}, or null when it does not follow the grammar (the caller scrambles it as
     * text). The grammar is WHATWG 4.2.5.3: optional white space, a delay of digits and at most one fraction, optional
     * white space, an optional {@code ;} or {@code ,}, optional white space, an optional {@code url=} (any case, white
     * space allowed around the equals sign), an optional quote, and the URL.
     */
    String refresh(String v) throws SanitizeException {
        int n = v.length();
        int i = skip(v, 0);
        int d0 = i;
        while (i < n && isDigit(v.charAt(i))) {
            i++;
        }
        if (i == d0) {
            return null;
        }
        if (i < n && v.charAt(i) == '.') {
            i++;
            while (i < n && isDigit(v.charAt(i))) {
                i++;
            }
        }
        String delay = v.substring(d0, i);
        StringBuilder out = new StringBuilder(v.length() + 32);
        out.append(v, 0, d0).append(DELAY.matcher(delay).matches() ? keptWord(delay) : engine.text(delay));
        int s0 = i;
        i = skip(v, i);
        if (i >= n) {
            return out.append(v, s0, n).toString();
        }
        boolean separated = i > s0;
        if (v.charAt(i) == ';' || v.charAt(i) == ',') {
            separated = true;
            i++;
            i = skip(v, i);
        }
        if (!separated) {
            return null;
        }
        out.append(v, s0, i);
        if (i >= n) {
            return out.toString();
        }
        if (v.regionMatches(true, i, "url", 0, 3)) {
            int e = skip(v, i + 3);
            if (e < n && v.charAt(e) == '=') {
                e = skip(v, e + 1);
                kept.keep(v.substring(i, i + 3));
                out.append(v, i, e);
                i = e;
            } else {
                return null;
            }
        }
        char quote = i < n && (v.charAt(i) == '"' || v.charAt(i) == '\'') ? v.charAt(i) : '\0';
        if (quote != '\0') {
            out.append(quote);
            i++;
        }
        int end = i;
        if (quote != '\0') {
            while (end < n && v.charAt(end) != quote) {
                end++;
            }
        } else {
            end = n;
        }
        String u = url(v.substring(i, end));
        if (quote != '\0') {
            u = u.replace(String.valueOf(quote), quote == '"' ? "%22" : "%27");
        }
        out.append(u);
        if (end < n) {
            out.append(quote);
            out.append(engine.text(v.substring(end + 1)));
        }
        return out.toString();
    }

    private String keptWord(String w) {
        kept.keep(w);
        return w;
    }

    private static int skip(String v, int i) {
        while (i < v.length() && isSpace(v.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}

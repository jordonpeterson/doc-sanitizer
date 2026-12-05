package docsan.url;

import docsan.leak.KeptTokens;
import docsan.scramble.ScrambleEngine;

/**
 * File paths held in markup values (the {@code PATH} kind; work item M4-4): a data connection's source file and
 * Office data connection file, a text import's source file, a web publication's destination (ECMA-376 Part 1,
 * 18.13 connection, textPr; 18.2 webPublishItem). They name places on the author's machine or network: drive, server,
 * share, user and folder names.
 * <ul>
 *   <li>An absolute path ({@link UrlRewriter#absolute}: a drive path, a UNC path, a {@code file:} or other URL, a
 *       protocol-relative reference) points outside the document and goes to the placeholder host like an external
 *       target ({@link UrlRewriter#external}, CONTRACT C3 and 1.8: no UNC path and no original host or drive
 *       remain);</li>
 *   <li>a relative path stays relative: each segment between {@code /} or {@code \} is scrambled as a member name
 *       (stem scrambled, a known extension kept, {@link ScrambleEngine#memberName}), the separators and {@code .} and
 *       {@code ..} kept, so the same file name maps alike here, in member names and in URLs (F7).</li>
 * </ul>
 * A path held in running text (a text node, a formula's string) is text, not this kind (CONTRACT 1.8).
 */
public final class FilePaths {
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final UrlRewriter urls;

    public FilePaths(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
        this.urls = new UrlRewriter(engine, kept);
    }

    /** The output of the path {@code path} (see the class comment). */
    public String rewrite(String path) {
        if (path.isBlank()) {
            return path;
        }
        if (UrlRewriter.absolute(path)) {
            return urls.external(path);
        }
        StringBuilder out = new StringBuilder(path.length());
        int start = 0;
        for (int i = 0; i <= path.length(); i++) {
            if (i == path.length() || path.charAt(i) == '/' || path.charAt(i) == '\\') {
                out.append(segment(path.substring(start, i)));
                if (i < path.length()) {
                    out.append(path.charAt(i));
                }
                start = i + 1;
            }
        }
        return out.toString();
    }

    private String segment(String seg) {
        if (seg.isBlank() || seg.equals(".") || seg.equals("..")) {
            return seg;
        }
        String ext = ScrambleEngine.keptExtension(seg);
        if (ext != null) {
            kept.keep(ext);
        }
        return engine.memberName(seg);
    }
}

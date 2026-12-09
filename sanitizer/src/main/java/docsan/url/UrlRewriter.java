package docsan.url;

import docsan.leak.KeptTokens;
import docsan.scramble.ScrambleEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * URLs and paths that point somewhere (CONTRACT C3 and 1.8, PLAN.md 3i). Built in M3-2 for relationship targets;
 * M6-2 adds HTML and CSS. One engine for the run, so a segment scrambles the same here as in a member name or a
 * text (F7).
 * <ul>
 *   <li>{@link #external}: whatever the input says, the result is {@code https://example.invalid/<path>} with each
 *       path segment scrambled as a member name and query and fragment scrambled as text, or
 *       {@code mailto:<scrambled>@example.invalid}. The original host, drive, server and share never reach it; a
 *       UNC path, a {@code file:} URL, a drive path, a protocol-relative or relative reference all come out in the
 *       first form.</li>
 *   <li>{@link #relative}: a relative reference that resolves to nothing the caller knows stays relative, each
 *       segment scrambled as a member name ({@code .} and {@code ..} kept), query and fragment as text.</li>
 * </ul>
 * Percent escapes are decoded before scrambling and re-applied at the same positions after it (the engine keeps the
 * number of code points); characters a URI cannot hold as they are (spaces, controls, quotes, delimiters inside a
 * segment) are escaped as UTF-8 too. The words the tool writes itself ({@code https}, {@code example},
 * {@code invalid}, {@code mailto}) and the extensions a segment keeps ({@link ScrambleEngine#keptExtension}) are
 * recorded as kept, so the self-check lets them through.
 */
public final class UrlRewriter {
    /** CONTRACT 1.8: the placeholder host. */
    public static final String HOST = "example.invalid";
    private static final String HTTPS = "https://" + HOST + "/";
    private static final Pattern SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:");
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z][:|]([/\\\\].*)?$", Pattern.DOTALL);

    private enum Part { SEGMENT, QUERY, FRAGMENT, MAILBOX }

    private final ScrambleEngine engine;
    private final KeptTokens kept;

    public UrlRewriter(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    /** An external target, rewritten to the placeholder host (see the class comment). */
    public String external(String target) {
        return external(target, false);
    }

    /**
     * An external target as {@link #external(String)}; with {@code directory} a path that ends in a slash keeps it (added
     * in M6-2: a {@code base} URL that names a folder must still be one, or the relative links under it resolve to
     * another place).
     */
    public String external(String target, boolean directory) {
        String t = target.strip();
        if (t.regionMatches(true, 0, "mailto:", 0, 7)) {
            String rest = t.substring(7);
            int q = rest.indexOf('?');
            if (q >= 0) {
                rest = rest.substring(0, q);
            }
            int at = rest.indexOf('@');
            String local = at >= 0 ? rest.substring(0, at) : rest;
            kept.keep("mailto");
            kept.keep(HOST);
            return "mailto:" + scramble(local, Part.MAILBOX) + "@" + HOST;
        }
        kept.keep("https");
        kept.keep(HOST);
        String s = t.replace('\\', '/');
        String path;
        if (DRIVE.matcher(s).matches()) {
            path = s.substring(2);
        } else if (s.startsWith("//")) {
            path = afterAuthority(s.substring(2));
        } else if (SCHEME.matcher(s).find()) {
            String afterScheme = s.substring(s.indexOf(':') + 1);
            path = afterScheme.startsWith("//") ? afterAuthority(afterScheme.substring(2)) : afterScheme;
        } else {
            path = s;
        }
        String fragment = null;
        int hash = path.indexOf('#');
        if (hash >= 0) {
            fragment = path.substring(hash + 1);
            path = path.substring(0, hash);
        }
        String query = null;
        int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q + 1);
            path = path.substring(0, q);
        }
        List<String> segs = new ArrayList<>();
        boolean first = true;
        for (String seg : path.split("/", -1)) {
            boolean drive = first && seg.length() == 2 && Character.isLetter(seg.charAt(0))
                    && (seg.charAt(1) == ':' || seg.charAt(1) == '|');
            if (!seg.isEmpty()) {
                first = false;
            }
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..") || drive) {
                continue;
            }
            segs.add(scramble(seg, Part.SEGMENT));
        }
        StringBuilder out = new StringBuilder(HTTPS).append(String.join("/", segs));
        if (directory && !segs.isEmpty() && path.endsWith("/")) {
            out.append('/');
        }
        if (query != null) {
            out.append('?').append(scramble(query, Part.QUERY));
        }
        if (fragment != null) {
            out.append('#').append(scramble(fragment, Part.FRAGMENT));
        }
        return out.toString();
    }

    /** A relative reference that resolves to nothing known: kept relative, every name in it scrambled. */
    public String relative(String ref) {
        String path = ref;
        String fragment = null;
        int hash = path.indexOf('#');
        if (hash >= 0) {
            fragment = path.substring(hash + 1);
            path = path.substring(0, hash);
        }
        String query = null;
        int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q + 1);
            path = path.substring(0, q);
        }
        String[] segs = path.split("/", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < segs.length; i++) {
            if (i > 0) {
                out.append('/');
            }
            String seg = segs[i];
            out.append(seg.isEmpty() || seg.equals(".") || seg.equals("..") ? seg : scramble(seg, Part.SEGMENT));
        }
        if (query != null) {
            out.append('?').append(scramble(query, Part.QUERY));
        }
        if (fragment != null) {
            out.append('#').append(scramble(fragment, Part.FRAGMENT));
        }
        return out.toString();
    }

    /**
     * A relative reference written in the archive member {@code self} that leads to another member (added in M6-4;
     * PLAN.md 3i "Relative URL", hiding place H16): resolved against {@code self}'s folder, with {@code .} and
     * {@code ..} as a browser resolves them, and written with the same segments, each named segment replaced by the
     * last component of the output name of the folder or member it leads to ({@code outputOf}: original path to
     * output path, a folder with its trailing slash, or null). Percent escapes are decoded to look a name up and
     * re-applied at the same places; query and fragment are scrambled as text. Null when the reference is not a plain
     * relative path (a scheme, {@code //}, {@code /}, a backslash, a fragment or query only), climbs above the
     * archive, or names no member at all: the caller then scrambles it with {@link #relative}. A segment no member has
     * (review M6-4-b F3) is scrambled as a member name, and so is everything below it, while the folders that exist
     * keep their output names; the caller's {@code outputOf} may match case-insensitively.
     */
    public String member(String ref, String self, java.util.function.UnaryOperator<String> outputOf) {
        if (ref.isEmpty() || self == null || ref.startsWith("/") || ref.startsWith("\\") || ref.startsWith("#")
                || ref.startsWith("?") || ref.indexOf('\\') >= 0 || absolute(ref)) {
            return null;
        }
        String path = ref;
        String fragment = null;
        int hash = path.indexOf('#');
        if (hash >= 0) {
            fragment = path.substring(hash + 1);
            path = path.substring(0, hash);
        }
        String query = null;
        int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q + 1);
            path = path.substring(0, q);
        }
        List<String> dir = new ArrayList<>();
        int slash = self.lastIndexOf('/');
        if (slash > 0) {
            dir.addAll(List.of(self.substring(0, slash).split("/", -1)));
        }
        String[] segs = path.split("/", -1);
        StringBuilder out = new StringBuilder(ref.length() + 8);
        boolean named = false;
        // Review M6-4-b F3: a segment no member has (a missing file in a companion folder, a folder a link passes
        // through and leaves with ..) is scrambled as a member name, and so is everything below it; the folders that
        // do exist still follow their output names.
        int unresolved = 0;
        for (int i = 0; i < segs.length; i++) {
            String seg = segs[i];
            boolean last = i == segs.length - 1;
            if (i > 0) {
                out.append('/');
            }
            if (seg.equals(".")) {
                out.append(seg);
                continue;
            }
            if (seg.equals("..")) {
                if (dir.isEmpty()) {
                    return null;
                }
                dir.remove(dir.size() - 1);
                if (unresolved > 0) {
                    unresolved--;
                }
                out.append(seg);
                continue;
            }
            if (seg.isEmpty()) {
                if (last && i > 0) {
                    continue;                       // a trailing slash: the reference names a folder
                }
                return null;                        // an empty segment inside the path names nothing in an archive
            }
            Escapes.Decoded d = Escapes.decode(seg);
            if (d.text().indexOf('/') >= 0 || d.text().equals(".") || d.text().equals("..")) {
                return null;                        // an escaped separator or dot segment: not a plain path
            }
            dir.add(d.text());
            String o = null;
            if (unresolved == 0) {
                String original = String.join("/", dir);
                o = last && !path.endsWith("/") ? outputOf.apply(original) : null;
                if (o == null) {
                    o = outputOf.apply(original + "/");
                }
            }
            if (o == null) {
                unresolved++;
                out.append(scramble(seg, Part.SEGMENT));
                continue;
            }
            String bare = o.endsWith("/") ? o.substring(0, o.length() - 1) : o;
            String name = bare.substring(bare.lastIndexOf('/') + 1);
            out.append(Escapes.encode(name, d.escaped(), cp -> mustEscape(cp, Part.SEGMENT)));
            String ext = ScrambleEngine.keptExtension(d.text());
            if (ext != null && name.endsWith("." + ext)) {
                kept.keep(ext);
            }
            named = true;
        }
        if (!named) {
            return null;
        }
        if (query != null) {
            out.append('?').append(scramble(query, Part.QUERY));
        }
        if (fragment != null) {
            out.append('#').append(scramble(fragment, Part.FRAGMENT));
        }
        return out.toString();
    }

    /** A fragment written after a URL that is not rewritten as a whole (a {@code data:} URL, M6-4): scrambled as text. */
    public String fragment(String fragment) {
        return scramble(fragment, Part.FRAGMENT);
    }

    /** What follows the authority of {@code s} (the text after {@code //}): the path, query and fragment. */
    private static String afterAuthority(String s) {
        int end = s.length();
        for (char c : new char[] {'/', '?', '#'}) {
            int i = s.indexOf(c);
            if (i >= 0 && i < end) {
                end = i;
            }
        }
        return s.substring(end);
    }

    /** One piece decoded, scrambled and escaped again at the same places ({@link Escapes}). */
    private String scramble(String piece, Part part) {
        Escapes.Decoded d = Escapes.decode(piece);
        String o;
        if (part == Part.SEGMENT) {
            o = engine.memberName(d.text());
            String ext = ScrambleEngine.keptExtension(d.text());
            if (ext != null) {
                kept.keep(ext);
            }
        } else {
            o = engine.text(d.text());
        }
        return Escapes.encode(o, d.escaped(), cp -> mustEscape(cp, part));
    }

    /** Characters that cannot stand as they are in this piece of a URI (RFC 3986), or that would end it. */
    private static boolean mustEscape(int cp, Part part) {
        if (cp <= 0x20 || cp == 0x7F || cp == '%' || cp == '#' || "\"<>\\^`{|}".indexOf(cp) >= 0) {
            return true;
        }
        if (cp >= 0x80) {
            int type = Character.getType(cp);
            return Character.isSpaceChar(cp) || type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE || type == Character.PRIVATE_USE || type == Character.UNASSIGNED;
        }
        return switch (part) {
            case SEGMENT -> cp == '/' || cp == '?';
            case MAILBOX -> cp == '@' || cp == '?' || cp == '/';
            case QUERY, FRAGMENT -> false;
        };
    }

    /** The scheme of {@code ref} in lower case, or null when it has none (a drive letter is no scheme). */
    public static String scheme(String ref) {
        String s = ref.strip();
        if (DRIVE.matcher(s.replace('\\', '/')).matches()) {
            return null;
        }
        var m = SCHEME.matcher(s);
        return m.find() ? s.substring(0, m.end() - 1).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * Whether {@code ref} points outside wherever it is written: it has a scheme, starts with {@code //} or a
     * backslash (a UNC path or a protocol-relative reference), or is a drive path.
     */
    public static boolean absolute(String ref) {
        String s = ref.strip();
        return s.startsWith("//") || s.startsWith("\\") || DRIVE.matcher(s.replace('\\', '/')).matches()
                || SCHEME.matcher(s).find();
    }
}

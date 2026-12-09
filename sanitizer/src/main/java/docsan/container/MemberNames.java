package docsan.container;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.detect.TypeDetector;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;
import docsan.text.Uni;

import java.util.HashMap;
import java.util.Map;

/**
 * The output names of one archive's members (CONTRACT 1.3, C5, PLAN.md 3b, 3i). Every path component is scrambled
 * by the run's engine ({@link ScrambleEngine#text}): same length and character classes, folder depth kept. A
 * folder is named once, so every member inside it, and its own folder entry, share the new folder name; and because
 * the engine maps a unit the same way everywhere in the run, a name written elsewhere (a link in a page) scrambles to
 * the same name.
 *
 * <p><b>Extension kept.</b> A member file's extension (the text after the last dot of its file name, as Python's
 * {@code Path.suffix} reads it, {@link TypeDetector#extension}) is kept as it is, whatever it is (CONTRACT 1.3
 * "Extension ... kept"; review M2-2-a reversed M1-2's reading that only known extensions are kept). It is recorded
 * in the run's {@link KeptTokens}, so the self-check lets it survive, and only it. Folder components have no
 * extension: they are scrambled whole.
 *
 * <p><b>One name per original.</b> The engine keeps short outputs distinct only while its space is half free, so
 * two originals can come out the same ({@code 3.txt} and {@code 8.txt}, say). Output paths, folders included, are
 * compared after NFC and lower-casing (as the reader compares inputs, and as a case-insensitive file system would);
 * a component whose path is taken by another original is re-drawn in its shape among the names still free in its
 * folder ({@link ScrambleEngine#memberNameRedraw}), keeping its extension. The re-draw walks the whole shape when
 * random draws fail, so it fails (exit 70) only when every name of that shape in that folder is taken. Links follow
 * through {@link #renames}.
 *
 * <p><b>Companion folders (M6-4, hiding place H16).</b> A web page saved by Word or a browser keeps its images and
 * lists in a folder named after the page: {@code page.htm} and {@code page_files/}. A folder whose name is
 * {@code <stem>_files} (exactly; no localized form) when the same folder holds a page {@code <stem>.htm} or
 * {@code <stem>.html} ({@link #expect} lists the archive's members) is named {@code <page's output stem>_files}, so the
 * convention still holds after the page is renamed, even when the page's name was re-drawn. The word {@code files}
 * of the convention is recorded as kept; the stem is the page's scrambled one. If that name is taken, the folder is
 * named like any other.
 *
 * <p>Names are drawn in the order asked, which the archive handler makes the input order, so a seeded run names
 * alike every time (O1). Not thread-safe.
 */
public final class MemberNames {
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    /** Original folder path (no trailing slash) to its output path. */
    private final Map<String, String> folders = new HashMap<>();
    /** Normalized output path (no trailing slash) to the original path that owns it. */
    private final Map<String, String> owners = new HashMap<>();
    /** Original name, as the archive lists it, to its output name; folders also with a trailing slash. */
    private final Map<String, String> renames = new HashMap<>();
    private int renamed;
    /** Every member name of the archive ({@link #expect}), to find the page a companion folder belongs to. */
    private final java.util.Set<String> members = new java.util.HashSet<>();

    /** The suffix of a companion folder, and the extensions of the page it belongs to (M6-4). */
    static final String COMPANION = "_files";
    private static final String[] PAGE_EXTENSIONS = {".htm", ".html"};

    public MemberNames(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    /**
     * The output name of the member called {@code original} (a path with {@code /} separators; a folder entry ends
     * with {@code /}). Asking twice gives the same name.
     */
    public String name(String original) throws SanitizeException {
        String known = renames.get(original);
        if (known != null) {
            return known;
        }
        boolean folder = original.endsWith("/");
        String path = folder ? original.substring(0, original.length() - 1) : original;
        String out;
        if (folder) {
            out = folder(path) + "/";
        } else {
            int slash = path.lastIndexOf('/');
            String parentOut = slash < 0 ? "" : folder(path.substring(0, slash));
            out = component(parentOut, path.substring(slash + 1), path, true);
        }
        renames.put(original, out);
        if (!out.equals(original)) {
            renamed++;
        }
        return out;
    }

    /**
     * Tells the namer every member name of the archive before the first {@link #name} (added in M6-4), so a companion
     * folder can be named after its page whichever of the two comes first. Without it no folder is a companion.
     */
    public void expect(java.util.Collection<String> originals) {
        members.addAll(originals);
    }

    /** Originals to output names, files and folders (folders with and without the trailing slash). */
    public RenameMap renames() {
        return RenameMap.of(renames);
    }

    /** How many names asked for came out different from the original. */
    public int renamed() {
        return renamed;
    }

    /** The output path of the folder {@code path} (no trailing slash), naming its parents first. */
    private String folder(String path) throws SanitizeException {
        String known = folders.get(path);
        if (known != null) {
            return known;
        }
        int slash = path.lastIndexOf('/');
        String parentOut = slash < 0 ? "" : folder(path.substring(0, slash));
        String out = companion(parentOut, path, slash);
        if (out == null) {
            out = component(parentOut, path.substring(slash + 1), path, false);
        }
        folders.put(path, out);
        renames.putIfAbsent(path, out);
        renames.putIfAbsent(path + "/", out + "/");
        return out;
    }

    /**
     * The output path of the folder {@code path} when it is a page's companion folder (see the class comment) and the
     * name is free; otherwise null.
     */
    private String companion(String parentOut, String path, int slash) throws SanitizeException {
        String component = path.substring(slash + 1);
        if (!component.endsWith(COMPANION) || component.length() == COMPANION.length()) {
            return null;
        }
        String stem = component.substring(0, component.length() - COMPANION.length());
        String parent = slash < 0 ? "" : path.substring(0, slash + 1);
        for (String ext : PAGE_EXTENSIONS) {
            String page = parent + stem + ext;
            if (!members.contains(page)) {
                continue;
            }
            String pageOut = name(page);
            String pageName = pageOut.substring(pageOut.lastIndexOf('/') + 1);
            String outStem = pageName.substring(0, pageName.length() - ext.length());
            String prefix = parentOut.isEmpty() ? "" : parentOut + "/";
            String full = prefix + outStem + COMPANION;
            if (!free(Uni.norm(full), path)) {
                return null;
            }
            owners.put(Uni.norm(full), path);
            kept.keep(COMPANION);
            return full;
        }
        return null;
    }

    /**
     * The output path of {@code component} (a file name when {@code file}, else a folder name) under the output
     * folder {@code parentOut}, for the original {@code path}.
     */
    private String component(String parentOut, String component, String path, boolean file)
            throws SanitizeException {
        String ext = file ? TypeDetector.extension(component) : "";
        String stem = component.substring(0, component.length() - ext.length());
        if (!ext.isEmpty()) {
            kept.keep(ext.substring(1));
        }
        String prefix = parentOut.isEmpty() ? "" : parentOut + "/";
        try {
            String full = prefix + engine.text(stem) + ext;
            if (free(Uni.norm(full), path)) {
                owners.put(Uni.norm(full), path);
                return full;
            }
            String normPrefix = Uni.norm(prefix);
            String normExt = Uni.norm(ext);
            String redrawn = engine.memberNameRedraw(stem, n -> free(normPrefix + n + normExt, path));
            full = prefix + redrawn + ext;
            if (!free(Uni.norm(full), path)) {
                // A shape with a single value (nothing in the stem can change) that is taken.
                throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.SCRAMBLE_SPACE_EXHAUSTED);
            }
            owners.put(Uni.norm(full), path);
            return full;
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
    }

    /** Whether the normalized output path {@code key} is unowned or owned by {@code path} itself. */
    private boolean free(String key, String path) {
        String owner = owners.get(key);
        return owner == null || owner.equals(path);
    }
}

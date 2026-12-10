package docsan.opc;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.ScrambleEngine;
import docsan.text.Uni;
import docsan.url.Escapes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The output names of one package's parts (CONTRACT C5, PLAN.md 2.6 "Renames", 3i), and the relationship types a
 * package may use ({@code docsan/opc/part-names.rules}).
 * <ul>
 *   <li><b>Folders.</b> A folder segment the rules list is kept; any other is scrambled.</li>
 *   <li><b>Stems.</b> A file stem one of the part's relationship types lists keeps its word; an ordinal after it is
 *       renumbered (1, 2, ... per folder and word, in input order), so no digit run of the input survives (review
 *       M3-2-a). Any other stem is scrambled.</li>
 *   <li><b>Extensions.</b> Kept only when listed for the part's content type ({@link ContentTypeRules}); otherwise
 *       the type's conventional extension is written, and the content types follow.</li>
 *   <li><b>Escapes.</b> Names are scrambled with their percent escapes in place ({@link Escapes}): {@code %20}
 *       stays {@code %20}, an escaped letter becomes another escaped letter, so a name is written with exactly the
 *       characters its relationships and overrides then use.</li>
 * </ul>
 * Every kept word and extension is recorded in the run's {@link KeptTokens}. Output names, folders included, are
 * unique after decoding escapes, NFC and lower-casing: names that stay as they are are reserved first
 * ({@link #reserve}), then names are drawn in input order, and a drawn segment that would collide is re-drawn in its
 * shape among the names still free ({@link ScrambleEngine#memberNameRedraw}). A relationships part is named after its
 * source part (9.3.2). Not thread-safe; one per package.
 */
public final class PartNames {
    static final String TRANSITIONAL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String STRICT = "http://purl.oclc.org/ooxml/officeDocument/relationships/";
    /** The largest ordinal or relationship number written: six digits could equal an input token. */
    static final int MAX_NUMBER = 99_999;

    private static final Set<String> FOLDERS = new HashSet<>();
    /** Relationship type to its conventional stem words, lower case; an entry ending with '#' takes an ordinal. */
    private static final Map<String, List<String>> TYPES = new HashMap<>();

    static {
        load();
    }

    /** What reserve decided for a part's file name. */
    private record File(String stem, String ext, boolean conventional) {
    }

    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final Map<String, String> folders = new HashMap<>();
    /** Key of an output path (escapes decoded, NFC, lower case) to the original path that owns it. */
    private final Map<String, String> owners = new HashMap<>();
    private final Map<String, File> planned = new HashMap<>();
    private final Map<String, String> files = new HashMap<>();
    private final Map<String, Integer> ordinals = new HashMap<>();

    public PartNames(ScrambleEngine engine, KeptTokens kept) {
        this.engine = engine;
        this.kept = kept;
    }

    // ---- rules ----------------------------------------------------------------------------------------------------

    /** Whether {@code type} is listed exactly in the rules (no prefix match, review M3-2-a). */
    public static boolean knownType(String type) {
        return TYPES.containsKey(type);
    }

    /** Whether the folder segment {@code segment} is conventional. */
    public static boolean conventionalFolder(String segment) {
        return FOLDERS.contains(segment.toLowerCase(Locale.ROOT));
    }

    /**
     * The length of the conventional word {@code stem} starts with, for a part that relationships of {@code types}
     * point at: the whole stem for a fixed word, the word alone when an ordinal follows; -1 when not conventional.
     */
    static int conventionalWord(List<String> types, String stem) {
        String s = stem.toLowerCase(Locale.ROOT);
        for (String t : types) {
            for (String rule : TYPES.getOrDefault(t, List.of())) {
                if (rule.endsWith("#")) {
                    String word = rule.substring(0, rule.length() - 1);
                    if (s.startsWith(word) && s.substring(word.length()).chars().allMatch(c -> c >= '0' && c <= '9')) {
                        return word.length();
                    }
                } else if (s.equals(rule)) {
                    return s.length();
                }
            }
        }
        return -1;
    }

    /** Whether {@code stem} is conventional for a part that relationships of {@code types} point at. */
    public static boolean conventionalStem(List<String> types, String stem) {
        return conventionalWord(types, stem) >= 0;
    }

    private static void load() {
        try (InputStream in = PartNames.class.getResourceAsStream("/docsan/opc/part-names.rules")) {
            if (in == null) {
                throw new IllegalStateException("part-name rules missing");
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = br.readLine()) != null; ) {
                String l = line.startsWith("#") ? "" : line.strip();
                if (l.isEmpty()) {
                    continue;
                }
                String[] f = l.split("\\s+");
                switch (f[0]) {
                    case "folder" -> {
                        for (int i = 1; i < f.length; i++) {
                            FOLDERS.add(f[i].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "office" -> {
                        stems(TRANSITIONAL + f[1], f);
                        stems(STRICT + f[1], f);
                    }
                    case "transitional" -> stems(TRANSITIONAL + f[1], f);
                    case "strict" -> stems(STRICT + f[1], f);
                    case "type" -> stems(f[1], f);
                    default -> throw new IllegalStateException("bad part-name rule");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void stems(String type, String[] f) {
        List<String> l = TYPES.computeIfAbsent(type, k -> new ArrayList<>());
        for (int i = 2; i < f.length; i++) {
            if (!f[i].equals("-")) {
                l.add(f[i].toLowerCase(Locale.ROOT));
            }
        }
    }

    /** Every listed relationship type, for tests. */
    static Set<String> types() {
        return Collections.unmodifiableSet(TYPES.keySet());
    }

    // ---- naming ---------------------------------------------------------------------------------------------------

    /** The key output paths are compared by: escapes decoded, NFC, lower case. */
    private static String key(String path) {
        return PartName.trusted(path).decodedKey();
    }

    /**
     * Plans the file name of written part {@code p} (member {@code index}, of {@code contentType}, pointed at by
     * relationships of {@code types}) and reserves every output name of it that stays as it is: its folder path when
     * all segments are conventional, and its own path when its stem is conventional too. Called for every written
     * part, in input order, before any {@link #name}. Exit 8 when an ordinal would need six digits.
     */
    public void reserve(PartName p, int index, String contentType, List<String> types) throws SanitizeException {
        String file = p.fileName();
        int dot = file.lastIndexOf('.');
        String stem = dot < 0 ? file : file.substring(0, dot);
        String ext = dot < 0 ? "" : file.substring(dot + 1);
        if (!ext.isEmpty() && !ContentTypeRules.keeps(contentType, ext)) {
            ext = ContentTypeRules.conventional(contentType);
            if (ext == null) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.OPC_CONTENT_TYPE_UNKNOWN, index);
            }
        }
        int word = conventionalWord(types, stem);
        boolean conventional = word >= 0;
        if (conventional && word < stem.length()) {
            String counter = Uni.norm(p.folder()) + "\u0000" + Uni.norm(stem.substring(0, word));
            int n = ordinals.merge(counter, 1, Integer::sum);
            if (n > MAX_NUMBER) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_PACKAGE_NUMBERING);
            }
            stem = stem.substring(0, word) + n;
        }
        planned.put(p.key(), new File(stem, ext, conventional));

        String[] segs = p.name().split("/");
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < segs.length - 1; i++) {
            if (!conventionalFolder(segs[i])) {
                return;
            }
            path.append(i == 0 ? "" : "/").append(segs[i]);
            kept.keep(segs[i]);
            String fp = path.toString();
            owners.putIfAbsent(key(fp), fp);
            folders.putIfAbsent(fp, fp);
        }
        if (conventional) {
            String out = (p.folder().isEmpty() ? "" : p.folder() + "/") + stem + (ext.isEmpty() ? "" : "." + ext);
            owners.putIfAbsent(key(out), p.name());
        }
    }

    /** The output name of part {@code p} (zip form), drawn once; {@link #reserve} must have planned it. */
    public String name(PartName p) throws SanitizeException {
        String known = files.get(p.key());
        if (known != null) {
            return known;
        }
        File f = planned.get(p.key());
        if (f == null) {
            throw new IllegalStateException("part not planned");
        }
        String folder = p.folder();
        String parentOut = folder.isEmpty() ? "" : folder(folder);
        String prefix = parentOut.isEmpty() ? "" : parentOut + "/";
        String ext = f.ext().isEmpty() ? "" : "." + f.ext();
        if (!f.ext().isEmpty()) {
            kept.keep(f.ext());
        }
        String out;
        if (f.conventional()) {
            kept.keep(f.stem());
            out = prefix + f.stem() + ext;
        } else {
            out = prefix + scramble(f.stem()) + ext;
        }
        if (!free(key(out), p.name())) {
            out = redraw(prefix, f.stem(), ext, p.name());
        }
        owners.put(key(out), p.name());
        files.put(p.key(), out);
        return out;
    }

    /** The output path of folder {@code path} (no trailing slash), naming its parents first. */
    public String folder(String path) throws SanitizeException {
        String known = folders.get(path);
        if (known != null) {
            return known;
        }
        int slash = path.lastIndexOf('/');
        String parentOut = slash < 0 ? "" : folder(path.substring(0, slash));
        String prefix = parentOut.isEmpty() ? "" : parentOut + "/";
        String seg = path.substring(slash + 1);
        String out;
        if (conventionalFolder(seg)) {
            kept.keep(seg);
            out = prefix + seg;
        } else {
            out = prefix + scramble(seg);
        }
        if (!free(key(out), path)) {
            out = redraw(prefix, seg, "", path);
        }
        owners.put(key(out), path);
        folders.put(path, out);
        return out;
    }

    /**
     * The output name of the relationships part {@code original} of the part whose output name is
     * {@code sourceOut}, or of the package when null. Exit 70 if another part already has that name (no drawn name
     * can: the engine never draws the input token {@code rels}).
     */
    public String relationships(String original, String sourceOut) throws SanitizeException {
        String out = PartName.relationshipsOf(sourceOut);
        if (!free(key(out), original)) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.SCRAMBLE_SPACE_EXHAUSTED);
        }
        owners.put(key(out), original);
        kept.keep(PartName.RELS_FOLDER);
        kept.keep(PartName.RELS_EXTENSION.substring(1));
        return out;
    }

    /** {@code s} scrambled with its percent escapes in place. */
    private String scramble(String s) {
        Escapes.Decoded d = Escapes.decode(s);
        return Escapes.encode(engine.text(d.text()), d.escaped(), cp -> false);
    }

    /** A re-drawn segment of {@code stem}'s shape under {@code prefix}, with {@code ext}, free for {@code path}. */
    private String redraw(String prefix, String stem, String ext, String path) throws SanitizeException {
        Escapes.Decoded d = Escapes.decode(stem);
        String keyPrefix = key(prefix + "x").substring(0, key(prefix + "x").length() - 1);
        String keyExt = Uni.norm(ext);
        String r = engine.memberNameRedraw(d.text(), n -> free(keyPrefix + n + keyExt, path));
        String out = prefix + Escapes.encode(r, d.escaped(), cp -> false) + ext;
        if (!free(key(out), path)) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.SCRAMBLE_SPACE_EXHAUSTED);
        }
        return out;
    }

    private boolean free(String key, String path) {
        String owner = owners.get(key);
        return owner == null || owner.equals(path);
    }
}

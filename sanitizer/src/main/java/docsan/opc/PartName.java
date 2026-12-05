package docsan.opc;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.Uni;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The name of a part of an OPC package (ECMA-376 Part 2, 6.2.2), held exactly as the zip names it, without the
 * leading slash ({@code word/media/image1.png} for the part name {@code /word/media/image1.png}). Readers map a part
 * name to its zip item by dropping the slash and nothing else (System.IO.Packaging, LibreOffice; review M3-2-a), so a
 * member {@code red%20dot.png} is the part {@code /red%20dot.png} and a target must say {@code red%20dot.png}: names
 * and targets are matched as text, and percent escapes are decoded only as a fallback ({@link #decodedKey()}). Two
 * part names are the same part when they are equal after NFC and lower-casing (6.2.2.3 compares them without regard
 * to ASCII case; the zip reader already refuses two members equal that way), so {@link #equals} compares
 * {@link #key()}. Immutable.
 */
public final class PartName {
    /** The folder of relationships parts (ECMA-376 Part 2, 9.3). */
    public static final String RELS_FOLDER = "_rels";
    /** The extension of relationships parts. */
    public static final String RELS_EXTENSION = ".rels";

    private final String name;
    private final String key;

    private PartName(String name) {
        this.name = name;
        this.key = Uni.norm(name);
    }

    /**
     * The part a package member called {@code member} holds. Exit 5 ({@link LogCode#OPC_PART_NAME_INVALID} with
     * {@code index}) for a name that is no part name: an empty segment, or a segment that is empty or ends with a
     * dot (6.2.2.2). The zip reader has already refused absolute names, {@code ..}, backslashes and the like.
     */
    public static PartName ofMember(String member, int index) throws SanitizeException {
        if (member.isEmpty() || member.endsWith("/")) {
            throw invalid(index);
        }
        for (String seg : member.split("/", -1)) {
            if (seg.isEmpty() || seg.endsWith(".")) {
                throw invalid(index);
            }
        }
        return new PartName(member);
    }

    /** A name the caller has already checked (a rule, a test). */
    static PartName trusted(String name) {
        return new PartName(name);
    }

    private static SanitizeException invalid(int index) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_PART_NAME_INVALID, index);
    }

    /** The name as the zip names it, without the leading slash. */
    public String name() {
        return name;
    }

    /** NFC and lower case: what equal part names share. */
    public String key() {
        return key;
    }

    /** {@link #key()} with percent escapes decoded (UTF-8): only for matching a reference that no name matches. */
    public String decodedKey() {
        String d = unescape(name);
        return d == null ? key : Uni.norm(d);
    }

    /** The folder, without a trailing slash; empty at the package root. */
    public String folder() {
        int slash = name.lastIndexOf('/');
        return slash < 0 ? "" : name.substring(0, slash);
    }

    /** The last segment. */
    public String fileName() {
        return name.substring(name.lastIndexOf('/') + 1);
    }

    /**
     * The extension as OPC reads it (6.2.3, the {@code Default} lookup): the text after the last dot of the last
     * segment, without the dot, even when the dot is its first character ({@code rels} for {@code _rels/.rels});
     * empty when the segment has no dot.
     */
    public String extension() {
        String f = fileName();
        int dot = f.lastIndexOf('.');
        return dot < 0 ? "" : f.substring(dot + 1);
    }

    /** Whether this is a relationships part: {@code <folder>/_rels/<name>.rels} (9.3.2). */
    public boolean isRelationships() {
        String f = folder();
        String last = f.substring(f.lastIndexOf('/') + 1);
        return last.equalsIgnoreCase(RELS_FOLDER) && fileName().regionMatches(true,
                fileName().length() - RELS_EXTENSION.length(), RELS_EXTENSION, 0, RELS_EXTENSION.length());
    }

    /** Whether this is the package relationships part {@code _rels/.rels}. */
    public boolean isPackageRelationships() {
        return key.equals(RELS_FOLDER + "/" + RELS_EXTENSION);
    }

    /**
     * The name of the part whose relationships this relationships part holds ({@code word/document.xml} for
     * {@code word/_rels/document.xml.rels}); null for the package relationships part. Only for
     * {@link #isRelationships()}.
     */
    public String sourceName() {
        if (isPackageRelationships()) {
            return null;
        }
        String f = folder();
        int slash = f.lastIndexOf('/');
        String sourceFolder = slash < 0 ? "" : f.substring(0, slash);
        String file = fileName();
        String sourceFile = file.substring(0, file.length() - RELS_EXTENSION.length());
        return sourceFolder.isEmpty() ? sourceFile : sourceFolder + "/" + sourceFile;
    }

    /** The relationships part name of the part {@code source} (zip form), or of the package when null (9.3.2). */
    public static String relationshipsOf(String source) {
        if (source == null) {
            return RELS_FOLDER + "/" + RELS_EXTENSION;
        }
        int slash = source.lastIndexOf('/');
        String folder = slash < 0 ? "" : source.substring(0, slash + 1);
        return folder + RELS_FOLDER + "/" + source.substring(slash + 1) + RELS_EXTENSION;
    }

    /**
     * The part name an internal relationship target points at, in zip form, or null when the target is no plain
     * reference to a part (9.3.3 and RFC 3986 5.2): {@code sourceFolder} is the source part's folder (empty for the
     * package). An absolute target is taken from the package root; dot segments are removed; everything else is kept
     * as written, escapes included (the class comment). A target with a scheme, an authority, a query, a fragment or
     * a backslash, or one that leaves the package root, gives null.
     */
    public static String resolve(String sourceFolder, String target) {
        String t = target;
        if (t.isEmpty() || t.indexOf('?') >= 0 || t.indexOf('#') >= 0 || t.indexOf('\\') >= 0
                || t.startsWith("//") || t.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            return null;
        }
        List<String> out = new ArrayList<>();
        if (!t.startsWith("/") && !sourceFolder.isEmpty()) {
            out.addAll(List.of(sourceFolder.split("/")));
        }
        for (String seg : t.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                if (out.isEmpty()) {
                    return null;
                }
                out.remove(out.size() - 1);
            } else {
                out.add(seg);
            }
        }
        if (out.isEmpty() || t.endsWith("/")) {
            return null;
        }
        return String.join("/", out);
    }

    /** Percent escapes decoded as UTF-8; null when an escape is malformed or the bytes are not UTF-8. */
    static String unescape(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '%') {
                if (i + 2 >= raw.length) {
                    return null;
                }
                int hi = Character.digit(raw[i + 1], 16);
                int lo = Character.digit(raw[i + 2], 16);
                if (hi < 0 || lo < 0) {
                    return null;
                }
                b.write(hi << 4 | lo);
                i += 2;
            } else {
                b.write(raw[i]);
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b.toByteArray())).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PartName p && p.key.equals(key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    /** The part name's index-free description for tests; never logged (part names are content). */
    @Override
    public String toString() {
        return "/" + name;
    }
}

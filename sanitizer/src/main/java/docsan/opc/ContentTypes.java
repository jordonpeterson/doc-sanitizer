package docsan.opc;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The content types of a package ({@code [Content_Types].xml}, ECMA-376 Part 2, 10.1.2): defaults by extension and
 * overrides by part name. A part's type is its override if there is one, else the default for its extension (both
 * compared without regard to case). Override part names are matched with member names as text, as readers match
 * them ({@link PartName}); escapes are decoded only when no name matches. Read once with {@link #parse}; written
 * again with {@link #write} from the written parts and their types (CONTRACT 1.8: regenerated), so overrides follow
 * renames, entries for parts that are gone are dropped, and every written part still has its type.
 */
public final class ContentTypes {
    /** The member name and namespace (ECMA-376 Part 2, 10.1.2.1). */
    public static final String NAME = "[Content_Types].xml";
    public static final String NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    /** The content type of relationships parts (9.3.1). */
    public static final String RELATIONSHIPS = "application/vnd.openxmlformats-package.relationships+xml";

    record Default(String extension, String contentType) {
    }

    record Override(String partName, String contentType) {
    }

    /** A part as it is written: its input name, its output name (zip form), its content type. */
    public record Written(PartName input, String output, String contentType) {
    }

    private final List<Default> defaults;
    private final Map<String, Default> byExtension = new HashMap<>();
    private final Map<String, Override> byPart = new HashMap<>();
    /** Overrides by decoded part name; null where two overrides decode alike (no fallback then). */
    private final Map<String, Override> byDecoded = new HashMap<>();

    private ContentTypes(List<Default> defaults) {
        this.defaults = defaults;
    }

    /**
     * Reads the part (member {@code index}). Exit 5 when it is not well-formed or breaks 10.1.2: a root other than
     * {@code Types}, a {@code Default} without {@code Extension} or {@code ContentType}, an {@code Override}
     * without {@code PartName} or {@code ContentType}, a part name that is not absolute, an extension or part given
     * twice.
     */
    public static ContentTypes parse(byte[] part, int index, Budget budget) throws SanitizeException {
        List<Default> ds = new ArrayList<>();
        ContentTypes ct = new ContentTypes(ds);
        Set<String> ambiguous = new HashSet<>();
        for (PlumbingXml.Child c : PlumbingXml.children(part, NS, "Types", LogCode.OPC_CONTENT_TYPES_INVALID, index,
                budget)) {
            String type = c.attr("ContentType");
            if (c.localName().equals("Default")) {
                String ext = c.attr("Extension");
                if (ext == null || type == null) {
                    throw invalid(index);
                }
                Default d = new Default(ext, type);
                if (ct.byExtension.putIfAbsent(ext.toLowerCase(Locale.ROOT), d) != null) {
                    throw invalid(index);
                }
                ds.add(d);
            } else if (c.localName().equals("Override")) {
                String name = c.attr("PartName");
                if (name == null || type == null || !name.startsWith("/") || name.length() < 2) {
                    throw invalid(index);
                }
                PartName p = PartName.trusted(name.substring(1));
                Override o = new Override(p.name(), type);
                if (ct.byPart.putIfAbsent(p.key(), o) != null) {
                    throw invalid(index);
                }
                if (ct.byDecoded.putIfAbsent(p.decodedKey(), o) != null) {
                    ambiguous.add(p.decodedKey());
                }
            }
        }
        for (String k : ambiguous) {
            ct.byDecoded.put(k, null);
        }
        return ct;
    }

    private static SanitizeException invalid(int index) {
        return new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_CONTENT_TYPES_INVALID, index);
    }

    /** The override of {@code p}: by name as text, else by decoded name; null when none. */
    private Override overrideOf(PartName p) {
        Override o = byPart.get(p.key());
        return o != null ? o : byDecoded.get(p.decodedKey());
    }

    /** The content type of {@code p}, or null when neither an override nor a default gives one. */
    public String typeOf(PartName p) {
        Override o = overrideOf(p);
        if (o != null) {
            return o.contentType();
        }
        Default d = byExtension.get(p.extension().toLowerCase(Locale.ROOT));
        return d == null ? null : d.contentType();
    }

    /** Whether {@code p} has an override. */
    public boolean overridden(PartName p) {
        return overrideOf(p) != null;
    }

    /**
     * The regenerated part for {@code written}, in input order. A part that had an override keeps one, with its
     * output name written exactly as the member is named. Any other part is typed by a default for its output
     * extension: the input's default when it gives the part's type, else a new default when no default has that
     * extension yet, else an override. Input defaults no written part uses are dropped.
     */
    public byte[] write(List<Written> written) {
        Map<String, Default> added = new LinkedHashMap<>();
        Set<String> usedInput = new HashSet<>();
        List<Written> overrides = new ArrayList<>();
        for (Written w : written) {
            if (overridden(w.input())) {
                overrides.add(w);
                continue;
            }
            String ext = extension(w.output());
            String key = ext.toLowerCase(Locale.ROOT);
            Default in = byExtension.get(key);
            Default made = added.get(key);
            if (ext.isEmpty()) {
                overrides.add(w);
            } else if (in != null) {
                if (in.contentType().equalsIgnoreCase(w.contentType())) {
                    usedInput.add(key);
                } else {
                    overrides.add(w);
                }
            } else if (made == null) {
                added.put(key, new Default(ext, w.contentType()));
            } else if (!made.contentType().equalsIgnoreCase(w.contentType())) {
                overrides.add(w);
            }
        }
        StringBuilder out = new StringBuilder(PlumbingXml.DECLARATION);
        out.append("<Types xmlns=\"").append(NS).append("\">");
        for (Default d : defaults) {
            if (usedInput.contains(d.extension().toLowerCase(Locale.ROOT))) {
                writeDefault(out, d);
            }
        }
        for (Default d : added.values()) {
            writeDefault(out, d);
        }
        for (Written w : overrides) {
            out.append("<Override PartName=\"");
            PlumbingXml.attr(out, "/" + w.output());
            out.append("\" ContentType=\"");
            PlumbingXml.attr(out, w.contentType());
            out.append("\"/>");
        }
        out.append("</Types>");
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeDefault(StringBuilder out, Default d) {
        out.append("<Default Extension=\"");
        PlumbingXml.attr(out, d.extension());
        out.append("\" ContentType=\"");
        PlumbingXml.attr(out, d.contentType());
        out.append("\"/>");
    }

    /** The OPC extension of a zip-form name (after the last dot of the last segment), empty when none. */
    static String extension(String name) {
        String f = name.substring(name.lastIndexOf('/') + 1);
        int dot = f.lastIndexOf('.');
        return dot < 0 ? "" : f.substring(dot + 1);
    }

    /** The media type of a content type in lower case, without parameters ({@code type/subtype}). */
    public static String mediaType(String contentType) {
        int semi = contentType.indexOf(';');
        return (semi >= 0 ? contentType.substring(0, semi) : contentType).strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Whether parts of this content type are XML (RFC 7303: {@code application/xml}, {@code text/xml},
     * {@code +xml}).
     */
    public static boolean xml(String contentType) {
        String m = mediaType(contentType);
        return m.equals("application/xml") || m.equals("text/xml") || m.endsWith("+xml");
    }
}

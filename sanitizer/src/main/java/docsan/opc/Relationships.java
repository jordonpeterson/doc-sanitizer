package docsan.opc;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * One relationships part (ECMA-376 Part 2, 9.3): its relationships in document order, each with its id, type,
 * target and mode, and for an internal target the part it resolves to. Read with {@link #parse}; written again with
 * {@link #write} from what the package plan decided for each relationship (CONTRACT 1.8: regenerated), so removed
 * targets are dropped and renamed and external targets rewritten.
 */
public final class Relationships {
    public static final String NS = "http://schemas.openxmlformats.org/package/2006/relationships";

    /**
     * One relationship.
     *
     * @param id       {@code Id}
     * @param type     {@code Type}, a URI
     * @param target   {@code Target} as written
     * @param external {@code TargetMode="External"}
     * @param resolved for an internal target, the part name it resolves to (zip form), or null when it resolves to
     *                 no part name; the part may still not exist
     */
    public record Relationship(String id, String type, String target, boolean external, String resolved) {
    }

    /** What a relationship becomes in the output: dropped (null from the plan), or these values. */
    public record Written(String id, String target) {
    }

    private final int index;
    private final PartName part;
    private final String source;
    private final List<Relationship> list;

    private Relationships(int index, PartName part, String source, List<Relationship> list) {
        this.index = index;
        this.part = part;
        this.source = source;
        this.list = list;
    }

    /**
     * Reads relationships part {@code part} (member {@code index}), whose source part is {@code source} (zip form;
     * null for the package). Exit 5 when it is not well-formed or breaks 9.3: a root other than
     * {@code Relationships}, a relationship without {@code Id}, {@code Type} or {@code Target}, an id given twice, a
     * {@code TargetMode} other than {@code Internal} or {@code External}.
     */
    public static Relationships parse(byte[] bytes, PartName part, String source, int index, Budget budget)
            throws SanitizeException {
        String folder = "";
        if (source != null) {
            int slash = source.lastIndexOf('/');
            folder = slash < 0 ? "" : source.substring(0, slash);
        }
        List<Relationship> list = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (PlumbingXml.Child c : PlumbingXml.children(bytes, NS, "Relationships",
                LogCode.OPC_RELATIONSHIPS_INVALID, index, budget)) {
            if (!c.localName().equals("Relationship")) {
                continue;
            }
            String id = c.attr("Id");
            String type = c.attr("Type");
            String target = c.attr("Target");
            String mode = c.attr("TargetMode");
            if (id == null || type == null || target == null || !ids.add(id)
                    || (mode != null && !mode.equals("Internal") && !mode.equals("External"))) {
                throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_RELATIONSHIPS_INVALID, index);
            }
            boolean external = "External".equals(mode);
            list.add(new Relationship(id, type, target, external,
                    external ? null : PartName.resolve(folder, target)));
        }
        return new Relationships(index, part, source, list);
    }

    /** The member index of this relationships part. */
    public int index() {
        return index;
    }

    public PartName part() {
        return part;
    }

    /** The source part (zip form), or null for the package relationships. */
    public String source() {
        return source;
    }

    public List<Relationship> list() {
        return List.copyOf(list);
    }

    /**
     * The regenerated part: each relationship as {@code plan} writes the one at that position, in input order; null
     * drops it. Only {@code Id}, {@code Type}, {@code Target} and {@code TargetMode} are written.
     */
    public byte[] write(IntFunction<Written> plan) {
        StringBuilder out = new StringBuilder(PlumbingXml.DECLARATION);
        out.append("<Relationships xmlns=\"").append(NS).append("\">");
        for (int i = 0; i < list.size(); i++) {
            Relationship r = list.get(i);
            Written w = plan.apply(i);
            if (w == null) {
                continue;
            }
            out.append("<Relationship Id=\"");
            PlumbingXml.attr(out, w.id());
            out.append("\" Type=\"");
            PlumbingXml.attr(out, r.type());
            out.append("\" Target=\"");
            PlumbingXml.attr(out, w.target());
            out.append('"');
            if (r.external()) {
                out.append(" TargetMode=\"External\"");
            }
            out.append("/>");
        }
        out.append("</Relationships>");
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
}

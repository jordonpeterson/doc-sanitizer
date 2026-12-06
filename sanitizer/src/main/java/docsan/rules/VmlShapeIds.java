package docsan.rules;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.xml.ElementPath;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Office's VML shape ids and the blocks a drawing numbers them in (work item M4-4, reviews M4-4-a and c). Office
 * numbers a drawing's shapes {@code block * 1024 + n} and lists the drawing's blocks in {@code o:idmap/@data}
 * (ECMA-376 Part 4, idmap: a comma-separated list of block numbers; [MS-ODRAW] 2.2.2 OfficeArtFDGG clusters). A shape
 * id of Office's form ({@link Keep#vmlShapeId}) is kept only when its block is listed by the {@code o:idmap} of the
 * part it stands in, when that part has one; any other id is scrambled as text. Worksheets name their controls',
 * objects' and notes' shapes by number ({@code shapeId}), so their handlers ask the sheet's VML parts which numbers
 * stay ({@link #keptNumbers}).
 */
public final class VmlShapeIds {
    static final String O = "urn:schemas-microsoft-com:office:office";
    private static final QName IDMAP = new QName(O, "idmap");
    private static final QName DATA = new QName("", "data");

    private VmlShapeIds() {
    }

    /** The number of a shape id of Office's form. */
    public static long number(String id) {
        return Long.parseLong(id.substring(8));
    }

    /** Whether the shape id {@code id} (of Office's form) is in one of {@code blocks}. */
    public static boolean inBlocks(String id, Set<Long> blocks) {
        return Keep.vmlShapeId(id) && blocks.contains(number(id) / 1024);
    }

    /**
     * The blocks every {@code o:idmap} of {@code part} lists (an entry that is not a number of at most six digits
     * lists nothing), or null when the part has no {@code o:idmap}.
     */
    public static Set<Long> idmap(byte[] part, Budget budget) throws SanitizeException {
        if (!mentions(part, "idmap")) {
            return null;
        }
        Set<Long> blocks = null;
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s && s.name().equals(IDMAP)) {
                if (blocks == null) {
                    blocks = new TreeSet<>();
                }
                for (XmlToken.Attr a : s.attributes()) {
                    if (a.name().equals(DATA)) {
                        for (String e : a.value().split("[,\\s]+")) {
                            if (e.matches("[0-9]{1,6}")) {
                                blocks.add(Long.parseLong(e));
                            }
                        }
                    }
                }
            }
        }
        return blocks;
    }

    /**
     * The shape numbers (as written) a VML part keeps: every attribute value of Office's shape id form whose block its
     * {@code o:idmap} lists (any block when it has none). A worksheet keeps a {@code shapeId} only when one of its VML
     * parts keeps that number, so the two still name each other; any other {@code shapeId} is scrambled as text, as
     * the digit unit of a scrambled id is.
     */
    public static Set<String> keptNumbers(byte[] vml, Budget budget) throws SanitizeException {
        Set<Long> blocks = idmap(vml, budget);
        Set<String> out = new LinkedHashSet<>();
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(vml), budget);
        ElementPath path = c.path();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s && path.depth() > 0) {
                for (XmlToken.Attr a : s.attributes()) {
                    String v = a.value();
                    if (Keep.vmlShapeId(v) && (blocks == null || inBlocks(v, blocks))) {
                        out.add(v.substring(8));
                    }
                }
            }
        }
        return out;
    }

    /** Whether {@code part} holds the ASCII word {@code w}, in UTF-8 or UTF-16 (either byte order). */
    private static boolean mentions(byte[] part, String w) {
        byte[] a = w.getBytes(StandardCharsets.US_ASCII);
        return indexOf(part, a, 1, 0) || indexOf(part, a, 2, 0) || indexOf(part, a, 2, 1);
    }

    private static boolean indexOf(byte[] h, byte[] n, int stride, int shift) {
        int len = n.length * stride;
        outer:
        for (int i = 0; i + len <= h.length; i++) {
            for (int k = 0; k < n.length; k++) {
                int at = i + k * stride + (stride == 2 ? shift : 0);
                if (at >= h.length || h[at] != n[k]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}

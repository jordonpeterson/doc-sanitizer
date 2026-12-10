package docsan.ooxml.common;

import java.nio.charset.StandardCharsets;

/**
 * The placeholder of an embedded PDF (work item H-1d): one blank US Letter page, written from constants (ISO
 * 32000-1:2008, 7.5 File Structure: header, body, cross-reference table, trailer; 7.7.2 Document Catalog, 7.7.3.2 Page
 * Tree Nodes, 7.7.3.3 Page Objects: a page with no {@code Contents} is blank; {@code Resources} given empty). The
 * cross-reference offsets are computed from the constant body, so every byte is the same in every run. Nothing of the
 * input is read but its first bytes, to tell that it is a PDF ({@link #isPdf}).
 */
final class PdfPlaceholder {
    /** {@code %PDF-} (ISO 32000-1, 7.5.2 File Header). */
    private static final byte[] HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private static final byte[] BYTES = build();

    private PdfPlaceholder() {
    }

    static boolean isPdf(byte[] head) {
        return head.length >= HEADER.length && java.util.Arrays.equals(head, 0, HEADER.length, HEADER, 0,
                HEADER.length);
    }

    /** The placeholder (a copy). */
    static byte[] bytes() {
        return BYTES.clone();
    }

    private static byte[] build() {
        String[] objects = {
            "<</Type/Catalog/Pages 2 0 R>>",
            "<</Type/Pages/Kids[3 0 R]/Count 1>>",
            "<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Resources<<>>>>"};
        StringBuilder s = new StringBuilder("%PDF-1.4\n");
        int[] offsets = new int[objects.length];
        for (int i = 0; i < objects.length; i++) {
            offsets[i] = s.length();
            s.append(i + 1).append(" 0 obj\n").append(objects[i]).append("\nendobj\n");
        }
        int xref = s.length();
        s.append("xref\n0 ").append(objects.length + 1).append('\n');
        s.append("0000000000 65535 f \n");            // 7.5.4: each entry exactly 20 bytes
        for (int o : offsets) {
            s.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", o));
        }
        s.append("trailer\n<</Size ").append(objects.length + 1).append("/Root 1 0 R>>\nstartxref\n").append(xref)
                .append("\n%%EOF\n");
        return s.toString().getBytes(StandardCharsets.US_ASCII);
    }
}

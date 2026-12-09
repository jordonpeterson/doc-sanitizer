package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Review M6-4-a F1, F2, F3, b-F2: pass 1 reads a {@code data:} body whole, as the handler decodes it, and learns where
 * a wrapped body's lines cut its words. Hand-made pages; invented words.
 */
public class DataUrlsTest {
    private static String wrap(String b64, int width, String sep) {
        StringBuilder w = new StringBuilder();
        for (int i = 0; i < b64.length(); i += width) {
            if (i > 0) {
                w.append(sep);
            }
            w.append(b64, i, Math.min(b64.length(), i + width));
        }
        return w.toString();
    }

    private static byte[] page(String url) {
        return ("<!DOCTYPE html><p>x</p><a href=\"" + url + "\">y</a>").getBytes(StandardCharsets.UTF_8);
    }

    private static OriginalTokens collect(byte[] page) throws Exception {
        return OriginalTokens.collect(Blob.of(page), new LayerWalker(true), Budget.unlimited());
    }

    private static final String TEXT = "Quillborne Vantreck Marrowpins Brannoway Ostrelline Plovercorp Tessaly "
            + "Brindlemoor Harrowgate Quillborne Vantreck Marrowpins Brannoway Ostrelline";

    @Test
    public void aWrappedBodyIsDecodedWholeAndItsLineBreaksAreKnown() {
        String b64 = Base64.getEncoder().encodeToString(TEXT.getBytes(StandardCharsets.UTF_8));
        byte[] d = page("data:text/plain;base64," + wrap(b64, 76, "\r\n"));
        List<DataUrls.Found> found = DataUrls.find(d);
        Check.eq(1, found.size(), "one URL");
        DataUrls.Found f = found.get(0);
        Check.eq(TEXT, new String(f.payload(), StandardCharsets.UTF_8), "the payload, whole");
        Check.eq(List.of(57, 114), new ArrayList<>(f.breaks()), "a 76-character line is 57 bytes");
        List<String> cuts = new ArrayList<>();
        DataUrls.cuts(f, new LayerSink() {
            @Override
            public void text(CharSequence decoded, LayerKind kind, int partIndex, long offset) {
            }

            @Override
            public void legacy(Charset cs) {
            }

            @Override
            public void cut(String unit, int offset) {
                cuts.add(unit + "@" + offset);
            }
        });
        for (String c : cuts) {
            String unit = c.substring(0, c.indexOf('@'));
            int k = Integer.parseInt(c.substring(c.indexOf('@') + 1));
            Check.isTrue(TEXT.contains(unit) && k > 0 && k < unit.length(), "a unit cut inside: " + c);
        }
        Check.isTrue(cuts.size() <= 2, "at most one unit per break: " + cuts);
        // Lines shorter than a leak checker decodes, or not starting at a multiple of four, cut nothing.
        Check.isTrue(DataUrls.find(page("data:text/plain;base64," + wrap(b64, 8, "\n"))).get(0).breaks().isEmpty(),
                "8-character lines are never decoded alone");
    }

    @Test
    public void theWordsOfAWrappedPayloadJoinTheInputTokens() throws Exception {
        String b64 = Base64.getEncoder().encodeToString(TEXT.getBytes(StandardCharsets.UTF_8));
        for (int width : new int[] {8, 10, 76}) {
            OriginalTokens t = collect(page("data:text/plain;base64," + wrap(b64, width, "\n")));
            for (String w : new String[] {"quillborne", "vantreck", "harrowgate", "ostrelline"}) {
                Check.isTrue(t.contains(w), w + " is an input token, wrapped at " + width);
            }
        }
        OriginalTokens pct = collect(page("data:,Quill%0Aborne%20Ves\ttreck"));
        Check.isTrue(pct.contains("vestreck"), "tab removed as the URL parser removes it");
    }

    @Test
    public void aWrappedArchiveIsReadAsOneAndItsMembersJoinTheTokens() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes.txt", "Quillborne owes Vantreck seventeen marrowpins".getBytes(StandardCharsets.UTF_8));
        String b64 = Base64.getEncoder().encodeToString(z.bytes());
        for (int width : new int[] {60, 64, 76}) {
            OriginalTokens t = collect(page("data:application/zip;base64," + wrap(b64, width, "\r\n")));
            Check.isTrue(t.contains("marrowpins") && t.contains("notes"), "member and name read, wrapped at " + width);
        }
    }

    @Test
    public void aDeclaredLegacyCharsetIsReadAndReported() throws Exception {
        byte[] cyr = "Квиллборн Вантрек".getBytes(Charset.forName("windows-1251"));
        String b64 = Base64.getEncoder().encodeToString(cyr);
        OriginalTokens t = collect(page("data:text/plain;charset=windows-1251;base64," + b64));
        Check.isTrue(t.contains("квиллборн"), "read in its charset");
        Check.isTrue(t.legacyCharsets().contains(Charset.forName("windows-1251")), "reported for the engine's pools");
        byte[] le = "Quillborne".getBytes(StandardCharsets.UTF_16LE);
        Check.isTrue(collect(page("data:text/plain;charset=utf-16le;base64," + Base64.getEncoder().encodeToString(le)))
                .contains("quillborne"), "UTF-16 read in its byte order");
    }
}

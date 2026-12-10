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

    // ---- review M6-4-c ------------------------------------------------------------------------------------------

    /** What a walk gives its sink, joined. */
    private static String readings(LayerWalker w, byte[] doc) throws Exception {
        StringBuilder all = new StringBuilder();
        w.walk(Blob.of(doc), new LayerSink() {
            @Override
            public void text(CharSequence decoded, LayerKind kind, int partIndex, long offset) {
                all.append(decoded).append('\n');
            }

            @Override
            public void legacy(Charset cs) {
            }
        }, Budget.unlimited());
        return all.toString().toLowerCase(java.util.Locale.ROOT);
    }

    @Test
    public void pass3ReadsThePayloadOfAUtf16Page() throws Exception {
        // c-F2: in a UTF-16 document whose base64 run the tool wrote (and pass 3 blanks), the payload must still be
        // decoded, or a payload left in clear by a faulty handler goes unseen.
        String text = "Quillborne Vantreck 4471902 owes Marrowpins 31 Brannoway 77 Ostrelline";
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        Check.isTrue(Decoders.blob(b64), "precondition: a run pass 3 blanks");
        for (Charset cs : new Charset[] {StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE}) {
            String page = "\uFEFF<!DOCTYPE html><p>x</p><a href=\"data:text/plain;base64," + b64 + "\">y</a>";
            byte[] doc = page.getBytes(cs);
            KeptTokens kept = new KeptTokens();
            int mark = kept.mark();
            kept.encoded(b64);
            kept.place(doc, mark, 2, cs.equals(StandardCharsets.UTF_16LE));
            Check.isTrue(kept.blanks(java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(doc))) != null, "recorded in " + cs);
            String read = readings(new LayerWalker(true).withBlanks(kept::blanks), doc);
            Check.isTrue(read.contains("quillborne") && read.contains("ostrelline"),
                    "the payload is read in " + cs + ": " + read);
            Check.isFalse(read.contains(b64.toLowerCase(java.util.Locale.ROOT)), "the run itself is blanked in " + cs);
        }
    }

    @Test
    public void pass1DoesNotReadADecodedPayloadsBase64AsWords() throws Exception {
        // c-F1: the input's base64 of an image (any run) or of a long mixed run is an encoding; its decoded layer is
        // what counts, as pass 3 treats the runs the tool writes. Other runs are read as a leak checker reads them.
        byte[] png = docsan.image.ImageKit.png(64, 48, 8, 2, false, null);
        String b64 = Base64.getEncoder().encodeToString(png);
        OriginalTokens t = collect(page("data:image/png;base64," + b64));
        Check.isFalse(t.contains("ivborw"), "the PNG header's base64 is no input word");
        Check.isFalse(t.contains("kggoaaaansuheugaaaeaaaaawcaiaaad") || t.contains("kggoaaaansuheug"),
                "nor its continuation");
        String txt = Base64.getEncoder().encodeToString(TEXT.getBytes(StandardCharsets.UTF_8));
        OriginalTokens u = collect(page("data:text/plain;base64," + txt));
        Check.isTrue(u.contains("quillborne"), "a text payload is read");
    }

    /**
     * H-4a: the characters of a payload that a short (readable) base64 run stands for are reported as positions that
     * must change; a run a leak checker blanks reports none.
     */
    @Test
    public void aReadableBase64RunReportsTheCharactersItStandsFor() throws Exception {
        String json = "{\"owner\":\"Zorbwick46\"}";
        String b64 = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        Check.isTrue(b64.length() < 40, "a short run");
        OriginalTokens t = collect(page("data:application/json;base64," + b64));
        java.util.Map<String, int[]> d = t.differs();
        Check.isTrue(d.containsKey("owner") && d.containsKey("Zorbwick") && d.containsKey("46"), "units " + d.keySet());
        Check.eq(List.of(0, 1, 2, 3, 4), java.util.stream.IntStream.of(d.get("owner")).boxed().toList(), "every position");
        Check.eq(List.of(0, 1), java.util.stream.IntStream.of(d.get("46")).boxed().toList(), "the digits");
        // A long, mixed run is blanked by a leak checker; its characters are not words there.
        StringBuilder big = new StringBuilder("{\"owner\":\"");
        for (int i = 0; i < 40; i++) {
            big.append("Zorbwick").append(i).append(' ');
        }
        String longB64 = Base64.getEncoder().encodeToString((big + "\"}").getBytes(StandardCharsets.UTF_8));
        Check.isTrue(Decoders.blob(longB64), "a blanked run");
        Check.eq(java.util.Map.of(), collect(page("data:application/json;base64," + longB64)).differs(), "nothing to keep apart");
        // Percent text has no base64 run at all.
        Check.eq(java.util.Map.of(), collect(page("data:application/json," + json.replace("\"", "%22"))).differs(), "percent form");
    }

    @Test
    public void onlyTheBytesOfAReadableRunAreReported() throws Exception {
        // Two lines of a wrapped body: the first is a long mixed run (blanked), the second a short one (read as words).
        String text = "Abcdefghij Klmnopqrst Uvwxyzabcd Efghijklmn 1234 Opqrstuvwx Yzabcdefgh";
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        String url = "data:text/plain;base64," + b64.substring(0, 60) + "\n" + b64.substring(60);
        Check.isTrue(Decoders.blob(b64.substring(0, 60)) && !Decoders.blob(b64.substring(60)), "a blanked head, a readable tail");
        java.util.Map<String, int[]> d = collect(page(url)).differs();
        Check.isTrue(d.containsKey("Yzabcdefgh") && d.containsKey("Opqrstuvwx"), "the tail is reported: " + d.keySet());
        Check.isFalse(d.containsKey("Abcdefghij"), "the head is not");
    }
}

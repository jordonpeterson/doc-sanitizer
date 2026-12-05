package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Units;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** M1-4 (PLAN.md section 6, leak): each layer finds a planted token. All words are invented. */
public class LayerWalkerTest {

    /** What a walk handed over. */
    static final class Recorder implements LayerSink {
        record Piece(String text, LayerKind kind, int part, long offset) {
        }

        final List<Piece> pieces = new ArrayList<>();
        final List<Charset> legacy = new ArrayList<>();

        @Override
        public void text(CharSequence decoded, LayerKind kind, int partIndex, long offset) {
            pieces.add(new Piece(decoded.toString(), kind, partIndex, offset));
        }

        @Override
        public void legacy(Charset cs) {
            legacy.add(cs);
        }

        Set<String> tokens() {
            Set<String> out = new TreeSet<>();
            List<String> scratch = new ArrayList<>();
            for (Piece p : pieces) {
                OriginalTokens.tokens(p.text(), p.kind(), scratch, out::add);
            }
            return out;
        }

        Piece first(String token) {
            for (Piece p : pieces) {
                if (Units.tokens(p.text()).contains(token)) {
                    return p;
                }
            }
            return null;
        }
    }

    static Recorder walk(byte[] data) throws Exception {
        return walk(data, false);
    }

    static Recorder walk(byte[] data, boolean html) throws Exception {
        Recorder r = new Recorder();
        new LayerWalker(html).walk(Blob.of(data), r, Budget.unlimited());
        return r;
    }

    static Set<String> tokens(byte[] data) throws Exception {
        return walk(data).tokens();
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }

    @Test
    public void rawText() throws Exception {
        Recorder r = walk(utf8("plain words: quillborne 4471902 ab\n"));
        Check.isTrue(r.tokens().containsAll(Set.of("plain", "words", "quillborne", "4471902")), "tokens");
        Check.eq(LayerKind.RAW, r.first("quillborne").kind(), "kind");
        Check.eq(0, r.first("quillborne").part(), "part");
        Check.eq(List.of(), r.legacy, "UTF-8 reports no legacy charset");
    }

    @Test
    public void utf16WithAndWithoutByteOrderMark() throws Exception {
        String s = "Vantreck sends 4471902 to Quillborne.";
        byte[] le = s.getBytes(StandardCharsets.UTF_16LE);
        byte[] be = s.getBytes(StandardCharsets.UTF_16BE);
        for (byte[] d : List.of(le, be, cat(new byte[] {(byte) 0xFF, (byte) 0xFE}, le), cat(new byte[] {(byte) 0xFE, (byte) 0xFF}, be))) {
            Check.isTrue(tokens(d).containsAll(Set.of("vantreck", "4471902", "quillborne")), "UTF-16 sample");
        }
    }

    /**
     * Unpaired surrogates never join into one code point (the gate's Python keeps them apart): the words on either
     * side stay separate tokens, in UTF-16 and in CESU-style UTF-8 alike.
     */
    @Test
    public void loneSurrogatesNeverJoinWords() throws Exception {
        byte[] le = cat(new byte[] {(byte) 0xFF, (byte) 0xFE}, utf8le("kmn"), new byte[] {0, (byte) 0xD8}, utf8le("pqr"), new byte[] {0, (byte) 0xDC, 0, (byte) 0xD8},
                utf8le("stu"), new byte[] {0, (byte) 0xD8}, new byte[] {0, (byte) 0xDC}, utf8le("vwx"));
        Set<String> t = tokens(le);
        Check.isTrue(t.containsAll(Set.of("kmn", "pqr")), "words beside lone surrogates: " + t);
        Check.isFalse(t.contains("kmnpqr") || t.contains("pqrstu"), "no joined word");
        Check.isTrue(t.contains("stu\uD800\uDC00vwx"), "a real pair is one letter, as in Python: " + t);
        byte[] cesu = cat(utf8("mno"), new byte[] {(byte) 0xED, (byte) 0xA0, (byte) 0x80, (byte) 0xED, (byte) 0xB0, (byte) 0x80},
                utf8("pqr more text"));
        Set<String> c = tokens(cesu);
        Check.isTrue(c.contains("pqr"), "the word after the halves: " + c);
        for (String x : c) {
            Check.isFalse(x.contains("pqr") && x.length() > 3 || x.contains("\uD800\uDC00"), "no token spans the pair: " + x);
        }
    }

    private static byte[] utf8le(String s) {
        return s.getBytes(StandardCharsets.UTF_16LE);
    }

    @Test
    public void characterReferences() throws Exception {
        Set<String> t = tokens(utf8("Vantr&eacute;ck, &#x51;uillborne, marrow&#1;pins, brann&#111;way, &ampostrelline\n"));
        Check.isTrue(t.containsAll(Set.of("vantréck", "quillborne", "marrowpins", "brannoway", "ostrelline")), "decoded: " + t);
    }

    /** In a text that is not UTF-8, references are decoded in the text's own reading (the gate does that too). */
    @Test
    public void referencesInALegacyReading() throws Exception {
        byte[] d = cat(utf8("Gr"), new byte[] {(byte) 0xF6}, utf8("&szlig;e und Stra&szlig;e hier\n"));
        Recorder r = walk(d);
        Check.isTrue(r.tokens().contains("größe"), "mixed reading: " + r.tokens());
        Check.eq(List.of(Charset.forName("windows-1252")), r.legacy, "windows-1252 reported");
    }

    @Test
    public void percentAndBackslashEscapes() throws Exception {
        Set<String> t = tokens(utf8("quill%62orne \\u0076antreck \\x6darrowpins \\6f strelline\n"));
        Check.isTrue(t.containsAll(Set.of("quillborne", "vantreck", "marrowpins", "ostrelline")), "decoded: " + t);
    }

    @Test
    public void base64AtThreeAlignments() throws Exception {
        for (int pad = 0; pad < 3; pad++) {
            byte[] payload = utf8("x".repeat(pad) + " quillborne " + "y".repeat(20));
            String b = Base64.getEncoder().encodeToString(payload);
            Set<String> t = tokens(utf8("blob: " + b + " end\n"));
            Check.isTrue(t.contains("quillborne"), "alignment " + pad);
        }
        String wide = Base64.getEncoder().encodeToString("Vantreck and Quillborne".getBytes(StandardCharsets.UTF_16LE));
        Check.isTrue(tokens(utf8("wide: " + wide + "\n")).containsAll(Set.of("vantreck", "quillborne")), "UTF-16 in base64");
        String json = Base64.getUrlEncoder().withoutPadding().encodeToString(utf8("{\"owner\":\"marrowpins\"}"));
        Check.isTrue(tokens(utf8(json)).contains("marrowpins"), "URL-safe, unpadded");
    }

    /** Decoded noise counts for nothing, on either side: words in binary base64 content are not tokens. */
    @Test
    public void binaryBase64ContentIsNotRead() throws Exception {
        byte[] noise = cat(new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 0, 1, 2}, utf8("zz quillborne zz"), new byte[] {0, 1, 2, 3, 4, 5, 6});
        Set<String> t = tokens(utf8("blob " + Base64.getEncoder().encodeToString(noise) + "\n"));
        Check.isFalse(t.contains("quillborne"), "binary base64 content skipped");
    }

    @Test
    public void compressedStreams() throws Exception {
        byte[] text = utf8("quillborne vantreck marrowpins ostrelline");
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream d = new java.util.zip.DeflaterOutputStream(z)) {
            d.write(text);
        }
        Set<String> t = tokens(cat(utf8("head "), z.toByteArray(), utf8(" tail")));
        Check.isTrue(t.contains("ostrelline"), "zlib stream");
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream d = new java.util.zip.GZIPOutputStream(g)) {
            d.write(text);
        }
        Check.isTrue(tokens(g.toByteArray()).contains("marrowpins"), "gzip");
    }

    /**
     * A binary layer (here a gzip stream, percent-encoded in a text) gives printable runs of six or more, and only
     * tokens of six code points or more count.
     */
    @Test
    public void printableRunsInBinary() throws Exception {
        byte[] bin = cat(new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 14, 15, 16}, utf8("zz quillborne vat zz"), new byte[] {0, 1, 2},
                utf8le("brannoway sea"), new byte[] {0, 1, 2, 3, 4, 5});
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream d = new java.util.zip.GZIPOutputStream(g)) {
            d.write(bin);
        }
        StringBuilder pct = new StringBuilder();
        for (byte b : g.toByteArray()) {
            pct.append(String.format(Locale.ROOT, "%%%02X", b & 0xFF));
        }
        Recorder r = walk(utf8(pct.toString()));
        Set<String> t = r.tokens();
        Check.isTrue(t.contains("quillborne") && t.contains("brannoway"), "long words found: " + t);
        boolean vat = false;
        for (Recorder.Piece p : r.pieces) {
            vat |= p.kind() == LayerKind.BINARY_RUNS && p.text().contains("vat");
        }
        Check.isTrue(vat, "the short word is in a run");
        for (Recorder.Piece p : r.pieces) {
            Check.isFalse(Units.tokens(p.text()).contains("vat") && p.kind() != LayerKind.BINARY_RUNS, "where: " + p);
        }
        Check.isFalse(t.contains("vat") || t.contains("sea"), "short words in runs do not count");
    }

    /** A layer that is not UTF-8 is also read as Latin-1 and windows-1252, as the gate reads it. */
    @Test
    public void latin1AndWindows1252Readings() throws Exception {
        byte[] d = cat(utf8("café naïve déjà vu "), new byte[] {(byte) 0xFF}, utf8(" quill"),
                new byte[] {(byte) 0x9C}, utf8("borne\n"));
        Recorder r = walk(d);
        Set<String> t = r.tokens();
        Check.isTrue(t.contains("café"), "the UTF-8 reading");
        Check.isTrue(t.contains("cafã"), "Latin-1 mojibake: " + t);
        Check.isTrue(t.contains("quillœborne"), "windows-1252 reading: " + t);
        Check.eq(List.of(), r.legacy, "read as damaged UTF-8, no legacy charset");
    }

    /**
     * A part read in a legacy charset is read in it throughout, as the gate reads a fixture in its declared
     * encoding, and not as Latin-1 too: that reading would only add accidental mojibake words.
     */
    @Test
    public void legacyPartsAreReadInTheirCharset() throws Exception {
        Charset sjis = Charset.forName("Shift_JIS");
        byte[] d = cat("東京の会議は明日です。".getBytes(sjis), utf8(" Vantreck %93%8C%8B%9E\n"));
        Recorder r = walk(d);
        Check.eq(List.of(sjis), r.legacy, "Shift_JIS reported");
        Check.isTrue(r.tokens().containsAll(Set.of("東京", "会議", "vantreck")), "read as Shift_JIS");
        long sjisPercent = r.pieces.stream().filter(p -> p.kind() == LayerKind.PERCENT && p.text().contains("東京")).count();
        Check.isTrue(sjisPercent > 0, "a decoded layer is read in the part's charset");
        String latin1 = new String(d, StandardCharsets.ISO_8859_1);
        for (Recorder.Piece p : r.pieces) {
            Check.isFalse(p.text().equals(latin1), "no Latin-1 reading of a Shift_JIS part");
        }
    }

    @Test
    public void htmlDeclarationDecidesTheReading() throws Exception {
        byte[] d = cat(utf8("<meta charset=\"windows-1252\"><p>Gr"), new byte[] {(byte) 0xF6, (byte) 0xDF}, utf8("e</p>\n"));
        Check.eq(List.of(Charset.forName("windows-1252")), walk(d, true).legacy, "declared");
        byte[] u = utf8("<meta charset=\"windows-1252\"><p>plain</p>\n");
        Check.eq(List.of(Charset.forName("windows-1252")), walk(u, true).legacy, "declared, HTML");
        Check.eq(List.of(), walk(u, false).legacy, "a text file ignores it");
    }

    /** The gate blanks base64-looking runs before tokenizing, which cuts the words beside them short. */
    @Test
    public void wordsCutByBlankedRunsAreTokens() throws Exception {
        Set<String> t = tokens(utf8("x " + "Ab3".repeat(14) + "Abéclair y\n"));
        Check.isTrue(t.contains("éclair"), "cut word: " + t);
        Check.isTrue(t.contains("abéclair"), "whole word too");
    }

    /** Pieces never cut a word, and every line's offset is its byte position in the part. */
    @Test
    public void piecesKeepWordsWholeAndOffsetsExact() throws Exception {
        StringBuilder s = new StringBuilder();
        while (s.length() < LayerWalker.PIECE - 3) {
            s.append("filler words\n");
        }
        s.append("abquillbornezz trailing\nlast line marrowpins\n");
        byte[] d = utf8(s.toString());
        Recorder r = walk(d);
        Check.isTrue(r.tokens().contains("abquillbornezz"), "word across the piece size");
        int line = s.indexOf("last line");
        Check.eq((long) line, r.first("marrowpins").offset(), "line offset");
        byte[] w = cat(new byte[] {(byte) 0xFF, (byte) 0xFE}, s.toString().getBytes(StandardCharsets.UTF_16LE));
        Recorder rw = walk(w);
        Check.eq(2L + 2L * line, rw.first("marrowpins").offset(), "UTF-16 line offset");
    }

    @Test
    public void tokensOfALineAreGivenOnce() throws Exception {
        Recorder r = walk(utf8("same line quillborne\nsame line quillborne\n&amp; other\n"));
        long n = r.pieces.stream().filter(p -> p.text().contains("quillborne")).count();
        Check.eq(1L, n, "a repeated line, and the line again in the decoded layer, are given once");
    }

    @Test
    public void walksAreDeterministic() throws Exception {
        byte[] d = utf8("Vantr&eacute;ck quill%62orne " + Base64.getEncoder().encodeToString(utf8("marrowpins and more words")) + "\n");
        Check.eq(walk(d).pieces, walk(d).pieces, "same pieces in the same order");
    }

    @Test
    public void zipInBase64IsWalkedAsAnArchive() throws Exception {
        docsan.testkit.ZipMaker z = new docsan.testkit.ZipMaker();
        z.add("vellumrook.txt", "the grindlewort sat\n");
        String b = Base64.getEncoder().encodeToString(z.bytes());
        Recorder r = walk(utf8("attached " + b + "\n"));
        Check.isTrue(r.tokens().contains("grindlewort"), "member content");
        Check.isTrue(r.tokens().contains("vellumrook"), "member name");
    }

    @Test
    public void decodedBytesAreBounded() throws Exception {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            s.append("&amp;amp;amp;amp;amp;amp;amp;amp; %252525252525252541 \\5c 5c 5c 5c 5c 41 w").append(i).append('\n');
        }
        byte[] d = utf8(s.toString());
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> new LayerWalker(false, 0).walk(Blob.of(d), new Recorder(), Budget.unlimited()), "bound");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(LogCode.LIMIT_LAYERS, e.reason(), "reason");
        new LayerWalker(false).walk(Blob.of(d), new Recorder(), Budget.unlimited());
    }

    @Test
    public void budgetIsTickedAndCanStopTheWalk() throws Exception {
        int[] ticks = {0};
        Budget counting = new Budget() {
            @Override
            public void member() {
            }

            @Override
            public void inflated(long delta, long producedSoFar, long compressedSoFar) {
            }

            @Override
            public void decoded(long delta) {
            }

            @Override
            public void enter() {
            }

            @Override
            public void leave() {
            }

            @Override
            public void tick() throws SanitizeException {
                if (++ticks[0] > 3) {
                    throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES);
                }
            }
        };
        byte[] d = utf8("quillborne\n".repeat(20000));
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> new LayerWalker(false).walk(Blob.of(d), new Recorder(), counting), "stopped");
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "the budget's code");
    }

    private static byte[] zlib(byte[] data) {
        java.util.zip.Deflater def = new java.util.zip.Deflater(9);
        def.setInput(data);
        def.finish();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        while (!def.finished()) {
            o.write(buf, 0, def.deflate(buf));
        }
        def.end();
        return o.toByteArray();
    }

    private static void refusedAsResource(byte[] d, String what) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> walk(d), what);
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), what + ": exit 8");
        Check.eq(LogCode.LIMIT_LAYERS, e.reason(), what + ": reason");
    }

    /** Review M1-4-a, 1: inflation stops at the bound, so a small file that inflates to 64 MiB ends with exit 8. */
    @Test
    public void zlibBombsEndWithExitEight() throws Exception {
        byte[] a64 = new byte[64 << 20];
        java.util.Arrays.fill(a64, (byte) 'a');
        refusedAsResource(cat(utf8("hello\n"), zlib(a64)), "one 64 MiB stream");
        byte[] mib = new byte[1 << 20];
        java.util.Arrays.fill(mib, (byte) 'b');
        ByteArrayOutputStream many = new ByteArrayOutputStream();
        for (int i = 0; i < 60; i++) {
            mib[0] = (byte) i;
            many.writeBytes(utf8("s" + i + " "));
            many.writeBytes(zlib(mib));
            many.writeBytes(new byte[] {(byte) i});
        }
        refusedAsResource(many.toByteArray(), "sixty 1 MiB streams");
        byte[] inner = zlib(utf8("payload " + Base64.getEncoder().encodeToString(zlib(a64)) + "\n"));
        refusedAsResource(cat(utf8("outer "), inner), "zlib in base64 in zlib");
        byte[] gz;
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream d = new java.util.zip.GZIPOutputStream(g)) {
            d.write(a64);
        }
        gz = g.toByteArray();
        StringBuilder pct = new StringBuilder();
        for (byte b : gz) {
            pct.append(String.format(Locale.ROOT, "%%%02X", b & 0xFF));
        }
        refusedAsResource(utf8(pct.toString()), "gzip bomb behind percent escapes");
    }

    /** No piece is longer than {@link LayerWalker#MAX_PIECE}, whatever the line. */
    @Test
    public void longLinesAreCut() throws Exception {
        byte[] d = utf8("q".repeat(3 << 20) + " brannoway\n");
        Recorder r = new Recorder();
        new LayerWalker(false).walk(Blob.of(d), r, Budget.unlimited());
        int longest = 0;
        for (Recorder.Piece p : r.pieces) {
            longest = Math.max(longest, p.text().length());
        }
        Check.isTrue(longest <= LayerWalker.MAX_PIECE, "longest piece " + longest);
        Check.isTrue(r.tokens().contains("brannoway"), "the word after the run");
        byte[] w = ("\uFEFF" + "\uD83D\uDE00".repeat(1 << 19) + " brannoway").getBytes(StandardCharsets.UTF_16LE);
        Recorder rw = walk(w);
        for (Recorder.Piece p : rw.pieces) {
            Check.isTrue(p.text().length() <= LayerWalker.MAX_PIECE, "UTF-16 piece size");
            Check.isFalse(p.text().contains("\uFFFD"), "no pair cut in half");
        }
    }

    /** Review M1-4-a2, 2: a duplicate stream is charged as work although it is walked once. */
    @Test
    public void duplicateStreamsAreChargedAsWork() throws Exception {
        byte[] four = new byte[4 << 20];
        java.util.Arrays.fill(four, (byte) 'c');
        byte[] z = zlib(four);
        ByteArrayOutputStream many = new ByteArrayOutputStream();
        // text between the streams, or their zero bytes would make the whole file read as UTF-16 (as in the gate)
        byte[] filler = utf8("plain words between streams ".repeat(400));
        for (int i = 0; i < 60; i++) {
            many.writeBytes(filler);
            many.writeBytes(z);
        }
        refusedAsResource(many.toByteArray(), "sixty copies of one 4 MiB stream");
        ByteArrayOutputStream few = new ByteArrayOutputStream();
        for (int i = 0; i < 10; i++) {
            few.writeBytes(filler);
            few.writeBytes(z);
        }
        walk(few.toByteArray());
    }

    /**
     * Review M1-4-a2, 3: a small HTML page with three screenshots (each inflating to about 8 MiB of pixels, 230 times
     * its compressed size) is read, not refused.
     */
    @Test
    public void imageHeavyPagesAreRead() throws Exception {
        StringBuilder html = new StringBuilder("<html><body>\n");
        java.util.Random r = new java.util.Random(7);
        for (int shot = 0; shot < 3; shot++) {
            byte[] pixels = new byte[1920 * 1080 * 4];
            for (int i = 0; i < pixels.length; i += 4096) {
                pixels[i] = (byte) r.nextInt();
            }
            html.append("<img src=\"data:image/png;base64,").append(Base64.getEncoder().encodeToString(zlib(pixels)))
                    .append("\">\n");
        }
        html.append("</body></html>\n");
        walk(utf8(html.toString()), true);
    }

    private static Set<String> tokensOf(byte[] d) throws Exception {
        return walk(d).tokens();
    }

    /** Review M1-4-a2, 1: a line with no break is cut at a character, and no token across the cut is lost. */
    @Test
    public void noTokenIsLostAtAHardCut() throws Exception {
        // UTF-8 Han text without punctuation, the pair 龍鳳 across byte 1048576
        int chars = (LayerWalker.MAX_PIECE - 3) / 3;
        StringBuilder b = new StringBuilder(chars);
        for (int i = 0; i < chars; i++) {
            b.append((char) (0x4e00 + (i * 7919L) % 2000));
        }
        String head = b.toString();
        byte[] cjk = utf8(head + "\u9f8d\u9cf3" + head + "\n");
        int at = utf8(head).length;
        Check.isTrue(at < LayerWalker.MAX_PIECE && at + 6 > LayerWalker.MAX_PIECE, "the pair spans the cut: " + at);
        Check.isTrue(tokensOf(cjk).contains("\u9f8d\u9cf3"), "Han pair across the cut");
        // Shift_JIS: every byte is 0x40 or above, so the cut must respect lead and trail bytes
        Charset sjis = Charset.forName("Shift_JIS");
        String kana = "\u3042\u3044\u3046\u3048\u304a";
        StringBuilder k = new StringBuilder();
        while (k.length() * 2 < LayerWalker.MAX_PIECE - 2) {
            k.append(kana.charAt(k.length() % kana.length()));
        }
        byte[] sj = cat(k.toString().getBytes(sjis), "\u9f8d\u9cf3".getBytes(sjis), k.toString().getBytes(sjis));
        Set<String> st = tokensOf(sj);
        Check.isTrue(st.contains("\u9f8d\u9cf3"), "Shift_JIS pair across the cut");
        Check.isTrue(st.contains("\u304a\u9f8d") || st.contains(k.charAt(k.length() - 1) + "\u9f8d"), "pair before it");
        // snake_case: no byte below 0x40 but '_' (0x5F); "zebrafinch" across the cut
        StringBuilder sn = new StringBuilder();
        while (sn.length() < LayerWalker.MAX_PIECE - 5) {
            sn.append("alpha_bravo_");
        }
        sn.setLength(LayerWalker.MAX_PIECE - 5);
        sn.setCharAt(sn.length() - 1, '_');
        byte[] snake = utf8(sn + "Zebrafinch_" + sn + "\n");
        Check.isTrue(tokensOf(snake).contains("zebrafinch"), "word across the cut");
        // and the self-check finds a copy of each
        for (byte[][] io : new byte[][][] {{cjk, utf8("\u9f8d\u9cf3\n")}, {snake, utf8("Zebrafinch\n")}}) {
            OriginalTokens orig = OriginalTokens.collect(Blob.of(io[0]), new LayerWalker(false), Budget.unlimited());
            SelfLeakCheck.Result res = new SelfLeakCheck(orig, t -> false, docsan.scramble.UserLists.NONE,
                    docsan.scramble.RunKey.fromSeed(new byte[] {1})).check(Blob.of(io[1]), new LayerWalker(false),
                    Budget.unlimited(), 0);
            Check.isFalse(res.passed(), "found by the self-check");
        }
    }

    /** Han filler of {@code bytes} UTF-8 bytes (3 per character, rounded down), no punctuation. */
    private static String hanFiller(int bytes) {
        StringBuilder b = new StringBuilder(bytes / 3);
        for (int i = 0; i < bytes / 3; i++) {
            b.append((char) (0x4e00 + (i * 7919L) % 2000));
        }
        return b.toString();
    }

    /**
     * Review M1-4-a3: around a hard cut, at every byte alignment, no character is split, and a pair, a Latin word or
     * a digit run embedded in pair-script text that crosses the cut is still a token.
     */
    @Test
    public void tokensAcrossAHardCutAtEveryAlignment() throws Exception {
        String pairs = "\u87fb\u9be8\u9bab";   // three Han letters: pairs 蟻鯨 and 鯨鮫
        for (int shift = 0; shift < 9; shift++) {
            String head = hanFiller(LayerWalker.MAX_PIECE - 6 - shift);
            String tail = hanFiller(3000);
            Set<String> t = tokensOf(utf8(head + pairs + tail + "\n"));
            Check.isTrue(t.contains("\u87fb\u9be8") && t.contains("\u9be8\u9bab"), "pairs, shift " + shift);
            Set<String> w = tokensOf(utf8(head + "zebrafinch" + tail + "\n"));
            Check.isTrue(w.contains("zebrafinch"), "Latin word in Han text, shift " + shift);
            Set<String> num = tokensOf(utf8(head + "73915284" + tail + "\n"));
            Check.isTrue(num.contains("73915284"), "digit run in Han text, shift " + shift);
        }
    }
}

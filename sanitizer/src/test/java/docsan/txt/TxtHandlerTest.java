package docsan.txt;

import docsan.container.HandlerContext;
import docsan.container.HandlerRegistry;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.RunContext;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.report.PartRecord;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.text.ByteText;
import docsan.text.EncodingDetector;
import docsan.text.TextCodec;
import docsan.text.Uni;
import docsan.text.Units;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/** M1-5: {@link TxtHandler} on hand-made text (PLAN.md section 6, "txt"). */
public class TxtHandlerTest {
    private static final Charset CP1252 = Charset.forName("windows-1252");
    private static final Charset SJIS = Charset.forName("Shift_JIS");

    /** One handler run with a fresh engine over {@code in}'s own tokens, as the pipeline sets it up. */
    private static byte[] run(byte[] in, String seed) throws Exception {
        return run(in, seed, true);
    }

    /** {@code restrict} false stands for a defect: the engine not restricted to the text's charset. */
    private static byte[] run(byte[] in, String seed, boolean restrict) throws Exception {
        Path root = TestPaths.tempDir();
        try (RunContext files = RunContext.create(root)) {
            ByteText t = TextCodec.decode(in, EncodingDetector.detect(in, false));
            ScrambleEngine engine = restrict ? engine(seed, t)
                    : new ScrambleEngine(RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII)), AvoidSet.EMPTY);
            Options o = new Options(root.resolve("a.txt"), root, root.resolve("r.json"), null, null, null, null, null,
                    Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS,
                    Options.Numbers.SCRAMBLE_DIGITS, Options.Dates.SHIFT_PER_RUN, Options.Strictness.STRICT, root,
                    "out.txt");
            HandlerContext ctx = HandlerRegistry.standard().root(engine, Budget.unlimited(), o,
                    new PartRecord(0, "out.txt", TxtHandler.ID, PartRecord.Action.SCRAMBLED), new KeptTokens(), files);
            return new TxtHandler().transform(Blob.of(in.clone()), ctx).bytes();
        } finally {
            TestPaths.deleteTree(root);
        }
    }

    private static ScrambleEngine engine(String seed, ByteText t) {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(t.text()));
        t.encoding().legacy().ifPresent(c -> e.restrictTo(Set.of(c)));
        return e;
    }

    private static byte[] cat(byte[]... parts) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }

    /** Same length, same class and script position by position (F5), non-units identical, no input token left. */
    private static void sameShapeNoToken(byte[] in, byte[] out, String what) {
        ByteText a = TextCodec.decode(in, EncodingDetector.detect(in, false));
        ByteText b = TextCodec.decode(out, a.encoding());
        Check.eq((long) a.size(), (long) b.size(), what + ": same number of characters");
        String ta = a.text();
        String tb = b.text();
        Check.eq(Uni.mask(ta), Uni.mask(tb), what + ": same mask");
        Set<String> left = new TreeSet<>(Units.tokens(ta));
        left.retainAll(Units.tokens(tb));
        Check.eq(Set.of(), left, what + ": no input token survives");
        Check.isFalse(ta.equals(tb), what + ": scrambled");
    }

    @Test
    public void utf8TextKeepsBomLineEndingsAndEverythingButUnits() throws Exception {
        byte[] in = cat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                ("Ostrevan Quillady, 14 rue Pellemont\r\n\tTél. +33 1 47 20 83 91 — réf. QX-20931\r"
                        + "https://pellemont.example/dossiers/marrowind?id=884213\n"
                        + "a b​c­d étude Привет Ωmega 東京都庁 데이터\n"
                        + "\"name\",\"amount\"\n\"Brannoway\",\"1,284.50\"").getBytes(StandardCharsets.UTF_8));
        byte[] out = run(in, "utf8");
        Check.bytesEq(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, java.util.Arrays.copyOf(out, 3), "BOM kept");
        sameShapeNoToken(in, out, "utf-8");
        String o = new String(out, StandardCharsets.UTF_8);
        Check.isTrue(o.contains("\r\n\t") && o.contains("\r") && o.endsWith("\"") && o.contains("\",\""),
                "line endings, quotes and commas kept");
        Check.isTrue(o.contains("://") && o.contains(" ") && o.contains("​") && o.contains("­"),
                "punctuation and controls kept");
        Check.bytesEq(out, run(in, "utf8"), "same seed, same bytes");
        Check.isFalse(java.util.Arrays.equals(out, run(in, "other")), "another seed, other bytes");
    }

    @Test
    public void utf16AndLegacyEncodingsAreKept() throws Exception {
        String text = "Ostrevan Quillady wrote to Brannoway: «Mérivale» costs 4471902.\n";
        for (Charset cs : new Charset[] {StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE}) {
            byte[] in = cat(cs == StandardCharsets.UTF_16LE ? new byte[] {(byte) 0xFF, (byte) 0xFE}
                    : new byte[] {(byte) 0xFE, (byte) 0xFF}, text.getBytes(cs));
            byte[] out = run(in, "u16");
            Check.eq((long) in.length, (long) out.length, cs + ": same length");
            Check.bytesEq(java.util.Arrays.copyOf(in, 2), java.util.Arrays.copyOf(out, 2), cs + ": BOM kept");
            sameShapeNoToken(in, out, cs.name());
        }
        byte[] w = ("Le garçon de Brévannes a noté: «Mérivale», l'été 2019 à Lérinval.\r\n").getBytes(CP1252);
        byte[] in = cat(w, new byte[] {(byte) 0x81, ' '}, w);
        byte[] out = run(in, "1252");
        Check.eq((long) in.length, (long) out.length, "windows-1252: one byte per character");
        Check.eq(0x81L, (long) (out[w.length] & 0xFF), "an undefined byte is kept");
        sameShapeNoToken(in, out, "windows-1252");
        byte[] ja = "会議の資料：ｱ版を山田様へ送付しました。\r\n担当（ｲ）".getBytes(SJIS);
        byte[] jo = run(ja, "sjis");
        Check.eq(EncodingDetector.Step.SHIFT_JIS, EncodingDetector.detect(ja, false).step(), "read as Shift_JIS");
        sameShapeNoToken(ja, jo, "Shift_JIS");
        Check.isTrue(new String(jo, SJIS).contains("：") && new String(jo, SJIS).contains("（"), "punctuation kept");
    }

    @Test
    public void invalidBytesStayWhereTheyAre() throws Exception {
        byte[] in = cat("Quillady mailed Brannoway ".getBytes(StandardCharsets.US_ASCII), new byte[] {(byte) 0xFF},
                " the morrowind ledger ".getBytes(StandardCharsets.US_ASCII), new byte[] {(byte) 0xC3});
        byte[] out = run(in, "damage");
        Check.eq((long) in.length, (long) out.length, "same length");
        Check.eq(0xFFL, (long) (out[26] & 0xFF), "stray byte kept");
        Check.eq(0xC3L, (long) (out[out.length - 1] & 0xFF), "cut sequence at the end kept");
        sameShapeNoToken(in, out, "damaged");
    }

    @Test
    public void emptyAndWhitespaceOnlyTextsAreCopied() throws Exception {
        Check.bytesEq(new byte[0], run(new byte[0], "e"), "empty");
        byte[] ws = " \t\r\n\n  \f\n".getBytes(StandardCharsets.US_ASCII);
        Check.bytesEq(ws, run(ws, "e"), "whitespace only");
    }

    @Test
    public void hiddenLegacyWordsAreRefusedWithExitThree() throws Exception {
        byte[] in = cat("Le garçon de Brévannes a noté la réunion.\n".getBytes(StandardCharsets.UTF_8),
                "Миронова Зоя Петровна\n".getBytes(Charset.forName("windows-1251")));
        SanitizeException e = Check.fails(SanitizeException.class, () -> run(in, "h"), "refused");
        Check.eq(ExitCode.UNSUPPORTED_TYPE, e.code(), "exit 3");
        Check.eq(LogCode.TYPE_TEXT_HIDDEN_LEGACY_WORDS, e.reason(), "reason");
    }

    /** U+02C6 is the one letter of its class windows-1252 can hold: it stays (CONTRACT 1.7, review M1-5-a). */
    @Test
    public void aLetterWithoutEncodableAlternativeStays() throws Exception {
        byte[] in = "Le garçon de Brévannes : 2 \u02C6 3 à Lérinval.\n".getBytes(CP1252);
        Check.eq(EncodingDetector.Step.WINDOWS_1252, EncodingDetector.detect(in, false).step(), "windows-1252");
        byte[] out = run(in, "u");
        Check.eq(0x88L, (long) (out[27] & 0xFF), "U+02C6 kept");
        sameShapeNoToken(in, out, "windows-1252 with U+02C6");
    }

    /** An engine that misses the charset restriction draws unencodable letters: exit 70, never a substitute. */
    @Test
    public void unencodableReplacementIsExitSeventy() throws Exception {
        byte[] in = "Le garçon de Brévannes a noté: œuvre, sœur, Šárka, žalm, nœud, Œdipe, maš.\n".getBytes(CP1252);
        SanitizeException e = Check.fails(SanitizeException.class, () -> run(in, "u", false), "refused");
        Check.eq(ExitCode.INTERNAL_ERROR, e.code(), "exit 70");
        Check.eq(LogCode.TEXT_UNENCODABLE, e.reason(), "reason");
    }

    /** Scrambling in pieces of at least 64 Ki characters gives exactly what scrambling the whole text gives. */
    @Test
    public void piecesGiveTheWholeTextsResult() throws Exception {
        Random r = new Random(15);
        StringBuilder b = new StringBuilder();
        String[] parts = {"quillady", "́", "8841", " ", "\n", "東京都", "Ωmega", "-", "𝐀", "é", "x"};
        while (b.length() < 3 * TxtHandler.TICK_CHARS + 500) {
            b.append(parts[r.nextInt(parts.length)]);
            if (r.nextInt(5000) == 0) {
                b.append("a".repeat(TxtHandler.TICK_CHARS + 17));
            }
        }
        String text = b.toString();
        byte[] in = text.getBytes(StandardCharsets.UTF_8);
        ByteText t = TextCodec.decode(in, EncodingDetector.detect(in, false));
        String whole = engine("pieces", t).text(t.text());
        Check.bytesEq(TextCodec.encode(t, whole), run(in, "pieces"), "same bytes");
        int from = 0;
        while (from < text.length()) {
            int to = TxtHandler.cut(text, from);
            Check.isTrue(to > from, "progress");
            for (Units.Unit u : Units.units(text.substring(Math.max(0, to - 40), Math.min(text.length(), to + 40)))) {
                int s = u.start() + Math.max(0, to - 40);
                int e = u.end() + Math.max(0, to - 40);
                Check.isFalse(s < to && e > to && to < text.length(), "no unit spans a cut at " + to);
            }
            from = to;
        }
    }
}

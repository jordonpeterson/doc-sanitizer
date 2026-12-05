package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.report.ReportBuilder;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.text.ByteText;
import docsan.text.TextCodec;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** M1-4: the self-check (PLAN.md 2.8) and its report block. All content is invented. */
public class SelfLeakCheckTest {
    private static final String SAMPLE = "Quillborne wrote to Vantreck about 4471902 marrowpins.\n"
            + "Ostrelline &amp; Brannoway signed: café naïve.\n";

    private static RunKey key(int i) {
        return RunKey.fromSeed(("key " + i).getBytes(StandardCharsets.US_ASCII));
    }

    private static OriginalTokens collect(byte[] d) throws Exception {
        return OriginalTokens.collect(Blob.of(d), new LayerWalker(false), Budget.unlimited());
    }

    private static SelfLeakCheck.Result check(byte[] in, byte[] out, RunKey key, UserLists lists, Set<String> kept,
            long exhausted) throws Exception {
        OriginalTokens orig = collect(in);
        return new SelfLeakCheck(orig, kept::contains, lists, key).check(Blob.of(out), new LayerWalker(false),
                Budget.unlimited(), exhausted);
    }

    /** What the text handler of M1-5 will do: decode, scramble, encode. */
    private static byte[] scramble(byte[] in, RunKey key) throws Exception {
        OriginalTokens orig = collect(in);
        ByteText t = TextCodec.decode(in, false);
        ScrambleEngine e = new ScrambleEngine(key, orig.avoidSet());
        e.restrictTo(orig.legacyCharsets());
        byte[] out = TextCodec.encode(t, e.text(t.text()));
        Check.eq(0L, e.exhausted(), "nothing exhausted");
        return out;
    }

    @Test
    public void aCopyFailsWithExitSeven() throws Exception {
        byte[] in = SAMPLE.getBytes(StandardCharsets.UTF_8);
        SelfLeakCheck.Result r = check(in, in, key(1), UserLists.NONE, Set.of(), 0);
        Check.isFalse(r.passed(), "a copy leaks");
        Check.isTrue(r.found() >= 8, "every word survives: " + r.found());
        Check.eq(collect(in).size(), (int) r.originalTokens(), "original tokens");
        ReportBuilder rep = new ReportBuilder();
        rep.input("0".repeat(64), in.length, "txt", false);
        SanitizeException e = Check.fails(SanitizeException.class, () -> r.applyTo(rep), "exit 7");
        Check.eq(ExitCode.SELF_LEAK_CHECK_FAILED, e.code(), "code");
        Check.eq(LogCode.SELF_LEAK_SURVIVORS, e.reason(), "reason");
        byte[] json = rep.render(ExitCode.SELF_LEAK_CHECK_FAILED, 5);
        Check.eq(List.of(), SchemaCheck.report().validate(json), "schema-valid exit-7 report");
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse(json);
        Map<?, ?> slc = (Map<?, ?>) m.get("self_leak_check");
        Check.eq(r.survivors(), ((Number) slc.get("survivors")).longValue(), "survivors");
        List<?> locs = (List<?>) slc.get("locations");
        Check.eq((int) r.found(), locs.size(), "one location per surviving token");
        for (Object o : locs) {
            String id = (String) ((Map<?, ?>) o).get("token_id");
            Check.isTrue(id.matches("[0-9a-f]{16}"), "token id shape");
        }
        String text = new String(json, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        for (String w : List.of("quillborne", "vantreck", "4471902", "marrowpins", "ostrelline", "brannoway")) {
            Check.isFalse(text.contains(w), "report carries " + w);
        }
    }

    @Test
    public void aCorrectScramblePasses() throws Exception {
        List<byte[]> samples = List.of(
                SAMPLE.getBytes(StandardCharsets.UTF_8),
                SAMPLE.getBytes(StandardCharsets.UTF_16LE),
                ("﻿" + SAMPLE).getBytes(StandardCharsets.UTF_16BE),
                ("Größe und Straße, été à Quillborne, 4471902 Vantreck.\n").getBytes(Charset.forName("windows-1252")),
                ("東京の会議は明日です。Vantreck テスト\n").getBytes(Charset.forName("Shift_JIS")),
                ("café vantreck " + "été ").getBytes(StandardCharsets.UTF_8));
        for (int k = 0; k < 6; k++) {
            for (byte[] in : samples) {
                byte[] out = scramble(in, key(k));
                SelfLeakCheck.Result r = check(in, out, key(k), UserLists.NONE, Set.of(), 0);
                Check.isTrue(r.passed(), "a scramble passes (key " + k + "): " + r);
                ReportBuilder rep = new ReportBuilder();
                r.applyTo(rep);
            }
        }
    }

    @Test
    public void keptTokensMaySurvive() throws Exception {
        byte[] in = "Quillborne quillborne vantreck\n".getBytes(StandardCharsets.UTF_8);
        byte[] out = "Quillborne xzqpwlrk\n".getBytes(StandardCharsets.UTF_8);
        Check.isFalse(check(in, out, key(1), UserLists.NONE, Set.of(), 0).passed(), "not kept: survives");
        Set<String> kept = OriginalTokens.tokensOf(List.of("QUILLBORNE"));
        Check.isTrue(check(in, out, key(1), UserLists.NONE, kept, 0).passed(), "kept on purpose");
    }

    @Test
    public void denyListEntriesAreFoundAsSubstrings() throws Exception {
        byte[] in = "Quillborne with Vantreck\n".getBytes(StandardCharsets.UTF_8);
        byte[] out = "Xqwerbrne and Zx Vk\n".getBytes(StandardCharsets.UTF_8);
        UserLists lists = UserLists.parse(null, "zx v\n".getBytes(StandardCharsets.UTF_8));
        SelfLeakCheck.Result r = check(in, out, key(1), lists, Set.of(), 0);
        Check.eq(1L, r.found(), "the entry, across a space and case");
        Check.isTrue(check(in, out, key(1), UserLists.NONE, Set.of(), 0).passed(), "nothing else survives");
        Check.isFalse(check(in, out, key(1), lists, Set.of("zx"), 0).passed(), "kept tokens do not excuse a deny entry");
    }

    @Test
    public void exhaustedDrawsFailEvenWhenNothingIsFound() throws Exception {
        byte[] in = "Quillborne\n".getBytes(StandardCharsets.UTF_8);
        byte[] out = "Xqwerbrnep\n".getBytes(StandardCharsets.UTF_8);
        SelfLeakCheck.Result r = check(in, out, key(1), UserLists.NONE, Set.of(), 2);
        Check.eq(0L, r.found(), "nothing located");
        Check.eq(2L, r.survivors(), "the engine's count");
        Check.isFalse(r.passed(), "fails");
        Check.fails(SanitizeException.class, () -> r.applyTo(new ReportBuilder()), "exit 7");
    }

    /**
     * Damaged UTF-8 is read as Latin-1 too, as the gate reads it: there "cafè" and "café" are both "cafÃ" plus a
     * symbol, one token "cafã", which the self-check must see although the UTF-8 words differ.
     */
    @Test
    public void mojibakeTokensOfTheLatin1ReadingAreChecked() throws Exception {
        byte[] in = LayerWalkerTest.cat("caf\u00e8 na\u00efve d\u00e9j\u00e0 ".getBytes(StandardCharsets.UTF_8), new byte[] {(byte) 0xFF, '\n'});
        byte[] out = LayerWalkerTest.cat("caf\u00e9 qw\u00efrt b\u00e9x\u00e0 ".getBytes(StandardCharsets.UTF_8), new byte[] {(byte) 0xFF, '\n'});
        SelfLeakCheck.Result r = check(in, out, key(1), UserLists.NONE, Set.of(), 0);
        Check.eq(1L, r.found(), "only the Latin-1 token survives");
    }

    @Test
    public void locationsAreCappedAndPointAtTheLine() throws Exception {
        StringBuilder s = new StringBuilder("first line here\n");
        for (int i = 0; i < 100; i++) {
            s.append("quill").append((char) ('a' + i % 26)).append((char) ('a' + i / 26)).append("borne\n");
        }
        byte[] in = s.toString().getBytes(StandardCharsets.UTF_8);
        byte[] out = in.clone();
        System.arraycopy("zzzzz qwrt yyyy\n".getBytes(StandardCharsets.US_ASCII), 0, out, 0, 16);
        SelfLeakCheck.Result r = check(in, out, key(1), UserLists.NONE, Set.of(), 0);
        Check.eq(SelfLeakCheck.MAX_LOCATIONS, r.locations().size(), "capped");
        Check.isTrue(r.found() >= 100, "all counted");
        Check.eq(16L, r.locations().get(0).offset(), "the first survivor is on the second line, at byte 16");
    }

    @Test
    public void tokenIdsAreKeyedAndCarryNoOriginalToken() throws Exception {
        OriginalTokens orig = collect(SAMPLE.getBytes(StandardCharsets.UTF_8));
        SelfLeakCheck a = new SelfLeakCheck(orig, t -> false, UserLists.NONE, key(1));
        SelfLeakCheck b = new SelfLeakCheck(orig, t -> false, UserLists.NONE, key(2));
        Check.eq(a.tokenId("quillborne"), a.tokenId("quillborne"), "same key, same id");
        Check.isFalse(a.tokenId("quillborne").equals(b.tokenId("quillborne")), "another key, another id");
        Check.isFalse(a.tokenId("quillborne").equals(a.tokenId("vantreck")), "another token, another id");
        for (int i = 0; i < 2000; i++) {
            Check.isFalse(orig.hitBy(a.tokenId("w" + i)), "id holds no original token");
        }
    }

    /**
     * Review M1-4-a, 2: the output is read in the input's encoding. Scrambled windows-1252 text can pass for
     * Shift_JIS; a word copied through would then be read as kanji and missed.
     */
    @Test
    public void theOutputIsReadInTheInputsEncoding() throws Exception {
        Charset cp = Charset.forName("windows-1252");
        byte[] in = "G\u00e9rard Ren\u00e9\n".getBytes(cp);
        byte[] out = "G\u00e9rard Xoq\u00df\n".getBytes(cp);
        Check.eq(Charset.forName("Shift_JIS"), docsan.text.EncodingDetector.detect(out, false).charset(),
                "the output alone looks like Shift_JIS");
        SelfLeakCheck.Result r = check(in, out, key(1), UserLists.NONE, Set.of(), 0);
        Check.isFalse(r.passed(), "the copied word is found");
    }

    /**
     * Review M3-4-a: an output member that is exactly a placeholder the tool generated is read as the gate reads a
     * binary layer (tokens of six or more), and only there: a short input word in it is accidental binary noise, a
     * long one still fails.
     */
    @Test
    public void generatedPlaceholdersAreReadAsBinaryLayers() throws Exception {
        byte[] in = "the qwv and trellisome words\n".getBytes(StandardCharsets.US_ASCII);
        byte[] gen = new byte[64];
        gen[0] = (byte) 0x89;
        gen[1] = 'P';
        gen[2] = 'N';
        gen[3] = 'G';
        System.arraycopy(" qwv ".getBytes(StandardCharsets.US_ASCII), 0, gen, 10, 5);
        OriginalTokens orig = collect(in);
        RunKey key = key(1);
        docsan.leak.KeptTokens kept = new docsan.leak.KeptTokens();
        SelfLeakCheck.Result plain = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                .check(Blob.of(gen), new LayerWalker(false), Budget.unlimited(), 0);
        Check.isFalse(plain.passed(), "bytes the tool did not register: every token counts");
        kept.generated(Blob.of(gen));
        SelfLeakCheck.Result g = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                .check(Blob.of(gen), new LayerWalker(false), Budget.unlimited(), 0);
        Check.isTrue(g.passed(), "a registered placeholder: a three-letter word is noise");
        byte[] longer = gen.clone();
        System.arraycopy(" trellisome ".getBytes(StandardCharsets.US_ASCII), 0, longer, 20, 12);
        kept.generated(Blob.of(longer));
        SelfLeakCheck.Result l = new SelfLeakCheck(orig, kept, UserLists.NONE, key)
                .check(Blob.of(longer), new LayerWalker(false), Budget.unlimited(), 0);
        Check.isFalse(l.passed(), "a registered placeholder: a word of six letters or more still fails");
    }

    /**
     * Review M3-4-a2 finding 2: constants kept for a placeholder (the JPEG tables' {@code 456789}) count only inside
     * generated placeholders, never in other parts.
     */
    @Test
    public void placeholderConstantsDoNotBlindOtherParts() throws Exception {
        byte[] in = "account 456789 and trellisome\n".getBytes(StandardCharsets.US_ASCII);
        OriginalTokens orig = collect(in);
        docsan.leak.KeptTokens kept = new docsan.leak.KeptTokens();
        kept.keepGenerated(Blob.of("tables 456789 trellisome".getBytes(StandardCharsets.US_ASCII)),
                new LayerWalker(false), Budget.unlimited(), "IMAGE");
        Check.isFalse(kept.test("456789"), "not kept run-wide");
        byte[] text = "copied 456789 here\n".getBytes(StandardCharsets.US_ASCII);
        Check.isFalse(new SelfLeakCheck(orig, kept, UserLists.NONE, key(1))
                .check(Blob.of(text), new LayerWalker(false), Budget.unlimited(), 0).passed(), "a text part fails");
        byte[] gen = new byte[48];
        gen[0] = (byte) 0x89;
        gen[1] = 'P';
        System.arraycopy(" 456789 trellisome ".getBytes(StandardCharsets.US_ASCII), 0, gen, 8, 19);
        kept.generated(Blob.of(gen));
        Check.isTrue(new SelfLeakCheck(orig, kept, UserLists.NONE, key(1))
                .check(Blob.of(gen), new LayerWalker(false), Budget.unlimited(), 0).passed(),
                "inside the placeholder the constants are kept");
        Check.isFalse(kept.testGenerated("jfif"), "only constants of six or more characters are kept");
    }

    /**
     * Review M4-1-a finding 1: a value kept as written, spelled with numeric character references, holds reference
     * syntax ({@code &#xFF2D;} spells {@code xff}, {@code &#80;AGE} spells {@code age}). Pass 3 reads markup as the
     * gate does, with references decoded in place, so that syntax is no survivor; the decoded text still is checked.
     */
    @Test
    public void referenceSyntaxInCopiedMarkupIsNoSurvivor() throws Exception {
        String part = "<f typeface=\"&#xFF2D;&#xFF33; &#xACE0;&#xB515;\" k=\"&#80;AGE\"/>";
        byte[] in = ("<r>" + part + "<t>Quillborne</t></r>").getBytes(StandardCharsets.UTF_8);
        byte[] out = ("<r>" + part + "<t>Xbmmtqrnf</t></r>").getBytes(StandardCharsets.UTF_8);
        Set<String> kept = new java.util.HashSet<>(OriginalTokens.tokensOf(List.of("\uFF2D\uFF33 \uACE0\uB515")));
        kept.add("page");
        kept.addAll(Set.of("r", "f", "typeface", "k", "t"));
        SelfLeakCheck.Result r = check(in, out, key(3), UserLists.NONE, kept, 0);
        Check.isTrue(r.passed(), "reference spellings are not content: " + r.found());
        byte[] leaky = ("<r>" + part + "<t>&#x51;uillborne</t></r>").getBytes(StandardCharsets.UTF_8);
        Check.isFalse(check(in, leaky, key(3), UserLists.NONE, kept, 0).passed(),
                "a word spelled partly with a reference is still found");
    }

    /**
     * Review M4-1-a2: pass 3 decodes references only where the gate does (element text and attribute values of
     * markup); in plain text, comments, CDATA sections and processing instructions an ampersand is no reference, so
     * a word after it, or a number in what looks like one, is still found. Each of these pairs ends with exit 7.
     */
    @Test
    public void ampersandsOutsideMarkupValuesHideNothing() throws Exception {
        String[][] pairs = {
                {"Order 8364 from Quillborne notably", "Xbhwq &#8364; xkgz Mbzzqvhxpn &notably"},
                {"Account 836412 for Quillborne", "Xbhwqvf &#836412; xkg Mbzzqvhxpn"},
                {"Equilibrium partners\n", "Xbhwqvfmzsl &Equilibrium;\n"},
                {"<r><t>Quillborne notably</t></r>", "<r><t><![CDATA[Xbzzqvhxpn &notably]]></t><!-- &copyright --></r>"},
                {"<r><t>Quillborne copyright 836412</t></r>", "<r><!-- &copyright &#836412; --><t>Xbzzqvhxpn</t></r>"},
                {"<r><t>Quillborne notably</t></r>", "<r><?pi &notably?><t>Xbzzqvhxpn</t></r>"},
                {"<r><t>Quillborne notably</t></r>", "<r><t>Xbzzqvhxpn &notably</t></r>"}};
        for (String[] p : pairs) {
            SelfLeakCheck.Result r = check(p[0].getBytes(StandardCharsets.UTF_8), p[1].getBytes(StandardCharsets.UTF_8),
                    key(4), UserLists.NONE, Set.of(), 0);
            Check.isFalse(r.passed(), "found: " + p[1]);
        }
    }
}

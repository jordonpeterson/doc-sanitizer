package docsan.leak;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.RunBudget;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * M2-1 (PLAN.md section 6, leak): the layer walker reads archives as a leak checker does: members, names, comments
 * and extra fields, recursively, with the reader's refusals and the run's budget at every level. Words are invented.
 */
public class ArchiveWalkTest {
    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static RunBudget budget(Limits l) {
        return RunBudget.start(l, System.nanoTime());
    }

    private static LayerWalkerTest.Recorder walk(byte[] data, Budget b) throws Exception {
        LayerWalkerTest.Recorder r = new LayerWalkerTest.Recorder();
        new LayerWalker(false).walk(Blob.of(data), r, b);
        return r;
    }

    private static LayerWalkerTest.Recorder walk(byte[] data) throws Exception {
        return walk(data, budget(Limits.DEFAULTS));
    }

    private static void limit(byte[] data, Budget b, LogCode reason) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> walk(data, b), reason.name());
        Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "exit 8");
        Check.eq(reason, e.reason(), "reason");
    }

    private static byte[] zipOf(String name, byte[] data) {
        ZipMaker z = new ZipMaker();
        z.add(name, data).stored();
        return z.bytes();
    }

    @Test
    public void everyPlaceOfAnArchiveIsRead() throws Exception {
        byte[] stray = ZipMaker.localEntry("hiddenwharf.txt", utf8("the plovermint slept\n"), true);
        ZipMaker z = new ZipMaker().comment("archive by quillborne");
        z.add("docs/vantreck.txt", utf8("first marrowpins\n")).comment("member by ostrelline")
                .extra(utf8("4\u0012\u000e\u0000centralbrannow"))
                .localExtra(utf8("4\u0012\u000c\u0000localfernhill"))
                .then(stray);
        z.add("second.txt", utf8("then thistlecombe\n"));
        LayerWalkerTest.Recorder r = walk(z.bytes());
        for (String w : List.of("vantreck", "docs", "second", "marrowpins", "thistlecombe", "quillborne", "ostrelline",
                "centralbrannow", "localfernhill", "hiddenwharf", "plovermint")) {
            Check.isTrue(r.tokens().contains(w), "token " + w);
        }
        Check.eq(0, r.first("marrowpins").part(), "member 0 is part 0");
        Check.eq(1, r.first("thistlecombe").part(), "member 1 is part 1");
        Check.eq(LayerKind.NAME, r.first("vantreck").kind(), "names are read as names");
        Check.eq(LayerKind.META, r.first("ostrelline").kind(), "comments as meta");
    }

    @Test
    public void codePage437NamesAreReadBothWays() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add(new byte[] {'r', (byte) 0x82, 'v', 'e', 'l', 'i', 'n', '.', 't', 'x', 't'}, utf8("x\n")).flags(0);
        LayerWalkerTest.Recorder r = walk(z.bytes());
        Check.isTrue(r.tokens().contains("révelin"), "code page 437 reading: " + r.tokens());
    }

    @Test
    public void nestedArchivesAreWalkedAndCounted() throws Exception {
        byte[] inner = zipOf("deep.txt", utf8("the cobblewick\n"));
        byte[] mid = zipOf("inner.zip", inner);
        LayerWalkerTest.Recorder r = walk(mid);
        Check.isTrue(r.tokens().contains("cobblewick"), "nested member read");
        Check.eq(0, r.first("cobblewick").part(), "reported under the outer member");

        // The input is depth 0 (D2): a flat archive passes with --max-nesting 0, one inside it does not.
        walk(inner, budget(Limits.DEFAULTS.withMaxNesting(0)));
        limit(mid, budget(Limits.DEFAULTS.withMaxNesting(0)), LogCode.LIMIT_NESTING);
        walk(zipOf("b.zip", mid), budget(Limits.DEFAULTS));                 // two inside: allowed by default
        limit(zipOf("c.zip", zipOf("b.zip", mid)), budget(Limits.DEFAULTS), LogCode.LIMIT_NESTING);
    }

    @Test
    public void anArchiveInBase64IsOneLevelDown() throws Exception {
        byte[] text = utf8("attached " + Base64.getEncoder().encodeToString(zipOf("a.txt", utf8("the dunmerrow\n")))
                + "\n");
        Check.isTrue(walk(text).tokens().contains("dunmerrow"), "read");
        limit(text, budget(Limits.DEFAULTS.withMaxNesting(0)), LogCode.LIMIT_NESTING);
    }

    @Test
    public void refusalsApplyAtEveryLevel() {
        ZipMaker bad = new ZipMaker();
        bad.add("../up.txt", utf8("x")).stored();
        SanitizeException e = Check.fails(SanitizeException.class, () -> walk(zipOf("in.zip", bad.bytes())), "nested");
        Check.eq(ExitCode.POLICY_VIOLATION, e.code(), "exit 6 below the input");
        ZipMaker enc = new ZipMaker();
        enc.add("a.txt", utf8("x")).stored().flags(0x0801);
        String b64 = Base64.getEncoder().encodeToString(enc.bytes());
        e = Check.fails(SanitizeException.class, () -> walk(utf8("data " + b64 + "\n")), "in base64");
        Check.eq(ExitCode.ENCRYPTED_OR_PROTECTED, e.code(), "exit 4 in a decoded layer");
    }

    @Test
    public void limitsCountAcrossLevels() throws Exception {
        byte[] nested = zipOf("in.zip", zipOf("a.txt", utf8("x\n")));
        limit(nested, budget(Limits.DEFAULTS.withMaxMembers(1)), LogCode.LIMIT_MEMBERS);
        walk(nested, budget(Limits.DEFAULTS.withMaxMembers(2)));
        ZipMaker big = new ZipMaker();
        big.add("a.txt", new byte[10]).size(LayerWalker.MAX_MEMBER_BYTES + 1);
        limit(big.bytes(), budget(Limits.DEFAULTS), LogCode.LIMIT_MEMBER_SIZE);
    }

    @Test
    public void inflatedStreamsCountAgainstTheTotal() throws Exception {
        // a zlib stream (with its header) that inflates to 200 kB
        java.util.zip.Deflater z = new java.util.zip.Deflater(9, false);
        z.setInput(new byte[200_000]);
        z.finish();
        byte[] stream = new byte[4096];
        int m = z.deflate(stream);
        z.end();
        byte[] data = java.util.Arrays.copyOf(stream, m);
        limit(data, budget(Limits.DEFAULTS.withMaxTotalBytes(100_000)), LogCode.LIMIT_TOTAL_BYTES);
        walk(data, budget(Limits.DEFAULTS));
    }

    @Test
    public void localEntriesInsideOtherDataAreRead() throws Exception {
        byte[] entry = ZipMaker.localEntry("tucked.txt", utf8("a greywillow note\n"), true);
        byte[] data = new byte[entry.length + 6];
        System.arraycopy(utf8("prefix"), 0, data, 0, 6);
        System.arraycopy(entry, 0, data, 6, entry.length);
        LayerWalkerTest.Recorder r = walk(data);
        Check.isTrue(r.tokens().contains("greywillow"), "body of an embedded local entry");
        Check.isTrue(r.tokens().contains("tucked"), "its name");
    }

    @Test
    public void membersAreShownToTheListenerBeforeTheyAreRead() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[Content_Types].xml", utf8("<Types/>"));
        z.add("word/page.htm", utf8("<html>x</html>"));
        List<String> seen = new ArrayList<>();
        LayerWalker w = new LayerWalker(false).withMembers(m -> {
            seen.add(m.index() + " " + m.name() + " " + m.packagePart() + " " + m.content().length());
            return false;
        });
        w.walk(Blob.of(z.bytes()), new LayerWalkerTest.Recorder(), budget(Limits.DEFAULTS));
        Check.eq(List.of("0 [Content_Types].xml true 8", "1 word/page.htm true 14"), seen, "members in order");

        LayerWalker refusing = new LayerWalker(false).withMembers(m -> {
            throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.UNKNOWN_MEMBER, m.index());
        });
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> refusing.walk(Blob.of(z.bytes()), new LayerWalkerTest.Recorder(), budget(Limits.DEFAULTS)),
                "listener stops the walk");
        Check.eq(LogCode.UNKNOWN_MEMBER, e.reason(), "its reason");
    }

    @Test
    public void anArchiveHasNoEncodingOfItsOwn() throws Exception {
        Check.isTrue(new LayerWalker(false).encodingOf(Blob.of(zipOf("a.txt", utf8("x\n")))) == null, "null");
    }

    @Test
    public void selfCheckFindsAWordInAMemberName() throws Exception {
        byte[] in = zipOf("a.txt", utf8("the farrowdale\n"));
        LayerWalker w = new LayerWalker(false);
        OriginalTokens orig = OriginalTokens.collect(Blob.of(in), w, budget(Limits.DEFAULTS));
        byte[] out = zipOf("farrowdale.zzz", utf8("zzz qqq\n"));
        SelfLeakCheck.Result res = new SelfLeakCheck(orig, t -> false, docsan.scramble.UserLists.NONE,
                docsan.scramble.RunKey.fromSeed(new byte[] {1})).check(Blob.of(out), w, budget(Limits.DEFAULTS), 0);
        Check.eq(1L, res.found(), "the copied word in a name");
    }

    @Test
    public void commentsAndExtraFieldsAreAlsoReadAsOneLayer() throws Exception {
        // The gate joins them and judges "binary" by the joined layer's head: a text comment makes a binary extra
        // field's short words count.
        ZipMaker z = new ZipMaker().comment("plain words ".repeat(400));
        z.add("a.txt", utf8("x\n")).extra(new byte[] {0x55, 0x54, 9, 0, 1, 'x', 'y', 'w', 0, 0, 0, 'z', 'q'});
        LayerWalkerTest.Recorder r = walk(z.bytes());
        Check.isTrue(r.tokens().contains("xyw"), "short word in a binary extra field");
    }

    @Test
    public void aUnicodePathFieldIsReadAsAName() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("Jo Unu.txt", utf8("x\n")).extra(docsan.zip.ZipReaderTest.unicodePath("Jo Unu.txt", "J\u00f6 \u00dcn\u00fc.txt", 1, true));
        LayerWalkerTest.Recorder r = walk(z.bytes());
        Check.isTrue(r.tokens().contains("\u00fcn\u00fc"), "Unicode name: " + r.tokens());
    }

    /** {@code n} local headers with empty deflate data, each quoting the next in a stored block (overlapping strays). */
    private static byte[] quotedStrays(int n) {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        List<byte[]> hdrs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            byte[] name = utf8(String.format("s%04d", i));
            byte[] h = new byte[30 + name.length];
            h[0] = 'P';
            h[1] = 'K';
            h[2] = 3;
            h[3] = 4;
            h[4] = 20;
            h[8] = 8;
            h[26] = (byte) name.length;
            System.arraycopy(name, 0, h, 30, name.length);
            hdrs.add(h);
        }
        for (int i = 0; i < n; i++) {
            b.writeBytes(hdrs.get(i));
            if (i + 1 < n) {
                int len = hdrs.get(i + 1).length + 1;
                b.write(0);
                b.write(len & 0xFF);
                b.write(len >>> 8);
                b.write(~len & 0xFF);
                b.write((~len >>> 8) & 0xFF);
                b.write('X');
            }
        }
        b.writeBytes(ZipMaker.deflate(utf8("kernel words here")));
        return b.toByteArray();
    }

    @Test
    public void manyOverlappingStraysEndQuickly() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", utf8("plain\n")).then(quotedStrays(4000));
        byte[] one = z.bytes();
        ZipMaker six = new ZipMaker();
        for (int i = 0; i < 6; i++) {
            six.add("m" + i + ".zip", java.util.Arrays.copyOf(one, one.length + i));
        }
        for (byte[] in : List.of(one, six.bytes())) {
            long t0 = System.nanoTime();
            try {
                walk(in);
            } catch (SanitizeException e) {
                Check.eq(ExitCode.RESOURCE_LIMIT, e.code(), "a limit, if anything");
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Check.isTrue(ms < 8000, "ended in " + ms + " ms");
        }
    }
}

package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;
import docsan.zip.ZipWriterTest;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * M2-2 end to end: zip in, zip out. Members sanitized by their handlers, in input order, names scrambled with one
 * mapping, nothing of the archive's own metadata kept, one report part per input member; omissions under
 * {@code --unknown-members omit} and {@code --on-member-failure omit} end with exit 10. All words are invented.
 */
public class ArchiveRunTest {
    static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "tessaly", "brindlemoor",
            "notes", "drafts", "bundle", "payload", "secret", "inner", "deep", "orphan");

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] text(String w) {
        return utf8("the quillborne and " + w + " marrowpins 123456\n");
    }

    /** A successful run's report and output. */
    record Out(Map<?, ?> report, byte[] output, String stderr) {
        List<?> parts() {
            return (List<?>) report.get("parts");
        }

        Map<?, ?> part(int i) {
            return (Map<?, ?>) parts().get(i);
        }
    }

    /** Runs to a successful end ({@code exit} 0 or 10) and checks what every such run must hold. */
    static Out ok(String name, byte[] input, int exit, String... extra) throws Exception {
        try (Sandbox s = new Sandbox(name, input)) {
            Sandbox.Result r = s.run(s.args(extra));
            Check.eq(exit, r.exit(), "exit; log " + r.stderr());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.eq("", r.stdout(), "stdout");
            Check.eq(List.of(), s.strays(), "strays");
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.')) : "";
            Check.eq(List.of("out" + ext), TestPaths.listing(s.out), "one output");
            byte[] out = Files.readAllBytes(s.out.resolve("out" + ext));
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq(exit == 0 ? "OK" : "OK_WITH_OMISSIONS", m.get("status"), "status");
            String said = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
            String all = said + "\n" + unzipAll(out).toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(all.contains(w), "input word in output, report or log: " + w);
            }
            return new Out(m, out, r.stderr());
        }
    }

    /** Every name and every member's content of an archive, nested archives opened too. */
    static String unzipAll(byte[] zip) throws Exception {
        StringBuilder b = new StringBuilder();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                b.append(e.getName()).append('\n');
                byte[] d = z.readAllBytes();
                b.append(new String(d, StandardCharsets.ISO_8859_1)).append('\n');
                if (d.length > 4 && d[0] == 'P' && d[1] == 'K') {
                    b.append(unzipAll(d));
                }
            }
        }
        return b.toString();
    }

    @Test
    public void membersComeOutScrambledInOrderWithOneNameMapping() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes/", new byte[0]).stored();
        z.add("notes/drafts.txt", text("tessaly")).comment("brindlemoor").extra(new byte[] {0x55, 0x54, 1, 0, 1});
        z.add("notes/bundle.csv", text("payload")).stored();
        z.add("secret.txt", text("orphan"));
        z.comment("vantreck");
        z.suffix(utf8(" marrowpins suffix"));
        Out o = ok("a.zip", z.bytes(), 0);

        List<ZipWriterTest.Raw> raw = ZipWriterTest.parse(o.output());
        Check.eq(4, raw.size(), "members");
        String folder = raw.get(0).name();
        Check.isTrue(folder.endsWith("/") && folder.length() == "notes/".length(), "folder entry " + folder);
        Check.isTrue(raw.get(1).name().startsWith(folder) && raw.get(2).name().startsWith(folder),
                "one name for the folder: " + raw);
        Check.isTrue(raw.get(1).name().endsWith(".txt") && raw.get(2).name().endsWith(".csv")
                && raw.get(3).name().endsWith(".txt"), "extensions kept: " + raw);
        Check.eq(raw.get(1).name().length(), "notes/drafts.txt".length(), "same length");
        Check.eq(8, raw.get(1).method(), "deflated stays deflated");
        Check.eq(0, raw.get(2).method(), "stored stays stored");
        Check.eq(0, raw.get(0).method(), "folder stored");

        List<?> parts = o.parts();
        Check.eq(4, parts.size(), "one part per member");
        List<String> handlers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Map<?, ?> p = o.part(i);
            Check.eq((long) i, ((Number) p.get("index")).longValue(), "index");
            Check.eq(raw.get(i).name(), p.get("path"), "path is the output name");
            Check.eq(Boolean.TRUE, p.get("renamed"), "renamed");
            handlers.add((String) p.get("handler"));
        }
        Check.eq(List.of("directory", "text", "text", "text"), handlers, "handlers");
        Check.eq(4L, ((Number) ((Map<?, ?>) o.report().get("renames")).get("members")).longValue(), "renames");
    }

    @Test
    public void nestedArchivesAreSanitizedAndReportedAsChildren() throws Exception {
        ZipMaker inner = new ZipMaker();
        inner.add("deep.txt", text("tessaly")).comment("brindlemoor");
        ZipMaker outer = new ZipMaker();
        outer.add("outer.txt", text("vantreck"));
        outer.add("inner.zip", inner.bytes());
        Out o = ok("a.zip", outer.bytes(), 0);
        Map<?, ?> p = o.part(1);
        Check.eq("archive", p.get("handler"), "nested handler");
        List<?> children = (List<?>) p.get("children");
        Check.eq(1, children.size(), "one child");
        Map<?, ?> c = (Map<?, ?>) children.get(0);
        Check.eq(0L, ((Number) c.get("index")).longValue(), "child index");
        Check.eq("text", c.get("handler"), "child handler");

        byte[] nested = ZipWriterTest.member(o.output(), 1);
        List<ZipWriterTest.Raw> raw = ZipWriterTest.parse(nested);
        Check.eq(c.get("path"), raw.get(0).name(), "child path is the nested output name");
        Check.isTrue(ZipWriterTest.parse(o.output()).get(1).name().endsWith(".zip"), "nested keeps .zip");

        // Too deep for the option: pass 1 refuses before anything is written.
        try (Sandbox s = new Sandbox("a.zip", outer.bytes())) {
            Check.eq(8, s.run(s.args("--max-nesting", "0")).exit(), "nesting");
        }
    }

    @Test
    public void unknownMembersAreLeftOutUnderOmit() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes.txt", text("tessaly"));
        z.add("payload.bin", new byte[] {0, 1, 2, 'q', 'u', 'i', 'l', 'l', (byte) 0xFF, (byte) 0xFE, 0, 0, 7});
        z.add("drafts.txt", text("vantreck"));
        Out o = ok("a.zip", z.bytes(), 10, "--unknown-members", "omit");
        List<ZipWriterTest.Raw> raw = ZipWriterTest.parse(o.output());
        Check.eq(2, raw.size(), "omitted member not written");
        Map<?, ?> p = o.part(1);
        Check.eq("omitted", p.get("action"), "action");
        Check.isTrue(p.get("path") == null, "null path");
        Check.eq("policy:unknown_member", p.get("reason"), "reason");
        Check.eq(raw.get(1).name(), o.part(2).get("path"), "later member keeps its place");
        Check.isTrue(o.stderr().contains("E1001 1 6"), "logged by index: " + o.stderr());
    }

    @Test
    public void memberFailuresAreLeftOutUnderOmit() throws Exception {
        ZipMaker enc = new ZipMaker();
        enc.add("notes.txt", text("tessaly"));
        enc.add("secret.txt", text("vantreck")).stored().flags(0x0801);
        Out o = ok("a.zip", enc.bytes(), 10, "--on-member-failure", "omit");
        Check.eq("failure:encrypted", o.part(1).get("reason"), "encrypted");
        Check.eq(1, ZipWriterTest.parse(o.output()).size(), "one written");

        ZipMaker empty = new ZipMaker();
        empty.add("notes.txt", text("tessaly"));
        empty.add("secret.docx", new byte[0]);
        o = ok("a.zip", empty.bytes(), 10, "--on-member-failure", "omit");
        Check.eq("failure:corrupt", o.part(1).get("reason"), "corrupt");

        // A broken archive inside: left out, and its own damage does not stop pass 1.
        ZipMaker brokenMaker = new ZipMaker();
        brokenMaker.add("deep.txt", text("orphan"));
        byte[] broken = brokenMaker.bytes();
        ZipMaker hasBroken = new ZipMaker();
        hasBroken.add("notes.txt", text("tessaly"));
        hasBroken.add("inner.zip", java.util.Arrays.copyOf(broken, broken.length - 6));
        try (Sandbox s = new Sandbox("a.zip", hasBroken.bytes())) {
            Check.eq(5, s.run(s.args()).exit(), "fails by default");
        }
        o = ok("a.zip", hasBroken.bytes(), 10, "--on-member-failure", "omit");
        Check.eq("failure:corrupt", o.part(1).get("reason"), "broken inner archive");

        // Unknown members still follow --unknown-members, not --on-member-failure.
        ZipMaker unknown = new ZipMaker();
        unknown.add("payload.bin", new byte[] {0, 1, 2, 3, (byte) 0xFF, 0, 9, 9});
        try (Sandbox s = new Sandbox("a.zip", unknown.bytes())) {
            Check.eq(6, s.run(s.args("--on-member-failure", "omit")).exit(), "unknown member");
        }
    }

    @Test
    public void omissionsDeepInsideAreCounted() throws Exception {
        ZipMaker inner = new ZipMaker();
        inner.add("deep.txt", text("tessaly"));
        inner.add("payload.bin", new byte[] {0, 1, 2, 3, (byte) 0xFF, 0, 9, 9});
        ZipMaker outer = new ZipMaker();
        outer.add("inner.zip", inner.bytes());
        Out o = ok("a.zip", outer.bytes(), 10, "--unknown-members", "omit");
        Map<?, ?> c = (Map<?, ?>) ((List<?>) o.part(0).get("children")).get(1);
        Check.eq("omitted", c.get("action"), "nested omission");
        Check.eq(1, ZipWriterTest.parse(ZipWriterTest.member(o.output(), 0)).size(), "nested output lacks it");
    }

    @Test
    public void aSeededRunIsRepeatable() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes/drafts.txt", text("tessaly"));
        ZipMaker inner = new ZipMaker();
        inner.add("deep.txt", text("vantreck"));
        z.add("inner.zip", inner.bytes());
        Out a = ok("a.zip", z.bytes(), 0);
        Out b = ok("a.zip", z.bytes(), 0);
        Check.isTrue(java.util.Arrays.equals(a.output(), b.output()), "same bytes");
    }

    @Test
    public void anEmptyArchiveGivesAnEmptyArchive() throws Exception {
        Out o = ok("a.zip", new ZipMaker().bytes(), 0);
        Check.eq(0, ZipWriterTest.parse(o.output()).size(), "no members");
        Check.eq(0, o.parts().size(), "no parts");
    }

    @Test
    public void wordsOfAnUnreadableMemberAreNeverProduced() throws Exception {
        // Review M2-2-a finding 1: three-letter words, so a scramble of one member often spells another's. The
        // member with a wrong CRC is left out; its words must not come out of the other member either.
        java.util.Random rnd = new java.util.Random(11);
        List<String> all = new ArrayList<>();
        for (char a = 'a'; a <= 'z'; a++) {
            for (char b = 'a'; b <= 'z'; b++) {
                for (char c = 'a'; c <= 'z'; c++) {
                    all.add("" + a + b + c);
                }
            }
        }
        java.util.Collections.shuffle(all, rnd);
        String good = String.join(" ", all.subList(0, 300)) + "\n";
        java.util.Set<String> badWords = new java.util.HashSet<>(all.subList(300, 9000));
        ZipMaker z = new ZipMaker();
        z.add("good.txt", utf8(good));
        z.add("bad.txt", utf8(String.join(" ", all.subList(300, 9000)) + "\n")).crc(4242);
        try (Sandbox s = new Sandbox("a.zip", z.bytes())) {
            Sandbox.Result r = s.run(s.args("--on-member-failure", "omit"));
            Check.eq(10, r.exit(), "exit; log " + r.stderr());
            byte[] out = Files.readAllBytes(s.out.resolve("out.zip"));
            String text = new String(ZipWriterTest.member(out, 0), StandardCharsets.UTF_8);
            for (String w : text.trim().split(" ")) {
                // A word of only a-f counts as a token from six letters (CONTRACT 1.7): too short here to check.
                boolean hex = w.chars().allMatch(c -> c >= 'a' && c <= 'f');
                Check.isFalse(!hex && badWords.contains(w.toLowerCase(Locale.ROOT)),
                        "a word of the left-out member: " + w);
            }
        }
    }

    @Test
    public void memberExtensionsFollowTheSingleFileRule() throws Exception {
        // Review M2-2-a finding 2: CONTRACT 1.2's mismatch rule applies to members (D6); every extension is kept.
        ZipMaker z = new ZipMaker();
        z.add("notes.txt", text("tessaly"));
        z.add("drafts.docx", text("vantreck"));
        try (Sandbox s = new Sandbox("a.zip", z.bytes())) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(3, r.exit(), "strict: the member's mismatch fails the run");
            Check.isTrue(r.stderr().contains("E0311 1"), "logged by index: " + r.stderr());
        }
        Out o = ok("a.zip", z.bytes(), 10, "--on-member-failure", "omit");
        Check.eq("failure:unsupported", o.part(1).get("reason"), "left out under omit");
        o = ok("a.zip", z.bytes(), 0, "--strictness", "standard");
        List<?> warnings = (List<?>) o.report().get("warnings");
        Check.eq(1, warnings.size(), "one warning");
        Check.eq(1L, ((Number) ((Map<?, ?>) warnings.get(0)).get("part_index")).longValue(), "its part");
        Check.isTrue(((String) o.part(1).get("path")).endsWith(".docx"), "extension kept");

        ZipMaker y = new ZipMaker();
        y.add("settings.yaml", text("brindlemoor"));
        try (Sandbox s = new Sandbox("a.zip", y.bytes())) {
            Check.eq(3, s.run(s.args()).exit(), "an extension no type has is a mismatch under strict");
        }
        o = ok("a.zip", y.bytes(), 0, "--strictness", "standard");
        Check.isTrue(((String) o.part(0).get("path")).endsWith(".yaml"), "unknown extension kept");
    }
}

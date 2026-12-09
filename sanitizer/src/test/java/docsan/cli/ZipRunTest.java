package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M2-1 and M2-2 end to end: an archive is read, checked and classified in pass 1, so its refusals come with a
 * report, no output and nothing left behind; a valid archive of handled types comes out sanitized (M2-2,
 * {@link ArchiveRunTest} for the output itself); members of types whose handler is not built still end with exit 70.
 * Also the run's budget: limits from the command line, and {@code --timeout} with its watchdog. All words are
 * invented.
 */
public class ZipRunTest {
    private static final String WORDS = "the quillborne and vantreck marrowpins\n";

    private static byte[] text() {
        return WORDS.getBytes(StandardCharsets.UTF_8);
    }

    private static Map<?, ?> run(String name, byte[] bytes, int exit, String log, String... extra) throws Exception {
        try (Sandbox s = new Sandbox(name, bytes)) {
            Sandbox.Result r = s.run(s.args(extra));
            return check(s, r, exit, log);
        }
    }

    private static Map<?, ?> check(Sandbox s, Sandbox.Result r, int exit, String log) throws Exception {
        Check.eq(exit, r.exit(), "exit; log " + r.stderr());
        Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
        Check.isTrue(m.get("output") == null, "no output in the report");
        Check.isTrue(r.stderr().startsWith("docsan: " + log), "log " + r.stderr());
        Check.eq("", r.stdout(), "stdout");
        Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
        Check.eq(List.of(), s.strays(), "strays, temp directory included");
        String all = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
        for (String w : List.of("quillborne", "vantreck", "marrowpins", "notes", "secret")) {
            Check.isFalse(all.contains(w), "input word in report or log: " + w);
        }
        return m;
    }

    private static byte[] zip(String... names) {
        ZipMaker z = new ZipMaker();
        for (String n : names) {
            z.add(n, text());
        }
        return z.bytes();
    }

    @Test
    public void aValidArchiveIsReadAndThenNotBuilt() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes/a.txt", text());
        z.add("page.html", ("<!doctype html><p><!--[if gte vml 1]><v:shape o:gfxdata=\"UEsDBBQABgAIAAAAIQ==\"></v:shape>"
                + "<![endif]-->quillborne</p>").getBytes(StandardCharsets.UTF_8));
        z.add("inner.zip", zip("deep.txt"));
        Map<?, ?> m = run("bundle.zip", z.bytes(), 70, "E7014");   // VML base64 data: a kind not built in HTML
        Check.eq("zip", ((Map<?, ?>) m.get("input")).get("detected_type"), "detected");
    }

    @Test
    public void unsafeArchivesArePolicyViolations() throws Exception {
        run("a.zip", zip("notes.txt", "../secret.txt"), 6, "E0602 1");
        run("a.zip", zip("Notes.txt", "notes.TXT"), 6, "E0603 1");
        ZipMaker link = new ZipMaker();
        link.add("notes.txt", "/elsewhere".getBytes(StandardCharsets.US_ASCII)).external(0120777L << 16);
        run("a.zip", link.bytes(), 6, "E0604 0");
    }

    @Test
    public void unknownMembersFollowTheOption() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("notes.txt", text());
        z.add("blob.bin", new byte[] {0, 1, 2, 'q', 'u', 'i', 'l', 'l', (byte) 0xFF, (byte) 0xFE, 0, 0});
        run("a.zip", z.bytes(), 6, "E0605 1");
        ArchiveRunTest.ok("a.zip", z.bytes(), 10, "--unknown-members", "omit");
        // An unknown member inside a nested archive is refused too.
        ZipMaker outer = new ZipMaker();
        outer.add("inner.zip", z.bytes());
        run("a.zip", outer.bytes(), 6, "E0605 1");
    }

    @Test
    public void memberFailuresFailTheArchive() throws Exception {
        ZipMaker enc = new ZipMaker();
        enc.add("notes.txt", text()).stored().flags(0x0801);
        run("a.zip", enc.bytes(), 4, "E0402 0");
        ZipMaker empty = new ZipMaker();
        empty.add("notes.txt", text());
        empty.add("secret.docx", new byte[0]);
        run("a.zip", empty.bytes(), 5, "E0501");
    }

    @Test
    public void limitsComeFromTheCommandLine() throws Exception {
        ZipMaker bomb = new ZipMaker();
        bomb.add("notes.txt", text());
        bomb.add("zeros.txt", "0 ".repeat(2 * 1024 * 1024).getBytes(StandardCharsets.US_ASCII));
        run("a.zip", bomb.bytes(), 8, "E0803 1");
        ArchiveRunTest.ok("a.zip", bomb.bytes(), 0, "--max-ratio", "10000");
        run("a.zip", zip("a.txt", "b.txt", "c.txt"), 8, "E0801", "--max-members", "2");
        run("a.zip", zip("a.txt", "b.txt"), 8, "E0802", "--max-total-bytes", "50B");
        ZipMaker nest = new ZipMaker();
        nest.add("inner.zip", zip("a.txt"));
        run("a.zip", nest.bytes(), 8, "E0808 1", "--max-nesting", "0");
        byte[] deep = zip("a.txt");
        for (int i = 0; i < 3; i++) {
            ZipMaker up = new ZipMaker();
            up.add("level" + i + ".zip", deep);
            deep = up.bytes();
        }
        run("a.zip", deep, 8, "E0808 3");
        // A single file's own bytes count against --max-total-bytes.
        run("a.txt", text(), 8, "E0802", "--max-total-bytes", "10B");
    }

    @Test
    public void aTimeoutEndsTheRunWithExit8() throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            b.append("quillborne vantreck marrowpins ").append(i).append('\n');
        }
        run("a.txt", b.toString().getBytes(StandardCharsets.UTF_8), 8, "E0809", "--timeout", "1ms");
    }

    @Test
    public void theWatchdogEndsARunThatDoesNotTick() throws Exception {
        List<Integer> halted = new ArrayList<>();
        Thread runner = Thread.currentThread();
        RunController.Stages stuck = run -> {
            long until = System.nanoTime() + 30_000_000_000L;
            while (System.nanoTime() < until) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    break;
                }
            }
            Thread.interrupted();
            return DeliveryTest.produce(run, docsan.core.ExitCode.OK);
        };
        try (Sandbox s = new Sandbox("a.txt", text())) {
            long t0 = System.nanoTime();
            Sandbox.Result r = s.run(stuck, code -> {
                halted.add(code);
                runner.interrupt();
            }, s.args("--timeout", "100ms"));
            Thread.interrupted();
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Check.eq(List.of(8), halted, "halted with 8");
            Check.isTrue(ms < 10_000, "ended after the grace period, not the stage: " + ms);
            Map<?, ?> m = check(s, r, 8, "E0809");
            Check.eq("RESOURCE_LIMIT", m.get("status"), "status");
            Check.isTrue(m.get("input") instanceof Map, "input block");
        }
    }

    @Test
    public void aRunThatFinishesInTimeIsNotHalted() throws Exception {
        List<Integer> halted = new ArrayList<>();
        try (Sandbox s = new Sandbox("a.txt", text())) {
            Sandbox.Result r = s.run(null, halted::add, s.args("--timeout", "300ms"));
            Check.eq(0, r.exit(), "exit");
            Thread.sleep(1500);
            Check.eq(List.of(), halted, "never halted");
        }
    }
}

package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * M0-1: a valid run whose type has no handler yet ends with exit 70 and a schema-valid report; misuse with exit 2 and
 * a minimal one. (Until M1-5 every valid run ended with exit 70; plain text now succeeds, see {@code TxtRunTest}.)
 */
public class RunControllerTest {

    private static void noContent(Sandbox.Result r) {
        String all = (r.stderr() + "\n" + (r.report() == null ? "" : new String(r.report(), StandardCharsets.UTF_8)))
                .toLowerCase(Locale.ROOT);
        for (String w : Sandbox.INPUT_WORDS) {
            Check.isFalse(all.contains(w), "report or log carries input word " + w);
        }
    }

    /**
     * An HTML page holding the words of the sample text, with VML base64 data in a conditional comment: a kind no item
     * builds in HTML (M6-3 review F5). M6-4 built {@code data:} URLs, the kind this test used before.
     */
    static byte[] page() {
        return ("<!doctype html><p><!--[if gte vml 1]><v:shape o:gfxdata=\"UEsDBBQABgAIAAAAIQ==\"></v:shape><![endif]-->"
                + "Quillborne Vantreck ordered seventeen marrowpins from the Ostrelline "
                + "depot. Invoice 4471902, filed under Brannoway.</p>\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void aKindThatIsNotBuiltEndsWithInternalErrorAndAReport() throws Exception {
        try (Sandbox s = new Sandbox("page.html", page())) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(70, r.exit(), "exit");
            Check.isTrue(r.report() != null, "report written");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq("INTERNAL_ERROR", m.get("status"), "status");
            Check.eq(Boolean.TRUE, ((Map<?, ?>) m.get("config")).get("seeded"), "seeded");
            Check.isTrue(m.containsKey("output") && m.get("output") == null, "output null");
            Check.eq("", r.stdout(), "stdout");
            Check.eq("docsan: E7014 " + (100 + docsan.html.AttrPolicy.Cls.BASE64.ordinal()) + "\n", r.stderr(),
                    "logged: a kind not built (VML base64 data)");
            Check.eq(List.of(), docsan.testkit.TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "stray writes");
            Check.isTrue(s.inputUnchanged(), "input unchanged");
            noContent(r);
        }
    }

    @Test
    public void unseededRunSaysSo() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run("--input", s.input.toString(), "--output-dir", s.out.toString(),
                    "--report", s.report.toString(), "--strictness", "standard");
            Check.eq(0, r.exit(), "exit");
            Map<?, ?> cfg = (Map<?, ?>) ((Map<?, ?>) MiniJson.parse(r.report())).get("config");
            Check.eq(Boolean.FALSE, cfg.get("seeded"), "seeded");
            Check.eq("standard", cfg.get("strictness"), "strictness");
        }
    }

    @Test
    public void reportsOfTwoRunsDifferOnlyInTiming() throws Exception {
        try (Sandbox s = new Sandbox(); Sandbox t = new Sandbox()) {
            String a = new String(s.run(s.args()).report(), StandardCharsets.UTF_8);
            String b = new String(t.run(t.args()).report(), StandardCharsets.UTF_8);
            Check.eq(a.replaceAll("\"duration_ms\": \\d+", ""), b.replaceAll("\"duration_ms\": \\d+", ""), "reports");
        }
    }

    @Test
    public void misuseEndsWithExitTwoAndAMinimalReport() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(s.args("--strictness", "lax"));
            Check.eq(2, r.exit(), "exit");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(r.report());
            Check.eq(Set.of("contract_version", "tool", "status", "exit_code"), m.keySet(), "minimal");
            Check.eq("USAGE_ERROR", m.get("status"), "status");
            Check.isTrue(r.stderr().startsWith("docsan: E0204"), "bad value logged with its position");
            Check.eq("", r.stdout(), "stdout");
            Check.eq(List.of(), s.strays(), "strays");
            noContent(r);
        }
    }

    @Test
    public void misuseNeverWritesIntoTheOutputDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run("--input", s.input.toString(), "--output-dir", s.out.toString(),
                    "--report", s.out.resolve("report.json").toString());
            Check.eq(2, r.exit(), "exit");
            Check.eq(List.of(), docsan.testkit.TestPaths.listing(s.out), "output dir empty");
            Check.isTrue(r.stderr().contains("E0221"), "skipped report logged");
        }
    }

    @Test
    public void misuseWithoutAReportPathWritesNothing() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run("--input", s.input.toString(), "--output-dir", s.out.toString());
            Check.eq(2, r.exit(), "exit");
            Check.isTrue(r.report() == null, "no report");
            Check.eq(List.of(), s.strays(), "strays");
            Check.eq(List.of(), docsan.testkit.TestPaths.listing(s.out), "output dir empty");
        }
    }

    @Test
    public void reportWithoutAValueWritesNothingInTheWorkingDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run("--input", s.input.toString(), "--output-dir", s.out.toString(),
                    "--report", "--max-ratio", "5");
            Check.eq(2, r.exit(), "exit");
            Check.eq(List.of(), s.strays(), "strays");
        }
    }

    @Test
    public void symlinkedReportNeverLandsInTheOutputDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            java.nio.file.Path link = Files.createSymbolicLink(s.root.resolve("rep.json"),
                    s.out.resolve("sneaky.json"));
            for (String[] extra : new String[][] {{}, {"--numbers", "bogus"}}) {
                java.util.List<String> a = new java.util.ArrayList<>(List.of("--input", s.input.toString(),
                        "--output-dir", s.out.toString(), "--report", link.toString()));
                a.addAll(List.of(extra));
                Sandbox.Result r = s.run(a.toArray(new String[0]));
                Check.eq(2, r.exit(), "exit");
                Check.eq(List.of(), docsan.testkit.TestPaths.listing(s.out), "output dir empty");
            }
            Files.delete(link);
        }
    }

    @Test
    public void dotDotAfterASymlinkNeverPutsTheReportInTheOutputDirectory() throws Exception {
        try (Sandbox s = new Sandbox()) {
            java.nio.file.Path sub = Files.createDirectory(s.out.resolve("sub"));
            java.nio.file.Path x = Files.createDirectory(s.root.resolve("x"));
            Files.createSymbolicLink(x.resolve("link"), sub);
            String[][] runs = {
                {"--output-dir", s.out.toString(), "--report", x + "/link/../rep.json"},
                {"--output-dir", s.out.toString(), "--report", x + "/link/../rep.json", "--numbers", "bogus"},
                {"--output-dir", x + "/link/..", "--report", s.out.resolve("rep.json").toString()},
                {"--output-dir", x + "/link/..", "--report", s.out.resolve("rep.json").toString(), "--dates", "x"},
            };
            for (String[] run : runs) {
                java.util.List<String> a = new java.util.ArrayList<>(List.of("--input", s.input.toString()));
                a.addAll(List.of(run));
                Sandbox.Result r = s.run(a.toArray(new String[0]));
                Check.eq(2, r.exit(), "exit for " + a);
                Check.eq(List.of("sub/"), docsan.testkit.TestPaths.listing(s.out), "output dir for " + a);
            }
        }
    }

    @Test
    public void anExistingReportFileIsReplaced() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Files.writeString(s.report, "x".repeat(5000));
            Sandbox.Result r = s.run(s.args());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
        }
    }

    @Test
    public void inputWordsInArgumentsDoNotReachTheLog() throws Exception {
        try (Sandbox s = new Sandbox("Quillborne-Vantreck.txt")) {
            Sandbox.Result r = s.run(s.args("--Brannoway", "x"));
            Check.eq(2, r.exit(), "exit");
            noContent(r);
            r = s.run(s.args());
            Check.eq(0, r.exit(), "exit");
            noContent(r);
        }
    }
}

package docsan.cli;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** M1-5: plain text end to end through the controller (PLAN.md 2.3 steps 1 to 10, section 6 "cli"). */
public class TxtRunTest {

    private static Map<?, ?> json(byte[] report) {
        return (Map<?, ?>) MiniJson.parse(report);
    }

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    /** No input word in the report, the log or stdout; nothing on stdout; nothing where the contract forbids. */
    private static void clean(Sandbox s, Sandbox.Result r) throws Exception {
        String all = (r.stdout() + r.stderr() + (r.report() == null ? "" : new String(r.report(), StandardCharsets.UTF_8)))
                .toLowerCase(Locale.ROOT);
        for (String w : Sandbox.INPUT_WORDS) {
            Check.isFalse(all.contains(w), "report or log carries " + w);
        }
        Check.eq("", r.stdout(), "stdout");
        Check.eq(List.of(), s.strays(), "stray writes, temp directory included");
        Check.isTrue(s.inputUnchanged(), "input unchanged");
        Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
    }

    @Test
    public void textRunSucceedsWithACompleteReport() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit");
            Check.eq("", r.stderr(), "nothing logged");
            clean(s, r);
            Check.eq(List.of("out.txt"), TestPaths.listing(s.out), "one output");
            byte[] in = Files.readAllBytes(s.input);
            byte[] out = Files.readAllBytes(s.out.resolve("out.txt"));
            Check.eq((long) in.length, (long) out.length, "ASCII stays ASCII: same length");
            String o = new String(out, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            for (String w : Sandbox.INPUT_WORDS) {
                Check.isFalse(o.contains(w), "output carries " + w);
            }
            Map<?, ?> m = json(r.report());
            Check.eq("OK", m.get("status"), "status");
            Map<?, ?> output = (Map<?, ?>) m.get("output");
            Check.eq(sha(out), output.get("sha256"), "output hash");
            Check.eq("out.txt", output.get("relative_path"), "relative path");
            Check.eq("txt", ((Map<?, ?>) m.get("input")).get("detected_type"), "detected type");
            List<?> parts = (List<?>) m.get("parts");
            Check.eq(1, parts.size(), "one part");
            Map<?, ?> p = (Map<?, ?>) parts.get(0);
            Check.eq(0L, ((Number) p.get("index")).longValue(), "index 0");
            Check.eq("out.txt", p.get("path"), "path is the output name");
            Check.eq("text", p.get("handler"), "handler");
            Check.eq("scrambled", p.get("action"), "action");
            Map<?, ?> slc = (Map<?, ?>) m.get("self_leak_check");
            Check.eq(0L, ((Number) slc.get("survivors")).longValue(), "no survivors");
            Check.isTrue(((Number) slc.get("original_tokens")).longValue() > 5, "original tokens counted");
            Map<?, ?> cfg = (Map<?, ?>) m.get("config");
            Check.eq(0L, ((Number) cfg.get("user_allowlist_entries")).longValue(), "no allowlist entries");
            Check.eq(0L, ((Number) cfg.get("deny_list_entries")).longValue(), "no deny-list entries");
            Check.eq(List.of(), m.get("surviving_allowlisted_strings"), "nothing allowlisted");
        }
    }

    @Test
    public void seededRunsRepeatAndUnseededRunsDiffer() throws Exception {
        try (Sandbox a = new Sandbox(); Sandbox b = new Sandbox(); Sandbox c = new Sandbox()) {
            String ra = new String(a.run(a.args()).report(), StandardCharsets.UTF_8);
            String rb = new String(b.run(b.args()).report(), StandardCharsets.UTF_8);
            Check.eq(ra.replaceAll("\"duration_ms\": \\d+", ""), rb.replaceAll("\"duration_ms\": \\d+", ""),
                    "same report but for timing");
            Check.bytesEq(Files.readAllBytes(a.out.resolve("out.txt")), Files.readAllBytes(b.out.resolve("out.txt")),
                    "same seed, same output");
            Check.eq(0, c.run("--input", c.input.toString(), "--output-dir", c.out.toString(), "--report",
                    c.report.toString()).exit(), "unseeded exit");
            Check.isFalse(java.util.Arrays.equals(Files.readAllBytes(a.out.resolve("out.txt")),
                    Files.readAllBytes(c.out.resolve("out.txt"))), "a fresh key gives another output");
        }
    }

    @Test
    public void emptyTextGivesAnEmptyOutput() throws Exception {
        try (Sandbox s = new Sandbox("empty.txt", new byte[0])) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit");
            clean(s, r);
            Check.eq(0L, Files.size(s.out.resolve("out.txt")), "empty output");
        }
    }

    @Test
    public void userListsAreAppliedAndCounted() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path allow = Files.writeString(s.root.resolve("allow.txt"), "# kept on purpose\nBrannoway\nOstrelline\n");
            Path deny = Files.writeString(s.root.resolve("deny.txt"), "ord\n");
            Sandbox.Result r = s.run(s.args("--allowlist", allow.toString(), "--deny-list", deny.toString()));
            Check.eq(0, r.exit(), "exit");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            String out = Files.readString(s.out.resolve("out.txt"));
            Check.isTrue(out.contains("Brannoway") && out.contains("Ostrelline"), "allowlisted words kept");
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains("quillborne"), "other words scrambled");
            Check.isFalse(out.toLowerCase(Locale.ROOT).contains("ord"), "deny-list entry nowhere in the output");
            Map<?, ?> m = json(r.report());
            Map<?, ?> cfg = (Map<?, ?>) m.get("config");
            Check.eq(2L, ((Number) cfg.get("user_allowlist_entries")).longValue(), "allowlist entries");
            Check.eq(1L, ((Number) cfg.get("deny_list_entries")).longValue(), "deny-list entries");
            List<?> sv = (List<?>) m.get("surviving_allowlisted_strings");
            Check.eq(2, sv.size(), "two survivors");
            Check.eq("Brannoway", ((Map<?, ?>) sv.get(0)).get("value"), "first, by entry");
            Check.eq(1L, ((Number) ((Map<?, ?>) sv.get(0)).get("count")).longValue(), "count");
            Check.eq(0L, ((Number) ((Map<?, ?>) m.get("self_leak_check")).get("survivors")).longValue(),
                    "kept on purpose is no survivor");
        }
    }

    @Test
    public void aBadListFileIsMisuse() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Path allow = Files.writeString(s.root.resolve("allow.txt"), "fine\ntwo words\n");
            Sandbox.Result r = s.run(s.args("--allowlist", allow.toString()));
            Check.eq(2, r.exit(), "exit");
            Check.eq("docsan: E0217 2\n", r.stderr(), "logged with the line number, never the line");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.eq("USAGE_ERROR", json(r.report()).get("status"), "status");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Files.write(allow, new byte[] {'o', 'k', '\n', (byte) 0xFF, '\n'});
            r = s.run(s.args("--allowlist", allow.toString()));
            Check.eq(2, r.exit(), "not UTF-8: exit");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Files.delete(allow);
            Check.eq(List.of(), s.strays(), "strays");
        }
    }

    /**
     * M1-3: an unencodable replacement is exit 70, and the output directory stays empty. Since review M1-5-a no input
     * produces one (a letter without an encodable alternative stays, CONTRACT 1.7), so a stand-in for steps 5 to 7
     * runs the text handler with an engine that misses its charset restriction: the defect the encoder guards against.
     */
    @Test
    public void unencodableReplacementLeavesNoOutput() throws Exception {
        // œ, š, ž are windows-1252 letters whose block (Latin Extended-A) is mostly outside windows-1252.
        byte[] in = "Le garçon de Brévannes a noté: œuvre, sœur, Šárka, žalm, nœud, Œdipe, maš.\n"
                .getBytes(Charset.forName("windows-1252"));
        RunController.Stages unrestricted = run -> {
            docsan.scramble.ScrambleEngine engine = new docsan.scramble.ScrambleEngine(run.key(),
                    docsan.scramble.AvoidSet.EMPTY);
            docsan.container.HandlerRegistry reg = docsan.container.HandlerRegistry.standard();
            docsan.container.HandlerContext ctx = reg.root(engine, docsan.core.Budget.unlimited(), run.options(),
                    run.report().part(0, run.options().outputName(), "text", docsan.report.PartRecord.Action.SCRAMBLED),
                    new docsan.leak.KeptTokens(), run.context());
            docsan.core.Blob b = reg.handlerFor(run.type()).transform(run.input(), ctx);
            return new RunController.Produced(run.context().newFileWith(b), docsan.core.ExitCode.OK);
        };
        try (Sandbox s = new Sandbox("note.txt", in)) {
            Sandbox.Result r = s.run(unrestricted, s.args());
            Check.eq(70, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E7010 "), "logged: " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Map<?, ?> m = json(r.report());
            Check.eq("INTERNAL_ERROR", m.get("status"), "status");
            Check.isTrue(m.get("output") == null, "no output in the report");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.eq(List.of(), s.strays(), "temp directory removed");
        }
    }

    @Test
    public void hiddenLegacyWordsAreRefusedWithExitThree() throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        b.writeBytes("Quillborne Vantreck ordered marrowpins.\n".getBytes(StandardCharsets.UTF_8));
        b.writeBytes("Миронова Зоя Петровна\n".getBytes(Charset.forName("windows-1251")));
        try (Sandbox s = new Sandbox("mixed.txt", b.toByteArray())) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(3, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E0313 "), "logged: " + r.stderr());
            clean(s, r);
            Map<?, ?> m = json(r.report());
            Check.eq("txt", ((Map<?, ?>) m.get("input")).get("detected_type"), "detected type");
            Check.isTrue(m.get("output") == null, "output null");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
        }
    }
    // ---- review M1-5-a ---------------------------------------------------------------------------------------

    private static String tags(String ascii) {
        StringBuilder b = new StringBuilder();
        ascii.codePoints().forEach(c -> b.appendCodePoint(0xE0000 + c));
        return b.toString();
    }

    /**
     * Finding 1. Tag characters, circled, parenthesized and squared Latin letters and Braille are symbols that CONTRACT
     * 1.7 copies, yet they spell text. The self-check reads them as letters (pass 1 and pass 3), so such input ends
     * with exit 7 rather than passing silently (gate-issues/016).
     */
    @Test
    public void textSpelledInSymbolsEndsWithExitSeven() throws Exception {
        String[] spelled = {"Tag:[" + tags("Henrietta Blackwood") + "]\n",
            "Circled: Ⓗⓔⓝⓡⓘⓔ\n",
            "Paren: ⒣⒠⒩⒭⒤⒠\n",
            "Squared: 🄷🄴🄽🅁\n",
            "Braille: ⠓⠑⠝⠗⠊⠑⠞⠞⠁\n"};
        for (String text : spelled) {
            try (Sandbox s = new Sandbox("sym.txt", ("Plain words here.\n" + text).getBytes(StandardCharsets.UTF_8))) {
                Sandbox.Result r = s.run(s.args());
                Check.eq(7, r.exit(), "exit for " + text.substring(0, 5));
                Check.isTrue(r.stderr().startsWith("docsan: E0701 "), "logged: " + r.stderr());
                Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
                Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            }
        }
    }

    /** Finding 1, the other side: symbols that fold to abbreviations, numbers or lone letters pass. */
    @Test
    public void ordinarySymbolsDoNotTripTheSymbolReading() throws Exception {
        String text = "Brannoway™ ℡ 03-1234 ㍿ ㈱ ①②③ ⑴ x² 25℃ "
                + "㎡ № 7 ½ … Ⓐ Ⓑ Ⓒ ⠀ ⠁ ⓐ ⓪ 式会社㍿\n";
        try (Sandbox s = new Sandbox("sym.txt", text.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit: " + r.stderr());
        }
    }

    /** Finding 2: the input itself counts against --max-total-bytes; exit 8 before any work. */
    @Test
    public void inputLargerThanMaxTotalBytesIsAResourceLimit() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(s.args("--max-total-bytes", "64B"));
            Check.eq(8, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E0802"), "logged: " + r.stderr());
            Check.eq("RESOURCE_LIMIT", json(r.report()).get("status"), "status");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
        }
    }

    /** Finding 2: a plain text above the declared ceiling ends with exit 8 before pass 1. */
    @Test
    public void textAboveTheCeilingIsAResourceLimit() throws Exception {
        long ceiling = docsan.txt.TxtHandler.MAX_BYTES;
        byte[] line = "lorem ipsum dolor sit amet\n".getBytes(StandardCharsets.US_ASCII);
        byte[] big = new byte[(int) ceiling + 1];
        for (int i = 0; i < big.length; i++) {
            big[i] = line[i % line.length];
        }
        try (Sandbox s = new Sandbox("big.txt", big)) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(8, r.exit(), "exit");
            Check.isTrue(r.stderr().startsWith("docsan: E0805"), "logged: " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "temp directory removed");
        }
    }

    /** Finding 2: running out of memory anywhere is exit 8, with the usual cleanup and report. */
    @Test
    public void outOfMemoryIsAResourceLimit() throws Exception {
        try (Sandbox s = new Sandbox()) {
            Sandbox.Result r = s.run(run -> {
                run.context().newFile();
                throw new OutOfMemoryError("Quillborne");
            }, s.args());
            Check.eq(8, r.exit(), "exit");
            Check.eq("docsan: E0806\n", r.stderr(), "logged, no message");
            Check.eq("RESOURCE_LIMIT", json(r.report()).get("status"), "status");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            Check.eq(List.of(), TestPaths.listing(s.out), "output dir empty");
            Check.eq(List.of(), s.strays(), "temp directory removed");
        }
    }

    /** Finding 3: a deny-list entry spanning or extending allowlisted units wins; the run succeeds. */
    @Test
    public void denyListEntriesOverAllowlistedUnitsAreScrambled() throws Exception {
        byte[] in = "Henrietta Blackwood of Acme Corp. signed. Corp stays? Blackwood alone.\n"
                .getBytes(StandardCharsets.UTF_8);
        try (Sandbox s = new Sandbox("lists.txt", in)) {
            Path allow = Files.writeString(s.root.resolve("allow.txt"), "Henrietta\nBlackwood\nCorp\nsigned\n");
            Path deny = Files.writeString(s.root.resolve("deny.txt"), "Henrietta Blackwood\nCorp.\n");
            Sandbox.Result r = s.run(s.args("--allowlist", allow.toString(), "--deny-list", deny.toString()));
            Check.eq(0, r.exit(), "exit: " + r.stderr());
            String out = Files.readString(s.out.resolve("out.txt")).toLowerCase(Locale.ROOT);
            Check.isFalse(out.contains("henrietta blackwood") || out.contains("corp."), "deny-list entries gone");
            Check.isFalse(out.contains("henrietta") || out.contains("corp"), "the same unit maps the same everywhere");
            Check.isTrue(out.contains("signed"), "an allowlisted unit outside every match is kept");
        }
    }

    /** Finding 4: a lone U+02C6 under windows-1252 has no encodable alternative: it stays (CONTRACT 1.7). */
    @Test
    public void aLetterWithoutEncodableAlternativeStays() throws Exception {
        Charset cp1252 = Charset.forName("windows-1252");
        String text = "Le garçon de Brévannes : 2 ˆ 3 à Lérinval, xˆy.\n";
        byte[] in = text.getBytes(cp1252);
        try (Sandbox s = new Sandbox("note.txt", in)) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit: " + r.stderr());
            byte[] out = Files.readAllBytes(s.out.resolve("out.txt"));
            Check.eq((long) in.length, (long) out.length, "same length");
            String o = new String(out, cp1252);
            int at = text.indexOf('ˆ');
            Check.eq("ˆ", o.substring(at, at + 1), "U+02C6 stays");
            Check.isFalse(o.contains("xˆy") || o.contains("garçon"), "neighbours scrambled");
        }
    }

    /** Review M1-5-a2 finding 2: England, Scotland and Wales flags are emoji, not text spelled in Tag characters. */
    @Test
    public void subdivisionFlagsPass() throws Exception {
        String cancel = new String(Character.toChars(0xE007F));
        StringBuilder text = new StringBuilder("Go England ");
        for (String code : new String[] {"gbeng", "gbsct", "gbwls"}) {
            text.append("\uD83C\uDFF4").append(tags(code)).append(cancel).append(' ');
        }
        text.append("and good luck.\n");
        try (Sandbox s = new Sandbox("flags.txt", text.toString().getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "exit: " + r.stderr());
            Check.isTrue(Files.readString(s.out.resolve("out.txt")).contains(tags("gbsct")), "flags kept");
        }
    }
}

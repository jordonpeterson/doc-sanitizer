package docsan.report;

import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.Options;
import docsan.core.ToolInfo;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ReportBuilderTest {
    private static final String SHA = "0123456789abcdef".repeat(4);

    static Options options(String root, Options.Strictness strictness, boolean seeded) {
        Path r = Path.of(root);
        return new Options(r.resolve("in/a.txt"), r.resolve("out"), r.resolve("report.json"),
                seeded ? r.resolve("seed") : null, null, null, null, null,
                Options.MemberPolicy.FAIL, Options.MemberPolicy.FAIL, Limits.DEFAULTS, Options.Numbers.SCRAMBLE_DIGITS,
                Options.Dates.SHIFT_PER_RUN, strictness, r.resolve("tmp"), "out.txt");
    }

    private static ReportBuilder full() {
        ReportBuilder b = new ReportBuilder().config(options("/x", Options.Strictness.STRICT, true));
        b.input(SHA, 10, "txt", false).output(SHA, 10, "out.txt").selfLeakCheck(3, 0);
        b.part(0, "out.txt", "text", PartRecord.Action.SCRAMBLED).addTextNodes(1).addChars(10);
        return b;
    }

    @Test
    public void everyExitPathProducesASchemaValidReport() throws Exception {
        SchemaCheck sc = SchemaCheck.report();
        for (ExitCode code : ExitCode.values()) {
            ReportBuilder b;
            if (code.producesOutput()) {
                b = full();
            } else if (code.isRefusal()) {
                b = new ReportBuilder().config(options("/x", Options.Strictness.STRICT, true))
                        .input(SHA, 10, "txt", true).warning(WarningCode.EXTENSION_MISMATCH, 0);
                if (code == ExitCode.SELF_LEAK_CHECK_FAILED) {
                    b.selfLeakCheck(10, 1).selfLeakLocation(0, 4, "deadbeef");
                }
            } else {
                b = new ReportBuilder().config(options("/x", Options.Strictness.STRICT, false));
            }
            byte[] bytes = b.render(code, 5);
            Check.eq(List.of(), sc.validate(bytes), "schema errors for " + code);
            Map<?, ?> m = (Map<?, ?>) MiniJson.parse(bytes);
            Check.eq(code.status(), m.get("status"), "status");
            Check.eq(0, new java.math.BigDecimal(code.code()).compareTo((java.math.BigDecimal) m.get("exit_code")),
                    "exit code");
        }
    }

    @Test
    public void minimalReportIsValidWhereTheSchemaAllowsIt() throws Exception {
        SchemaCheck sc = SchemaCheck.report();
        Check.eq(List.of(), sc.validate(ReportBuilder.minimal(ExitCode.USAGE_ERROR)), "usage");
        Check.eq(List.of(), sc.validate(ReportBuilder.minimal(ExitCode.INTERNAL_ERROR)), "internal");
        Check.eq(List.of(), sc.validate(new ReportBuilder().render(ExitCode.INTERNAL_ERROR, 0)), "empty internal");
    }

    @Test
    public void refusesToRenderAnIncompleteReport() {
        Check.fails(IllegalStateException.class, () -> new ReportBuilder().render(ExitCode.OK, 0), "empty success");
        Check.fails(IllegalStateException.class, () -> new ReportBuilder()
                .config(options("/x", Options.Strictness.STRICT, true)).render(ExitCode.CORRUPT_INPUT, 0),
                "refusal without input");
        ReportBuilder noParts = new ReportBuilder().config(options("/x", Options.Strictness.STRICT, true))
                .input(SHA, 1, "txt", false).output(SHA, 1, "out.txt").selfLeakCheck(0, 0);
        Check.fails(IllegalStateException.class, () -> noParts.render(ExitCode.OK, 0), "success without parts");
    }

    @Test
    public void failureReportsHaveNullOutputAndNoParts() {
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse(full().render(ExitCode.INTERNAL_ERROR, 0));
        Check.isTrue(m.containsKey("output") && m.get("output") == null, "output null");
        Check.isFalse(m.containsKey("parts"), "no parts");
    }

    @Test
    public void usageReportIsMinimalEvenWithBlocksSet() {
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse(full().render(ExitCode.USAGE_ERROR, 0));
        Check.eq(Set.of("contract_version", "tool", "status", "exit_code"), m.keySet(), "keys");
    }

    @Test
    public void twoRendersDifferOnlyInTiming() {
        String a = new String(full().render(ExitCode.OK, 1), StandardCharsets.UTF_8);
        String b = new String(full().render(ExitCode.OK, 987), StandardCharsets.UTF_8);
        Check.isFalse(a.equals(b), "timing differs");
        Check.eq(a.replaceAll("\"duration_ms\": \\d+", ""), b.replaceAll("\"duration_ms\": \\d+", ""), "rest");
    }

    @Test
    public void configHashCoversSettingsButNotPathsOrKey() {
        String h1 = hash(options("/one", Options.Strictness.STRICT, true));
        String h2 = hash(options("/two/elsewhere", Options.Strictness.STRICT, true));
        String h3 = hash(options("/one", Options.Strictness.STANDARD, true));
        String h4 = hash(options("/one", Options.Strictness.STRICT, false));
        Check.eq(h1, h2, "paths do not change the hash");
        Check.isFalse(h1.equals(h3), "strictness changes the hash");
        Check.isFalse(h1.equals(h4), "seeded changes the hash");
        Check.isTrue(h1.matches("sha256:[0-9a-f]{64}"), "shape");
        Check.isFalse(options("/one", Options.Strictness.STRICT, true).canonical().contains("/one"), "no path");
    }

    private static String hash(Options o) {
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse(new ReportBuilder().config(o).render(ExitCode.INTERNAL_ERROR, 0));
        return (String) ((Map<?, ?>) m.get("config")).get("hash");
    }

    @Test
    public void writeNeverFollowsASymlink() throws Exception {
        Path dir = TestPaths.tempDir();
        try {
            Path target = dir.resolve("target.json");
            Path link = Files.createSymbolicLink(dir.resolve("link.json"), target);
            Check.fails(java.io.IOException.class, () -> ReportBuilder.write(link, new byte[] {1}), "dangling");
            Check.isFalse(Files.exists(target), "target not created");
        } finally {
            TestPaths.deleteTree(dir);
        }
    }

    @Test
    public void partPathIsNullExactlyForRemovedAndOmitted() {
        for (PartRecord.Action a : PartRecord.Action.values()) {
            if (a.dropsPart()) {
                new PartRecord(0, null, "text", a);
                Check.fails(IllegalArgumentException.class, () -> new PartRecord(0, "out.txt", "text", a), "path " + a);
            } else {
                new PartRecord(0, "out.txt", "text", a);
                Check.fails(IllegalArgumentException.class, () -> new PartRecord(0, null, "text", a), "null " + a);
            }
        }
    }

    @Test
    public void reportStringsOutsideTheVocabularyAreRefused() {
        Check.fails(IllegalArgumentException.class,
                () -> new PartRecord(0, "out.txt", "acme.handler", PartRecord.Action.KEPT), "handler word");
        PartRecord p = new PartRecord(0, "out.txt", "text", PartRecord.Action.KEPT);
        Check.fails(IllegalArgumentException.class, () -> p.reason("Bad Reason"), "reason pattern");
        Check.fails(IllegalArgumentException.class, () -> p.reason("policy:secret"), "reason word");
        Check.fails(IllegalArgumentException.class, () -> new ReportBuilder().rename("customers", 1), "rename key");
        Check.fails(IllegalArgumentException.class, () -> new ReportBuilder().input(SHA, 1, "TXT", false), "type");
        Check.fails(IllegalArgumentException.class, () -> new ReportBuilder().output(SHA, 1, "x.txt"), "path");
        Check.fails(IllegalArgumentException.class, () -> new ReportBuilder().selfLeakLocation(0, 0, "xyz"), "id");
    }

    /** PLAN.md 2.9: every word the tool may put in a report is in the schema's vocabulary or justified. */
    @Test
    public void vocabularyIsTheSchemasOwn() throws Exception {
        Set<String> schema = schemaVocabulary();
        Set<String> outside = new TreeSet<>(ReportVocabulary.SCHEMA_WORDS);
        outside.removeAll(schema);
        Check.eq(Set.of(), outside, "SCHEMA_WORDS not in the schema");
        Set<String> overlap = new TreeSet<>(ReportVocabulary.EXTRA);
        overlap.retainAll(schema);
        Check.eq(Set.of(), overlap, "EXTRA words that are schema words belong in SCHEMA_WORDS");
    }

    @Test
    public void everyFixedReportStringUsesOnlyVocabularyWords() throws Exception {
        Set<String> schema = schemaVocabulary();
        for (WarningCode w : WarningCode.values()) {
            Check.eq(Set.of(), ReportVocabulary.unknownWords(w.message()), "message of " + w);
            Check.eq(Set.of(), ReportVocabulary.unknownWords(w.code()), "code of " + w);
        }
        // Values the config block and parts carry; they come from enums, so they must be schema words.
        List<Options.Wire> wires = new java.util.ArrayList<>();
        wires.addAll(List.of(Options.MemberPolicy.values()));
        wires.addAll(List.of(Options.Numbers.values()));
        wires.addAll(List.of(Options.Dates.values()));
        wires.addAll(List.of(Options.Strictness.values()));
        for (Options.Wire w : wires) {
            for (String word : words(w.wire())) {
                Check.isTrue(schema.contains(word), "config value word in schema: " + word);
            }
        }
        for (PartRecord.Action a : PartRecord.Action.values()) {
            Check.isTrue(schema.containsAll(words(a.wire())), "action in schema: " + a);
        }
        for (ExitCode c : ExitCode.values()) {
            Check.isTrue(schema.containsAll(words(c.status())), "status in schema: " + c);
        }
        // The tool's own name is the one word outside the vocabulary that every report carries.
        Check.eq("docsan", ToolInfo.NAME, "tool name");
    }

    private static final Pattern WORD = Pattern.compile("[A-Za-z]{3,}");

    /** The gate's {@code _schema_vocabulary} for ASCII text: letter runs of 3+, lower-cased, keys and strings. */
    static Set<String> schemaVocabulary() throws Exception {
        Object schema = MiniJson.parse(Files.readAllBytes(TestPaths.contract().resolve("report.schema.json")));
        Set<String> out = new TreeSet<>();
        collect(schema, out);
        return out;
    }

    private static void collect(Object node, Set<String> out) {
        if (node instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.addAll(words((String) e.getKey()));
                collect(e.getValue(), out);
            }
        } else if (node instanceof List<?> l) {
            for (Object o : l) {
                collect(o, out);
            }
        } else if (node instanceof String s) {
            out.addAll(words(s));
        }
    }

    private static Set<String> words(String s) {
        Set<String> out = new TreeSet<>();
        Matcher m = WORD.matcher(s);
        while (m.find()) {
            String w = m.group().toLowerCase(Locale.ROOT);
            if (w.length() >= 6 || !w.matches("[a-f]+")) {
                out.add(w);
            }
        }
        return out;
    }
}

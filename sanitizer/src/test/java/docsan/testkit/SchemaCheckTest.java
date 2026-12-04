package docsan.testkit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The validator must accept what the schema allows and reject what it forbids, or every report test is void. */
public class SchemaCheckTest {

    /** A success report shaped like CONTRACT 1.6's example, with real hashes. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> success() {
        String sha = "a".repeat(64);
        return (Map<String, Object>) MiniJson.parse("""
                {"contract_version": "1.0",
                 "tool": {"name": "docsan", "version": "0.1.0"},
                 "config": {"hash": "sha256:%s", "seeded": true, "unknown_members": "fail", "strictness": "strict"},
                 "input": {"sha256": "%s", "bytes": 10, "detected_type": "xlsx", "extension_mismatch": false},
                 "output": {"sha256": "%s", "bytes": 9, "relative_path": "out.xlsx"},
                 "status": "OK", "exit_code": 0,
                 "parts": [
                   {"index": 0, "path": "[Content_Types].xml", "handler": "opc.content-types", "action": "regenerated"},
                   {"index": 2, "path": null, "handler": "ooxml.vba", "action": "removed", "reason": "policy:vba=remove"},
                   {"index": 3, "path": "xl/media/a.png", "handler": "image.png", "action": "replaced",
                    "renamed": true, "width": 640, "height": 480, "children": []}],
                 "renames": {"sheets": 3},
                 "surviving_allowlisted_strings": [{"value": "SUM", "count": 44}],
                 "warnings": [],
                 "self_leak_check": {"original_tokens": 5120, "survivors": 0,
                   "locations": [{"part_index": 1, "offset": 7, "token_id": "0123abcd"}]},
                 "timing": {"duration_ms": 1840}}
                """.formatted(sha, sha, sha));
    }

    @Test
    public void loadsTheContractSchema() throws Exception {
        SchemaCheck.report();
    }

    @Test
    public void acceptsAValidSuccessReport() throws Exception {
        Check.eq(List.of(), SchemaCheck.report().validate(success()), "errors");
    }

    @Test
    public void acceptsTheMinimalReport() throws Exception {
        Object r = MiniJson.parse("{\"contract_version\":\"1.0\",\"tool\":{\"name\":\"t\",\"version\":\"1\"},"
                + "\"status\":\"USAGE_ERROR\",\"exit_code\":2}");
        Check.eq(List.of(), SchemaCheck.report().validate(r), "errors");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void rejectsWhatTheSchemaForbids() throws Exception {
        SchemaCheck sc = SchemaCheck.report();
        Map<String, Mutation> cases = new LinkedHashMap<>();
        cases.put("extra top-level field", m -> m.put("note", "x"));
        cases.put("status disagrees with exit code", m -> m.put("status", "INTERNAL_ERROR"));
        cases.put("exit code outside the contract", m -> {
            m.put("exit_code", new java.math.BigDecimal(1));
            m.put("status", "OK");
        });
        cases.put("success without parts", m -> m.remove("parts"));
        cases.put("success without timing", m -> m.remove("timing"));
        cases.put("success with null output", m -> m.put("output", null));
        cases.put("refusal with output", m -> {
            m.put("exit_code", new java.math.BigDecimal(3));
            m.put("status", "UNSUPPORTED_TYPE");
        });
        cases.put("wrong contract version", m -> m.put("contract_version", "1.1"));
        cases.put("bad input hash", m -> ((Map<String, Object>) m.get("input")).put("sha256", "abc"));
        cases.put("bad config hash", m -> ((Map<String, Object>) m.get("config")).put("hash", "a".repeat(64)));
        cases.put("bad relative path", m -> ((Map<String, Object>) m.get("output")).put("relative_path", "x.docx"));
        cases.put("extra part field (via $ref)", m -> partZero(m).put("name", "x"));
        cases.put("bad action", m -> partZero(m).put("action", "copied"));
        cases.put("bad handler", m -> partZero(m).put("handler", "a b"));
        cases.put("path of wrong type", m -> partZero(m).put("path", new java.math.BigDecimal(1)));
        cases.put("negative index", m -> partZero(m).put("index", new java.math.BigDecimal(-1)));
        cases.put("fractional bytes", m -> ((Map<String, Object>) m.get("input"))
                .put("bytes", new java.math.BigDecimal("1.5")));
        cases.put("seed-like extra config", m -> ((Map<String, Object>) m.get("config")).put("seed", "x"));
        cases.put("bad warning code", m -> m.put("warnings", MiniJson.parse("[{\"code\":\"bad\",\"message\":\"\"}]")));
        cases.put("empty tool name", m -> ((Map<String, Object>) m.get("tool")).put("name", ""));
        for (Map.Entry<String, Mutation> c : cases.entrySet()) {
            Map<String, Object> m = deepCopy(success());
            c.getValue().apply(m);
            Check.isFalse(sc.validate(m).isEmpty(), "schema check should reject: " + c.getKey());
        }
    }

    @Test
    public void refusesUnknownKeywords() {
        Check.fails(IllegalArgumentException.class,
                () -> SchemaCheck.of(MiniJson.parse("{\"type\":\"object\",\"maxProperties\":1}")), "unknown keyword");
    }

    interface Mutation {
        void apply(Map<String, Object> m);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> partZero(Map<String, Object> m) {
        return (Map<String, Object>) ((List<Object>) m.get("parts")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> m) {
        return (Map<String, Object>) MiniJson.parse(new String(docsan.report.JsonWriter.write(m),
                java.nio.charset.StandardCharsets.UTF_8));
    }
}

package docsan.testkit;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A JSON Schema (draft 2020-12) validator for the keywords {@code contract/report.schema.json} uses. Any other
 * keyword in the schema is an error at load time, so a schema change that needs more support fails loudly
 * instead of being ignored.
 */
public final class SchemaCheck {
    private static final Set<String> ANNOTATIONS = Set.of("$schema", "$id", "title", "description", "$defs");
    private static final Set<String> SUPPORTED = Set.of("type", "required", "additionalProperties", "properties",
            "const", "enum", "pattern", "minimum", "minLength", "items", "$ref", "oneOf", "allOf", "if", "then");

    private final Map<String, Object> root;

    private SchemaCheck(Map<String, Object> root) {
        this.root = root;
        audit(root, "#");
    }

    public static SchemaCheck load(Path schemaFile) throws IOException {
        return of(MiniJson.parse(Files.readAllBytes(schemaFile)));
    }

    @SuppressWarnings("unchecked")
    public static SchemaCheck of(Object schema) {
        if (!(schema instanceof Map)) {
            throw new IllegalArgumentException("schema must be an object");
        }
        return new SchemaCheck((Map<String, Object>) schema);
    }

    /** The report schema of the contract, read from the repository (never copied). */
    public static SchemaCheck report() throws IOException {
        return load(TestPaths.contract().resolve("report.schema.json"));
    }

    /** Errors, each {@code path: message}; empty when the instance is valid. */
    public List<String> validate(Object instance) {
        List<String> errors = new ArrayList<>();
        check(root, instance, "$", errors);
        return errors;
    }

    public List<String> validate(byte[] json) {
        return validate(MiniJson.parse(json));
    }

    // ---------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static void audit(Object node, String where) {
        if (node instanceof Boolean) {
            return;
        }
        if (!(node instanceof Map)) {
            throw new IllegalArgumentException("schema at " + where + " is not an object");
        }
        Map<String, Object> m = (Map<String, Object>) node;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String k = e.getKey();
            if (!ANNOTATIONS.contains(k) && !SUPPORTED.contains(k)) {
                throw new IllegalArgumentException("unsupported schema keyword " + k + " at " + where);
            }
            Object v = e.getValue();
            switch (k) {
                case "properties", "$defs" -> {
                    for (Map.Entry<String, Object> p : ((Map<String, Object>) v).entrySet()) {
                        audit(p.getValue(), where + "/" + k + "/" + p.getKey());
                    }
                }
                case "items", "if", "then", "additionalProperties" -> audit(v, where + "/" + k);
                case "oneOf", "allOf" -> {
                    int n = 0;
                    for (Object o : (List<Object>) v) {
                        audit(o, where + "/" + k + "/" + n++);
                    }
                }
                case "$ref" -> {
                    if (!((String) v).startsWith("#/")) {
                        throw new IllegalArgumentException("only local $ref is supported");
                    }
                }
                default -> {
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Object resolve(String ref) {
        Object node = root;
        for (String part : ref.substring(2).split("/")) {
            String key = part.replace("~1", "/").replace("~0", "~");
            if (!(node instanceof Map) || !((Map<String, Object>) node).containsKey(key)) {
                throw new IllegalArgumentException("unresolvable $ref " + ref);
            }
            node = ((Map<String, Object>) node).get(key);
        }
        return node;
    }

    private boolean valid(Object schema, Object instance) {
        List<String> e = new ArrayList<>();
        check(schema, instance, "$", e);
        return e.isEmpty();
    }

    @SuppressWarnings("unchecked")
    private void check(Object schemaNode, Object v, String path, List<String> errors) {
        if (schemaNode instanceof Boolean b) {
            if (!b) {
                errors.add(path + ": not allowed");
            }
            return;
        }
        Map<String, Object> s = (Map<String, Object>) schemaNode;

        if (s.containsKey("$ref")) {
            check(resolve((String) s.get("$ref")), v, path, errors);
        }
        if (s.containsKey("type")) {
            Object t = s.get("type");
            List<Object> types = t instanceof List ? (List<Object>) t : List.of(t);
            boolean ok = false;
            for (Object ty : types) {
                ok |= hasType((String) ty, v);
            }
            if (!ok) {
                errors.add(path + ": wrong type, expected " + types);
                return;
            }
        }
        if (s.containsKey("const") && !deepEquals(s.get("const"), v)) {
            errors.add(path + ": not the constant " + s.get("const"));
        }
        if (s.containsKey("enum")) {
            boolean ok = false;
            for (Object e : (List<Object>) s.get("enum")) {
                ok |= deepEquals(e, v);
            }
            if (!ok) {
                errors.add(path + ": not one of " + s.get("enum"));
            }
        }
        if (v instanceof String str) {
            if (s.containsKey("pattern") && !Pattern.compile((String) s.get("pattern")).matcher(str).find()) {
                errors.add(path + ": does not match " + s.get("pattern"));
            }
            if (s.containsKey("minLength")
                    && str.codePointCount(0, str.length()) < ((BigDecimal) s.get("minLength")).intValueExact()) {
                errors.add(path + ": shorter than minLength");
            }
        }
        if (v instanceof BigDecimal n && s.containsKey("minimum")
                && n.compareTo((BigDecimal) s.get("minimum")) < 0) {
            errors.add(path + ": below minimum");
        }
        if (v instanceof Map) {
            Map<String, Object> obj = (Map<String, Object>) v;
            if (s.containsKey("required")) {
                for (Object r : (List<Object>) s.get("required")) {
                    if (!obj.containsKey((String) r)) {
                        errors.add(path + ": missing required " + r);
                    }
                }
            }
            Map<String, Object> props = s.containsKey("properties")
                    ? (Map<String, Object>) s.get("properties") : Map.of();
            for (Map.Entry<String, Object> e : obj.entrySet()) {
                String p = path + "." + e.getKey();
                if (props.containsKey(e.getKey())) {
                    check(props.get(e.getKey()), e.getValue(), p, errors);
                } else if (s.containsKey("additionalProperties")) {
                    Object ap = s.get("additionalProperties");
                    if (Boolean.FALSE.equals(ap)) {
                        errors.add(path + ": additional property " + e.getKey());
                    } else {
                        check(ap, e.getValue(), p, errors);
                    }
                }
            }
        }
        if (v instanceof List && s.containsKey("items")) {
            int k = 0;
            for (Object item : (List<Object>) v) {
                check(s.get("items"), item, path + "[" + k++ + "]", errors);
            }
        }
        if (s.containsKey("allOf")) {
            for (Object sub : (List<Object>) s.get("allOf")) {
                check(sub, v, path, errors);
            }
        }
        if (s.containsKey("oneOf")) {
            int passing = 0;
            for (Object sub : (List<Object>) s.get("oneOf")) {
                if (valid(sub, v)) {
                    passing++;
                }
            }
            if (passing != 1) {
                errors.add(path + ": matches " + passing + " of oneOf, expected exactly 1");
            }
        }
        if (s.containsKey("if") && valid(s.get("if"), v) && s.containsKey("then")) {
            check(s.get("then"), v, path, errors);
        }
    }

    private static boolean hasType(String type, Object v) {
        return switch (type) {
            case "null" -> v == null;
            case "boolean" -> v instanceof Boolean;
            case "string" -> v instanceof String;
            case "object" -> v instanceof Map;
            case "array" -> v instanceof List;
            case "number" -> v instanceof BigDecimal;
            case "integer" -> v instanceof BigDecimal d && d.stripTrailingZeros().scale() <= 0;
            default -> throw new IllegalArgumentException("unknown type " + type);
        };
    }

    @SuppressWarnings("unchecked")
    static boolean deepEquals(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) {
            return x.compareTo(y) == 0;
        }
        if (a instanceof Map && b instanceof Map) {
            Map<String, Object> x = (Map<String, Object>) a;
            Map<String, Object> y = (Map<String, Object>) b;
            if (!x.keySet().equals(y.keySet())) {
                return false;
            }
            for (String k : x.keySet()) {
                if (!deepEquals(x.get(k), y.get(k))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof List && b instanceof List) {
            List<Object> x = (List<Object>) a;
            List<Object> y = (List<Object>) b;
            if (x.size() != y.size()) {
                return false;
            }
            for (int k = 0; k < x.size(); k++) {
                if (!deepEquals(x.get(k), y.get(k))) {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b);
    }
}

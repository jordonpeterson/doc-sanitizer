package docsan.report;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.ToolInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The only writer of the report (PLAN.md 2.9, CONTRACT 1.6, {@code contract/report.schema.json}).
 *
 * <p>Every string it writes comes from an enum, from {@link ReportVocabulary}, from the output (paths), or is
 * a hash. {@link #render} refuses to produce a report the schema would reject for the given exit code;
 * {@link #minimal} always succeeds and is the fallback.
 */
public final class ReportBuilder {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern TYPE = Pattern.compile("[a-z0-9]+");
    private static final Pattern RELATIVE = Pattern.compile("out(\\.[A-Za-z0-9]+)?");
    private static final Pattern TOKEN_ID = Pattern.compile("[0-9a-f]{8,64}");
    private static final Pattern RENAME_KEY = Pattern.compile("[a-z_]+");

    private Map<String, Object> config;
    private Map<String, Object> input;
    private Map<String, Object> output;
    private final List<PartRecord> parts = new ArrayList<>();
    private final Map<String, Object> renames = new LinkedHashMap<>();
    private final Map<String, Long> survivors = new LinkedHashMap<>();
    private final List<Map<String, Object>> warnings = new ArrayList<>();
    private Map<String, Object> selfLeak;
    private final List<Map<String, Object>> leakLocations = new ArrayList<>();

    /** The {@code config} block: settings and their hash, never the key or a path. */
    public ReportBuilder config(Options o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hash", "sha256:" + sha256(o.canonical().getBytes(StandardCharsets.UTF_8)));
        m.put("seeded", o.seeded());
        m.put("unknown_members", o.unknownMembers().wire());
        m.put("on_member_failure", o.onMemberFailure().wire());
        m.put("strictness", o.strictness().wire());
        m.put("numbers", o.numbers().wire());
        m.put("dates", o.dates().wire());
        this.config = m;
        return this;
    }

    /**
     * Adds the user's list counts to the {@code config} block ({@code user_allowlist_entries},
     * {@code deny_list_entries}): distinct entries, never the entries. Call after {@link #config}.
     */
    public ReportBuilder userLists(long allowlistEntries, long denyListEntries) {
        if (config == null || allowlistEntries < 0 || denyListEntries < 0) {
            throw new IllegalStateException("config first, counts not negative");
        }
        config.put("user_allowlist_entries", allowlistEntries);
        config.put("deny_list_entries", denyListEntries);
        return this;
    }

    /** @param detectedType a contract type name ({@code docx}, ..., {@code zip}) */
    public ReportBuilder input(String sha256Hex, long bytes, String detectedType, boolean extensionMismatch) {
        requireSha(sha256Hex);
        if (bytes < 0 || detectedType == null || !TYPE.matcher(detectedType).matches()) {
            throw new IllegalArgumentException("bad input block");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sha256", sha256Hex);
        m.put("bytes", bytes);
        m.put("detected_type", detectedType);
        m.put("extension_mismatch", extensionMismatch);
        this.input = m;
        return this;
    }

    public ReportBuilder output(String sha256Hex, long bytes, String relativePath) {
        requireSha(sha256Hex);
        if (bytes < 0 || relativePath == null || !RELATIVE.matcher(relativePath).matches()) {
            throw new IllegalArgumentException("bad output block");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sha256", sha256Hex);
        m.put("bytes", bytes);
        m.put("relative_path", relativePath);
        this.output = m;
        return this;
    }

    /** Adds a top-level part and returns it for the handler to fill in. */
    public PartRecord part(int index, String path, String handler, PartRecord.Action action) {
        PartRecord p = new PartRecord(index, path, handler, action);
        parts.add(p);
        return p;
    }

    /** Adds a top-level part a handler made (an archive input's member, M2-2). */
    public ReportBuilder part(PartRecord p) {
        if (p == null) {
            throw new IllegalArgumentException("null part");
        }
        parts.add(p);
        return this;
    }

    public ReportBuilder rename(String key, long count) {
        if (key == null || !RENAME_KEY.matcher(key).matches() || count < 0) {
            throw new IllegalArgumentException("bad rename entry");
        }
        renames.put(ReportVocabulary.require(key), count);
        return this;
    }

    /** @param value an allowlist entry (built-in or user), never a string taken from the input alone */
    public ReportBuilder allowlistedSurvivor(String value, long count) {
        if (value == null || count < 1) {
            throw new IllegalArgumentException("bad survivor");
        }
        survivors.merge(value, count, Long::sum);
        return this;
    }

    public ReportBuilder warning(WarningCode code, Integer partIndex) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code.code());
        m.put("message", ReportVocabulary.require(code.message()));
        if (partIndex != null) {
            if (partIndex < 0) {
                throw new IllegalArgumentException("bad part index");
            }
            m.put("part_index", partIndex);
        }
        warnings.add(m);
        return this;
    }

    public ReportBuilder selfLeakCheck(long originalTokens, long survivorCount) {
        if (originalTokens < 0 || survivorCount < 0) {
            throw new IllegalArgumentException("negative count");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("original_tokens", originalTokens);
        m.put("survivors", survivorCount);
        this.selfLeak = m;
        return this;
    }

    /** @param tokenIdHex a keyed hash of the token, never the token */
    public ReportBuilder selfLeakLocation(int partIndex, long offset, String tokenIdHex) {
        if (partIndex < 0 || offset < 0 || tokenIdHex == null || !TOKEN_ID.matcher(tokenIdHex).matches()) {
            throw new IllegalArgumentException("bad leak location");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("part_index", partIndex);
        m.put("offset", offset);
        m.put("token_id", tokenIdHex);
        leakLocations.add(m);
        return this;
    }

    /**
     * The report for a run that ends with {@code code}.
     *
     * @throws IllegalStateException when a block the schema requires for this code is missing, or one it
     *                               forbids is present; the caller then falls back to {@link #minimal}
     */
    public byte[] render(ExitCode code, long durationMs) {
        if (code == ExitCode.USAGE_ERROR) {
            return minimal(code);
        }
        Map<String, Object> r = head(code);
        if (code.producesOutput()) {
            // An archive with no members has no parts (M2-2); every other input has at least one.
            boolean noParts = parts.isEmpty() && !"zip".equals(input == null ? null : input.get("detected_type"));
            if (config == null || input == null || output == null || noParts || selfLeak == null) {
                throw new IllegalStateException("success report is incomplete");
            }
        } else if (code.isRefusal() && input == null) {
            throw new IllegalStateException("refusal report needs the input block");
        }
        // Key order follows CONTRACT 1.6's example.
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("contract_version", r.get("contract_version"));
        m.put("tool", r.get("tool"));
        if (config != null) {
            m.put("config", config);
        }
        if (input != null) {
            m.put("input", input);
        }
        m.put("output", code.producesOutput() ? output : null);
        m.put("status", code.status());
        m.put("exit_code", code.code());
        if (code.producesOutput()) {
            List<Object> ps = new ArrayList<>();
            for (PartRecord p : parts) {
                ps.add(p.toJson());
            }
            m.put("parts", ps);
            m.put("renames", renames);
            List<Object> sv = new ArrayList<>();
            for (Map.Entry<String, Long> e : survivors.entrySet()) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("value", e.getKey());
                s.put("count", e.getValue());
                sv.add(s);
            }
            m.put("surviving_allowlisted_strings", sv);
        }
        m.put("warnings", warnings);
        if (selfLeak != null) {
            Map<String, Object> s = new LinkedHashMap<>(selfLeak);
            if (!leakLocations.isEmpty()) {
                s.put("locations", leakLocations);
            }
            m.put("self_leak_check", s);
        }
        Map<String, Object> timing = new LinkedHashMap<>();
        timing.put("duration_ms", Math.max(0, durationMs));
        m.put("timing", timing);
        return JsonWriter.write(m);
    }

    /** The four fields the schema requires on every path. Cannot fail. */
    public static byte[] minimal(ExitCode code) {
        return JsonWriter.write(head(code));
    }

    private static Map<String, Object> head(ExitCode code) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", ToolInfo.NAME);
        tool.put("version", ToolInfo.VERSION);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("contract_version", ToolInfo.CONTRACT_VERSION);
        m.put("tool", tool);
        m.put("status", code.status());
        m.put("exit_code", code.code());
        return m;
    }

    /** Writes (creating or truncating) the report file. Never follows a symbolic link at {@code report}. */
    public static void write(Path report, byte[] bytes) throws IOException {
        Files.write(report, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private static void requireSha(String hex) {
        if (hex == null || !SHA256.matcher(hex).matches()) {
            throw new IllegalArgumentException("bad sha256");
        }
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }
}

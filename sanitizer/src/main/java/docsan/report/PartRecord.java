package docsan.report;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One entry of the report's {@code parts} (or of a part's {@code children}). Identified by the member's
 * index in the input and its path in the OUTPUT; {@code path} is null exactly when the action is
 * {@code removed} or {@code omitted} (CONTRACT 1.6).
 */
public final class PartRecord {
    private static final Pattern HANDLER = Pattern.compile("[A-Za-z0-9_.:-]+");
    private static final Pattern REASON = Pattern.compile("[a-z0-9_:=.-]+");

    public enum Action {
        SCRAMBLED("scrambled"), REPLACED("replaced"), REMOVED("removed"), REGENERATED("regenerated"),
        KEPT("kept"), OMITTED("omitted");

        private final String wire;

        Action(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }

        /** The actions after which a part has no output path. */
        public boolean dropsPart() {
            return this == REMOVED || this == OMITTED;
        }
    }

    private final int index;
    private final String path;
    private final String handler;
    private final Action action;
    private Boolean renamed;
    private String reason;
    private Long textNodes;
    private Long chars;
    private Long allowlistedNodes;
    private Long width;
    private Long height;
    private final List<PartRecord> children = new ArrayList<>();

    /**
     * @param path the part's path in the output; null exactly for removed and omitted parts
     * @param handler a handler id; every word must be in {@link ReportVocabulary}
     */
    public PartRecord(int index, String path, String handler, Action action) {
        if (index < 0 || action == null || handler == null || !HANDLER.matcher(handler).matches()) {
            throw new IllegalArgumentException("bad part record");
        }
        if ((path == null) != action.dropsPart()) {
            throw new IllegalArgumentException("path is null exactly for removed and omitted parts");
        }
        this.index = index;
        this.path = path;
        this.handler = ReportVocabulary.require(handler);
        this.action = action;
    }

    public int index() {
        return index;
    }

    public String path() {
        return path;
    }

    public Action action() {
        return action;
    }

    public PartRecord renamed(boolean v) {
        this.renamed = v;
        return this;
    }

    public PartRecord reason(String r) {
        if (r == null || !REASON.matcher(r).matches()) {
            throw new IllegalArgumentException("bad reason");
        }
        this.reason = ReportVocabulary.require(r);
        return this;
    }

    public PartRecord addTextNodes(long n) {
        textNodes = add(textNodes, n);
        return this;
    }

    public PartRecord addChars(long n) {
        chars = add(chars, n);
        return this;
    }

    public PartRecord addAllowlistedNodes(long n) {
        allowlistedNodes = add(allowlistedNodes, n);
        return this;
    }

    public PartRecord size(long w, long h) {
        if (w < 0 || h < 0) {
            throw new IllegalArgumentException("negative size");
        }
        width = w;
        height = h;
        return this;
    }

    public PartRecord child(PartRecord c) {
        children.add(c);
        return this;
    }

    public List<PartRecord> children() {
        return Collections.unmodifiableList(children);
    }

    private static Long add(Long cur, long n) {
        if (n < 0) {
            throw new IllegalArgumentException("negative count");
        }
        return (cur == null ? 0 : cur) + n;
    }

    Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("index", index);
        m.put("path", path);
        m.put("handler", handler);
        m.put("action", action.wire());
        if (renamed != null) {
            m.put("renamed", renamed);
        }
        if (reason != null) {
            m.put("reason", reason);
        }
        if (textNodes != null) {
            m.put("text_nodes", textNodes);
        }
        if (chars != null) {
            m.put("chars", chars);
        }
        if (allowlistedNodes != null) {
            m.put("allowlisted_nodes", allowlistedNodes);
        }
        if (width != null) {
            m.put("width", width);
            m.put("height", height);
        }
        if (!children.isEmpty()) {
            List<Object> cs = new ArrayList<>();
            for (PartRecord c : children) {
                cs.add(c.toJson());
            }
            m.put("children", cs);
        }
        return m;
    }
}

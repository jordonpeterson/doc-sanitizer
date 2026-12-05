package docsan.opc;

import docsan.container.RenameMap;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.ScrambleEngine;
import docsan.url.UrlRewriter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What happens to each member of one package, decided before any part is transformed (PLAN.md 2.6 "Plan, then
 * execute"). {@link #make} runs these steps in input order, so a seeded run decides alike every time (O1):
 * <ol>
 *   <li><b>Claims.</b> Every part goes to the first {@link PartHandler} of the registry that claims it; a part
 *       none claims is exit 6 (C2). A part the removal handler claims is removed (CONTRACT 1.8), and so is the
 *       relationships part of a removed part.</li>
 *   <li><b>Types.</b> Every relationship that stays must have a listed type ({@link PartNames#knownType}) and every
 *       part that stays a listed content type without parameters ({@link ContentTypeRules}); otherwise exit 6.</li>
 *   <li><b>Renames</b> ({@link PartNames}): parts first, then relationships parts after their sources.</li>
 *   <li><b>Relationships.</b> A relationship that points at a removed part is dropped. An internal target is
 *       rewritten to its part's new name; one that resolves to no part is scrambled as a relative reference (or,
 *       if it looks absolute, sent to the placeholder host). Every external target goes through
 *       {@link UrlRewriter#external} (C3). Targets are written with exactly the characters of the output member
 *       name, as readers match them. Ids are renumbered {@code rId1}, {@code rId2}, ... per relationships part
 *       (review M3-2-a), and {@link #relationshipId} gives part handlers the new id for their {@code r:id}
 *       references.</li>
 * </ol>
 * Part handlers see the plan, so a handler rewriting {@code r:id}-bearing markup never needs to know names.
 */
public final class PackagePlan {
    /** Relationship ids are written {@code rId<n>}: the form Office applications and the specification use. */
    static final String ID_PREFIX = "rId";

    private final OpcPackage pkg;
    private final Map<Integer, PartHandler> handlers = new HashMap<>();
    private final Set<Integer> removed = new HashSet<>();
    private final Map<Integer, String> outputs = new HashMap<>();
    /** Per relationships part (member index): the written form of each relationship, by position; null drops it. */
    private final Map<Integer, List<Relationships.Written>> written = new HashMap<>();
    /** Per relationships part: original id to output id, for the relationships that stay. */
    private final Map<Integer, Map<String, String>> ids = new HashMap<>();
    private final Map<String, String> renames = new HashMap<>();
    /** State part handlers share across the parts of this package (added in M3-3), one value per key. */
    private final Map<Class<?>, Object> shared = new HashMap<>();
    /** Reads a part's input bytes; set by the package handler before execution (added in M3-6). */
    private PartReader reader;

    private PackagePlan(OpcPackage pkg) {
        this.pkg = pkg;
    }

    /** Plans {@code pkg} (see the class comment). */
    public static PackagePlan make(OpcPackage pkg, PartRegistry registry, ScrambleEngine engine, KeptTokens kept)
            throws SanitizeException {
        PackagePlan plan = new PackagePlan(pkg);
        List<OpcPackage.Member> members = pkg.members();

        // 1. Claims and removals.
        for (OpcPackage.Member m : members) {
            if (m.kind() != OpcPackage.Kind.PART) {
                continue;
            }
            PartHandler h = registry.handlerFor(m.contentType(), pkg.incoming(m.name()), m.name());
            if (h == null) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.POLICY_UNCLAIMED, m.index());
            }
            h.accept(m.name(), m.index());
            plan.handlers.put(m.index(), h);
            if (h.removes()) {
                plan.removed.add(m.index());
            }
        }
        for (OpcPackage.Member m : members) {
            if (m.kind() != OpcPackage.Kind.RELATIONSHIPS) {
                continue;
            }
            String source = pkg.relationshipsAt(m.index()).source();
            if (source != null && plan.removed.contains(pkg.part(PartName.trusted(source)).index())) {
                plan.removed.add(m.index());
            }
        }

        // 2. Relationship types of every relationship that stays.
        for (OpcPackage.Member m : members) {
            if (m.kind() != OpcPackage.Kind.RELATIONSHIPS || plan.removed.contains(m.index())) {
                continue;
            }
            for (Relationships.Relationship r : pkg.relationshipsAt(m.index()).list()) {
                if (!PartNames.knownType(r.type())) {
                    throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.OPC_RELATIONSHIP_TYPE_UNKNOWN,
                            m.index());
                }
            }
        }

        // Content types of every part that stays: listed exactly, no parameters (review M3-2-a). The relationships
        // parts' type was checked when they were read.
        for (OpcPackage.Member m : members) {
            if (m.kind() == OpcPackage.Kind.PART && !plan.removed.contains(m.index())) {
                String ct = m.contentType();
                if (ct.indexOf(';') >= 0 || !ct.equals(ct.strip()) || !ContentTypeRules.known(ct)) {
                    throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.OPC_CONTENT_TYPE_UNKNOWN,
                            m.index());
                }
            }
        }

        // 3. Names: what stays as it is first, then parts and folders in input order, then relationships parts.
        PartNames names = new PartNames(engine, kept);
        for (OpcPackage.Member m : members) {
            if (m.kind() == OpcPackage.Kind.PART && !plan.removed.contains(m.index())) {
                names.reserve(m.name(), m.index(), m.contentType(), pkg.incoming(m.name()));
            }
        }
        for (OpcPackage.Member m : members) {
            String out = null;
            switch (m.kind()) {
                case FOLDER -> {
                    String path = m.member().substring(0, m.member().length() - 1);
                    out = names.folder(path) + "/";
                }
                case CONTENT_TYPES -> {
                    kept.keep(ContentTypes.NAME);
                    out = m.member();
                }
                case PART -> {
                    if (!plan.removed.contains(m.index())) {
                        out = names.name(m.name());
                    }
                }
                case RELATIONSHIPS -> {
                }
            }
            if (out != null) {
                plan.outputs.put(m.index(), out);
                plan.renames.put(m.member(), out);
            }
        }
        for (OpcPackage.Member m : members) {
            if (m.kind() != OpcPackage.Kind.RELATIONSHIPS || plan.removed.contains(m.index())) {
                continue;
            }
            String source = pkg.relationshipsAt(m.index()).source();
            String sourceOut = source == null ? null : plan.outputs.get(pkg.part(PartName.trusted(source)).index());
            String out = names.relationships(m.member(), sourceOut);
            plan.outputs.put(m.index(), out);
            plan.renames.put(m.member(), out);
        }

        // 4. Relationships: targets and ids.
        UrlRewriter urls = new UrlRewriter(engine, kept);
        for (OpcPackage.Member m : members) {
            if (m.kind() != OpcPackage.Kind.RELATIONSHIPS || plan.removed.contains(m.index())) {
                continue;
            }
            Relationships rels = pkg.relationshipsAt(m.index());
            String sourceFolder = "";
            if (rels.source() != null) {
                String so = plan.outputs.get(pkg.part(PartName.trusted(rels.source())).index());
                int slash = so.lastIndexOf('/');
                sourceFolder = slash < 0 ? "" : so.substring(0, slash);
            }
            List<Relationships.Written> list = new ArrayList<>();
            Map<String, String> idMap = new HashMap<>();
            for (Relationships.Relationship r : rels.list()) {
                String target;
                if (r.external()) {
                    target = urls.external(r.target());
                } else {
                    OpcPackage.Member t = pkg.target(r.resolved());
                    if (t != null && plan.removed.contains(t.index())) {
                        list.add(null);
                        continue;
                    }
                    if (t != null) {
                        // Written with exactly the member name's characters: readers match targets as text.
                        String to = plan.outputs.get(t.index());
                        target = r.target().startsWith("/") ? "/" + to : relative(sourceFolder, to);
                    } else if (UrlRewriter.absolute(r.target())) {
                        target = urls.external(r.target());
                    } else {
                        target = urls.relative(r.target());
                    }
                }
                // Ids are renumbered rId1, rId2, ... among the relationships that stay (review M3-2-a): no id an
                // author chose, and no digit run of the input, survives. Part handlers map r:id through the plan.
                int n = idMap.size() + 1;
                if (n > PartNames.MAX_NUMBER) {
                    throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_PACKAGE_NUMBERING);
                }
                String id = ID_PREFIX + n;
                idMap.put(r.id(), id);
                kept.keep(r.type());
                list.add(new Relationships.Written(id, target));
            }
            plan.written.put(m.index(), list);
            plan.ids.put(m.index(), idMap);
        }

        // Everything the package layer writes itself is kept on purpose (PLAN.md 2.8): the fixed markup of the two
        // plumbing formats, and the listed content types of the parts that stay.
        PlumbingXml.keepFixed(kept);
        kept.keep(ID_PREFIX);
        for (OpcPackage.Member m : members) {
            if ((m.kind() == OpcPackage.Kind.PART || m.kind() == OpcPackage.Kind.RELATIONSHIPS)
                    && !plan.removed.contains(m.index())) {
                kept.keep(m.contentType());
            }
        }
        return plan;
    }

    /** {@code to} (zip form) as a reference relative to the folder {@code from} (zip form, empty for the root). */
    static String relative(String from, String to) {
        String[] f = from.isEmpty() ? new String[0] : from.split("/");
        String[] t = to.split("/");
        int common = 0;
        while (common < f.length && common < t.length - 1 && f[common].equals(t[common])) {
            common++;
        }
        StringBuilder out = new StringBuilder();
        for (int i = common; i < f.length; i++) {
            out.append("../");
        }
        for (int i = common; i < t.length; i++) {
            out.append(t[i]);
            if (i < t.length - 1) {
                out.append('/');
            }
        }
        return out.toString();
    }

    // ---- what the package handler and part handlers read ------------------------------------------------------------

    public OpcPackage pkg() {
        return pkg;
    }

    /** Whether member {@code index} is left out of the output (CONTRACT 1.8). */
    public boolean removed(int index) {
        return removed.contains(index);
    }

    /** The handler that claimed part {@code index}; null for the package plumbing and folders. */
    public PartHandler handler(int index) {
        return handlers.get(index);
    }

    /** The output name of member {@code index} (zip form), or null when it is removed. */
    public String output(int index) {
        return outputs.get(index);
    }

    /** The output name of part {@code p} (zip form), or null when it is removed or not in the package. */
    public String outputName(PartName p) {
        OpcPackage.Member m = pkg.part(p);
        return m == null ? null : outputs.get(m.index());
    }

    /**
     * The output id of relationship {@code id} of part {@code source} (null: the package), or null when that
     * relationship is dropped or does not exist. Part handlers rewrite {@code r:id} references with it.
     */
    public String relationshipId(PartName source, String id) {
        Relationships r = pkg.relationshipsOf(source);
        if (r == null || removed.contains(r.index())) {
            return null;
        }
        return ids.get(r.index()).get(id);
    }

    /** How relationship {@code position} of the relationships part at {@code relsIndex} is written; null drops it. */
    public Relationships.Written written(int relsIndex, int position) {
        return written.get(relsIndex).get(position);
    }

    /**
     * The value part handlers share across the parts of this package under {@code key}, made by {@code make} the
     * first time it is asked for (added in M3-3: names unique per document, {@code docsan.rules.ValueRewriter}).
     * A nested package has a plan, and so state, of its own.
     */
    public <T> T shared(Class<T> key, java.util.function.Supplier<? extends T> make) {
        Object v = shared.get(key);
        if (v == null) {
            v = java.util.Objects.requireNonNull(make.get());
            shared.put(key, v);
        }
        return key.cast(v);
    }

    /**
     * Reads the input bytes of a part of this package (added in M3-6): what the package handler provides, so a part
     * handler can read another part before its own turn (WordprocessingML style IDs are defined in the styles part
     * and referenced from parts written before it). The bytes were counted when pass 1 read them and are not
     * counted again.
     */
    @FunctionalInterface
    public interface PartReader {
        docsan.core.Blob read(OpcPackage.Member part) throws SanitizeException, java.io.IOException;
    }

    /** Sets how {@link #read} reads parts (added in M3-6; the package handler calls it once, before execution). */
    public void reader(PartReader r) {
        this.reader = r;
    }

    /**
     * The input bytes of part {@code part} (added in M3-6), or null when no reader was set (a plan made outside the
     * package handler, as in unit tests).
     */
    public docsan.core.Blob read(OpcPackage.Member part) throws SanitizeException, java.io.IOException {
        return reader == null ? null : reader.read(part);
    }

    /** Original member names to output names, for every member written (parts, folders, plumbing). */
    public RenameMap renames() {
        return RenameMap.of(renames);
    }

    /** Every part written, relationships parts included, in input order, with its output name and content type. */
    public List<ContentTypes.Written> writtenParts() {
        List<ContentTypes.Written> out = new ArrayList<>();
        for (OpcPackage.Member m : pkg.members()) {
            if ((m.kind() == OpcPackage.Kind.PART || m.kind() == OpcPackage.Kind.RELATIONSHIPS)
                    && !removed.contains(m.index())) {
                out.add(new ContentTypes.Written(m.name(), outputs.get(m.index()), m.contentType()));
            }
        }
        return out;
    }
}

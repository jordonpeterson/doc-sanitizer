package docsan.opc;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.xml.XmlOracle;
import docsan.xml.XmlScanner;
import docsan.zip.ZipMember;
import docsan.zip.ZipReader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The model of one OPC package (PLAN.md 2.6), built from the zip reader's member list before any part is
 * transformed. {@link #read} checks the package as a whole, so every refusal comes before anything is written:
 * <ol>
 *   <li>Every member name is a part name ({@link PartName#ofMember}), and no part name is the folder of another
 *       (ECMA-376 Part 2, 6.2.2.3); otherwise exit 5.</li>
 *   <li>{@code [Content_Types].xml} exists and is valid ({@link ContentTypes#parse}); every part has a content
 *       type; otherwise exit 5.</li>
 *   <li>Every XML part (by content type) and every relationships part is read by {@link XmlOracle} first, in
 *       input order (exit 5 when not well-formed, CONTRACT 1.2), and each relationships part is parsed
 *       ({@link Relationships#parse}); it must have the relationships content type and an existing source part
 *       (exit 5). The package relationships part must exist.</li>
 * </ol>
 * Then each internal relationship's target is resolved, and every part knows the relationship types that point at
 * it. Holds names, types and relationships, never part content: each part is read for its check and let go.
 */
public final class OpcPackage {
    /** What a member of the package is. */
    public enum Kind { FOLDER, CONTENT_TYPES, RELATIONSHIPS, PART }

    /**
     * One member of the package, in central-directory order.
     *
     * @param index       its index in the central directory
     * @param kind        what it is
     * @param name        its part name; null for a folder entry and for {@code [Content_Types].xml}
     * @param member      the member name as the zip gives it
     * @param contentType its content type; null for a folder entry and for {@code [Content_Types].xml}
     */
    public record Member(int index, Kind kind, PartName name, String member, String contentType, boolean stored) {
    }

    private final List<Member> members;
    private final ContentTypes contentTypes;
    private final Map<PartName, Member> parts;
    private final Map<Integer, Relationships> relsByIndex;
    private final Map<String, Relationships> relsBySource;
    private final Map<PartName, List<String>> incoming;
    /** Parts by decoded name, for a reference no name matches as text; null where two parts decode alike. */
    private final Map<String, Member> byDecoded = new HashMap<>();

    private OpcPackage(List<Member> members, ContentTypes contentTypes, Map<PartName, Member> parts,
                       Map<Integer, Relationships> relsByIndex, Map<String, Relationships> relsBySource,
                       Map<PartName, List<String>> incoming) {
        this.members = members;
        this.contentTypes = contentTypes;
        this.parts = parts;
        this.relsByIndex = relsByIndex;
        this.relsBySource = relsBySource;
        this.incoming = incoming;
        java.util.Set<String> ambiguous = new java.util.HashSet<>();
        for (Member m : members) {
            if (m.kind() == Kind.PART && byDecoded.putIfAbsent(m.name().decodedKey(), m) != null) {
                ambiguous.add(m.name().decodedKey());
            }
        }
        for (String k : ambiguous) {
            byDecoded.put(k, null);
        }
    }

    /** Key of the package relationships in {@link #relationshipsOf}. */
    private static final String ROOT = "";

    /** Reads and checks the package {@code z} (see the class comment). Members are read through {@code budget}. */
    public static OpcPackage read(ZipReader z, Budget budget) throws SanitizeException, IOException {
        List<ZipMember> zms = z.members();
        String[] names = new String[zms.size()];
        int ctIndex = -1;
        Map<PartName, Integer> byName = new HashMap<>();
        PartName[] partNames = new PartName[zms.size()];
        for (int i = 0; i < zms.size(); i++) {
            ZipMember m = zms.get(i);
            budget.tick();
            names[i] = z.name(m);
            if (m.directory()) {
                continue;
            }
            if (names[i].equalsIgnoreCase(ContentTypes.NAME)) {
                ctIndex = i;
                continue;
            }
            partNames[i] = PartName.ofMember(names[i], m.index());
            byName.put(partNames[i], i);
        }
        // 6.2.2.3: no part name is the folder of another.
        for (int i = 0; i < zms.size(); i++) {
            if (partNames[i] == null) {
                continue;
            }
            String n = partNames[i].name();
            for (int slash = n.indexOf('/'); slash >= 0; slash = n.indexOf('/', slash + 1)) {
                if (byName.containsKey(PartName.trusted(n.substring(0, slash)))) {
                    throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_PART_NAME_INVALID,
                            zms.get(i).index());
                }
            }
        }
        if (ctIndex < 0) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_NO_CONTENT_TYPES);
        }
        ZipMember ctm = zms.get(ctIndex);
        ContentTypes ct = ContentTypes.parse(xmlBytes(z, ctm, budget), ctm.index(), budget);

        List<Member> members = new ArrayList<>(zms.size());
        Map<PartName, Member> parts = new HashMap<>();
        for (int i = 0; i < zms.size(); i++) {
            ZipMember m = zms.get(i);
            if (m.directory()) {
                members.add(new Member(m.index(), Kind.FOLDER, null, names[i], null, m.stored()));
            } else if (i == ctIndex) {
                members.add(new Member(m.index(), Kind.CONTENT_TYPES, null, names[i], null, m.stored()));
            } else {
                PartName p = partNames[i];
                String type = ct.typeOf(p);
                if (type == null) {
                    throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_PART_UNTYPED, m.index());
                }
                Kind kind = p.isRelationships() ? Kind.RELATIONSHIPS : Kind.PART;
                Member mem = new Member(m.index(), kind, p, names[i], type, m.stored());
                members.add(mem);
                parts.put(p, mem);
            }
        }

        // Every XML part and every relationships part through the oracle, in input order, before anything else.
        Map<Integer, Relationships> relsByIndex = new HashMap<>();
        Map<String, Relationships> relsBySource = new HashMap<>();
        for (int i = 0; i < zms.size(); i++) {
            Member mem = members.get(i);
            if (mem.kind() != Kind.PART && mem.kind() != Kind.RELATIONSHIPS) {
                continue;
            }
            budget.tick();
            boolean rels = mem.kind() == Kind.RELATIONSHIPS;
            if (!rels && !ContentTypes.xml(mem.contentType())) {
                continue;
            }
            byte[] bytes = xmlBytes(z, zms.get(i), budget);
            if (!rels) {
                XmlOracle.check(bytes, budget);
                continue;
            }
            if (!mem.contentType().equalsIgnoreCase(ContentTypes.RELATIONSHIPS)) {
                throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_RELATIONSHIPS_INVALID, mem.index());
            }
            String source = mem.name().sourceName();
            String key = ROOT;
            if (source != null) {
                Member src = parts.get(PartName.trusted(source));
                if (src == null || src.kind() != Kind.PART) {
                    throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_RELATIONSHIPS_ORPHAN, mem.index());
                }
                source = src.name().name();
                key = src.name().key();
            }
            Relationships r = Relationships.parse(bytes, mem.name(), source, mem.index(), budget);
            relsByIndex.put(mem.index(), r);
            relsBySource.put(key, r);
        }
        if (!relsBySource.containsKey(ROOT)) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_NO_ROOT_RELATIONSHIPS);
        }

        OpcPackage pkg = new OpcPackage(Collections.unmodifiableList(members), ct, parts, relsByIndex, relsBySource,
                new HashMap<>());
        // Which relationship types point at each part, in input order of the relationships parts.
        for (Member mem : members) {
            Relationships r = mem.kind() == Kind.RELATIONSHIPS ? relsByIndex.get(mem.index()) : null;
            if (r == null) {
                continue;
            }
            for (Relationships.Relationship rel : r.list()) {
                Member target = pkg.target(rel.resolved());
                if (target != null) {
                    List<String> types = pkg.incoming.computeIfAbsent(target.name(), k -> new ArrayList<>());
                    if (!types.contains(rel.type())) {
                        types.add(rel.type());
                    }
                }
            }
        }
        return pkg;
    }

    /** A member's bytes, which must fit the XML scanner's bound (exit 8 beyond). */
    private static byte[] xmlBytes(ZipReader z, ZipMember m, Budget budget) throws SanitizeException, IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(m.size(), 1 << 20));
        z.content(m, budget, out, XmlScanner.MAX_PART_BYTES, LogCode.LIMIT_XML_PART);
        return out.toByteArray();
    }

    /** Every member, in central-directory order. */
    public List<Member> members() {
        return members;
    }

    public ContentTypes contentTypes() {
        return contentTypes;
    }

    /** The member holding part {@code name} (a part or a relationships part), or null. */
    public Member part(PartName name) {
        return parts.get(name);
    }

    /**
     * The part an internal target resolved to (zip form, as {@link Relationships.Relationship#resolved}), or null:
     * the part named so as text, else, as a fallback, the one part whose decoded name equals the decoded target.
     */
    public Member target(String resolved) {
        if (resolved == null) {
            return null;
        }
        PartName p = PartName.trusted(resolved);
        Member m = parts.get(p);
        if (m == null) {
            m = byDecoded.get(p.decodedKey());
        }
        return m != null && m.kind() == Kind.PART ? m : null;
    }

    /** The relationships part at member {@code index}. */
    public Relationships relationshipsAt(int index) {
        return relsByIndex.get(index);
    }

    /** The relationships of part {@code source}, or of the package when null; null when it has none. */
    public Relationships relationshipsOf(PartName source) {
        return relsBySource.get(source == null ? ROOT : source.key());
    }

    /** The types of the internal relationships that point at {@code part}, without repeats; empty when none do. */
    public List<String> incoming(PartName part) {
        List<String> l = incoming.get(part);
        return l == null ? List.of() : Collections.unmodifiableList(l);
    }
}

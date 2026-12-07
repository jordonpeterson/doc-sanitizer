package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.opc.ContentTypes;
import docsan.opc.OpcPackage;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.opc.Relationships;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlRewriter;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The parts of a DrawingML diagram, SmartArt ({@code dml.diagram}; PLAN.md 4 pptx P06; work item M5-3), wherever the
 * diagram lives: a slide, a Word document, a worksheet drawing. Claimed by content type (ECMA-376 Part 1, 14.2.3 to
 * 14.2.6, the diagram colours, data, layout definition and style parts; [MS-ODRAWXML] for the drawing part PowerPoint
 * caches the laid-out shapes in), whatever relationship points at them:
 * <ul>
 *   <li>the data model ({@code dgm:dataModel}): every point's text is text; point and connection ids are model ids
 *       ({@code IDENT model}), regenerated alike here and in the drawing part; the names a point gives its layout node,
 *       style label, layout, style and colour definitions are text, as the definitions' own;</li>
 *   <li>the layout, style and colour definitions: the fixed vocabularies of ECMA-376 (algorithm, parameter,
 *       constraint, rule, function and shape types, ...) and layout numbers are kept; titles, descriptions, unique
 *       ids, category names, layout-node, iterator and style-label names are text;</li>
 *   <li>the drawing part ({@code dsp:drawing}): the shapes, their text (text, so it maps as the data part's) and the
 *       model id of the point each draws.</li>
 * </ul>
 * The rules are {@code docsan/rules/diagram.rules} on top of the shared DrawingML tables; the reference a graphic frame
 * holds ({@code dgm:relIds}) is in {@code graphic.rules}. One Office extension element is admitted, because the drawing
 * part cannot stay linked to its data without it: {@code dsp:dataModelExt} ([MS-ODRAWXML]), whose {@code relId} is a
 * relationship id <em>of the part that holds the diagram</em> (the slide's diagramDrawing relationship), not of the data
 * part: it is mapped through the relationships of the part(s) whose diagramData relationship points at this data part
 * ({@link #holders}); when those disagree or none does, it is scrambled. Report handler id {@code file.text}, action
 * {@code scrambled}.
 */
public final class DiagramParts implements PartHandler {
    /** The rule files of every diagram part, after the base files and the shared drawing tables. */
    public static final String[] RULES = {"diagram"};

    static final String DGM = "application/vnd.openxmlformats-officedocument.drawingml.";
    /** The content types claimed, as {@link ContentTypes#mediaType} gives them (lower case). */
    static final Set<String> TYPES = Stream.of(DGM + "diagramData+xml", DGM + "diagramLayout+xml",
                    DGM + "diagramStyle+xml", DGM + "diagramColors+xml",
                    "application/vnd.ms-office.drawingml.diagramDrawing+xml")
            .map(t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    /** The diagram data relationship type, transitional and strict (ECMA-376 Part 1, 14.2.4). */
    static final Set<String> DATA = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/diagramData",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/diagramData");
    static final String DSP = "http://schemas.microsoft.com/office/drawing/2008/diagram";

    /** The rule set of diagram parts: base, DrawingML, VML, graphic objects, then {@code diagram.rules}. */
    public static RuleSet rules() {
        return DrawingRules.load(RULES);
    }

    @Override
    public String id() {
        return DocumentProperties.ID;
    }

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        return TYPES.contains(ContentTypes.mediaType(contentType));
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) {
        throw new IllegalStateException("the package handler calls the plan-aware form");
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
            throws SanitizeException, IOException {
        ValueRewriter v = DrawingRules.values(ctx, plan);
        Visitor visitor = new Visitor(rules(), v, ctx, id -> plan.relationshipId(part, id), holders(plan, part));
        return Blob.of(XmlRewriter.rewrite(in.bytes(), visitor, ctx.budget()).bytes());
    }

    /**
     * The output id of a relationship id of the part(s) holding the diagram whose data part is {@code part}: the
     * sources of the diagramData relationships that point at it. Null (the value is then scrambled) when no part
     * points at it, when the id is not one of a holder's relationships, or when two holders would write it differently.
     */
    static UnaryOperator<String> holders(PackagePlan plan, PartName part) {
        OpcPackage pkg = plan.pkg();
        OpcPackage.Member self = pkg.part(part);
        List<PartName> holders = new ArrayList<>();
        for (OpcPackage.Member m : pkg.members()) {
            if (self == null || m.kind() != OpcPackage.Kind.RELATIONSHIPS) {
                continue;
            }
            Relationships rels = pkg.relationshipsAt(m.index());
            if (rels == null || rels.source() == null) {
                continue;
            }
            for (Relationships.Relationship r : rels.list()) {
                OpcPackage.Member target = r.external() || !DATA.contains(r.type()) ? null : pkg.target(r.resolved());
                OpcPackage.Member source = target == null ? null : pkg.target(rels.source());
                if (target != null && target.index() == self.index() && source != null) {
                    holders.add(source.name());
                    break;
                }
            }
        }
        return id -> {
            String out = null;
            for (PartName h : holders) {
                String o = plan.relationshipId(h, id);
                if (o == null || out != null && !out.equals(o)) {
                    return null;
                }
                out = o;
            }
            return out;
        };
    }

    /**
     * The rule visitor, with {@code dsp:dataModelExt/@relId} mapped through the holders' relationships. The element is
     * admitted in the one place [MS-ODRAWXML] gives it, {@code dgm:dataModel/dgm:extLst/a:ext} with the 2008 diagram
     * drawing URI, and once (review M5-3-b note 1): anywhere else, in another part or under another URI, it is
     * markup with no rule (exit 6), which the one-level parent of a rule line could not say.
     */
    static final class Visitor extends RuleVisitor {
        private static final QName DATA_MODEL_EXT = new QName(DSP, "dataModelExt");
        private static final String DGM_NS = "http://schemas.openxmlformats.org/drawingml/2006/diagram";
        private static final String A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main";
        private static final List<QName> HOME = List.of(new QName(DGM_NS, "dataModel"), new QName(DGM_NS, "extLst"),
                new QName(A_NS, "ext"));
        private final UnaryOperator<String> holders;
        private boolean dataModelExt;
        private boolean seen;
        /** The original {@code uri} of the {@code a:ext} just opened under {@code dgm:dataModel/dgm:extLst}. */
        private String extUri;

        Visitor(RuleSet rules, ValueRewriter values, HandlerContext ctx, UnaryOperator<String> relationships,
                UnaryOperator<String> holders) {
            super(rules, values, ctx.kept(), RuleVisitor.policy(ctx), relationships);
            this.holders = holders;
        }

        @Override
        public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
            dataModelExt = e.name().equals(DATA_MODEL_EXT);
            if (dataModelExt) {
                List<QName> at = path.snapshot();
                if (seen || at.size() != 4 || !at.subList(0, 3).equals(HOME) || !DSP.equals(extUri)) {
                    throw misplaced();
                }
                seen = true;
            } else if (path.depth() == 3 && e.name().equals(HOME.get(2)) && path.parent().equals(HOME.get(1))
                    && path.get(0).equals(HOME.get(0))) {
                extUri = null;
                for (XmlToken.Attr a : e.attributes()) {
                    if (!a.declaration() && a.name().getNamespaceURI().isEmpty() && a.name().getLocalPart().equals("uri")) {
                        extUri = a.value();
                    }
                }
            }
            try {
                super.start(e, path, edit);
            } finally {
                dataModelExt = false;
            }
        }

        @Override
        protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
            if (dataModelExt && r.kind() == Kind.KEEP_REF && r.ref() == Rule.Ref.REL) {
                scope = new ValueRewriter.Scope(scope.prefixes(), holders, scope.names(), scope.shapeIds());
            }
            return super.rewrite(r, value, scope);
        }
    }
}

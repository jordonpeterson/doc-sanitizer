package docsan.ooxml.pml;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.ooxml.common.DocumentProperties;
import docsan.ooxml.common.DrawingRules;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.rules.Kind;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.url.FilePaths;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The PresentationML parts of a PowerPoint package (PLAN.md 4 "pptx", work item M5-1): the presentation in its six
 * forms (presentation, template and slide show, each also macro-enabled), slides, slide layouts, slide masters, notes
 * slides, the notes master, the handout master, presentation properties, view properties, table styles (a DrawingML
 * part) and slide synchronization data; and (work item M5-2) comment authors, comments and tags, and the modern
 * comments and authors parts of PowerPoint 365 ([MS-PPTX] 2.1), and (work item H-1a) the Revision Information part
 * ([MS-PPTX] 2.1.2). Claimed by content type (ECMA-376 Part 1, clause 13,
 * the PresentationML part types; [MS-PPTX] for the macro-enabled main types and the modern comment parts), whatever
 * relationship points at them. The theme parts every master carries are
 * {@link docsan.ooxml.common.DrawingParts.Theme}'s; media, embedded packages, OLE objects, properties and the
 * thumbnail are the shared handlers'.
 *
 * <p>Comments (M5-2): a legacy author's name is {@code NAME author}, as a modern author's name and user id, so one
 * person maps to one name everywhere; initials and comment text are text; comment dates are shifted. Modern comment
 * and author ids are GUIDs regenerated alike in every part, so a comment still names its author and its replies'
 * authors; the anchors (slide, shape and text-range monikers) keep the ids of the structure they name. Tags are
 * customer data: their names and values are text (neither ECMA-376 nor [MS-PPTX] gives either a fixed vocabulary).
 * Sections ({@code p14:sectionLst} under its [MS-PPTX] extension URI) have text names and regenerated GUIDs; custom
 * shows have names unique in the document. Hyperlink actions keep the {@code ppaction://} verbs [MS-OI29500] lists and
 * scramble their parameters ({@link docsan.url.PpAction}).
 *
 * <p>Every part is rewritten by its rules ({@code docsan/rules/pml.rules} on top of the shared DrawingML and VML
 * tables), node by node through {@link RuleVisitor}: each {@code a:t} of a shape, placeholder, table cell, grouped
 * shape or field ({@code a:fld}) is scrambled where it stands, whatever slide it is on (a hidden slide,
 * {@code show="0"}, is content: C8) and however it is formatted, and a word split across runs is scrambled piece by
 * piece. Shape names are names (the same name the same everywhere, distinct names distinct), alternative text and
 * titles are text, slide, layout and master names are text (D9 keeps none), field ids are regenerated GUIDs, both
 * branches of a markup-compatibility block are rewritten by the same rules. Fonts are kept (decision 8); placeholder
 * types, ids and every measure are structure. A value of a kind not built here (the write-protection hash, BASE64)
 * still ends the run with exit 70; markup with no rule (PowerPoint's extension namespaces, H-1) with exit 6.
 *
 * <p>{@code PATH} (the HTML publish target of the presentation properties) is plugged with {@link FilePaths}, as
 * workbooks do. Report handler id {@code file.text}, action {@code scrambled}.
 */
public final class PmlParts implements PartHandler {
    /** The rule files of every PresentationML part, after the base files and the shared drawing tables. */
    public static final String[] RULES = {"pml"};

    private static final String PML = "application/vnd.openxmlformats-officedocument.presentationml.";

    /**
     * Content types claimed (ECMA-376 Part 1, 13.3; [MS-PPTX] 2.1 for the macro-enabled main parts), in lower case as
     * {@link ContentTypes#mediaType} gives them.
     */
    static final Set<String> TYPES = Stream.of(
            PML + "presentation.main+xml",
            PML + "template.main+xml",
            PML + "slideshow.main+xml",
            "application/vnd.ms-powerpoint.presentation.macroEnabled.main+xml",
            "application/vnd.ms-powerpoint.template.macroEnabled.main+xml",
            "application/vnd.ms-powerpoint.slideshow.macroEnabled.main+xml",
            PML + "slide+xml",
            PML + "slideLayout+xml",
            PML + "slideMaster+xml",
            PML + "notesSlide+xml",
            PML + "notesMaster+xml",
            PML + "handoutMaster+xml",
            PML + "presProps+xml",
            PML + "viewProps+xml",
            PML + "tableStyles+xml",
            PML + "slideUpdateInfo+xml",
            // added in M5-2: legacy comment authors and comments, tags (ECMA-376 Part 1, 13.3.1, 13.3.2, 13.3.11)
            PML + "commentAuthors+xml",
            PML + "comments+xml",
            PML + "tags+xml",
            // added in M5-2: modern comments and their authors ([MS-PPTX] 2.1)
            "application/vnd.ms-powerpoint.authors+xml",
            "application/vnd.ms-powerpoint.comments+xml",
            // added in H-1a: the Revision Information part ([MS-PPTX] 2.1.2; root p1510:revInfo, 2.7)
            "application/vnd.ms-powerpoint.revisioninfo+xml")
            .map(t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());

    /** The rule set of PresentationML parts: base, DrawingML, VML, graphic objects, then {@code pml.rules}. */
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
        values(ctx, plan);
        return RuleVisitor.rewritePart(in, ctx, plan, part, rules());
    }

    /**
     * The package's value rewriter with every kind a PresentationML part needs plugged in: the drawing kinds
     * ({@link DrawingRules#values}) and {@code PATH} ({@link FilePaths}).
     */
    public static ValueRewriter values(HandlerContext ctx, PackagePlan plan) {
        ValueRewriter v = DrawingRules.values(ctx, plan);
        FilePaths paths = plan.shared(FilePaths.class, () -> new FilePaths(v.engine(), ctx.kept()));
        v.plug(Kind.PATH, (rule, value, scope) -> paths.rewrite(value));
        return v;
    }
}

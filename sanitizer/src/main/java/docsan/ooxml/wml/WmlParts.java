package docsan.ooxml.wml;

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

import java.io.IOException;
import java.util.Set;

/**
 * The WordprocessingML parts of a Word package (PLAN.md 4 "docx", work item M3-6): the main document in its four
 * forms (document, template, macro-enabled document and template), the glossary document, headers, footers,
 * footnotes, endnotes, styles (and Word 2010's styles-with-effects copy), numbering, settings and web settings.
 * Claimed by content type (ECMA-376 Part 1, 11.3; [MS-DOCX] for the macro-enabled and styles-with-effects types),
 * whatever relationship points at them.
 *
 * <p>Every part is rewritten by its rules ({@code docsan/rules/wml.rules} and {@code math.rules} on top of the
 * shared DrawingML and VML tables), node by node: each {@code w:t}, {@code w:delText} and text-box paragraph is scrambled where it stands,
 * whatever its formatting says (hidden, white, tiny: C8), and a word split across runs is scrambled piece by piece.
 * Tracked-change authors are names (the same author the same everywhere), their dates are shifted, rsids and other
 * drawn identifiers are regenerated in shape (C9), document variables and building-block names are scrambled as
 * names. Two kinds are built here and plugged into the package's {@link ValueRewriter}: {@code STYLE_ID}
 * ({@link StyleIds}, D9) and {@code NUMFMT wml-level} ({@link LevelText}). Field instructions, data bindings and
 * base64 values still end the run with exit 70 (M3-8 and later build them). Comments, the font table and the
 * annotation parts belong to M3-7 and are not claimed here.
 *
 * <p>Report handler id {@code file.text}, action {@code scrambled}.
 */
public final class WmlParts implements PartHandler {
    /**
     * The rule files of every WordprocessingML part, after the base files and the shared drawing tables: Office Math
     * (equations, and the equation defaults of every settings part Word writes), then WordprocessingML.
     */
    public static final String[] RULES = {"math", "wml"};

    private static final String WML = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
    /** Content types claimed (ECMA-376 Part 1, the WordprocessingML part types; [MS-DOCX] for the ms-word types). */
    static final Set<String> TYPES = Set.of(
            WML + "document.main+xml",
            WML + "template.main+xml",
            "application/vnd.ms-word.document.macroenabled.main+xml",
            "application/vnd.ms-word.template.macroenabledtemplate.main+xml",
            WML + "document.glossary+xml",
            WML + "header+xml",
            WML + "footer+xml",
            WML + "footnotes+xml",
            WML + "endnotes+xml",
            WML + "styles+xml",
            "application/vnd.ms-word.styleswitheffects+xml",
            WML + "numbering+xml",
            WML + "settings+xml",
            WML + "websettings+xml");

    /** The rule set of WordprocessingML parts: base, DrawingML, VML, Office Math, then {@code wml.rules}. */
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
     * The package's value rewriter with every kind a WordprocessingML part needs plugged in: the drawing kinds
     * ({@link DrawingRules#values}), {@code STYLE_ID} and {@code NUMFMT wml-level}.
     */
    public static ValueRewriter values(HandlerContext ctx, PackagePlan plan) throws SanitizeException, IOException {
        ValueRewriter v = DrawingRules.values(ctx, plan);
        StyleIds styles = plan.shared(StyleIds.class, StyleIds::new);
        styles.load(plan, ctx);
        for (String argument : StyleIds.ARGUMENTS) {
            v.plug(Kind.STYLE_ID, argument, (rule, value, scope) -> styles.rewrite(argument, value, v, ctx.kept()));
        }
        LevelText level = new LevelText(ctx.engine());
        v.plug(Kind.NUMFMT, LevelText.ARGUMENT, (rule, value, scope) -> level.rewrite(value));
        return v;
    }
}

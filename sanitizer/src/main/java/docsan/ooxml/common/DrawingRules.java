package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.opc.PackagePlan;
import docsan.opc.PartName;
import docsan.rules.Kind;
import docsan.rules.RuleLoader;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The shared DrawingML and VML rules (PLAN.md 3i, work item M3-5), and how a part handler uses them.
 *
 * <ul>
 *   <li>{@code docsan/rules/dml.rules}: DrawingML ({@code a:}, {@code pic:}, {@code wp:}, {@code xdr:}), Word shapes
 *       and groups ({@code wps:}, {@code wpg:}) and the drawing extensions Office writes ({@code a14:}, {@code a16:},
 *       {@code adec:}, {@code wp14:}).</li>
 *   <li>{@code docsan/rules/vml.rules}: VML ({@code v:}, {@code o:}, {@code x:}, {@code w10:}, {@code pvml:}), the
 *       VML drawing part's root and the HTML of legacy notes.</li>
 *   <li>{@code docsan/rules/graphic.rules} (added in M4-5): the graphic objects {@code a:graphicData} holds by
 *       reference (a chart, a chartex chart, a slicer, a timeline; in M5-3 a diagram), so every part that can hold a
 *       drawing knows them where they stand; the parts they point at are {@link ChartParts}', {@link DiagramParts}'
 *       and {@code SmlParts}'.</li>
 * </ul>
 * A handler of a part that can hold drawings loads its own table on top of these ({@link #load}) and rewrites through
 * {@link #rewritePart}, or, with its own {@link RuleVisitor}, takes the value rewriter from {@link #values}: both plug
 * the {@code VML_STYLE} kind ({@link VmlStyle}, with the part's strictness and warning sink) and the shape guides of
 * {@code FORMULA dml-guide} ({@link ShapeGuides}, one per document) into the package's {@link ValueRewriter}. Without
 * those plugs such a value ends the run with exit 70, as any kind not built.
 */
public final class DrawingRules {
    /** The rule files, in load order (after the base files of {@link RuleLoader#BASE}). */
    public static final List<String> FILES = List.of("dml", "vml", "graphic");

    private DrawingRules() {
    }

    /** The base files, {@link #FILES}, then {@code more} (the caller's own tables), in that order; cached. */
    public static RuleSet load(String... more) {
        List<String> all = new ArrayList<>(FILES);
        all.addAll(List.of(more));
        return RuleLoader.load(all.toArray(new String[0]));
    }

    /**
     * The value rewriter of the package {@code plan} describes ({@link ValueRewriter#of}), with {@code VML_STYLE}
     * plugged in for the part {@code ctx} is for. Call it again for each part: the plug carries the part's policy.
     */
    public static ValueRewriter values(HandlerContext ctx, PackagePlan plan) {
        ValueRewriter v = ValueRewriter.of(ctx, plan);
        plug(v, new VmlStyle(ctx.engine(), ctx.kept(), RuleVisitor.policy(ctx)),
                plan.shared(ShapeGuides.class, () -> new ShapeGuides(ctx.engine(), ctx.kept())));
        return v;
    }

    /**
     * Plugs the two kinds this item builds into {@code v}, each for the rule arguments it reads: {@code VML_STYLE} for
     * each of its syntaxes, {@code FORMULA} only for {@code dml-guide} (so a spreadsheet-formula plug, M4-2, never
     * receives a shape guide, and this one never receives a spreadsheet formula).
     */
    public static ValueRewriter plug(ValueRewriter v, VmlStyle style, ShapeGuides guides) {
        for (String syntax : VmlStyle.SYNTAXES) {
            v.plug(Kind.VML_STYLE, syntax, style);
        }
        return v.plug(Kind.FORMULA, ShapeGuides.ARGUMENT, guides);
    }

    /** {@link RuleVisitor#rewritePart} with this item's kinds plugged in ({@link #values}). */
    public static Blob rewritePart(Blob in, HandlerContext ctx, PackagePlan plan, PartName part, RuleSet rules)
            throws SanitizeException, IOException {
        values(ctx, plan);
        return RuleVisitor.rewritePart(in, ctx, plan, part, rules);
    }
}

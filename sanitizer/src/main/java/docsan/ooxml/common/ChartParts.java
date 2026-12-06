package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.ooxml.sml.FormatCodes;
import docsan.ooxml.sml.HeaderFooterCodes;
import docsan.ooxml.sml.SmlParts;
import docsan.ooxml.sml.WorkbookIndex;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.xml.XmlRewriter;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/**
 * The parts of a chart ({@code dml.chart}; PLAN.md 3e "Caches", 4 xlsx X18 and pptx P05; work item M4-5), wherever
 * the chart lives: a workbook's drawing or chartsheet, a Word document, a slide. Claimed by content type (ECMA-376
 * Part 1, 14.2.1 Chart and 14.2.2 Chart Drawing; [MS-ODRAWXML] for the chart style, chart colour style and chartex
 * parts), whatever relationship points at them:
 * <ul>
 *   <li>the chart ({@code c:chartSpace}): titles, series and axis names, data labels and their rich text as text;
 *       the cached values of the cells the chart reads ({@code c:strCache}, {@code c:numCache}, literals, multi-level
 *       categories) by {@link ChartVisitor}, so each maps as the cell it copies; the references to those cells
 *       ({@code c:f}) as formulas; format codes by {@link FormatCodes}; header and footer text by
 *       {@link HeaderFooterCodes}; the embedded workbook ({@code c:externalData/@r:id}) and the user shapes
 *       ({@code c:userShapes/@r:id}) by relationship (the embedded workbook is a package of its own, sanitized by
 *       {@code docsan.opc.NestedPackageHandler}); {@code c:autoUpdate} kept;</li>
 *   <li>the user shapes ({@code cdr:userShapes}, chart drawing): shapes, text, names as in a worksheet drawing;</li>
 *   <li>the chart style and colour style parts ({@code cs:chartStyle}, {@code cs:colorStyle}): formatting only, kept
 *       by their types;</li>
 *   <li>the chartex part ({@code cx:chartSpace}) of the Office 2016 chart types: the same as the chart part.</li>
 * </ul>
 * The rules are {@code docsan/rules/chart.rules} on top of the shared DrawingML tables. In a workbook the formulas are
 * the workbook's ({@link SmlParts#values}): a sheet, defined name or table maps as in the workbook's own formulas,
 * and a cached date is shifted in the workbook's date system. In a document or a presentation the chart's data lives
 * in its embedded workbook, a separate package: the chart's formulas go through a formula rewriter of this package
 * that knows no sheet ({@link WorkbookIndex} of a package without a workbook), so every sheet and defined name is
 * scrambled as a name of its scope, the same way in every chart of the package and, as names are scrambled by the
 * run's engine, as the embedded workbook's own sheet names unless a collision there re-drew one; nothing is plugged
 * into the package's value rewriter, so the document's own parts see no spreadsheet kind they did not have. Report
 * handler id {@code file.text}, action {@code scrambled}.
 */
public final class ChartParts implements PartHandler {
    /** The rule files of every chart part, after the base files and the shared drawing tables. */
    public static final String[] RULES = {"chart"};

    static final String CHART = "application/vnd.openxmlformats-officedocument.drawingml.chart+xml";
    static final String SHAPES = "application/vnd.openxmlformats-officedocument.drawingml.chartshapes+xml";
    static final String STYLE = "application/vnd.ms-office.chartstyle+xml";
    static final String COLORS = "application/vnd.ms-office.chartcolorstyle+xml";
    static final String CHARTEX = "application/vnd.ms-office.chartex+xml";
    /** The content types claimed, as {@link ContentTypes#mediaType} gives them (lower case). */
    static final Set<String> TYPES = Set.of(CHART, SHAPES, STYLE, COLORS, CHARTEX).stream()
            .map(t -> t.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());

    /** The rule set of chart parts: base, DrawingML, VML, graphic objects, then {@code chart.rules}. */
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
        boolean workbook = SmlParts.workbook(plan);
        ValueRewriter v = workbook ? SmlParts.values(ctx, plan) : DrawingRules.values(ctx, plan);
        WorkbookIndex book = WorkbookIndex.of(plan, ctx, v);
        FormulaRewriter formulas = FormulaRewriter.of(plan, v, ctx.kept(), book);
        byte[] bytes = in.bytes();
        ChartVisitor visitor = new ChartVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx),
                id -> plan.relationshipId(part, id), formulas, new FormatCodes(v.engine(), ctx.kept()),
                new HeaderFooterCodes(v.engine(), ctx.kept()), book, workbook ? book.dateForm() : null,
                ChartVisitor.dateAxes(bytes, ctx.budget()));
        return Blob.of(XmlRewriter.rewrite(bytes, visitor, ctx.budget()).bytes());
    }
}

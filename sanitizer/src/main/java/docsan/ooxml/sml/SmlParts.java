package docsan.ooxml.sml;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.ooxml.common.DocumentProperties;
import docsan.ooxml.common.DrawingRules;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.opc.ContentTypes;
import docsan.opc.OpcPackage;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;
import docsan.rules.Kind;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.xml.XmlRewriter;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * The SpreadsheetML core parts of an Excel package (PLAN.md 3e, 4 "xlsx"; work item M4-1): the workbook in its four
 * forms (workbook, template, macro-enabled workbook and template), worksheets, the shared strings, the styles and the
 * calculation chain. Claimed by content type (ECMA-376 Part 1, 12.3; [MS-XLSX] for the macro-enabled forms), whatever
 * relationship points at them.
 *
 * <p>Every part is rewritten by its rules ({@code docsan/rules/sml.rules} on top of the shared DrawingML and VML
 * tables), after {@link WorkbookIndex} has read the workbook and styles parts:
 * <ul>
 *   <li>workbook: sheet names are names (scope {@code sheet}, drawn in workbook order by the index), whatever the
 *       sheet's state; the date system, views and calculation settings are kept by their types; defined names and
 *       their formulas by {@link FormulaRewriter} (M4-2);</li>
 *   <li>shared strings: every string ({@code si}), referenced by a cell or not, its rich-text runs and phonetic runs,
 *       scrambled in place so every index stays valid;</li>
 *   <li>worksheets: cells by their type ({@link SheetVisitor}): shared-string indexes kept, numbers scrambled in shape,
 *       serial dates shifted in the workbook's date system, ISO dates shifted, booleans and error values kept, string
 *       results and inline strings scrambled; formulas ({@code f}) by {@link FormulaRewriter} (M4-2); hidden
 *       rows, columns and sheets like any other;</li>
 *   <li>styles: fonts kept (decision 8), colours, sizes and indexes kept by their types, cell-style and table-style
 *       names by {@code STYLE_ID} ({@link StyleNames}); number format codes are {@code NUMFMT} (exit 70 until
 *       M4-3);</li>
 *   <li>calculation chain: cell references and sheet indexes, kept by their types.</li>
 * </ul>
 * Report handler id {@code file.text}, action {@code scrambled}.
 */
public final class SmlParts implements PartHandler {
    /** The rule files of every SpreadsheetML part, after the base files and the shared drawing tables. */
    public static final String[] RULES = {"sml"};
    /** The {@code NAME} scope of sheet names. */
    public static final String SHEET_SCOPE = "sheet";

    private static final String SML = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
    static final String WORKSHEET = SML + "worksheet+xml";
    /** Content types claimed: the workbook forms of {@link WorkbookIndex#WORKBOOK_TYPES} and these. */
    static final Set<String> TYPES = types();

    /** The rule set of SpreadsheetML parts: base, DrawingML, VML, then {@code sml.rules}. */
    public static RuleSet rules() {
        return DrawingRules.load(RULES);
    }

    private static Set<String> types() {
        Set<String> s = new HashSet<>(WorkbookIndex.WORKBOOK_TYPES);
        s.add(WORKSHEET);
        s.add(SML + "sharedstrings+xml");
        s.add(WorkbookIndex.STYLES_TYPE);
        s.add(SML + "calcchain+xml");
        return Set.copyOf(s);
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
        ValueRewriter v = values(ctx, plan);
        WorkbookIndex book = WorkbookIndex.of(plan, ctx, v);
        OpcPackage.Member m = plan.pkg().part(part);
        boolean sheet = m != null && ContentTypes.mediaType(m.contentType()).equals(WORKSHEET);
        FormulaRewriter formulas = FormulaRewriter.of(plan, v, ctx.kept(), book);
        RuleVisitor visitor = sheet
                ? new SheetVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx), id -> plan.relationshipId(part, id),
                        book, formulas)
                : new SmlVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx), id -> plan.relationshipId(part, id),
                        formulas);
        return Blob.of(XmlRewriter.rewrite(in.bytes(), visitor, ctx.budget()).bytes());
    }

    /**
     * The package's value rewriter with every kind a SpreadsheetML part needs plugged in: the drawing kinds
     * ({@link DrawingRules#values}), {@code STYLE_ID cell-style} and {@code table-style} ({@link StyleNames}) and
     * spreadsheet formulas ({@code FORMULA} without arguments, {@link FormulaRewriter}; M4-2), with the workbook's
     * index loaded first, so sheet names are drawn in workbook order, then the defined names.
     */
    public static ValueRewriter values(HandlerContext ctx, PackagePlan plan) throws SanitizeException, IOException {
        ValueRewriter v = DrawingRules.values(ctx, plan);
        WorkbookIndex book = WorkbookIndex.of(plan, ctx, v);
        StyleNames styles = book.styleNames();
        for (String argument : StyleNames.ARGUMENTS) {
            v.plug(Kind.STYLE_ID, argument, (rule, value, scope) -> styles.rewrite(argument, value, v, ctx.kept()));
        }
        v.plug(Kind.FORMULA, FormulaRewriter.of(plan, v, ctx.kept(), book));
        return v;
    }

    /**
     * Whether {@code plan}'s package is a workbook (it holds a workbook part that stays): the drawing parts of a
     * workbook hold spreadsheet formulas ({@code x:Fmla*}, {@code xdr} {@code macro} and {@code textlink}), so their
     * handlers plug {@link #values} in too, whatever part comes first.
     */
    public static boolean workbook(PackagePlan plan) {
        for (OpcPackage.Member m : plan.pkg().members()) {
            if (m.kind() == OpcPackage.Kind.PART && !plan.removed(m.index())
                    && WorkbookIndex.WORKBOOK_TYPES.contains(ContentTypes.mediaType(m.contentType()))) {
                return true;
            }
        }
        return false;
    }
}

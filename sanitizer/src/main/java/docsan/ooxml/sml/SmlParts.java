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
import docsan.url.FilePaths;
import docsan.xml.XmlRewriter;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The SpreadsheetML parts of an Excel package (PLAN.md 3e, 4 "xlsx"; work items M4-1, M4-3): the workbook in its four
 * forms (workbook, template, macro-enabled workbook and template), worksheets, the shared strings, the styles and the
 * calculation chain (M4-1); comments, tables, threaded comments and persons (M4-3). Claimed by content type (ECMA-376
 * Part 1, 12.3; [MS-XLSX] for the macro-enabled forms, threaded comments and persons), whatever relationship points
 * at them.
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
 *       names by {@code STYLE_ID} ({@link StyleNames}); number format codes by {@link FormatCodes} (M4-3);</li>
 *   <li>calculation chain: cell references and sheet indexes, kept by their types;</li>
 *   <li>worksheets also (M4-3): data validation (titles and messages as text, formulas and list literals by
 *       {@link FormulaRewriter}), conditional formats (rule text as text, formulas, thresholds; a percent threshold
 *       stays within 0 to 100, {@link SheetVisitor}), header and footer text ({@link HeaderFooterCodes}), filter
 *       values and sort lists as text, hyperlinks (display and tooltip as text, the location a formula, the target
 *       through the package's relationships and {@code UrlRewriter});</li>
 *   <li>comments (M4-3): authors are {@code NAME author} (an author {@code tc=} with a thread's GUID gets the GUID's
 *       regenerated form, {@link SmlVisitor}), text and runs as text; the VML notes beside them are the drawing
 *       parts' ({@code DrawingParts.Vml});</li>
 *   <li>threaded comments and persons (M4-3, {@code smltc.rules}): names and user ids {@code NAME author}, GUIDs
 *       regenerated consistently, dates shifted, text as text;</li>
 *   <li>tables (M4-3): table names drawn by {@link WorkbookIndex#tableName} before any part uses them, the same
 *       case-insensitively in formulas; column names and totals labels as text, the same as the header cells;</li>
 *   <li>pivot cache definitions and records, external links (M4-4): by {@link CacheVisitor}, so every cached copy
 *       maps as the cell it copies; pivot tables, connections and query tables (M4-4) by their rules (pivot table
 *       names {@code NAME pivot-table}, query table names as their defined names, connection strings and commands as
 *       text, file paths by {@code PATH}, {@link FilePaths});</li>
 *   <li>chartsheets (M4-5): by their rules, like a worksheet without cells (the chart is the drawing's, and its
 *       parts are {@code docsan.ooxml.common.ChartParts}');</li>
 *   <li>slicers, slicer caches, timelines and timeline caches (M4-5, {@code slicer.rules}; [MS-XLSX]): slicer and
 *       timeline names {@code NAME slicer} and {@code NAME timeline}, the same as the drawing's slicer and timeline
 *       frames name them; cache names as the workbook's defined names (Excel defines a name for every cache), through
 *       {@link FormulaRewriter#definedName}; the pivot tables a cache filters as their {@code NAME pivot-table}; source
 *       field names, captions and OLAP members as text, so they map as the pivot cache's field names and items do;
 *       tabular items are indexes into the pivot cache's shared items, kept; timeline dates shifted; and the
 *       extension elements by which the workbook, worksheets, styles and pivot caches refer to them.</li>
 * </ul>
 * Report handler id {@code file.text}, action {@code scrambled}.
 */
public final class SmlParts implements PartHandler {
    /** The rule files of every SpreadsheetML part, after the base files and the shared drawing tables. */
    public static final String[] RULES = {"sml", "smltc", "slicer", "xsd"};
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
        // M4-3: comments, tables, threaded comments and persons ([MS-XLSX] for the last two)
        s.add(SML + "comments+xml");
        s.add(WorkbookIndex.TABLE_TYPE);
        s.add("application/vnd.ms-excel.threadedcomments+xml");
        s.add("application/vnd.ms-excel.person+xml");
        // M4-4: pivot caches and tables, external links, connections and query tables (ECMA-376 Part 1, 12.3)
        s.add(CacheVisitor.DEFINITION_TYPE);
        s.add(CacheVisitor.RECORDS_TYPE);
        s.add(CacheVisitor.EXTERNAL_LINK_TYPE);
        s.add(SML + "pivottable+xml");
        s.add(SML + "connections+xml");
        s.add(SML + "querytable+xml");
        // M4-5: chartsheets (ECMA-376 Part 1, 12.3.2), slicers, slicer caches, timelines and timeline caches ([MS-XLSX])
        s.add(SML + "chartsheet+xml");
        s.add("application/vnd.ms-excel.slicer+xml");
        s.add("application/vnd.ms-excel.slicercache+xml");
        s.add("application/vnd.ms-excel.timeline+xml");
        s.add("application/vnd.ms-excel.timelinecache+xml");
        // H-3b: single-cell XML tables (ECMA-376 Part 1, 12.3.20; the XML maps part is claimed by relationship type)
        s.add(SML + "tablesinglecells+xml");
        return Set.copyOf(s);
    }

    @Override
    public String id() {
        return DocumentProperties.ID;
    }

    /**
     * The relationship type of the XML maps part (ECMA-376 Part 1, 12.3.19: "http://schemas.openxmlformats.org/
     * officeDocument/2006/relationships/xmlMaps"), whose content type is the generic {@code application/xml}.
     */
    static final String XML_MAPS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/xmlMaps";

    @Override
    public boolean claims(String contentType, String relationshipType, PartName name) {
        String type = ContentTypes.mediaType(contentType);
        return TYPES.contains(type) || xmlMaps(type, relationshipType);
    }

    private static boolean xmlMaps(String mediaType, String relationshipType) {
        return mediaType.equals("application/xml") && XML_MAPS_REL.equals(relationshipType);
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
        String type = m == null ? "" : ContentTypes.mediaType(m.contentType());
        boolean maps = type.equals("application/xml");   // only the XML maps part is claimed with this type
        if (maps && !workbook(plan)) {
            throw new SanitizeException(docsan.core.ExitCode.POLICY_VIOLATION, docsan.log.LogCode.POLICY_UNCLAIMED,
                    m.index());
        }
        FormulaRewriter formulas = FormulaRewriter.of(plan, v, ctx.kept(), book);
        CacheVisitor.Form cache = CacheVisitor.formOf(type);
        RuleVisitor visitor;
        if (type.equals(WORKSHEET)) {
            visitor = new SheetVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx),
                    id -> plan.relationshipId(part, id), book, formulas);
        } else if (cache != null) {
            List<Boolean> dates = cache == CacheVisitor.Form.RECORDS
                    ? CacheVisitor.recordDates(plan, part, book, ctx.budget()) : List.of();
            List<java.util.Set<String>> numbers = cache == CacheVisitor.Form.DEFINITION
                    ? CacheVisitor.fieldNumbers(plan, part, ctx.budget()) : List.of();
            visitor = new CacheVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx),
                    id -> plan.relationshipId(part, id), formulas, book, cache, dates, numbers);
        } else if (maps) {
            visitor = new XmlMapVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx),
                    id -> plan.relationshipId(part, id), formulas, book, XmlMapNames.of(v, plan, ctx.kept()),
                    XmlMapTypes.scan(in.bytes(), ctx.budget()));
        } else {
            visitor = new SmlVisitor(rules(), v, ctx.kept(), RuleVisitor.policy(ctx),
                    id -> plan.relationshipId(part, id), formulas, book);
        }
        if (visitor instanceof SmlVisitor sv && (type.equals(WORKSHEET) || type.equals(SML + "comments+xml"))) {
            sv.keptShapes(shapeNumbers(plan, part, type.equals(WORKSHEET), ctx.budget()), ctx.kept());
        }
        return Blob.of(XmlRewriter.rewrite(in.bytes(), visitor, ctx.budget()).bytes());
    }

    /**
     * The package's value rewriter with every kind a SpreadsheetML part needs plugged in: the drawing kinds
     * ({@link DrawingRules#values}), {@code STYLE_ID cell-style} and {@code table-style} ({@link StyleNames}) and
     * spreadsheet formulas ({@code FORMULA} without arguments, {@link FormulaRewriter}; M4-2), number format codes and
     * header and footer text ({@code NUMFMT} and {@code HEADER_FOOTER} without arguments, {@link FormatCodes} and
     * {@link HeaderFooterCodes}; M4-3; Word's {@code NUMFMT wml-level} is plugged by argument and never reaches
     * these), with the workbook's index loaded first, so sheet names are drawn in workbook order, then table names,
     * then the defined names.
     */
    public static ValueRewriter values(HandlerContext ctx, PackagePlan plan) throws SanitizeException, IOException {
        ValueRewriter v = DrawingRules.values(ctx, plan);
        WorkbookIndex book = WorkbookIndex.of(plan, ctx, v);
        StyleNames styles = book.styleNames();
        for (String argument : StyleNames.ARGUMENTS) {
            v.plug(Kind.STYLE_ID, argument, (rule, value, scope) -> styles.rewrite(argument, value, v, ctx.kept()));
        }
        v.plug(Kind.FORMULA, FormulaRewriter.of(plan, v, ctx.kept(), book));
        v.plug(Kind.NUMFMT, new FormatCodes(v.engine(), ctx.kept()));
        v.plug(Kind.HEADER_FOOTER, new HeaderFooterCodes(v.engine(), ctx.kept()));
        FilePaths paths = new FilePaths(v.engine(), ctx.kept());
        v.plug(Kind.PATH, (rule, value, scope) -> paths.rewrite(value));
        XmlMapNames.plug(v, plan, ctx.kept());   // H-3b: XML map XPaths, prefix mappings and schema names
        return v;
    }

    private static final String VML_TYPE = "application/vnd.openxmlformats-officedocument.vmldrawing";

    /**
     * The VML shape numbers the sheet of {@code part} keeps (review M4-4-c, {@link docsan.rules.VmlShapeIds#keptNumbers}):
     * those of the VML parts the worksheet's relationships point at; for a comments part, those of every worksheet
     * whose relationships point at it.
     */
    static Set<String> shapeNumbers(PackagePlan plan, PartName part, boolean worksheet, docsan.core.Budget budget)
            throws SanitizeException, IOException {
        List<PartName> sheets = new java.util.ArrayList<>();
        if (worksheet) {
            sheets.add(part);
        } else {
            OpcPackage.Member self = plan.pkg().part(part);
            for (OpcPackage.Member m : plan.pkg().members()) {
                if (m.kind() == OpcPackage.Kind.PART && ContentTypes.mediaType(m.contentType()).equals(WORKSHEET)
                        && pointsAt(plan, m.name(), self)) {
                    sheets.add(m.name());
                }
            }
        }
        Set<String> out = new java.util.LinkedHashSet<>();
        for (PartName sheet : sheets) {
            docsan.opc.Relationships rels = plan.pkg().relationshipsOf(sheet);
            for (docsan.opc.Relationships.Relationship r : rels == null
                    ? List.<docsan.opc.Relationships.Relationship>of() : rels.list()) {
                OpcPackage.Member t = r.external() ? null : plan.pkg().target(r.resolved());
                if (t != null && ContentTypes.mediaType(t.contentType()).equals(VML_TYPE)) {
                    Blob b = plan.read(t);
                    if (b != null) {
                        out.addAll(docsan.rules.VmlShapeIds.keptNumbers(b.bytes(), budget));
                    }
                }
            }
        }
        return out;
    }

    private static boolean pointsAt(PackagePlan plan, PartName source, OpcPackage.Member target) {
        docsan.opc.Relationships rels = plan.pkg().relationshipsOf(source);
        if (rels == null || target == null) {
            return false;
        }
        for (docsan.opc.Relationships.Relationship r : rels.list()) {
            OpcPackage.Member t = r.external() ? null : plan.pkg().target(r.resolved());
            if (t != null && t.index() == target.index()) {
                return true;
            }
        }
        return false;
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

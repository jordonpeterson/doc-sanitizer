package docsan.ooxml.sml;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.scramble.DateShift;
import docsan.scramble.Idents;
import docsan.scramble.ScrambleEngine;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The rule visitor of every SpreadsheetML part (work item M4-1, review M4-1-a finding 2): a {@link RuleVisitor} that
 * reads the escapes of {@code s:ST_Xstring} (ECMA-376 Part 1, 22.9.2.19). A string stores a UTF-16 code unit XML
 * cannot hold, or one the writer chose to escape, as {@code _xHHHH_}; Excel writes {@code _x000D_} for every carriage
 * return in a cell, and {@code _x005F_} for an underscore that would otherwise start an escape. A {@code TEXT} or
 * {@code NAME} value is decoded first, so the escaped characters are scrambled by their class like any other (a
 * control character stays as it is, an escaped letter becomes another letter of its class), and every escaped
 * position is written back as an escape in the input's hexadecimal case; a {@code FORMULA} likewise (M4-2: its
 * rewrite keeps the length), and a {@code NUMFMT} or {@code HEADER_FOOTER} value (M4-3). Every other kind gets the
 * value as written.
 */
class SmlVisitor extends RuleVisitor {
    /**
     * The kinds whose values are read with their escapes decoded: text, names, formulas (M4-2), number format codes
     * and header and footer text (M4-3; both {@code s:ST_Xstring}, and both rewriters keep the length).
     */
    private static final java.util.Set<Kind> ESCAPED = java.util.EnumSet.of(Kind.TEXT, Kind.NAME, Kind.FORMULA,
            Kind.NUMFMT, Kind.HEADER_FOOTER);
    /** The {@code NAME} scope of people: comment authors, users, persons. */
    static final String AUTHOR_SCOPE = "author";
    /** A legacy comment's author that names a threaded comment ([MS-XLSX]: {@code tc=} and the thread's id). */
    private static final Pattern THREAD_AUTHOR = Pattern.compile(
            "tc=\\{[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}}");

    /**
     * Review H-1c round 1 (2): the full path from the part's root at which [MS-XLSX] puts each extension element
     * H-1c admits (2.2.4.5, 2.2.4.10, 2.2.4.11, 2.2.4.12; the workbook's absolute path in its mc:AlternateContent).
     * A rule line names only the direct parent ({@code x:ext}, {@code mc:Choice}), which every part has; anywhere
     * else, in another part or under another parent, the element is refused (exit 6, {@code MARKUP_FOREIGN_NAME}).
     */
    private static final Map<QName, List<List<QName>>> EXTENSION_HOMES = homes();

    /**
     * Work item H-3a (manager decision, owner approved 2026-12-10): Office for Mac's {@code mx} namespace, observed in
     * Excel-written files and in no published specification. The two elements admitted and the only {@code x:ext/@uri}
     * values each is admitted under: the namespace URI itself or the one GUID Excel writes for it.
     */
    private static final String MX = "http://schemas.microsoft.com/office/mac/excel/2008/main";
    private static final Map<QName, java.util.Set<String>> MX_URIS = Map.of(
            new QName(MX, "ArchID"), java.util.Set.of(MX, "{7523E5D3-25F3-A5E0-1632-64F254C22452}"),
            new QName(MX, "PLV"), java.util.Set.of(MX, "{64002731-A6B0-56B0-2670-7721B7C09600}"));
    private static final QName EXT = new QName(WorkbookIndex.X, "ext");
    /** The {@code uri} of the last {@code x:ext} started at each depth: the parent of an element one level deeper. */
    private final java.util.ArrayList<String> extUris = new java.util.ArrayList<>();

    private static Map<QName, List<List<QName>>> homes() {
        String x = WorkbookIndex.X;
        String ms = "http://schemas.microsoft.com/office/spreadsheetml/";
        String x14 = ms + "2009/9/main";
        QName ext = new QName(x, "ext");
        QName extLst = new QName(x, "extLst");
        List<QName> workbookExt = List.of(new QName(x, "workbook"), extLst, ext);
        List<QName> sheetExt = List.of(new QName(x, "worksheet"), extLst, ext);
        List<QName> cfRuleExt = List.of(new QName(x, "worksheet"), new QName(x, "conditionalFormatting"),
                new QName(x, "cfRule"), extLst, ext);
        List<QName> tableExt = List.of(new QName(x, "table"), extLst, ext);
        List<QName> pivotExt = List.of(new QName(x, "pivotTableDefinition"), extLst, ext);
        String mc = "http://schemas.openxmlformats.org/markup-compatibility/2006";
        List<QName> workbookChoice = List.of(new QName(x, "workbook"), new QName(mc, "AlternateContent"),
                new QName(mc, "Choice"));
        Map<QName, List<List<QName>>> m = new java.util.HashMap<>();
        m.put(new QName(ms + "2010/11/ac", "absPath"), List.of(workbookChoice));
        m.put(new QName(ms + "2014/revision", "revisionPtr"), List.of(List.of(new QName(x, "workbook"))));
        m.put(new QName(x14, "workbookPr"), List.of(workbookExt));
        m.put(new QName(ms + "2010/11/main", "workbookPr"), List.of(workbookExt));
        m.put(new QName(ms + "2018/calcfeatures", "calcFeatures"), List.of(workbookExt));
        m.put(new QName("http://schemas.libreoffice.org/", "extCalcPr"), List.of(workbookExt));
        m.put(new QName(MX, "ArchID"), List.of(workbookExt));   // H-3a
        m.put(new QName(MX, "PLV"), List.of(sheetExt));   // H-3a
        m.put(new QName(x14, "conditionalFormattings"), List.of(sheetExt));
        m.put(new QName(x14, "dataValidations"), List.of(sheetExt));
        m.put(new QName(x14, "sparklineGroups"), List.of(sheetExt));
        m.put(new QName(x14, "protectedRanges"), List.of(sheetExt));   // H-2
        m.put(new QName(x14, "id"), List.of(cfRuleExt));
        m.put(new QName(x14, "table"), List.of(tableExt));
        m.put(new QName(x14, "pivotTableDefinition"), List.of(pivotExt));
        m.put(new QName(ms + "2016/pivotdefaultlayout", "pivotTableDefinition16"), List.of(pivotExt));
        // H-3b: the XML-map elements of tables and single-cell tables (ECMA-376 Part 1, 18.17.2, 18.5.1.1, 18.5.1.4)
        QName cells = new QName(x, "singleXmlCells");
        QName cell = new QName(x, "singleXmlCell");
        QName cellPr = new QName(x, "xmlCellPr");
        m.put(cells, List.of(List.of()));
        m.put(cell, List.of(List.of(cells)));
        m.put(cellPr, List.of(List.of(cells, cell)));
        m.put(new QName(x, "xmlPr"), List.of(List.of(cells, cell, cellPr)));
        m.put(new QName(x, "xmlColumnPr"),
                List.of(List.of(new QName(x, "table"), new QName(x, "tableColumns"), new QName(x, "tableColumn"))));
        return Map.copyOf(m);
    }

    private final FormulaRewriter formulas;
    private final ValueRewriter values;
    /** The workbook's index: sheet names map through it wherever they stand (M4-4). */
    final WorkbookIndex book;

    /**
     * @param formulas the package's formula rewriter (M4-2), which also rewrites every {@code NAME defined-name}
     *                 value, so a name maps alike in its definition and in formulas and the built-in {@code _xlnm.}
     *                 names are kept
     * @param book     the workbook's index (M4-4): every {@code NAME sheet} value (a sheet's definition, a pivot
     *                 cache's or consolidation's source sheet, an external workbook's sheet names) maps through
     *                 {@link WorkbookIndex#sheetName}, as sheet names in formulas do, so a name maps alike, and is
     *                 drawn under the same shape condition, whatever part comes first
     */
    SmlVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
               UnaryOperator<String> relationships, FormulaRewriter formulas, WorkbookIndex book) {
        super(rules, values, kept, policy, relationships);
        this.formulas = formulas;
        this.values = values;
        this.book = book;
    }

    /**
     * A value by its rule, the escapes already decoded: defined names and table names through the formula rewriter
     * (table names case-insensitively as the workbook's tables define them, M4-3); a comment author that names a
     * threaded comment ({@code tc=} and the comment's GUID, which Excel writes as the author of the legacy comment it
     * keeps beside each thread) keeps {@code tc=} and gets the GUID's regenerated form, so it still names the thread.
     */
    private String plain(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (r == TIMELINE_DATE && MIDNIGHT.matcher(value).matches()) {
            // a timeline selects whole days: a date at midnight moves by whole days, as the date cells and the pivot
            // cache's date items it selects do (CacheVisitor), so the selection still starts on its first day
            String day = super.rewrite(r, value.substring(0, 10), scope);
            return day.length() == 10 ? day + value.substring(10) : super.rewrite(r, value, scope);
        }
        if (r == SHAPE_ID && keptShapes.contains(value) && !engine().denied(value)) {
            keptTokens.keep(value, Kind.KEEP_REF.name());
            return value;
        }
        if (r.kind() == Kind.NAME && FormulaRewriter.DEFINED_NAME_SCOPE.equals(r.scope())) {
            return formulas.definedName(value);
        }
        if (r.kind() == Kind.NAME && FormulaRewriter.TABLE_SCOPE.equals(r.scope())) {
            return formulas.tableName(value);
        }
        if (r.kind() == Kind.NAME && SmlParts.SHEET_SCOPE.equals(r.scope())) {
            return book.sheetName(value);
        }
        if (r.kind() == Kind.NAME && AUTHOR_SCOPE.equals(r.scope()) && THREAD_AUTHOR.matcher(value).matches()) {
            return value.substring(0, 3) + engine().ident(Idents.Shape.GUID, value.substring(3));
        }
        return super.rewrite(r, value, scope);
    }

    private ScrambleEngine engine() {
        return values.engine();
    }

    /** A control's, OLE object's or note's VML shape number ({@code shapeId}; M4-4). */
    static final Rule SHAPE_ID = Rule.of(Kind.TEXT);
    private static final java.util.Set<String> SHAPE_ID_OWNERS = java.util.Set.of("control", "oleObject", "comment");
    private static final QName SHAPE_ID_ATTR = new QName("", "shapeId");
    /** The VML shape numbers the sheet's VML parts keep (review M4-4-c); empty: none. */
    private java.util.Set<String> keptShapes = java.util.Set.of();
    private KeptTokens keptTokens;

    /**
     * The shape numbers the VML parts of this part's sheet keep ({@code VmlShapeIds#keptNumbers}): a {@code shapeId}
     * among them is kept, so it still names its shape; any other is scrambled as text, as the digit unit of a
     * scrambled shape id is.
     */
    SmlVisitor keptShapes(java.util.Set<String> numbers, KeptTokens kept) {
        this.keptShapes = numbers;
        this.keptTokens = kept;
        return this;
    }

    /** The x15 namespace of timelines ([MS-XLSX]). */
    private static final String X15 = "http://schemas.microsoft.com/office/spreadsheetml/2010/11/main";
    private static final java.util.Set<String> TIMELINE_DATES = java.util.Set.of("startDate", "endDate",
            "scrollPosition");
    /** A timeline's date (review M4-5-a finding 3): an ISO date; at midnight it moves by whole days. */
    static final Rule TIMELINE_DATE = new Rule(Kind.DATE, null, false, null, null, null, DateShift.Form.ISO, null, null,
            null, List.of("iso"));
    private static final Pattern MIDNIGHT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T00:00(?::00)?");

    @Override
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        Rule r = super.attrRule(e, path, a);
        if (r != null && r.kind() == Kind.DATE && X15.equals(e.name().getNamespaceURI())
                && a.name().getNamespaceURI().isEmpty() && TIMELINE_DATES.contains(a.name().getLocalPart())) {
            return TIMELINE_DATE;
        }
        if (r != null && a.name().equals(SHAPE_ID_ATTR) && WorkbookIndex.X.equals(e.name().getNamespaceURI())
                && SHAPE_ID_OWNERS.contains(e.name().getLocalPart())) {
            return SHAPE_ID;
        }
        return r;
    }

    private static final QName DATE_GROUP_ITEM = new QName(WorkbookIndex.X, "dateGroupItem");
    private static final List<String> DATE_FIELDS = List.of("year", "month", "day", "hour", "minute", "second");

    /**
     * Every element by its rules; a filter's date group ({@code dateGroupItem}, ECMA-376 Part 1, 18.3.2.4: the year,
     * and as its grouping says the month, day, hour, minute and second of the dates a filter keeps) is shifted as the
     * workbook's dates are (M4-3), so the filter still selects the dates it selected: the fields are read as one
     * date and time (absent fields as the first month, day, hour, ...), shifted by the run's offset, and written back
     * field by field. A group that is not a valid date keeps its fields by their rules.
     */
    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        List<List<QName>> homes = EXTENSION_HOMES.get(e.name());
        if (XmlMapVisitor.mapName(e.name()) && !(this instanceof XmlMapVisitor)) {
            throw misplaced();   // H-3b: the XML map part's markup stands only in that part
        }
        if (homes != null) {
            List<QName> at = path.snapshot();
            if (!homes.contains(at.subList(0, at.size() - 1))) {
                throw misplaced();
            }
        }
        if (e.name().equals(EXT)) {
            int depth = path.snapshot().size();
            while (extUris.size() <= depth) {
                extUris.add(null);
            }
            String uri = null;
            for (XmlToken.Attr a : e.attributes()) {
                if (a.name().getNamespaceURI().isEmpty() && a.name().getLocalPart().equals("uri")) {
                    uri = a.value();
                }
            }
            extUris.set(depth, uri);
        }
        java.util.Set<String> uris = MX_URIS.get(e.name());
        if (uris != null) {
            int parent = path.snapshot().size() - 1;
            if (parent >= extUris.size() || extUris.get(parent) == null || !uris.contains(extUris.get(parent))) {
                throw misplaced();
            }
        }
        super.start(e, path, edit);
        if (!e.name().equals(DATE_GROUP_ITEM)) {
            return;
        }
        int[] at = new int[DATE_FIELDS.size()];
        int[] v = {0, 1, 1, 0, 0, 0};
        java.util.Arrays.fill(at, -1);
        for (int i = 0; i < e.attributes().size(); i++) {
            XmlToken.Attr a = e.attributes().get(i);
            int f = a.name().getNamespaceURI().isEmpty() ? DATE_FIELDS.indexOf(a.name().getLocalPart()) : -1;
            if (f >= 0) {
                if (!a.value().matches("[0-9]{1,4}")) {
                    return;
                }
                at[f] = i;
                v[f] = Integer.parseInt(a.value());
            }
        }
        if (at[0] < 0 || v[0] < 1) {
            return;
        }
        java.time.LocalDateTime when;
        try {
            when = java.time.LocalDateTime.of(v[0], v[1], v[2], v[3], v[4], v[5]);
        } catch (java.time.DateTimeException x) {
            return;
        }
        String iso = when.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        java.time.LocalDateTime shifted;
        try {
            shifted = java.time.LocalDateTime.parse(engine().dateTime(iso, DateShift.Form.ISO));
        } catch (java.time.format.DateTimeParseException x) {
            return;   // the engine fell back to a scramble: the fields stay as their rules left them
        }
        int[] out = {shifted.getYear(), shifted.getMonthValue(), shifted.getDayOfMonth(), shifted.getHour(),
                shifted.getMinute(), shifted.getSecond()};
        for (int f = 0; f < at.length; f++) {
            if (at[f] >= 0 && out[f] != v[f]) {
                edit.replaceAttr(at[f], Integer.toString(out[f]));
            }
        }
    }

    @Override
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (!ESCAPED.contains(r.kind())) {
            return plain(r, value, scope);
        }
        return Xstrings.rewrite(value, decoded -> plain(r, decoded, scope));
    }
}

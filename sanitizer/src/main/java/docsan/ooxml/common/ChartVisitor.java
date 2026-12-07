package docsan.ooxml.common;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.NumberFormats;
import docsan.ooxml.sml.WorkbookIndex;
import docsan.ooxml.sml.Xstrings;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.scramble.DateShift;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rule visitor of the chart parts ({@link ChartParts}; work item M4-5): every value by its rule in
 * {@code chart.rules}, except what a cache's form decides:
 * <ul>
 *   <li>a cached point ({@code c:pt/c:v}) of a numeric cache or literal ({@code c:numCache}, {@code c:numLit};
 *       ECMA-376 Part 1, 21.2.2.120, 21.2.2.122) is a number ({@code NUMBER_DATA}: sign, digit counts, separators
 *       and exponent kept, as a number cell is), or, when the point's format code ({@code c:pt/@formatCode}) or else
 *       the cache's ({@code c:formatCode}) shows a date or a time ({@link NumberFormats#dateCode}), a serial date
 *       shifted as the workbook's date cells are: in the workbook's date system in a workbook, else in the chart's
 *       ({@code c:date1904}, 21.2.2.38); a whole-day serial written with a fraction of zeros ({@code 45352.0}, as
 *       python-pptx writes a date cell's {@code 45352}) moves by whole days and is written back with {@code .0} (M5-3, review
 *       M5-3-a F2), so it still equals the cell. A chartex point of a numeric dimension ({@code cx:numDim/cx:lvl/cx:pt}) the
 *       same, by its level's format code. A numeric point that is an error value a cell keeps
 *       ({@code FormulaRewriter.ERRORS}, as {@code #N/A}) is kept, as the error cell it copies is. Every other cached
 *       point is text, as the string cell it copies;</li>
 *   <li>a pivot chart's source ({@code c:pivotSource/c:name}, 21.2.2.144: {@code [file]sheet!pivot table}): the file
 *       name as a member name, the sheet as the workbook's sheet names map ({@link WorkbookIndex#sheetName}), the
 *       pivot table as its {@code NAME pivot-table}; anything else in that element is text;</li>
 *   <li>the numbers on the data's scale the author types (axis bounds, units and crossing points, trendline and
 *       error values, chartex value bounds and bins; {@code NUMBER_DATA} in {@code chart.rules}, review M4-5-a
 *       finding 1) are scrambled as numbers; on an axis whose values are dates ({@link #dateAxes}) the bounds and
 *       crossing point, and the bins of a chartex chart over a date dimension, are serial dates shifted as the
 *       cached dates are, so the axis still frames its data;</li>
 *   <li>{@code auto} where a chart style colour or a chartex scaling or binning bound takes {@code auto} or a number
 *       ([MS-ODRAWXML]: {@code cs:styleClr/@val}, {@code cx:catScaling/@gapWidth}, {@code cx:valScaling} bounds and
 *       units, {@code cx:binning/@underflow}, {@code @overflow}) is kept; a number there follows its rule.</li>
 * </ul>
 * Formulas ({@code FORMULA} without arguments), number format codes ({@code NUMFMT} without arguments) and header and
 * footer text ({@code HEADER_FOOTER} without arguments) go to the rewriters the handler gives, not through the
 * package's value rewriter, so nothing is plugged into a document's or a presentation's shared rewriter. Text, names
 * and those three kinds are read with their {@code _xHHHH_} escapes decoded ({@link Xstrings}): a cached string is an
 * {@code s:ST_Xstring} copy of a cell, so it maps as the cell does.
 */
final class ChartVisitor extends RuleVisitor {
    static final String C = "http://schemas.openxmlformats.org/drawingml/2006/chart";
    static final String CX = "http://schemas.microsoft.com/office/drawing/2014/chartex";
    static final String CS = "http://schemas.microsoft.com/office/drawing/2012/chartStyle";
    /** The {@code NAME} scope of pivot table names ({@code sml.rules}, pivotTableDefinition/@name). */
    static final String PIVOT_TABLE_SCOPE = "pivot-table";

    private static final QName C_V = new QName(C, "v");
    private static final QName C_PT = new QName(C, "pt");
    private static final QName C_NUM_CACHE = new QName(C, "numCache");
    private static final QName C_NUM_LIT = new QName(C, "numLit");
    private static final QName C_FORMAT_CODE = new QName(C, "formatCode");
    private static final QName C_DATE1904 = new QName(C, "date1904");
    private static final QName C_CHART_SPACE = new QName(C, "chartSpace");
    private static final QName C_NAME = new QName(C, "name");
    private static final QName C_PIVOT_SOURCE = new QName(C, "pivotSource");
    private static final QName CX_PT = new QName(CX, "pt");
    private static final QName CX_LVL = new QName(CX, "lvl");
    private static final QName CX_NUM_DIM = new QName(CX, "numDim");
    private static final QName FORMAT_CODE = new QName("", "formatCode");
    private static final QName C_AX_ID = new QName(C, "axId");
    private static final QName C_SCALING = new QName(C, "scaling");
    private static final QName C_NUM_FMT = new QName(C, "numFmt");
    private static final QName C_PLOT_AREA = new QName(C, "plotArea");
    private static final QName C_DATE_AX = new QName(C, "dateAx");
    /** The axes of a chart (ECMA-376 Part 1, 21.2.2: catAx, dateAx, serAx, valAx). */
    private static final Set<QName> AXES = Set.of(new QName(C, "catAx"), C_DATE_AX, new QName(C, "serAx"),
            new QName(C, "valAx"));
    /** The bounds and crossing point of an axis: dates on a date axis (review M4-5-a finding 1). */
    private static final Set<QName> AXIS_VALUES = Set.of(new QName(C, "max"), new QName(C, "min"),
            new QName(C, "crossesAt"));
    /** A series' category or x values (the group's first axis) and its values or y values (its second). */
    private static final Set<QName> FIRST_ROLE = Set.of(new QName(C, "cat"), new QName(C, "xVal"));
    private static final Set<QName> SECOND_ROLE = Set.of(new QName(C, "val"), new QName(C, "yVal"));
    private static final QName CX_BINNING = new QName(CX, "binning");
    private static final QName VAL = new QName("", "val");
    /** The attributes that take {@code auto} or a number ([MS-ODRAWXML]): element to attribute names. */
    private static final java.util.Map<QName, Set<String>> AUTO = java.util.Map.of(
            new QName(CS, "styleClr"), Set.of("val"),
            new QName(CX, "catScaling"), Set.of("gapWidth"),
            new QName(CX, "valScaling"), Set.of("max", "min", "majorUnit", "minorUnit"),
            new QName(CX, "binning"), Set.of("underflow", "overflow"));
    private static final Set<String> TRUE = Set.of("1", "true", "on");
    /** {@code [file]sheet!pivot table} (21.2.2.144 name, as Excel writes a pivot chart's source). */
    private static final Pattern PIVOT_SOURCE = Pattern.compile("\\[([^\\]]*)](.+)!([^!]+)");
    /** The kinds whose values are read with their {@code _xHHHH_} escapes decoded. */
    private static final Set<Kind> ESCAPED = EnumSet.of(Kind.TEXT, Kind.NAME, Kind.FORMULA, Kind.NUMFMT,
            Kind.HEADER_FOOTER);

    static final Rule NUMBER = Rule.of(Kind.NUMBER_DATA);
    static final Rule DATE_1900 = date(DateShift.Form.SERIAL_1900, "serial1900");
    /** A whole-day serial date written with a fraction of zeros (added in M5-3). */
    private static final java.util.regex.Pattern WHOLE_DAY = java.util.regex.Pattern.compile("[0-9]+\\.0+");
    static final Rule DATE_1904 = date(DateShift.Form.SERIAL_1904, "serial1904");
    static final Rule PIVOT = Rule.of(Kind.TEXT);
    static final Rule AUTO_VALUE = new Rule(Kind.KEEP_ENUM, Set.of("auto"), false, null, null, null, null, null, null,
            null, List.of("chart.auto"));

    private final ValueRewriter values;
    private final KeptTokens kept;
    private final ValueRewriter.KindRewriter formulas;
    private final ValueRewriter.KindRewriter formats;
    private final ValueRewriter.KindRewriter headers;
    private final WorkbookIndex book;
    /** The workbook's date system; null outside a workbook (the chart's own then). */
    private final DateShift.Form workbookDates;
    private boolean date1904;
    /** The format code of the numeric cache being read, as the input writes it; null when none. */
    private String cacheFormat;
    /** The format code of the point being read, as the input writes it; null when none. */
    private String pointFormat;
    /** The format code of the chartex level being read; null when none. */
    private String levelFormat;
    /** The ids of the axes whose values are dates ({@link #dateAxes}). */
    private final Set<String> dateAxes;
    /** The id of the axis being read; null outside one. */
    private String axis;
    /** Whether a numeric dimension of the chartex data shows dates (so its bins are dates). */
    private boolean cxDates;

    /**
     * @param formulas      the package's spreadsheet formula rewriter (the workbook's, or one that knows no sheet)
     * @param formats       number format codes
     * @param headers       header and footer text
     * @param book          the workbook's index (empty outside a workbook): sheet names of a pivot chart's source
     * @param workbookDates the workbook's date system; null outside a workbook
     */
    ChartVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                 UnaryOperator<String> relationships, ValueRewriter.KindRewriter formulas,
                 ValueRewriter.KindRewriter formats, ValueRewriter.KindRewriter headers, WorkbookIndex book,
                 DateShift.Form workbookDates, Set<String> dateAxes) {
        super(rules, values, kept, policy, relationships);
        this.values = values;
        this.kept = kept;
        this.formulas = formulas;
        this.formats = formats;
        this.headers = headers;
        this.book = book;
        this.workbookDates = workbookDates;
        this.dateAxes = dateAxes == null ? Set.of() : Set.copyOf(dateAxes);
    }

    /**
     * The ids of the axes of the chart part {@code part} whose values are dates (review M4-5-a finding 1), read before
     * the part is rewritten: a date axis ({@code c:dateAx}); an axis whose number format ({@code c:numFmt}) shows a
     * date or time; the first axis of a chart group (category or x values) or its second (values or y values) when
     * a series of the group caches that role in a date format ({@code c:formatCode} or a point's {@code formatCode}).
     * Their bounds and crossing points are serial dates, shifted as the cached dates are.
     */
    static Set<String> dateAxes(byte[] part, docsan.core.Budget budget) throws SanitizeException {
        Set<String> out = new java.util.HashSet<>();
        java.util.Map<String, Boolean> formatted = new java.util.HashMap<>();
        java.util.ArrayDeque<QName> open = new java.util.ArrayDeque<>();
        List<String> groupAxes = new java.util.ArrayList<>();
        boolean[] groupDates = new boolean[2];
        int role = -1;
        String axisId = null;
        boolean axisDate = false;
        boolean inFormat = false;
        docsan.xml.XmlScanner.Cursor c = docsan.xml.XmlScanner.cursor(docsan.xml.XmlScanner.decode(part), budget);
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start e) {
                QName n = e.name();
                QName parent = open.peek();
                if (C_PLOT_AREA.equals(parent) && n.getNamespaceURI().equals(C) && n.getLocalPart().endsWith("Chart")) {
                    groupAxes.clear();
                    groupDates[0] = false;
                    groupDates[1] = false;
                } else if (C_PLOT_AREA.equals(parent) && AXES.contains(n)) {
                    axisId = null;
                    axisDate = n.equals(C_DATE_AX);
                } else if (n.equals(C_AX_ID) && parent != null && AXES.contains(parent)) {
                    axisId = attr(e, VAL);
                } else if (n.equals(C_AX_ID) && parent != null && parent.getLocalPart().endsWith("Chart")) {
                    groupAxes.add(attr(e, VAL));
                } else if (n.equals(C_NUM_FMT) && parent != null && AXES.contains(parent)) {
                    String f = attr(e, FORMAT_CODE);
                    axisDate |= f != null && NumberFormats.dateCode(f);
                } else if (FIRST_ROLE.contains(n)) {
                    role = 0;
                } else if (SECOND_ROLE.contains(n)) {
                    role = 1;
                } else if (n.equals(C_PT) && role >= 0) {
                    String f = attr(e, FORMAT_CODE);
                    groupDates[role] |= f != null && NumberFormats.dateCode(f);
                } else if (n.equals(C_FORMAT_CODE) && role >= 0 && (C_NUM_CACHE.equals(parent)
                        || C_NUM_LIT.equals(parent))) {
                    inFormat = true;
                }
                open.push(n);
            } else if (t instanceof XmlToken.Text x && inFormat) {
                groupDates[role] |= NumberFormats.dateCode(x.value());
            } else if (t instanceof XmlToken.End e) {
                open.poll();
                QName n = e.name();
                QName parent = open.peek();
                if (n.equals(C_FORMAT_CODE)) {
                    inFormat = false;
                } else if (FIRST_ROLE.contains(n) || SECOND_ROLE.contains(n)) {
                    role = -1;
                } else if (C_PLOT_AREA.equals(parent) && n.getNamespaceURI().equals(C)
                        && n.getLocalPart().endsWith("Chart")) {
                    for (int i = 0; i < 2 && i < groupAxes.size(); i++) {
                        if (groupDates[i] && groupAxes.get(i) != null) {
                            out.add(groupAxes.get(i));
                        }
                    }
                } else if (C_PLOT_AREA.equals(parent) && AXES.contains(n)) {
                    if (axisDate && axisId != null) {
                        out.add(axisId);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        QName n = e.name();
        if (n.equals(C_NUM_CACHE) || n.equals(C_NUM_LIT)) {
            cacheFormat = null;
        } else if (n.equals(C_PT)) {
            pointFormat = attr(e, FORMAT_CODE);
        } else if (n.equals(CX_LVL)) {
            levelFormat = attr(e, FORMAT_CODE);
            cxDates |= CX_NUM_DIM.equals(path.parent()) && levelFormat != null && NumberFormats.dateCode(levelFormat);
        } else if (n.equals(C_AX_ID) && path.parent() != null && AXES.contains(path.parent())) {
            axis = attr(e, VAL);
        } else if (n.equals(C_DATE1904) && C_CHART_SPACE.equals(path.parent())) {
            String v = attr(e, VAL);
            date1904 = v == null || TRUE.contains(v);   // c:CT_Boolean: val defaults to true
        }
        super.start(e, path, edit);
    }

    @Override
    public void end(XmlToken.End e, ElementPath path) throws SanitizeException {
        QName n = e.name();
        if (n.equals(C_NUM_CACHE) || n.equals(C_NUM_LIT)) {
            cacheFormat = null;
        } else if (n.equals(C_PT)) {
            pointFormat = null;
        } else if (n.equals(CX_LVL)) {
            levelFormat = null;
        } else if (AXES.contains(n)) {
            axis = null;
        }
        super.end(e, path);
    }

    @Override
    public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException {
        if (C_FORMAT_CODE.equals(path.last())) {
            QName cache = path.parent();
            if (C_NUM_CACHE.equals(cache) || C_NUM_LIT.equals(cache)) {
                cacheFormat = t.value();
            }
        }
        super.text(t, path, edit);
    }

    @Override
    protected Rule textRule(ElementPath path) {
        int d = path.depth();
        QName last = path.last();
        if (d >= 3 && C_V.equals(last) && C_PT.equals(path.parent())) {
            QName cache = path.get(d - 3);
            if (C_NUM_CACHE.equals(cache) || C_NUM_LIT.equals(cache)) {
                return number(pointFormat != null ? pointFormat : cacheFormat);
            }
        }
        if (d >= 3 && CX_PT.equals(last) && CX_LVL.equals(path.parent()) && CX_NUM_DIM.equals(path.get(d - 3))) {
            return number(levelFormat);
        }
        if (C_NAME.equals(last) && C_PIVOT_SOURCE.equals(path.parent())) {
            return PIVOT;
        }
        return super.textRule(path);
    }

    @Override
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        Rule r = super.attrRule(e, path, a);
        Set<String> auto = AUTO.get(e.name());
        if (r != null && auto != null && a.name().getNamespaceURI().isEmpty()
                && auto.contains(a.name().getLocalPart()) && a.value().equals("auto")) {
            return AUTO_VALUE;
        }
        if (r != null && r.kind() == Kind.NUMBER_DATA && a.name().equals(VAL) && AXIS_VALUES.contains(e.name())
                && axis != null && dateAxes.contains(axis)) {
            return dateRule();   // a bound or crossing point of a date axis: a serial date (review M4-5-a 1)
        }
        if (r != null && r.kind() == Kind.NUMBER_DATA && cxDates && e.name().equals(CX_BINNING)) {
            return dateRule();   // a bin bound over dates
        }
        return r;
    }

    /** A numeric cache's point: a serial date when its format shows a date or time, otherwise a number. */
    private Rule number(String format) {
        if (format == null || !NumberFormats.dateCode(format)) {
            return NUMBER;
        }
        return dateRule();
    }

    /** A serial date in the workbook's date system in a workbook, else in the chart's. */
    private Rule dateRule() {
        DateShift.Form f = workbookDates != null ? workbookDates
                : date1904 ? DateShift.Form.SERIAL_1904 : DateShift.Form.SERIAL_1900;
        return f == DateShift.Form.SERIAL_1904 ? DATE_1904 : DATE_1900;
    }

    @Override
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (!ESCAPED.contains(r.kind())) {
            return plain(r, value, scope);
        }
        return Xstrings.rewrite(value, decoded -> plain(r, decoded, scope));
    }

    private String plain(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (r == PIVOT) {
            return pivotSource(value);
        }
        if ((r == NUMBER || r == DATE_1900 || r == DATE_1904 || r.kind() == Kind.NUMBER_DATA)
                && docsan.ooxml.sml.formula.FormulaRewriter.ERRORS.contains(value) && !values.engine().denied(value)) {
            kept.keep(value, Kind.KEEP_ENUM.name());   // an error value cached from an error cell, kept as the cell keeps it
            return value;
        }
        if ((r == DATE_1900 || r == DATE_1904) && WHOLE_DAY.matcher(value).matches()) {
            // M5-3: a whole-day serial written with a zero fraction ("45352.0", as python-pptx and python-docx cache a
            // date cell's "45352") moves by whole days, as the cell it copies does; the zeros are written as ".0", so a
            // long run of them is never copied (review M5-3-a F2: seven zeros are a number token)
            int dot = value.indexOf('.');
            return super.rewrite(r, value.substring(0, dot), scope) + ".0";
        }
        if (r.args().isEmpty()) {
            switch (r.kind()) {
                case FORMULA:
                    return value.isEmpty() ? value : formulas.rewrite(r, value, scope);
                case NUMFMT:
                    return value.isEmpty() ? value : formats.rewrite(r, value, scope);
                case HEADER_FOOTER:
                    return value.isEmpty() ? value : headers.rewrite(r, value, scope);
                default:
                    break;
            }
        }
        return super.rewrite(r, value, scope);
    }

    /**
     * A pivot chart's source, {@code [file]sheet!pivot table}: the file name as a member name (its known extension
     * kept), the sheet name, quoted or not, as the workbook's sheet names map, the pivot table's name as its
     * {@code NAME pivot-table}. Each piece keeps its length, so the text node does (F5). Anything else is text.
     */
    private String pivotSource(String value) {
        Matcher m = PIVOT_SOURCE.matcher(value);
        if (!m.matches()) {
            return values.engine().text(value);
        }
        String file = m.group(1);
        String sheet = m.group(2);
        String out;
        if (sheet.length() >= 2 && sheet.startsWith("'") && sheet.endsWith("'")) {
            String inner = sheet.substring(1, sheet.length() - 1).replace("''", "'");
            out = "'" + book.sheetName(inner).replace("'", "''") + "'";
        } else {
            out = book.sheetName(sheet);
        }
        if (out.length() != sheet.length()) {
            return values.engine().text(value);
        }
        String ext = docsan.scramble.ScrambleEngine.keptExtension(file);
        if (ext != null) {
            kept.keep(ext);
        }
        return "[" + (file.isEmpty() ? "" : values.engine().memberName(file)) + "]" + out + "!"
                + values.name(PIVOT_TABLE_SCOPE, m.group(3));
    }

    private static String attr(XmlToken.Start e, QName name) {
        for (XmlToken.Attr a : e.attributes()) {
            if (a.name().equals(name)) {
                return a.value();
            }
        }
        return null;
    }

    private static Rule date(DateShift.Form form, String arg) {
        return new Rule(Kind.DATE, null, false, null, null, null, form, null, null, null, List.of(arg));
    }
}

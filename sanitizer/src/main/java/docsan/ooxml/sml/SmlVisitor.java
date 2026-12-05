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
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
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
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9A-Fa-f]{4})_");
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

    @Override
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        Rule r = super.attrRule(e, path, a);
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
        if (!ESCAPED.contains(r.kind()) || value.indexOf("_x") < 0) {
            return plain(r, value, scope);
        }
        Matcher m = ESCAPE.matcher(value);
        StringBuilder decoded = new StringBuilder(value.length());
        // per decoded UTF-16 unit: 0 written as is, 1 escaped in upper-case hex, 2 in lower-case hex
        StringBuilder form = new StringBuilder(value.length());
        int last = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            decoded.append(value, last, m.start());
            form.append("\0".repeat(m.start() - last));
            decoded.append((char) Integer.parseInt(m.group(1), 16));
            form.append(m.group(1).chars().anyMatch(c -> c >= 'a' && c <= 'f') ? '\2' : '\1');
            last = m.end();
        }
        if (!any) {
            return plain(r, value, scope);
        }
        decoded.append(value, last, value.length());
        form.append("\0".repeat(value.length() - last));
        String out = plain(r, decoded.toString(), scope);
        if (out.length() != decoded.length()) {
            throw new IllegalStateException("a scrambled string changed length");
        }
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < out.length(); i++) {
            char f = form.charAt(i);
            if (f == '\0') {
                b.append(out.charAt(i));
            } else {
                String hex = String.format(java.util.Locale.ROOT, f == '\2' ? "%04x" : "%04X", (int) out.charAt(i));
                b.append("_x").append(hex).append('_');
            }
        }
        return b.toString();
    }
}

package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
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
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The rule visitor of a worksheet (PLAN.md 3e "Cells"; work item M4-1): every value by its rule in {@code sml.rules}
 * (strings with their {@code _xHHHH_} escapes, {@link SmlVisitor}),
 * except a cell's value ({@code row/c/v}), whose kind the cell's type decides (ECMA-376 Part 1, 18.3.1.4 c and
 * 18.18.11 ST_CellType):
 *
 * <table>
 *   <tr><th>{@code t}</th><th>{@code v} is</th><th>rule</th></tr>
 *   <tr><td>{@code s}</td><td>an index into the shared strings</td><td>{@code KEEP_REF index}: the shared strings
 *       are scrambled in place, every one, so indexes stay valid; an index that names no string is exit 5</td></tr>
 *   <tr><td>{@code n} or absent</td><td>a number</td><td>{@code DATE} in the workbook's serial form when the cell's
 *       format ({@code s}) shows a date or time ({@link WorkbookIndex#dateStyle}); otherwise {@code NUMBER_DATA}
 *       (sign, digit counts, separators, exponent kept)</td></tr>
 *   <tr><td>{@code d}</td><td>an ISO 8601 date</td><td>{@code DATE iso}</td></tr>
 *   <tr><td>{@code b}</td><td>{@code 0} or {@code 1}</td><td>kept when it is one of those</td></tr>
 *   <tr><td>{@code e}</td><td>an error value</td><td>kept when it is one {@link #ERRORS} lists</td></tr>
 *   <tr><td>{@code str}, {@code inlineStr}, anything else</td><td>text</td><td>{@code TEXT}</td></tr>
 * </table>
 * A value that fails its rule's check is scrambled as text, never kept (PLAN.md 2.7). Inline strings ({@code is}) and
 * every other value follow {@code sml.rules}; nothing reads a sheet's, row's or column's visibility (C8).
 */
final class SheetVisitor extends SmlVisitor {
    private static final QName ROW = new QName(WorkbookIndex.X, "row");
    private static final QName C = new QName(WorkbookIndex.X, "c");
    private static final QName V = new QName(WorkbookIndex.X, "v");
    private static final QName T = new QName("", "t");
    private static final QName S = new QName("", "s");

    /**
     * Error values: the seven constants of the formula grammar (ECMA-376 Part 1, 18.17), {@code #GETTING_DATA} (an
     * error value of the binary formats' error table, written while external data loads), and those Excel 365 writes
     * for dynamic arrays, data types and connections ([MS-XLSX], written from memory). An error value not listed is
     * scrambled as text.
     */
    static final Set<String> ERRORS = FormulaRewriter.ERRORS;

    static final Rule SHARED_STRING = new Rule(Kind.KEEP_REF, null, false, null, null, null, null, null,
            Rule.Ref.INDEX, null, List.of("index"));
    static final Rule NUMBER = Rule.of(Kind.NUMBER_DATA);
    static final Rule DATE_1900 = date(DateShift.Form.SERIAL_1900, "serial1900");
    static final Rule DATE_1904 = date(DateShift.Form.SERIAL_1904, "serial1904");
    static final Rule DATE_ISO = date(DateShift.Form.ISO, "iso");
    static final Rule BOOLEAN = new Rule(Kind.KEEP_ENUM, Set.of("0", "1"), false, null, null, null, null, null, null,
            null, List.of("sml.cell-boolean"));
    static final Rule ERROR = new Rule(Kind.KEEP_ENUM, ERRORS, false, null, null, null, null, null, null, null,
            List.of("sml.cell-error"));

    /** A {@code cfvo/@val} of a percent or percentile threshold: a formula, but a number in 0..100 stays in range. */
    static final Rule CFVO_PERCENT = Rule.of(Kind.FORMULA);
    private static final QName CFVO = new QName(WorkbookIndex.X, "cfvo");
    private static final QName VAL = new QName("", "val");
    private static final QName TYPE = new QName("", "type");
    private static final Set<String> PERCENT_TYPES = Set.of("percent", "percentile");
    private static final java.util.regex.Pattern PERCENT_NUMBER = java.util.regex.Pattern.compile(
            "[0-9]{1,3}(?:\\.[0-9]{1,15})?");
    private static final java.math.BigDecimal HUNDRED = java.math.BigDecimal.valueOf(100);

    /**
     * A bound of a date or time validation ({@code dataValidation} of type {@code date} or {@code time},
     * {@code formula1}/{@code formula2}; ECMA-376 Part 1, 18.3.1.32): a formula, but a constant serial is a date and
     * shifted as the workbook's date cells are, so the rule still accepts the dates it accepted (review M4-3-b F2).
     */
    static final Rule VALIDATION_DATE = Rule.of(Kind.FORMULA);
    private static final QName DATA_VALIDATION = new QName(WorkbookIndex.X, "dataValidation");
    private static final QName FORMULA1 = new QName(WorkbookIndex.X, "formula1");
    private static final QName FORMULA2 = new QName(WorkbookIndex.X, "formula2");
    private static final Set<String> DATE_VALIDATIONS = Set.of("date", "time");

    /**
     * The Excel 2010 twins of a threshold and a validation bound (work item H-1c; [MS-XLSX] 5.4 x14:CT_Cfvo,
     * x14:CT_DataValidation, x14:CT_DataValidationFormula): the value is the text of an {@code xm:f} inside
     * {@code x14:cfvo}, {@code x14:formula1} or {@code x14:formula2}, and is handled as its twin's is.
     */
    private static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";
    private static final QName X14_CFVO = new QName(X14, "cfvo");
    private static final QName X14_DATA_VALIDATION = new QName(X14, "dataValidation");
    private static final QName X14_FORMULA1 = new QName(X14, "formula1");
    private static final QName X14_FORMULA2 = new QName(X14, "formula2");
    private static final QName XM_F = new QName("http://schemas.microsoft.com/office/excel/2006/main", "f");
    private boolean x14PercentThreshold;
    private static final java.util.regex.Pattern SERIAL = java.util.regex.Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    private final int partIndex;
    private String validationType;
    private final KeptTokens kept;
    private final docsan.scramble.ScrambleEngine engine;
    private boolean inCell;
    private String type;
    private String style;

    SheetVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                 UnaryOperator<String> relationships, WorkbookIndex book, FormulaRewriter formulas) {
        super(rules, values, kept, policy, relationships, formulas, book);
        this.partIndex = policy.partIndex();
        this.kept = kept;
        this.engine = values.engine();
    }

    /**
     * A shared-string index is kept only when it names a string of the workbook's shared-strings part; one that names
     * none is a corrupt workbook (CONTRACT 1.2: reject, no salvage; review M4-1-a finding 3), exit 5.
     */
    @Override
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (r == SHARED_STRING && !book.sharedString(value)) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.SML_SHARED_STRING_INDEX, partIndex);
        }
        if (r == CFVO_PERCENT && PERCENT_NUMBER.matcher(value).matches()) {
            return percent(value);
        }
        if (r == VALIDATION_DATE && SERIAL.matcher(value).matches()) {
            Rule date = book.dateForm() == DateShift.Form.SERIAL_1904 ? DATE_1904 : DATE_1900;
            return super.rewrite(date, value, scope);
        }
        return super.rewrite(r, value, scope);
    }

    /**
     * A conditional format's threshold of type {@code percent} or {@code percentile} that is a number from 0 to 100
     * (M4-3; ECMA-376 Part 1, 18.3.1.11 cfvo and 18.18.13 ST_CfvoType): scrambled as a number when the result is
     * still within 0 to 100, so the rule stays valid; otherwise kept (only {@code 100} and its decimal forms have no
     * other value of their shape in the range). A value outside the range, or a formula, is a {@code FORMULA}.
     */
    private String percent(String value) throws SanitizeException {
        if (new java.math.BigDecimal(value).compareTo(HUNDRED) > 0) {
            return super.rewrite(CFVO_PERCENT, value, null);
        }
        String out = engine.number(value);
        if (!out.equals(value) && new java.math.BigDecimal(out).compareTo(HUNDRED) <= 0) {
            return out;
        }
        kept.keep(value, Kind.NUMBER_DATA.name());
        return value;
    }

    @Override
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        Rule r = super.attrRule(e, path, a);
        if (r != null && e.name().equals(CFVO) && a.name().equals(VAL)) {
            for (XmlToken.Attr t : e.attributes()) {
                if (t.name().equals(TYPE) && PERCENT_TYPES.contains(t.value())) {
                    return CFVO_PERCENT;
                }
            }
        }
        return r;
    }

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        if (e.name().equals(X14_CFVO)) {
            x14PercentThreshold = false;
            for (XmlToken.Attr a : e.attributes()) {
                if (a.name().equals(TYPE) && PERCENT_TYPES.contains(a.value())) {
                    x14PercentThreshold = true;
                }
            }
        }
        if (e.name().equals(DATA_VALIDATION) || e.name().equals(X14_DATA_VALIDATION)) {
            validationType = null;
            for (XmlToken.Attr a : e.attributes()) {
                if (a.name().equals(TYPE)) {
                    validationType = a.value();
                }
            }
        }
        if (e.name().equals(C) && ROW.equals(path.parent())) {
            inCell = true;
            type = null;
            style = null;
            for (XmlToken.Attr a : e.attributes()) {
                if (a.name().equals(T)) {
                    type = a.value();
                } else if (a.name().equals(S)) {
                    style = a.value();
                }
            }
        }
        super.start(e, path, edit);
    }

    @Override
    public void end(XmlToken.End e, ElementPath path) throws SanitizeException {
        if (e.name().equals(C) && ROW.equals(path.parent())) {
            inCell = false;
        }
        if (e.name().equals(DATA_VALIDATION) || e.name().equals(X14_DATA_VALIDATION)) {
            validationType = null;
        }
        if (e.name().equals(X14_CFVO)) {
            x14PercentThreshold = false;
        }
        super.end(e, path);
    }

    @Override
    protected Rule textRule(ElementPath path) {
        if (inCell && V.equals(path.last()) && C.equals(path.parent())) {
            return cellValue();
        }
        if (validationType != null && DATE_VALIDATIONS.contains(validationType) && DATA_VALIDATION.equals(path.parent())
                && (FORMULA1.equals(path.last()) || FORMULA2.equals(path.last()))) {
            return VALIDATION_DATE;
        }
        if (XM_F.equals(path.last())) {
            if (x14PercentThreshold && X14_CFVO.equals(path.parent())) {
                return CFVO_PERCENT;
            }
            if (validationType != null && DATE_VALIDATIONS.contains(validationType)
                    && (X14_FORMULA1.equals(path.parent()) || X14_FORMULA2.equals(path.parent()))) {
                return VALIDATION_DATE;
            }
        }
        return super.textRule(path);
    }

    /** The rule of the current cell's value. */
    private Rule cellValue() {
        String t = type == null ? "n" : type;
        return switch (t) {
            case "s" -> SHARED_STRING;
            case "n" -> !book.dateStyle(style) ? NUMBER
                    : book.dateForm() == DateShift.Form.SERIAL_1904 ? DATE_1904 : DATE_1900;
            case "d" -> DATE_ISO;
            case "b" -> BOOLEAN;
            case "e" -> ERROR;
            default -> Rule.TEXT;
        };
    }

    private static Rule date(DateShift.Form form, String arg) {
        return new Rule(Kind.DATE, null, false, null, null, null, form, null, null, null, List.of(arg));
    }
}

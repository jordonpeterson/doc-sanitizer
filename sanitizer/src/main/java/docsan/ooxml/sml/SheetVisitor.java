package docsan.ooxml.sml;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.leak.KeptTokens;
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
    static final Set<String> ERRORS = Set.of("#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A",
            "#GETTING_DATA", "#SPILL!", "#CALC!", "#FIELD!", "#BLOCKED!", "#UNKNOWN!", "#CONNECT!", "#BUSY!");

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

    private final WorkbookIndex book;
    private final int partIndex;
    private boolean inCell;
    private String type;
    private String style;

    SheetVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                 UnaryOperator<String> relationships, WorkbookIndex book) {
        super(rules, values, kept, policy, relationships);
        this.book = book;
        this.partIndex = policy.partIndex();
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
        return super.rewrite(r, value, scope);
    }

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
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
        super.end(e, path);
    }

    @Override
    protected Rule textRule(ElementPath path) {
        if (inCell && V.equals(path.last()) && C.equals(path.parent())) {
            return cellValue();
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

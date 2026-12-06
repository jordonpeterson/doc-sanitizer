package docsan.ooxml.sml;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.opc.ContentTypes;
import docsan.opc.OpcPackage;
import docsan.opc.PackagePlan;
import docsan.opc.PartName;
import docsan.opc.Relationships;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.ValueRewriter;
import docsan.scramble.DateShift;
import docsan.core.Blob;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The rule visitor of the parts that hold copies of a workbook's values (PLAN.md 3e "Caches"; work item M4-4): pivot
 * cache definitions, pivot cache records and external links. Every value follows {@code sml.rules} through
 * {@link SmlVisitor}, so a copy is scrambled by the same engine as the value it copies and stays equal to it (F7):
 * a cache's field names and string items as text, like the header and data cells they were read from; its source sheet
 * through {@link WorkbookIndex#sheetName}; its source name (a defined name or table) as a formula. What the item's
 * type decides, as {@link SheetVisitor} decides it for a cell:
 * <ul>
 *   <li>a number item ({@code n/@v}) of a cache field whose number format ({@code cacheField/@numFmtId}) shows a date
 *       or time is a serial date in the workbook's date system, shifted as the date cells are; any other number item
 *       is a number ({@code NUMBER_DATA}, as in {@code sml.rules}). In the records part an item's field is its
 *       position in the record ({@code r}), and the field's format is read from the definition whose relationship
 *       points at the records part (ECMA-376 Part 1, 18.10.1.67 r);</li>
 *   <li>a field's bounds ({@code sharedItems/@minValue}, {@code @maxValue}) of a field that is not a date field are
 *       the least and greatest of the field's number items as they are written (the scramble keeps digit counts but
 *       not order), read from the definition's shared items and, by position, from its records part; with no number
 *       item to read (a calculated field) the two bounds are scrambled and put in order. A date field's bounds are shifted with its dates, which keeps
 *       their order;</li>
 *   <li>a date item ({@code d/@v}) and a date field's bounds at midnight (the form Excel caches a whole-day serial
 *       in) move by whole days, as the serial they copy does;</li>
 *   <li>an error item ({@code e/@v}) is kept when it is an error value a cell keeps ({@link SheetVisitor#ERRORS}),
 *       otherwise scrambled as text;</li>
 *   <li>an external workbook's cached cell ({@code sheetDataSet//cell/v}, 18.14.1) by its type ({@code t}): a number
 *       ({@code n} or absent) {@code NUMBER_DATA}, a boolean kept when {@code 0} or {@code 1}, an error as above, an
 *       ISO date shifted, anything else ({@code str}) text. The cells carry no format, so a serial date there is
 *       scrambled as a number.</li>
 * </ul>
 * Shared items, records and external cells are never read for visibility or use: an item no record refers to is
 * scrambled like any other (C8).
 */
final class CacheVisitor extends SmlVisitor {
    /** Which part the visitor reads. */
    enum Form { DEFINITION, RECORDS, EXTERNAL_LINK }

    static final String DEFINITION_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"
            + ".pivotcachedefinition+xml";
    static final String RECORDS_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"
            + ".pivotcacherecords+xml";
    static final String EXTERNAL_LINK_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"
            + ".externallink+xml";

    private static final QName CACHE_FIELDS = x("cacheFields");
    private static final QName CACHE_FIELD = x("cacheField");
    private static final QName PIVOT_CACHE_DEFINITION = x("pivotCacheDefinition");
    private static final QName PIVOT_CACHE_RECORDS = x("pivotCacheRecords");
    private static final QName R = x("r");
    private static final QName N = x("n");
    private static final QName E = x("e");
    private static final QName CELL = x("cell");
    private static final QName V_ELEMENT = x("v");
    private static final QName SHEET_DATA_SET = x("sheetDataSet");
    private static final QName V = new QName("", "v");
    private static final QName T = new QName("", "t");
    private static final QName NUM_FMT_ID = new QName("", "numFmtId");
    private static final QName SHARED_ITEMS = x("sharedItems");
    private static final QName MIN_VALUE = new QName("", "minValue");
    private static final QName MAX_VALUE = new QName("", "maxValue");
    /** A field's lower and upper bound: numbers, but the least and greatest of the field's items as written. */
    static final Rule MIN = Rule.of(docsan.rules.Kind.NUMBER_DATA);
    static final Rule MAX = Rule.of(docsan.rules.Kind.NUMBER_DATA);

    private final Form form;
    /** Records: whether the field at each position holds dates (read from the definition); empty when unknown. */
    private final List<Boolean> recordDates;
    /** Definition: whether the cache field being read holds dates. */
    private boolean fieldDates;
    /** Definition: the position of the cache field being read; -1 outside one. */
    private int field = -1;
    /** Definition: the distinct number items of each field, by position (its shared items and its records'). */
    private final List<java.util.Set<String>> fieldNumbers;
    /** Definition: the bounds the current {@code sharedItems} has, as the input writes them. */
    private List<String> rawBounds = List.of();
    /** Definition: the least and greatest item of each field as written, once worked out. */
    private final java.util.Map<Integer, String[]> bounds = new java.util.HashMap<>();
    /** Records: the position of the next item in the current record. */
    private int position;
    /** External link: the type of the cached cell being read; null outside a cell. */
    private String cellType;
    private boolean inCell;

    CacheVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                 UnaryOperator<String> relationships, FormulaRewriter formulas, WorkbookIndex book, Form form,
                 List<Boolean> recordDates, List<java.util.Set<String>> fieldNumbers) {
        super(rules, values, kept, policy, relationships, formulas, book);
        this.form = form;
        this.recordDates = recordDates == null ? List.of() : List.copyOf(recordDates);
        this.fieldNumbers = fieldNumbers == null ? List.of() : fieldNumbers;
    }

    /** The form of the part of content type {@code mediaType}, or null when it is none of the three. */
    static Form formOf(String mediaType) {
        return switch (mediaType) {
            case DEFINITION_TYPE -> Form.DEFINITION;
            case RECORDS_TYPE -> Form.RECORDS;
            case EXTERNAL_LINK_TYPE -> Form.EXTERNAL_LINK;
            default -> null;
        };
    }

    @Override
    public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
        switch (form) {
            case DEFINITION -> {
                if (path.depth() == 3 && e.name().equals(CACHE_FIELD) && CACHE_FIELDS.equals(path.parent())
                        && PIVOT_CACHE_DEFINITION.equals(path.get(0))) {
                    fieldDates = book.dateFormat(attr(e, NUM_FMT_ID));
                    field++;
                }
                if (e.name().equals(SHARED_ITEMS) && CACHE_FIELD.equals(path.parent())) {
                    rawBounds = new java.util.ArrayList<>();
                    for (String v : new String[] {attr(e, MIN_VALUE), attr(e, MAX_VALUE)}) {
                        if (v != null) {
                            rawBounds.add(v);
                        }
                    }
                }
            }
            case RECORDS -> {
                if (path.depth() == 2 && e.name().equals(R) && PIVOT_CACHE_RECORDS.equals(path.get(0))) {
                    position = 0;
                }
            }
            case EXTERNAL_LINK -> {
                if (e.name().equals(CELL) && inDataSet(path)) {
                    inCell = true;
                    cellType = attr(e, T);
                }
            }
        }
        super.start(e, path, edit);
        if (form == Form.RECORDS && path.depth() == 3 && R.equals(path.parent())
                && PIVOT_CACHE_RECORDS.equals(path.get(0))) {
            position++;
        }
    }

    @Override
    public void end(XmlToken.End e, ElementPath path) throws SanitizeException {
        if (form == Form.DEFINITION && e.name().equals(CACHE_FIELD) && CACHE_FIELDS.equals(path.parent())) {
            fieldDates = false;
        }
        if (form == Form.EXTERNAL_LINK && e.name().equals(CELL) && inDataSet(path)) {
            inCell = false;
            cellType = null;
        }
        super.end(e, path);
    }

    @Override
    protected Rule attrRule(XmlToken.Start e, ElementPath path, XmlToken.Attr a) {
        Rule r = super.attrRule(e, path, a);
        if (r != null && form == Form.DEFINITION && fieldDates && e.name().equals(SHARED_ITEMS)
                && CACHE_FIELD.equals(path.parent()) && (a.name().equals(MIN_VALUE) || a.name().equals(MAX_VALUE))) {
            return serialDate();   // a date field's bounds as serials: shifted as its items, which keeps their order
        }
        if (r != null && form == Form.DEFINITION && !fieldDates && e.name().equals(SHARED_ITEMS)
                && CACHE_FIELD.equals(path.parent()) && field >= 0) {
            if (a.name().equals(MIN_VALUE)) {
                return MIN;
            }
            if (a.name().equals(MAX_VALUE)) {
                return MAX;
            }
        }
        if (r == null || !a.name().equals(V)) {
            return r;
        }
        if (e.name().equals(E)) {
            return SheetVisitor.ERROR;
        }
        if (e.name().equals(N) && dates(path)) {
            return serialDate();
        }
        return r;
    }

    /** The rule of a serial date in the workbook's date system. */
    private Rule serialDate() {
        return book.dateForm() == DateShift.Form.SERIAL_1904 ? SheetVisitor.DATE_1904 : SheetVisitor.DATE_1900;
    }

    /** Whether the number item {@code path} ends with stands for a date: its field's format shows one. */
    private boolean dates(ElementPath path) {
        return switch (form) {
            case DEFINITION -> fieldDates;
            case RECORDS -> path.depth() == 3 && R.equals(path.parent()) && position < recordDates.size()
                    && recordDates.get(position);
            case EXTERNAL_LINK -> false;
        };
    }

    /** An ISO date at midnight: the form Excel caches a date cell's whole-day serial in. */
    private static final java.util.regex.Pattern MIDNIGHT = java.util.regex.Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}T00:00(?::00)?");

    /**
     * A field's bound: the least or greatest of the field's number items as they are written. An ISO date at
     * midnight ({@code d/@v}, {@code minDate}, {@code maxDate}: Excel writes a date cell's whole-day serial so) moves
     * by whole days, as the serial it copies does (a value with a time part moves by days and seconds, as a serial
     * with a fraction does), so the cache still holds the dates of its source cells.
     */
    @Override
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (r.kind() == docsan.rules.Kind.DATE && r.form() == DateShift.Form.ISO
                && MIDNIGHT.matcher(value).matches()) {
            String day = super.rewrite(r, value.substring(0, 10), scope);
            return day.length() == 10 ? day + value.substring(10) : super.rewrite(r, value, scope);
        }
        if (r != MIN && r != MAX) {
            return super.rewrite(r, value, scope);
        }
        String[] b = bounds.get(field);
        if (b == null) {
            b = new String[2];
            java.math.BigDecimal least = null;
            java.math.BigDecimal greatest = null;
            // the field's items; a field with none (a calculated field, review M4-4-b) its two bounds, so the
            // scrambled pair is put in order rather than drawn apart
            java.util.Collection<String> items = field < fieldNumbers.size() && !fieldNumbers.get(field).isEmpty()
                    ? fieldNumbers.get(field) : rawBounds;
            for (String item : items) {
                String out = super.rewrite(SheetVisitor.NUMBER, item, scope);
                java.math.BigDecimal d;
                try {
                    d = new java.math.BigDecimal(out);
                } catch (NumberFormatException x) {
                    continue;   // an item that is no number was scrambled as text
                }
                if (least == null || d.compareTo(least) < 0) {
                    least = d;
                    b[0] = out;
                }
                if (greatest == null || d.compareTo(greatest) > 0) {
                    greatest = d;
                    b[1] = out;
                }
            }
            bounds.put(field, b);
        }
        String best = r == MIN ? b[0] : b[1];
        return best != null ? best : super.rewrite(SheetVisitor.NUMBER, value, scope);
    }

    @Override
    protected Rule textRule(ElementPath path) {
        if (form == Form.EXTERNAL_LINK && inCell && V_ELEMENT.equals(path.last()) && CELL.equals(path.parent())) {
            String t = cellType == null ? "n" : cellType;
            return switch (t) {
                case "n" -> SheetVisitor.NUMBER;
                case "b" -> SheetVisitor.BOOLEAN;
                case "e" -> SheetVisitor.ERROR;
                case "d" -> SheetVisitor.DATE_ISO;
                default -> Rule.TEXT;
            };
        }
        return super.textRule(path);
    }

    private static boolean inDataSet(ElementPath path) {
        for (int i = 0; i < path.depth(); i++) {
            if (SHEET_DATA_SET.equals(path.get(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether each field of the records part {@code records} holds dates, by position: the cache fields of the
     * definition whose relationship points at it, each by its number format ({@link WorkbookIndex#dateFormat}).
     * Empty when no definition of the package points at it.
     */
    static List<Boolean> recordDates(PackagePlan plan, PartName records, WorkbookIndex book, Budget budget)
            throws SanitizeException, IOException {
        OpcPackage.Member target = plan.pkg().part(records);
        if (target == null) {
            return List.of();
        }
        for (OpcPackage.Member m : plan.pkg().members()) {
            if (m.kind() != OpcPackage.Kind.PART || !ContentTypes.mediaType(m.contentType()).equals(DEFINITION_TYPE)) {
                continue;
            }
            Relationships rels = plan.pkg().relationshipsOf(m.name());
            if (rels == null) {
                continue;
            }
            for (Relationships.Relationship r : rels.list()) {
                OpcPackage.Member t = r.external() ? null : plan.pkg().target(r.resolved());
                if (t != null && t.index() == target.index()) {
                    Blob b = plan.read(m);
                    return b == null ? List.of() : fieldDates(b.bytes(), book, budget);
                }
            }
        }
        return List.of();
    }

    /**
     * The number items ({@code n/@v}) of each cache field of the definition part {@code definition}, by position: the
     * field's shared items, then the items at its position in every record of the records part the definition's
     * relationship points at (when there is one).
     */
    static List<java.util.Set<String>> fieldNumbers(PackagePlan plan, PartName definition, Budget budget)
            throws SanitizeException, IOException {
        OpcPackage.Member def = plan.pkg().part(definition);
        Blob b = def == null ? null : plan.read(def);
        if (b == null) {
            return List.of();
        }
        List<java.util.Set<String>> out = new ArrayList<>();
        List<Integer> inRecords = new ArrayList<>();   // record item position to cache field position
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(b.bytes()), budget);
        ElementPath path = c.path();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s) || !PIVOT_CACHE_DEFINITION.equals(path.get(0))) {
                continue;
            }
            if (path.depth() == 3 && s.name().equals(CACHE_FIELD) && CACHE_FIELDS.equals(path.parent())) {
                if (databaseField(s)) {
                    inRecords.add(out.size());
                }
                out.add(new java.util.LinkedHashSet<>());
            } else if (path.depth() == 5 && s.name().equals(N) && SHARED_ITEMS.equals(path.parent())
                    && CACHE_FIELD.equals(path.get(2)) && !out.isEmpty()) {
                String v = attr(s, V);
                if (v != null) {
                    out.get(out.size() - 1).add(v);
                }
            }
        }
        Relationships rels = plan.pkg().relationshipsOf(definition);
        for (Relationships.Relationship r : rels == null ? List.<Relationships.Relationship>of() : rels.list()) {
            OpcPackage.Member t = r.external() ? null : plan.pkg().target(r.resolved());
            if (t == null || !ContentTypes.mediaType(t.contentType()).equals(RECORDS_TYPE)) {
                continue;
            }
            Blob rb = plan.read(t);
            if (rb == null) {
                break;
            }
            XmlScanner.Cursor rc = XmlScanner.cursor(XmlScanner.decode(rb.bytes()), budget);
            ElementPath rp = rc.path();
            int position = 0;
            for (XmlToken tok; (tok = rc.next()) != null; ) {
                if (!(tok instanceof XmlToken.Start s) || !PIVOT_CACHE_RECORDS.equals(rp.get(0))) {
                    continue;
                }
                if (rp.depth() == 2 && s.name().equals(R)) {
                    position = 0;
                } else if (rp.depth() == 3 && R.equals(rp.parent())) {
                    String v = attr(s, V);
                    if (s.name().equals(N) && v != null && position < inRecords.size()) {
                        out.get(inRecords.get(position)).add(v);
                    }
                    position++;
                }
            }
            break;
        }
        return out;
    }

    /**
     * Whether each item position of a record holds dates: the definition's cache fields in order, each by its
     * format, leaving out the fields that are not database fields ({@code databaseField="0"}: calculated and
     * grouping fields, which have no item in a record; ECMA-376 Part 1, 18.10.1.3 cacheField).
     */
    private static List<Boolean> fieldDates(byte[] part, WorkbookIndex book, Budget budget) throws SanitizeException {
        List<Boolean> out = new ArrayList<>();
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s && path.depth() == 3 && s.name().equals(CACHE_FIELD)
                    && CACHE_FIELDS.equals(path.parent()) && PIVOT_CACHE_DEFINITION.equals(path.get(0))
                    && databaseField(s)) {
                out.add(book.dateFormat(attr(s, NUM_FMT_ID)));
            }
        }
        return out;
    }

    private static final QName DATABASE_FIELD = new QName("", "databaseField");

    /** Whether a cache field has an item in each record (its {@code databaseField} is absent or true). */
    private static boolean databaseField(XmlToken.Start cacheField) {
        String v = attr(cacheField, DATABASE_FIELD);
        return v == null || v.equals("1") || v.equals("true");
    }

    private static String attr(XmlToken.Start s, QName name) {
        for (XmlToken.Attr a : s.attributes()) {
            if (a.name().equals(name)) {
                return a.value();
            }
        }
        return null;
    }

    private static QName x(String local) {
        return new QName(WorkbookIndex.X, local);
    }
}

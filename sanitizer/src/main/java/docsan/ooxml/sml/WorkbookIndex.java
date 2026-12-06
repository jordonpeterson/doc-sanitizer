package docsan.ooxml.sml;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.opc.ContentTypes;
import docsan.opc.OpcPackage;
import docsan.opc.PackagePlan;
import docsan.ooxml.sml.formula.Shapes;
import docsan.rules.Keep;
import docsan.rules.ValueRewriter;
import docsan.scramble.DateShift;
import docsan.text.Uni;
import docsan.xml.ElementPath;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What every part of a workbook needs to know before any of them is rewritten (PLAN.md 3e "Pre-pass"; work item
 * M4-1), one per package, read from the input bytes of the workbook part and of the styles and shared-strings parts
 * its relationships name ({@link PackagePlan#read}; review M4-1-a finding 4: another styles part of the package is no
 * concern of the workbook's):
 *
 * <ul>
 *   <li>the sheets, in workbook order, with their state ({@code visible}, {@code hidden}, {@code veryHidden}), which
 *       nothing consults: hidden sheets are rewritten like any other (C8);</li>
 *   <li>the date system ({@code workbookPr/@date1904}, ECMA-376 Part 1, 18.2.28): serial dates count from 1900 or
 *       from 1904;</li>
 *   <li>for each cell format ({@code cellXfs/xf}, the index a cell's {@code s} names) whether its number format shows a
 *       date or a time ({@link NumberFormats});</li>
 *   <li>the workbook's cell styles and custom table styles ({@link StyleNames});</li>
 *   <li>the defined names and the sheet each is local to, for formulas (M4-2);</li>
 *   <li>the number of shared strings, so a cell's shared-string index can be checked (review M4-1-a finding 3);</li>
 *   <li>the tables of every table part of the package, in package order, with their column names (M4-3), so table
 *       names are drawn before any part uses them and structured references match their tables without regard to
 *       case ({@link #tableName}, {@link #columnName}).</li>
 * </ul>
 *
 * <p><b>Sheet names.</b> Each sheet's name is drawn here, in workbook order, as a {@code NAME sheet}
 * ({@link ValueRewriter#name}), so the draw does not depend on which part is rewritten first, and every later use of
 * the name ({@code sheet/@name}, and the {@code NAME sheet} rules of pivot sources, consolidations and external sheets)
 * meets the memo. Excel compares sheet names without regard to case; {@link #sheetName} gives a reference written in
 * another case the defining name's output in the reference's case, which is what formulas need (M4-2).
 *
 * <p>Without a reader (a plan made outside the package handler) nothing is known: no sheets, the 1900 system, no
 * date formats.
 */
public final class WorkbookIndex {
    static final String X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    /** Workbook main parts (ECMA-376 Part 1, 12.3.23; [MS-XLSX] for the macro-enabled forms). */
    static final Set<String> WORKBOOK_TYPES = Set.of(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml",
            "application/vnd.ms-excel.sheet.macroenabled.main+xml",
            "application/vnd.ms-excel.template.macroenabled.main+xml");
    static final String STYLES_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml";
    static final String STRINGS_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedstrings+xml";
    /** Table parts (ECMA-376 Part 1, 12.3.21), as {@code ContentTypes.mediaType} gives the type. */
    static final String TABLE_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.table+xml";
    private static final QName TABLE = x("table");
    private static final QName TABLE_COLUMNS = x("tableColumns");
    private static final QName TABLE_COLUMN = x("tableColumn");
    private static final QName DISPLAY_NAME = new QName("", "displayName");
    private static final QName SST = x("sst");
    private static final QName SI = x("si");
    private static final String TRANSITIONAL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String STRICT = "http://purl.oclc.org/ooxml/officeDocument/relationships/";

    private static final QName WORKBOOK = x("workbook");
    private static final QName SHEETS = x("sheets");
    private static final QName SHEET = x("sheet");
    private static final QName WORKBOOK_PR = x("workbookPr");
    private static final QName DEFINED_NAMES = x("definedNames");
    private static final QName DEFINED_NAME = x("definedName");
    private static final QName STYLE_SHEET = x("styleSheet");
    private static final QName NUM_FMTS = x("numFmts");
    private static final QName NUM_FMT = x("numFmt");
    private static final QName CELL_XFS = x("cellXfs");
    private static final QName XF = x("xf");
    private static final QName CELL_STYLES = x("cellStyles");
    private static final QName CELL_STYLE = x("cellStyle");
    private static final QName TABLE_STYLES = x("tableStyles");
    private static final QName TABLE_STYLE = x("tableStyle");
    private static final QName NAME = new QName("", "name");
    private static final QName STATE = new QName("", "state");
    private static final QName SHEET_ID = new QName("", "sheetId");
    private static final QName RID = new QName(R, "id");
    private static final QName DATE1904 = new QName("", "date1904");
    private static final QName LOCAL_SHEET = new QName("", "localSheetId");
    private static final QName NUM_FMT_ID = new QName("", "numFmtId");
    private static final QName FORMAT_CODE = new QName("", "formatCode");
    private static final QName BUILTIN_ID = new QName("", "builtinId");
    private static final QName I_LEVEL = new QName("", "iLevel");
    /** xsd:boolean true values (XML Schema Part 2, 3.2.2). */
    private static final Set<String> TRUE = Set.of("true", "1");

    /** A sheet of the workbook: its name, state ("visible" when absent), sheet id and relationship id as written. */
    public record Sheet(String name, String state, String sheetId, String relationshipId) {
    }

    /**
     * A table (M4-3): its name and display name (formulas use the display name; Excel keeps the two equal) and its
     * column names, as the table part writes them.
     */
    public record Table(String name, String displayName, List<String> columns) {
    }

    /** A defined name: its name and the index of the sheet it is local to (null: the whole workbook). */
    public record DefinedName(String name, Long localSheetId) {
    }

    private final List<Sheet> sheets = new ArrayList<>();
    private final List<DefinedName> definedNames = new ArrayList<>();
    private final List<Table> tables = new ArrayList<>();
    /** normalized table name (either name of a table) to the name as a table part writes it */
    private final Map<String, String> tablesByNorm = new HashMap<>();
    /** normalized table name to its normalized column names to the column name as the table part writes it */
    private final Map<String, Map<String, String>> columnsByTable = new HashMap<>();
    /** normalized column name to the first column name of any table that has it */
    private final Map<String, String> columnsByNorm = new HashMap<>();
    /** normalized sheet name (NFC, lower case) to the name as the workbook defines it */
    private final Map<String, String> sheetsByNorm = new HashMap<>();
    private final List<Boolean> dateFormats = new ArrayList<>();
    /** The custom number formats of the styles part: id to format code (M4-4: pivot cache fields name them by id). */
    private final Map<Long, String> formatCodes = new HashMap<>();
    private final StyleNames styles = new StyleNames();
    private boolean date1904;
    /** The number of shared strings ({@code sst/si}); null when unknown (no part could be read). */
    private Long sharedStrings;
    private boolean loaded;
    private ValueRewriter values;

    /** The index of {@code plan}'s package, loaded once, with its sheet names drawn through {@code values}. */
    public static WorkbookIndex of(PackagePlan plan, HandlerContext ctx, ValueRewriter values)
            throws SanitizeException, IOException {
        WorkbookIndex w = plan.shared(WorkbookIndex.class, WorkbookIndex::new);
        w.load(plan, ctx.budget(), values);
        return w;
    }

    void load(PackagePlan plan, Budget budget, ValueRewriter values) throws SanitizeException, IOException {
        if (loaded) {
            return;
        }
        loaded = true;
        Map<Long, String> codes = new HashMap<>();
        List<Long> xfFormats = new ArrayList<>();
        OpcPackage.Member book = null;
        for (OpcPackage.Member m : plan.pkg().members()) {
            if (m.kind() == OpcPackage.Kind.PART && !plan.removed(m.index())
                    && WORKBOOK_TYPES.contains(ContentTypes.mediaType(m.contentType()))) {
                book = m;
                break;
            }
        }
        Blob b = book == null ? null : plan.read(book);
        if (b != null) {
            workbook(b.bytes(), budget);
            // review M4-1-a finding 4: only the styles and shared-strings parts the workbook's own relationships name
            OpcPackage.Member styles = related(plan, book, "styles", STYLES_TYPE);
            Blob st = styles == null ? null : plan.read(styles);
            if (st != null) {
                styles(st.bytes(), budget, codes, xfFormats);
            }
            OpcPackage.Member strings = related(plan, book, "sharedStrings", STRINGS_TYPE);
            Blob ss = strings == null ? null : plan.read(strings);
            sharedStrings = ss == null ? 0L : sharedStrings(ss.bytes(), budget);
        }
        // M4-3: the tables, in package order, so their names are drawn before any formula or table part uses them
        for (OpcPackage.Member m : plan.pkg().members()) {
            if (m.kind() == OpcPackage.Kind.PART && !plan.removed(m.index())
                    && ContentTypes.mediaType(m.contentType()).equals(TABLE_TYPE)) {
                Blob t = plan.read(m);
                if (t != null) {
                    table(t.bytes(), budget);
                }
            }
        }
        formatCodes.putAll(codes);
        for (Long id : xfFormats) {
            dateFormats.add(id != null && (NumberFormats.builtInDate(id)
                    || codes.containsKey(id) && NumberFormats.dateCode(codes.get(id))));
        }
        draw(values);
    }

    /**
     * Draws every sheet's name through {@code values}, in workbook order, then every table's names in package order
     * (M4-3), so the draws do not depend on part order.
     */
    void draw(ValueRewriter values) {
        this.values = values;
        for (Sheet s : sheets) {
            sheet(s.name());
        }
        for (Table t : tables) {
            tableName(t.name());
            tableName(t.displayName());
        }
    }

    /**
     * A sheet name's output as a {@code NAME sheet}, drawn so it takes no shape its original did not have
     * ({@link Shapes#keeps}, M4-2): an unquoted reference {@code Name!A1} stays readable.
     */
    private String sheet(String name) {
        return values.name(SmlParts.SHEET_SCOPE, name, Shapes.keeps(name));
    }

    /**
     * The first part of content type {@code type} that a relationship of the workbook {@code book} of type
     * {@code kind} (transitional or strict, ECMA-376 Part 1, 12.3) points at, and that stays in the output; or null.
     */
    private static OpcPackage.Member related(PackagePlan plan, OpcPackage.Member book, String kind, String type) {
        docsan.opc.Relationships rels = plan.pkg().relationshipsOf(book.name());
        if (rels == null) {
            return null;
        }
        for (docsan.opc.Relationships.Relationship r : rels.list()) {
            if (r.external() || !(r.type().equals(TRANSITIONAL + kind) || r.type().equals(STRICT + kind))) {
                continue;
            }
            OpcPackage.Member m = plan.pkg().target(r.resolved());
            if (m != null && !plan.removed(m.index()) && ContentTypes.mediaType(m.contentType()).equals(type)) {
                return m;
            }
        }
        return null;
    }

    /** The number of strings ({@code sst/si}) of a shared-strings part. */
    static long sharedStrings(byte[] part, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        long n = 0;
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s && s.name().equals(SI) && path.depth() == 2 && SST.equals(path.get(0))) {
                n++;
            }
        }
        return n;
    }

    /** Reads the workbook part: sheets, date system, defined names. */
    void workbook(byte[] part, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s) || path.depth() < 2 || !WORKBOOK.equals(path.get(0))) {
                continue;
            }
            if (s.name().equals(SHEET) && SHEETS.equals(path.parent()) && path.depth() == 3) {
                String name = attr(s, NAME);
                if (name != null) {
                    String state = attr(s, STATE);
                    sheets.add(new Sheet(name, state == null ? "visible" : state, attr(s, SHEET_ID), attr(s, RID)));
                    sheetsByNorm.putIfAbsent(Uni.norm(name), name);
                }
            } else if (s.name().equals(WORKBOOK_PR) && path.depth() == 2) {
                String v = attr(s, DATE1904);
                date1904 = v != null && TRUE.contains(v.strip());
            } else if (s.name().equals(DEFINED_NAME) && DEFINED_NAMES.equals(path.parent()) && path.depth() == 3) {
                String name = attr(s, NAME);
                if (name != null) {
                    definedNames.add(new DefinedName(name, index(attr(s, LOCAL_SHEET))));
                }
            }
        }
    }

    /** Reads a table part (M4-3): the table's two names and its column names. */
    void table(byte[] part, Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        String name = null;
        String display = null;
        List<String> columns = new ArrayList<>();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s) || !TABLE.equals(path.get(0))) {
                continue;
            }
            if (path.depth() == 1 && s.name().equals(TABLE)) {
                name = attr(s, NAME);
                display = attr(s, DISPLAY_NAME);
            } else if (path.depth() == 3 && s.name().equals(TABLE_COLUMN) && TABLE_COLUMNS.equals(path.parent())) {
                String col = attr(s, NAME);
                if (col != null) {
                    columns.add(col);
                }
            }
        }
        if (name == null && display == null) {
            return;
        }
        Table table = new Table(name == null ? display : name, display == null ? name : display, List.copyOf(columns));
        tables.add(table);
        Map<String, String> cols = new HashMap<>();
        for (String col : columns) {
            cols.putIfAbsent(Uni.norm(col), col);
            columnsByNorm.putIfAbsent(Uni.norm(col), col);
        }
        for (String n : List.of(table.name(), table.displayName())) {
            tablesByNorm.putIfAbsent(Uni.norm(n), n);
            columnsByTable.putIfAbsent(Uni.norm(n), cols);
        }
    }

    /** Reads the styles part: custom number formats, the format of each cell format, cell and table styles. */
    void styles(byte[] part, Budget budget, Map<Long, String> codes, List<Long> xfFormats) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s) || path.depth() != 3 || !STYLE_SHEET.equals(path.get(0))) {
                continue;
            }
            QName parent = path.parent();
            if (s.name().equals(NUM_FMT) && NUM_FMTS.equals(parent)) {
                Long id = index(attr(s, NUM_FMT_ID));
                String code = attr(s, FORMAT_CODE);
                if (id != null && code != null) {
                    codes.putIfAbsent(id, code);
                }
            } else if (s.name().equals(XF) && CELL_XFS.equals(parent)) {
                xfFormats.add(index(attr(s, NUM_FMT_ID) == null ? "0" : attr(s, NUM_FMT_ID)));
            } else if (s.name().equals(CELL_STYLE) && CELL_STYLES.equals(parent)) {
                styles.cellStyle(attr(s, NAME), index(attr(s, BUILTIN_ID)), index(attr(s, I_LEVEL)));
            } else if (s.name().equals(TABLE_STYLE) && TABLE_STYLES.equals(parent)) {
                styles.tableStyle(attr(s, NAME));
            }
        }
    }

    // ---- what the parts ask -----------------------------------------------------------------------------------------

    /** The sheets in workbook order. */
    public List<Sheet> sheets() {
        return List.copyOf(sheets);
    }

    /** The defined names in workbook order (for M4-2). */
    public List<DefinedName> definedNames() {
        return List.copyOf(definedNames);
    }

    /** The tables in package order (M4-3). */
    public List<Table> tables() {
        return List.copyOf(tables);
    }

    /**
     * The output of a table name, where a table part defines it or a formula uses it (M4-3): a {@code NAME table}
     * drawn so it keeps its shape class ({@link Shapes#keeps}); a name that differs from a table's name only in case
     * (Excel compares table names without regard to case) gets that name's output in its own case, as
     * {@link #sheetName} does for sheets.
     */
    public String tableName(String asWritten) {
        String defined = tablesByNorm.get(Uni.norm(asWritten));
        if (defined == null || defined.equals(asWritten)) {
            return table(asWritten);
        }
        String recased = recase(asWritten, defined, table(defined));
        return recased != null ? recased : table(asWritten);
    }

    /** Whether a table of the workbook has the name {@code name}, compared without regard to case (M4-3). */
    public boolean isTable(String name) {
        return tablesByNorm.containsKey(Uni.norm(name));
    }

    private String table(String name) {
        return values.name(docsan.ooxml.sml.formula.FormulaRewriter.TABLE_SCOPE, name, Shapes.keeps(name));
    }

    /**
     * The output of a column name as a structured reference writes it (escapes removed), for the table
     * {@code table} names (null: the reference names no table, so any table's column). A column name is text,
     * scrambled as the table part's column name and the header cell are; a name that differs from a defined column
     * only in case (Excel compares them without regard to case) gets that column's output in its own case.
     */
    public String columnName(String table, String asWritten) {
        Map<String, String> cols = table == null ? null : columnsByTable.get(Uni.norm(table));
        String defined = (cols != null ? cols : columnsByNorm).get(Uni.norm(asWritten));
        if (defined == null || defined.equals(asWritten)) {
            return values.engine().text(asWritten);
        }
        String recased = recase(asWritten, defined, values.engine().text(defined));
        return recased != null ? recased : values.engine().text(asWritten);
    }

    /** The workbook's date system: the form its serial dates take. */
    public DateShift.Form dateForm() {
        return date1904 ? DateShift.Form.SERIAL_1904 : DateShift.Form.SERIAL_1900;
    }

    /**
     * Whether cell format {@code s} (a cell's {@code s} attribute as written; null or absent is format 0) shows a date
     * or a time. A value that is not a canonical index, or names no cell format, is not a date.
     */
    public boolean dateStyle(String s) {
        Long i = index(s == null ? "0" : s);
        return i != null && i < dateFormats.size() && dateFormats.get((int) (long) i);
    }

    /**
     * Whether number format {@code numFmtId} (as written: a pivot cache field's {@code numFmtId}, M4-4) shows a date
     * or a time: a built-in date format, or a custom format of the styles part whose code does. A value that is not a
     * canonical index is not a date.
     */
    public boolean dateFormat(String numFmtId) {
        Long id = numFmtId == null ? null : index(numFmtId);
        return id != null && (NumberFormats.builtInDate(id)
                || formatCodes.containsKey(id) && NumberFormats.dateCode(formatCodes.get(id)));
    }

    /**
     * Whether {@code v}, a shared-string cell's value, names a string of the workbook: a canonical non-negative integer
     * below the number of shared strings. True for any canonical index when the count is unknown (no reader).
     */
    public boolean sharedString(String v) {
        Long i = v == null || v.startsWith("+") ? null : index(v);
        return i != null && (sharedStrings == null || i < sharedStrings);
    }

    /** The cell and table style names of the workbook. */
    StyleNames styleNames() {
        return styles;
    }

    /**
     * The output of a sheet name as a reference writes it (for M4-2's formulas). A name the workbook defines maps as
     * its definition did. A name that differs from a defined one only in case (Excel compares sheet names without
     * regard to case) gets the definition's output written in the reference's case, letter by letter, when that keeps
     * every character's class; otherwise, and for a name the workbook does not define (a sheet of another workbook),
     * it is scrambled as a {@code NAME sheet} of its own.
     */
    public String sheetName(String asWritten) {
        String defined = sheetsByNorm.get(Uni.norm(asWritten));
        if (defined == null || defined.equals(asWritten)) {
            return sheet(asWritten);
        }
        String out = sheet(defined);
        String recased = recase(asWritten, defined, out);
        return recased != null ? recased : sheet(asWritten);
    }

    /**
     * {@code out} (the output of {@code defined}) with the case of {@code written} where it differs from
     * {@code defined}, or null when the three do not line up code point by code point or a re-cased character would
     * not have the written character's general category.
     */
    public static String recase(String written, String defined, String out) {
        int[] w = written.codePoints().toArray();
        int[] d = defined.codePoints().toArray();
        int[] o = out.codePoints().toArray();
        if (w.length != d.length || d.length != o.length) {
            return null;
        }
        StringBuilder b = new StringBuilder(out.length());
        for (int i = 0; i < w.length; i++) {
            int r = o[i];
            if (w[i] != d[i]) {
                if (Character.isUpperCase(w[i])) {
                    r = Character.toUpperCase(o[i]);
                } else if (Character.isLowerCase(w[i])) {
                    r = Character.toLowerCase(o[i]);
                }
                if (Character.getType(r) != Character.getType(w[i])) {
                    return null;
                }
            }
            b.appendCodePoint(r);
        }
        return b.toString();
    }

    private static String attr(XmlToken.Start s, QName name) {
        for (XmlToken.Attr a : s.attributes()) {
            if (a.name().equals(name)) {
                return a.value();
            }
        }
        return null;
    }

    /** A canonical unsigned 32-bit index, or null. */
    private static Long index(String v) {
        if (v == null || !Keep.integer(v, 0L, 4294967295L)) {
            return null;
        }
        return Long.parseLong(v.startsWith("+") ? v.substring(1) : v);
    }

    private static QName x(String local) {
        return new QName(X, local);
    }
}

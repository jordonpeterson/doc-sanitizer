package docsan.ooxml.sml.formula;

import docsan.leak.KeptTokens;
import docsan.ooxml.sml.FormatCodes;
import docsan.ooxml.sml.WorkbookIndex;
import docsan.opc.PackagePlan;
import docsan.rules.Rule;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;
import docsan.text.Uni;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spreadsheet formulas ({@code FORMULA} without arguments; PLAN.md 3e "Formulas", 3i "Formula vocabulary"; work item
 * M4-2), one per package: a lossless scanner over the grammar of ECMA-376 Part 1, 18.17 with the extensions Excel
 * writes ([MS-XLSX] 2.2.2), which copies every character it does not rewrite and keeps every value's length and the
 * class of each character, so a formula's text node passes the same checks as any text.
 *
 * <table>
 *   <tr><th>Token</th><th>Output</th></tr>
 *   <tr><td>operators, separators, parentheses, braces, whitespace, {@code @}, the spill {@code #}</td><td>kept</td></tr>
 *   <tr><td>A1 references within the sheet's bounds with canonical rows ({@code $B$2}, column ranges {@code A:C},
 *       row ranges {@code $1:$3}), error literals, {@code TRUE}/{@code FALSE}, external book indexes {@code [1]}.
 *       Stored formulas are A1 (Part 1, 18.17.2), so an R1C1-shaped word ({@code R2C3}, {@code R[-1]C}) is a name
 *       here and scrambled (review M4-2-a finding 1)</td>
 *       <td>kept</td></tr>
 *   <tr><td>function names of {@link Functions} (with their {@code _xlfn.}/{@code _xlws.} prefixes)</td>
 *       <td>kept</td></tr>
 *   <tr><td>sheet names, unquoted, quoted ({@code 'a ''b'''!}), 3D ({@code First:Last!}), after a book index</td>
 *       <td>{@link WorkbookIndex#sheetName}: the definition's output, in the reference's case</td></tr>
 *   <tr><td>defined names, other names, unknown function names (LAMBDA names, user-defined functions; the
 *       {@code _xludf.} prefix kept)</td><td>{@link #definedName}: one mapping for the name wherever it stands; the
 *       built-in {@code _xlnm.} names kept</td></tr>
 *   <tr><td>LAMBDA and LET parameters ({@code _xlpm.} prefix kept)</td><td>a name of scope
 *       {@value #PARAMETER_SCOPE}</td></tr>
 *   <tr><td>structured references {@code Table[[#This Row],[Column]]}</td><td>the table name a {@code NAME table},
 *       case-insensitively as the table part defines it ({@link WorkbookIndex#tableName}, M4-3); item specifiers kept;
 *       column names scrambled as text, as the table's column names and header cells are, case-insensitively
 *       ({@link WorkbookIndex#columnName})</td></tr>
 *   <tr><td>string literals</td><td>scrambled as text, except a keyword a function's argument takes
 *       ({@link Functions#keyword}), and the format argument of {@code TEXT}, a number format code
 *       ({@link FormatCodes}, M4-3)</td></tr>
 *   <tr><td>number literals</td><td>scrambled as numbers ({@code --numbers}), except a small integer where a
 *       function's argument selects by it ({@link Functions#selects})</td></tr>
 * </table>
 * Every name keeps its shape class ({@link Shapes#keeps}): a scrambled name never reads as a reference, a boolean or a
 * function. A formula the scanner cannot read is scrambled whole as text (nothing of it is kept), like a shape guide.
 * Every kept piece is recorded in {@link KeptTokens} with the kind {@code FORMULA}.
 */
public final class FormulaRewriter implements ValueRewriter.KindRewriter {
    /** The {@code NAME} scope of defined names ({@code sml.rules}). */
    public static final String DEFINED_NAME_SCOPE = "defined-name";
    /** The {@code NAME} scope of table names ({@code sml.rules}). */
    public static final String TABLE_SCOPE = "table";
    /** The scope of LAMBDA and LET parameter names. */
    public static final String PARAMETER_SCOPE = "formula-parameter";
    static final String KIND = "FORMULA";

    /**
     * Error literals: the seven of the formula grammar (ECMA-376 Part 1, 18.17.2), {@code #GETTING_DATA}, and those
     * Excel 365 writes ([MS-XLSX], from memory; fail closed: another one makes the formula unreadable, so it is
     * scrambled whole). The same list as the worksheet's error cells.
     */
    public static final Set<String> ERRORS = Set.of("#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!",
            "#N/A", "#GETTING_DATA", "#SPILL!", "#CALC!", "#FIELD!", "#BLOCKED!", "#UNKNOWN!", "#CONNECT!", "#BUSY!");

    /**
     * The built-in defined names, after {@code _xlnm.}: ECMA-376 Part 1, 18.2.5 (the first seven) and the other
     * built-in names of the binary formats ([MS-XLS] 2.5.114 Lbl), upper case.
     */
    public static final Set<String> BUILT_IN_NAMES = Set.of("_FILTERDATABASE", "CONSOLIDATE_AREA", "CRITERIA",
            "EXTRACT", "PRINT_AREA", "PRINT_TITLES", "SHEET_TITLE", "AUTO_OPEN", "AUTO_CLOSE", "DATABASE", "RECORDER",
            "DATA_FORM", "AUTO_ACTIVATE", "AUTO_DEACTIVATE");
    private static final String XLNM = "_xlnm.";
    private static final String XLPM = "_xlpm.";
    private static final String XLUDF = "_xludf.";

    /** Item specifiers of structured references (ECMA-376 Part 1, 18.17.6.1), upper case. */
    static final Set<String> ITEMS = Set.of("#ALL", "#DATA", "#HEADERS", "#TOTALS", "#THIS ROW");

    private static final Pattern ROW_RANGE = Pattern.compile("\\$?([0-9]{1,7}):\\$?([0-9]{1,7})");
    private static final Pattern NUMBER = Pattern.compile("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final Pattern BOOK = Pattern.compile("\\[[0-9]{1,5}]");
    private static final Pattern SELECTOR = Pattern.compile("[0-9]{1,3}");

    private final ValueRewriter values;
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final WorkbookIndex book;
    private final Functions functions = Functions.standard();
    private final FormatCodes formats;
    /** normalized defined name to the name as the workbook defines it */
    private final Map<String, String> definedByNorm = new HashMap<>();

    public FormulaRewriter(ValueRewriter values, KeptTokens kept, WorkbookIndex book) {
        this.values = values;
        this.engine = values.engine();
        this.kept = kept;
        this.book = book;
        this.formats = new FormatCodes(engine, kept);
        for (WorkbookIndex.DefinedName d : book.definedNames()) {
            definedByNorm.putIfAbsent(Uni.norm(d.name()), d.name());
        }
    }

    /**
     * The package's rewriter: made once, after the workbook's index, with every defined name drawn in workbook order
     * (so the draws do not depend on part order and each name meets its shape condition before any use).
     */
    public static FormulaRewriter of(PackagePlan plan, ValueRewriter values, KeptTokens kept, WorkbookIndex book) {
        return plan.shared(FormulaRewriter.class, () -> {
            FormulaRewriter f = new FormulaRewriter(values, kept, book);
            for (WorkbookIndex.DefinedName d : book.definedNames()) {
                f.definedName(d.name());
            }
            return f;
        });
    }

    @Override
    public String rewrite(Rule rule, String value, ValueRewriter.Scope scope) {
        return formula(value);
    }

    /** The output of one formula. */
    public String formula(String value) {
        if (value.isEmpty()) {
            return value;
        }
        try {
            String out = new Scan(value).run();
            if (out.length() != value.length()) {
                throw new IllegalStateException("a formula changed length");
            }
            return out;
        } catch (Unreadable u) {
            return engine.text(value);
        }
    }

    /**
     * A defined name, where it is defined or used: a built-in {@code _xlnm.} name is kept; a name that differs from a
     * definition of the workbook only in case (Excel compares names without regard to case) gets the definition's
     * output in its own case; any other name is a {@code NAME defined-name} drawn so it keeps its shape class.
     */
    public String definedName(String asWritten) {
        if (asWritten.isEmpty()) {
            return asWritten;
        }
        if (asWritten.regionMatches(true, 0, XLNM, 0, XLNM.length())
                && BUILT_IN_NAMES.contains(asWritten.substring(XLNM.length()).toUpperCase(Locale.ROOT))) {
            keep(asWritten);
            return asWritten;
        }
        String defined = definedByNorm.get(Uni.norm(asWritten));
        if (defined == null || defined.equals(asWritten)) {
            return name(DEFINED_NAME_SCOPE, asWritten);
        }
        String recased = WorkbookIndex.recase(asWritten, defined, definedName(defined));
        return recased != null ? recased : name(DEFINED_NAME_SCOPE, asWritten);
    }

    /**
     * The output of a table name where a table part defines it or a formula uses it (M4-3): the workbook's tables are
     * drawn first, and a name in another case maps as the table does ({@link WorkbookIndex#tableName}).
     */
    public String tableName(String asWritten) {
        return book.tableName(asWritten);
    }

    /**
     * The format argument of {@code TEXT} (M4-3): a number format code ({@link FormatCodes}), so the result keeps its
     * shape; the literal's doubled quotes are read as one quote and written back doubled.
     */
    private String formatCode(String literal) {
        String code = literal.replace("\"\"", "\"");
        String out = formats.code(code);
        String back = out.replace("\"", "\"\"");
        return back.length() == literal.length() ? back : engine.text(literal);
    }

    private String name(String scope, String value) {
        return values.name(scope, value, Shapes.keeps(value));
    }

    private void keep(String piece) {
        kept.keep(piece, KIND);
    }

    /** A formula the scanner cannot read. */
    private static final class Unreadable extends Exception {
        private static final long serialVersionUID = 1L;

        Unreadable() {
            super(null, null, false, false);
        }
    }

    /** A parenthesis or brace the scanner is inside. */
    private static final class Frame {
        /** the known function's name, "" for another call, null for a group or an array constant */
        final String function;
        final boolean array;
        int arg = 1;

        Frame(String function, boolean array) {
            this.function = function;
            this.array = array;
        }
    }

    /** What came before, for the spill operator. */
    private enum Last { NONE, OPERAND, OTHER }

    /** One pass over one formula. */
    private final class Scan {
        private final String s;
        private final int n;
        private final StringBuilder out;
        private final Deque<Frame> frames = new ArrayDeque<>();
        private int i;
        private Last last = Last.NONE;

        Scan(String s) {
            this.s = s;
            this.n = s.length();
            this.out = new StringBuilder(n);
        }

        String run() throws Unreadable {
            while (i < n) {
                char c = s.charAt(i);
                switch (c) {
                    case ' ', '\t', '\r', '\n' -> copy(1, null);
                    case '"' -> string();
                    case '\'' -> quotedSheet();
                    case '[' -> bracket();
                    case '#' -> hash();
                    case '{' -> {
                        frames.push(new Frame(null, true));
                        copy(1, Last.OTHER);
                    }
                    case '}' -> {
                        if (frames.isEmpty() || !frames.pop().array) {
                            throw new Unreadable();
                        }
                        copy(1, Last.OPERAND);
                    }
                    case '(' -> {
                        frames.push(new Frame(null, false));
                        copy(1, Last.OTHER);
                    }
                    case ')' -> {
                        if (frames.isEmpty() || frames.pop().array) {
                            throw new Unreadable();
                        }
                        copy(1, Last.OPERAND);
                    }
                    case ',' -> {
                        if (!frames.isEmpty() && !frames.peek().array) {
                            frames.peek().arg++;
                        }
                        copy(1, Last.OTHER);
                    }
                    case ';', '+', '-', '*', '/', '^', '&', '=', '<', '>', ':', '!', '@' -> copy(1, Last.OTHER);
                    case '%' -> copy(1, Last.OPERAND);
                    case '$' -> {
                        if (i + 1 < n && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '9') {
                            rowRange();
                        } else {
                            word();
                        }
                    }
                    default -> {
                        if (c >= '0' && c <= '9' || c == '.' && i + 1 < n && s.charAt(i + 1) >= '0'
                                && s.charAt(i + 1) <= '9') {
                            number();
                        } else if (wordStart(s.codePointAt(i))) {
                            word();
                        } else {
                            throw new Unreadable();
                        }
                    }
                }
            }
            if (!frames.isEmpty()) {
                throw new Unreadable();
            }
            return out.toString();
        }

        private void copy(int length, Last after) {
            out.append(s, i, i + length);
            i += length;
            if (after != null) {
                last = after;
            }
        }

        private void keepTo(int end) {
            keep(s.substring(i, end));
            out.append(s, i, end);
            i = end;
            last = Last.OPERAND;
        }

        // ---- literals -----------------------------------------------------------------------------------------------

        private void string() throws Unreadable {
            int j = i + 1;
            while (true) {
                j = s.indexOf('"', j);
                if (j < 0) {
                    throw new Unreadable();
                }
                if (j + 1 < n && s.charAt(j + 1) == '"') {
                    j += 2;
                } else {
                    break;
                }
            }
            String content = s.substring(i + 1, j);
            Frame f = frames.peek();
            boolean whole = f != null && f.function != null && !f.function.isEmpty() && wholeArgument(i, j + 1, false);
            boolean keyword = whole && functions.keyword(f.function, f.arg, content);
            out.append('"');
            if (keyword) {
                keep(content);
                out.append(content);
            } else if (whole && f.arg == 2 && f.function.equalsIgnoreCase("TEXT")) {
                out.append(formatCode(content));
            } else {
                out.append(engine.text(content));
            }
            out.append('"');
            i = j + 1;
            last = Last.OPERAND;
        }

        private void number() throws Unreadable {
            Matcher r = ROW_RANGE.matcher(s).region(i, n);
            if (r.lookingAt() && !wordChar(r.end()) && Shapes.rowNumber(r.group(1)) > 0 && Shapes.rowNumber(r.group(2)) > 0) {
                keepTo(r.end());
                return;
            }
            Matcher m = NUMBER.matcher(s).region(i, n);
            if (!m.lookingAt() || wordChar(m.end())) {
                throw new Unreadable();
            }
            String lexeme = m.group();
            Frame f = frames.peek();
            if (f != null && f.function != null && !f.function.isEmpty() && SELECTOR.matcher(lexeme).matches()
                    && wholeArgument(i, m.end(), true) && functions.selects(f.function, f.arg)) {
                keepTo(m.end());
                return;
            }
            String o = engine.number(lexeme);
            if (o.equals(lexeme)) {
                keep(lexeme);
            }
            out.append(o);
            i = m.end();
            last = Last.OPERAND;
        }

        private void rowRange() throws Unreadable {
            Matcher r = ROW_RANGE.matcher(s).region(i, n);
            if (!r.lookingAt() || wordChar(r.end()) || Shapes.rowNumber(r.group(1)) == 0 || Shapes.rowNumber(r.group(2)) == 0) {
                throw new Unreadable();
            }
            keepTo(r.end());
        }

        private void hash() throws Unreadable {
            String best = null;
            for (String e : ERRORS) {
                if (s.regionMatches(true, i, e, 0, e.length()) && (best == null || e.length() > best.length())) {
                    best = e;
                }
            }
            if (best != null) {
                keepTo(i + best.length());
            } else if (last == Last.OPERAND) {
                copy(1, Last.OPERAND);
            } else {
                throw new Unreadable();
            }
        }

        /**
         * Whether the token at {@code [start, end)} is a whole argument of the innermost call: an opening parenthesis
         * or a separator before it (and a sign, when {@code sign}), a separator or a closing parenthesis after it.
         */
        private boolean wholeArgument(int start, int end, boolean sign) {
            int k = start - 1;
            while (k >= 0 && Character.isWhitespace(s.charAt(k))) {
                k--;
            }
            if (sign && k >= 0 && (s.charAt(k) == '-' || s.charAt(k) == '+')) {
                k--;
                while (k >= 0 && Character.isWhitespace(s.charAt(k))) {
                    k--;
                }
            }
            if (k < 0 || s.charAt(k) != '(' && s.charAt(k) != ',') {
                return false;
            }
            k = end;
            while (k < n && Character.isWhitespace(s.charAt(k))) {
                k++;
            }
            return k < n && (s.charAt(k) == ',' || s.charAt(k) == ')');
        }

        // ---- sheets -------------------------------------------------------------------------------------------------

        private void quotedSheet() throws Unreadable {
            int j = i + 1;
            while (true) {
                j = s.indexOf('\'', j);
                if (j < 0) {
                    throw new Unreadable();
                }
                if (j + 1 < n && s.charAt(j + 1) == '\'') {
                    j += 2;
                } else {
                    break;
                }
            }
            if (j + 1 >= n || s.charAt(j + 1) != '!') {
                throw new Unreadable();
            }
            String decoded = s.substring(i + 1, j).replace("''", "'");
            String mapped = sheets(decoded);
            if (mapped.length() != decoded.length()) {
                throw new IllegalStateException("a sheet reference changed length");
            }
            out.append('\'').append(mapped.replace("'", "''")).append('\'');
            i = j + 1;
            last = Last.OTHER;
        }

        /** The inside of a quoted sheet reference: an optional book ({@code [1]} or a path), then sheets. */
        private String sheets(String decoded) {
            int k = decoded.lastIndexOf(']');
            StringBuilder b = new StringBuilder(decoded.length());
            String rest = decoded;
            if (k >= 0) {
                String prefix = decoded.substring(0, k + 1);
                if (BOOK.matcher(prefix).matches()) {
                    keep(prefix);
                    b.append(prefix);
                } else {
                    b.append(engine.text(prefix));   // a path and a file name: text
                }
                rest = decoded.substring(k + 1);
            }
            String[] parts = rest.split(":", -1);
            for (int p = 0; p < parts.length; p++) {
                if (p > 0) {
                    b.append(':');
                }
                b.append(parts[p].isEmpty() ? "" : book.sheetName(parts[p]));
            }
            return b.toString();
        }

        private void bracket() throws Unreadable {
            Matcher m = BOOK.matcher(s).region(i, n);
            // [1]Sheet!, [1]!Name, and (review M4-4-b) [1]'Sheet name'!: the book index outside the quotes
            if (m.lookingAt() && m.end() < n && (s.charAt(m.end()) == '!' || s.charAt(m.end()) == '\''
                    || wordStart(s.codePointAt(m.end())))) {
                keep(m.group());
                out.append(m.group());
                i = m.end();
                last = Last.OTHER;
                return;
            }
            structured(null);
        }

        // ---- words --------------------------------------------------------------------------------------------------

        private boolean wordStart(int cp) {
            return Uni.isLetter(cp) || cp == '_' || cp == '\\';
        }

        private boolean wordChar(int at) {
            if (at >= n) {
                return false;
            }
            int cp = s.codePointAt(at);
            return Uni.isLetter(cp) || Uni.isMark(cp) || Uni.isDigit(cp) || cp == '_' || cp == '.' || cp == '\\'
                    || cp == '?' || cp == '$';
        }

        private int wordEnd(int from) {
            int j = from;
            while (wordChar(j)) {
                j += Character.charCount(s.codePointAt(j));
            }
            return j;
        }

        private char at(int k) {
            return k < n ? s.charAt(k) : '\0';
        }

        private void word() throws Unreadable {
            int j = wordEnd(i);
            String w = s.substring(i, j);
            // First:Last! (an unquoted 3D reference)
            if (at(j) == ':' && j + 1 < n && wordStart(s.codePointAt(j + 1))) {
                int k = wordEnd(j + 1);
                if (at(k) == '!') {
                    String w2 = s.substring(j + 1, k);
                    if (w.indexOf('$') >= 0 || w2.indexOf('$') >= 0) {
                        throw new Unreadable();
                    }
                    out.append(book.sheetName(w)).append(':').append(book.sheetName(w2));
                    i = k;
                    last = Last.OTHER;
                    return;
                }
            }
            if (at(j) == '!') {
                if (w.indexOf('$') >= 0) {
                    throw new Unreadable();
                }
                out.append(book.sheetName(w));
                i = j;
                last = Last.OTHER;
                return;
            }
            if (at(j) == '(') {
                function(w, j);
                return;
            }
            if (Shapes.cell(w)) {
                keepTo(j);
                return;
            }
            if (Shapes.column(w) && at(j) == ':') {
                int k = wordEnd(j + 1);
                if (Shapes.column(s.substring(j + 1, k))) {
                    keepTo(k);
                    return;
                }
            }
            if (Shapes.bool(w)) {
                keepTo(j);
                return;
            }
            if (w.indexOf('$') >= 0) {
                throw new Unreadable();
            }
            if (at(j) == '[') {
                out.append(book.tableName(w));
                i = j;
                structured(w);
                return;
            }
            out.append(nameWord(w));
            i = j;
            last = Last.OPERAND;
        }

        /**
         * A name that is not a function call: a LAMBDA/LET parameter, a built-in name, a defined name, or a table's
         * name standing alone ({@code SUM(Table1)} reads the table's data; M4-3), which maps as the table does.
         */
        private String nameWord(String w) {
            if (w.regionMatches(true, 0, XLPM, 0, XLPM.length()) && w.length() > XLPM.length()) {
                String prefix = w.substring(0, XLPM.length());
                keep(prefix);
                return prefix + name(PARAMETER_SCOPE, w.substring(XLPM.length()));
            }
            if (!definedByNorm.containsKey(Uni.norm(w)) && book.isTable(w)) {
                return book.tableName(w);
            }
            return definedName(w);
        }

        private void function(String w, int open) throws Unreadable {
            if (w.indexOf('$') >= 0) {
                throw new Unreadable();
            }
            String bare = Functions.bare(w);
            if (bare.isEmpty()) {
                throw new Unreadable();
            }
            String prefix = w.substring(0, w.length() - bare.length());
            Frame frame;
            if (functions.known(w)) {
                keep(w);
                out.append(w);
                frame = new Frame(bare, false);
            } else {
                if (!prefix.isEmpty()) {
                    keep(prefix);
                }
                out.append(prefix);
                if (bare.regionMatches(true, 0, XLUDF, 0, XLUDF.length()) && bare.length() > XLUDF.length()) {
                    String p = bare.substring(0, XLUDF.length());
                    keep(p);
                    out.append(p).append(definedName(bare.substring(XLUDF.length())));
                } else {
                    out.append(nameWord(bare));
                }
                frame = new Frame("", false);
            }
            i = open;
            frames.push(frame);
            copy(1, Last.OTHER);
        }

        // ---- structured references ----------------------------------------------------------------------------------

        /**
         * {@code [...]} after the table name {@code table} or alone ({@code table} null): a specifier, or a list of
         * {@code [specifier]}s.
         */
        private void structured(String table) throws Unreadable {
            copy(1, null);   // [
            while (i < n && s.charAt(i) == ' ') {
                copy(1, null);
            }
            if (at(i) == '[' || at(i) == '@' && at(i + 1) == '[') {
                while (true) {
                    char c = at(i);
                    if (i >= n) {
                        throw new Unreadable();
                    } else if (c == ' ' || c == ',' || c == ':' || c == '@') {
                        copy(1, null);
                    } else if (c == '[') {
                        copy(1, null);
                        specifier(table);
                    } else if (c == ']') {
                        copy(1, null);
                        break;
                    } else {
                        throw new Unreadable();
                    }
                }
            } else {
                specifier(table);
            }
            last = Last.OPERAND;
        }

        /**
         * One specifier up to and including its closing bracket ({@code '} escapes the next character): an item
         * specifier kept, or a column of {@code table} (M4-3: {@link WorkbookIndex#columnName}, so a column written in
         * another case maps as the table's column does).
         */
        private void specifier(String table) throws Unreadable {
            int j = i;
            while (j < n && s.charAt(j) != ']') {
                if (s.charAt(j) == '[') {
                    throw new Unreadable();
                }
                j += s.charAt(j) == '\'' ? 2 : 1;
            }
            if (j >= n) {
                throw new Unreadable();
            }
            String content = s.substring(i, j);
            if (content.startsWith("#")) {
                if (!ITEMS.contains(content.toUpperCase(Locale.ROOT))) {
                    throw new Unreadable();
                }
                keep(content);
                out.append(content);
            } else if (content.startsWith("@")) {
                out.append('@').append(column(table, content.substring(1)));
            } else {
                out.append(column(table, content));
            }
            i = j;
            copy(1, null);   // ]
        }

        /** A column name as written ({@code '} escapes kept in place; they precede punctuation only). */
        private String column(String table, String written) {
            StringBuilder plain = new StringBuilder(written.length());
            for (int k = 0; k < written.length(); k++) {
                if (written.charAt(k) == '\'' && k + 1 < written.length()) {
                    k++;
                }
                plain.append(written.charAt(k));
            }
            String mapped = book.columnName(table, plain.toString());
            if (mapped.length() != plain.length()) {
                return engine.text(written);
            }
            StringBuilder b = new StringBuilder(written.length());
            int p = 0;
            for (int k = 0; k < written.length(); k++) {
                if (written.charAt(k) == '\'' && k + 1 < written.length()) {
                    b.append('\'');
                    k++;
                }
                b.append(mapped.charAt(p++));
            }
            return b.toString();
        }
    }
}

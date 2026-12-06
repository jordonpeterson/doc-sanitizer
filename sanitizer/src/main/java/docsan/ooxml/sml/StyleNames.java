package docsan.ooxml.sml;

import docsan.leak.KeptTokens;
import docsan.rules.Kind;
import docsan.rules.ValueRewriter;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The {@code STYLE_ID} kind for SpreadsheetML (PLAN.md D9 and 3i "Built-in style names"; work item M4-1), one per
 * workbook, filled from the styles part by {@link WorkbookIndex} before any part is rewritten.
 *
 * <ul>
 *   <li>{@code cell-style}: a cell style's name, in its definition ({@code cellStyle/@name}) and in every reference
 *       (the cell styles of tables and table columns). Kept only when a {@code cellStyle} of the workbook has it, carries
 *       a {@code builtinId}, and the name is the one ECMA-376 Part 1, 18.8.7 (the table of {@code builtinId} values)
 *       gives that built-in style ({@link #builtInCellStyle}). A built-in style is identified by its id, not its
 *       name, so a user style that merely takes a built-in name is scrambled.</li>
 *   <li>{@code table-style}: a table or pivot style's name, in its definition ({@code tableStyle/@name}) and in every
 *       reference (the workbook's defaults, a table's or pivot table's style). Kept only when it is a predefined style
 *       ({@link #PREDEFINED_TABLE_STYLES}) and no {@code tableStyle} of the workbook defines a style of that name.</li>
 * </ul>
 * Anything else is scrambled as a name ({@link ValueRewriter#name}; scopes {@code cell-style}, {@code table-style}),
 * the same way in every part. A value holding a deny-list entry is never kept.
 */
public final class StyleNames {
    /** The rule arguments this rewriter is plugged for. */
    public static final List<String> ARGUMENTS = List.of("cell-style", "table-style");

    /**
     * The built-in cell styles by {@code builtinId} (ECMA-376 Part 1, 18.8.7 cellStyle); ids 1 and 2 are the row and
     * column outline styles, named with their level ({@code iLevel} + 1).
     */
    private static final List<String> BUILT_IN = List.of("Normal", "RowLevel_", "ColLevel_", "Comma", "Currency",
            "Percent", "Comma [0]", "Currency [0]", "Hyperlink", "Followed Hyperlink", "Note", "Warning Text",
            "Emphasis 1", "Emphasis 2", "Emphasis 3", "Title", "Heading 1", "Heading 2", "Heading 3", "Heading 4",
            "Input", "Output", "Calculation", "Check Cell", "Linked Cell", "Total", "Good", "Bad", "Neutral",
            "Accent1", "20% - Accent1", "40% - Accent1", "60% - Accent1",
            "Accent2", "20% - Accent2", "40% - Accent2", "60% - Accent2",
            "Accent3", "20% - Accent3", "40% - Accent3", "60% - Accent3",
            "Accent4", "20% - Accent4", "40% - Accent4", "60% - Accent4",
            "Accent5", "20% - Accent5", "40% - Accent5", "60% - Accent5",
            "Accent6", "20% - Accent6", "40% - Accent6", "60% - Accent6", "Explanatory Text");

    /**
     * The predefined table and pivot styles (ECMA-376 Part 1, 18.8.40 tableStyle and the predefined styles of Annex G,
     * presetTableStyles.xml): TableStyleLight1-21, TableStyleMedium1-28, TableStyleDark1-11, and PivotStyleLight,
     * PivotStyleMedium, PivotStyleDark 1-28; added in M4-5, the predefined slicer and timeline styles Excel 2010 and
     * 2013 list ([MS-XLSX], from memory, fail closed: a name not listed is scrambled): SlicerStyleLight1-6,
     * SlicerStyleOther1-2, SlicerStyleDark1-6, TimeSlicerStyleLight1-6, TimeSlicerStyleDark1-6. A workbook's own
     * slicer and timeline styles are table styles of its styles part, so they are scrambled like any custom one.
     */
    static final Set<String> PREDEFINED_TABLE_STYLES = predefined();

    private final Set<String> builtInCellNames = new HashSet<>();
    private final Set<String> customTableNames = new HashSet<>();

    /** The name Part 1 gives built-in cell style {@code builtinId} at outline level {@code level}, or null. */
    static String builtInCellStyle(long builtinId, long level) {
        if (builtinId < 0 || builtinId >= BUILT_IN.size()) {
            return null;
        }
        String n = BUILT_IN.get((int) builtinId);
        if (builtinId == 1 || builtinId == 2) {
            return level >= 0 && level <= 6 ? n + (level + 1) : null;
        }
        return n;
    }

    /** Records a cell style of the workbook: its name, its built-in id and level (null when absent). */
    void cellStyle(String name, Long builtinId, Long level) {
        if (name != null && builtinId != null && name.equals(builtInCellStyle(builtinId, level == null ? 0 : level))) {
            builtInCellNames.add(name);
        }
    }

    /** Records a table style the workbook defines. */
    void tableStyle(String name) {
        if (name != null) {
            customTableNames.add(name);
        }
    }

    /** The value {@code value} of a {@code STYLE_ID argument} rule becomes. */
    String rewrite(String argument, String value, ValueRewriter values, KeptTokens kept) {
        boolean keep = switch (argument) {
            case "cell-style" -> builtInCellNames.contains(value);
            case "table-style" -> PREDEFINED_TABLE_STYLES.contains(value) && !customTableNames.contains(value);
            default -> throw new IllegalArgumentException("not a SpreadsheetML STYLE_ID argument");
        };
        if (keep && !values.engine().denied(value)) {
            kept.keep(value, Kind.STYLE_ID.name());
            return value;
        }
        return values.name(argument, value);
    }

    private static Set<String> predefined() {
        Set<String> s = new HashSet<>();
        add(s, "TableStyleLight", 21);
        add(s, "TableStyleMedium", 28);
        add(s, "TableStyleDark", 11);
        add(s, "PivotStyleLight", 28);
        add(s, "PivotStyleMedium", 28);
        add(s, "PivotStyleDark", 28);
        add(s, "SlicerStyleLight", 6);
        add(s, "SlicerStyleOther", 2);
        add(s, "SlicerStyleDark", 6);
        add(s, "TimeSlicerStyleLight", 6);
        add(s, "TimeSlicerStyleDark", 6);
        return Set.copyOf(s);
    }

    private static void add(Set<String> s, String stem, int n) {
        for (int i = 1; i <= n; i++) {
            s.add(stem + i);
        }
    }
}

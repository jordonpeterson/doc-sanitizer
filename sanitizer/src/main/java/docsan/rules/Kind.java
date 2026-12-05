package docsan.rules;

/**
 * What a value in XML markup is, and so how it is rewritten (PLAN.md 2.2, 3i; frozen before the Office tracks split
 * at M3-5). A rule file names one kind per attribute or text node; {@link ValueRewriter} applies it.
 *
 * <p>{@code TEXT} is the default: an attribute or text node with no rule is content (and, by D6, a warning). The
 * {@code KEEP_*} kinds keep a value only when it has the shape the format specification gives that place; any
 * other value is scrambled as {@code TEXT}, never kept (PLAN.md 2.7). A kind that is not built yet ends the run with
 * exit 70 when a value of that kind is met; it is never mapped to {@code TEXT} as a stopgap.
 */
public enum Kind {
    /** Content: scrambled unit by unit ({@code ScrambleEngine.text}). */
    TEXT(true, false),
    /** A name something refers to (bookmark, sheet, author): scrambled as text, unique within its scope. */
    NAME(true, false),
    /** A number that is data: digits scrambled, sign, separators and exponent kept (CONTRACT 1.7). */
    NUMBER_DATA(true, false),
    /** A date or date-time: shifted by the run's offset, shape kept (CONTRACT 1.7, F9). */
    DATE(true, false),
    /** An identifier linking back to a source system (C9): regenerated in its shape. */
    IDENT(true, false),
    /** A URL or reference: to the placeholder host, or relative with every name scrambled (C3, 1.8). */
    URL(true, false),
    /** A file path. Not built yet. */
    PATH(false, false),
    /**
     * A formula. Spreadsheet formulas (rules without arguments) are not built yet (M4-2). With the first argument
     * {@code dml-guide}, a DrawingML shape-guide name, formula or adjust value ({@code dml.rules}): built in M3-5 by
     * {@code docsan.ooxml.common.ShapeGuides} and plugged for that argument only, so {@link #built()} stays false.
     */
    FORMULA(false, false),
    /**
     * A field instruction (rules without arguments), or with the argument {@code picture} ({@code wml.rules}) a date
     * or number picture outside an instruction (content-control date formats, text form-field formats). Built in
     * M3-8 by {@code docsan.ooxml.wml.FieldCodes} and plugged per argument by {@code docsan.ooxml.wml.WmlParts}, so
     * {@link #built()} stays false: a rule set used without those plugs still ends with exit 70.
     */
    FIELD(false, false),
    /**
     * A number format code. Spreadsheet formats (rules without arguments, {@code sml.rules}) are not built yet (M4-3;
     * M4-1 only reads them, to tell date formats). With the argument
     * {@code wml-level}, the level text of a WordprocessingML numbering level ({@code wml.rules}): built in M3-6 by
     * {@code docsan.ooxml.wml.LevelText} and plugged for that argument only, so {@link #built()} stays false.
     */
    NUMFMT(false, false),
    /** A header or footer with {@code &} codes. Not built yet (M4-3; {@code sml.rules} uses it without arguments). */
    HEADER_FOOTER(false, false),
    /** Base64 data. Not built yet. */
    BASE64(false, false),
    /**
     * An XPath data binding. Built in M3-8 by {@code docsan.ooxml.wml.DataBinding} and plugged by
     * {@code docsan.ooxml.wml.WmlParts}, so {@link #built()} stays false.
     */
    XPATH(false, false),
    /**
     * A prefix-mapping list of a data binding. Built in M3-8 by {@code docsan.ooxml.wml.DataBinding} and plugged by
     * {@code docsan.ooxml.wml.WmlParts}, so {@link #built()} stays false.
     */
    PREFIX_MAP(false, false),
    /**
     * A WordprocessingML style ID or style name (D9), named by the argument {@code id} or {@code name}. Built in M3-6
     * by {@code docsan.ooxml.wml.StyleIds} and plugged per argument by {@code docsan.ooxml.wml.WmlParts}, so
     * {@link #built()} stays false: a rule set used without that plug still ends with exit 70. Added in M4-1: the
     * arguments {@code cell-style} and {@code table-style} ({@code sml.rules}), a SpreadsheetML cell style's or
     * table style's name, built by {@code docsan.ooxml.sml.StyleNames} and plugged per argument by
     * {@code docsan.ooxml.sml.SmlParts}.
     */
    STYLE_ID(false, false),
    /**
     * A VML value with a syntax of its own (ECMA-376 Part 4), named by the rule's argument: {@code style} (the
     * CSS-like {@code style} attribute), {@code numbers} (number lists such as {@code coordsize}), {@code path} (path
     * commands), {@code formula} ({@code v:f/@eqn}). Built in M3-5 outside this package and plugged in
     * ({@code docsan.ooxml.common.VmlStyle}, through {@code DrawingRules}), so {@link #built()} stays false: a rule
     * set used without that plug still ends with exit 70.
     */
    VML_STYLE(false, false),
    /** A value from the rule's vocabulary (an enumeration of the schema). */
    KEEP_ENUM(true, true),
    /** A boolean of the schemas ({@code true false 1 0 on off t f}). */
    KEEP_BOOL(true, true),
    /** An integer (count, size, index), optionally within a range. */
    KEEP_INT(true, true),
    /** A measure: a number with an optional unit of the schemas. */
    KEEP_MEASURE(true, true),
    /** A colour: hex RGB or ARGB, {@code auto}, a named colour. */
    KEEP_COLOR(true, true),
    /** A language tag (BCP 47, or a hex language code). */
    KEEP_LANG(true, true),
    /** A font name (D9: kept; the deny-list is the remedy for a corporate font). */
    KEEP_FONT(true, true),
    /** An internal reference: a relationship id (mapped through the package plan), a cell reference, an index. */
    KEEP_REF(true, true),
    /** A namespace URI the specifications define, or declared prefixes and qualified names (markup compatibility). */
    KEEP_NS(true, true);

    private final boolean built;
    private final boolean keep;

    Kind(boolean built, boolean keep) {
        this.built = built;
        this.keep = keep;
    }

    /** Whether {@link ValueRewriter} implements this kind; any other ends the run with exit 70 when used. */
    public boolean built() {
        return built;
    }

    /** Whether a valid value of this kind is kept as it is (or, for references, mapped). */
    public boolean keeps() {
        return keep;
    }
}

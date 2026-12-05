package docsan.ooxml.wml;

import docsan.leak.KeptTokens;
import docsan.rules.Keep;
import docsan.rules.Kind;
import docsan.rules.ValueRewriter;
import docsan.scramble.ScrambleEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Field instructions of WordprocessingML (ECMA-376 Part 1, 17.16: {@code w:instrText}, {@code w:delInstrText},
 * {@code w:fldSimple/@w:instr}; the field switches of embedded and linked objects): the {@code FIELD} kind, built in
 * work item M3-8.
 *
 * <p><b>Tokens</b> (17.16.1, field syntax): an instruction is a field type followed by arguments and switches,
 * separated by white space. An argument is a run of characters without white space, or text between quotation marks
 * in which {@code \"} stands for a quotation mark and {@code \\} for a backslash. A switch is a backslash and one
 * character: the general switches {@code \* \# \@ \!} (17.16.4) or a field-specific ASCII letter; a backslash
 * before anything else belongs to an argument. A nested field inside an
 * instruction is given as the character {@link #NESTED}, which XML 1.0 cannot hold: it is a token of its own (or part
 * of a quoted argument) and is never changed; the nested field is rewritten on its own.
 *
 * <p><b>Kept</b>: the field type, when it is one of the field types of 17.16.5 (or one Word writes beside them, below),
 * compared without case; every switch; the argument of {@code \*} when it is a general formatting keyword (17.16.4.3);
 * the codes of a valid date or numeric picture ({@link FieldPictures}); built-in document property and {@code INFO}
 * names; the functions and position words of a formula field ({@code =}); a level range of a table of contents
 * ({@code \o}, {@code \l}, {@code \n}: {@code 1-3}); a frame name of the reserved set ({@code HYPERLINK \t}); a font
 * name after {@code SYMBOL \f} that {@link Keep#font} accepts; a built-in style name in {@code STYLEREF} or
 * {@code TOC \t} ({@link StyleIds}). Everything kept is recorded in {@link KeptTokens}.
 *
 * <p><b>Scrambled</b>: every other argument, quoted or not, unit by unit, so its length and each character's class
 * stay (CONTRACT F5; a {@code w:instrText} is a text node). URLs and paths are text here (CONTRACT 1.8: "a field
 * instruction"), scheme included. Names map as the places they name do: bookmark names ({@code REF}, {@code PAGEREF},
 * {@code NOTEREF}, {@code GOTOBUTTON}, {@code SET}, {@code ASK}, {@code INCLUDETEXT}'s second argument,
 * {@code HYPERLINK \l}, {@code TOC \b}, {@code INDEX \b}, {@code XE \r}, and a field type that is no field type, which
 * Word reads as a bookmark) in the scope {@code bookmark} of {@code w:bookmarkStart/@w:name}; document variables
 * ({@code DOCVARIABLE}) in the scope {@code docvar}; custom document properties ({@code DOCPROPERTY}) in the scope
 * {@code custom-property} of {@code docProps/custom.xml}; custom style names ({@code STYLEREF}, {@code TOC \t}) as
 * {@link StyleIds} maps them. A field type that is no field type is not kept: the whole instruction is then read as a
 * {@code REF}.
 *
 * <p>The result always has the input's length, and a {@link #NESTED} character stays where it is.
 */
final class FieldCodes {
    /** Stands for a nested field inside an instruction (XML 1.0 cannot hold it, so no input text holds it). */
    static final char NESTED = '\u0001';

    /**
     * The field types of ECMA-376 Part 1, 17.16.5, and those Word writes beside them ({@code EMBED}, {@code SHAPE},
     * {@code CONTROL}, {@code ADDIN}, {@code PRIVATE}, {@code DDE}, {@code DDEAUTO}, {@code IMPORT},
     * {@code GLOSSARY}, {@code DISPLAYBARCODE}, {@code MERGEBARCODE}, {@code BIDIOUTLINE}). Compared in upper case.
     */
    static final Set<String> TYPES = Set.of("ADDRESSBLOCK", "ADVANCE", "ASK", "AUTHOR", "AUTONUM", "AUTONUMLGL",
            "AUTONUMOUT", "AUTOTEXT", "AUTOTEXTLIST", "BARCODE", "BIBLIOGRAPHY", "BIDIOUTLINE", "CITATION", "COMMENTS",
            "COMPARE", "CREATEDATE", "DATABASE", "DATE", "DOCPROPERTY", "DOCVARIABLE", "EDITTIME", "EQ", "FILENAME",
            "FILESIZE", "FILLIN", "FORMCHECKBOX", "FORMDROPDOWN", "FORMTEXT", "GOTOBUTTON", "GREETINGLINE",
            "HYPERLINK", "IF", "INCLUDEPICTURE", "INCLUDETEXT", "INDEX", "INFO", "KEYWORDS", "LASTSAVEDBY", "LINK",
            "LISTNUM", "MACROBUTTON", "MERGEFIELD", "MERGEREC", "MERGESEQ", "NEXT", "NEXTIF", "NOTEREF", "NUMCHARS",
            "NUMPAGES", "NUMWORDS", "PAGE", "PAGEREF", "PRINT", "PRINTDATE", "QUOTE", "RD", "REF", "REVNUM",
            "SAVEDATE", "SECTION", "SECTIONPAGES", "SEQ", "SET", "SKIPIF", "STYLEREF", "SUBJECT", "SYMBOL", "TA", "TC",
            "TEMPLATE", "TIME", "TITLE", "TOA", "TOC", "USERADDRESS", "USERINITIALS", "USERNAME", "XE",
            "EMBED", "SHAPE", "CONTROL", "ADDIN", "PRIVATE", "DDE", "DDEAUTO", "IMPORT", "GLOSSARY",
            "DISPLAYBARCODE", "MERGEBARCODE");

    /** The general formatting keywords of {@code \*} (17.16.4.3), compared in upper case. */
    static final Set<String> FORMATS = Set.of("AIUEO", "ALPHABETIC", "ARABIC", "ARABICABJAD", "ARABICALPHA",
            "ARABICDASH", "BAHTTEXT", "CARDTEXT", "CHINESENUM1", "CHINESENUM2", "CHINESENUM3", "CHOSUNG",
            "CIRCLENUM", "DBCHAR", "DBNUM1", "DBNUM2", "DBNUM3", "DBNUM4", "DOLLARTEXT", "GANADA", "GB1", "GB2", "GB3",
            "GB4", "HEBREW1", "HEBREW2", "HEX", "HINDIARABIC", "HINDICARDTEXT", "HINDILETTER1", "HINDILETTER2",
            "IROHA", "KANJINUM1", "KANJINUM2", "KANJINUM3", "ORDINAL", "ORDTEXT", "ROMAN", "SBCHAR", "THAIARABIC",
            "THAICARDTEXT", "THAILETTER", "VIETCARDTEXT", "ZODIAC1", "ZODIAC2", "ZODIAC3", "CAPS", "FIRSTCAP",
            "LOWER", "UPPER", "CHARFORMAT", "MERGEFORMAT");

    /**
     * The built-in document properties a {@code DOCPROPERTY} or {@code INFO} field may name (17.16.5, the clauses on
     * DOCPROPERTY and INFO, and the names Word's field dialog offers), compared in upper case.
     */
    static final Set<String> PROPERTIES = Set.of("AUTHOR", "BYTES", "CATEGORY", "CHARACTERS", "CHARACTERSWITHSPACES",
            "COMMENTS", "COMPANY", "CREATEDATE", "CREATETIME", "EDITTIME", "FILENAME", "FILESIZE", "HYPERLINKBASE",
            "KEYWORDS", "LASTPRINTED", "LASTSAVEDBY", "LASTSAVEDTIME", "LINES", "MANAGER", "NAMEOFAPPLICATION",
            "NUMCHARS", "NUMPAGES", "NUMWORDS", "ODMADOCID", "PAGES", "PARAGRAPHS", "PRINTDATE", "REVISIONNUMBER",
            "REVNUM", "SAVEDATE", "SECURITY", "SUBJECT", "TEMPLATE", "TITLE", "TOTALEDITINGTIME", "WORDS");

    /** The functions and position arguments of a formula field ({@code =}, 17.16.3), compared in upper case. */
    static final Set<String> FORMULA_WORDS = Set.of("ABS", "AND", "AVERAGE", "COUNT", "DEFINED", "FALSE", "IF", "INT",
            "MAX", "MIN", "MOD", "NOT", "OR", "PRODUCT", "ROUND", "SIGN", "SUM", "TRUE", "ABOVE", "BELOW", "LEFT",
            "RIGHT");

    /** The reserved frame names ({@code HYPERLINK \t}; the same set as {@code w:hyperlink/@w:tgtFrame}). */
    static final Set<String> FRAMES = Set.of("_blank", "_self", "_parent", "_top");

    /** What an argument is, and so how it is rewritten. */
    enum Role { TEXT, BOOKMARK, DOCVAR, PROPERTY, STYLE, FORMAT, DATE, NUMBER, LEVELS, STYLE_LIST, FRAME, FONT, NONE }

    /** Switches of a field type whose argument has a role of its own; NONE: the switch takes no argument. */
    private static final Map<String, Map<Character, Role>> SWITCHES = Map.of(
            "REF", refSwitches(), "PAGEREF", refSwitches(), "NOTEREF", refSwitches(),
            "HYPERLINK", Map.of('l', Role.BOOKMARK, 't', Role.FRAME, 'm', Role.NONE, 'n', Role.NONE),
            "TOC", Map.of('b', Role.BOOKMARK, 'o', Role.LEVELS, 'l', Role.LEVELS, 'n', Role.LEVELS,
                    't', Role.STYLE_LIST, 'h', Role.NONE, 'u', Role.NONE, 'w', Role.NONE, 'x', Role.NONE,
                    'z', Role.NONE),
            "INDEX", Map.of('b', Role.BOOKMARK),
            "XE", Map.of('r', Role.BOOKMARK, 'b', Role.NONE, 'i', Role.NONE),
            "SYMBOL", Map.of('f', Role.FONT, 'a', Role.NONE, 'j', Role.NONE, 'u', Role.NONE, 'h', Role.NONE),
            "FILENAME", Map.of('p', Role.NONE));

    private static Map<Character, Role> refSwitches() {
        return Map.of('d', Role.TEXT, 'f', Role.NONE, 'h', Role.NONE, 'n', Role.NONE, 'p', Role.NONE,
                'r', Role.NONE, 't', Role.NONE, 'w', Role.NONE);
    }

    /** The role of a field's arguments by position, for the field types whose arguments name something. */
    private static Role positional(String type, int position) {
        return switch (type) {
            case "REF", "PAGEREF", "NOTEREF" -> position == 0 ? Role.BOOKMARK : Role.TEXT;
            case "GOTOBUTTON", "SET", "ASK" -> position == 0 ? Role.BOOKMARK : Role.TEXT;
            case "INCLUDETEXT" -> position == 1 ? Role.BOOKMARK : Role.TEXT;
            case "DOCVARIABLE" -> position == 0 ? Role.DOCVAR : Role.TEXT;
            case "DOCPROPERTY", "INFO" -> position == 0 ? Role.PROPERTY : Role.TEXT;
            case "STYLEREF" -> position == 0 ? Role.STYLE : Role.TEXT;
            default -> Role.TEXT;
        };
    }

    private enum Type { WORD, QUOTED, SWITCH, NESTED }

    /** One token: its span in the instruction; for QUOTED the span includes the quotation marks it has. */
    private record Token(Type type, int start, int end) {
    }

    private final ValueRewriter values;
    private final ScrambleEngine engine;
    private final KeptTokens kept;
    private final StyleIds styles;
    private final FieldPictures pictures;

    FieldCodes(ValueRewriter values, KeptTokens kept, StyleIds styles) {
        this.values = values;
        this.engine = values.engine();
        this.kept = kept;
        this.styles = styles;
        this.pictures = new FieldPictures(engine, kept);
    }

    /** The pictures this rewriter uses, for {@code FIELD picture} values outside instructions. */
    FieldPictures pictures() {
        return pictures;
    }

    /**
     * A whole instruction (pieces of several {@code w:instrText} joined, {@link #NESTED} where a nested field stands)
     * rewritten: the same length, nested-field marks in place.
     */
    String rewrite(String instruction) {
        char[] out = instruction.toCharArray();
        List<Token> tokens = tokens(instruction);
        int first = 0;
        while (first < tokens.size() && tokens.get(first).type == Type.NESTED) {
            first++;
        }
        if (first >= tokens.size()) {
            return instruction;
        }
        String type = "";
        Token t0 = tokens.get(first);
        int next = first;
        int position = 0;
        if (t0.type == Type.WORD) {
            String word = instruction.substring(t0.start, t0.end);
            String upper = word.toUpperCase(Locale.ROOT);
            if (upper.startsWith("=")) {
                formula(instruction, out, tokens, first);
                return verified(instruction, out);
            }
            next = first + 1;
            if (TYPES.contains(upper)) {
                type = upper;
                keep(out, t0.start, word);
            } else {
                // a field type that is no field type: Word reads the instruction as a REF to that bookmark
                type = "REF";
                put(out, t0.start, word, name(Role.BOOKMARK, word));
                position = 1;
            }
        }
        Map<Character, Role> switches = SWITCHES.getOrDefault(type, Map.of());
        Role owner = null;
        for (int i = next; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type == Type.NESTED) {
                owner = null;
                position++;
                continue;
            }
            if (t.type == Type.SWITCH) {
                char c = instruction.charAt(t.start + 1);
                owner = switch (c) {
                    case '*' -> Role.FORMAT;
                    case '@' -> Role.DATE;
                    case '#' -> Role.NUMBER;
                    case '!' -> null;
                    default -> {
                        Role r = switches.getOrDefault(Character.toLowerCase(c), Role.TEXT);
                        yield r == Role.NONE ? null : r;
                    }
                };
                continue;
            }
            Role role;
            if (owner != null) {
                role = owner;
                owner = null;
            } else {
                role = positional(type, position++);
            }
            argument(instruction, out, t, role);
        }
        return verified(instruction, out);
    }

    /**
     * Switches without a field type (an embedded or linked object's field codes, {@code w:objectEmbed/@w:fieldCodes},
     * VML {@code o:FieldCodes}): rewritten as the switches of an {@code EMBED} field. A value that starts with a word
     * is read as a whole instruction.
     */
    String switches(String codes) {
        return rewrite(codes);
    }

    // ---- arguments --------------------------------------------------------------------------------------------------

    private void argument(String s, char[] out, Token t, Role role) {
        int from = t.start;
        int to = t.end;
        if (t.type == Type.QUOTED) {
            from = t.start + 1;
            if (to > from && s.charAt(to - 1) == '"' && to - 1 > t.start) {
                to--;
            }
        }
        String v = s.substring(from, to);
        if (v.isEmpty()) {
            return;
        }
        String r = switch (role) {
            case FORMAT -> FORMATS.contains(v.toUpperCase(Locale.ROOT)) ? keepValue(v) : engine.text(v);
            case DATE -> pictures.date(v);
            case NUMBER -> pictures.number(v);
            case LEVELS -> v.matches("[1-9](-[1-9])?") ? keepValue(v) : engine.text(v);
            case FRAME -> FRAMES.contains(v) ? keepValue(v) : engine.text(v);
            case FONT -> Keep.font(v) ? keepValue(v, Kind.KEEP_FONT) : engine.text(v);
            case PROPERTY -> PROPERTIES.contains(v.toUpperCase(Locale.ROOT)) ? keepValue(v)
                    : name(Role.PROPERTY, v);
            case STYLE -> v.matches("[1-9]") ? keepValue(v) : name(Role.STYLE, v);
            case STYLE_LIST -> styleList(v);
            case BOOKMARK, DOCVAR -> name(role, v);
            default -> engine.text(v);
        };
        put(out, from, v, r);
    }

    /** A name as the place it names maps it; text when it holds a nested field or an escape. */
    private String name(Role role, String v) {
        if (v.indexOf(NESTED) >= 0 || v.indexOf('\\') >= 0 || v.indexOf('"') >= 0) {
            return engine.text(v);
        }
        return switch (role) {
            case BOOKMARK -> values.name("bookmark", v);
            case DOCVAR -> values.name("docvar", v);
            case PROPERTY -> values.name("custom-property", v);
            case STYLE -> styles.rewrite("name", v, values, kept);
            default -> engine.text(v);
        };
    }

    /** {@code TOC \t}: style names and outline levels separated by commas (or semicolons, by locale). */
    private String styleList(String v) {
        StringBuilder out = new StringBuilder(v.length());
        int start = 0;
        for (int i = 0; i <= v.length(); i++) {
            if (i == v.length() || v.charAt(i) == ',' || v.charAt(i) == ';') {
                String item = v.substring(start, i);
                String core = item.strip();
                if (core.isEmpty()) {
                    out.append(item);
                } else {
                    int lead = item.indexOf(core);
                    String r = core.matches("[1-9]") ? keepValue(core) : name(Role.STYLE, core);
                    if (r.length() != core.length()) {
                        r = engine.text(core);
                    }
                    out.append(item, 0, lead).append(r).append(item.substring(lead + core.length()));
                }
                if (i < v.length()) {
                    out.append(v.charAt(i));
                }
                start = i + 1;
            }
        }
        return out.toString();
    }

    /** A formula field ({@code =}): its function and position words kept, everything else scrambled as text. */
    private void formula(String s, char[] out, List<Token> tokens, int first) {
        for (int i = first; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type == Type.SWITCH) {
                char c = s.charAt(t.start + 1);
                if ((c == '#' || c == '*') && i + 1 < tokens.size() && tokens.get(i + 1).type != Type.SWITCH) {
                    argument(s, out, tokens.get(++i), c == '#' ? Role.NUMBER : Role.FORMAT);
                }
                continue;
            }
            if (t.type == Type.NESTED) {
                continue;
            }
            String v = s.substring(t.start, t.end);
            StringBuilder r = new StringBuilder(v.length());
            int j = 0;
            while (j < v.length()) {
                int k = j;
                if (Character.isLetter(v.charAt(j))) {
                    while (k < v.length() && (Character.isLetter(v.charAt(k))
                            || Character.getType(v.charAt(k)) == Character.NON_SPACING_MARK)) {
                        k++;
                    }
                    String word = v.substring(j, k);
                    r.append(FORMULA_WORDS.contains(word.toUpperCase(Locale.ROOT)) ? keepValue(word)
                            : engine.text(word));
                } else {
                    while (k < v.length() && !Character.isLetter(v.charAt(k))) {
                        k++;
                    }
                    r.append(engine.text(v.substring(j, k)));
                }
                j = k;
            }
            put(out, t.start, v, r.toString());
        }
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    /** Writes {@code r} over {@code orig} at {@code at}; text of the same shape when {@code r} has another length. */
    private void put(char[] out, int at, String orig, String r) {
        if (r.length() != orig.length()) {
            r = engine.text(orig);
        }
        r.getChars(0, r.length(), out, at);
    }

    private void keep(char[] out, int at, String word) {
        put(out, at, word, keepValue(word));
    }

    private String keepValue(String v) {
        return keepValue(v, Kind.FIELD);
    }

    /** {@code v} kept and recorded, unless it holds a deny-list entry: then scrambled. */
    private String keepValue(String v, Kind kind) {
        if (engine.denied(v)) {
            return engine.text(v);
        }
        kept.keep(v, kind.name());
        return v;
    }

    /**
     * The result, after checking what the class promises: the input's length, every nested-field mark in place.
     * Anything else (it cannot happen by construction) falls back to scrambling the whole instruction as text,
     * which keeps both.
     */
    private String verified(String in, char[] out) {
        for (int i = 0; i < in.length(); i++) {
            if ((in.charAt(i) == NESTED) != (out[i] == NESTED)) {
                return engine.text(in);
            }
        }
        return new String(out);
    }

    /** The tokens of an instruction (17.16.1). White space between them is not a token. */
    private static List<Token> tokens(String s) {
        List<Token> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (space(c)) {
                i++;
            } else if (c == NESTED) {
                out.add(new Token(Type.NESTED, i, i + 1));
                i++;
            } else if (c == '"') {
                int j = i + 1;
                while (j < n && s.charAt(j) != '"') {
                    j += s.charAt(j) == '\\' && j + 1 < n ? 2 : 1;
                }
                int end = Math.min(n, j + 1);
                out.add(new Token(Type.QUOTED, i, end));
                i = end;
            } else if (c == '\\' && i + 1 < n && switchCharacter(s.charAt(i + 1))) {
                out.add(new Token(Type.SWITCH, i, i + 2));
                i += 2;
            } else {
                int j = i + 1;
                while (j < n && !space(s.charAt(j)) && s.charAt(j) != '"' && s.charAt(j) != NESTED) {
                    j++;
                }
                out.add(new Token(Type.WORD, i, j));
                i = j;
            }
        }
        return out;
    }

    /**
     * Whether {@code c} after a backslash makes a switch (17.16.1, 17.16.4): an ASCII letter (a field-specific switch)
     * or one of the general switches {@code * # @ !}. After anything else the backslash is part of an argument, which
     * is scrambled.
     */
    private static boolean switchCharacter(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c == '*' || c == '#' || c == '@' || c == '!';
    }

    private static boolean space(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == ' ' || c == '　';
    }
}

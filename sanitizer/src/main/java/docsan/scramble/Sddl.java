package docsan.scramble;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Windows security descriptor in SDDL ([MS-DTYP] 2.5.1.1, fetched 2026-12-09 from learn.microsoft.com; SIDs 2.4.2.1),
 * as a SpreadsheetML protected range names the users and groups who may edit it without its password
 * ({@code x:protectedRange/@securityDescriptor}, ECMA-376 Part 1, 18.3.1.71; [MS-XLSX] 2.6.56). Added in H-2.
 *
 * <p>A descriptor names accounts of the author's environment: a domain SID {@code S-1-5-21-a-b-c-RID} identifies the
 * domain and the user (C9). The grammar's tokens carry no content, so a descriptor is rewritten token by token:
 * <ul>
 *   <li>kept: the section markers {@code O: G: D: S:}, the ACL flags, every ACE's type, flags and rights (two-letter
 *       tokens, with the mandatory label's NR NW NX of [MS-DTYP] 2.4.4.13, or a numeric access mask of at most five
 *       digits; a longer hex or decimal mask is regenerated in its digit count, review H-2 finding 1), the 61 two-letter SID aliases of the grammar, and SIDs of the
 *       well-known authorities that name no account of a particular environment ({@link #wellKnown});</li>
 *   <li>regenerated ({@link Idents.Shape#UINT32}, each sub-authority in its digit count, the same number the same
 *       everywhere in the run, so one domain stays one domain): every other sub-authority after the first; the
 *       first sub-authority (the SID's kind, such as 21 for an account domain) is kept when it has at most three
 *       digits, and a domain SID's relative id below 1000 (the domain's well-known accounts and groups, 500
 *       Administrator, 512 Domain Admins, ...) is kept;</li>
 *   <li>object and inherited-object GUIDs: regenerated as {@link Idents.Shape#GUID}.</li>
 * </ul>
 * A value outside this grammar (conditional and resource-attribute ACEs, whose expressions name attributes and
 * values of the environment, whitespace, an unknown token) does not {@link #parses parse}: the caller scrambles it
 * as text, so nothing of it is kept.
 */
public final class Sddl {
    private Sddl() {
    }

    static final Set<String> SID_TOKENS = Set.of("DA", "DG", "DU", "ED", "DD", "DC", "BA", "BG", "BU", "LA", "LG",
            "AO", "BO", "PO", "SO", "AU", "PS", "CO", "CG", "SY", "PU", "WD", "RE", "IU", "NU", "SU", "RC", "WR", "AN",
            "SA", "CA", "RS", "EA", "PA", "RU", "LS", "NS", "RD", "NO", "MU", "LU", "IS", "CY", "OW", "ER", "RO", "CD",
            "AC", "RA", "ES", "MS", "UD", "HA", "CN", "AA", "RM", "LW", "ME", "MP", "HI", "SI");
    static final Set<String> ACE_TYPES = Set.of("A", "D", "OA", "OD", "AU", "OU", "ML", "SP");
    static final Set<String> ACE_FLAGS = Set.of("CI", "OI", "NP", "IO", "ID", "SA", "FA");
    static final Set<String> RIGHTS = Set.of("GA", "GW", "GR", "GX", "WO", "WD", "RC", "SD", "FA", "FX", "FW", "FR",
            "KA", "KR", "KX", "KW", "CR", "LO", "DT", "WP", "RP", "SW", "LC", "DC", "CC", "NR", "NW", "NX");
    private static final Pattern ACL_FLAGS = Pattern.compile("(?:P|AR|AI)*");
    /**
     * A numeric access mask (a 32-bit ACCESS_MASK, [MS-DTYP] 2.4.3): hex, octal or decimal. Review H-2 finding 1: one of
     * at most {@value #MASK_KEPT} digits is kept; a longer hex or decimal one is regenerated in its digit count, a
     * longer octal one does not parse.
     */
    private static final Pattern HEX_MASK = Pattern.compile("0[xX]([0-9A-Fa-f]{1,8})");
    private static final Pattern OCTAL_MASK = Pattern.compile("0[0-7]{1,10}");
    private static final Pattern DECIMAL_MASK = Pattern.compile("[0-9]{1,10}");
    static final int MASK_KEPT = 5;
    /**
     * The identifier authorities [MS-DTYP] 2.4.1.1 defines (NULL, WORLD, LOCAL, CREATOR, NON_UNIQUE, NT, APP_PACKAGE,
     * MANDATORY_LABEL, SCOPED_POLICY_ID, AUTHENTICATION; fetched 2026-12-10): kept. Review H-2 finding 1: any other
     * authority is author-chosen and regenerated, the same authority alike in the run.
     */
    static final Set<Long> AUTHORITIES = Set.of(0L, 1L, 2L, 3L, 4L, 5L, 15L, 16L, 17L, 18L);
    private static final Pattern GUID = Pattern.compile(
            "[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}");
    /** [MS-DTYP] 2.4.2.1: {@code S-1-} authority (decimal, or 0x and 12 hex digits), then 1 to 15 sub-authorities. */
    private static final Pattern SID = Pattern.compile(
            "S-1-([0-9]{1,10}|0[xX][0-9A-Fa-f]{12})((?:-[0-9]{1,10}){1,15})");

    /** Whether {@code v} is a descriptor of the grammar this class rewrites. */
    public static boolean parses(String v) {
        return parse(v) != null;
    }

    /**
     * The rewritten descriptor: kept pieces go to {@code kept} (the self-check's record of what was kept on purpose),
     * regenerated ones come from {@code engine}. Null when {@code v} does not {@link #parses parse}.
     */
    public static String rewrite(String v, ScrambleEngine engine, Consumer<String> kept) {
        List<Piece> pieces = parse(v);
        if (pieces == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(v.length());
        // the kept pieces as they stand side by side (an alias and the next marker read as one word: "WDG:"), with a
        // space where a regenerated piece stands
        StringBuilder skeleton = new StringBuilder(v.length());
        for (Piece p : pieces) {
            switch (p.kind) {
                case KEEP -> {
                    out.append(p.text);
                    skeleton.append(p.text);
                }
                case GUID -> {
                    out.append(engine.ident(Idents.Shape.GUID, p.text));
                    skeleton.append(' ');
                }
                case SID -> {
                    out.append(sid(p.text, engine, kept));
                    skeleton.append(' ');
                }
                case MASK -> {
                    out.append(mask(p.text, engine));
                    skeleton.append(' ');
                }
            }
        }
        kept.accept(skeleton.toString());
        return out.toString();
    }

    // ---- SIDs ---------------------------------------------------------------------------------------------------------

    /**
     * Whether a SID names no account of a particular environment: the null, world, local and creator authorities
     * (S-1-0 to S-1-3), the NT authority's fixed SIDs (S-1-5-N, one sub-authority: logon kinds, SYSTEM, LOCAL SERVICE,
     * ...; S-1-5-32-N builtin groups; S-1-5-64-N authentication packages; S-1-5-113 and -114 local accounts), the
     * app-package authority's two fixed SIDs (S-1-15-2-1, -2) and the mandatory integrity levels (S-1-16-N).
     */
    static boolean wellKnown(String authority, String[] subs) {
        return switch (authority) {
            case "0", "1", "2", "3" -> subs.length == 1 && subs[0].length() <= 2;
            case "5" -> subs.length == 1 && subs[0].length() <= 3
                    || subs.length == 2 && (subs[0].equals("32") || subs[0].equals("64")) && subs[1].length() <= 3;
            case "15" -> subs.length == 2 && subs[0].equals("2") && (subs[1].equals("1") || subs[1].equals("2"));
            case "16" -> subs.length == 1 && subs[0].length() <= 5;
            default -> false;
        };
    }

    private static String sid(String s, ScrambleEngine engine, Consumer<String> kept) {
        Matcher m = SID.matcher(s);
        if (!m.matches()) {
            throw new IllegalStateException();
        }
        String authority = m.group(1);
        String[] subs = m.group(2).substring(1).split("-");
        boolean knownAuthority = AUTHORITIES.contains(authorityValue(authority));
        if (knownAuthority && wellKnown(authority, subs)) {
            kept.accept(s);
            return s;
        }
        String newAuthority = knownAuthority ? authority
                : authority.length() > 2 && (authority.charAt(1) == 'x' || authority.charAt(1) == 'X')
                ? authority.substring(0, 2) + engine.ident(Idents.Shape.HEX, authority.substring(2))
                : engine.ident(Idents.Shape.UINT32, canonical(authority));
        StringBuilder out = new StringBuilder("S-1-").append(newAuthority);
        boolean domain = authority.equals("5") && subs[0].equals("21") && subs.length >= 5;
        for (int i = 0; i < subs.length; i++) {
            String sub = subs[i];
            boolean keep = i == 0 && sub.length() <= 3
                    || domain && i == subs.length - 1 && sub.length() <= 3;
            out.append('-').append(keep ? sub : engine.ident(Idents.Shape.UINT32, canonical(sub)));
        }
        if (knownAuthority) {
            kept.accept("S-1-" + authority + (subs[0].length() <= 3 ? "-" + subs[0] : ""));
        }
        return out.toString();
    }

    /** An identifier authority's value (decimal, or 0x and twelve hex digits). */
    static long authorityValue(String a) {
        return a.length() > 2 && (a.charAt(1) == 'x' || a.charAt(1) == 'X') ? Long.parseLong(a.substring(2), 16)
                : Long.parseLong(a);
    }

    /** A numeric mask: kept up to {@value #MASK_KEPT} digits, else regenerated (hex as hex, decimal as uint32). */
    private static String mask(String m, ScrambleEngine engine) {
        Matcher hex = HEX_MASK.matcher(m);
        if (hex.matches()) {
            return m.substring(0, 2) + engine.ident(Idents.Shape.HEX, hex.group(1));
        }
        return engine.ident(Idents.Shape.UINT32, canonical(m));
    }

    /** Whether {@code r} is a numeric mask of the grammar within 32 bits. */
    static boolean numericMask(String r) {
        if (HEX_MASK.matcher(r).matches()) {
            return true;
        }
        if (OCTAL_MASK.matcher(r).matches()) {
            return r.length() <= MASK_KEPT;            // review H-2: a longer octal mask is not regenerated: text
        }
        return DECIMAL_MASK.matcher(r).matches() && Long.parseLong(r) <= 0xFFFFFFFFL;
    }

    /** A sub-authority as a number (leading zeros dropped), as {@code UINT32} takes it. */
    private static String canonical(String sub) {
        return sub.replaceFirst("^0+(?=\\d)", "");
    }

    /** A SID of [MS-DTYP] 2.4.2.1 whose sub-authorities are 32-bit numbers. */
    static boolean validSid(String s) {
        Matcher m = SID.matcher(s);
        if (!m.matches()) {
            return false;
        }
        for (String sub : m.group(2).substring(1).split("-")) {
            if (Long.parseLong(sub) > 0xFFFFFFFFL) {
                return false;
            }
        }
        return true;
    }

    // ---- the grammar --------------------------------------------------------------------------------------------------

    private enum PieceKind { KEEP, GUID, SID, MASK }

    private record Piece(PieceKind kind, String text) {
    }

    private static List<Piece> parse(String v) {
        List<Piece> out = new ArrayList<>();
        int i = 0;
        int n = v.length();
        String last = "";
        if (n == 0) {
            return null;
        }
        while (i < n) {
            if (i + 1 >= n || v.charAt(i + 1) != ':') {
                return null;
            }
            String section = v.substring(i, i + 1);
            // sections in the grammar's order, each at most once
            if ("OGDS".indexOf(section) < 0 || "OGDS".indexOf(section) <= "OGDS".indexOf(last) && !last.isEmpty()) {
                return null;
            }
            last = section;
            out.add(new Piece(PieceKind.KEEP, section + ":"));
            i += 2;
            if (section.equals("O") || section.equals("G")) {
                int end = sidEnd(v, i);
                if (end < 0) {
                    return null;
                }
                out.add(sidPiece(v.substring(i, end)));
                i = end;
                continue;
            }
            int open = v.indexOf('(', i);
            int stop = open < 0 ? nextSection(v, i) : Math.min(open, nextSection(v, i));
            String flags = v.substring(i, stop);
            if (!ACL_FLAGS.matcher(flags).matches()) {
                return null;
            }
            if (!flags.isEmpty()) {
                out.add(new Piece(PieceKind.KEEP, flags));
            }
            i = stop;
            while (i < n && v.charAt(i) == '(') {
                int close = v.indexOf(')', i);
                if (close < 0 || !ace(v.substring(i + 1, close), out)) {
                    return null;
                }
                i = close + 1;
            }
            if (i < n && nextSection(v, i) != i) {
                return null;
            }
        }
        return out;
    }

    /** Where the next section marker ({@code G: D: S:}) starts at or after {@code from}, or the end. */
    private static int nextSection(String v, int from) {
        for (int j = from; j + 1 < v.length(); j++) {
            if (v.charAt(j + 1) == ':' && "GDS".indexOf(v.charAt(j)) >= 0) {
                return j;
            }
        }
        return v.length();
    }

    /** The end of the SID string at {@code from} (an alias or {@code S-1-...}); -1 when there is none. */
    private static int sidEnd(String v, int from) {
        if (v.startsWith("S-", from)) {
            int j = from + 2;
            while (j < v.length() && (Character.isLetterOrDigit(v.charAt(j)) && v.charAt(j) < 0x80
                    || v.charAt(j) == '-')) {
                if (v.charAt(j) == 'S' || v.charAt(j) == 'G' || v.charAt(j) == 'D' || v.charAt(j) == 'O') {
                    if (j + 1 < v.length() && v.charAt(j + 1) == ':') {
                        break;
                    }
                }
                j++;
            }
            return validSid(v.substring(from, j)) ? j : -1;
        }
        return from + 2 <= v.length() && SID_TOKENS.contains(v.substring(from, from + 2)) ? from + 2 : -1;
    }

    private static Piece sidPiece(String s) {
        return SID_TOKENS.contains(s) ? new Piece(PieceKind.KEEP, s) : new Piece(PieceKind.SID, s);
    }

    /** One ACE's body, between the parentheses; its pieces are added to {@code out} with the parentheses. */
    private static boolean ace(String body, List<Piece> out) {
        String[] f = body.split(";", -1);
        if (f.length != 6 || !ACE_TYPES.contains(f[0]) || !pairs(f[1], ACE_FLAGS)
                || !(pairs(f[2], RIGHTS) || numericMask(f[2]))
                || !(f[3].isEmpty() || GUID.matcher(f[3]).matches())
                || !(f[4].isEmpty() || GUID.matcher(f[4]).matches())
                || !(SID_TOKENS.contains(f[5]) || validSid(f[5]))) {
            return false;
        }
        boolean regenerate = !pairs(f[2], RIGHTS) && f[2].replaceFirst("^0[xX]", "").length() > MASK_KEPT;
        if (regenerate) {
            // a mask of more than five digits is a piece of its own, regenerated
            out.add(new Piece(PieceKind.KEEP, "(" + f[0] + ";" + f[1] + ";"));
            out.add(new Piece(PieceKind.MASK, f[2]));
            out.add(new Piece(PieceKind.KEEP, ";"));
        } else {
            out.add(new Piece(PieceKind.KEEP, "(" + f[0] + ";" + f[1] + ";" + f[2] + ";"));
        }
        if (!f[3].isEmpty()) {
            out.add(new Piece(PieceKind.GUID, f[3]));
        }
        out.add(new Piece(PieceKind.KEEP, ";"));
        if (!f[4].isEmpty()) {
            out.add(new Piece(PieceKind.GUID, f[4]));
        }
        out.add(new Piece(PieceKind.KEEP, ";"));
        out.add(sidPiece(f[5]));
        out.add(new Piece(PieceKind.KEEP, ")"));
        return true;
    }

    /** Whether {@code s} is a run of two-letter tokens of {@code vocab} (possibly none). */
    private static boolean pairs(String s, Set<String> vocab) {
        if (s.length() % 2 != 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i += 2) {
            if (!vocab.contains(s.substring(i, i + 2))) {
                return false;
            }
        }
        return true;
    }
}

package docsan.rules;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.scramble.ScrambleEngine;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Editing and structure protection (work item H-2, owner decision 2026-12-09): the password verifiers of protected
 * Office documents, regenerated so that protection stays on and opens with one fixed, documented password,
 * {@value #PASSWORD}. Protection is not encryption (CONTRACT 1.2, exit 4, is for encrypted packages): the content of
 * a protected document is plain markup, sanitized like any other; only the verifiers, which hash the author's
 * password with a salt, are replaced here. Nothing of an input verifier is copied: every salt is fresh (drawn from the
 * run key, deterministic per run and input, never equal to the input's), and every hash is computed from the fixed
 * password, or, where the algorithm is not one this tool computes, drawn at random (protection stays on and no known
 * password opens it): a warning-class event (review H-2 finding 3), exit 6 under {@code strict}, the report warning
 * {@code UNKNOWN_HASH_TYPE} under {@code standard}.
 *
 * <p><b>Elements</b> ({@link #SPECS}; every attribute the rule files type {@code BASE64 verifier} belongs to one of
 * them, a unit test checks it):
 * <ul>
 *   <li>WordprocessingML {@code w:documentProtection} and {@code w:writeProtection} (ECMA-376 Part 1, 17.15.1.29 and
 *       17.15.1.93; the transitional legacy attributes of Part 4): {@code w:algorithmName w:hashValue w:saltValue
 *       w:spinCount}, and {@code w:cryptAlgorithmSid w:hash w:salt w:cryptSpinCount} with {@code w:algIdExt}.</li>
 *   <li>SpreadsheetML {@code sheetProtection} (worksheets and chartsheets), {@code protectedRange} (also [MS-XLSX]
 *       2.6.56 {@code x14:protectedRange}), {@code workbookProtection} (the {@code workbook*} and {@code revisions*}
 *       sets) and {@code fileSharing} (Part 1, 18.3.1.85, 18.3.1.71, 18.2.29, 18.2.12): {@code algorithmName
 *       hashValue saltValue spinCount}; the 16-bit legacy verifiers {@code password}, {@code workbookPassword},
 *       {@code revisionsPassword}, {@code reservationPassword} ({@code ST_UnsignedShortHex}).</li>
 *   <li>PresentationML {@code p:modifyVerifier} (Part 1, 19.2.1.19): {@code algorithmName hashValue saltValue
 *       spinValue}, and {@code cryptAlgorithmSid hashData saltData spinCount} with {@code algIdExt}.</li>
 * </ul>
 *
 * <p><b>Algorithms.</b> The ISO form (Part 1, 18.2.29; [MS-OI29500] 2.1.402 notes a, b, e; 2.1.1104 note b):
 * {@code H0 = H(salt ‖ UTF-16LE(password))}, then {@code spinCount} times {@code Hn = H(Hn-1 ‖ LE32(n-1))}, the
 * iterator appended (verified against the corpus: an Excel 2013 sheet and a Word 2010 document with known passwords
 * reproduce exactly; the prepended order of agile encryption, [MS-OFFCRYPTO] 2.3.4.11, does not). Word first replaces
 * the password with its legacy 32-bit key ([MS-OFFCRYPTO] 2.3.7.4's high word from the initial code array and the
 * encryption matrix, the low word as 2.3.7.1's verifier), written as eight upper-case hex digits in reversed byte
 * order ({@code "Example"}: key {@code 0x64CEED7E}, hashed as {@code "7EEDCE64"}) for its editing restrictions
 * ({@code w:documentProtection}, both sets); the password to modify ({@code w:writeProtection}) is hashed directly,
 * as LibreOffice verifies it (review H-2 finding 2; no Word-written file was at hand). The 16-bit legacy verifier is [MS-OFFCRYPTO] 2.3.7.1 (method 1). Hash algorithms computed: MD5,
 * SHA-1, SHA-256, SHA-384, SHA-512 (the JDK's, each checked against an independent implementation); {@code
 * cryptAlgorithmSid} 3, 4, 12, 13, 14 name them (Part 4, 2.15.1.28); any other name or id (MD2, which no independent
 * implementation at hand could check, MD4, RIPEMD, WHIRLPOOL, a custom {@code algIdExt}) gets random bytes of the
 * input hash's length, and an id that is not one of these five is written as the one whose digest has that length
 * (review H-2 finding 1: an author-chosen number never survives in it). The spin count is kept when it is a canonical
 * integer of at most {@value #MAX_SPIN} (review H-2 finding 1: a larger one is an author-chosen number; Word and
 * Excel accept up to 10,000,000, [MS-OI29500], [MS-XLSX] 2.6.56), else written as {@value #DEFAULT_SPIN}; ids and
 * spin counts are written even on an element without a hash. A salt
 * keeps the input's length (16 bytes when it is not base64); a hash has its algorithm's length.
 *
 * <p><b>Tokens.</b> A salt is re-drawn (up to {@link ScrambleEngine#MAX_ATTEMPTS} times) until its base64, the
 * hash's base64 and either decoded as strict UTF-8 text hold no input token or deny-list entry, and until neither
 * equals the input's bytes. The fixed password, algorithm names and spin counts written here are recorded as kept.
 */
public final class Protection {
    /** The password every regenerated verifier opens with. Documented for users in PLAN.md 2.2 "As built (H-2)". */
    public static final String PASSWORD = "sanitized";
    static final int MAX_SPIN = 100_000;
    static final String DEFAULT_SPIN = "100000";

    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";
    static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";

    /** {@code cryptAlgorithmSid} to the JDK's name (ECMA-376 Part 4, 2.15.1.28), those this tool computes. */
    static final Map<Integer, String> SIDS = Map.of(3, "MD5", 4, "SHA-1", 12, "SHA-256", 13, "SHA-384", 14, "SHA-512");
    /** {@code algorithmName} values (Part 1, 18.2.29) this tool computes: the JDK's names are the same. */
    static final List<String> NAMES = List.of("MD5", "SHA-1", "SHA-256", "SHA-384", "SHA-512");

    /**
     * One verifier: the attributes holding its algorithm (a name, or a legacy id with its extension), hash, salt and
     * spin count; null where the set has none.
     */
    record Group(String name, String sid, String algIdExt, String hash, String salt, String spin) {
    }

    /** A protection element: the namespace of its attributes ("" for unqualified), its verifiers, 16-bit ones. */
    record Spec(String ns, boolean wordKey, List<Group> groups, List<String> legacy16) {
    }

    static final Map<QName, Spec> SPECS = specs();

    private static Map<QName, Spec> specs() {
        Group iso = new Group("algorithmName", null, null, "hashValue", "saltValue", "spinCount");
        Group wordLegacy = new Group(null, "cryptAlgorithmSid", "algIdExt", "hash", "salt", "cryptSpinCount");
        Spec word = new Spec(W, true, List.of(iso, wordLegacy), List.of());
        // review H-2 finding 2: the password to modify is hashed directly, as LibreOffice verifies it
        Spec wordWrite = new Spec(W, false, List.of(iso, wordLegacy), List.of());
        Spec sheet = new Spec("", false, List.of(iso), List.of("password"));
        Map<QName, Spec> m = new java.util.HashMap<>();
        m.put(new QName(W, "documentProtection"), word);
        m.put(new QName(W, "writeProtection"), wordWrite);
        m.put(new QName(X, "sheetProtection"), sheet);
        m.put(new QName(X, "protectedRange"), sheet);
        m.put(new QName(X14, "protectedRange"), sheet);
        m.put(new QName(X, "fileSharing"), new Spec("", false, List.of(iso), List.of("reservationPassword")));
        m.put(new QName(X, "workbookProtection"), new Spec("", false, List.of(
                new Group("workbookAlgorithmName", null, null, "workbookHashValue", "workbookSaltValue",
                        "workbookSpinCount"),
                new Group("revisionsAlgorithmName", null, null, "revisionsHashValue", "revisionsSaltValue",
                        "revisionsSpinCount")), List.of("workbookPassword", "revisionsPassword")));
        m.put(new QName(P, "modifyVerifier"), new Spec("", false, List.of(
                new Group("algorithmName", null, null, "hashValue", "saltValue", "spinValue"),
                new Group(null, "cryptAlgorithmSid", "algIdExt", "hashData", "saltData", "spinCount")), List.of()));
        return Map.copyOf(m);
    }

    /** Whether {@code element} is a protection element this class regenerates. */
    public static boolean protects(QName element) {
        return SPECS.containsKey(element);
    }

    /**
     * What a protection element's attributes become: attribute index to its new value, for the verifier attributes
     * (salts, hashes, 16-bit verifiers) and for a spin count or algorithm extension written by this class; the
     * other attributes go by their rules. Empty when {@code e} is no protection element or holds no verifier.
     *
     * @param unknown called once for each verifier regenerated as random bytes (an algorithm not computed here)
     */
    public static Map<Integer, String> plan(XmlToken.Start e, ScrambleEngine engine, KeptTokens kept, Budget budget,
                                            Unknown unknown) throws SanitizeException {
        Spec spec = SPECS.get(e.name());
        Map<Integer, String> out = new TreeMap<>();
        if (spec == null) {
            return out;
        }
        for (String name : spec.legacy16()) {
            int i = index(e, spec.ns(), name);
            if (i >= 0) {
                String v = e.attributes().get(i).value();
                String fixed = v.equals("0000") ? v : String.format(Locale.ROOT, "%04X", verifier16(PASSWORD));
                if (!v.equals(v.toUpperCase(Locale.ROOT))) {
                    fixed = fixed.toLowerCase(Locale.ROOT);
                }
                kept.keep(fixed, Kind.IDENT.name());
                out.put(i, fixed);
            }
        }
        for (Group g : spec.groups()) {
            group(e, spec, g, engine, kept, budget, unknown, out);
        }
        return out;
    }

    private static void group(XmlToken.Start e, Spec spec, Group g, ScrambleEngine engine, KeptTokens kept,
                              Budget budget, Unknown unknown, Map<Integer, String> out) throws SanitizeException {
        int hashAt = index(e, spec.ns(), g.hash());
        int saltAt = index(e, spec.ns(), g.salt());
        // the algorithm, as the output will name it (a name by its rule, which keeps a listed name and scrambles
        // anything else; an id here, review H-2 finding 1: kept only when it is one this class computes)
        String algorithm = null;
        int sidAt = -1;
        if (g.name() != null) {
            int at = index(e, spec.ns(), g.name());
            String v = at < 0 ? null : e.attributes().get(at).value();
            algorithm = v != null && NAMES.contains(v) && !engine.denied(v) ? v : null;
        } else {
            sidAt = index(e, spec.ns(), g.sid());
            String v = sidAt < 0 ? null : e.attributes().get(sidAt).value();
            algorithm = v != null && v.matches("[1-9][0-9]?") && !engine.denied(v) ? SIDS.get(Integer.parseInt(v))
                    : null;
            if (algorithm != null) {
                kept.keep(v, Kind.KEEP_INT.name());
                out.put(sidAt, v);
            }
            int ext = index(e, spec.ns(), g.algIdExt());
            if (ext >= 0) {
                String x = e.attributes().get(ext).value();
                if (x.matches("0+")) {
                    kept.keep(x, Kind.KEEP_INT.name());      // no extension: the id above names the algorithm
                    out.put(ext, x);
                } else {
                    algorithm = null;                        // a CryptoAPI algorithm of the author's choosing
                }
            }
        }
        // the spin count
        int spin = 0;
        String spinText = null;
        int spinAt = index(e, spec.ns(), g.spin());
        if (spinAt >= 0) {
            String v = e.attributes().get(spinAt).value();
            if (v.matches("0|[1-9][0-9]{0,5}") && Integer.parseInt(v) <= MAX_SPIN && !engine.denied(v)) {
                spin = Integer.parseInt(v);
                spinText = v;
            } else {
                spin = Integer.parseInt(DEFAULT_SPIN);
                spinText = DEFAULT_SPIN;
            }
            kept.keep(spinText, Kind.KEEP_INT.name());
            out.put(spinAt, spinText);
        }
        if (sidAt >= 0 && !out.containsKey(sidAt)) {
            // an id this class does not compute: written as the computed algorithm whose digest has the length of
            // the bytes drawn for the hash below (SHA-512 when there is none or no such algorithm)
            String sid = sidFor(hashAt < 0 ? null : base64(e.attributes().get(hashAt).value()));
            kept.keep(sid, Kind.KEEP_INT.name());
            out.put(sidAt, sid);
        }
        if (hashAt < 0 && saltAt < 0) {
            return;
        }
        String saltIn = saltAt < 0 ? "" : e.attributes().get(saltAt).value();
        String hashIn = hashAt < 0 ? "" : e.attributes().get(hashAt).value();
        byte[] saltBytesIn = base64(saltIn);
        byte[] hashBytesIn = base64(hashIn);
        int saltLength = saltIn.isEmpty() ? 0
                : saltBytesIn != null && saltBytesIn.length > 0 && saltBytesIn.length <= 256 ? saltBytesIn.length : 16;
        int hashLength = hashBytesIn != null && hashBytesIn.length > 0 && hashBytesIn.length <= 256
                ? hashBytesIn.length : 64;
        if (sidAt >= 0 && algorithm == null) {
            hashLength = LENGTHS.getOrDefault(Integer.parseInt(out.get(sidAt)), hashLength);
        }
        if (algorithm == null && !hashIn.isEmpty()) {
            unknown.regenerated();
        }
        byte[] pw = spec.wordKey() ? wordKey(PASSWORD).getBytes(StandardCharsets.UTF_16LE)
                : PASSWORD.getBytes(StandardCharsets.UTF_16LE);
        String salt64 = saltIn;
        String hash64 = hashIn;
        for (int attempt = 0; attempt < ScrambleEngine.MAX_ATTEMPTS; attempt++) {
            byte[] salt = saltLength == 0 ? new byte[0]
                    : engine.keyedBytes(label("salt", saltIn, hashIn, algorithm, spin), attempt, saltLength);
            byte[] hash = null;
            if (!hashIn.isEmpty()) {
                hash = algorithm != null ? hash(algorithm, salt, pw, spin, budget)
                        : engine.keyedBytes(label("hash", saltIn, hashIn, null, spin), attempt, hashLength);
            }
            salt64 = saltLength == 0 ? saltIn : Base64.getEncoder().encodeToString(salt);
            hash64 = hash == null ? hashIn : Base64.getEncoder().encodeToString(hash);
            boolean ok = (saltLength == 0 || clean(salt64, salt, saltBytesIn, engine))
                    && (hash == null || clean(hash64, hash, hashBytesIn, engine));
            if (ok || saltLength == 0 && algorithm != null) {
                break;                                       // nothing left to re-draw
            }
        }
        if (saltAt >= 0 && !saltIn.isEmpty()) {
            out.put(saltAt, salt64);
        }
        if (hashAt >= 0 && !hashIn.isEmpty()) {
            out.put(hashAt, hash64);
        }
    }

    /** The digest length of each computed {@code cryptAlgorithmSid}. */
    static final Map<Integer, Integer> LENGTHS = Map.of(3, 16, 4, 20, 12, 32, 13, 48, 14, 64);

    /** The computed id whose digest is {@code hash}'s length; 14 (SHA-512) when there is none. */
    static String sidFor(byte[] hash) {
        if (hash != null) {
            for (Map.Entry<Integer, Integer> en : new TreeMap<>(LENGTHS).entrySet()) {
                if (en.getValue() == hash.length) {
                    return Integer.toString(en.getKey());
                }
            }
        }
        return "14";
    }

    /** What a verifier no known password opens means for the run (warning-class, review H-2 finding 3). */
    @FunctionalInterface
    public interface Unknown {
        void regenerated() throws SanitizeException;
    }

    private static int index(XmlToken.Start e, String ns, String local) {
        if (local == null) {
            return -1;
        }
        List<XmlToken.Attr> as = e.attributes();
        for (int i = 0; i < as.size(); i++) {
            QName n = as.get(i).name();
            if (!as.get(i).declaration() && n.getLocalPart().equals(local) && n.getNamespaceURI().equals(ns)) {
                return i;
            }
        }
        return -1;
    }

    private static byte[] label(String role, String saltIn, String hashIn, String algorithm, int spin) {
        String s = "protection 1\u0000" + role + "\u0000" + saltIn + "\u0000" + (role.equals("hash") ? hashIn : "")
                + "\u0000" + (algorithm == null ? "" : algorithm) + "\u0000" + spin;
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** {@code xsd:base64Binary} (XML whitespace allowed): its bytes, or null when the value is not base64. */
    static byte[] base64(String v) {
        try {
            return Base64.getDecoder().decode(v.replaceAll("[ \t\r\n]", ""));
        } catch (IllegalArgumentException x) {
            return null;
        }
    }

    /**
     * Whether a generated value may be written: no input token or deny-list entry in its base64 or in its bytes read
     * as strict UTF-8 text (as a leak checker decodes a base64 run), and no input bytes reproduced.
     */
    private static boolean clean(String b64, byte[] bytes, byte[] input, ScrambleEngine engine) {
        if (!engine.tokenFree(b64) || input != null && Arrays.equals(bytes, input)) {
            return false;
        }
        try {
            CharSequence text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return engine.tokenFree(text);
        } catch (CharacterCodingException x) {
            return true;
        }
    }

    // ---- the algorithms ---------------------------------------------------------------------------------------------

    /**
     * The ISO password hash: {@code H0 = H(salt ‖ password)}, then {@code spin} times {@code Hn = H(Hn-1 ‖
     * LE32(n-1))}. {@code password} is already UTF-16LE. Ticks the run's budget, so {@code --timeout} holds.
     */
    static byte[] hash(String algorithm, byte[] salt, byte[] password, int spin, Budget budget)
            throws SanitizeException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException x) {
            throw new IllegalStateException("JDK digest missing", x);
        }
        md.update(salt);
        byte[] h = md.digest(password);
        byte[] it = new byte[4];
        for (int i = 0; i < spin; i++) {
            it[0] = (byte) i;
            it[1] = (byte) (i >>> 8);
            it[2] = (byte) (i >>> 16);
            it[3] = (byte) (i >>> 24);
            md.update(h);
            md.update(it);
            h = md.digest();
            if ((i & 0xFFFF) == 0xFFFF && budget != null) {
                budget.tick();
            }
        }
        return h;
    }

    /** [MS-OFFCRYPTO] 2.3.7.1: the 16-bit verifier of a password (method 1), from its characters' low bytes. */
    static int verifier16(String password) {
        byte[] b = new byte[password.length()];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) password.charAt(i);
        }
        return password.isEmpty() ? 0 : verifier16(b);
    }

    private static int verifier16(byte[] b) {
        int v = 0;
        for (int i = b.length - 1; i >= 0; i--) {
            v = rotate15(v) ^ (b[i] & 0xFF);
        }
        v = rotate15(v) ^ b.length;
        return v ^ 0xCE4B;
    }

    private static int rotate15(int v) {
        return (v << 1 & 0x7FFF) | (v >>> 14 & 1);
    }

    private static final int[] INITIAL_CODE = {0xE1F0, 0x1D0F, 0xCC9C, 0x84C0, 0x110C, 0x0E10, 0xF1CE, 0x313E,
            0x1872, 0xE139, 0xD40F, 0x84F9, 0x280C, 0xA96A, 0x4EC3};
    private static final int[][] MATRIX = {
            {0xAEFC, 0x4DD9, 0x9BB2, 0x2745, 0x4E8A, 0x9D14, 0x2A09},
            {0x7B61, 0xF6C2, 0xFDA5, 0xEB6B, 0xC6F7, 0x9DCF, 0x2BBF},
            {0x4563, 0x8AC6, 0x05AD, 0x0B5A, 0x16B4, 0x2D68, 0x5AD0},
            {0x0375, 0x06EA, 0x0DD4, 0x1BA8, 0x3750, 0x6EA0, 0xDD40},
            {0xD849, 0xA0B3, 0x5147, 0xA28E, 0x553D, 0xAA7A, 0x44D5},
            {0x6F45, 0xDE8A, 0xAD35, 0x4A4B, 0x9496, 0x390D, 0x721A},
            {0xEB23, 0xC667, 0x9CEF, 0x29FF, 0x53FE, 0xA7FC, 0x5FD9},
            {0x47D3, 0x8FA6, 0x0F6D, 0x1EDA, 0x3DB4, 0x7B68, 0xF6D0},
            {0xB861, 0x60E3, 0xC1C6, 0x93AD, 0x377B, 0x6EF6, 0xDDEC},
            {0x45A0, 0x8B40, 0x06A1, 0x0D42, 0x1A84, 0x3508, 0x6A10},
            {0xAA51, 0x4483, 0x8906, 0x022D, 0x045A, 0x08B4, 0x1168},
            {0x76B4, 0xED68, 0xCAF1, 0x85C3, 0x1BA7, 0x374E, 0x6E9C},
            {0x3730, 0x6E60, 0xDCC0, 0xA9A1, 0x4363, 0x86C6, 0x1DAD},
            {0x3331, 0x6662, 0xCCC4, 0x89A9, 0x0373, 0x06E6, 0x0DCC},
            {0x1021, 0x2042, 0x4084, 0x8108, 0x1231, 0x2462, 0x48C4}};

    /**
     * Word's legacy 32-bit key of a password ([MS-OFFCRYPTO] 2.3.7.4; ECMA-376 1st edition Part 4, 2.15.1.28) as Word
     * hashes it: eight upper-case hex digits of the key's bytes in reversed order. At most 15 characters count; each
     * gives its low byte, or its high byte when the low one is zero.
     */
    static String wordKey(String password) {
        String p = password.length() > 15 ? password.substring(0, 15) : password;
        if (p.isEmpty()) {
            return "00000000";
        }
        byte[] b = new byte[p.length()];
        for (int i = 0; i < b.length; i++) {
            char c = p.charAt(i);
            b[i] = (byte) ((c & 0xFF) != 0 ? c & 0xFF : c >>> 8);
        }
        int high = INITIAL_CODE[b.length - 1];
        for (int i = 0; i < b.length; i++) {
            int row = 15 - b.length + i;
            for (int bit = 0; bit < 7; bit++) {
                if ((b[i] & 1 << bit) != 0) {
                    high ^= MATRIX[row][bit];
                }
            }
        }
        int key = high << 16 | verifier16(b);
        return String.format(Locale.ROOT, "%02X%02X%02X%02X", key & 0xFF, key >>> 8 & 0xFF, key >>> 16 & 0xFF,
                key >>> 24 & 0xFF);
    }
}

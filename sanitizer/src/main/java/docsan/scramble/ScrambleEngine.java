package docsan.scramble;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.Uni;
import docsan.text.Units;

import javax.crypto.Mac;
import javax.crypto.ShortBufferException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * The one scramble engine of a run, shared by every handler at every nesting level (CONTRACT 1.7, PLAN.md 3b, 3c).
 *
 * <p><b>Draw.</b> A unit's output is drawn from the stream {@code HMAC-SHA-256(key, UTF-8(unit) ‖ 0x00 ‖ attempt ‖
 * counter)} (attempt and counter as 4-byte big-endian). Each letter and digit takes two bytes modulo its pool
 * ({@link Pools}); marks and everything else are copied. A leading zero stays zero and a leading non-zero digit
 * draws from the non-zero digits, also for a single digit (D13 item 7).
 *
 * <p><b>Pair scripts.</b> Every two adjacent letters of a pair script (CJK, kana, Hangul, Thai, ...) are a token,
 * and those scripts write whole phrases as one unit, so a whole-unit re-draw would rarely avoid every input pair.
 * Instead a letter that would form an input pair with the letter before it is re-drawn on its own, from a stream
 * keyed by the unit, the attempt and its position (deterministic): up to {@value #PAIR_SAMPLES} random picks, then
 * one pick from the letters of its pool that form no input pair after that letter (computed once per pool and
 * previous letter). When no such letter exists the
 * token rule cannot hold for this unit: the draw stops trying to meet it and the unit counts as exhausted.
 *
 * <p><b>Rules</b>, each result compared after NFC and lower-casing:
 * <ul>
 *   <li><i>Hard</i> (units of {@value #INJECTIVE_LETTERS} or more letters, CONTRACT 1.7 and D-04; identifiers):
 *       not the unit itself, and not the output of another unit (identifier: of another identifier of its kind).
 *       If {@value #MAX_ATTEMPTS} draws break them, the unit's output space is walked in keyed order for a free
 *       value; with none left the run fails with exit 70 ({@link ScrambleFailure}). A hard rule is never given
 *       up silently.</li>
 *   <li><i>Token</i>: no token of the {@link AvoidSet} (the input's tokens), no deny-list entry, not one of
 *       {@code http https ftp file mailto}. If every draw breaks this, the best draw stands and
 *       {@link #exhausted()} grows; the self-check then finds the token and the run ends with exit 7.</li>
 *   <li><i>Lone letter</i> (a unit of one letter, M1-5): never the letter itself when its pool has another letter;
 *       a hard rule, so the fall-back walk finds one. {@code TextCodec.hiddenLegacyWord} relies on it: a lone ASCII
 *       letter between kept bytes is never copied, so a word of another code page cannot survive through it.</li>
 *   <li><i>Soft</i> (shorter units, digit runs, constants): not the unit itself (two or more letters or digits),
 *       and not another output while fewer than half the outputs of the unit's shape (its sequence of pools) are
 *       taken. A short unit whose space is full may share an output or keep its value; that is no error.</li>
 * </ul>
 * A unit none of whose positions can change is returned as it is (counted only if it holds a token).
 *
 * <p><b>Memo.</b> One output per unit for the run (F7); the memo is only looked up, never iterated, and traversal
 * is in input order, so a seeded run is deterministic (O1).
 *
 * <p>Not thread-safe: one run, one thread.
 */
public final class ScrambleEngine {
    public static final int MAX_ATTEMPTS = 200;
    /** Units with this many letters or more must map injectively (CONTRACT 1.7, gate check D-04). */
    public static final int INJECTIVE_LETTERS = 4;
    /** Largest output space the fall-back walk enumerates. */
    static final long WALK_LIMIT = 1L << 22;

    /** Results that would form a URL scheme in running text (L-05 searches {@code scheme://host}). */
    static final Set<String> SCHEMES = Set.of("http", "https", "ftp", "file", "mailto");

    private static final byte DOMAIN_IDENT = 0x01;
    private static final byte DOMAIN_CONSTANT = 0x02;
    private static final byte DOMAIN_PAIR = 0x04;
    private static final byte DOMAIN_WALK = 0x06;
    private static final byte DOMAIN_MEMBER = 0x08;

    private final Mac mac;
    private final AvoidSet avoid;
    private final UserLists lists;
    private final Options.Numbers numbers;
    private final DateShift dates;
    private Pools pools = new Pools(Set.of());
    private boolean drawn;

    private final Map<String, String> memo = new HashMap<>();
    /** unit to the allowlist entry that kept it */
    private final Map<String, String> allowHit = new HashMap<>();
    /** allowlisted units, normalized, that a deny-list match covers somewhere in the run: scrambled everywhere */
    private final Set<String> revoked = new HashSet<>();
    private final Map<String, String> identMemo = new HashMap<>();
    private final Map<String, String> constMemo = new HashMap<>();
    /** every output of a unit, allowlisted unit or constant, normalized */
    private final Set<String> used = new HashSet<>();
    /** every identifier output, prefixed by its shape, normalized */
    private final Set<String> identsUsed = new HashSet<>();
    private final Map<String, Integer> perShape = new HashMap<>();
    private final SortedMap<String, Long> survivors = new TreeMap<>();
    private long exhausted;

    public ScrambleEngine(RunKey key, AvoidSet avoid, UserLists lists, Options.Numbers numbers, Options.Dates dates) {
        this.mac = key.newMac();
        this.avoid = avoid;
        this.lists = lists;
        this.numbers = numbers;
        this.dates = new DateShift(key, dates);
        used.addAll(lists.allowNormalized());
    }

    /** An engine with the contract's defaults and no user lists. */
    public ScrambleEngine(RunKey key, AvoidSet avoid) {
        this(key, avoid, UserLists.NONE, Options.DEFAULT_NUMBERS, Options.DEFAULT_DATES);
    }

    // ---- configuration ------------------------------------------------------------------------------------------

    /**
     * Restricts pools by the legacy charsets of the run (PLAN.md 3b "Encodings", {@link Pools}), so a unit maps to
     * the same output in a legacy-encoded member and a UTF-8 one. Called once, after pass 1 and before any draw.
     */
    public void restrictTo(Set<Charset> legacy) {
        if (drawn) {
            throw new IllegalStateException("restrictTo after the first draw");
        }
        pools = new Pools(legacy);
    }

    public UserLists lists() {
        return lists;
    }

    /** Cut points by unit (review M6-4), code point offsets; see {@link #cuts}. */
    private Map<String, int[]> cuts = Map.of();
    /** The cut points of the unit being drawn, or null. */
    private int[] cutsNow;

    /**
     * Added in review M6-4: where a unit's output will be read in two pieces. A base64 body wrapped into lines is
     * decoded line by line by a leak checker, so a word that straddles a line end is read as the part before the
     * break and the part after it. For a unit with cut points, a draw is accepted by the token rule only when, at
     * every cut, neither the part before nor the part after holds an input token (the same re-draw as for the whole
     * output: {@link #solve}). Called once, after pass 1 and before any draw.
     */
    public void cuts(Map<String, int[]> byUnit) {
        if (drawn) {
            throw new IllegalStateException("cuts after the first draw");
        }
        cuts = byUnit;
    }

    /** Positions that must change, by unit (H-4a), code point offsets; see {@link #differs}. */
    private Map<String, int[]> differs = Map.of();
    /** The unit being drawn and its positions that must change, or null. */
    private String unitNow;
    private int[] differNow;

    /**
     * Added in H-4a: for a unit that occurs in a text payload of a base64 body a leak checker reads as words, the
     * code point offsets whose output must differ from the unit's own character. A character that the scramble leaves
     * as it is, between bytes that stay (the closing {@code "}} of a JSON string, a markup delimiter), writes the
     * same three-byte group, so the same four base64 characters, and a word they spell is an input word in the output
     * (CONTRACT 1.7, C1). It is the lowest rule, as the "not the unit itself" rule of short units: a draw that meets
     * it is preferred, and when none does (a character with no alternative in its pool) the best draw stands.
     * Called once, after pass 1 and before any draw.
     */
    public void differs(Map<String, int[]> byUnit) {
        if (drawn) {
            throw new IllegalStateException("differs after the first draw");
        }
        differs = byUnit;
    }

    private boolean differOk(String res) {
        if (differNow == null) {
            return true;
        }
        int[] a = unitNow.codePoints().toArray();
        int[] b = res.codePoints().toArray();
        if (a.length != b.length) {
            return true;
        }
        for (int k : differNow) {
            if (k < a.length && a[k] == b[k]) {
                return false;
            }
        }
        return true;
    }

    /** Whether a value contains a deny-list entry: a handler must not keep such a value as structural. */
    public boolean denied(CharSequence value) {
        return lists.denied(value);
    }

    /**
     * Added in H-2: whether a value the tool generates itself (a password verifier's salt or hash, in base64) holds
     * no checkable input token and no deny-list entry, so it may be written as it is.
     */
    public boolean tokenFree(CharSequence value) {
        return !avoid.hitBy(value) && !lists.denied(value);
    }

    private static final byte DOMAIN_BYTES = 0x0A;

    /**
     * Added in H-2: {@code n} bytes keyed by the run and {@code label}: {@code HMAC(key, 0x0A ‖ label ‖ 0x00 ‖ attempt
     * ‖ counter)} block by block. The same label and attempt give the same bytes for the whole run (O1); another
     * run key gives others (O2). For bytes the format needs fresh (a password verifier's salt), never for text.
     */
    public byte[] keyedBytes(byte[] label, int attempt, int n) {
        byte[] out = new byte[n];
        Stream s = new Stream(new byte[] {DOMAIN_BYTES}, label, attempt);
        for (int i = 0; i < n; i += 2) {
            int v = s.getAsInt();
            out[i] = (byte) (v >>> 8);
            if (i + 1 < n) {
                out[i + 1] = (byte) v;
            }
        }
        return out;
    }

    /**
     * Outputs that hold an input token or a deny-list entry because no draw avoided it (PLAN.md risk R7). The
     * self-check fails such a run with exit 7; this count is for logs and tests (the report has no field for it).
     */
    public long exhausted() {
        return exhausted;
    }

    /** Allowlist entries (as written) and how often each kept a unit, sorted by entry. */
    public SortedMap<String, Long> allowlistSurvivors() {
        return Collections.unmodifiableSortedMap(survivors);
    }

    /** Distinct units scrambled or kept so far. */
    public int distinctUnits() {
        return memo.size();
    }

    /**
     * A deny-list entry wins over the allowlist (CONTRACT 1.1, D7), also when it spans or extends allowlisted units
     * ({@code Henrietta Blackwood}, {@code Corp.}; review M1-5-a finding 3). Finds the deny-list matches in
     * {@code text} (after {@link Uni#norm}) and revokes the allowlist for every allowlisted unit that overlaps one,
     * for the whole run, so the same unit still maps the same everywhere (F7). A handler calls this on every text of
     * a part before scrambling any of it. A unit already kept earlier in the run stays kept (its output is fixed);
     * the self-check then ends the run with exit 7. Returns the number of units newly revoked.
     *
     * <p>Units are normalized one at a time and joined with their normalized neighbours; NFC never composes across a
     * unit's edge (a unit ends where letters and marks end).
     */
    public int revokeAllowlistWithinDenied(CharSequence text) {
        List<String> deny = lists.denyNormalized();
        if (deny.isEmpty() || lists.allowNormalized().isEmpty()) {
            return 0;
        }
        int longest = 0;
        for (String d : deny) {
            longest = Math.max(longest, d.length());
        }
        int w = 2 * longest + 8;
        int[] newly = {0};
        Units.scan(text, (start, end, kind) -> {
            String unit = text.subSequence(start, end).toString();
            if (lists.allowEntry(unit) == null) {
                return;
            }
            String n = Uni.norm(unit);
            if (revoked.contains(n)) {
                return;
            }
            int ws = Math.max(0, start - w);
            if (ws > 0 && Character.isLowSurrogate(text.charAt(ws))) {
                ws--;
            }
            int we = Math.min(text.length(), end + w);
            if (we < text.length() && Character.isLowSurrogate(text.charAt(we))) {
                we++;
            }
            String before = Uni.norm(text.subSequence(ws, start));
            String joined = before + n + Uni.norm(text.subSequence(end, we));
            int us = before.length();
            int ue = us + n.length();
            for (String d : deny) {
                int at = joined.indexOf(d, Math.max(0, us - d.length() + 1));
                if (at >= 0 && at < ue) {
                    revoked.add(n);
                    newly[0]++;
                    return;
                }
            }
        });
        return newly[0];
    }

    // ---- text ---------------------------------------------------------------------------------------------------

    /** Scrambles {@code s} unit by unit; everything that is not a unit is copied. */
    public String text(CharSequence s) {
        StringBuilder out = new StringBuilder(s.length());
        int[] last = {0};
        Units.scan(s, (start, end, kind) -> {
            out.append(s, last[0], start);
            out.append(unit(s.subSequence(start, end).toString(), kind));
            last[0] = end;
        });
        out.append(s, last[0], s.length());
        return out.toString();
    }

    /**
     * The output of one unit: memoized, injective for units of four or more letters, never an input token unless
     * no draw can avoid it. Throws {@link ScrambleFailure} (exit 70) when an injective unit has no free output.
     */
    public String unit(String unit, Units.Kind kind) {
        String m = memo.get(unit);
        if (m != null) {
            String entry = allowHit.get(unit);
            if (entry != null) {
                survivors.merge(entry, 1L, Long::sum);
            }
            return m;
        }
        String entry = lists.allowEntry(unit);
        if (entry != null && !revoked.isEmpty() && revoked.contains(Uni.norm(unit))) {
            entry = null;
        }
        if (entry != null) {
            memo.put(unit, unit);
            allowHit.put(unit, entry);
            survivors.merge(entry, 1L, Long::sum);
            used.add(Uni.norm(unit));
            return unit;
        }
        drawn = true;
        Plan plan = plan(unit);
        String self = Uni.norm(unit);
        boolean injective = plan.letters >= INJECTIVE_LETTERS;
        boolean lone = plan.letters == 1 && plan.positions == 1;
        Integer taken = perShape.get(plan.shape);
        boolean unique = taken == null || taken * 2.0 < plan.capacity;
        Predicate<String> hard = injective ? n -> !n.equals(self) && !used.contains(n)
                : lone ? n -> !n.equals(self) : n -> true;
        Predicate<String> soft = injective ? n -> true
                : n -> !(plan.positions >= 2 && n.equals(self)) && !(unique && used.contains(n));
        cutsNow = cuts.get(unit);
        differNow = differs.get(unit);
        unitNow = unit;
        String res;
        try {
            res = solve(plan, new byte[0], utf8(unit), injective || lone, hard, soft);
        } finally {
            cutsNow = null;
            differNow = null;
            unitNow = null;
        }
        memo.put(unit, res);
        used.add(Uni.norm(res));
        perShape.merge(plan.shape, 1, Integer::sum);
        return res;
    }

    /**
     * Added in H-4a: whether a result with characters beyond ASCII has a token of the input in a single-byte reading of
     * its UTF-8 bytes. Pass 3 and a leak checker read a layer that is not valid UTF-8 (for example the text of a
     * document with percent escapes decoded to bytes) as Latin-1 and as windows-1252, and there a character such as
     * U+1ED1 (bytes E1 BB 91) is the three characters {@code á»‘}: the word it stood in is cut where those letters are
     * not letters ({@code wf}+U+1ED1+{@code edu} is read as {@code wfá} and {@code edu}), and a piece can be an input
     * token that the UTF-8 reading, which sees one word, does not hold. An ASCII result reads the same in every
     * layer; the check costs nothing there, and nothing when the input has no tokens.
     */
    private boolean singleByteHit(String res) {
        if (avoid.size() == 0) {
            return false;
        }
        boolean ascii = true;
        for (int i = 0; i < res.length() && ascii; i++) {
            ascii = res.charAt(i) < 0x80;
        }
        if (ascii) {
            return false;
        }
        byte[] b = res.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (avoid.hitBy(new String(b, java.nio.charset.StandardCharsets.ISO_8859_1))) {
            return true;
        }
        for (byte x : b) {
            if ((x & 0xFF) >= 0x80 && (x & 0xFF) <= 0x9F) {
                return avoid.hitBy(new String(b, WINDOWS_1252));
            }
        }
        return false;
    }

    private static final java.nio.charset.Charset WINDOWS_1252 = java.nio.charset.Charset.forName("windows-1252");

    /** Whether a result breaks a token rule: an input token, a deny-list entry or a URL scheme word. */
    private boolean tokenOk(String res, String normalized) {
        if (avoid.hitBy(res) || lists.deniedNormalized(normalized) || SCHEMES.contains(normalized)
                || singleByteHit(res)) {
            return false;
        }
        if (cutsNow != null) {
            int n = res.codePointCount(0, res.length());
            for (int k : cutsNow) {
                if (k <= 0 || k >= n) {
                    continue;
                }
                int i = res.offsetByCodePoints(0, k);
                if (avoid.hitBy(res.substring(0, i)) || avoid.hitBy(res.substring(i))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Draws until every rule holds; keeps the best draw otherwise (hard rules first, then token rules, then soft
     * ones). {@code hard} and {@code soft} take the normalized result.
     */
    private String solve(Plan plan, byte[] prefix, byte[] body, boolean hasHard, Predicate<String> hard,
                         Predicate<String> soft) {
        if (plan.capacity <= 1) {
            String fixed = plan.fixed();
            if (!tokenOk(fixed, Uni.norm(fixed))) {
                exhausted++;
            }
            return fixed;
        }
        String best = null;
        int bestScore = -1;
        boolean tokenHopeless = false;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            deadPair = false;
            String res = draw(plan, prefix, body, attempt);
            tokenHopeless |= deadPair;
            int score = score(res, hard, soft);
            if (score == 7 || tokenHopeless && (score & 5) == 5) {
                if (score != 7) {
                    exhausted++;
                }
                return res;
            }
            if (score > bestScore) {
                best = res;
                bestScore = score;
            }
        }
        if (hasHard && bestScore < 4) {
            best = walk(plan, prefix, body, hard, soft);
            bestScore = score(best, hard, soft);
        }
        if ((bestScore & 2) == 0) {
            exhausted++;
        }
        return best;
    }

    private int score(String res, Predicate<String> hard, Predicate<String> soft) {
        String n = Uni.norm(res);
        return (hard.test(n) ? 4 : 0) | (tokenOk(res, n) ? 2 : 0) | (soft.test(n) && differOk(res) ? 1 : 0);
    }

    /**
     * Enumerates the plan's output space from a keyed starting point and returns the best value that keeps the
     * hard rules; {@link ScrambleFailure} when there is none (or the space is too large to walk).
     */
    private String walk(Plan plan, byte[] prefix, byte[] body, Predicate<String> hard, Predicate<String> soft) {
        long size = (long) plan.capacity;
        if (plan.capacity > WALK_LIMIT) {
            throw failure(plan);
        }
        byte[] p = new byte[prefix.length + 1];
        p[0] = DOMAIN_WALK;
        System.arraycopy(prefix, 0, p, 1, prefix.length);
        Stream st = new Stream(p, body, 0);
        long start = Math.floorMod(((long) st.getAsInt() << 16 | st.getAsInt()), size);
        String best = null;
        int bestScore = -1;
        for (long i = 0; i < size; i++) {
            String res = plan.at(Math.floorMod(start + i, size));
            int score = score(res, hard, soft);
            if (score > bestScore) {
                best = res;
                bestScore = score;
                if (score == 7) {
                    break;
                }
            }
        }
        if (bestScore < 4) {
            throw failure(plan);
        }
        return best;
    }

    private static ScrambleFailure failure(Plan plan) {
        return new ScrambleFailure(new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.SCRAMBLE_SPACE_EXHAUSTED,
                plan.cps.length));
    }

    /**
     * What each position of a string may become ({@code choices[k]}, null where it is copied), whether it is a
     * pair-script letter, the shape key (pool ids), the number of possible outputs, the letters and the letters
     * plus digits it has.
     */
    private record Plan(int[] cps, int[][] choices, boolean[] pair, String shape, double capacity, int letters,
                        int positions) {
        String fixed() {
            return new String(cps, 0, cps.length);
        }

        /** The output with mixed-radix index {@code index} (position 0 varies fastest). */
        String at(long index) {
            StringBuilder b = new StringBuilder(cps.length + 4);
            long rest = index;
            for (int k = 0; k < cps.length; k++) {
                int[] c = choices[k];
                if (c == null) {
                    b.appendCodePoint(cps[k]);
                } else {
                    b.appendCodePoint(c[(int) (rest % c.length)]);
                    rest /= c.length;
                }
            }
            return b.toString();
        }
    }

    private Plan plan(String unit) {
        int n = unit.codePointCount(0, unit.length());
        int[][] choices = new int[n][];
        int[] cps = new int[n];
        boolean[] pair = new boolean[n];
        StringBuilder shape = new StringBuilder();
        double capacity = 1;
        int letters = 0;
        int positions = 0;
        int prev = -1;
        int k = 0;
        for (int i = 0; i < unit.length(); k++) {
            int cp = unit.codePointAt(i);
            cps[k] = cp;
            Pools.Pool p = null;
            Uni.Cls cls = Uni.cls(cp);
            if (cls.isLetter()) {
                letters++;
                positions++;
                pair[k] = cls == Uni.Cls.PAIR_LETTER;
                p = pools.letter(cp);
            } else if (cls == Uni.Cls.DIGIT) {
                positions++;
                boolean leading = prev < 0 || !Uni.isDigit(prev);
                if (!(leading && cp == Uni.digitBase(cp))) {
                    p = pools.digit(cp, leading);
                }
            }
            if (p != null) {
                choices[k] = p.cps;
                capacity *= p.size();
                shape.append(p.id).append(',');
            } else {
                shape.append("=,");
            }
            prev = cp;
            i += Character.charCount(cp);
        }
        return new Plan(cps, choices, pair, shape.toString(), capacity, letters, positions);
    }

    private Plan identPlan(Idents.Shape shape, String original) {
        int[][] choices = Idents.choices(shape, original, pools);
        int[] cps = original.codePoints().toArray();
        double capacity = 1;
        for (int[] c : choices) {
            if (c != null) {
                capacity *= c.length;
            }
        }
        return new Plan(cps, choices, new boolean[cps.length], "", capacity, 0, 0);
    }

    /** Marks an output as taken by another unit. For tests. */
    void reserveForTest(String output) {
        used.add(Uni.norm(output));
    }

    /** Attempt 0 of a unit's draw, before any rule is applied. For tests. */
    String firstDrawForTest(String unit) {
        return draw(plan(unit), new byte[0], utf8(unit), 0);
    }

    /**
     * Random picks tried for a pair-script letter before its full list of free successors is computed: in a large
     * pool (Han, Hangul) a free letter is found at once; a small saturated pool (kana, Thai) gets its list, cached.
     */
    static final int PAIR_SAMPLES = 16;

    /** Set by {@link #draw} when a pair-script letter had no successor free of input pairs. */
    private boolean deadPair;
    /** pool, then previous letter, to the pool's letters that form no input pair after it */
    private final Map<int[], Map<Integer, int[]>> successors = new IdentityHashMap<>();

    private int[] successors(int[] pool, int prev) {
        Map<Integer, int[]> byPrev = successors.computeIfAbsent(pool, p -> new HashMap<>());
        int[] ok = byPrev.get(prev);
        if (ok == null) {
            int n = 0;
            int[] tmp = new int[pool.length];
            for (int c : pool) {
                if (!avoid.contains(pairOf(prev, c))) {
                    tmp[n++] = c;
                }
            }
            ok = java.util.Arrays.copyOf(tmp, n);
            byPrev.put(prev, ok);
        }
        return ok;
    }

    /**
     * One draw: a stream value per changeable position. A pair-script letter that would form an input pair with the
     * pair-script letter before it (marks skipped) is re-drawn: random picks first, then the letters that form none
     * ({@link #successors}); when there are none it stays and {@link #deadPair} is set.
     */
    private String draw(Plan plan, byte[] prefix, byte[] body, int attempt) {
        Stream st = new Stream(prefix, body, attempt);
        StringBuilder b = new StringBuilder(plan.cps.length + 4);
        int prevPair = -1;
        for (int k = 0; k < plan.cps.length; k++) {
            int[] c = plan.choices[k];
            int out = c == null ? plan.cps[k] : c[Math.floorMod(st.getAsInt(), c.length)];
            if (plan.pair[k]) {
                if (c != null && prevPair >= 0 && avoid.size() > 0 && avoid.contains(pairOf(prevPair, out))) {
                    Stream local = new Stream(pairPrefix(prefix), pairBody(body, k), attempt);
                    int found = -1;
                    for (int t = 0; t < PAIR_SAMPLES && found < 0; t++) {
                        int cand = c[Math.floorMod(local.getAsInt(), c.length)];
                        if (!avoid.contains(pairOf(prevPair, cand))) {
                            found = cand;
                        }
                    }
                    if (found < 0) {
                        int[] ok = successors(c, prevPair);
                        if (ok.length == 0) {
                            deadPair = true;
                        } else {
                            found = ok[Math.floorMod(local.getAsInt(), ok.length)];
                        }
                    }
                    if (found >= 0) {
                        out = found;
                    }
                }
                prevPair = out;
            } else if (Uni.cls(plan.cps[k]) != Uni.Cls.MARK) {
                prevPair = -1;
            }
            b.appendCodePoint(out);
        }
        return b.toString();
    }

    private static String pairOf(int a, int b) {
        return new StringBuilder(4).appendCodePoint(a).appendCodePoint(b).toString();
    }

    private static byte[] pairPrefix(byte[] prefix) {
        byte[] p = new byte[prefix.length + 1];
        p[0] = DOMAIN_PAIR;
        System.arraycopy(prefix, 0, p, 1, prefix.length);
        return p;
    }

    private static byte[] pairBody(byte[] body, int position) {
        byte[] b = new byte[body.length + 5];
        System.arraycopy(body, 0, b, 0, body.length);
        b[body.length + 1] = (byte) (position >>> 24);
        b[body.length + 2] = (byte) (position >>> 16);
        b[body.length + 3] = (byte) (position >>> 8);
        b[body.length + 4] = (byte) position;
        return b;
    }

    // ---- numbers, names, identifiers, dates, constants -----------------------------------------------------------

    /**
     * A numeric lexeme: sign, separators, decimal point and the whole exponent stay; the mantissa's digit runs are
     * scrambled as units. Under {@code --numbers keep} the lexeme itself.
     */
    public String number(String lexeme) {
        if (numbers == Options.Numbers.KEEP) {
            return lexeme;
        }
        int e = Numbers.exponentStart(lexeme);
        return text(lexeme.substring(0, e)) + lexeme.substring(e);
    }

    /**
     * One component of a member name or URL path: the stem is scrambled as text and a known extension (the text
     * after the last dot, as Python's {@code Path.suffix} reads it) is kept; an unknown extension is scrambled too.
     */
    public String memberName(String component) {
        String ext = keptExtension(component);
        if (ext != null) {
            return text(component.substring(0, component.length() - ext.length() - 1)) + "." + ext;
        }
        return text(component);
    }

    /**
     * The extension {@link #memberName} keeps for {@code component} (without the dot, as written), or null when it
     * keeps none. Added in review M3-2-a2 so callers can record what is kept (the self-check must match the output).
     */
    public static String keptExtension(String component) {
        int dot = component.lastIndexOf('.');
        if (dot > 0 && dot < component.length() - 1
                && MemberExtensions.KNOWN.contains(component.substring(dot + 1).toLowerCase(Locale.ROOT))) {
            return component.substring(dot + 1);
        }
        return null;
    }

    /**
     * Another value for a member-name stem whose name collided with another member's (added in M2-2 for
     * {@code MemberNames}; nothing else changes): a value of the stem's {@link Idents.Shape#ALNUM} shape that
     * {@code free} accepts (it is given the value after NFC and lower-casing). Random keyed draws first, then the
     * shape's whole space in keyed order, so a free value is found whenever one exists; {@link ScrambleFailure}
     * (exit 70) only when none does. Prefers values that are not the stem itself and hold no input token; a value
     * that must break the token rule counts as exhausted (exit 7 in the self-check). Not memoized: the answer depends
     * on which names are free.
     */
    public String memberNameRedraw(String stem, java.util.function.Predicate<String> free) {
        drawn = true;
        String self = Uni.norm(stem);
        Plan plan = identPlan(Idents.Shape.ALNUM, stem);
        return solve(plan, new byte[] {DOMAIN_MEMBER}, utf8(stem), true, free, n -> !n.equals(self));
    }

    /**
     * An identifier regenerated in its shape: the same original gives the same result everywhere in the run, and
     * different originals of one shape give different results (a bijection where the space allows; exit 70 via
     * {@link ScrambleFailure} if it is full). An identifier with nothing that can change is returned as it is.
     */
    public String ident(Idents.Shape shape, String original) {
        String key = shape.ordinal() + "\u0000" + original;
        String m = identMemo.get(key);
        if (m != null) {
            return m;
        }
        drawn = true;
        String self = Uni.norm(original);
        String tag = shape.ordinal() + "\u0000";
        Plan plan = identPlan(shape, original);
        String res = solve(plan, new byte[] {DOMAIN_IDENT, (byte) shape.ordinal()}, utf8(original), true,
                n -> !identsUsed.contains(tag + n) && Idents.inBounds(shape, n), n -> !n.equals(self));
        identMemo.put(key, res);
        identsUsed.add(tag + Uni.norm(res));
        return res;
    }

    /**
     * A date or date-time moved by the run's offset ({@link DateShift}); its shape is kept. A value that does not
     * parse, or cannot move and keep its shape, is scrambled as a number (serials) or as text (ISO) instead, and
     * so is a result that would contain an input token.
     */
    public String dateTime(String isoOrSerial, DateShift.Form form) {
        if (dates.mode() == Options.Dates.KEEP) {
            return isoOrSerial;
        }
        String r = dates.shift(isoOrSerial, form, f -> unit(f, Units.Kind.DIGITS));
        if (r == null || avoid.hitBy(r)) {
            return form == DateShift.Form.ISO ? text(isoOrSerial) : number(isoOrSerial);
        }
        return r;
    }

    /**
     * Text the tool introduces itself (placeholder words, generated names): {@code preferred} when it contains no
     * input token or deny-list entry and is no other output; otherwise a scramble of it that satisfies those rules,
     * the same for the whole run.
     */
    public String constant(String preferred) {
        String m = constMemo.get(preferred);
        if (m != null) {
            return m;
        }
        String n0 = Uni.norm(preferred);
        String res = preferred;
        if (!tokenOk(preferred, n0) || used.contains(n0)) {
            drawn = true;
            res = solve(plan(preferred), new byte[] {DOMAIN_CONSTANT}, utf8(preferred), false, n -> true,
                    n -> !used.contains(n));
        }
        constMemo.put(preferred, res);
        used.add(Uni.norm(res));
        return res;
    }

    // ---- the keyed stream ---------------------------------------------------------------------------------------

    /** UTF-8, with an unpaired surrogate written as its three-byte form, so every string has a label. */
    static byte[] utf8(String s) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(s.length() + 8);
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (cp < 0x80) {
                o.write(cp);
            } else if (cp < 0x800) {
                o.write(0xC0 | cp >> 6);
                o.write(0x80 | cp & 0x3F);
            } else if (cp < 0x10000) {
                o.write(0xE0 | cp >> 12);
                o.write(0x80 | cp >> 6 & 0x3F);
                o.write(0x80 | cp & 0x3F);
            } else {
                o.write(0xF0 | cp >> 18);
                o.write(0x80 | cp >> 12 & 0x3F);
                o.write(0x80 | cp >> 6 & 0x3F);
                o.write(0x80 | cp & 0x3F);
            }
            i += Character.charCount(cp);
        }
        return o.toByteArray();
    }

    /**
     * Above this many bytes of {@code prefix ‖ body ‖ 0x00 ‖ attempt}, a stream MACs them once and clones that state for
     * each block (review M6-3-b 5c: one unit of 2 MB took minutes, every block re-reading the whole unit). The values
     * are the same either way.
     */
    private static final int CLONE_ABOVE = 512;

    /** {@code HMAC(key, prefix ‖ body ‖ 0x00 ‖ attempt ‖ counter)}, read two bytes at a time. */
    private final class Stream implements IntSupplier {
        private final byte[] head;
        private final byte[] block = new byte[32];
        private int counter;
        private int pos = 32;
        /** The MAC state after {@code head}, for a long head; null when the head is MACed again for every block. */
        private Mac after;

        Stream(byte[] prefix, byte[] body, int attempt) {
            head = new byte[prefix.length + body.length + 5];
            System.arraycopy(prefix, 0, head, 0, prefix.length);
            System.arraycopy(body, 0, head, prefix.length, body.length);
            int at = prefix.length + body.length;
            head[at] = 0;
            head[at + 1] = (byte) (attempt >>> 24);
            head[at + 2] = (byte) (attempt >>> 16);
            head[at + 3] = (byte) (attempt >>> 8);
            head[at + 4] = (byte) attempt;
            if (head.length > CLONE_ABOVE) {
                try {
                    Mac m = (Mac) mac.clone();
                    m.update(head);
                    after = m;
                } catch (CloneNotSupportedException e) {
                    after = null;                                   // a provider that cannot clone: the plain way
                }
            }
        }

        @Override
        public int getAsInt() {
            if (pos == 32) {
                Mac m = mac;
                if (after != null) {
                    try {
                        m = (Mac) after.clone();
                    } catch (CloneNotSupportedException e) {
                        throw new IllegalStateException(e);
                    }
                } else {
                    m.update(head);
                }
                m.update((byte) (counter >>> 24));
                m.update((byte) (counter >>> 16));
                m.update((byte) (counter >>> 8));
                m.update((byte) counter);
                try {
                    m.doFinal(block, 0);
                } catch (ShortBufferException e) {
                    throw new IllegalStateException(e);
                }
                counter++;
                pos = 0;
            }
            int v = (block[pos] & 0xFF) << 8 | (block[pos + 1] & 0xFF);
            pos += 2;
            return v;
        }
    }
}

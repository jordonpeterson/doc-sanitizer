package docsan.scramble;

import docsan.core.Options;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;
import docsan.text.Units;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** PLAN.md section 6, {@code scramble}: the engine's rules (3b, 3c). Inputs are invented. */
public class ScrambleEngineTest {
    static RunKey key(String seed) {
        return RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII));
    }

    static ScrambleEngine engine(String seed) {
        return new ScrambleEngine(key(seed), AvoidSet.EMPTY);
    }

    /** Distinct invented lower-case words of the given length. */
    static List<String> words(int count, int len, long seed) {
        Random r = new Random(seed);
        Set<String> out = new LinkedHashSet<>();
        while (out.size() < count) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < len; i++) {
                b.append((char) ('a' + r.nextInt(26)));
            }
            out.add(b.toString());
        }
        return new ArrayList<>(out);
    }

    @Test
    public void sameUnitSameOutputEverywhere() {
        ScrambleEngine e = engine("k");
        String a = e.unit("Kestrel", Units.Kind.WORD);
        Check.eq(a, e.unit("Kestrel", Units.Kind.WORD), "memo");
        String t = e.text("Kestrel, then Kestrel again.");
        Check.eq(a + ", " + e.unit("then", Units.Kind.WORD) + " " + a + " " + e.unit("again", Units.Kind.WORD) + ".",
                t, "text uses the same mapping");
        Check.eq(7, a.length(), "length");
        Check.isFalse(a.equals("Kestrel"), "changed");
    }

    @Test
    public void differentUnitsOfFourOrMoreLettersGiveDifferentOutputs() {
        ScrambleEngine e = engine("inj");
        Set<String> outs = new HashSet<>();
        Set<String> folded = new HashSet<>();
        List<String> in = words(3000, 4, 1);
        for (String w : in) {
            String o = e.unit(w, Units.Kind.WORD);
            outs.add(o);
            folded.add(Uni.norm(o));
        }
        // case variants of a word are different units too
        for (String w : in.subList(0, 200)) {
            String up = w.substring(0, 1).toUpperCase() + w.substring(1);
            folded.add(Uni.norm(e.unit(up, Units.Kind.WORD)));
        }
        Check.eq(3000, outs.size(), "distinct outputs");
        Check.eq(3200, folded.size(), "distinct after case folding");
        Check.eq(0, e.exhausted(), "no exhausted draw");
    }

    @Test
    public void aUnitOfTwoOrMoreNeverMapsToItself() {
        ScrambleEngine e = engine("self");
        for (String w : words(600, 2, 2)) {
            Check.isFalse(Uni.norm(e.unit(w, Units.Kind.WORD)).equals(w), "word " + w);
        }
        for (int i = 10; i < 100; i++) {
            String d = Integer.toString(i);
            Check.isFalse(e.unit(d, Units.Kind.DIGITS).equals(d), "digits " + d);
        }
        Check.eq(0, e.exhausted(), "no exhausted draw");
    }

    @Test
    public void noOutputContainsAnAvoidedToken() {
        List<String> in = words(400, 5, 3);
        // Avoid the input and, for a second engine, every output the first one gave.
        ScrambleEngine first = new ScrambleEngine(key("avoid"), AvoidSet.ofText(String.join(" ", in)));
        List<String> firstOut = new ArrayList<>();
        for (String w : in) {
            String o = first.unit(w, Units.Kind.WORD);
            Check.isFalse(AvoidSet.ofText(String.join(" ", in)).hitBy(o), "input token in output " + w);
            firstOut.add(o);
        }
        AvoidSet both = AvoidSet.ofText(String.join(" ", in), String.join(" ", firstOut));
        ScrambleEngine second = new ScrambleEngine(key("avoid"), both);
        for (int i = 0; i < in.size(); i++) {
            String o = second.unit(in.get(i), Units.Kind.WORD);
            Check.isFalse(both.hitBy(o), "avoided token in output");
            Check.isFalse(o.equals(firstOut.get(i)), "re-drawn");
        }
        Check.eq(0, second.exhausted(), "no exhausted draw");
    }

    @Test
    public void exhaustedDrawsAreCounted() {
        // Every three-letter lower-case word is an input token: "xyz" cannot avoid them.
        Set<String> all = new HashSet<>();
        for (char a = 'a'; a <= 'z'; a++) {
            for (char b = 'a'; b <= 'z'; b++) {
                for (char c = 'a'; c <= 'z'; c++) {
                    all.add("" + a + b + c);
                }
            }
        }
        // Words spelled with a-f only are no tokens below six letters; deny those letters so no draw is free.
        UserLists noHex;
        try {
            noHex = UserLists.parse(null, "a\nb\nc\nd\ne\nf\n".getBytes(StandardCharsets.UTF_8));
        } catch (docsan.core.SanitizeException ex) {
            throw new AssertionError(ex);
        }
        ScrambleEngine e = new ScrambleEngine(key("x"), AvoidSet.of(all), noHex, Options.Numbers.SCRAMBLE_DIGITS,
                Options.Dates.SHIFT_PER_RUN);
        String o = e.unit("xyz", Units.Kind.WORD);
        Check.eq(3, o.length(), "length");
        Check.eq(1, e.exhausted(), "exhausted");
        Check.eq(o, e.unit("xyz", Units.Kind.WORD), "still memoized");
    }

    @Test
    public void twoKeysDifferOneKeyRepeats() {
        List<String> in = words(200, 6, 4);
        ScrambleEngine a = engine("one");
        ScrambleEngine b = engine("one");
        ScrambleEngine c = engine("two");
        int same = 0;
        for (String w : in) {
            String x = a.unit(w, Units.Kind.WORD);
            Check.eq(x, b.unit(w, Units.Kind.WORD), "same key, same output");
            if (x.equals(c.unit(w, Units.Kind.WORD))) {
                same++;
            }
        }
        Check.eq(0, same, "other key, other outputs");
        ScrambleEngine r1 = new ScrambleEngine(RunKey.random(), AvoidSet.EMPTY);
        ScrambleEngine r2 = new ScrambleEngine(RunKey.random(), AvoidSet.EMPTY);
        Check.isFalse(r1.text("Quarterly validation protocol").equals(r2.text("Quarterly validation protocol")),
                "fresh keys differ");
    }

    @Test
    public void digitRulesLeadingZeroAndLength() {
        ScrambleEngine e = engine("digits");
        Check.eq("0", e.unit("0", Units.Kind.DIGITS), "single zero stays");
        for (int i = 1; i <= 9; i++) {
            String o = e.unit(Integer.toString(i), Units.Kind.DIGITS);
            Check.isTrue(o.length() == 1 && o.charAt(0) >= '1' && o.charAt(0) <= '9', "non-zero single digit " + i);
        }
        Random r = new Random(5);
        for (int n = 0; n < 500; n++) {
            int len = 2 + r.nextInt(10);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < len; i++) {
                b.append((char) ('0' + r.nextInt(10)));
            }
            String in = b.toString();
            String o = e.unit(in, Units.Kind.DIGITS);
            Check.eq(in.length(), o.length(), "length " + in);
            Check.eq(in.charAt(0) == '0', o.charAt(0) == '0', "leading zero " + in);
            Check.isTrue(o.chars().allMatch(ch -> ch >= '0' && ch <= '9'), "digits " + in);
        }
        Check.eq("٠", e.unit("٠", Units.Kind.DIGITS), "arabic-indic zero stays");
        String ar = e.unit("١٢٣٤٥٦٧", Units.Kind.DIGITS);
        Check.isTrue(ar.codePoints().allMatch(cp -> cp >= 0x660 && cp <= 0x669) && ar.charAt(0) != 0x660,
                "same digit block, non-zero lead");
    }

    @Test
    public void shortDigitRunsDoNotExhaust() {
        ScrambleEngine e = engine("many");
        Set<String> outs = new HashSet<>();
        for (int i = 10; i < 100; i++) {
            outs.add(e.unit(Integer.toString(i), Units.Kind.DIGITS));
        }
        Check.eq(0, e.exhausted(), "no exhausted draw");
        Check.isTrue(outs.size() > 45, "mostly distinct: " + outs.size());
    }

    @Test
    public void neverAUrlScheme() {
        Check.eq(Set.of("http", "https", "ftp", "file", "mailto"), ScrambleEngine.SCHEMES, "schemes");
        // Find three-letter units whose first draw is "ftp" and check that the engine re-draws them.
        int found = 0;
        List<String> all = words(17576, 3, 6);   // every three-letter lower-case word
        for (int s = 0; s < 20 && found == 0; s++) {
            RunKey k = key("scheme" + s);
            ScrambleEngine probe = new ScrambleEngine(k, AvoidSet.EMPTY);
            for (String w : all) {
                if (probe.firstDrawForTest(w).equals("ftp")) {
                    found++;
                    String o = new ScrambleEngine(k, AvoidSet.EMPTY).unit(w, Units.Kind.WORD);
                    Check.isFalse(o.equals("ftp"), "re-drawn from ftp");
                    Check.eq(3, o.length(), "length");
                }
            }
        }
        Check.isTrue(found >= 1, "a unit drawing ftp first exists");
    }

    @Test
    public void notASubstitutionCipher() {
        // The L-09 measure of gate/evaluate.py: per source letter, the share of its most frequent output letter.
        ScrambleEngine e = engine("l09");
        Map<Character, Map<Character, Integer>> chars = new HashMap<>();
        for (String w : words(500, 7, 7)) {
            String o = e.unit(w, Units.Kind.WORD);
            for (int i = 0; i < w.length(); i++) {
                chars.computeIfAbsent(w.charAt(i), c -> new HashMap<>()).merge(o.charAt(i), 1, Integer::sum);
            }
        }
        double sum = 0;
        int rated = 0;
        for (Map<Character, Integer> m : chars.values()) {
            int total = m.values().stream().mapToInt(Integer::intValue).sum();
            if (total >= 8) {
                sum += (double) m.values().stream().mapToInt(Integer::intValue).max().orElse(0) / total;
                rated++;
            }
        }
        Check.isTrue(rated >= 5, "enough letters rated");
        Check.isTrue(sum / rated < 0.9, "mean agreement " + sum / rated);
        Check.isTrue(sum / rated < 0.2, "far from a substitution: " + sum / rated);
    }

    @Test
    public void charsetRestriction() {
        Charset sjis = Charset.forName("Shift_JIS");
        Charset cp1252 = Charset.forName("windows-1252");
        for (int k = 0; k < 20; k++) {
            ScrambleEngine e = engine("cs" + k);
            e.restrictTo(Set.of(sjis));
            String o = e.text("東京都市 こんにちは Привет");
            Check.isTrue(sjis.newEncoder().canEncode(o), "Shift_JIS encodable");
            Check.eq(Uni.mask(o), Uni.mask("東京都市 こんにちは Привет"), "mask");

            ScrambleEngine w = engine("cs" + k);
            w.restrictTo(Set.of(cp1252));
            String m = w.text("Müller Résumé naïve façade ŝŷ");
            Check.isTrue(cp1252.newEncoder().canEncode(m.substring(0, 26)), "windows-1252 encodable");
            Check.eq(Uni.mask(m), Uni.mask("Müller Résumé naïve façade ŝŷ"), "mask");
        }
        for (int k = 0; k < 20; k++) {
            ScrambleEngine both = engine("both" + k);
            both.restrictTo(Set.of(sjis, cp1252));
            String in = "東京都の山田です Привет Ян Ж あい ภาษาไทย café";
            String o = both.text(in);
            Check.eq(Uni.mask(in), Uni.mask(o), "mask");
            List<Units.Unit> ui = Units.units(in);
            for (Units.Unit u : ui) {
                if (u.end() - u.start() >= 2) {
                    Check.isFalse(u.text(in).equals(u.text(o)), "unit scrambled under restriction: " + u);
                }
            }
            Check.isTrue(sjis.newEncoder().canEncode(o.substring(0, 8)), "Japanese stays Shift_JIS encodable");
            Check.isTrue(cp1252.newEncoder().canEncode(o.substring(o.length() - 4)), "café stays windows-1252");
        }
        ScrambleEngine late = engine("late");
        late.text("word");
        Check.fails(IllegalStateException.class, () -> late.restrictTo(Set.of(sjis)), "after a draw");
    }

    /**
     * M1-5: a unit of one letter never maps to itself when its pool has another letter, also under a legacy
     * restriction. {@code TextCodec.hiddenLegacyWord} relies on it for lone ASCII letters.
     */
    @Test
    public void aLoneLetterNeverMapsToItself() {
        Charset[] restrict = {null, Charset.forName("windows-1252"), Charset.forName("Shift_JIS")};
        StringBuilder letters = new StringBuilder();
        for (char c = 'a'; c <= 'z'; c++) {
            letters.append(c).append(Character.toUpperCase(c));
        }
        letters.append("éÉжЖωｱ東あア");
        for (int k = 0; k < 60; k++) {
            ScrambleEngine e = engine("lone" + k);
            Charset cs = restrict[k % 3];
            if (cs != null) {
                e.restrictTo(Set.of(cs));
            }
            for (int i = 0; i < letters.length(); i++) {
                String c = String.valueOf(letters.charAt(i));
                if (cs != null && !cs.newEncoder().canEncode(c)) {
                    continue;
                }
                Check.isFalse(e.unit(c, Units.Kind.WORD).equals(c), "lone " + c + ", key " + k + ", " + cs);
            }
            Check.eq(0, e.exhausted(), "no exhausted draw");
        }
    }

    @Test
    public void aLetterWithoutAlternativeStays() {
        ScrambleEngine e = engine("micro");
        Check.eq("µ", e.text("µ"), "micro sign");
        String o = e.text("37°C ±5 µg");
        Check.eq("°", o.substring(2, 3), "degree");
        Check.eq('µ', o.charAt(8), "micro sign in a unit");
        Check.isFalse(o.charAt(9) == 'g' && o.charAt(3) == 'C' && o.substring(0, 2).equals("37"), "rest changes");
    }

    @Test
    public void numbersKeepShape() {
        ScrambleEngine e = engine("num");
        String o = e.number("-1,234,567.89");
        Check.isTrue(o.matches("-[1-9],\\d{3},\\d{3}\\.\\d{2}"), "grouped " + o);
        Check.isTrue(e.number("-0.5").matches("-0\\.[1-9]"), "small");
        Check.isTrue(e.number("1e10").matches("[1-9]e10"), "exponent kept");
        Check.isTrue(e.number("1.5E+10").matches("[1-9]\\.[1-9]E\\+10"), "exponent with sign");
        Check.eq(e.text("1,234"), e.number("1,234"), "same mapping as text");
        Check.isFalse(e.number("1234567").equals("1234567"), "changed");
        ScrambleEngine keep = new ScrambleEngine(key("num"), AvoidSet.EMPTY, UserLists.NONE, Options.Numbers.KEEP,
                Options.Dates.SHIFT_PER_RUN);
        Check.eq("-1,234,567.89", keep.number("-1,234,567.89"), "--numbers keep");
    }

    @Test
    public void exponentStart() {
        Check.eq(1, Numbers.exponentStart("1e10"), "1e10");
        Check.eq(3, Numbers.exponentStart("1.5E+10"), "1.5E+10");
        Check.eq(2, Numbers.exponentStart("1.e-3"), "1.e-3");
        Check.eq(4, Numbers.exponentStart("1234"), "no exponent");
        Check.eq(4, Numbers.exponentStart("abe5"), "not after a digit");
    }

    @Test
    public void memberNames() {
        ScrambleEngine e = engine("names");
        String o = e.memberName("Report_final(2).docx");
        Check.isTrue(o.endsWith(".docx"), "extension kept");
        Check.eq(e.text("Report_final(2)") + ".docx", o, "stem as text");
        Check.isTrue(e.memberName("photo.PNG").endsWith(".PNG"), "case kept");
        String odd = e.memberName("notes.kestrel");
        Check.isFalse(odd.endsWith(".kestrel"), "unknown extension scrambled");
        Check.eq(e.text(".hidden"), e.memberName(".hidden"), "leading dot: no suffix");
    }

    @Test
    public void identsKeepShape() {
        ScrambleEngine e = engine("ids");
        String rsid = e.ident(Idents.Shape.HEX, "00A1CBE3");
        Check.isTrue(rsid.matches("[0-9A-F]{8}"), "rsid " + rsid);
        Check.isFalse(rsid.equals("00A1CBE3"), "changed");
        Check.eq(rsid, e.ident(Idents.Shape.HEX, "00A1CBE3"), "memo");
        Check.isTrue(e.ident(Idents.Shape.HEX, "deadbeef01").matches("[0-9a-f]{10}"), "lower case kept");
        String g = e.ident(Idents.Shape.GUID, "{3F2504E0-4F89-41D3-9A0C-0305E82C3301}");
        Check.isTrue(g.matches("\\{[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-9[0-9A-F]{3}-[0-9A-F]{12}}"), "guid " + g);
        String d = e.ident(Idents.Shape.DECIMAL, "0012345678");
        Check.isTrue(d.matches("0\\d{9}"), "decimal " + d);
        String a = e.ident(Idents.Shape.ALNUM, "AB-12cd");
        Check.isTrue(a.matches("[A-Z]{2}-[1-9]\\d[a-z]{2}"), "alnum " + a);
        Set<String> outs = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            outs.add(e.ident(Idents.Shape.HEX, String.format("%08X", i * 7919)));
        }
        Check.eq(2000, outs.size(), "distinct");
        AvoidSet av = AvoidSet.ofText("123456 654321");
        ScrambleEngine f = new ScrambleEngine(key("ids"), av);
        for (int i = 0; i < 200; i++) {
            Check.isFalse(av.hitBy(f.ident(Idents.Shape.DECIMAL, String.format("%06d", 100000 + i))), "avoid");
        }
    }

    @Test
    public void constants() {
        ScrambleEngine e = new ScrambleEngine(key("c"), AvoidSet.ofText("Kestrel Harbour"));
        Check.eq("Placeholder", e.constant("Placeholder"), "no conflict: kept");
        String c = e.constant("Kestrel");
        Check.isFalse(c.equals("Kestrel"), "input token: re-drawn");
        Check.eq(Uni.mask("Kestrel"), Uni.mask(c), "same shape");
        Check.eq(c, e.constant("Kestrel"), "memo");
        Check.isFalse(e.unit("Placeholder", Units.Kind.WORD).equalsIgnoreCase("Placeholder"),
                "a unit never maps onto a constant");
    }

    /** Every pair of adjacent letters of a pair script is a token: a long phrase unit must avoid them all. */
    @Test
    public void longPairScriptUnitsAvoidInputPairs() {
        for (int[] range : new int[][] {{0x0E01, 0x0E2E, 30}, {0x3041, 0x3096, 25}}) {
            List<Integer> letters = new ArrayList<>();
            for (int c = range[0]; c <= range[1]; c++) {
                if (Uni.isLetter(c)) {
                    letters.add(c);
                }
            }
            Random r = new Random(42);
            Set<String> pairs = new HashSet<>();
            for (int x : letters) {
                for (int y : letters) {
                    if (r.nextDouble() < 0.3) {
                        pairs.add(new StringBuilder().appendCodePoint(x).appendCodePoint(y).toString());
                    }
                }
            }
            AvoidSet avoid = AvoidSet.of(pairs);
            ScrambleEngine e = new ScrambleEngine(key("pairs"), avoid);
            for (int i = 0; i < 200; i++) {
                StringBuilder u = new StringBuilder();
                for (int k = 0; k < range[2]; k++) {
                    u.appendCodePoint(letters.get(r.nextInt(letters.size())));
                }
                String o = e.unit(u.toString(), Units.Kind.WORD);
                Check.isFalse(avoid.hitBy(o), "input pair in output");
                Check.eq(Uni.mask(u), Uni.mask(o), "mask");
            }
            Check.eq(0, e.exhausted(), "exhausted");
            ScrambleEngine again = new ScrambleEngine(key("pairs"), avoid);
            Random r2 = new Random(7);
            StringBuilder u = new StringBuilder();
            for (int k = 0; k < range[2]; k++) {
                u.appendCodePoint(letters.get(r2.nextInt(letters.size())));
            }
            Check.eq(new ScrambleEngine(key("pairs"), avoid).unit(u.toString(), Units.Kind.WORD),
                    again.unit(u.toString(), Units.Kind.WORD), "deterministic");
        }
    }

    /** Every hiragana pair occurs in the input: no output can avoid them, and finding that out must be quick. */
    @Test
    public void saturatedPairPoolFailsFast() {
        List<Integer> letters = new ArrayList<>();
        for (int c = 0x3041; c <= 0x309F; c++) {   // the whole Hiragana block pool, ゟ included
            if (Uni.isLetter(c)) {
                letters.add(c);
            }
        }
        for (double f : new double[] {1.0, 0.995}) {
            Random r = new Random(3);
            Set<String> pairs = new HashSet<>();
            for (int x : letters) {
                for (int y : letters) {
                    if (r.nextDouble() < f) {
                        pairs.add(new StringBuilder().appendCodePoint(x).appendCodePoint(y).toString());
                    }
                }
            }
            ScrambleEngine e = new ScrambleEngine(key("saturated"), AvoidSet.of(pairs));
            long t0 = System.nanoTime();
            for (int i = 0; i < 200; i++) {
                StringBuilder u = new StringBuilder();
                for (int k = 0; k < 25; k++) {
                    u.appendCodePoint(letters.get(r.nextInt(letters.size())));
                }
                String o = e.unit(u.toString(), Units.Kind.WORD);
                Check.eq(Uni.mask(u), Uni.mask(o), "mask");
                Check.isFalse(o.equals(u.toString()), "still scrambled");
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Check.isTrue(ms < 3000, "200 saturated units at f=" + f + " took " + ms + " ms");
            Check.isTrue(e.exhausted() > 150, "counted as exhausted: " + e.exhausted());
        }
    }

    private static final int[] LT = {0x01C5, 0x01C8, 0x01CB, 0x01F2};

    private static List<String> ltUnits() {
        List<String> out = new ArrayList<>();
        for (int x : LT) {
            for (int y : LT) {
                for (int z : LT) {
                    for (int w : LT) {
                        out.add(new String(new int[] {x, y, z, w}, 0, 4));
                    }
                }
            }
        }
        return out;
    }

    /** CONTRACT 1.7 / D-04: units of four or more letters stay distinct even when their pools are tiny. */
    @Test
    public void fourLetterUnitsStayInjectiveInTinySpaces() {
        for (int k = 0; k < 10; k++) {
            ScrambleEngine e = engine("lt" + k);
            Set<String> outs = new HashSet<>();
            List<String> units = ltUnits();
            for (String u : units.subList(0, 200)) {
                String o = e.unit(u, Units.Kind.WORD);
                Check.isFalse(o.equals(u), "changed");
                Check.isTrue(outs.add(o), "distinct");
            }
        }
    }

    /** No free output left for a four-letter unit: exit 70, not a silent collision. */
    @Test
    public void exhaustedFourLetterSpaceIsAnInternalError() {
        ScrambleEngine e = engine("full");
        List<String> units = ltUnits();
        String last = units.get(17);
        for (String u : units) {
            if (!u.equals(last)) {
                e.reserveForTest(u);
            }
        }
        ScrambleFailure f = Check.fails(ScrambleFailure.class, () -> e.unit(last, Units.Kind.WORD), "full space");
        Check.eq(docsan.core.ExitCode.INTERNAL_ERROR, f.reason().code(), "exit 70");
        Check.eq(null, f.getMessage(), "no text");
    }

    /** Units below four letters and digit runs may share outputs once their space fills; that is no error. */
    @Test
    public void shortUnitsMayShareWithoutError() {
        ScrambleEngine e = engine("short");
        for (int x : LT) {
            for (int y : LT) {
                e.unit(new String(new int[] {x, y}, 0, 2), Units.Kind.WORD);
            }
        }
        for (int i = 0; i < 1000; i++) {
            e.unit(String.format("%03d", i), Units.Kind.DIGITS);
        }
        Check.eq(0, e.exhausted(), "not counted: no token or deny hit");
    }

    @Test
    public void decimalIdentsAreABijection() {
        for (int k = 0; k < 500; k++) {
            ScrambleEngine e = engine("id" + k);
            Set<String> one = new HashSet<>();
            for (int i = 1; i <= 9; i++) {
                Check.isTrue(one.add(e.ident(Idents.Shape.DECIMAL, Integer.toString(i))), "1..9 distinct, key " + k);
            }
            Set<String> two = new HashSet<>();
            for (int i = 10; i <= 99; i++) {
                String o = e.ident(Idents.Shape.DECIMAL, Integer.toString(i));
                Check.isTrue(o.matches("[1-9][0-9]"), "shape");
                Check.isTrue(two.add(o), "10..99 distinct, key " + k);
            }
            Check.eq("0", e.ident(Idents.Shape.DECIMAL, "0"), "zero stays");
            Check.eq(0, e.exhausted(), "nothing exhausted");
        }
    }

    @Test
    public void fasterThanAMillisecondPerUnit() {
        ScrambleEngine e = engine("speed");
        List<String> in = words(20000, 8, 9);
        long t0 = System.nanoTime();
        for (String w : in) {
            e.unit(w, Units.Kind.WORD);
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < 20000, "20000 units in " + ms + " ms");
    }
}

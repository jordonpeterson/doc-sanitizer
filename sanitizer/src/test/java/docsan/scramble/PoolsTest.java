package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;
import docsan.text.Units;

import java.nio.charset.Charset;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** PLAN.md 3c: pools keep category, name word and (where large enough) block; Tangut stays apart (gate-issues/009). */
public class PoolsTest {
    /** Every letter of Unicode: its pool holds only letters with its mask and its pool word. */
    @Test
    public void everyPoolKeepsTheMask() {
        Pools pools = new Pools(Set.of());
        Map<Pools.Pool, Boolean> checked = new IdentityHashMap<>();
        int letters = 0;
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            if (!Uni.isLetter(cp)) {
                continue;
            }
            letters++;
            Pools.Pool p = pools.letter(cp);
            if (p == null) {
                continue;
            }
            String mask = Uni.mask(cp);
            String word = Pools.poolWord(cp);
            if (checked.put(p, Boolean.TRUE) == null) {
                Check.isTrue(p.size() >= Pools.MIN_POOL, "pool size at U+" + Integer.toHexString(cp));
                for (int c : p.cps) {
                    if (!mask.equals(Uni.mask(c)) || !word.equals(Pools.poolWord(c))) {
                        throw new AssertionError("U+" + Integer.toHexString(cp) + " pool holds U+"
                                + Integer.toHexString(c));
                    }
                }
            } else {
                Check.eq(mask, Uni.mask(p.cps[0]), "shared pool mask at U+" + Integer.toHexString(cp));
            }
        }
        Check.isTrue(letters > 100_000, "letters seen: " + letters);
    }

    @Test
    public void blockPoolsKeepEncodedLength() {
        Pools pools = new Pools(Set.of());
        for (int cp : new int[] {'a', 'Z', 'é', 'ß', 'Ж', 'ω', '東', 'あ', 'ア', '한', 'ب', 'ש', 'ก', 'Ｆ', 0x20000}) {
            Pools.Pool p = pools.letter(cp);
            Check.isTrue(p != null && p.size() >= Pools.MIN_BLOCK_POOL, "block pool at U+" + Integer.toHexString(cp));
            int len = new String(Character.toChars(cp)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            for (int c : p.cps) {
                Check.eq(Character.UnicodeBlock.of(cp), Character.UnicodeBlock.of(c), "same block");
                Check.eq(len, new String(Character.toChars(c)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                        "same UTF-8 length");
            }
        }
        Check.eq(26, pools.letter('q').size(), "a-z");
        Check.isTrue(pools.letter('µ') == null, "micro sign has no alternative");
    }

    @Test
    public void tangutIdeographsAndComponentsStayApart() {
        Check.eq(Pools.TANGUT_IDEOGRAPH, Pools.poolWord(0x17000), "ideograph");
        Check.eq(Pools.TANGUT_IDEOGRAPH, Pools.poolWord(0x18D00), "supplement ideograph");
        Check.eq("TANGUT", Pools.poolWord(0x18800), "component");
        Pools pools = new Pools(Set.of());
        for (int cp : new int[] {0x17000, 0x187F7, 0x18D00, 0x18D08}) {
            for (int c : pools.letter(cp).cps) {
                Character.UnicodeBlock b = Character.UnicodeBlock.of(c);
                Check.isTrue(b == Character.UnicodeBlock.TANGUT || b == Character.UnicodeBlock.TANGUT_SUPPLEMENT,
                        "ideograph to ideograph");
            }
        }
        for (int c : pools.letter(0x18800).cps) {
            Check.eq(Character.UnicodeBlock.TANGUT_COMPONENTS, Character.UnicodeBlock.of(c), "component to component");
        }
        // even when widened beyond the block
        for (int c : Pools.wordPool(0x18D00)) {
            Check.isTrue(Character.UnicodeBlock.of(c) != Character.UnicodeBlock.TANGUT_COMPONENTS, "widened");
        }
        ScrambleEngine e = ScrambleEngineTest.engine("tangut");
        String in = new StringBuilder().appendCodePoint(0x17001).appendCodePoint(0x18D02).appendCodePoint(0x18801)
                .toString();
        String out = e.unit(in, Units.Kind.WORD);
        Check.eq(Character.UnicodeBlock.TANGUT, Character.UnicodeBlock.of(out.codePointAt(0)), "first");
        Check.eq(Character.UnicodeBlock.TANGUT_SUPPLEMENT, Character.UnicodeBlock.of(out.codePointAt(2)), "second");
        Check.eq(Character.UnicodeBlock.TANGUT_COMPONENTS, Character.UnicodeBlock.of(out.codePointAt(4)), "third");
    }

    @Test
    public void smallBlockPoolsWiden() {
        // Latin titlecase digraphs: 4 in Latin Extended-B, fewer than 8, so the pool is every Lt LATIN letter.
        Pools pools = new Pools(Set.of());
        Pools.Pool p = pools.letter(0x01C5);
        Check.isTrue(p != null && p.size() >= Pools.MIN_POOL, "widened pool");
        Check.eq(Pools.wordPool(0x01C5).length, p.size(), "is the word pool");
    }

    @Test
    public void restrictedPoolsAreEncodable() {
        Charset sjis = Charset.forName("Shift_JIS");
        Pools pools = new Pools(Set.of(sjis, Charset.forName("windows-1252")));
        Charset cp1252 = Charset.forName("windows-1252");
        // A letter is filtered only by the charsets that can encode it: windows-1252 cannot encode 東, so only
        // Shift_JIS restricts its pool, and a restriction never leaves a letter without alternatives.
        Pools.Pool han = pools.letter('東');
        Check.isTrue(han != null && han.size() > 6000, "ideograph still scrambled");
        for (int c : han.cps) {
            Check.isTrue(sjis.newEncoder().canEncode(new String(Character.toChars(c))), "Shift_JIS encodable");
        }
        Pools.Pool e = pools.letter('é');
        Check.isTrue(e != null && e.size() >= Pools.MIN_BLOCK_POOL, "é filtered by windows-1252 only");
        for (int c : e.cps) {
            Check.isTrue(cp1252.newEncoder().canEncode(new String(Character.toChars(c))), "windows-1252 encodable");
        }
        Pools w = new Pools(Set.of(cp1252));
        Check.eq(Pools.blockPool('Ж').length, w.letter('Ж').size(), "Cyrillic unrestricted by windows-1252");
        Check.isTrue(w.letter('ก') != null && w.letter('東') != null, "Thai, Han unrestricted by windows-1252");
        Check.eq(26, pools.letter('a').size(), "ASCII");
        Pools j = new Pools(Set.of(sjis));
        for (int c : j.letter('東').cps) {
            Check.isTrue(sjis.newEncoder().canEncode(new String(Character.toChars(c))), "encodable");
        }
        Check.isTrue(j.letter('東').size() > 6000, "Shift_JIS ideographs");
        Check.eq(9, j.digit('5', true).size(), "non-zero digits");
        Check.eq(10, j.digit('5', false).size(), "digits");
    }
}

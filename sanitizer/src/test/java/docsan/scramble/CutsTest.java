package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Units;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Review M6-4-b F2: a unit whose output will be read in two pieces (a word cut by a line break of a wrapped base64
 * body) is drawn so that neither piece is an input token, by the engine's own re-draw. Invented words.
 */
public class CutsTest {
    /** Every three-letter word over the first eleven letters: about a third of the three-letter space. */
    private static String manyShortWords() {
        StringBuilder b = new StringBuilder();
        String abc = "abcdefghijk";
        for (char x : abc.toCharArray()) {
            for (char y : abc.toCharArray()) {
                for (char z : abc.toCharArray()) {
                    b.append(x).append(y).append(z).append(' ');
                }
            }
        }
        return b.toString();
    }

    @Test
    public void bothPiecesOfACutUnitAvoidInputTokens() {
        String input = manyShortWords() + " quillbornes vantrecking";
        AvoidSet avoid = AvoidSet.ofText(input);
        int clean = 0;
        for (int seed = 0; seed < 40; seed++) {
            ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(("cuts " + seed).getBytes(StandardCharsets.US_ASCII)),
                    avoid);
            e.cuts(Map.of("quillbornes", new int[] {3, 8}, "vantrecking", new int[] {5}));
            String a = e.unit("quillbornes", Units.Kind.WORD);
            String b = e.unit("vantrecking", Units.Kind.WORD);
            for (String[] piece : new String[][] {{a.substring(0, 3), a.substring(3)}, {a.substring(0, 8), a.substring(8)},
                    {b.substring(0, 5), b.substring(5)}}) {
                for (String p : piece) {
                    Check.isFalse(avoid.hitBy(p), "a piece is an input token: " + p + " of " + a + " " + b);
                }
            }
            Check.eq(0L, e.exhausted(), "satisfied by re-drawing");
            clean++;
        }
        Check.eq(40, clean, "every seed");
    }

    @Test
    public void cutsMustComeBeforeTheFirstDraw() {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("x".getBytes(StandardCharsets.US_ASCII)), AvoidSet.EMPTY);
        e.text("quillborne");
        Check.fails(IllegalStateException.class, () -> e.cuts(Map.of()), "after a draw");
    }

    @Test
    public void withoutCutsPiecesWouldOftenHitInputTokens() {
        // The constraint matters: unconstrained, the suffix piece after 8 letters is an input word in many seeds.
        AvoidSet avoid = AvoidSet.ofText(manyShortWords());
        List<String> hits = new ArrayList<>();
        for (int seed = 0; seed < 40; seed++) {
            ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(("cuts " + seed).getBytes(StandardCharsets.US_ASCII)),
                    avoid);
            String a = e.unit("quillbornes", Units.Kind.WORD);
            if (avoid.hitBy(a.substring(8)) || avoid.hitBy(a.substring(0, 3))) {
                hits.add(a);
            }
        }
        Check.isTrue(hits.size() >= 2, "unconstrained draws hit: " + hits.size());
    }
}

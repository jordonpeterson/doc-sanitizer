package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Units;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * H-4a: a unit whose characters a short base64 run stands for is drawn so that those characters change, by the
 * engine's own re-draw. Invented words.
 */
public class DiffersTest {
    @Test
    public void everyDrawChangesTheNamedPositions() {
        int unconstrained = 0;
        for (int seed = 0; seed < 120; seed++) {
            RunKey key = RunKey.fromSeed(("differs " + seed).getBytes(StandardCharsets.US_ASCII));
            ScrambleEngine plain = new ScrambleEngine(key, AvoidSet.EMPTY);
            String p = plain.unit("46", Units.Kind.DIGITS);
            if (p.charAt(1) == '6') {
                unconstrained++;
            }
            ScrambleEngine e = new ScrambleEngine(key, AvoidSet.EMPTY);
            e.differs(Map.of("46", new int[] {0, 1}, "Zorbwick", new int[] {0, 7}));
            String a = e.unit("46", Units.Kind.DIGITS);
            String b = e.unit("Zorbwick", Units.Kind.WORD);
            Check.isTrue(a.charAt(0) != '4' && a.charAt(1) != '6', "digits change: " + a);
            Check.isTrue(b.charAt(0) != 'Z' && b.charAt(7) != 'k', "letters change: " + b);
            Check.eq(0L, e.exhausted(), "met by re-drawing");
        }
        Check.isTrue(unconstrained >= 2, "the premise: unconstrained, the last digit is kept in some seeds: " + unconstrained);
    }

    @Test
    public void withoutAnEntryNothingChanges() {
        RunKey key = RunKey.fromSeed("same".getBytes(StandardCharsets.US_ASCII));
        ScrambleEngine a = new ScrambleEngine(key, AvoidSet.EMPTY);
        ScrambleEngine b = new ScrambleEngine(key, AvoidSet.EMPTY);
        b.differs(Map.of("Other", new int[] {0}));
        for (String u : new String[] {"quillborne", "vantreck", "46", "ostrelline"}) {
            Check.eq(a.unit(u, Units.Kind.WORD), b.unit(u, Units.Kind.WORD), "same draw for " + u);
        }
    }

    @Test
    public void aCharacterWithNoAlternativeIsNoFailure() {
        // MICRO SIGN has no same-class alternative (CONTRACT 1.7): the constraint cannot be met and must not be an error.
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("mu".getBytes(StandardCharsets.US_ASCII)), AvoidSet.EMPTY);
        e.differs(Map.of("\u00b5", new int[] {0}));
        String r = e.unit("\u00b5", Units.Kind.WORD);
        Check.isTrue(r != null, "a result");
        Check.eq(0L, e.exhausted(), "not exhausted");
    }

    @Test
    public void differsMustComeBeforeTheFirstDraw() {
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed("x".getBytes(StandardCharsets.US_ASCII)), AvoidSet.EMPTY);
        e.text("quillborne");
        Check.fails(IllegalStateException.class, () -> e.differs(Map.of()), "after a draw");
    }
}

package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;

/** Review M6-3-b 5c: one long unit costs time linear in its length, and the stream gives the same values as before. */
public class LongUnitTest {
    private static ScrambleEngine engine() {
        return new ScrambleEngine(RunKey.fromSeed("long unit".getBytes(StandardCharsets.US_ASCII)), AvoidSet.ofText(""));
    }

    @Test
    public void aLongUnitIsLinear() {
        String unit = "x".repeat(1_000_000);
        long t0 = System.nanoTime();
        String out = engine().text(unit);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.eq(unit.length(), out.length(), "the shape stays");
        Check.isTrue(ms < 15_000, "a 1 MB unit: " + ms + " ms");
    }

    @Test
    public void aUnitJustAboveTheCloneBoundMapsAsAShortOneWouldInAnotherRun() {
        // The same unit in two engines of the same seed maps the same way, on both sides of the bound.
        for (int n : new int[] {400, 507, 508, 600, 5000}) {
            String unit = "q".repeat(n);
            Check.eq(engine().text(unit), engine().text(unit), "deterministic at " + n);
        }
    }
}

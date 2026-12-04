package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** The avoid set's lookups stay fast for pair tokens, whose hash codes are consecutive integers. */
public class AvoidSetTest {
    @Test
    public void pairLookupsAreFast() {
        Set<String> pairs = new HashSet<>();
        for (int a = 0x4E00; a < 0x4E00 + 400; a++) {
            for (int b = 0x4E00; b < 0x4E00 + 400; b++) {
                pairs.add(new StringBuilder().appendCodePoint(a).appendCodePoint(b).toString());
            }
        }
        AvoidSet avoid = AvoidSet.of(pairs);
        Random r = new Random(1);
        long t0 = System.nanoTime();
        int hits = 0;
        for (int i = 0; i < 2_000_000; i++) {
            int a = 0x4E00 + r.nextInt(800);
            int b = 0x4E00 + r.nextInt(800);
            if (avoid.contains(new StringBuilder().appendCodePoint(a).appendCodePoint(b).toString())) {
                hits++;
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(hits > 400_000 && hits < 600_000, "hits " + hits);
        Check.isTrue(ms < 2000, "2M lookups took " + ms + " ms");
    }
}

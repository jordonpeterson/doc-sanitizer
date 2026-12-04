package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/** PLAN.md 2.3 step 2. */
public class RunKeyTest {
    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    /** Vector computed independently: HMAC(HMAC("docsan key 1", seed), "probe"). */
    @Test
    public void seedDerivationMatchesTheVector() {
        RunKey k = RunKey.fromSeed(b("seed-bytes-for-a-test"));
        Check.eq("34838001084f282c9d6fc275cd576979f12d0e9ff88a3928031e165d4eb33c9d",
                HexFormat.of().formatHex(k.mac(b("probe"))), "mac");
        Check.isTrue(k.seeded(), "seeded");
    }

    @Test
    public void sameSeedSameKeyOtherwiseDifferent() {
        Check.isTrue(RunKey.fromSeed(b("one")).sameKey(RunKey.fromSeed(b("one"))), "same seed");
        Check.isFalse(RunKey.fromSeed(b("one")).sameKey(RunKey.fromSeed(b("two"))), "other seed");
        RunKey r = RunKey.random();
        Check.isFalse(r.seeded(), "unseeded");
        Check.isFalse(r.sameKey(RunKey.random()), "two random keys");
        Check.fails(IllegalArgumentException.class, () -> RunKey.fromSeed(new byte[0]), "empty seed");
    }

    @Test
    public void reusableMacIsTheSameFunction() {
        RunKey k = RunKey.fromSeed(b("one"));
        javax.crypto.Mac m = k.newMac();
        Check.bytesEq(k.mac(b("probe")), m.doFinal(b("probe")), "first use");
        Check.bytesEq(k.mac(b("again")), m.doFinal(b("again")), "reused");
    }

    @Test
    public void neverPrintsTheKey() {
        RunKey k = RunKey.fromSeed(b("one"));
        Check.eq("RunKey[seeded=true]", k.toString(), "toString");
    }
}

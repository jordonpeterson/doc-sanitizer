package docsan.scramble;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

/**
 * The run's key (PLAN.md 2.3 step 2). With a seed file: {@code HMAC-SHA-256(key = "docsan key 1", message = file
 * bytes)}. Without: 32 bytes from {@link SecureRandom}. The key never leaves this class and is never printed;
 * the report says only whether the run was seeded. M0-2 builds derivation only; M1-2 adds what the engine needs.
 */
public final class RunKey {
    static final byte[] SEED_LABEL = "docsan key 1".getBytes(StandardCharsets.US_ASCII);
    private static final String HMAC = "HmacSHA256";

    private final byte[] key;
    private final boolean seeded;

    private RunKey(byte[] key, boolean seeded) {
        this.key = key;
        this.seeded = seeded;
    }

    /** The key for seed-file bytes (1 byte to 1 MiB, checked by the caller). */
    public static RunKey fromSeed(byte[] seedBytes) {
        if (seedBytes == null || seedBytes.length == 0) {
            throw new IllegalArgumentException("empty seed");
        }
        return new RunKey(hmac(SEED_LABEL, seedBytes), true);
    }

    /** A fresh random key, discarded with the run. */
    public static RunKey random() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return new RunKey(k, false);
    }

    public boolean seeded() {
        return seeded;
    }

    /** {@code HMAC-SHA-256(run key, message)}: the one primitive everything keyed is built on. */
    public byte[] mac(byte[] message) {
        return hmac(key, message);
    }

    /** Equal keys, compared in constant time. For tests of determinism. */
    public boolean sameKey(RunKey other) {
        return other != null && java.security.MessageDigest.isEqual(key, other.key);
    }

    static byte[] hmac(byte[] k, byte[] message) {
        try {
            Mac m = Mac.getInstance(HMAC);
            m.init(new SecretKeySpec(k, HMAC));
            return m.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 missing", e);
        }
    }

    @Override
    public String toString() {
        return "RunKey[seeded=" + seeded + "]";
    }
}

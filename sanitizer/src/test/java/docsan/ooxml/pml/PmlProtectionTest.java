package docsan.ooxml.pml;

import docsan.core.Options;
import docsan.rules.Protection;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static docsan.ooxml.pml.PmlPartsTest.attrs;
import static docsan.ooxml.pml.PmlPartsTest.resource;
import static docsan.ooxml.pml.PmlPartsTest.skeleton;

/**
 * A presentation with a password to modify, through the standard registry in strict mode (work item H-2):
 * {@code p:modifyVerifier} with the legacy attribute set PowerPoint 2007-2013 writes, and with the ISO set. Each
 * verifier opens with the fixed password (no pre-processing: [MS-OI29500] 2.1.1104 note b), the salts are fresh, the
 * input's hashes and salts are gone, the markup is unchanged and pass 3 passes. Invented content.
 */
public class PmlProtectionTest {
    static final String SALT = "U2FsbG93YnJvb2sgc2FsdCAhIQ==";
    static final String HASH = Base64.getEncoder().encodeToString(
            "Whitlowmere hash of 20".getBytes(StandardCharsets.US_ASCII));

    static String presentation(String verifier) throws Exception {
        return resource("presentation.xml").replace("</p:presentation>", verifier + "</p:presentation>");
    }

    static PmlPartsTest.Run run(String verifier) throws Exception {
        return PmlPartsTest.run(PmlPartsTest.sample(Map.of("presentation.xml", presentation(verifier))),
                Options.Strictness.STRICT);
    }

    static boolean opens(String algorithm, String salt, String hash, int spin) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algorithm);
        md.update(Base64.getDecoder().decode(salt));
        byte[] h = md.digest(Protection.PASSWORD.getBytes(StandardCharsets.UTF_16LE));
        for (int i = 0; i < spin; i++) {
            md.update(h);
            md.update(new byte[] {(byte) i, (byte) (i >> 8), (byte) (i >> 16), (byte) (i >> 24)});
            h = md.digest();
        }
        return MessageDigest.isEqual(h, Base64.getDecoder().decode(hash));
    }

    @Test
    public void algorithmExtensionsAreRegenerated() throws Exception {
        // review H-2 finding 1: author-chosen numbers in the extension attributes never survive
        String v = "<p:modifyVerifier cryptProviderType=\"custom\" cryptAlgorithmClass=\"hash\""
                + " cryptAlgorithmType=\"typeAny\" cryptAlgorithmSid=\"4\" spinCount=\"100000\" saltData=\"" + SALT
                + "\" hashData=\"" + HASH + "\" algIdExt=\"0\" cryptProviderTypeExt=\"111222333\"/>";
        PmlPartsTest.Run r = run(v);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String p = r.members().get("ppt/presentation.xml");
        Check.eq(List.of("0"), attrs(p, "p:modifyVerifier", "algIdExt"), "no extension: kept");
        Check.isFalse(p.contains("111222333"), "the provider extension regenerated");
        Check.isTrue(opens("SHA-1", attrs(p, "p:modifyVerifier", "saltData").get(0),
                attrs(p, "p:modifyVerifier", "hashData").get(0), 100000), "still opens");
        PmlPartsTest.Run custom = PmlPartsTest.run(PmlPartsTest.sample(Map.of("presentation.xml", presentation(
                v.replace("algIdExt=\"0\"", "algIdExt=\"918273645\"")))), Options.Strictness.STANDARD);
        Check.isFalse(custom.members().get("ppt/presentation.xml").contains("918273645"), "a custom id regenerated");
    }

    @Test
    public void legacyAndIsoVerifiersOpenWithTheFixedPassword() throws Exception {
        String legacy = "<p:modifyVerifier cryptProviderType=\"rsaAES\" cryptAlgorithmClass=\"hash\""
                + " cryptAlgorithmType=\"typeAny\" cryptAlgorithmSid=\"4\" spinCount=\"100000\" saltData=\"" + SALT
                + "\" hashData=\"" + HASH + "\"/>";
        PmlPartsTest.Run r = run(legacy);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String p = r.members().get("ppt/presentation.xml");
        String salt = attrs(p, "p:modifyVerifier", "saltData").get(0);
        Check.isTrue(opens("SHA-1", salt, attrs(p, "p:modifyVerifier", "hashData").get(0), 100000), "legacy set");
        Check.isFalse(p.contains(SALT) || p.contains(HASH), "the input's verifier is gone");
        Check.eq(Base64.getDecoder().decode(SALT).length, Base64.getDecoder().decode(salt).length, "salt length");
        Check.eq(skeleton(presentation(legacy)), skeleton(p), "markup");

        String iso = "<p:modifyVerifier algorithmName=\"SHA-512\" hashValue=\"" + HASH + "\" saltValue=\"" + SALT
                + "\" spinValue=\"100000\"/>";
        r = run(iso);
        Check.isTrue(r.check().passed(), "pass 3 passes");
        p = r.members().get("ppt/presentation.xml");
        Check.isTrue(opens("SHA-512", attrs(p, "p:modifyVerifier", "saltValue").get(0),
                attrs(p, "p:modifyVerifier", "hashValue").get(0), 100000), "ISO set");
        Check.eq(List.of("100000"), attrs(p, "p:modifyVerifier", "spinValue"), "the spin count kept");
        Check.isFalse(p.contains(SALT) || p.contains(HASH), "the input's verifier is gone");
    }
}

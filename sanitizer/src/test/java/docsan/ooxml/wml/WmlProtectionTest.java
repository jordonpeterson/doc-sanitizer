package docsan.ooxml.wml;

import docsan.core.Options;
import docsan.rules.Protection;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static docsan.ooxml.wml.WmlPartsTest.attr;
import static docsan.ooxml.wml.WmlPartsTest.resource;
import static docsan.ooxml.wml.WmlPartsTest.skeleton;

/**
 * A protected Word document through the standard registry in strict mode (work item H-2): editing restrictions with
 * the transitional legacy verifier (Word 2007-2013) and write protection with the ISO verifier (Word 2016 on), plus
 * an editable range for a named user. Both verifiers open with the fixed password (editing restrictions through
 * Word's legacy key, the password to modify directly), the
 * salts are fresh, the input's hashes and salts are gone, the restriction and its enforcement are kept, the user is
 * scrambled, the range's start and end still match, the markup is unchanged and pass 3 passes. Invented content.
 */
public class WmlProtectionTest {
    static final String SALT1 = "S2lsbmhhcnJvdyBzYWx0IDE=";    // 16 bytes
    static final String SALT2 = "THVtYmVyZGFsZSBzYWx0IDI=";    // 16 bytes
    static final String HASH1 = Base64.getEncoder().encodeToString(
            "Cobblewick legacy hash 32 bytes!".getBytes(StandardCharsets.US_ASCII));
    static final String HASH2 = Base64.getEncoder().encodeToString(
            ("Pennycross write-protection verifier of sixty-four bytes, made up").getBytes(StandardCharsets.US_ASCII));
    /**
     * Word's legacy key of the fixed password ({@code "sanitized"}), as Word hashes it, computed by the independent
     * implementation ([MS-OFFCRYPTO] 2.3.7.4): Word hashes this, never the password itself.
     */
    static final String WORD_KEY = "01CEFF3B";
    static final List<String> INPUT = List.of(SALT1, SALT2, HASH1, HASH2);
    static final List<String> WORDS = List.of("kilnharrow", "lumberdale", "cobblewick", "pennycross", "ashgrove",
            "tamberlyn");

    static String settings() throws Exception {
        return resource("settings.xml").replace("<w:zoom w:percent=\"100\"/>",
                "<w:writeProtection w:recommended=\"1\" w:algorithmName=\"SHA-512\" w:hashValue=\"" + HASH2
                        + "\" w:saltValue=\"" + SALT2 + "\" w:spinCount=\"100000\"/><w:zoom w:percent=\"100\"/>"
                        + "<w:documentProtection w:edit=\"readOnly\" w:enforcement=\"1\" w:cryptProviderType=\"rsaAES\""
                        + " w:cryptAlgorithmClass=\"hash\" w:cryptAlgorithmType=\"typeAny\" w:cryptAlgorithmSid=\"12\""
                        + " w:cryptSpinCount=\"100000\" w:hash=\"" + HASH1 + "\" w:salt=\"" + SALT1 + "\"/>");
    }

    static String document() throws Exception {
        return resource("document.xml").replace("<w:r w:rsidRPr=\"00D4E5F6\"><w:t>Morrowfen Glaskettle</w:t></w:r>",
                "<w:permStart w:id=\"418\" w:ed=\"ASHGROVE\\tamberlyn\"/><w:r w:rsidRPr=\"00D4E5F6\">"
                        + "<w:t>Morrowfen Glaskettle</w:t></w:r><w:permEnd w:id=\"418\"/>"
                        + "<w:permStart w:id=\"419\" w:edGrp=\"everyone\"/><w:permEnd w:id=\"419\"/>");
    }

    /** {@code zip} with member {@code name} replaced by {@code content}, the order kept. */
    static byte[] with(byte[] zip, String name, String content) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip));
             ZipOutputStream z = new ZipOutputStream(out)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                byte[] b = in.readAllBytes();
                z.putNextEntry(new ZipEntry(e.getName()));
                z.write(e.getName().equals(name) ? content.getBytes(StandardCharsets.UTF_8) : b);
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static WmlPartsTest.Run strict() throws Exception {
        byte[] pkg = with(WmlPartsTest.sample(document()), "word/settings.xml", settings());
        return WmlPartsTest.run(pkg, Options.Strictness.STRICT);
    }

    static boolean opens(String algorithm, String salt, String hash, int spin) throws Exception {
        return opens(algorithm, salt, hash, spin, WORD_KEY);
    }

    /** {@code secret}: Word's key for editing restrictions, the password itself for write protection. */
    static boolean opens(String algorithm, String salt, String hash, int spin, String secret) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algorithm);
        md.update(Base64.getDecoder().decode(salt));
        byte[] h = md.digest(secret.getBytes(StandardCharsets.UTF_16LE));
        for (int i = 0; i < spin; i++) {
            md.update(h);
            md.update(new byte[] {(byte) i, (byte) (i >> 8), (byte) (i >> 16), (byte) (i >> 24)});
            h = md.digest();
        }
        return MessageDigest.isEqual(h, Base64.getDecoder().decode(hash));
    }

    @Test
    public void bothVerifiersOpenWithTheFixedPassword() throws Exception {
        WmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String s = r.part("word/settings.xml");
        Check.isTrue(opens("SHA-256", attr(s, "w:documentProtection", "w:salt"),
                attr(s, "w:documentProtection", "w:hash"), 100000), "editing restrictions (id 12: SHA-256)");
        Check.isTrue(opens("SHA-512", attr(s, "w:writeProtection", "w:saltValue"),
                attr(s, "w:writeProtection", "w:hashValue"), 100000, Protection.PASSWORD),
                "write protection: the password itself (review H-2 finding 2)");
        Check.eq("readOnly", attr(s, "w:documentProtection", "w:edit"), "the restriction kept");
        Check.eq("1", attr(s, "w:documentProtection", "w:enforcement"), "and enforced");
        Check.eq("SHA-512", attr(s, "w:writeProtection", "w:algorithmName"), "the algorithm's name kept");
        Check.eq("12", attr(s, "w:documentProtection", "w:cryptAlgorithmSid"), "the algorithm's id kept");
    }

    @Test
    public void nothingOfTheInputVerifiersOrTheUserSurvives() throws Exception {
        WmlPartsTest.Run r = strict();
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            for (String v : INPUT) {
                Check.isFalse(e.getValue().contains(v), "input verifier in " + e.getKey() + ": " + v);
            }
            String low = e.getValue().toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(low.contains(w), "planted word in " + e.getKey() + ": " + w);
            }
        }
        String s = r.part("word/settings.xml");
        Check.isFalse(attr(s, "w:documentProtection", "w:salt").equals(SALT1), "a fresh salt");
        String d = r.part("word/document.xml");
        List<String> starts = WmlPartsTest.attrs(d, "w:permStart", "w:id");
        List<String> ends = WmlPartsTest.attrs(d, "w:permEnd", "w:id");
        Check.eq(starts, ends, "each editable range still closes");
        Check.isTrue(WmlPartsTest.attrs(d, "w:permStart", "w:ed").get(0).contains("\\"), "the user's shape kept");
        Check.eq(List.of("everyone"), WmlPartsTest.attrs(d, "w:permStart", "w:edGrp"), "the group kept");
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        WmlPartsTest.Run r = strict();
        Check.eq(skeleton(settings()), skeleton(r.part("word/settings.xml")), "settings markup");
        Check.eq(skeleton(document()), skeleton(r.part("word/document.xml")), "document markup");
    }
}

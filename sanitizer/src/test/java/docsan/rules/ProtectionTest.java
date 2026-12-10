package docsan.rules;

import docsan.core.Budget;
import docsan.leak.KeptTokens;
import docsan.ooxml.pml.PmlParts;
import docsan.ooxml.sml.SmlParts;
import docsan.ooxml.wml.WmlParts;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Password verifiers of protection elements (work item H-2, {@link Protection}): the algorithms against vectors
 * computed by an independent implementation (a Python script outside the repository, written from [MS-OFFCRYPTO]
 * 2.3.7.1 and 2.3.7.4 and ECMA-376 Part 1, 18.2.29; it reproduces the verifiers of documents saved by Excel 2013 and
 * Word 2010 with known passwords, and Excel's published "password" verifier 83AF), the plan of one element (the fixed
 * password verifies, salts are fresh and never the input's, unknown algorithms are drawn at random, spin counts are
 * bounded), and the agreement of {@link Protection#SPECS} with the rule files. Salts, hashes and words are invented.
 */
public class ProtectionTest {
    static final byte[] SALT_A = range(0, 16);
    static final byte[] SALT_B = range(16, 32);

    static byte[] range(int from, int to) {
        byte[] b = new byte[to - from];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) (from + i);
        }
        return b;
    }

    static String b64(byte[] b) {
        return Base64.getEncoder().encodeToString(b);
    }

    static byte[] utf16(String s) {
        return s.getBytes(StandardCharsets.UTF_16LE);
    }

    // ---- the algorithms ---------------------------------------------------------------------------------------------

    @Test
    public void legacyVerifiersMatchTheIndependentImplementation() {
        Check.eq(0x83AF, Protection.verifier16("password"), "Excel's verifier of 'password' (published)");
        Check.eq(0xCBEB, Protection.verifier16("test"), "of 'test'");
        Check.eq(0xCE01, Protection.verifier16(Protection.PASSWORD), "of the fixed password");
        Check.eq("7EEDCE64", Protection.wordKey("Example"), "Word's key of 'Example' (ECMA-376's own example)");
        Check.eq("01CEFF3B", Protection.wordKey(Protection.PASSWORD), "Word's key of the fixed password");
        Check.eq("54C63A30", Protection.wordKey("Cobblewick Harrowgate"), "only fifteen characters count");
        Check.eq(Protection.wordKey("Cobblewick Harrowgate"), Protection.wordKey("Cobblewick Harr"), "truncated");
    }

    @Test
    public void isoHashesMatchTheIndependentImplementation() throws Exception {
        Map<String, String> want = Map.of(
                "SHA-512", "DZ/SubLcapsippmc6jzQJl7mRBUpXDwNtvr/Nrmp9KP7H98L6soLTvAd0EirAzo39LkppS6+XxkZqj5yKqTQvQ==",
                "SHA-384", "AZrIgIB00KBPQg3JFMIYXqrKy1AZPefEZYikDKISIZ+0ULakVwWUuQRRQgr0tq2j",
                "SHA-256", "3EheTByTqClIZ89zfzQecmPmU4rS8am1a66XpRJuvJA=",
                "SHA-1", "Y7PPpKDNBBjVsxeMRPZmODkJn7k=",
                "MD5", "sdTg202iQV6LDK6GE4KimQ==");
        for (Map.Entry<String, String> e : want.entrySet()) {
            Check.eq(e.getValue(), b64(Protection.hash(e.getKey(), SALT_A, utf16(Protection.PASSWORD), 1000,
                    Budget.unlimited())), e.getKey() + ", 1000 iterations");
        }
        Check.eq("vrr7PkfMWl6T11JpCGX6oQIBAbQ=", b64(Protection.hash("SHA-1", SALT_B,
                utf16(Protection.wordKey(Protection.PASSWORD)), 1000, Budget.unlimited())), "Word: through its key");
        Check.eq(want.keySet(), new java.util.HashSet<>(Protection.NAMES), "exactly the names computed");
    }

    // ---- one element ------------------------------------------------------------------------------------------------

    static ScrambleEngine engine(String... avoid) {
        return new ScrambleEngine(RunKey.fromSeed("protection".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.of(List.of(avoid)));
    }

    /** A start tag of {@code element} with the attributes {@code nameValue...} in the namespace {@code ns}. */
    static XmlToken.Start tag(QName element, String ns, String... nameValue) {
        List<XmlToken.Attr> as = new ArrayList<>();
        for (int i = 0; i < nameValue.length; i += 2) {
            as.add(new XmlToken.Attr(nameValue[i], new QName(ns, nameValue[i]), 0, 0, 0, '"', nameValue[i + 1],
                    false));
        }
        return new XmlToken.Start(0, 0, element.getLocalPart(), element, as, true);
    }

    static Map<String, String> plan(XmlToken.Start e, ScrambleEngine engine, int[] unknown) throws Exception {
        Map<Integer, String> by = Protection.plan(e, engine, new KeptTokens(), Budget.unlimited(),
                () -> unknown[0]++);
        Map<String, String> out = new HashMap<>();
        by.forEach((i, v) -> out.put(e.attributes().get(i).name().getLocalPart(), v));
        return out;
    }

    static boolean verifies(String algorithm, String salt64, String hash64, int spin, String password)
            throws Exception {
        // an independent loop: H0 = H(salt + password), Hn = H(Hn-1 + LE32(n-1))
        MessageDigest md = MessageDigest.getInstance(algorithm);
        md.update(Base64.getDecoder().decode(salt64));
        byte[] h = md.digest(utf16(password));
        for (int i = 0; i < spin; i++) {
            md.update(h);
            md.update(new byte[] {(byte) i, (byte) (i >> 8), (byte) (i >> 16), (byte) (i >> 24)});
            h = md.digest();
        }
        return MessageDigest.isEqual(h, Base64.getDecoder().decode(hash64));
    }

    /** Whether {@code a} and {@code b} share a run of four bytes. */
    static boolean shareFour(byte[] a, byte[] b) {
        for (int i = 0; i + 4 <= a.length; i++) {
            for (int j = 0; j + 4 <= b.length; j++) {
                if (a[i] == b[j] && a[i + 1] == b[j + 1] && a[i + 2] == b[j + 2] && a[i + 3] == b[j + 3]) {
                    return true;
                }
            }
        }
        return false;
    }

    static final QName SHEET = new QName(Protection.X, "sheetProtection");
    static final String IN_SALT = b64(range(40, 56));
    static final String IN_HASH = b64(range(100, 164));

    @Test
    public void theFixedPasswordOpensARegeneratedVerifier() throws Exception {
        int[] unknown = {0};
        Map<String, String> p = plan(tag(SHEET, "", "algorithmName", "SHA-512", "hashValue", IN_HASH, "saltValue",
                IN_SALT, "spinCount", "2000", "sheet", "1"), engine(), unknown);
        Check.eq("2000", p.get("spinCount"), "the spin count kept");
        Check.isFalse(p.containsKey("algorithmName") || p.containsKey("sheet"), "other attributes by their rules");
        Check.isTrue(verifies("SHA-512", p.get("saltValue"), p.get("hashValue"), 2000, Protection.PASSWORD),
                "the fixed password verifies");
        Check.isFalse(verifies("SHA-512", p.get("saltValue"), p.get("hashValue"), 2000, "sanitised"),
                "another does not");
        byte[] salt = Base64.getDecoder().decode(p.get("saltValue"));
        Check.eq(16, salt.length, "the salt keeps its length");
        Check.eq(64, Base64.getDecoder().decode(p.get("hashValue")).length, "SHA-512's length");
        Check.isFalse(p.get("saltValue").equals(IN_SALT) || shareFour(salt, range(40, 56)), "a fresh salt");
        Check.isFalse(shareFour(Base64.getDecoder().decode(p.get("hashValue")), range(100, 164)), "a new hash");
        Check.eq(0, unknown[0], "nothing drawn at random");
        // deterministic per run and input; another run key, another salt
        Check.eq(p, plan(tag(SHEET, "", "algorithmName", "SHA-512", "hashValue", IN_HASH, "saltValue", IN_SALT,
                "spinCount", "2000"), engine(), unknown), "same run, same output");
        ScrambleEngine other = new ScrambleEngine(RunKey.fromSeed(new byte[] {7}), AvoidSet.EMPTY);
        Check.isFalse(p.get("saltValue").equals(plan(tag(SHEET, "", "algorithmName", "SHA-512", "hashValue",
                IN_HASH, "saltValue", IN_SALT, "spinCount", "2000"), other, unknown).get("saltValue")),
                "another run, another salt");
    }

    @Test
    public void spinCountsOutsideTheBoundAreReplaced() throws Exception {
        int[] unknown = {0};
        for (String bad : List.of("100001", "10000000", "4294967295", "0100", "+5", "many")) {
            Map<String, String> p = plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)),
                    "saltValue", IN_SALT, "spinCount", bad), engine(), unknown);
            Check.eq(Protection.DEFAULT_SPIN, p.get("spinCount"), "replaced: " + bad);
            Check.isTrue(verifies("SHA-1", p.get("saltValue"), p.get("hashValue"), 100000, Protection.PASSWORD),
                    "verifies with the written count: " + bad);
        }
        Map<String, String> p = plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)),
                "saltValue", IN_SALT, "spinCount", "100000"), engine(), unknown);
        Check.eq("100000", p.get("spinCount"), "the bound itself is kept (review H-2: 100000, not 10,000,000)");
    }

    @Test
    public void unknownAlgorithmsGetRandomBytesAndAreLogged() throws Exception {
        for (String alg : List.of("WHIRLPOOL", "MD4", "MD2", "RIPEMD-160", "Brackenfold")) {
            int[] unknown = {0};
            String in = b64(range(1, 65));
            Map<String, String> p = plan(tag(SHEET, "", "algorithmName", alg, "hashValue", in, "saltValue", IN_SALT,
                    "spinCount", "100000"), engine(), unknown);
            byte[] h = Base64.getDecoder().decode(p.get("hashValue"));
            Check.eq(64, h.length, "same length: " + alg);
            Check.isFalse(shareFour(h, range(1, 65)), "nothing of the input: " + alg);
            Check.eq(1, unknown[0], "said so: " + alg);
            Check.isFalse(p.get("saltValue").equals(IN_SALT), "salt regenerated too: " + alg);
        }
        int[] unknown = {0};
        Map<String, String> p = plan(tag(SHEET, "", "hashValue", IN_HASH, "saltValue", IN_SALT), engine(), unknown);
        Check.eq(1, unknown[0], "a hash without an algorithm");
        Check.isFalse(p.get("hashValue").equals(IN_HASH), "regenerated");
    }

    @Test
    public void saltsKeepTheirLengthOrTakeSixteenBytes() throws Exception {
        int[] unknown = {0};
        Map<String, String> p = plan(tag(SHEET, "", "algorithmName", "SHA-256", "hashValue", b64(range(0, 32)),
                "saltValue", b64(range(9, 33)), "spinCount", "10"), engine(), unknown);
        Check.eq(24, Base64.getDecoder().decode(p.get("saltValue")).length, "24 bytes stay 24");
        p = plan(tag(SHEET, "", "algorithmName", "SHA-256", "hashValue", b64(range(0, 32)), "saltValue",
                "not*base64", "spinCount", "10"), engine(), unknown);
        Check.eq(16, Base64.getDecoder().decode(p.get("saltValue")).length, "not base64: 16 bytes");
        Check.isTrue(verifies("SHA-256", p.get("saltValue"), p.get("hashValue"), 10, Protection.PASSWORD), "opens");
        p = plan(tag(SHEET, "", "algorithmName", "SHA-256", "hashValue", b64(range(0, 32)), "spinCount", "10"),
                engine(), unknown);
        Check.isFalse(p.containsKey("saltValue"), "no salt, none added");
        Check.isTrue(verifies("SHA-256", "", p.get("hashValue"), 10, Protection.PASSWORD), "unsalted, opens");
    }

    @Test
    public void generatedValuesAvoidInputTokens() throws Exception {
        // the first draw of this salt holds letter runs; make every one of them an input token: the draw moves on
        int[] unknown = {0};
        Map<String, String> first = plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)),
                "saltValue", IN_SALT, "spinCount", "5"), engine(), unknown);
        List<String> tokens = new ArrayList<>();
        for (String v : List.of(first.get("saltValue"), first.get("hashValue"))) {
            Matcher m = Pattern.compile("[A-Za-z]{3,}").matcher(v);
            while (m.find()) {
                tokens.add(m.group().toLowerCase(java.util.Locale.ROOT));
            }
        }
        Check.isFalse(tokens.isEmpty(), "the first draw has words");
        ScrambleEngine avoiding = engine(tokens.toArray(new String[0]));
        Map<String, String> p = plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)),
                "saltValue", IN_SALT, "spinCount", "5"), avoiding, unknown);
        Check.isTrue(avoiding.tokenFree(p.get("saltValue")) && avoiding.tokenFree(p.get("hashValue")),
                "re-drawn clear of them");
        Check.isTrue(verifies("SHA-1", p.get("saltValue"), p.get("hashValue"), 5, Protection.PASSWORD), "opens");
    }

    @Test
    public void legacyVerifiersAreTheFixedPasswords() throws Exception {
        int[] unknown = {0};
        QName book = new QName(Protection.X, "workbookProtection");
        Map<String, String> p = plan(tag(book, "", "workbookPassword", "B5EC", "revisionsPassword", "ab12",
                "lockStructure", "1"), engine(), unknown);
        Check.eq("CE01", p.get("workbookPassword"), "the fixed password's verifier");
        Check.eq("ce01", p.get("revisionsPassword"), "in the input's case");
        Check.isFalse(p.containsKey("lockStructure"), "protection flags by their rules");
        p = plan(tag(book, "", "workbookPassword", "0000"), engine(), unknown);
        Check.eq("0000", p.get("workbookPassword"), "no password stays no password");
    }

    @Test
    public void wordVerifiersGoThroughWordsKey() throws Exception {
        int[] unknown = {0};
        QName doc = new QName(Protection.W, "documentProtection");
        Map<String, String> p = plan(tag(doc, Protection.W, "edit", "readOnly", "enforcement", "1",
                "cryptProviderType", "rsaAES", "cryptAlgorithmClass", "hash", "cryptAlgorithmType", "typeAny",
                "cryptAlgorithmSid", "14", "cryptSpinCount", "100000", "hash", IN_HASH, "salt", IN_SALT),
                engine(), unknown);
        Check.isTrue(verifies("SHA-512", p.get("salt"), p.get("hash"), 100000,
                Protection.wordKey(Protection.PASSWORD)), "legacy attributes: SHA-512 by id 14, through the key");
        p = plan(tag(doc, Protection.W, "algorithmName", "SHA-256", "hashValue", b64(range(0, 32)), "saltValue",
                IN_SALT, "spinCount", "1000"), engine(), unknown);
        Check.isTrue(verifies("SHA-256", p.get("saltValue"), p.get("hashValue"), 1000,
                Protection.wordKey(Protection.PASSWORD)), "ISO attributes, through the key");
        // review H-2 finding 2: the password to modify is hashed directly (LibreOffice checks it so)
        for (String[] set : new String[][] {{"algorithmName", "SHA-256", "hashValue", "saltValue", "spinCount"},
                {"cryptAlgorithmSid", "12", "hash", "salt", "cryptSpinCount"}}) {
            p = plan(tag(new QName(Protection.W, "writeProtection"), Protection.W, set[0], set[1], set[2],
                    b64(range(0, 32)), set[3], IN_SALT, set[4], "1000"), engine(), unknown);
            Check.isTrue(verifies("SHA-256", p.get(set[3]), p.get(set[2]), 1000, Protection.PASSWORD),
                    "write protection: the password itself, " + set[2]);
        }
        // a custom CryptoAPI algorithm: random, and said so; no extension (zero) is kept
        p = plan(tag(doc, Protection.W, "cryptAlgorithmSid", "4", "algIdExt", "0000800C", "cryptSpinCount", "10",
                "hash", b64(range(0, 20)), "salt", IN_SALT), engine(), unknown);
        Check.eq(1, unknown[0], "a custom algorithm");
        Check.isFalse(p.containsKey("algIdExt"), "its id by its rule");
        p = plan(tag(doc, Protection.W, "cryptAlgorithmSid", "4", "algIdExt", "00000000", "cryptSpinCount", "10",
                "hash", b64(range(0, 20)), "salt", IN_SALT), engine(), unknown);
        Check.eq("00000000", p.get("algIdExt"), "no extension: kept");
        Check.isTrue(verifies("SHA-1", p.get("salt"), p.get("hash"), 10, Protection.wordKey(Protection.PASSWORD)),
                "SHA-1 by id 4");
        Check.eq(1, unknown[0], "computed, not drawn");
    }

    @Test
    public void presentationVerifiersHaveTwoSets() throws Exception {
        int[] unknown = {0};
        QName mv = new QName(Protection.P, "modifyVerifier");
        Map<String, String> p = plan(tag(mv, "", "cryptProviderType", "rsaAES", "cryptAlgorithmClass", "hash",
                "cryptAlgorithmType", "typeAny", "cryptAlgorithmSid", "12", "spinCount", "100000", "saltData",
                IN_SALT, "hashData", b64(range(0, 32))), engine(), unknown);
        Check.isTrue(verifies("SHA-256", p.get("saltData"), p.get("hashData"), 100000, Protection.PASSWORD),
                "legacy attributes, no key");
        p = plan(tag(mv, "", "algorithmName", "SHA-384", "hashValue", b64(range(0, 48)), "saltValue", IN_SALT,
                "spinValue", "50"), engine(), unknown);
        Check.isTrue(verifies("SHA-384", p.get("saltValue"), p.get("hashValue"), 50, Protection.PASSWORD),
                "ISO attributes with spinValue");
    }

    /** Review H-2 finding 1: the author-chosen numbers of the review's list, planted where H-2 used to keep them. */
    static final List<String> REVIEW_NUMBERS = List.of("918273645", "1A2B3C4D5E6F", "123456789", "04172736455",
            "98765432109876543210", "736291845", "111222333", "9999999");

    @Test
    public void noAuthorChosenNumberSurvives() throws Exception {
        int[] unknown = {0};
        ScrambleEngine e = engine();
        StringBuilder out = new StringBuilder();
        QName doc = new QName(Protection.W, "documentProtection");
        QName wp = new QName(Protection.W, "writeProtection");
        QName mv = new QName(Protection.P, "modifyVerifier");
        out.append(plan(tag(doc, Protection.W, "cryptAlgorithmSid", "736291845", "cryptSpinCount", "9999999",
                "hash", b64(range(0, 20)), "salt", IN_SALT), e, unknown));
        out.append(plan(tag(wp, Protection.W, "cryptAlgorithmSid", "123456789", "cryptSpinCount", "100"), e, unknown));
        out.append(plan(tag(mv, "", "cryptAlgorithmSid", "736291845", "spinCount", "9999999", "algIdExt",
                "918273645", "saltData", IN_SALT, "hashData", b64(range(0, 20))), e, unknown));
        out.append(plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)), "saltValue",
                IN_SALT, "spinCount", "9999999"), e, unknown));
        for (String sd : List.of("O:S-1-918273645-7G:S-1-0x1A2B3C4D5E6F-55D:(A;;CC;;;S-1-918273645-8)",
                "D:(A;;123456789;;;WD)(A;;04172736455;;;BA)(A;;0x7A3C9E21;;;BU)(A;;98765432109876543210;;;AU)",
                "D:(A;;111222333;;;WD)")) {
            String r = docsan.scramble.Sddl.rewrite(sd, e, k -> { });
            out.append(r == null ? e.text(sd) : r);
        }
        String all = out.toString().toUpperCase(java.util.Locale.ROOT);
        for (String n : REVIEW_NUMBERS) {
            Check.isFalse(all.contains(n), "survives: " + n + " in " + all);
        }
    }

    @Test
    public void algorithmIdsAndSpinCountsAreBoundedEvenWithoutAHash() throws Exception {
        int[] unknown = {0};
        QName doc = new QName(Protection.W, "documentProtection");
        Map<String, String> p = plan(tag(doc, Protection.W, "cryptAlgorithmSid", "14", "cryptSpinCount", "100000"),
                engine(), unknown);
        Check.eq("14", p.get("cryptAlgorithmSid"), "a computed id kept");
        Check.eq("100000", p.get("cryptSpinCount"), "the bound kept");
        p = plan(tag(doc, Protection.W, "cryptAlgorithmSid", "2", "cryptSpinCount", "100001"), engine(), unknown);
        Check.isTrue(Protection.SIDS.containsKey(Integer.parseInt(p.get("cryptAlgorithmSid"))),
                "an id not computed is rewritten to one that is: " + p.get("cryptAlgorithmSid"));
        Check.eq("100000", p.get("cryptSpinCount"), "above 100000: 100000");
        p = plan(tag(SHEET, "", "algorithmName", "SHA-1", "hashValue", b64(range(0, 20)), "saltValue", IN_SALT,
                "spinCount", "100001"), engine(), unknown);
        Check.eq("100000", p.get("spinCount"), "a spin count above 100000 is written as 100000");
        Check.isTrue(verifies("SHA-1", p.get("saltValue"), p.get("hashValue"), 100000, Protection.PASSWORD),
                "and the hash uses it");
    }

    /** A presentation part with {@code verifier} through a plain {@link RuleVisitor} under {@code strictness}. */
    static String presentation(String verifier, docsan.core.Options.Strictness strictness,
                               List<docsan.report.WarningCode> warnings) throws Exception {
        String xml = "<p:presentation xmlns:p=\"" + Protection.P + "\">" + verifier + "</p:presentation>";
        ScrambleEngine e = engine();
        KeptTokens kept = new KeptTokens();
        RuleVisitor v = new RuleVisitor(PmlParts.rules(), new ValueRewriter(e, kept), kept,
                new RuleVisitor.Policy(strictness, 3, warnings::add), null);
        return new String(docsan.xml.XmlRewriter.rewrite(xml.getBytes(StandardCharsets.UTF_8), v,
                Budget.unlimited()).bytes(), StandardCharsets.UTF_8);
    }

    @Test
    public void aVerifierNoPasswordOpensIsAWarning() throws Exception {
        // review H-2 finding 3: warning-class (D6), so strict fails (exit 6) and standard reports it
        String unknown = "<p:modifyVerifier algorithmName=\"WHIRLPOOL\" hashValue=\"" + IN_HASH + "\" saltValue=\""
                + IN_SALT + "\" spinValue=\"100\"/>";
        List<docsan.report.WarningCode> warnings = new ArrayList<>();
        docsan.core.SanitizeException x = Check.fails(docsan.core.SanitizeException.class,
                () -> presentation(unknown, docsan.core.Options.Strictness.STRICT, warnings), "strict");
        Check.eq(docsan.core.ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
        Check.eq(docsan.log.LogCode.PROTECTION_HASH_UNKNOWN, x.reason(), "the reason");
        String out = presentation(unknown, docsan.core.Options.Strictness.STANDARD, warnings);
        Check.eq(List.of(docsan.report.WarningCode.UNKNOWN_HASH_TYPE), warnings, "standard: one warning");
        Check.isFalse(out.contains(IN_HASH) || out.contains(IN_SALT), "regenerated");
        warnings.clear();
        presentation("<p:modifyVerifier algorithmName=\"SHA-512\" hashValue=\"" + IN_HASH + "\" saltValue=\""
                + IN_SALT + "\" spinValue=\"100\"/>", docsan.core.Options.Strictness.STRICT, warnings);
        Check.eq(List.of(), warnings, "a computed verifier is no warning");
    }

    // ---- the specification table and the rule files ----------------------------------------------------------------

    /** Every {@code attr ELEMENT ATTRIBUTE KIND...} line of a rule file whose kind is {@code kind}. */
    static List<String[]> attrs(String file, String kind) throws IOException {
        String text;
        try (InputStream in = ProtectionTest.class.getResourceAsStream("/docsan/rules/" + file + ".rules")) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, String> ns = new HashMap<>();
        List<String[]> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            String[] w = (line.indexOf('#') < 0 ? line : line.substring(0, line.indexOf('#'))).trim().split("\\s+");
            if (w.length >= 3 && w[0].equals("ns")) {
                ns.put(w[1], w[2]);
            }
            if (w.length >= 4 && w[0].equals("attr") && line.contains(" " + kind)) {
                String el = w[1].substring(w[1].lastIndexOf('/') + 1);
                String[] pe = el.split(":");
                String[] pa = w[2].split(":");
                out.add(new String[] {ns.get(pe[0]), pe[1], pa.length == 2 ? ns.get(pa[0]) : "",
                        pa[pa.length - 1]});
            }
        }
        return out;
    }

    @Test
    public void everyVerifierRuleBelongsToAProtectionElement() throws Exception {
        int n = 0;
        for (String f : List.of("wml", "sml", "pml")) {
            for (String[] a : attrs(f, "BASE64 verifier")) {
                Protection.Spec spec = Protection.SPECS.get(new QName(a[0], a[1]));
                Check.isTrue(spec != null, "a protection element: " + a[1]);
                Check.eq(spec.ns(), a[2], "its attributes' namespace: " + a[1]);
                boolean named = spec.groups().stream().anyMatch(g -> a[3].equals(g.hash()) || a[3].equals(g.salt()));
                Check.isTrue(named, "a hash or salt of a set: " + a[1] + "/" + a[3]);
                n++;
            }
        }
        Check.eq(24, n, "eight Word, twelve SpreadsheetML (x14 too) and four PresentationML hashes and salts");
    }

    @Test
    public void aVerifierOutsideItsElementStillEndsWithExit70() {
        // the rule kind stays unbuilt: only RuleVisitor's protection plan writes a verifier, never ValueRewriter alone
        ValueRewriter plain = new ValueRewriter(engine(), new KeptTokens());
        Rule hash = SmlParts.rules().attrRule(null, new QName(Protection.X, "sheetProtection"), new QName("",
                "hashValue"));
        Check.eq(List.of("verifier"), hash.args(), "BASE64 verifier");
        docsan.core.SanitizeException x = Check.fails(docsan.core.SanitizeException.class,
                () -> plain.rewrite(hash, IN_HASH, null), "not built alone");
        Check.eq(docsan.core.ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
        Check.isFalse(Kind.BASE64.built(), "BASE64 is not built");
    }

    @Test
    public void everyAttributeOfTheTableHasARule() {
        for (Map.Entry<QName, Protection.Spec> e : Protection.SPECS.entrySet()) {
            String uri = e.getKey().getNamespaceURI();
            RuleSet rules = uri.equals(Protection.W) ? WmlParts.rules() : uri.equals(Protection.P) ? PmlParts.rules()
                    : SmlParts.rules();
            QName parent = uri.equals(Protection.X14) ? new QName(Protection.X14, "protectedRanges") : null;
            List<String> names = new ArrayList<>(e.getValue().legacy16());
            for (Protection.Group g : e.getValue().groups()) {
                for (String s : new String[] {g.name(), g.sid(), g.algIdExt(), g.hash(), g.salt(), g.spin()}) {
                    if (s != null) {
                        names.add(s);
                    }
                }
            }
            for (String a : names) {
                Rule r = rules.attrRule(parent, e.getKey(), new QName(e.getValue().ns(), a));
                Check.isTrue(r != null, "a rule for " + e.getKey().getLocalPart() + "/" + a);
            }
        }
    }
}

package docsan.ooxml.sml;

import docsan.core.Options;
import docsan.rules.Protection;
import docsan.testkit.Check;
import docsan.testkit.Test;

import javax.xml.namespace.QName;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static docsan.ooxml.sml.SmlPartsTest.attrs;
import static docsan.ooxml.sml.SmlPartsTest.resource;
import static docsan.ooxml.sml.SmlPartsTest.skeleton;

/**
 * A protected workbook through the standard registry in strict mode (work item H-2): workbook structure and revision
 * protection (ISO and 16-bit verifiers), file sharing (a reservation hash and its user), a protected sheet, a
 * protected range with a security descriptor, and an Excel 2010 protected range in the worksheet's extension list. Every
 * verifier opens with the fixed password, every salt is fresh, the protection flags are kept, the input's hashes and
 * salts are gone, the domain SID is regenerated, the markup is unchanged and pass 3 passes. Salts, hashes, names and
 * SIDs are invented.
 */
public class SmlProtectionTest {
    static final String X14 = SmlExtensionsTest.X14;
    static final String XM = SmlExtensionsTest.XM;

    static final String SALT1 = "QmFyZG9sZmVuIFNhbHQxMg==";          // 16 bytes
    static final String SALT2 = "V2lsbG93bWVyZSBTYWx0IFRXTw==";      // 19 bytes
    static final String SALT3 = "Q3JhbmVob2xtIHNhbHQgdGhyZWU=";      // 20 bytes
    static final String SALT4 = "RmVybmxleSBzYWx0IGZvdXIhIQ==";      // 19 bytes
    static final String SALT5 = "T3R0ZXJidXJuIHNhbHQgNQ==";          // 16 bytes
    static final String HASH512 = Base64.getEncoder().encodeToString(
            "Hawthornbeck verifier of sixty-four bytes, invented for the test".getBytes(StandardCharsets.US_ASCII));
    static final String HASH256 = Base64.getEncoder().encodeToString(
            "Mossgiel hash, thirty-two bytes!".getBytes(StandardCharsets.US_ASCII));
    static final String HASH1 = Base64.getEncoder().encodeToString(
            "Elderwyck sha1 hash!".getBytes(StandardCharsets.US_ASCII));
    static final List<String> INPUT = List.of(SALT1, SALT2, SALT3, SALT4, SALT5, HASH512, HASH256, HASH1);
    static final List<String> WORDS = List.of("bardolfen", "willowmere", "craneholm", "fernley", "otterburn",
            "hawthornbeck", "mossgiel", "elderwyck", "tamsin", "greywether", "rookhaven", "1928374650");

    static Map<String, String> parts() throws Exception {
        String book = resource("workbook.xml").replace("<workbookPr defaultThemeVersion=\"164011\"/>",
                "<fileSharing readOnlyRecommended=\"1\" userName=\"Tamsin Greywether\" algorithmName=\"SHA-256\""
                        + " hashValue=\"" + HASH256 + "\" saltValue=\"" + SALT1 + "\" spinCount=\"100000\"/>"
                        + "<workbookPr defaultThemeVersion=\"164011\"/>"
                        + "<workbookProtection workbookAlgorithmName=\"SHA-512\" workbookHashValue=\"" + HASH512
                        + "\" workbookSaltValue=\"" + SALT2 + "\" workbookSpinCount=\"100000\" revisionsPassword=\"B5EC\""
                        + " lockStructure=\"1\" lockRevision=\"1\"/>");
        String sheet = resource("sheet1.xml").replace("</sheetData>", "</sheetData>"
                + "<sheetProtection algorithmName=\"SHA-512\" hashValue=\"" + HASH512 + "\" saltValue=\"" + SALT3
                + "\" spinCount=\"20000000\" sheet=\"1\" objects=\"1\" scenarios=\"1\" formatCells=\"0\"/>"
                + "<protectedRanges><protectedRange sqref=\"B2:C3\" name=\"Rookhaven\" algorithmName=\"SHA-1\""
                + " hashValue=\"" + HASH1 + "\" saltValue=\"" + SALT4 + "\" spinCount=\"1000\" securityDescriptor="
                + "\"O:WDG:WDD:(A;;CC;;;S-1-5-21-1928374650-1112223334-1234509876-1104)\"/>"
                + "<protectedRange sqref=\"D5\" name=\"Otterburn\" password=\"9A3F\"/></protectedRanges>")
                .replace("</worksheet>", "<extLst><ext uri=\"{FC87AEE6-9EDD-4A0A-B7FB-166176984837}\" xmlns:x14=\""
                        + X14 + "\"><x14:protectedRanges><x14:protectedRange algorithmName=\"SHA-512\" hashValue=\""
                        + HASH512 + "\" saltValue=\"" + SALT5 + "\" spinCount=\"5000\" name=\"Craneholm\""
                        + " securityDescriptor=\"O:WDG:WDD:(A;;CC;;;S-1-5-21-1928374650-1112223334-1234509876-1104)\">"
                        + "<xm:sqref xmlns:xm=\"" + XM + "\">E1:F2</xm:sqref></x14:protectedRange>"
                        + "</x14:protectedRanges></ext></extLst></worksheet>");
        Map<String, String> m = new HashMap<>();
        m.put("workbook.xml", book);
        m.put("sheet1.xml", sheet);
        return m;
    }

    static SmlPartsTest.Run strict() throws Exception {
        return SmlPartsTest.run(SmlPartsTest.sample(parts()), Options.Strictness.STRICT);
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

    static String one(String xml, String element, String attr) {
        List<String> v = attrs(xml, element, attr);
        Check.eq(1, v.size(), element + "/@" + attr);
        return v.get(0);
    }

    @Test
    public void everyVerifierOpensWithTheFixedPassword() throws Exception {
        SmlPartsTest.Run r = strict();
        Check.isTrue(r.check().passed(), "pass 3 passes");
        String book = r.part("xl/workbook.xml");
        String sheet = r.part("xl/worksheets/sheet1.xml");
        Check.isTrue(opens("SHA-256", one(book, "fileSharing", "saltValue"), one(book, "fileSharing", "hashValue"),
                100000), "file sharing");
        Check.isTrue(opens("SHA-512", one(book, "workbookProtection", "workbookSaltValue"),
                one(book, "workbookProtection", "workbookHashValue"), 100000), "workbook structure");
        Check.eq("CE01", one(book, "workbookProtection", "revisionsPassword"), "revisions: the 16-bit verifier");
        Check.eq("100000", one(sheet, "sheetProtection", "spinCount"), "an unbounded spin count replaced");
        Check.isTrue(opens("SHA-512", one(sheet, "sheetProtection", "saltValue"),
                one(sheet, "sheetProtection", "hashValue"), 100000), "the sheet");
        List<String> salts = attrs(sheet, "protectedRange", "saltValue");
        List<String> hashes = attrs(sheet, "protectedRange", "hashValue");
        Check.isTrue(opens("SHA-1", salts.get(0), hashes.get(0), 1000), "the range");
        Check.eq(List.of("CE01"), attrs(sheet, "protectedRange", "password"), "the legacy range");
        Check.isTrue(opens("SHA-512", one(sheet, "x14:protectedRange", "saltValue"),
                one(sheet, "x14:protectedRange", "hashValue"), 5000), "the Excel 2010 range");
        // kept: what protection does
        Check.eq("1", one(book, "workbookProtection", "lockStructure"), "structure locked");
        Check.eq("1", one(sheet, "sheetProtection", "sheet"), "sheet protected");
        Check.eq("0", one(sheet, "sheetProtection", "formatCells"), "its options");
        Check.eq("SHA-512", one(sheet, "sheetProtection", "algorithmName"), "the algorithm's name");
        Check.eq("E1:F2", SmlExtensionsTest.all(sheet, "<xm:sqref[^>]*>([^<]*)<").get(0), "the x14 range");
    }

    @Test
    public void nothingOfTheInputVerifiersOrAccountsSurvives() throws Exception {
        SmlPartsTest.Run r = strict();
        for (Map.Entry<String, String> e : r.members().entrySet()) {
            for (String v : INPUT) {
                Check.isFalse(e.getValue().contains(v), "input verifier in " + e.getKey() + ": " + v);
            }
            String low = e.getValue().toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(low.contains(w), "planted word in " + e.getKey() + ": " + w);
            }
            for (String sub : List.of("1112223334", "1234509876")) {
                Check.isFalse(e.getValue().contains(sub), "domain sub-authority in " + e.getKey());
            }
        }
        String sheet = r.part("xl/worksheets/sheet1.xml");
        String sd = attrs(sheet, "protectedRange", "securityDescriptor").get(0);
        Check.isTrue(sd.startsWith("O:WDG:WDD:(A;;CC;;;S-1-5-21-") && sd.endsWith(")") && !sd.endsWith("-1104)"),
                "the descriptor's grammar, the domain and a relative id of four digits regenerated: " + sd);
        String[] subs = sd.substring(sd.indexOf("S-1-5-21-") + 9, sd.length() - 1).split("-");
        Check.eq(4, subs[3].length(), "the relative id's digit count");
        Check.eq(sd, one(sheet, "x14:protectedRange", "securityDescriptor"), "the same account maps alike");
        for (String salt : List.of(one(sheet, "sheetProtection", "saltValue"),
                one(r.part("xl/workbook.xml"), "workbookProtection", "workbookSaltValue"))) {
            Check.isTrue(Base64.getDecoder().decode(salt).length >= 16, "a salt of the input's length");
        }
        Check.eq(20, Base64.getDecoder().decode(one(sheet, "sheetProtection", "saltValue")).length, "20 stay 20");
    }

    @Test
    public void markupIsUnchanged() throws Exception {
        SmlPartsTest.Run r = strict();
        Map<String, String> in = parts();
        Check.eq(skeleton(in.get("workbook.xml")), skeleton(r.part("xl/workbook.xml")), "workbook markup");
        Check.eq(skeleton(in.get("sheet1.xml")), skeleton(r.part("xl/worksheets/sheet1.xml")), "sheet markup");
        Check.isTrue(SmlParts.rules().knows(new QName(SmlPartsTest.X, "ext"), new QName(X14, "protectedRanges")),
                "x14:protectedRanges admitted in the worksheet's extension list");
    }
}

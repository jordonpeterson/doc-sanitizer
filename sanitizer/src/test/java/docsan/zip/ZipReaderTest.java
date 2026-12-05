package docsan.zip;

import docsan.core.Blob;
import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.RunBudget;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** M2-1 (PLAN.md section 6, zip): every row of the table in 2.5 from a hand-built archive. Words are invented. */
public class ZipReaderTest {
    private static final byte[] TEXT = "the marrowpin sat by the quillborne\n".getBytes(StandardCharsets.UTF_8);

    private static Budget budget() {
        return RunBudget.start(Limits.DEFAULTS, System.nanoTime());
    }

    private static ZipReader open(byte[] zip) throws Exception {
        return ZipReader.open(Blob.of(zip), budget());
    }

    /** Opens and reads every member. */
    private static List<byte[]> readAll(byte[] zip, Budget b) throws Exception {
        ZipReader z = ZipReader.open(Blob.of(zip), b);
        List<byte[]> out = new ArrayList<>();
        for (ZipMember m : z.members()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            z.content(m, b, o, Long.MAX_VALUE, LogCode.LIMIT_TOTAL_BYTES);
            out.add(o.toByteArray());
        }
        return out;
    }

    private static SanitizeException refused(byte[] zip, ExitCode code, LogCode reason) {
        return refused(zip, budget(), code, reason);
    }

    private static SanitizeException refused(byte[] zip, Budget b, ExitCode code, LogCode reason) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> readAll(zip, b), reason.name());
        Check.eq(code, e.code(), "exit for " + reason.name());
        Check.eq(reason, e.reason(), "reason");
        return e;
    }

    private static byte[] named(String... names) {
        ZipMaker z = new ZipMaker();
        for (String n : names) {
            z.add(n, TEXT).stored();
        }
        return z.bytes();
    }

    @Test
    public void readsStoredAndDeflatedMembers() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", TEXT).stored();
        z.add("dir/", new byte[0]).stored();
        z.add("dir/b.txt", TEXT);
        byte[] zip = z.bytes();
        ZipReader r = open(zip);
        Check.eq(3, r.size(), "members");
        Check.eq("dir/b.txt", r.name(r.members().get(2)), "name read again");
        Check.isTrue(r.members().get(1).directory(), "folder entry");
        Check.isFalse(r.opc(), "not a package");
        List<byte[]> all = readAll(zip, budget());
        Check.bytesEq(TEXT, all.get(0), "stored");
        Check.bytesEq(TEXT, all.get(2), "deflated");
    }

    @Test
    public void readsZip64() throws Exception {
        ZipMaker z = new ZipMaker().zip64();
        z.add("a.txt", TEXT);
        z.add("b.txt", TEXT).stored();
        List<byte[]> all = readAll(z.bytes(), budget());
        Check.bytesEq(TEXT, all.get(0), "zip64 deflated");
        Check.bytesEq(TEXT, all.get(1), "zip64 stored");
    }

    @Test
    public void damagedStructureIsCorrupt() throws Exception {
        byte[] ok = named("a.txt");
        refused(java.util.Arrays.copyOf(ok, ok.length * 6 / 10), ExitCode.CORRUPT_INPUT, LogCode.ZIP_NO_END_RECORD);
        byte[] outside = ok.clone();
        int end = outside.length - 22;
        outside[end + 16] = (byte) 0xF0;          // directory offset far past the file
        refused(outside, ExitCode.CORRUPT_INPUT, LogCode.ZIP_BOUNDS);

        ZipMaker crc = new ZipMaker();
        crc.add("a.txt", TEXT).crc(12345);
        refused(crc.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_MEMBER_DATA);
        ZipMaker size = new ZipMaker();
        size.add("a.txt", TEXT).size(TEXT.length + 5L);
        refused(size.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_MEMBER_DATA);
        ZipMaker local = new ZipMaker();
        local.add("a.txt", TEXT).localName("b.txt");
        refused(local.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_LOCAL_HEADER);
        ZipMaker folder = new ZipMaker();
        folder.add("dir/", TEXT).stored();
        refused(folder.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_MEMBER_DATA);
        ZipMaker utf8 = new ZipMaker();
        utf8.add(new byte[] {'a', (byte) 0xC3, '.', 't'}, TEXT);
        refused(utf8.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_DIRECTORY_ENTRY);
    }

    @Test
    public void unknownMethodIsUnsupported() {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", TEXT).stored().method(12);
        refused(z.bytes(), ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_ZIP_METHOD);
    }

    @Test
    public void encryptionIsRefused() {
        ZipMaker bit0 = new ZipMaker();
        bit0.add("a.txt", TEXT).stored().flags(0x0801);
        refused(bit0.bytes(), ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER);
        ZipMaker bit6 = new ZipMaker();
        bit6.add("a.txt", TEXT).stored().flags(0x0841);
        refused(bit6.bytes(), ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER);
        ZipMaker localOnly = new ZipMaker();
        localOnly.add("a.txt", TEXT).stored().localFlags(0x0840);
        refused(localOnly.bytes(), ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER);
        byte[] aes = {0x01, (byte) 0x99, 7, 0, 2, 0, 'A', 'E', 1, 8, 0};
        ZipMaker central = new ZipMaker();
        central.add("a.txt", TEXT).stored().extra(aes);
        refused(central.bytes(), ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER);
        ZipMaker local = new ZipMaker();
        local.add("a.txt", TEXT).stored().localExtra(aes);
        refused(local.bytes(), ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER);
    }

    @Test
    public void unsafeNamesArePolicyViolations() {
        for (String n : List.of("/abs/a.txt", "../a.txt", "x/../../a.txt", "x/..", "dir\\a.txt", "C:/a.txt",
                "c:a.txt", "a\0.txt", "")) {
            SanitizeException e = refused(named("ok.txt", n), ExitCode.POLICY_VIOLATION, LogCode.ZIP_UNSAFE_NAME);
            Check.eq(1L, e.numbers()[0], "index of the unsafe name");
        }
    }

    @Test
    public void namesThatOnlyLookOddAreAccepted() throws Exception {
        for (String n : List.of("a..b.txt", "..a/b", "x/.../y", "1:2.txt", "./a.txt")) {
            Check.eq(2, readAll(named("ok.txt", n), budget()).size(), "accepted: " + n);
        }
    }

    @Test
    public void duplicateAndCollidingNamesArePolicyViolations() {
        refused(named("a.txt", "b.txt", "a.txt"), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
        refused(named("Notes.TXT", "notes.txt"), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
        refused(named("caf\u00e9.txt", "cafe\u0301.txt"), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
        ZipMaker folder = new ZipMaker();
        folder.add("d/", new byte[0]).stored();
        folder.add("D", TEXT).stored();
        refused(folder.bytes(), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
        refused(named("\u03a3\u0391.txt", "\u03c3\u03b1.txt"), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
    }

    @Test
    public void linksAndSpecialFilesArePolicyViolations() throws Exception {
        for (long mode : new long[] {0120777, 0010644, 0060644, 0020644, 0140755}) {
            ZipMaker z = new ZipMaker();
            z.add("ok.txt", TEXT).stored();
            z.add("link.txt", "/elsewhere/file".getBytes(StandardCharsets.US_ASCII)).stored().madeBy(0x0314)
                    .external(mode << 16);
            refused(z.bytes(), ExitCode.POLICY_VIOLATION, LogCode.ZIP_LINK);
        }
        ZipMaker regular = new ZipMaker();
        regular.add("a.txt", TEXT).madeBy(0x0314).external(0100644L << 16);
        regular.add("d/", new byte[0]).stored().madeBy(0x0314).external((0040755L << 16) | 0x10);
        regular.add("dos.txt", TEXT).external(0x20);
        Check.eq(3, readAll(regular.bytes(), budget()).size(), "regular files, folders and DOS attributes pass");
    }

    @Test
    public void memberCountTotalAndRatioAreLimits() throws Exception {
        Budget two = RunBudget.start(Limits.DEFAULTS.withMaxMembers(2), System.nanoTime());
        refused(named("a", "b", "c"), two, ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_MEMBERS);

        Budget small = RunBudget.start(Limits.DEFAULTS.withMaxTotalBytes(TEXT.length + 10L), System.nanoTime());
        refused(named("a", "b"), small, ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES);

        ZipMaker bomb = new ZipMaker();
        bomb.add("a.txt", TEXT);
        bomb.add("zeros.txt", new byte[3 * 1024 * 1024]);
        SanitizeException e = refused(bomb.bytes(), ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_RATIO);
        Check.eq(1L, e.numbers()[0], "index of the bomb");

        // Highly compressible but under the 1 MiB floor (D13 item 1): read.
        ZipMaker sheet = new ZipMaker();
        sheet.add("rows.xml", new byte[900 * 1024]);
        Check.eq(900 * 1024, readAll(sheet.bytes(), budget()).get(0).length, "under the floor");
        // Above the floor but within a generous ratio: read.
        Budget lenient = RunBudget.start(Limits.DEFAULTS.withMaxRatio(java.math.BigDecimal.valueOf(5000)), System.nanoTime());
        Check.eq(3 * 1024 * 1024, readAll(bomb.bytes(), lenient).get(1).length, "ratio allowed");
    }

    @Test
    public void overlappingMembersAreALimit() {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", TEXT).stored();
        z.add("b.txt", TEXT).stored().sameOffsetAs(0);
        refused(z.bytes(), ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OVERLAP);
    }

    @Test
    public void bytesOutsideTheStructureAreNeverMembers() throws Exception {
        byte[] stray = ZipMaker.localEntry("hidden.txt", "brannoway".getBytes(StandardCharsets.UTF_8), false);
        byte[] before = ("stub " + new String(stray, StandardCharsets.ISO_8859_1)).getBytes(StandardCharsets.ISO_8859_1);
        ZipMaker z = new ZipMaker().prefix(before).suffix("tail bytes ostrelline".getBytes(StandardCharsets.UTF_8));
        z.add("a.txt", TEXT).then(ZipMaker.localEntry("between.txt", TEXT, true));
        z.add("b.txt", TEXT).stored();
        byte[] zip = z.bytes();
        ZipReader r = open(zip);
        Check.eq(2, r.size(), "only the directory's members");
        List<byte[]> all = readAll(zip, budget());
        Check.bytesEq(TEXT, all.get(1), "offsets are the directory's");
        List<String> names = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        r.strays(budget(), () -> Long.MAX_VALUE, s -> {
            names.add(new String(s.rawName(), StandardCharsets.UTF_8));
            bodies.add(new String(s.body(), StandardCharsets.UTF_8));
        });
        Check.eq(List.of("hidden.txt", "between.txt"), names, "stray entries, in file order");
        Check.eq("brannoway", bodies.get(0), "stored stray body");
        Check.bytesEq(TEXT, bodies.get(1).getBytes(StandardCharsets.UTF_8), "deflated stray body");
    }

    @Test
    public void openOPCPackageIsRecognised() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("[content_types].XML", "<Types/>");
        Check.isTrue(open(z.bytes()).opc(), "package");
    }

    @Test
    public void commentsAndExtrasAreReadAgain() throws Exception {
        ZipMaker z = new ZipMaker().comment("archive note");
        z.add("a.txt", TEXT).comment("member note").extra(new byte[] {0x34, 0x12, 3, 0, 'x', 'y', 'z'})
                .localExtra(new byte[] {0x34, 0x12, 1, 0, 'q'});
        ZipReader r = open(z.bytes());
        ZipMember m = r.members().get(0);
        Check.eq("archive note", new String(r.comment(), StandardCharsets.UTF_8), "archive comment");
        Check.eq("member note", new String(r.comment(m), StandardCharsets.UTF_8), "member comment");
        Check.eq(7, r.extra(m).length, "central extra");
        Check.eq(5, r.local(m).extra().length, "local extra");
    }

    @Test
    public void namesAreDecodedByTheirFlag() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add(new byte[] {'n', (byte) 0x82, '.', 't'}, TEXT).flags(0);
        z.add("na\u00efve.txt", TEXT);
        ZipReader r = open(z.bytes());
        Check.eq("n\u00e9.t", r.name(r.members().get(0)), "code page 437 without bit 11");
        Check.eq("na\u00efve.txt", r.name(r.members().get(1)), "UTF-8 with bit 11");
    }

    static long crc(byte[] b) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(b);
        return c.getValue();
    }

    @Test
    public void localHeaderFieldsMustAgreeWithTheDirectory() throws Exception {
        long c = crc(TEXT);
        int n = TEXT.length;
        for (long[] f : new long[][] {{c, n + 20, n + 20}, {c + 1, n, n}, {c, n, n + 1}, {0, 0, 0}}) {
            ZipMaker z = new ZipMaker();
            z.add("a.txt", TEXT).stored().localFields(f[0], f[1], f[2]);
            refused(z.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_LOCAL_HEADER);
        }
        // Flag bit 3: zeros or the real values locally, and a data descriptor that agrees, with or without signature.
        ZipMaker ok = new ZipMaker();
        ok.add("a.txt", TEXT).descriptor(true, 0);
        ok.add("b.txt", TEXT).descriptor(false, 0);
        ok.add("c.txt", TEXT).stored().descriptor(true, 0).localFields(c, n, n);
        Check.eq(3, readAll(ok.bytes(), budget()).size(), "descriptors accepted");
        ZipMaker badDescriptor = new ZipMaker();
        badDescriptor.add("a.txt", TEXT).descriptor(true, 1);
        refused(badDescriptor.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_LOCAL_HEADER);
        ZipMaker badLocal = new ZipMaker();
        badLocal.add("a.txt", TEXT).stored().descriptor(true, 0).localFields(c, n + 9, n + 9);
        refused(badLocal.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_LOCAL_HEADER);
    }

    /** A Unicode Path extra field (0x7075) naming {@code name} for the raw name {@code raw}. */
    public static byte[] unicodePath(String raw, String name, int version, boolean rightCrc) {
        byte[] u = name.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int len = 5 + u.length;
        o.write(0x75);
        o.write(0x70);
        o.write(len & 0xFF);
        o.write(len >>> 8);
        o.write(version);
        long c = crc(raw.getBytes(StandardCharsets.UTF_8)) + (rightCrc ? 0 : 1);
        for (int k = 0; k < 4; k++) {
            o.write((int) (c >>> (8 * k)) & 0xFF);
        }
        o.writeBytes(u);
        return o.toByteArray();
    }

    @Test
    public void unicodePathNamesAreCheckedAsNames() throws Exception {
        ZipMaker up = new ZipMaker();
        up.add("ok.txt", TEXT).extra(unicodePath("ok.txt", "../escape.txt", 1, true));
        refused(up.bytes(), ExitCode.POLICY_VIOLATION, LogCode.ZIP_UNSAFE_NAME);
        ZipMaker collide = new ZipMaker();
        collide.add("a.txt", TEXT);
        collide.add("b.txt", TEXT).extra(unicodePath("b.txt", "A.TXT", 1, true));
        refused(collide.bytes(), ExitCode.POLICY_VIOLATION, LogCode.ZIP_DUPLICATE_NAME);
        ZipMaker same = new ZipMaker();
        same.add("b.txt", TEXT).extra(unicodePath("b.txt", "b.txt", 1, true));
        Check.eq(1, readAll(same.bytes(), budget()).size(), "a Unicode name equal to the raw one");
        ZipMaker shortField = new ZipMaker();
        shortField.add("a.txt", TEXT).extra(new byte[] {0x75, 0x70, 2, 0, 1, 0});
        refused(shortField.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_DIRECTORY_ENTRY);
        byte[] bad = unicodePath("a.txt", "x", 1, true);
        bad[bad.length - 1] = (byte) 0xC3;
        ZipMaker invalid = new ZipMaker();
        invalid.add("a.txt", TEXT).extra(bad);
        refused(invalid.bytes(), ExitCode.CORRUPT_INPUT, LogCode.ZIP_DIRECTORY_ENTRY);
    }
}

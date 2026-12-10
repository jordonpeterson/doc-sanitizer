package docsan.ooxml.common;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * The placeholder of an embedded OLE object (work item H-1d): a minimal OLE compound file ([MS-CFB] version 3, 512-byte
 * sectors) holding exactly the two streams [MS-OLEDS] gives every embedded object, {@code \1Ole} (2.3.3 OLEStream, for
 * an embedded object) and {@code \1CompObj} (2.3.8 CompObjStream), and nothing else: no native data, no presentation
 * stream, no property sets. Every byte is a constant of this class or of the {@link Clazz} chosen; none comes from the
 * input. The same class gives the same bytes in every run.
 *
 * <p>Layout (2560 bytes): the header; sector 0 the FAT; sector 1 the directory (root, {@code \1Ole},
 * {@code \1CompObj}, one unused entry); sector 2 the mini FAT; sector 3 the mini stream, the root entry's stream,
 * holding both streams in 64-byte mini sectors (each is under the 4096-byte cutoff, [MS-CFB] 2.2). Directory tree
 * ([MS-CFB] 2.6.4): {@code \1CompObj} is the root's child (black), {@code \1Ole} its left sibling (red), since names
 * compare by length first. Times are zero (2.6.1: the root's creation time MUST be zero; others MAY be).
 *
 * <p>The class ([MS-OLEDS] 2.3.3: with {@code Flags} 0 the storage's CLSID "MUST be set to the object class GUID of the
 * creating application") is taken from a closed table: a class whose ProgID is on the {@code ole.progid} list
 * ({@code docsan/rules/vml.rules}) and whose CLSID is published. Any other object, or one whose CLSID cannot be read,
 * becomes an OLE Package object ({@link #PACKAGE}), which holds no data of its own here.
 */
final class OlePlaceholder {
    private static final int SS = 512;
    private static final int MINI = 64;
    private static final int FREESECT = 0xFFFFFFFF;
    private static final int ENDOFCHAIN = 0xFFFFFFFE;
    private static final int FATSECT = 0xFFFFFFFD;
    private static final int NOSTREAM = 0xFFFFFFFF;
    static final byte[] SIGNATURE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A,
        (byte) 0xE1};

    /** An object class the placeholder may name: its ProgID (on {@code ole.progid}) and CLSID. */
    record Clazz(String progId, String clsid) {
        /** The CLSID as it is stored ([MS-DTYP] 2.3.4.2 GUID packet: the first three fields little-endian). */
        byte[] clsidBytes() {
            byte[] b = HexFormat.of().parseHex(clsid.replace("-", ""));
            byte[] out = b.clone();
            for (int i = 0; i < 4; i++) {
                out[i] = b[3 - i];
            }
            out[4] = b[5];
            out[5] = b[4];
            out[6] = b[7];
            out[7] = b[6];
            return out;
        }
    }

    /** The OLE Package object, the class of a placeholder whose object is not in {@link #CLASSES}. */
    static final Clazz PACKAGE = new Clazz("Package", "0003000C-0000-0000-C000-000000000046");

    /**
     * The classes a placeholder names when the object's own CLSID is one of them. Each ProgID is on {@code ole.progid};
     * each CLSID is the one oletools lists for it ({@code oletools/common/clsid.py}, KNOWN_CLSIDS: "Microsoft Excel
     * 97-2003 Worksheet (Excel.Sheet.8)", "Microsoft Word 97-2003 Document (Word.Document.8)", "Microsoft
     * Powerpoint.Show.8", ...) and that Office writes, with that ProgID, in an object's own {@code \1CompObj}; MSGraph's
     * is the one Office writes with ProgID {@code MSGraph.Chart.8}. Classes on the list with no published CLSID here
     * (Visio, Paint, the OOXML-era ProgIDs, which name embedded packages, and LibreOffice's) are not named: such an
     * object becomes a Package.
     */
    static final List<Clazz> CLASSES = List.of(
            new Clazz("Excel.Sheet.5", "00020810-0000-0000-C000-000000000046"),
            new Clazz("Excel.Sheet.8", "00020820-0000-0000-C000-000000000046"),
            new Clazz("Excel.Chart.8", "00020821-0000-0000-C000-000000000046"),
            new Clazz("Word.Document.6", "00020900-0000-0000-C000-000000000046"),
            new Clazz("Word.Document.8", "00020906-0000-0000-C000-000000000046"),
            new Clazz("Word.Picture.8", "00020907-0000-0000-C000-000000000046"),
            new Clazz("PowerPoint.Show.8", "64818D10-4F9B-11CF-86EA-00AA00B929E8"),
            new Clazz("PowerPoint.Slide.8", "64818D11-4F9B-11CF-86EA-00AA00B929E8"),
            new Clazz("MSGraph.Chart.8", "00020803-0000-0000-C000-000000000046"),
            new Clazz("Equation.3", "0002CE02-0000-0000-C000-000000000046"),
            PACKAGE);

    private static final Map<String, Clazz> BY_CLSID;

    static {
        java.util.HashMap<String, Clazz> m = new java.util.HashMap<>();
        for (Clazz c : CLASSES) {
            m.put(HexFormat.of().formatHex(c.clsidBytes()), c);
        }
        BY_CLSID = Map.copyOf(m);
    }

    private OlePlaceholder() {
    }

    /** Whether {@code head} starts with the compound file signature ([MS-CFB] 2.2 Header Signature). */
    static boolean isCompoundFile(byte[] head) {
        return head.length >= SIGNATURE.length && java.util.Arrays.equals(head, 0, SIGNATURE.length, SIGNATURE, 0,
                SIGNATURE.length);
    }

    /**
     * The class to name for the compound file {@code in}: the class in {@link #CLASSES} whose CLSID the root directory
     * entry carries, else {@link #PACKAGE}. Only the header and the root entry are read (the first entry of the first
     * directory sector, [MS-CFB] 2.6.2); anything out of range or not a root entry gives {@link #PACKAGE}.
     */
    static Clazz classOf(docsan.core.Blob in) throws java.io.IOException {
        byte[] h = in.read(0, 512);
        if (h.length < 512 || !isCompoundFile(h)) {
            return PACKAGE;
        }
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int shift = b.getShort(0x1E) & 0xFFFF;
        if (b.getShort(0x1C) != (short) 0xFFFE || shift != 9 && shift != 12) {
            return PACKAGE;
        }
        long ss = 1L << shift;
        long dir = b.getInt(0x30) & 0xFFFFFFFFL;
        if (dir >= 0xFFFFFFFAL || (dir + 2) * ss > in.length()) {
            return PACKAGE;
        }
        byte[] e = in.read((dir + 1) * ss, 128);
        if (e.length < 128 || e[0x42] != 5) {
            return PACKAGE;
        }
        Clazz c = BY_CLSID.get(HexFormat.of().formatHex(e, 0x50, 0x60));
        return c == null ? PACKAGE : c;
    }

    /** The placeholder of an object of class {@code c}. */
    static byte[] write(Clazz c) {
        byte[] ole = oleStream();
        byte[] compObj = compObjStream(c);
        int oleMinis = (ole.length + MINI - 1) / MINI;
        int compMinis = (compObj.length + MINI - 1) / MINI;
        int minis = oleMinis + compMinis;
        if (minis > SS / MINI) {
            throw new IllegalStateException("mini stream outgrows its sector");
        }
        ByteBuffer f = ByteBuffer.allocate(SS * 5).order(ByteOrder.LITTLE_ENDIAN);

        // Header ([MS-CFB] 2.2).
        f.put(0, SIGNATURE);
        f.putShort(0x18, (short) 0x003E);          // minor version
        f.putShort(0x1A, (short) 0x0003);          // major version 3
        f.putShort(0x1C, (short) 0xFFFE);          // byte order
        f.putShort(0x1E, (short) 9);               // 512-byte sectors
        f.putShort(0x20, (short) 6);               // 64-byte mini sectors
        f.putInt(0x28, 0);                         // directory sectors: 0 in version 3
        f.putInt(0x2C, 1);                         // FAT sectors
        f.putInt(0x30, 1);                         // first directory sector
        f.putInt(0x34, 0);                         // transaction signature
        f.putInt(0x38, 0x1000);                    // mini stream cutoff
        f.putInt(0x3C, 2);                         // first mini FAT sector
        f.putInt(0x40, 1);                         // mini FAT sectors
        f.putInt(0x44, ENDOFCHAIN);                // no DIFAT sectors
        f.putInt(0x48, 0);
        f.putInt(0x4C, 0);                         // DIFAT[0]: the FAT is sector 0
        for (int i = 1; i < 109; i++) {
            f.putInt(0x4C + 4 * i, FREESECT);
        }

        // Sector 0: the FAT ([MS-CFB] 2.3).
        int fat = SS;
        for (int i = 0; i < SS / 4; i++) {
            f.putInt(fat + 4 * i, FREESECT);
        }
        f.putInt(fat, FATSECT);
        f.putInt(fat + 4, ENDOFCHAIN);             // directory
        f.putInt(fat + 8, ENDOFCHAIN);             // mini FAT
        f.putInt(fat + 12, ENDOFCHAIN);            // mini stream

        // Sector 1: the directory ([MS-CFB] 2.6).
        int dir = 2 * SS;
        entry(f, dir, "Root Entry", 5, 1, NOSTREAM, NOSTREAM, 2, c.clsidBytes(), 3, minis * MINI);
        entry(f, dir + 128, "\u0001Ole", 2, 0, NOSTREAM, NOSTREAM, NOSTREAM, new byte[16], 0, ole.length);
        entry(f, dir + 256, "\u0001CompObj", 2, 1, 1, NOSTREAM, NOSTREAM, new byte[16], oleMinis, compObj.length);
        f.putInt(dir + 384 + 0x44, NOSTREAM);      // the unused entry: zeros, its links NOSTREAM (2.6.3)
        f.putInt(dir + 384 + 0x48, NOSTREAM);
        f.putInt(dir + 384 + 0x4C, NOSTREAM);

        // Sector 2: the mini FAT ([MS-CFB] 2.4): one chain per stream.
        int miniFat = 3 * SS;
        for (int i = 0; i < SS / 4; i++) {
            f.putInt(miniFat + 4 * i, FREESECT);
        }
        chain(f, miniFat, 0, oleMinis);
        chain(f, miniFat, oleMinis, compMinis);

        // Sector 3: the mini stream.
        int mini = 4 * SS;
        f.put(mini, ole);
        f.put(mini + oleMinis * MINI, compObj);
        return f.array();
    }

    private static void chain(ByteBuffer f, int miniFat, int first, int count) {
        for (int i = 0; i < count; i++) {
            f.putInt(miniFat + 4 * (first + i), i + 1 < count ? first + i + 1 : ENDOFCHAIN);
        }
    }

    private static void entry(ByteBuffer f, int at, String name, int type, int color, int left, int right, int child,
                              byte[] clsid, int start, int size) {
        byte[] n = (name + "\u0000").getBytes(StandardCharsets.UTF_16LE);
        f.put(at, n);
        f.putShort(at + 0x40, (short) n.length);
        f.put(at + 0x42, (byte) type);
        f.put(at + 0x43, (byte) color);
        f.putInt(at + 0x44, left);
        f.putInt(at + 0x48, right);
        f.putInt(at + 0x4C, child);
        f.put(at + 0x50, clsid);
        f.putInt(at + 0x74, start);
        f.putInt(at + 0x78, size);                 // stream size, high 32 bits zero (version 3)
    }

    /**
     * [MS-OLEDS] 2.3.3 OLEStream for an embedded object: Version 0x02000001, Flags 0 (embedded), LinkUpdateOption 0,
     * Reserved1 0, ReservedMonikerStreamSize 0 (so no moniker follows); the moniker fields of a linked object "MUST NOT
     * be present".
     */
    static byte[] oleStream() {
        ByteBuffer b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x02000001);
        return b.array();
    }

    /**
     * [MS-OLEDS] 2.3.8 CompObjStream: the header (2.3.7, the 28 bytes Office writes: reserved 0xFFFE0001, version
     * 0x00000A03, -1, then the class's CLSID), the ProgID as AnsiUserType (2.1.4 LengthPrefixedAnsiString, the
     * terminating NUL counted), no clipboard format (2.3.1 MarkerOrLength 0), the ProgID again as Reserved1 (where
     * Office writes it), the Unicode marker 0x71B239F4, and three empty Unicode fields (2.1.5 Length 0).
     */
    static byte[] compObjStream(Clazz c) {
        byte[] prog = (c.progId() + "\u0000").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer b = ByteBuffer.allocate(28 + 4 + prog.length + 4 + 4 + prog.length + 4 + 12)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0xFFFE0001);
        b.putInt(0x00000A03);
        b.putInt(0xFFFFFFFF);
        b.put(c.clsidBytes());
        b.putInt(prog.length).put(prog);
        b.putInt(0);
        b.putInt(prog.length).put(prog);
        b.putInt(0x71B239F4);
        b.putInt(0).putInt(0).putInt(0);
        return b.array();
    }
}

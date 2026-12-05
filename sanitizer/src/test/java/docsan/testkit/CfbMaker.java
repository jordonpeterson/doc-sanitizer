package docsan.testkit;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds minimal OLE compound files (MS-CFB, version 3, 512-byte sectors) for tests: a header, one FAT sector, one
 * directory sector holding the root and up to three entries, and one data sector whose bytes the test chooses.
 * The root's children form a chain of right siblings, so the directory tree is well formed.
 */
public final class CfbMaker {
    private static final int SS = 512;
    private final List<String> names = new ArrayList<>();
    private final List<Integer> types = new ArrayList<>();
    private byte[] data = new byte[SS];

    /** Adds a stream entry under the root. */
    public CfbMaker stream(String name) {
        return entry(name, 2);
    }

    /** Adds a storage entry under the root. */
    public CfbMaker storage(String name) {
        return entry(name, 1);
    }

    private CfbMaker entry(String name, int type) {
        if (names.size() == 3) {
            throw new IllegalStateException("three entries at most");
        }
        names.add(name);
        types.add(type);
        return this;
    }

    /** Bytes of the data sector (padded or cut to 512). */
    public CfbMaker data(byte[] d) {
        data = java.util.Arrays.copyOf(d, SS);
        return this;
    }

    private int directorySectors = 1;

    /** Makes the directory chain {@code n} sectors long; sectors after the first hold only unused entries. */
    public CfbMaker directorySectors(int n) {
        if (n < 1) {
            throw new IllegalArgumentException("at least one directory sector");
        }
        directorySectors = n;
        return this;
    }

    public byte[] bytes() {
        int perFat = SS / 4;
        int fats = 1;
        while ((long) fats * perFat < fats + directorySectors + 1) {
            fats++;
        }
        if (fats > 109) {
            throw new IllegalStateException("needs DIFAT sectors; not built here");
        }
        int dirStart = fats;
        int dataSector = fats + directorySectors;
        int total = dataSector + 1;
        ByteBuffer b = ByteBuffer.allocate(SS * (total + 1)).order(ByteOrder.LITTLE_ENDIAN);
        byte[] sig = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
        b.put(0, sig);
        b.putShort(0x18, (short) 0x3E);
        b.putShort(0x1A, (short) 3);
        b.putShort(0x1C, (short) 0xFFFE);
        b.putShort(0x1E, (short) 9);
        b.putShort(0x20, (short) 6);
        b.putInt(0x2C, fats);          // FAT sectors
        b.putInt(0x30, dirStart);      // first directory sector
        b.putInt(0x38, 0x1000);
        b.putInt(0x3C, -2);            // no mini FAT
        b.putInt(0x44, -2);            // no DIFAT sectors
        for (int i = 0; i < 109; i++) {
            b.putInt(0x4C + 4 * i, i < fats ? i : -1);
        }
        for (int i = 0; i < fats * perFat; i++) {
            int v;
            if (i < fats) {
                v = -3;                                   // a FAT sector
            } else if (i < dataSector - 1) {
                v = i + 1;                                // directory chain
            } else if (i == dataSector - 1 || i == dataSector) {
                v = -2;                                   // end of the directory chain; the data sector
            } else {
                v = -1;
            }
            b.putInt(SS + 4 * i, v);
        }
        int dir = SS * (dirStart + 1);
        dirEntry(b, dir, "Root Entry", 5, -1, names.isEmpty() ? -1 : 1);
        for (int i = 1; i < directorySectors * (SS / 128); i++) {
            int at = dir + 128 * i;
            if (i - 1 < names.size()) {
                dirEntry(b, at, names.get(i - 1), types.get(i - 1), i < names.size() ? i + 1 : -1, -1);
            } else {
                dirEntry(b, at, "", 0, -1, -1);
            }
        }
        b.put(SS * (dataSector + 1), data);
        return b.array();
    }

    private static void dirEntry(ByteBuffer b, int at, String name, int type, int right, int child) {
        byte[] n = name.getBytes(StandardCharsets.UTF_16LE);
        b.put(at, n);
        b.putShort(at + 0x40, (short) (name.isEmpty() ? 0 : n.length + 2));
        b.put(at + 0x42, (byte) type);
        b.putInt(at + 0x44, -1);       // left sibling
        b.putInt(at + 0x48, right);
        b.putInt(at + 0x4C, child);
        b.putInt(at + 0x74, -2);       // start sector: none
    }
}

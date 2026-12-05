package docsan.detect;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.RunBudget;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.zip.ZipData;
import docsan.zip.ZipDirectory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * Just enough of a zip reader to tell what a {@code PK} file is (PLAN.md 2.4): the central directory, and the
 * content of the few members detection needs. Driven by the central directory; checks each read member's local
 * header against it, its size and CRC, and the run's limits while inflating. It does not judge names, duplicates or
 * any member it does not read: that is the archive reader's job ({@link docsan.zip.ZipReader}). The directory and
 * member data are read by the same code as the archive reader ({@link ZipDirectory}, {@link ZipData}); what is
 * left here is detection's own memory bound (only the few names it looks up are kept) and its own byte count, since
 * detection runs before the run's budget does.
 *
 * <p>Failures are {@link SanitizeException}s: exit 5 for a damaged structure, 4 for an encrypted member that had to
 * be read, 3 for an unknown compression method (D13 item 4), 8 for a limit.
 */
final class ZipPeek {
    static final int SIG_LOCAL = ZipDirectory.SIG_LOCAL;
    static final int SIG_CENTRAL = ZipDirectory.SIG_CENTRAL;
    static final int SIG_END = ZipDirectory.SIG_END;
    static final int SIG_END64 = ZipDirectory.SIG_END64;
    static final int SIG_END64_LOCATOR = ZipDirectory.SIG_END64_LOCATOR;
    /** D13 item 1: the ratio is tested once a member has inflated past this. */
    static final long RATIO_FLOOR = RunBudget.RATIO_FLOOR;
    /**
     * Most bytes detection inflates from one member (exit 8 beyond). A package's root parts are far smaller: a
     * content-types part listing 10000 parts is under 2 MiB.
     */
    static final long READ_CAP = 16L * 1024 * 1024;

    /** Names, lower case, that {@link #entries} keeps; every other entry there has a null name. */
    static final java.util.Set<String> KEPT_NAMES = java.util.Set.of("[content_types].xml", "_rels/.rels", "mimetype");

    /**
     * A central-directory entry. {@code name} is decoded for matching only (UTF-8 when flagged, else Latin-1);
     * {@code name} and {@code rawName} are null in {@link #entries} unless the name is one of {@link #KEPT_NAMES}.
     */
    record Entry(int index, String name, byte[] rawName, int flags, int method, long crc, long compressedSize,
                 long size, long localOffset, boolean aes) {
        Entry withoutName() {
            return new Entry(index, null, null, flags, method, crc, compressedSize, size, localOffset, aes);
        }

        boolean encrypted() {
            return (flags & 0x0001) != 0 || (flags & 0x0040) != 0 || aes;
        }

        ZipDirectory.Entry raw() {
            return new ZipDirectory.Entry(index, -1, 0, flags, method, crc, compressedSize, size, localOffset, 0, aes,
                    rawName, new byte[0], new byte[0]);
        }
    }

    private final Blob blob;
    private final Limits limits;
    private final ZipDirectory directory;
    /** The first directory entry, its name kept only when it is one of {@link #KEPT_NAMES}. */
    private Entry first;
    /** The first entry of each of {@link #KEPT_NAMES} present, by lower-cased name. Nothing else is kept. */
    private final java.util.Map<String, Entry> kept = new java.util.LinkedHashMap<>();
    private long inflated;

    private ZipPeek(Blob blob, Limits limits, ZipDirectory directory) {
        this.blob = blob;
        this.limits = limits;
        this.directory = directory;
    }

    static boolean signature(byte[] head) {
        return ZipDirectory.signature(head);
    }

    /** Entries in the directory. */
    long count() {
        return directory.count();
    }

    /** Entries held with their names: at most one per name of {@link #KEPT_NAMES}. */
    int retained() {
        return kept.size();
    }

    /** The first entry, or null for an empty archive. Its name is null unless it is one of {@link #KEPT_NAMES}. */
    Entry first() {
        return first;
    }

    /** The first entry whose name equals {@code name} ignoring ASCII case, or null. Other names cost a rescan. */
    Entry find(String name) throws SanitizeException, IOException {
        String key = name.toLowerCase(java.util.Locale.ROOT);
        if (KEPT_NAMES.contains(key)) {
            return kept.get(key);
        }
        Entry[] found = new Entry[1];
        walk(e -> {
            if (e.name().equalsIgnoreCase(name)) {
                found[0] = e;
                return true;
            }
            return false;
        });
        return found[0];
    }

    static ZipPeek open(Blob blob, Limits limits) throws SanitizeException, IOException {
        ZipDirectory dir = ZipDirectory.locate(blob);
        if (dir.count() > limits.maxMembers()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_MEMBERS, dir.count());
        }
        ZipPeek zip = new ZipPeek(blob, limits, dir);
        // A fixed number of entries is kept, whatever the directory holds: the first, and the first of each name
        // detection looks up. A directory may hold 10000 names of 64 KiB each.
        zip.walk(e -> {
            String key = e.name().toLowerCase(java.util.Locale.ROOT);
            boolean wanted = KEPT_NAMES.contains(key);
            if (e.index() == 0) {
                zip.first = wanted ? e : e.withoutName();
            }
            if (wanted) {
                zip.kept.putIfAbsent(key, e);
            }
            return false;
        });
        return zip;
    }

    /** Called for each directory entry, name included; returns true to stop. */
    @FunctionalInterface
    interface Visitor {
        boolean visit(Entry e) throws SanitizeException, IOException;
    }

    /** Streams the central directory from the start ({@link ZipDirectory#entries}). */
    private void walk(Visitor v) throws SanitizeException, IOException {
        directory.entries(blob, e -> {
            byte[] rawName = e.rawName();
            String name = e.utf8()
                    ? new String(rawName, StandardCharsets.UTF_8)
                    : new String(rawName, StandardCharsets.ISO_8859_1);
            return v.visit(new Entry(e.index(), name, rawName, e.flags(), e.method(), e.crc(), e.compressedSize(),
                    e.size(), e.localOffset(), e.aes()));
        });
    }

    /**
     * The first entry whose name, percent escapes decoded as OPC reads them, satisfies {@code test}; found by reading
     * the directory again, so no name but the match is kept. Null when none does.
     */
    Entry findDecoded(java.util.function.Predicate<String> test) throws SanitizeException, IOException {
        Entry[] found = new Entry[1];
        walk(e -> {
            String n = OpcProbe.decode(e.name());
            if (n != null && test.test(n)) {
                found[0] = e;
                return true;
            }
            return false;
        });
        return found[0];
    }

    /**
     * The inflated content of {@code e}, of at most {@code cap} bytes: a larger member is read only up to
     * {@code cap} when {@code truncate} is set, and is a limit otherwise.
     */
    byte[] content(Entry e, long cap, boolean truncate) throws SanitizeException, IOException {
        if (e.rawName() == null) {
            throw new IllegalArgumentException("entry without its name: find it by name first");
        }
        ZipDirectory.Entry raw = e.raw();
        ZipData.Local local = ZipData.local(blob, raw, directory.offset());
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(Math.min(e.size(), cap), 1 << 20));
        try {
            ZipData.read(blob, raw, local, directory.offset(), this::account, out, cap, truncate,
                    LogCode.LIMIT_TOTAL_BYTES);
        } catch (SanitizeException x) {
            if (x.code() == ExitCode.RESOURCE_LIMIT && x.numbers().length == 0) {
                throw new SanitizeException(x.code(), x.reason(), e.index());
            }
            throw x;
        }
        return out.toByteArray();
    }

    /** Counts {@code n} more inflated bytes against the total and the member's ratio (D13 item 1). */
    private void account(long n, long produced, long compressedSoFar) throws SanitizeException {
        inflated += n;
        if (inflated > limits.maxTotalBytes()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TOTAL_BYTES);
        }
        if (produced > RATIO_FLOOR) {
            BigDecimal allowed = limits.maxRatio().multiply(BigDecimal.valueOf(Math.max(1, compressedSoFar)));
            if (BigDecimal.valueOf(produced).compareTo(allowed) > 0) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_RATIO);
            }
        }
    }

    static int u16(byte[] b, int at) {
        return ZipDirectory.u16(b, at);
    }

    static int u32(byte[] b, int at) {
        return ZipDirectory.u32(b, at);
    }

    /** Unsigned 64-bit value; negative when it does not fit a signed long, which callers treat as out of bounds. */
    static long u64(byte[] b, int at) {
        return ZipDirectory.u64(b, at);
    }
}

package docsan.zip;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads one member's data (PLAN.md 2.5): its local header is checked against the directory entry, then the data is
 * inflated with every byte metered as it is produced, and its size and CRC are checked at the end. Shared by
 * {@link ZipReader} and detection.
 *
 * <p>Findings, in the order they are checked: a local header that is missing or disagrees with the directory (exit
 * 5); encryption (exit 4); a method other than stored or deflate (exit 3, D13 item 4); data outside the file or past
 * the directory (exit 5); data running into the next member's header (exit 8, overlapping members); data that does
 * not inflate or whose size or CRC disagree (exit 5). Limits come from the {@link Meter}.
 */
public final class ZipData {
    private ZipData() {
    }

    /** Counts what a read produces; {@link docsan.core.Budget#inflated} fits. */
    @FunctionalInterface
    public interface Meter {
        void inflated(long delta, long producedSoFar, long compressedSoFar) throws SanitizeException;
    }

    /**
     * A checked local header: where the data starts, the local extra field, and whether a data descriptor follows the
     * data (flag bit 3).
     */
    public record Local(long dataStart, byte[] extra, boolean descriptor) {
        public byte[] extra() {
            return extra.clone();
        }
    }

    /**
     * Checks the local header of {@code e} and returns it.
     *
     * @param directoryOffset where the central directory starts: no member data lies at or after it
     */
    public static Local local(Blob blob, ZipDirectory.Entry e, long directoryOffset)
            throws SanitizeException, IOException {
        int i = e.index();
        byte[] h = blob.read(e.localOffset(), ZipDirectory.LOCAL_SIZE);
        if (h.length < ZipDirectory.LOCAL_SIZE || ZipDirectory.u32(h, 0) != ZipDirectory.SIG_LOCAL) {
            throw ZipDirectory.corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        int lflags = ZipDirectory.u16(h, 6);
        int lmethod = ZipDirectory.u16(h, 8);
        long lcrc = ZipDirectory.u32(h, 14) & 0xFFFFFFFFL;
        long lcsize = ZipDirectory.u32(h, 18) & 0xFFFFFFFFL;
        long lusize = ZipDirectory.u32(h, 22) & 0xFFFFFFFFL;
        int nameLen = ZipDirectory.u16(h, 26);
        int extraLen = ZipDirectory.u16(h, 28);
        byte[] lname = blob.read(e.localOffset() + ZipDirectory.LOCAL_SIZE, nameLen);
        byte[] lextra = blob.read(e.localOffset() + ZipDirectory.LOCAL_SIZE + nameLen, extraLen);
        if (lname.length != nameLen || lextra.length != extraLen) {
            throw ZipDirectory.corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        if (lmethod != e.method() || ((lflags ^ e.flags()) & 0x0001) != 0 || !Arrays.equals(lname, e.rawName())) {
            throw ZipDirectory.corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        boolean aes = false;
        boolean wideU = lusize == 0xFFFFFFFFL;
        boolean wideC = lcsize == 0xFFFFFFFFL;
        boolean wideSeen = false;
        for (int p = 0; p + 4 <= lextra.length; ) {
            int id = ZipDirectory.u16(lextra, p);
            int sz = ZipDirectory.u16(lextra, p + 2);
            int stop = Math.min(lextra.length, p + 4 + sz);
            if (id == ZipDirectory.EXTRA_AES) {
                aes = true;
            } else if (id == ZipDirectory.EXTRA_ZIP64 && (wideU || wideC) && !wideSeen) {
                wideSeen = true;
                int q = p + 4;
                if (wideU) {
                    lusize = q + 8 <= stop ? ZipDirectory.u64(lextra, q) : -1;
                    q += 8;
                }
                if (wideC) {
                    lcsize = q + 8 <= stop ? ZipDirectory.u64(lextra, q) : -1;
                }
            }
            p += 4 + sz;
        }
        // Flag bit 3: the CRC and sizes follow the data; the local header holds zeros or the real values. Otherwise
        // the local header must say exactly what the directory says (PLAN.md 2.5: a disagreeing local header is
        // corrupt), or a reader that trusts it would see other bytes as this member.
        boolean descriptor = (lflags & 0x0008) != 0;
        if (!agrees(lcrc, e.crc(), descriptor) || !agrees(lcsize, e.compressedSize(), descriptor)
                || !agrees(lusize, e.size(), descriptor)) {
            throw ZipDirectory.corrupt(LogCode.ZIP_LOCAL_HEADER, i);
        }
        if (e.encrypted() || aes || (lflags & 0x0041) != 0) {
            throw new SanitizeException(ExitCode.ENCRYPTED_OR_PROTECTED, LogCode.ENCRYPTED_MEMBER, i);
        }
        if (e.method() != 0 && e.method() != 8) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_ZIP_METHOD, i);
        }
        long dataStart = e.localOffset() + ZipDirectory.LOCAL_SIZE + nameLen + extraLen;
        if (dataStart > directoryOffset || e.compressedSize() > directoryOffset - dataStart) {
            throw ZipDirectory.corrupt(LogCode.ZIP_BOUNDS, i);
        }
        if (e.method() == 0 && e.compressedSize() != e.size()) {
            throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
        }
        return new Local(dataStart, lextra, descriptor);
    }

    private static boolean agrees(long local, long central, boolean descriptor) {
        return local == central || (descriptor && local == 0);
    }

    /**
     * The data descriptor after a member's data (flag bit 3) must agree with the directory: CRC and sizes, with or
     * without its signature, with 4- or 8-byte sizes, ending no later than {@code nextStart}.
     */
    private static void descriptor(Blob blob, ZipDirectory.Entry e, long dataEnd, long nextStart)
            throws SanitizeException, IOException {
        byte[] d = blob.read(dataEnd, 24);
        for (int sig = 0; sig <= 1; sig++) {
            int at = sig * 4;
            if (sig == 1 && (d.length < 4 || ZipDirectory.u32(d, 0) != 0x08074b50)) {
                continue;
            }
            for (int wide = 0; wide <= 1; wide++) {
                int len = at + 4 + (wide == 1 ? 16 : 8);
                if (d.length < len || dataEnd + len > nextStart) {
                    continue;
                }
                long crc = ZipDirectory.u32(d, at) & 0xFFFFFFFFL;
                long cs = wide == 1 ? ZipDirectory.u64(d, at + 4) : ZipDirectory.u32(d, at + 4) & 0xFFFFFFFFL;
                long us = wide == 1 ? ZipDirectory.u64(d, at + 12) : ZipDirectory.u32(d, at + 8) & 0xFFFFFFFFL;
                if (crc == e.crc() && cs == e.compressedSize() && us == e.size()) {
                    return;
                }
            }
        }
        throw ZipDirectory.corrupt(LogCode.ZIP_LOCAL_HEADER, e.index());
    }

    /**
     * Writes the data of {@code e} to {@code out}, at most {@code cap} bytes.
     *
     * @param nextStart where the next member's local header (or the directory) starts; data reaching past it is an
     *                  overlap (exit 8)
     * @param truncate  stop quietly at {@code cap} (detection reads a head); otherwise a member that claims or
     *                  produces more than {@code cap} is a limit ({@code capCode}, exit 8)
     * @return the bytes written
     */
    public static long read(Blob blob, ZipDirectory.Entry e, Local local, long nextStart, Meter meter,
                            OutputStream out, long cap, boolean truncate, LogCode capCode)
            throws SanitizeException, IOException {
        int i = e.index();
        long csize = e.compressedSize();
        if (local.dataStart() + csize > nextStart) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_OVERLAP, i);
        }
        if (e.size() > cap && !truncate) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, capCode, i);
        }
        CRC32 crc = new CRC32();
        long produced = 0;
        try (InputStream in = blob.open()) {
            in.skipNBytes(local.dataStart());
            byte[] buf = new byte[8192];
            byte[] ob = new byte[16384];
            long left = csize;
            if (e.method() == 0) {
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) {
                        throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
                    }
                    left -= n;
                    produced = count(produced, n, csize - left, e, meter);
                    crc.update(buf, 0, n);
                    if (truncate && produced >= cap) {
                        out.write(buf, 0, (int) (n - (produced - cap)));
                        return cap;
                    }
                    out.write(buf, 0, n);
                }
            } else {
                Inflater inf = new Inflater(true);
                try {
                    long fed = 0;
                    while (!inf.finished()) {
                        if (inf.needsInput()) {
                            if (left == 0) {
                                throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
                            }
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) {
                                throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
                            }
                            left -= n;
                            fed += n;
                            inf.setInput(buf, 0, n);
                        }
                        int n = inf.inflate(ob);
                        if (n == 0 && inf.needsDictionary()) {
                            throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
                        }
                        if (n > 0) {
                            produced = count(produced, n, fed - inf.getRemaining(), e, meter);
                            crc.update(ob, 0, n);
                            if (truncate && produced >= cap) {
                                out.write(ob, 0, (int) (n - (produced - cap)));
                                return cap;
                            }
                            out.write(ob, 0, n);
                        }
                    }
                } catch (DataFormatException x) {
                    throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
                } finally {
                    inf.end();
                }
            }
        } catch (EOFException x) {
            throw ZipDirectory.corrupt(LogCode.ZIP_BOUNDS, i);
        }
        if (produced != e.size() || crc.getValue() != e.crc()) {
            throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, i);
        }
        if (local.descriptor()) {
            descriptor(blob, e, local.dataStart() + csize, nextStart);
        }
        return produced;
    }

    /** Counts {@code n} more bytes: a member producing more than its directory entry says is corrupt. */
    private static long count(long producedSoFar, int n, long compressedSoFar, ZipDirectory.Entry e, Meter meter)
            throws SanitizeException {
        long produced = producedSoFar + n;
        if (produced > e.size()) {
            throw ZipDirectory.corrupt(LogCode.ZIP_MEMBER_DATA, e.index());
        }
        meter.inflated(n, produced, compressedSoFar);
        return produced;
    }
}

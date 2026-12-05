package docsan.zip;

/**
 * One central-directory entry of an archive the {@link ZipReader} accepted (PLAN.md 2.1). Its name, extra field and
 * comment are not held: {@link ZipReader} reads them again from the archive when asked, so a directory of many long
 * names costs a fixed amount of memory per entry.
 *
 * @param index       position in the central directory
 * @param directory   the name ends with {@code /}: a folder entry, which has no data
 * @param nextStart   where the next member's local header, or the central directory, starts: this member's data
 *                    must end there
 */
public record ZipMember(int index, long entryOffset, int madeBy, int flags, int method, long crc,
                        long compressedSize, long size, long localOffset, long external, boolean aes,
                        int nameLength, int extraLength, int commentLength, boolean directory, long nextStart) {

    /** Flag bit 0 (encrypted), bit 6 (strong encryption), or an AES record. */
    public boolean encrypted() {
        return (flags & 0x0001) != 0 || (flags & 0x0040) != 0 || aes;
    }

    /** Flag bit 11: the name is UTF-8. */
    public boolean utf8() {
        return (flags & 0x0800) != 0;
    }

    /** {@code stored} (0) or {@code deflate} (8); other methods are refused when the data is read. */
    public boolean stored() {
        return method == 0;
    }
}

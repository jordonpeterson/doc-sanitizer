package docsan.leak;

import docsan.text.TextCodec;

/**
 * How pass 1 read one archive member (M2-2): whether as HTML (a {@code charset} declaration counts) and in which
 * encoding. A text handler writes the member in that encoding, so pass 3 reads the member's output in it too, never
 * in one detected on the output (review M1-4-a: scrambled text can pass for another encoding).
 *
 * @param encoding null for a member that is itself an archive
 */
public record MemberReading(boolean html, TextCodec.Encoding encoding) {
}

package docsan.html;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.ByteText;
import docsan.text.EncodingDetector;
import docsan.text.TextCodec;

import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The encoding of an HTML document (PLAN.md 3f; work item M6-1). Detection is {@link EncodingDetector#detect} with
 * the declaration step on: a byte-order mark, else a {@code charset} declaration in the first 4096 bytes
 * ({@code <meta charset>} and {@code <meta http-equiv="Content-Type">} alike), else the content (UTF-16 without a mark,
 * UTF-8, Shift_JIS, windows-1252, stray bytes). The declared encoding drives decoding, and the output is written in the
 * encoding it was read in; nothing in this class changes M1-3's rules.
 *
 * <p>What this class adds is a refusal. A document whose encodings disagree is ambiguous, and any choice could hide
 * its text in bytes that are read in another encoding: the byte-order mark names one encoding and a declaration
 * (meta or XML declaration) names another, or the XML declaration names an encoding the content was not read in.
 * That is exit 3 ({@link LogCode#TYPE_HTML_ENCODING_CONFLICT}). A document that is pure ASCII reads the same in every
 * ASCII-compatible encoding and so conflicts with none. Mixed encodings inside one text (words of another code
 * page hidden in a UTF-8 page) are refused by {@link TextCodec#decode}, as for text.
 */
public final class HtmlEncoding {
    private static final int WINDOW = EncodingDetector.DECLARATION_WINDOW;
    private static final Pattern META = Pattern.compile("charset\\s*=\\s*[\"']?\\s*([A-Za-z0-9_.:-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern XML_DECL = Pattern.compile(
            "\\A\\s*<\\?xml\\s[^>]*?\\bencoding\\s*=\\s*[\"']([A-Za-z0-9_.:-]+)[\"']", Pattern.CASE_INSENSITIVE);
    /** Labels of UTF-16 that the detector ignores without a byte-order mark; with one they agree with it. */
    private static final Set<String> UTF16 = Set.of("utf-16", "utf-16le", "utf-16be");

    private HtmlEncoding() {
    }

    /**
     * Whether {@code label} is the name of an encoding this tool reads: a label {@link EncodingDetector#forLabel}
     * resolves, or one of the three UTF-16 names. A declaration with any other value is not an encoding and is
     * scrambled like any text.
     */
    public static boolean knownLabel(String label) {
        String l = label.trim().toLowerCase(Locale.ROOT);
        return !l.isEmpty() && (UTF16.contains(l) || EncodingDetector.forLabel(l) != null);
    }

    /**
     * Decodes {@code data} as an HTML document, or refuses it: exit 3 for a conflict between the byte-order mark and a
     * declaration, or for words of another encoding hidden in the text ({@link TextCodec#decode}).
     */
    public static ByteText decode(byte[] data) throws SanitizeException {
        TextCodec.Encoding enc = EncodingDetector.detect(data, true);
        ByteText t = TextCodec.decode(data, true);
        String head = headOf(t);
        String meta = first(META, head);
        String xml = first(XML_DECL, head);
        boolean ascii = asciiOnly(data);
        boolean utf8 = !ascii && strictUtf8(data);
        for (String label : new String[] {meta, xml}) {
            if (label != null && (conflicts(label, enc, ascii) || contradictsUtf8(label, utf8))) {
                throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_HTML_ENCODING_CONFLICT);
            }
        }
        return t;
    }

    /**
     * A page whose bytes are valid UTF-8 with a multi-byte sequence, and a declaration of another encoding (review
     * M6-1 F2): read as the declared single-byte encoding, the continuation bytes would be copied unchanged. The
     * declaration and the bytes disagree, and no guess is made. A UTF-16 label on UTF-8 bytes is the standard's
     * "read as UTF-8" and is not a contradiction.
     */
    private static boolean contradictsUtf8(String label, boolean utf8) {
        if (!utf8) {
            return false;
        }
        String l = label.toLowerCase(Locale.ROOT);
        if (utf16Label(l)) {
            return false;
        }
        Charset cs = EncodingDetector.forLabel(l);
        return cs != null && !cs.equals(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean strictUtf8(byte[] data) {
        try {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(data));
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    private static boolean utf16Label(String l) {
        return UTF16.contains(l) || l.startsWith("utf-16") || l.startsWith("utf16") || l.equals("unicode")
                || l.startsWith("ucs-2") || l.equals("unicodefffe") || l.equals("csunicode");
    }

    private static boolean conflicts(String label, TextCodec.Encoding enc, boolean ascii) {
        String l = label.toLowerCase(Locale.ROOT);
        boolean wide = enc.form() == TextCodec.Form.UTF_16LE || enc.form() == TextCodec.Form.UTF_16BE;
        if (utf16Label(l)) {
            // A UTF-16 label on a UTF-16 text agrees; on UTF-8 the standard reads it as UTF-8; on a legacy text it
            // contradicts the declaration that decided.
            return enc.form() == TextCodec.Form.LEGACY && !ascii;
        }
        Charset cs = EncodingDetector.forLabel(l);
        if (cs == null) {
            return false;                           // not an encoding: nothing to disagree with
        }
        if (wide) {
            return true;                            // the mark decided; the page names a byte encoding
        }
        return !ascii && !same(cs, enc.charset());
    }

    private static boolean same(Charset a, Charset b) {
        if (a.equals(b)) {
            return true;
        }
        Set<String> sjis = Set.of("shift_jis", "windows-31j");
        return sjis.contains(a.name().toLowerCase(Locale.ROOT)) && sjis.contains(b.name().toLowerCase(Locale.ROOT));
    }

    private static String headOf(ByteText t) {
        String text = t.text();
        return text.substring(0, Math.min(text.length(), WINDOW));
    }

    private static String first(Pattern p, String head) {
        Matcher m = p.matcher(head);
        return m.find() ? m.group(1) : null;
    }

    private static boolean asciiOnly(byte[] data) {
        for (byte b : data) {
            if (b < 0) {
                return false;
            }
        }
        return true;
    }
}

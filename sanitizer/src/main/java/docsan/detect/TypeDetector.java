package docsan.detect;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Type detection by content (PLAN.md 2.4, CONTRACT 1.2). The extension is advisory: it decides only between
 * {@code txt} and a refusal for an empty file, and makes text HTML when it says so. Whether the extension then
 * disagrees with the content is {@link DetectedType#mismatches}, and what to do about it is the caller's.
 *
 * <p>The same function serves archive members ({@link Level#MEMBER}): there an image is {@link DetectedType#IMAGE}
 * and well-formed XML is {@link DetectedType#XML} (D3) instead of a refusal and {@code txt}.
 */
public final class TypeDetector {
    public enum Level { TOP, MEMBER }

    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    private static final String ODF_MIMETYPE = "application/vnd.oasis.opendocument";

    private TypeDetector() {
    }

    /**
     * What {@code content} is.
     *
     * @param name the file or member name; only its extension is used
     * @return a supported type, a member-only type, or a refusal with its reason
     * @throws SanitizeException only for a resource limit (exit 8)
     */
    public static Detection detect(Blob content, String name, Level level, Limits limits)
            throws SanitizeException, IOException {
        try {
            return classify(content, name, level, limits);
        } catch (SanitizeException e) {
            return switch (e.code()) {
                case UNSUPPORTED_TYPE -> Detection.refused(DetectedType.UNSUPPORTED, e.reason(), e.numbers());
                case ENCRYPTED_OR_PROTECTED -> Detection.refused(DetectedType.ENCRYPTED, e.reason(), e.numbers());
                case CORRUPT_INPUT -> Detection.refused(DetectedType.CORRUPT, e.reason(), e.numbers());
                default -> throw e;
            };
        }
    }

    /** Python's {@code Path(name).suffix}: from the last dot of the last path segment, empty when that dot is first or last. */
    public static String extension(String name) {
        String n = name == null ? "" : name;
        int slash = n.lastIndexOf('/');
        n = n.substring(slash + 1);
        int i = n.lastIndexOf('.');
        return (i > 0 && i < n.length() - 1) ? n.substring(i) : "";
    }

    private static Detection classify(Blob b, String name, Level level, Limits limits)
            throws SanitizeException, IOException {
        String ext = extension(name).toLowerCase(Locale.ROOT);
        if (b.length() == 0) {
            return ext.isEmpty() || ext.equals(".txt")
                    ? Detection.of(DetectedType.TXT)
                    : Detection.refused(DetectedType.CORRUPT, LogCode.CORRUPT_EMPTY);
        }
        byte[] head = b.read(0, 64);
        if (startsWith(head, OLE)) {
            return Ole.encryptedPackage(b)
                    ? Detection.refused(DetectedType.ENCRYPTED, LogCode.ENCRYPTED_OLE)
                    : Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_LEGACY_OLE);
        }
        if (startsWith(head, "%PDF-".getBytes(StandardCharsets.US_ASCII))) {
            return Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_PDF);
        }
        if (startsWith(head, "{\\rtf".getBytes(StandardCharsets.US_ASCII))) {
            return Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_RTF);
        }
        if (ZipPeek.signature(head)) {
            return Detection.of(zip(b, limits));
        }
        if (Images.recognize(head)) {
            return level == Level.MEMBER
                    ? Detection.of(DetectedType.IMAGE)
                    : Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_IMAGE);
        }
        TextProbe.Family family = TextProbe.family(b);
        if (!TextProbe.isText(b, family)) {
            return Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_UNKNOWN_CONTENT);
        }
        String text = TextProbe.head(b, family);
        if (TextProbe.looksLikeMultipart(text)) {
            return Detection.refused(DetectedType.UNSUPPORTED, LogCode.TYPE_MIME);
        }
        if (DetectedType.HTML.extensions().contains(ext) || TextProbe.looksLikeHtml(text)) {
            return Detection.of(DetectedType.HTML);
        }
        if (level == Level.MEMBER && TextProbe.startsWithMarkup(text) && wellFormedXml(b)) {
            return Detection.of(DetectedType.XML);
        }
        return Detection.of(DetectedType.TXT);
    }

    /** A {@code PK} file: an Office package, an ODF file (refused), or a plain zip. */
    private static DetectedType zip(Blob b, Limits limits) throws SanitizeException, IOException {
        ZipPeek zip = ZipPeek.open(b, limits);
        if (zip.find(OpcProbe.CONTENT_TYPES) != null) {
            return OpcProbe.detect(zip);
        }
        ZipPeek.Entry first = zip.first();
        if (first != null && "mimetype".equals(first.name())) {
            if (!first.encrypted() && (first.method() == 0 || first.method() == 8)) {
                byte[] m = zip.content(first, 256, true);
                if (new String(m, StandardCharsets.ISO_8859_1).startsWith(ODF_MIMETYPE)) {
                    throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_ODF);
                }
            }
        }
        return DetectedType.ZIP;
    }

    /**
     * Most input bytes the XML probe lets the parser read for one event. The JDK parser holds a whole attribute value
     * in memory (element names are capped by the JDK itself; text arrives in pieces), so this bounds what one probe can
     * hold. Content that needs more is not probed further and stays {@code txt}.
     */
    static final long MAX_XML_EVENT_BYTES = 4L * 1024 * 1024;

    /** Well-formed XML with no document type declaration, read by a parser that never fetches anything. */
    private static boolean wellFormedXml(Blob b) throws IOException {
        XMLStreamReader r = null;
        try (EventBound in = new EventBound(b.open())) {
            r = OpcProbe.secureFactory().createXMLStreamReader(in);
            while (r.hasNext()) {
                in.reset();
                int ev = r.next();
                if (ev == XMLStreamConstants.DTD || ev == XMLStreamConstants.ENTITY_REFERENCE) {
                    return false;
                }
            }
            return true;
        } catch (XMLStreamException e) {
            return false;
        } catch (EventBound.Exceeded e) {
            return false;
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (XMLStreamException e) {
                    // nothing held but memory
                }
            }
        }
    }

    /** A stream that fails once more than {@link #MAX_XML_EVENT_BYTES} are read since the last {@link #reset}. */
    private static final class EventBound extends java.io.FilterInputStream {
        /** Thrown past the bound; unchecked, so the parser cannot wrap it as a parse error. */
        static final class Exceeded extends RuntimeException {
            private static final long serialVersionUID = 1L;

            Exceeded() {
                super(null, null, false, false);
            }
        }

        private long since;

        EventBound(InputStream in) {
            super(in);
        }

        @Override
        public void reset() {
            since = 0;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public int read() throws IOException {
            int c = super.read();
            if (c >= 0) {
                count(1);
            }
            return c;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            int n = super.read(buf, off, len);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) {
            since += n;
            if (since > MAX_XML_EVENT_BYTES) {
                throw new Exceeded();
            }
        }
    }

    private static boolean startsWith(byte[] b, byte[] prefix) {
        if (b.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (b[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}

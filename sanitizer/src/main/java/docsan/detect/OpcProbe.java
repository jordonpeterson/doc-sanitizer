package docsan.detect;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import docsan.xml.XmlOracle;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The main part of an OPC package and its content type (PLAN.md 2.4): {@code /_rels/.rels} names the main part by
 * its office-document relationship, {@code [Content_Types].xml} gives its type, and the type is one of the nine
 * supported Office types or the package is refused with exit 3. Neither part may declare a document type; the
 * reader never processes one.
 */
final class OpcProbe {
    static final String CONTENT_TYPES = "[Content_Types].xml";
    static final String ROOT_RELS = "_rels/.rels";
    static final String NS_CONTENT_TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String NS_RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final List<String> OFFICE_DOCUMENT = List.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument");

    /** Main-part content types (lower case, no parameters) of the nine supported Office types (CONTRACT 1.6). */
    static final Map<String, DetectedType> MAIN_TYPES = Map.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", DetectedType.DOCX,
            "application/vnd.ms-word.document.macroenabled.main+xml", DetectedType.DOCM,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template.main+xml", DetectedType.DOTX,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml", DetectedType.XLSX,
            "application/vnd.ms-excel.sheet.macroenabled.main+xml", DetectedType.XLSM,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml", DetectedType.XLTX,
            "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml", DetectedType.PPTX,
            "application/vnd.ms-powerpoint.presentation.macroenabled.main+xml", DetectedType.PPTM,
            "application/vnd.openxmlformats-officedocument.presentationml.template.main+xml", DetectedType.POTX);

    private OpcProbe() {
    }

    /**
     * The package's type; refusals are exceptions with exit 3, 4 or 5, limits with exit 8. Both parts are read
     * once, up to {@link ZipPeek#READ_CAP}, and streamed through the parser: only the values looked for are kept.
     */
    static DetectedType detect(ZipPeek zip) throws SanitizeException, IOException {
        ZipPeek.Entry ct = zip.find(CONTENT_TYPES);
        ZipPeek.Entry rels = zip.find(ROOT_RELS);
        if (rels == null) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_OPC_NO_MAIN);
        }
        String[] target = new String[1];
        int[] mains = new int[1];
        forEachChild(zip.content(rels, ZipPeek.READ_CAP, false), rels.index(),
                NS_RELATIONSHIPS, "Relationships", "Relationship", new String[] {"Type", "Target", "TargetMode"}, r -> {
                    if (r[0] != null && OFFICE_DOCUMENT.contains(r[0].trim()) && !"External".equals(r[2])) {
                        mains[0]++;
                        if (target[0] == null) {
                            target[0] = r[1] == null ? "" : r[1];
                        }
                    }
                });
        if (mains[0] > 1) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_MAIN_AMBIGUOUS);
        }
        if (target[0] == null) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_OPC_NO_MAIN);
        }
        String part = target[0].isEmpty() ? null : resolve(target[0]);
        if (part == null || findPart(zip, part) == null) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_PART_MISSING);
        }

        int slash = part.lastIndexOf('/');
        int dot = part.lastIndexOf('.');
        String ext = dot > slash ? part.substring(dot + 1) : "";
        String[] byOverride = new String[1];
        String[] byDefault = new String[1];
        forEachChild(zip.content(ct, ZipPeek.READ_CAP, false), ct.index(),
                NS_CONTENT_TYPES, "Types", null, new String[] {"PartName", "Extension", "ContentType"}, t -> {
                    if (t[2] == null) {
                        return;
                    }
                    if (t[0] != null && byOverride[0] == null && part.equalsIgnoreCase(decode(t[0].trim()))) {
                        byOverride[0] = t[2];
                    } else if (t[0] == null && t[1] != null && byDefault[0] == null
                            && t[1].trim().equalsIgnoreCase(ext)) {
                        byDefault[0] = t[2];
                    }
                });
        String type = byOverride[0] != null ? byOverride[0] : byDefault[0];
        if (type == null) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_MAIN_UNTYPED);
        }
        int semi = type.indexOf(';');
        String key = (semi >= 0 ? type.substring(0, semi) : type).trim().toLowerCase(Locale.ROOT);
        DetectedType d = MAIN_TYPES.get(key);
        if (d == null) {
            throw new SanitizeException(ExitCode.UNSUPPORTED_TYPE, LogCode.TYPE_OPC_MAIN_UNSUPPORTED);
        }
        return d;
    }

    /** The zip entry holding part {@code partName} ("/word/document.xml"), compared as OPC does, or null. */
    private static ZipPeek.Entry findPart(ZipPeek zip, String partName) throws SanitizeException, IOException {
        String want = partName.substring(1);
        return zip.findDecoded(n -> n.equalsIgnoreCase(want));
    }

    /**
     * A relationship target of the package root as a part name: absolute, dot segments removed, percent escapes
     * decoded as UTF-8. Null when it leaves the package, names no part, or is not a plain reference.
     */
    static String resolve(String target) {
        String t = target.trim();
        if (t.isEmpty() || t.indexOf('?') >= 0 || t.indexOf('#') >= 0 || t.indexOf('\\') >= 0
                || t.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String seg : t.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                if (out.isEmpty()) {
                    return null;
                }
                out.remove(out.size() - 1);
            } else {
                out.add(seg);
            }
        }
        if (out.isEmpty() || t.endsWith("/")) {
            return null;
        }
        return decode("/" + String.join("/", out));
    }

    /** Percent escapes decoded as UTF-8; null when an escape is malformed or the bytes are not UTF-8. */
    static String decode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '%') {
                if (i + 2 >= raw.length) {
                    return null;
                }
                int hi = Character.digit(raw[i + 1], 16);
                int lo = Character.digit(raw[i + 2], 16);
                if (hi < 0 || lo < 0) {
                    return null;
                }
                b.write(hi << 4 | lo);
                i += 2;
            } else {
                b.write(raw[i]);
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b.toByteArray())).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        }
    }

    /**
     * Calls {@code sink} with the given attributes (null when absent) of each child of the root, in document order,
     * keeping nothing. The root must be {@code root} in {@code ns}; children are taken when in {@code ns} and named
     * {@code child}, or, when {@code child} is null, named {@code Default} or {@code Override}. The part is checked by
     * the lossless scanner and the StAX oracle ({@link XmlOracle#check}, M3-1), which never fetch anything and never
     * print the parser's messages: a document type declaration is refused, malformed XML is exit 5, XML in an
     * encoding other than UTF-8 or UTF-16 is exit 3.
     */
    static void forEachChild(byte[] xml, int index, String ns, String root, String child, String[] attrs,
                             java.util.function.Consumer<String[]> sink) throws SanitizeException {
        try {
            XmlOracle.check(xml, TypeDetector.DETECTION);
        } catch (SanitizeException e) {
            if (e.code() != ExitCode.CORRUPT_INPUT) {
                throw e;
            }
            throw new SanitizeException(ExitCode.CORRUPT_INPUT,
                    e.reason() == LogCode.XML_DOCTYPE ? LogCode.OPC_DOCTYPE : LogCode.OPC_XML, index);
        }
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(xml), TypeDetector.DETECTION);
        for (XmlToken t; (t = c.next()) != null; ) {
            if (!(t instanceof XmlToken.Start s)) {
                continue;
            }
            int depth = c.path().depth();
            String uri = s.name().getNamespaceURI();
            String local = s.name().getLocalPart();
            if (depth == 1 && !(ns.equals(uri) && root.equals(local))) {
                throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.OPC_XML, index);
            }
            if (depth == 2 && ns.equals(uri)
                    && (child == null ? (local.equals("Default") || local.equals("Override")) : child.equals(local))) {
                String[] v = new String[attrs.length];
                for (XmlToken.Attr a : s.attributes()) {
                    if (a.declaration() || !a.name().getNamespaceURI().isEmpty()) {
                        continue;
                    }
                    for (int i = 0; i < attrs.length; i++) {
                        if (attrs[i].equals(a.name().getLocalPart())) {
                            v[i] = a.value();
                        }
                    }
                }
                sink.accept(v);
            }
        }
    }
}

package docsan.html;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.ByteText;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** M6-1: the declared encoding drives decoding; a conflict is refused (exit 3). Hand-made bytes. */
public class HtmlEncodingTest {
    private static byte[] b(String s, Charset cs) {
        return s.getBytes(cs);
    }

    private static byte[] cat(byte[] a, byte[] c) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(a);
        o.writeBytes(c);
        return o.toByteArray();
    }

    private static SanitizeException refused(byte[] data, String what) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> HtmlEncoding.decode(data), what);
        Check.eq(ExitCode.UNSUPPORTED_TYPE, e.code(), what + ": exit 3");
        Check.eq(LogCode.TYPE_HTML_ENCODING_CONFLICT, e.reason(), what + ": reason");
        return e;
    }

    @Test
    public void declaredLegacyCharsetDecodesTheBytes() throws Exception {
        String page = "<meta charset=\"windows-1252\"><p>café</p>";
        ByteText t = HtmlEncoding.decode(b(page, Charset.forName("windows-1252")));
        Check.eq(page, t.text(), "decoded through the declaration");
        String sjis = "<meta charset=\"Shift_JIS\"><p>日本語</p>";
        Check.eq(sjis, HtmlEncoding.decode(b(sjis, Charset.forName("Shift_JIS"))).text(), "Shift_JIS");
    }

    @Test
    public void utf8WithAndWithoutDeclaration() throws Exception {
        String page = "<meta charset=\"utf-8\"><p>café 日本</p>";
        Check.eq(page, HtmlEncoding.decode(b(page, StandardCharsets.UTF_8)).text(), "declared");
        String bare = "<p>café</p>";
        Check.eq(bare, HtmlEncoding.decode(b(bare, StandardCharsets.UTF_8)).text(), "undeclared");
        byte[] bom = cat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, b(page, StandardCharsets.UTF_8));
        Check.eq(page, HtmlEncoding.decode(bom).text().replace("﻿", ""), "with a BOM");
    }

    @Test
    public void utf16WithABomAgreesWithAUtf16Label() throws Exception {
        String page = "<meta charset=\"utf-16\"><p>caf\u00e9</p>";
        byte[] le = cat(new byte[] {(byte) 0xFF, (byte) 0xFE}, b(page, StandardCharsets.UTF_16LE));
        Check.isTrue(HtmlEncoding.decode(le).text().contains("caf\u00e9"), "UTF-16LE");
        byte[] be = cat(new byte[] {(byte) 0xFE, (byte) 0xFF}, b(page, StandardCharsets.UTF_16BE));
        Check.isTrue(HtmlEncoding.decode(be).text().contains("caf\u00e9"), "UTF-16BE");
        String as8 = "<meta charset=\"utf-8\"><p>caf\u00e9</p>";
        byte[] other = cat(new byte[] {(byte) 0xFE, (byte) 0xFF}, b(as8, StandardCharsets.UTF_16BE));
        refused(other, "a UTF-16 BOM with a utf-8 label is a conflict, not a choice");
    }

    @Test
    public void bomAndDeclarationConflict() throws Exception {
        String page = "<meta charset=\"windows-1252\"><p>café</p>";
        byte[] le = cat(new byte[] {(byte) 0xFF, (byte) 0xFE}, b(page, StandardCharsets.UTF_16LE));
        refused(le, "UTF-16 BOM with a byte-encoding label");
        byte[] u8 = cat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, b(page, StandardCharsets.UTF_8));
        refused(u8, "UTF-8 BOM with a windows-1252 label");
    }

    @Test
    public void xmlDeclarationConflictsToo() throws Exception {
        String page = "<?xml version=\"1.0\" encoding=\"iso-8859-1\"?><p>café</p>";
        byte[] u8 = cat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, b(page, StandardCharsets.UTF_8));
        refused(u8, "UTF-8 BOM with an XML declaration naming another encoding");
    }

    @Test
    public void asciiOnlyConflictsWithNothing() throws Exception {
        String page = "<meta charset=\"shift_jis\"><p>plain</p>";
        Check.eq(page, HtmlEncoding.decode(b(page, StandardCharsets.US_ASCII)).text(), "ascii");
    }

    @Test
    public void knownLabels() {
        for (String l : new String[] {"utf-8", "UTF-8", "windows-1252", "iso-8859-1", "shift_jis", "euc-jp", "utf-16"}) {
            Check.isTrue(HtmlEncoding.knownLabel(l), l);
        }
        for (String l : new String[] {"", "quillborne-9", "utf-8; x=y", "x".repeat(100)}) {
            Check.isFalse(HtmlEncoding.knownLabel(l), "<" + l + ">");
        }
    }
}

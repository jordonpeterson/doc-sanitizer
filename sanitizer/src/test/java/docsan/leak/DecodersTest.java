package docsan.leak;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * M1-4: each decoding behaves as the gate's Python does. The expected values of the reference cases were taken from
 * Python 3.12's {@code html.unescape} on these invented strings.
 */
public class DecodersTest {

    private static String cps(String hex) {
        StringBuilder b = new StringBuilder();
        for (String h : hex.trim().split(" +")) {
            if (!h.isEmpty()) {
                b.appendCodePoint(Integer.parseInt(h, 16));
            }
        }
        return b.toString();
    }

    private static final String[][] UNESCAPE = {
        {"caf&eacute;", "0063 0061 0066 00E9"},
        {"&amp;", "0026"},
        {"&ampxyz;", "0026 0078 0079 007A 003B"},
        {"&amp;x", "0026 0078"},
        {"&#x41;&#65", "0041 0041"},
        {"&#1;ab", "0061 0062"},
        {"ab&#1;cd", "0061 0062 0063 0064"},
        {"&#xD800;", "FFFD"},
        {"&#128;", "20AC"},
        {"&hellip", "0026 0068 0065 006C 006C 0069 0070"},
        {"&hellip;", "2026"},
        {"&notit;", "00AC 0069 0074 003B"},
        {"&notin;", "2209"},
        {"&#0;", "FFFD"},
        {"&#x110000;", "FFFD"},
        {"&#13;", "000D"},
        {"&lt;b&gt;", "003C 0062 003E"},
        {"&Eacute", "00C9"},
        {"&eacuteabc", "00E9 0061 0062 0063"},
        {"&#;", "0026 0023 003B"},
        {"&#x;", "0026 0023 0078 003B"},
        {"&", "0026"},
        {"a & b", "0061 0020 0026 0020 0062"},
        {"&zwj;", "200D"},
        {"&#99999999999999999999;", "FFFD"},
        {"&CounterClockwiseContourIntegral;", "2233"},
        {"&ampé;", "0026 00E9 003B"},
        {"&#x1F600;", "1F600"},
        {"&NotNestedGreaterGreater;", "2AA2 0338"},
        {"&nGt;", "226B 20D2"},
        {"&#x9F;", "0178"},
        {"&#x81;", "0081"},
        {"&#xFFFE;", ""},
        {"&#xFDD0;x", "0078"},
        {"&lt&gt", "003C 003E"},
        {"&am", "0026 0061 006D"},
        {"&amp", "0026"},
        {"&a", "0026 0061"},
    };

    @Test
    public void referencesDecodeAsHtmlUnescapeDoes() {
        for (String[] c : UNESCAPE) {
            String want = cps(c[1]);
            Check.eq(want, Decoders.unescape(c[0]).toString(), "text " + c[0]);
            byte[] b = Decoders.unescape(c[0].getBytes(StandardCharsets.UTF_8));
            String got = b == null ? c[0] : new String(b, StandardCharsets.UTF_8);
            Check.eq(want, got, "bytes " + c[0]);
        }
        String forty = "&" + "a".repeat(40) + ";";
        Check.eq(forty, Decoders.unescape(forty).toString(), "long name left alone");
        Check.eq(2231, Decoders.namedCount(), "WHATWG table size");
    }

    @Test
    public void byteLevelReferencesKeepUndecodableBytes() {
        byte[] in = {'a', (byte) 0xFF, '&', 'a', 'm', 'p', ';', (byte) 0xC3};
        byte[] out = Decoders.unescape(in);
        Check.bytesEq(new byte[] {'a', (byte) 0xFF, '&', (byte) 0xC3}, out, "invalid bytes copied");
        Check.isTrue(Decoders.unescape("no refs".getBytes(StandardCharsets.US_ASCII)) == null, "null when unchanged");
        String s = "no refs";
        Check.isTrue(Decoders.unescape(s) == s, "same object when unchanged");
    }

    @Test
    public void percentEscapes() {
        Check.eq("a b%zz%4", new String(Decoders.unpercent("a%20b%zz%4".getBytes(StandardCharsets.US_ASCII)),
                StandardCharsets.ISO_8859_1), "decoded and left");
        Check.bytesEq(new byte[] {(byte) 0xE9}, Decoders.unpercent("%e9".getBytes(StandardCharsets.US_ASCII)), "lower hex");
        Check.isTrue(Decoders.unpercent("100%".getBytes(StandardCharsets.US_ASCII)) == null, "nothing to decode");
    }

    @Test
    public void backslashEscapes() {
        String[][] cases = {
            {"\\u0071uill", "quill"},
            {"\\x71uill", "quill"},
            {"\\71 uill", "quill"},
            {"\\71uill", "quill"},
            {"\\71ab", "熫"},
            {"\\000071uill", "quill"},
            {"\\ud800x", "\\ud800x"},
            {"\\0 x", "\\0 x"},
            {"\\FFFFFF", "\\FFFFFF"},
            {"\\u00", "\\u00"},
            {"\\x4", "\\x4"},
            {"\\\\x71", "\\q"},
            {"\\e9t\\E9 \\u00e9", "étéé"},
        };
        for (String[] c : cases) {
            byte[] out = Decoders.unbackslash(c[0].getBytes(StandardCharsets.UTF_8));
            Check.eq(c[1], out == null ? c[0] : new String(out, StandardCharsets.UTF_8), c[0]);
        }
    }

    @Test
    public void base64RunsOfTwentyFourOrMore() {
        String b = Base64.getEncoder().encodeToString("quillborne vantreck marrow".getBytes(StandardCharsets.US_ASCII));
        byte[] text = ("x " + b + " y").getBytes(StandardCharsets.US_ASCII);
        List<Decoders.Decoded> runs = Decoders.base64Runs(text);
        Check.eq(1, runs.size(), "one run");
        Check.eq(2, runs.get(0).start(), "start");
        Check.eq("quillborne vantreck marrow", new String(runs.get(0).data(), StandardCharsets.US_ASCII), "decoded");
        Check.eq(0, Decoders.base64Runs("abcdefghijklmnopqrstuvw".getBytes(StandardCharsets.US_ASCII)).size(), "23 chars");
        Check.eq(1, Decoders.base64Runs("abcdefghijklmnopqrstuvwx".getBytes(StandardCharsets.US_ASCII)).size(), "24 chars");
        // URL-safe alphabet and a dangling last character
        byte[] raw = {(byte) 0xFB, (byte) 0xFF, (byte) 0xBF, 'q', 'u', 'i', 'l', 'l', 'b', 'o', 'r', 'n', 'e', ' ', 'v', 'a',
            'n', 't', 'r', 'e', 'c'};
        String url = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Check.isTrue(url.contains("-") || url.contains("_"), "sample uses the URL-safe alphabet");
        byte[] got = Decoders.base64Runs((url + "Q").getBytes(StandardCharsets.US_ASCII)).get(0).data();
        Check.bytesEq(raw, got, "url-safe, a 4n+1 run loses its last character");
    }

    @Test
    public void utf16ByTheGatesTest() {
        Check.isTrue(Decoders.utf16("a\0b\0c".getBytes(StandardCharsets.ISO_8859_1)) == null, "odd length");
        Check.isTrue(Decoders.utf16("plain ascii text".getBytes(StandardCharsets.US_ASCII)) == null, "no zeros");
        byte[] le = "quillborne".getBytes(StandardCharsets.UTF_16LE);
        Check.eq("quillborne", new String(Decoders.utf16(le), StandardCharsets.UTF_8), "little-endian by zeros");
        byte[] be = "quillborne".getBytes(StandardCharsets.UTF_16BE);
        Check.eq("quillborne", new String(Decoders.utf16(be), StandardCharsets.UTF_8), "big-endian by zeros");
        byte[] bom = {(byte) 0xFF, (byte) 0xFE, 'a', 0};
        Check.bytesEq(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a'}, Decoders.utf16(bom), "BOM kept as U+FEFF");
        byte[] lone = {(byte) 0xFF, (byte) 0xFE, 'a', 0, 0, (byte) 0xD8, 0, (byte) 0xD8, 0, (byte) 0xDC, 0, (byte) 0xDC, 'b', 0};
        Check.bytesEq(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', (byte) 0xED, (byte) 0xA0, (byte) 0x80, (byte) 0xF0, (byte) 0x90, (byte) 0x80,
            (byte) 0x80, (byte) 0xED, (byte) 0xB0, (byte) 0x80, 'b'}, Decoders.utf16(lone), "pairs joined, lone kept");
    }

    @Test
    public void blankBlobsCutsWordsAtMixedRuns() {
        String run = "Ab3".repeat(15);
        Check.eq("x  éclair", Decoders.blankBlobs("x " + run + "éclair").toString(), "blanked");
        String lower = "abc".repeat(15);
        String s = "x " + lower + "éclair";
        Check.isTrue(Decoders.blankBlobs(s) == s, "one case only: kept");
        String shortRun = "Ab3".repeat(13);
        Check.isTrue(Decoders.blankBlobs(shortRun + "é") instanceof String, "short run kept");
        Check.eq(shortRun + "é", Decoders.blankBlobs(shortRun + "é").toString(), "39 chars kept");
    }

    @Test
    public void compressedStreams() throws Exception {
        byte[] text = "quillborne vantreck marrowpins".getBytes(StandardCharsets.US_ASCII);
        java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream d = new java.util.zip.DeflaterOutputStream(z)) {
            d.write(text);
        }
        byte[] host = new byte[z.size() + 10];
        System.arraycopy(z.toByteArray(), 0, host, 5, z.size());
        Check.isTrue(Decoders.zlibHeader(host, 5) && !Decoders.zlibHeader(host, 4), "header");
        Decoders.Inflated s = Decoders.inflate(host, 5, 1000);
        Check.bytesEq(text, s.data(), "inflated");
        Check.isFalse(s.more(), "complete");
        Decoders.Inflated cut = Decoders.inflate(host, 5, 10);
        Check.eq(10, cut.data().length, "stops at the limit");
        Check.isTrue(cut.more(), "says there is more");
        Decoders.Inflated exact = Decoders.inflate(host, 5, text.length);
        Check.isFalse(exact.more(), "exactly the limit is not more");
        Check.isFalse(Decoders.inflate(host, 0, 1000).ok(), "not a stream");
        java.io.ByteArrayOutputStream g = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream d = new java.util.zip.GZIPOutputStream(g)) {
            d.write(text);
        }
        Check.bytesEq(text, Decoders.gunzip(g.toByteArray(), 1000).data(), "gzip");
        Check.isTrue(Decoders.gunzip(g.toByteArray(), 10).more(), "gzip cut at the limit");
        Check.isFalse(Decoders.gunzip(g.toByteArray(), text.length).more(), "gzip exactly the limit");
        Check.isTrue(Decoders.gunzip(text, 1000) == null, "not gzip");
    }

    @Test
    public void numericReferenceTable() {
        Check.eq("�", Decoders.numeric(0), "zero");
        Check.eq("", Decoders.numeric(0x0B), "VT removed");
        Check.eq("\f", Decoders.numeric(0x0C), "FF kept");
        Check.eq("", Decoders.numeric(0x7F), "DEL removed");
        Check.eq("", Decoders.numeric(0x10FFFF), "noncharacter removed");
        Check.eq("€", Decoders.numeric(0x80), "windows-1252 remap");
    }
}

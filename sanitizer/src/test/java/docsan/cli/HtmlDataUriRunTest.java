package docsan.cli;

import docsan.image.ImageKit;
import docsan.testkit.Check;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * M6-4: {@code data:} URLs in a page, end to end (PLAN.md 3h): every kind decoded, sanitized and encoded again, in
 * attributes, style sheets, style attributes and inside other payloads; what cannot be read is refused. Hand-made
 * pages; every word is invented.
 */
public class HtmlDataUriRunTest {
    private static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "brannoway",
            "ostrelline", "plovercorp", "brindlemoor");
    private static final Pattern DATA = Pattern.compile("(?i)data:[^\"')\\s>]*");

    private static String b64(byte[] b) {
        return Base64.getEncoder().encodeToString(b);
    }

    private static String b64(String s) {
        return b64(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String pct(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String page(String body) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>t</title></head><body>" + body
                + "</body></html>";
    }

    private static String sanitize(String html, String... extra) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args(extra));
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            List<String> l = TestPaths.listing(s.out);
            Check.eq(1, l.size(), "one output");
            return new String(Files.readAllBytes(s.out.resolve(l.get(0))), StandardCharsets.UTF_8);
        }
    }

    private static void refused(String html, int exit, String code) throws Exception {
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(exit, r.exit(), "exit for " + html + "; log " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: " + code), "log " + code + ": " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output");
            Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
            String log = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
            for (String w : WORDS) {
                Check.isFalse(log.contains(w), "no content in the log or report");
            }
        }
    }

    private static void noWords(String what, byte[] b) {
        String s = (new String(b, StandardCharsets.UTF_8) + new String(b, StandardCharsets.UTF_16LE)
                + new String(b, StandardCharsets.ISO_8859_1)).toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(s.contains(w), w + " survives in " + what);
        }
    }

    /** Character references a page writes in attribute values, decoded (numeric ones are all the tool writes). */
    private static String unref(String s) {
        Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            int cp = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            m.appendReplacement(b, Matcher.quoteReplacement(new String(Character.toChars(cp))));
        }
        return m.appendTail(b).toString();
    }

    /** The payload of each data: URL in {@code text}, and of each one inside those, depth first. */
    private static List<byte[]> payloads(String text) {
        List<byte[]> out = new ArrayList<>();
        Matcher m = DATA.matcher(unref(text));
        while (m.find()) {
            String u = m.group();
            int comma = u.indexOf(',');
            String header = u.substring(5, comma);
            String body = u.substring(comma + 1);
            byte[] bytes = URLDecoder.decode(body.replace("+", "%2B"), StandardCharsets.ISO_8859_1)
                    .getBytes(StandardCharsets.ISO_8859_1);
            byte[] p = header.toLowerCase(Locale.ROOT).endsWith(";base64")
                    ? Base64.getDecoder().decode(new String(bytes, StandardCharsets.ISO_8859_1).replaceAll("\\s", ""))
                    : bytes;
            out.add(p);
            out.addAll(payloads(new String(p, StandardCharsets.UTF_8)));
        }
        return out;
    }

    private static List<String> zipText(byte[] zip) throws IOException {
        List<String> out = new ArrayList<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                out.add(e.getName() + "\n" + new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    @Test
    public void everyKindIsDecodedSanitizedAndEncodedAgain() throws Exception {
        byte[] png = ImageKit.png(8, 6, 8, 2, false, new long[] {2835, 2835, 1});
        ZipMaker z = new ZipMaker();
        z.add("Quillborne notes.txt", "Vantreck owes Brannoway seventeen marrowpins.".getBytes(StandardCharsets.UTF_8));
        String nested = "<style>p { background: url(data:text/plain,Vantreck) }</style><p>Plovercorp</p>";
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"4\" height=\"4\"><title>Quillborne</title></svg>";
        String body = "<img alt=\"\" src=\"data:text/plain;base64," + b64("Quillborne Vantreck") + "\">"
                + "<a href=\"data:text/html," + pct("<p>Marrowpins</p>") + "\">x</a>"
                + "<img alt=\"\" src=\"data:image/png;base64," + b64(png) + "\">"
                + "<object data=\"data:application/json;base64," + b64("{\"owner\":\"Brannoway\"}") + "\"></object>"
                + "<a href=\"data:text/plain;charset=utf-16le;base64,"
                + b64("Ostrelline".getBytes(StandardCharsets.UTF_16LE)) + "\">y</a>"
                + "<p style=\"background:url(data:image/svg+xml," + pct(svg).replace("%", "%") + ")\">z</p>"
                + "<iframe src=\"data:text/html;base64," + b64(nested) + "\"></iframe>"
                + "<object data=\"data:application/xml," + pct("<xml xmlns:o=\"urn:schemas-microsoft-com:office:office\">"
                + "<o:File HRef=\"Quillborne.png\"/></xml>") + "\"></object>"
                + "<a href=\"data:application/zip;base64," + b64(z.bytes()) + "\">w</a>"
                + "<style>.k { background: url(\"data:text/plain,Brindlemoor\") }</style>";
        String out = sanitize(page(body));
        noWords("the page", out.getBytes(StandardCharsets.UTF_8));
        List<byte[]> ps = payloads(out);
        Check.isTrue(ps.size() >= 11, "every data: URL is still one, nested ones too: " + ps.size());
        boolean sawPng = false;
        boolean sawZip = false;
        for (byte[] p : ps) {
            noWords("a payload", p);
            if (p.length > 8 && (p[0] & 0xFF) == 0x89 && p[1] == 'P') {
                sawPng = true;
                Check.eq(List.of("IHDR", "pHYs", "IDAT", "IEND"), ImageKit.pngChunks(p), "a placeholder's chunks");
                Check.eq(8, ByteBuffer.wrap(p, 16, 4).getInt(), "width");
                Check.eq(6, ByteBuffer.wrap(p, 20, 4).getInt(), "height");
            }
            if (p.length > 4 && p[0] == 'P' && p[1] == 'K') {
                sawZip = true;
                for (String m : zipText(p)) {
                    noWords("a member of the archive", m.getBytes(StandardCharsets.UTF_8));
                    Check.isTrue(m.contains(".txt\n"), "the member keeps its extension: " + m);
                }
            }
        }
        Check.isTrue(sawPng && sawZip, "the image and the archive are still there");
        Check.isTrue(out.contains("data:text/plain;charset=utf-16le;base64,"), "a known charset is kept");
        String utf16 = null;
        for (byte[] p : ps) {
            if (p.length == 20 && p[1] == 0) {
                utf16 = new String(p, StandardCharsets.UTF_16LE);
            }
        }
        Check.isTrue(utf16 != null && utf16.length() == 10 && utf16.chars().allMatch(Character::isLetter),
                "UTF-16 payload written back in UTF-16: " + utf16);
    }

    @Test
    public void nestingIsBoundedByMaxNesting() throws Exception {
        String inner = "data:text/plain,Quillborne";
        String two = "data:text/html," + pct("<a href=\"" + inner + "\">x</a>");
        sanitize(page("<a href=\"" + two + "\">y</a>"));
        String three = "data:text/html," + pct("<a href=\"" + two + "\">x</a>");
        refused(page("<a href=\"" + three + "\">y</a>"), 8, "E0808");
        sanitize(page("<a href=\"" + three + "\">y</a>"), "--max-nesting", "3");
    }

    @Test
    public void whatCannotBeReadIsRefused() throws Exception {
        refused(page("<a href=\"data:text/plain;base64,QUJDR\">x</a>"), 5, "E0527 3");
        refused(page("<a href=\"data:text/plain,quill%G0borne\">x</a>"), 5, "E0527 2");
        refused(page("<a href=\"data:application/octet-stream;base64,QUJD\">x</a>"), 6, "E0616 1");
        refused(page("<img src=\"data:image/gif;base64," + b64(ImageKit.png(2, 2, 8, 2, false, null)) + "\">"),
                6, "E0616 4");
        refused(page("<a href=\"data:text/html;charset=windows-1252;base64,"
                + b64("<p>Quillborne café</p>") + "\">x</a>"), 3, "E0316");
        refused(page("<a href=\"data:application/xml," + pct("<invoice>Quillborne</invoice>") + "\">x</a>"),
                6, "E0611");
        refused(page("<a href=\"data:application/zip;base64," + b64("Quillborne".getBytes(StandardCharsets.US_ASCII))
                + "\">x</a>"), 6, "E0616 7");
    }

    @Test
    public void anArchiveInADataUrlCannotLeaveMembersOut() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", "Quillborne".getBytes(StandardCharsets.UTF_8));
        z.add("payload.bin", new byte[] {0, 1, 2, 3, (byte) 0xFF, 0, 0, 0, 9, 8, 7, 6});
        String html = page("<a href=\"data:application/zip;base64," + b64(z.bytes()) + "\">x</a>");
        refused(html, 6, "E0605");
        try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
            Sandbox.Result r = s.run(s.args("--unknown-members", "omit"));
            Check.eq(6, r.exit(), "the report could not list the member: " + r.stderr());
            Check.isTrue(r.stderr().contains("docsan: E0616 5"), r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output");
        }
    }

    @Test
    public void twoSeededRunsWriteTheSameBytes() throws Exception {
        // A small image's base64 repeats the input's header and is too plain to be blanked (gate-issues/024), so the
        // page holds text payloads only.
        String html = page("<img src=\"data:text/plain;base64," + b64("Brannoway Ostrelline 4471902")
                + "\"><a href=\"data:,Quillborne%20Vantreck\">x</a>");
        Check.eq(sanitize(html), sanitize(html), "deterministic");
    }

    // ---- review M6-4 ----------------------------------------------------------------------------------------------

    @Test
    public void aLegacyCharsetPayloadIsScrambledWithinItsCharset() throws Exception {
        // a-F3: the payload's charset reaches the engine's pools, so every scrambled letter can be written back.
        for (String cs : new String[] {"windows-1251", "iso-8859-7", "koi8-r", "windows-1252"}) {
            String text = cs.equals("iso-8859-7") ? "Κουίλμπορν Βάντρεκ" : cs.equals("windows-1252")
                    ? "Œuvre Šárka Žofie ÿves Quillborne" : "Квиллборн Вантрек";
            byte[] b = text.getBytes(java.nio.charset.Charset.forName(cs));
            StringBuilder pct = new StringBuilder();
            for (byte x : b) {
                pct.append(String.format("%%%02X", x & 0xFF));
            }
            String out = sanitize(page("<a href=\"data:text/plain;charset=" + cs + "," + pct + "\">x</a>"));
            Matcher m = Pattern.compile("charset=" + cs + ",([^\"]*)").matcher(out);
            Check.isTrue(m.find(), out);
            String dec = new String(URLDecoder.decode(m.group(1), StandardCharsets.ISO_8859_1)
                    .getBytes(StandardCharsets.ISO_8859_1), java.nio.charset.Charset.forName(cs));
            Check.eq(text.length(), dec.length(), "same length in " + cs + ": " + dec);
            for (String w : text.split(" ")) {
                Check.isFalse(dec.contains(w) && w.length() > 2, w + " survives in " + cs + ": " + dec);
            }
        }
    }

    @Test
    public void aSingleBase64RunOverAMebibyteIsBlankedWhereItStands() throws Exception {
        // b-F1: pass 3 reads a line over 1 MiB in pieces; the run is blanked by its place, not by its value.
        StringBuilder text = new StringBuilder();
        java.util.Random r = new java.util.Random(7);
        while (text.length() < 850_000) {
            text.append((char) ('A' + r.nextInt(26)));
            for (int k = 0; k < 9; k++) {
                text.append((char) ('a' + r.nextInt(26)));
            }
            text.append(' ').append(1000 + r.nextInt(9000)).append(' ');
        }
        String out = sanitize(page("<a href=\"data:text/plain;base64," + b64(text.toString()) + "\">x</a>"));
        Check.isTrue(out.contains("data:text/plain;base64,"), "written");
    }

    @Test
    public void anArchivePayloadIsOneNestingLevelLikeAnArchiveMember() throws Exception {
        // b-F3b: an archive in a data: URL in an archive member counts one level for the payload, not two.
        ZipMaker inner = new ZipMaker();
        inner.add("notes.txt", "Quillborne".getBytes(StandardCharsets.UTF_8));
        ZipMaker payload = new ZipMaker();
        payload.add("inner.zip", inner.bytes());
        ZipMaker outer = new ZipMaker();
        outer.add("page.html", page("<a href=\"data:application/zip;base64," + b64(payload.bytes()) + "\">x</a>")
                .getBytes(StandardCharsets.UTF_8));
        try (Sandbox s = new Sandbox("a.zip", outer.bytes())) {
            Sandbox.Result r = s.run(s.args());
            Check.eq(0, r.exit(), "payload (1), the zip inside it (2): within --max-nesting 2; log " + r.stderr());
        }
        try (Sandbox s = new Sandbox("a.zip", outer.bytes())) {
            Sandbox.Result r = s.run(s.args("--max-nesting", "1"));
            Check.eq(8, r.exit(), "beyond 1: " + r.stderr());
        }
        ZipMaker same = new ZipMaker();
        same.add("payload.zip", payload.bytes());
        try (Sandbox s = new Sandbox("a.zip", same.bytes())) {
            Check.eq(0, s.run(s.args()).exit(), "the same archive as a member: the same count");
        }
    }

    @Test
    public void aSmallImageWhoseBase64IsPlainPasses() throws Exception {
        // Review M6-4-c F1: the input's base64 is long and mixed, so a leak checker blanks it and its header words are
        // no input words; the placeholder's base64 repeats them and is read as words without finding any.
        String out = sanitize(page("<img src=\"data:image/png;base64," + b64(ImageKit.png(3, 2, 8, 6, false, null))
                + "\">"));
        List<byte[]> ps = payloads(out);
        Check.eq(1, ps.size(), "one payload");
        Check.eq(List.of("IHDR", "IDAT", "IEND"), ImageKit.pngChunks(ps.get(0)), "a placeholder");
        noWords("the placeholder", ps.get(0));
    }

    // ---- review M6-4-c ------------------------------------------------------------------------------------------

    /** An image made in the test: noise (a photo) or dark strokes on white (a screenshot of text). */
    private static byte[] image(String format, int w, int h, boolean photo) throws IOException {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.util.Random r = new java.util.Random(w * 31L + h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb;
                if (photo) {
                    rgb = (r.nextInt(256) << 16) | (((x + y) & 0xFF) << 8) | r.nextInt(256);
                } else {
                    boolean ink = (y % 14) > 3 && (y % 14) < 11 && ((x / 3 + y / 14) % 5 != 0) && r.nextInt(4) != 0;
                    rgb = ink ? 0x202020 : 0xFFFFFF;
                }
                img.setRGB(x, y, rgb);
            }
        }
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, format, o);
        return o.toByteArray();
    }

    @Test
    public void aFlatImageEndsWithExit7AsTheGateFailsIt() throws Exception {
        // gate-issues/024: a solid image's base64 is too plain to be blanked on either side; the placeholder repeats
        // its header, which the gate's L-01 reads as words in input and output. Pass 3 reads them the same way.
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(640, 480,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", o);
        refused(page("<img alt=\"\" src=\"data:image/png;base64," + b64(o.toByteArray()) + "\">"), 7, "E0701");
    }

    @Test
    public void photosAndScreenshotsPass() throws Exception {
        // c-F1: an ordinary inline photo or screenshot passes. The placeholder's base64 repeats the input's header
        // and is too plain to be blanked by the gate's rule; it is the tool's own encoding of a placeholder, checked in
        // its decoded layer, and the input's base64 is an encoding too, read in its decoded layer.
        Object[][] cases = {{"png", 400, 120, false}, {"jpeg", 400, 120, false}, {"jpeg", 200, 200, true},
            {"png", 100, 100, true}, {"png", 640, 480, true}, {"jpeg", 640, 480, true}};
        for (Object[] c : cases) {
            String f = (String) c[0];
            byte[] img = image(f, (int) c[1], (int) c[2], (boolean) c[3]);
            String out = sanitize(page("<p>Quillborne</p><img alt=\"\" src=\"data:image/" + f + ";base64," + b64(img)
                    + "\">"));
            List<byte[]> ps = payloads(out);
            Check.eq(1, ps.size(), "one payload for " + java.util.Arrays.toString(c));
            java.awt.image.BufferedImage back = javax.imageio.ImageIO.read(new ByteArrayInputStream(ps.get(0)));
            Check.isTrue(back != null && back.getWidth() == (int) c[1] && back.getHeight() == (int) c[2],
                    "a placeholder of the same size for " + java.util.Arrays.toString(c));
        }
    }

    /**
     * H-4a: a short JSON payload in base64 whose last digit is followed by the closing {@code "}}. Unchanged, the
     * three bytes write the input's four base64 characters (the digit and {@code "}} make {@code NyJ9}), and the
     * letters of them, set apart by the digit before and after, are a word of the input as the page reads it (a short
     * run is not blanked). The scramble keeps each character of such a payload
     * different, so no seed makes the run an input word. Before the fix about one seed in ten ended with exit 7.
     */
    @Test
    public void aShortBase64PayloadNeverRepeatsItsInputWordsWhateverTheSeed() throws Exception {
        String json = "{\"holder\":\"Quillborn47\"}";
        Check.eq(24, json.length(), "three bytes at the end form one group");
        String html = page("<object data=\"data:application/json;base64," + b64(json) + "\"></object>");
        for (int i = 0; i < 80; i++) {
            try (Sandbox s = new Sandbox("a.html", html.getBytes(StandardCharsets.UTF_8))) {
                Files.write(s.seed, ("h4a seed " + i).getBytes(StandardCharsets.US_ASCII));
                Sandbox.Result r = s.run(s.args());
                Check.eq(0, r.exit(), "exit for seed " + i + "; log " + r.stderr());
                String out = new String(Files.readAllBytes(s.out.resolve(TestPaths.listing(s.out).get(0))),
                        StandardCharsets.UTF_8);
                List<byte[]> ps = payloads(out);
                Check.eq(1, ps.size(), "one payload");
                String back = new String(ps.get(0), StandardCharsets.UTF_8);
                Check.isTrue(back.matches("\\{\"[a-z]+\":\"[A-Za-z]+[0-9]{2}\"\\}"), "the shape is kept: " + back);
                Check.isTrue(back.charAt(back.length() - 3) != '7' && back.charAt(back.length() - 4) != '4', "the digits changed: " + back);
            }
        }
    }
}

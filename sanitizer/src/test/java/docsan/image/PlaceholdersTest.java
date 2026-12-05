package docsan.image;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PLAN.md section 6, {@code image}: for each row of 3g, probe(original) equals probe(placeholder); the placeholder's
 * chunks, segments, blocks, tags or records are exactly the expected ones; no planted word survives in any reading.
 */
public class PlaceholdersTest {
    static ImageInfo probe(byte[] d) throws SanitizeException {
        return ImageProbe.probe(d, false, Budget.unlimited());
    }

    /** Probes, writes the placeholder, checks the facts match and no word survives; returns the placeholder. */
    static byte[] replace(byte[] original, String what) throws Exception {
        ImageInfo info = probe(original);
        byte[] out = Placeholders.bytes(info);
        Check.isTrue(ImageProbe.same(info, probe(out)), what + ": the placeholder has the original's facts: "
                + info + " / " + probe(out));
        Check.eq(info, probe(out), what + ": the same facts, exactly");
        noWords(out, what);
        Check.isTrue(java.util.Arrays.equals(out, Placeholders.bytes(info)), what + ": deterministic");
        return out;
    }

    /** Consecutive equal names collapsed: the image data may span several IDAT chunks. */
    static List<String> distinct(List<String> names) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            if (out.isEmpty() || !out.get(out.size() - 1).equals(n)) {
                out.add(n);
            }
        }
        return out;
    }

    static void noWords(byte[] out, String what) {
        String latin = new String(out, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        String wide = new String(out, StandardCharsets.UTF_16LE).toLowerCase(Locale.ROOT);
        for (String w : ImageKit.WORDS) {
            String lw = w.toLowerCase(Locale.ROOT);
            Check.isFalse(latin.contains(lw) || wide.contains(lw), what + ": word survives: " + w);
        }
        Check.isFalse(latin.contains("4417829"), what + ": number survives");
    }

    // ---- PNG --------------------------------------------------------------------------------------------------------

    @Test
    public void pngEveryDepthAndColourType() throws Exception {
        int[][] combos = {{0, 1}, {0, 2}, {0, 4}, {0, 8}, {0, 16}, {2, 8}, {2, 16}, {3, 1}, {3, 2}, {3, 4}, {3, 8},
                {4, 8}, {4, 16}, {6, 8}, {6, 16}};
        for (int[] c : combos) {
            String what = "png ct " + c[0] + " depth " + c[1];
            byte[] out = replace(ImageKit.png(37, 23, c[1], c[0], false, null), what);
            List<String> expected = c[0] == 3 ? List.of("IHDR", "PLTE", "IDAT", "IEND")
                    : List.of("IHDR", "IDAT", "IEND");
            Check.eq(expected, distinct(ImageKit.pngChunks(out)), what + ": chunks");
            Check.isTrue(ImageIO.read(new ByteArrayInputStream(out)) != null, what + ": readable");
        }
    }

    @Test
    public void pngInterlaceAndResolution() throws Exception {
        byte[] out = replace(ImageKit.png(64, 48, 8, 2, true, new long[] {3780, 2835, 1}), "interlaced, pHYs");
        Check.eq(List.of("IHDR", "pHYs", "IDAT", "IEND"), distinct(ImageKit.pngChunks(out)), "chunks");
        ImageInfo.Png p = (ImageInfo.Png) probe(out);
        Check.isTrue(p.interlaced(), "interlaced");
        Check.eq(new ImageInfo.Dpi(96, 72), p.dpi(), "whole dots per inch");
        Check.isTrue(java.util.Arrays.equals(new byte[] {0, 0, 14, -60, 0, 0, 11, 19, 1},
                java.util.Arrays.copyOfRange(out, 41, 50)), "written back as 3780 and 2835 per metre");
        replace(ImageKit.png(5, 5, 8, 6, false, new long[] {2, 3, 0}), "pHYs unit unknown");
    }

    // ---- JPEG -------------------------------------------------------------------------------------------------------

    @Test
    public void jpegGreyAndColourKeepDensityAndDropEverythingElse() throws Exception {
        for (boolean colour : new boolean[] {false, true}) {
            byte[] in = ImageKit.jpeg(32, 24, colour, new int[] {1, 300, 150});
            byte[] out = replace(in, "jpeg colour " + colour);
            ImageInfo.Jpeg j = (ImageInfo.Jpeg) probe(out);
            Check.eq(colour ? 3 : 1, j.components(), "components");
            Check.eq(new ImageInfo.Dpi(300, 150), j.dpi(), "density");
            List<Integer> markers = ImageKit.jpegMarkers(out);
            Check.isFalse(markers.contains(0xFE) || markers.contains(0xE1), "no comment, no Exif: " + markers);
            for (int m : markers) {
                Check.isTrue(m == 0xE0 || m == 0xDB || m == 0xC0 || m == 0xC4 || m == 0xDA, "marker " + m);
            }
            Check.isTrue(ImageIO.read(new ByteArrayInputStream(out)) != null, "readable");
        }
        replace(ImageKit.jpeg(17, 9, true, null), "jpeg without JFIF");
    }

    @Test
    public void jpegVariantsWithoutAWriterAreRefused() {
        SanitizeException x = Check.fails(SanitizeException.class, () -> probe(ImageKit.jpegFrame(8, 4)), "cmyk");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "four components: exit 6");
        Check.eq(LogCode.IMAGE_UNSUPPORTED, x.reason(), "reason");
        x = Check.fails(SanitizeException.class, () -> probe(ImageKit.jpegFrame(12, 1)), "12-bit");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "12 bits: exit 6");
    }

    // ---- GIF --------------------------------------------------------------------------------------------------------

    @Test
    public void gifKeepsScreenTableInterlaceAndFrames() throws Exception {
        int[][] cases = {{1, 0, 1}, {3, 1, 1}, {4, 0, 3}, {8, 1, 2}};
        for (int[] c : cases) {
            String what = "gif bits " + c[0] + " frames " + c[2];
            byte[] out = replace(ImageKit.gif(40, 30, c[0], c[1] == 1, c[2]), what);
            List<Integer> blocks = ImageKit.gifBlocks(out);
            List<Integer> expected = new ArrayList<>();
            for (int i = 0; i < c[2]; i++) {
                expected.add(0x2C);
            }
            expected.add(0x3B);
            Check.eq(expected, blocks, what + ": frames only, no extension");
            Check.isTrue(ImageIO.read(new ByteArrayInputStream(out)) != null, what + ": readable");
        }
    }

    // ---- BMP --------------------------------------------------------------------------------------------------------

    @Test
    public void bmpKeepsBitsRowOrderMasksAndResolution() throws Exception {
        int[][] cases = {{1, 0}, {4, 0}, {8, 0}, {8, 1}, {16, 0}, {16, 3}, {24, 0}, {32, 0}, {32, 3}};
        for (int[] c : cases) {
            for (int h : new int[] {13, -13}) {
                String what = "bmp bits " + c[0] + " compression " + c[1] + " height " + h;
                if (c[1] == 1 && h < 0) {
                    continue;
                }
                byte[] out = replace(ImageKit.bmp(21, h, c[0], c[1], 3780, 3779), what);
                int size = 14 + 40 + (c[1] == 3 ? 12 : 0) + (c[0] <= 8 ? 4 << c[0] : 0)
                        + (c[1] == 1 ? 2 : 13 * ((c[0] * 21 + 31) / 32 * 4));
                Check.isTrue(out.length >= size && out.length < size + 256 && (out.length & 0xFF) <= 0x40,
                        what + ": header, masks, palette and rows, then padding so the size byte after BM is no letter");
                if (h > 0 && c[0] != 16 && c[1] == 0) {
                    Check.isTrue(ImageIO.read(new ByteArrayInputStream(out)) != null, what + ": readable");
                }
            }
        }
        replace(ImageKit.bmpCore(9, 7, 8), "core header");
    }

    // ---- TIFF -------------------------------------------------------------------------------------------------------

    @Test
    public void tiffKeepsEveryPageAndNoTextTag() throws Exception {
        byte[] in = ImageKit.tiff(
                new ImageKit.Page(30, 20, 1, 8, 1, -1, new long[] {300, 1, 300, 1, 2}),
                new ImageKit.Page(16, 8, 2, 8, 3, -1, null),
                new ImageKit.Page(10, 10, 0, 1, 1, -1, new long[] {200, 1, 100, 1, 3}),
                new ImageKit.Page(12, 6, 2, 16, 4, 2, new long[] {72, 1, 72, 1, 2}),
                new ImageKit.Page(7, 5, 3, 4, 1, -1, null),
                new ImageKit.Page(9, 4, 1, 16, 2, 1, null));
        byte[] out = replace(in, "tiff");
        ImageInfo.Tiff t = (ImageInfo.Tiff) probe(out);
        Check.eq(6, t.pages().size(), "pages");
        Check.eq(((ImageInfo.Tiff) probe(in)).pages().get(2), t.pages().get(2), "a page with a resolution: exact");
        for (int tag : ImageKit.tiffTags(out)) {
            Check.isFalse(tag == 270 || tag == 315 || tag == 305 || tag == 306 || tag == 269 || tag == 33432,
                    "no text tag: " + tag);
        }
    }

    @Test
    public void tiffWithoutWriterIsRefused() {
        byte[] cmyk = ImageKit.tiff(new ImageKit.Page(4, 4, 5, 8, 4, -1, null));
        SanitizeException x = Check.fails(SanitizeException.class, () -> probe(cmyk), "cmyk");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "CMYK: exit 6");
    }

    // ---- EMF, WMF, SVG ----------------------------------------------------------------------------------------------

    @Test
    public void metafilesBecomeHeaderOnlyFilesOfTheSameBounds() throws Exception {
        for (boolean ext : new boolean[] {false, true}) {
            byte[] out = replace(ImageKit.emf(ext), "emf " + ext);
            Check.eq(108 + 20, out.length, "header and EOF record only");
            ByteBuffer b = ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            Check.eq(out.length, b.getInt(48), "bytes field");
            Check.eq(2, b.getInt(52), "two records");
            Check.eq(0, b.getInt(60), "no description");
            Check.eq(14, b.getInt(out.length - 20), "EOF");
        }
        for (boolean placeable : new boolean[] {false, true}) {
            byte[] out = replace(ImageKit.wmf(placeable), "wmf " + placeable);
            Check.eq((placeable ? 22 : 0) + 18 + 10 + 10 + 6, out.length, "headers, window records, EOF");
            if (placeable) {
                int sum = 0;
                for (int i = 0; i < 20; i += 2) {
                    sum ^= (out[i] & 0xFF) | (out[i + 1] & 0xFF) << 8;
                }
                Check.eq(sum, (out[20] & 0xFF) | (out[21] & 0xFF) << 8, "placeable checksum");
            }
        }
    }

    @Test
    public void svgKeepsOnlyValidatedSize() throws Exception {
        String doc = "<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\""
                + " xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"120mm\" height=\" 80 \""
                + " viewBox=\"0,0 120 , 80\" data-owner=\"Quillborne\"><title>Vantreck</title>"
                + "<image xlink:href=\"https://marrowpins.example.com/a.png\"/><text>Tessaly</text></svg>";
        ImageInfo info = ImageProbe.probe(doc.getBytes(StandardCharsets.UTF_8), true, Budget.unlimited());
        byte[] out = Placeholders.bytes(info);
        Check.eq("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"120mm\" height=\"80\" viewBox=\"0 0 120 80\"/>\n",
                new String(out, StandardCharsets.UTF_8), "empty svg with the size");
        Check.eq(info, ImageProbe.probe(out, true, Budget.unlimited()), "same facts");

        String odd = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"calc(1px + Quillborne)\" height=\"1234567\""
                + " viewBox=\"0 0 Vantreck\"/>";
        out = Placeholders.bytes(ImageProbe.probe(odd.getBytes(StandardCharsets.UTF_8), true, Budget.unlimited()));
        Check.eq("<svg xmlns=\"http://www.w3.org/2000/svg\"/>\n", new String(out, StandardCharsets.UTF_8),
                "values outside their shape are dropped, never copied");

        SanitizeException x = Check.fails(SanitizeException.class, () -> ImageProbe.probe(
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"/>".getBytes(StandardCharsets.UTF_8), true,
                Budget.unlimited()), "not svg");
        Check.eq(ExitCode.CORRUPT_INPUT, x.code(), "a root other than svg: exit 5");
        x = Check.fails(SanitizeException.class, () -> ImageProbe.probe(("<!DOCTYPE svg SYSTEM \"x.dtd\">"
                + "<svg xmlns=\"http://www.w3.org/2000/svg\"/>").getBytes(StandardCharsets.UTF_8), true,
                Budget.unlimited()), "doctype");
        Check.eq(ExitCode.CORRUPT_INPUT, x.code(), "a DTD is refused before anything is read");
    }

    // ---- refusals and limits ----------------------------------------------------------------------------------------

    @Test
    public void damagedUnknownAndHugeImagesAreRefused() throws Exception {
        byte[] png = ImageKit.png(10, 10, 8, 2, false, null);
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> probe(java.util.Arrays.copyOf(png, png.length - 10)), "truncated");
        Check.eq(ExitCode.CORRUPT_INPUT, x.code(), "truncated: exit 5");
        Check.eq(LogCode.IMAGE_CORRUPT, x.reason(), "reason");
        for (byte[] cut : List.of(java.util.Arrays.copyOf(ImageKit.gif(4, 4, 2, false, 1), 30),
                java.util.Arrays.copyOf(ImageKit.emf(true), 60), java.util.Arrays.copyOf(ImageKit.wmf(true), 40),
                java.util.Arrays.copyOf(ImageKit.bmp(4, 4, 8, 0, 0, 0), 30))) {
            Check.eq(ExitCode.CORRUPT_INPUT, Check.fails(SanitizeException.class, () -> probe(cut), "cut").code(),
                    "cut short: exit 5");
        }
        x = Check.fails(SanitizeException.class, () -> probe("RIFF....WEBPVP8 ".getBytes(StandardCharsets.US_ASCII)),
                "webp");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "an unknown format: exit 6");
        x = Check.fails(SanitizeException.class, () -> probe(ImageKit.png(100000, 100000, 8, 2, false, null, false)),
                "huge");
        Check.eq(ExitCode.RESOURCE_LIMIT, x.code(), "too many pixels: exit 8");
        ImageInfo huge = new ImageInfo.Png(100000, 100000, 8, 2, false, null);
        x = Check.fails(SanitizeException.class, () -> Placeholders.bytes(huge), "huge placeholder");
        Check.eq(ExitCode.RESOURCE_LIMIT, x.code(), "too many pixels: exit 8");
        x = Check.fails(SanitizeException.class, () -> probe(ImageKit.gif(2, 2, 1, false,
                Placeholders.MAX_FRAMES + 1)), "frames");
        Check.eq(ExitCode.RESOURCE_LIMIT, x.code(), "too many frames: exit 8");
    }

    @Test
    public void aLargePlaceholderNeedsNoRasterMemory() throws Exception {
        // 6000 x 4000 RGB would be 72 MB of raster; the zero buffer holds none of it.
        byte[] out = Placeholders.bytes(probe(ImageKit.png(6000, 4000, 8, 2, false, null)));
        Check.isTrue(out.length < 1_000_000, "a blank image compresses: " + out.length);
        Check.eq(6000L, probe(out).pixelWidth(), "width");
    }

    @Test
    public void signaturesAgreeWithDetection() throws Exception {
        Check.eq(ImageFormat.PNG, ImageFormat.sniff(ImageKit.png(1, 1, 8, 0, false, null)), "png");
        Check.eq(ImageFormat.JPEG, ImageFormat.sniff(ImageKit.jpegFrame(8, 1)), "jpeg");
        Check.eq(ImageFormat.GIF, ImageFormat.sniff(ImageKit.gif(1, 1, 1, false, 1)), "gif");
        Check.eq(ImageFormat.BMP, ImageFormat.sniff(ImageKit.bmp(1, 1, 24, 0, 0, 0)), "bmp");
        Check.eq(ImageFormat.TIFF, ImageFormat.sniff(ImageKit.tiff(new ImageKit.Page(1, 1, 1, 8, 1, -1, null))),
                "tiff");
        Check.eq(ImageFormat.EMF, ImageFormat.sniff(ImageKit.emf(false)), "emf");
        Check.eq(ImageFormat.WMF, ImageFormat.sniff(ImageKit.wmf(true)), "wmf placeable");
        Check.eq(ImageFormat.WMF, ImageFormat.sniff(ImageKit.wmf(false)), "wmf");
        Check.eq(null, ImageFormat.sniff("BM is a word".getBytes(StandardCharsets.US_ASCII)), "text is not bmp");
        Check.isFalse(ImageFormat.PNG.mismatches(".PNG"), "case");
        Check.isTrue(ImageFormat.PNG.mismatches(".jpg"), "another format's extension");
        Check.isTrue(ImageFormat.JPEG.mismatches(".quillborne"), "a word");
        Check.isFalse(ImageFormat.JPEG.mismatches(""), "no extension");
    }

    // ---- review M3-4-a ----------------------------------------------------------------------------------------------

    static byte[] plant(byte[] d, int at, String text) {
        byte[] out = d.clone();
        byte[] t = text.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(t, 0, out, at, t.length);
        return out;
    }

    /** Finding 1: header fields that spell words never reach a placeholder; only canonical values are written. */
    @Test
    public void headerFieldsAreWrittenAsCanonicalValuesNeverCopied() throws Exception {
        byte[] emf = plant(plant(plant(ImageKit.emf(true), 8, "QuillborneVantreckMarrowpinsTess"), 72,
                "BrindlemoorQuill"), 100, "Vantreck");
        replace(emf, "emf bounds, frame, device, micrometres");
        ByteBuffer e = ByteBuffer.wrap(Placeholders.bytes(probe(emf))).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        Check.eq(1024, e.getInt(72), "constant reference device");
        Check.eq(320, e.getInt(80), "constant reference size");

        byte[] bmp = plant(plant(ImageKit.bmp(9, 9, 32, 3, 0, 0), 38, "Tessaly!"), 54, "QuillborneVa");
        byte[] out = replace(bmp, "bmp resolution and masks");
        ByteBuffer b = ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        Check.eq(0xFF0000, b.getInt(54), "standard red mask");
        Check.eq(0, b.getInt(38), "a resolution beyond 2400 dpi is none");

        byte[] wmf = plant(ImageKit.wmf(true), 6, "Vantreck");
        replace(wmf, "wmf bounding box");
        byte[] png = ImageKit.png(9, 9, 8, 2, false, new long[] {0x51756967, 0x6C6C6962, 1});
        out = replace(png, "png pHYs");
        Check.eq(List.of("IHDR", "IDAT", "IEND"), distinct(ImageKit.pngChunks(out)), "no resolution beyond 2400 dpi");
        byte[] jpeg = ImageKit.jpeg(8, 8, false, new int[] {1, 0x5465, 0x7373});
        replace(jpeg, "jpeg density");
        byte[] tiff = ImageKit.tiff(new ImageKit.Page(4, 4, 1, 8, 1, -1,
                new long[] {0x6C6C6975, 0x726F626C, 0x7472616E, 0x6B636572, 2}));
        replace(tiff, "tiff resolution");
        for (byte[] in : List.of(emf, bmp, wmf, png, jpeg, tiff)) {
            String text = new String(Placeholders.bytes(probe(in)), StandardCharsets.ISO_8859_1);
            for (String w : List.of("Quil", "Vant", "Tess", "Brin", "llbo", "eck", "uill", "rob", "nart")) {
                Check.isFalse(text.contains(w), "no planted bytes: " + w);
            }
        }
    }

    /** Finding 3: the JDK's JPEG writer writes no side above 65500; such a JPEG is refused, not exit 70. */
    @Test
    public void aJpegBeyondTheWritersSizeIsRefused() throws Exception {
        for (int[] wh : new int[][] {{65501, 8}, {8, 65535}}) {
            byte[] j = ImageKit.jpegFrame(8, 1);
            j[7] = (byte) (wh[1] >>> 8);
            j[8] = (byte) wh[1];
            j[9] = (byte) (wh[0] >>> 8);
            j[10] = (byte) wh[0];
            SanitizeException x = Check.fails(SanitizeException.class, () -> probe(j), "too large");
            Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6");
            Check.eq(LogCode.IMAGE_UNSUPPORTED, x.reason(), "E0612");
        }
        byte[] ok = ImageKit.jpegFrame(8, 1);
        ok[9] = (byte) (65500 >>> 8);
        ok[10] = (byte) 65500;
        Check.eq(ExitCode.CORRUPT_INPUT, Check.fails(SanitizeException.class, () -> probe(ok), "65500").code(),
                "65500 passes the size check (and is then refused for having no scan)");
    }

    /** Finding 1(b): what is kept of a placeholder is its constant bytes only; sizes and pixels are zeroed. */
    @Test
    public void onlyConstantBytesAreOfferedForKeeping() throws Exception {
        ImageInfo j = new ImageInfo.Jpeg(4567, 3456, 3, new ImageInfo.Dpi(300, 300));
        byte[] out = Placeholders.bytes(j);
        byte[] c = Placeholders.constants(j, out);
        int sof = indexOf(out, new byte[] {(byte) 0xFF, (byte) 0xC0});
        Check.eq(0, c[sof + 5] | c[sof + 6] | c[sof + 7] | c[sof + 8], "frame size not offered");
        Check.eq(0, c[14] | c[15] | c[16], "density not offered");
        String tables = new String(c, StandardCharsets.ISO_8859_1);
        Check.isTrue(tables.contains("456789") && tables.contains("JFIF"), "the JDK's tables and JFIF are");
        for (int comps : new int[] {1, 3}) {
            byte[] ref = tables(Placeholders.bytes(new ImageInfo.Jpeg(8, 8, comps, null)));
            for (int[] d : new int[][] {{640, 480}, {33, 7}}) {
                byte[] o = Placeholders.bytes(new ImageInfo.Jpeg(d[0], d[1], comps, new ImageInfo.Dpi(72, 72)));
                Check.isTrue(java.util.Arrays.equals(ref, tables(o)), "the tables are the same at every size");
            }
        }
        ImageInfo p = new ImageInfo.Png(0x4142, 3, 8, 2, false, new ImageInfo.Dpi(96, 96));
        byte[] po = Placeholders.bytes(p);
        byte[] pc = Placeholders.constants(p, po);
        for (int i = 16; i < 29; i++) {
            Check.eq(0, pc[i], "IHDR data not offered");
        }
        Check.isTrue(new String(pc, StandardCharsets.ISO_8859_1).contains("IHDR"), "chunk names are");
        for (byte v : Placeholders.SAFE) {
            Check.isFalse(Character.isLetterOrDigit(v & 0xFF), "palette bytes are no letters");
        }
    }

    /** PNG and GIF pixels are written letter-free and decode as blank images of the right size. */
    @Test
    public void handWrittenPixelsDecode() throws Exception {
        for (ImageInfo info : List.<ImageInfo>of(new ImageInfo.Png(301, 77, 16, 6, true, null),
                new ImageInfo.Png(3, 1, 1, 0, false, null), new ImageInfo.Png(1000, 900, 2, 3, false, null),
                new ImageInfo.Gif(257, 31, 1, false, 2), new ImageInfo.Gif(99, 100, 8, true, 1),
                new ImageInfo.Gif(5, 5, 3, false, 1))) {
            byte[] out = Placeholders.bytes(info);
            java.awt.image.BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
            Check.isTrue(img != null && img.getWidth() == info.pixelWidth() && img.getHeight() == info.pixelHeight(),
                    "decodes: " + info);
        }
    }

    /** The quantization tables, then the Huffman tables and scan header, of a JPEG the JDK wrote. */
    static byte[] tables(byte[] d) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        int pos = 2;
        while (pos + 4 <= d.length) {
            int m = d[pos + 1] & 0xFF;
            int len = (d[pos + 2] & 0xFF) << 8 | (d[pos + 3] & 0xFF);
            if (m == 0xDB || m == 0xC4 || m == 0xDA) {
                o.write(d, pos, 2 + len);
            }
            if (m == 0xDA) {
                break;
            }
            pos += 2 + len;
        }
        return o.toByteArray();
    }

    static int indexOf(byte[] d, byte[] p) {
        outer:
        for (int i = 0; i + p.length <= d.length; i++) {
            for (int k = 0; k < p.length; k++) {
                if (d[i + k] != p[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    // ---- review M3-4-a2 ---------------------------------------------------------------------------------------------

    static void corrupt(byte[] d, String what) {
        SanitizeException x = Check.fails(SanitizeException.class, () -> probe(d), what);
        Check.eq(ExitCode.CORRUPT_INPUT, x.code(), what + ": exit 5, no salvage");
        Check.eq(LogCode.IMAGE_CORRUPT, x.reason(), what + ": E0525");
    }

    /** Finding 1: an image is refused unless it holds the data its header promises. */
    @Test
    public void truncatedImagesAreRefusedNotSalvaged() throws Exception {
        // BMP: a header with no pixel array, or a pixel array cut short.
        byte[] bmp = bmpWithPixels(8, 8, 24);
        corrupt(java.util.Arrays.copyOf(bmp, 54), "bmp header only");
        corrupt(java.util.Arrays.copyOf(bmp, bmp.length - 1), "bmp one byte short");
        probe(bmp);
        // JPEG: SOI SOF EOI, SOI SOF, a scan without its end.
        corrupt(ImageKit.jpegFrame(8, 1), "jpeg without a scan");
        byte[] sofOnly = ImageKit.jpegFrame(8, 1);
        corrupt(java.util.Arrays.copyOf(sofOnly, sofOnly.length - 2), "jpeg ending at the frame header");
        byte[] jpeg = ImageKit.jpeg(16, 16, true, null);
        corrupt(java.util.Arrays.copyOf(jpeg, jpeg.length - 2), "jpeg without EOI");
        int sos = indexOf(jpeg, new byte[] {(byte) 0xFF, (byte) 0xDA});
        corrupt(java.util.Arrays.copyOf(jpeg, sos), "jpeg ending before its scan");
        // PNG: no IDAT; a bad CRC; data that does not inflate to the image's size.
        byte[] png = ImageKit.png(4, 4, 8, 0, false, null);
        java.io.ByteArrayOutputStream noIdat = new java.io.ByteArrayOutputStream();
        noIdat.writeBytes(java.util.Arrays.copyOf(png, 33));
        noIdat.writeBytes(ImageKit.chunk("IEND", new byte[0]));
        corrupt(noIdat.toByteArray(), "png without IDAT");
        byte[] crc = png.clone();
        crc[32] ^= 1;
        corrupt(crc, "png with a bad CRC");
        corrupt(ImageKit.png(40, 40, 8, 0, false, null, false), "png whose data is too short for its size");
        corrupt(goodPng(4, 4, 5), "png whose data is shorter than its height says");
        corrupt(goodPng(4, 5, 4), "png whose data is longer than its height says");
        byte[] good = goodPng(4, 4, 4);
        Check.eq(4L, probe(good).pixelWidth(), "a complete PNG");
        // GIF: a frame with no data.
        byte[] gif = ImageKit.gif(4, 4, 2, false, 1);
        int data = gif.length - 1 - (2 + 22 + 1) - 1;          // the frame's sub-blocks, emptied
        byte[] empty = java.util.Arrays.copyOf(gif, data + 2);
        empty[data] = 2;
        empty[data + 1] = 0;
        byte[] withTrailer = java.util.Arrays.copyOf(empty, empty.length + 1);
        withTrailer[empty.length] = 0x3B;
        corrupt(withTrailer, "gif frame without data");
        // TIFF: strip outside the file.
        byte[] tif = ImageKit.tiff(new ImageKit.Page(4, 4, 1, 8, 1, -1, null));
        corrupt(java.util.Arrays.copyOf(tif, tif.length - 3), "tiff strip cut short");
        // EMF: no EOF record.
        byte[] emf = ImageKit.emf(false);
        corrupt(java.util.Arrays.copyOf(emf, emf.length - 20), "emf without EOF");
    }

    /** Finding 1: a tiny input cannot make a huge placeholder (an RLE bitmap stays RLE). */
    @Test
    public void placeholdersStaySmallForSmallInputs() throws Exception {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(54 + 1024 + 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(b.capacity()).putInt(0).putInt(54 + 1024);
        b.putInt(40).putInt(8000).putInt(8000).putShort((short) 1).putShort((short) 8).putInt(1).putInt(4)
                .putInt(0).putInt(0).putInt(0).putInt(0);
        b.position(54 + 1024);
        b.put(new byte[] {0, 0, 0, 1});                            // end of line, end of bitmap
        byte[] rle = b.array();
        byte[] out = replace(rle, "rle bitmap");
        Check.isTrue(out.length < 1_000_000, "an RLE bitmap's placeholder is RLE too: " + out.length);
        Check.isTrue(ImageIO.read(new ByteArrayInputStream(out)) != null, "readable");
        java.nio.ByteBuffer c = java.nio.ByteBuffer.wrap(rle.clone()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        c.position(54 + 1024);
        c.put(new byte[] {5, 0, 0, 0});                            // no end of bitmap
        corrupt(c.array(), "rle without end of bitmap");
    }

    static byte[] bmpWithPixels(int w, int h, int bits) {
        int row = (bits * w + 31) / 32 * 4;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(54 + row * h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(b.capacity()).putInt(0).putInt(54);
        b.putInt(40).putInt(w).putInt(h).putShort((short) 1).putShort((short) bits).putInt(0).putInt(row * h)
                .putInt(2835).putInt(2835).putInt(0).putInt(0);
        return b.array();
    }

    static byte[] goodPng(int w, int h, int declaredHeight) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        o.writeBytes(ImageKit.chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(declaredHeight).put((byte) 8)
                .put((byte) 0)
                .put((byte) 0).put((byte) 0).put((byte) 0).array()));
        o.writeBytes(ImageKit.chunk("IDAT", ImageKit.deflate(new byte[h * (1 + w)])));
        o.writeBytes(ImageKit.chunk("IEND", new byte[0]));
        return o.toByteArray();
    }
}

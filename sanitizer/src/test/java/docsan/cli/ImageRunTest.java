package docsan.cli;

import docsan.core.Budget;
import docsan.image.ImageInfo;
import docsan.image.ImageKit;
import docsan.image.ImageProbe;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * M3-4 end to end: image members of a plain archive (D3) get placeholders, are reported {@code replaced}, and their
 * extensions follow CONTRACT 1.2's rule per format (gate-issues/019). Every word is invented.
 */
public class ImageRunTest {
    static List<byte[]> contents(byte[] zip) throws Exception {
        List<byte[]> out = new ArrayList<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                out.add(z.readAllBytes());
            }
        }
        return out;
    }

    @Test
    public void everyFormatBecomesAPlaceholder() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("quillborne.png", ImageKit.png(64, 48, 8, 6, false, new long[] {3780, 3780, 1}));
        z.add("vantreck.jpg", ImageKit.jpeg(40, 30, true, new int[] {1, 72, 72})).stored();
        z.add("tessaly.gif", ImageKit.gif(20, 10, 4, false, 2));
        z.add("drafts.bmp", ImageKit.bmp(9, 9, 8, 0, 2835, 2835));
        z.add("bundle.tif", ImageKit.tiff(new ImageKit.Page(12, 8, 2, 8, 3, -1, new long[] {300, 1, 300, 1, 2})));
        z.add("payload.emf", ImageKit.emf(true));
        z.add("secret.wmf", ImageKit.wmf(true));
        z.add("notes.txt", "the quillborne and marrowpins\n".getBytes(StandardCharsets.UTF_8));
        ArchiveRunTest.Out o = ArchiveRunTest.ok("a.zip", z.bytes(), 0);
        List<byte[]> out = contents(o.output());
        for (int i = 0; i < 7; i++) {
            Map<?, ?> p = o.part(i);
            Check.eq("file", p.get("handler"), "handler of member " + i);
            Check.eq("replaced", p.get("action"), "action of member " + i);
            ImageProbe.probe(out.get(i), false, Budget.unlimited());
        }
        Check.eq(64L, ((Number) o.part(0).get("width")).longValue(), "width reported");
        Check.eq(48L, ((Number) o.part(0).get("height")).longValue(), "height reported");
        Check.isTrue(o.part(5).get("width") == null, "no pixel size for a metafile");
        Check.eq(new ImageInfo.Png(64, 48, 8, 6, false, new ImageInfo.Dpi(96, 96)),
                ImageProbe.probe(out.get(0), false, Budget.unlimited()), "png facts");
        Check.isTrue(((String) o.part(1).get("path")).endsWith(".jpg"), "extension kept");
        Check.eq("text", o.part(7).get("handler"), "text member");
    }

    @Test
    public void imageExtensionsFollowTheSingleFileRule() throws Exception {
        byte[] png = ImageKit.png(8, 8, 8, 2, false, null);
        for (String name : List.of("vantreck.jpg", "scan.quillborne", "photo.txt")) {
            ZipMaker z = new ZipMaker();
            z.add(name, png);
            try (Sandbox s = new Sandbox("a.zip", z.bytes())) {
                Sandbox.Result r = s.run(s.args());
                Check.eq(3, r.exit(), name + ": strict, the default, fails the member's mismatch");
                Check.isTrue(r.stderr().contains("E0311 0"), "logged by index: " + r.stderr());
            }
            ArchiveRunTest.Out o = ArchiveRunTest.ok("a.zip", z.bytes(), 10, "--on-member-failure", "omit");
            Check.eq("failure:unsupported", o.part(0).get("reason"), name + ": left out under omit");
        }
        ZipMaker z = new ZipMaker();
        z.add("vantreck.jpg", png);
        ArchiveRunTest.Out o = ArchiveRunTest.ok("a.zip", z.bytes(), 0, "--strictness", "standard");
        Check.eq(1, ((List<?>) o.report().get("warnings")).size(), "standard: a warning");
        Check.isTrue(((String) o.part(0).get("path")).endsWith(".jpg"), "standard: the extension is kept");
        for (String name : List.of("a.PNG", "noext")) {
            ZipMaker y = new ZipMaker();
            y.add(name, png);
            ArchiveRunTest.ok("a.zip", y.bytes(), 0);
        }
    }

    @Test
    public void aDamagedImageFailsOrIsLeftOut() throws Exception {
        byte[] png = ImageKit.png(8, 8, 8, 2, false, null);
        ZipMaker z = new ZipMaker();
        z.add("tessaly.png", java.util.Arrays.copyOf(png, png.length - 6));
        z.add("notes.txt", "the marrowpins\n".getBytes(StandardCharsets.UTF_8));
        try (Sandbox s = new Sandbox("a.zip", z.bytes())) {
            Check.eq(5, s.run(s.args()).exit(), "a cut image: exit 5");
        }
        ArchiveRunTest.Out o = ArchiveRunTest.ok("a.zip", z.bytes(), 10, "--on-member-failure", "omit");
        Check.eq("omitted", o.part(0).get("action"), "left out");
        Check.eq("failure:corrupt", o.part(0).get("reason"), "reason");
    }

    /**
     * Review M3-4-a finding 2: a blank BMP placeholder deflates far beyond {@code --max-ratio}; pass 3 reads the tool's
     * own output without the input-bomb ratio, so an ordinary bitmap over 1 MiB is sanitized.
     */
    @Test
    public void aLargeBitmapIsNotABomb() throws Exception {
        int w = 800;
        int h = 600;
        int row = w * 3;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(54 + row * h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(b.capacity()).putInt(0).putInt(54);
        b.putInt(40).putInt(w).putInt(h).putShort((short) 1).putShort((short) 24).putInt(0).putInt(row * h)
                .putInt(2835).putInt(2835).putInt(0).putInt(0);
        java.util.Random r = new java.util.Random(5);
        byte[] px = new byte[row * h];
        r.nextBytes(px);
        b.put(px);
        ZipMaker z = new ZipMaker();
        z.add("tessaly.bmp", b.array());
        ArchiveRunTest.Out o = ArchiveRunTest.ok("a.zip", z.bytes(), 0);
        Check.eq("replaced", o.part(0).get("action"), "replaced");
    }
}

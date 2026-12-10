package docsan.image;

import docsan.container.Handler;
import docsan.container.HandlerContext;
import docsan.container.Rereading;
import docsan.core.Blob;
import docsan.core.BlobSink;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.LayerWalker;
import docsan.leak.MemberReading;
import docsan.log.LogCode;
import docsan.report.PartRecord;

import java.io.IOException;

/**
 * An image member of a plain archive (D3; detected by content, PLAN.md 2.4), and the replacement every image part
 * handler uses ({@link #replace}): the image is probed ({@link ImageProbe}) and a placeholder with the same facts is
 * written in its place ({@link Placeholders}, CONTRACT C4, C6). No byte of the input reaches the output.
 *
 * <p>The placeholder is probed again and must have the original's facts (else exit 70). Only the strings the tool
 * writes as constants ({@link Placeholders#constants}: signatures, chunk names, standard tables, constant
 * palettes) are recorded as kept, read the way pass 3 will read this member ({@code KeptTokens#keepGenerated}, consulted only inside the placeholder). The
 * facts are canonical values, never input bytes, and every other token of the placeholder is checked by pass 3 like
 * any output.
 */
public final class ImageHandler implements Handler {
    /** A word of the report schema. */
    public static final String ID = "file";
    /** A placeholder may be at most {@code MAX_GROWTH_FLOOR + MAX_GROWTH} times the input's size. */
    static final long MAX_GROWTH_FLOOR = 1L << 20;
    static final long MAX_GROWTH = 64;

    /** The kind kept placeholder tokens are counted under. */
    public static final String KEPT_KIND = "IMAGE";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public PartRecord.Action action() {
        return PartRecord.Action.REPLACED;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return replace(in, ctx, false);
    }

    /**
     * The placeholder of the image {@code in}; {@code svg}: content without a raster or metafile signature is read as
     * SVG (a package part declared {@code image/svg+xml}). Records the size of a raster image in the part's report
     * entry (5 digits at most: a report number cannot repeat a long number of the input, L-08).
     */
    public static Blob replace(Blob in, HandlerContext ctx, boolean svg) throws SanitizeException, IOException {
        ctx.budget().tick();
        ImageInfo info = ImageProbe.probe(in.bytes(), svg, ctx.budget());
        BlobSink sink = ctx.sink();
        Placeholders.write(info, sink);
        sink.close();
        Blob out = sink.blob();
        // Review M3-4-a2: a placeholder holds no more than a bounded multiple of what the input paid for, so a few
        // bytes of header cannot make the tool write gigabytes (the probe also requires the promised pixel data).
        if (out.length() > MAX_GROWTH_FLOOR + MAX_GROWTH * in.length()) {
            throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_IMAGE_SIZE, info.format().ordinal());
        }
        // Only a BMP placeholder can be large (it is uncompressed), and its probe reads the header alone.
        byte[] written = out.length() > 16L * 1024 * 1024 ? out.read(0, 4096) : out.bytes();
        ImageInfo again = ImageProbe.probe(written, svg, ctx.budget());
        if (!ImageProbe.same(info, again)) {
            throw new SanitizeException(ExitCode.INTERNAL_ERROR, LogCode.IMAGE_WRITE_FAILED, info.format().ordinal());
        }
        // Only the strings the tool writes as constants are kept (review M3-4-a finding 1), each read the way pass 3
        // will read this member; sizes, resolutions and compressed pixels must pass pass 3 on their own.
        if (info instanceof ImageInfo.Svg) {
            ctx.kept().keep(Placeholders.SVG_MARKUP, KEPT_KIND);
        } else {
            keepGenerated(ctx, Placeholders.constants(info, written), out, KEPT_KIND);
        }
        PartRecord rec = ctx.record();
        if (rec != null && info.pixelWidth() >= 0 && info.pixelWidth() <= 99999 && info.pixelHeight() <= 99999) {
            rec.size(info.pixelWidth(), info.pixelHeight());
        }
        ctx.budget().tick();
        return out;
    }

    /**
     * Records {@code out} as a binary placeholder the tool generated ({@code KeptTokens#generated}) and the tokens of
     * {@code constants}, the bytes in it the tool writes as constants, as kept inside such placeholders only
     * ({@code KeptTokens#keepGenerated}), each read the way pass 3 will read this member. Shared with the embedded
     * object placeholders (H-1d), whose bytes are all constants.
     */
    public static void keepGenerated(HandlerContext ctx, byte[] constants, Blob out, String kind)
            throws SanitizeException, IOException {
        MemberReading r = ctx.archives().placedReading(ctx.path());
        LayerWalker walker = new LayerWalker(r != null && r.html()).pinnedTo(r == null ? null : r.encoding());
        // Both single-byte readings of the constants, whatever readings the whole file gets: a trailing NUL,
        // a lone 0x80 (no UTF-8, a C1 byte) and a NUL add no token of their own.
        byte[] readable = java.util.Arrays.copyOf(constants, constants.length + 3);
        readable[constants.length + 1] = (byte) 0x80;
        ctx.kept().keepGenerated(Blob.of(readable), walker, new Rereading(ctx.budget()), kind);
        ctx.kept().generated(out);
    }
}

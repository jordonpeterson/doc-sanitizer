package docsan.container;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.MemberPath;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.detect.Detection;
import docsan.detect.TypeDetector;
import docsan.image.ImageFormat;
import docsan.leak.LayerWalker;
import docsan.log.LogCode;

import java.io.IOException;
import java.util.Locale;

/**
 * Pass 1's look at every archive member, at any depth, before anything is transformed (PLAN.md 2.7, CONTRACT 1.3):
 * the member's type is detected by content ({@link TypeDetector}, member level, D3).
 * <ul>
 *   <li>A type no handler will ever take (an unknown member) is exit 6 under {@code --unknown-members fail}, the
 *       contract's default ({@link Options#DEFAULT_UNKNOWN_MEMBERS}, D14 keeps it until the pipeline changes), and
 *       left out under {@code omit}.</li>
 *   <li>An encrypted or corrupt member, detected as such or found so when its data is read, is exit 4 or 5 (3 for
 *       an unknown compression method) under {@code --on-member-failure fail}, and left out under {@code omit}
 *       (gate-issues/012 point b).</li>
 *   <li>A member whose extension does not match its content (CONTRACT 1.2's rule, D6) is a failure of that member
 *       under {@code --strictness strict} (exit 3, or left out with {@code failure:unsupported}), and a warning
 *       under {@code standard}.</li>
 * </ul>
 * Each decision is recorded in the run's {@link ArchivePlan} by the member's path, so the set of members left out
 * is fixed here, and the archive handler ({@link ArchiveHandler}) only carries it out.
 *
 * <p>Parts of an OPC package are not archive members: what claims them is the package handler's business (PLAN.md
 * 2.6), so they are only read here.
 */
public final class MemberClassifier implements LayerWalker.Members {
    private final Options options;
    private final ArchivePlan plan;

    public MemberClassifier(Options options) {
        this(options, new ArchivePlan());
    }

    public MemberClassifier(Options options, ArchivePlan plan) {
        this.options = options;
        this.plan = plan;
    }

    @Override
    public LayerWalker.Treatment member(LayerWalker.Member m) throws SanitizeException, IOException {
        if (m.packagePart()) {
            String n = m.name().toLowerCase(Locale.ROOT);
            boolean html = n.endsWith(".htm") || n.endsWith(".html") || n.endsWith(".xhtml");
            return html ? LayerWalker.Treatment.HTML : LayerWalker.Treatment.TEXT;
        }
        ArchivePlan.Decision d = decide(m.content(), m.name(), m.index(), options);
        plan.decided(m.path(), d);
        if (d.omitted()) {
            return LayerWalker.Treatment.OMITTED;
        }
        return d.type() == DetectedType.HTML ? LayerWalker.Treatment.HTML : LayerWalker.Treatment.TEXT;
    }

    @Override
    public void unreadable(int index, MemberPath path, SanitizeException e) throws SanitizeException {
        plan.decided(path, new ArchivePlan.Decision(null, failure(e, options)));
    }

    /**
     * The decision for one member of a plain archive, by content: its type, or why it is left out. Throws what the
     * options make fatal. Pass 1 decides with it; the archive handler uses it only for a member pass 1 did not see.
     */
    static ArchivePlan.Decision decide(Blob content, String name, int index, Options options)
            throws SanitizeException, IOException {
        Limits limits = options.limits();
        Detection d = TypeDetector.detect(content, name, TypeDetector.Level.MEMBER, limits);
        DetectedType t = d.type();
        if (t == DetectedType.UNSUPPORTED) {
            if (options.unknownMembers() == Options.MemberPolicy.FAIL) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.UNKNOWN_MEMBER, index);
            }
            return new ArchivePlan.Decision(t, ArchivePlan.Omission.UNKNOWN);
        }
        if (t.refused()) {
            return new ArchivePlan.Decision(t, failure(new SanitizeException(t.exitCode(), d.reason(), d.numbers()),
                    options));
        }
        // CONTRACT 1.2's extension rule, per member (D6, gate-issues/006 point 4, 010 row 9): under strict a
        // mismatch is the member's failure (exit 3, or left out under omit); under standard, a warning. An image
        // member's extension is checked against its format's list (M3-4, gate-issues/019), so a content-bearing
        // extension on an image never survives under the default options.
        String ext = TypeDetector.extension(name);
        // An XML member's extension is checked too (M6-4): .xml only.
        boolean mismatch = t == DetectedType.IMAGE
                ? ImageFormat.sniff(content.read(0, 64)).mismatches(ext)
                : (t.supported() || t == DetectedType.XML) && t.mismatches(ext);
        if (mismatch) {
            if (options.strictness() == Options.Strictness.STRICT) {
                return new ArchivePlan.Decision(t, failure(new SanitizeException(ExitCode.UNSUPPORTED_TYPE,
                        LogCode.TYPE_EXTENSION_MISMATCH, index), options));
            }
            return new ArchivePlan.Decision(t, null, true);
        }
        return new ArchivePlan.Decision(t, null);
    }

    /**
     * A member that failed with {@code e}: rethrown under {@code --on-member-failure fail}, otherwise the omission
     * it gives. Exit codes that are not a member's failure (limits, a leak, an internal error) are always rethrown.
     */
    static ArchivePlan.Omission failure(SanitizeException e, Options options) throws SanitizeException {
        ArchivePlan.Omission o = ArchivePlan.Omission.forFailure(e.code());
        if (o == null || options.onMemberFailure() == Options.MemberPolicy.FAIL) {
            throw e;
        }
        return o;
    }
}

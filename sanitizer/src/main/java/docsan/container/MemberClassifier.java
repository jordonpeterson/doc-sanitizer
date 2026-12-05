package docsan.container;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.detect.DetectedType;
import docsan.detect.Detection;
import docsan.detect.TypeDetector;
import docsan.leak.LayerWalker;
import docsan.log.LogCode;

import java.io.IOException;
import java.util.Locale;

/**
 * Pass 1's look at every archive member, at any depth, before anything is transformed (PLAN.md 2.7, CONTRACT 1.3):
 * the member's type is detected by content ({@link TypeDetector}, member level, D3).
 * <ul>
 *   <li>A type no handler will ever take (an unknown member) is exit 6 under {@code --unknown-members fail}, the
 *       contract's default (D14 keeps it until the pipeline changes).</li>
 *   <li>An encrypted or corrupt member is exit 4 or 5 under {@code --on-member-failure fail}.</li>
 * </ul>
 * Under {@code omit} the member is let through here; recording it as omitted, and leaving it out, is the archive
 * handler's (M2-2), which does not exist yet, so such a run still ends with exit 70.
 *
 * <p>Parts of an OPC package are not archive members: what claims them is the package handler's business (PLAN.md
 * 2.6), so they are only read here.
 */
public final class MemberClassifier implements LayerWalker.Members {
    private final Options options;

    public MemberClassifier(Options options) {
        this.options = options;
    }

    @Override
    public boolean member(LayerWalker.Member m) throws SanitizeException, IOException {
        if (m.packagePart()) {
            String n = m.name().toLowerCase(Locale.ROOT);
            return n.endsWith(".htm") || n.endsWith(".html") || n.endsWith(".xhtml");
        }
        Detection d = TypeDetector.detect(m.content(), m.name(), TypeDetector.Level.MEMBER, options.limits());
        DetectedType t = d.type();
        if (t == DetectedType.UNSUPPORTED) {
            if (options.unknownMembers() == Options.MemberPolicy.FAIL) {
                throw new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.UNKNOWN_MEMBER, m.index());
            }
            return false;
        }
        if (t.refused()) {
            if (options.onMemberFailure() == Options.MemberPolicy.FAIL) {
                throw new SanitizeException(t.exitCode(), d.reason(), d.numbers());
            }
            return false;
        }
        return t == DetectedType.HTML;
    }
}

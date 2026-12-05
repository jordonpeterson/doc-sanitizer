package docsan.container;

import docsan.core.ExitCode;
import docsan.core.MemberPath;
import docsan.detect.DetectedType;
import docsan.leak.LayerWalker;
import docsan.leak.MemberReading;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What one run knows about the members of its archives, across the three passes (M2-2, PLAN.md 2.3, 2.7).
 * <ul>
 *   <li>Pass 1 ({@link MemberClassifier}, {@link LayerWalker#recordingTo}) records, by each member's path in the
 *       input, the type it was detected as or why it is left out, and how it was read (HTML or not, encoding). The
 *       set of members left out is fixed there, before anything is transformed.</li>
 *   <li>Pass 2 ({@link ArchiveHandler}) looks the decisions up, and records where each written member lands in the
 *       output ({@link #placed}). A member whose handler fails under {@code --on-member-failure omit} is left out
 *       there too ({@link #displaced}).</li>
 *   <li>Pass 3 reads each output member as pass 1 read the input member it came from ({@link #reading}).</li>
 * </ul>
 * Holds positions, types and encodings, never names or content. Its maps are only looked up, never iterated into
 * an output, so their order cannot reach one. Not thread-safe; one per run.
 */
public final class ArchivePlan implements LayerWalker.ReadingSink, LayerWalker.Readings {

    /** Why a member is left out: the report's {@code parts[].reason} (words of {@code ReportVocabulary}). */
    public enum Omission {
        /** No handler can take its type ({@code --unknown-members omit}). */
        UNKNOWN("policy:unknown_member"),
        /** It failed with exit 3 ({@code --on-member-failure omit}). */
        UNSUPPORTED("failure:unsupported"),
        /** It failed with exit 4. */
        ENCRYPTED("failure:encrypted"),
        /** It failed with exit 5. */
        CORRUPT("failure:corrupt"),
        /** It failed with exit 6: something in it that cannot be sanitized. */
        POLICY("failure:policy");

        private final String reason;

        Omission(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }

        /** The exit code the member would have ended the run with under {@code fail}. */
        public ExitCode exitCode() {
            return switch (this) {
                case UNKNOWN, POLICY -> ExitCode.POLICY_VIOLATION;
                case UNSUPPORTED -> ExitCode.UNSUPPORTED_TYPE;
                case ENCRYPTED -> ExitCode.ENCRYPTED_OR_PROTECTED;
                case CORRUPT -> ExitCode.CORRUPT_INPUT;
            };
        }

        /** The omission for a member that failed with {@code code}; null when that code is not a member's failure. */
        public static Omission forFailure(ExitCode code) {
            return switch (code) {
                case UNSUPPORTED_TYPE -> UNSUPPORTED;
                case ENCRYPTED_OR_PROTECTED -> ENCRYPTED;
                case CORRUPT_INPUT -> CORRUPT;
                case POLICY_VIOLATION -> POLICY;
                default -> null;
            };
        }
    }

    /**
     * Pass 1's decision for one member.
     *
     * @param type     the detected type; null when the member's data could not be read
     * @param omission why it is left out; null when it is transformed
     * @param mismatch its extension does not match its content (a warning, under {@code --strictness standard})
     */
    public record Decision(DetectedType type, Omission omission, boolean mismatch) {
        public Decision(DetectedType type, Omission omission) {
            this(type, omission, false);
        }

        public boolean omitted() {
            return omission != null;
        }
    }

    private final Map<MemberPath, Decision> decisions = new HashMap<>();
    private final Map<MemberPath, MemberReading> readings = new HashMap<>();
    private final Map<MemberPath, MemberPath> outOf = new HashMap<>();
    private final Map<MemberPath, MemberPath> inOf = new HashMap<>();
    private long omissions;
    /** Top-level part indexes to warn about, in the order found (one per mismatching member written). */
    private final List<Integer> mismatches = new ArrayList<>();
    /** Other warnings (M3-3, D6): one per code and top-level part, in the order first found. */
    private final java.util.LinkedHashSet<Warning> warnings = new java.util.LinkedHashSet<>();
    private long renamed;

    /** A warning of the report: its code and the top-level part it concerns. */
    public record Warning(docsan.report.WarningCode code, int partIndex) {
    }

    public ArchivePlan() {
        outOf.put(MemberPath.ROOT, MemberPath.ROOT);
        inOf.put(MemberPath.ROOT, MemberPath.ROOT);
    }

    // ---- pass 1 ----------------------------------------------------------------------------------------------

    /** Records pass 1's decision for the member at {@code inputPath}; the first decision for a path stands. */
    public void decided(MemberPath inputPath, Decision d) {
        if (inputPath != null && d != null) {
            decisions.putIfAbsent(inputPath, d);
        }
    }

    @Override
    public void reading(MemberPath inputPath, MemberReading r) {
        if (inputPath != null && r != null) {
            readings.putIfAbsent(inputPath, r);
        }
    }

    // ---- pass 2 ----------------------------------------------------------------------------------------------

    /** Pass 1's decision for the member at {@code inputPath}; null when pass 1 made none. */
    public Decision decision(MemberPath inputPath) {
        return decisions.get(inputPath);
    }

    /** One more member left out of the output, at any level. */
    public void omitted() {
        omissions++;
    }

    /** Members left out so far, at every level: any one makes the run end with exit 10. */
    public long omissions() {
        return omissions;
    }

    /** A written member at {@code inputPath} whose extension does not match its content. */
    public void mismatch(MemberPath inputPath) {
        MemberPath top = inputPath;
        while (top.depth() > 1) {
            top = top.parent();
        }
        mismatches.add(top.last());
    }

    /** The top-level part indexes of {@link #mismatch}, in order: the report's extension-mismatch warnings. */
    public List<Integer> mismatches() {
        return List.copyOf(mismatches);
    }

    /**
     * A warning-class event (D6) in the part at {@code path} ({@link MemberPath#ROOT}: the input itself, part 0):
     * reported once per code and top-level part, against the top-level part that holds it (added in M3-3).
     */
    public void warn(docsan.report.WarningCode code, MemberPath path) {
        MemberPath top = path;
        while (top.depth() > 1) {
            top = top.parent();
        }
        warnings.add(new Warning(code, top.isRoot() ? 0 : top.last()));
    }

    /** The warnings of {@link #warn}, in the order first found. */
    public List<Warning> warnings() {
        return List.copyOf(warnings);
    }

    /** One more written member whose name changed, at any level. */
    public void renamedMember() {
        renamed++;
    }

    /** Written members whose name changed: the report's {@code renames.members}. */
    public long renamedMembers() {
        return renamed;
    }

    /**
     * The member at {@code inputPath} is written as member {@code outputIndex} of the output archive that its
     * enclosing archive became. Called before the member is transformed, so members inside it can be placed too.
     */
    public void placed(MemberPath inputPath, int outputIndex) {
        if (inputPath.isRoot()) {
            throw new IllegalArgumentException("the input is not a member");
        }
        MemberPath parent = inputPath.parent();
        MemberPath parentOut = outOf.get(parent);
        if (parentOut == null) {
            throw new IllegalStateException("enclosing archive not placed");
        }
        MemberPath out = parentOut.child(outputIndex);
        outOf.put(inputPath, out);
        inOf.put(out, inputPath);
    }

    /** The member at {@code inputPath} was placed but then left out: it and everything placed inside it are gone. */
    public void displaced(MemberPath inputPath) {
        List<MemberPath> gone = new ArrayList<>();
        for (MemberPath p : outOf.keySet()) {
            if (inputPath.contains(p)) {
                gone.add(p);
            }
        }
        for (MemberPath p : gone) {
            inOf.remove(outOf.remove(p));
        }
    }

    /**
     * How pass 3 will read the output of the member at {@code inputPath} (added in M3-4): pass 1's reading of it when
     * the member was placed in the output, else null (pass 3 then detects). A handler that keeps what it generated
     * reads it the same way ({@code docsan.leak.KeptTokens#keepGenerated}).
     */
    public MemberReading placedReading(MemberPath inputPath) {
        return outOf.containsKey(inputPath) ? readings.get(inputPath) : null;
    }

    // ---- pass 3 ----------------------------------------------------------------------------------------------

    @Override
    public MemberReading reading(MemberPath outputPath) {
        MemberPath in = inOf.get(outputPath);
        return in == null ? null : readings.get(in);
    }
}

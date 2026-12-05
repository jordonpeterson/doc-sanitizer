package docsan.container;

import docsan.core.MemberPath;
import docsan.report.ReportBuilder;
import docsan.report.WarningCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.List;

public class ArchivePlanTest {
    /** D6 warnings: once per code and top-level part, against the top-level part, in the order first found. */
    @Test
    public void warningsPerTopLevelPart() {
        ArchivePlan p = new ArchivePlan();
        p.warn(WarningCode.UNKNOWN_NAME, MemberPath.of(4));
        p.warn(WarningCode.UNKNOWN_NAME, MemberPath.of(4, 2));
        p.warn(WarningCode.UNKNOWN_TEXT, MemberPath.of(4, 2, 1));
        p.warn(WarningCode.UNKNOWN_NAME, MemberPath.of(1));
        p.warn(WarningCode.UNKNOWN_TEXT, MemberPath.ROOT);
        Check.eq(List.of(new ArchivePlan.Warning(WarningCode.UNKNOWN_NAME, 4),
                new ArchivePlan.Warning(WarningCode.UNKNOWN_TEXT, 4),
                new ArchivePlan.Warning(WarningCode.UNKNOWN_NAME, 1),
                new ArchivePlan.Warning(WarningCode.UNKNOWN_TEXT, 0)), p.warnings(), "warnings");
        ReportBuilder r = new ReportBuilder();
        for (ArchivePlan.Warning w : p.warnings()) {
            r.warning(w.code(), w.partIndex());
        }
    }
}

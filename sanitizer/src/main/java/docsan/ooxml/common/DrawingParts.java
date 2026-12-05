package docsan.ooxml.common;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.opc.ContentTypes;
import docsan.opc.PackagePlan;
import docsan.opc.PartHandler;
import docsan.opc.PartName;

import java.io.IOException;
import java.util.Set;

/**
 * Parts made only of DrawingML or VML, rewritten by the shared rules alone ({@link DrawingRules}; work item M3-5).
 * Claimed by content type (ECMA-376 Part 1, the part types of clauses 14 and 15), whatever relationship points at
 * them:
 * <ul>
 *   <li>{@link Theme}: themes and theme overrides ({@code a:theme}, {@code a:themeOverride}), which every Office
 *       format carries. Theme, colour-scheme, font-scheme and format-scheme names are scrambled (D9); fonts are
 *       kept (decision 8).</li>
 *   <li>{@link Vml}: VML Drawing parts (legacy notes and form controls in workbooks, legacy shapes and OLE objects
 *       in presentations and documents).</li>
 *   <li>{@link SpreadsheetDrawing}: the drawing part of a worksheet ({@code xdr:wsDr}). A chart or other graphic
 *       object inside it has its own namespace, whose table is not built yet (exit 6).</li>
 * </ul>
 * In a workbook, the spreadsheet formulas these parts hold ({@code x:Fmla*}, {@code xdr} {@code macro} and
 * {@code textlink}) are rewritten by the workbook's formula rewriter (M4-2); elsewhere they still end the run with
 * exit 70. Report handler id {@code file.text}, action {@code scrambled}.
 */
public final class DrawingParts {
    private DrawingParts() {
    }

    /** What the three handlers share: claim by media type, rewrite by the drawing rules. */
    abstract static class ByRules implements PartHandler {
        private final Set<String> types;

        ByRules(String... types) {
            this.types = java.util.Arrays.stream(types).map(t -> t.toLowerCase(java.util.Locale.ROOT))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());   // as ContentTypes.mediaType gives them
        }

        @Override
        public String id() {
            return DocumentProperties.ID;
        }

        @Override
        public boolean claims(String contentType, String relationshipType, PartName name) {
            return types.contains(ContentTypes.mediaType(contentType));
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx) {
            throw new IllegalStateException("the package handler calls the plan-aware form");
        }

        @Override
        public Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part)
                throws SanitizeException, IOException {
            if (docsan.ooxml.sml.SmlParts.workbook(plan)) {
                docsan.ooxml.sml.SmlParts.values(ctx, plan);   // spreadsheet formulas in a workbook's drawings (M4-2)
            }
            return DrawingRules.rewritePart(in, ctx, plan, part, DrawingRules.load());
        }
    }

    /** Themes and theme overrides (ECMA-376 Part 1, the Theme and Theme Override parts). */
    public static final class Theme extends ByRules {
        public Theme() {
            super("application/vnd.openxmlformats-officedocument.theme+xml",
                    "application/vnd.openxmlformats-officedocument.themeOverride+xml");
        }
    }

    /** VML Drawing parts (ECMA-376 Part 1, the VML Drawing part). */
    public static final class Vml extends ByRules {
        public Vml() {
            super("application/vnd.openxmlformats-officedocument.vmlDrawing");
        }
    }

    /** Drawings of worksheets (ECMA-376 Part 1, the Drawings part, with the spreadsheetDrawing schema). */
    public static final class SpreadsheetDrawing extends ByRules {
        public SpreadsheetDrawing() {
            super("application/vnd.openxmlformats-officedocument.drawing+xml");
        }
    }
}

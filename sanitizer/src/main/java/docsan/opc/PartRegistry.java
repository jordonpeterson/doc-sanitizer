package docsan.opc;

import docsan.ooxml.common.ChartParts;
import docsan.ooxml.common.DiagramParts;
import docsan.ooxml.common.DocumentProperties;
import docsan.ooxml.common.DrawingParts;
import docsan.ooxml.common.EmbeddedFonts;
import docsan.ooxml.common.EmbeddedMedia;
import docsan.ooxml.common.EmbeddedObjects;
import docsan.ooxml.common.ImagePart;
import docsan.ooxml.common.PrinterSettings;
import docsan.ooxml.pml.PmlParts;
import docsan.ooxml.sml.SmlParts;
import docsan.ooxml.wml.WmlParts;

import java.util.List;

/**
 * Which {@link PartHandler} takes which part of a package (PLAN.md 2.6 "Claiming", 2.7). Handlers are asked in
 * order, so the removal handler comes first: a part CONTRACT 1.8 lets the tool remove is removed whatever else would
 * claim it. The package plumbing ({@code [Content_Types].xml} and relationships parts) is claimed by the package
 * handler itself and never offered here.
 */
public final class PartRegistry {
    private final List<PartHandler> handlers;

    public PartRegistry(List<PartHandler> handlers) {
        this.handlers = List.copyOf(handlers);
    }

    /**
     * The handlers built so far: removals and embedded packages (M3-2); images, thumbnails and document properties
     * (M3-4); themes, VML drawings and worksheet drawings (M3-5); the WordprocessingML stories, styles, numbering
     * and settings (M3-6); comments, people, the comment extension parts and the font table, and the refusal of
     * embedded fonts (M3-7); the SpreadsheetML workbook, worksheets, shared strings, styles and calculation chain
     * (M4-1); comments, tables, threaded comments and persons (M4-3); printer settings, pivot caches and tables,
     * external links, connections and query tables (M4-4); chart parts (chart, user shapes, chart style and colour
     * style, chartex), chartsheets, slicers, slicer caches, timelines and timeline caches (M4-5); the PresentationML presentation, slides,
     * layouts, masters, notes slides and masters, handout master, presentation and view properties, table styles and
     * slide synchronization data (M5-1); the refusal of embedded audio and video, and the diagram (SmartArt) data,
     * layout, style, colours and drawing parts (M5-3); the HTML part an altChunk imports (M6-1); placeholders for embedded OLE objects, legacy Office
     * files and PDFs (H-1d). Every other part is unclaimed (exit 6).
     */
    public static PartRegistry standard() {
        return new PartRegistry(List.of(new RemovalHandler(), new EmbeddedFonts(), new EmbeddedMedia(),
                new NestedPackageHandler(), new EmbeddedObjects(),
                new ImagePart(), new PrinterSettings(), new DocumentProperties.Core(), new DocumentProperties.App(), new DocumentProperties.Custom(),
                new DrawingParts.Theme(), new DrawingParts.Vml(), new DrawingParts.SpreadsheetDrawing(), new ChartParts(), new DiagramParts(),
                new WmlParts(), new SmlParts(), new PmlParts(), new docsan.html.HtmlPart()));
    }

    /**
     * The handler for a part of {@code contentType} named {@code name} that relationships of {@code types} point at
     * (in the order they were found; empty when none does), or null when none claims it.
     */
    public PartHandler handlerFor(String contentType, List<String> types, PartName name) {
        for (PartHandler h : handlers) {
            if (types.isEmpty()) {
                if (h.claims(contentType, null, name)) {
                    return h;
                }
                continue;
            }
            for (String t : types) {
                if (h.claims(contentType, t, name)) {
                    return h;
                }
            }
        }
        return null;
    }
}

# Format notes for the sanitizer builder

Background from the survey that preceded this project (2026-12-03): what to change in each format, the leak vectors a home-grown tool must handle, and the prior art worth reading. The contract and the gate are normative; this is orientation.

## Approach

**Total, structure-preserving replacement, not PII detection.** Scramble every text node unit by unit, keeping each character's class. Let only an explicit list of structural strings survive (style names, field codes, function names, font names). Replace every image with a placeholder of the same size and format. Remove or neutralize metadata parts. A reviewer then checks a short allowlist instead of trying to prove a detector missed nothing.

**Default-deny at the package level.** Enumerate every zip member. Each must be claimed by a handler (scramble, replace, regenerate, keep-allowlisted) or the run fails. mat2 uses the same idea with its `--unknown-members` policy.

**Work on the package, not an object model.** The core is a format-aware XML walker over the OOXML zip (zip + StAX on the JVM), so every byte that is not meant to change stays put. High-level libraries silently drop parts they do not know on save.

**Keyed, consistent, irreversible.** HMAC-based mapping keyed per unit, so identical source strings map to identical outputs within a run (lookups and cross-references keep working). Random per-run key, discarded by default; a seed file only for reproducible runs. Avoid format-preserving encryption: it is reversible with the key.

## Prior art to read

| Project | What to take from it |
|---|---|
| onatyap/spreadsheet-scrambler (MIT, browser JavaScript) | The best design for xlsx: consistent mapping, and updating every copy of a value kept inside the file (comments, chart caches, pivot caches, filter settings, dropdown lists, linked-workbook values). Porting its cache-consistency logic is the highest-value chunk of work. |
| plutext/docx4j-anon (Apache-2.0, unmaintained proof of concept) | A docx walk-through by the docx4j author. Read it, do not depend on it. |
| kimmingul/designmd-pptx `anonymize --redact-text` | Blanks every `a:t` run character for character so layout survives. The right idea for pptx. |
| mat2 (LGPL), ExifTool | Metadata-only; useful as cross-checks. |

Keep every dependency permissively licensed (Apache-2.0 / MIT / BSD). No GPL or AGPL in the core.

## Excel (.xlsx, .xlsm)

- `xl/sharedStrings.xml`: every `<t>`, including rich-text runs and phonetic `<rPh>`. Scramble every entry, referenced or not. Same length and character class; consistent mapping so VLOOKUP/MATCH and data validation keep working.
- Inline strings (`<is>`) and numeric `<v>` values: keep digit count, sign, decimal places and exponent so number formats render the same. Dates are serial numbers: shift them.
- Formulas (`<f>`): keep the structure, scramble string literals. Rename sheets consistently everywhere they appear (`workbook.xml`, every formula, defined names, chart references, pivot sources, `docProps/app.xml`). Scramble cached results in `<v>`.
- Comments and notes (`comments*.xml`, threaded comments, `persons` author names), data-validation lists and messages, conditional-format text, headers/footers, defined names, table and column names (consistent with header cells), autofilter and sort values.
- Pivot caches (`pivotCacheRecords*.xml` hold a full copy of the source data), chart caches (`c:strCache` / `c:numCache`, plus embedded workbooks under `embeddings/`), external-link caches (`externalLinks/*.xml`, which also hold UNC paths with server and user names), query tables and `connections.xml` (connection strings), Power Query (`customXml` DataMashup: base64 of a zip).
- Hidden and very-hidden sheets, hidden rows and columns: scramble, do not delete.
- `vbaProject.bin`: remove and report. `printerSettings*.bin`: binary DEVMODE with printer and server names; remove or zero. `docProps/*`, `customXml/*`, `xl/media/*`.

## Word (.docx, .dotx, .docm)

- `<w:t>` in `document.xml`, headers, footers, footnotes, endnotes, comments (plus `commentsExtended`, `commentsIds`, `people.xml` authors), and text boxes in all three forms (`w:txbxContent`, `wps:txbx`, VML `v:textbox`), in both `mc:AlternateContent` branches.
- Tracked changes: `<w:delText>` and the `w:author` / `w:date` attributes on `w:ins`, `w:del`, `w:rPrChange`.
- Field instructions (`<w:instrText>`, `w:fldSimple`: file paths, bookmark names, property references) and cached field results (`FILENAME \p` caches a full path).
- Content controls: placeholder text, `w:alias`, `w:tag`, list items, data bindings. Alt text (`wp:docPr descr/title`). Bookmark names. Glossary documents. Document variables. Mail-merge sources. Numbering literals. Custom style names.
- Hyperlink and attached-template targets in `_rels/*.rels`.
- `w:rsid*` values in `document.xml` and `settings.xml`: forensic work clusters documents by rsid, so regenerate them, keeping the attribute pattern.
- `docProps/*` and the thumbnail; embedded objects (recurse into OOXML embeddings, otherwise fail); `customXml/*` (DMS/QMS metadata such as SharePoint fields is common here); `altChunk` parts.
- Keep: style IDs, numbering definitions, field codes (PAGE, NUMPAGES, TOC, REF switches), font names, theme names.

## PowerPoint (.pptx)

- `<a:t>` in slides, layouts, masters, notes slides, notes master, handout master; table cells and grouped shapes.
- Comments and authors (legacy `commentAuthors.xml`, modern `authors.xml`), chart caches and embedded chart workbooks, SmartArt (`diagrams/data*.xml` and the cached `drawing*.xml`), alt text and shape names, section names, custom shows, tags.
- `ppt/media/*`: same-dimension placeholders. Hidden slides (`show="0"`): scramble, do not remove.

## Plain text and CSV-shaped text

Work on bytes. Detect the encoding and keep it, with its BOM, line endings and any invalid byte sequences (those may be the bug). Map each character to another in the same Unicode category and script so font-fallback behaviour is the same. Keep whitespace, tabs, form feeds and punctuation. Do not round-trip through a CSV library: writers normalize quoting, line endings and trailing delimiters away.

## HTML

Text nodes; `title` and `meta` content; `alt`, `title`, `placeholder`, `value`, `aria-*`, `data-*`; URL attributes; comments, including Office conditional comments and their XML islands; script bodies, `on*` handlers and `javascript:` URLs; JSON-LD; style blocks and inline styles (`content:"…"`, `url(…)`, CSS escapes); inline SVG; `data:` URIs (decode and recurse); hidden content; form values; `srcdoc`; id / class / name, consistently across markup, CSS and script.

## Images

Replace the pixels: same format, width, height, bit depth and colour mode, DPI, frame count. Do not copy EXIF, XMP, IPTC or comments. EMF/WMF carry text records: replace with a same-size placeholder.

## Leak-vector checklist (OOXML unless noted)

1. `docProps/core.xml`, `app.xml` (Company, Manager, template path, HyperlinkBase, sheet titles), `custom.xml`, the thumbnail.
2. Comments, comment authors, `people.xml` / `persons.xml` / `authors.xml`, threaded comments.
3. Tracked changes: deleted text, authors, dates; rsid values and `<w:rsids>`.
4. Shared strings no cell references any more.
5. Pivot cache definitions and records; chart caches; embedded chart workbooks.
6. External links and relationship targets with `TargetMode="External"`: UNC paths with user names, intranet URLs, SharePoint sites.
7. `connections.xml`, query tables, Power Query.
8. Printer settings, `vbaProject.bin`, ActiveX, OLE embeddings.
9. Hidden slides, hidden and very-hidden sheets, hidden rows and columns, hidden text, white-on-white text.
10. Alt text, titles and descriptions on drawings; bookmark names; defined names; table names; sheet names.
11. Field codes and their cached results.
12. Zip level: member file names, zip comments, extra fields, timestamps.
13. Image metadata inside `media/*`: GPS, camera serials, authoring-tool history.
14. `customXml/item*.xml` and `itemProps*.xml`.
15. Glossary and building blocks in templates; `webSettings.xml`.

## Out of scope for v1

Legacy binaries (.doc, .xls, .ppt), PDF, RTF, OpenDocument, Visio, email. The contract refuses them with exit 3.

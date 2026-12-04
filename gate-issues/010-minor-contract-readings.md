# 010: smaller points where the contract is silent

**Fixture and check:** none of these is exercised by a fixture; each would surface under K-05 (exit code) or a fidelity check once a fixture exists.

Each row is a place where the contract does not decide and the plan (`sanitizer/PLAN.md`, decision D13) had to pick a reading. They are listed so the owner can accept or correct them in one pass; the proposal in every case is to write the accepted reading into the contract.

| # | Contract text | Open point | Reading in the plan |
|---|---|---|---|
| 1 | 1.1 `--max-ratio 100`, 1.3 "per-member ratio ... checked while streaming" | A 5 kB sheet of empty rows can deflate past 100:1 without being a bomb. | The ratio is tested once a member has inflated past 1 MiB. |
| 2 | 1.1 `--timeout 300s` | Exit code on expiry. | 8. |
| 3 | 1.2, 1.6: `detected_type` is one of nine Office types | Macro-enabled templates (`.dotm`, `.xltm`, `.potm`), slide shows (`.ppsx`, `.ppsm`), add-ins. | Exit 3. |
| 4 | 1.3 | A member compressed with a method other than stored or deflate. | Exit 3 (not corrupt, not supported). |
| 5 | 1.3 "Entries missing from the central directory" | A local header that disagrees with its directory entry (name, method, sizes). | Exit 5. |
| 6 | 1.1 "exactly one file is written" | `out<ext>` already exists; `--report` points inside `--output-dir`. | Exit 2 in both cases; nothing is overwritten. |
| 7 | 1.7 "a leading digit stays zero or non-zero as it was" | A single digit. | `0` stays `0`; any other single digit becomes a non-zero digit. |
| 8 | 1.1 `--dates shift-per-run`, 1.7 "shifted by the run's offset" | Size and granularity of the offset. | Whole days in ±[30, 3650] plus seconds. A value without a time part moves by whole days. Digit count is kept. |
| 9 | 1.3 "Extension and folder depth kept" | A member whose extension is not one the detected type uses. | Treated as an extension mismatch (see 006). |
| 10 | 1.8 "URL-bearing attributes ... point at `example.invalid`" | Relative URLs in HTML (`src="pic.png"`). | Stay relative; each path segment is scrambled like a member name, so links to companion files in the same archive keep resolving. |
| 11 | F9, 1.7 | Boolean and error cells in a workbook. | Kept. |
| 12 | 1.8 removable parts | `xl/calcChain.xml`, printer settings, thumbnails are removable but need not be removed. | `calcChain.xml` kept (cell references only). Printer settings zeroed in place, because `pageSetup/@r:id` cannot be deleted without changing the attribute set (S-02). Thumbnails replaced by a placeholder. |
| 13 | F4 "element counts per tag and the set of attribute names" | Author-chosen names are fixed by F4: custom elements, `data-*` attribute names, element names in XML islands. They can carry content. | Kept, as F4 requires. Under strict, an element name outside the HTML, SVG, MathML and Office vocabularies is a warning (see 006). Listed as a residual leak. |
| 14 | design check X-02 (not in the contract) | "A document inside a zip and the same document alone give the same bytes for the same seed." | Cannot hold exactly together with C1: another member's tokens can force a different draw. Holds whenever no such re-draw occurs. |

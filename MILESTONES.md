# Milestones for the sanitizer

Work top to bottom. A milestone is finished when its fixtures have no entry left in `baseline.json` and `make verify` passes. Tick it and open one pull request per milestone.

Run only a milestone's fixtures with the command shown; add `--no-render --no-determinism` while iterating.

- [x] **M0. Skeleton.** Gradle project, `sanitizer/build.sh`, `sanitizer/bin/sanitize`. Argument parsing (exit 2 on misuse), exit codes, a schema-valid report on every run including failures, type detection by content, atomic output named `out<ext>`.
      Green: `t3/legacy.doc`, `t3/unsupported.pdf`, `t3/unsupported.rtf`, `t3/empty.docx`, `t3/extension-mismatch.txt`.
      `python3 -m gate run --fixture t3/legacy --fixture t3/unsupported --fixture t3/empty --fixture t3/extension`

- [x] **M1. Scramble engine and plain text.** The engine of CONTRACT 1.7: units, class- and script-preserving replacement, HMAC keyed per unit, consistent and injective mapping, never reproducing an input token, seed file or fresh key. Encoding detection that keeps BOM, line endings and invalid bytes. Port `contract/tokenization-vectors.json` into unit tests.
      Green: every `txt/*`.
      `python3 -m gate run --format txt`

- [x] **M2. Zip container.** Streaming limits, path safety, nesting, member-name scrambling with a consistent mapping, constant timestamps, no comments or extra fields, nothing copied from outside the archive structure.
      Green: `t3/zip-*`, `zip/Z02` to `zip/Z05`, `zip/Z08`, `zip/Z13`.
      `python3 -m gate run --fixture t3/zip --fixture zip/Z02 --fixture zip/Z03 --fixture zip/Z04 --fixture zip/Z05 --fixture zip/Z08 --fixture zip/Z13`

- [ ] **M3. OPC package walker and docx.** Default-deny part registry, relationship and content-type rewriting, document properties, image placeholders, then the docx handlers in catalog order. `t3/corrupt-*.docx` belong here.
      Green: every `docx/D*`, then `docx/all.docx`, `t3/corrupt-truncated.docx`, `t3/corrupt-invalid-xml.docx`.
      `python3 -m gate run --format docx`

- [x] **M4. xlsx.** Shared strings, cells, formulas and sheet renames, defined names, tables, validation, caches, external links, connections, Power Query, hidden content.
      Green: every `xlsx/X*`, then `xlsx/all.xlsx`.
      `python3 -m gate run --format xlsx`

- [x] **M5. pptx.** Slides, layouts and masters, notes, comments, tags, sections, media, embedded workbooks.
      Green: every `pptx/P*`, then `pptx/all.pptx`.
      `python3 -m gate run --format pptx`

- [ ] **M6. HTML.** Text, attributes, URLs, comments and conditional comments, script, style, SVG, data URIs, character references, encodings.
      Green: every `html/*`, then `zip/Z11`.
      `python3 -m gate run --format html --fixture zip/Z11`

- [ ] **M7. Mixed archives.** A zip of every format, nested packages, one mapping across members.
      Green: `zip/Z01`.
      `python3 -m gate run --format zip`

- [ ] **M8. Empty baseline.** `baseline.json` has no entries. `make verify` passes three times in a row (each run uses a new random seed for the fresh-seed pass).

Hiding places with no fixture yet (`----` on the scoreboard) are outside these milestones. Handle the ones the contract names anyway (charts, SmartArt, slicers, embedded fonts); the gate will catch up.

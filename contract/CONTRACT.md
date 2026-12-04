# Sanitizer contract 1.0

This is the only interface between the sanitizer and the test pipeline. The pipeline talks to nothing else, so the sanitizer may be written in any language except the pipeline's (Python).

Sections 1.1 to 1.6 come from `docs/pipeline-design.md` section 1. Sections 1.7 to 1.9 pin down points that document left open; each one is listed in `docs/decisions.md` for the owner to confirm. Where this file and the design document differ, this file wins.

Normative companions: `report.schema.json` (the report) and `tokenization-vectors.json` (tokens, units, masks).

## 1.1 Invocation

```
sanitize --input <path> --output-dir <dir> --report <path.json>
         [--seed-file <path>] [--allowlist <path>] [--deny-list <path>]
         [--unknown-members fail|omit] [--on-member-failure fail|omit]
         [--max-nesting 2] [--max-total-bytes 2GiB] [--max-ratio 100]
         [--max-members 10000] [--timeout 300s]
         [--numbers scramble-digits|keep] [--dates shift-per-run|randomize|keep]
         [--strictness strict|standard]
```

| Option | Default | Notes |
|---|---|---|
| seed | none: fresh random key per run, discarded | Read from a file, never from the command line. The file's bytes are the key material (1 byte to 1 MiB). |
| allowlist | built-in structural list per format, plus user file | User additions are counted in the report. |
| deny-list | none | Strings that must be scrambled even if allowlisted. |
| unknown-members | `fail` | No passthrough option in v1. |
| on-member-failure | `fail` | `omit` is opt-in, gives exit 10, and lists what was omitted. |
| strictness | `strict` | Any warning-class event fails the run. |
| numbers | `scramble-digits` | Keep sign, digit count, decimal and grouping positions. Change the digits. |
| dates | `shift-per-run` | One random offset per run. |

**Output.** On success exactly one file is written to `--output-dir`, named `out` plus the input's extension exactly as given (`Report.DOCX` gives `out.DOCX`; no extension gives `out`). It appears atomically. On any failure the directory is left empty.

**Environment.** The harness runs the command with no network, an empty working directory, and `HOME` and `TMPDIR` pointing at scratch directories. Temporary files go under `$TMPDIR` only (a JVM needs `-Djava.io.tmpdir="$TMPDIR"`). Nothing is written to the working directory, `$HOME`, or beside the input. The input is read-only.

## 1.2 Type detection

| Case | Behaviour | Exit |
|---|---|---|
| Basis | By content: ZIP + `[Content_Types].xml` main part for Office files; BOM, charset and markup heuristics for HTML vs txt. Extension is advisory. | |
| Extension differs from content | Sanitize by content, keep the input extension, warn. Under `strict`, fail. | 0 / 3 |
| .docm / .xlsm / .pptm | Supported. VBA removed by default and flagged in the report. | 0 |
| .dotx / .xltx / .potx | Supported as the base format. | 0 |
| .doc / .xls / .ppt, PDF, RTF, ODF, MHTML | Unsupported in v1. | 3 |
| Encrypted, IRM, password-protected | Reject. Never try to decrypt. | 4 |
| Corrupt, truncated, invalid XML | Reject. No salvage. | 5 |
| Empty file | .txt: empty output, success. Others: corrupt. | 0 / 5 |
| HTML vs txt | HTML if the extension is .htm/.html/.xhtml or content starts with `<!doctype`, `<html` or an Office HTML preamble. Otherwise txt. | |

## 1.3 Zip input

| Question | Contract |
|---|---|
| Output | Zip in, zip out. Each member is sanitized by its own handler and keeps its format. |
| Nested zips | Recurse to `--max-nesting` (default 2). Deeper is exit 8. An Office file counts as one level. |
| Unknown members | `fail` (default) or `omit`. Never copied through. |
| Member names | Every path component scrambled (same length and character classes). Extension and folder depth kept. The mapping is consistent, so relative links and HTML `_files/` references still resolve. |
| Unsafe paths | Absolute paths, `..`, drive letters, backslashes, symlinks, duplicate or case-colliding names are exit 6. |
| Zip bombs | Limits on total uncompressed bytes, per-member ratio, member count and nesting, checked while streaming. Exit 8. |
| Order and metadata | Member order kept. Timestamps set to a fixed constant (1.8). Zip comment, member comments and extra fields removed. Bytes before the first entry or after the end of the archive are not copied. |
| Entries missing from the central directory | Either reject (exit 5 or 6) or drop them. Never copy them. |
| One member fails | Whole archive fails by default. With `--on-member-failure omit`, exit 10 and each omission listed. |

## 1.4 Invariants

**Confidentiality (all MUST)**

- **C1** No original token survives in any output byte layer unless allowlisted. Tokens are defined in 1.7. Layers = raw member bytes, inflated streams, base64 / percent / entity / UTF-16 decoded text, nested archives, OLE streams.
- **C2** Every package member is claimed by a handler. An unclaimed member fails the run (exit 6).
- **C3** No external relationships or URLs to original hosts, and no UNC paths. Scrambled to the placeholder host or removed (1.8).
- **C4** Metadata neutralized: document properties generic, thumbnails replaced, no EXIF/XMP/IPTC/GPS, printer settings removed or zeroed.
- **C5** Internal file names (`embeddings/*`, `media/*`) and zip member names neutralized, with content types and relationships updated.
- **C6** Images replaced by placeholders with the same pixel size, format, colour mode and DPI. Audio and video replaced by blank media or removed.
- **C7** Active content neutralized: VBA removed, HTML script bodies and `on*` handlers scrambled or removed, embedded objects sanitized recursively or the run fails.
- **C8** Hidden content is treated as content: hidden sheets, hidden text, hidden slides, `display:none`, comments, tracked deletions, unreferenced shared strings.
- **C9** Identifiers that link back to source systems (rsids, SharePoint/DMS IDs, author IDs, GUIDs) regenerated or scrambled.
- **C10** The report and anything written to stdout or stderr contain no original string. Leaks are reported as part index + offset + token ID.
- **C11** On any failure, no output document exists.

**Fidelity**

- **F1** (MUST) Same file type and extension.
- **F2** (MUST) Opens in at least two independent readers. Schema validation shows no new error class compared with the input.
- **F3** (MUST) Same list of internal parts, in the same order, apart from the removals permitted in 1.8.
- **F4** (MUST) Same structural counts: sheets, defined names, cells by type, slides, layouts, paragraphs, runs, tables, shapes, images, comments, footnotes; for HTML, element counts per tag and the set of attribute names.
- **F5** (MUST) Each scrambled text node keeps its length and, position by position, its Unicode category and script. Whitespace and punctuation unchanged.
- **F6** (MUST) Allowlisted strings are byte-identical.
- **F7** (MUST) Same source string maps to the same output everywhere in a run, across parts and zip members. (SHOULD) Different sources stay different.
- **F8** (MUST) Formulas parse and references resolve. Renamed sheet names are updated everywhere they appear.
- **F9** (MUST) Numeric cells stay numeric with the same number format. Dates stay valid dates.
- **F10** (MUST) txt and HTML keep their encoding, BOM, line endings, invalid byte sequences and declared charset.
- **F11** (SHOULD) Same page count and page size in a reference renderer.

**Operational (MUST)**

- **O1** Same input + version + config + seed gives byte-identical output and report (timing excluded).
- **O2** No seed means a fresh key. Two runs give different mappings.
- **O3** Sanitizing an output again gives a valid output.
- **O4** No network access. **O5** No writes outside the output and temp directories. **O6** Output appears atomically. **O7** Bounded resources; DTDs and external entities disabled. **O8** A schema-valid report is always written. **O9** Input is never modified.
- **O10** The mapping is keyed per unit (1.7), never a fixed per-character substitution.

## 1.5 Exit codes

| Code | Name | Output document | Report |
|---|---|---|---|
| 0 | OK | yes | yes |
| 2 | USAGE_ERROR | no | minimal |
| 3 | UNSUPPORTED_TYPE | no | yes |
| 4 | ENCRYPTED_OR_PROTECTED | no | yes |
| 5 | CORRUPT_INPUT | no | yes |
| 6 | POLICY_VIOLATION (unclaimed member, unsafe path, unremovable external reference) | no | yes |
| 7 | SELF_LEAK_CHECK_FAILED | no | yes |
| 8 | RESOURCE_LIMIT | no | yes |
| 10 | OK_WITH_OMISSIONS | yes | yes |
| 70 | INTERNAL_ERROR | no | best effort |

## 1.6 Report

`report.schema.json` is normative. An example for a four-member package:

```json
{
  "contract_version": "1.0",
  "tool": {"name": "docsan", "version": "0.4.2"},
  "config": {"hash": "sha256:…", "seeded": true, "unknown_members": "fail", "strictness": "strict"},
  "input":  {"sha256": "…", "bytes": 482113, "detected_type": "xlsx", "extension_mismatch": false},
  "output": {"sha256": "…", "bytes": 479870, "relative_path": "out.xlsx"},
  "status": "OK", "exit_code": 0,
  "parts": [
    {"index": 0, "path": "[Content_Types].xml", "handler": "opc.content-types", "action": "regenerated"},
    {"index": 1, "path": "xl/sharedStrings.xml", "handler": "xlsx.sharedStrings", "action": "scrambled",
     "text_nodes": 1834, "chars": 40211, "allowlisted_nodes": 12},
    {"index": 2, "path": null, "handler": "ooxml.vba", "action": "removed", "reason": "policy:vba=remove"},
    {"index": 3, "path": "xl/media/qkzwpt7.png", "handler": "image.png", "action": "replaced", "renamed": true,
     "width": 640, "height": 480}
  ],
  "renames": {"sheets": 3, "members": 1, "defined_names": 5},
  "surviving_allowlisted_strings": [{"value": "SUM", "count": 44}],
  "warnings": [],
  "self_leak_check": {"original_tokens": 5120, "survivors": 0},
  "timing": {"duration_ms": 1840}
}
```

Rules the pipeline enforces:

- **No original names.** A part is identified by `index`, its position in the input archive's central directory (0 for a single-file input), and by `path`, its path in the **output**. `path` is `null` exactly when `action` is `removed` or `omitted`.
- **Complete.** For an archive input, every input member appears exactly once by index (C2), and the non-null paths are exactly the output's members. A single-file input has one part: index 0, path equal to the output file name.
- **Honest.** The pipeline recomputes hashes, sizes, detected type, the part list and the seeded flag, and trusts only tool version, config hash and timing. A report that disagrees with the output is a blocker. The seed is never written to the report.
- `detected_type` is one of `docx docm dotx xlsx xlsm xltx pptx pptm potx html txt zip` for supported inputs.

## 1.7 Scrambling and tokens

**Unit.** Text is scrambled unit by unit. A unit is a maximal run of letters (Unicode general category L*) together with the combining marks (M*) that follow them, or a maximal run of decimal digits (Nd). Everything else (whitespace, punctuation, symbols, controls, invalid bytes) is copied unchanged.

**What a unit may become (F5).** Each letter becomes a letter of the same general category and the same script; each digit becomes a digit of the same digit block; marks stay. Script here is the first word of the character's Unicode name (`LATIN`, `CYRILLIC`, `CJK`, `ARABIC`, `FULLWIDTH`, ...), which is what the pipeline compares. A character with no same-class alternative (for example `µ`, MICRO SIGN) stays as it is. In a legacy encoding the replacement must be encodable in that encoding.

**Keyed per unit (O10, F7).** The output of a unit is a function of the run key and the whole unit, for example an HMAC-SHA-256 stream seeded by the unit. The same unit gives the same output everywhere in the run. Different units of four or more letters give different outputs (the pipeline checks both). The same letter in different units is mapped independently. `tokenization-vectors.json` lists units and masks for sample strings.

**Never reproduce an original token (C1).** A scrambled or regenerated string must not contain any checkable token (below) that occurs anywhere in the input, in any part. Collect the input's tokens first, then re-draw on collision. This applies to regenerated identifiers and renamed members as well as to text.

**Numbers.** A number keeps its sign, digit count, decimal and grouping positions, and a leading digit stays zero or non-zero as it was. Date serials and date strings are shifted by the run's offset and stay valid dates.

**Checkable tokens.** The pipeline tokenizes the input and the output the same way and fails the run if they share a token that is not allowlisted. Comparison is case-insensitive after NFC normalization.

| Token | Rule |
|---|---|
| Word | A letter unit of 3 or more letters. |
| Pair-script text (Han, Hiragana, Katakana, Hangul, Thai, Lao, Khmer, Myanmar) | Every two adjacent letters. |
| Number | A digit run of **6 or more** digits. |
| Hex-letter words | A word spelled only with a-f counts only from 6 letters (otherwise every rsid and hash would collide). |

Shorter strings are still scrambled; the pipeline just cannot verify them by set membership. Use the deny-list for short identifiers that matter.

## 1.8 What may be removed, regenerated or pointed at

- **Removable parts** (dropped whole, reported as `removed`): `*/vbaProject.bin`, `*/vbaProjectSignature.bin`, `*/vbaData.xml`, `*/printerSettings/*`, `docProps/thumbnail.*`, `xl/calcChain.xml`, `customXml/*`. Relationships and content types must be updated to match. Nothing else may be removed.
- **Regenerable parts** (structure may change): `docProps/*`, `[Content_Types].xml`, `*.rels`. Leak checks still apply.
- **Placeholder host.** URL-bearing attributes and external relationship targets point at `example.invalid`: `https://example.invalid/<scrambled path>` or `mailto:<scrambled>@example.invalid`. No `file:` URLs and no UNC targets.
- **URLs and paths inside running text** (a text node, a plain-text file, a field instruction) are text: scrambled unit by unit, scheme included, so their length is kept (F5).
- **Zip timestamps.** Every member of every output archive, Office packages included, carries the DOS date/time 1980-01-01 00:00:00, no extra fields and no comments.
- **Encoded containers** (a base64 text node holding a package or an image) are decoded, sanitized and re-encoded; their length may change.

## 1.9 Status of this document

Version 1.0, development mode. `docs/decisions.md` lists every place this contract departs from or adds to the design document, with the reason, so the owner can accept or reverse each one.

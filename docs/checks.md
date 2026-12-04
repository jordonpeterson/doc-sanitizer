# Checks: what the gate enforces today

Severity: **B** blocker, **M** major (both fail the gate), **m** minor (warning). IDs follow the design document; S-09 was added here.

`python3 -m gate catalog` prints the same lists from the code.

## Built

| ID | Sev | Check | Proves | Does not prove |
|---|---|---|---|---|
| K-01 | B | Exit code is one the contract defines; output exists exactly when the exit code says so; output is named `out<ext>`; a report was written and agrees with the exit code | C11, O8 | Content. Killing the process mid-run is not tested yet. |
| K-02 | B | Report validates against `contract/report.schema.json` | O8 | Truthfulness |
| K-03 | B | Recomputed input and output hashes, sizes, detected type, seeded flag, part accounting | The report is honest about what it can be checked on | Per-part counts (`text_nodes`, `chars`) are not recomputed |
| K-04 | B | Input bytes and directory unchanged; nothing written to the working directory or `$HOME`; no network (the run has no network interface when the host allows `unshare`) | O4, O9, part of O5 | Writes elsewhere on the filesystem |
| K-05 | B | Every fixture gives its expected exit code within the time budget | Safe failure on the T3 set | Unseen malformations |
| V-02 | M | LibreOffice opens each Office output and converts it to PDF | F2 (one reader) | Opens in Microsoft Office |
| V-03 | M | Python's zip reader and expat read every member; every part has a content type; every internal relationship resolves; companion-file links in zipped HTML still resolve | F2 (second reader), C5 | Schema validity |
| V-05 | B | BOM, decodability in the original encoding and the line-ending sequence are unchanged (txt, HTML) | F10 | |
| L-01 | B | Tokenize every decoded layer of the original and of the output; no shared token outside the structural allowlist | C1 for checkable tokens | Short tokens; words that are also structural (see blind spot 9) |
| L-02 | B | Every canary, in every encoding variant, against the raw bytes and the inflated members | C1 for canaried places | Uncanaried places |
| L-03 | B | The same search after recursive decoding: nested archives, entries hidden from the central directory, zlib/gzip streams, base64 runs, entities, percent and backslash escapes, UTF-16, tags stripped | C1 in nested layers | Custom encodings, compressed OLE streams |
| L-04 | B | No output member without a counterpart in the input; report parts equal output members | C2 | |
| L-05 | B | No URL or mailto outside the placeholder host and the namespace hosts; no `file:` URL; every external relationship on the placeholder host | C3 | |
| L-07 | B | Member and internal names carry no original token | C5 | |
| L-08 | B | Canaries and tokens searched in the report, stdout and stderr | C10 | |
| L-09 | B | Over aligned text, a source letter does not keep mapping to one output letter | O10 | Other cryptanalysis |
| S-01 | B | Members pair up in order; only parts on the removable list are gone | F3 | |
| S-02 | B | Per part: element counts, attribute names and text-node count unchanged (HTML: per tag, plus comments) | F4 | Visual equivalence |
| S-04 | M | Each text node keeps its length and, per position, category and script; everything that is not a letter or digit is identical | F5, invalid bytes of F10 | Rendered width. Attribute values are not length-checked. |
| S-08 | M | PNG and JPEG placeholders keep size, depth, colour type and DPI | C6 | Other image formats |
| S-09 | B | Every zip layer: no comments, no extra fields, timestamps 1980-01-01, nothing after the end of the archive | 1.3, 1.8 | |
| D-01 | B | The same seed twice gives identical output and report (timing excluded) | O1 | |
| D-02 | M | No seed twice gives different output (one document per format) | O2 | Key quality |
| D-03 | B | The same source word maps to one output across all parts and zip members of a document | F7 | One-letter words |
| D-04 | M | Different source words of four or more letters map to different outputs | F7 | |

## Proven to work

`python3 -m gate selftest` runs without any sanitizer and shows that:

- every planted canary is findable in its fixture, and the Office fixtures open in LibreOffice;
- an ideal output of every T1 fixture passes every check;
- an unchanged copy of every T1 fixture fails L-02/L-03 at every canaried location and L-01;
- restoring any single canary site in an ideal output is caught at that location and nowhere else;
- the other operators are caught: length change (S-04), substitution cipher (L-09), inconsistent mapping (D-03), original host or UNC path kept (L-05), four ways for the report to lie (K-02, K-03, L-04), dropped part (S-01), added member (L-04), ill-formed part (V-03), dropped paragraph (S-02), wrong placeholder size (S-08), zip comment / extra field / timestamp / trailing data (S-09), dropped BOM and rewritten line endings (V-05), repaired invalid bytes (S-04);
- the harness runs the leaky reference end to end, and every leak check fires through it;
- an oracle that emits the ideal output for each fixture, run through the real harness, passes the whole gate: 132 of 132 fixtures, every scoreboard cell clean, D-01, D-02 and V-02 included. Shrinking the baseline after that run empties it.

CI runs it with the committed seed. Run it with `--fresh-seed` too: the canaries, prose and names all change.

## Not built yet

| Item | Design ID | Note |
|---|---|---|
| OOXML schema validation, compared with the input | V-01 | Needs an Open XML SDK validator |
| Nu HTML checker and a real HTML5 parser | V-04 | `html.parser` is used today |
| ExifTool over every media part | L-06 | Fixture images carry text chunks and comments, found by L-02 |
| Dictionary-word rate | L-10 | |
| Differential extraction | L-11 | |
| XML/DOM diff with text masked | S-03 | S-02 + S-04 cover most of it |
| Unchanged-node check: nothing identical unless allowlisted | S-05 | Would close blind spot 9 |
| Formulas parse, references resolve, sheet renames propagate | S-06 | V-02 catches gross breakage only |
| Number and date types and formats kept | S-07 | Partly implied by S-02 and S-04 |
| Re-sanitize an output | X-01 | |
| Same bytes inside a zip and alone | X-02 | |
| Page count and page size | R-01 | |
| Kill mid-run leaves no output | K-01 | |
| Container isolation, filesystem audit | K-04 | |
| T2 corpus manifests and nightly runs | | L-01 needs an allowlist strategy for structural attribute values first |
| Agent review | section 6 | |

Fixtures still missing: X18 charts, X27 slicers, P05 chart caches, P06 SmartArt, P16 embedded fonts, D16 embedded fonts, Z12 polyglots. H13 and Z11 are synthetic stand-ins for real Office exports. No fixture was authored in Office.

Known limits of the token check (L-01): legacy-encoded text inside containers is read as binary; bytes outside zip structures are searched for canaries but not tokenized; base64-looking runs are skipped (their decoded content is tokenized instead).

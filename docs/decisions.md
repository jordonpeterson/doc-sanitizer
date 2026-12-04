# Decisions for the owner

Building the gate forced answers to questions the design document left open, and turned up three places where the document cannot be implemented as written. Each item says what was done and why. Reverse any of them by changing the file named.

## A. The design could not be implemented as written

**A1. Digit runs: checked from 6 digits, not 3** (`gate/uni.py`, CONTRACT 1.7)
C1 defines every digit run of 3 or more as a token that must not survive. There are only 900 three-digit values and 9,000 four-digit ones; any real spreadsheet uses most of them, so a scrambled number cannot avoid landing on some original number. The invariant is unsatisfiable on real data. The gate checks digit runs of 6 or more by set membership; shorter numbers are covered by numeric canaries and by the per-node class check. A position-aware check (S-05, not built) is the right way to cover short numbers.

**A2. The report cannot name parts by their original path** (`contract/report.schema.json`, CONTRACT 1.6)
The example report lists `xl/media/image1.png`, but C10 says the report holds no original string, and member names are original strings (`embeddings/Customer_X_Batch_123.xlsx`). Parts are now identified by their index in the input and their path in the output.

**A3. "No UNC paths, URLs on the placeholder host" conflicts with "text nodes keep their length"** (CONTRACT 1.8)
A URL or UNC path inside a text node (body text, a field instruction, a plain-text file) cannot both move to `example.invalid` and keep its length. Rule adopted: in URL-bearing attributes and relationship targets, use the placeholder host; in running text, scramble it as text, scheme included.

## B. Gaps filled

| # | Question | Adopted | Where |
|---|---|---|---|
| B1 | Output file name | `out` + the input's extension | CONTRACT 1.1 |
| B2 | Seed file format | Raw bytes, used as key material | CONTRACT 1.1 |
| B3 | Which parts may be removed (F3 only says "listed in the report") | VBA, printer settings, thumbnail, calcChain, customXml. Nothing else. | `gate/policy.py` |
| B4 | Which parts may change structure | `docProps/*`, content types, `.rels` | `gate/policy.py` |
| B5 | Zip timestamp constant, and whether it applies inside Office files | 1980-01-01 00:00:00, and yes | `gate/policy.py` |
| B6 | Words spelled only with a-f | Checked from 6 letters, otherwise every regenerated rsid, GUID or hash trips L-01 | `gate/uni.py` |
| B7 | Base64 text nodes (Power Query, data URIs) | Exempt from the length check; decoded content is checked | `gate/structure.py` |
| B8 | Entries present on disk but missing from the central directory | Reject (5 or 6) or drop; never copy | CONTRACT 1.3 |
| B9 | Scramble unit | Maximal letter run (with marks) or digit run | CONTRACT 1.7 |
| B10 | "Different sources stay different" is a SHOULD, but D-04 is major and majors block | Enforced for words of 4+ letters | `gate/evaluate.py` |
| B11 | Baseline start | One wildcard entry per fixture. A wildcard narrows to specific failures once the fixture produces output, so progress is locked in from then on. | `gate/gatelogic.py` |

## C. Defaults taken from the design document's open-decision table

1 scramble sheet names consistently; 2 scramble numbers, keep sign / digit count / separators; 3 shift dates by one offset per run; 4 keep symbols such as µ ± ° ≥ ™; 5 remove VBA and report it; 6 never pass unknown zip members through; 7 no seed in the report; 8 keep font names, style IDs and theme names, scramble custom style names; 9 scramble HTML id / class / name consistently; 10 hyperlink host becomes `example.invalid`, path scrambled at the same length; 11 tokens under 3 characters are scrambled but not verifiable.

**Worth a second look: decision 8.** Word derives a custom style's ID from its name ("ACME Heading 1" becomes `ACMEHeading1`), so keeping style IDs keeps customer-chosen names. The fixtures canary the style name only, following the decision as written. Scrambling the IDs of styles marked `customStyle="1"` would close it.

## D. Choices about the build itself

- **Languages.** The gate is Python (standard library plus `jsonschema`). The sanitizer must therefore not be Python (ground rule 4). `AGENTS.md` tells the builder to use Java 21 with Gradle and JDK-only dependencies, following the research recommendation. The gate only knows `sanitizer/build.sh` and `sanitizer/bin/sanitize`, so this can change without touching the gate.
- **Fixtures are generated from raw XML, not authored in Office.** The design asks for Office-authored base files. Generated files are deterministic and every canary site is known, but app-specific artifacts are missing. LibreOffice opens all of them. Open decision 12 (fixtures shaped like real inputs) is still open.
- **Isolation is a network-less namespace, not a container.** `unshare --net` when the host permits it; the gate reports when it does not. CI requires it.
- **The structural allowlist is derived, not curated.** It is the vocabulary shared by each fixture and its ideal twin, kept per kind of place (text, attribute, name, raw). It is correct for the T1 set by construction and too narrow for public corpora; T2 needs a different strategy.
- **The research document's regulatory section and vendor pricing were left out of this repository.** They are not needed to build or test the tool. The format notes are in `docs/format-notes.md`.

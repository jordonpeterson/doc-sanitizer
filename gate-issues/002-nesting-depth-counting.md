# 002: how `--max-nesting` counts levels

**Fixture and check:** K-05 on `zip/Z08-nested-two-levels.zip` (expects 0) and `t3/zip-too-deep.zip` (expects 8). CONTRACT 1.3: "Recurse to `--max-nesting` (default 2). Deeper is exit 8. An Office file counts as one level."

**Observed.** The contract does not say whether the input itself is a level.

| Input | Containers inside the input | Reading A: input is depth 0, at most 2 inside | Reading B: input is level 1, at most 1 inside |
|---|---|---|---|
| `zip/Z08` (zip > zip > txt) | 1 | exit 0 | exit 0 |
| `t3/zip-too-deep` (zip > zip > zip > zip > txt) | 3 | exit 8 | exit 8 |
| `zip/Z01` (zip > docx) | 1 | exit 0 | exit 0 |
| zip > pptx > embedded chart workbook | 2 | exit 0 | exit 8 |
| docx > embedded docx > embedded xlsx | 2 | exit 0 | exit 8 |

No fixture has exactly two containers inside the input, so both readings pass the gate.

**Why it matters.** Under B, a zip of ordinary presentations with charts is refused by default.

**Proposed change.** State reading A in CONTRACT 1.3: "The input is depth 0. Each zip, Office package or decoded container entered below it adds one. Depth greater than `--max-nesting` is exit 8." Add a fixture with exactly two levels expecting 0. The plan assumes A.

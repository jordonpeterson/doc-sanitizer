# 020: typed structural values with six or more digits are kept, and L-01 flags them on real documents

**Fixture and check:** L-01 on any Office document whose typed structural values contain a run of six or more digits that is not one of the template constants in `gate/allowlists/structural.json`. No committed fixture plants such a value; the generated templates use only 46 digit-run constants (for example `914400`, `2147483648`).

**Observed.** The rule engine (`sanitizer/src/main/java/docsan/rules/Keep.java`) keeps values in typed structural positions after validating them against their schema types:

| Kind | Spec type | Can hold |
|---|---|---|
| `KEEP_MEASURE`, unitless | `ST_Coordinate` (EMU, 914400 per inch) | up to 12 digits |
| `KEEP_COLOR` | `ST_HexColorRGB`, ARGB | `123456`, `facade` |
| `KEEP_REF` index | 32-bit unsigned types | 9–10 digits |
| `KEEP_REF` row | SpreadsheetML row, up to 1048576 | 7 digits |

The gate tokenizes every run of six or more digits (CONTRACT 1.7). A kept value with such a run is an input token in the output, so L-01 fails it unless it is on the structural allowlist. Today the allowlist holds only the template constants, so any real document with an image whose size in EMU is not 914400 fails L-01.

An author can choose some of these digits: a unitless measure of `19840512` (a date of birth) passes `ST_Coordinate`, and a colour can spell `facade`.

**Question for the owner.** Does "unless allowlisted" in CONTRACT C1 cover values in typed structural positions that the tool validates against their schema types? Two readings:

1. **Yes.** The gate accepts a digit run in a position whose schema type is numeric structural (coordinate, extent, colour, index), for example by tokenizing such attribute values separately or by deriving the allowlist from schema types rather than from fixture templates.
2. **No.** The contract limits kept structural values: digit runs of six or more in these positions are scrambled with the same digit count, and colours are drawn again from the same type. Layout is perturbed slightly, and nothing the author chose survives.

The sanitizer keeps these values today (reading 1), because scrambling coordinates changes layout and scrambling colours changes appearance. Until the owner decides, real-document runs (corpus T2 in `docs/checks.md`) will show L-01 findings on them.

**Related:** gate-issues/019 (kept member extensions).

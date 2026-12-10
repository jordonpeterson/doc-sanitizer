# 026: `KEEP_COLOR` keeps colour words such as `FACADE` and 8-digit ARGB values in 6-digit colour slots

**Fixture and check:** L-01, or a leak review, on any docx, pptx or xlsx whose `w14:srgbClr/@w14:val`, `a:srgbClr/@val` or other `KEEP_COLOR` slot holds a hex colour that spells a word or an 8-digit value. No committed fixture plants one. Found by review H-1b-a (finding F2).

**Observed.** `KEEP_COLOR` (`sanitizer/src/main/java/docsan/rules/Keep.java`, `Keep.color`) accepts any 6 or 8 hex digits in every colour slot. Two consequences:

- `FACADE`, `DECADE`, `C0FFEE` and similar values are valid `ST_HexColorRGB` colours, so they are kept. gate-issues/020 already lists `facade` for this kind.
- In a slot whose schema type is `ST_HexColorRGB` (exactly three octets: `a:srgbClr`, `w14:srgbClr`), an 8-digit value such as `C0FFEE11` is not valid, yet it is kept. The kind serves SpreadsheetML's ARGB colours (`ST_UnsignedIntHex`) too, so it accepts both lengths everywhere.

H-1b gives `w14:srgbClr` the same kind as DrawingML's `a:srgbClr`, so the two are treated alike. It does not narrow one without the other.

**Why it is left as it is for now.** A colour an author typed in a colour dialog is a layout value. Scrambling it changes how the document looks. This is the question of gate-issues/020, reading 1 against reading 2.

**Proposed change, if the owner chooses reading 2 of 020 for colours:**

1. Split the kind by length: a `KEEP_COLOR rgb` argument for `ST_HexColorRGB` slots, keeping exactly 6 hex digits; ARGB stays with the SpreadsheetML slots.
2. Optionally, redraw a 6-digit colour whose digits are all letters (`A`-`F`). A colour of that form keeps its appearance class, and no letters-only run that reads as a word survives.

**Related:** gate-issues/020 (typed structural values).

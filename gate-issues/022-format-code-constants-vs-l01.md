# 022: number-format constants with six or more digits are kept, and L-01 flags them

**Fixture and check:** L-01 on any xlsx whose number-format codes (`numFmt/@formatCode`, or the format argument of `TEXT(...)` in a formula) contain a condition or constant with six or more digits. No committed fixture plants such a code.

**Observed.** The sanitizer rewrites format codes token by token (ECMA-376 Part 1 §18.8.31). It keeps the codes and scrambles everything an author can choose. A few numeric constants are kept because they are how standard formats are written, not author content:

| Kept constant | Why | Example |
|---|---|---|
| `0` as a condition | the sign split | `[>0]` |
| all nines | Excel's built-in phone and ZIP formats | `[<=9999999]###-####;(###) ###-####` |
| powers of ten | magnitude formats (thousands, millions) | `[>=1000000]0.0,,"M"` |

Every other condition value is scrambled with the same digit count. A kept all-nines or power-of-ten constant with six or more digits is still a digit-run token for the gate (CONTRACT 1.7). If the input also contains that number elsewhere, or the gate's token set treats the constant as input content, L-01 flags it.

**Question for the owner.** Should the structural allowlist (or the contract's list of structural strings for SpreadsheetML) include these constant forms: all-nines and powers of ten as format-code conditions? Two readings:

1. **Yes:** they are part of the format vocabulary that Excel itself writes for built-in formats, like `General` or `yyyy`.
2. **No:** the sanitizer scrambles every condition value, and formats like Excel's phone-number format change behaviour (a seven-digit threshold becomes some other seven-digit number).

The sanitizer follows reading 1 today and records the constants as kept. This pairs with gate-issues/020 (typed structural digit runs).

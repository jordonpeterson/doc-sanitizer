# 009: the gate's Unicode data depends on the Python version

**Fixture and check:** S-04 and L-01 on any text; no committed fixture is affected.

**Observed.** `gate/uni.py` classifies characters with `unicodedata`, whose data follows the Python version. `next-step.md` asks for "Python 3.11+"; CI uses 3.12 (`.github/workflows/gate.yml`). The sanitizer runs on Java 21, which carries Unicode 15.0.

Every letter, mark and decimal digit was compared between OpenJDK 21.0.13 and three Python versions (category, first word of the name, digit base, lower-casing after NFC):

| Python | Unicode | Code points classified differently from Java 21 |
|---|---|---|
| 3.11 | 14.0 | 4,410 that Java knows and Python does not (the Unicode 15.0 additions) |
| 3.12 | 15.0 | none |
| 3.13 | 15.1 | 622 that Python knows and Java does not (U+2EBF0–2EE5D) |

In all three, the first name word of 6,145 Tangut ideographs (U+17000–187F7, U+18D00–18D08) is `UNKNOWN` in Python (`unicodedata.name` has no name for them) and `TANGUT` in Java. This is harmless as long as a Tangut ideograph is replaced by another Tangut ideograph.

**Why it matters.** With 3.11 the gate treats a Unicode 15.0 letter as "other" and expects it unchanged, while the sanitizer scrambles it (S-04). With 3.13 the gate expects the 622 ideographs scrambled, while the sanitizer leaves them (L-01). Only text containing those characters is affected.

**Proposed change.** In `next-step.md`, say "Python 3.12" instead of "3.11+", or note that other versions differ from the sanitizer on these ranges. No change to the checks.

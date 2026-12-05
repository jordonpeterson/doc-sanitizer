# 018: a token made only of letters with no same-class alternative can never be scrambled

**Contract and check.** CONTRACT 1.7: "A character with no same-class alternative (for example `µ`, MICRO SIGN) stays as it is." The same section, and L-01 (`gate/leak.py`), count every letter unit of 3 or more letters as a token and every two adjacent pair-script letters as a pair, whatever the letters are. docsan's self-check (2.8) counts them the same way.

**What goes wrong.** A unit made only of such letters is copied whole, and both the gate and the self-check then find its token in the output. docsan ends the run with exit 7 and no output. Ordinary Japanese hits this: U+30FC `ー` (KATAKANA-HIRAGANA PROLONGED SOUND MARK, Lm) is the only letter of its class, so
- `ーーーーーーーー` as a separator line,
- `ーーーーー以上ーーーーー`,
- `えーーーと` (the run `ーーー`),

each end with exit 7, in UTF-8 and in Shift_JIS (review M1-5-a2, finding 3, sanitizer item M1-5). Other such letters: `々` `〆` `ゝ` `ヽ` (in their own classes), `ª` `º` `µ`, and, under a legacy charset, letters whose class has no other encodable member (U+02C6 in windows-1252). Inside a longer unit nothing leaks: the other letters are drawn and the unit never spells itself. Only a unit made entirely of kept letters survives.

The surviving "token" carries no information beyond its length: the letter could not have been anything else.

**Proposed change** (one of):
1. CONTRACT 1.7 and the gate: a token made only of letters with no same-class alternative (in the run's charsets) is not checkable. `gate/uni.py` would need the same alternative table as the sanitizer (`Pools`), or a short fixed list of such letters in the contract (`ー 々 〆 ゝ ゞ ヽ ヾ ª º µ`, and U+02C6 for windows-1252). docsan's self-check would apply the same exemption.
2. Or give these letters a pool: let `ー` draw from a small contract-defined set of katakana-hiragana marks of the same category (`ー ｰ ゠`?), which changes the script word the gate compares (F5), so the gate's mask would need a matching exception.

Option 1 is smaller and keeps F5 as it is. Until the owner decides, docsan keeps refusing such input with exit 7; it never passes silently.

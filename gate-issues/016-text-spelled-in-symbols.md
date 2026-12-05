# 016: text spelled in Tag characters, enclosed letters or Braille is copied, and no check sees it

**Contract and check.** CONTRACT 1.7: a unit is a run of letters (L*) with their marks, or of decimal digits (Nd); "everything else (whitespace, punctuation, symbols, controls ...) is copied unchanged". L-01 (`gate/leak.py`) and the sanitizer's own self-check tokenize letters and digits only.

**What goes wrong.** Several symbol and control ranges spell arbitrary text one character per letter:
- Tag characters U+E0020-E007E (category Cf, invisible): `chr(cp - 0xE0000)` gives ASCII. A known way to smuggle text.
- Enclosed alphanumerics: circled `Ⓗⓔⓝⓡⓘⓔⓣⓣⓐ` (U+24B6-24E9), parenthesized `⒣⒠⒩` (U+249C-24B5), squared `🄷🄴🄽` (U+1F130-1F149), circled katakana `㋐㋑` (U+32D0-32FE). All So; their NFKC form is one letter or digit.
- Braille U+2800-28FF (So): English Braille spells a-z cell by cell.

- Kangxi radicals U+2F00-2FDF and CJK radicals supplement U+2E80-2EFF (So; PDF copy-paste turns `日本の人口` into `⽇本の⼈⼝`), and the enclosed ideographic supplement U+1F200-1F2FF (`🉐🈹`): their NFKC form is one ideograph, so they spell Chinese or Japanese text (review M1-5-a2).

An input `Tag:[ + "Henrietta Blackwood" in Tag characters + `]` comes out byte for byte with exit 0 under the contract as written, and L-01 finds nothing (review M1-5-a, finding 1, sanitizer item M1-5).

**What the sanitizer does now (within the contract).** Its self-check reads every piece a second time: Tag characters as the ASCII they shadow, a symbol whose NFKC form holds exactly one letter or digit as that letter or digit, a Braille letter cell as its letter (`docsan.leak.SymbolReading`). Pass 1 and pass 3 tokenize that reading too, so such input ends with exit 7 and no output. Symbols whose NFKC form holds two or more letters (`™ ℡ ㍿ ㎡ Ⅻ`) are not folded: they are fixed abbreviations, and folding them would fail every run that keeps them. The cost: a document that really uses three or more enclosed letters in a row (`ⒶⒷⒸ`), seven circled digits in a row (`①②③④⑤⑥⑦`) or Kangxi radicals pasted from a PDF is refused. The three RGI subdivision flags (U+1F3F4, tag letters `gbeng`, `gbsct` or `gbwls`, U+E007F; UTS #51) are emoji and are not read, so a document with 🏴󠁧󠁢󠁥󠁮󠁧󠁿 passes (review M1-5-a2 finding 2). Other well-formed tag sequences after U+1F3F4 are still read: a general UTS #51 tag spec would let six characters per "flag" through.

**Proposed change.**
1. CONTRACT 1.7: Tag characters U+E0020-E007E, and symbols whose NFKC form is a single letter or digit, are scrambled as members of units: each maps to a character of the same block and category (a Tag character to another Tag character of the same ASCII class, `Ⓗ` to another circled capital). U+E0001 and U+E007F stay. Braille letter cells map to Braille letter cells. Kangxi and CJK radicals and enclosed ideographs map within their blocks. The RGI subdivision flags stay as they are. Then such text is scrambled, not refused.
2. Gate: add the same folded reading to `uni.tokens` for L-01 (or a separate L-01b), and a fixture for txt and docx that plants a canary in Tag characters and one in circled letters.

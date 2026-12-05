# 014: words of a legacy code page inside UTF-8 text are a hiding place the gate cannot see

**Hiding place.** A plain-text (or HTML) file that is mostly UTF-8 but holds a line in a legacy single-byte code page. This happens with logs, CSV exports and files concatenated from several sources, and with HTML that declares `charset=utf-8` but was saved in windows-1251 or windows-1253. Example (invented): UTF-8 French prose followed by `Миронова Зоя Петровна, улица Тесовая.` in windows-1251. No T1 fixture plants this; T04 has stray damage bytes only, none of them next to a letter.

**Check that misses it.** L-01 (`gate/leak.py` `token_sets`, `gate/layers.py` `looks_binary`, `extract_strings`).
- With the manifest codec `utf-8`, `extract_strings` is called with `codec=None` for a txt fixture whose encoding is plain UTF-8. `looks_binary` sees more than a third of the first 4096 bytes at 0x80 or above and no valid incremental UTF-8 decode, so it returns true.
- From then on only ASCII runs of 6 or more characters (and UTF-16LE ASCII runs) are tokenized. Every Cyrillic word of the input and of the output is invisible.
- A sanitizer that copies the windows-1251 bytes through unchanged (they are invalid UTF-8, and F10 says invalid sequences are kept) passes L-01.
- With windows-1253 Greek the share of high bytes happened to be lower in the sample: `looks_binary` was false, `decode_text` fell back to latin-1, and L-01 caught the copied words as latin-1 mojibake tokens (`áèþíá`, ...). Detection here is a matter of byte statistics, not of the hiding place.

**Observed.** Found in the review of sanitizer item M1-3: an early version of docsan kept such bytes as opaque items. Docsan's rule has since changed three times (sanitizer/PLAN.md 3f, "Words hidden in kept bytes"). It now refuses most of these inputs with exit 3 (log `E0313`), but not all: a word whose bytes happen to be valid UTF-8 passes as UTF-8 text. The gate would not have noticed either behaviour for the Cyrillic case.

Short capitalised words are the hardest case. In windows-1251 a capital followed by `і`, `ё` or `І` is valid UTF-8 by accident (`Ві` is `C2 B3`, U+00B3 `³`), and the third byte stays invalid. So `Від` reads `Â³í` in the gate's latin-1 view, which has no token of three letters, even when `looks_binary` is false. An earlier docsan rule copied `Від`, `Він`, `Мёд` and `ВІН` byte for byte, and L-01 reported nothing.

**Proposed change.**
1. Add a T1 fixture `txt/T12-legacy-line-in-utf8.txt`: UTF-8 prose plus one line of canaried Cyrillic (and one of Greek) in windows-1251/1253, and a capitalised three-letter windows-1251 word such as `Від` as a canary on its own (planted with a canary check that compares bytes, since no token check sees it). Expected exit 3 under the current contract reading, or a defined behaviour if the owner prefers another (for example: scramble the line as windows-1252 letters).
2. In L-01, when a layer fails `looks_binary` only because of high bytes, tokenize it additionally with `surrogateescape` decoding plus a latin-1 or windows-1252 reading of the escaped bytes, so legacy words copied through a UTF-8 file are found whatever the share of high bytes.
3. Optionally an HTML twin (`html/H15-declared-utf8-is-1251.html`).

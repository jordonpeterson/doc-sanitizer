# 007: format and matching of `--allowlist` and `--deny-list`

**Fixture and check:** none. The harness never passes either option (`gate/runner.py` builds the command from `--input`, `--output-dir`, `--report`, `--seed-file`).

**Observed.** CONTRACT 1.1 names both options and says: allowlist "built-in structural list per format, plus user file; user additions are counted in the report"; deny-list "strings that must be scrambled even if allowlisted". Neither the file format nor the matching rule is given. `report.schema.json` has `config.user_allowlist_entries` and `config.deny_list_entries` (counts).

**Open points.** Encoding; one entry per line or structured; case sensitivity; whether an entry is a whole value, a word or a substring; what an allowlisted multi-word entry means when scrambling works unit by unit.

**Proposed change.** Add to CONTRACT 1.1:

- Both files: UTF-8, one entry per line, leading and trailing whitespace ignored, empty lines and lines starting with `#` ignored. An undecodable file is exit 2.
- **Allowlist.** Each entry is one scramble unit (a letter run or a digit run, CONTRACT 1.7). A unit equal to an entry after NFC and case folding is copied unchanged wherever it occurs. An entry that is not a single unit is exit 2. Entries are counted in `config.user_allowlist_entries` and appear in `surviving_allowlisted_strings` when they survive.
- **Deny-list.** Each entry is a string. A value the sanitizer would keep as structural is scrambled instead when it contains an entry (after NFC and case folding). A unit on the allowlist that contains an entry is scrambled. The self-check searches every output layer for each entry and fails with exit 7 on a hit. A deny-list entry wins over an allowlist entry.

The plan implements this in item M1-2 and tests it below the gate. A fixture pair (one allowlisted word that must survive, one denied structural word that must not) would let the gate check it.

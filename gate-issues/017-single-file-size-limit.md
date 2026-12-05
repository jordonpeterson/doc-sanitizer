# 017: the contract has no size limit for a single file, and a large text runs the tool out of memory

**Contract.** CONTRACT 1.1 limits archives (`--max-total-bytes`, `--max-ratio`, `--max-members`, `--max-nesting`) and O7 requires bounded resources, but says nothing about one plain file. 1.5 has exit 8 (RESOURCE_LIMIT) for limits and 70 for internal errors.

**What goes wrong.** docsan holds a plain text whole while it scrambles it (about 12 bytes of heap per input byte) and keeps one token, one memo entry and one used entry per distinct word. At the launcher's `-Xmx1g`, a 24 MiB text of distinct words ran out of memory; before review M1-5-a a 30-40 MB text ended with exit 70 (review M1-5-a, finding 2, sanitizer item M1-5). Ordinary CSV and log exports of 100-250 MB exist.

**What the sanitizer does now.**
- The input's own bytes count against `--max-total-bytes`; above it, exit 8 before any work.
- A plain text above 16 MiB (`TxtHandler.MAX_BYTES`) is exit 8 (log `E0805`) before pass 1. 16 MiB was measured to pass at `-Xmx1g` for repeated vocabulary, all-distinct 8-letter words and random CJK lines; 24 MiB of distinct words did not.
- An `OutOfMemoryError` anywhere in a run is exit 8 (log `E0806`), with the usual cleanup and report.
- Pass 1's token set is bounded by estimated heap (320 MiB: about 3M distinct words or 16M distinct pair-script pairs) and ends with exit 8 (log `E0807`) as soon as it is exceeded. Pairs are stored as 64-bit keys, not strings: before that, a 16 MiB Shift_JIS kanji text (8M distinct pairs) thrashed for 188 s and then ran out of memory (review M1-5-a2 finding 1). Measured at `-Xmx1g` after the change, 16 MiB each: Shift_JIS kanji 11 s, UTF-16 CJK 9 s, UTF-8 CJK 6 s, distinct 8-letter words 9 s, distinct 5-letter words 15 s, UUID CSV 7 s; all exit 0.

**Proposed change.** CONTRACT 1.1: add `--max-file-bytes` (single document before decoding; default to be set from measurements, at least 16 MiB) with exit 8 above it, and state that a run that exhausts its memory ends with exit 8, not 70. Streaming text would raise the practical limit; until it exists the default should say what the tool can do. No gate fixture is needed beyond a CLI test; a fixture above the limit would make every gate run slow.

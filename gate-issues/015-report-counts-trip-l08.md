# 015: numbers the report must carry can equal a number in the input, and L-08 then fails

**Check.** L-08 (`gate/evaluate.py`, around line 270). It tokenizes the whole report, stdout and stderr with `uni.tokens`, which counts digit runs of 6 or more as tokens. It then fails on any token that is also in the input's token set, apart from `_REPORT_VOCABULARY` (the words of the schema).

**What goes wrong.** The schema requires integers whose values the sanitizer cannot choose:
- `input.bytes` and `output.bytes`: K-03 recomputes both and requires them to be exact.
- `self_leak_check.original_tokens`: the size of the input's token set (CONTRACT 1.6). It is at least 100000 for any large input, and docsan's walker reads layers in several encodings, which makes the count larger.
- `self_leak_check.survivors`, and `parts[].text_nodes`, `chars`, `allowlisted_nodes`, `width`, `height`, `renames.*` later on.

L-08 fails the run whenever one of these values equals a 6-digit or longer number that occurs anywhere in the input. That is a count that happens to equal a value, not the input's content (C10 is about content). The chance is not small for number-heavy inputs. A CSV or xlsx with N distinct k-digit IDs collides with a given count with probability about N / (9·10^(k-1)), so about 1 in 3 for 300,000 six-digit IDs. Every input above 100 KB has an `input.bytes` of six digits or more.

The sanitizer cannot avoid this honestly. Rounding or perturbing the counts would make the report lie, and K-03 rejects that for the byte counts. Token ids are not affected (docsan re-draws an id that holds an original token). Offsets appear only in exit-7 reports, where L-08 does not run.

**Observed.** Review M1-4-a, finding 3 (sanitizer item M1-4): a 20 MB single-line base64 text gives `original_tokens` 1,637,656. No committed fixture is large enough to show the collision yet. Fixtures are small, so every count has fewer than 6 digits.

**Proposed change.** In L-08, tokenize the report's string values only, or skip tokens that come from fields the schema types as `integer`. One way to do that: parse the report and walk it, collecting the strings (keys and string values), instead of tokenizing the raw bytes. Stdout and stderr stay as they are. Canary search over the raw report bytes can stay too, because canaries are not pure digit runs. A self-test mutant that writes an input number into a string field (for example `warnings[].message`) would show that L-08 still catches content copied into text.

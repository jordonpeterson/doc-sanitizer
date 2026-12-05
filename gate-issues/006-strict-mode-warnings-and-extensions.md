# 006: what counts as a warning under `--strictness strict`, and which extensions match

**Fixture and check:** K-05 on `t3/extension-mismatch.txt` (expects 3) is the only case tested. CONTRACT 1.1: "strictness strict: any warning-class event fails the run." CONTRACT 1.2: "Extension differs from content: sanitize by content, keep the input extension, warn. Under strict, fail."

**Observed.** The contract defines one warning (extension mismatch). Four cases are open.

1. **Markup with no rule inside a claimed part.** A document may use an element or attribute the sanitizer has no rule for (Office writes many extension namespaces: `w14`, `w15`, `w16*`, `x14`, `p14`, ...). C2 covers unclaimed *members* only.
   - (a) Warning. Strict refuses with exit 6; standard scrambles the value as text and lists the warning.
   - (b) Never a warning; the value is scrambled as text. Safe, but a scrambled enumeration or identifier can make the part invalid for Word, and no check sees that (V-01 is not built, V-02 is LibreOffice only).
   - (c) Keep the value. Not acceptable.
2. **Extensions of text files.** Content detected as `txt` with extension `.csv`, `.log`, `.md`, `.json`: mismatch or not? `txt/T10` exercises CSV, JSON and log shapes but is named `.txt`.
3. **Extensions the report cannot express.** The output is `out` plus the extension "exactly as given", but `report.schema.json` allows `relative_path` only as `^out(\.[A-Za-z0-9]+)?$`. An input named `notes.txt~` or `data.tar-gz` cannot have both.
4. **Members.** Does the mismatch rule apply to archive members (a text member named `.dat`)?

**Proposed change.** Add to CONTRACT 1.2:

- "Warning-class events are: extension mismatch (exit 3 under strict); markup with no rule inside a claimed part (exit 6 under strict). Nothing else."
- "`txt` matches `.txt`, `.csv`, `.tsv`, `.log`, `.md`, `.json` and no extension."
- "An extension with characters outside `[A-Za-z0-9]` is refused with exit 3 in both modes."
- "The same rules apply to archive members."

The plan assumes this (decision D6 in `sanitizer/PLAN.md`). The cost of 1(a): real documents are refused in strict mode until the rule tables cover the extension namespaces.

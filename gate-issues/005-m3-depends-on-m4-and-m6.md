# 005: M3 cannot be finished before M4 and M6 are started

**Fixture and check:** `docx/D14-embedded-workbook.docx`, `docx/D21-altchunk.docx`, `docx/all.docx`; any check (they need output first).

**Observed.** `MILESTONES.md` says M3 is green when every `docx/D*` and `docx/all.docx` pass, and that a milestone is finished when its fixtures have no baseline entry.

- `docx/D14` contains `word/embeddings/<name>.xlsx`. C7 requires embedded objects to be sanitized recursively or the run fails, so it needs the xlsx handlers of M4.
- `docx/D21` contains `word/afchunk1.html`, which needs the HTML handler of M6.
- `docx/all.docx` contains both.

**Why it matters.** With the milestones in the order given, M3 cannot be ticked until partway through M6, and "one milestone per pull request" cannot hold literally.

**Proposed change.** One of:

1. Keep the order. Say in `MILESTONES.md` that `docx/D14` closes with M4 and `docx/D21` and `docx/all.docx` with M6; M3 is ticked when the other 21 docx fixtures and the two `t3/corrupt-*` fixtures are green.
2. Move the three fixtures' names to the M4 and M6 lines.

The plan follows option 1 (`sanitizer/PLAN.md` section 5).

**Related.** `t3/corrupt-truncated.docx` is listed under M3 but will turn green in M2: a truncated zip is found by the zip reader.

# 008: atomic output when `$TMPDIR` and `--output-dir` are on different filesystems

**Fixture and check:** none fails. K-01 and K-04 pass because `gate/runner.py` creates `tmp/` and `out/` under one run directory, so they share a filesystem.

**Observed.** Three contract sentences cannot all hold when `$TMPDIR` is on another filesystem than the output directory (a tmpfs `/tmp` and an output directory on disk, which is common):

- CONTRACT 1.1: "Temporary files go under `$TMPDIR` only."
- CONTRACT 1.1 and O6: the output "appears atomically".
- CONTRACT 1.1 and C11: "On any failure the directory is left empty."

A rename is atomic only within one filesystem. Across filesystems the file must be copied; a copy is not atomic, and a kill during the copy leaves a partial file in the output directory.

**Options.**

1. Refuse up front with exit 2 when the two directories are on different file stores. The user sets `TMPDIR`.
2. Allow one hidden staging file in the output directory, written after the self-check and renamed at the end. A kill during staging leaves that file behind.
3. Copy without atomicity.

**Proposed change.** Option 1, stated in CONTRACT 1.1: "`$TMPDIR` must be on the same filesystem as `--output-dir`; otherwise exit 2." The plan assumes it (decision D8).

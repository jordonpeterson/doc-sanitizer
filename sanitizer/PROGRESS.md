# Build progress

Kept by the build manager. One entry per work item of `PLAN.md` section 5.

## Run environment

- Started 2026-12-04 from `architect/sanitizer-plan` (`7a47d52`): `sanitizer/PLAN.md` is not on `main` because pull request #2 is unmerged. Milestone branches chain from it: `build/m0-skeleton` → `build/m1-…` → …
- Runs in a Linux cloud workspace (Ubuntu 24.04, OpenJDK 21.0.13, Python 3.12.3 venv for the gate, LibreOffice 24.x, `unshare --net` available), not on macOS as the run instructions assumed. The macOS-specific notes do not apply; network isolation is enforced locally.
- Starting state: `make selftest` passed (44 s); `make gate` `RESULT: PASS 0/132`, sanitizer not built.
- No owner comments on pull request #2 at start: decisions D1–D13 follow the plan's recommendations; D14 builds both modes with the contract's default (`fail`).

## Assumed

- `services.gradle.org` is not reachable from this workspace. The committed wrapper keeps the standard distribution URL (CI can reach it); the local wrapper cache was seeded from the same Gradle 8.14.3 release downloaded from the official `gradle/gradle-distributions` GitHub mirror.

## Items

### M0-1 Build, launcher, arguments, report — `282b63f`

- Fixtures turned green: none (item has none). Baseline expected 132, actual 132.
- Check: K-01/K-02/K-04/L-08 subset `PASS 132/132`; `make verify` passes; 63 unit tests.
- Review findings fixed (3 rounds): a flag taken as `--report`'s value wrote a usage report into the working directory; a symlinked `--report` path, and `link/..` aliasing on `--report`, `--output-dir` or `TMPDIR`, could leave a file in `--output-dir` on failure. All paths are now canonicalized once with `toRealPath()` and the checked paths are the written paths.
- Deferred: a check-to-write race on the report's parent directory needs a concurrent local attacker; not addressed.
- Assumed (beyond D13, builder's readings, for the owner to confirm): `$TMPDIR` inside `--output-dir` is exit 2; a single-dash argument is positional (exit 2); list files capped at 16 MiB; size units B, KiB–TiB, KB–TB; time units ms/s/m/h, bare number = seconds; a usage report is skipped (stderr `E0221`) when no safe path exists; a symlinked `--report` is refused (exit 2); failure reports carry `"output": null` and no `parts`; `config.hash` is SHA-256 over canonical settings (no paths, no key).
- Waiting on owner: nothing.

### M0-2 Detection, run controller, atomic output — `381a80f`

- Fixtures turned green: `t3/legacy.doc`, `t3/unsupported.pdf`, `t3/unsupported.rtf`, `t3/empty.docx`, `t3/extension-mismatch.txt`, and early `t3/corrupt-truncated.docx`, `t3/corrupt-invalid-xml.docx`. Baseline expected 127, actual 125 (two closed early; the invalid-XML one only because the fixture is a broken zip, `gate-issues/013`; real XML refusal is still M3-2's job).
- Check: `PASS 5/5`; `make verify` passes; 105 unit tests.
- Review findings fixed (3 rounds): unbounded memory on a huge zip directory and on a long OLE directory chain (exit 70 instead of a contract code); OLE "encrypted" decided by a byte search (now from the OLE directory: `EncryptionInfo` + `EncryptedPackage` streams); a replacing rename fallback when hard-linking the output failed (removed).
- Deferred: the success report is written just before the output is linked, so a SIGKILL in that window leaves an OK report and no output; in a zip, an XML member with a single attribute or comment over 4 MiB is detected as `txt` (scrambled as text, nothing kept).
- Assumed: refusal reports use `detected_type` `unsupported`/`encrypted`/`corrupt`, `unknown` when a limit stops detection; a missing extension is never a mismatch; any leading `<!doctype` makes the input HTML (CONTRACT 1.2 read literally); detection reads at most 16 MiB of a package part (exit 8 beyond); the output is placed by hard link, so a filesystem without hard links (FAT, some network mounts) can never receive output (exit 70) — goes with D8; output file gets the process's default permissions.
- Waiting on owner: `gate-issues/013` (invalid-XML fixture is a broken zip).

### M1-1 Unicode classes and tokenizer — `031421e`

- Fixtures turned green: none (item has none). Baseline expected 127, actual 125.
- Check: `gradlew test` 131 run, 0 failed (24 vectors); `make verify` passes.
- Review (1 round): no big issue. Exhaustive comparison with the gate's `uni.py` on Python 3.12: every code point plus 500k random and targeted strings, 0 token or unit differences. Only difference: Tangut ideographs' mask (`TANGUT` vs gate `UNKNOWN`, gate-issues/009), harmless as long as M1-2 keeps Tangut in its own pool.
- Note for M1-3/M1-4: Java joins two adjacent lone surrogates into one code point; the gate's `surrogatepass` path keeps two. Needs a test if a decoder can produce such a pair.
- Assumed: lower-casing is per code point with a hand-written final-sigma rule (Unicode 15.0 case-ignorable list), because Java's context-sensitive `toLowerCase` disagrees with Python's `lower()`.
- Waiting on owner: nothing.

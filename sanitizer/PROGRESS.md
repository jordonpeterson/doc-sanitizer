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

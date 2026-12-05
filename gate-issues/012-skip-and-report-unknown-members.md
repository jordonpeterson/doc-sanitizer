# 012: files with no handler should be skipped and reported, not fatal

**Fixture and check:** K-05 on `t3/zip-unknown-member.zip` (expects 6); S-01 on any plain zip whose output lacks a member.

**Owner's decision (2026-12-04).** One entry point takes a single file or a zip. Every file it has a handler for comes out sanitized. A file it has no handler for is left out, and the caller is told which ones were left out, as early as possible. Nothing unsanitized is ever in the output.

**Observed.** The contract and the gate currently say the opposite by default.

| Where | Today |
|---|---|
| CONTRACT 1.1 | `--unknown-members` defaults to `fail`. `omit` exists but is opt-in. |
| CONTRACT 1.3 | "Unknown members: `fail` (default) or `omit`. Never copied through." |
| `t3/zip-unknown-member.zip` | `a.txt` plus `payload.bin`; expected exit 6 (`gate/fixtures/adversarial.py`). |
| `gate/evaluate.py` | Exit 10 counts as producing output; a part with action `omitted` and a null path is accepted (K-03). So the report side already works. |
| `gate/structure.py` `_package` | In a plain zip, any input member with no counterpart in the output is "part removed (not on the removable list)" (S-01). So an output that correctly leaves a member out cannot pass. |

"Never copied through" stays. Only the default and the gate's tolerance change.

**Proposed change** (a `pipeline-change` pull request; the builder cannot make it).

1. CONTRACT 1.1: `--unknown-members` defaults to `omit`. `fail` remains for callers who want all or nothing.
2. CONTRACT 1.3: "A member no handler can take is left out of the output and listed in the report as `omitted`, by its index in the input's central directory. The run ends with exit 10. No byte, name or placeholder of an omitted member appears in the output."
3. Fixture: `t3/zip-unknown-member.zip` moves to T1 (or gains a T1 twin) expecting exit 10, an output holding only the sanitized `a.txt`, and a report listing index 1 as `omitted`. The manifest records which indexes must be omitted.
4. S-01: a missing member is accepted exactly when the manifest says it must be omitted. K-03 checks the report lists the same indexes. L-02 already proves the canary in `payload.bin` is gone.
5. A second fixture for `--unknown-members fail` is not possible while the harness passes no options (`gate/runner.py`); the sanitizer's own tests cover it.

**Points that follow from the decision and need a yes or no.**

| # | Point | Proposed |
|---|---|---|
| a | **The list has positions, not names.** C10 forbids original strings in the report, and a file name is content. | Keep it that way. The caller maps index to name with its own copy of the input. If names are wanted, they would go to a separate file outside `--output-dir` that is never shipped with the output; not proposed for v1. |
| b | **Files that have a handler but fail in it**: corrupt, password-protected, or holding something that cannot be sanitized (embedded fonts, issue 004). `--on-member-failure` defaults to `fail`, so one bad document fails the whole archive (`t3/zip-encrypted-member.zip` expects 4). | Also default to `omit`, for the same reason. The report entry gets a reason code. |
| c | **Problems with the archive itself**: unsafe paths, duplicate names, symlinks, resource limits; a self-leak finding; an internal error. | Stay fatal. These are not "a file we cannot do". |
| d | **Every member omitted.** | Exit 3 and no output; an empty archive helps nobody. |
| e | **Parts inside an Office package** with no handler. | Not affected. Leaving a part out breaks the document, so the document fails as a unit (and is then omitted from an enclosing archive under b). |
| f | **Strict mode.** "Any warning-class event fails the run." | An omission is reported through exit 10 and is not a warning, or strict would undo this decision. |
| g | **Single-file input** with no handler. | Unchanged: exit 3, no output, decided before any work. |

**Until this lands** the builder implements both modes and ships the contract's current default, so the gate stays truthful. The default is one constant (`sanitizer/PLAN.md`, decision D14 and item M2-2).

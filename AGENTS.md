# Instructions for the agent building the sanitizer

You are building the tool in `sanitizer/`. A separate test pipeline, the **gate** in `gate/`, decides whether your work is acceptable. You do not own the gate and you may not change it.

## What you are building

A command-line tool that takes a document (docx, xlsx, pptx, HTML, txt, or a zip of those) and writes a document of the same type in which every piece of content has been replaced by a meaningless scramble of the same shape, so the result can be used as test data. The complete specification is `contract/CONTRACT.md`. Read it before writing code. `next-step.md` is the practical companion: where the test data is, how your tool gets run, how to verify each step, and what to do in your first session.

Done means: `make verify` passes with an empty `baseline.json`.

These instructions are for the builder role. Work on the pipeline itself (`gate/`, `fixtures/`, `contract/`) happens only when the repository owner asks for it explicitly, in its own pull request labelled `pipeline-change`.

## The loop

```
make setup                 # once: gate dependencies
make build                 # runs sanitizer/build.sh
make gate                  # full gate: prints RESULT, new failures, scoreboard
```

1. Run `make gate`. Read the output and `.gate/last-run.json`.
2. Take the next unfinished milestone in `MILESTONES.md`.
3. Write code under `sanitizer/`. Iterate on a slice with the fast form:
   `python3 -m gate run --fixture docx/D05 --no-render --no-determinism`
   Add `--keep` to leave the input, output, report and logs under `.gate/runs/`.
4. When fixtures that used to fail now pass, run `make baseline-shrink`. It rewrites `baseline.json` only if nothing new is failing.
5. Before you commit, run `make verify`: gate self-test, build, full gate, and the gate again on freshly seeded fixtures.
6. Commit `sanitizer/` and `baseline.json` together. One milestone per pull request. Tick the milestone in `MILESTONES.md`.

`RESULT: PASS` means no failure outside the baseline. It does not mean the work is finished; the scoreboard and the baseline size show that.

## Hard rules

**What you may change:** `sanitizer/**`, `baseline.json` (only through `make baseline-shrink`), the checkboxes in `MILESTONES.md`, and new files under `gate-issues/`.

**What you may not change:** `gate/`, `fixtures/`, `contract/`, `reference/`, `.github/`, `docs/`, `Makefile`, `gate.toml`, `AGENTS.md`, `CLAUDE.md`, `next-step.md`. CI rejects a pull request that touches them or that adds anything to the baseline.

**If you think a check or the contract is wrong**, do not work around it and do not edit it. Write `gate-issues/NNN-short-title.md` with the fixture, the check, what you observed, why you think it is wrong, and the change you propose. Then move on to something else. The owner decides.

**Do not fit the fixtures.** Do not read `fixtures/manifest.json` from the sanitizer, do not special-case file names, hashes, or the `ZQ…` canary format, and do not treat `zqcanary` hosts differently from any other host. CI regenerates every fixture with a random seed; all canary values, prose and member names change.

**The gate's allowlist is not yours.** `gate/allowlists/structural.json` is what the gate tolerates surviving. Your tool carries its own list of structural strings per format and must justify each entry by the format's specification, not by what makes a fixture pass.

**Default-deny.** A package member no handler claims is exit 6. Never copy an unknown part through, never salvage a corrupt file, never try to decrypt.

**A green gate is not proof of anonymity.** Never describe the tool's output as anonymous or safe on the strength of the gate.

## Technical constraints

- **Language: Java 21, built with Gradle (commit the wrapper).** Not Python: the gate is Python, and the leak checker must not share the sanitizer's parser or ecosystem.
- **Dependencies: the JDK only.** `java.util.zip`, StAX (`javax.xml.stream`), `javax.crypto` and `javax.imageio` cover what is needed. If you believe a library is necessary, raise it under `gate-issues/` first. Anything added must be Apache-2.0, MIT or BSD.
- **Entry points the gate uses** (see `gate.toml`):
  - `sanitizer/build.sh` builds from a clean checkout, offline after Gradle's first dependency resolution.
  - `sanitizer/bin/sanitize` runs the tool with the arguments in CONTRACT 1.1. It must work from any working directory and pass `-Djava.io.tmpdir="$TMPDIR"`.
- **Architecture.** Detect type by content. For OOXML, walk the zip package and dispatch each part to a handler from a registry keyed by content type and relationship type; rewrite XML with StAX so untouched bytes stay as they are; re-zip in the original member order. One shared scramble engine (CONTRACT 1.7) used by every handler. Collect the input's tokens before scrambling so no output string reproduces one. Run your own leak check before writing the output (exit 7 if it finds anything).
- **No network, no writes outside `--output-dir` and `$TMPDIR`, input never modified, XML external entities and DTDs disabled, resource limits enforced while streaming.**
- Unit tests for your own code are welcome under `sanitizer/`. They do not replace the gate.

## Reading the gate's output

- **NEW FAILURES** are the ones that fail the run. Each has the check ID, the fixture, a location (a hiding-place ID such as `D05`, or a part path), a message, and a one-line repro command.
- **SCOREBOARD** has one cell per hiding place: `clean`, `LEAK`, `none` (your tool produced no output for that fixture yet) or `----` (the gate has no fixture for it).
- `docs/checks.md` says what each check proves. `python3 -m gate catalog` lists hiding places and checks. `python3 -m gate inspect <fixture>` shows what a fixture plants.
- Fixture names say what they exercise: `docx/D05-tracked-changes.docx` plants canaries in tracked changes only, on top of a minimal document. `*/all.*` combines every feature of a format. `t3/*` are inputs you must refuse with a specific exit code.
- A fixture's wildcard baseline entry stays until the fixture produces output. After the first `make baseline-shrink` with output, only its remaining specific failures are tolerated, and a regression fails the gate.

## Where to find things

| Path | What |
|---|---|
| `contract/CONTRACT.md` | The specification. Normative. |
| `contract/report.schema.json` | The report your tool writes on every run. |
| `contract/tokenization-vectors.json` | Test vectors for tokens, scramble units and per-character masks. Port them into your unit tests. |
| `next-step.md` | Test data, how the harness runs your tool, the verification ladder, common first failures, the M0 checklist. |
| `MILESTONES.md` | The order of work and the fixtures each step must turn green. |
| `docs/format-notes.md` | What to change in each format, leak vectors, prior art. |
| `docs/pipeline-design.md`, `docs/checks.md` | How and why the gate works. |
| `reference/leaky/sanitize` | A deliberately bad sanitizer: copies the input. Shows the invocation and a valid report. Not a starting point. |
| `gate/scramble.py` | The gate's reference scrambler, used to build ideal outputs for its self-test. Readable as an illustration of CONTRACT 1.7. Write your own from the contract; never call this one. |

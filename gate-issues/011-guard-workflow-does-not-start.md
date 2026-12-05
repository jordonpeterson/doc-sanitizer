# 011: the `guard` workflow fails to start

**Fixture and check:** none. This is about `.github/workflows/guard.yml`, the CI job that rejects a builder pull request touching pipeline files or adding baseline entries (`AGENTS.md`, "Hard rules").

**Observed.** Pull request #2 (this plan) is the first pull request opened since `guard.yml` reached `main`, so it is the first time the workflow was triggered. The run ended at once:

| Workflow | Event | Result |
|---|---|---|
| `gate` | `pull_request` | success |
| `guard` | `pull_request_target` | `startup_failure`, zero jobs (run 47265072530) |

The Actions run list shows no earlier `guard` run: during pull request #1 the workflow was not yet on the base branch, and `pull_request_target` reads the workflow from the base.

The file parses as YAML and nothing in it stands out. The reason GitHub gives for a start-up failure is shown on the run's page; the REST API does not return it, so it could not be read from here.

**Why it matters.** Until `guard` runs, nothing in CI enforces "the builder touches only `sanitizer/`, `baseline.json`, `MILESTONES.md` and `gate-issues/`" or "the baseline may only shrink". Code-owner review still applies if branch protection is on. For pull request #2 the file list was checked by hand: `sanitizer/PLAN.md` and eleven new files under `gate-issues/`.

**Proposed change.** Open the failed run in the Actions tab, read the message, fix `guard.yml` in a `pipeline-change` pull request, and re-run it on an open pull request before the builder starts M0. If `guard` is to be a required check, confirm it reports on a pull request first; a required check that never starts blocks every merge.

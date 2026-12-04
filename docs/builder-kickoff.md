# Starting the builder

Open a coding-agent session on a clone of this repository (Java 21, Python 3.11+ and LibreOffice available) and give it this:

```
You are the builder for this repository. Read AGENTS.md, then next-step.md, then
contract/CONTRACT.md and MILESTONES.md. Run `make setup`, `make selftest` and
`make gate` to see the starting state.

Work through the milestones in order, starting at the first unticked one. For each:
implement it under sanitizer/, iterate with the fast gate command from AGENTS.md,
then run `make baseline-shrink` and `make verify`. Open one pull request per
milestone and stop after it, with a summary of: which fixtures turned green, the
scoreboard line for each format, the size of baseline.json before and after, and
any file you added under gate-issues/.

Do not change anything outside sanitizer/, baseline.json, MILESTONES.md and
gate-issues/. If a check looks wrong, write it up under gate-issues/ and move on.
```

What to look at when it reports back:

- CI: `gate` and `guard` are both green.
- `baseline.json` got smaller and nothing was added.
- The diff touches only `sanitizer/`, `baseline.json`, `MILESTONES.md`, `gate-issues/`.
- Anything under `gate-issues/` is a question for you, not for the builder.

One milestone per session keeps each pull request reviewable. M3 to M6 are large; expect several sessions each.

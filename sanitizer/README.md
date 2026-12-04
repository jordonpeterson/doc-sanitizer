# sanitizer/

`docsan`, the tool the gate tests. Built by the builder agent following `../AGENTS.md`, `PLAN.md` and
`../contract/CONTRACT.md`. Java 21, JDK only, Gradle wrapper committed.

- `build.sh`: builds `build/libs/docsan.jar` (`./gradlew --no-daemon -q jar`). Does not run the tests.
- `bin/sanitize`: runs the jar with the arguments of CONTRACT 1.1; never invokes Gradle.
- `./gradlew test` (or `sanitizer/gradlew -p sanitizer test` from the repository root): the unit tests, run by
  the in-repository runner in `src/test/java/docsan/testkit` (decision D12). `-PtestFilter=ArgsTest` runs a subset.

State: arguments, the report and logging exist (M0-1). Every valid invocation exits 70 with a report; misuse
exits 2. Stderr lines are `docsan: E<code> [numbers]`; the codes are listed in `docsan.log.LogCode`.

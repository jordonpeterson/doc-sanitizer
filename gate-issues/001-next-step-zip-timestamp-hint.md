# 001: the zip timestamp hint in next-step.md is wrong on JDK 21

**Fixture and check:** S-09, every fixture that produces a zip (`zip/*`, `docx/*`, `xlsx/*`, `pptx/*`).

**Observed.** `next-step.md` line 146 says: "`ZipEntry.setLastModifiedTime` always adds an extra field; `setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0))` does not."

On OpenJDK 21.0.13, an archive written with `setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0, 0))` and read back with Python's `zipfile` has `extra = 55 54 05 00 01 a6 ce 12 00` (an extended-timestamp field) on every entry, the same as with `setLastModifiedTime`. S-09 would fail on it ("extra field present").

| Call | `date_time` | `extra` |
|---|---|---|
| `setTimeLocal(1980-01-01T00:00:00)` | 1980-01-01 00:00:00 | 9 bytes |
| `setLastModifiedTime(1980-01-01T00:00:00Z)` | same | 9 bytes |
| `setTime(315532800000L)` with `TZ=UTC` | same | none |
| `setTimeLocal(1980-01-01T00:00:02)` | 00:00:02 | none |

**Why.** 1980-01-01 00:00:00 encodes to the same DOS value the JDK uses as its "before 1980" marker, so `setTimeLocal` treats it as out of range and stores a file time, which `ZipOutputStream` writes as an extra field.

**Proposed change.** Replace the hint with: "`ZipOutputStream` cannot write 1980-01-01 00:00:00 without an extra field through `setTimeLocal` or `setLastModifiedTime`; `setTime(long)` avoids it but depends on the JVM's time zone. Write the zip structure yourself." The plan does that (`sanitizer/PLAN.md` 3j). No change to the check.

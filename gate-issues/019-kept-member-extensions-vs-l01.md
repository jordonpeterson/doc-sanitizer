# 019: a kept member extension can carry content, and L-01 then fails the output

**Fixture and check:** L-01 on any archive (plain zip) whose member extension is not one of the detected type's own extensions; no committed fixture plants this.

**Observed.** CONTRACT 1.3 says a member's extension is kept. The sanitizer keeps every member extension and tells its own self-check that the extension is intended (it is structural by the contract). Under `--strictness strict` (the default) a member whose extension does not match its detected type is a member failure, so the only extensions that reach the output are the detected type's own (`txt csv tsv log md json`, `html htm xhtml`, `zip`, the nine OOXML extensions). Under `--strictness standard` a mismatch is a warning and the extension is kept, as the contract says.

Repro: a zip holding a text member named `memo.secretext`, run with `--strictness standard`: exit 0, one warning with the member's `part_index`, and the output member is `<scrambled>.secretext`. The gate's L-01 reports `{'name': ['secretext']}`.

**Why it is a conflict.** An extension is chosen by whoever named the file and can be content (a client code, a surname). The contract keeps it for fidelity; the gate counts it as a surviving token. The sanitizer cannot satisfy both under `standard`.

**Proposed change** (owner decides; the builder does not change behaviour until then):

1. CONTRACT 1.3: "Extension kept" applies only to extensions in the detected type's list (and to the image and XML lists once those members are handled). Any other extension is scrambled with the stem, under both strictness levels. Or:
2. The gate's L-01 ignores the final extension of a member name when the report shows a `mismatch` warning for that part.

Option 1 is the safer default and keeps the gate strict.

**Related:** image and XML members (PLAN D3) have no extension list yet. When their handlers land (M3-4, M6-4), they need a list justified by the format specifications and the same strict/standard rule, or a content-bearing extension on an image member would survive under the default options.
